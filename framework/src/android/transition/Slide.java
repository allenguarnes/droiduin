package android.transition;

public class Slide extends android.transition.Visibility {
    private int mSlideEdge = android.view.Gravity.BOTTOM;

    public Slide() {
    }
    public Slide(int p0) {
        setSlideEdge(p0);
    }
    public Slide(android.content.Context p0, android.util.AttributeSet p1) {
        throw new droiduin.NotImplemented("android.transition.Slide#<init>(android.content.Context,android.util.AttributeSet)");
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
