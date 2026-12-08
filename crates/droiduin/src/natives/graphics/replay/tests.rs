use super::paint::MAX_EFFECT_DEPTH;
use super::*;
use skia_safe::{Vector, surfaces};

/// Builds op buffers the way `DisplayList` does.
#[derive(Default)]
struct Ops(Vec<u8>);

impl Ops {
    fn op(&mut self, code: u8, arg: u32) -> &mut Self {
        self.i((code as u32 | arg << 8) as i32)
    }
    fn i(&mut self, v: i32) -> &mut Self {
        self.0.extend(v.to_le_bytes());
        self
    }
    fn f(&mut self, v: f32) -> &mut Self {
        self.0.extend(v.to_le_bytes());
        self
    }
    /// A plain fill paint with `color` in `slot`, optionally with a 2-stop linear gradient.
    fn paint(&mut self, slot: u32, color: u32, gradient: Option<[f32; 4]>) -> &mut Self {
        self.paint_filtered(slot, color, gradient, None)
    }
    /// [`Ops::paint`] with an optional color matrix filter (`ColorMatrixColorFilter.write`).
    fn paint_filtered(
        &mut self,
        slot: u32,
        color: u32,
        gradient: Option<[f32; 4]>,
        matrix: Option<&[f32; 20]>,
    ) -> &mut Self {
        self.paint_head(slot, color);
        match gradient {
            None => self.i(0),
            Some(g) => self.gradient(g, 0xFFFF0000, 0xFF0000FF),
        };
        match matrix {
            None => {
                self.i(0);
            }
            Some(m) => {
                self.i(2);
                for &v in m {
                    self.f(v);
                }
            }
        }
        self.f(0.0).i(0).i(0)
    }
    /// A paint record up to its shader.
    fn paint_head(&mut self, slot: u32, color: u32) -> &mut Self {
        let typeface = text::typeface_id("sans-serif", 400, false).unwrap();
        self.op(op::PAINT, slot)
            .i(color as i32)
            .i(1)
            .i(0)
            .f(0.0)
            .f(4.0);
        self.f(20.0).f(1.0).f(0.0).f(0.0).i(typeface).i(0)
    }
    /// A 2-stop clamped linear gradient shader record from `c0` to `c1` along `g`.
    fn gradient(&mut self, g: [f32; 4], c0: u32, c1: u32) -> &mut Self {
        self.i(1).i(0).i(2);
        for v in g {
            self.f(v);
        }
        self.i(0).i(c0 as i32).i(c1 as i32).i(0)
    }
    /// A fill paint whose shader is `ComposeShader(dst, src, mode)` of two gradients.
    fn paint_composed(&mut self, slot: u32, mode: i32, dst: (u32, u32), src: (u32, u32)) {
        self.paint_head(slot, 0xFF000000);
        self.i(5).i(mode).i(0);
        self.gradient([0.0, 0.0, 64.0, 0.0], dst.0, dst.1);
        self.gradient([0.0, 0.0, 0.0, 64.0], src.0, src.1);
        self.i(0).f(0.0).i(0).i(0);
    }
}

/// Replays `ops` onto a 64x64 surface; returns the result and ARGB pixels.
fn render(ops: &[u8]) -> (Result<(), Malformed>, Vec<u32>) {
    render_with(ops, &[])
}

fn render_with(ops: &[u8], images: &[Option<Image>]) -> (Result<(), Malformed>, Vec<u32>) {
    let mut s = surfaces::raster_n32_premul((64, 64)).unwrap();
    let r = replay(ops, images, s.canvas(), Target::Window);
    assert_eq!(s.canvas().save_count(), 1, "replay must restore the canvas");
    let pm = s.peek_pixels().unwrap();
    let px = (0..64 * 64)
        .map(|i| argb(pm.get_color((i % 64, i / 64))))
        .collect();
    (r, px)
}

fn argb(c: Color) -> u32 {
    u32::from(c.a()) << 24 | u32::from(c.r()) << 16 | u32::from(c.g()) << 8 | u32::from(c.b())
}

fn sample() -> Ops {
    let mut o = Ops::default();
    o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    o.paint(0, 0xFF00FF00, None);
    o.op(op::SAVE, 0);
    o.op(op::CLIP_RECT, 0).f(0.0).f(0.0).f(32.0).f(64.0).i(1);
    o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(32.0);
    o.op(op::RESTORE, 0);
    o.op(op::TRANSLATE, 0).f(32.0).f(32.0);
    // A triangle path: move, line, line, close.
    o.paint(1, 0xFF0000FF, None);
    o.op(op::DRAW_PATH, 1).i(0).i(4).i(6);
    o.0.extend([0, 1, 1, 5]);
    for v in [0.0, 0.0, 32.0, 0.0, 0.0, 32.0] {
        o.f(v);
    }
    o.paint(2, 0xFF000000, Some([-32.0, 0.0, 0.0, 0.0]));
    o.op(op::DRAW_RECT, 2).f(-32.0).f(16.0).f(0.0).f(32.0);
    o.op(op::DRAW_TEXT, 1).f(-30.0).f(-20.0).i(2).i(1).i(0x41);
    o
}

#[test]
fn round_trip() {
    let (r, pixels) = render(&sample().0);
    assert_eq!(r, Ok(()));
    let px = |x: usize, y: usize| pixels[y * 64 + x];
    assert_eq!(px(10, 10), 0xFF00FF00, "clipped green rect, inside");
    assert_eq!(
        px(50, 10),
        0xFFFFFFFF,
        "clipped green rect, outside the clip"
    );
    assert_eq!(px(36, 36), 0xFF0000FF, "translated path");
    assert_eq!(px(60, 60), 0xFFFFFFFF, "outside the path");
    let left = px(1, 56);
    let right = px(30, 56);
    assert!(
        left >> 16 & 0xFF > 0xC0 && right & 0xFF > 0xC0,
        "{left:08x} {right:08x}"
    );
}

/// A 4x4 image: left half red, right half blue.
#[test]
fn clips_to_an_anti_aliased_round_rect() {
    // A render node's round-rect outline clip (hwui `clipOutline`): the corner is cut, its
    // arc edge partly covered, the inside kept.
    let mut o = Ops::default();
    o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    o.op(op::SAVE, 0);
    o.op(op::CLIP_RRECT, 0)
        .f(0.0)
        .f(0.0)
        .f(64.0)
        .f(64.0)
        .f(16.0);
    o.op(op::DRAW_COLOR, 0).i(0xFF000000u32 as i32).i(3);
    o.op(op::RESTORE, 0);
    let (r, pixels) = render(&o.0);
    assert_eq!(r, Ok(()));
    let px = |x: usize, y: usize| pixels[y * 64 + x] & 0xFF;
    assert_eq!(px(0, 0), 0xFF, "corner outside the arc");
    assert_eq!(px(32, 32), 0, "inside");
    // On the arc's 45 degree point (16 - 16/sqrt 2 = 4.7 from each edge): partial coverage.
    let edge = px(4, 4);
    assert!(edge > 0 && edge < 0xFF, "{edge:02x}");
}

/// A path record (`Path.write`): winding fill, `verbs`, then `coords`.
fn path_record(verbs: &[u8], coords: &[f32]) -> Vec<u8> {
    let mut o = Ops::default();
    o.i(0).i(verbs.len() as i32).i(coords.len() as i32);
    o.0.extend(verbs);
    o.0.resize(o.0.len() + (4 - verbs.len() % 4) % 4, 0);
    for &c in coords {
        o.f(c);
    }
    o.0
}

#[test]
fn round_rect_and_oval_paths_keep_their_shape() {
    // Path.addRoundRect(10, 20, 110, 70, radii 8/4 (top left) and 6 elsewhere, CW) and
    // Path.addOval(0, 0, 40, 20, CCW), lowered as SkPath::addRRect/addOval build them: Skia
    // must see them as a round rect and an oval (clipPath → clipRRect), as Android's SkPath.
    let w = std::f32::consts::FRAC_1_SQRT_2;
    let rrect = path_record(
        &[0, 1, 3, 1, 3, 1, 3, 1, 3, 5],
        &[
            18.0, 20.0, 104.0, 20.0, 110.0, 20.0, 110.0, 26.0, w, 110.0, 64.0, 110.0, 70.0, 104.0,
            70.0, w, 16.0, 70.0, 10.0, 70.0, 10.0, 64.0, w, 10.0, 24.0, 10.0, 20.0, 18.0, 20.0, w,
        ],
    );
    let path = read_one_path(&rrect).unwrap();
    let rr = path.is_rrect().expect("a round rect");
    assert_eq!(*rr.rect(), Rect::new(10.0, 20.0, 110.0, 70.0));
    assert_eq!(
        rr.radii(skia_safe::rrect::Corner::UpperLeft),
        Vector::new(8.0, 4.0)
    );
    assert_eq!(
        rr.radii(skia_safe::rrect::Corner::LowerRight),
        Vector::new(6.0, 6.0)
    );
    // Rebuilt as SkPath::addRRect(CW) starts: on the left edge above the lower left corner.
    assert_eq!(path.points()[0], Point::new(10.0, 64.0));
    let oval = path_record(
        &[0, 3, 3, 3, 3, 5],
        &[
            40.0, 10.0, 40.0, 0.0, 20.0, 0.0, w, 0.0, 0.0, 0.0, 10.0, w, 0.0, 20.0, 20.0, 20.0, w,
            40.0, 20.0, 40.0, 10.0, w,
        ],
    );
    let path = read_one_path(&oval).unwrap();
    assert_eq!(path.is_oval(), Some(Rect::new(0.0, 0.0, 40.0, 20.0)));
    // SkPath::addOval(CCW): from the right middle up to the top middle.
    assert_eq!(path.points()[0], Point::new(40.0, 10.0));
    assert_eq!(path.points()[2], Point::new(20.0, 0.0));
    // The same verbs with the last corner's control point off the corner stay a plain path.
    let mut cut = rrect.clone();
    let at = cut.len() - 4 * 4;
    cut[at..at + 4].copy_from_slice(&22.0f32.to_le_bytes());
    let path = read_one_path(&cut).unwrap();
    assert!(path.is_rrect().is_none() && path.is_oval().is_none());
    // Eight lines (an octagon) fit the verb count but are no round rect.
    let octagon = path_record(
        &[0, 1, 1, 1, 1, 1, 1, 1, 1, 5],
        &[
            1.0, 0.0, 2.0, 0.0, 3.0, 1.0, 3.0, 2.0, 2.0, 3.0, 1.0, 3.0, 0.0, 2.0, 0.0, 1.0, 1.0,
            0.0,
        ],
    );
    assert!(read_one_path(&octagon).unwrap().is_rrect().is_none());
}

fn halves() -> Image {
    let mut s = surfaces::raster_n32_premul((4, 4)).unwrap();
    s.canvas().clear(Color::RED);
    let mut p = Paint::default();
    p.set_color(Color::BLUE);
    s.canvas().draw_rect(Rect::new(2.0, 0.0, 4.0, 4.0), &p);
    s.image_snapshot()
}

#[test]
fn draws_images_from_the_object_table() {
    let mut o = Ops::default();
    // Nearest-sampled 8x scale-up into the top-left quadrant.
    o.op(op::DRAW_IMAGE_RECT, 0).i(0);
    for v in [0.0, 0.0, 4.0, 4.0, 0.0, 0.0, 32.0, 32.0] {
        o.f(v);
    }
    // A lattice with one stretchable column and row, 1 px fixed borders.
    o.op(op::DRAW_IMAGE_LATTICE, 0).i(0).i(2).i(2);
    o.f(32.0).f(32.0).f(64.0).f(64.0).i(1).i(3).i(1).i(3);
    // A recycled bitmap draws nothing.
    o.op(op::DRAW_IMAGE_RECT, 0).i(1);
    for v in [0.0, 0.0, 4.0, 4.0, 0.0, 32.0, 32.0, 64.0] {
        o.f(v);
    }
    let (red, blue) = (0xFFFF0000, 0xFF0000FF);
    let (r, px) = render_with(&o.0, &[Some(halves()), None]);
    assert_eq!(r, Ok(()));
    let at = |x: usize, y: usize| px[y * 64 + x];
    assert_eq!((at(4, 4), at(28, 28)), (red, blue));
    assert_eq!(
        (at(32, 32), at(63, 63)),
        (red, blue),
        "fixed lattice corners"
    );
    assert_eq!(
        (at(40, 48), at(56, 48)),
        (red, blue),
        "stretched middle column halves"
    );
    assert_eq!(at(10, 40), 0, "recycled bitmap skipped");

    let mut bad = Ops::default();
    bad.op(op::DRAW_IMAGE_RECT, 0).i(2);
    for _ in 0..8 {
        bad.f(0.0);
    }
    assert_eq!(
        render_with(&bad.0, &[None]).0,
        Err(Malformed {
            offset: 0,
            node: None
        })
    );
}

/// A fill paint in `slot` with `flags` whose shader is image 0 (`halves`) scaled 8x, of
/// BitmapShader filter mode `mode`.
fn image_shader_paint(o: &mut Ops, slot: u32, flags: i32, mode: i32) {
    let typeface = text::typeface_id("sans-serif", 400, false).unwrap();
    o.op(op::PAINT, slot)
        .i(0xFF000000u32 as i32)
        .i(flags)
        .i(0)
        .f(0.0)
        .f(4.0);
    o.f(20.0).f(1.0).f(0.0).f(0.0).i(typeface).i(0);
    // Image shader: object 0, clamp, clamp, mode, no anisotropy, an 8x scale.
    o.i(4).i(0).i(0).i(0).i(mode).i(0).i(1);
    for v in [8.0, 0.0, 0.0, 0.0, 8.0, 0.0, 0.0, 0.0, 1.0] {
        o.f(v);
    }
    o.i(0).f(0.0).i(0).i(0);
}

#[test]
fn bitmap_shaders_sample_by_filter_mode_or_the_paint() {
    // Rows of 16 px: default mode without FILTER_BITMAP_FLAG, default with it, nearest with
    // it, linear without it. The image's seam is at x 16 (red | blue).
    let mut o = Ops::default();
    for (i, (flags, mode)) in [(0, 0), (2, 0), (2, 1), (0, 2)].into_iter().enumerate() {
        image_shader_paint(&mut o, i as u32, flags, mode);
        let y = 16.0 * i as f32;
        o.op(op::DRAW_RECT, i as u32)
            .f(0.0)
            .f(y)
            .f(32.0)
            .f(y + 16.0);
    }
    let (r, px) = render_with(&o.0, &[Some(halves())]);
    assert_eq!(r, Ok(()));
    let mixed = |c: u32| c >> 16 & 0xFF > 0x20 && c & 0xFF > 0x20;
    // Just left of the seam: nearest is pure red, bilinear mixes in blue.
    let at = |row: usize| px[(16 * row + 8) * 64 + 15];
    assert_eq!(
        at(0),
        0xFFFF0000,
        "default mode, paint not filtering: nearest"
    );
    assert!(mixed(at(1)), "default mode, filtering paint: {:08x}", at(1));
    assert_eq!(at(2), 0xFFFF0000, "nearest mode ignores the paint");
    assert!(mixed(at(3)), "linear mode ignores the paint: {:08x}", at(3));
}

#[test]
fn runtime_shaders_draw_with_unset_children() {
    // RippleShader's pattern: an unset mask child, sampled only in a branch not taken.
    let src = "uniform float in_hasMask; uniform shader in_shader;\n\
               vec4 main(vec2 p) {\n\
                 float mask = in_hasMask == 1. ? in_shader.eval(p).a : 1.;\n\
                 return vec4(0, 0, 1, 1) * mask;\n\
               }";
    let id = crate::natives::graphics::runtime_effect::compile(src).unwrap();
    let mut o = Ops::default();
    o.paint_head(0, 0xFF000000);
    // Runtime shader: the effect, no matrix, one uniform word (0.0), the child unset.
    o.i(7).i(id as i32).i(0).i(1).f(0.0).i(0);
    o.i(0).f(0.0).i(0).i(0);
    o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
    let (r, px) = render(&o.0);
    assert_eq!(r, Ok(()));
    assert_eq!(px[32 * 64 + 32], 0xFF0000FF);
}

/// Replays `frame` onto a 64x64 surface; returns the result and ARGB pixels.
#[test]
fn draws_node_shadows_only_in_reorder_sections() {
    // Root: white; draws node 0 outside a reorder section at x 0, inside one at x 32.
    let mut root = Ops::default();
    root.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    root.op(op::TRANSLATE, 0).f(32.0).f(0.0);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    // Node: draws nothing; its prologue casts the shadow of a 16x16 square at z 8.
    let node = Ops::default();
    let mut prologue = Ops::default();
    prologue.op(op::TRANSLATE, 0).f(8.0).f(16.0);
    // Slot 1: the Z plane's parameters, z = 0x + 0y + 8, a half transparent caster.
    prologue.op(op::DRAW_SHADOW, 1).f(0.0).f(0.0).f(8.0).f(0.5);
    prologue
        .i(0x80000000u32 as i32)
        .i(0xFF000000u32 as i32)
        .i(0);
    prologue.f(0.0).f(0.0).f(16.0).f(16.0).f(0.0);
    let none = Ops::default();
    let (root_refs, node_refs) = ([1], []);
    let frame = [
        list(&root, &root_refs, &none),
        list(&node, &node_refs, &prologue),
    ];
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    let red = |x: usize, y: usize| px[y * 64 + x] >> 16 & 0xff;
    assert_eq!(red(16, 34), 0xff, "no shadow outside a reorder section");
    assert!(red(48, 34) < 0xff, "shadow in a reorder section");
    // Without a frame light, render nodes cast no shadow.
    let (r, px) = render_frame_lit(&frame, None);
    assert_eq!(r, Ok(()));
    assert_eq!(px[34 * 64 + 48] >> 16 & 0xff, 0xff, "no light, no shadow");
}

#[test]
fn node_shadow_alpha_scales_as_the_framework() {
    // hwui multiplyAlpha in float, truncated: 0x80 * (255 * 0.5) / 255 = 64.
    assert_eq!(
        super::nodes::scale_alpha(0x8012_3456, 255.0 * 0.5),
        0x4012_3456
    );
    assert_eq!(super::nodes::scale_alpha(0xFF00_0000, 10.0), 0x0A00_0000);
    assert_eq!(super::nodes::scale_alpha(0x1000_0000, 0.0), 0);
}

#[test]
fn applies_color_matrix_filters() {
    // Saturation 0 (ColorMatrix.setSaturation) turns red gray; an inverting matrix with
    // translations in 0..255 turns red cyan.
    let gray = [
        0.213, 0.715, 0.072, 0.0, 0.0, 0.213, 0.715, 0.072, 0.0, 0.0, 0.213, 0.715, 0.072, 0.0,
        0.0, 0.0, 0.0, 0.0, 1.0, 0.0,
    ];
    let invert = [
        -1.0, 0.0, 0.0, 0.0, 255.0, 0.0, -1.0, 0.0, 0.0, 255.0, 0.0, 0.0, -1.0, 0.0, 255.0, 0.0,
        0.0, 0.0, 1.0, 0.0,
    ];
    for (m, want) in [(gray, 0xFF363636u32), (invert, 0xFF00FFFF)] {
        let mut o = Ops::default();
        o.paint_filtered(0, 0xFFFF0000, None, Some(&m));
        o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
        let (r, px) = render(&o.0);
        assert_eq!(r, Ok(()));
        let got = px[32 * 64 + 32];
        let close = (0..4).all(|i| (got >> (i * 8) & 0xFF).abs_diff(want >> (i * 8) & 0xFF) <= 2);
        assert!(close, "{got:08x} vs {want:08x}");
    }
}

#[test]
fn replays_effect_layers() {
    // A red 8x8 square in a layer blurred by radius 4, offset by 16 and faded to half.
    let mut o = Ops::default();
    o.op(op::SAVE_LAYER_EFFECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
    o.i(128).i(0).i(0);
    o.i(4).i(2).f(16.0).f(0.0).i(0); // chain: outer offset (input: content) ...
    o.i(1).f(4.0).f(4.0).i(3).i(0); // ... of an inner blur, decal edges
    o.paint(0, 0xFFFF0000, None);
    o.op(op::DRAW_RECT, 0).f(8.0).f(28.0).f(16.0).f(36.0);
    o.op(op::RESTORE, 0);
    let (r, px) = render(&o.0);
    assert_eq!(r, Ok(()));
    let at = |x: usize, y: usize| px[y * 64 + x];
    assert_eq!(at(12, 32), 0, "moved right by the offset");
    let center = at(28, 32);
    assert!(
        center >> 24 > 0 && center >> 24 < 0x80,
        "blurred and faded: {center:08x}"
    );
    assert!(at(28, 25) >> 24 > 0, "blur spreads past the square");

    // A view's render effect (Compose's blurred shadow): the content is clipped to the layer's
    // bounds, what the blur draws from it is not.
    let mut v = Ops::default();
    v.op(op::SAVE_LAYER_EFFECT, 0)
        .f(16.0)
        .f(16.0)
        .f(48.0)
        .f(48.0);
    v.i(255).i(0).i(0);
    v.i(1).f(4.0).f(4.0).i(3).i(0);
    v.paint(0, 0xFFFF0000, None);
    v.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
    v.op(op::RESTORE, 0);
    let (r, px) = render(&v.0);
    assert_eq!(r, Ok(()));
    let at = |x: usize, y: usize| px[y * 64 + x] >> 24;
    assert!(at(32, 32) > 0xF0, "solid inside");
    assert!((1..0x80).contains(&at(13, 32)), "blurred past the bounds");
    assert_eq!(at(2, 32), 0, "content outside the bounds clipped");

    // A clamped blur (Compose's default `Modifier.blur`) repeats the edges of the layer's
    // bounds, not of the canvas: the edge stays solid instead of fading out.
    let mut c = Ops::default();
    c.op(op::SAVE_LAYER_EFFECT, 0)
        .f(16.0)
        .f(16.0)
        .f(48.0)
        .f(48.0);
    c.i(255).i(0).i(0);
    c.i(1).f(4.0).f(4.0).i(0).i(0);
    c.paint(0, 0xFFFF0000, None);
    c.op(op::DRAW_RECT, 0).f(16.0).f(16.0).f(48.0).f(48.0);
    c.op(op::RESTORE, 0);
    let (r, px) = render(&c.0);
    assert_eq!(r, Ok(()));
    assert!(px[17 * 64 + 32] >> 24 > 0xF0, "clamped edge stays solid");

    // Effect chains nest at most MAX_EFFECT_DEPTH deep.
    let mut deep = Ops::default();
    deep.op(op::SAVE_LAYER_EFFECT, 0)
        .f(0.0)
        .f(0.0)
        .f(8.0)
        .f(8.0);
    deep.i(255).i(0).i(0);
    for _ in 0..=MAX_EFFECT_DEPTH + 1 {
        deep.i(5);
    }
    deep.i(0);
    assert!(render(&deep.0).0.is_err());
}

/// The frame light of [`render_frame`]: full ambient and spot alpha, so shadow colors keep the
/// alpha they were recorded with.
const LIGHT: Light = Light {
    pos: Point3 {
        x: 32.0,
        y: -64.0,
        z: 200.0,
    },
    radius: 100.0,
    ambient_alpha: 255,
    spot_alpha: 255,
};

fn render_frame(frame: &[List]) -> (Result<(), Malformed>, Vec<u32>) {
    render_frame_lit(frame, Some(LIGHT))
}

fn render_frame_lit(frame: &[List], light: Option<Light>) -> (Result<(), Malformed>, Vec<u32>) {
    let mut s = surfaces::raster_n32_premul((64, 64)).unwrap();
    let r = replay_frame(frame, s.canvas(), Target::Window, light);
    assert_eq!(s.canvas().save_count(), 1, "replay must restore the canvas");
    let pm = s.peek_pixels().unwrap();
    let px = (0..64 * 64)
        .map(|i| argb(pm.get_color((i % 64, i / 64))))
        .collect();
    (r, px)
}

fn list<'a>(ops: &'a Ops, nodes: &'a [i32], prologue: &'a Ops) -> List<'a> {
    List {
        ops: &ops.0,
        images: &[],
        nodes,
        prologue: &prologue.0,
        z: 0.0,
        id: 0,
        version: 0,
    }
}

#[test]
fn sorts_reorder_sections_by_z() {
    // Root: a section drawing nodes of Z +1 (red), 0 (green) and -1 (blue) in that order,
    // overlapping, then (after the section) a node of Z +1 in order. Each node fills the
    // canvas from its recorded matrix: the green one recorded under a translation of 32.
    let mut root = Ops::default();
    root.op(op::REORDER_BEGIN, 0);
    let patch = root.0.len();
    root.i(-1);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    root.op(op::TRANSLATE, 0).f(32.0).f(0.0);
    root.op(op::DRAW_RENDER_NODE, 1).i(1);
    root.op(op::TRANSLATE, 0).f(-32.0).f(0.0);
    root.op(op::DRAW_RENDER_NODE, 1).i(2);
    let end = root.0.len() as i32;
    root.op(op::REORDER_END, 0).i(3);
    for (node, dx) in [(0, 0.0), (1, 32.0), (2, 0.0)] {
        root.i(node)
            .f(1.0)
            .f(0.0)
            .f(dx)
            .f(0.0)
            .f(1.0)
            .f(0.0)
            .f(0.0)
            .f(0.0)
            .f(1.0);
    }
    root.0[patch..patch + 4].copy_from_slice(&end.to_le_bytes());
    let node = |color: u32| {
        let mut n = Ops::default();
        n.paint(0, color, None);
        n.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
        n
    };
    let (red, green, blue) = (node(0xFFFF0000), node(0xFF00FF00), node(0xFF0000FF));
    let none = Ops::default();
    let refs = [1, 2, 3];
    let leaf: [i32; 0] = [];
    let mut frame = [
        list(&root, &refs, &none),
        list(&red, &leaf, &none),
        list(&green, &leaf, &none),
        list(&blue, &leaf, &none),
    ];
    frame[1].z = 1.0;
    frame[3].z = -1.0;
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    // Blue first, green in order (from x 32), red last on top everywhere.
    assert_eq!(
        (px[10 * 64 + 8], px[10 * 64 + 40]),
        (0xFFFF0000, 0xFFFF0000)
    );

    // Red on the plane draws in order (first); blue still under it, green over it.
    frame[1].z = 0.0;
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    assert_eq!(
        (px[10 * 64 + 8], px[10 * 64 + 40]),
        (0xFFFF0000, 0xFF00FF00)
    );

    // A section never ended draws in order: blue last, on top.
    let mut open = Ops::default();
    open.op(op::REORDER_BEGIN, 0).i(-1);
    open.op(op::DRAW_RENDER_NODE, 1).i(0);
    open.op(op::DRAW_RENDER_NODE, 1).i(2);
    frame[0] = list(&open, &refs, &none);
    frame[1].z = 1.0;
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    assert_eq!(px[10 * 64 + 8], 0xFF0000FF);
}

#[test]
fn replays_render_nodes() {
    // Root: slot 0 green; draws node 0 (frame list 1), moves right, draws it again, then
    // a green rect with its own slot 0, which the node's slot 0 must not have replaced.
    let mut root = Ops::default();
    root.paint(0, 0xFF00FF00, None);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    root.op(op::TRANSLATE, 0).f(32.0).f(0.0);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    root.op(op::DRAW_RENDER_NODE, 0).i(1);
    root.op(op::DRAW_RECT, 0).f(0.0).f(48.0).f(8.0).f(56.0);
    // Node: a red 16x16 square in its own slot 0, at (8, 8) by its prologue and clipped to
    // 8x8 there; it also draws itself (cut off by the nesting limit).
    let mut node = Ops::default();
    node.paint(0, 0xFFFF0000, None);
    node.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(16.0).f(16.0);
    node.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut prologue = Ops::default();
    prologue.op(op::TRANSLATE, 0).f(8.0).f(8.0);
    prologue
        .op(op::CLIP_RECT, 0)
        .f(0.0)
        .f(0.0)
        .f(8.0)
        .f(8.0)
        .i(1);
    let none = Ops::default();
    let (root_refs, node_refs) = ([1, 0], [1]);
    let frame = [
        list(&root, &root_refs, &none),
        list(&node, &node_refs, &prologue),
    ];
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    let at = |x: usize, y: usize| px[y * 64 + x];
    let red = 0xFFFF0000;
    assert_eq!((at(10, 10), at(42, 10)), (red, red), "node drawn twice");
    assert_eq!((at(18, 18), at(4, 4)), (0, 0), "node clip and position");
    assert_eq!(at(36, 50), 0xFF00FF00, "root slot 0 kept across the node");

    // A node reference past the frame fails the op that draws it.
    let mut bad = Ops::default();
    bad.op(op::DRAW_RENDER_NODE, 0).i(0);
    let bad_refs = [5];
    let frame = [list(&bad, &bad_refs, &none)];
    assert_eq!(
        render_frame(&frame).0,
        Err(Malformed {
            offset: 0,
            node: None
        })
    );

    // A node's bad op fails the root op drawing it, and names the node's list and op.
    let mut draws = Ops::default();
    draws.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut nested = Ops::default();
    nested.op(op::SAVE, 0).op(op::DRAW_RENDER_NODE, 0).i(5);
    let frame = [
        list(&draws, &node_refs, &none),
        List {
            id: 7,
            ..list(&nested, &node_refs, &none)
        },
    ];
    let failed = render_frame(&frame).0.unwrap_err();
    assert_eq!(
        failed.to_string(),
        "malformed display list at byte 0 (in render node list 7: op 28 at byte 4)"
    );
    // Its prologue's, too.
    let mut bad_prologue = Ops::default();
    bad_prologue.op(op::TRANSLATE, 0).f(1.0);
    let frame = [
        list(&draws, &node_refs, &none),
        List {
            id: 9,
            ..list(&node, &node_refs, &bad_prologue)
        },
    ];
    assert_eq!(
        render_frame(&frame).0.unwrap_err().node,
        Some(Fault {
            list: 9,
            op: op::TRANSLATE,
            at: 0,
            prologue: true
        })
    );
}

#[test]
fn draws_shadows_away_from_the_light() {
    let mut o = Ops::default();
    o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    // Light above the canvas; a round rect at z 8 over y 16..40.
    o.op(op::DRAW_SHADOW, 0)
        .f(32.0)
        .f(-64.0)
        .f(200.0)
        .f(100.0)
        .f(8.0);
    o.i(0x40000000).i(0x80000000u32 as i32).i(0).i(0);
    o.f(16.0).f(16.0).f(48.0).f(40.0).f(4.0);
    let (r, px) = render(&o.0);
    assert_eq!(r, Ok(()));
    let red = |x: usize, y: usize| px[y * 64 + x] >> 16 & 0xff;
    let (above, below) = (red(32, 13), red(32, 43));
    assert!(
        below < above && above < 255,
        "above {above:x} below {below:x}"
    );
    assert_eq!(red(32, 63), 0xff, "far below stays clear");
}

#[test]
fn composes_shaders() {
    // dst: red -> blue left to right; src: transparent -> opaque green top to bottom.
    let mut o = Ops::default();
    o.paint_composed(0, 3, (0xFFFF0000, 0xFF0000FF), (0x0000FF00, 0xFF00FF00));
    o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
    let (r, pixels) = render(&o.0);
    assert_eq!(r, Ok(()));
    let px = |x: usize, y: usize| pixels[y * 64 + x];
    let (tl, tr, bl) = (px(0, 0), px(63, 0), px(0, 63));
    assert!(
        tl >> 16 & 0xFF > 0xF0 && tl & 0xFFFF < 0x0808,
        "src-over top left {tl:08x}"
    );
    assert!(
        tr & 0xFF > 0xF0 && tr >> 8 & 0xFFFF < 0x0808,
        "src-over top right {tr:08x}"
    );
    assert!(
        bl >> 8 & 0xFF > 0xF0 && bl >> 16 & 0xFF < 0x08,
        "src-over bottom {bl:08x}"
    );

    // Multiply (modulate): red times opaque green is black.
    let mut o = Ops::default();
    o.paint_composed(0, 13, (0xFFFF0000, 0xFFFF0000), (0xFF00FF00, 0xFF00FF00));
    o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
    let (r, pixels) = render(&o.0);
    assert_eq!(r, Ok(()));
    assert_eq!(pixels[32 * 64 + 32], 0xFF000000);
}

#[test]
fn blurs_with_a_mask_filter() {
    let mut o = Ops::default();
    o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    // A black fill with BlurMaskFilter(radius 8, NORMAL): sigma 0.57735 * 8 + 0.5.
    o.paint_head(0, 0xFF000000).i(0).i(0).f(0.0).i(0);
    o.i(1).f(5.1188).i(0);
    o.op(op::DRAW_RECT, 0).f(16.0).f(16.0).f(48.0).f(48.0);
    let (r, pixels) = render(&o.0);
    assert_eq!(r, Ok(()));
    let px = |x: usize, y: usize| pixels[y * 64 + x] & 0xFF;
    assert!(px(32, 32) < 0x10, "center stays dark: {:x}", px(32, 32));
    assert!(
        px(14, 32) < 0xF0,
        "blur reaches past the edge: {:x}",
        px(14, 32)
    );
    assert!(px(18, 32) > 0x10, "the edge softens: {:x}", px(18, 32));
}

#[test]
fn rejects_shaders_nested_too_deep() {
    let mut o = Ops::default();
    o.paint_head(0, 0xFF000000);
    for _ in 0..17 {
        o.i(5).i(3).i(0);
    }
    o.0.extend(std::iter::repeat_n(0u8, 4 * 40));
    assert_eq!(
        render(&o.0).0,
        Err(Malformed {
            offset: 0,
            node: None
        })
    );
}

#[test]
fn rejects_malformed() {
    let typeface = text::typeface_id("sans-serif", 400, false).unwrap();
    let cases: Vec<Vec<u8>> = vec![
        Ops::default().op(99, 0).0.clone(),
        Ops::default()
            .op(op::DRAW_RECT, 3)
            .f(0.0)
            .f(0.0)
            .f(1.0)
            .f(1.0)
            .0
            .clone(),
        Ops::default().op(op::DRAW_COLOR, 0).i(0).i(29).0.clone(),
        Ops::default()
            .op(op::DRAW_POINTS, 0)
            .i(0)
            .i(i32::MAX)
            .0
            .clone(),
        Ops::default()
            .op(op::CLIP_PATH, 0)
            .i(1)
            .i(0)
            .i(1)
            .i(0)
            .i(9)
            .0
            .clone(),
        Ops::default().op(op::PAINT, 16).0.clone(),
        {
            let mut o = Ops::default();
            o.op(op::DRAW_SHADOW, 0).f(0.0).f(0.0).f(1.0).f(1.0).f(1.0);
            o.i(0).i(0).i(0).i(2);
            o.0
        },
        {
            let mut o = Ops::default();
            o.op(op::PAINT, 0).i(0).i(0).i(3).f(0.0).f(4.0);
            o.f(12.0).f(1.0).f(0.0).f(0.0).i(typeface).i(0).i(0).i(0);
            o.0
        },
    ];
    for (k, c) in cases.iter().enumerate() {
        assert_eq!(
            render(c).0,
            Err(Malformed {
                offset: 0,
                node: None
            }),
            "case {k}"
        );
    }
}

#[test]
fn truncation_and_noise_never_panic() {
    let ops = sample().0;
    for n in 0..ops.len() {
        let _ = render(&ops[..n]);
    }
    let mut x = 0x2545F491u32;
    let mut noisy = ops.clone();
    for _ in 0..500 {
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        let i = x as usize % noisy.len();
        noisy[i] = (x >> 8) as u8;
        let _ = render(&noisy);
    }
}

/// Held by tests that draw layers: they compare the process-wide counts of `layers::stats`.
static LAYER_COUNTS: std::sync::Mutex<()> = std::sync::Mutex::new(());

/// A node list for the layer tests: `id`, `version`, fills its 32x32 bounds with `color`.
fn filled(color: u32) -> Ops {
    let mut o = Ops::default();
    o.paint(0, color, None);
    o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(32.0).f(32.0);
    o
}

/// A prologue translating by `dx` then drawing through a 32x32 kept layer of `alpha`.
fn layer_prologue(dx: f32, alpha: i32) -> Ops {
    let mut p = Ops::default();
    p.op(op::TRANSLATE, 0).f(dx).f(0.0);
    p.op(op::LAYER, 1).f(0.0).f(0.0).f(32.0).f(32.0);
    p.i(alpha).i(0).i(0).i(0);
    p
}

#[test]
fn keeps_layers_between_frames() {
    let _counts = LAYER_COUNTS.lock().unwrap_or_else(|e| e.into_inner());
    // A node drawn through a kept layer: moved, faded, re-recorded, then a frame without it.
    let mut root = Ops::default();
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let (red, blue) = (filled(0xFFFF0000), filled(0xFF0000FF));
    let frame = |node: &Ops, version: i32, prologue: &Ops, draw: bool| {
        let (r, px) = render_frame(&[
            List {
                id: 1,
                ..list(&root, if draw { &[1] } else { &[0] }, &Ops::default())
            },
            List {
                id: 7,
                version,
                ..list(node, &[], prologue)
            },
        ]);
        assert_eq!(r, Ok(()));
        px
    };
    let counts = || layers::stats();
    let at = |px: &[u32], x: usize| px[16 * 64 + x];
    let still = layer_prologue(0.0, 255);

    let start = counts();
    let px = frame(&red, 1, &still, true);
    assert_eq!(at(&px, 16), 0xFFFF0000);
    assert_eq!(counts()[0] - start[0], 1, "first frame: drawn in place");
    frame(&red, 1, &still, true);
    assert_eq!(
        counts()[0] - start[0],
        2,
        "seen again: rendered into the kept image"
    );
    let px = frame(&red, 1, &layer_prologue(32.0, 255), true);
    assert_eq!(counts()[0] - start[0], 2, "moved: not rendered again");
    assert_eq!(counts()[1] - start[1], 1, "moved: the kept image is reused");
    assert_eq!((at(&px, 16), at(&px, 48)), (0, 0xFFFF0000));
    let px = frame(&red, 1, &layer_prologue(0.0, 128), true);
    assert_eq!(counts()[1] - start[1], 2, "faded: reused");
    assert!(
        (0x7E..=0x81).contains(&(at(&px, 16) >> 24)),
        "{:08x}",
        at(&px, 16)
    );

    // A new recording refreshes it.
    let px = frame(&blue, 2, &still, true);
    assert_eq!(at(&px, 16), 0xFF0000FF);
    assert_eq!(counts()[0] - start[0], 3);

    // A frame of its root without it drops it: the next one draws in place again.
    frame(&blue, 2, &still, false);
    frame(&blue, 2, &still, true);
    assert_eq!(counts()[0] - start[0], 4, "dropped when not drawn");

    nested_layers_follow_their_content();
    unkept_layers_draw_in_place();
}

/// Part of [`keeps_layers_between_frames`] (the counters are the process's).
fn nested_layers_follow_their_content() {
    // Root -> outer layer (node 1) -> inner layer (node 2, red then blue).
    let mut root = Ops::default();
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut outer = Ops::default();
    outer.op(op::DRAW_RENDER_NODE, 0).i(0);
    let still = layer_prologue(0.0, 255);
    let (red, blue) = (filled(0xFFFF0000), filled(0xFF0000FF));
    let frame = |inner: &Ops, version: i32, outer_dx: f32| {
        let outer_prologue = layer_prologue(outer_dx, 255);
        let (r, px) = render_frame(&[
            List {
                id: 1,
                ..list(&root, &[1], &Ops::default())
            },
            List {
                id: 10,
                version: 1,
                ..list(&outer, &[2], &outer_prologue)
            },
            List {
                id: 11,
                version,
                ..list(inner, &[], &still)
            },
        ]);
        assert_eq!(r, Ok(()));
        px[16 * 64 + 16 + outer_dx as usize]
    };
    assert_eq!(frame(&red, 1, 0.0), 0xFFFF0000);
    frame(&red, 1, 0.0);
    let reused = layers::stats()[1];
    assert_eq!(frame(&red, 1, 16.0), 0xFFFF0000);
    assert_eq!(layers::stats()[1] - reused, 1, "the outer image alone");
    let rendered = layers::stats()[0];
    assert_eq!(
        frame(&blue, 2, 16.0),
        0xFF0000FF,
        "the inner change reaches the outer"
    );
    assert_eq!(layers::stats()[0] - rendered, 2, "both drawn in place");
}

/// Part of [`keeps_layers_between_frames`]: a `LAYER` of slot 3 (`droiduin.no_layer_cache`)
/// is drawn in place every frame, with its paint.
fn unkept_layers_draw_in_place() {
    let mut root = Ops::default();
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut prologue = Ops::default();
    prologue.op(op::LAYER, 3).f(0.0).f(0.0).f(32.0).f(32.0);
    prologue.i(128).i(0).i(0).i(0);
    let red = filled(0xFFFF0000);
    let start = layers::stats();
    for _ in 0..3 {
        let (r, px) = render_frame(&[
            List {
                id: 20,
                ..list(&root, &[1], &Ops::default())
            },
            List {
                id: 21,
                version: 1,
                ..list(&red, &[], &prologue)
            },
        ]);
        assert_eq!(r, Ok(()));
        assert!((0x7E..=0x81).contains(&(px[16 * 64 + 16] >> 24)));
    }
    let end = layers::stats();
    assert_eq!((end[0] - start[0], end[1] - start[1]), (3, 0));
}

#[test]
fn effect_layers_draw_past_the_node() {
    let _counts = LAYER_COUNTS.lock().unwrap_or_else(|e| e.into_inner());
    // A 32x32 node at (16, 0) blurred by a render effect (decal edges), drawn in place and
    // then from its kept image: the blur spreads past the node's bounds both times.
    let mut root = Ops::default();
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut prologue = Ops::default();
    prologue.op(op::TRANSLATE, 0).f(16.0).f(0.0);
    prologue.op(op::LAYER, 1).f(0.0).f(0.0).f(32.0).f(32.0);
    prologue.i(255).i(0).i(0);
    prologue.i(1).f(8.0).f(8.0).i(3).i(0);
    let red = filled(0xFFFF0000);
    for pass in ["in place", "kept"] {
        let (r, px) = render_frame(&[
            List {
                id: 30,
                ..list(&root, &[1], &Ops::default())
            },
            List {
                id: 31,
                version: 1,
                ..list(&red, &[], &prologue)
            },
        ]);
        assert_eq!(r, Ok(()));
        let at = |x: usize, y: usize| px[y * 64 + x] >> 24;
        assert!(at(32, 16) > 0xF0, "{pass}: solid inside");
        assert!((1..0x80).contains(&at(12, 16)), "{pass}: left of the node");
        assert!((1..0x80).contains(&at(32, 35)), "{pass}: below the node");
    }
}

#[test]
fn holes_reach_the_canvas_under_their_layers() {
    let _counts = LAYER_COUNTS.lock().unwrap_or_else(|e| e.into_inner());
    // A white window; a layer at x 16 drawing a second layer: red, a hole at (4,4)-(28,28)
    // punched under a clip to the top half, then a small blue square inside the hole. As
    // hwui, the hole goes through both layers to the window, where the clip let it, and
    // spares what the layer draws after it, from the first frame on.
    let mut root = Ops::default();
    root.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut outer = Ops::default();
    outer.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut inner = filled(0xFFFF0000);
    inner.op(op::SAVE, 0);
    inner
        .op(op::CLIP_RECT, 0)
        .f(0.0)
        .f(0.0)
        .f(32.0)
        .f(16.0)
        .i(1);
    inner.op(op::PUNCH_HOLE, 0).f(4.0).f(4.0).f(28.0).f(28.0);
    inner.f(0.0).f(0.0).f(1.0);
    inner.op(op::RESTORE, 0);
    inner.paint(1, 0xFF0000FF, None);
    inner.op(op::DRAW_RECT, 1).f(10.0).f(8.0).f(14.0).f(12.0);
    let (moved, still) = (layer_prologue(16.0, 255), holed(&layer_prologue(0.0, 255)));
    for pass in ["in place", "rendered", "kept"] {
        let (r, px) = render_frame(&[
            List {
                id: 40,
                ..list(&root, &[1], &Ops::default())
            },
            List {
                id: 41,
                version: 1,
                ..list(&outer, &[2], &moved)
            },
            List {
                id: 42,
                version: 1,
                ..list(&inner, &[], &still)
            },
        ]);
        assert_eq!(r, Ok(()));
        let at = |x: usize, y: usize| px[y * 64 + x];
        assert_eq!(at(4, 6), 0xFFFFFFFF, "{pass}: the window beside the layers");
        assert_eq!(at(18, 6), 0xFFFF0000, "{pass}: the layer around the hole");
        assert_eq!(at(28, 10), 0xFF0000FF, "{pass}: drawn after the hole");
        assert_eq!(
            at(32, 20),
            0xFFFF0000,
            "{pass}: the hole's part outside the clip"
        );
        assert_eq!(at(32, 6), 0, "{pass}: the hole, through to the window");
    }
}

/// `prologue` of a node whose list punches holes: `HOLES` first.
fn holed(prologue: &Ops) -> Ops {
    let mut p = Ops::default();
    p.op(op::HOLES, 0);
    p.0.extend_from_slice(&prologue.0);
    p
}

#[test]
fn holes_keep_the_round_clips_around_them() {
    let _counts = LAYER_COUNTS.lock().unwrap_or_else(|e| e.into_inner());
    // A white window; a red layer at x 16 drawing a card clipped to a round rect of radius
    // 12, which draws a surface punching its whole 32x32 bounds. As hwui, the hole in the
    // window is round too: the layer's corners stay red, not the window's white.
    let mut root = Ops::default();
    root.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut layer = filled(0xFFFF0000);
    layer.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut card = Ops::default();
    card.op(op::DRAW_RENDER_NODE, 0).i(0);
    let mut round = Ops::default();
    round
        .op(op::CLIP_RRECT, 0)
        .f(0.0)
        .f(0.0)
        .f(32.0)
        .f(32.0)
        .f(12.0);
    let mut surface = Ops::default();
    surface.op(op::PUNCH_HOLE, 0).f(0.0).f(0.0).f(32.0).f(32.0);
    surface.f(0.0).f(0.0).f(1.0);
    let moved = layer_prologue(16.0, 255);
    let holes = holed(&Ops::default());
    for pass in ["in place", "rendered", "kept"] {
        let (r, px) = render_frame(&[
            List {
                id: 50,
                ..list(&root, &[1], &Ops::default())
            },
            List {
                id: 51,
                version: 1,
                ..list(&layer, &[2], &moved)
            },
            List {
                id: 52,
                version: 1,
                ..list(&card, &[3], &round)
            },
            List {
                id: 53,
                version: 1,
                ..list(&surface, &[], &holes)
            },
        ]);
        assert_eq!(r, Ok(()));
        let at = |x: usize, y: usize| px[y * 64 + x];
        assert_eq!(at(32, 16), 0, "{pass}: the hole");
        assert_eq!(at(17, 1), 0xFFFF0000, "{pass}: the card's round corner");
        assert_eq!(at(46, 30), 0xFFFF0000, "{pass}: the card's round corner");
        assert_eq!(at(8, 16), 0xFFFFFFFF, "{pass}: the window beside the layer");
    }
}

#[test]
fn a_new_hole_in_a_kept_layer_shows_on_its_first_frame() {
    let _counts = LAYER_COUNTS.lock().unwrap_or_else(|e| e.into_inner());
    // A blue layer, kept over two frames; then its node records a surface punching its left
    // half. That first frame already shows the window's hole (hwui's pre-pass), then kept.
    let mut root = Ops::default();
    root.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let plain = filled(0xFF0000FF);
    let mut punched = filled(0xFF0000FF);
    punched.op(op::PUNCH_HOLE, 0).f(0.0).f(0.0).f(16.0).f(32.0);
    punched.f(0.0).f(0.0).f(1.0);
    let prologue = layer_prologue(0.0, 255);
    let holes = holed(&prologue);
    for (version, node, prologue, hole) in [
        (1, &plain, &prologue, false),
        (1, &plain, &prologue, false),
        (2, &punched, &holes, true),
        (2, &punched, &holes, true),
        (2, &punched, &holes, true),
    ] {
        let (r, px) = render_frame(&[
            List {
                id: 60,
                ..list(&root, &[1], &Ops::default())
            },
            List {
                id: 61,
                version,
                ..list(node, &[], prologue)
            },
        ]);
        assert_eq!(r, Ok(()));
        let left = if hole { 0 } else { 0xFF0000FF };
        assert_eq!(px[16 * 64 + 8], left, "version {version}: the left half");
        assert_eq!(
            px[16 * 64 + 24],
            0xFF0000FF,
            "version {version}: the right half"
        );
    }
}

#[test]
fn a_hole_outside_layers_erases_by_its_alpha() {
    let mut o = Ops::default();
    o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    o.op(op::PUNCH_HOLE, 0).f(0.0).f(0.0).f(32.0).f(64.0);
    o.f(0.0).f(0.0).f(0.5);
    let (r, px) = render(&o.0);
    assert_eq!(r, Ok(()));
    assert!((0x7E..=0x81).contains(&(px[16 * 64 + 16] >> 24)));
    assert_eq!(px[16 * 64 + 48], 0xFFFFFFFF);
}

/// Replays `ops` onto a 64x64 white surface as `target`; returns the ARGB pixels.
fn render_on_white(ops: &[u8], images: &[Option<Image>], target: Target) -> Vec<u32> {
    let mut s = surfaces::raster_n32_premul((64, 64)).unwrap();
    s.canvas().clear(Color::WHITE);
    assert_eq!(replay(ops, images, s.canvas(), target), Ok(()));
    let pm = s.peek_pixels().unwrap();
    (0..64 * 64)
        .map(|i| argb(pm.get_color((i % 64, i / 64))))
        .collect()
}

#[test]
fn modulates_alpha_until_restored() {
    let mut o = Ops::default();
    o.paint(0, 0xFF000000, None);
    o.op(op::SAVE, 0);
    // Two multipliers multiply: 0.5 * 0.5.
    o.op(op::MODULATE_ALPHA, 0).f(0.5);
    o.op(op::SAVE, 0);
    o.op(op::MODULATE_ALPHA, 0).f(0.5);
    o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(16.0).f(64.0);
    o.op(op::RESTORE, 0);
    o.op(op::DRAW_RECT, 0).f(16.0).f(0.0).f(32.0).f(64.0);
    o.op(op::DRAW_COLOR, 0).i(0xFF000000u32 as i32).i(3);
    o.op(op::RESTORE, 0);
    o.op(op::DRAW_RECT, 0).f(48.0).f(0.0).f(64.0).f(64.0);
    let px = render_on_white(&o.0, &[], Target::Window);
    let red = |x: usize| px[32 * 64 + x] >> 16 & 0xFF;
    // Black at alpha 63 (255 * 0.25, truncated) and 127 over white, then the color at 127 over
    // all of it; past the restore, opaque.
    assert!((0x5E..=0x62).contains(&red(8)), "{:x}", red(8));
    assert!((0x3E..=0x42).contains(&red(24)), "{:x}", red(24));
    assert!((0x7E..=0x82).contains(&red(40)), "{:x}", red(40));
    assert_eq!(red(56), 0, "multiplier ends at its restore");
    let mut bad = Ops::default();
    bad.op(op::MODULATE_ALPHA, 0).f(1.5);
    assert_eq!(
        render(&bad.0).0,
        Err(Malformed {
            offset: 0,
            node: None
        })
    );
}

#[test]
fn draws_shadow_layers_with_the_shadow_color() {
    let mut o = Ops::default();
    // A half-transparent red rect whose shadow layer (radius 1, offset 8, 0) is opaque black:
    // hwui draws the shadow with the shadow color alone, alpha included.
    o.paint_head(0, 0x80FF0000).i(0).i(0);
    o.f(1.0).f(8.0).f(0.0).i(0xFF000000u32 as i32);
    o.i(0).i(0);
    o.op(op::DRAW_RECT, 0).f(8.0).f(8.0).f(24.0).f(56.0);
    let px = render_on_white(&o.0, &[], Target::Window);
    let at = |x: usize| px[32 * 64 + x];
    assert_eq!(at(29) & 0xFFFFFF, 0, "opaque shadow: {:08x}", at(29));
    assert_eq!(at(12) >> 16 & 0xFF, 0xFF, "the draw over white");
    assert!(
        at(12) & 0xFF > 0x70,
        "half-transparent draw: {:08x}",
        at(12)
    );
    assert!(
        at(20) & 0xFF < 0x10,
        "the draw over its shadow: {:08x}",
        at(20)
    );
}

/// A 32x32 alpha-only image, opaque in its middle 16x16.
fn alpha_square() -> Image {
    use skia_safe::{AlphaType, ColorType, Data, ImageInfo, images};
    let mut a = [0u8; 32 * 32];
    for y in 8..24 {
        a[y * 32 + 8..y * 32 + 24].fill(0xFF);
    }
    let info = ImageInfo::new((32, 32), ColorType::Alpha8, AlphaType::Premul, None);
    images::raster_from_data(&info, Data::new_copy(&a), 32).unwrap()
}

#[test]
fn blurs_alpha_bitmaps_on_software_canvases() {
    let mut o = Ops::default();
    // Black, BlurMaskFilter(radius 4, NORMAL): sigma 0.57735 * 4 + 0.5.
    o.paint_head(0, 0xFF000000).i(0).i(0).f(0.0).i(0);
    o.i(1).f(2.8094).i(0);
    o.op(op::DRAW_IMAGE_RECT, 1).i(0);
    for v in [0.0, 0.0, 32.0, 32.0, 16.0, 16.0, 48.0, 48.0] {
        o.f(v);
    }
    let images = [Some(alpha_square())];
    let soft = render_on_white(&o.0, &images, Target::Bitmap);
    let hard = render_on_white(&o.0, &images, Target::Window);
    let red = |px: &[u32], x: usize| px[32 * 64 + x] >> 16 & 0xFF;
    // Software: the square's alpha blurs past its edge (x 24) and softens inside it.
    assert!(red(&soft, 22) < 0xF0, "{:x}", red(&soft, 22));
    assert!(red(&soft, 25) > 0x20, "{:x}", red(&soft, 25));
    assert!(red(&soft, 32) < 0x08, "{:x}", red(&soft, 32));
    // hwui (Ganesh): the destination rect blurs; the square inside it stays sharp.
    assert_eq!((red(&hard, 22), red(&hard, 25)), (0xFF, 0));
}

/// A section of two red 16x16 casters at x 8 and x 20 (overlapping), Z `za` and `zb`, light
/// above the canvas; the red channel of the pixel inside the first, just left of the second.
fn caster_pair(za: f32, zb: f32) -> u32 {
    let mut root = Ops::default();
    root.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
    root.op(op::REORDER_BEGIN, 0);
    let patch = root.0.len();
    root.i(-1);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    root.op(op::DRAW_RENDER_NODE, 1).i(1);
    let end = root.0.len() as i32;
    root.op(op::REORDER_END, 0).i(2);
    for node in 0..2 {
        root.i(node);
        for v in [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0] {
            root.f(v);
        }
    }
    root.0[patch..patch + 4].copy_from_slice(&end.to_le_bytes());
    let mut node = Ops::default();
    node.paint(0, 0xFFFF0000, None);
    node.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(16.0).f(16.0);
    let prologue = |x: f32, z: f32| {
        let mut p = Ops::default();
        p.op(op::TRANSLATE, 0).f(x).f(16.0);
        p.op(op::DRAW_SHADOW, 1).f(0.0).f(0.0).f(z).f(1.0);
        p.i(0x40000000).i(0x80000000u32 as i32).i(0);
        p.f(0.0).f(0.0).f(16.0).f(16.0).f(0.0);
        p
    };
    let (pa, pb) = (prologue(8.0, za), prologue(20.0, zb));
    let none = Ops::default();
    let (refs, leaf) = ([1, 2], []);
    let mut frame = [
        list(&root, &refs, &none),
        list(&node, &leaf, &pa),
        list(&node, &leaf, &pb),
    ];
    frame[1].z = za;
    frame[2].z = zb;
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    px[24 * 64 + 19]
}

#[test]
fn casters_at_one_height_shadow_together() {
    // hwui SHADOW_DELTA: both shadows first, then both casters; the first stays clean red.
    assert_eq!(caster_pair(8.0, 8.0), 0xFFFF0000);
    // Further apart, the higher caster's shadow falls on the lower one.
    let shaded = caster_pair(8.0, 16.0);
    assert!(shaded >> 16 & 0xff < 0xff, "{shaded:08x}");
}

/// A `PROJECTION` op with `flags` and, for the outline flag, a `w` x `h` rect outline.
fn projection(flags: i32, w: f32, h: f32) -> Ops {
    let mut p = Ops::default();
    p.op(op::PROJECTION, 0).i(flags);
    if flags & 4 != 0 {
        p.i(0).f(0.0).f(0.0).f(w).f(h).f(0.0);
    }
    p
}

#[test]
fn projects_backwards_onto_the_ancestor_background() {
    // Root (black) draws view P: its background node R (receiver, white over 64x32), then
    // child C at (40, 8), clipped to 8x8, whose background node B projects backwards (a green
    // circle of radius 20 around C's center) and whose content is a blue 8x8 square.
    let mut root = Ops::default();
    root.op(op::DRAW_COLOR, 0).i(0xFF000000u32 as i32).i(3);
    root.op(op::DRAW_RENDER_NODE, 0).i(0);
    let p_prologue = projection(4, 64.0, 32.0);
    let mut p = Ops::default();
    p.op(op::DRAW_RENDER_NODE, 0).i(0);
    p.op(op::DRAW_RENDER_NODE, 0).i(1);
    let r_prologue = projection(2, 0.0, 0.0);
    let mut r = Ops::default();
    r.paint(0, 0xFFFFFFFF, None);
    r.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(32.0);
    let mut c_prologue = Ops::default();
    c_prologue.op(op::TRANSLATE, 0).f(40.0).f(8.0);
    c_prologue
        .op(op::CLIP_RECT, 0)
        .f(0.0)
        .f(0.0)
        .f(8.0)
        .f(8.0)
        .i(1);
    let mut c = Ops::default();
    c.op(op::DRAW_RENDER_NODE, 0).i(0);
    c.paint(0, 0xFF0000FF, None);
    c.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(8.0).f(8.0);
    let b_prologue = projection(3, 0.0, 0.0);
    let mut b = Ops::default();
    b.paint(0, 0xFF00FF00, None);
    b.op(op::DRAW_CIRCLE, 0).f(4.0).f(4.0).f(20.0);
    let (root_refs, p_refs, c_refs, leaf) = ([1], [2, 3], [4], []);
    let none = Ops::default();
    let mut frame = [
        list(&root, &root_refs, &none),
        list(&p, &p_refs, &p_prologue),
        list(&r, &leaf, &r_prologue),
        list(&c, &c_refs, &c_prologue),
        list(&b, &leaf, &b_prologue),
    ];
    let (res, px) = render_frame(&frame);
    assert_eq!(res, Ok(()));
    let at = |x: usize, y: usize| px[y * 64 + x];
    assert_eq!(at(30, 12), 0xFF00FF00, "projected past the child's clip");
    assert_eq!(at(42, 10), 0xFF0000FF, "under the child's content");
    assert_eq!(
        at(44, 34),
        0xFF000000,
        "clipped to the receiver list's outline"
    );
    assert_eq!(at(4, 4), 0xFFFFFFFF, "outside the ripple");

    // Not projecting, B draws in place, inside C's clip.
    frame[4].prologue = &r_prologue.0;
    let (res, px) = render_frame(&frame);
    assert_eq!(res, Ok(()));
    assert_eq!(px[12 * 64 + 30], 0xFFFFFFFF);
}

#[test]
fn culls_off_screen_nodes_in_a_section_and_draws_the_next() {
    // Root: an open section drawing a node off the canvas (x 100), the same node twice under
    // it, then, after a translate, on screen; then the off-screen node and a green one at 20.
    // The culled run keeps the matrix it saw, and a translate between ends it.
    let mut root = Ops::default();
    root.op(op::REORDER_BEGIN, 0).i(-1);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    root.op(op::TRANSLATE, 0).f(-100.0).f(0.0);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    root.op(op::TRANSLATE, 0).f(100.0).f(0.0);
    root.op(op::DRAW_RENDER_NODE, 1).i(0);
    root.op(op::DRAW_RENDER_NODE, 1).i(1);
    let mut red = Ops::default();
    red.op(op::DRAW_COLOR, 0).i(0xFFFF0000u32 as i32).i(3);
    let mut green = Ops::default();
    green.op(op::DRAW_COLOR, 0).i(0xFF00FF00u32 as i32).i(3);
    let at = |x: f32| {
        let mut p = Ops::default();
        p.op(op::TRANSLATE, 0).f(x).f(0.0);
        p.op(op::CLIP_RECT, 0).f(0.0).f(0.0).f(16.0).f(16.0).i(1);
        p
    };
    let (far, near) = (at(100.0), at(20.0));
    let (root_refs, leaf, none) = ([1, 2], [], Ops::default());
    let frame = [
        list(&root, &root_refs, &none),
        list(&red, &leaf, &far),
        list(&green, &leaf, &near),
    ];
    let (r, px) = render_frame(&frame);
    assert_eq!(r, Ok(()));
    assert_eq!(px[8 * 64 + 8], 0xFFFF0000, "red, once translated on screen");
    assert_eq!(px[8 * 64 + 28], 0xFF00FF00, "green after the culled red");
    assert_eq!(px[8 * 64 + 40], 0, "nothing else");
}
