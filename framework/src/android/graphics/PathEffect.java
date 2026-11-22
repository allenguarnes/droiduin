package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * Base path effect, applied to a paint's geometry before it is drawn. The subclasses record
 * themselves into the paint record ({@link #write}) and replay as the matching Skia path
 * effects (as hwui's are Skia's).
 */
public class PathEffect {
    public PathEffect() {
    }

    /** Appends {@code kind, ...}: 0 for none (a plain PathEffect changes nothing). */
    void write(DisplayList dl) {
        dl.ensure(4);
        dl.i(0);
    }
}
