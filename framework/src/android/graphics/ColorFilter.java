package android.graphics;

import droiduin.graphics.DisplayList;

/** Base color filter; subclasses Droiduin can replay override {@link #write}. */
public class ColorFilter {
    @Deprecated
    public ColorFilter() {}

    /** Appends {@code kind, ...}: 0 for none (unsupported filters draw unfiltered). */
    void write(DisplayList dl) {
        dl.i(0);
    }
}
