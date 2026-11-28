package droiduin.app;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.util.DisplayMetrics;
import android.util.Log;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import droiduin.res.AppResources;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Renders an app's launcher icon to PNG files for the desktop, headless, at install time
 * ({@code droiduin install} calls {@link #export}), and the icons of shortcuts the app pins
 * ({@link #exportIcon}).
 *
 * <p>Each size renders from resources configured for the density at which a 48dp icon is that
 * many pixels, so the matching density variant is chosen. The icon is the manifest's
 * {@code android:icon}, else its {@code android:roundIcon}, else the highest-density legacy
 * bitmap variant the installer extracted, else a monogram: the label's first letter on a
 * rounded square colored by the package name. A drawable that cannot be loaded (an
 * unsupported drawable tag) moves on to the next.
 */
public final class AppIcon {
    private static final String TAG = "AppIcon";
    /** Launcher icon size in dp. */
    private static final int ICON_DP = 48;
    /** Margin around adaptive and monogram icons, as a fraction of the size (desktop icons
     * keep a 4/48 keyline margin; legacy bitmaps bring their own). */
    private static final float MARGIN = 4f / 48;
    /**
     * The desktop icons' shape (user, 2026-11-28): a rounded square with corners of a quarter
     * of its side, as desktop icons and the monogram are; apps themselves see the system's
     * {@code config_icon_mask}.
     */
    private static final String DESKTOP_MASK = "M25,0 L75,0 A25,25 0 0 1 100,25 L100,75"
            + " A25,25 0 0 1 75,100 L25,100 A25,25 0 0 1 0,75 L0,25 A25,25 0 0 1 25,0 Z";
    /** Material 600 tones, white text readable on each. */
    private static final int[] MONOGRAM_COLORS = {
        0xFFE53935, 0xFFD81B60, 0xFF8E24AA, 0xFF5E35B1, 0xFF3949AB, 0xFF1E88E5, 0xFF039BE5,
        0xFF00897B, 0xFF43A047, 0xFF7CB342, 0xFFF4511E, 0xFF6D4C41, 0xFF546E7A,
    };

    private AppIcon() {}

    /**
     * Writes the icon at each of {@code sizes} (pixels) to the matching {@code paths} entry.
     * With no sizes (a package that has no desktop entry), only resolves the label.
     *
     * @param label the manifest label as {@link Launcher#main} takes it
     * @param icon the {@code android:icon} drawable id, 0 if none
     * @param roundIcon the {@code android:roundIcon} drawable id, 0 if none
     * @param legacy an encoded bitmap of the pre-adaptive icon, empty if none
     * @return the resolved label, and which icon was drawn ({@code icon}, {@code roundIcon},
     *     {@code legacy} or {@code monogram}, with the reasons the earlier ones were skipped)
     */
    public static String[] export(String packageName, String apkPath, String label, int icon,
            int roundIcon, byte[] legacy, int[] sizes, String[] paths) throws IOException {
        String frameworkRes = System.getProperty("droiduin.framework_res");
        String resolved = null;
        Set<String> sources = new LinkedHashSet<>();
        DisplayList list = new DisplayList();
        for (int i = 0; i < sizes.length; i++) {
            int size = sizes[i];
            Resources res = AppResources.load(apkPath, frameworkRes, metrics(size));
            if (resolved == null) {
                resolved = Launcher.resolveLabel(label, packageName, res);
            }
            StringBuilder skipped = new StringBuilder();
            Drawable d = load(res, icon, "icon", skipped);
            String source = "icon";
            if (d == null) {
                d = load(res, roundIcon, "roundIcon", skipped);
                source = "roundIcon";
            }
            if (d == null && legacy.length > 0) {
                Bitmap bitmap = BitmapFactory.decodeByteArray(legacy, 0, legacy.length);
                if (bitmap != null) {
                    d = new BitmapDrawable(res, bitmap);
                    source = "legacy";
                } else {
                    skipped.append("; legacy: undecodable");
                }
            }
            if (d == null) {
                source = "monogram";
                Canvas canvas = list.beginRecording(size, size);
                drawMonogram(canvas, size, resolved, packageName);
                list.endRecording();
                Debug.renderPng(list, size, size, paths[i]);
            } else {
                render(list, d, size, paths[i]);
            }
            sources.add(skipped.length() == 0 ? source
                    : source + " (" + skipped.substring(2) + ")");
        }
        if (resolved == null) {
            resolved = Launcher.resolveLabel(label, packageName,
                    AppResources.load(apkPath, frameworkRes, metrics(ICON_DP)));
        }
        String source = sources.isEmpty() ? "none" : String.join(", ", sources);
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, packageName + ": " + source);
        }
        return new String[] {resolved, source};
    }

    /**
     * Writes a shortcut's {@code icon} at each of {@code sizes} (pixels) to the matching
     * {@code paths} entry, drawn as launcher icons are: an icon resource of the app's own from
     * resources configured for each size's density, others as {@link Icon#loadDrawable} gives
     * them. Whether it could be drawn.
     */
    public static boolean exportIcon(android.content.Context context, Icon icon, int[] sizes,
            String[] paths) throws IOException {
        boolean own = icon.getType() == Icon.TYPE_RESOURCE
                && context.getPackageName().equals(icon.getResPackage());
        String frameworkRes = System.getProperty("droiduin.framework_res");
        DisplayList list = new DisplayList();
        for (int i = 0; i < sizes.length; i++) {
            Drawable d;
            if (own) {
                Resources res = AppResources.load(context.getApplicationInfo().sourceDir,
                        frameworkRes, metrics(sizes[i]));
                d = load(res, icon.getResId(), "icon", new StringBuilder());
            } else {
                d = icon.loadDrawable(context);
            }
            if (d == null) {
                return false;
            }
            render(list, d, sizes[i], paths[i]);
        }
        return true;
    }

    /** Draws {@code d} as a {@code size} px icon to the PNG at {@code path}. */
    private static void render(DisplayList list, Drawable d, int size, String path)
            throws IOException {
        Canvas canvas = list.beginRecording(size, size);
        int margin = 0;
        if (d instanceof AdaptiveIconDrawable adaptive) {
            adaptive.setMaskPathData(DESKTOP_MASK);
            margin = Math.round(size * MARGIN);
        }
        d.setBounds(margin, margin, size - margin, size - margin);
        d.draw(canvas);
        list.endRecording();
        Debug.renderPng(list, size, size, path);
    }

    /** Drawable {@code id}, or null (with the reason appended to {@code skipped}). */
    private static Drawable load(Resources res, int id, String what, StringBuilder skipped) {
        if (id == 0) {
            return null;
        }
        try {
            return res.getDrawable(id, null);
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            skipped.append("; ").append(what).append(": ").append(cause.getMessage());
            return null;
        }
    }

    /** Metrics of a display on which a 48dp icon is {@code size} pixels. */
    private static DisplayMetrics metrics(int size) {
        DisplayMetrics m = new DisplayMetrics();
        m.densityDpi = Math.round(size * (float) DisplayMetrics.DENSITY_DEFAULT / ICON_DP);
        m.density = m.densityDpi / (float) DisplayMetrics.DENSITY_DEFAULT;
        m.scaledDensity = m.density;
        m.xdpi = m.ydpi = m.densityDpi;
        m.widthPixels = Math.round(420 * m.density);
        m.heightPixels = Math.round(900 * m.density);
        return m;
    }

    private static void drawMonogram(Canvas canvas, int size, String label, String packageName) {
        float margin = size * MARGIN;
        float side = size - 2 * margin;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(MONOGRAM_COLORS[Math.floorMod(packageName.hashCode(),
                MONOGRAM_COLORS.length)]);
        canvas.drawRoundRect(margin, margin, size - margin, size - margin, side / 4, side / 4,
                paint);

        String letter = initial(label);
        if (letter.isEmpty()) {
            return;
        }
        paint.setColor(0xFFFFFFFF);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.CENTER);
        float textSize = side * 0.55f;
        paint.setTextSize(textSize);
        // Centers a capital letter: cap height is about 0.72 em in Roboto and DejaVu Sans.
        canvas.drawText(letter, size / 2f, size / 2f + textSize * 0.36f, paint);
    }

    /** The first letter or digit of {@code label}, upper-cased; empty if it has none. */
    static String initial(String label) {
        for (int i = 0; i < label.length(); ) {
            int cp = label.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return new String(Character.toChars(cp)).toUpperCase(Locale.ROOT);
            }
            i += Character.charCount(cp);
        }
        return "";
    }
}
