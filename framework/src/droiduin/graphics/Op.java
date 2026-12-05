package droiduin.graphics;

/**
 * Op codes of a {@link DisplayList}; must match {@code natives/graphics/replay/mod.rs}. Words after the
 * header are 4-byte ints (i) or floats (f). "slot" is the header arg.
 *
 * <pre>
 * SAVE                -
 * SAVE_LAYER          f l t r b, i hasBounds; slot = paint slot + 1, 0 for none
 * SAVE_LAYER_ALPHA    f l t r b, i hasBounds, i alpha
 * RESTORE             -
 * RESTORE_TO_COUNT    i count
 * TRANSLATE / SCALE / SKEW   f x y
 * ROTATE              f degrees
 * CONCAT / SET_MATRIX f[9] (Android order)
 * CONCAT_44           f[16] (Matrix44: row-major, as SkM44::RowMajor)
 * CLIP_RECT           f l t r b, i clipOp (0 difference, 1 intersect)
 * CLIP_PATH           i clipOp, path
 * CLIP_RRECT          f l t r b radius; intersects an anti-aliased round rect, as hwui clips
 *                     a render node to a round-rect outline (SkCanvas::clipRRect)
 * PUNCH_HOLE          f l t r b radiusX radiusY alpha; erases the round rect (alpha: how
 *                     much) from the canvas and from what every compositing layer around it
 *                     is drawn onto, down to the window: a SurfaceView's surface, below the
 *                     window, shows through (hwui `Canvas::punchHole`)
 * DRAW_COLOR          i argb, i blendMode
 * DRAW_PAINT          -
 * DRAW_RECT / DRAW_OVAL       f l t r b
 * DRAW_RRECT          f l t r b rx ry
 * DRAW_CIRCLE         f cx cy r
 * DRAW_ARC            f l t r b start sweep, i useCenter
 * DRAW_LINE           f x0 y0 x1 y1
 * DRAW_POINTS         i mode (0 points, 1 lines), i n, f[n] (x, y pairs)
 * DRAW_PATH           path
 * DRAW_TEXT           f x y, i bidi (Paint.BIDI_*: 2 first-strong, 4/5 forced LTR/RTL), i n,
 *                     u16[n] padded to 4; replay shapes the text (cached per thread) and adds
 *                     the paint's underline / strike-through
 * DRAW_GLYPHS         i typeface (native face id of the Font), i n, u16[n] glyph ids padded to
 *                     4, f[2n] positions (x, y); drawn at the paint's size, scale, skew and
 *                     flags
 * DRAW_IMAGE_RECT     i object, f src l t r b, f dst l t r b; slot = paint slot + 1, 0 for none
 * DRAW_IMAGE_LATTICE  i object, i nx, i ny, f dst l t r b, i[nx] xDivs, i[ny] yDivs (nine-patch
 *                     stretch pairs, as Skia's lattice); slot = paint slot + 1, 0 for none
 * DRAW_RENDER_NODE    i node: index into the list's node table; replays that node's current
 *                     recording after its property prologue, as native replay keeps them
 *                     (see {@link Frame}); slot 1 when
 *                     drawn in a reorder section (Canvas.enableZ)
 * DRAW_SHADOW         f lightX lightY lightZ lightRadius (device px) z, i ambientArgb, i spotArgb,
 *                     i transparentOccluder, i kind: 0 round rect (f l t r b radius), 1 path
 *                     (path); Skia's ambient + spot shadow of that outline. Slot 1 (a render
 *                     node's prologue): f a b c, the plane z = a*x + b*y + c (hwui's Z
 *                     parameters), f casterAlpha, i ambientColor, i spotColor, then the
 *                     outline as above; drawn only when the node is drawn in a reorder
 *                     section, under the light of the frame replaying it (none: not drawn),
 *                     whose ambient and spot alpha times casterAlpha scale the colors' alpha,
 *                     transparent occluder when casterAlpha &lt; 1
 * SAVE_LAYER_EFFECT   f l t r b, i alpha, i blendMode + 1 (0 src-over), colorFilter, effect;
 *                     a layer composited with that alpha, mode and filter through the
 *                     effect's image filter
 * LAYER               the SAVE_LAYER_EFFECT record over f 0 0 width height; slot 1 hardware,
 *                     2 software (View.LAYER_TYPE_*), 3 never kept (drawn in place every
 *                     frame: droiduin.no_layer_cache). Only as the last op of a render node's
 *                     prologue: the node's drawing composited as one image with that paint,
 *                     kept between frames while the node's content is unchanged (its
 *                     recording, and transitively those of the nodes it draws, their
 *                     properties and bitmaps); see replay/layers.rs
 * REORDER_BEGIN       i offset of the section's REORDER_END op (-1 while open: then nodes
 *                     draw in order); starts a reorder section (Canvas.enableZ), as hwui's
 *                     reorder barriers: nodes of negative Z draw here, sorted by Z
 * CLIP_SHADER         i clipOp, shader; clips to the shader's alpha
 * DRAW_VERTICES       i mode (Canvas.VertexMode ordinal), i n, i nIndices, i flags (1 texs,
 *                     2 colors), i object (-1: the paint's shader, used only with texs; else
 *                     that bitmap's shader, the paint's filter sampling), f[2n] positions,
 *                     [f[2n] texs], [i[n] argb], u16[nIndices] padded to 4; blended with the
 *                     shader by modulate, else the vertex colors replace the paint color (as
 *                     hwui); slot = paint slot + 1, 0 for none
 * MODULATE_ALPHA      f alpha (0..1); multiplies the alpha of every later draw's paint (not
 *                     layers' paints, nor elevation shadows) until the canvas restores below
 *                     its save count here: a view or render node without overlapping
 *                     rendering faded without a layer (hwui's AlphaFilterCanvas). Paint
 *                     draws also draw the paint's shadow layer first, offset, with the shadow
 *                     color and a blur mask filter (hwui's BlurDrawLooper)
 * REORDER_END         i n, then n x (i node, f[9] matrix at its draw); the section's render
 *                     nodes. Nodes of non-zero Z are skipped at their DRAW_RENDER_NODE; those
 *                     of positive Z draw here sorted by Z (ties in order), with shadows, each
 *                     under the list's initial matrix times its recorded one; the shadows of
 *                     casters within 0.1 of the previous one's Z draw before those casters
 * PROJECTION          i flags (1 project backwards, 2 projection receiver, 4 outline), then
 *                     with flag 4 an outline: i kind, 0 round rect (f l t r b radius), 1 path
 *                     (path). Only first in a render node's prologue (after HOLES): a node
 *                     projecting backwards draws right after the receiver drawn by its nearest
 *                     ancestor list that draws one (not its parent's), clipped to that list's
 *                     node's outline (flag 4), as hwui's projection
 * HOLES               -; first in a render node's prologue (before PROJECTION) when the node's
 *                     list punches holes (PUNCH_HOLE): a compositing layer around the node
 *                     punches them into what it is drawn onto before it draws (hwui
 *                     `RenderNode::hasHolePunches`)
 * PAINT               paint record, defines slot:
 *                     i argb, i flags (Paint flags), i style | cap << 2 | join << 4 | align << 6
 *                     | (blendMode + 1) << 8, f strokeWidth miter textSize textScaleX textSkewX
 *                     letterSpacing, i typeface, i fontFeatures (native id), shader,
 *                     colorFilter, f shadowRadius (0: none) [f dx dy, i argb], pathEffect,
 *                     maskFilter
 * shader: i kind (0 none, SHADER_*), then for gradients i tile, i n, f[4] geometry (linear
 *         x0 y0 x1 y1, radial cx cy r -, sweep cx cy - -), i hasMatrix [f[9]], i[n] colors,
 *         i hasPos [f[n]]; for SHADER_IMAGE (and SHADER_IMAGE_RAW, sampled without color
 *         conversion) i object, i tileX, i tileY, i filterMode (BitmapShader's; DEFAULT
 *         takes the paint's FILTER_BITMAP_FLAG at the top level, else nearest), i maxAniso
 *         (0: none), i hasMatrix [f[9]]; for
 *         SHADER_COMPOSE i blendMode (SkBlendMode), i hasMatrix [f[9]], shader A (dst),
 *         shader B (src); for SHADER_RUNTIME i effect (native table id), i hasMatrix [f[9]],
 *         i n, i[n] uniform block, then per child of the effect a shader record (shader
 *         children) or colorFilter record (color filter children; blenders write nothing);
 *         nested at most 16 deep
 * colorFilter: i kind (0 none, 1 blend), then i argb, i blendMode
 * maskFilter: i kind (0 none, 1 blur f sigma, i style: SkBlurStyle normal, solid, outer, inner)
 * effect: i kind (RenderEffect.write): 0 the layer's content; 1 blur f radiusX radiusY,
 *         i tile (Shader.TileMode), effect input; 2 offset f dx dy, effect input; 3 color
 *         filter colorFilter, effect input; 4 chain effect outer, effect inner; 5 not drawn,
 *         effect input; 6 runtime shader i effect, i child (the shader child bound to the
 *         layer's content, -1 for none), i n, i[n] uniform block
 *
 * object: index into the list's object table (bitmaps), passed to replay as native handles;
 *         images are drawn with nearest sampling unless the paint has FILTER_BITMAP_FLAG.
 *
 * path:  i fillType, i nVerbs, i nCoords, u8[nVerbs] padded to 4, f[nCoords]
 *        verbs MOVE(x y) LINE(x y) QUAD(x1 y1 x2 y2) CONIC(x1 y1 x2 y2 w) CUBIC(6) CLOSE
 * </pre>
 */
public final class Op {
    private Op() {}

    public static final int SAVE = 1;
    public static final int SAVE_LAYER = 2;
    public static final int SAVE_LAYER_ALPHA = 3;
    public static final int RESTORE = 4;
    public static final int RESTORE_TO_COUNT = 5;
    public static final int TRANSLATE = 6;
    public static final int SCALE = 7;
    public static final int ROTATE = 8;
    public static final int SKEW = 9;
    public static final int CONCAT = 10;
    public static final int SET_MATRIX = 11;
    public static final int CLIP_RECT = 12;
    public static final int CLIP_PATH = 13;
    public static final int DRAW_COLOR = 14;
    public static final int DRAW_PAINT = 15;
    public static final int DRAW_RECT = 16;
    public static final int DRAW_RRECT = 17;
    public static final int DRAW_OVAL = 18;
    public static final int DRAW_CIRCLE = 19;
    public static final int DRAW_ARC = 20;
    public static final int DRAW_LINE = 21;
    public static final int DRAW_POINTS = 22;
    public static final int DRAW_PATH = 23;
    public static final int DRAW_TEXT = 24;
    public static final int PAINT = 25;
    public static final int DRAW_IMAGE_RECT = 26;
    public static final int DRAW_IMAGE_LATTICE = 27;
    public static final int DRAW_RENDER_NODE = 28;
    public static final int DRAW_SHADOW = 29;
    public static final int SAVE_LAYER_EFFECT = 30;
    public static final int REORDER_BEGIN = 31;
    public static final int REORDER_END = 32;
    public static final int CLIP_SHADER = 33;
    public static final int DRAW_VERTICES = 34;
    public static final int DRAW_GLYPHS = 35;
    public static final int LAYER = 36;
    public static final int MODULATE_ALPHA = 37;
    public static final int CONCAT_44 = 38;
    public static final int PROJECTION = 39;
    public static final int CLIP_RRECT = 40;
    public static final int PUNCH_HOLE = 41;
    public static final int HOLES = 42;

    public static final int VERB_MOVE = 0;
    public static final int VERB_LINE = 1;
    public static final int VERB_QUAD = 2;
    public static final int VERB_CONIC = 3;
    public static final int VERB_CUBIC = 4;
    public static final int VERB_CLOSE = 5;

    public static final int SHADER_NONE = 0;
    public static final int SHADER_LINEAR = 1;
    public static final int SHADER_RADIAL = 2;
    public static final int SHADER_SWEEP = 3;
    public static final int SHADER_IMAGE = 4;
    public static final int SHADER_COMPOSE = 5;
    public static final int SHADER_IMAGE_RAW = 6;
    public static final int SHADER_RUNTIME = 7;
    /** A gradient with six geometry floats: start x, y, radius, end x, y, radius. */
    public static final int SHADER_TWO_POINT_CONICAL = 8;
}
