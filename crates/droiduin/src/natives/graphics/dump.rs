//! Frame dumps (`droiduin.graphics.FrameDump`, `-Ddroiduin.dump_frame=<dir>`): one frame of a
//! window replayed into a Skia picture ([`Target::Dump`]: every layer drawn in place), written
//! as `<prefix>.skp` for Skia's debugger (<https://debugger.skia.org>) and rendered on the CPU
//! as `<prefix>.png`. Skia serializes only images that keep encoded data, so the frame's
//! bitmaps are re-encoded as PNG and drawn from that (alpha-only ones as black with their
//! alpha, so the paint no longer tints them).

use jni::JNIEnv;
use jni::objects::{JByteBuffer, JClass, JIntArray, JLongArray, JObjectArray, JString};
use jni::sys::jint;
use skia_safe::{Color, Image, Picture, PictureRecorder, Rect, png_encoder, surfaces};

use super::frame::{FrameArgs, with_frame};
use super::replay::{Light, List, Target, replay_frame};
use super::{IAE, throw};

#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn dump_frame<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    buffers: JObjectArray<'l>,
    lists: JIntArray<'l>,
    list_count: jint,
    refs: JIntArray<'l>,
    handles: JLongArray<'l>,
    handle_count: jint,
    props: JByteBuffer<'l>,
    props_size: jint,
    sync: JIntArray<'l>,
    width: jint,
    height: jint,
    prefix: JString<'l>,
) {
    let frame = FrameArgs {
        buffers,
        lists,
        list_count,
        refs,
        handles,
        handle_count,
        props,
        props_size,
        sync,
    };
    let Ok(prefix) = env.get_string(&prefix).map(String::from) else {
        return;
    };
    let picture = match with_frame(&mut env, &frame, false, |lists, light| {
        record(lists, light, width, height)
    }) {
        Ok(Ok(p)) => p,
        Ok(Err(e)) | Err(Some(e)) => return throw(&mut env, IAE, &e),
        Err(None) => return,
    };
    if let Err(e) = write(&picture, width, height, &prefix) {
        throw(&mut env, "java/lang/RuntimeException", &e);
    }
}

/// Replays `lists` into a picture, its bitmaps drawn from PNG-encoded copies.
fn record(
    lists: &[List],
    light: Option<Light>,
    width: i32,
    height: i32,
) -> Result<Picture, String> {
    let encoded: Vec<Vec<Option<Image>>> = lists
        .iter()
        .map(|l| {
            l.images
                .iter()
                .map(|i| i.as_ref().and_then(embeddable))
                .collect()
        })
        .collect();
    let lists: Vec<List> = lists
        .iter()
        .zip(&encoded)
        .map(|(l, images)| List { images, ..*l })
        .collect();
    let mut rec = PictureRecorder::new();
    let canvas = rec.begin_recording(Rect::from_wh(width as f32, height as f32), false);
    replay_frame(&lists, canvas, Target::Dump, light).map_err(|e| e.to_string())?;
    rec.finish_recording_as_picture(None)
        .ok_or_else(|| "picture recording failed".to_owned())
}

/// `image` as an image of PNG data, which a serialized picture keeps.
fn embeddable(image: &Image) -> Option<Image> {
    let png = png_encoder::encode_image(None, image, &Default::default()).or_else(|| {
        // Color types the encoder can't take (alpha-only): through an N32 copy.
        let mut s = surfaces::raster_n32_premul(image.dimensions())?;
        s.canvas().clear(Color::TRANSPARENT);
        s.canvas().draw_image(image, (0, 0), None);
        png_encoder::encode_image(None, &s.image_snapshot(), &Default::default())
    })?;
    Image::from_encoded(png)
}

/// Writes `<prefix>.skp` and the picture rendered at `width x height` as `<prefix>.png`.
fn write(picture: &Picture, width: i32, height: i32, prefix: &str) -> Result<(), String> {
    let skp = format!("{prefix}.skp");
    std::fs::write(&skp, picture.serialize().as_bytes()).map_err(|e| format!("{skp}: {e}"))?;
    let mut surface = surfaces::raster(
        &skia_safe::ImageInfo::new_n32_premul((width, height), None),
        None,
        Some(&super::surface_props()),
    )
    .ok_or("bad surface size".to_owned())?;
    surface.canvas().clear(Color::TRANSPARENT);
    surface.canvas().draw_picture(picture, None, None);
    let png = png_encoder::encode_image(None, &surface.image_snapshot(), &Default::default())
        .ok_or("PNG encoding failed".to_owned())?;
    let path = format!("{prefix}.png");
    std::fs::write(&path, png.as_bytes()).map_err(|e| format!("{path}: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use skia_safe::{AlphaType, ColorType, Data, ImageInfo, images};

    /// A picture of the encoded copies keeps the bitmaps, alpha-only ones too, as PNG in its
    /// serialization (raw ones are dropped).
    #[test]
    fn embeds_bitmaps() {
        let mut s = surfaces::raster_n32_premul((2, 2)).unwrap();
        s.canvas().clear(Color::RED);
        let red = s.image_snapshot();
        let info = ImageInfo::new((2, 2), ColorType::Alpha8, AlphaType::Premul, None);
        let alpha = images::raster_from_data(&info, Data::new_copy(&[0xFF; 4]), 2).unwrap();
        let pngs = |embed: bool| {
            let mut rec = PictureRecorder::new();
            let c = rec.begin_recording(Rect::from_wh(4.0, 2.0), false);
            for (image, x) in [(&red, 0), (&alpha, 2)] {
                match embed {
                    true => c.draw_image(embeddable(image).unwrap(), (x, 0), None),
                    false => c.draw_image(image, (x, 0), None),
                };
            }
            let data = rec.finish_recording_as_picture(None).unwrap().serialize();
            data.as_bytes()
                .windows(4)
                .filter(|w| w == b"\x89PNG")
                .count()
        };
        assert_eq!((pngs(false), pngs(true)), (0, 2));
    }
}
