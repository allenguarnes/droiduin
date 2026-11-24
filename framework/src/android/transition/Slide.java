package android.transition;

public class Slide extends android.transition.Visibility {
    private int mSlideEdge = android.view.Gravity.BOTTOM;

    public Slide() {
    }
    public Slide(int p0) {
        setSlideEdge(p0);
    }
    public Slide(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1,
                new int[] {android.R.attr.slideEdge});
        setSlideEdge(a.getInt(0, android.view.Gravity.BOTTOM));
        a.recycle();
    }
    public int getSlideEdge() {
        return mSlideEdge;
    }
    public void setSlideEdge(int p0) {
        switch (p0) {
            case android.view.Gravity.LEFT, android.view.Gravity.TOP, android.view.Gravity.RIGHT,
                    android.view.Gravity.BOTTOM, android.view.Gravity.START, android.view.Gravity.END ->
                mSlideEdge = p0;
            default -> throw new IllegalArgumentException("Invalid slide direction");
        }
    }
}
