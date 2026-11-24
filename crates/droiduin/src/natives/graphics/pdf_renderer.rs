//! `android.graphics.pdf.PdfRenderer` over hayro, a pure-Rust PDF interpreter and rasterizer
//! (vello_cpu), where AOSP uses pdfium. A document handle is a `Box<Pdf>`: the file is read and
//! its cross-reference table parsed once per renderer; pages are parsed lazily by hayro.
//!
//! A page renders on the calling thread into an RGBA pixmap the size of the destination clip
//! ([`render`]), with no lock held; [`composite`] then draws it over the bitmap's pixels
//! (pdfium paints page content over what the bitmap holds, leaving the rest untouched).

use std::fs::File;
use std::os::fd::BorrowedFd;
use std::os::unix::fs::FileExt;

use hayro::hayro_interpret::hayro_syntax::object::{Dict, Name};
use hayro::hayro_interpret::hayro_syntax::{DecryptionError, LoadPdfError, Pdf};
use hayro::hayro_interpret::{InterpreterSettings, RenderContent, TransformExt};
use hayro::kurbo::Affine;
use hayro::vello_cpu::{self, Pixmap, RasterizerSettings, RenderContext, TargetInit};
use hayro::{RenderCache, RenderSettings, render_into};
use jni::JNIEnv;
use jni::objects::{JClass, JFloatArray, JIntArray, JString};
use jni::sys::{jboolean, jint, jlong};
use skia_safe::{AlphaType, ColorType, Data, ImageInfo, images};

use super::{IAE, bitmap, throw};

const IOE: &str = "java/io/IOException";
const SECURITY: &str = "java/lang/SecurityException";

/// `nOpen(fd, password)`: the document in `fd` (read whole from offset 0; the descriptor stays
/// the caller's), or 0 with AOSP's exception pending.
pub(super) extern "system" fn open<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: jint,
    password: JString<'l>,
) -> jlong {
    let password: String = if password.is_null() {
        String::new()
    } else {
        match env.get_string(&password) {
            Ok(s) => s.into(),
            Err(_) => return 0,
        }
    };
    let Some(data) = read_fd(fd) else {
        throw(&mut env, IAE, "file descriptor not seekable");
        return 0;
    };
    match Pdf::new_with_password(data, &password) {
        Ok(pdf) => Box::into_raw(Box::new(pdf)) as jlong,
        Err(LoadPdfError::Decryption(DecryptionError::PasswordProtected)) => {
            throw(
                &mut env,
                SECURITY,
                "password required or incorrect password",
            );
            0
        }
        Err(LoadPdfError::Decryption(DecryptionError::UnsupportedAlgorithm)) => {
            throw(&mut env, SECURITY, "unsupported security scheme");
            0
        }
        Err(_) => {
            throw(&mut env, IOE, "file not in PDF format or corrupted");
            0
        }
    }
}

/// The whole file behind `fd`, read by offset (the descriptor's position is left alone);
/// `None` if it can't be read that way (a pipe or socket).
fn read_fd(fd: jint) -> Option<Vec<u8>> {
    // SAFETY: the Java caller keeps the ParcelFileDescriptor open for this call.
    let file = File::from(
        unsafe { BorrowedFd::borrow_raw(fd) }
            .try_clone_to_owned()
            .ok()?,
    );
    let len = file.metadata().ok()?.len();
    let mut data = vec![0; usize::try_from(len).ok()?];
    file.read_exact_at(&mut data, 0).ok()?;
    Some(data)
}

/// Borrows the document behind a handle.
///
/// # Safety
/// `h` must be a live handle from [`open`] (the Java renderer holds it until `nClose`).
unsafe fn doc<'a>(h: jlong) -> &'a Pdf {
    // SAFETY: per the contract.
    unsafe { &*(h as *const Pdf) }
}

pub(super) extern "system" fn close(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: Java clears its handle before this call, so it is freed once.
        drop(unsafe { Box::from_raw(h as *mut Pdf) });
    }
}

/// `nInfo(doc, out)`: page count, `shouldScaleForPrinting`, form type (`PDF_FORM_TYPE_*`) and
/// linearization (`DOCUMENT_LINEARIZED_TYPE_*`) into `out[0..4]`.
pub(super) extern "system" fn info<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    out: JIntArray<'l>,
) {
    // SAFETY: Java passes its live handle.
    let pdf = unsafe { doc(h) };
    let catalog: Option<Dict> = pdf.xref().get(pdf.xref().root_id());
    let catalog = catalog.unwrap_or_else(Dict::empty);
    // PDF 32000 12.2: PrintScaling /None asks for no scaling; anything else (or absent) scales.
    let scale = catalog
        .get::<Dict>(b"ViewerPreferences")
        .and_then(|p| p.get::<Name>(b"PrintScaling"))
        .is_none_or(|n| n.as_str() != "None");
    // As pdfium's FPDF_GetFormType: XFA forms win over AcroForm fields.
    let form = match catalog.get::<Dict>(b"AcroForm") {
        Some(f) if f.contains_key(b"XFA") => {
            if catalog.get::<bool>(b"NeedsRendering") == Some(true) {
                2
            } else {
                3
            }
        }
        Some(_) => 1,
        None => 0,
    };
    // A linearized file starts with its linearization dictionary (PDF 32000 Annex F).
    let head = &pdf.data().as_ref()[..pdf.data().as_ref().len().min(1024)];
    let linearized = head.windows(11).any(|w| w == b"/Linearized") as jint;
    let values = [pdf.pages().len() as jint, scale as jint, form, linearized];
    let _ = env.set_int_array_region(&out, 0, &values);
}

/// `nPageSize(doc, index, out)`: the page's width and height in points (rotation applied),
/// truncated as pdfium's.
pub(super) extern "system" fn page_size<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    index: jint,
    out: JIntArray<'l>,
) {
    // SAFETY: Java passes its live handle.
    let pdf = unsafe { doc(h) };
    let (w, hgt) = pdf.pages()[index as usize].render_dimensions();
    let _ = env.set_int_array_region(&out, 0, &[w as jint, hgt as jint]);
}

/// `nRender(doc, index, width, height, matrix, annotations, print)`: page `index` drawn into a
/// transparent `width`×`height` pixmap through `matrix` (Android `Matrix.getValues` order, in
/// pixmap coordinates, from page points with a top-left origin). Returns a `Box<Pixmap>`
/// handle for [`composite`], or 0 if the size is out of range.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn render<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    index: jint,
    width: jint,
    height: jint,
    matrix: JFloatArray<'l>,
    annotations: jboolean,
    print: jboolean,
) -> jlong {
    let (Ok(w), Ok(hgt)) = (u16::try_from(width), u16::try_from(height)) else {
        return 0;
    };
    let mut m = [0f32; 9];
    if env.get_float_array_region(&matrix, 0, &mut m).is_err() {
        return 0;
    }
    // SAFETY: Java passes its live handle.
    let pdf = unsafe { doc(h) };
    let page = &pdf.pages()[index as usize];
    let user = Affine::new([m[0], m[3], m[1], m[4], m[2], m[5]].map(f64::from));
    let transform = user * page.initial_transform(true).to_kurbo();
    let mut content = RenderContent::PAGE;
    if annotations != 0 {
        content |= RenderContent::ANNOTATIONS;
    }
    let interpreter = InterpreterSettings {
        render_content: content,
        ..Default::default()
    };
    let settings = RenderSettings {
        hinting: print == 0,
        ..Default::default()
    };
    // ponytail: font and glyph caches live for one render; keep one per document (it borrows
    // the Pdf, so the handle would need a self-referential pair) if multi-page views show
    // font parsing in profiles.
    let cache = RenderCache::new();
    // The calling thread renders, as pdfium does on Android.
    let mut ctx = RenderContext::new_with(
        w,
        hgt,
        vello_cpu::RenderSettings {
            num_threads: 0,
            ..Default::default()
        },
    );
    render_into(page, &cache, &interpreter, &settings, &mut ctx, transform);
    ctx.flush();
    let mut pixmap = Pixmap::new(w, hgt);
    ctx.render_with(
        &mut pixmap,
        &mut vello_cpu::Resources::default(),
        RasterizerSettings {
            target_init: TargetInit::Clear(vello_cpu::color::palette::css::TRANSPARENT),
            ..Default::default()
        },
    );
    Box::into_raw(Box::new(pixmap)) as jlong
}

/// `nComposite(pixmap, bitmap, x, y)`: draws a [`render`] pixmap over the bitmap with its
/// top-left at (`x`, `y`), then frees the pixmap. Called under `DisplayList.HANDLE_LOCK`.
pub(super) extern "system" fn composite(
    _: JNIEnv,
    _: JClass,
    p: jlong,
    b: jlong,
    x: jint,
    y: jint,
) {
    if p == 0 {
        return;
    }
    // SAFETY: `p` came from `render` and Java hands it here exactly once.
    let pixmap = unsafe { Box::from_raw(p as *mut Pixmap) };
    if b == 0 {
        return;
    }
    let info = ImageInfo::new(
        (pixmap.width() as i32, pixmap.height() as i32),
        ColorType::RGBA8888,
        AlphaType::Premul,
        None,
    );
    let row = pixmap.width() as usize * 4;
    let data = Data::new_copy(pixmap.data_as_u8_slice());
    let Some(image) = images::raster_from_data(&info, data, row) else {
        return;
    };
    // SAFETY: Java holds HANDLE_LOCK with a non-recycled bitmap's handle.
    let target = unsafe { bitmap::from_handle(b) };
    target.draw(|c| {
        c.draw_image(&image, (x as f32, y as f32), None);
    });
}
