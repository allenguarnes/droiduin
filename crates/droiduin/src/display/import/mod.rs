//! A decoder's picture in dmabufs as images of the GPU API that draws it, without a copy: for
//! the window renderer's Skia context ([`vulkan`], [`egl`]) and for an app's own GL
//! (`natives/egl/texture.rs`, through [`egl`]).
//!
//! A 4:2:0 picture (NV12, or P010 in 16-bit samples) is imported plane by plane, luma as a
//! one-channel image and chroma as a two-channel one of half the size, each with the
//! dmabuf's modifier: every driver that exports such pictures imports them this way, which a
//! two-plane Y'CbCr image is not true of. Skia then draws the two as one image ([`image`]),
//! converting with the stream's matrix and range ([`yuv_space`]) and filtering each plane as
//! the draw asks.
//!
//! Chroma is taken as sited in the middle of its four luma samples (what Skia implements);
//! streams that site it to the left are off by a quarter of a chroma sample.

pub(crate) mod egl;
pub(crate) mod frames;
pub(crate) mod vulkan;

use skia_safe::{
    ISize, Image, YUVAInfo, YUVColorSpace,
    gpu::{BackendTexture, DirectContext, SurfaceOrigin, YUVABackendTextures, images},
    yuva_info::{PlaneConfig, Subsampling},
};

use super::dmabuf::Picture;
use crate::ffmpeg::hwdec::{
    Renderer,
    frames::{NV12, P010},
};

/// MediaFormat `COLOR_STANDARD_*` and `COLOR_RANGE_*` values told apart here.
const STANDARD_BT709: i32 = 1;
const STANDARD_BT601_625_UNADJUSTED: i32 = 3;
const STANDARD_BT2020: i32 = 6;
const STANDARD_BT2020_CONSTANT: i32 = 7;
const STANDARD_FILM: i32 = 9;
const RANGE_FULL: i32 = 1;

/// What one plane's samples are.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum PlaneFormat {
    R8,
    Rg8,
    R16,
    Rg16,
}

/// The luma and chroma plane formats of a picture of DRM format `fourcc`; `None` for one
/// that is not imported.
pub(crate) fn plane_formats(fourcc: u32) -> Option<[PlaneFormat; 2]> {
    match fourcc {
        NV12 => Some([PlaneFormat::R8, PlaneFormat::Rg8]),
        P010 => Some([PlaneFormat::R16, PlaneFormat::Rg16]),
        _ => None,
    }
}

/// The sizes of the luma and the chroma plane of a 4:2:0 picture of `size`.
pub(crate) fn plane_sizes(size: (u32, u32)) -> [(u32, u32); 2] {
    [size, (size.0.div_ceil(2), size.1.div_ceil(2))]
}

/// What imports pictures for a Skia context: the device or the EGL display it draws with.
pub(crate) enum Importer<'a> {
    Vulkan(&'a vulkan::Importer),
    Egl(&'a egl::Importer, egl::Display),
}

/// A picture's luma and chroma planes as images of a GPU API.
pub(crate) enum Planes {
    Vulkan([vulkan::Plane; 2]),
    Egl([egl::Plane; 2]),
}

impl Importer<'_> {
    pub(crate) fn renderer(&self) -> Renderer {
        match self {
            Importer::Vulkan(_) => Renderer::Vulkan,
            Importer::Egl(..) => Renderer::Gl,
        }
    }

    /// Imports `picture`, whose chroma plane on its own is DRM format `chroma`; or what the
    /// driver refused. The file descriptors are only borrowed.
    ///
    /// # Safety
    /// With EGL, the context Skia draws with is current.
    pub(crate) unsafe fn planes(&self, picture: &Picture, chroma: u32) -> Result<Planes, String> {
        let formats = plane_formats(picture.format).ok_or("not a 4:2:0 picture of two planes")?;
        let [luma, chroma_plane] = picture.planes else {
            return Err("not a picture of two planes".into());
        };
        let size = (picture.size.0.max(0) as u32, picture.size.1.max(0) as u32);
        let sizes = plane_sizes(size);
        let modifier = picture.modifier;
        match self {
            Importer::Vulkan(v) => {
                let plane = |p: &super::dmabuf::Plane, i: usize| {
                    v.plane(p.fd, p.offset, p.stride, modifier, formats[i], sizes[i])
                };
                let y = plane(luma, 0)?;
                match plane(chroma_plane, 1) {
                    Ok(c) => Ok(Planes::Vulkan([y, c])),
                    Err(e) => {
                        v.destroy(y);
                        Err(e)
                    }
                }
            }
            Importer::Egl(e, display) => {
                // SAFETY: per the contract.
                let plane = |p: &super::dmabuf::Plane, i: usize| unsafe {
                    e.plane(
                        *display, p.fd, p.offset, p.stride, modifier, formats[i], chroma, sizes[i],
                    )
                };
                let y = plane(luma, 0)?;
                match plane(chroma_plane, 1) {
                    Ok(c) => Ok(Planes::Egl([y, c])),
                    Err(why) => {
                        // SAFETY: per the contract; nothing draws the plane.
                        unsafe { e.destroy(*display, y) };
                        Err(why)
                    }
                }
            }
        }
    }

    /// Waits until the GPU has finished what was submitted to it, before planes it may still
    /// draw are freed (GL defers that itself).
    pub(crate) fn settle(&self) {
        if let Importer::Vulkan(v) = self {
            v.settle();
        }
    }

    /// Frees `planes`, which this importer made. No Skia image of them is left, and the GPU
    /// has finished drawing them.
    ///
    /// # Safety
    /// With EGL, the context the planes were made in is current.
    pub(crate) unsafe fn destroy(&self, planes: Planes) {
        match (self, planes) {
            (Importer::Vulkan(v), Planes::Vulkan(planes)) => {
                for p in planes {
                    v.destroy(p);
                }
            }
            (Importer::Egl(e, display), Planes::Egl(planes)) => {
                for p in planes {
                    // SAFETY: per the contract.
                    unsafe { e.destroy(*display, p) };
                }
            }
            _ => {}
        }
    }
}

impl Planes {
    /// The planes as the textures Skia samples ([`image`]).
    pub(crate) fn textures(&self) -> [BackendTexture; 2] {
        match self {
            Planes::Vulkan([y, c]) => [y.texture(), c.texture()],
            Planes::Egl([y, c]) => [y.texture(), c.texture()],
        }
    }
}

/// The Y'CbCr conversion of MediaFormat `standard` and `range` (0: unspecified), as the
/// converting path picks it (`ffmpeg::to_bgra::Matrix::for_color`).
pub(crate) fn yuv_space(standard: i32, range: i32) -> YUVColorSpace {
    let full = range == RANGE_FULL;
    match standard {
        STANDARD_BT709 | STANDARD_BT601_625_UNADJUSTED if full => YUVColorSpace::Rec709_Full,
        STANDARD_BT709 | STANDARD_BT601_625_UNADJUSTED => YUVColorSpace::Rec709_Limited,
        STANDARD_BT2020 | STANDARD_BT2020_CONSTANT | STANDARD_FILM if full => {
            YUVColorSpace::BT2020_8bit_Full
        }
        STANDARD_BT2020 | STANDARD_BT2020_CONSTANT | STANDARD_FILM => {
            YUVColorSpace::BT2020_8bit_Limited
        }
        _ if full => YUVColorSpace::JPEG_Full,
        _ => YUVColorSpace::Rec601_Limited,
    }
}

/// The picture of `size` whose luma and chroma planes are `textures` (of `ctx`) as one
/// image, converted with `space`. The textures outlive the image.
pub(crate) fn image(
    ctx: &mut DirectContext,
    textures: &[BackendTexture; 2],
    size: (u32, u32),
    space: YUVColorSpace,
) -> Option<Image> {
    let info = YUVAInfo::new(
        ISize::new(size.0 as i32, size.1 as i32),
        PlaneConfig::Y_UV,
        Subsampling::S420,
        space,
        None,
        None,
    )?;
    let planes = YUVABackendTextures::new(&info, textures, SurfaceOrigin::TopLeft)?;
    images::texture_from_yuva_textures(ctx, &planes, None)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_conversion_follows_the_converting_path() {
        use YUVColorSpace as S;
        for (standard, limited, full) in [
            (0, S::Rec601_Limited, S::JPEG_Full),
            (1, S::Rec709_Limited, S::Rec709_Full),
            (2, S::Rec601_Limited, S::JPEG_Full),
            (3, S::Rec709_Limited, S::Rec709_Full),
            (4, S::Rec601_Limited, S::JPEG_Full),
            (5, S::Rec601_Limited, S::JPEG_Full),
            (6, S::BT2020_8bit_Limited, S::BT2020_8bit_Full),
            (7, S::BT2020_8bit_Limited, S::BT2020_8bit_Full),
            (8, S::Rec601_Limited, S::JPEG_Full),
            (9, S::BT2020_8bit_Limited, S::BT2020_8bit_Full),
        ] {
            assert_eq!(yuv_space(standard, 2), limited, "{standard}");
            assert_eq!(yuv_space(standard, 0), limited, "{standard}");
            assert_eq!(yuv_space(standard, RANGE_FULL), full, "{standard}");
        }
    }

    #[test]
    fn chroma_is_half_the_picture_rounded_up() {
        assert_eq!(plane_sizes((1920, 1080)), [(1920, 1080), (960, 540)]);
        assert_eq!(plane_sizes((1081, 7)), [(1081, 7), (541, 4)]);
        assert_eq!(
            plane_formats(NV12),
            Some([PlaneFormat::R8, PlaneFormat::Rg8])
        );
        assert_eq!(
            plane_formats(P010),
            Some([PlaneFormat::R16, PlaneFormat::Rg16])
        );
        assert_eq!(plane_formats(u32::from_le_bytes(*b"AR24")), None);
    }
}
