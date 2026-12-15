//! Which hardware decoders work on this host: per codec, the first API in
//! [`FAMILIES`](super::FAMILIES) order that decodes a small stream into right pictures, tried
//! at each size of [`LADDER`] in turn until one fails, with the frame rate it decoded each at.
//! Nothing is taken from driver tables or from what other devices do: a size is claimed only
//! when a stream of that size came out right, and a frame counts as drawn by the window
//! renderer's Vulkan or GL only when that API, on a context without a window, imported one
//! and drew it in the colours of its converted download ([`draws`]); as sampled by an app's
//! GLES only when an external texture of one gave those colours ([`samples`]).
//!
//! The streams (`streams/`, made by `streams/regen.sh`) are flat grey, so even the 8K ones
//! are small: a key frame and seven pictures that repeat it, decoded [`GROUPS`] times over.
//! Flat pictures decode faster than real video, so the rate is an upper bound;
//! [`Class::rate`] is what gets claimed. A decoder that opens but gives wrong pictures (seen
//! with drivers that lack a profile) fails the check of the first picture.
//!
//! Runs in the codec cache's helper process only (`encoder_cache.rs`), on one thread, one API
//! at a time, as the hardware encoders are probed: driver runtimes starting together can
//! deadlock, and one stuck in its driver must not hang an app. Codecs not answered within the
//! limit count as having no hardware decoder.

use std::{
    sync::mpsc,
    time::{Duration, Instant},
};

use skia_safe::{
    AlphaType, ColorType, ImageInfo,
    gpu::{DirectContext, SurfaceOrigin, images},
    image::CachingHint,
};

use super::{
    super::{
        api::Api,
        codec::{self, Codec, Decoder, FLAG_EOS, FLAG_KEY, Received, i420_size},
        encoders::Family,
        to_bgra::{Matrix, i420_to_bgra},
    },
    CODECS, Class, FAMILIES, Imports, LADDER, Proven, Renderer, Role, accel,
    frames::Dmabuf,
};
use crate::display::{
    dmabuf::{Picture, Plane},
    import::{self, Importer},
};

/// How long the whole probe may take (normally 1-3 s: a few hundred ms per API to start, then
/// milliseconds per stream), unless [`LIMIT_ENV`] says otherwise.
pub(in super::super) const LIMIT: Duration = Duration::from_secs(15);

/// Seconds the probe may take instead of [`LIMIT`], for a machine under heavy load (the merge
/// gate's parallel tests).
const LIMIT_ENV: &str = "DROIDUIN_HWDEC_PROBE_SECS";

/// How long this probe may take now, by [`LIMIT_ENV`].
pub(in super::super) fn limit() -> Duration {
    probe_limit(std::env::var(LIMIT_ENV).ok().as_deref())
}

/// How long this probe may take, by [`LIMIT_ENV`]'s value: 5 to 120 s, [`LIMIT`] when it is
/// unset or not a whole number.
fn probe_limit(secs: Option<&str>) -> Duration {
    secs.and_then(|s| s.parse::<u64>().ok())
        .map_or(LIMIT, |s| Duration::from_secs(s.clamp(5, 120)))
}

/// How often a stream's group of pictures is decoded for the rate.
const GROUPS: usize = 6;

/// The probe streams of a codec (by its short name), one per [`LADDER`] size.
fn streams(short: &str) -> Option<[&'static [u8]; LADDER.len()]> {
    macro_rules! of {
        ($codec:literal) => {
            [
                include_bytes!(concat!("streams/", $codec, "_1080.bin")),
                include_bytes!(concat!("streams/", $codec, "_2160.bin")),
                include_bytes!(concat!("streams/", $codec, "_4320.bin")),
            ]
        };
    }
    Some(match short {
        "avc" => of!("avc"),
        "hevc" => of!("hevc"),
        "vp9" => of!("vp9"),
        "av1" => of!("av1"),
        _ => return None,
    })
}

/// The access units of a stream file: each a little-endian u32 length and that many bytes.
fn units(mut stream: &[u8]) -> impl Iterator<Item = &[u8]> {
    std::iter::from_fn(move || {
        let (len, rest) = stream.split_first_chunk::<4>()?;
        let (unit, rest) = rest.split_at_checked(u32::from_le_bytes(*len) as usize)?;
        stream = rest;
        Some(unit)
    })
}

/// Whether `picture` (I420, `w`x`h`) is the streams' flat grey: checked at a few points of
/// each plane, with room for the coarse quantizer the streams were made with.
fn is_grey(picture: &[u8], w: usize, h: usize) -> bool {
    let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
    let points = |pw: usize, ph: usize| {
        [(0, 0), (pw / 2, ph / 2), (pw - 1, ph - 1), (pw / 3, ph - 1)].map(|(x, y)| y * pw + x)
    };
    let near = |plane: &[u8], pw, ph, want: u8| {
        points(pw, ph)
            .iter()
            .all(|&at| plane.get(at).is_some_and(|v| v.abs_diff(want) <= 16))
    };
    let (y, uv) = picture.split_at(w * h);
    let (u, v) = uv.split_at(cw * ch);
    // Grey (128, 128, 128) in limited-range BT.601 or BT.709.
    near(y, w, h, 126) && near(u, cw, ch, 128) && near(v, cw, ch, 128)
}

/// The textured 1080p stream of a codec (by its short name): pictures that cost a software
/// decoder what real video does.
fn textured(short: &str) -> Option<&'static [u8]> {
    Some(match short {
        "avc" => include_bytes!("streams/avc_textured.bin"),
        "hevc" => include_bytes!("streams/hevc_textured.bin"),
        "vp9" => include_bytes!("streams/vp9_textured.bin"),
        "av1" => include_bytes!("streams/av1_textured.bin"),
        _ => return None,
    })
}

/// Decodes `stream` (flat grey pictures of `width`x`height`) with `family`: the frames per
/// second decoded, or `None` when it fails, decodes in software, or gives other pictures.
fn decode(codec: &'static Codec, family: Family, stream: &[u8], size: (u16, u16)) -> Option<u32> {
    let d = Decoder::hardware_only(codec, family).ok()?;
    timed(d, stream, size, Some(accel(family)), false)
}

/// The frames per second decoding the codec's textured stream with every picture read back
/// as I420, with `family` or in software: what an app that reads buffers gets.
fn read_rate(codec: &'static Codec, family: Option<Family>, stream: &[u8]) -> Option<u32> {
    let d = match family {
        Some(f) => Decoder::hardware_only(codec, f),
        None => Decoder::software(codec, codec::Params::default(), Vec::new()),
    }
    .ok()?;
    timed(d, stream, LADDER[0], family.map(accel), true)
}

/// Decodes `stream` (pictures of `size`) [`GROUPS`] times with `d`: the frames per second,
/// or `None` when it fails or decoded with another API than `api`. With `read` every picture
/// is read back; else only the first, which must be the flat streams' grey.
fn timed(
    mut d: Decoder,
    stream: &[u8],
    size: (u16, u16),
    api: Option<&str>,
    read: bool,
) -> Option<u32> {
    let (w, h) = (usize::from(size.0), usize::from(size.1));
    let mut picture = vec![0u8; i420_size(w, h)];
    let (mut frames, mut first, mut last) = (0u32, None, Instant::now());
    // Takes what is ready; `Ok(true)` at the end of the stream.
    let mut drain = |d: &mut Decoder| -> Result<bool, String> {
        loop {
            match d.receive()? {
                Received::Format(_) => {}
                Received::Again => return Ok(false),
                Received::End => return Ok(true),
                Received::Frame { size, .. } => {
                    if frames == 0 {
                        // The first picture is read back: the right size and colour.
                        if size != picture.len() || d.copy(&mut picture)? != size {
                            return Err("another size".into());
                        }
                        if !read && !is_grey(&picture, w, h) {
                            return Err("wrong pictures".into());
                        }
                        first = Some(Instant::now());
                    } else if read {
                        d.copy(&mut picture)?;
                    } else {
                        d.release();
                    }
                    frames += 1;
                    last = Instant::now();
                }
            }
        }
    };
    let mut pts = 0;
    for _ in 0..GROUPS {
        for (i, unit) in units(stream).enumerate() {
            let flags = if i == 0 { FLAG_KEY } else { 0 };
            // A full decoder takes the packet once its output is taken; the bound only stops
            // one that never does.
            let mut tries = 0;
            while !d.queue(unit, pts, flags).ok()? {
                drain(&mut d).ok()?;
                tries += 1;
                if tries > 1000 {
                    return None;
                }
            }
            drain(&mut d).ok()?;
            pts += 33_333;
        }
    }
    d.queue(&[], pts, FLAG_EOS).ok()?;
    let mut ended = false;
    for _ in 0..10_000 {
        if drain(&mut d).ok()? {
            ended = true;
            break;
        }
        std::thread::sleep(Duration::from_micros(200));
    }
    let sent = (GROUPS * units(stream).count()) as u32;
    if !ended || frames != sent || d.accel() != api {
        return None;
    }
    let elapsed = last.duration_since(first?).as_secs_f64();
    Some(((f64::from(frames - 1) / elapsed.max(1e-6)) as u32).max(1))
}

/// The sizes `family` decodes `codec` at, with their rates (empty when not even the first),
/// and whether its frames export as dmabufs.
fn prove(codec: &'static Codec, family: Family) -> (Vec<Class>, bool) {
    let Some(streams) = streams(codec.short) else {
        return (Vec::new(), false);
    };
    let mut classes = Vec::new();
    for ((width, height), stream) in LADDER.into_iter().zip(streams) {
        match decode(codec, family, stream, (width, height)) {
            Some(fps) => classes.push(Class { width, height, fps }),
            None => break,
        }
    }
    let export = !classes.is_empty() && exports(codec, family, streams[0]);
    (classes, export)
}

/// Whether `family`'s frames of `stream` map to dmabufs a compositor can import: the first
/// picture is mapped.
fn exports(codec: &'static Codec, family: Family, stream: &[u8]) -> bool {
    let Ok(mut d) = Decoder::hardware_only(codec, family) else {
        return false;
    };
    let mut pts = 0;
    for (i, unit) in units(stream).enumerate() {
        let flags = if i == 0 { FLAG_KEY } else { 0 };
        if !matches!(d.queue(unit, pts, flags), Ok(true)) {
            return false;
        }
        pts += 33_333;
        loop {
            match d.receive() {
                Ok(Received::Format(_)) => {}
                Ok(Received::Frame { .. }) => {
                    let mapped = d.hold(0)
                        && d.take_hardware(0)
                            .is_some_and(|frame| d.map(&frame).is_some());
                    d.unmap();
                    return mapped;
                }
                Ok(Received::Again) => break,
                _ => return false,
            }
        }
    }
    false
}

/// How far the mean colour of a block of an imported picture may be from that of its
/// converted download, of 255 per channel: room for the GPU's rounding and its filtered
/// chroma, far under what another matrix, range or channel order changes.
const TOLERANCE: u32 = 10;

/// The colours the imported picture is drawn as, MediaFormat `(standard, range)`: BT.601
/// limited and BT.709 full, so both matrices and both ranges are held to the converting path.
const COLOURS: [(i32, i32); 2] = [(0, 0), (1, 1)];

/// The first picture of `codec`'s textured stream decoded with `family`, held in the
/// decoder's slot 0, and its download as I420.
fn first_picture(codec: &'static Codec, family: Family) -> Option<(Decoder, Vec<u8>)> {
    let stream = textured(codec.short)?;
    let mut d = Decoder::hardware_only(codec, family).ok()?;
    for (i, unit) in units(stream).enumerate() {
        let flags = if i == 0 { FLAG_KEY } else { 0 };
        if !matches!(d.queue(unit, i as i64 * 33_333, flags), Ok(true)) {
            return None;
        }
        loop {
            match d.receive() {
                Ok(Received::Format(_)) => {}
                Ok(Received::Frame { .. }) => {
                    let (w, h) = (usize::from(LADDER[0].0), usize::from(LADDER[0].1));
                    let mut picture = vec![0u8; i420_size(w, h)];
                    let held = d.hold(0) && d.copy_slot(0, &mut picture) == Ok(picture.len());
                    return held.then_some((d, picture));
                }
                Ok(Received::Again) => break,
                _ => return None,
            }
        }
    }
    None
}

/// How far BGRA pictures `a` and `b` (`w` x `h`) are apart: the mean colour of 32 px blocks
/// on a grid over them, the largest difference in a channel; `None` for pictures too small
/// to tell.
fn difference(a: &[u8], b: &[u8], w: usize, h: usize) -> Option<u32> {
    const BLOCK: usize = 32;
    if a.len() < w * h * 4 || b.len() < w * h * 4 || w < 3 * BLOCK || h < 3 * BLOCK {
        return None;
    }
    let mean = |p: &[u8], bx: usize, by: usize| {
        let mut sum = [0u32; 3];
        for y in by..by + BLOCK {
            let row = &p[(y * w + bx) * 4..(y * w + bx + BLOCK) * 4];
            for px in row.as_chunks::<4>().0 {
                for (s, v) in sum.iter_mut().zip(px) {
                    *s += u32::from(*v);
                }
            }
        }
        sum.map(|s| s / (BLOCK * BLOCK) as u32)
    };
    (BLOCK / 2..h - BLOCK)
        .step_by(97)
        .flat_map(|by| (BLOCK / 2..w - BLOCK).step_by(131).map(move |bx| (bx, by)))
        .flat_map(|(bx, by)| {
            let (a, b) = (mean(a, bx, by), mean(b, bx, by));
            std::array::from_fn::<_, 3, _>(|i| a[i].abs_diff(b[i]))
        })
        .max()
}

/// Whether `renderer`'s API on this GPU imports the picture `map` describes and draws it as
/// the converting path converts its download `i420`; else what failed.
fn draws(renderer: Renderer, map: &Dmabuf, i420: &[u8]) -> Result<(), String> {
    let (w, h) = (usize::from(LADDER[0].0), usize::from(LADDER[0].1));
    let planes: [Plane; 2] = std::array::from_fn(|i| {
        let p = map.planes()[i];
        Plane {
            fd: p.fd,
            offset: p.offset,
            stride: p.pitch,
        }
    });
    let picture = Picture {
        format: map.format,
        modifier: map.modifier,
        size: (w as i32, h as i32),
        planes: &planes,
        standard: 0,
        range: 0,
    };
    // Draws the imported planes with `ctx` in each of `COLOURS`.
    let check = |ctx: &mut DirectContext, imported: &import::Planes| -> Result<(), String> {
        let textures = imported.textures();
        let info = ImageInfo::new_n32_premul((w as i32, h as i32), None);
        let (mut got, mut want) = (vec![0u8; w * h * 4], vec![0u8; w * h * 4]);
        for (standard, range) in COLOURS {
            let space = import::yuv_space(standard, range);
            let image = import::image(ctx, &textures, (w as u32, h as u32), space)
                .ok_or("Skia takes no picture of the imported planes")?;
            let read = image.read_pixels_with_context(
                &mut *ctx,
                &info,
                &mut got,
                w * 4,
                (0, 0),
                CachingHint::Disallow,
            );
            if !read {
                return Err("the imported picture can't be read back".into());
            }
            let matrix = Matrix::for_color(standard, range);
            i420_to_bgra(matrix, i420, (w, h), &mut want, (w, h));
            let off = difference(&got, &want, w, h);
            if !off.is_some_and(|d| d <= TOLERANCE) {
                return Err(format!(
                    "the imported picture is drawn in other colours (standard {standard}, \
                     range {range}: off by {} of 255, {TOLERANCE} allowed)",
                    off.unwrap_or(255)
                ));
            }
        }
        Ok(())
    };
    match renderer {
        Renderer::Vulkan => {
            let mut gpu = import::vulkan::Offscreen::new()?;
            let importer = Importer::Vulkan(gpu.importer());
            // SAFETY: not EGL.
            let imported = unsafe { importer.planes(&picture, map.chroma) }?;
            let drawn = check(gpu.context(), &imported);
            gpu.finish();
            // SAFETY: the images are gone and the device is idle.
            unsafe { Importer::Vulkan(gpu.importer()).destroy(imported) };
            drawn
        }
        Renderer::Gl => {
            let mut gl = import::egl::Offscreen::new()?;
            let display = gl.display();
            // SAFETY: the offscreen context is current on this thread.
            let imported =
                unsafe { Importer::Egl(gl.importer(), display).planes(&picture, map.chroma) }?;
            // The import bound textures behind Skia's back.
            gl.skia().reset(None);
            let drawn = check(gl.skia(), &imported);
            let _ = gl.skia().flush_submit_and_sync_cpu();
            // SAFETY: as above; the images are gone.
            unsafe { Importer::Egl(gl.importer(), display).destroy(imported) };
            drawn
        }
    }
}

/// The colours a picture sampled whole is checked in, MediaFormat standards: BT.601, BT.709
/// and BT.2020, each in limited and in full range.
const STANDARDS: [i32; 3] = [0, 1, 6];

/// Whether GLES on this GPU samples the picture `map` describes whole, as an external
/// texture, in the colours the converting path converts its download `i420` to: pictures in
/// limited range, and those in full range, as how far off the worst of each was
/// ([`difference`], right within [`TOLERANCE`]); else what failed.
fn samples(map: &Dmabuf, i420: &[u8]) -> Result<[u32; 2], String> {
    let (w, h) = (usize::from(LADDER[0].0), usize::from(LADDER[0].1));
    let planes: [Plane; 2] = std::array::from_fn(|i| {
        let p = map.planes()[i];
        Plane {
            fd: p.fd,
            offset: p.offset,
            stride: p.pitch,
        }
    });
    let mut gl = import::egl::Offscreen::new()?;
    let display = gl.display();
    let info = ImageInfo::new_n32_premul((w as i32, h as i32), None);
    let (mut got, mut want) = (vec![0u8; w * h * 4], vec![0u8; w * h * 4]);
    let mut worst = [0; 2];
    for (range, worst) in worst.iter_mut().enumerate() {
        for standard in STANDARDS {
            let picture = Picture {
                format: map.format,
                modifier: map.modifier,
                size: (w as i32, h as i32),
                planes: &planes,
                standard,
                range: range as i32,
            };
            // SAFETY: the offscreen context is current on this thread.
            let external = unsafe { gl.importer().external(display, &picture) }?;
            // The import bound a texture behind Skia's back.
            gl.skia().reset(None);
            let image = images::borrow_texture_from(
                gl.skia(),
                &external.texture(),
                SurfaceOrigin::TopLeft,
                ColorType::RGBA8888,
                AlphaType::Opaque,
                None,
            );
            let read = image.is_some_and(|image| {
                image.read_pixels_with_context(
                    gl.skia(),
                    &info,
                    &mut got,
                    w * 4,
                    (0, 0),
                    CachingHint::Disallow,
                )
            });
            let _ = gl.skia().flush_submit_and_sync_cpu();
            // SAFETY: as above; the image is gone.
            unsafe { gl.importer().destroy_external(display, external) };
            if !read {
                return Err("the external texture can't be read back".into());
            }
            i420_to_bgra(
                Matrix::for_color(standard, range as i32),
                i420,
                (w, h),
                &mut want,
                (w, h),
            );
            *worst = difference(&got, &want, w, h).unwrap_or(255).max(*worst);
        }
    }
    Ok(worst)
}

/// What on this GPU draws `family`'s frames of `codec` as they are. Each thing not proven is
/// added to `notes` with the frames' layout and what failed, for whoever wonders why video
/// is decoded in software.
fn imports(codec: &'static Codec, family: Family, notes: &mut Vec<String>) -> Imports {
    let api = accel(family);
    let Some((mut d, i420)) = first_picture(codec, family) else {
        notes.push(format!("{api} gave no first picture to import"));
        return Imports::default();
    };
    let Some(map) = d.take_hardware(0).and_then(|frame| d.map(&frame)) else {
        notes.push(format!("{api} frames map to no dmabufs to import"));
        return Imports::default();
    };
    let fourcc = |f: u32| {
        String::from_utf8_lossy(&f.to_le_bytes())
            .trim_end()
            .to_owned()
    };
    let [luma, chroma] = [map.planes()[0], map.planes()[1]];
    let frames = format!(
        "{api} frames ({}, modifier {:#x}, {}, chroma {} at {} with pitch {})",
        fourcc(map.format),
        map.modifier,
        if luma.fd == chroma.fd {
            "planes in one dmabuf"
        } else {
            "a dmabuf per plane"
        },
        fourcc(map.chroma),
        chroma.offset,
        chroma.pitch,
    );
    let proven = [Renderer::Vulkan, Renderer::Gl].map(|renderer| {
        draws(renderer, &map, &i420)
            .inspect_err(|why| notes.push(format!("{frames} are not drawn by {renderer:?}: {why}")))
            .is_ok()
    });
    let (external, external_full) = match samples(&map, &i420) {
        Ok(worst) => {
            for (range, off) in ["limited", "full"].into_iter().zip(worst) {
                if off > TOLERANCE {
                    notes.push(format!(
                        "{frames} in {range} range are sampled by an app's GLES in other \
                         colours (off by {off} of 255, {TOLERANCE} allowed)"
                    ));
                }
            }
            (worst[0] <= TOLERANCE, worst[1] <= TOLERANCE)
        }
        Err(why) => {
            notes.push(format!("{frames} are not sampled by an app's GLES: {why}"));
            (false, false)
        }
    };
    d.unmap();
    Imports {
        vulkan: proven[0],
        gl: proven[1],
        external,
        external_full,
    }
}

/// The APIs to decode `codec` with, of those that decode it: for display the first in
/// [`FAMILIES`] order whose frames export, with the renderer APIs that draw them (`imported`
/// keeps the answer per family: it is the driver's, the same for every codec); for buffers
/// the one that reads the textured stream back fastest, if faster than the software decoder
/// does. One entry where both are one API.
fn choose(
    codec: &'static Codec,
    imported: &mut [Option<Imports>; FAMILIES.len()],
    notes: &mut Vec<String>,
) -> Vec<Proven> {
    let stream = textured(codec.short);
    let software = stream.and_then(|s| read_rate(codec, None, s));
    let mut display: Option<(Family, Role, Vec<Class>)> = None;
    let mut buffers: Option<(u32, Family, Vec<Class>)> = None;
    for (family, imported) in FAMILIES.into_iter().zip(imported) {
        let (classes, export) = prove(codec, family);
        if classes.is_empty() {
            continue;
        }
        let rate = stream.and_then(|s| read_rate(codec, Some(family), s));
        if let (Some(rate), Some(software)) = (rate, software)
            && rate > software
            && buffers.as_ref().is_none_or(|(best, ..)| rate > *best)
        {
            buffers = Some((rate, family, classes.clone()));
        }
        if export && display.is_none() {
            let imports = *imported.get_or_insert_with(|| imports(codec, family, notes));
            display = Some((family, Role::display(imports), classes));
        }
    }
    let entry = |family, role, classes| Proven {
        codec,
        family,
        role,
        classes,
    };
    match (display, buffers) {
        (Some((d, role, classes)), Some((_, b, _))) if d == b => {
            vec![entry(d, role.and_buffers(), classes)]
        }
        (display, buffers) => display
            .map(|(f, role, c)| entry(f, role, c))
            .into_iter()
            .chain(buffers.map(|(_, f, c)| entry(f, Role::BUFFERS, c)))
            .collect(),
    }
}

/// The hardware decoders that work here, in [`codec::CODECS`] order, and what was not proven
/// of their frames and why ([`imports`]); codecs not answered within [`probe_limit`] are left out
/// and the thread abandoned (the helper process exits anyway).
pub(in super::super) fn run(api: &'static Api) -> (Vec<Proven>, Vec<String>) {
    let codecs: Vec<&'static Codec> = codec::CODECS
        .iter()
        .filter(|c| CODECS.contains(&c.ffmpeg_name()))
        .collect();
    let (tx, rx) = mpsc::channel();
    let spawned = std::thread::Builder::new()
        .name("decoder-probe".into())
        .spawn({
            let codecs = codecs.clone();
            move || {
                let mut imported = [None; FAMILIES.len()];
                for codec in codecs {
                    // SAFETY: a plain lookup by NUL-terminated name.
                    let present = unsafe {
                        !(api.avcodec_find_decoder_by_name)(codec.ffmpeg.as_ptr()).is_null()
                    };
                    let mut notes = Vec::new();
                    let found = if present {
                        choose(codec, &mut imported, &mut notes)
                    } else {
                        Vec::new()
                    };
                    if tx.send((found, notes)).is_err() {
                        return;
                    }
                }
            }
        });
    if spawned.is_err() {
        return (Vec::new(), Vec::new());
    }
    let limit = limit();
    let deadline = Instant::now() + limit;
    let (mut found, mut notes) = (Vec::new(), Vec::new());
    let mut answered = 0;
    while answered < codecs.len()
        && let Some(left) = deadline.checked_duration_since(Instant::now())
        && let Ok((proven, why)) = rx.recv_timeout(left)
    {
        found.extend(proven);
        notes.extend(why);
        answered += 1;
    }
    if answered < codecs.len() {
        eprintln!(
            "W/droiduin: media codecs: the hardware decoder probe did not finish in {} s; \
             {} not answered",
            limit.as_secs(),
            codecs[answered].ffmpeg_name()
        );
    }
    (found, notes)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// As the probe judges two pictures the same.
    fn same_picture(a: &[u8], b: &[u8], w: usize, h: usize) -> bool {
        difference(a, b, w, h).is_some_and(|d| d <= TOLERANCE)
    }

    #[test]
    fn the_limit_is_the_environments_within_bounds() {
        for (value, secs) in [
            (None, 15),
            (Some("45"), 45),
            (Some("0"), 5),
            (Some("600"), 120),
            (Some(""), 15),
            (Some("-1"), 15),
            (Some("soon"), 15),
        ] {
            assert_eq!(probe_limit(value).as_secs(), secs, "{value:?}");
        }
    }

    #[test]
    fn every_hardware_codec_has_a_stream_of_each_size() {
        for codec in codec::CODECS
            .iter()
            .filter(|c| CODECS.contains(&c.ffmpeg_name()))
        {
            let streams = streams(codec.short).expect(codec.short);
            for stream in streams {
                let units: Vec<_> = units(stream).collect();
                assert_eq!(units.len(), 8, "{}", codec.short);
                let bytes: usize = units.iter().map(|u| u.len() + 4).sum();
                assert_eq!(bytes, stream.len(), "{}: trailing bytes", codec.short);
            }
        }
        assert!(streams("mpeg4").is_none());
    }

    #[test]
    fn a_picture_in_other_colours_is_another_picture() {
        let (w, h) = (256, 128);
        let a: Vec<u8> = (0..w * h * 4).map(|i| (i / 4 % w) as u8).collect();
        assert!(same_picture(&a, &a, w, h));
        // The GPU's rounding stays one picture.
        let near: Vec<u8> = a.iter().map(|v| v.saturating_add(3)).collect();
        assert!(same_picture(&a, &near, w, h));
        // Red and blue the other way round (the chroma channels swapped) does not.
        let mut swapped = vec![0u8; a.len()];
        let mut flat = vec![0u8; a.len()];
        for ((s, f), _) in swapped
            .as_chunks_mut::<4>()
            .0
            .iter_mut()
            .zip(flat.as_chunks_mut::<4>().0)
            .zip(0..)
        {
            *f = [200, 90, 40, 255];
            *s = [40, 90, 200, 255];
        }
        assert!(same_picture(&flat, &flat, w, h));
        assert!(!same_picture(&flat, &swapped, w, h));
        // Nor does a picture that is short or too small to sample.
        assert!(!same_picture(&a[..a.len() - 4], &a, w, h));
        assert!(!same_picture(&a, &a, 64, 64));
    }

    #[test]
    fn a_grey_picture_is_told_from_others() {
        let (w, h) = (16, 8);
        let mut p = vec![128u8; i420_size(w, h)];
        p[..w * h].fill(126);
        assert!(is_grey(&p, w, h));
        // Green: what a decoder gives for a picture it never wrote (all zeros).
        assert!(!is_grey(&vec![0u8; i420_size(w, h)], w, h));
        p[w * h - 1] = 200;
        assert!(!is_grey(&p, w, h), "a wrong corner");
    }

    /// The software decoders give the streams' pictures too (the streams are valid and grey):
    /// what the hardware ones are held to.
    #[test]
    fn the_streams_decode_to_grey_in_software() {
        if crate::ffmpeg::api::api().is_none() {
            return;
        }
        for codec in codec::CODECS
            .iter()
            .filter(|c| CODECS.contains(&c.ffmpeg_name()))
        {
            if !codec::decodes(codec.ffmpeg) {
                continue;
            }
            let stream = streams(codec.short).unwrap()[0];
            let (w, h) = (usize::from(LADDER[0].0), usize::from(LADDER[0].1));
            let mut d = Decoder::software(codec, codec::Params::default(), Vec::new())
                .unwrap_or_else(|e| panic!("{}: {e}", codec.short));
            let mut picture = vec![0u8; i420_size(w, h)];
            let mut frames = 0;
            let mut take = |d: &mut Decoder| loop {
                match d.receive().unwrap() {
                    Received::Format(_) => {}
                    Received::Frame { size, .. } => {
                        assert_eq!(size, picture.len(), "{}", codec.short);
                        d.copy(&mut picture).unwrap();
                        assert!(is_grey(&picture, w, h), "{}", codec.short);
                        frames += 1;
                    }
                    Received::Again => return false,
                    Received::End => return true,
                }
            };
            for (i, unit) in units(stream).enumerate() {
                let flags = if i == 0 { FLAG_KEY } else { 0 };
                while !d.queue(unit, i as i64 * 33_333, flags).unwrap() {
                    take(&mut d);
                }
                take(&mut d);
            }
            d.queue(&[], 0, FLAG_EOS).unwrap();
            while !take(&mut d) {
                std::thread::sleep(Duration::from_millis(1));
            }
            assert_eq!(frames, 8, "{}", codec.short);
        }
    }

    /// What the probe finds on this machine, and how long it takes. Run with
    /// `cargo test --release -p droiduin --lib hwdec::probe -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn hardware_decoders_here() {
        let Some(api) = crate::ffmpeg::api::api() else {
            println!("skip: no FFmpeg");
            return;
        };
        for codec in codec::CODECS
            .iter()
            .filter(|c| CODECS.contains(&c.ffmpeg_name()))
        {
            for family in FAMILIES {
                let t0 = Instant::now();
                let (classes, export) = prove(codec, family);
                let ms = t0.elapsed().as_secs_f64() * 1000.0;
                println!(
                    "{} {}: {classes:?} export={export} ({ms:.0} ms)",
                    codec.short,
                    accel(family)
                );
            }
            // The textured stream read back: what decides who decodes for buffers.
            let stream = textured(codec.short).unwrap();
            let rates: Vec<String> = [None]
                .into_iter()
                .chain(FAMILIES.map(Some))
                .map(|f| {
                    let name = f.map_or("software", accel);
                    format!("{name}={:?}", read_rate(codec, f, stream))
                })
                .collect();
            println!(
                "{} read back, frames per second: {}",
                codec.short,
                rates.join(" ")
            );
        }
        let t0 = Instant::now();
        let (found, notes) = run(api);
        println!("probe: {:.0} ms", t0.elapsed().as_secs_f64() * 1000.0);
        for p in found {
            println!("  {}", p.to_text());
        }
        for note in notes {
            println!("  not proven: {note}");
        }
    }

    /// What a hardware decoder adds to the process's memory, and what comes back once the
    /// device closes after its last decoder. Run as the test above, one API per process:
    /// `DROIDUIN_DECODE_API=vaapi`.
    #[test]
    #[ignore]
    fn device_memory() {
        if crate::ffmpeg::api::api().is_none() {
            println!("skip: no FFmpeg");
            return;
        }
        let rss = || {
            let statm = std::fs::read_to_string("/proc/self/statm").unwrap_or_default();
            let pages: u64 = statm
                .split(' ')
                .nth(1)
                .and_then(|p| p.parse().ok())
                .unwrap_or(0);
            pages * 4096 / (1 << 20)
        };
        let want = std::env::var("DROIDUIN_DECODE_API").unwrap_or_default();
        let avc = codec::CODECS.iter().find(|c| c.short == "avc").unwrap();
        let stream = textured("avc").unwrap();
        for family in FAMILIES.into_iter().filter(|&f| accel(f) == want) {
            let before = rss();
            for round in 0..2 {
                let rate = read_rate(avc, Some(family), stream);
                println!("{want} round {round}: {rate:?} fps, rss {} MB", rss());
            }
            std::thread::sleep(Duration::from_secs(12));
            println!(
                "{want}: rss {before} MB before, {} MB after the device closed",
                rss()
            );
        }
    }

    /// How long each API's device takes to open, and a decoder on it to give its first
    /// picture (what the first video of a process waits for). Run as the test above, one
    /// API per process: `DROIDUIN_DECODE_API=vaapi`.
    #[test]
    #[ignore]
    fn first_picture_latency() {
        if crate::ffmpeg::api::api().is_none() {
            println!("skip: no FFmpeg");
            return;
        }
        let want = std::env::var("DROIDUIN_DECODE_API").unwrap_or_default();
        let avc = codec::CODECS.iter().find(|c| c.short == "avc").unwrap();
        let stream = streams("avc").unwrap()[0];
        for family in FAMILIES.into_iter().filter(|&f| accel(f) == want) {
            for round in 0..2 {
                let t0 = Instant::now();
                let Ok(mut d) = Decoder::hardware_only(avc, family) else {
                    continue;
                };
                let mut first = None;
                for (i, unit) in units(stream).enumerate() {
                    let flags = if i == 0 { FLAG_KEY } else { 0 };
                    if d.queue(unit, i as i64 * 33_333, flags).is_err() {
                        break;
                    }
                    if let Ok(Received::Frame { .. } | Received::Format(_)) = d.receive() {
                        first = Some((i, t0.elapsed()));
                        break;
                    }
                }
                println!("{} round {round}: first picture {first:?}", accel(family));
            }
        }
    }

    /// What each API's frames export as on this machine (the dmabuf a compositor would get).
    /// Run as the test above.
    #[test]
    #[ignore]
    fn dmabuf_export_here() {
        if crate::ffmpeg::api::api().is_none() {
            println!("skip: no FFmpeg");
            return;
        }
        // An export that never returns must not hang the run.
        std::thread::spawn(|| {
            std::thread::sleep(Duration::from_secs(30));
            println!("export hung");
            std::process::exit(3);
        });
        for codec in codec::CODECS
            .iter()
            .filter(|c| CODECS.contains(&c.ffmpeg_name()))
        {
            let stream = streams(codec.short).unwrap()[0];
            for family in FAMILIES {
                let Ok(mut d) = Decoder::hardware_only(codec, family) else {
                    continue;
                };
                let mut shown = 0;
                let mut pts = 0;
                'stream: for _ in 0..GROUPS {
                    for (i, unit) in units(stream).enumerate() {
                        let flags = if i == 0 { FLAG_KEY } else { 0 };
                        if d.queue(unit, pts, flags).is_err() {
                            break 'stream;
                        }
                        pts += 33_333;
                        while let Ok(Received::Frame { .. } | Received::Format(_)) = d.receive() {
                            if !d.hold(0) {
                                continue;
                            }
                            let Some(frame) = d.take_hardware(0) else {
                                println!("{} {}: software frame", codec.short, accel(family));
                                break 'stream;
                            };
                            let t0 = Instant::now();
                            let picture = d.map(&frame);
                            let us = t0.elapsed().as_micros();
                            if shown < 3 {
                                println!(
                                    "{} {} {:?}: {picture:x?} ({us} us)",
                                    codec.short,
                                    accel(family),
                                    frame.size()
                                );
                            }
                            d.unmap();
                            shown += 1;
                        }
                    }
                }
                println!("{} {}: {shown} frames mapped", codec.short, accel(family));
            }
        }
    }

    /// What each GPU API makes of each decoding API's frames on this machine. Run as the
    /// test above.
    #[test]
    #[ignore]
    fn import_here() {
        if crate::ffmpeg::api::api().is_none() {
            println!("skip: no FFmpeg");
            return;
        }
        for codec in codec::CODECS
            .iter()
            .filter(|c| CODECS.contains(&c.ffmpeg_name()))
        {
            for family in FAMILIES {
                let t0 = Instant::now();
                let Some((mut d, want)) = first_picture(codec, family) else {
                    continue;
                };
                let name = format!("{} {}", codec.short, accel(family));
                let Some(map) = d.take_hardware(0).and_then(|frame| d.map(&frame)) else {
                    println!("{name}: no dmabuf");
                    continue;
                };
                println!("{name}: {map:x?}");
                for renderer in [Renderer::Vulkan, Renderer::Gl] {
                    let drawn = draws(renderer, &map, &want);
                    println!("{name}: {renderer:?}: {drawn:?}");
                }
                println!(
                    "{name}: an external texture, off by (limited, full range): {:?}",
                    samples(&map, &want)
                );
                d.unmap();
                println!("{name}: {:.0} ms", t0.elapsed().as_secs_f64() * 1000.0);
            }
        }
    }

    /// Decodes the video files named in `DROIDUIN_DECODE_BENCH` (separated by `:`) in
    /// software and with each hardware API, `DROIDUIN_DECODE_COPIES` decoders at once
    /// (default 1), every frame read back as I420 when `DROIDUIN_DECODE_READ` is set: frames
    /// per second, CPU time per frame and the process's peak memory. Run as the test above.
    #[test]
    #[ignore]
    fn decode_throughput() {
        use crate::{audio::decode::FileWindow, ffmpeg::format::Demuxer};
        let Ok(files) = std::env::var("DROIDUIN_DECODE_BENCH") else {
            println!("skip: DROIDUIN_DECODE_BENCH is not set");
            return;
        };
        let copies: usize = std::env::var("DROIDUIN_DECODE_COPIES")
            .ok()
            .and_then(|c| c.parse().ok())
            .unwrap_or(1);
        let read = std::env::var_os("DROIDUIN_DECODE_READ").is_some();
        let cpu = || {
            let mut u: libc::rusage = unsafe { std::mem::zeroed() };
            // SAFETY: fills a rusage for this process.
            unsafe { libc::getrusage(libc::RUSAGE_SELF, &mut u) };
            let t = |t: libc::timeval| t.tv_sec as f64 + t.tv_usec as f64 / 1e6;
            (t(u.ru_utime) + t(u.ru_stime), u.ru_maxrss / 1024)
        };
        // One decoder over the whole file: the frames decoded and the API that decoded them.
        let play = |path: &str, family: Option<Family>| -> Result<(u32, String), String> {
            let file = std::fs::File::open(path).map_err(|e| e.to_string())?;
            let media = FileWindow::new(file, 0, None).map_err(|e| e.to_string())?;
            let mut demux = Demuxer::open(Box::new(media), true)?;
            let t = demux
                .tracks
                .iter()
                .position(|t| t.video)
                .ok_or("no video")?;
            demux.select(t, true);
            let track = &demux.tracks[t];
            let codec = codec::CODECS
                .iter()
                .find(|c| c.mime == track.mime)
                .ok_or("no decoder type")?;
            let csd = track.csd.clone();
            let mut d = match family {
                Some(f) => Decoder::hardware_only(codec, f)?,
                None => Decoder::software(codec, codec::Params::default(), Vec::new())?,
            };
            for c in &csd {
                d.queue(c, 0, codec::FLAG_CONFIG)?;
            }
            let mut picture = Vec::new();
            let mut frames = 0;
            let mut drain = |d: &mut Decoder| -> Result<bool, String> {
                loop {
                    match d.receive()? {
                        Received::Format(_) => {}
                        Received::Again => return Ok(false),
                        Received::End => return Ok(true),
                        Received::Frame { size, .. } => {
                            if read {
                                picture.resize(size, 0);
                                d.copy(&mut picture)?;
                            } else {
                                d.release();
                            }
                            frames += 1;
                        }
                    }
                }
            };
            while let Some(s) = demux.sample()? {
                let flags = if s.key { FLAG_KEY } else { 0 };
                let data = demux.data().to_vec();
                while !d.queue(&data, s.time_us, flags)? {
                    drain(&mut d)?;
                }
                drain(&mut d)?;
                if !demux.advance()? {
                    break;
                }
            }
            d.queue(&[], 0, FLAG_EOS)?;
            while !drain(&mut d)? {
                std::thread::sleep(Duration::from_micros(200));
            }
            Ok((frames, d.accel().unwrap_or("software").to_owned()))
        };
        for path in files.split(':') {
            for family in [None].into_iter().chain(FAMILIES.map(Some)) {
                let (cpu0, _) = cpu();
                let t0 = Instant::now();
                let results: Vec<_> = std::thread::scope(|s| {
                    let threads: Vec<_> = (0..copies)
                        .map(|_| s.spawn(|| play(path, family)))
                        .collect();
                    threads.into_iter().map(|t| t.join().unwrap()).collect()
                });
                let wall = t0.elapsed().as_secs_f64();
                let (cpu1, rss) = cpu();
                let name = family.map_or("software", accel);
                match results.into_iter().collect::<Result<Vec<_>, _>>() {
                    Ok(done) => {
                        let frames: u32 = done.iter().map(|d| d.0).sum();
                        println!(
                            "{path} {name} x{copies}{}: {frames} frames, {:.0} fps each, \
                             {:.3} ms CPU/frame, peak RSS {rss} MB",
                            if read { " read" } else { "" },
                            f64::from(frames) / copies as f64 / wall,
                            (cpu1 - cpu0) * 1000.0 / f64::from(frames.max(1)),
                        );
                    }
                    Err(e) => println!("{path} {name}: {e}"),
                }
            }
        }
    }
}
