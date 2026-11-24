//! `android.renderscript` intrinsic kernels on the CPU (`android.renderscript.Intrinsics`):
//! blur, color matrix, 3x3/5x5 convolution, bicubic resize, YUV to RGB, blend and LUT, with
//! the arithmetic of AOSP's reference driver (frameworks/rs `cpu_ref/rsCpuIntrinsic*.cpp`).
//!
//! Allocations are direct `ByteBuffer`s of cells in native byte order. Every kernel writes the
//! output cells of a launch rectangle `[x0, x1) x [y0, y1)` and splits its rows across threads
//! (`std::thread::scope`) when the launch is large enough to pay for them. A 3-component
//! cell is padded to 4 components, as RenderScript lays it out.

use std::ffi::c_void;
use std::ops::Range;
use std::thread;

use jni::objects::{JByteArray, JByteBuffer, JClass, JFloatArray};
use jni::sys::{jboolean, jfloat, jint};
use jni::{JNIEnv, NativeMethod};

const IAE: &str = "java/lang/IllegalArgumentException";

/// Binds the natives, if the framework is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("android/renderscript/Intrinsics") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let m = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    const BB: &str = "Ljava/nio/ByteBuffer;";
    env.register_native_methods(
        class,
        &[
            m(
                "nBlur",
                &format!("({BB}{BB}IIIFIIII)V"),
                blur as *mut c_void,
            ),
            m(
                "nConvolve",
                &format!("({BB}{BB}IIIZ[FIIIII)V"),
                convolve as *mut c_void,
            ),
            m(
                "nColorMatrix",
                &format!("({BB}{BB}IIIIIIIZIZ[F[F)V"),
                color_matrix as *mut c_void,
            ),
            m(
                "nResize",
                &format!("({BB}{BB}IIIIIZIIII)V"),
                resize as *mut c_void,
            ),
            m(
                "nYuvToRgb",
                &format!("({BB}{BB}IIIIIII)V"),
                yuv_to_rgb as *mut c_void,
            ),
            m(
                "nBlend",
                &format!("({BB}{BB}IIIIII)V"),
                blend as *mut c_void,
            ),
            m("nLut", &format!("({BB}{BB}I[BIIII)V"), lut as *mut c_void),
        ],
    )
}

/// The launch rectangle in cells.
#[derive(Clone, Copy)]
struct Rect {
    x0: usize,
    x1: usize,
    y0: usize,
    y1: usize,
}

impl Rect {
    fn new(x0: jint, x1: jint, y0: jint, y1: jint) -> Rect {
        let u = |v: jint| v.max(0) as usize;
        Rect {
            x0: u(x0),
            x1: u(x1),
            y0: u(y0),
            y1: u(y1),
        }
    }

    fn cells(&self) -> usize {
        self.x1.saturating_sub(self.x0) * self.y1.saturating_sub(self.y0)
    }
}

/// Launches below this many cells times taps run on the calling thread.
const SERIAL_WORK: usize = 1 << 17;

/// Runs `row(y, out_row)` for each row of `rect`, where `out_row` is row `y` of `out`
/// (`row_bytes` long), on as many threads as the work is worth.
fn rows(
    out: &mut [u8],
    row_bytes: usize,
    rect: Rect,
    taps: usize,
    row: impl Fn(usize, &mut [u8]) + Sync,
) {
    if rect.x0 >= rect.x1 || rect.y0 >= rect.y1 {
        return;
    }
    let out = &mut out[rect.y0 * row_bytes..rect.y1 * row_bytes];
    let n = rect.y1 - rect.y0;
    let threads = if rect.cells() * taps < SERIAL_WORK {
        1
    } else {
        thread::available_parallelism()
            .map_or(1, |n| n.get())
            .min(n)
    };
    if threads <= 1 {
        for (i, r) in out.chunks_mut(row_bytes).enumerate() {
            row(rect.y0 + i, r);
        }
        return;
    }
    let per = n.div_ceil(threads);
    thread::scope(|s| {
        for (t, chunk) in out.chunks_mut(per * row_bytes).enumerate() {
            let row = &row;
            s.spawn(move || {
                for (i, r) in chunk.chunks_mut(row_bytes).enumerate() {
                    row(rect.y0 + t * per + i, r);
                }
            });
        }
    });
}

/// The bytes of a direct buffer, or None (with an exception pending) when it is not one.
fn bytes<'a>(env: &mut JNIEnv, buf: &JByteBuffer) -> Option<&'a mut [u8]> {
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let len = env.get_direct_buffer_capacity(buf).ok()?;
    // SAFETY: a direct buffer's memory stays valid while Java holds the buffer, which it does
    // for the whole call; Java passes distinct buffers for input and output.
    Some(unsafe { std::slice::from_raw_parts_mut(ptr, len) })
}

/// `bytes` viewed as floats; None when misaligned (direct buffers are malloc-aligned).
fn floats(b: &[u8]) -> Option<&[f32]> {
    // SAFETY: any bit pattern is a valid f32.
    let (pre, f, _) = unsafe { b.align_to::<f32>() };
    pre.is_empty().then_some(f)
}

fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new(IAE, msg);
}

/// Components per cell for an element of `vec` components: 3 is padded to 4.
fn stride_of(vec: jint) -> usize {
    if vec == 3 { 4 } else { vec.max(1) as usize }
}

/// The cells' storage: unsigned bytes or 32-bit floats.
enum Cells<'a> {
    U8(&'a [u8]),
    F32(&'a [f32]),
}

impl Cells<'_> {
    fn get(&self, i: usize) -> f32 {
        match self {
            Cells::U8(b) => b[i] as f32,
            Cells::F32(f) => f[i],
        }
    }
}

fn cells<'a>(b: &'a [u8], float: bool) -> Option<Cells<'a>> {
    if float {
        floats(b).map(Cells::F32)
    } else {
        Some(Cells::U8(b))
    }
}

/// The byte width of one component.
fn comp_bytes(float: bool) -> usize {
    if float { 4 } else { 1 }
}

/// Stores `v` into component `i` of an output row: floats as is, bytes rounded to nearest
/// and clamped, as the reference driver's convolution and resize do.
fn store_rounded(row: &mut [u8], i: usize, v: f32, float: bool) {
    if float {
        row[i * 4..i * 4 + 4].copy_from_slice(&v.to_ne_bytes());
    } else {
        row[i] = (v + 0.5).clamp(0.0, 255.0) as u8;
    }
}

// ---- Blur ----

/// AOSP's Gaussian weights for `radius`: sigma = 0.4 r + 0.6 over taps -ceil(r)..=ceil(r),
/// normalized to sum to 1.
fn gaussian(radius: f32) -> Vec<f32> {
    let sigma = 0.4 * radius + 0.6;
    let c1 = 1.0 / ((2.0 * std::f32::consts::PI).sqrt() * sigma);
    let c2 = -1.0 / (2.0 * sigma * sigma);
    let r = radius.ceil() as i32;
    let mut w: Vec<f32> = (-r..=r).map(|x| c1 * ((x * x) as f32 * c2).exp()).collect();
    let sum: f32 = w.iter().sum();
    w.iter_mut().for_each(|v| *v /= sum);
    w
}

thread_local! {
    /// A blur row's vertical pass, reused across rows on a thread.
    static COLUMN: std::cell::RefCell<Vec<f32>> = const { std::cell::RefCell::new(Vec::new()) };
}

/// `Intrinsics.nBlur(in, out, w, h, channels, radius, x0, x1, y0, y1)`: a separable Gaussian
/// of a U8 (`channels` 1) or U8_4 (4) allocation, edges clamped. Each output row blurs its
/// column neighborhood into a float row, then blurs that row horizontally.
extern "system" fn blur<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    w: jint,
    h: jint,
    channels: jint,
    radius: jfloat,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
) {
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let (w, h, c) = (w as usize, h as usize, channels as usize);
    let rect = Rect::new(x0, x1, y0, y1);
    if src.len() < w * h * c || dst.len() < w * h * c {
        return throw(&mut env, "allocation smaller than its type");
    }
    let weights = gaussian(radius);
    let src = &*src;
    let row = BlurRow {
        src,
        w,
        h,
        c,
        weights: &weights,
        xs: rect.x0..rect.x1,
    };
    rows(dst, w * c, rect, 2 * weights.len(), |y, out| {
        row.run(y, out)
    });
}

/// One output row of a blur.
struct BlurRow<'a> {
    src: &'a [u8],
    w: usize,
    h: usize,
    c: usize,
    weights: &'a [f32],
    xs: Range<usize>,
}

impl BlurRow<'_> {
    fn run(&self, y: usize, out: &mut [u8]) {
        let (w, h, c, weights) = (self.w, self.h, self.c, self.weights);
        let r = (weights.len() / 2) as isize;
        COLUMN.with_borrow_mut(|col| {
            // Vertical pass for this row over the whole width, into a float row padded by
            // `r` clamped cells on each side so the horizontal pass needs no edge checks.
            let pad = r as usize * c;
            col.clear();
            col.resize(w * c + 2 * pad, 0.0);
            let mid = &mut col[pad..pad + w * c];
            for (k, &g) in weights.iter().enumerate() {
                let sy = (y as isize + k as isize - r).clamp(0, h as isize - 1) as usize;
                let line = &self.src[sy * w * c..(sy + 1) * w * c];
                for (acc, &p) in mid.iter_mut().zip(line) {
                    *acc += p as f32 * g;
                }
            }
            for i in 0..pad {
                col[i] = col[pad + i % c];
                col[pad + w * c + i] = col[pad + (w - 1) * c + i % c];
            }
            match c {
                4 => horizontal::<4>(col, weights, out, self.xs.clone()),
                _ => horizontal::<1>(col, weights, out, self.xs.clone()),
            }
        });
    }
}

/// The horizontal pass of a blur row: output cell `x` weighs padded cells `x..x + taps`.
#[inline(always)]
fn horizontal<const C: usize>(col: &[f32], weights: &[f32], out: &mut [u8], xs: Range<usize>) {
    for x in xs {
        let mut acc = [0f32; C];
        for (k, &g) in weights.iter().enumerate() {
            let p = &col[(x + k) * C..(x + k + 1) * C];
            for ch in 0..C {
                acc[ch] += p[ch] * g;
            }
        }
        for ch in 0..C {
            out[x * C + ch] = (acc[ch] + 0.5).clamp(0.0, 255.0) as u8;
        }
    }
}

// ---- Convolve ----

/// `Intrinsics.nConvolve(in, out, w, h, vec, float, coeffs, size, x0, x1, y0, y1)`: a
/// `size` x `size` convolution (3 or 5) with row-major `coeffs`, the first row above the
/// cell; edges clamped.
extern "system" fn convolve<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    w: jint,
    h: jint,
    vec: jint,
    float: jboolean,
    coeffs: JFloatArray<'l>,
    size: jint,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
) {
    let mut k = [0f32; 25];
    let n = size as usize;
    if env
        .get_float_array_region(&coeffs, 0, &mut k[..n * n])
        .is_err()
    {
        return;
    }
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let float = float != 0;
    let (w, h, c) = (w as usize, h as usize, stride_of(vec));
    let row_bytes = w * c * comp_bytes(float);
    if src.len() < row_bytes * h || dst.len() < row_bytes * h {
        return throw(&mut env, "allocation smaller than its type");
    }
    let Some(src) = cells(src, float) else {
        return throw(&mut env, "misaligned allocation");
    };
    let r = (n / 2) as isize;
    rows(
        dst,
        row_bytes,
        Rect::new(x0, x1, y0, y1),
        n * n,
        |y, out| {
            for x in x0 as usize..x1 as usize {
                for ch in 0..c {
                    let mut acc = 0f32;
                    for dy in 0..n {
                        let sy = (y as isize + dy as isize - r).clamp(0, h as isize - 1) as usize;
                        for dx in 0..n {
                            let sx =
                                (x as isize + dx as isize - r).clamp(0, w as isize - 1) as usize;
                            acc += src.get((sy * w + sx) * c + ch) * k[dy * n + dx];
                        }
                    }
                    store_rounded(out, x * c + ch, acc, float);
                }
            }
        },
    );
}

// ---- Color matrix ----

/// `Intrinsics.nColorMatrix(in, out, w, h, x0, x1, y0, y1, inVec, inFloat, outVec, outFloat,
/// matrix, add)`: out = matrix * in + add per cell, the 4x4 matrix column-major
/// (`Matrix4f`). Missing input components read 0. As the reference driver: between bytes
/// and floats the matrix is scaled by 255 or 1/255 and the add vector by 255; byte results
/// are clamped and truncated.
extern "system" fn color_matrix<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    w: jint,
    h: jint,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
    in_vec: jint,
    in_float: jboolean,
    out_vec: jint,
    out_float: jboolean,
    matrix: JFloatArray<'l>,
    add: JFloatArray<'l>,
) {
    let (mut m, mut a) = ([0f32; 16], [0f32; 4]);
    if env.get_float_array_region(&matrix, 0, &mut m).is_err()
        || env.get_float_array_region(&add, 0, &mut a).is_err()
    {
        return;
    }
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let (in_float, out_float) = (in_float != 0, out_float != 0);
    let (fp_mul, add_mul) = match (in_float, out_float) {
        (false, false) => (1.0, 255.0),
        (true, true) => (1.0, 1.0),
        (true, false) => (255.0, 255.0),
        (false, true) => (1.0 / 255.0, 1.0),
    };
    let round = if fp_mul > 254.0 { 0.5 } else { 0.0 };
    m.iter_mut().for_each(|v| *v *= fp_mul);
    a.iter_mut().for_each(|v| *v = *v * add_mul + round);
    let (w, h) = (w as usize, h as usize);
    let (ic, oc) = (stride_of(in_vec), stride_of(out_vec));
    let (iv, ov) = (in_vec.clamp(1, 4) as usize, out_vec.clamp(1, 4) as usize);
    let out_row = w * oc * comp_bytes(out_float);
    if src.len() < w * h * ic * comp_bytes(in_float) || dst.len() < out_row * h {
        return throw(&mut env, "allocation smaller than its type");
    }
    let Some(src) = cells(src, in_float) else {
        return throw(&mut env, "misaligned allocation");
    };
    rows(dst, out_row, Rect::new(x0, x1, y0, y1), 16, |y, out| {
        for x in x0 as usize..x1 as usize {
            let at = (y * w + x) * ic;
            let mut f = [0f32; 4];
            for (i, v) in f.iter_mut().enumerate().take(iv) {
                *v = src.get(at + i);
            }
            for o in 0..ov {
                let mut s = a[o];
                for (i, v) in f.iter().enumerate() {
                    s += v * m[i * 4 + o];
                }
                if out_float {
                    let i = (x * oc + o) * 4;
                    out[i..i + 4].copy_from_slice(&s.to_ne_bytes());
                } else {
                    out[x * oc + o] = s.clamp(0.0, 255.5) as u8;
                }
            }
        }
    });
}

// ---- Resize ----

fn cubic(p0: f32, p1: f32, p2: f32, p3: f32, x: f32) -> f32 {
    p1 + 0.5
        * x
        * (p2 - p0 + x * (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3 + x * (3.0 * (p1 - p2) + p3 - p0)))
}

/// The four bicubic source indices around `f` (in source cells, centers at +0.5) and the
/// fraction, clamped to `0..len` as the reference driver does.
fn taps(f: f32, len: usize) -> ([usize; 4], f32) {
    let start = (f - 1.0).floor() as isize;
    let max = len as isize - 1;
    let i = [
        start.max(0),
        (start + 1).max(0),
        (start + 2).min(max),
        (start + 3).min(max),
    ];
    (i.map(|v| v.clamp(0, max) as usize), f - f.floor())
}

/// `Intrinsics.nResize(in, out, inW, inH, outW, outH, vec, float, x0, x1, y0, y1)`: bicubic
/// scaling (Catmull-Rom) of a 2D allocation.
extern "system" fn resize<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    in_w: jint,
    in_h: jint,
    out_w: jint,
    out_h: jint,
    vec: jint,
    float: jboolean,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
) {
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let float = float != 0;
    let c = stride_of(vec);
    let (iw, ih, ow, oh) = (
        in_w as usize,
        in_h.max(1) as usize,
        out_w as usize,
        out_h.max(1) as usize,
    );
    let out_row = ow * c * comp_bytes(float);
    if src.len() < iw * ih * c * comp_bytes(float) || dst.len() < out_row * oh {
        return throw(&mut env, "allocation smaller than its type");
    }
    let Some(src) = cells(src, float) else {
        return throw(&mut env, "misaligned allocation");
    };
    let (sx, sy) = (iw as f32 / ow as f32, ih as f32 / oh as f32);
    rows(dst, out_row, Rect::new(x0, x1, y0, y1), 16, |y, out| {
        let (ys, yf) = taps((y as f32 + 0.5) * sy - 0.5, ih);
        for x in x0 as usize..x1 as usize {
            let (xs, xf) = taps((x as f32 + 0.5) * sx - 0.5, iw);
            for ch in 0..c {
                let p = ys.map(|yy| {
                    let at = |xx: usize| src.get((yy * iw + xx) * c + ch);
                    cubic(at(xs[0]), at(xs[1]), at(xs[2]), at(xs[3]), xf)
                });
                store_rounded(out, x * c + ch, cubic(p[0], p[1], p[2], p[3], yf), float);
            }
        }
    });
}

// ---- YUV to RGB ----

/// `ImageFormat.YV12`: Y, then V and U planes of half resolution.
const YV12: jint = 0x3231_5659;

fn yuv_pixel(y: u8, u: u8, v: u8) -> [u8; 4] {
    let (y, u, v) = (y as i32 - 16, u as i32 - 128, v as i32 - 128);
    let c = |p: i32| p.clamp(0, 255) as u8;
    [
        c((y * 298 + v * 409 + 128) >> 8),
        c((y * 298 - u * 100 - v * 208 + 128) >> 8),
        c((y * 298 + u * 516 + 128) >> 8),
        255,
    ]
}

/// `Intrinsics.nYuvToRgb(in, out, w, h, format, x0, x1, y0, y1)`: BT.601 video-range YUV
/// 4:2:0 to RGBA_8888. `format` is YV12 for planar input, anything else is NV21 (a Y plane,
/// then interleaved V and U at half resolution), the layout of a 1D U8 input as well.
extern "system" fn yuv_to_rgb<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    w: jint,
    h: jint,
    format: jint,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
) {
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let (w, h) = (w as usize, h as usize);
    let (cw, ch) = (w.div_ceil(2), h.div_ceil(2));
    if src.len() < w * h + 2 * cw * ch || dst.len() < w * h * 4 {
        return throw(&mut env, "allocation smaller than its type");
    }
    let src = &*src;
    let planar = format == YV12;
    rows(dst, w * 4, Rect::new(x0, x1, y0, y1), 4, |y, out| {
        let luma = &src[y * w..(y + 1) * w];
        let cy = y / 2;
        for x in x0 as usize..x1 as usize {
            let cx = x / 2;
            let (u, v) = if planar {
                let v_plane = w * h;
                let u_plane = v_plane + cw * ch;
                (src[u_plane + cy * cw + cx], src[v_plane + cy * cw + cx])
            } else {
                let vu = w * h + cy * 2 * cw + cx * 2;
                (src[vu + 1], src[vu])
            };
            out[x * 4..x * 4 + 4].copy_from_slice(&yuv_pixel(luma[x], u, v));
        }
    });
}

// ---- Blend ----

/// `Intrinsics.nBlend(in, out, w, mode, x0, x1, y0, y1)`: Porter-Duff and arithmetic blends
/// of U8_4 cells, `in` the source and `out` the destination (overwritten), with the
/// reference driver's 8-bit arithmetic. `mode` is the `ScriptIntrinsicBlend` kernel slot.
extern "system" fn blend<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    w: jint,
    mode: jint,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
) {
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let w = w as usize;
    let rect = Rect::new(x0, x1, y0, y1);
    if src.len() < rect.y1 * w * 4 || dst.len() < rect.y1 * w * 4 {
        return throw(&mut env, "allocation smaller than its type");
    }
    if !matches!(mode, 0..=11 | 14 | 34 | 35) {
        return throw(&mut env, "unsupported blend mode");
    }
    let src = &*src;
    rows(dst, w * 4, rect, 1, |y, out| {
        for x in rect.x0..rect.x1 {
            let i = (y * w + x) * 4;
            let s: [u32; 4] = std::array::from_fn(|k| src[i + k] as u32);
            let o = &mut out[x * 4..x * 4 + 4];
            let d: [u32; 4] = std::array::from_fn(|k| o[k] as u32);
            let clip = |v: u32| v.min(255) as u8;
            let r: [u8; 4] = match mode {
                0 => [0; 4],
                1 => s.map(|v| v as u8),
                2 => continue,
                3 => std::array::from_fn(|k| clip(s[k] + ((d[k] * (255 - s[3])) >> 8))),
                4 => std::array::from_fn(|k| clip(d[k] + ((s[k] * (255 - d[3])) >> 8))),
                5 => s.map(|v| ((v * d[3]) >> 8) as u8),
                6 => d.map(|v| ((v * s[3]) >> 8) as u8),
                7 => s.map(|v| ((v * (255 - d[3])) >> 8) as u8),
                8 => d.map(|v| ((v * (255 - s[3])) >> 8) as u8),
                9 => {
                    let c = |k: usize| clip((s[k] * d[3] + d[k] * (255 - s[3])) >> 8);
                    [c(0), c(1), c(2), d[3] as u8]
                }
                10 => {
                    let c = |k: usize| clip((d[k] * s[3] + s[k] * (255 - d[3])) >> 8);
                    [c(0), c(1), c(2), s[3] as u8]
                }
                11 => std::array::from_fn(|k| (s[k] ^ d[k]) as u8),
                14 => std::array::from_fn(|k| ((s[k] * d[k]) >> 8) as u8),
                34 => std::array::from_fn(|k| clip(d[k] + s[k])),
                _ => std::array::from_fn(|k| d[k].saturating_sub(s[k]) as u8),
            };
            o.copy_from_slice(&r);
        }
    });
}

// ---- LUT ----

/// `Intrinsics.nLut(in, out, w, table, x0, x1, y0, y1)`: per-channel lookup of U8_4 cells
/// through `table` (256 entries each for red, green, blue, alpha).
extern "system" fn lut<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    input: JByteBuffer<'l>,
    output: JByteBuffer<'l>,
    w: jint,
    table: JByteArray<'l>,
    x0: jint,
    x1: jint,
    y0: jint,
    y1: jint,
) {
    let mut t = [0i8; 1024];
    if env.get_byte_array_region(&table, 0, &mut t).is_err() {
        return;
    }
    let (Some(src), Some(dst)) = (bytes(&mut env, &input), bytes(&mut env, &output)) else {
        return;
    };
    let w = w as usize;
    let rect = Rect::new(x0, x1, y0, y1);
    if src.len() < rect.y1 * w * 4 || dst.len() < rect.y1 * w * 4 {
        return throw(&mut env, "allocation smaller than its type");
    }
    let src = &*src;
    rows(dst, w * 4, rect, 1, |y, out| {
        for x in rect.x0..rect.x1 {
            for k in 0..4 {
                out[x * 4 + k] = t[k * 256 + src[(y * w + x) * 4 + k] as usize] as u8;
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn gaussian_matches_reference_shape() {
        let w = gaussian(25.0);
        assert_eq!(w.len(), 51);
        assert!((w.iter().sum::<f32>() - 1.0).abs() < 1e-5);
        assert!(w[25] > w[24] && (w[0] - w[50]).abs() < 1e-9);
    }

    #[test]
    fn yuv_white_black() {
        assert_eq!(yuv_pixel(235, 128, 128), [255, 255, 255, 255]);
        assert_eq!(yuv_pixel(16, 128, 128), [0, 0, 0, 255]);
    }

    #[test]
    fn cubic_taps_clamp() {
        assert_eq!(taps(-0.25, 4), ([0, 0, 0, 1], 0.75));
        assert_eq!(taps(3.5, 4).0, [2, 3, 3, 3]);
    }

    #[test]
    fn rows_split_covers_every_row() {
        let mut out = vec![0u8; 300 * 4];
        let rect = Rect {
            x0: 0,
            x1: 4,
            y0: 1,
            y1: 299,
        };
        rows(&mut out, 4, rect, 1 << 20, |y, r| r.fill(y as u8));
        assert_eq!(out[0], 0);
        assert!((1..299).all(|y| out[y * 4] == y as u8));
        assert_eq!(out[299 * 4], 0);
    }
}
