package com.example.drawables;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LevelListDrawable;
import android.graphics.drawable.RotateDrawable;
import android.util.Log;

/**
 * Level-driven drawables inflated from XML ({@code <rotate>}, {@code <clip>},
 * {@code <scale>}, {@code <level-list>}), each drawn at several levels into a 20x20 bitmap and
 * probed: "r", "g", "b" or "0" (transparent) per point.
 */
final class Levels {
    private static final int SIZE = 20;

    private Levels() {}

    static void check(Resources res) {
        RotateDrawable rotate = (RotateDrawable) res.getDrawable(R.drawable.rotate, null);
        Log.d(MainActivity.TAG, "levels rotate from=" + rotate.getFromDegrees()
                + " to=" + rotate.getToDegrees() + " pivot=" + rotate.getPivotX() + ","
                + rotate.getPivotY() + " rel=" + rotate.isPivotXRelative() + ","
                + rotate.isPivotYRelative()
                + " 0=" + probe(rotate, 0, 2, 10, 17, 10)
                + " 5000=" + probe(rotate, 5000, 10, 2, 10, 17)
                + " 10000=" + probe(rotate, 10000, 2, 10, 17, 10));
        Drawable clip = res.getDrawable(R.drawable.clip, null);
        Log.d(MainActivity.TAG, "levels clip " + clip.getClass().getSimpleName()
                + " 0=" + probe(clip, 0, 2, 10, 17, 10)
                + " 5000=" + probe(clip, 5000, 2, 10, 17, 10)
                + " 10000=" + probe(clip, 10000, 2, 10, 17, 10));
        Drawable scale = res.getDrawable(R.drawable.scale, null);
        Log.d(MainActivity.TAG, "levels scale " + scale.getClass().getSimpleName()
                + " 0=" + probe(scale, 0, 10, 10, 2, 10)
                + " 5000=" + probe(scale, 5000, 10, 10, 2, 10)
                + " 10000=" + probe(scale, 10000, 10, 10, 2, 10));
        Drawable list = res.getDrawable(R.drawable.levels, null);
        StringBuilder sb = new StringBuilder("levels list " + list.getClass().getSimpleName());
        for (int level : new int[] {0, 3, 7, 15, 21}) {
            sb.append(' ').append(level).append('=').append(probe(list, level, 10, 10));
        }
        LevelListDrawable built = new LevelListDrawable();
        built.addLevel(0, 4, new ColorDrawable(0xFFFF0000));
        built.addLevel(5, 9, new ColorDrawable(0xFF0000FF));
        sb.append(" built=").append(probe(built, 2, 10, 10)).append(probe(built, 6, 10, 10))
                .append(probe(built, 10, 10, 10)).append(" current=")
                .append(built.getCurrent() == null);
        Log.d(MainActivity.TAG, sb.toString());
    }

    /** Draws {@code d} at {@code level} and names the colors at the (x, y) pairs. */
    private static String probe(Drawable d, int level, int... points) {
        Bitmap bm = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, SIZE, SIZE);
        d.setLevel(level);
        d.draw(new Canvas(bm));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < points.length; i += 2) {
            int c = bm.getPixel(points[i], points[i + 1]);
            sb.append(c == 0xFFFF0000 ? "r" : c == 0xFF00FF00 ? "g" : c == 0xFF0000FF ? "b"
                    : c == 0 ? "0" : Integer.toHexString(c));
        }
        return sb.toString();
    }
}
