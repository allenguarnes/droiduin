//! `android.graphics.pdf.PdfDocument` through Skia's PDF backend, as AOSP: each finished page
//! is a Skia picture recorded from its display list (`DisplayList.recordPicture`), and
//! `writeTo` draws every page's picture into one PDF document in a single call.

use std::ptr::null_mut;

use jni::JNIEnv;
use jni::objects::{JClass, JIntArray, JLongArray};
use jni::sys::{jbyteArray, jint, jlong};
use skia_safe::{Picture, Rect};

use super::{IAE, throw};

/// `PdfDocument.nWrite(pictures, pages)`: the PDF of `pictures` (picture handles), page `i`
/// sized `pages[6i..6i + 2]` with its content rect (l, t, r, b) at `pages[6i + 2..6i + 6]`.
pub(super) extern "system" fn write<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    pictures: JLongArray<'l>,
    pages: JIntArray<'l>,
) -> jbyteArray {
    let Ok(n) = env.get_array_length(&pictures) else {
        return null_mut();
    };
    let mut handles = vec![0 as jlong; n as usize];
    let mut geometry = vec![0 as jint; 6 * n as usize];
    if env
        .get_long_array_region(&pictures, 0, &mut handles)
        .is_err()
        || env.get_int_array_region(&pages, 0, &mut geometry).is_err()
    {
        return null_mut();
    }
    if handles.contains(&0) {
        throw(&mut env, IAE, "freed page");
        return null_mut();
    }
    let mut out = Vec::new();
    {
        let mut doc = skia_safe::pdf::new_document(&mut out, None);
        for (&h, g) in handles.iter().zip(geometry.as_chunks::<6>().0) {
            let content = Rect::new(g[2] as f32, g[3] as f32, g[4] as f32, g[5] as f32);
            let mut page = doc.begin_page((g[0] as f32, g[1] as f32), Some(&content));
            // SAFETY: a non-zero handle is a live `Box<Picture>` from `nRecordPicture`, which
            // the Java document frees only on close, after this call.
            let picture = unsafe { &*(h as *const Picture) };
            page.canvas().draw_picture(picture, None, None);
            doc = page.end_page();
        }
        doc.close();
    }
    env.byte_array_from_slice(&out)
        .map_or(null_mut(), |a| a.into_raw())
}
