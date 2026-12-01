//! The GLES overloads `tools/glgen` leaves out (strings out, `String[]` in, a mapped buffer
//! out, prototypes AOSP wrote by hand) and `GLUtils`' Bitmap uploads.

use std::ffi::{CStr, c_char, c_void};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JIntArray, JObject, JObjectArray, JString},
    sys::{jint, jlong, jobject, jstring},
};
use skia_safe::{AlphaType, ColorType, ISize, ImageInfo, image::CachingHint};

use super::{
    Proc,
    args::{self, Env},
    desktop_es1,
};
use crate::natives::graphics::bitmap;

const GL_INFO_LOG_LENGTH: u32 = 0x8B84;
const GL_SHADER_SOURCE_LENGTH: u32 = 0x8B88;
const GL_ACTIVE_UNIFORM_MAX_LENGTH: u32 = 0x8B87;
const GL_ACTIVE_ATTRIBUTE_MAX_LENGTH: u32 = 0x8B8A;
const GL_ALPHA: i32 = 0x1906;
const GL_RGBA: i32 = 0x1908;
const GL_UNSIGNED_BYTE: i32 = 0x1401;

type GetIv = unsafe extern "C" fn(u32, u32, *mut i32);
type GetLog = unsafe extern "C" fn(u32, i32, *mut i32, *mut c_char);
type GetActive = unsafe extern "C" fn(u32, u32, i32, *mut i32, *mut i32, *mut u32, *mut c_char);

static GET_SHADERIV: Proc = Proc::new(c"glGetShaderiv");
static GET_PROGRAMIV: Proc = Proc::new(c"glGetProgramiv");
static GET_PIPELINEIV: Proc = Proc::new(c"glGetProgramPipelineiv");
static GET_ACTIVE_ATTRIB: Proc = Proc::new(c"glGetActiveAttrib");
static GET_ACTIVE_UNIFORM: Proc = Proc::new(c"glGetActiveUniform");

fn raw(env: &JNIEnv) -> Env {
    env.get_raw()
}

/// Natives of `class` (a `GLES*` class) implemented here.
pub(super) fn natives(class: &str) -> Vec<NativeMethod> {
    let m = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    match class {
        "android/opengl/GLES10" => vec![m(
            "glGetString",
            "(I)Ljava/lang/String;",
            get_string as *mut c_void,
        )],
        "android/opengl/GLES20" => vec![
            m(
                "glGetString",
                "(I)Ljava/lang/String;",
                get_string as *mut c_void,
            ),
            m(
                "glShaderSource",
                "(ILjava/lang/String;)V",
                shader_source as *mut c_void,
            ),
            m(
                "glGetShaderInfoLog",
                "(I)Ljava/lang/String;",
                shader_log as *mut c_void,
            ),
            m(
                "glGetProgramInfoLog",
                "(I)Ljava/lang/String;",
                program_log as *mut c_void,
            ),
            m(
                "glGetShaderSource",
                "(I)Ljava/lang/String;",
                shader_text as *mut c_void,
            ),
            m(
                "glGetActiveAttrib",
                "(II[II[II)Ljava/lang/String;",
                attrib_a as *mut c_void,
            ),
            m(
                "glGetActiveAttrib",
                "(IILjava/nio/IntBuffer;Ljava/nio/IntBuffer;)Ljava/lang/String;",
                attrib_b as *mut c_void,
            ),
            m(
                "glGetActiveUniform",
                "(II[II[II)Ljava/lang/String;",
                uniform_a as *mut c_void,
            ),
            m(
                "glGetActiveUniform",
                "(IILjava/nio/IntBuffer;Ljava/nio/IntBuffer;)Ljava/lang/String;",
                uniform_b as *mut c_void,
            ),
        ],
        "android/opengl/GLES30" => vec![
            m(
                "glGetStringi",
                "(II)Ljava/lang/String;",
                get_stringi as *mut c_void,
            ),
            m(
                "glMapBufferRange",
                "(IIII)Ljava/nio/Buffer;",
                map_buffer_range as *mut c_void,
            ),
            m(
                "glTransformFeedbackVaryings",
                "(I[Ljava/lang/String;I)V",
                feedback_varyings as *mut c_void,
            ),
        ],
        "android/opengl/GLES31" => vec![
            m(
                "glDrawElementsIndirect",
                "(IIJ)V",
                draw_elements_indirect as *mut c_void,
            ),
            m(
                "glGetProgramPipelineInfoLog",
                "(I)Ljava/lang/String;",
                pipeline_log as *mut c_void,
            ),
        ],
        _ => Vec::new(),
    }
}

/// A Java string from driver bytes (ASCII in practice), or null.
fn string(env: &mut JNIEnv, bytes: &[u8]) -> jstring {
    let s = String::from_utf8_lossy(bytes);
    env.new_string(s)
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

fn c_string(env: &mut JNIEnv, p: *const u8) -> jstring {
    if p.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: a NUL-terminated string owned by the driver.
    let s = unsafe { CStr::from_ptr(p.cast()) };
    string(env, s.to_bytes())
}

extern "system" fn get_string(mut env: JNIEnv, _: JClass, name: jint) -> jstring {
    static F: Proc = Proc::new(c"glGetString");
    // SAFETY: the C signature of glGetString.
    let Some(f) = (unsafe { F.get::<unsafe extern "C" fn(u32) -> *const u8>(raw(&env)) }) else {
        return std::ptr::null_mut();
    };
    if let Some(s) = desktop_es1::string(f, name as u32) {
        return string(&mut env, s.to_bytes());
    }
    // SAFETY: plain GL call.
    let p = unsafe { f(name as u32) };
    c_string(&mut env, p)
}

extern "system" fn get_stringi(mut env: JNIEnv, _: JClass, name: jint, index: jint) -> jstring {
    static F: Proc = Proc::new(c"glGetStringi");
    // SAFETY: the C signature of glGetStringi.
    let Some(f) = (unsafe { F.get::<unsafe extern "C" fn(u32, u32) -> *const u8>(raw(&env)) })
    else {
        return std::ptr::null_mut();
    };
    // SAFETY: plain GL call.
    let p = unsafe { f(name as u32, index as u32) };
    c_string(&mut env, p)
}

extern "system" fn shader_source(env: JNIEnv, _: JClass, shader: jint, source: JString) {
    static F: Proc = Proc::new(c"glShaderSource");
    let env = raw(&env);
    type ShaderSource = unsafe extern "C" fn(u32, i32, *const *const c_char, *const i32);
    // SAFETY: the C signature of glShaderSource; `env` is this thread's JNIEnv.
    let Some(f) = (unsafe { F.get::<ShaderSource>(env) }) else {
        return;
    };
    // SAFETY: `source` is a local String reference of this call.
    let Some(mut text) = (unsafe { args::Utf::new(env, source.as_raw(), "string") }) else {
        return;
    };
    let p = text.ptr().cast_const().cast::<c_char>();
    // SAFETY: one NUL-terminated string, alive until `text` drops.
    unsafe { f(shader as u32, 1, &p, std::ptr::null()) };
}

/// A log or source string: its length from `getiv(object, pname)`, its text from `get`.
fn object_text(env: &mut JNIEnv, object: jint, getiv: &Proc, pname: u32, get: &Proc) -> jstring {
    let e = raw(env);
    // SAFETY: the C signatures of the glGet*iv and glGet*InfoLog/Source families.
    let (Some(iv), Some(log)) = (unsafe { getiv.get::<GetIv>(e) }, unsafe {
        get.get::<GetLog>(e)
    }) else {
        return std::ptr::null_mut();
    };
    let mut len = 0;
    // SAFETY: one out-param.
    unsafe { iv(object as u32, pname, &mut len) };
    if len <= 0 {
        return string(env, b"");
    }
    let mut buf = vec![0u8; len as usize];
    let mut written = 0;
    // SAFETY: `buf` holds `len` bytes.
    unsafe { log(object as u32, len, &mut written, buf.as_mut_ptr().cast()) };
    buf.truncate((written.max(0) as usize).min(buf.len()));
    string(env, &buf)
}

extern "system" fn shader_log(mut env: JNIEnv, _: JClass, shader: jint) -> jstring {
    static F: Proc = Proc::new(c"glGetShaderInfoLog");
    object_text(&mut env, shader, &GET_SHADERIV, GL_INFO_LOG_LENGTH, &F)
}

extern "system" fn program_log(mut env: JNIEnv, _: JClass, program: jint) -> jstring {
    static F: Proc = Proc::new(c"glGetProgramInfoLog");
    object_text(&mut env, program, &GET_PROGRAMIV, GL_INFO_LOG_LENGTH, &F)
}

extern "system" fn pipeline_log(mut env: JNIEnv, _: JClass, pipeline: jint) -> jstring {
    static F: Proc = Proc::new(c"glGetProgramPipelineInfoLog");
    object_text(&mut env, pipeline, &GET_PIPELINEIV, GL_INFO_LOG_LENGTH, &F)
}

extern "system" fn shader_text(mut env: JNIEnv, _: JClass, shader: jint) -> jstring {
    static F: Proc = Proc::new(c"glGetShaderSource");
    object_text(&mut env, shader, &GET_SHADERIV, GL_SHADER_SOURCE_LENGTH, &F)
}

/// `glGetActiveAttrib`/`Uniform` returning the name, with `size` and `type` written to the
/// already checked `size`/`ty` memory.
fn active(
    env: &mut JNIEnv,
    get: &Proc,
    max_len: u32,
    program: jint,
    index: jint,
    size: Option<args::Mem>,
    ty: Option<args::Mem>,
) -> jstring {
    let e = raw(env);
    let (Some(size), Some(ty)) = (size, ty) else {
        return std::ptr::null_mut();
    };
    // SAFETY: `e` is this thread's JNIEnv, with no pin held.
    let checked = unsafe {
        size.check(e, 4, c"java/lang/IllegalArgumentException")
            && ty.check(e, 4, c"java/lang/IllegalArgumentException")
    };
    // SAFETY: the C signatures of glGetProgramiv and glGetActive*.
    let (true, Some(iv), Some(f)) = (checked, unsafe { GET_PROGRAMIV.get::<GetIv>(e) }, unsafe {
        get.get::<GetActive>(e)
    }) else {
        return std::ptr::null_mut();
    };
    let mut len = 0;
    // SAFETY: one out-param.
    unsafe { iv(program as u32, max_len, &mut len) };
    let mut name = vec![0u8; len.max(1) as usize];
    let mut written = 0;
    {
        // SAFETY: no JNI calls until the pins drop at the end of this block.
        let (mut size, mut ty) = unsafe { (size.pin(e, true), ty.pin(e, true)) };
        // SAFETY: `name` holds `len` bytes; size and type hold one element each.
        unsafe {
            f(
                program as u32,
                index as u32,
                name.len() as i32,
                &mut written,
                size.ptr().cast(),
                ty.ptr().cast(),
                name.as_mut_ptr().cast(),
            )
        };
    }
    name.truncate((written.max(0) as usize).min(name.len()));
    string(env, &name)
}

#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
fn active_arrays(
    env: &mut JNIEnv,
    get: &Proc,
    max_len: u32,
    program: jint,
    index: jint,
    size: JIntArray,
    size_off: jint,
    ty: JIntArray,
    ty_off: jint,
) -> jstring {
    let e = raw(env);
    // SAFETY: local array references of this call.
    let (s, t) = unsafe {
        (
            args::array(e, size.as_raw(), size_off, 4, "size", false),
            args::array(e, ty.as_raw(), ty_off, 4, "type", false),
        )
    };
    active(env, get, max_len, program, index, s, t)
}

fn active_buffers(
    env: &mut JNIEnv,
    get: &Proc,
    max_len: u32,
    program: jint,
    index: jint,
    size: JObject,
    ty: JObject,
) -> jstring {
    let e = raw(env);
    // SAFETY: local buffer references of this call.
    let (s, t) = unsafe {
        (
            args::buffer(e, size.as_raw(), "size", false, false),
            args::buffer(e, ty.as_raw(), "type", false, false),
        )
    };
    active(env, get, max_len, program, index, s, t)
}

#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn attrib_a(
    mut env: JNIEnv,
    _: JClass,
    program: jint,
    index: jint,
    size: JIntArray,
    size_off: jint,
    ty: JIntArray,
    ty_off: jint,
) -> jstring {
    let max = GL_ACTIVE_ATTRIBUTE_MAX_LENGTH;
    let g = &GET_ACTIVE_ATTRIB;
    active_arrays(&mut env, g, max, program, index, size, size_off, ty, ty_off)
}

extern "system" fn attrib_b(
    mut env: JNIEnv,
    _: JClass,
    program: jint,
    index: jint,
    size: JObject,
    ty: JObject,
) -> jstring {
    let max = GL_ACTIVE_ATTRIBUTE_MAX_LENGTH;
    active_buffers(&mut env, &GET_ACTIVE_ATTRIB, max, program, index, size, ty)
}

#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn uniform_a(
    mut env: JNIEnv,
    _: JClass,
    program: jint,
    index: jint,
    size: JIntArray,
    size_off: jint,
    ty: JIntArray,
    ty_off: jint,
) -> jstring {
    let max = GL_ACTIVE_UNIFORM_MAX_LENGTH;
    let g = &GET_ACTIVE_UNIFORM;
    active_arrays(&mut env, g, max, program, index, size, size_off, ty, ty_off)
}

extern "system" fn uniform_b(
    mut env: JNIEnv,
    _: JClass,
    program: jint,
    index: jint,
    size: JObject,
    ty: JObject,
) -> jstring {
    let max = GL_ACTIVE_UNIFORM_MAX_LENGTH;
    active_buffers(&mut env, &GET_ACTIVE_UNIFORM, max, program, index, size, ty)
}

/// A direct `ByteBuffer` over the mapped range, or null when the mapping fails.
extern "system" fn map_buffer_range(
    mut env: JNIEnv,
    _: JClass,
    target: jint,
    offset: jint,
    length: jint,
    access: jint,
) -> jobject {
    static F: Proc = Proc::new(c"glMapBufferRange");
    type Map = unsafe extern "C" fn(u32, isize, isize, u32) -> *mut c_void;
    // SAFETY: the C signature of glMapBufferRange.
    let Some(f) = (unsafe { F.get::<Map>(raw(&env)) }) else {
        return std::ptr::null_mut();
    };
    // SAFETY: plain GL call.
    let p = unsafe {
        f(
            target as u32,
            offset as isize,
            length as isize,
            access as u32,
        )
    };
    if p.is_null() || length <= 0 {
        return std::ptr::null_mut();
    }
    // SAFETY: the mapping stays valid until glUnmapBuffer, as on Android.
    unsafe { env.new_direct_byte_buffer(p.cast(), length as usize) }
        .map_or(std::ptr::null_mut(), |b| b.into_raw())
}

extern "system" fn feedback_varyings(
    mut env: JNIEnv,
    _: JClass,
    program: jint,
    varyings: JObjectArray,
    mode: jint,
) {
    static F: Proc = Proc::new(c"glTransformFeedbackVaryings");
    type Varyings = unsafe extern "C" fn(u32, i32, *const *const c_char, u32);
    // SAFETY: the C signature of glTransformFeedbackVaryings.
    let Some(f) = (unsafe { F.get::<Varyings>(raw(&env)) }) else {
        return;
    };
    let n = env.get_array_length(&varyings).unwrap_or(0);
    let mut names = Vec::with_capacity(n as usize);
    for i in 0..n {
        let s = env
            .get_object_array_element(&varyings, i)
            .map(JString::from)
            .ok()
            .and_then(|s| env.get_string(&s).ok().map(String::from));
        match s.and_then(|s| std::ffi::CString::new(s).ok()) {
            Some(c) => names.push(c),
            None => {
                let _ = env.throw_new("java/lang/IllegalArgumentException", "null varying");
                return;
            }
        }
    }
    let ptrs: Vec<*const c_char> = names.iter().map(|c| c.as_ptr()).collect();
    // SAFETY: `n` NUL-terminated strings alive for the call.
    unsafe { f(program as u32, n, ptrs.as_ptr(), mode as u32) };
}

extern "system" fn draw_elements_indirect(
    env: JNIEnv,
    _: JClass,
    mode: jint,
    ty: jint,
    indirect: jlong,
) {
    static F: Proc = Proc::new(c"glDrawElementsIndirect");
    // SAFETY: the C signature of glDrawElementsIndirect.
    let Some(f) = (unsafe { F.get::<unsafe extern "C" fn(u32, u32, *const c_void)>(raw(&env)) })
    else {
        return;
    };
    // SAFETY: `indirect` is an offset into the bound GL_DRAW_INDIRECT_BUFFER.
    unsafe { f(mode as u32, ty as u32, indirect as isize as *const c_void) };
}

// ---- GLUtils ----

pub(super) fn register_glutils(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("android/opengl/GLUtils") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nTexImage2D".into(),
                sig: "(IIIJII)I".into(),
                fn_ptr: tex_image_2d as *mut c_void,
            },
            NativeMethod {
                name: "nTexSubImage2D".into(),
                sig: "(IIIIJII)I".into(),
                fn_ptr: tex_sub_image_2d as *mut c_void,
            },
        ],
    )
}

/// The bitmap's pixels as `format` (`GL_RGBA`: premultiplied RGBA8888, as Android uploads
/// them; `GL_ALPHA`: A8), with its size.
fn upload_pixels(handle: jlong, format: i32) -> Option<(Vec<u8>, i32, i32)> {
    if handle == 0 {
        return None;
    }
    // A HARDWARE bitmap read back from the GPU, as AOSP's GLUtils reads it.
    // SAFETY: the Java side passes a live handle under the bitmap handle lock.
    let image = unsafe { bitmap::from_handle(handle) }.cpu_image()?;
    let (w, h) = (image.width(), image.height());
    let (ct, bpp) = match format {
        GL_ALPHA => (ColorType::Alpha8, 1),
        _ => (ColorType::RGBA8888, 4),
    };
    let info = ImageInfo::new(ISize::new(w, h), ct, AlphaType::Premul, None);
    let row = w as usize * bpp;
    let mut px = vec![0u8; row * h as usize];
    image
        .read_pixels(&info, &mut px, row, (0, 0), CachingHint::Allow)
        .then_some((px, w, h))
}

/// Unpack alignment that fits tightly packed rows of `row` bytes.
fn alignment(row: usize) -> i32 {
    if row.is_multiple_of(4) { 4 } else { 1 }
}

static PIXEL_STOREI: Proc = Proc::new(c"glPixelStorei");
const GL_UNPACK_ALIGNMENT: u32 = 0x0CF5;

/// `GLUtils.texImage2D`: 0, or -1 for a bitmap or type it can't upload.
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn tex_image_2d(
    env: JNIEnv,
    _: JClass,
    target: jint,
    level: jint,
    internal: jint,
    handle: jlong,
    ty: jint,
    border: jint,
) -> jint {
    static F: Proc = Proc::new(c"glTexImage2D");
    type TexImage = unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void);
    if ty != -1 && ty != GL_UNSIGNED_BYTE {
        return -1;
    }
    let format = if internal == GL_ALPHA {
        GL_ALPHA
    } else {
        GL_RGBA
    };
    let internal = if internal == -1 { format } else { internal };
    let Some((px, w, h)) = upload_pixels(handle, format) else {
        return -1;
    };
    let e = raw(&env);
    // SAFETY: the C signatures of glTexImage2D and glPixelStorei.
    let (Some(f), Some(store)) = (unsafe { F.get::<TexImage>(e) }, unsafe {
        PIXEL_STOREI.get::<unsafe extern "C" fn(u32, i32)>(e)
    }) else {
        return -1;
    };
    let bpp = if format == GL_ALPHA { 1 } else { 4 };
    // SAFETY: `px` holds `w * h` tightly packed pixels of `format`.
    unsafe {
        store(GL_UNPACK_ALIGNMENT, alignment(w as usize * bpp));
        f(
            target as u32,
            level,
            internal,
            w,
            h,
            border,
            format as u32,
            GL_UNSIGNED_BYTE as u32,
            px.as_ptr().cast(),
        );
    }
    0
}

/// `GLUtils.texSubImage2D`: 0, or -1 for a bitmap or type it can't upload.
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn tex_sub_image_2d(
    env: JNIEnv,
    _: JClass,
    target: jint,
    level: jint,
    x: jint,
    y: jint,
    handle: jlong,
    format: jint,
    ty: jint,
) -> jint {
    static F: Proc = Proc::new(c"glTexSubImage2D");
    type TexSub = unsafe extern "C" fn(u32, i32, i32, i32, i32, i32, u32, u32, *const c_void);
    if ty != -1 && ty != GL_UNSIGNED_BYTE {
        return -1;
    }
    let format = if format == GL_ALPHA {
        GL_ALPHA
    } else {
        GL_RGBA
    };
    let Some((px, w, h)) = upload_pixels(handle, format) else {
        return -1;
    };
    let e = raw(&env);
    // SAFETY: the C signatures of glTexSubImage2D and glPixelStorei.
    let (Some(f), Some(store)) = (unsafe { F.get::<TexSub>(e) }, unsafe {
        PIXEL_STOREI.get::<unsafe extern "C" fn(u32, i32)>(e)
    }) else {
        return -1;
    };
    let bpp = if format == GL_ALPHA { 1 } else { 4 };
    // SAFETY: `px` holds `w * h` tightly packed pixels of `format`.
    unsafe {
        store(GL_UNPACK_ALIGNMENT, alignment(w as usize * bpp));
        f(
            target as u32,
            level,
            x,
            y,
            w,
            h,
            format as u32,
            GL_UNSIGNED_BYTE as u32,
            px.as_ptr().cast(),
        );
    }
    0
}
