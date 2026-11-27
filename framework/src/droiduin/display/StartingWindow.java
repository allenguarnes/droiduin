package droiduin.display;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.util.TypedValue;

import droiduin.graphics.DisplayList;

/**
 * The starting window: what a toplevel shows from its first commit until the app's first
 * frame, as Android's window manager shows one while an activity starts, so the window is
 * never empty or see-through. It comes from the launching activity's theme, read without
 * running app code: the Android 12 splash screen's background and centered icon when the
 * theme sets {@code windowSplashScreenBackground} or {@code windowSplashScreenAnimatedIcon}
 * (the icon defaults to the app's), else its {@code windowBackground}: a color, or a drawable
 * (a launch theme's splash layer-list) drawn at the window's size over its solid color. Without
 * either, the default light or dark background. Translucent and floating activities get none.
 *
 * <p>The display draws it under its title bar, which takes its color, and recenters it on
 * resizes until the first frame (the color fills the rest).
 */
final class StartingWindow {
    private static final String TAG = "StartingWindow";
    /**
     * Splash icon sizes in dp (Android 12 splash screen): the icon's bounds and the circle
     * that shows of it, with an icon background color and without; an adaptive icon draws its
     * own shape at the circle's size.
     */
    private static final int ICON_BOUNDS_DP = 240;
    private static final int ICON_CIRCLE_DP = 160;
    private static final int BARE_ICON_BOUNDS_DP = 288;
    private static final int BARE_ICON_CIRCLE_DP = 192;
    /** Material's default window backgrounds. */
    private static final int LIGHT = 0xfffafafa;
    private static final int DARK = 0xff303030;

    private final Resources.Theme mTheme;
    /** The opaque fill color, and whether the theme gave it (else it is a default). */
    final int color;
    final boolean themed;
    /** A window background drawable that is not a plain color, else 0. */
    private final int mBackground;
    /** The splash icon drawable, else 0; the color of the circle under it, else 0. */
    private final int mIcon;
    private final int mIconBackground;

    private StartingWindow(Resources.Theme theme, int color, boolean themed, int background,
            int icon, int iconBackground) {
        mTheme = theme;
        this.color = color;
        this.themed = themed;
        mBackground = background;
        mIcon = icon;
        mIconBackground = iconBackground;
    }

    /**
     * The starting window of an activity themed {@code theme} (0: the default theme), or null
     * for a translucent or floating one. {@code appIcon} gives the app's icon, read only for a
     * splash screen without its own.
     */
    static StartingWindow resolve(Resources res, int theme, java.util.function.IntSupplier appIcon) {
        try {
            Resources.Theme t = res.newTheme();
            // As AOSP's WM Shell (AbsSplashWindowCreator.getSplashScreenTheme): the activity's
            // theme, else DeviceDefault.DayNight, whatever the app's targetSdk.
            t.applyStyle(theme != 0 ? theme
                    : android.R.style.Theme_DeviceDefault_DayNight, true);
            TypedValue v = new TypedValue();
            if (flag(t, android.R.attr.windowIsTranslucent, v)
                    || flag(t, android.R.attr.windowIsFloating, v)) {
                return null;
            }
            int splashColor = color(t, android.R.attr.windowSplashScreenBackground, v);
            int icon = t.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, v, true)
                    && v.type != TypedValue.TYPE_NULL ? v.resourceId : 0;
            if (splashColor != 0 || icon != 0) {
                if (icon == 0) {
                    icon = appIcon.getAsInt();
                }
                int iconBackground =
                        color(t, android.R.attr.windowSplashScreenIconBackgroundColor, v);
                int fill = splashColor != 0 ? splashColor
                        : color(t, android.R.attr.windowBackground, v);
                return new StartingWindow(t, fill != 0 ? fill : fallback(res), fill != 0, 0,
                        icon, iconBackground);
            }
            int fill = color(t, android.R.attr.windowBackground, v);
            int background = 0;
            if (fill == 0 && t.resolveAttribute(android.R.attr.windowBackground, v, true)
                    && v.type != TypedValue.TYPE_NULL && v.resourceId != 0) {
                background = v.resourceId;
                fill = solidColor(res.getDrawable(background, t));
            }
            return new StartingWindow(t, fill != 0 ? fill : fallback(res), fill != 0, background,
                    0, 0);
        } catch (RuntimeException e) {
            Log.w(TAG, "No starting window from the theme: " + e);
            return new StartingWindow(null, fallback(res), false, 0, 0, 0);
        }
    }

    /** Whether there is more than the color to draw ({@link #record}). */
    boolean hasPicture() {
        return mBackground != 0 || mIcon != 0;
    }

    /**
     * Records the background drawable and the splash icon for a {@code width}x{@code height}
     * px window at the resources' density; a picture handle for {@link Bridge#setStarting},
     * 0 if it cannot be drawn.
     */
    long record(Resources res, int width, int height) {
        DisplayList list = DisplayList.forWindow();
        Canvas canvas = list.beginRecording(width, height);
        try {
            if (mBackground != 0) {
                Drawable d = res.getDrawable(mBackground, mTheme);
                d.setBounds(0, 0, width, height);
                d.draw(canvas);
            }
            if (mIcon != 0) {
                drawIcon(canvas, res.getDrawable(mIcon, mTheme),
                        res.getDisplayMetrics().density, width / 2f, height / 2f);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot draw the starting window: " + e);
            list.endRecording();
            return 0;
        }
        list.endRecording();
        return list.recordPicture();
    }

    /** The splash icon {@code d} centered on ({@code cx}, {@code cy}), over its circle. */
    private void drawIcon(Canvas canvas, Drawable d, float density, float cx, float cy) {
        boolean bare = mIconBackground == 0;
        float circle = (bare ? BARE_ICON_CIRCLE_DP : ICON_CIRCLE_DP) * density;
        if (!bare) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(mIconBackground);
            canvas.drawCircle(cx, cy, circle / 2, p);
        }
        float bounds = d instanceof android.graphics.drawable.AdaptiveIconDrawable ? circle
                : (bare ? BARE_ICON_BOUNDS_DP : ICON_BOUNDS_DP) * density;
        int half = Math.round(bounds / 2);
        d.setBounds(Math.round(cx) - half, Math.round(cy) - half, Math.round(cx) + half,
                Math.round(cy) + half);
        int save = canvas.save();
        android.graphics.Path clip = new android.graphics.Path();
        clip.addCircle(cx, cy, circle / 2, android.graphics.Path.Direction.CW);
        canvas.clipPath(clip);
        d.draw(canvas);
        canvas.restoreToCount(save);
    }

    private static boolean flag(Resources.Theme t, int attr, TypedValue v) {
        return t.resolveAttribute(attr, v, true) && v.type == TypedValue.TYPE_INT_BOOLEAN
                && v.data != 0;
    }

    /** {@code attr}'s value when it is an opaque color, else 0. */
    private static int color(Resources.Theme t, int attr, TypedValue v) {
        return t.resolveAttribute(attr, v, true) && v.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && v.type <= TypedValue.TYPE_LAST_COLOR_INT && v.data >>> 24 == 0xff ? v.data : 0;
    }

    /**
     * The opaque color {@code d} fills its bounds with: a color, a solid shape, or a layer
     * list's bottom layer that is one; else 0.
     */
    private static int solidColor(Drawable d) {
        long c = Window.solidColor(d);
        if (c == Window.UNKNOWN_COLOR && d instanceof android.graphics.drawable.LayerDrawable l
                && l.getNumberOfLayers() > 0) {
            return solidColor(l.getDrawable(0));
        }
        return c >= 0 && c >>> 24 == 0xff ? (int) c : 0;
    }

    /** The default background for the resources' night mode. */
    private static int fallback(Resources res) {
        int night = res.getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES ? DARK : LIGHT;
    }
}
