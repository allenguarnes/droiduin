package android.graphics;

public class PorterDuff {
    public PorterDuff() {}

    /** Porter-Duff modes, each with the {@link BlendMode} Skia applies for it. */
    public enum Mode {
        CLEAR(BlendMode.CLEAR),
        SRC(BlendMode.SRC),
        DST(BlendMode.DST),
        SRC_OVER(BlendMode.SRC_OVER),
        DST_OVER(BlendMode.DST_OVER),
        SRC_IN(BlendMode.SRC_IN),
        DST_IN(BlendMode.DST_IN),
        SRC_OUT(BlendMode.SRC_OUT),
        DST_OUT(BlendMode.DST_OUT),
        SRC_ATOP(BlendMode.SRC_ATOP),
        DST_ATOP(BlendMode.DST_ATOP),
        XOR(BlendMode.XOR),
        DARKEN(BlendMode.DARKEN),
        LIGHTEN(BlendMode.LIGHTEN),
        MULTIPLY(BlendMode.MODULATE),
        SCREEN(BlendMode.SCREEN),
        ADD(BlendMode.PLUS),
        OVERLAY(BlendMode.OVERLAY);

        final BlendMode blend;

        Mode(BlendMode blend) {
            this.blend = blend;
        }
    }
}
