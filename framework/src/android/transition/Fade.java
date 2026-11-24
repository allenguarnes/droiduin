package android.transition;

public class Fade extends android.transition.Visibility {
    public static final int IN = 1;
    public static final int OUT = 2;
    public Fade() {
    }
    public Fade(int p0) {
        setMode(p0);
    }
    public Fade(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1,
                new int[] {android.R.attr.fadingMode});
        setMode(a.getInt(0, getMode()));
        a.recycle();
    }
}
