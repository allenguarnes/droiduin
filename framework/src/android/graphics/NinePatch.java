package android.graphics;

import droiduin.Internal;

/**
 * A bitmap with a nine-patch chunk, drawn as a Skia image lattice in one op. The chunk is the
 * serialized {@code Res_png_9patch} that decoding produces (little-endian, see
 * {@code natives/graphics/ninepatch.rs}); its divs are already scaled with the pixels. As
 * AOSP's {@code Res_png_9patch::deserialize}, the stored offsets are ignored: the x divs follow
 * the 32-byte header, then the y divs (apps build chunks in code with zero offsets).
 */
public class NinePatch {
    private static final int HEADER = 32;

    private final Bitmap mBitmap;
    private final String mName;
    private Paint mPaint;
    /** X stretch pairs then y stretch pairs. */
    private final int[] mDivs;
    private final int mNumX;
    private final int mNumY;

    public NinePatch(Bitmap bitmap, byte[] chunk) {
        this(bitmap, chunk, null);
    }

    public NinePatch(Bitmap bitmap, byte[] chunk, String srcName) {
        if (!isNinePatchChunk(chunk)) {
            throw new IllegalArgumentException("not a nine-patch chunk");
        }
        mBitmap = bitmap;
        mName = srcName;
        mNumX = chunk[1] & 0xFF;
        mNumY = chunk[2] & 0xFF;
        if (chunk.length < HEADER + 4L * (mNumX + mNumY)) {
            throw new IllegalArgumentException("Array too small for chunk.");
        }
        mDivs = new int[mNumX + mNumY];
        int xOff = HEADER;
        int yOff = HEADER + 4 * mNumX;
        for (int i = 0; i < mNumX; i++) {
            mDivs[i] = readInt(chunk, xOff + 4 * i);
        }
        for (int i = 0; i < mNumY; i++) {
            mDivs[mNumX + i] = readInt(chunk, yOff + 4 * i);
        }
    }

    private static int readInt(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16
                | (b[at + 3] & 0xFF) << 24;
    }

    /**
     * Whether {@code chunk} is a nine-patch chunk: AOSP checks only its size and that it is
     * not a deserialized in-memory one ({@code wasDeserialized} = -1).
     */
    public static boolean isNinePatchChunk(byte[] chunk) {
        return chunk != null && chunk.length >= HEADER && chunk[0] != -1;
    }

    /** The chunk's padding into {@code out} (left, top, right, bottom). */
    static void readPadding(byte[] chunk, Rect out) {
        out.set(readInt(chunk, 12), readInt(chunk, 20), readInt(chunk, 16), readInt(chunk, 24));
    }

    /** Padding of a decoded nine-patch bitmap, or false (and {@code out} unchanged) if none. */
    @Internal
    public static boolean getPadding(Bitmap bitmap, Rect out) {
        byte[] chunk = bitmap.getNinePatchChunk();
        if (chunk == null || !isNinePatchChunk(chunk)) {
            return false;
        }
        readPadding(chunk, out);
        return true;
    }

    public void draw(Canvas canvas, RectF location) {
        draw(canvas, location.left, location.top, location.right, location.bottom, mPaint);
    }

    public void draw(Canvas canvas, Rect location) {
        draw(canvas, location, mPaint);
    }

    public void draw(Canvas canvas, Rect location, Paint paint) {
        draw(canvas, location.left, location.top, location.right, location.bottom, paint);
    }

    private void draw(Canvas canvas, float l, float t, float r, float b, Paint paint) {
        canvas.drawLattice(mBitmap, mDivs, mNumX, mNumY, l, t, r, b, paint);
    }

    public Bitmap getBitmap() {
        return mBitmap;
    }

    public int getDensity() {
        return mBitmap.getDensity();
    }

    public int getWidth() {
        return mBitmap.getWidth();
    }

    public int getHeight() {
        return mBitmap.getHeight();
    }

    public String getName() {
        return mName;
    }

    public Paint getPaint() {
        return mPaint;
    }

    public void setPaint(Paint p) {
        mPaint = p;
    }

    public final boolean hasAlpha() {
        return mBitmap.hasAlpha();
    }

    // Not implemented yet.
    public final android.graphics.Region getTransparentRegion(android.graphics.Rect p0) {
        throw new droiduin.NotImplemented("android.graphics.NinePatch#getTransparentRegion(android.graphics.Rect)");
    }
}
