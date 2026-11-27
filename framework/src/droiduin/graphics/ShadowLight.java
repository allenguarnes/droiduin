package droiduin.graphics;

import android.content.Context;
import android.content.res.Resources;
import android.util.DisplayMetrics;
import android.util.TypedValue;

/**
 * The light elevation shadows are cast from, from a theme's {@code Lighting} attributes as
 * hwui reads them ({@code ThreadedRenderer}): its height {@link #y} above the display's top,
 * distance {@link #z} from the screen and {@link #radius} in px, and the ambient and spot
 * shadow alpha (0..255). Defaults are the framework theme's (0 dp, 500 dp, 800 dp, 0.039,
 * 0.19). A frame's light ({@link #beginWindowFrame}) is placed as AOSP's
 * {@code ThreadedRenderer.setLightCenter}: centered horizontally on the display, its Z scaled
 * with the display's smaller side.
 */
public final class ShadowLight {
    public final float y;
    public final float z;
    public final float radius;
    public final int ambientAlpha;
    public final int spotAlpha;

    private static Resources.Theme sTheme;
    private static ShadowLight sLight;

    /**
     * The light of the window frame being drawn, for render nodes (which know no context):
     * set by {@link #beginWindowFrame} before a window draws; its frame is handed off on the
     * same thread right after. Light position in the window's px.
     */
    private static ShadowLight sFrameLight;
    private static float sFrameX;
    private static float sFrameY;
    private static float sFrameZ;

    private ShadowLight(float y, float z, float radius, int ambientAlpha, int spotAlpha) {
        this.y = y;
        this.z = z;
        this.radius = radius;
        this.ambientAlpha = ambientAlpha;
        this.spotAlpha = spotAlpha;
    }

    /** The light of {@code context}'s theme; cached for the last theme asked for. */
    public static ShadowLight of(Context context) {
        final Resources.Theme theme = context.getTheme();
        synchronized (ShadowLight.class) {
            if (theme != sTheme || sLight == null) {
                sLight = resolve(context.getResources(), theme);
                sTheme = theme;
            }
            return sLight;
        }
    }

    /**
     * Makes {@code context}'s light the light of the frame about to be drawn, for a window
     * whose top left corner is {@code (windowLeft, windowTop)} px from the display's (AOSP
     * {@code ThreadedRenderer.setLightCenter}): x is half the display width minus
     * {@code windowLeft}, y the light's height minus {@code windowTop}, and z the light's
     * distance times {@code (min(display w, h) / 450 dp + 2) / 3}.
     */
    public static void beginWindowFrame(Context context, int windowLeft, int windowTop) {
        ShadowLight light = of(context);
        DisplayMetrics m = context.getResources().getDisplayMetrics();
        float zRatio = Math.min(m.widthPixels, m.heightPixels) / (450f * m.density);
        synchronized (ShadowLight.class) {
            sFrameLight = light;
            sFrameX = m.widthPixels / 2f - windowLeft;
            sFrameY = light.y - windowTop;
            sFrameZ = light.z * (zRatio + 2) / 3f;
        }
    }

    /**
     * {@link #beginWindowFrame} for a window {@code width} px wide centered horizontally on
     * the display (an Activity window, a dialog).
     */
    public static void beginFrame(Context context, int width, int windowTop) {
        int displayWidth = context.getResources().getDisplayMetrics().widthPixels;
        beginWindowFrame(context, (displayWidth - width) / 2, windowTop);
    }

    /** The frame light ({@link #beginWindowFrame}), or null before any window drew. */
    public static synchronized ShadowLight frameLight() {
        return sFrameLight;
    }

    public static synchronized float frameX() {
        return sFrameX;
    }

    public static synchronized float frameY() {
        return sFrameY;
    }

    public static synchronized float frameZ() {
        return sFrameZ;
    }

    /** {@code color} with its alpha times {@code alpha255} / 255 (hwui multiplyAlpha). */
    public static int scaleAlpha(int color, float alpha255) {
        final int a = (int) ((color >>> 24) * alpha255 / 255f);
        return (color & 0xffffff) | a << 24;
    }

    private static ShadowLight resolve(Resources res, Resources.Theme theme) {
        final float density = res.getDisplayMetrics().density;
        final TypedValue v = new TypedValue();
        return new ShadowLight(
                dimension(res, theme, v, "lightY", 0),
                dimension(res, theme, v, "lightZ", 500 * density),
                dimension(res, theme, v, "lightRadius", 800 * density),
                alpha(theme, v, android.R.attr.ambientShadowAlpha, 0.039f),
                alpha(theme, v, android.R.attr.spotShadowAlpha, 0.19f));
    }

    /** A hidden framework dimension attribute, in px. */
    private static float dimension(Resources res, Resources.Theme theme, TypedValue v,
            String name, float def) {
        final int attr = res.getIdentifier(name, "attr", "android");
        if (attr != 0 && theme.resolveAttribute(attr, v, true)
                && v.type == TypedValue.TYPE_DIMENSION) {
            return v.getDimension(res.getDisplayMetrics());
        }
        return def;
    }

    /** hwui keeps the alphas as bytes. */
    private static int alpha(Resources.Theme theme, TypedValue v, int attr, float def) {
        float a = def;
        if (theme.resolveAttribute(attr, v, true) && v.type == TypedValue.TYPE_FLOAT) {
            a = v.getFloat();
        }
        return (int) (255 * a + 0.5f);
    }
}
