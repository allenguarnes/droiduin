package android.app;

/**
 * Options for starting an Activity. Activities open as desktop windows that the compositor
 * animates, so the animation makers return options that only record what was asked (and
 * {@link #toBundle} carries it); a scene transition moves nothing, but the started Activity's
 * enter transitions run ({@link EnterTransition}). Launch bounds, display, lock task, splash
 * screen and background-start settings are kept and read back. Picture-in-picture launches
 * and usage time reports are not implemented.
 */
public class ActivityOptions {
    public static final String EXTRA_USAGE_TIME_REPORT = "android.activity.usage_time";
    public static final String EXTRA_USAGE_TIME_REPORT_PACKAGES = "android.usage_time_packages";
    @Deprecated public static final int MODE_BACKGROUND_ACTIVITY_START_ALLOWED = 1;
    public static final int MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS = 3;
    public static final int MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE = 4;
    public static final int MODE_BACKGROUND_ACTIVITY_START_DENIED = 2;
    public static final int MODE_BACKGROUND_ACTIVITY_START_SYSTEM_DEFINED = 0;

    // AOSP's animation types and bundle keys.
    private static final int ANIM_NONE = 0;
    private static final int ANIM_CUSTOM = 1;
    private static final int ANIM_SCALE_UP = 2;
    private static final int ANIM_THUMBNAIL_SCALE_UP = 3;
    private static final int ANIM_SCENE_TRANSITION = 5;
    private static final int ANIM_CLIP_REVEAL = 11;
    private static final String KEY_PACKAGE_NAME = "android:activity.packageName";
    private static final String KEY_ANIM_TYPE = "android:activity.animType";
    private static final String KEY_ANIM_ENTER_RES_ID = "android:activity.animEnterRes";
    private static final String KEY_ANIM_EXIT_RES_ID = "android:activity.animExitRes";
    private static final String KEY_ANIM_BACKGROUND_COLOR = "android:activity.backgroundColor";
    private static final String KEY_SHARED_ELEMENTS = "android:activity.sharedElementNames";
    private static final String KEY_LAUNCH_BOUNDS = "android:activity.launchBounds";
    private static final String KEY_LAUNCH_DISPLAY_ID = "android.activity.launchDisplayId";
    private static final String KEY_LOCK_TASK_MODE = "android:activity.lockTaskMode";
    private static final String KEY_SPLASH_SCREEN_STYLE = "android.activity.splashScreenStyle";
    private static final String KEY_TASK_LAUNCH_BEHIND = "android:activity.launchTaskBehind";

    private String mPackageName;
    private int mAnimationType = ANIM_NONE;
    private int mEnterResId;
    private int mExitResId;
    private int mBackgroundColor;
    /** A scene transition's shared elements, by their names in the started Activity. */
    private java.util.ArrayList<String> mSharedElementNames;
    private boolean mTaskLaunchBehind;
    private android.graphics.Rect mLaunchBounds;
    private int mLaunchDisplayId = android.view.Display.INVALID_DISPLAY;
    private boolean mLockTaskMode;
    private int mSplashScreenStyle;
    private int mPendingIntentStartMode = MODE_BACKGROUND_ACTIVITY_START_SYSTEM_DEFINED;
    private int mPendingIntentCreatorStartMode = MODE_BACKGROUND_ACTIVITY_START_SYSTEM_DEFINED;
    private boolean mShareIdentity;
    private boolean mAllowPassThroughOnTouchOutside;

    ActivityOptions() {
    }

    /** Options with only a window animation type, for the makers below. */
    private static ActivityOptions animation(android.content.Context context, int type) {
        final ActivityOptions opts = new ActivityOptions();
        opts.mPackageName = context != null ? context.getPackageName() : null;
        opts.mAnimationType = type;
        return opts;
    }

    public android.graphics.Rect getLaunchBounds() {
        return mLaunchBounds;
    }
    public int getLaunchDisplayId() {
        return mLaunchDisplayId;
    }
    public boolean getLockTaskMode() {
        return mLockTaskMode;
    }
    public int getPendingIntentBackgroundActivityStartMode() {
        return mPendingIntentStartMode;
    }
    public int getPendingIntentCreatorBackgroundActivityStartMode() {
        return mPendingIntentCreatorStartMode;
    }
    public int getSplashScreenStyle() {
        return mSplashScreenStyle;
    }
    public boolean isAllowPassThroughOnTouchOutside() {
        return mAllowPassThroughOnTouchOutside;
    }
    @Deprecated public boolean isPendingIntentBackgroundActivityLaunchAllowed() {
        return mPendingIntentStartMode != MODE_BACKGROUND_ACTIVITY_START_DENIED;
    }
    public boolean isShareIdentityEnabled() {
        return mShareIdentity;
    }
    public static android.app.ActivityOptions makeBasic() {
        return new ActivityOptions();
    }
    public static android.app.ActivityOptions makeClipRevealAnimation(android.view.View p0, int p1, int p2, int p3, int p4) {
        return animation(p0.getContext(), ANIM_CLIP_REVEAL);
    }
    public static android.app.ActivityOptions makeCustomAnimation(android.content.Context p0, int p1, int p2) {
        return makeCustomAnimation(p0, p1, p2, 0);
    }
    public static android.app.ActivityOptions makeCustomAnimation(android.content.Context p0, int p1, int p2, int p3) {
        final ActivityOptions opts = animation(p0, ANIM_CUSTOM);
        opts.mEnterResId = p1;
        opts.mExitResId = p2;
        opts.mBackgroundColor = p3;
        return opts;
    }
    public static android.app.ActivityOptions makeLaunchIntoPip(android.app.PictureInPictureParams p0) {
        throw new droiduin.NotImplemented("android.app.ActivityOptions#makeLaunchIntoPip(android.app.PictureInPictureParams)");
    }
    public static android.app.ActivityOptions makeScaleUpAnimation(android.view.View p0, int p1, int p2, int p3, int p4) {
        return animation(p0.getContext(), ANIM_SCALE_UP);
    }
    public static android.app.ActivityOptions makeSceneTransitionAnimation(android.app.Activity p0, android.view.View p1, String p2) {
        return makeSceneTransitionAnimation(p0, android.util.Pair.create(p1, p2));
    }
    @java.lang.SafeVarargs public static android.app.ActivityOptions makeSceneTransitionAnimation(android.app.Activity p0, android.util.Pair<android.view.View, java.lang.String>... p1) {
        // AOSP: a plain start from a window without activity transitions.
        final android.view.Window window = p0.getWindow();
        if (window == null
                || !window.hasFeature(android.view.Window.FEATURE_ACTIVITY_TRANSITIONS)) {
            return animation(p0, ANIM_NONE);
        }
        final ActivityOptions opts = animation(p0, ANIM_SCENE_TRANSITION);
        opts.mSharedElementNames = new java.util.ArrayList<>();
        if (p1 != null) {
            for (android.util.Pair<android.view.View, String> element : p1) {
                if (element.second == null) {
                    throw new IllegalArgumentException("Shared element name must not be null");
                }
                opts.mSharedElementNames.add(element.second);
            }
        }
        return opts;
    }
    public static android.app.ActivityOptions makeTaskLaunchBehind() {
        final ActivityOptions opts = new ActivityOptions();
        opts.mTaskLaunchBehind = true;
        return opts;
    }
    public static android.app.ActivityOptions makeThumbnailScaleUpAnimation(android.view.View p0, android.graphics.Bitmap p1, int p2, int p3) {
        return animation(p0.getContext(), ANIM_THUMBNAIL_SCALE_UP);
    }
    public void requestUsageTimeReport(android.app.PendingIntent p0) {
        // No usage time is tracked, so the report is never sent.
    }
    public void setAllowPassThroughOnTouchOutside(boolean p0) {
        mAllowPassThroughOnTouchOutside = p0;
    }
    /** Ignored: there is no app verification service to hand it to. */
    public android.app.ActivityOptions setAppVerificationBundle(android.os.Bundle p0) {
        return this;
    }
    public android.app.ActivityOptions setLaunchBounds(android.graphics.Rect p0) {
        mLaunchBounds = p0 != null ? new android.graphics.Rect(p0) : null;
        return this;
    }
    public android.app.ActivityOptions setLaunchDisplayId(int p0) {
        mLaunchDisplayId = p0;
        return this;
    }
    public android.app.ActivityOptions setLockTaskEnabled(boolean p0) {
        mLockTaskMode = p0;
        return this;
    }
    @Deprecated public void setPendingIntentBackgroundActivityLaunchAllowed(boolean p0) {
        mPendingIntentStartMode = p0 ? MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                : MODE_BACKGROUND_ACTIVITY_START_DENIED;
    }
    public android.app.ActivityOptions setPendingIntentBackgroundActivityStartMode(int p0) {
        mPendingIntentStartMode = p0;
        return this;
    }
    public android.app.ActivityOptions setPendingIntentCreatorBackgroundActivityStartMode(int p0) {
        mPendingIntentCreatorStartMode = p0;
        return this;
    }
    public android.app.ActivityOptions setShareIdentityEnabled(boolean p0) {
        mShareIdentity = p0;
        return this;
    }
    public android.app.ActivityOptions setSplashScreenStyle(int p0) {
        mSplashScreenStyle = p0;
        return this;
    }
    /** The options under AOSP's keys, for {@code startActivity(intent, bundle)}. */
    public android.os.Bundle toBundle() {
        final android.os.Bundle b = new android.os.Bundle();
        if (mPackageName != null) {
            b.putString(KEY_PACKAGE_NAME, mPackageName);
        }
        b.putInt(KEY_ANIM_TYPE, mAnimationType);
        if (mAnimationType == ANIM_CUSTOM) {
            b.putInt(KEY_ANIM_ENTER_RES_ID, mEnterResId);
            b.putInt(KEY_ANIM_EXIT_RES_ID, mExitResId);
            b.putInt(KEY_ANIM_BACKGROUND_COLOR, mBackgroundColor);
        }
        if (mAnimationType == ANIM_SCENE_TRANSITION) {
            b.putStringArrayList(KEY_SHARED_ELEMENTS, mSharedElementNames);
        }
        if (mLaunchBounds != null) {
            b.putParcelable(KEY_LAUNCH_BOUNDS, mLaunchBounds);
        }
        if (mLaunchDisplayId != android.view.Display.INVALID_DISPLAY) {
            b.putInt(KEY_LAUNCH_DISPLAY_ID, mLaunchDisplayId);
        }
        if (mLockTaskMode) {
            b.putBoolean(KEY_LOCK_TASK_MODE, true);
        }
        if (mSplashScreenStyle != 0) {
            b.putInt(KEY_SPLASH_SCREEN_STYLE, mSplashScreenStyle);
        }
        if (mTaskLaunchBehind) {
            b.putBoolean(KEY_TASK_LAUNCH_BEHIND, true);
        }
        return b;
    }
    /** Takes {@code p0}'s animation, when it has one (AOSP). */
    public void update(android.app.ActivityOptions p0) {
        if (p0.mPackageName != null) {
            mPackageName = p0.mPackageName;
        }
        if (p0.mAnimationType != ANIM_NONE) {
            mAnimationType = p0.mAnimationType;
            mEnterResId = p0.mEnterResId;
            mExitResId = p0.mExitResId;
            mBackgroundColor = p0.mBackgroundColor;
            mSharedElementNames = p0.mSharedElementNames;
        }
    }

    /** Whether {@code options} (a {@link #toBundle}, or null) start with a scene transition. */
    static boolean isSceneTransition(android.os.Bundle options) {
        return options != null && options.getInt(KEY_ANIM_TYPE) == ANIM_SCENE_TRANSITION;
    }

    /** Whether the scene transition of {@code options} has shared elements. */
    static boolean hasSharedElements(android.os.Bundle options) {
        final java.util.ArrayList<String> names = options.getStringArrayList(KEY_SHARED_ELEMENTS);
        return names != null && !names.isEmpty();
    }
}
