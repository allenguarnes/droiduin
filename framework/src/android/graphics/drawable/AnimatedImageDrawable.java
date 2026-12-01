package android.graphics.drawable;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;

/**
 * An animated GIF or WebP from {@code ImageDecoder.decodeDrawable}. The codec stays open
 * natively ({@code natives/graphics/movie.rs}) and decodes the frame due at each draw into one
 * bitmap of the image's size, so memory is one frame plus the encoded data, which stays native
 * (a file or a stored asset is mapped, not copied). Frames advance on
 * draws: a running drawable schedules its next invalidation for when the next frame is due
 * (late draws skip frames). As on Android it does not start by itself; {@link #start} begins at
 * the next draw. The repeat count is the encoded one until set; once the last repetition ends
 * the last frame stays and {@code onAnimationEnd} is posted.
 */
public class AnimatedImageDrawable extends Drawable implements Animatable2 {
    static {
        droiduin.Native.bind(AnimatedImageDrawable.class);
    }

    public static final int REPEAT_INFINITE = -1;

    private static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();

    /** Frees the native codec once the drawable is unreachable. */
    private static final class Releaser implements Runnable {
        long handle;

        Releaser(long handle) {
            this.handle = handle;
        }

        @Override
        public void run() {
            nFree(handle);
        }
    }

    private final long mNative;
    /** The current frame, decoded on demand at the image's size; null when empty. */
    private final Bitmap mFrame;
    private final int[] mDurations;
    private final int mIntrinsicWidth;
    private final int mIntrinsicHeight;
    /** Source rect in frame pixels (target size and crop applied), or null for all of it. */
    private final Rect mSrc;
    /** The post processor's drawing, in the decoded size's coordinates, drawn on each frame. */
    private final Picture mPostProcess;
    /** Where the post-process picture is drawn within the decoded size: minus the crop's origin. */
    private final float mDecodedWidth;
    private final float mDecodedHeight;
    private final float mCropLeft;
    private final float mCropTop;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect mDst = new Rect();
    private final Runnable mInvalidate = this::invalidateSelf;
    private ArrayList<AnimationCallback> mCallbacks;
    private Handler mHandler;

    private int mRepeatCount;
    private boolean mAutoMirrored;
    /** {@link #start} called; the clock starts at the next draw. */
    private boolean mStarting;
    private boolean mRunning;
    private boolean mFinished;
    private int mIndex;
    /** Repetitions completed. */
    private int mLoops;
    /** Uptime when the current frame ends. */
    private long mFrameEnd;

    /** An empty drawable: draws nothing, and {@link #start} throws. */
    public AnimatedImageDrawable() {
        mNative = 0;
        mFrame = null;
        mDurations = new int[0];
        mIntrinsicWidth = mIntrinsicHeight = 0;
        mSrc = null;
        mPostProcess = null;
        mDecodedWidth = mDecodedHeight = mCropLeft = mCropTop = 0;
    }

    private AnimatedImageDrawable(long handle, int[] info, int width, int height, Rect crop,
            Picture postProcess, int srcDensity, int dstDensity) {
        mNative = handle;
        CLEANER.register(this, new Releaser(handle));
        int w = info[0];
        int h = info[1];
        mRepeatCount = info[3];
        mDurations = nDurations(handle);
        mFrame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        mDecodedWidth = width;
        mDecodedHeight = height;
        if (crop != null) {
            float sx = (float) w / width;
            float sy = (float) h / height;
            mSrc = new Rect(Math.round(crop.left * sx), Math.round(crop.top * sy),
                    Math.round(crop.right * sx), Math.round(crop.bottom * sy));
            mCropLeft = crop.left;
            mCropTop = crop.top;
            width = crop.width();
            height = crop.height();
        } else {
            mSrc = null;
            mCropLeft = mCropTop = 0;
        }
        mPostProcess = postProcess;
        mIntrinsicWidth = scale(width, srcDensity, dstDensity);
        mIntrinsicHeight = scale(height, srcDensity, dstDensity);
    }

    /** AOSP {@code Bitmap.scaleFromDensity}. */
    private static int scale(int size, int src, int dst) {
        if (src == Bitmap.DENSITY_NONE || dst == Bitmap.DENSITY_NONE || src == dst) {
            return size;
        }
        return (size * dst + (src >> 1)) / src;
    }

    /**
     * Opens {@code data[offset, offset + length)} for {@link #open(long, int[], int, int, Rect,
     * Picture, int, int)}: a native handle (0 if it is no image), with {@code info} (5 ints)
     * describing it. The bytes are copied natively.
     */
    @droiduin.Internal
    public static long openHandle(byte[] data, int offset, int length, int[] info) {
        return nOpen(data, offset, length, info);
    }

    /**
     * {@link #openHandle(byte[], int, int, int[])} of {@code fd}'s bytes
     * {@code [offset, offset + length)} (to its end for a negative {@code length}), never
     * copied: the file is mapped until the image is freed, so the descriptor may be closed.
     * Throws for a descriptor that is no regular file (a pipe).
     */
    @droiduin.Internal
    public static long openHandle(java.io.FileDescriptor fd, long offset, long length,
            int[] info) throws java.io.IOException {
        return nOpenFd(fd, offset, length, info);
    }

    /**
     * {@link #openHandle(byte[], int, int, int[])} of the rest of asset stream {@code in}: a
     * stored asset is read from the mapped APK, a deflated one inflated natively; {@code in}
     * may be closed afterwards.
     */
    @droiduin.Internal
    public static long openHandle(android.content.res.AssetManager.AssetInputStream in,
            int[] info) throws java.io.IOException {
        synchronized (in) {
            long asset = in.getNativeAsset();
            if (asset == 0) {
                throw new java.io.IOException("Stream Closed");
            }
            return nOpenAsset(asset, info);
        }
    }

    /**
     * The drawable over the image an {@code openHandle} opened, which it takes (freed now when
     * it is no animation: one frame, or 0), drawn at {@code width} x {@code height} (cropped
     * to {@code crop} of that size, null for none) with the post processor's drawing over
     * each frame; null if it is not one.
     */
    @droiduin.Internal
    public static AnimatedImageDrawable open(long handle, int[] info, int width, int height,
            Rect crop, Picture postProcess, int srcDensity, int dstDensity) {
        if (handle == 0) {
            return null;
        }
        if (info[2] <= 1) {
            nFree(handle);
            return null;
        }
        return new AnimatedImageDrawable(handle, info, width, height, crop, postProcess,
                srcDensity, dstDensity);
    }

    /** Whether the image an {@code openHandle} opened has more than one frame; frees it. */
    @droiduin.Internal
    public static boolean isAnimated(long handle, int[] info) {
        if (handle == 0) {
            return false;
        }
        nFree(handle);
        return info[2] > 1;
    }

    @Override
    public int getIntrinsicWidth() {
        return mIntrinsicWidth;
    }

    @Override
    public int getIntrinsicHeight() {
        return mIntrinsicHeight;
    }

    @Override
    public void draw(Canvas canvas) {
        if (mFrame == null) {
            return;
        }
        long next;
        boolean started;
        boolean ended;
        synchronized (this) {
            long now = SystemClock.uptimeMillis();
            started = mStarting;
            if (mStarting) {
                mStarting = false;
                mRunning = true;
                mFrameEnd = now + mDurations[mIndex];
            }
            ended = mRunning && advance(now);
            if (!nSeek(mNative, mFrame.nativeHandle(), mIndex)) {
                return;
            }
            next = mRunning ? mFrameEnd : -1;
        }
        if (started) {
            post(true);
        }
        Rect b = getBounds();
        int save = canvas.save();
        if (mAutoMirrored && getLayoutDirection() == android.util.LayoutDirection.RTL) {
            canvas.translate(b.right + b.left, 0);
            canvas.scale(-1, 1);
        }
        mDst.set(b);
        canvas.drawBitmap(mFrame, mSrc, mDst, mPaint);
        if (mPostProcess != null && mIntrinsicWidth > 0 && mIntrinsicHeight > 0) {
            float w = mSrc == null ? mDecodedWidth : mSrc.width() * mDecodedWidth / mFrame.getWidth();
            float h = mSrc == null ? mDecodedHeight
                    : mSrc.height() * mDecodedHeight / mFrame.getHeight();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / w, b.height() / h);
            canvas.translate(-mCropLeft, -mCropTop);
            canvas.drawPicture(mPostProcess);
        }
        canvas.restoreToCount(save);
        if (next >= 0) {
            scheduleSelf(mInvalidate, next);
        } else if (ended) {
            post(false);
        }
    }

    /**
     * Moves to the frame due at {@code now}; true when that ended the last repetition (the last
     * frame stays). Holds the lock.
     */
    private boolean advance(long now) {
        int n = mDurations.length;
        // At most one pass: a drawable not drawn for a while resumes from the next frame.
        for (int steps = 0; now >= mFrameEnd && steps < n; steps++) {
            int i = mIndex + 1;
            if (i == n) {
                if (mRepeatCount != REPEAT_INFINITE && mLoops >= mRepeatCount) {
                    mRunning = false;
                    mFinished = true;
                    return true;
                }
                mLoops++;
                i = 0;
            }
            mIndex = i;
            mFrameEnd += mDurations[i];
        }
        if (now >= mFrameEnd) {
            mFrameEnd = now + mDurations[mIndex];
        }
        return false;
    }

    @Override
    public void start() {
        if (mFrame == null) {
            throw new IllegalStateException("called start on empty AnimatedImageDrawable");
        }
        synchronized (this) {
            if (mRunning || mStarting) {
                return;
            }
            if (mFinished) {
                mFinished = false;
                mIndex = 0;
                mLoops = 0;
            }
            mStarting = true;
        }
        invalidateSelf();
    }

    @Override
    public void stop() {
        if (mFrame == null) {
            throw new IllegalStateException("called stop on empty AnimatedImageDrawable");
        }
        boolean was;
        synchronized (this) {
            was = mRunning || mStarting;
            mRunning = mStarting = false;
        }
        if (was) {
            unscheduleSelf(mInvalidate);
            post(false);
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return mRunning || mStarting;
    }

    public void setRepeatCount(int repeatCount) {
        if (repeatCount < REPEAT_INFINITE) {
            throw new IllegalArgumentException("invalid value passed to setRepeatCount"
                    + repeatCount);
        }
        synchronized (this) {
            mRepeatCount = repeatCount;
        }
    }

    public synchronized int getRepeatCount() {
        return mRepeatCount;
    }

    /** Posts the callbacks' start or end on the main thread, as AOSP. */
    private void post(boolean start) {
        if (mCallbacks == null || mCallbacks.isEmpty()) {
            return;
        }
        Runnable r = () -> {
            if (mCallbacks == null) {
                return;
            }
            for (AnimationCallback cb : new ArrayList<>(mCallbacks)) {
                if (start) {
                    cb.onAnimationStart(this);
                } else {
                    cb.onAnimationEnd(this);
                }
            }
        };
        Looper main = Looper.getMainLooper();
        if (main == null) {
            r.run();
            return;
        }
        if (mHandler == null) {
            mHandler = new Handler(main);
        }
        mHandler.post(r);
    }

    @Override
    public void registerAnimationCallback(AnimationCallback callback) {
        if (callback == null) {
            return;
        }
        if (mCallbacks == null) {
            mCallbacks = new ArrayList<>();
        }
        if (!mCallbacks.contains(callback)) {
            mCallbacks.add(callback);
        }
    }

    @Override
    public boolean unregisterAnimationCallback(AnimationCallback callback) {
        return callback != null && mCallbacks != null && mCallbacks.remove(callback);
    }

    @Override
    public void clearAnimationCallbacks() {
        mCallbacks = null;
    }

    @Override
    public void setAlpha(int alpha) {
        if (alpha < 0 || alpha > 255) {
            throw new IllegalArgumentException("Alpha must be between 0 and 255! provided "
                    + alpha);
        }
        mPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return mPaint.getAlpha();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        mPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public ColorFilter getColorFilter() {
        return mPaint.getColorFilter();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void setAutoMirrored(boolean mirrored) {
        if (mAutoMirrored != mirrored) {
            mAutoMirrored = mirrored;
            invalidateSelf();
        }
    }

    @Override
    public final boolean isAutoMirrored() {
        return mAutoMirrored;
    }

    @Override
    public boolean onLayoutDirectionChanged(int layoutDirection) {
        return mAutoMirrored;
    }

    private static native long nOpen(byte[] data, int offset, int length, int[] info);
    private static native long nOpenFd(java.io.FileDescriptor fd, long offset, long length,
            int[] info) throws java.io.IOException;
    private static native long nOpenAsset(long asset, int[] info) throws java.io.IOException;
    private static native int[] nDurations(long handle);
    private static native boolean nSeek(long handle, long bitmap, int index);
    private static native void nFree(long handle);
}
