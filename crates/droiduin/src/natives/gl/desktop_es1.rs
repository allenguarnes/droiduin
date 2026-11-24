//! OpenGL ES 1.1 on a desktop OpenGL compatibility-profile context, for hosts whose EGL has
//! no ES 1 contexts (Mesa built without GLES 1, as Arch ships it). The EGL side creates the
//! desktop context when the ES 1 one fails and calls [`activate`]; from then on, GLES 1
//! entry points the desktop API lacks resolve here instead of to the driver.
//!
//! Desktop GL compat already has nearly all of ES 1.1 under the same names and enums
//! (matrices, lighting, texture environments, client arrays). What it lacks:
//! - `OES_fixed_point` (`glOrthox`, `glColor4x`, ...): converted to the float calls. Values
//!   that are enums or booleans pass unscaled, as ES 1.1 section 2.1.2 and the fixed-point
//!   `glGet*` rules say.
//! - `OES_single_precision` (`glOrthof`, `glFrustumf`, `glClipPlanef`, ...): the double
//!   precision calls. `glClearDepthf` and `glDepthRangef` are shared with ES 2, so they stay
//!   the driver's (desktop GL has them through `ARB_ES2_compatibility`).
//! - `OES`-suffixed extension names whose desktop core functions take the same arguments
//!   (framebuffer objects, blend equations, texture coordinate generation): renamed.
//!
//! ES 1 entry points with no desktop counterpart here (`OES_draw_texture`,
//! `OES_matrix_palette`, `OES_point_size_array`, `OES_query_matrix`) resolve to nothing, so
//! calls throw; [`extensions`] leaves them out. `GL_FIXED` and `GL_BYTE` client arrays, and
//! paletted compressed textures, are not emulated: the desktop driver rejects them.
//!
//! `glGetString` reports an ES 1.1 version and the ES 1 extensions that work ([`string`]).
//!
//! Spec: OpenGL ES 1.1.12 (sections 2.1.2, 6.1.2), OES_fixed_point, OES_single_precision,
//! OES_framebuffer_object, OES_texture_cube_map.
// The shims are named after the GL functions they stand in for.
#![allow(non_snake_case)]

use std::{
    ffi::{CStr, CString, c_void},
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};

use super::Proc;

static ACTIVE: AtomicBool = AtomicBool::new(false);

/// Routes GLES 1 entry points through this module from now on: a desktop GL context is
/// standing in for an ES 1 one. Called before that context is first made current.
pub(in crate::natives) fn activate() {
    ACTIVE.store(true, Ordering::Release);
}

/// What `name` resolves to while emulating: `Some(null)` for an ES 1 entry point that is
/// not emulated, `None` for one the driver has (shared with ES 2, or with desktop GL).
pub(super) fn substitute(name: &CStr) -> Option<*mut c_void> {
    if !ACTIVE.load(Ordering::Acquire) {
        return None;
    }
    let name = name.to_bytes();
    if let Some(&(_, desktop)) = RENAMED.iter().find(|(es, _)| *es == name) {
        return Some(super::resolve(desktop));
    }
    let name = name.strip_suffix(b"OES").unwrap_or(name);
    if let Some(&(_, f)) = SHIMS.iter().find(|(es, _)| *es == name) {
        return Some(f);
    }
    UNSUPPORTED.contains(&name).then_some(std::ptr::null_mut())
}

/// `OES` extension functions that are desktop core functions under another name.
const RENAMED: [(&[u8], &CStr); 26] = [
    (b"glBindFramebufferOES", c"glBindFramebuffer"),
    (b"glBindRenderbufferOES", c"glBindRenderbuffer"),
    (b"glCheckFramebufferStatusOES", c"glCheckFramebufferStatus"),
    (b"glDeleteFramebuffersOES", c"glDeleteFramebuffers"),
    (b"glDeleteRenderbuffersOES", c"glDeleteRenderbuffers"),
    (
        b"glFramebufferRenderbufferOES",
        c"glFramebufferRenderbuffer",
    ),
    (b"glFramebufferTexture2DOES", c"glFramebufferTexture2D"),
    (b"glGenFramebuffersOES", c"glGenFramebuffers"),
    (b"glGenRenderbuffersOES", c"glGenRenderbuffers"),
    (b"glGenerateMipmapOES", c"glGenerateMipmap"),
    (
        b"glGetFramebufferAttachmentParameterivOES",
        c"glGetFramebufferAttachmentParameteriv",
    ),
    (
        b"glGetRenderbufferParameterivOES",
        c"glGetRenderbufferParameteriv",
    ),
    (b"glIsFramebufferOES", c"glIsFramebuffer"),
    (b"glIsRenderbufferOES", c"glIsRenderbuffer"),
    (b"glRenderbufferStorageOES", c"glRenderbufferStorage"),
    (b"glBlendEquationOES", c"glBlendEquation"),
    (b"glBlendEquationSeparateOES", c"glBlendEquationSeparate"),
    (b"glBlendFuncSeparateOES", c"glBlendFuncSeparate"),
    (b"glTexGenfOES", c"glTexGenf"),
    (b"glTexGenfvOES", c"glTexGenfv"),
    (b"glTexGeniOES", c"glTexGeni"),
    (b"glTexGenivOES", c"glTexGeniv"),
    (b"glGetTexGenfvOES", c"glGetTexGenfv"),
    (b"glGetTexGenivOES", c"glGetTexGeniv"),
    (b"glClearDepthfOES", c"glClearDepthf"),
    (b"glDepthRangefOES", c"glDepthRangef"),
];

/// ES 1 entry points (without an `OES` suffix) that are not emulated.
const UNSUPPORTED: [&[u8]; 14] = [
    b"glDrawTexf",
    b"glDrawTexfv",
    b"glDrawTexi",
    b"glDrawTexiv",
    b"glDrawTexs",
    b"glDrawTexsv",
    b"glDrawTexx",
    b"glDrawTexxv",
    b"glCurrentPaletteMatrix",
    b"glLoadPaletteFromModelViewMatrix",
    b"glMatrixIndexPointer",
    b"glWeightPointer",
    b"glPointSizePointer",
    b"glQueryMatrixx",
];

macro_rules! shims {
    ($($name:ident),* $(,)?) => {
        /// Emulated entry points by ES name (an `OES`-suffixed alias maps to the same one).
        const SHIMS: [(&[u8], *mut c_void); [$(stringify!($name)),*].len()] =
            [$((stringify!($name).as_bytes(), $name as *mut c_void)),*];
    };
}

shims![
    glAlphaFuncx,
    glClearColorx,
    glClearDepthx,
    glClipPlanef,
    glClipPlanex,
    glColor4x,
    glDepthRangex,
    glFogx,
    glFogxv,
    glFrustumf,
    glFrustumx,
    glGetClipPlanef,
    glGetClipPlanex,
    glGetFixedv,
    glGetLightxv,
    glGetMaterialxv,
    glGetTexEnvxv,
    glGetTexGenxv,
    glGetTexParameterxv,
    glLightModelx,
    glLightModelxv,
    glLightx,
    glLightxv,
    glLineWidthx,
    glLoadMatrixx,
    glMaterialx,
    glMaterialxv,
    glMultMatrixx,
    glMultiTexCoord4x,
    glNormal3x,
    glOrthof,
    glOrthox,
    glPointParameterx,
    glPointParameterxv,
    glPointSizex,
    glPolygonOffsetx,
    glRotatex,
    glSampleCoveragex,
    glScalex,
    glTexEnvx,
    glTexEnvxv,
    glTexGenx,
    glTexGenxv,
    glTexParameterx,
    glTexParameterxv,
    glTranslatex,
];

/// Calls the desktop GL function `$name` with C signature `fn($t...)`; nothing if the host
/// lacks it.
macro_rules! call {
    ($name:literal: fn($($t:ty),*) ($($arg:expr),* $(,)?)) => {{
        static F: Proc = Proc::new($name);
        // SAFETY: the named desktop GL function has this C signature.
        if let Some(f) = unsafe { F.find::<unsafe extern "C" fn($($t),*)>() } {
            // SAFETY: plain GL call; pointers are the caller's, sized for the parameter.
            unsafe { f($($arg),*) }
        }
    }};
}

/// A 16.16 fixed-point value as float.
fn fx(x: i32) -> f32 {
    x as f32 / 65536.0
}

/// A float as 16.16 fixed point (saturating).
fn to_fixed(v: f32) -> i32 {
    (v * 65536.0) as i32
}

// Enums whose parameter values are counts of components or unscaled enums.
const GL_FOG_MODE: u32 = 0x0B65;
const GL_FOG_COLOR: u32 = 0x0B66;
const GL_LIGHT_MODEL_TWO_SIDE: u32 = 0x0B52;
const GL_LIGHT_MODEL_AMBIENT: u32 = 0x0B53;
const GL_AMBIENT: u32 = 0x1200;
const GL_DIFFUSE: u32 = 0x1201;
const GL_SPECULAR: u32 = 0x1202;
const GL_POSITION: u32 = 0x1203;
const GL_SPOT_DIRECTION: u32 = 0x1204;
const GL_EMISSION: u32 = 0x1600;
const GL_AMBIENT_AND_DIFFUSE: u32 = 0x1602;
const GL_TEXTURE_ENV_COLOR: u32 = 0x2201;
const GL_RGB_SCALE: u32 = 0x8573;
const GL_ALPHA_SCALE: u32 = 0x0D1C;
const GL_POINT_DISTANCE_ATTENUATION: u32 = 0x8129;
const GL_TEXTURE_MAX_ANISOTROPY: u32 = 0x84FE;

/// Number of values of a light or material parameter.
fn light_count(pname: u32) -> usize {
    match pname {
        GL_AMBIENT
        | GL_DIFFUSE
        | GL_SPECULAR
        | GL_POSITION
        | GL_EMISSION
        | GL_AMBIENT_AND_DIFFUSE => 4,
        GL_SPOT_DIRECTION => 3,
        _ => 1,
    }
}

/// Whether a texture environment parameter's value is an enum (the mode, combiner sources
/// and operands, point sprite replacement), passed unscaled; colors and scales are fixed.
fn tex_env_is_enum(pname: u32) -> bool {
    !matches!(pname, GL_TEXTURE_ENV_COLOR | GL_RGB_SCALE | GL_ALPHA_SCALE)
}

/// `n` fixed-point values at `p` as floats.
///
/// # Safety
/// `p` points to at least `n` (at most 16) values.
unsafe fn floats(p: *const i32, n: usize) -> [f32; 16] {
    let mut v = [0.0; 16];
    for (i, out) in v.iter_mut().enumerate().take(n) {
        // SAFETY: per the contract.
        *out = fx(unsafe { *p.add(i) });
    }
    v
}

/// Writes `v` as fixed point to `p`.
///
/// # Safety
/// `p` has room for `v.len()` values.
unsafe fn put_fixed(p: *mut i32, v: &[f32]) {
    for (i, &v) in v.iter().enumerate() {
        // SAFETY: per the contract.
        unsafe { *p.add(i) = to_fixed(v) };
    }
}

/// Writes `v` to `p`, scaled to fixed point unless `unscaled`.
///
/// # Safety
/// `p` has room for `v.len()` values.
unsafe fn put_values(p: *mut i32, v: &[f32], unscaled: bool) {
    if unscaled {
        for (i, &v) in v.iter().enumerate() {
            // SAFETY: per the contract.
            unsafe { *p.add(i) = v as i32 };
        }
    } else {
        // SAFETY: per the contract.
        unsafe { put_fixed(p, v) };
    }
}

// ---- fixed point: state ----

extern "C" fn glAlphaFuncx(func: u32, r: i32) {
    call!(c"glAlphaFunc": fn(u32, f32)(func, fx(r)));
}

extern "C" fn glClearColorx(r: i32, g: i32, b: i32, a: i32) {
    call!(c"glClearColor": fn(f32, f32, f32, f32)(fx(r), fx(g), fx(b), fx(a)));
}

extern "C" fn glClearDepthx(d: i32) {
    call!(c"glClearDepth": fn(f64)(fx(d) as f64));
}

extern "C" fn glColor4x(r: i32, g: i32, b: i32, a: i32) {
    call!(c"glColor4f": fn(f32, f32, f32, f32)(fx(r), fx(g), fx(b), fx(a)));
}

extern "C" fn glDepthRangex(n: i32, f: i32) {
    call!(c"glDepthRange": fn(f64, f64)(fx(n) as f64, fx(f) as f64));
}

extern "C" fn glLineWidthx(w: i32) {
    call!(c"glLineWidth": fn(f32)(fx(w)));
}

extern "C" fn glPointSizex(s: i32) {
    call!(c"glPointSize": fn(f32)(fx(s)));
}

extern "C" fn glPolygonOffsetx(factor: i32, units: i32) {
    call!(c"glPolygonOffset": fn(f32, f32)(fx(factor), fx(units)));
}

extern "C" fn glSampleCoveragex(value: i32, invert: u8) {
    call!(c"glSampleCoverage": fn(f32, u8)(fx(value), invert));
}

extern "C" fn glNormal3x(x: i32, y: i32, z: i32) {
    call!(c"glNormal3f": fn(f32, f32, f32)(fx(x), fx(y), fx(z)));
}

extern "C" fn glMultiTexCoord4x(target: u32, s: i32, t: i32, r: i32, q: i32) {
    call!(c"glMultiTexCoord4f": fn(u32, f32, f32, f32, f32)(target, fx(s), fx(t), fx(r), fx(q)));
}

extern "C" fn glFogx(pname: u32, param: i32) {
    let v = if pname == GL_FOG_MODE {
        param as f32
    } else {
        fx(param)
    };
    call!(c"glFogf": fn(u32, f32)(pname, v));
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glFogxv(pname: u32, params: *const i32) {
    let v = match pname {
        // SAFETY: one value.
        GL_FOG_MODE => [unsafe { *params } as f32; 16],
        // SAFETY: per the contract.
        GL_FOG_COLOR => unsafe { floats(params, 4) },
        // SAFETY: per the contract.
        _ => unsafe { floats(params, 1) },
    };
    call!(c"glFogfv": fn(u32, *const f32)(pname, v.as_ptr()));
}

extern "C" fn glLightModelx(pname: u32, param: i32) {
    let v = if pname == GL_LIGHT_MODEL_TWO_SIDE {
        param as f32
    } else {
        fx(param)
    };
    call!(c"glLightModelf": fn(u32, f32)(pname, v));
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glLightModelxv(pname: u32, params: *const i32) {
    let v = match pname {
        // SAFETY: per the contract.
        GL_LIGHT_MODEL_AMBIENT => unsafe { floats(params, 4) },
        // SAFETY: one value.
        _ => [unsafe { *params } as f32; 16],
    };
    call!(c"glLightModelfv": fn(u32, *const f32)(pname, v.as_ptr()));
}

extern "C" fn glLightx(light: u32, pname: u32, param: i32) {
    call!(c"glLightf": fn(u32, u32, f32)(light, pname, fx(param)));
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glLightxv(light: u32, pname: u32, params: *const i32) {
    // SAFETY: per the contract.
    let v = unsafe { floats(params, light_count(pname)) };
    call!(c"glLightfv": fn(u32, u32, *const f32)(light, pname, v.as_ptr()));
}

extern "C" fn glMaterialx(face: u32, pname: u32, param: i32) {
    call!(c"glMaterialf": fn(u32, u32, f32)(face, pname, fx(param)));
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glMaterialxv(face: u32, pname: u32, params: *const i32) {
    // SAFETY: per the contract.
    let v = unsafe { floats(params, light_count(pname)) };
    call!(c"glMaterialfv": fn(u32, u32, *const f32)(face, pname, v.as_ptr()));
}

extern "C" fn glPointParameterx(pname: u32, param: i32) {
    call!(c"glPointParameterf": fn(u32, f32)(pname, fx(param)));
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glPointParameterxv(pname: u32, params: *const i32) {
    let n = if pname == GL_POINT_DISTANCE_ATTENUATION {
        3
    } else {
        1
    };
    // SAFETY: per the contract.
    let v = unsafe { floats(params, n) };
    call!(c"glPointParameterfv": fn(u32, *const f32)(pname, v.as_ptr()));
}

extern "C" fn glTexEnvx(target: u32, pname: u32, param: i32) {
    let v = if tex_env_is_enum(pname) {
        param as f32
    } else {
        fx(param)
    };
    call!(c"glTexEnvf": fn(u32, u32, f32)(target, pname, v));
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glTexEnvxv(target: u32, pname: u32, params: *const i32) {
    let v = match pname {
        // SAFETY: per the contract.
        GL_TEXTURE_ENV_COLOR => unsafe { floats(params, 4) },
        // SAFETY: per the contract.
        GL_RGB_SCALE | GL_ALPHA_SCALE => unsafe { floats(params, 1) },
        // SAFETY: one value.
        _ => [unsafe { *params } as f32; 16],
    };
    call!(c"glTexEnvfv": fn(u32, u32, *const f32)(target, pname, v.as_ptr()));
}

extern "C" fn glTexParameterx(target: u32, pname: u32, param: i32) {
    if pname == GL_TEXTURE_MAX_ANISOTROPY {
        call!(c"glTexParameterf": fn(u32, u32, f32)(target, pname, fx(param)));
    } else {
        call!(c"glTexParameteri": fn(u32, u32, i32)(target, pname, param));
    }
}

/// # Safety
/// `params` holds the parameter's values.
unsafe extern "C" fn glTexParameterxv(target: u32, pname: u32, params: *const i32) {
    if pname == GL_TEXTURE_MAX_ANISOTROPY {
        // SAFETY: one value.
        glTexParameterx(target, pname, unsafe { *params });
    } else {
        call!(c"glTexParameteriv": fn(u32, u32, *const i32)(target, pname, params));
    }
}

/// `OES_texture_cube_map`: the only parameter, `GL_TEXTURE_GEN_MODE`, is an enum.
extern "C" fn glTexGenx(coord: u32, pname: u32, param: i32) {
    call!(c"glTexGeni": fn(u32, u32, i32)(coord, pname, param));
}

/// # Safety
/// `params` holds one value.
unsafe extern "C" fn glTexGenxv(coord: u32, pname: u32, params: *const i32) {
    call!(c"glTexGeniv": fn(u32, u32, *const i32)(coord, pname, params));
}

// ---- fixed point and single precision: transforms ----

extern "C" fn glOrthof(l: f32, r: f32, b: f32, t: f32, n: f32, f: f32) {
    let v = [l, r, b, t, n, f].map(f64::from);
    call!(c"glOrtho": fn(f64, f64, f64, f64, f64, f64)(v[0], v[1], v[2], v[3], v[4], v[5]));
}

extern "C" fn glOrthox(l: i32, r: i32, b: i32, t: i32, n: i32, f: i32) {
    glOrthof(fx(l), fx(r), fx(b), fx(t), fx(n), fx(f));
}

extern "C" fn glFrustumf(l: f32, r: f32, b: f32, t: f32, n: f32, f: f32) {
    let v = [l, r, b, t, n, f].map(f64::from);
    call!(c"glFrustum": fn(f64, f64, f64, f64, f64, f64)(v[0], v[1], v[2], v[3], v[4], v[5]));
}

extern "C" fn glFrustumx(l: i32, r: i32, b: i32, t: i32, n: i32, f: i32) {
    glFrustumf(fx(l), fx(r), fx(b), fx(t), fx(n), fx(f));
}

extern "C" fn glRotatex(angle: i32, x: i32, y: i32, z: i32) {
    call!(c"glRotatef": fn(f32, f32, f32, f32)(fx(angle), fx(x), fx(y), fx(z)));
}

extern "C" fn glScalex(x: i32, y: i32, z: i32) {
    call!(c"glScalef": fn(f32, f32, f32)(fx(x), fx(y), fx(z)));
}

extern "C" fn glTranslatex(x: i32, y: i32, z: i32) {
    call!(c"glTranslatef": fn(f32, f32, f32)(fx(x), fx(y), fx(z)));
}

/// # Safety
/// `m` holds 16 values.
unsafe extern "C" fn glLoadMatrixx(m: *const i32) {
    // SAFETY: per the contract.
    let v = unsafe { floats(m, 16) };
    call!(c"glLoadMatrixf": fn(*const f32)(v.as_ptr()));
}

/// # Safety
/// `m` holds 16 values.
unsafe extern "C" fn glMultMatrixx(m: *const i32) {
    // SAFETY: per the contract.
    let v = unsafe { floats(m, 16) };
    call!(c"glMultMatrixf": fn(*const f32)(v.as_ptr()));
}

/// # Safety
/// `eq` holds 4 values.
unsafe extern "C" fn glClipPlanef(plane: u32, eq: *const f32) {
    // SAFETY: per the contract.
    let v: [f64; 4] = std::array::from_fn(|i| unsafe { *eq.add(i) } as f64);
    call!(c"glClipPlane": fn(u32, *const f64)(plane, v.as_ptr()));
}

/// # Safety
/// `eq` holds 4 values.
unsafe extern "C" fn glClipPlanex(plane: u32, eq: *const i32) {
    // SAFETY: per the contract.
    let v: [f64; 4] = std::array::from_fn(|i| fx(unsafe { *eq.add(i) }) as f64);
    call!(c"glClipPlane": fn(u32, *const f64)(plane, v.as_ptr()));
}

// ---- queries ----

fn clip_plane(plane: u32) -> [f64; 4] {
    let mut v = [0.0; 4];
    call!(c"glGetClipPlane": fn(u32, *mut f64)(plane, v.as_mut_ptr()));
    v
}

/// # Safety
/// `eq` has room for 4 values.
unsafe extern "C" fn glGetClipPlanef(plane: u32, eq: *mut f32) {
    for (i, v) in clip_plane(plane).into_iter().enumerate() {
        // SAFETY: per the contract.
        unsafe { *eq.add(i) = v as f32 };
    }
}

/// # Safety
/// `eq` has room for 4 values.
unsafe extern "C" fn glGetClipPlanex(plane: u32, eq: *mut i32) {
    let v = clip_plane(plane).map(|v| v as f32);
    // SAFETY: per the contract.
    unsafe { put_fixed(eq, &v) };
}

/// `glGetFixedv`: the float state as fixed point (saturating). The value count is the
/// number the driver wrote (the rest of the scratch keeps its NaN marker).
///
/// # Safety
/// `params` has room for the state's values.
unsafe extern "C" fn glGetFixedv(pname: u32, params: *mut i32) {
    let mut v = [f32::NAN; 16];
    call!(c"glGetFloatv": fn(u32, *mut f32)(pname, v.as_mut_ptr()));
    let n = v.iter().take_while(|v| !v.is_nan()).count();
    // SAFETY: per the contract; the driver wrote `n` values.
    unsafe { put_fixed(params, &v[..n]) };
}

/// # Safety
/// `params` has room for the parameter's values.
unsafe extern "C" fn glGetLightxv(light: u32, pname: u32, params: *mut i32) {
    let mut v = [0.0; 4];
    call!(c"glGetLightfv": fn(u32, u32, *mut f32)(light, pname, v.as_mut_ptr()));
    // SAFETY: per the contract.
    unsafe { put_fixed(params, &v[..light_count(pname)]) };
}

/// # Safety
/// `params` has room for the parameter's values.
unsafe extern "C" fn glGetMaterialxv(face: u32, pname: u32, params: *mut i32) {
    let mut v = [0.0; 4];
    call!(c"glGetMaterialfv": fn(u32, u32, *mut f32)(face, pname, v.as_mut_ptr()));
    // SAFETY: per the contract.
    unsafe { put_fixed(params, &v[..light_count(pname)]) };
}

/// # Safety
/// `params` has room for the parameter's values.
unsafe extern "C" fn glGetTexEnvxv(target: u32, pname: u32, params: *mut i32) {
    let mut v = [0.0; 4];
    call!(c"glGetTexEnvfv": fn(u32, u32, *mut f32)(target, pname, v.as_mut_ptr()));
    let n = if pname == GL_TEXTURE_ENV_COLOR { 4 } else { 1 };
    // SAFETY: per the contract.
    unsafe { put_values(params, &v[..n], tex_env_is_enum(pname)) };
}

/// # Safety
/// `params` has room for the parameter's values.
unsafe extern "C" fn glGetTexParameterxv(target: u32, pname: u32, params: *mut i32) {
    if pname == GL_TEXTURE_MAX_ANISOTROPY {
        let mut v = 0.0;
        call!(c"glGetTexParameterfv": fn(u32, u32, *mut f32)(target, pname, &mut v));
        // SAFETY: one value.
        unsafe { *params = to_fixed(v) };
    } else {
        call!(c"glGetTexParameteriv": fn(u32, u32, *mut i32)(target, pname, params));
    }
}

/// # Safety
/// `params` has room for one value.
unsafe extern "C" fn glGetTexGenxv(coord: u32, pname: u32, params: *mut i32) {
    call!(c"glGetTexGeniv": fn(u32, u32, *mut i32)(coord, pname, params));
}

// ---- strings ----

const GL_VERSION: u32 = 0x1F02;
const GL_EXTENSIONS: u32 = 0x1F03;

/// ES 1 extensions the desktop context provides, each with the desktop extension it needs
/// (`None`: core in the desktop GL versions Mesa exposes, or emulated here).
const EXTENSIONS: [(&str, Option<&str>); 18] = [
    ("GL_OES_blend_equation_separate", None),
    ("GL_OES_blend_func_separate", None),
    ("GL_OES_blend_subtract", None),
    ("GL_OES_element_index_uint", None),
    ("GL_OES_fixed_point", None),
    ("GL_OES_point_sprite", None),
    ("GL_OES_read_format", Some("GL_ARB_ES2_compatibility")),
    ("GL_OES_single_precision", None),
    ("GL_OES_stencil_wrap", None),
    (
        "GL_OES_framebuffer_object",
        Some("GL_ARB_framebuffer_object"),
    ),
    ("GL_OES_depth24", Some("GL_ARB_framebuffer_object")),
    ("GL_OES_stencil8", Some("GL_ARB_framebuffer_object")),
    ("GL_OES_rgb8_rgba8", Some("GL_ARB_framebuffer_object")),
    (
        "GL_OES_packed_depth_stencil",
        Some("GL_ARB_framebuffer_object"),
    ),
    (
        "GL_OES_texture_npot",
        Some("GL_ARB_texture_non_power_of_two"),
    ),
    ("GL_EXT_blend_minmax", None),
    (
        "GL_EXT_texture_filter_anisotropic",
        Some("GL_EXT_texture_filter_anisotropic"),
    ),
    (
        "GL_EXT_texture_compression_dxt1",
        Some("GL_EXT_texture_compression_s3tc"),
    ),
];

/// `glGetString(name)` on the current context, given the driver's `glGetString`: for a
/// desktop context standing in for ES 1, the ES 1.1 version and extensions. `None`: the
/// driver's answer stands (not emulating, an ES context, or another name).
pub(super) fn string(
    get: unsafe extern "C" fn(u32) -> *const u8,
    name: u32,
) -> Option<&'static CStr> {
    if !ACTIVE.load(Ordering::Acquire) || !matches!(name, GL_VERSION | GL_EXTENSIONS) {
        return None;
    }
    // SAFETY: plain GL call; the result is a static string or null.
    let version = unsafe { get(GL_VERSION) };
    if version.is_null() {
        return None;
    }
    // SAFETY: a NUL-terminated string owned by the driver.
    let version = unsafe { CStr::from_ptr(version.cast()) }.to_string_lossy();
    if version.starts_with("OpenGL ES") {
        return None;
    }
    static VERSION: OnceLock<CString> = OnceLock::new();
    static EXTS: OnceLock<CString> = OnceLock::new();
    Some(if name == GL_VERSION {
        VERSION.get_or_init(|| {
            CString::new(format!("OpenGL ES-CM 1.1 (desktop OpenGL {version})")).unwrap_or_default()
        })
    } else {
        EXTS.get_or_init(|| {
            // SAFETY: plain GL call (compatibility profile); a static string or null.
            let p = unsafe { get(GL_EXTENSIONS) };
            let desktop = if p.is_null() {
                String::new()
            } else {
                // SAFETY: a NUL-terminated string owned by the driver.
                unsafe { CStr::from_ptr(p.cast()) }
                    .to_string_lossy()
                    .into_owned()
            };
            CString::new(es1_extensions(&desktop)).unwrap_or_default()
        })
    })
}

/// The ES 1 extension string for a desktop context with extensions `desktop`.
fn es1_extensions(desktop: &str) -> String {
    let has = |e: &str| desktop.split_ascii_whitespace().any(|d| d == e);
    let mut out = String::new();
    for (es, needs) in EXTENSIONS {
        if needs.is_none_or(has) {
            out.push_str(es);
            out.push(' ');
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fixed_point_round_trips() {
        assert_eq!(fx(0x10000), 1.0);
        assert_eq!(fx(-0x8000), -0.5);
        assert_eq!(to_fixed(1.5), 0x18000);
        assert_eq!(to_fixed(1e9), i32::MAX);
    }

    #[test]
    fn extensions_follow_the_desktop_ones() {
        let s = es1_extensions("GL_ARB_framebuffer_object GL_EXT_texture_compression_s3tc");
        assert!(s.contains("GL_OES_fixed_point "));
        assert!(s.contains("GL_OES_framebuffer_object "));
        assert!(s.contains("GL_EXT_texture_compression_dxt1 "));
        assert!(!s.contains("GL_OES_texture_npot"));
        assert!(!s.contains("GL_OES_draw_texture"));
    }

    #[test]
    fn tex_env_enums_pass_unscaled() {
        assert!(tex_env_is_enum(0x2200)); // GL_TEXTURE_ENV_MODE
        assert!(!tex_env_is_enum(GL_RGB_SCALE));
    }
}
