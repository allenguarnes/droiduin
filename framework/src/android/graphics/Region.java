package android.graphics;

public class Region implements android.os.Parcelable {
    // Droiduin: a region is a set of rectangles in y-x bands (as Skia's and AOSP's): sorted by
    // top then left, not overlapping, each band's spans disjoint, equal neighboring bands
    // merged. Paths are scan-converted and outlined by Skia (natives/graphics/region.rs).
    /** left, top, right, bottom of each rectangle. */
    private static final int[] NO_RECTS = {};

    private int[] mRects = NO_RECTS;
    private int mCount;
    /** Bounds of all rectangles; empty for an empty region. */
    private final Rect mRect = new Rect();

    /** Sets this region to a rectangle; an empty one makes the region empty. */
    private boolean setRect(int left, int top, int right, int bottom) {
        if (left >= right || top >= bottom) {
            setEmpty();
            return false;
        }
        mRects = new int[] {left, top, right, bottom};
        mCount = 1;
        mRect.set(left, top, right, bottom);
        return true;
    }

    private void setRects(int[] rects, int count) {
        mRects = rects;
        mCount = count;
        mRect.setEmpty();
        for (int i = 0; i < count; i++) {
            mRect.union(rects[4 * i], rects[4 * i + 1], rects[4 * i + 2], rects[4 * i + 3]);
        }
    }

    private static int[] rectsOf(Rect r) {
        return r.isEmpty() ? new int[0] : new int[] {r.left, r.top, r.right, r.bottom};
    }

    private static boolean member(boolean a, boolean b, Op op) {
        switch (op) {
            case DIFFERENCE:
                return a && !b;
            case INTERSECT:
                return a && b;
            case REPLACE:
                return b;
            case REVERSE_DIFFERENCE:
                return b && !a;
            case UNION:
                return a || b;
            default:
                return a != b;
        }
    }

    /** The x spans (left, right pairs, sorted) of {@code rects} over the band y0..y1. */
    private static int spans(int[] rects, int count, int y0, int y1, int[] out) {
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (rects[4 * i + 1] <= y0 && rects[4 * i + 3] >= y1) {
                out[n++] = rects[4 * i];
                out[n++] = rects[4 * i + 2];
            }
        }
        // Banded input: spans of one band come sorted already.
        return n;
    }

    /** {@code a op b} into this region, band by band. */
    private boolean opRegions(int[] a, int na, int[] b, int nb, Op op) {
        final int[] ys = new int[4 * (na + nb)];
        int ny = 0;
        for (int i = 0; i < na; i++) {
            ys[ny++] = a[4 * i + 1];
            ys[ny++] = a[4 * i + 3];
        }
        for (int i = 0; i < nb; i++) {
            ys[ny++] = b[4 * i + 1];
            ys[ny++] = b[4 * i + 3];
        }
        java.util.Arrays.sort(ys, 0, ny);
        int[] out = new int[16];
        int count = 0;
        final int[] sa = new int[2 * na];
        final int[] sb = new int[2 * nb];
        final int[] xs = new int[2 * (na + nb)];
        int[] band = new int[2 * (na + nb)];
        int[] prev = new int[0];
        int prevBottom = Integer.MIN_VALUE;
        int prevStart = 0;
        for (int k = 0; k + 1 < ny; k++) {
            final int y0 = ys[k];
            final int y1 = ys[k + 1];
            if (y0 == y1) {
                continue;
            }
            final int nsa = spans(a, na, y0, y1, sa);
            final int nsb = spans(b, nb, y0, y1, sb);
            int nx = 0;
            for (int i = 0; i < nsa; i++) {
                xs[nx++] = sa[i];
            }
            for (int i = 0; i < nsb; i++) {
                xs[nx++] = sb[i];
            }
            java.util.Arrays.sort(xs, 0, nx);
            int nband = 0;
            for (int i = 0; i + 1 < nx; i++) {
                final int x0 = xs[i];
                final int x1 = xs[i + 1];
                if (x0 == x1) {
                    continue;
                }
                if (member(inside(sa, nsa, x0), inside(sb, nsb, x0), op)) {
                    if (nband > 0 && band[nband - 1] == x0) {
                        band[nband - 1] = x1;
                    } else {
                        band[nband++] = x0;
                        band[nband++] = x1;
                    }
                }
            }
            if (nband == 0) {
                continue;
            }
            if (prevBottom == y0 && nband == prev.length
                    && java.util.Arrays.equals(band, 0, nband, prev, 0, nband)) {
                for (int i = prevStart; i < count; i++) {
                    out[4 * i + 3] = y1;
                }
            } else {
                prevStart = count;
                for (int i = 0; i < nband; i += 2) {
                    if (4 * (count + 1) > out.length) {
                        out = java.util.Arrays.copyOf(out, out.length * 2);
                    }
                    out[4 * count] = band[i];
                    out[4 * count + 1] = y0;
                    out[4 * count + 2] = band[i + 1];
                    out[4 * count + 3] = y1;
                    count++;
                }
                prev = java.util.Arrays.copyOf(band, nband);
            }
            prevBottom = y1;
        }
        setRects(out, count);
        return count > 0;
    }

    private static boolean inside(int[] spans, int n, int x) {
        for (int i = 0; i < n; i += 2) {
            if (spans[i] <= x && x < spans[i + 1]) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(Rect outer, Rect inner) {
        return !outer.isEmpty() && outer.left <= inner.left && outer.top <= inner.top
                && outer.right >= inner.right && outer.bottom >= inner.bottom;
    }

    private boolean opRects(int[] a, int na, int[] b, int nb, Op op) {
        if (op == Op.REPLACE) {
            setRects(java.util.Arrays.copyOf(b, 4 * nb), nb);
            return nb > 0;
        }
        return opRegions(a, na, b, nb, op);
    }

    /** A copy of the rectangles, l, t, r, b each (RegionIterator). */
    int[] rects() {
        return java.util.Arrays.copyOf(mRects, 4 * mCount);
    }

    /** Parcels as the rectangle count, then the rectangles. */
    public static final android.os.Parcelable.Creator<android.graphics.Region> CREATOR =
            new android.os.Parcelable.Creator<Region>() {
                @Override
                public Region createFromParcel(android.os.Parcel in) {
                    Region r = new Region();
                    int n = in.readInt();
                    int[] rects = new int[4 * n];
                    for (int i = 0; i < rects.length; i++) {
                        rects[i] = in.readInt();
                    }
                    r.setRects(rects, n);
                    return r;
                }

                @Override
                public Region[] newArray(int size) {
                    return new Region[size];
                }
            };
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
        for (int i = 0; i < mCount; i++) {
            if (mRects[4 * i] <= p0 && p0 < mRects[4 * i + 2] && mRects[4 * i + 1] <= p1
                    && p1 < mRects[4 * i + 3]) {
                return true;
            }
        }
        return false;
    }
    public int describeContents() {
        return 0;
    }
    public android.graphics.Path getBoundaryPath() {
        Path path = new Path();
        getBoundaryPath(path);
        return path;
    }
    /** Skia's outline of the region into {@code p0}; false (and {@code p0} empty) if empty. */
    public boolean getBoundaryPath(android.graphics.Path p0) {
        byte[] record = mCount == 0 ? null : nBoundaryPath(mRects, mCount);
        if (record == null) {
            p0.reset();
            return false;
        }
        p0.setRecord(record);
        return true;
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
        return mCount > 1;
    }
    public boolean isEmpty() {
        return mCount == 0;
    }
    public boolean isRect() {
        return mCount == 1;
    }
    public boolean op(android.graphics.Rect p0, android.graphics.Region.Op p1) {
        return opRects(mRects, mCount, rectsOf(p0), p0.isEmpty() ? 0 : 1, p1);
    }
    public boolean op(int p0, int p1, int p2, int p3, android.graphics.Region.Op p4) {
        return op(new Rect(p0, p1, p2, p3), p4);
    }
    public boolean op(android.graphics.Region p0, android.graphics.Region.Op p1) {
        return opRects(mRects, mCount, p0.mRects, p0.mCount, p1);
    }
    public boolean op(android.graphics.Rect p0, android.graphics.Region p1, android.graphics.Region.Op p2) {
        return opRects(rectsOf(p0), p0.isEmpty() ? 0 : 1, p1.mRects, p1.mCount, p2);
    }
    public boolean op(android.graphics.Region p0, android.graphics.Region p1, android.graphics.Region.Op p2) {
        return opRects(p0.mRects, p0.mCount, p1.mRects, p1.mCount, p2);
    }
    public boolean quickContains(android.graphics.Rect p0) {
        return mCount == 1 && contains(mRect, p0);
    }
    public boolean quickContains(int p0, int p1, int p2, int p3) {
        return quickContains(new Rect(p0, p1, p2, p3));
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
        setRects(java.util.Arrays.copyOf(p0.mRects, 4 * p0.mCount), p0.mCount);
        return mCount > 0;
    }
    public boolean set(android.graphics.Rect p0) {
        return setRect(p0.left, p0.top, p0.right, p0.bottom);
    }
    public boolean set(int p0, int p1, int p2, int p3) {
        return setRect(p0, p1, p2, p3);
    }
    public void setEmpty() {
        mRects = NO_RECTS;
        mCount = 0;
        mRect.setEmpty();
    }
    /** The pixels {@code p0} fills inside {@code p1}, scan-converted by Skia (no antialiasing). */
    public boolean setPath(android.graphics.Path p0, android.graphics.Region p1) {
        droiduin.graphics.DisplayList dl = Path.scratch();
        p0.write(dl);
        int[] rects = nSetPath(dl.buffer(), dl.size(), p1.mRects, p1.mCount);
        setRects(rects, rects.length / 4);
        return mCount > 0;
    }
    private static native int[] nSetPath(java.nio.ByteBuffer buf, int size, int[] clip,
            int clipCount);
    private static native byte[] nBoundaryPath(int[] rects, int count);
    public void translate(int p0, int p1) {
        for (int i = 0; i < mCount; i++) {
            mRects[4 * i] += p0;
            mRects[4 * i + 1] += p1;
            mRects[4 * i + 2] += p0;
            mRects[4 * i + 3] += p1;
        }
        if (mCount > 0) {
            mRect.offset(p0, p1);
        }
    }
    public void translate(int p0, int p1, android.graphics.Region p2) {
        p2.set(this);
        p2.translate(p0, p1);
    }
    public final boolean union(android.graphics.Rect p0) {
        return op(p0, Op.UNION);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mCount);
        for (int i = 0; i < 4 * mCount; i++) {
            p0.writeInt(mRects[i]);
        }
    }
    public enum Op {
        DIFFERENCE, INTERSECT, REPLACE, REVERSE_DIFFERENCE, UNION, XOR;
    }
}
