package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * Base mask filter: transforms a paint's alpha mask before it is drawn. Subclasses record
 * themselves into the paint record ({@link #write}) and replay as Skia mask filters (as
 * hwui's are Skia's).
 */
public class MaskFilter {
    public MaskFilter() {
    }

    /** Appends {@code kind, ...}: 0 for none (a plain MaskFilter changes nothing). */
    void write(DisplayList dl) {
        dl.ensure(4);
        dl.i(0);
    }
}
