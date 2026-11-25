package droiduin.display;

/**
 * A two-finger touchpad swipe as Back, decided per gesture: a scroll that starts mostly
 * horizontal and toward the left (the content follows the fingers to the right, as with the
 * desktops' default natural scrolling) where nothing under the pointer can scroll further left
 * is held back from the app, and is Back when the fingers lift after {@link #TRIGGER_DP} of
 * it. Anything else, including a horizontal swipe over a list or pager that can still scroll
 * left, goes to the app, delayed by at most {@link #SLOP_DP} of movement at its start. This
 * is the browsers' rule (Back from overscrolling at the left edge), so pagers and carousels
 * keep their swipes and the gesture means the same everywhere; ending the swipe back where it
 * started cancels it.
 */
public final class BackSwipe {
    /** Movement before a horizontal-looking start is decided, and the distance for Back. */
    static final float SLOP_DP = 8f;
    static final float TRIGGER_DP = 96f;

    /** No gesture, or it goes to the app. */
    public static final int APP = 0;
    /** Too early to tell: held back. */
    public static final int UNDECIDED = 1;
    /** A Back swipe: held back until the fingers lift. */
    public static final int BACK = 2;

    private final float mDensity;
    private int mState = APP;
    private float mSumX;
    private float mSumY;

    public BackSwipe(float density) {
        mDensity = density;
    }

    /**
     * A gesture starts: {@code enabled} by the Hub's switch, and {@code canScrollLeft}, whether
     * a view under the pointer can still scroll toward the left.
     */
    public void start(boolean enabled, boolean canScrollLeft) {
        mState = enabled && !canScrollLeft ? UNDECIDED : APP;
        mSumX = 0f;
        mSumY = 0f;
    }

    /**
     * One scroll frame, {@code dx}, {@code dy} px (positive: right, down). Returns the state
     * after it; when it turns {@link #APP}, {@link #heldX}/{@link #heldY} are the movement held
     * back so far, for the app.
     */
    public int move(float dx, float dy) {
        if (mState == APP) {
            return APP;
        }
        mSumX += dx;
        mSumY += dy;
        if (mState == UNDECIDED && Math.hypot(mSumX, mSumY) >= SLOP_DP * mDensity) {
            mState = mSumX < 0f && Math.abs(mSumX) > 2f * Math.abs(mSumY) ? BACK : APP;
        }
        return mState;
    }

    public int state() {
        return mState;
    }

    public float heldX() {
        return mSumX;
    }

    public float heldY() {
        return mSumY;
    }

    /** The fingers lifted: whether the gesture was Back. Ends it. */
    public boolean end() {
        boolean back = mState == BACK && -mSumX >= TRIGGER_DP * mDensity;
        mState = APP;
        return back;
    }
}
