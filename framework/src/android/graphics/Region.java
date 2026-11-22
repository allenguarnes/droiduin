package android.graphics;

public class Region implements android.os.Parcelable {
    // Droiduin: rectangular regions only. Operations whose result is not a rectangle (and
    // path regions) throw droiduin.NotImplemented.
    private final Rect mRect = new Rect();

    /** Sets this region to a rectangle; an empty one makes the region empty. */
    private boolean setRect(int left, int top, int right, int bottom) {
        if (left >= right || top >= bottom) {
            mRect.setEmpty();
            return false;
        }
        mRect.set(left, top, right, bottom);
        return true;
    }

    private static Rect rectOf(Region r) {
        return r.mRect;
    }

    /** {@code a op b} into this region, when the result is a rectangle. */
    private boolean opRects(Rect a, Rect b, Op op) {
        switch (op) {
            case INTERSECT:
                return setRect(Math.max(a.left, b.left), Math.max(a.top, b.top),
                        Math.min(a.right, b.right), Math.min(a.bottom, b.bottom));
            case REPLACE:
                return setRect(b.left, b.top, b.right, b.bottom);
            case UNION:
                if (b.isEmpty() || contains(a, b)) {
                    return setRect(a.left, a.top, a.right, a.bottom);
                }
                if (a.isEmpty() || contains(b, a)) {
                    return setRect(b.left, b.top, b.right, b.bottom);
                }
                break;
            case DIFFERENCE:
                if (b.isEmpty() || !Rect.intersects(a, b)) {
                    return setRect(a.left, a.top, a.right, a.bottom);
                }
                if (contains(b, a)) {
                    mRect.setEmpty();
                    return false;
                }
                break;
            default:
                break;
        }
        throw new droiduin.NotImplemented("android.graphics.Region#op: non-rectangular result ("
                + op + ")");
    }

    private static boolean contains(Rect outer, Rect inner) {
        return !outer.isEmpty() && outer.left <= inner.left && outer.top <= inner.top
                && outer.right >= inner.right && outer.bottom >= inner.bottom;
    }

    public static final android.os.Parcelable.Creator<android.graphics.Region> CREATOR = null;
    public Region() {
    }
    public Region(android.graphics.Region p0) {
        set(p0);
    }
    public Region(android.graphics.Rect p0) {
        set(p0);
    }
    public Region(int p0, int p1, int p2, int p3) {
        set(p0, p1, p2, p3);
    }
    public boolean contains(int p0, int p1) {
        return mRect.contains(p0, p1);
    }
    public int describeContents() {
        return 0;
    }
    public android.graphics.Path getBoundaryPath() {
        throw new droiduin.NotImplemented("android.graphics.Region#getBoundaryPath()");
    }
    public boolean getBoundaryPath(android.graphics.Path p0) {
        throw new droiduin.NotImplemented("android.graphics.Region#getBoundaryPath(android.graphics.Path)");
    }
    public android.graphics.Rect getBounds() {
        return new Rect(mRect);
    }
    public boolean getBounds(android.graphics.Rect p0) {
        if (p0 == null) {
            throw new NullPointerException();
        }
        p0.set(mRect);
        return !mRect.isEmpty();
    }
    public boolean isComplex() {
        return false;
    }
    public boolean isEmpty() {
        return mRect.isEmpty();
    }
    public boolean isRect() {
        return !mRect.isEmpty();
    }
    public boolean op(android.graphics.Rect p0, android.graphics.Region.Op p1) {
        return opRects(new Rect(mRect), p0, p1);
    }
    public boolean op(int p0, int p1, int p2, int p3, android.graphics.Region.Op p4) {
        return opRects(new Rect(mRect), new Rect(p0, p1, p2, p3), p4);
    }
    public boolean op(android.graphics.Region p0, android.graphics.Region.Op p1) {
        return opRects(new Rect(mRect), rectOf(p0), p1);
    }
    public boolean op(android.graphics.Rect p0, android.graphics.Region p1, android.graphics.Region.Op p2) {
        return opRects(p0, new Rect(rectOf(p1)), p2);
    }
    public boolean op(android.graphics.Region p0, android.graphics.Region p1, android.graphics.Region.Op p2) {
        return opRects(new Rect(rectOf(p0)), new Rect(rectOf(p1)), p2);
    }
    public boolean quickContains(android.graphics.Rect p0) {
        return contains(mRect, p0);
    }
    public boolean quickContains(int p0, int p1, int p2, int p3) {
        return contains(mRect, new Rect(p0, p1, p2, p3));
    }
    public boolean quickReject(android.graphics.Rect p0) {
        return mRect.isEmpty() || p0.isEmpty() || !Rect.intersects(mRect, p0);
    }
    public boolean quickReject(int p0, int p1, int p2, int p3) {
        return quickReject(new Rect(p0, p1, p2, p3));
    }
    public boolean quickReject(android.graphics.Region p0) {
        return quickReject(p0.mRect);
    }
    public boolean set(android.graphics.Region p0) {
        return setRect(p0.mRect.left, p0.mRect.top, p0.mRect.right, p0.mRect.bottom);
    }
    public boolean set(android.graphics.Rect p0) {
        return setRect(p0.left, p0.top, p0.right, p0.bottom);
    }
    public boolean set(int p0, int p1, int p2, int p3) {
        return setRect(p0, p1, p2, p3);
    }
    public void setEmpty() {
        mRect.setEmpty();
    }
    public boolean setPath(android.graphics.Path p0, android.graphics.Region p1) {
        throw new droiduin.NotImplemented("android.graphics.Region#setPath(android.graphics.Path,android.graphics.Region)");
    }
    public void translate(int p0, int p1) {
        mRect.offset(p0, p1);
    }
    public void translate(int p0, int p1, android.graphics.Region p2) {
        p2.set(this);
        p2.mRect.offset(p0, p1);
    }
    public final boolean union(android.graphics.Rect p0) {
        return op(p0, Op.UNION);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.graphics.Region#writeToParcel(android.os.Parcel,int)");
    }
    public enum Op {
        DIFFERENCE, INTERSECT, REPLACE, REVERSE_DIFFERENCE, UNION, XOR;
    }
}
