/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/view/WindowManager.java @ android-15.0.0_r36
// (LayoutParams.setSurfaceInsets)
package android.view;

/**
 * The window manager of a {@link android.content.Context} ({@code WindowManagerImpl} is the
 * implementation): views added here become windows of their own. {@link LayoutParams} holds
 * the window attributes; the sub-window types, flags and gravity it carries pick the native
 * surface (see {@link WindowManagerGlobal}).
 */
public interface WindowManager extends android.view.ViewManager {
    public static final int COMPAT_SMALL_COVER_SCREEN_OPT_IN = 1;
    public static final String PROPERTY_ACTIVITY_EMBEDDING_ALLOW_SYSTEM_OVERRIDE = "android.window.PROPERTY_ACTIVITY_EMBEDDING_ALLOW_SYSTEM_OVERRIDE";
    public static final String PROPERTY_ACTIVITY_EMBEDDING_SPLITS_ENABLED = "android.window.PROPERTY_ACTIVITY_EMBEDDING_SPLITS_ENABLED";
    public static final String PROPERTY_CAMERA_COMPAT_ALLOW_FORCE_ROTATION = "android.window.PROPERTY_CAMERA_COMPAT_ALLOW_FORCE_ROTATION";
    public static final String PROPERTY_CAMERA_COMPAT_ALLOW_REFRESH = "android.window.PROPERTY_CAMERA_COMPAT_ALLOW_REFRESH";
    public static final String PROPERTY_CAMERA_COMPAT_ENABLE_REFRESH_VIA_PAUSE = "android.window.PROPERTY_CAMERA_COMPAT_ENABLE_REFRESH_VIA_PAUSE";
    public static final String PROPERTY_COMPAT_ALLOW_DISPLAY_ORIENTATION_OVERRIDE = "android.window.PROPERTY_COMPAT_ALLOW_DISPLAY_ORIENTATION_OVERRIDE";
    public static final String PROPERTY_COMPAT_ALLOW_IGNORING_ORIENTATION_REQUEST_WHEN_LOOP_DETECTED = "android.window.PROPERTY_COMPAT_ALLOW_IGNORING_ORIENTATION_REQUEST_WHEN_LOOP_DETECTED";
    public static final String PROPERTY_COMPAT_ALLOW_MIN_ASPECT_RATIO_OVERRIDE = "android.window.PROPERTY_COMPAT_ALLOW_MIN_ASPECT_RATIO_OVERRIDE";
    public static final String PROPERTY_COMPAT_ALLOW_ORIENTATION_OVERRIDE = "android.window.PROPERTY_COMPAT_ALLOW_ORIENTATION_OVERRIDE";
    public static final String PROPERTY_COMPAT_ALLOW_RESIZEABLE_ACTIVITY_OVERRIDES = "android.window.PROPERTY_COMPAT_ALLOW_RESIZEABLE_ACTIVITY_OVERRIDES";
    public static final String PROPERTY_COMPAT_ALLOW_SANDBOXING_VIEW_BOUNDS_APIS = "android.window.PROPERTY_COMPAT_ALLOW_SANDBOXING_VIEW_BOUNDS_APIS";
    public static final String PROPERTY_COMPAT_ALLOW_SMALL_COVER_SCREEN = "android.window.PROPERTY_COMPAT_ALLOW_SMALL_COVER_SCREEN";
    public static final String PROPERTY_COMPAT_ALLOW_USER_ASPECT_RATIO_FULLSCREEN_OVERRIDE = "android.window.PROPERTY_COMPAT_ALLOW_USER_ASPECT_RATIO_FULLSCREEN_OVERRIDE";
    public static final String PROPERTY_COMPAT_ALLOW_USER_ASPECT_RATIO_OVERRIDE = "android.window.PROPERTY_COMPAT_ALLOW_USER_ASPECT_RATIO_OVERRIDE";
    public static final String PROPERTY_COMPAT_ENABLE_FAKE_FOCUS = "android.window.PROPERTY_COMPAT_ENABLE_FAKE_FOCUS";
    public static final String PROPERTY_COMPAT_IGNORE_REQUESTED_ORIENTATION = "android.window.PROPERTY_COMPAT_IGNORE_REQUESTED_ORIENTATION";
    public static final String PROPERTY_SUPPORTS_MULTI_INSTANCE_SYSTEM_UI = "android.window.PROPERTY_SUPPORTS_MULTI_INSTANCE_SYSTEM_UI";
    public static final int SCREEN_RECORDING_STATE_NOT_VISIBLE = 0;
    public static final int SCREEN_RECORDING_STATE_VISIBLE = 1;
    /** Called at once with the current (always false) state, as AOSP does on registration. */
    public default void addCrossWindowBlurEnabledListener(java.util.function.Consumer<java.lang.Boolean> p0) {
        p0.accept(isCrossWindowBlurEnabled());
    }
    public default void addCrossWindowBlurEnabledListener(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Boolean> p1) {
        boolean enabled = isCrossWindowBlurEnabled();
        p0.execute(() -> p1.accept(enabled));
    }
    public default void addProposedRotationListener(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) {
    }
    /** Screen recording state is not reported on Wayland: always {@link #SCREEN_RECORDING_STATE_NOT_VISIBLE}. */
    public default int addScreenRecordingCallback(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Integer> p1) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        return SCREEN_RECORDING_STATE_NOT_VISIBLE;
    }
    /** The window's size (its display's metrics), with no insets. */
    public default android.view.WindowMetrics getCurrentWindowMetrics() {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        getDefaultDisplay().getMetrics(m);
        return new WindowMetrics(new android.graphics.Rect(0, 0, m.widthPixels, m.heightPixels),
                new WindowInsets.Builder().build(), m.density);
    }
    @Deprecated public android.view.Display getDefaultDisplay();
    /**
     * The bounds of the window's display, which is the window itself, as for
     * {@link Display#getRealMetrics}: AOSP's maximum bounds are the display the configuration
     * describes. The monitor's size is only in {@link Display#getMode}; apps tell a tablet from
     * a phone by these bounds (Chromium's DeviceFormFactor), which must agree with
     * {@code smallestScreenWidthDp}.
     */
    public default android.view.WindowMetrics getMaximumWindowMetrics() {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        getDefaultDisplay().getRealMetrics(m);
        return new WindowMetrics(new android.graphics.Rect(0, 0, m.widthPixels, m.heightPixels),
                new WindowInsets.Builder().build(), m.density);
    }
    /** Windows are not blurred across: blur behind and background blur radii are ignored. */
    public default boolean isCrossWindowBlurEnabled() {
        return false;
    }
    public default android.window.InputTransferToken registerBatchedSurfaceControlInputReceiver(android.window.InputTransferToken p0, android.view.SurfaceControl p1, android.view.Choreographer p2, android.view.SurfaceControlInputReceiver p3) {
        throw new droiduin.NotImplemented("android.view.WindowManager#registerBatchedSurfaceControlInputReceiver(android.window.InputTransferToken,android.view.SurfaceControl,android.view.Choreographer,android.view.SurfaceControlInputReceiver)");
    }
    public default void registerTrustedPresentationListener(android.os.IBinder p0, android.window.TrustedPresentationThresholds p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
    }
    public default android.window.InputTransferToken registerUnbatchedSurfaceControlInputReceiver(android.window.InputTransferToken p0, android.view.SurfaceControl p1, android.os.Looper p2, android.view.SurfaceControlInputReceiver p3) {
        throw new droiduin.NotImplemented("android.view.WindowManager#registerUnbatchedSurfaceControlInputReceiver(android.window.InputTransferToken,android.view.SurfaceControl,android.os.Looper,android.view.SurfaceControlInputReceiver)");
    }
    public default void removeCrossWindowBlurEnabledListener(java.util.function.Consumer<java.lang.Boolean> p0) {
    }
    public default void removeProposedRotationListener(java.util.function.IntConsumer p0) {
    }
    public default void removeScreenRecordingCallback(java.util.function.Consumer<java.lang.Integer> p0) {
    }
    public void removeViewImmediate(android.view.View p0);
    public default boolean transferTouchGesture(android.window.InputTransferToken p0, android.window.InputTransferToken p1) {
        throw new droiduin.NotImplemented("android.view.WindowManager#transferTouchGesture(android.window.InputTransferToken,android.window.InputTransferToken)");
    }
    public default void unregisterSurfaceControlInputReceiver(android.view.SurfaceControl p0) {
    }
    public default void unregisterTrustedPresentationListener(java.util.function.Consumer<java.lang.Boolean> p0) {
    }
    public static class BadTokenException extends java.lang.RuntimeException {
        public BadTokenException() {
            super();
        }
        public BadTokenException(String p0) {
            super(p0);
        }
    }
    public static class InvalidDisplayException extends java.lang.RuntimeException {
        public InvalidDisplayException() {
            super();
        }
        public InvalidDisplayException(String p0) {
            super(p0);
        }
    }
    public static class LayoutParams extends android.view.ViewGroup.LayoutParams implements android.os.Parcelable {
        public static final int ALPHA_CHANGED = 128;
        public static final int ANIMATION_CHANGED = 16;
        public static final float BRIGHTNESS_OVERRIDE_FULL = 1.0f;
        public static final float BRIGHTNESS_OVERRIDE_NONE = -1.0f;
        public static final float BRIGHTNESS_OVERRIDE_OFF = 0.0f;
        public static final android.os.Parcelable.Creator<android.view.WindowManager.LayoutParams> CREATOR = null;
        public static final int DIM_AMOUNT_CHANGED = 32;
        public static final int DISPLAY_FLAG_DISABLE_HDR_CONVERSION = 1;
        public static final int FIRST_APPLICATION_WINDOW = 1;
        public static final int FIRST_SUB_WINDOW = 1000;
        public static final int FIRST_SYSTEM_WINDOW = 2000;
        public static final int FLAGS_CHANGED = 4;
        public static final int FLAG_ALLOW_LOCK_WHILE_SCREEN_ON = 1;
        public static final int FLAG_ALT_FOCUSABLE_IM = 131072;
        public static final int FLAG_BLUR_BEHIND = 4;
        public static final int FLAG_DIM_BEHIND = 2;
        @Deprecated public static final int FLAG_DISMISS_KEYGUARD = 4194304;
        @Deprecated public static final int FLAG_DITHER = 4096;
        public static final int FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS = -2147483648;
        @Deprecated public static final int FLAG_FORCE_NOT_FULLSCREEN = 2048;
        @Deprecated public static final int FLAG_FULLSCREEN = 1024;
        public static final int FLAG_HARDWARE_ACCELERATED = 16777216;
        public static final int FLAG_IGNORE_CHEEK_PRESSES = 32768;
        public static final int FLAG_KEEP_SCREEN_ON = 128;
        @Deprecated public static final int FLAG_LAYOUT_ATTACHED_IN_DECOR = 1073741824;
        @Deprecated public static final int FLAG_LAYOUT_INSET_DECOR = 65536;
        @Deprecated public static final int FLAG_LAYOUT_IN_OVERSCAN = 33554432;
        public static final int FLAG_LAYOUT_IN_SCREEN = 256;
        public static final int FLAG_LAYOUT_NO_LIMITS = 512;
        public static final int FLAG_LOCAL_FOCUS_MODE = 268435456;
        public static final int FLAG_NOT_FOCUSABLE = 8;
        public static final int FLAG_NOT_TOUCHABLE = 16;
        public static final int FLAG_NOT_TOUCH_MODAL = 32;
        public static final int FLAG_SCALED = 16384;
        public static final int FLAG_SECURE = 8192;
        public static final int FLAG_SHOW_WALLPAPER = 1048576;
        @Deprecated public static final int FLAG_SHOW_WHEN_LOCKED = 524288;
        public static final int FLAG_SPLIT_TOUCH = 8388608;
        @Deprecated public static final int FLAG_TOUCHABLE_WHEN_WAKING = 64;
        @Deprecated public static final int FLAG_TRANSLUCENT_NAVIGATION = 134217728;
        @Deprecated public static final int FLAG_TRANSLUCENT_STATUS = 67108864;
        @Deprecated public static final int FLAG_TURN_SCREEN_ON = 2097152;
        public static final int FLAG_WATCH_OUTSIDE_TOUCH = 262144;
        public static final int FORMAT_CHANGED = 8;
        public static final int LAST_APPLICATION_WINDOW = 99;
        public static final int LAST_SUB_WINDOW = 1999;
        public static final int LAST_SYSTEM_WINDOW = 2999;
        public static final int LAYOUT_CHANGED = 1;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS = 3;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT = 0;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER = 2;
        public static final int LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES = 1;
        public static final int MEMORY_TYPE_CHANGED = 256;
        @Deprecated public static final int MEMORY_TYPE_GPU = 2;
        @Deprecated public static final int MEMORY_TYPE_HARDWARE = 1;
        @Deprecated public static final int MEMORY_TYPE_NORMAL = 0;
        @Deprecated public static final int MEMORY_TYPE_PUSH_BUFFERS = 3;
        public static final int ROTATION_ANIMATION_CHANGED = 4096;
        public static final int ROTATION_ANIMATION_CROSSFADE = 1;
        public static final int ROTATION_ANIMATION_JUMPCUT = 2;
        public static final int ROTATION_ANIMATION_ROTATE = 0;
        public static final int ROTATION_ANIMATION_SEAMLESS = 3;
        public static final int SCREEN_BRIGHTNESS_CHANGED = 2048;
        public static final int SCREEN_ORIENTATION_CHANGED = 1024;
        public static final int SOFT_INPUT_ADJUST_NOTHING = 48;
        public static final int SOFT_INPUT_ADJUST_PAN = 32;
        @Deprecated public static final int SOFT_INPUT_ADJUST_RESIZE = 16;
        public static final int SOFT_INPUT_ADJUST_UNSPECIFIED = 0;
        public static final int SOFT_INPUT_IS_FORWARD_NAVIGATION = 256;
        public static final int SOFT_INPUT_MASK_ADJUST = 240;
        public static final int SOFT_INPUT_MASK_STATE = 15;
        public static final int SOFT_INPUT_MODE_CHANGED = 512;
        public static final int SOFT_INPUT_STATE_ALWAYS_HIDDEN = 3;
        public static final int SOFT_INPUT_STATE_ALWAYS_VISIBLE = 5;
        public static final int SOFT_INPUT_STATE_HIDDEN = 2;
        public static final int SOFT_INPUT_STATE_UNCHANGED = 1;
        public static final int SOFT_INPUT_STATE_UNSPECIFIED = 0;
        public static final int SOFT_INPUT_STATE_VISIBLE = 4;
        public static final int TITLE_CHANGED = 64;
        public static final int TYPE_ACCESSIBILITY_OVERLAY = 2032;
        public static final int TYPE_APPLICATION = 2;
        public static final int TYPE_APPLICATION_ATTACHED_DIALOG = 1003;
        public static final int TYPE_APPLICATION_MEDIA = 1001;
        public static final int TYPE_APPLICATION_OVERLAY = 2038;
        public static final int TYPE_APPLICATION_PANEL = 1000;
        public static final int TYPE_APPLICATION_STARTING = 3;
        public static final int TYPE_APPLICATION_SUB_PANEL = 1002;
        public static final int TYPE_BASE_APPLICATION = 1;
        public static final int TYPE_CHANGED = 2;
        public static final int TYPE_DRAWN_APPLICATION = 4;
        public static final int TYPE_INPUT_METHOD = 2011;
        public static final int TYPE_INPUT_METHOD_DIALOG = 2012;
        public static final int TYPE_KEYGUARD_DIALOG = 2009;
        @Deprecated public static final int TYPE_PHONE = 2002;
        @Deprecated public static final int TYPE_PRIORITY_PHONE = 2007;
        public static final int TYPE_PRIVATE_PRESENTATION = 2030;
        public static final int TYPE_SEARCH_BAR = 2001;
        public static final int TYPE_STATUS_BAR = 2000;
        @Deprecated public static final int TYPE_SYSTEM_ALERT = 2003;
        public static final int TYPE_SYSTEM_DIALOG = 2008;
        @Deprecated public static final int TYPE_SYSTEM_ERROR = 2010;
        @Deprecated public static final int TYPE_SYSTEM_OVERLAY = 2006;
        @Deprecated public static final int TYPE_TOAST = 2005;
        public static final int TYPE_WALLPAPER = 2013;
        public float alpha;
        public float buttonBrightness;
        public float dimAmount;
        public int flags;
        public int format;
        public int gravity;
        public float horizontalMargin;
        public float horizontalWeight;
        public int layoutInDisplayCutoutMode;
        @Deprecated public int memoryType;
        public String packageName;
        public boolean preferMinimalPostProcessing;
        public int preferredDisplayModeId;
        public float preferredRefreshRate;
        public int rotationAnimation;
        public float screenBrightness;
        public int screenOrientation;
        public int softInputMode;
        @Deprecated public int systemUiVisibility;
        public android.os.IBinder token;
        public int type;
        public float verticalMargin;
        /** AOSP's hidden surfaceInsets: positive insets between the surface and the content. */
        @droiduin.Internal
        public final android.graphics.Rect surfaceInsets = new android.graphics.Rect();
        /** AOSP's hidden hasManualSurfaceInsets: the window set {@link #surfaceInsets}. */
        @droiduin.Internal
        public boolean hasManualSurfaceInsets;
        /** AOSP's hidden preservePreviousSurfaceInsets: updates keep the current insets. */
        @droiduin.Internal
        public boolean preservePreviousSurfaceInsets = true;
        public float verticalWeight;
        public int windowAnimations;
        public int x;
        public int y;
        // Default values of AOSP's field initializers.
        {
            alpha = 1.0f;
            dimAmount = 1.0f;
            screenBrightness = BRIGHTNESS_OVERRIDE_NONE;
            buttonBrightness = BRIGHTNESS_OVERRIDE_NONE;
            screenOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        }
        private CharSequence mTitle = null;
        // WindowInsets.Type.systemBars() and WindowInsets.Side.all().
        private int mFitInsetsTypes = 0x7;
        private int mFitInsetsSides = 0xf;
        private boolean mFitInsetsIgnoringVisibility;
        private int mBlurBehindRadius;
        private int mColorMode;
        private float mDesiredHdrHeadroom;
        // Requests of no effect here (no wallpaper, no HDR conversion, no refresh-rate
        // policy, the compositor animates moves), stored as AOSP stores them.
        private boolean mFrameRateBoostOnTouch = true;
        private boolean mFrameRatePowerSavingsBalanced = true;
        private boolean mHdrConversionEnabled = true;
        private boolean mWallpaperTouchEventsEnabled = true;
        private boolean mCanPlayMoveAnimation = true;

        @Override
        public String toString() {
            return "WM.LayoutParams{(" + x + "," + y + ")(" + width + "x" + height + ") gr=0x"
                    + Integer.toHexString(gravity) + " ty=" + type + " fl=0x"
                    + Integer.toHexString(flags) + " title=" + mTitle + "}";
        }
        public LayoutParams() {
            super(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            type = TYPE_APPLICATION;
            format = android.graphics.PixelFormat.OPAQUE;
        }
        public LayoutParams(int p0) {
            super(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            type = p0;
            format = android.graphics.PixelFormat.OPAQUE;
        }
        public LayoutParams(int p0, int p1) {
            super(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            type = p0;
            flags = p1;
            format = android.graphics.PixelFormat.OPAQUE;
        }
        public LayoutParams(int p0, int p1, int p2) {
            super(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            type = p0;
            flags = p1;
            format = p2;
        }
        public LayoutParams(int p0, int p1, int p2, int p3, int p4) {
            super(p0, p1);
            type = p2;
            flags = p3;
            format = p4;
        }
        public LayoutParams(int p0, int p1, int p2, int p3, int p4, int p5, int p6) {
            super(p0, p1);
            x = p2;
            y = p3;
            type = p4;
            flags = p5;
            format = p6;
        }
        public LayoutParams(android.os.Parcel p0) {
            super(droiduin.NotImplemented.<android.view.ViewGroup.LayoutParams>fail("android.view.WindowManager.LayoutParams#<init>(android.os.Parcel)"));
            throw new droiduin.NotImplemented("android.view.WindowManager.LayoutParams#<init>(android.os.Parcel)");
        }
        public boolean areWallpaperTouchEventsEnabled() {
            return mWallpaperTouchEventsEnabled;
        }
        public boolean canPlayMoveAnimation() {
            return mCanPlayMoveAnimation;
        }
        public final int copyFrom(android.view.WindowManager.LayoutParams p0) {
            int changes = 0;
            if (width != p0.width || height != p0.height || x != p0.x || y != p0.y
                    || gravity != p0.gravity || horizontalMargin != p0.horizontalMargin
                    || verticalMargin != p0.verticalMargin
                    || horizontalWeight != p0.horizontalWeight
                    || verticalWeight != p0.verticalWeight) {
                changes |= LAYOUT_CHANGED;
            }
            if (type != p0.type) {
                changes |= TYPE_CHANGED;
            }
            if (flags != p0.flags) {
                changes |= FLAGS_CHANGED;
            }
            if (format != p0.format) {
                changes |= FORMAT_CHANGED;
            }
            if (windowAnimations != p0.windowAnimations) {
                changes |= ANIMATION_CHANGED;
            }
            if (dimAmount != p0.dimAmount) {
                changes |= DIM_AMOUNT_CHANGED;
            }
            if (alpha != p0.alpha) {
                changes |= ALPHA_CHANGED;
            }
            if (softInputMode != p0.softInputMode) {
                changes |= SOFT_INPUT_MODE_CHANGED;
            }
            if (!java.util.Objects.equals(mTitle, p0.mTitle)) {
                changes |= TITLE_CHANGED;
            }
            width = p0.width;
            height = p0.height;
            x = p0.x;
            y = p0.y;
            gravity = p0.gravity;
            horizontalMargin = p0.horizontalMargin;
            verticalMargin = p0.verticalMargin;
            horizontalWeight = p0.horizontalWeight;
            verticalWeight = p0.verticalWeight;
            type = p0.type;
            flags = p0.flags;
            format = p0.format;
            windowAnimations = p0.windowAnimations;
            dimAmount = p0.dimAmount;
            alpha = p0.alpha;
            softInputMode = p0.softInputMode;
            if (p0.token != null) {
                token = p0.token;
            }
            if (p0.packageName != null) {
                packageName = p0.packageName;
            }
            mTitle = p0.mTitle;
            screenBrightness = p0.screenBrightness;
            buttonBrightness = p0.buttonBrightness;
            screenOrientation = p0.screenOrientation;
            systemUiVisibility = p0.systemUiVisibility;
            layoutInDisplayCutoutMode = p0.layoutInDisplayCutoutMode;
            preferredRefreshRate = p0.preferredRefreshRate;
            preferredDisplayModeId = p0.preferredDisplayModeId;
            rotationAnimation = p0.rotationAnimation;
            mFitInsetsTypes = p0.mFitInsetsTypes;
            mFitInsetsSides = p0.mFitInsetsSides;
            mFitInsetsIgnoringVisibility = p0.mFitInsetsIgnoringVisibility;
            mBlurBehindRadius = p0.mBlurBehindRadius;
            mColorMode = p0.mColorMode;
            mDesiredHdrHeadroom = p0.mDesiredHdrHeadroom;
            preferMinimalPostProcessing = p0.preferMinimalPostProcessing;
            mFrameRateBoostOnTouch = p0.mFrameRateBoostOnTouch;
            mFrameRatePowerSavingsBalanced = p0.mFrameRatePowerSavingsBalanced;
            mHdrConversionEnabled = p0.mHdrConversionEnabled;
            mWallpaperTouchEventsEnabled = p0.mWallpaperTouchEventsEnabled;
            mCanPlayMoveAnimation = p0.mCanPlayMoveAnimation;
            surfaceInsets.set(p0.surfaceInsets);
            hasManualSurfaceInsets = p0.hasManualSurfaceInsets;
            preservePreviousSurfaceInsets = p0.preservePreviousSurfaceInsets;
            return changes;
        }

        /**
         * AOSP's hidden setSurfaceInsets: insets of twice {@code view}'s Z on every side, room
         * for its elevation shadow. Insets never shrink while non-zero (AOSP b/28318973).
         */
        @droiduin.Internal
        public final void setSurfaceInsets(View view, boolean manual, boolean preservePrevious) {
            final int surfaceInset = (int) Math.ceil(view.getZ() * 2);
            if (surfaceInset == 0) {
                surfaceInsets.set(0, 0, 0, 0);
            } else {
                surfaceInsets.set(
                        Math.max(surfaceInset, surfaceInsets.left),
                        Math.max(surfaceInset, surfaceInsets.top),
                        Math.max(surfaceInset, surfaceInsets.right),
                        Math.max(surfaceInset, surfaceInsets.bottom));
            }
            hasManualSurfaceInsets = manual;
            preservePreviousSurfaceInsets = preservePrevious;
        }
        public String debug(String p0) {
            return p0 + "Contents of " + this + ":";
        }
        public int describeContents() {
            return 0;
        }
        public int getBlurBehindRadius() {
            return mBlurBehindRadius;
        }
        public int getColorMode() {
            return mColorMode;
        }
        public float getDesiredHdrHeadroom() {
            return mDesiredHdrHeadroom;
        }
        public int getFitInsetsSides() {
            return mFitInsetsSides;
        }
        public int getFitInsetsTypes() {
            return mFitInsetsTypes;
        }
        public boolean getFrameRateBoostOnTouchEnabled() {
            return mFrameRateBoostOnTouch;
        }
        public final CharSequence getTitle() {
            return mTitle != null ? mTitle : "";
        }
        public boolean isFitInsetsIgnoringVisibility() {
            return mFitInsetsIgnoringVisibility;
        }
        public boolean isFrameRatePowerSavingsBalanced() {
            return mFrameRatePowerSavingsBalanced;
        }
        public boolean isHdrConversionEnabled() {
            return mHdrConversionEnabled;
        }
        public static boolean mayUseInputMethod(int p0) {
            return (p0 & (FLAG_NOT_FOCUSABLE | FLAG_ALT_FOCUSABLE_IM)) == 0
                    || (p0 & (FLAG_NOT_FOCUSABLE | FLAG_ALT_FOCUSABLE_IM))
                            == (FLAG_NOT_FOCUSABLE | FLAG_ALT_FOCUSABLE_IM);
        }
        public void setBlurBehindRadius(int p0) {
            mBlurBehindRadius = p0;
        }
        public void setCanPlayMoveAnimation(boolean p0) {
            mCanPlayMoveAnimation = p0;
        }
        public void setColorMode(int p0) {
            mColorMode = p0;
        }
        public void setDesiredHdrHeadroom(float p0) {
            if (!Float.isFinite(p0)) {
                throw new IllegalArgumentException("desiredHeadroom must be finite: " + p0);
            }
            if (p0 != 0 && (p0 < 1.0f || p0 > 10000.0f)) {
                throw new IllegalArgumentException(
                        "desiredHeadroom must be 0.0 or in the range [1.0, 10000.0f], received: "
                                + p0);
            }
            mDesiredHdrHeadroom = p0;
        }
        public void setFitInsetsIgnoringVisibility(boolean p0) {
            mFitInsetsIgnoringVisibility = p0;
        }
        public void setFitInsetsSides(int p0) {
            mFitInsetsSides = p0;
        }
        public void setFitInsetsTypes(int p0) {
            mFitInsetsTypes = p0;
        }
        public void setFrameRateBoostOnTouchEnabled(boolean p0) {
            mFrameRateBoostOnTouch = p0;
        }
        public void setFrameRatePowerSavingsBalanced(boolean p0) {
            mFrameRatePowerSavingsBalanced = p0;
        }
        public void setHdrConversionEnabled(boolean p0) {
            mHdrConversionEnabled = p0;
        }
        public final void setTitle(CharSequence p0) {
            mTitle = p0 == null ? "" : p0;
        }
        public void setWallpaperTouchEventsEnabled(boolean p0) {
            mWallpaperTouchEventsEnabled = p0;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.WindowManager.LayoutParams#writeToParcel(android.os.Parcel,int)");
        }
    }
}
