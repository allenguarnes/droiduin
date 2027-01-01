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

// Derived from AOSP frameworks/base/core/java/android/view/View.java @ android-15.0.0_r36

package android.view;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.animation.Animation;
import android.view.animation.Transformation;

import droiduin.view.AttachInfo;

/**
 * The basic building block of the UI. A lean port of AOSP's View: measure, layout and draw
 * passes, padding, visibility and state flags, click, long click and touch handling, hover
 * and generic motion dispatch, focus basics, {@code View.post}, and the window's
 * {@link ViewTreeObserver}. Layout direction is always LTR. Backgrounds are plain colors
 * (drawn without a Drawable) or Drawables that follow the drawable state and pad the view; a
 * foreground Drawable fills the view.
 * Transforms are translation, rotations about Z, X and Y, scale, alpha and a view animation
 * ({@link #startAnimation}). Drawing follows AOSP's hardware path: each view records into its
 * own render node ({@link #updateDisplayListIfDirty}), again only when invalidated; its parent's
 * recording draws the node by reference, and property changes (transform, alpha, clips,
 * elevation, layer) reach the node without recording anything again
 * ({@link #invalidateViewProperty}). Groups draw their children in reorder sections, where
 * replay sorts nodes by Z and casts their shadows; backgrounds draw through their own node,
 * onto which a borderless ripple projects. Drawing into a bitmap's canvas is AOSP's software
 * path (no shadows, no outline clips). Fading edges and fading scroll bars are drawn as AOSP.
 * Members without a body here throw {@link droiduin.NotImplemented}.
 */
public class View implements android.view.accessibility.AccessibilityEventSource, android.graphics.drawable.Drawable.Callback, android.view.KeyEvent.Callback {
    public static final int ACCESSIBILITY_DATA_SENSITIVE_AUTO = 0;
    public static final int ACCESSIBILITY_DATA_SENSITIVE_NO = 2;
    public static final int ACCESSIBILITY_DATA_SENSITIVE_YES = 1;
    public static final int ACCESSIBILITY_LIVE_REGION_ASSERTIVE = 2;
    public static final int ACCESSIBILITY_LIVE_REGION_NONE = 0;
    public static final int ACCESSIBILITY_LIVE_REGION_POLITE = 1;
    public static final android.util.Property<android.view.View, java.lang.Float> ALPHA =
            new android.util.FloatProperty<View>("alpha") {
                @Override
                public void setValue(View v, float value) {
                    v.setAlpha(value);
                }

                @Override
                public Float get(View v) {
                    return v.getAlpha();
                }
            };
    public static final int AUTOFILL_FLAG_INCLUDE_NOT_IMPORTANT_VIEWS = 1;
    public static final String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DATE = "creditCardExpirationDate";
    public static final String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DAY = "creditCardExpirationDay";
    public static final String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_MONTH = "creditCardExpirationMonth";
    public static final String AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_YEAR = "creditCardExpirationYear";
    public static final String AUTOFILL_HINT_CREDIT_CARD_NUMBER = "creditCardNumber";
    public static final String AUTOFILL_HINT_CREDIT_CARD_SECURITY_CODE = "creditCardSecurityCode";
    public static final String AUTOFILL_HINT_EMAIL_ADDRESS = "emailAddress";
    public static final String AUTOFILL_HINT_NAME = "name";
    public static final String AUTOFILL_HINT_PASSWORD = "password";
    public static final String AUTOFILL_HINT_PHONE = "phone";
    public static final String AUTOFILL_HINT_POSTAL_ADDRESS = "postalAddress";
    public static final String AUTOFILL_HINT_POSTAL_CODE = "postalCode";
    public static final String AUTOFILL_HINT_USERNAME = "username";
    public static final int AUTOFILL_TYPE_DATE = 4;
    public static final int AUTOFILL_TYPE_LIST = 3;
    public static final int AUTOFILL_TYPE_NONE = 0;
    public static final int AUTOFILL_TYPE_TEXT = 1;
    public static final int AUTOFILL_TYPE_TOGGLE = 2;
    public static final int CONTENT_SENSITIVITY_AUTO = 0;
    public static final int CONTENT_SENSITIVITY_NOT_SENSITIVE = 2;
    public static final int CONTENT_SENSITIVITY_SENSITIVE = 1;
    public static final int DRAG_FLAG_ACCESSIBILITY_ACTION = 1024;
    public static final int DRAG_FLAG_GLOBAL = 256;
    public static final int DRAG_FLAG_GLOBAL_PERSISTABLE_URI_PERMISSION = 64;
    public static final int DRAG_FLAG_GLOBAL_PREFIX_URI_PERMISSION = 128;
    public static final int DRAG_FLAG_GLOBAL_SAME_APPLICATION = 4096;
    public static final int DRAG_FLAG_GLOBAL_URI_READ = 1;
    public static final int DRAG_FLAG_GLOBAL_URI_WRITE = 2;
    public static final int DRAG_FLAG_HIDE_CALLING_TASK_ON_DRAG_START = 16384;
    public static final int DRAG_FLAG_OPAQUE = 512;
    public static final int DRAG_FLAG_START_INTENT_SENDER_ON_UNHANDLED_DRAG = 8192;
    @Deprecated public static final int DRAWING_CACHE_QUALITY_AUTO = 0;
    @Deprecated public static final int DRAWING_CACHE_QUALITY_HIGH = 1048576;
    @Deprecated public static final int DRAWING_CACHE_QUALITY_LOW = 524288;
    public static final int FIND_VIEWS_WITH_CONTENT_DESCRIPTION = 2;
    public static final int FIND_VIEWS_WITH_TEXT = 1;
    public static final int FOCUSABLE = 1;
    public static final int FOCUSABLES_ALL = 0;
    public static final int FOCUSABLES_TOUCH_MODE = 1;
    public static final int FOCUSABLE_AUTO = 16;
    public static final int FOCUS_BACKWARD = 1;
    public static final int FOCUS_DOWN = 130;
    public static final int FOCUS_FORWARD = 2;
    public static final int FOCUS_LEFT = 17;
    public static final int FOCUS_RIGHT = 66;
    public static final int FOCUS_UP = 33;
    public static final int GONE = 8;
    public static final int HAPTIC_FEEDBACK_ENABLED = 268435456;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_AUTO = 0;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_NO = 2;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS = 4;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_YES = 1;
    public static final int IMPORTANT_FOR_AUTOFILL_AUTO = 0;
    public static final int IMPORTANT_FOR_AUTOFILL_NO = 2;
    public static final int IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS = 8;
    public static final int IMPORTANT_FOR_AUTOFILL_YES = 1;
    public static final int IMPORTANT_FOR_AUTOFILL_YES_EXCLUDE_DESCENDANTS = 4;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_AUTO = 0;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_NO = 2;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS = 8;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_YES = 1;
    public static final int IMPORTANT_FOR_CONTENT_CAPTURE_YES_EXCLUDE_DESCENDANTS = 4;
    public static final int INVISIBLE = 4;
    public static final int KEEP_SCREEN_ON = 67108864;
    public static final int LAYER_TYPE_HARDWARE = 2;
    public static final int LAYER_TYPE_NONE = 0;
    public static final int LAYER_TYPE_SOFTWARE = 1;
    public static final int LAYOUT_DIRECTION_INHERIT = 2;
    public static final int LAYOUT_DIRECTION_LOCALE = 3;
    public static final int LAYOUT_DIRECTION_LTR = 0;
    public static final int LAYOUT_DIRECTION_RTL = 1;
    public static final int MEASURED_HEIGHT_STATE_SHIFT = 16;
    public static final int MEASURED_SIZE_MASK = 16777215;
    public static final int MEASURED_STATE_MASK = -16777216;
    public static final int MEASURED_STATE_TOO_SMALL = 16777216;
    public static final int NOT_FOCUSABLE = 0;
    public static final int NO_ID = -1;
    public static final int OVER_SCROLL_ALWAYS = 0;
    public static final int OVER_SCROLL_IF_CONTENT_SCROLLS = 1;
    public static final int OVER_SCROLL_NEVER = 2;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_DEFAULT = (0.0f/0.0f);
    public static final float REQUESTED_FRAME_RATE_CATEGORY_HIGH = -4.0f;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_LOW = -2.0f;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_NORMAL = -3.0f;
    public static final float REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE = -1.0f;
    public static final android.util.Property<android.view.View, java.lang.Float> ROTATION =
            new android.util.FloatProperty<View>("rotation") {
                @Override
                public void setValue(View v, float value) {
                    v.setRotation(value);
                }

                @Override
                public Float get(View v) {
                    return v.getRotation();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> ROTATION_X =
            new android.util.FloatProperty<View>("rotationX") {
                @Override
                public void setValue(View v, float value) {
                    v.setRotationX(value);
                }

                @Override
                public Float get(View v) {
                    return v.getRotationX();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> ROTATION_Y =
            new android.util.FloatProperty<View>("rotationY") {
                @Override
                public void setValue(View v, float value) {
                    v.setRotationY(value);
                }

                @Override
                public Float get(View v) {
                    return v.getRotationY();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> SCALE_X =
            new android.util.FloatProperty<View>("scaleX") {
                @Override
                public void setValue(View v, float value) {
                    v.setScaleX(value);
                }

                @Override
                public Float get(View v) {
                    return v.getScaleX();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> SCALE_Y =
            new android.util.FloatProperty<View>("scaleY") {
                @Override
                public void setValue(View v, float value) {
                    v.setScaleY(value);
                }

                @Override
                public Float get(View v) {
                    return v.getScaleY();
                }
            };
    public static final int SCREEN_STATE_OFF = 0;
    public static final int SCREEN_STATE_ON = 1;
    public static final int SCROLLBARS_INSIDE_INSET = 16777216;
    public static final int SCROLLBARS_INSIDE_OVERLAY = 0;
    public static final int SCROLLBARS_OUTSIDE_INSET = 50331648;
    public static final int SCROLLBARS_OUTSIDE_OVERLAY = 33554432;
    public static final int SCROLLBAR_POSITION_DEFAULT = 0;
    public static final int SCROLLBAR_POSITION_LEFT = 1;
    public static final int SCROLLBAR_POSITION_RIGHT = 2;
    public static final int SCROLL_AXIS_HORIZONTAL = 1;
    public static final int SCROLL_AXIS_NONE = 0;
    public static final int SCROLL_AXIS_VERTICAL = 2;
    public static final int SCROLL_CAPTURE_HINT_AUTO = 0;
    public static final int SCROLL_CAPTURE_HINT_EXCLUDE = 1;
    public static final int SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS = 4;
    public static final int SCROLL_CAPTURE_HINT_INCLUDE = 2;
    public static final int SCROLL_INDICATOR_BOTTOM = 2;
    public static final int SCROLL_INDICATOR_END = 32;
    public static final int SCROLL_INDICATOR_LEFT = 4;
    public static final int SCROLL_INDICATOR_RIGHT = 8;
    public static final int SCROLL_INDICATOR_START = 16;
    public static final int SCROLL_INDICATOR_TOP = 1;
    public static final int SOUND_EFFECTS_ENABLED = 134217728;
    @Deprecated public static final int STATUS_BAR_HIDDEN = 1;
    @Deprecated public static final int STATUS_BAR_VISIBLE = 0;
    @Deprecated public static final int SYSTEM_UI_FLAG_FULLSCREEN = 4;
    @Deprecated public static final int SYSTEM_UI_FLAG_HIDE_NAVIGATION = 2;
    @Deprecated public static final int SYSTEM_UI_FLAG_IMMERSIVE = 2048;
    @Deprecated public static final int SYSTEM_UI_FLAG_IMMERSIVE_STICKY = 4096;
    @Deprecated public static final int SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN = 1024;
    @Deprecated public static final int SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION = 512;
    @Deprecated public static final int SYSTEM_UI_FLAG_LAYOUT_STABLE = 256;
    @Deprecated public static final int SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR = 16;
    @Deprecated public static final int SYSTEM_UI_FLAG_LIGHT_STATUS_BAR = 8192;
    @Deprecated public static final int SYSTEM_UI_FLAG_LOW_PROFILE = 1;
    @Deprecated public static final int SYSTEM_UI_FLAG_VISIBLE = 0;
    @Deprecated public static final int SYSTEM_UI_LAYOUT_FLAGS = 1536;
    public static final int TEXT_ALIGNMENT_CENTER = 4;
    public static final int TEXT_ALIGNMENT_GRAVITY = 1;
    public static final int TEXT_ALIGNMENT_INHERIT = 0;
    public static final int TEXT_ALIGNMENT_TEXT_END = 3;
    public static final int TEXT_ALIGNMENT_TEXT_START = 2;
    public static final int TEXT_ALIGNMENT_VIEW_END = 6;
    public static final int TEXT_ALIGNMENT_VIEW_START = 5;
    public static final int TEXT_DIRECTION_ANY_RTL = 2;
    public static final int TEXT_DIRECTION_FIRST_STRONG = 1;
    public static final int TEXT_DIRECTION_FIRST_STRONG_LTR = 6;
    public static final int TEXT_DIRECTION_FIRST_STRONG_RTL = 7;
    public static final int TEXT_DIRECTION_INHERIT = 0;
    public static final int TEXT_DIRECTION_LOCALE = 5;
    public static final int TEXT_DIRECTION_LTR = 3;
    public static final int TEXT_DIRECTION_RTL = 4;
    public static final android.util.Property<android.view.View, java.lang.Float> TRANSLATION_X =
            new android.util.FloatProperty<View>("translationX") {
                @Override
                public void setValue(View v, float value) {
                    v.setTranslationX(value);
                }

                @Override
                public Float get(View v) {
                    return v.getTranslationX();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> TRANSLATION_Y =
            new android.util.FloatProperty<View>("translationY") {
                @Override
                public void setValue(View v, float value) {
                    v.setTranslationY(value);
                }

                @Override
                public Float get(View v) {
                    return v.getTranslationY();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> TRANSLATION_Z =
            new android.util.FloatProperty<View>("translationZ") {
                @Override
                public void setValue(View v, float value) {
                    v.setTranslationZ(value);
                }

                @Override
                public Float get(View v) {
                    return v.getTranslationZ();
                }
            };
    public static final int VISIBLE = 0;
    public static final android.util.Property<android.view.View, java.lang.Float> X =
            new android.util.FloatProperty<View>("x") {
                @Override
                public void setValue(View v, float value) {
                    v.setX(value);
                }

                @Override
                public Float get(View v) {
                    return v.getX();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> Y =
            new android.util.FloatProperty<View>("y") {
                @Override
                public void setValue(View v, float value) {
                    v.setY(value);
                }

                @Override
                public Float get(View v) {
                    return v.getY();
                }
            };
    public static final android.util.Property<android.view.View, java.lang.Float> Z =
            new android.util.FloatProperty<View>("z") {
                @Override
                public void setValue(View v, float value) {
                    v.setZ(value);
                }

                @Override
                public Float get(View v) {
                    return v.getZ();
                }
            };
    protected static final int[] EMPTY_STATE_SET = {};
    protected static final int[] ENABLED_FOCUSED_SELECTED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_selected};
    protected static final int[] ENABLED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] ENABLED_FOCUSED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_focused};
    protected static final int[] ENABLED_FOCUSED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_window_focused};
    protected static final int[] ENABLED_SELECTED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_selected};
    protected static final int[] ENABLED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] ENABLED_STATE_SET = {android.R.attr.state_enabled};
    protected static final int[] ENABLED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_enabled, android.R.attr.state_window_focused};
    protected static final int[] FOCUSED_SELECTED_STATE_SET = {android.R.attr.state_focused, android.R.attr.state_selected};
    protected static final int[] FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_focused, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] FOCUSED_STATE_SET = {android.R.attr.state_focused};
    protected static final int[] FOCUSED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_focused, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_ENABLED_FOCUSED_SELECTED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_selected};
    protected static final int[] PRESSED_ENABLED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_ENABLED_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_focused};
    protected static final int[] PRESSED_ENABLED_FOCUSED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_focused, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_ENABLED_SELECTED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_selected};
    protected static final int[] PRESSED_ENABLED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_ENABLED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled};
    protected static final int[] PRESSED_ENABLED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_enabled, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_FOCUSED_SELECTED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_focused, android.R.attr.state_selected};
    protected static final int[] PRESSED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_focused, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_focused};
    protected static final int[] PRESSED_FOCUSED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_focused, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_SELECTED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_selected};
    protected static final int[] PRESSED_SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] PRESSED_STATE_SET = {android.R.attr.state_pressed};
    protected static final int[] PRESSED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_pressed, android.R.attr.state_window_focused};
    protected static final int[] SELECTED_STATE_SET = {android.R.attr.state_selected};
    protected static final int[] SELECTED_WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_selected, android.R.attr.state_window_focused};
    protected static final int[] WINDOW_FOCUSED_STATE_SET = {android.R.attr.state_window_focused};
    protected static final String VIEW_LOG_TAG = "View";
    /** AOSP's hidden findViewsWithText flag: views with an accessibility node provider. */
    private static final int FIND_VIEWS_WITH_ACCESSIBILITY_NODE_PROVIDERS = 0x00000004;

    // ---- mViewFlags (AOSP values where AOSP has them) ----
    static final int F_VISIBILITY_MASK = 0x0000000C;
    private static final int F_FOCUSABLE = 0x00000001;
    private static final int F_FOCUSABLE_AUTO = 0x00000010;
    private static final int F_FOCUSABLE_MASK = 0x00000011;
    private static final int F_ENABLED_MASK = 0x00000020;
    private static final int F_DISABLED = 0x00000020;
    static final int F_WILL_NOT_DRAW = 0x00000080;
    private static final int F_CLICKABLE = 0x00004000;
    private static final int F_LONG_CLICKABLE = 0x00200000;
    private static final int F_CONTEXT_CLICKABLE = 0x00800000;
    private static final int F_FOCUSABLE_IN_TOUCH_MODE = 0x00040000;
    private static final int F_DUPLICATE_PARENT_STATE = 0x00400000;

    // ---- mPrivateFlags ----
    static final int PFLAG_FOCUSED = 0x00000002;
    private static final int PFLAG_SELECTED = 0x00000004;
    static final int PFLAG_IS_ROOT_NAMESPACE = 0x00000008;
    static final int PFLAG_HAS_BOUNDS = 0x00000010;
    static final int PFLAG_DRAWN = 0x00000020;
    private static final int PFLAG_MEASURED_DIMENSION_SET = 0x00000800;
    private static final int PFLAG_FORCE_LAYOUT = 0x00001000;
    private static final int PFLAG_LAYOUT_REQUIRED = 0x00002000;
    private static final int PFLAG_PRESSED = 0x00004000;
    private static final int PFLAG_SAVE_STATE_CALLED = 0x00020000;
    private static final int PFLAG_DRAWABLE_STATE_DIRTY = 0x00000400;
    private static final int PFLAG_PREPRESSED = 0x02000000;
    private static final int PFLAG_HOVERED = 0x10000000;
    static final int PFLAG_CANCEL_NEXT_UP_EVENT = 0x04000000;
    private static final int PFLAG_ACTIVATED = 0x40000000;
    static final int PFLAG_INVALIDATED = 0x80000000;
    static final int PFLAG_ANIMATION_STARTED = 0x00010000;
    /** A child is running a view animation (AOSP): the group is drawn even off the clip. */
    static final int PFLAG_DRAW_ANIMATION = 0x00000040;
    /** The render node's recording is up to date (AOSP). */
    static final int PFLAG_DRAWING_CACHE_VALID = 0x00008000;
    /** The view subclass applies its alpha itself ({@link #onSetAlpha}). */
    private static final int PFLAG_ALPHA_SET = 0x00040000;
    static final int PFLAG_DIRTY = 0x00200000;
    static final int PFLAG_DIRTY_MASK = 0x00200000;

    private static final int UNDEFINED_PADDING = Integer.MIN_VALUE;

    private int mContentSensitivity = CONTENT_SENSITIVITY_AUTO;
    private static final int[] VISIBILITY_FLAGS = {VISIBLE, INVISIBLE, GONE};

    /** The View attributes read by the constructor; indices below. */
    private static final int[] VIEW_ATTRS = {
        android.R.attr.id,
        android.R.attr.tag,
        android.R.attr.background,
        android.R.attr.padding,
        android.R.attr.paddingHorizontal,
        android.R.attr.paddingVertical,
        android.R.attr.paddingLeft,
        android.R.attr.paddingTop,
        android.R.attr.paddingRight,
        android.R.attr.paddingBottom,
        android.R.attr.paddingStart,
        android.R.attr.paddingEnd,
        android.R.attr.visibility,
        android.R.attr.enabled,
        android.R.attr.clickable,
        android.R.attr.longClickable,
        android.R.attr.focusable,
        android.R.attr.focusableInTouchMode,
        android.R.attr.minWidth,
        android.R.attr.minHeight,
        android.R.attr.alpha,
        android.R.attr.translationX,
        android.R.attr.translationY,
        android.R.attr.scrollX,
        android.R.attr.scrollY,
        android.R.attr.onClick,
        android.R.attr.contentDescription,
        android.R.attr.duplicateParentState,
        android.R.attr.foreground,
        android.R.attr.backgroundTint,
        android.R.attr.textAlignment,
        android.R.attr.nextFocusLeft,
        android.R.attr.nextFocusRight,
        android.R.attr.nextFocusUp,
        android.R.attr.nextFocusDown,
        android.R.attr.nextFocusForward,
        android.R.attr.elevation,
        android.R.attr.translationZ,
        android.R.attr.outlineProvider,
        android.R.attr.outlineAmbientShadowColor,
        android.R.attr.outlineSpotShadowColor,
        android.R.attr.foregroundGravity,
        android.R.attr.foregroundTint,
        android.R.attr.foregroundTintMode,
        android.R.attr.layerType,
        android.R.attr.rotation,
        android.R.attr.rotationX,
        android.R.attr.rotationY,
        android.R.attr.scaleX,
        android.R.attr.scaleY,
        android.R.attr.transformPivotX,
        android.R.attr.transformPivotY,
        android.R.attr.clipToOutline,
        android.R.attr.backgroundTintMode,
        android.R.attr.fitsSystemWindows,
        android.R.attr.requiresFadingEdge,
        android.R.attr.scrollbars,
        android.R.attr.scrollbarStyle,
        android.R.attr.stateListAnimator,
        android.R.attr.overScrollMode,
        android.R.attr.scrollIndicators,
        android.R.attr.nestedScrollingEnabled,
        android.R.attr.layoutDirection,
        android.R.attr.textDirection,
    };
    /**
     * The scroll bar and fading edge attributes, read only when a view has scroll bars or
     * fading edges (AOSP {@code initializeScrollbarsInternal}, {@code
     * initializeFadingEdgeInternal}); indices below.
     */
    private static final int[] SCROLL_ATTRS = {
        android.R.attr.fadingEdgeLength,
        android.R.attr.fadeScrollbars,
        android.R.attr.scrollbarFadeDuration,
        android.R.attr.scrollbarDefaultDelayBeforeFade,
        android.R.attr.scrollbarSize,
        android.R.attr.scrollbarTrackHorizontal,
        android.R.attr.scrollbarThumbHorizontal,
        android.R.attr.scrollbarAlwaysDrawHorizontalTrack,
        android.R.attr.scrollbarTrackVertical,
        android.R.attr.scrollbarThumbVertical,
        android.R.attr.scrollbarAlwaysDrawVerticalTrack,
    };
    private static final int A_ID = 0;
    private static final int A_TAG = 1;
    private static final int A_BACKGROUND = 2;
    private static final int A_PADDING = 3;
    private static final int A_PADDING_HORIZONTAL = 4;
    private static final int A_PADDING_VERTICAL = 5;
    private static final int A_PADDING_LEFT = 6;
    private static final int A_PADDING_TOP = 7;
    private static final int A_PADDING_RIGHT = 8;
    private static final int A_PADDING_BOTTOM = 9;
    private static final int A_PADDING_START = 10;
    private static final int A_PADDING_END = 11;
    private static final int A_VISIBILITY = 12;
    private static final int A_ENABLED = 13;
    private static final int A_CLICKABLE = 14;
    private static final int A_LONG_CLICKABLE = 15;
    private static final int A_FOCUSABLE = 16;
    private static final int A_FOCUSABLE_IN_TOUCH_MODE = 17;
    private static final int A_MIN_WIDTH = 18;
    private static final int A_MIN_HEIGHT = 19;
    private static final int A_ALPHA = 20;
    private static final int A_TRANSLATION_X = 21;
    private static final int A_TRANSLATION_Y = 22;
    private static final int A_SCROLL_X = 23;
    private static final int A_SCROLL_Y = 24;
    private static final int A_ON_CLICK = 25;
    private static final int A_CONTENT_DESCRIPTION = 26;
    private static final int A_DUPLICATE_PARENT_STATE = 27;
    private static final int A_FOREGROUND = 28;
    private static final int A_BACKGROUND_TINT = 29;
    private static final int A_TEXT_ALIGNMENT = 30;
    private static final int A_NEXT_FOCUS_LEFT = 31;
    private static final int A_NEXT_FOCUS_RIGHT = 32;
    private static final int A_NEXT_FOCUS_UP = 33;
    private static final int A_NEXT_FOCUS_DOWN = 34;
    private static final int A_NEXT_FOCUS_FORWARD = 35;
    private static final int A_ELEVATION = 36;
    private static final int A_TRANSLATION_Z = 37;
    private static final int A_OUTLINE_PROVIDER = 38;
    private static final int A_OUTLINE_AMBIENT_SHADOW_COLOR = 39;
    private static final int A_OUTLINE_SPOT_SHADOW_COLOR = 40;
    private static final int A_FOREGROUND_GRAVITY = 41;
    private static final int A_FOREGROUND_TINT = 42;
    private static final int A_FOREGROUND_TINT_MODE = 43;
    private static final int A_LAYER_TYPE = 44;
    private static final int A_ROTATION = 45;
    private static final int A_ROTATION_X = 46;
    private static final int A_ROTATION_Y = 47;
    private static final int A_SCALE_X = 48;
    private static final int A_SCALE_Y = 49;
    private static final int A_TRANSFORM_PIVOT_X = 50;
    private static final int A_TRANSFORM_PIVOT_Y = 51;
    private static final int A_CLIP_TO_OUTLINE = 52;
    private static final int A_BACKGROUND_TINT_MODE = 53;
    private static final int A_FITS_SYSTEM_WINDOWS = 54;
    private static final int A_REQUIRES_FADING_EDGE = 55;
    private static final int A_SCROLLBARS = 56;
    private static final int A_SCROLLBAR_STYLE = 57;
    private static final int A_STATE_LIST_ANIMATOR = 58;
    private static final int A_OVER_SCROLL_MODE = 59;
    private static final int A_SCROLL_INDICATORS = 60;
    private static final int A_NESTED_SCROLLING_ENABLED = 61;
    private static final int A_LAYOUT_DIRECTION = 62;
    private static final int A_TEXT_DIRECTION = 63;
    /** {@code android:scrollbars} and {@code requiresFadingEdge} flag values (AOSP). */
    private static final int SCROLLBARS_HORIZONTAL = 0x00000100;
    private static final int SCROLLBARS_VERTICAL = 0x00000200;
    private static final int FADING_EDGE_HORIZONTAL = 0x00001000;
    private static final int FADING_EDGE_VERTICAL = 0x00002000;

    private static final java.util.concurrent.atomic.AtomicInteger sNextGeneratedId =
            new java.util.concurrent.atomic.AtomicInteger(1);
    /** Background color paint, created on first draw; views draw on the main thread only. */
    private static Paint sBackgroundPaint;
    /** Foreground placement scratch; views draw on the main thread only. */
    private static final Rect sForegroundSelf = new Rect(), sForegroundBounds = new Rect();

    static {
        droiduin.view.ViewAccess.install(new Access());
    }

    private final Context mContext;
    private final Resources mResources;
    int mID = NO_ID;
    private Object mTag;
    private int[] mKeyedTagKeys;
    private Object[] mKeyedTagValues;
    ViewGroup.LayoutParams mLayoutParams;
    ViewParent mParent;
    AttachInfo mAttachInfo;
    private float mElevation;
    private float mTranslationZ;
    /** Accessibility settings, made on first use ({@link #accessibility}). */
    ViewAccessibility mAccessibility;
    private OnApplyWindowInsetsListener mOnApplyWindowInsetsListener;
    private WindowInsetsAnimation.Callback mWindowInsetsAnimationCallback;
    private boolean mFitsSystemWindows;
    /**
     * AOSP {@code OPTIONAL_FITS_SYSTEM_WINDOWS} and
     * {@code PFLAG4_FRAMEWORK_OPTIONAL_FITS_SYSTEM_WINDOWS}: a decor view that fits system
     * windows only while the window does ({@link #computeSystemWindowInsets}).
     */
    private boolean mOptionalFitsSystemWindows;
    private boolean mFrameworkOptionalFitsSystemWindows;
    /** AOSP {@code PFLAG3_APPLYING_INSETS} and {@code PFLAG3_FITTING_SYSTEM_WINDOWS}. */
    private boolean mApplyingInsets;
    private boolean mFittingSystemWindows;
    private int mSystemUiVisibility;
    private OnSystemUiVisibilityChangeListener mOnSystemUiVisibilityChangeListener;
    private int mOverScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS;
    private int mTransientStateCount;
    private boolean mScrollContainer;
    private int mTextAlignment = TEXT_ALIGNMENT_INHERIT;
    /**
     * The raw (unresolved) layout and text directions, as set by XML or the setters. Only LTR
     * layout and first-strong text are applied, but AOSP's resolution queries
     * ({@link #canResolveLayoutDirection()}, {@link #canResolveTextDirection()}) read them.
     */
    private int mRawLayoutDirection = LAYOUT_DIRECTION_INHERIT;
    private int mRawTextDirection = TEXT_DIRECTION_INHERIT;
    private int mImportantForAutofill = IMPORTANT_FOR_AUTOFILL_AUTO;
    private boolean mNestedScrollingEnabled = false;
    /** The ancestor that accepted the nested scroll in progress (AOSP), or null. */
    private ViewParent mNestedScrollingParent;
    private int[] mTempNestedScrollConsumed;
    private boolean mKeyboardNavigationCluster = false;
    private boolean mFocusedByDefault = false;
    private boolean mDefaultFocusHighlight = true;
    private CharSequence mTooltipText = null;
    private PointerIcon mPointerIcon = null;
    private boolean mSaveEnabled = true;
    private boolean mSaveFromParentEnabled = true;
    private boolean mVerticalScrollBar = false;
    private boolean mHorizontalScrollBar = false;
    private int mScrollBarStyle = SCROLLBARS_INSIDE_OVERLAY;
    private android.animation.StateListAnimator mStateListAnimator = null;
    private boolean mClipToOutline = false;
    /** Made on first use (elevation or clip to outline); rebuilt when {@link #mOutlineDirty}. */
    private android.graphics.Outline mOutline;
    private boolean mOutlineDirty = true;
    private int mAmbientShadowColor = Color.BLACK;
    private int mSpotShadowColor = Color.BLACK;
    private String mTransitionName = null;
    private boolean mForceDarkAllowed = true;
    private int mNextFocusDownId = NO_ID;
    private int mNextFocusLeftId = NO_ID;
    private int mNextFocusRightId = NO_ID;
    private int mNextFocusUpId = NO_ID;
    private int mNextFocusForwardId = NO_ID;
    private int mNextClusterForwardId = NO_ID;
    private boolean mHapticFeedbackEnabled = true;
    private boolean mSoundEffectsEnabled = true;
    private boolean mDrawingCacheEnabled = false;
    private android.graphics.Bitmap mDrawingCache;
    private int mDrawingCacheBackgroundColor;
    private int mDrawingCacheQuality = DRAWING_CACHE_QUALITY_AUTO;
    private CharSequence mStateDescription = null;
    private boolean mKeepScreenOn = false;
    private boolean mRevealOnFocusHint = true;
    private boolean mWillNotCacheDrawing = false;
    private String[] mAutofillHints = null;
    // Autofill ids are handed out as AOSP does, unique in the process.
    private android.view.autofill.AutofillId mAutofillId;
    /** The last value autofill set is still in this view ({@link #setAutofilled}). */
    private boolean mAutofilled;
    private boolean mHideAutofillHighlight;
    /** Focused before it was laid out and shown: autofill hears of it after its layout. */
    private boolean mAutofillEnterOnLayout;
    private static android.graphics.drawable.Drawable sAutofilledHighlight;
    private int mAutofillViewId = NO_ID;
    /** Android 14+'s credential field ({@link #setIsCredential}) and its pending request. */
    private boolean mIsCredential;
    private android.credentials.GetCredentialRequest mPendingCredentialRequest;
    private android.os.OutcomeReceiver<android.credentials.GetCredentialResponse,
            android.credentials.GetCredentialException> mPendingCredentialCallback;
    private int mImportantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_AUTO;
    private int mScrollCaptureHint = SCROLL_CAPTURE_HINT_AUTO;
    private static int sLastAutofillId = Integer.MAX_VALUE / 2; // AOSP LAST_APP_AUTOFILL_ID
    private int mLayerType = LAYER_TYPE_NONE;
    /** {@link #setLayerType}'s paint; null draws the layer with a default paint. */
    private Paint mLayerPaint;
    /**
     * The view's drawing (AOSP): recorded again only when the view is invalidated; its
     * properties (transform, alpha, clips, outline, layer) apply when a parent's recording
     * draws it. A layer ({@link #setLayerType}) is this node composited through a layer, which
     * replay keeps rendered between frames.
     */
    final android.graphics.RenderNode mRenderNode = new android.graphics.RenderNode("view");
    /** The background's render node (a projection receiver), made on first draw. */
    private android.graphics.RenderNode mBackgroundRenderNode;
    /**
     * Whether {@link #updateDisplayListIfDirty} records again (AOSP; Compose reads it by
     * reflection): set from {@link #PFLAG_INVALIDATED} while the view is drawn.
     */
    boolean mRecreateDisplayList;
    /** The size changed since the outline was built (AOSP). */
    private boolean mBackgroundSizeChanged;
    /** AOSP {@code PFLAG3_IS_LAID_OUT}. */
    private boolean mLaidOut;
    /** {@link #onResolveDrawables} ran since attached (AOSP resolves drawables on measure). */
    private boolean mDrawablesResolved;
    /** The parent left this view out of its recording, outside its clip (AOSP). */
    private boolean mQuickRejected;
    /** A view animation set the node's matrix, or alpha (AOSP {@code PFLAG3_VIEW_IS_*}). */
    private boolean mAnimatingTransform;
    private boolean mAnimatingAlpha;
    /** Scroll bar and fading edge state, made when the view first has either. */
    ScrollabilityCache mScrollCache;
    /** {@link #setVerticalScrollbarPosition}. */
    private int mVerticalScrollbarPosition = SCROLLBAR_POSITION_DEFAULT;
    private int mScrollIndicators;
    private android.graphics.drawable.Drawable mScrollIndicatorDrawable;
    private static final int SCROLL_INDICATORS_MASK = 0x3f;
    private ViewOutlineProvider mOutlineProvider = ViewOutlineProvider.BACKGROUND;
    private String[] mReceiveContentMimeTypes;
    private android.view.OnReceiveContentListener mOnReceiveContentListener;
    private android.view.translation.ViewTranslationCallback mViewTranslationCallback;
    private android.graphics.Rect mClipBounds;
    /** Between {@link #dispatchStartTemporaryDetach} and its finish. */
    private boolean mTemporarilyDetached;
    private boolean mHorizontalFadingEdge;
    private boolean mVerticalFadingEdge;
    /** {@link #forceHasOverlappingRendering}; null until forced. */
    private Boolean mForcedOverlappingRendering;
    private android.graphics.RenderEffect mRenderEffect;
    /** In the render node's unit (inches, 8 by default): {@link #getCameraDistance} / dpi. */
    private float mCameraDistance = 8;
    private float mRequestedFrameRate = Float.NaN;
    private float mFrameContentVelocity;
    /** {@link #requestUnbufferedDispatch(int)}: input source classes to deliver unbatched. */
    private int mUnbufferedInputSource;
    private long mUniqueDrawingId;
    private static final java.util.concurrent.atomic.AtomicLong sNextDrawingId =
            new java.util.concurrent.atomic.AtomicLong();
    private float mPivotX;
    private float mPivotY;
    private boolean mPivotExplicit;
    private float mRotation;
    private float mRotationX;
    private float mRotationY;
    private float mScaleX = 1f;
    private float mScaleY = 1f;
    private android.graphics.Matrix mMatrix;
    private android.graphics.Matrix mInverseMatrix;
    /** The running or filled-after view animation ({@link #startAnimation}). */
    private Animation mCurrentAnimation;

    int mViewFlags;
    int mPrivateFlags;

    int mLeft;
    int mTop;
    int mRight;
    int mBottom;
    int mScrollX;
    int mScrollY;

    int mPaddingLeft;
    int mPaddingTop;
    int mPaddingRight;
    int mPaddingBottom;
    private int mUserPaddingStart = UNDEFINED_PADDING;
    private int mUserPaddingEnd = UNDEFINED_PADDING;

    private int mMeasuredWidth;
    private int mMeasuredHeight;
    private int mOldWidthMeasureSpec = Integer.MIN_VALUE;
    private int mOldHeightMeasureSpec = Integer.MIN_VALUE;
    private int mMinWidth;
    private int mMinHeight;

    private float mAlpha = 1f;
    /** {@link #onSetAlpha} took the last {@link #setAlpha}: the render node has none of it. */
    private boolean mAlphaBySubclass;
    private float mTransitionAlpha = 1f;
    private android.graphics.Matrix mAnimationMatrix;
    /** {@link #animate()}'s animator, created on first use. */
    private ViewPropertyAnimator mPropertyAnimator;
    private float mTranslationX;
    private float mTranslationY;
    private android.graphics.drawable.Drawable mBackground;
    /** Background color, used when there is no background Drawable; 0 draws nothing. */
    private int mBackgroundColor;
    private android.content.res.ColorStateList mBackgroundTint;
    private android.graphics.PorterDuff.Mode mBackgroundTintMode;
    private android.graphics.drawable.Drawable mForeground;
    private int mForegroundGravity = Gravity.FILL;
    /** AOSP's inverted name: true places the foreground over the padding too (the default). */
    private boolean mForegroundInsidePadding = true;
    private android.content.res.ColorStateList mForegroundTint;
    private android.graphics.BlendMode mForegroundTintBlendMode;
    /** A tint list, or mode, was set (even null): the foreground is mutated and given it. */
    private boolean mHasForegroundTintList, mHasForegroundTintMode;
    private CharSequence mContentDescription;
    private int[] mDrawableState;

    private ListenerInfo mListenerInfo;
    private RunQueue mRunQueue;
    private PerformClick mPerformClick;
    private UnsetPressedState mUnsetPressedState;
    private CheckForTap mPendingCheckForTap;
    private CheckForLongPress mPendingCheckForLongPress;
    private boolean mHasPerformedLongPress;
    /** The touch point of the long click in progress (AOSP {@code mLongClickX/Y}); NaN if none. */
    private float mLongClickX = Float.NaN;
    private float mLongClickY = Float.NaN;
    private boolean mIgnoreNextUpEvent;
    private int mWindowAttachCount;
    /** The observer handed out while detached; merged into the window's on attach. */
    private ViewTreeObserver mFloatingTreeObserver;
    private final int mTouchSlop;

    public View(android.content.Context context) {
        mContext = context;
        mResources = context != null ? context.getResources() : null;
        mViewFlags = F_FOCUSABLE_AUTO;
        mTouchSlop = context != null ? ViewConfiguration.get(context).getScaledTouchSlop() : 0;
    }

    public View(android.content.Context context, android.util.AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public View(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public View(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context);
        final TypedArray a = context.obtainStyledAttributes(attrs, VIEW_ATTRS, defStyleAttr,
                defStyleRes);
        int padding = -1;
        int paddingHorizontal = -1;
        int paddingVertical = -1;
        int leftPadding = -1;
        int topPadding = -1;
        int rightPadding = -1;
        int bottomPadding = -1;
        int startPadding = UNDEFINED_PADDING;
        int endPadding = UNDEFINED_PADDING;
        int scrollX = 0;
        int scrollY = 0;
        boolean foregroundAttrs = false;
        boolean initializeScrollbars = false;
        boolean initializeFadingEdge = false;
        final int n = a.getIndexCount();
        for (int i = 0; i < n; i++) {
            final int attr = a.getIndex(i);
            switch (attr) {
                case A_ID:
                    mID = a.getResourceId(attr, NO_ID);
                    break;
                case A_TAG:
                    mTag = a.getText(attr);
                    break;
                case A_BACKGROUND:
                    readBackground(a, attr);
                    break;
                case A_PADDING:
                    padding = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_HORIZONTAL:
                    paddingHorizontal = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_VERTICAL:
                    paddingVertical = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_LEFT:
                    leftPadding = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_TOP:
                    topPadding = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_RIGHT:
                    rightPadding = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_BOTTOM:
                    bottomPadding = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_PADDING_START:
                    startPadding = a.getDimensionPixelSize(attr, UNDEFINED_PADDING);
                    break;
                case A_PADDING_END:
                    endPadding = a.getDimensionPixelSize(attr, UNDEFINED_PADDING);
                    break;
                case A_VISIBILITY:
                    mViewFlags = (mViewFlags & ~F_VISIBILITY_MASK)
                            | VISIBILITY_FLAGS[a.getInt(attr, 0)];
                    break;
                case A_ENABLED:
                    if (!a.getBoolean(attr, true)) {
                        mViewFlags |= F_DISABLED;
                    }
                    break;
                case A_CLICKABLE:
                    setFlagBit(F_CLICKABLE, a.getBoolean(attr, false));
                    break;
                case A_LONG_CLICKABLE:
                    setFlagBit(F_LONG_CLICKABLE, a.getBoolean(attr, false));
                    break;
                case A_FOCUSABLE: {
                    TypedValue v = a.peekValue(attr);
                    int focusable = v.type == TypedValue.TYPE_INT_BOOLEAN
                            ? (v.data != 0 ? FOCUSABLE : NOT_FOCUSABLE)
                            : a.getInteger(attr, FOCUSABLE_AUTO);
                    mViewFlags = (mViewFlags & ~F_FOCUSABLE_MASK) | focusable;
                    break;
                }
                case A_FOCUSABLE_IN_TOUCH_MODE:
                    if (a.getBoolean(attr, false)) {
                        mViewFlags = (mViewFlags & ~F_FOCUSABLE_MASK) | F_FOCUSABLE
                                | F_FOCUSABLE_IN_TOUCH_MODE;
                    }
                    break;
                case A_MIN_WIDTH:
                    mMinWidth = a.getDimensionPixelSize(attr, 0);
                    break;
                case A_MIN_HEIGHT:
                    mMinHeight = a.getDimensionPixelSize(attr, 0);
                    break;
                case A_ALPHA:
                    mAlpha = a.getFloat(attr, 1f);
                    break;
                case A_TRANSLATION_X:
                    mTranslationX = a.getDimension(attr, 0);
                    break;
                case A_TRANSLATION_Y:
                    mTranslationY = a.getDimension(attr, 0);
                    break;
                case A_SCROLL_X:
                    scrollX = a.getDimensionPixelOffset(attr, 0);
                    break;
                case A_SCROLL_Y:
                    scrollY = a.getDimensionPixelOffset(attr, 0);
                    break;
                case A_NEXT_FOCUS_LEFT:
                    mNextFocusLeftId = a.getResourceId(attr, NO_ID);
                    break;
                case A_NEXT_FOCUS_RIGHT:
                    mNextFocusRightId = a.getResourceId(attr, NO_ID);
                    break;
                case A_NEXT_FOCUS_UP:
                    mNextFocusUpId = a.getResourceId(attr, NO_ID);
                    break;
                case A_NEXT_FOCUS_DOWN:
                    mNextFocusDownId = a.getResourceId(attr, NO_ID);
                    break;
                case A_NEXT_FOCUS_FORWARD:
                    mNextFocusForwardId = a.getResourceId(attr, NO_ID);
                    break;
                case A_ON_CLICK: {
                    final String handlerName = a.getString(attr);
                    if (handlerName != null) {
                        setOnClickListener(new DeclaredOnClickListener(this, handlerName));
                    }
                    break;
                }
                case A_CONTENT_DESCRIPTION:
                    mContentDescription = a.getText(attr);
                    break;
                case A_DUPLICATE_PARENT_STATE:
                    setFlagBit(F_DUPLICATE_PARENT_STATE, a.getBoolean(attr, false));
                    break;
                case A_FOREGROUND:
                    setForeground(a.getDrawable(attr));
                    foregroundAttrs = true;
                    break;
                case A_FOREGROUND_GRAVITY:
                    setForegroundGravity(a.getInt(attr, Gravity.NO_GRAVITY));
                    foregroundAttrs = true;
                    break;
                case A_FOREGROUND_TINT:
                    setForegroundTintList(a.getColorStateList(attr));
                    break;
                case A_FOREGROUND_TINT_MODE:
                    setForegroundTintMode(
                            android.graphics.drawable.Drawable.parseTintMode(a.getInt(attr, -1),
                                    null));
                    break;
                case A_LAYER_TYPE:
                    setLayerType(a.getInt(attr, LAYER_TYPE_NONE), null);
                    break;
                case A_BACKGROUND_TINT:
                    setBackgroundTintList(a.getColorStateList(attr));
                    break;
                case A_BACKGROUND_TINT_MODE:
                    setBackgroundTintMode(android.graphics.drawable.Drawable.parseTintMode(
                            a.getInt(attr, -1), android.graphics.PorterDuff.Mode.SRC_IN));
                    break;
                case A_ROTATION:
                    mRotation = a.getFloat(attr, 0);
                    break;
                case A_ROTATION_X:
                    mRotationX = a.getFloat(attr, 0);
                    break;
                case A_ROTATION_Y:
                    mRotationY = a.getFloat(attr, 0);
                    break;
                case A_SCALE_X:
                    mScaleX = a.getFloat(attr, 1f);
                    break;
                case A_SCALE_Y:
                    mScaleY = a.getFloat(attr, 1f);
                    break;
                case A_TRANSFORM_PIVOT_X:
                    mPivotX = a.getDimension(attr, 0);
                    mPivotExplicit = true;
                    break;
                case A_TRANSFORM_PIVOT_Y:
                    mPivotY = a.getDimension(attr, 0);
                    mPivotExplicit = true;
                    break;
                case A_CLIP_TO_OUTLINE:
                    mClipToOutline = a.getBoolean(attr, false);
                    break;
                case A_FITS_SYSTEM_WINDOWS:
                    mFitsSystemWindows = a.getBoolean(attr, false);
                    break;
                case A_REQUIRES_FADING_EDGE: {
                    final int fadingEdge = a.getInt(attr, 0);
                    if (fadingEdge != 0) {
                        mHorizontalFadingEdge = (fadingEdge & FADING_EDGE_HORIZONTAL) != 0;
                        mVerticalFadingEdge = (fadingEdge & FADING_EDGE_VERTICAL) != 0;
                        initializeFadingEdge = true;
                    }
                    break;
                }
                case A_SCROLLBARS: {
                    final int scrollbars = a.getInt(attr, 0);
                    if (scrollbars != 0) {
                        mHorizontalScrollBar = (scrollbars & SCROLLBARS_HORIZONTAL) != 0;
                        mVerticalScrollBar = (scrollbars & SCROLLBARS_VERTICAL) != 0;
                        initializeScrollbars = true;
                    }
                    break;
                }
                case A_SCROLLBAR_STYLE:
                    mScrollBarStyle = a.getInt(attr, SCROLLBARS_INSIDE_OVERLAY);
                    break;
                case A_OVER_SCROLL_MODE:
                    setOverScrollMode(a.getInt(attr, OVER_SCROLL_IF_CONTENT_SCROLLS));
                    break;
                case A_SCROLL_INDICATORS: {
                    final int indicators = a.getInt(attr, 0) & SCROLL_INDICATORS_MASK;
                    if (indicators != 0) {
                        mScrollIndicators = indicators;
                        initializeScrollIndicators();
                    }
                    break;
                }
                case A_NESTED_SCROLLING_ENABLED:
                    mNestedScrollingEnabled = a.getBoolean(attr, false);
                    break;
                case A_STATE_LIST_ANIMATOR: {
                    final int animator = a.getResourceId(attr, 0);
                    setStateListAnimator(animator == 0 ? null
                            : android.animation.AnimatorInflater.loadStateListAnimator(context,
                                    animator));
                    break;
                }
                case A_TEXT_ALIGNMENT:
                    mTextAlignment = a.getInt(attr, TEXT_ALIGNMENT_INHERIT);
                    break;
                case A_LAYOUT_DIRECTION:
                    mRawLayoutDirection = a.getInt(attr, LAYOUT_DIRECTION_INHERIT);
                    break;
                case A_TEXT_DIRECTION:
                    mRawTextDirection = a.getInt(attr, TEXT_DIRECTION_INHERIT);
                    break;
                case A_ELEVATION:
                    mElevation = a.getDimension(attr, 0);
                    break;
                case A_TRANSLATION_Z:
                    mTranslationZ = a.getDimension(attr, 0);
                    break;
                case A_OUTLINE_PROVIDER:
                    setOutlineProviderFromAttribute(a.getInt(attr, 0));
                    break;
                case A_OUTLINE_AMBIENT_SHADOW_COLOR:
                    mAmbientShadowColor = a.getColor(attr, Color.BLACK);
                    break;
                case A_OUTLINE_SPOT_SHADOW_COLOR:
                    mSpotShadowColor = a.getColor(attr, Color.BLACK);
                    break;
                default:
                    break;
            }
        }
        a.recycle();
        if (initializeScrollbars || initializeFadingEdge) {
            initializeScrolling(context, attrs, defStyleAttr, defStyleRes, initializeScrollbars,
                    initializeFadingEdge);
        }
        if (foregroundAttrs) {
            // A private attribute (framework decor layouts), read only beside the public
            // foreground ones: a second lookup for every view would cost on the inflate path.
            final int insidePadding = droiduin.view.PrivateRes.id(mResources, "attr",
                    "foregroundInsidePadding");
            if (insidePadding != 0) {
                final TypedArray p = context.obtainStyledAttributes(attrs,
                        new int[] {insidePadding}, defStyleAttr, defStyleRes);
                mForegroundInsidePadding = p.getBoolean(0, true);
                p.recycle();
            }
        }

        // AOSP precedence: padding, then paddingHorizontal/Vertical, then the single sides;
        // paddingStart/End win over left/right (LTR), except that in RTL compatibility mode
        // (an app not declaring supportsRtl) an explicit paddingLeft/Right wins.
        final boolean leftPaddingDefined = leftPadding >= 0;
        final boolean rightPaddingDefined = rightPadding >= 0;
        if (padding >= 0) {
            leftPadding = topPadding = rightPadding = bottomPadding = padding;
        } else {
            if (paddingHorizontal >= 0) {
                leftPadding = rightPadding = paddingHorizontal;
            }
            if (paddingVertical >= 0) {
                topPadding = bottomPadding = paddingVertical;
            }
        }
        mUserPaddingStart = startPadding;
        mUserPaddingEnd = endPadding;
        final boolean compat = isRtlCompatibilityMode();
        internalSetPadding(
                startPadding != UNDEFINED_PADDING && !(compat && leftPaddingDefined)
                        ? startPadding : leftPadding >= 0 ? leftPadding : mPaddingLeft,
                topPadding >= 0 ? topPadding : mPaddingTop,
                endPadding != UNDEFINED_PADDING && !(compat && rightPaddingDefined)
                        ? endPadding : rightPadding >= 0 ? rightPadding : mPaddingRight,
                bottomPadding >= 0 ? bottomPadding : mPaddingBottom);
        if (scrollX != 0 || scrollY != 0) {
            scrollTo(scrollX, scrollY);
        }
        syncRenderNodeProperties();
    }

    /**
     * Hidden AOSP: the theme's scroll bar style for a view made in code (AbsListView's
     * one-argument constructor). AOSP reads it from {@code a}, the theme's View attributes;
     * they are read here from the theme directly, so {@code a} may be anything.
     */
    @droiduin.Internal
    protected void initializeScrollbarsInternal(TypedArray a) {
        initializeScrolling(mContext, null, 0, 0, true, false);
    }

    /**
     * AOSP {@code initializeScrollbarsInternal} and {@code initializeFadingEdgeInternal}: the
     * scroll bar drawable with the theme's thumb and track, its size and fade timing, and the
     * fading edge length.
     */
    private void initializeScrolling(Context context, AttributeSet attrs, int defStyleAttr,
            int defStyleRes, boolean scrollbars, boolean fadingEdge) {
        final TypedArray a = context.obtainStyledAttributes(attrs, SCROLL_ATTRS, defStyleAttr,
                defStyleRes);
        final ScrollabilityCache cache = getScrollCache();
        if (fadingEdge) {
            cache.fadingEdgeLength = a.getDimensionPixelSize(0,
                    ViewConfiguration.get(mContext).getScaledFadingEdgeLength());
        }
        if (scrollbars) {
            final android.widget.ScrollBarDrawable scrollBar = scrollBar();
            final boolean fadeScrollbars = a.getBoolean(1, true);
            if (!fadeScrollbars) {
                cache.state = ScrollabilityCache.ON;
            }
            cache.fadeScrollBars = fadeScrollbars;
            cache.scrollBarFadeDuration = a.getInt(2, ViewConfiguration.getScrollBarFadeDuration());
            cache.scrollBarDefaultDelayBeforeFade = a.getInt(3,
                    ViewConfiguration.getScrollDefaultDelay());
            cache.scrollBarSize = a.getDimensionPixelSize(4,
                    ViewConfiguration.get(mContext).getScaledScrollBarSize());
            scrollBar.setHorizontalTrackDrawable(a.getDrawable(5));
            final android.graphics.drawable.Drawable horizontalThumb = a.getDrawable(6);
            if (horizontalThumb != null) {
                scrollBar.setHorizontalThumbDrawable(horizontalThumb);
            }
            if (a.getBoolean(7, false)) {
                scrollBar.setAlwaysDrawHorizontalTrack(true);
            }
            scrollBar.setVerticalTrackDrawable(a.getDrawable(8));
            final android.graphics.drawable.Drawable verticalThumb = a.getDrawable(9);
            if (verticalThumb != null) {
                scrollBar.setVerticalThumbDrawable(verticalThumb);
            }
            if (a.getBoolean(10, false)) {
                scrollBar.setAlwaysDrawVerticalTrack(true);
            }
        }
        a.recycle();
    }

    /**
     * {@code android:background}: a plain color is kept as a color (no Drawable); anything
     * else becomes the background Drawable, whose padding becomes the view's (the padding
     * attributes, applied after, override it per side, as AOSP).
     */
    private void readBackground(TypedArray a, int index) {
        TypedValue v = a.peekValue(index);
        if (v == null || v.type == TypedValue.TYPE_NULL) {
            return;
        }
        if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            mBackgroundColor = v.data;
        } else {
            setBackground(a.getDrawable(index));
        }
    }

    private void setFlagBit(int bit, boolean on) {
        if (on) {
            mViewFlags |= bit;
        } else {
            mViewFlags &= ~bit;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Identity, context, tags

    public final android.content.Context getContext() {
        return mContext;
    }

    public android.content.res.Resources getResources() {
        return mResources;
    }

    public int getId() {
        return mID;
    }

    public void setId(int id) {
        mID = id;
    }

    public static int generateViewId() {
        for (;;) {
            final int result = sNextGeneratedId.get();
            int newValue = result + 1;
            if (newValue > 0x00FFFFFF) {
                newValue = 1; // Roll over to 1, not 0.
            }
            if (sNextGeneratedId.compareAndSet(result, newValue)) {
                return result;
            }
        }
    }

    public Object getTag() {
        return mTag;
    }

    public void setTag(Object tag) {
        mTag = tag;
    }

    public Object getTag(int key) {
        if (mKeyedTagKeys != null) {
            for (int i = 0; i < mKeyedTagKeys.length; i++) {
                if (mKeyedTagKeys[i] == key) {
                    return mKeyedTagValues[i];
                }
            }
        }
        return null;
    }

    public void setTag(int key, Object tag) {
        if ((key >>> 24) < 2) {
            throw new IllegalArgumentException("The key must be an application-specific "
                    + "resource id.");
        }
        setTagInternal(key, tag);
    }

    /** {@link #setTag(int, Object)} for framework keys, which it refuses (AOSP's hidden API). */
    @droiduin.Internal
    public void setTagInternal(int key, Object tag) {
        if (mKeyedTagKeys == null) {
            mKeyedTagKeys = new int[] {key};
            mKeyedTagValues = new Object[] {tag};
            return;
        }
        for (int i = 0; i < mKeyedTagKeys.length; i++) {
            if (mKeyedTagKeys[i] == key) {
                mKeyedTagValues[i] = tag;
                return;
            }
        }
        int n = mKeyedTagKeys.length;
        mKeyedTagKeys = java.util.Arrays.copyOf(mKeyedTagKeys, n + 1);
        mKeyedTagValues = java.util.Arrays.copyOf(mKeyedTagValues, n + 1);
        mKeyedTagKeys[n] = key;
        mKeyedTagValues[n] = tag;
    }

    public CharSequence getContentDescription() {
        return mContentDescription;
    }

    public void setContentDescription(CharSequence contentDescription) {
        if (java.util.Objects.equals(mContentDescription, contentDescription)) {
            return;
        }
        mContentDescription = contentDescription;
        ViewAccessibility.notifyStateChanged(this,
                android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION);
    }

    public CharSequence getAccessibilityClassName() {
        return View.class.getName();
    }

    @Override
    public String toString() {
        StringBuilder out = new StringBuilder(128);
        out.append(getClass().getName()).append('{')
                .append(Integer.toHexString(System.identityHashCode(this))).append(' ')
                .append(mLeft).append(',').append(mTop).append('-')
                .append(mRight).append(',').append(mBottom);
        if (mID != NO_ID) {
            out.append(" #").append(Integer.toHexString(mID));
            String name = droiduin.view.ViewRoot.idName(mResources, mID);
            if (name != null) {
                out.append(' ').append(name);
            }
        }
        return out.append('}').toString();
    }

    // ---------------------------------------------------------------------------------------
    // Tree

    public final android.view.ViewParent getParent() {
        return mParent;
    }

    void assignParent(ViewParent parent) {
        if (mParent == null) {
            mParent = parent;
        } else if (parent == null) {
            mParent = null;
        } else {
            throw new RuntimeException("view " + this + " being added, but"
                    + " it already has a parent");
        }
    }

    public android.view.View getRootView() {
        if (mAttachInfo != null && mAttachInfo.rootView != null) {
            return mAttachInfo.rootView;
        }
        View parent = this;
        while (parent.mParent instanceof View) {
            parent = (View) parent.mParent;
        }
        return parent;
    }

    public final <T extends android.view.View> T findViewById(int id) {
        if (id == NO_ID) {
            return null;
        }
        return findViewTraversal(id);
    }

    public final <T extends android.view.View> T requireViewById(int id) {
        T view = findViewById(id);
        if (view == null) {
            throw new IllegalArgumentException("ID does not reference a View inside this View");
        }
        return view;
    }

    /** {@link #findViewById} below this view; ListView also searches its headers and footers. */
    @droiduin.Internal
    @SuppressWarnings("unchecked")
    protected <T extends View> T findViewTraversal(int id) {
        if (id == mID) {
            return (T) this;
        }
        return null;
    }

    public final <T extends android.view.View> T findViewWithTag(Object tag) {
        if (tag == null) {
            return null;
        }
        return findViewWithTagTraversal(tag);
    }

    /** {@link #findViewWithTag} below this view, as {@link #findViewTraversal}. */
    @droiduin.Internal
    @SuppressWarnings("unchecked")
    protected <T extends View> T findViewWithTagTraversal(Object tag) {
        if (tag != null && tag.equals(mTag)) {
            return (T) this;
        }
        return null;
    }

    protected void onFinishInflate() {
    }

    public static android.view.View inflate(android.content.Context context, int resource, android.view.ViewGroup root) {
        return LayoutInflater.from(context).inflate(resource, root);
    }

    // ---------------------------------------------------------------------------------------
    // Layout params, padding, minimum size

    public ViewGroup.LayoutParams getLayoutParams() {
        return mLayoutParams;
    }

    /**
     * Lets the layout params map start/end to left/right (AOSP resolveLayoutParams, run from
     * setLayoutParams and measure); ConstraintLayout and RelativeLayout rely on it.
     */
    final void resolveLayoutParams() {
        if (mLayoutParams != null) {
            mLayoutParams.resolveLayoutDirection(getLayoutDirection());
        }
    }

    public void setLayoutParams(ViewGroup.LayoutParams params) {
        if (params == null) {
            throw new NullPointerException("Layout parameters cannot be null");
        }
        mLayoutParams = params;
        resolveLayoutParams();
        if (mParent instanceof ViewGroup) {
            ((ViewGroup) mParent).onSetLayoutParams(this, params);
        }
        requestLayout();
    }

    public void setPadding(int left, int top, int right, int bottom) {
        mUserPaddingStart = UNDEFINED_PADDING;
        mUserPaddingEnd = UNDEFINED_PADDING;
        internalSetPadding(left, top, right, bottom);
    }

    public void setPaddingRelative(int start, int top, int end, int bottom) {
        mUserPaddingStart = start;
        mUserPaddingEnd = end;
        internalSetPadding(start, top, end, bottom); // LTR
    }

    /** Hidden AOSP: sets the padding as is, without the start/end resolution. */
    @droiduin.Internal
    protected void internalSetPadding(int left, int top, int right, int bottom) {
        boolean changed = false;
        if (mPaddingLeft != left) {
            changed = true;
            mPaddingLeft = left;
        }
        if (mPaddingTop != top) {
            changed = true;
            mPaddingTop = top;
        }
        if (mPaddingRight != right) {
            changed = true;
            mPaddingRight = right;
        }
        if (mPaddingBottom != bottom) {
            changed = true;
            mPaddingBottom = bottom;
        }
        if (changed) {
            requestLayout();
        }
    }

    public int getPaddingLeft() {
        return mPaddingLeft;
    }

    public int getPaddingTop() {
        return mPaddingTop;
    }

    public int getPaddingRight() {
        return mPaddingRight;
    }

    public int getPaddingBottom() {
        return mPaddingBottom;
    }

    public int getPaddingStart() {
        return mPaddingLeft;
    }

    public int getPaddingEnd() {
        return mPaddingRight;
    }

    public boolean isPaddingRelative() {
        return mUserPaddingStart != UNDEFINED_PADDING || mUserPaddingEnd != UNDEFINED_PADDING;
    }

    public int getMinimumWidth() {
        return mMinWidth;
    }

    public int getMinimumHeight() {
        return mMinHeight;
    }

    public void setMinimumWidth(int minWidth) {
        mMinWidth = minWidth;
        requestLayout();
    }

    public void setMinimumHeight(int minHeight) {
        mMinHeight = minHeight;
        requestLayout();
    }

    public int getLayoutDirection() {
        return LAYOUT_DIRECTION_LTR;
    }

    public void setLayoutDirection(int layoutDirection) {
        // Only LTR is laid out; the raw value only feeds canResolveLayoutDirection().
        mRawLayoutDirection = layoutDirection;
    }

    /**
     * AOSP: RTL compatibility mode, for an app whose manifest doesn't declare
     * {@code supportsRtl}: explicit left/right padding beats start/end.
     */
    private boolean isRtlCompatibilityMode() {
        final android.content.pm.ApplicationInfo info = mContext.getApplicationInfo();
        return info != null
                && (info.flags & android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL) == 0;
    }

    public boolean isLayoutDirectionResolved() {
        return true;
    }

    public int getTextDirection() {
        return TEXT_DIRECTION_FIRST_STRONG;
    }

    /** The resolved text alignment: inherited from the parent, else gravity. */
    public int getTextAlignment() {
        if (mTextAlignment != TEXT_ALIGNMENT_INHERIT) {
            return mTextAlignment;
        }
        return mParent instanceof View p ? p.getTextAlignment() : TEXT_ALIGNMENT_GRAVITY;
    }

    public int getBaseline() {
        return -1;
    }

    // ---------------------------------------------------------------------------------------
    // Measure

    public static class MeasureSpec {
        private static final int MODE_SHIFT = 30;
        private static final int MODE_MASK = 0x3 << MODE_SHIFT;
        public static final int AT_MOST = 2 << MODE_SHIFT;
        public static final int EXACTLY = 1 << MODE_SHIFT;
        public static final int UNSPECIFIED = 0;

        public MeasureSpec() {
        }

        public static int getMode(int measureSpec) {
            return (measureSpec & MODE_MASK);
        }

        public static int getSize(int measureSpec) {
            return (measureSpec & ~MODE_MASK);
        }

        public static int makeMeasureSpec(int size, int mode) {
            return (size & ~MODE_MASK) | (mode & MODE_MASK);
        }

        /**
         * Hidden AOSP: {@link #makeMeasureSpec}, except an UNSPECIFIED size of 0 for apps
         * targeting below API 23 (none here: their sizes were kept since).
         */
        @droiduin.Internal
        public static int makeSafeMeasureSpec(int size, int mode) {
            return makeMeasureSpec(size, mode);
        }

        public static String toString(int measureSpec) {
            int mode = getMode(measureSpec);
            int size = getSize(measureSpec);
            StringBuilder sb = new StringBuilder("MeasureSpec: ");
            if (mode == UNSPECIFIED) {
                sb.append("UNSPECIFIED ");
            } else if (mode == EXACTLY) {
                sb.append("EXACTLY ");
            } else if (mode == AT_MOST) {
                sb.append("AT_MOST ");
            } else {
                sb.append(mode).append(" ");
            }
            return sb.append(size).toString();
        }
    }

    public final void measure(int widthMeasureSpec, int heightMeasureSpec) {
        if (!mDrawablesResolved && mAttachInfo != null) {
            // AOSP resolves the layout direction (always LTR here) and then the drawables'.
            mDrawablesResolved = true;
            if (mBackground != null) {
                mBackground.setLayoutDirection(LAYOUT_DIRECTION_LTR);
            }
            onResolveDrawables(LAYOUT_DIRECTION_LTR);
        }
        final boolean forceLayout = (mPrivateFlags & PFLAG_FORCE_LAYOUT) == PFLAG_FORCE_LAYOUT;
        final boolean specChanged = widthMeasureSpec != mOldWidthMeasureSpec
                || heightMeasureSpec != mOldHeightMeasureSpec;
        final boolean isSpecExactly = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY
                && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY;
        final boolean matchesSpecSize = getMeasuredWidth() == MeasureSpec.getSize(widthMeasureSpec)
                && getMeasuredHeight() == MeasureSpec.getSize(heightMeasureSpec);
        final boolean needsLayout = specChanged && (!isSpecExactly || !matchesSpecSize);

        if (forceLayout || needsLayout) {
            mPrivateFlags &= ~PFLAG_MEASURED_DIMENSION_SET;
            resolveLayoutParams();
            onMeasure(widthMeasureSpec, heightMeasureSpec);
            if ((mPrivateFlags & PFLAG_MEASURED_DIMENSION_SET) != PFLAG_MEASURED_DIMENSION_SET) {
                throw new IllegalStateException("View with id " + getId() + ": "
                        + getClass().getName() + "#onMeasure() did not set the"
                        + " measured dimension by calling"
                        + " setMeasuredDimension()");
            }
            mPrivateFlags |= PFLAG_LAYOUT_REQUIRED;
        }
        mOldWidthMeasureSpec = widthMeasureSpec;
        mOldHeightMeasureSpec = heightMeasureSpec;
    }

    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                getDefaultSize(getSuggestedMinimumHeight(), heightMeasureSpec));
    }

    protected final void setMeasuredDimension(int measuredWidth, int measuredHeight) {
        mMeasuredWidth = measuredWidth;
        mMeasuredHeight = measuredHeight;
        mPrivateFlags |= PFLAG_MEASURED_DIMENSION_SET;
    }

    public final int getMeasuredWidth() {
        return mMeasuredWidth & MEASURED_SIZE_MASK;
    }

    public final int getMeasuredWidthAndState() {
        return mMeasuredWidth;
    }

    public final int getMeasuredHeight() {
        return mMeasuredHeight & MEASURED_SIZE_MASK;
    }

    public final int getMeasuredHeightAndState() {
        return mMeasuredHeight;
    }

    public final int getMeasuredState() {
        return (mMeasuredWidth & MEASURED_STATE_MASK)
                | ((mMeasuredHeight >> MEASURED_HEIGHT_STATE_SHIFT)
                        & (MEASURED_STATE_MASK >> MEASURED_HEIGHT_STATE_SHIFT));
    }

    public static int combineMeasuredStates(int curState, int newState) {
        return curState | newState;
    }

    public static int resolveSize(int size, int measureSpec) {
        return resolveSizeAndState(size, measureSpec, 0) & MEASURED_SIZE_MASK;
    }

    public static int resolveSizeAndState(int size, int measureSpec, int childMeasuredState) {
        final int specMode = MeasureSpec.getMode(measureSpec);
        final int specSize = MeasureSpec.getSize(measureSpec);
        final int result;
        switch (specMode) {
            case MeasureSpec.AT_MOST:
                if (specSize < size) {
                    result = specSize | MEASURED_STATE_TOO_SMALL;
                } else {
                    result = size;
                }
                break;
            case MeasureSpec.EXACTLY:
                result = specSize;
                break;
            case MeasureSpec.UNSPECIFIED:
            default:
                result = size;
        }
        return result | (childMeasuredState & MEASURED_STATE_MASK);
    }

    public static int getDefaultSize(int size, int measureSpec) {
        int result = size;
        int specMode = MeasureSpec.getMode(measureSpec);
        int specSize = MeasureSpec.getSize(measureSpec);
        switch (specMode) {
            case MeasureSpec.UNSPECIFIED:
                result = size;
                break;
            case MeasureSpec.AT_MOST:
            case MeasureSpec.EXACTLY:
                result = specSize;
                break;
        }
        return result;
    }

    protected int getSuggestedMinimumWidth() {
        return (mBackground == null) ? mMinWidth : Math.max(mMinWidth, mBackground.getMinimumWidth());
    }

    protected int getSuggestedMinimumHeight() {
        return (mBackground == null) ? mMinHeight : Math.max(mMinHeight, mBackground.getMinimumHeight());
    }

    // ---------------------------------------------------------------------------------------
    // Layout

    public void requestLayout() {
        // AOSP: a request during the root's layout pass gets a second pass; one during that
        // second pass waits for the next frame. Only the view that asks is recorded, not the
        // ancestors its request walks through.
        if (mAttachInfo != null && mAttachInfo.viewRequestingLayout == null) {
            if (mAttachInfo.root.isInLayout()
                    && !mAttachInfo.root.requestLayoutDuringLayout(this)) {
                return;
            }
            mAttachInfo.viewRequestingLayout = this;
        }
        mPrivateFlags |= PFLAG_FORCE_LAYOUT;
        mPrivateFlags |= PFLAG_INVALIDATED;
        if (mParent != null && !mParent.isLayoutRequested()) {
            mParent.requestLayout();
        }
        if (mAttachInfo != null && mAttachInfo.viewRequestingLayout == this) {
            mAttachInfo.viewRequestingLayout = null;
        }
    }

    public void forceLayout() {
        mPrivateFlags |= PFLAG_FORCE_LAYOUT;
        mPrivateFlags |= PFLAG_INVALIDATED;
    }

    public boolean isLayoutRequested() {
        return (mPrivateFlags & PFLAG_FORCE_LAYOUT) == PFLAG_FORCE_LAYOUT;
    }

    public boolean isInLayout() {
        return mAttachInfo != null && mAttachInfo.root.isInLayout();
    }

    /** AOSP {@code PFLAG3_IS_LAID_OUT}: laid out (onLayout ran) since last attached. */
    public boolean isLaidOut() {
        return mLaidOut;
    }

    public void layout(int l, int t, int r, int b) {
        int oldL = mLeft;
        int oldT = mTop;
        int oldB = mBottom;
        int oldR = mRight;
        boolean changed = setFrame(l, t, r, b);
        if (changed || (mPrivateFlags & PFLAG_LAYOUT_REQUIRED) == PFLAG_LAYOUT_REQUIRED) {
            onLayout(changed, l, t, r, b);
            mPrivateFlags &= ~PFLAG_LAYOUT_REQUIRED;
            ListenerInfo li = mListenerInfo;
            if (li != null && li.mOnLayoutChangeListeners != null) {
                Object[] listeners = li.mOnLayoutChangeListeners.toArray();
                for (Object listener : listeners) {
                    ((OnLayoutChangeListener) listener).onLayoutChange(this, l, t, r, b,
                            oldL, oldT, oldR, oldB);
                }
            }
        }
        mPrivateFlags &= ~PFLAG_FORCE_LAYOUT;
        mLaidOut = true;
        if (mAutofillEnterOnLayout) {
            mAutofillEnterOnLayout = false;
            notifyEnterOrExitForAutoFillIfNeeded(true);
        }
    }

    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
    }

    /**
     * Hidden AOSP: assigns the view's frame (from {@link #layout} and
     * {@link #setLeftTopRightBottom}); returns whether it changed. Widgets override it to react
     * to their new bounds (TextView, ImageView, AbsListView).
     */
    @droiduin.Internal
    protected boolean setFrame(int left, int top, int right, int bottom) {
        return assignFrame(left, top, right, bottom);
    }

    /** {@link #setFrame} without subclasses' overrides: setLeft and its siblings. */
    private boolean assignFrame(int left, int top, int right, int bottom) {
        boolean changed = false;
        if (mLeft != left || mRight != right || mTop != top || mBottom != bottom) {
            changed = true;
            int oldWidth = mRight - mLeft;
            int oldHeight = mBottom - mTop;
            int newWidth = right - left;
            int newHeight = bottom - top;
            boolean sizeChanged = (newWidth != oldWidth) || (newHeight != oldHeight);
            // A move alone keeps the view's drawing, as AOSP's invalidate(false).
            final boolean drawn = (mPrivateFlags & PFLAG_DRAWN) != 0;
            invalidateInternal(sizeChanged);
            mLeft = left;
            mTop = top;
            mRight = right;
            mBottom = bottom;
            mRenderNode.setLeftTopRightBottom(left, top, right, bottom);
            mPrivateFlags |= PFLAG_HAS_BOUNDS;
            if (sizeChanged) {
                // AOSP sizeChange rebuilds the outline, and (mBackgroundSizeChanged) again when
                // the view draws, after its layout has sized what the outline comes from.
                mOutlineDirty = true;
                syncRenderNodeProperties();
                mBackgroundSizeChanged = true;
                if (mOverlay != null) {
                    // The overlay covers the view (AOSP sizeChange).
                    mOverlay.getOverlayView().setRight(newWidth);
                    mOverlay.getOverlayView().setBottom(newHeight);
                }
                onSizeChanged(newWidth, newHeight, oldWidth, oldHeight);
            }
            if ((mViewFlags & F_VISIBILITY_MASK) == VISIBLE) {
                // AOSP: through to the parent even if invalidated before; the parent records
                // again, as what it leaves out depends on the children's bounds.
                mPrivateFlags |= PFLAG_DRAWN;
                invalidateInternal(sizeChanged);
                invalidateParentCaches();
            }
            if (drawn) {
                mPrivateFlags |= PFLAG_DRAWN;
            }
        }
        return changed;
    }

    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
    }

    public final int getLeft() {
        return mLeft;
    }

    public final int getTop() {
        return mTop;
    }

    public final int getRight() {
        return mRight;
    }

    public final int getBottom() {
        return mBottom;
    }

    public final int getWidth() {
        return mRight - mLeft;
    }

    public final int getHeight() {
        return mBottom - mTop;
    }

    public final void setLeft(int left) {
        assignFrame(left, mTop, mRight, mBottom);
    }

    public final void setTop(int top) {
        assignFrame(mLeft, top, mRight, mBottom);
    }

    public final void setRight(int right) {
        assignFrame(mLeft, mTop, right, mBottom);
    }

    public final void setBottom(int bottom) {
        assignFrame(mLeft, mTop, mRight, bottom);
    }

    public void offsetLeftAndRight(int offset) {
        if (offset != 0) {
            mLeft += offset;
            mRight += offset;
            invalidateViewProperty();
        }
    }

    public void offsetTopAndBottom(int offset) {
        if (offset != 0) {
            mTop += offset;
            mBottom += offset;
            invalidateViewProperty();
        }
    }


    public void getHitRect(android.graphics.Rect outRect) {
        outRect.set(mLeft + (int) mTranslationX, mTop + (int) mTranslationY,
                mRight + (int) mTranslationX, mBottom + (int) mTranslationY);
    }

    public void getDrawingRect(android.graphics.Rect outRect) {
        outRect.left = mScrollX;
        outRect.top = mScrollY;
        outRect.right = mScrollX + (mRight - mLeft);
        outRect.bottom = mScrollY + (mBottom - mTop);
    }

    public void getFocusedRect(android.graphics.Rect r) {
        getDrawingRect(r);
    }

    public void getLocationInWindow(int[] outLocation) {
        if (outLocation == null || outLocation.length < 2) {
            throw new IllegalArgumentException("outLocation must be an array of two integers");
        }
        outLocation[0] = 0;
        outLocation[1] = 0;
        transformFromViewToWindowSpace(outLocation);
    }

    /**
     * Hidden AOSP: maps {@code inOutLocation} from this view's coordinates to its window's,
     * through its own and every ancestor's transform (scale and rotation about the pivot,
     * translation) and scroll; 0, 0 while the view is detached.
     */
    @droiduin.Internal
    public void transformFromViewToWindowSpace(int[] inOutLocation) {
        if (inOutLocation == null || inOutLocation.length < 2) {
            throw new IllegalArgumentException("inOutLocation must be an array of two integers");
        }
        if (mAttachInfo == null) {
            inOutLocation[0] = inOutLocation[1] = 0;
            return;
        }
        final float[] position = {inOutLocation[0], inOutLocation[1]};
        if (!hasIdentityMatrix()) {
            getMatrix().mapPoints(position);
        }
        position[0] += mLeft;
        position[1] += mTop;
        ViewParent viewParent = mParent;
        while (viewParent instanceof View view) {
            position[0] -= view.mScrollX;
            position[1] -= view.mScrollY;
            if (!view.hasIdentityMatrix()) {
                view.getMatrix().mapPoints(position);
            }
            position[0] += view.mLeft;
            position[1] += view.mTop;
            viewParent = view.mParent;
        }
        inOutLocation[0] = Math.round(position[0]);
        inOutLocation[1] = Math.round(position[1]);
    }

    public void getLocationOnScreen(int[] outLocation) {
        getLocationInWindow(outLocation);
        // Screen coordinates are those of the Activity window; sub-windows add their place.
        if (mAttachInfo != null) {
            outLocation[0] += mAttachInfo.windowLeft;
            outLocation[1] += mAttachInfo.windowTop;
        }
    }

    final boolean pointInView(float localX, float localY) {
        return pointInView(localX, localY, 0);
    }

    final boolean pointInView(float localX, float localY, float slop) {
        return localX >= -slop && localY >= -slop && localX < ((mRight - mLeft) + slop)
                && localY < ((mBottom - mTop) + slop);
    }

    // ---------------------------------------------------------------------------------------
    // Scrolling and transforms

    public final int getScrollX() {
        return mScrollX;
    }

    public final int getScrollY() {
        return mScrollY;
    }

    public void setScrollX(int value) {
        scrollTo(value, mScrollY);
    }

    public void setScrollY(int value) {
        scrollTo(mScrollX, value);
    }

    public void scrollTo(int x, int y) {
        if (mScrollX != x || mScrollY != y) {
            int oldX = mScrollX;
            int oldY = mScrollY;
            mScrollX = x;
            mScrollY = y;
            if (mAttachInfo != null) {
                mAttachInfo.viewScrollChanged = true;
            }
            invalidateParentCaches();
            onScrollChanged(mScrollX, mScrollY, oldX, oldY);
            if (!awakenScrollBars()) {
                invalidate();
            }
        }
    }

    public void scrollBy(int x, int y) {
        scrollTo(mScrollX + x, mScrollY + y);
    }

    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnScrollChangeListener != null) {
            li.mOnScrollChangeListener.onScrollChange(this, l, t, oldl, oldt);
        }
        // AOSP posts TYPE_VIEW_SCROLLED; the bridge coalesces scroll bursts.
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SCROLLED);
    }

    public void setOnScrollChangeListener(android.view.View.OnScrollChangeListener l) {
        getListenerInfo().mOnScrollChangeListener = l;
    }

    public float getAlpha() {
        return mAlpha;
    }

    public void setAlpha(float alpha) {
        if (mAlpha != alpha) {
            mAlpha = alpha;
            // AOSP: a subclass that applies the alpha itself (onSetAlpha) records again, and
            // its render node gets none of it.
            mAlphaBySubclass = onSetAlpha((int) (alpha * 255));
            if (mAlphaBySubclass) {
                mPrivateFlags |= PFLAG_ALPHA_SET;
                syncRenderNodeProperties();
                invalidateParentCaches();
                invalidate();
            } else {
                mPrivateFlags &= ~PFLAG_ALPHA_SET;
                invalidateViewProperty();
            }
        }
    }

    public float getTranslationX() {
        return mTranslationX;
    }

    public void setTranslationX(float translationX) {
        if (mTranslationX != translationX) {
            mTranslationX = translationX;
            invalidateViewProperty();
        }
    }

    public float getTranslationY() {
        return mTranslationY;
    }

    public void setTranslationY(float translationY) {
        if (mTranslationY != translationY) {
            mTranslationY = translationY;
            invalidateViewProperty();
        }
    }

    public float getX() {
        return mLeft + mTranslationX;
    }

    public void setX(float x) {
        setTranslationX(x - mLeft);
    }

    public float getY() {
        return mTop + mTranslationY;
    }

    public void setY(float y) {
        setTranslationY(y - mTop);
    }

    public float getScaleX() {
        return mScaleX;
    }

    public float getScaleY() {
        return mScaleY;
    }

    public float getRotation() {
        return mRotation;
    }

    public float getElevation() {
        return mElevation;
    }

    public float getTranslationZ() {
        return mTranslationZ;
    }

    public float getZ() {
        return mElevation + mTranslationZ;
    }

    /** AOSP: whether {@link #getMatrix()} is the identity. */
    final boolean hasIdentityMatrix() {
        return isTransformIdentity();
    }

    /** Whether translation, rotations and scale are all identity (getMatrix() is identity). */
    final boolean isTransformIdentity() {
        return mTranslationX == 0 && mTranslationY == 0 && mRotation == 0 && mRotationX == 0
                && mRotationY == 0 && mScaleX == 1f && mScaleY == 1f;
    }

    // ---------------------------------------------------------------------------------------
    // Drawing

    public void invalidate() {
        invalidateInternal(true);
    }

    /**
     * AOSP's hidden {@code invalidate(true)}, not virtual: the dirty-rect overloads and
     * ViewGroup's own structural changes land here, as on Android, so an app's
     * {@code invalidate()} override is not called from them (it may run before the app's
     * constructor finished, or invalidate a drawable and recurse).
     */
    final void invalidateInternal() {
        invalidateInternal(true);
    }

    /**
     * AOSP {@code invalidate(boolean)} (hardware path): marks the view dirty and, with
     * {@code invalidateCache}, its drawing invalid, so its render node records again at the
     * next frame; ancestors learn it through {@link ViewParent#onDescendantInvalidated} and
     * re-record nothing of their own. A view whose background projects (a borderless ripple)
     * damages its projection receiver too.
     */
    final void invalidateInternal(boolean invalidateCache) {
        if (skipInvalidate()) {
            return;
        }
        if ((mPrivateFlags & (PFLAG_DRAWN | PFLAG_HAS_BOUNDS)) == (PFLAG_DRAWN | PFLAG_HAS_BOUNDS)
                || (invalidateCache && (mPrivateFlags & PFLAG_DRAWING_CACHE_VALID) != 0)
                || (mPrivateFlags & PFLAG_INVALIDATED) == 0) {
            mPrivateFlags &= ~PFLAG_DRAWN;
            mPrivateFlags |= PFLAG_DIRTY;
            if (invalidateCache) {
                mPrivateFlags |= PFLAG_INVALIDATED;
                mPrivateFlags &= ~PFLAG_DRAWING_CACHE_VALID;
            }
            damageInParent();
            if (mBackground != null && mBackground.isProjected()) {
                final View receiver = getProjectionReceiver();
                if (receiver != null) {
                    receiver.damageInParent();
                }
            }
        }
    }

    /** AOSP: a hidden view not animating (or transitioning out) is not redrawn. */
    private boolean skipInvalidate() {
        return (mViewFlags & F_VISIBILITY_MASK) != VISIBLE && mCurrentAnimation == null
                && (!(mParent instanceof ViewGroup)
                        || !((ViewGroup) mParent).isViewTransitioning(this));
    }

    /**
     * Tells the parent chain this view's drawing changed (AOSP {@code damageInParent}), and
     * schedules a frame: the root redraws even where an app's
     * {@code onDescendantInvalidated} does not pass the call up.
     */
    final void damageInParent() {
        if (mAttachInfo != null) {
            if (mParent != null) {
                mParent.onDescendantInvalidated(this, this);
            }
            mAttachInfo.root.invalidate();
        }
    }

    /** The nearest ancestor with a background (AOSP {@code getProjectionReceiver}), or null. */
    private View getProjectionReceiver() {
        ViewParent p = mParent;
        while (p instanceof View) {
            final View v = (View) p;
            if (v.mBackground != null || (v.mBackgroundColor >>> 24) != 0) {
                return v;
            }
            p = v.mParent;
        }
        return null;
    }

    /**
     * A property the render node applies changed (transform, alpha, clips, elevation, the
     * layer; AOSP {@code invalidateViewProperty}): the node gets it now, and the frame redraws
     * without recording anything again. A view never recorded, or one drawn by a view
     * animation, has its parent record it again instead. A view its parent left out of its
     * recording (outside the clip) has the parent record again, as it may now show.
     */
    final void invalidateViewProperty() {
        syncRenderNodeProperties();
        if (!mRenderNode.hasDisplayList() || (mPrivateFlags & PFLAG_DRAW_ANIMATION) != 0) {
            invalidateParentCaches();
            mPrivateFlags |= PFLAG_DRAWN;
            invalidateInternal(false);
        } else {
            damageInParent();
        }
        if (mQuickRejected && mParent instanceof View) {
            ((View) mParent).invalidateInternal(true);
        }
    }

    /** AOSP {@code invalidateParentCaches}: the parent records again when next drawn. */
    final void invalidateParentCaches() {
        if (mParent instanceof View) {
            ((View) mParent).mPrivateFlags |= PFLAG_INVALIDATED;
        }
    }

    /**
     * Pushes the view's drawing properties into its render node (AOSP keeps them there): its
     * frame, transform, alpha, clips, outline, shadow colors, layer and render effect. The
     * node's setters ignore unchanged values. Calls nothing a subclass overrides, so setters
     * may run it from constructors. View animations, a parent's static transformation and
     * overlapping rendering are set when the view records or its parent draws it.
     */
    private void syncRenderNodeProperties() {
        final android.graphics.RenderNode n = mRenderNode;
        n.setLeftTopRightBottom(mLeft, mTop, mRight, mBottom);
        n.setTranslationX(mTranslationX);
        n.setTranslationY(mTranslationY);
        n.setTranslationZ(mTranslationZ);
        n.setElevation(mElevation);
        n.setScaleX(mScaleX);
        n.setScaleY(mScaleY);
        n.setRotationZ(mRotation);
        n.setRotationX(mRotationX);
        n.setRotationY(mRotationY);
        if (mPivotExplicit) {
            n.setPivotX(mPivotX);
            n.setPivotY(mPivotY);
        } else {
            n.resetPivot();
        }
        n.setCameraDistance(mCameraDistance);
        n.setAlpha(mAlphaBySubclass ? mTransitionAlpha : mAlpha * mTransitionAlpha);
        n.setClipRect(mClipBounds);
        n.setClipToOutline(mClipToOutline);
        if (mOutlineDirty && mAttachInfo != null) {
            // AOSP keeps no outline while detached (the provider may need the view set up).
            n.setOutline(rebuildOutline());
        }
        n.setAmbientShadowColor(mAmbientShadowColor);
        n.setSpotShadowColor(mSpotShadowColor);
        n.setUseCompositingLayer(mLayerType != LAYER_TYPE_NONE, mLayerPaint);
        n.setSoftwareLayer(mLayerType == LAYER_TYPE_SOFTWARE);
        n.setRenderEffect(mRenderEffect);
        n.setForceDarkAllowed(mForceDarkAllowed);
    }

    /**
     * AOSP {@code setDisplayListProperties}, after the view recorded: the properties, the clip
     * to the parent's bounds when it clips its children, and a parent's static transformation
     * (alpha and matrix).
     */
    private void setDisplayListProperties(android.graphics.RenderNode renderNode) {
        syncRenderNodeProperties();
        renderNode.setHasOverlappingRendering(getHasOverlappingRendering());
        renderNode.setClipToBounds(mParent instanceof ViewGroup
                && ((ViewGroup) mParent).getClipChildren());
        float alpha = 1;
        Matrix staticMatrix = null;
        if (mParent instanceof ViewGroup && (((ViewGroup) mParent).mGroupFlags
                & ViewGroup.FLAG_SUPPORT_STATIC_TRANSFORMATIONS) != 0) {
            final ViewGroup parent = (ViewGroup) mParent;
            if (staticTransformation(parent)) {
                final Transformation t = parent.getChildTransformation();
                if ((t.getTransformationType() & Transformation.TYPE_ALPHA) != 0) {
                    alpha = t.getAlpha();
                }
                if ((t.getTransformationType() & Transformation.TYPE_MATRIX) != 0) {
                    staticMatrix = t.getMatrix();
                }
            }
        }
        renderNode.setStaticMatrix(staticMatrix);
        alpha *= mAlpha * mTransitionAlpha;
        if (alpha < 1 && onSetAlpha((int) (255 * alpha))) {
            alpha = 1;
        }
        renderNode.setAlpha(alpha);
    }

    private boolean isShownForDraw() {
        return (mViewFlags & F_VISIBILITY_MASK) == VISIBLE;
    }

    public void invalidate(int l, int t, int r, int b) {
        invalidateInternal(true);
    }

    @Deprecated public void invalidate(android.graphics.Rect dirty) {
        invalidateInternal(true);
    }

    public void postInvalidate() {
        postInvalidateDelayed(0);
    }

    public void postInvalidateDelayed(long delayMilliseconds) {
        if (mAttachInfo != null) {
            mAttachInfo.handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    invalidate();
                }
            }, delayMilliseconds);
        }
    }

    public void postInvalidateOnAnimation() {
        postInvalidate();
    }

    public void setWillNotDraw(boolean willNotDraw) {
        setFlagBit(F_WILL_NOT_DRAW, willNotDraw);
    }

    public boolean willNotDraw() {
        return (mViewFlags & F_WILL_NOT_DRAW) != 0;
    }

    public long getDrawingTime() {
        return mAttachInfo != null ? mAttachInfo.drawingTime : 0;
    }

    // ---- render node (AOSP hardware drawing) ----

    /** Whether the view can record into its render node: attached (AOSP). */
    final boolean canHaveDisplayList() {
        return mAttachInfo != null;
    }

    /** AOSP {@code drawsWithRenderNode}: attached, drawn into a window's or node's canvas. */
    final boolean drawsWithRenderNode(Canvas canvas) {
        return mAttachInfo != null && canvas.isHardwareAccelerated();
    }

    /**
     * The view's render node, its recording brought up to date (hidden AOSP API, which Compose
     * calls by reflection): recorded again when the view was invalidated
     * ({@link #mRecreateDisplayList}), else only its children's are brought up to date.
     */
    @droiduin.Internal
    public android.graphics.RenderNode updateDisplayListIfDirty() {
        final android.graphics.RenderNode renderNode = mRenderNode;
        if (!canHaveDisplayList()) {
            return renderNode;
        }
        if ((mPrivateFlags & PFLAG_DRAWING_CACHE_VALID) == 0 || !renderNode.hasDisplayList()
                || mRecreateDisplayList) {
            if (renderNode.hasDisplayList() && !mRecreateDisplayList) {
                mPrivateFlags |= PFLAG_DRAWN | PFLAG_DRAWING_CACHE_VALID;
                mPrivateFlags &= ~PFLAG_DIRTY_MASK;
                dispatchGetDisplayList();
                return renderNode;
            }
            mRecreateDisplayList = true;
            final int width = mRight - mLeft;
            final int height = mBottom - mTop;
            // AOSP: a stretch applies during the draw pass, so edge effects set it again.
            renderNode.clearStretch();
            final Canvas canvas = renderNode.beginRecording(width, height);
            try {
                computeScroll();
                canvas.translate(-mScrollX, -mScrollY);
                mPrivateFlags |= PFLAG_DRAWN | PFLAG_DRAWING_CACHE_VALID;
                mPrivateFlags &= ~PFLAG_DIRTY_MASK;
                if (skipsDraw()) {
                    dispatchDraw(canvas);
                    drawOverlay(canvas);
                } else {
                    draw(canvas);
                }
            } finally {
                renderNode.endRecording();
                setDisplayListProperties(renderNode);
            }
        } else {
            mPrivateFlags |= PFLAG_DRAWN | PFLAG_DRAWING_CACHE_VALID;
            mPrivateFlags &= ~PFLAG_DIRTY_MASK;
        }
        return renderNode;
    }

    /** AOSP {@code dispatchGetDisplayList}: brings the children's render nodes up to date. */
    void dispatchGetDisplayList() {
    }

    /** AOSP {@code PFLAG_SKIP_DRAW}: draws nothing of its own, only children and overlay. */
    private boolean skipsDraw() {
        return (mViewFlags & F_WILL_NOT_DRAW) != 0 && mBackground == null
                && (mBackgroundColor >>> 24) == 0 && mForeground == null;
    }

    /** Frees the recordings (AOSP {@code resetDisplayList}); drawn again when next attached. */
    private void resetDisplayList() {
        mRenderNode.discardDisplayList();
        if (mBackgroundRenderNode != null) {
            mBackgroundRenderNode.discardDisplayList();
        }
    }

    /**
     * Draws this view as a child of {@code parent} (AOSP {@code draw(Canvas, ViewGroup,
     * long)}): into a window's or node's canvas as a reference to its render node, recorded
     * again only when invalidated, with the view animation's matrix and alpha set on the node;
     * into a bitmap's canvas in software, the transform, alpha layer and clips applied to the
     * canvas and the view drawn inline (no elevation shadow, no outline clip, as AOSP's
     * software rendering). A child wholly outside the clip draws nothing when the parent clips
     * children and the child is untransformed. Returns whether a view animation continues.
     */
    boolean draw(Canvas canvas, ViewGroup parent, long drawingTime) {
        final boolean hardwareAcceleratedCanvas = canvas.isHardwareAccelerated();
        boolean drawingWithRenderNode = drawsWithRenderNode(canvas);
        boolean more = false;
        final boolean childHasIdentityMatrix = isTransformIdentity();
        final int parentFlags = parent.mGroupFlags;

        Transformation transformToApply = null;
        boolean concatMatrix = false;
        final Animation a = mCurrentAnimation;
        if (a != null) {
            more = applyLegacyAnimation(parent, a);
            concatMatrix = a.willChangeTransformationMatrix();
            if (concatMatrix) {
                mAnimatingTransform = true;
            }
            transformToApply = parent.getChildTransformation();
        } else {
            if (mAnimatingTransform) {
                // No longer animating: clear the old animation matrix.
                mRenderNode.setAnimationMatrix(mAnimationMatrix);
                mAnimatingTransform = false;
            }
            if (!drawingWithRenderNode
                    && (parentFlags & ViewGroup.FLAG_SUPPORT_STATIC_TRANSFORMATIONS) != 0
                    && staticTransformation(parent)) {
                transformToApply = parent.getChildTransformation();
                concatMatrix = (transformToApply.getTransformationType()
                        & Transformation.TYPE_MATRIX) != 0;
            }
        }
        concatMatrix |= !childHasIdentityMatrix;

        // As early as possible, so draw() implementations can invalidate while animating.
        mPrivateFlags |= PFLAG_DRAWN;

        if (!concatMatrix && (parentFlags & ViewGroup.FLAG_SUPPORT_STATIC_TRANSFORMATIONS) == 0
                && parent.getClipChildren()
                && canvas.quickReject(mLeft, mTop, mRight, mBottom)
                && (mPrivateFlags & PFLAG_DRAW_ANIMATION) == 0) {
            mQuickRejected = true;
            return more;
        }
        mQuickRejected = false;

        if (hardwareAcceleratedCanvas) {
            // Cleared so the view may invalidate while it draws; kept in mRecreateDisplayList.
            mRecreateDisplayList = (mPrivateFlags & PFLAG_INVALIDATED) != 0;
            mPrivateFlags &= ~PFLAG_INVALIDATED;
        }

        android.graphics.RenderNode renderNode = null;
        if (drawingWithRenderNode) {
            renderNode = updateDisplayListIfDirty();
            if (!renderNode.hasDisplayList()) {
                // Removed from the hierarchy while recording.
                renderNode = null;
                drawingWithRenderNode = false;
            }
        }

        int sx = 0;
        int sy = 0;
        if (!drawingWithRenderNode) {
            computeScroll();
            sx = mScrollX;
            sy = mScrollY;
        }

        int restoreTo = -1;
        if (!drawingWithRenderNode || transformToApply != null) {
            restoreTo = canvas.save();
        }
        if (!drawingWithRenderNode) {
            if (mAnimationMatrix != null && a == null) {
                // The animation matrix, between the position and the transform (hwui's
                // order), in software too.
                canvas.translate(mLeft, mTop);
                canvas.concat(mAnimationMatrix);
                canvas.translate(-sx, -sy);
            } else {
                canvas.translate(mLeft - sx, mTop - sy);
            }
        }

        float alpha = drawingWithRenderNode ? 1 : mAlpha * mTransitionAlpha;
        if (transformToApply != null || alpha < 1 || !childHasIdentityMatrix
                || mAnimatingAlpha) {
            if (transformToApply != null || !childHasIdentityMatrix) {
                final int transX = drawingWithRenderNode ? 0 : -sx;
                final int transY = drawingWithRenderNode ? 0 : -sy;
                if (transformToApply != null) {
                    if (concatMatrix) {
                        if (drawingWithRenderNode) {
                            renderNode.setAnimationMatrix(transformToApply.getMatrix());
                        } else {
                            // Undo the scroll, apply the animation's matrix, redo the scroll.
                            canvas.translate(-transX, -transY);
                            canvas.concat(transformToApply.getMatrix());
                            canvas.translate(transX, transY);
                        }
                    }
                    final float transformAlpha = transformToApply.getAlpha();
                    if (transformAlpha < 1) {
                        alpha *= transformAlpha;
                    }
                }
                if (!childHasIdentityMatrix && !drawingWithRenderNode) {
                    canvas.translate(-transX, -transY);
                    canvas.concat(getMatrix());
                    canvas.translate(transX, transY);
                }
            }
            // Alpha that is, or used to be, below 1.
            if (alpha < 1 || mAnimatingAlpha) {
                mAnimatingAlpha = alpha < 1;
                final int multipliedAlpha = (int) (255 * alpha);
                if (!onSetAlpha(multipliedAlpha)) {
                    if (drawingWithRenderNode) {
                        renderNode.setAlpha(alpha * mAlpha * mTransitionAlpha);
                    } else if (mLayerType == LAYER_TYPE_NONE) {
                        if (alpha < 1 && !getHasOverlappingRendering()) {
                            canvas.saveModulatingAlpha(alpha);
                        } else {
                            canvas.saveLayerAlpha(sx, sy, sx + getWidth(), sy + getHeight(),
                                    multipliedAlpha);
                        }
                    }
                } else {
                    // The view draws its alpha itself.
                    mPrivateFlags |= PFLAG_ALPHA_SET;
                }
            }
        } else if ((mPrivateFlags & PFLAG_ALPHA_SET) == PFLAG_ALPHA_SET) {
            onSetAlpha(255);
            mPrivateFlags &= ~PFLAG_ALPHA_SET;
        }

        if (!drawingWithRenderNode) {
            // The node's clips, applied directly.
            if (parent.getClipChildren()) {
                canvas.clipRect(sx, sy, sx + getWidth(), sy + getHeight());
            }
            if (mClipBounds != null) {
                // Clip bounds ignore scroll.
                canvas.clipRect(sx + mClipBounds.left, sy + mClipBounds.top,
                        sx + mClipBounds.right, sy + mClipBounds.bottom);
            }
        }

        if (drawingWithRenderNode) {
            mPrivateFlags &= ~PFLAG_DIRTY_MASK;
            canvas.drawRenderNode(renderNode);
        } else {
            int layerSave = -1;
            if (mLayerType != LAYER_TYPE_NONE) {
                // AOSP draws a software layer's (or, off a window, any layer's) drawing cache:
                // the drawing composited at once with the layer paint, faded by the alpha.
                layerSave = saveLayerForCache(canvas, alpha, sx, sy);
            } else if (mRenderEffect != null) {
                layerSave = canvas.saveLayerForEffect(sx, sy, sx + getWidth(),
                        sy + getHeight(), mRenderEffect);
            }
            if (skipsDraw()) {
                mPrivateFlags &= ~PFLAG_DIRTY_MASK;
                dispatchDraw(canvas);
                drawOverlay(canvas);
            } else {
                draw(canvas);
            }
            if (layerSave >= 0) {
                canvas.restoreToCount(layerSave);
            }
        }

        if (restoreTo >= 0) {
            canvas.restoreToCount(restoreTo);
        }
        if (a != null && !more) {
            if (!hardwareAcceleratedCanvas && !a.getFillAfter()) {
                onSetAlpha(255);
            }
            parent.finishAnimatingView(this, a);
        }
        if (more && hardwareAcceleratedCanvas && a.hasAlpha()
                && (mPrivateFlags & PFLAG_ALPHA_SET) == PFLAG_ALPHA_SET) {
            // Alpha animations a view draws itself record it again.
            invalidateInternal(true);
        }
        mRecreateDisplayList = false;
        return more;
    }

    /** The layer a software-drawn view with a layer draws into, as AOSP's drawing cache. */
    private int saveLayerForCache(Canvas canvas, float alpha, int sx, int sy) {
        final Paint paint = mLayerPaint;
        if (paint == null) {
            return canvas.saveLayerAlpha(sx, sy, sx + getWidth(), sy + getHeight(),
                    (int) (alpha * 255));
        }
        final int paintAlpha = paint.getAlpha();
        paint.setAlpha((int) (alpha * paintAlpha));
        final int save = canvas.saveLayer(sx, sy, sx + getWidth(), sy + getHeight(), paint);
        paint.setAlpha(paintAlpha);
        return save;
    }

    /**
     * Draws this view and its children (AOSP): background, then (with fading edges) layers
     * for the edges, {@link #onDraw}, {@link #dispatchDraw}, the fades, the overlay, and
     * {@link #onDrawForeground} (scroll bars and the foreground).
     */
    public void draw(android.graphics.Canvas canvas) {
        mPrivateFlags = (mPrivateFlags & ~PFLAG_DIRTY_MASK) | PFLAG_DRAWN;
        drawBackground(canvas);

        final boolean horizontalEdges = mHorizontalFadingEdge;
        final boolean verticalEdges = mVerticalFadingEdge;
        if (!verticalEdges && !horizontalEdges) {
            onDraw(canvas);
            dispatchDraw(canvas);
            drawAutofilledHighlight(canvas);
            drawOverlay(canvas);
            onDrawForeground(canvas);
            return;
        }

        // The full routine, with fading edges (AOSP).
        boolean drawTop = false;
        boolean drawBottom = false;
        boolean drawLeft = false;
        boolean drawRight = false;
        float topFadeStrength = 0.0f;
        float bottomFadeStrength = 0.0f;
        float leftFadeStrength = 0.0f;
        float rightFadeStrength = 0.0f;

        int paddingLeft = mPaddingLeft;
        final boolean offsetRequired = isPaddingOffsetRequired();
        if (offsetRequired) {
            paddingLeft += getLeftPaddingOffset();
        }
        int left = mScrollX + paddingLeft;
        int right = left + mRight - mLeft - mPaddingRight - paddingLeft;
        int top = mScrollY + getFadeTop(offsetRequired);
        int bottom = top + getFadeHeight(offsetRequired);
        if (offsetRequired) {
            right += getRightPaddingOffset();
            bottom += getBottomPaddingOffset();
        }

        final ScrollabilityCache scrollabilityCache = getScrollCache();
        final float fadeHeight = scrollabilityCache.fadingEdgeLength;
        int length = (int) fadeHeight;
        // Overlapping fades look odd: clip their length.
        if (verticalEdges && (top + length > bottom - length)) {
            length = (bottom - top) / 2;
        }
        if (horizontalEdges && (left + length > right - length)) {
            length = (right - left) / 2;
        }
        if (verticalEdges) {
            topFadeStrength = Math.max(0.0f, Math.min(1.0f, getTopFadingEdgeStrength()));
            drawTop = topFadeStrength * fadeHeight > 1.0f;
            bottomFadeStrength = Math.max(0.0f, Math.min(1.0f, getBottomFadingEdgeStrength()));
            drawBottom = bottomFadeStrength * fadeHeight > 1.0f;
        }
        if (horizontalEdges) {
            leftFadeStrength = Math.max(0.0f, Math.min(1.0f, getLeftFadingEdgeStrength()));
            drawLeft = leftFadeStrength * fadeHeight > 1.0f;
            rightFadeStrength = Math.max(0.0f, Math.min(1.0f, getRightFadingEdgeStrength()));
            drawRight = rightFadeStrength * fadeHeight > 1.0f;
        }

        // AOSP saves an unclipped layer per edge and draws each fade behind the content; one
        // layer under the whole content, the fades erasing it (DST_OUT), looks the same.
        final int saveCount = canvas.getSaveCount();
        final int solidColor = getSolidColor();
        scrollabilityCache.setFadeColor(solidColor);
        if (solidColor == 0 && (drawTop || drawBottom || drawLeft || drawRight)) {
            canvas.saveLayer(null, null);
        }

        onDraw(canvas);
        dispatchDraw(canvas);
        drawAutofilledHighlight(canvas);

        // The fades: gradients from the edges inwards, as long as the edge's strength.
        final Paint p = scrollabilityCache.paint;
        final Matrix matrix = scrollabilityCache.matrix;
        final android.graphics.Shader fade = scrollabilityCache.shader;
        if (drawRight) {
            matrix.setScale(1, fadeHeight * rightFadeStrength);
            matrix.postRotate(90);
            matrix.postTranslate(right, top);
            fade.setLocalMatrix(matrix);
            p.setShader(fade);
            canvas.drawRect(right - length, top, right, bottom, p);
        }
        if (drawLeft) {
            matrix.setScale(1, fadeHeight * leftFadeStrength);
            matrix.postRotate(-90);
            matrix.postTranslate(left, top);
            fade.setLocalMatrix(matrix);
            p.setShader(fade);
            canvas.drawRect(left, top, left + length, bottom, p);
        }
        if (drawBottom) {
            matrix.setScale(1, fadeHeight * bottomFadeStrength);
            matrix.postRotate(180);
            matrix.postTranslate(left, bottom);
            fade.setLocalMatrix(matrix);
            p.setShader(fade);
            canvas.drawRect(left, bottom - length, right, bottom, p);
        }
        if (drawTop) {
            matrix.setScale(1, fadeHeight * topFadeStrength);
            matrix.postTranslate(left, top);
            fade.setLocalMatrix(matrix);
            p.setShader(fade);
            canvas.drawRect(left, top, right, top + length, p);
        }
        canvas.restoreToCount(saveCount);

        drawOverlay(canvas);
        onDrawForeground(canvas);
    }

    /**
     * Draws the scroll bars, then the foreground Drawable placed by
     * {@link #getForegroundGravity} in the view, or within its padding when not
     * {@link #isForegroundInsidePadding} (AOSP). A drawable without intrinsic size under a
     * non-fill gravity gets an empty frame on that axis and draws nothing there, as in AOSP
     * (appcompat's {@code windowContentOverlay} foreground, {@code fill_horizontal|top}).
     */
    public void onDrawForeground(android.graphics.Canvas canvas) {
        onDrawScrollIndicators(canvas);
        onDrawScrollBars(canvas);
        final android.graphics.drawable.Drawable foreground = mForeground;
        if (foreground != null) {
            final Rect self = sForegroundSelf, bounds = sForegroundBounds;
            if (mForegroundInsidePadding) {
                self.set(0, 0, mRight - mLeft, mBottom - mTop);
            } else {
                self.set(mPaddingLeft, mPaddingTop, mRight - mLeft - mPaddingRight,
                        mBottom - mTop - mPaddingBottom);
            }
            Gravity.apply(mForegroundGravity, foreground.getIntrinsicWidth(),
                    foreground.getIntrinsicHeight(), self, bounds, getLayoutDirection());
            bounds.offset(mScrollX, mScrollY);
            foreground.setBounds(bounds);
            foreground.draw(canvas);
        }
    }

    /**
     * Draws the background (AOSP): on a window's or node's canvas through its own render node
     * (a projection receiver, onto which a child's borderless ripple projects), recorded again
     * each time the view records; else inline. A plain background color draws as a
     * ColorDrawable would.
     */
    private void drawBackground(Canvas canvas) {
        if (mBackgroundSizeChanged) {
            // AOSP setBackgroundBounds: rebuilt as the view records (setDisplayListProperties).
            mBackgroundSizeChanged = false;
            mOutlineDirty = true;
        }
        final android.graphics.drawable.Drawable background = mBackground;
        if (background == null && (mBackgroundColor >>> 24) == 0) {
            return;
        }
        final int w = mRight - mLeft;
        final int h = mBottom - mTop;
        if (background != null) {
            background.setBounds(0, 0, w, h);
        }
        if (canvas.isHardwareAccelerated() && mAttachInfo != null) {
            final android.graphics.RenderNode node = backgroundRenderNode(background, w, h);
            node.setTranslationX(mScrollX);
            node.setTranslationY(mScrollY);
            canvas.drawRenderNode(node);
            return;
        }
        if ((mScrollX | mScrollY) != 0) {
            canvas.translate(mScrollX, mScrollY);
        }
        drawBackgroundContent(canvas, background, w, h);
        if ((mScrollX | mScrollY) != 0) {
            canvas.translate(-mScrollX, -mScrollY);
        }
    }

    private void drawBackgroundContent(Canvas canvas, android.graphics.drawable.Drawable
            background, int w, int h) {
        if (background != null) {
            background.draw(canvas);
        } else {
            Paint paint = sBackgroundPaint;
            if (paint == null) {
                paint = sBackgroundPaint = new Paint();
            }
            paint.setColor(mBackgroundColor);
            canvas.drawRect(0, 0, w, h, paint);
        }
    }

    /**
     * The background's render node, recorded now (AOSP {@code getDrawableRenderNode}): at the
     * drawable's bounds, a projection receiver, projecting backwards when the drawable is
     * projected, never clipped to its bounds.
     */
    private android.graphics.RenderNode backgroundRenderNode(
            android.graphics.drawable.Drawable background, int w, int h) {
        android.graphics.RenderNode node = mBackgroundRenderNode;
        if (node == null) {
            node = mBackgroundRenderNode = new android.graphics.RenderNode("background");
        }
        final Rect bounds = background != null ? background.getBounds() : null;
        final int left = bounds != null ? bounds.left : 0;
        final int top = bounds != null ? bounds.top : 0;
        final int right = bounds != null ? bounds.right : w;
        final int bottom = bounds != null ? bounds.bottom : h;
        final Canvas c = node.beginRecording(right - left, bottom - top);
        try {
            c.translate(-left, -top);
            drawBackgroundContent(c, background, w, h);
        } finally {
            node.endRecording();
        }
        node.setLeftTopRightBottom(left, top, right, bottom);
        node.setProjectBackwards(background != null && background.isProjected());
        node.setProjectionReceiver(true);
        node.setClipToBounds(false);
        return node;
    }

    /**
     * The outline from the provider (AOSP {@code rebuildOutline}, done when the view's
     * properties reach its render node: the outline is marked dirty by size, background and
     * provider changes and by {@link #invalidateOutline}), or null when there is none or it is
     * empty.
     */
    private android.graphics.Outline rebuildOutline() {
        mOutlineDirty = false;
        final ViewOutlineProvider provider = mOutlineProvider;
        if (provider == null) {
            return null;
        }
        android.graphics.Outline o = mOutline;
        if (o == null) {
            o = mOutline = new android.graphics.Outline();
        }
        if (mBackground != null) {
            // AOSP sets the background bounds before rebuilding the outline.
            mBackground.setBounds(0, 0, mRight - mLeft, mBottom - mTop);
        }
        o.setEmpty();
        o.setAlpha(1.0f);
        provider.getOutline(this, o);
        return o.isEmpty() ? null : o;
    }

    /**
     * {@link ViewOutlineProvider#BACKGROUND} for a plain background color (kept without a
     * Drawable): its outline as a ColorDrawable's. False if the view has no such color.
     */
    boolean getBackgroundColorOutline(android.graphics.Outline outline) {
        if (mBackground != null || (mBackgroundColor >>> 24) == 0) {
            return false;
        }
        outline.setRect(0, 0, mRight - mLeft, mBottom - mTop);
        outline.setAlpha((mBackgroundColor >>> 24) / 255.0f);
        return true;
    }

    /** Whether the parent gives this child a non-identity static transformation. */
    private boolean staticTransformation(ViewGroup parent) {
        final Transformation t = parent.getChildTransformation();
        t.clear();
        return parent.getChildStaticTransformation(this, t)
                && t.getTransformationType() != Transformation.TYPE_IDENTITY;
    }

    /**
     * Steps view animation {@code a} into the parent's child transformation (AOSP
     * {@code applyLegacyAnimation}): initializes it on its first frame and keeps the window
     * invalidated while it runs. No allocation once initialized. The time is the frame's
     * animation clock, as for animators, rather than AOSP's drawing time (taken at the start
     * of the draw, so nearly the same).
     */
    private boolean applyLegacyAnimation(ViewGroup parent, Animation a) {
        if (!a.isInitialized()) {
            a.initialize(mRight - mLeft, mBottom - mTop, parent.getWidth(), parent.getHeight());
            a.initializeInvalidateRegion(0, 0, mRight - mLeft, mBottom - mTop);
            if (mAttachInfo != null) {
                a.setListenerHandler(mAttachInfo.handler);
            }
            onAnimationStart();
        }
        // Cleared first: an animation sets only its own part (AOSP clears on a parent flag).
        final Transformation t = parent.getChildTransformation();
        t.clear();
        final boolean more = a.getTransformation(
                android.view.animation.AnimationUtils.currentAnimationTimeMillis(), t, 1f);
        if (more) {
            // The child draws an animation, maybe offscreen: the parent records again.
            parent.mPrivateFlags |= PFLAG_DRAW_ANIMATION;
            parent.invalidate();
        }
        return more;
    }

    protected void onDraw(android.graphics.Canvas canvas) {
    }

    protected void dispatchDraw(android.graphics.Canvas canvas) {
    }

    /**
     * As AOSP: recolors a ColorDrawable background, otherwise sets a new ColorDrawable through
     * {@link #setBackground}, which subclasses override (e.g. to wrap it in a rounding clip).
     */
    public void setBackgroundColor(int color) {
        if (mBackground instanceof android.graphics.drawable.ColorDrawable) {
            ((android.graphics.drawable.ColorDrawable) mBackground.mutate()).setColor(color);
        } else {
            setBackground(new android.graphics.drawable.ColorDrawable(color));
        }
    }

    /**
     * Sets the background Drawable (AOSP {@code setBackgroundDrawable}): its padding replaces
     * the view's when it has any, it gets the drawable state, and it calls back this view.
     */
    public void setBackground(android.graphics.drawable.Drawable background) {
        // As on Android, the deprecated setter does the work (apps override either).
        setBackgroundDrawable(background);
    }

    @Deprecated public void setBackgroundDrawable(android.graphics.drawable.Drawable background) {
        if (background == mBackground) {
            return;
        }
        boolean requestLayout = false;
        final android.graphics.drawable.Drawable old = mBackground;
        if (old != null) {
            old.setCallback(null);
            unscheduleDrawable(old);
        }
        mBackgroundColor = 0;
        mOutlineDirty = true;
        if (background != null) {
            final android.graphics.Rect padding = new android.graphics.Rect();
            if (background.getPadding(padding)) {
                mUserPaddingStart = UNDEFINED_PADDING;
                mUserPaddingEnd = UNDEFINED_PADDING;
                internalSetPadding(padding.left, padding.top, padding.right, padding.bottom);
            }
            if (old == null || old.getMinimumHeight() != background.getMinimumHeight()
                    || old.getMinimumWidth() != background.getMinimumWidth()) {
                requestLayout = true;
            }
            mBackground = background;
            if (background.isStateful()) {
                background.setState(getDrawableState());
            }
            applyBackgroundTint();
            background.setCallback(this);
        } else {
            mBackground = null;
            requestLayout = true;
        }
        if (requestLayout) {
            requestLayout();
        }
        // Not the overridable invalidate(): this may run in View's constructor.
        invalidateInternal();
    }

    /** The background Drawable; a plain color background becomes a ColorDrawable on request. */
    public android.graphics.drawable.Drawable getBackground() {
        if (mBackground == null && (mBackgroundColor >>> 24) != 0) {
            setBackground(new android.graphics.drawable.ColorDrawable(mBackgroundColor));
        }
        return mBackground;
    }

    public void setBackgroundTintList(android.content.res.ColorStateList tint) {
        mBackgroundTint = tint;
        if (mBackgroundTintMode == null) {
            mBackgroundTintMode = android.graphics.PorterDuff.Mode.SRC_IN;
        }
        getBackground();
        applyBackgroundTint();
    }

    public android.content.res.ColorStateList getBackgroundTintList() {
        return mBackgroundTint;
    }

    public void setBackgroundTintMode(android.graphics.PorterDuff.Mode tintMode) {
        mBackgroundTintMode = tintMode;
        applyBackgroundTint();
    }

    public android.graphics.PorterDuff.Mode getBackgroundTintMode() {
        return mBackgroundTintMode;
    }

    private void applyBackgroundTint() {
        if (mBackground != null && mBackgroundTint != null) {
            mBackground = mBackground.mutate();
            mBackground.setTintList(mBackgroundTint);
            if (mBackgroundTintMode != null) {
                mBackground.setTintMode(mBackgroundTintMode);
            }
            if (mBackground.isStateful()) {
                mBackground.setState(getDrawableState());
            }
            invalidate();
        }
    }

    public void setForeground(android.graphics.drawable.Drawable foreground) {
        if (foreground == mForeground) {
            return;
        }
        if (mForeground != null) {
            mForeground.setCallback(null);
            unscheduleDrawable(mForeground);
        }
        mForeground = foreground;
        if (foreground != null) {
            if (foreground.isStateful()) {
                foreground.setState(getDrawableState());
            }
            applyForegroundTint();
            mForeground.setCallback(this);
        }
        invalidate();
    }

    /**
     * AOSP's hidden isForegroundInsidePadding (inverted name): whether the foreground covers
     * the padding too, else it is inset by it. From {@code android:foregroundInsidePadding}.
     */
    @droiduin.Internal
    public boolean isForegroundInsidePadding() {
        return mForegroundInsidePadding;
    }

    private void applyForegroundTint() {
        if (mForeground != null && (mHasForegroundTintList || mHasForegroundTintMode)) {
            mForeground = mForeground.mutate();
            if (mHasForegroundTintList) {
                mForeground.setTintList(mForegroundTint);
            }
            if (mHasForegroundTintMode) {
                mForeground.setTintBlendMode(mForegroundTintBlendMode);
            }
            // The tint may have made it stateful.
            if (mForeground.isStateful()) {
                mForeground.setState(getDrawableState());
            }
            invalidate();
        }
    }

    public android.graphics.drawable.Drawable getForeground() {
        return mForeground;
    }

    protected boolean verifyDrawable(android.graphics.drawable.Drawable who) {
        return who == mBackground || who == mForeground;
    }

    public void drawableHotspotChanged(float x, float y) {
        if (mBackground != null) {
            mBackground.setHotspot(x, y);
        }
        if (mForeground != null) {
            mForeground.setHotspot(x, y);
        }
    }

    public void setBackgroundResource(int resid) {
        if (resid == 0) {
            setBackground(null);
            return;
        }
        TypedValue v = new TypedValue();
        mResources.getValue(resid, v, true);
        if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            setBackgroundColor(v.data);
        } else {
            setBackground(mContext.getDrawable(resid));
        }
    }

    @Override
    public void invalidateDrawable(android.graphics.drawable.Drawable drawable) {
        invalidate();
        if (drawable == mBackground) {
            // AOSP rebuildOutline: the background's outline may have changed with it.
            mOutlineDirty = true;
            syncRenderNodeProperties();
        }
    }

    @Override
    public void scheduleDrawable(android.graphics.drawable.Drawable who, Runnable what, long when) {
        if (mAttachInfo != null) {
            mAttachInfo.handler.postAtTime(what, who, when);
        } else {
            getRunQueue().postDelayed(what, when - SystemClock.uptimeMillis());
        }
    }

    @Override
    public void unscheduleDrawable(android.graphics.drawable.Drawable who, Runnable what) {
        if (mAttachInfo != null) {
            mAttachInfo.handler.removeCallbacks(what, who);
        }
        if (mRunQueue != null) {
            mRunQueue.removeCallbacks(what);
        }
    }

    public void unscheduleDrawable(android.graphics.drawable.Drawable who) {
        if (mAttachInfo != null && who != null) {
            mAttachInfo.handler.removeCallbacksAndMessages(who);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Visibility and state flags

    public int getVisibility() {
        return mViewFlags & F_VISIBILITY_MASK;
    }

    public void setVisibility(int visibility) {
        final int old = mViewFlags & F_VISIBILITY_MASK;
        visibility &= F_VISIBILITY_MASK;
        if (old == visibility) {
            return;
        }
        if (visibility != VISIBLE && hasFocus()) {
            clearFocus();
        }
        mViewFlags = (mViewFlags & ~F_VISIBILITY_MASK) | visibility;
        if (visibility != VISIBLE && mAttachInfo != null) {
            // AOSP cleanupDraw: a hidden view's recording is freed.
            resetDisplayList();
        }
        if (old == GONE || visibility == GONE) {
            requestLayout();
        } else if (mAttachInfo != null) {
            // VISIBLE <-> INVISIBLE lays nothing out; keep-screen-on views may come or go.
            mAttachInfo.root.windowAttributesChanged();
        }
        if (mParent instanceof ViewGroup) {
            ((ViewGroup) mParent).onChildVisibilityChanged(this, old, visibility);
        }
        // AOSP: the parent's recording draws the view, or no longer does.
        if (mParent instanceof View) {
            ((View) mParent).invalidateInternal(true);
        } else {
            invalidateInternal(true);
        }
        onVisibilityChanged(this, visibility);
    }

    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
    }

    public boolean isShown() {
        View current = this;
        do {
            if ((current.mViewFlags & F_VISIBILITY_MASK) != VISIBLE) {
                return false;
            }
            ViewParent parent = current.mParent;
            if (parent == null) {
                return false;
            }
            if (!(parent instanceof View)) {
                return true;
            }
            current = (View) parent;
        } while (current != null);
        return false;
    }

    final boolean canReceivePointerEvents() {
        return (mViewFlags & F_VISIBILITY_MASK) == VISIBLE;
    }

    public boolean isEnabled() {
        return (mViewFlags & F_ENABLED_MASK) != F_DISABLED;
    }

    public void setEnabled(boolean enabled) {
        if (enabled == isEnabled()) {
            return;
        }
        setFlagBit(F_DISABLED, !enabled);
        if (!enabled) {
            cancelPendingInputEvents();
            if (hasFocus()) {
                clearFocus();
            }
        }
        refreshDrawableState();
        invalidate();
        ViewAccessibility.notifyStateChanged(this,
                android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_ENABLED);
    }

    public boolean isClickable() {
        return (mViewFlags & F_CLICKABLE) == F_CLICKABLE;
    }

    public void setClickable(boolean clickable) {
        // No refreshDrawableState here, as in AOSP: the drawable state doesn't depend on it, and
        // a subclass constructor calling setOnClickListener would get drawableStateChanged
        // before its own fields are set (Instagram's ToastingBadge).
        setFlagBit(F_CLICKABLE, clickable);
    }

    public boolean isLongClickable() {
        return (mViewFlags & F_LONG_CLICKABLE) == F_LONG_CLICKABLE;
    }

    public void setLongClickable(boolean longClickable) {
        setFlagBit(F_LONG_CLICKABLE, longClickable);
    }

    public boolean isContextClickable() {
        return (mViewFlags & F_CONTEXT_CLICKABLE) == F_CONTEXT_CLICKABLE;
    }

    public void setContextClickable(boolean contextClickable) {
        setFlagBit(F_CONTEXT_CLICKABLE, contextClickable);
    }

    public boolean isPressed() {
        return (mPrivateFlags & PFLAG_PRESSED) == PFLAG_PRESSED;
    }

    public void setPressed(boolean pressed) {
        final boolean needsRefresh = pressed != ((mPrivateFlags & PFLAG_PRESSED) == PFLAG_PRESSED);
        if (pressed) {
            mPrivateFlags |= PFLAG_PRESSED;
        } else {
            mPrivateFlags &= ~PFLAG_PRESSED;
        }
        if (needsRefresh) {
            refreshDrawableState();
        }
        dispatchSetPressed(pressed);
    }

    private void setPressed(boolean pressed, float x, float y) {
        if (pressed) {
            drawableHotspotChanged(x, y);
        }
        setPressed(pressed);
    }

    protected void dispatchSetPressed(boolean pressed) {
    }

    public boolean isSelected() {
        return (mPrivateFlags & PFLAG_SELECTED) != 0;
    }

    public void setSelected(boolean selected) {
        if (((mPrivateFlags & PFLAG_SELECTED) != 0) != selected) {
            mPrivateFlags = (mPrivateFlags & ~PFLAG_SELECTED) | (selected ? PFLAG_SELECTED : 0);
            invalidate();
            refreshDrawableState();
            dispatchSetSelected(selected);
            if (selected) {
                sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED);
            } else {
                ViewAccessibility.notifyStateChanged(this,
                        android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED);
            }
        }
    }

    protected void dispatchSetSelected(boolean selected) {
    }

    public boolean isActivated() {
        return (mPrivateFlags & PFLAG_ACTIVATED) != 0;
    }

    public void setActivated(boolean activated) {
        if (((mPrivateFlags & PFLAG_ACTIVATED) != 0) != activated) {
            mPrivateFlags = (mPrivateFlags & ~PFLAG_ACTIVATED) | (activated ? PFLAG_ACTIVATED : 0);
            invalidate();
            refreshDrawableState();
            dispatchSetActivated(activated);
        }
    }

    protected void dispatchSetActivated(boolean activated) {
    }

    public void setDuplicateParentStateEnabled(boolean enabled) {
        setFlagBit(F_DUPLICATE_PARENT_STATE, enabled);
    }

    public boolean isDuplicateParentStateEnabled() {
        return (mViewFlags & F_DUPLICATE_PARENT_STATE) == F_DUPLICATE_PARENT_STATE;
    }

    public void refreshDrawableState() {
        mPrivateFlags |= PFLAG_DRAWABLE_STATE_DIRTY;
        drawableStateChanged();
        ViewParent parent = mParent;
        if (parent != null) {
            parent.childDrawableStateChanged(this);
        }
    }

    protected void drawableStateChanged() {
        final int[] state = getDrawableState();
        boolean changed = false;
        final android.graphics.drawable.Drawable bg = mBackground;
        if (bg != null && bg.isStateful()) {
            changed = bg.setState(state);
        }
        final android.graphics.drawable.Drawable fg = mForeground;
        if (fg != null && fg.isStateful()) {
            changed |= fg.setState(state);
        }
        if (mScrollCache != null && mScrollCache.scrollBar != null
                && mScrollCache.scrollBar.isStateful()) {
            changed |= mScrollCache.scrollBar.setState(state);
        }
        if (mStateListAnimator != null) {
            mStateListAnimator.setState(state);
        }
        if (changed) {
            invalidate();
        }
    }

    public final int[] getDrawableState() {
        if ((mDrawableState != null) && ((mPrivateFlags & PFLAG_DRAWABLE_STATE_DIRTY) == 0)) {
            return mDrawableState;
        }
        mDrawableState = onCreateDrawableState(0);
        mPrivateFlags &= ~PFLAG_DRAWABLE_STATE_DIRTY;
        return mDrawableState;
    }

    protected int[] onCreateDrawableState(int extraSpace) {
        if ((mViewFlags & F_DUPLICATE_PARENT_STATE) == F_DUPLICATE_PARENT_STATE
                && mParent instanceof View) {
            return ((View) mParent).onCreateDrawableState(extraSpace);
        }
        final int privateFlags = mPrivateFlags;
        int bits = 0;
        if ((privateFlags & PFLAG_PRESSED) != 0) {
            bits |= 1;
        }
        if ((mViewFlags & F_ENABLED_MASK) != F_DISABLED) {
            bits |= 1 << 1;
        }
        if (isFocused()) {
            bits |= 1 << 2;
        }
        if ((privateFlags & PFLAG_SELECTED) != 0) {
            bits |= 1 << 3;
        }
        if (hasWindowFocus()) {
            bits |= 1 << 4;
        }
        if ((privateFlags & PFLAG_ACTIVATED) != 0) {
            bits |= 1 << 5;
        }
        if ((privateFlags & PFLAG_HOVERED) != 0) {
            bits |= 1 << 6;
        }
        final int[] base = VIEW_STATE_SETS[bits];
        if (extraSpace == 0) {
            // Shared, as AOSP's StateSet.get: callers only add states in extra space.
            return base;
        }
        int[] state = new int[base.length + extraSpace];
        System.arraycopy(base, 0, state, 0, base.length);
        return state;
    }

    /** The view states of {@link #onCreateDrawableState}, in the order it lists them. */
    private static final int[] VIEW_STATE_ATTRS = {
        android.R.attr.state_pressed, android.R.attr.state_enabled,
        android.R.attr.state_focused, android.R.attr.state_selected,
        android.R.attr.state_window_focused, android.R.attr.state_activated,
        android.R.attr.state_hovered,
    };
    /** The state set of each combination of {@link #VIEW_STATE_ATTRS} (by bit). */
    private static final int[][] VIEW_STATE_SETS = new int[1 << VIEW_STATE_ATTRS.length][];

    static {
        for (int bits = 0; bits < VIEW_STATE_SETS.length; bits++) {
            final int[] set = new int[Integer.bitCount(bits)];
            int n = 0;
            for (int i = 0; i < VIEW_STATE_ATTRS.length; i++) {
                if ((bits & 1 << i) != 0) {
                    set[n++] = VIEW_STATE_ATTRS[i];
                }
            }
            VIEW_STATE_SETS[bits] = set;
        }
    }

    protected static int[] mergeDrawableStates(int[] baseState, int[] additionalState) {
        final int N = baseState.length;
        int i = N - 1;
        while (i >= 0 && baseState[i] == 0) {
            i--;
        }
        System.arraycopy(additionalState, 0, baseState, i + 1, additionalState.length);
        return baseState;
    }

    public void jumpDrawablesToCurrentState() {
        if (mBackground != null) {
            mBackground.jumpToCurrentState();
        }
        if (mStateListAnimator != null) {
            mStateListAnimator.jumpToCurrentState();
        }
        if (mForeground != null) {
            mForeground.jumpToCurrentState();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Attach and detach

    public boolean isAttachedToWindow() {
        return mAttachInfo != null;
    }

    public android.os.Handler getHandler() {
        return mAttachInfo != null ? mAttachInfo.handler : null;
    }

    void dispatchAttachedToWindow(AttachInfo info, int visibility) {
        if (!readyToAttach(info)) {
            return;
        }
        mAttachInfo = info;
        // AOSP rebuildOutline on attach: the outline is not kept while detached.
        mOutlineDirty = true;
        if (mOverlay != null) {
            mOverlay.getOverlayView().dispatchAttachedToWindow(info, visibility);
        }
        if (mFloatingTreeObserver != null) {
            info.treeObserver.merge(mFloatingTreeObserver);
            mFloatingTreeObserver = null;
        }
        mWindowAttachCount++;
        if (mUnbufferedInputSource != 0) {
            info.setUnbufferedSource(this, mUnbufferedInputSource);
        }
        if (mRunQueue != null) {
            mRunQueue.executeActions(info.handler);
            mRunQueue = null;
        }
        // AOSP performCollectViewAttributes: the window takes the view's system UI flags.
        if ((visibility & F_VISIBILITY_MASK) == VISIBLE) {
            info.systemUiVisibility |= mSystemUiVisibility;
        }
        onAttachedToWindow();
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnAttachStateChangeListeners != null) {
            for (Object l : li.mOnAttachStateChangeListeners.toArray()) {
                ((OnAttachStateChangeListener) l).onViewAttachedToWindow(this);
            }
        }
        // AOSP: the view is told its window's visibility as it attaches, as the detach told it
        // GONE (what it builds on VISIBLE and releases on GONE comes back), and whether it can
        // be seen (scroll bars show as it appears).
        final int vis = info.windowVisibility;
        if (vis != GONE) {
            onWindowVisibilityChanged(vis);
            if (isShown()) {
                onVisibilityAggregated(vis == VISIBLE);
            }
        }
        onVisibilityChanged(this, visibility);
        if ((mPrivateFlags & PFLAG_DRAWABLE_STATE_DIRTY) != 0 || mDrawableState != null) {
            refreshDrawableState();
        }
        // AOSP: a field focused before it was attached enters autofill now (after layout).
        if (isFocused()) {
            notifyEnterOrExitForAutoFillIfNeeded(true);
        }
    }

    /**
     * Set while {@code ViewOverlay.OverlayViewGroup.add} adds a view its old parent still
     * keeps attached (a disappearing child): AOSP attaches it (and its subtree) again there.
     */
    static boolean sReattaching;

    /**
     * Whether attaching to {@code info} may go ahead. AOSP attaches an attached view only
     * where an overlay takes a view its old parent still animates out ({@link #sReattaching}),
     * which goes ahead; elsewhere callers attach detached views only (a view such as
     * RecyclerView throws on a second attach), so a repeated attach is a framework bug: it is
     * logged and dropped, and a view still attached to another window is detached from it
     * first.
     */
    final boolean readyToAttach(AttachInfo info) {
        final AttachInfo old = mAttachInfo;
        if (old == null || (old == info && sReattaching)) {
            return true;
        }
        android.util.Log.w(VIEW_LOG_TAG, "Attaching " + this + ", already attached"
                + (old == info ? "" : " to another window"), new Throwable());
        if (old == info) {
            return false;
        }
        dispatchDetachedFromWindow();
        return true;
    }

    void dispatchDetachedFromWindow() {
        // AOSP frees the recording here; hwui keeps the window's last frame shown meanwhile.
        // Here that frame is replayed again from these lists (a snapshot of a finished app),
        // so the recording stays, marked to record again if the view is attached again.
        mPrivateFlags = (mPrivateFlags & ~PFLAG_DRAWING_CACHE_VALID) | PFLAG_INVALIDATED;
        mDrawablesResolved = false;
        // AOSP: the window goes away first (a SurfaceView destroys its surface here, before
        // a subclass's onDetachedFromWindow stops what draws into it).
        AttachInfo info = mAttachInfo;
        if (info != null && info.windowVisibility != GONE) {
            onWindowVisibilityChanged(GONE);
            if (isShown()) {
                onVisibilityAggregated(false);
            }
        }
        onDetachedFromWindow();
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnAttachStateChangeListeners != null) {
            for (Object l : li.mOnAttachStateChangeListeners.toArray()) {
                ((OnAttachStateChangeListener) l).onViewDetachedFromWindow(this);
            }
        }
        if (mOverlay != null) {
            mOverlay.getOverlayView().dispatchDetachedFromWindow();
        }
        if (mUnbufferedInputSource != 0) {
            mAttachInfo.setUnbufferedSource(this, 0);
        }
        mAttachInfo = null;
    }

    protected void onAttachedToWindow() {
        mPrivateFlags &= ~PFLAG_DRAWN;
        mLaidOut = false;
        // AOSP: state set before attaching shows as is, without its transition.
        jumpDrawablesToCurrentState();
    }

    protected void onDetachedFromWindow() {
        removeUnsetPressCallback();
        removeLongPressCallback();
        removePerformClickCallback();
        removeTapCallback();
        mPrivateFlags &= ~PFLAG_PRESSED;
    }

    protected int getWindowAttachCount() {
        return mWindowAttachCount;
    }

    public void addOnAttachStateChangeListener(android.view.View.OnAttachStateChangeListener listener) {
        ListenerInfo li = getListenerInfo();
        if (li.mOnAttachStateChangeListeners == null) {
            li.mOnAttachStateChangeListeners = new java.util.ArrayList<>();
        }
        li.mOnAttachStateChangeListeners.add(listener);
    }

    public void removeOnAttachStateChangeListener(android.view.View.OnAttachStateChangeListener listener) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnAttachStateChangeListeners != null) {
            li.mOnAttachStateChangeListeners.remove(listener);
        }
    }

    public void addOnLayoutChangeListener(android.view.View.OnLayoutChangeListener listener) {
        ListenerInfo li = getListenerInfo();
        if (li.mOnLayoutChangeListeners == null) {
            li.mOnLayoutChangeListeners = new java.util.ArrayList<>();
        }
        if (!li.mOnLayoutChangeListeners.contains(listener)) {
            li.mOnLayoutChangeListeners.add(listener);
        }
    }

    public void removeOnLayoutChangeListener(android.view.View.OnLayoutChangeListener listener) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnLayoutChangeListeners != null) {
            li.mOnLayoutChangeListeners.remove(listener);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Posting

    public boolean post(Runnable action) {
        final AttachInfo attachInfo = mAttachInfo;
        if (attachInfo != null) {
            return attachInfo.handler.post(action);
        }
        // Run once attached, as AOSP's HandlerActionQueue does.
        getRunQueue().postDelayed(action, 0);
        return true;
    }

    public boolean postDelayed(Runnable action, long delayMillis) {
        final AttachInfo attachInfo = mAttachInfo;
        if (attachInfo != null) {
            return attachInfo.handler.postDelayed(action, delayMillis);
        }
        getRunQueue().postDelayed(action, delayMillis);
        return true;
    }

    /** AOSP: runs in the next frame's animation phase, before that frame's traversal. */
    public void postOnAnimation(Runnable action) {
        postOnAnimationDelayed(action, 0);
    }

    public void postOnAnimationDelayed(Runnable action, long delayMillis) {
        final AttachInfo attachInfo = mAttachInfo;
        if (attachInfo != null) {
            attachInfo.root.postOnAnimation(action, delayMillis);
        } else {
            getRunQueue().postDelayed(action, delayMillis);
        }
    }

    public boolean removeCallbacks(Runnable action) {
        if (action != null) {
            final AttachInfo attachInfo = mAttachInfo;
            if (attachInfo != null) {
                attachInfo.handler.removeCallbacks(action);
                attachInfo.root.removeOnAnimation(action);
            }
            if (mRunQueue != null) {
                mRunQueue.removeCallbacks(action);
            }
        }
        return true;
    }

    private RunQueue getRunQueue() {
        if (mRunQueue == null) {
            mRunQueue = new RunQueue();
        }
        return mRunQueue;
    }

    /** Runnables posted before the view is attached (AOSP {@code HandlerActionQueue}). */
    private static final class RunQueue {
        private Runnable[] mActions = new Runnable[4];
        private long[] mDelays = new long[4];
        private int mCount;

        void postDelayed(Runnable action, long delayMillis) {
            if (mCount == mActions.length) {
                mActions = java.util.Arrays.copyOf(mActions, mCount * 2);
                mDelays = java.util.Arrays.copyOf(mDelays, mCount * 2);
            }
            mActions[mCount] = action;
            mDelays[mCount] = delayMillis;
            mCount++;
        }

        void removeCallbacks(Runnable action) {
            int w = 0;
            for (int r = 0; r < mCount; r++) {
                if (mActions[r] != action) {
                    mActions[w] = mActions[r];
                    mDelays[w] = mDelays[r];
                    w++;
                }
            }
            for (int i = w; i < mCount; i++) {
                mActions[i] = null;
            }
            mCount = w;
        }

        void executeActions(Handler handler) {
            for (int i = 0; i < mCount; i++) {
                handler.postDelayed(mActions[i], mDelays[i]);
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Listeners and clicks

    static class ListenerInfo {
        OnClickListener mOnClickListener;
        OnLongClickListener mOnLongClickListener;
        OnCreateContextMenuListener mOnCreateContextMenuListener;
        OnTouchListener mOnTouchListener;
        OnKeyListener mOnKeyListener;
        OnFocusChangeListener mOnFocusChangeListener;
        OnScrollChangeListener mOnScrollChangeListener;
        OnGenericMotionListener mOnGenericMotionListener;
        OnHoverListener mOnHoverListener;
        OnContextClickListener mOnContextClickListener;
        OnDragListener mOnDragListener;
        OnCapturedPointerListener mOnCapturedPointerListener;
        java.util.ArrayList<OnLayoutChangeListener> mOnLayoutChangeListeners;
        java.util.ArrayList<OnAttachStateChangeListener> mOnAttachStateChangeListeners;
        android.view.ScrollCaptureCallback mScrollCaptureCallback;
    }

    ListenerInfo getListenerInfo() {
        if (mListenerInfo == null) {
            mListenerInfo = new ListenerInfo();
        }
        return mListenerInfo;
    }

    public void setOnClickListener(android.view.View.OnClickListener l) {
        if (!isClickable()) {
            setClickable(true);
        }
        getListenerInfo().mOnClickListener = l;
    }

    public boolean hasOnClickListeners() {
        ListenerInfo li = mListenerInfo;
        return (li != null && li.mOnClickListener != null);
    }

    public void setOnLongClickListener(android.view.View.OnLongClickListener l) {
        if (!isLongClickable()) {
            setLongClickable(true);
        }
        getListenerInfo().mOnLongClickListener = l;
    }

    public boolean hasOnLongClickListeners() {
        ListenerInfo li = mListenerInfo;
        return (li != null && li.mOnLongClickListener != null);
    }

    public void setOnTouchListener(android.view.View.OnTouchListener l) {
        getListenerInfo().mOnTouchListener = l;
    }

    public void setOnKeyListener(android.view.View.OnKeyListener l) {
        getListenerInfo().mOnKeyListener = l;
    }

    public void setOnFocusChangeListener(android.view.View.OnFocusChangeListener l) {
        getListenerInfo().mOnFocusChangeListener = l;
    }

    public android.view.View.OnFocusChangeListener getOnFocusChangeListener() {
        ListenerInfo li = mListenerInfo;
        return li != null ? li.mOnFocusChangeListener : null;
    }

    public boolean performClick() {
        // AOSP notifyAutofillManagerOnClick: a click on the save trigger commits the session.
        android.view.autofill.AutofillManager.get().notifyViewClicked(this);
        final boolean result;
        final ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnClickListener != null) {
            playSoundEffect(SoundEffectConstants.CLICK);
            li.mOnClickListener.onClick(this);
            result = true;
        } else {
            result = false;
        }
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
        // AOSP: a click on a focused field enters it again (the picker shows again).
        if (isFocused()) {
            notifyEnterOrExitForAutoFillIfNeeded(true);
        }
        return result;
    }

    public boolean callOnClick() {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnClickListener != null) {
            li.mOnClickListener.onClick(this);
            return true;
        }
        return false;
    }

    /** AOSP: the long-click listener, else the context menu (at the touch point if any). */
    public boolean performLongClick() {
        return performLongClickInternal(mLongClickX, mLongClickY);
    }

    public boolean performLongClick(float x, float y) {
        mLongClickX = x;
        mLongClickY = y;
        final boolean handled = performLongClick();
        mLongClickX = Float.NaN;
        mLongClickY = Float.NaN;
        return handled;
    }

    private boolean performLongClickInternal(float x, float y) {
        boolean handled = false;
        final ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnLongClickListener != null) {
            handled = li.mOnLongClickListener.onLongClick(View.this);
        }
        if (!handled) {
            final boolean isAnchored = !Float.isNaN(x) && !Float.isNaN(y);
            handled = isAnchored ? showContextMenu(x, y) : showContextMenu();
        }
        if (handled) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
        return handled;
    }

    public void playSoundEffect(int soundConstant) {
        // No sound effects.
    }

    public boolean performHapticFeedback(int feedbackConstant) {
        return false;
    }

    public boolean performHapticFeedback(int feedbackConstant, int flags) {
        return false;
    }

    public void cancelPendingInputEvents() {
        removePerformClickCallback();
        removeLongPressCallback();
        removeTapCallback();
    }

    public void cancelLongPress() {
        removeLongPressCallback();
        removeTapCallback();
    }

    // ---------------------------------------------------------------------------------------
    // Accessibility: the defaults live in ViewAccessibility; a delegate may replace each.

    /** This view's accessibility settings, made on first use. */
    final ViewAccessibility accessibility() {
        if (mAccessibility == null) {
            mAccessibility = new ViewAccessibility();
        }
        return mAccessibility;
    }

    /** AOSP {@code getAccessibilityViewId}: this view's id in accessibility node ids. */
    @droiduin.Internal
    public int getAccessibilityViewId() {
        final ViewAccessibility a = accessibility();
        if (a.id == 0) {
            a.id = droiduin.a11y.NodeIds.register(this);
        }
        return a.id;
    }

    /** AOSP {@code hasListenersForAccessibility}: listeners only accessibility can stand in for. */
    boolean hasListenersForAccessibility() {
        final ListenerInfo li = mListenerInfo;
        return li != null && (li.mOnKeyListener != null || li.mOnTouchListener != null
                || li.mOnGenericMotionListener != null || li.mOnHoverListener != null);
    }

    @Override
    public void sendAccessibilityEvent(int eventType) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            delegate.sendAccessibilityEvent(this, eventType);
        } else {
            sendAccessibilityEventInternal(eventType);
        }
    }

    /** AOSP: the default of {@link #sendAccessibilityEvent} (also a delegate's default). */
    @droiduin.Internal
    public void sendAccessibilityEventInternal(int eventType) {
        ViewAccessibility.send(this, eventType);
    }

    @Override
    public void sendAccessibilityEventUnchecked(android.view.accessibility.AccessibilityEvent event) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            delegate.sendAccessibilityEventUnchecked(this, event);
        } else {
            sendAccessibilityEventUncheckedInternal(event);
        }
    }

    /** AOSP: the default of {@link #sendAccessibilityEventUnchecked}. */
    @droiduin.Internal
    public void sendAccessibilityEventUncheckedInternal(
            android.view.accessibility.AccessibilityEvent event) {
        ViewAccessibility.sendUnchecked(this, event);
    }

    public void announceForAccessibility(CharSequence text) {
        ViewAccessibility.announce(this, text);
    }

    // ---------------------------------------------------------------------------------------
    // Touch

    public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        boolean result = false;
        if (onFilterTouchEventForSecurity(event)) {
            ListenerInfo li = mListenerInfo;
            if (li != null && li.mOnTouchListener != null
                    && (mViewFlags & F_ENABLED_MASK) != F_DISABLED
                    && li.mOnTouchListener.onTouch(this, event)) {
                result = true;
            }
            if (!result && onTouchEvent(event)) {
                result = true;
            }
        }
        return result;
    }

    public boolean onFilterTouchEventForSecurity(android.view.MotionEvent event) {
        return true;
    }

    /** Takes touches in its bounds for another view ({@link #setTouchDelegate}). */
    private android.view.TouchDelegate mTouchDelegate;

    public boolean onTouchEvent(android.view.MotionEvent event) {
        final float x = event.getX();
        final float y = event.getY();
        final int viewFlags = mViewFlags;
        final int action = event.getAction();

        final boolean clickable = ((viewFlags & F_CLICKABLE) == F_CLICKABLE
                || (viewFlags & F_LONG_CLICKABLE) == F_LONG_CLICKABLE)
                || (viewFlags & F_CONTEXT_CLICKABLE) == F_CONTEXT_CLICKABLE;

        if ((viewFlags & F_ENABLED_MASK) == F_DISABLED) {
            if (action == MotionEvent.ACTION_UP && (mPrivateFlags & PFLAG_PRESSED) != 0) {
                setPressed(false);
            }
            // A disabled view that is clickable still consumes the touch events.
            return clickable;
        }
        if (mTouchDelegate != null && mTouchDelegate.onTouchEvent(event)) {
            return true;
        }

        if (clickable) {
            switch (action) {
                case MotionEvent.ACTION_UP:
                    boolean prepressed = (mPrivateFlags & PFLAG_PREPRESSED) != 0;
                    if ((mPrivateFlags & PFLAG_PRESSED) != 0 || prepressed) {
                        // Take focus if we don't have it already and we should in touch mode.
                        boolean focusTaken = false;
                        if (isFocusable() && isFocusableInTouchMode() && !isFocused()) {
                            focusTaken = requestFocus();
                        }
                        if (prepressed) {
                            // The button is being released before we actually showed it as
                            // pressed. Make it show the pressed state now (before scheduling
                            // the click) to ensure the user sees it.
                            setPressed(true, x, y);
                        }
                        if (!mHasPerformedLongPress && !mIgnoreNextUpEvent) {
                            removeLongPressCallback();
                            // Only perform take click actions if we were in the pressed state.
                            if (!focusTaken) {
                                // Use a Runnable and post this rather than calling
                                // performClick directly, so other visual state can update
                                // before click actions start.
                                if (mPerformClick == null) {
                                    mPerformClick = new PerformClick();
                                }
                                if (!post(mPerformClick)) {
                                    performClick();
                                }
                            }
                        }
                        if (mUnsetPressedState == null) {
                            mUnsetPressedState = new UnsetPressedState();
                        }
                        if (prepressed) {
                            postDelayed(mUnsetPressedState,
                                    ViewConfiguration.getPressedStateDuration());
                        } else if (!post(mUnsetPressedState)) {
                            mUnsetPressedState.run();
                        }
                        removeTapCallback();
                    }
                    mIgnoreNextUpEvent = false;
                    break;

                case MotionEvent.ACTION_DOWN:
                    mHasPerformedLongPress = false;
                    if (performButtonActionOnTouchDown(event)) {
                        break;
                    }
                    if (isInScrollingContainer()) {
                        // For views inside a scrolling container, delay the pressed feedback
                        // for a short period in case this is a scroll.
                        mPrivateFlags |= PFLAG_PREPRESSED;
                        if (mPendingCheckForTap == null) {
                            mPendingCheckForTap = new CheckForTap();
                        }
                        mPendingCheckForTap.mX = x;
                        mPendingCheckForTap.mY = y;
                        postDelayed(mPendingCheckForTap, ViewConfiguration.getTapTimeout());
                    } else {
                        // Not inside a scrolling container, so show the feedback right away.
                        setPressed(true, x, y);
                        checkForLongClick(ViewConfiguration.getLongPressTimeout(), x, y);
                    }
                    break;

                case MotionEvent.ACTION_CANCEL:
                    setPressed(false);
                    removeTapCallback();
                    removeLongPressCallback();
                    mHasPerformedLongPress = false;
                    mIgnoreNextUpEvent = false;
                    break;

                case MotionEvent.ACTION_MOVE:
                    // Be lenient about moving outside of buttons.
                    if (!pointInView(x, y, mTouchSlop)) {
                        // Outside button: remove any future long press/tap checks.
                        removeTapCallback();
                        removeLongPressCallback();
                        if ((mPrivateFlags & PFLAG_PRESSED) != 0) {
                            setPressed(false);
                        }
                    }
                    break;
            }
            return true;
        }
        return false;
    }

    /**
     * AOSP: a secondary mouse button press opens the context menu at the pointer, and the
     * gesture's UP is cancelled so it doesn't click.
     */
    @droiduin.Internal
    protected boolean performButtonActionOnTouchDown(MotionEvent event) {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)
                && (event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
            showContextMenu(event.getX(), event.getY());
            mPrivateFlags |= PFLAG_CANCEL_NEXT_UP_EVENT;
            return true;
        }
        return false;
    }

    private boolean isInScrollingContainer() {
        ViewParent p = getParent();
        while (p instanceof ViewGroup) {
            if (((ViewGroup) p).shouldDelayChildPressedState()) {
                return true;
            }
            p = p.getParent();
        }
        return false;
    }

    /** {@code x}, {@code y}: the touch point the context menu opens at (NaN for keys). */
    private void checkForLongClick(long delay, float x, float y) {
        if ((mViewFlags & F_LONG_CLICKABLE) == F_LONG_CLICKABLE) {
            mHasPerformedLongPress = false;
            if (mPendingCheckForLongPress == null) {
                mPendingCheckForLongPress = new CheckForLongPress();
            }
            mPendingCheckForLongPress.mOriginalWindowAttachCount = mWindowAttachCount;
            mPendingCheckForLongPress.mX = x;
            mPendingCheckForLongPress.mY = y;
            postDelayed(mPendingCheckForLongPress, delay);
        }
    }

    private void removeLongPressCallback() {
        if (mPendingCheckForLongPress != null) {
            removeCallbacks(mPendingCheckForLongPress);
        }
    }

    private void removePerformClickCallback() {
        if (mPerformClick != null) {
            removeCallbacks(mPerformClick);
        }
    }

    private void removeUnsetPressCallback() {
        if ((mPrivateFlags & PFLAG_PRESSED) != 0 && mUnsetPressedState != null) {
            setPressed(false);
            removeCallbacks(mUnsetPressedState);
        }
    }

    private void removeTapCallback() {
        if (mPendingCheckForTap != null) {
            mPrivateFlags &= ~PFLAG_PREPRESSED;
            removeCallbacks(mPendingCheckForTap);
        }
    }

    private final class PerformClick implements Runnable {
        @Override
        public void run() {
            performClick();
        }
    }

    private final class UnsetPressedState implements Runnable {
        @Override
        public void run() {
            setPressed(false);
        }
    }

    private final class CheckForTap implements Runnable {
        float mX;
        float mY;

        @Override
        public void run() {
            mPrivateFlags &= ~PFLAG_PREPRESSED;
            setPressed(true);
            checkForLongClick(ViewConfiguration.getLongPressTimeout()
                    - ViewConfiguration.getTapTimeout(), mX, mY);
        }
    }

    private final class CheckForLongPress implements Runnable {
        int mOriginalWindowAttachCount;
        float mX;
        float mY;

        @Override
        public void run() {
            if (isPressed() && mParent != null
                    && mOriginalWindowAttachCount == mWindowAttachCount) {
                if (performLongClick(mX, mY)) {
                    mHasPerformedLongPress = true;
                }
            }
        }
    }

    /** {@code android:onClick}: calls the named public method of the context (AOSP). */
    private static final class DeclaredOnClickListener implements OnClickListener {
        private final View mHostView;
        private final String mMethodName;
        private java.lang.reflect.Method mResolvedMethod;
        private Context mResolvedContext;

        DeclaredOnClickListener(View hostView, String methodName) {
            mHostView = hostView;
            mMethodName = methodName;
        }

        @Override
        public void onClick(View v) {
            if (mResolvedMethod == null) {
                resolveMethod(mHostView.getContext());
            }
            try {
                mResolvedMethod.invoke(mResolvedContext, v);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(
                        "Could not execute non-public method for android:onClick", e);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new IllegalStateException(
                        "Could not execute method for android:onClick", e);
            }
        }

        private void resolveMethod(Context context) {
            while (context != null) {
                try {
                    if (!context.isRestricted()) {
                        java.lang.reflect.Method method =
                                context.getClass().getMethod(mMethodName, View.class);
                        mResolvedMethod = method;
                        mResolvedContext = context;
                        return;
                    }
                } catch (NoSuchMethodException e) {
                    // Failed to find method, keep searching up the hierarchy.
                }
                if (context instanceof android.content.ContextWrapper) {
                    context = ((android.content.ContextWrapper) context).getBaseContext();
                } else {
                    context = null;
                }
            }
            final int id = mHostView.getId();
            final String idText = id == NO_ID ? ""
                    : " with id '" + mHostView.getContext().getResources().getResourceEntryName(id)
                            + "'";
            throw new IllegalStateException("Could not find method " + mMethodName
                    + "(View) in a parent or ancestor Context for android:onClick "
                    + "attribute defined on view " + mHostView.getClass() + idText);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Generic motion and hover

    public void setOnGenericMotionListener(android.view.View.OnGenericMotionListener l) {
        getListenerInfo().mOnGenericMotionListener = l;
    }

    public void setOnHoverListener(android.view.View.OnHoverListener l) {
        getListenerInfo().mOnHoverListener = l;
    }

    /**
     * Dispatches a generic motion event: pointer events (hover, scroll) go to the view under
     * the pointer, others (joystick, ...) to the focused view.
     */
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        final int source = event.getSource();
        if ((source & InputDevice.SOURCE_CLASS_POINTER) != 0) {
            final int action = event.getAction();
            if (action == MotionEvent.ACTION_HOVER_ENTER
                    || action == MotionEvent.ACTION_HOVER_MOVE
                    || action == MotionEvent.ACTION_HOVER_EXIT) {
                if (dispatchHoverEvent(event)) {
                    return true;
                }
            } else if (dispatchGenericPointerEvent(event)) {
                return true;
            }
        } else if (dispatchGenericFocusedEvent(event)) {
            return true;
        }
        return dispatchGenericMotionEventInternal(event);
    }

    private boolean dispatchGenericMotionEventInternal(MotionEvent event) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnGenericMotionListener != null
                && (mViewFlags & F_ENABLED_MASK) != F_DISABLED
                && li.mOnGenericMotionListener.onGenericMotion(this, event)) {
            return true;
        }
        return onGenericMotionEvent(event);
    }

    public boolean onGenericMotionEvent(android.view.MotionEvent event) {
        return false;
    }

    protected boolean dispatchHoverEvent(android.view.MotionEvent event) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnHoverListener != null
                && (mViewFlags & F_ENABLED_MASK) != F_DISABLED
                && li.mOnHoverListener.onHover(this, event)) {
            return true;
        }
        return onHoverEvent(event);
    }

    /** Whether a child of this view is hovered (AOSP hidden API). */
    boolean hasHoveredChild() {
        return false;
    }

    protected boolean dispatchGenericPointerEvent(android.view.MotionEvent event) {
        return false;
    }

    protected boolean dispatchGenericFocusedEvent(android.view.MotionEvent event) {
        return false;
    }

    /**
     * A clickable, enabled view (or one already hovered) takes the hover: ENTER and EXIT set
     * the hovered state, and the event still reaches {@link #onGenericMotionEvent}.
     */
    public boolean onHoverEvent(android.view.MotionEvent event) {
        if (isHoverable() || isHovered()) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_HOVER_ENTER:
                    setHovered(true);
                    break;
                case MotionEvent.ACTION_HOVER_EXIT:
                    setHovered(false);
                    break;
            }
            // Apps that handled HOVER_MOVE in onGenericMotionEvent before onHoverEvent
            // existed still get it.
            dispatchGenericMotionEventInternal(event);
            return true;
        }
        return false;
    }

    private boolean isHoverable() {
        final int viewFlags = mViewFlags;
        if ((viewFlags & F_ENABLED_MASK) == F_DISABLED) {
            return false;
        }
        return (viewFlags & F_CLICKABLE) == F_CLICKABLE
                || (viewFlags & F_LONG_CLICKABLE) == F_LONG_CLICKABLE
                || (viewFlags & F_CONTEXT_CLICKABLE) == F_CONTEXT_CLICKABLE;
    }

    public boolean isHovered() {
        return (mPrivateFlags & PFLAG_HOVERED) != 0;
    }

    public void setHovered(boolean hovered) {
        if (hovered) {
            if ((mPrivateFlags & PFLAG_HOVERED) == 0) {
                mPrivateFlags |= PFLAG_HOVERED;
                refreshDrawableState();
                onHoverChanged(true);
            }
        } else {
            if ((mPrivateFlags & PFLAG_HOVERED) != 0) {
                mPrivateFlags &= ~PFLAG_HOVERED;
                refreshDrawableState();
                onHoverChanged(false);
            }
        }
    }

    public void onHoverChanged(boolean hovered) {
    }

    /**
     * The window's observer once attached; before that, a floating one whose listeners move
     * to the window's on attach (it is then no longer alive).
     */
    public android.view.ViewTreeObserver getViewTreeObserver() {
        if (mAttachInfo != null) {
            return mAttachInfo.treeObserver;
        }
        if (mFloatingTreeObserver == null) {
            mFloatingTreeObserver = new ViewTreeObserver();
        }
        return mFloatingTreeObserver;
    }

    // ---------------------------------------------------------------------------------------
    // Focus and keys

    public final boolean isFocusable() {
        final int f = mViewFlags & F_FOCUSABLE_MASK;
        return f == F_FOCUSABLE
                || (f == F_FOCUSABLE_AUTO && (mViewFlags & (F_CLICKABLE | F_LONG_CLICKABLE)) != 0);
    }

    public int getFocusable() {
        final int f = mViewFlags & F_FOCUSABLE_MASK;
        return f == F_FOCUSABLE_AUTO ? FOCUSABLE_AUTO : f == F_FOCUSABLE ? FOCUSABLE : NOT_FOCUSABLE;
    }

    public void setFocusable(boolean focusable) {
        setFocusable(focusable ? FOCUSABLE : NOT_FOCUSABLE);
    }

    public void setFocusable(int focusable) {
        if ((focusable & (FOCUSABLE_AUTO | FOCUSABLE)) == 0) {
            mViewFlags &= ~F_FOCUSABLE_IN_TOUCH_MODE;
        }
        mViewFlags = (mViewFlags & ~F_FOCUSABLE_MASK)
                | (focusable == FOCUSABLE_AUTO ? F_FOCUSABLE_AUTO
                        : focusable == FOCUSABLE ? F_FOCUSABLE : 0);
        if (!isFocusable() && isFocused()) {
            clearFocus();
        }
    }

    public final boolean isFocusableInTouchMode() {
        return (mViewFlags & F_FOCUSABLE_IN_TOUCH_MODE) == F_FOCUSABLE_IN_TOUCH_MODE;
    }

    public void setFocusableInTouchMode(boolean focusableInTouchMode) {
        setFlagBit(F_FOCUSABLE_IN_TOUCH_MODE, focusableInTouchMode);
        if (focusableInTouchMode) {
            mViewFlags = (mViewFlags & ~F_FOCUSABLE_MASK) | F_FOCUSABLE;
        }
    }

    public boolean isFocused() {
        return (mPrivateFlags & PFLAG_FOCUSED) != 0;
    }

    public boolean hasFocus() {
        return (mPrivateFlags & PFLAG_FOCUSED) != 0;
    }

    public boolean hasFocusable() {
        return (mViewFlags & F_VISIBILITY_MASK) == VISIBLE && isFocusable() && isEnabled();
    }

    public android.view.View findFocus() {
        return (mPrivateFlags & PFLAG_FOCUSED) != 0 ? this : null;
    }

    public boolean isInTouchMode() {
        return mAttachInfo == null || mAttachInfo.inTouchMode;
    }

    public final boolean requestFocus() {
        return requestFocus(View.FOCUS_DOWN);
    }

    public final boolean requestFocus(int direction) {
        return requestFocus(direction, null);
    }

    public boolean requestFocus(int direction, android.graphics.Rect previouslyFocusedRect) {
        return requestFocusNoSearch(direction, previouslyFocusedRect);
    }

    final boolean requestFocusNoSearch(int direction, Rect previouslyFocusedRect) {
        if (!isFocusable() || (mViewFlags & F_VISIBILITY_MASK) != VISIBLE || !isEnabled()) {
            return false;
        }
        if (isInTouchMode() && !isFocusableInTouchMode()) {
            return false;
        }
        if (hasAncestorThatBlocksDescendantFocus()) {
            return false;
        }
        if ((mPrivateFlags & PFLAG_FOCUSED) == 0) {
            final View oldFocus = mAttachInfo != null ? getRootView().findFocus() : null;
            mPrivateFlags |= PFLAG_FOCUSED;
            if (mParent != null) {
                mParent.requestChildFocus(this, this);
            }
            if (mAttachInfo != null) {
                mAttachInfo.treeObserver.dispatchOnGlobalFocusChange(oldFocus, this);
            }
            onFocusChanged(true, direction, previouslyFocusedRect);
            refreshDrawableState();
        }
        return true;
    }

    private boolean hasAncestorThatBlocksDescendantFocus() {
        ViewParent ancestor = mParent;
        while (ancestor instanceof ViewGroup) {
            final ViewGroup vgAncestor = (ViewGroup) ancestor;
            if (vgAncestor.getDescendantFocusability() == ViewGroup.FOCUS_BLOCK_DESCENDANTS) {
                return true;
            }
            ancestor = vgAncestor.getParent();
        }
        return false;
    }

    public void clearFocus() {
        if ((mPrivateFlags & PFLAG_FOCUSED) != 0) {
            mPrivateFlags &= ~PFLAG_FOCUSED;
            if (mParent != null) {
                mParent.clearChildFocus(this);
            }
            if (mAttachInfo != null) {
                mAttachInfo.treeObserver.dispatchOnGlobalFocusChange(this, null);
            }
            onFocusChanged(false, 0, null);
            refreshDrawableState();
        }
    }

    /** Drops focus without telling the parent; the new focus owner does (AOSP). */
    void unFocus(View focused) {
        if ((mPrivateFlags & PFLAG_FOCUSED) != 0) {
            mPrivateFlags &= ~PFLAG_FOCUSED;
            onFocusChanged(false, 0, null);
            refreshDrawableState();
        }
    }

    protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previouslyFocusedRect) {
        if (!gainFocus && isPressed()) {
            setPressed(false);
        }
        invalidate();
        if (gainFocus) {
            sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
        } else {
            ViewAccessibility.notifyStateChanged(this,
                    android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED);
        }
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnFocusChangeListener != null) {
            li.mOnFocusChangeListener.onFocusChange(this, gainFocus);
        }
        notifyEnterOrExitForAutoFillIfNeeded(gainFocus);
    }

    // ---- autofill (AOSP) ----

    /**
     * AOSP hidden: tells the autofill manager the user entered or left this view. Entering
     * before the view is laid out and shown waits for its layout
     * ({@link #mAutofillEnterOnLayout}).
     */
    @droiduin.Internal
    public void notifyEnterOrExitForAutoFillIfNeeded(boolean enter) {
        if (!isAutofillable() || !isAttachedToWindow()) {
            return;
        }
        android.view.autofill.AutofillManager afm = getAutofillManager();
        if (enter) {
            if (!isLaidOut() || !isShown()) {
                mAutofillEnterOnLayout = true;
            } else if (isFocused()) {
                afm.notifyViewEntered(this);
            }
        } else if (!isFocused()) {
            afm.notifyViewExited(this);
        }
    }

    /** AOSP {@code isAutofillable}: whether this view takes part in autofill sessions. */
    private boolean isAutofillable() {
        if (getAutofillType() == AUTOFILL_TYPE_NONE) {
            return false;
        }
        android.view.autofill.AutofillManager afm = getAutofillManager();
        // AOSP leaves out views outside an activity (LAST_APP_AUTOFILL_ID).
        return afm != null && afm.isEnabled() && isImportantForAutofill()
                && android.view.autofill.AutofillManager.activityOf(mContext) != null;
    }

    private android.view.autofill.AutofillManager getAutofillManager() {
        return mContext.getSystemService(android.view.autofill.AutofillManager.class);
    }

    /** AOSP hidden: whether the last value autofill put in this view is still there. */
    @droiduin.Internal
    public boolean isAutofilled() {
        return mAutofilled;
    }

    /** AOSP hidden: marks this view autofilled, drawn with the autofill highlight. */
    @droiduin.Internal
    public void setAutofilled(boolean isAutofilled, boolean hideHighlight) {
        boolean changed = isAutofilled != mAutofilled || hideHighlight != mHideAutofillHighlight;
        mAutofilled = isAutofilled;
        mHideAutofillHighlight = hideHighlight;
        if (changed) {
            invalidate();
        }
    }

    /** AOSP: framework-res's {@code autofilled_highlight} over an autofilled view's content. */
    private void drawAutofilledHighlight(android.graphics.Canvas canvas) {
        if (!mAutofilled || mHideAutofillHighlight) {
            return;
        }
        android.graphics.drawable.Drawable d = sAutofilledHighlight;
        if (d == null) {
            int id = droiduin.view.PrivateRes.id(mContext.getResources(), "drawable",
                    "autofilled_highlight");
            if (id == 0) {
                return;
            }
            d = sAutofilledHighlight = mContext.getResources().getDrawable(id, null);
        }
        d.setBounds(0, 0, getWidth(), getHeight());
        d.draw(canvas);
    }

    public android.view.View focusSearch(int direction) {
        if (mParent != null) {
            return mParent.focusSearch(this, direction);
        }
        return null;
    }

    /** Appends the focusable views of this subtree to {@code views}, in tree order. */
    public void addFocusables(java.util.ArrayList<android.view.View> views, int direction) {
        addFocusables(views, direction, isInTouchMode() ? FOCUSABLES_TOUCH_MODE : FOCUSABLES_ALL);
    }

    public void addFocusables(java.util.ArrayList<android.view.View> views, int direction, int focusableMode) {
        if (views == null || !isFocusable() || !isEnabled()
                || (mViewFlags & F_VISIBILITY_MASK) != VISIBLE) {
            return;
        }
        if ((focusableMode & FOCUSABLES_TOUCH_MODE) == FOCUSABLES_TOUCH_MODE
                && !isFocusableInTouchMode()) {
            return;
        }
        views.add(this);
    }

    public boolean hasWindowFocus() {
        return mAttachInfo != null && mAttachInfo.hasWindowFocus;
    }

    public void dispatchWindowFocusChanged(boolean hasFocus) {
        onWindowFocusChanged(hasFocus);
    }

    public void onWindowFocusChanged(boolean hasWindowFocus) {
        if (!hasWindowFocus) {
            if (isPressed()) {
                setPressed(false);
            }
            removeLongPressCallback();
            removeTapCallback();
        }
        refreshDrawableState();
    }

    public android.view.KeyEvent.DispatcherState getKeyDispatcherState() {
        return mAttachInfo != null ? mAttachInfo.keyDispatchState : null;
    }

    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnKeyListener != null
                && (mViewFlags & F_ENABLED_MASK) != F_DISABLED
                && li.mOnKeyListener.onKey(this, event.getKeyCode(), event)) {
            return true;
        }
        return event.dispatch(this, mAttachInfo != null ? mAttachInfo.keyDispatchState : null,
                this);
    }

    public boolean dispatchKeyEventPreIme(android.view.KeyEvent event) {
        return onKeyPreIme(event.getKeyCode(), event);
    }

    public boolean onKeyPreIme(int keyCode, android.view.KeyEvent event) {
        return false;
    }

    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (KeyEvent.isConfirmKey(keyCode) && event.hasNoModifiers()) {
            if ((mViewFlags & F_ENABLED_MASK) == F_DISABLED) {
                return true;
            }
            if (event.getRepeatCount() == 0) {
                // Long clickable items don't necessarily have to be clickable.
                final boolean clickable = (mViewFlags & F_CLICKABLE) == F_CLICKABLE
                        || (mViewFlags & F_LONG_CLICKABLE) == F_LONG_CLICKABLE;
                if (clickable || (mViewFlags & F_CONTEXT_CLICKABLE) == F_CONTEXT_CLICKABLE) {
                    setPressed(true);
                    checkForLongClick(ViewConfiguration.getLongPressTimeout(), Float.NaN,
                            Float.NaN);
                    return true;
                }
            }
        }
        return false;
    }

    public boolean onKeyLongPress(int keyCode, android.view.KeyEvent event) {
        return false;
    }

    public boolean onKeyMultiple(int keyCode, int repeatCount, android.view.KeyEvent event) {
        return false;
    }

    public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (KeyEvent.isConfirmKey(keyCode) && event.hasNoModifiers()) {
            if ((mViewFlags & F_ENABLED_MASK) == F_DISABLED) {
                return true;
            }
            if ((mViewFlags & F_CLICKABLE) == F_CLICKABLE && isPressed()) {
                setPressed(false);
                if (!mHasPerformedLongPress) {
                    // This is a tap, so remove the longpress check.
                    removeLongPressCallback();
                    if (!event.isCanceled()) {
                        return performClick();
                    }
                }
            }
        }
        return false;
    }

    public boolean onKeyShortcut(int keyCode, android.view.KeyEvent event) {
        return false;
    }

    // ---------------------------------------------------------------------------------------
    // Interfaces and nested types

    private static final class Access extends droiduin.view.ViewAccess {
        @Override
        public void assignParent(View view, ViewParent parent) {
            view.assignParent(parent);
        }

        @Override
        public void clearLayoutRequest(View view) {
            view.mPrivateFlags &= ~PFLAG_FORCE_LAYOUT;
        }

        @Override
        public void drawRoot(View root, Canvas canvas) {
            // AOSP ThreadedRenderer.updateViewTreeDisplayList.
            root.mPrivateFlags |= PFLAG_DRAWN;
            root.mRecreateDisplayList = (root.mPrivateFlags & PFLAG_INVALIDATED) != 0;
            root.mPrivateFlags &= ~PFLAG_INVALIDATED;
            final android.graphics.RenderNode node = root.updateDisplayListIfDirty();
            root.mRecreateDisplayList = false;
            canvas.enableZ();
            canvas.drawRenderNode(node);
            canvas.disableZ();
        }

        @Override
        public void dispatchAttachedToWindow(View root, AttachInfo info) {
            root.dispatchAttachedToWindow(info, VISIBLE);
        }

        @Override
        public void dispatchDetachedFromWindow(View root) {
            root.dispatchDetachedFromWindow();
        }

        @Override
        public void dispatchVisibilityAggregated(View root, boolean visible) {
            root.dispatchVisibilityAggregated(visible);
        }

        @Override
        public ViewTreeObserver newTreeObserver() {
            return new ViewTreeObserver();
        }

        @Override
        public void dispatchOnWindowAttachedChange(ViewTreeObserver observer, boolean attached) {
            observer.dispatchOnWindowAttachedChange(attached);
        }

        @Override
        public void dispatchOnWindowFocusChange(ViewTreeObserver observer, boolean hasFocus) {
            observer.dispatchOnWindowFocusChange(hasFocus);
        }

        @Override
        public void dispatchOnWindowVisibilityChange(ViewTreeObserver observer, int visibility) {
            observer.dispatchOnWindowVisibilityChange(visibility);
        }

        @Override
        public void dispatchOnTouchModeChanged(ViewTreeObserver observer, boolean inTouchMode) {
            observer.dispatchOnTouchModeChanged(inTouchMode);
        }

        @Override
        public void dispatchOnScrollChanged(ViewTreeObserver observer) {
            observer.dispatchOnScrollChanged();
        }

        @Override
        public java.util.ArrayList<Runnable> captureFrameCommitCallbacks(
                ViewTreeObserver observer) {
            return observer.captureFrameCommitCallbacks();
        }
    }

    public static interface OnAttachStateChangeListener {
        public void onViewAttachedToWindow(android.view.View v);
        public void onViewDetachedFromWindow(android.view.View v);
    }

    public static interface OnClickListener {
        public void onClick(android.view.View v);
    }

    public static interface OnFocusChangeListener {
        public void onFocusChange(android.view.View v, boolean hasFocus);
    }

    public static interface OnKeyListener {
        public boolean onKey(android.view.View v, int keyCode, android.view.KeyEvent event);
    }

    public static interface OnLayoutChangeListener {
        public void onLayoutChange(android.view.View v, int left, int top, int right, int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom);
    }

    public static interface OnScrollChangeListener {
        public void onScrollChange(android.view.View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY);
    }

    public static interface OnTouchListener {
        public boolean onTouch(android.view.View v, android.view.MotionEvent event);
    }
    public void addChildrenForAccessibility(java.util.ArrayList<android.view.View> p0) {
    }
    public void addExtraDataToAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0, String p1, android.os.Bundle p2) {
    }
    public void addKeyboardNavigationClusters(java.util.Collection<android.view.View> views, int direction) {
        if (isKeyboardNavigationCluster() && hasFocusable()) {
            views.add(this);
        }
    }
    public void addOnUnhandledKeyEventListener(android.view.View.OnUnhandledKeyEventListener p0) {
    }
    public void addTouchables(java.util.ArrayList<android.view.View> p0) {
        final int viewFlags = mViewFlags;
        if (((viewFlags & F_CLICKABLE) == F_CLICKABLE
                || (viewFlags & F_LONG_CLICKABLE) == F_LONG_CLICKABLE)
                && (viewFlags & F_ENABLED_MASK) != F_DISABLED) {
            p0.add(this);
        }
    }
    public android.view.ViewPropertyAnimator animate() {
        if (mPropertyAnimator == null) {
            mPropertyAnimator = new ViewPropertyAnimator(this);
        }
        return mPropertyAnimator;
    }
    public void autofill(android.view.autofill.AutofillValue value) {
    }
    public void autofill(android.util.SparseArray<android.view.autofill.AutofillValue> values) {
    }
    protected boolean awakenScrollBars() {
        return mScrollCache != null
                && awakenScrollBars(mScrollCache.scrollBarDefaultDelayBeforeFade, true);
    }
    protected boolean awakenScrollBars(int startDelay) {
        return awakenScrollBars(startDelay, true);
    }
    /**
     * Shows the scroll bars, fading them after {@code startDelay} ms (AOSP): at least 750 ms
     * when they were hidden. False when the view has no fading scroll bars enabled.
     */
    protected boolean awakenScrollBars(int startDelay, boolean invalidate) {
        final ScrollabilityCache scrollCache = mScrollCache;
        if (scrollCache == null || !scrollCache.fadeScrollBars) {
            return false;
        }
        if (scrollCache.scrollBar == null) {
            scrollCache.scrollBar = new android.widget.ScrollBarDrawable();
            scrollCache.scrollBar.setState(getDrawableState());
            scrollCache.scrollBar.setCallback(this);
        }
        if (scrollBarsWouldDraw(scrollCache.scrollBar)) {
            if (invalidate) {
                postInvalidateOnAnimation();
            }
            if (scrollCache.state == ScrollabilityCache.OFF) {
                // AOSP: WindowManagerService's KEY_REPEAT_FIRST_DELAY.
                startDelay = Math.max(750, startDelay);
            }
            // Moves the fade start later if one was scheduled.
            final long fadeStartTime =
                    android.view.animation.AnimationUtils.currentAnimationTimeMillis() + startDelay;
            scrollCache.fadeStartTime = fadeStartTime;
            scrollCache.state = ScrollabilityCache.ON;
            if (mAttachInfo != null) {
                mAttachInfo.handler.removeCallbacks(scrollCache);
                mAttachInfo.handler.postAtTime(scrollCache, fadeStartTime);
            }
            return true;
        }
        return false;
    }
    /**
     * Whether an enabled scroll bar would draw anything: a thumb (the content is longer than the
     * view) or an always-drawn track. AOSP shows and fades bars that draw nothing too; skipping
     * them changes no pixel and spares the frames of the fade (an idle WebView, a short list).
     */
    private boolean scrollBarsWouldDraw(android.widget.ScrollBarDrawable bar) {
        return isVerticalScrollBarEnabled() && (bar.getAlwaysDrawVerticalTrack()
                        || computeVerticalScrollRange() > computeVerticalScrollExtent())
                || isHorizontalScrollBarEnabled() && (bar.getAlwaysDrawHorizontalTrack()
                        || computeHorizontalScrollRange() > computeHorizontalScrollExtent());
    }
    public void bringToFront() {
        if (mParent != null) {
            mParent.bringChildToFront(this);
        }
    }
    @Deprecated public void buildDrawingCache() {
        buildDrawingCache(false);
    }
    /**
     * Draws the view into its drawing cache bitmap (AOSP: its content at its size, scrolled,
     * over the cache background color). Drawn again on every call, as if always invalidated;
     * the bitmap is reused while the size stays. Density scaling never applies.
     */
    @Deprecated public void buildDrawingCache(boolean p0) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            destroyDrawingCache();
            return;
        }
        android.graphics.Bitmap cache = mDrawingCache;
        if (cache == null || cache.getWidth() != w || cache.getHeight() != h) {
            cache = android.graphics.Bitmap.createBitmap(getResources().getDisplayMetrics(), w, h,
                    android.graphics.Bitmap.Config.ARGB_8888);
            mDrawingCache = cache;
        }
        cache.eraseColor(mDrawingCacheBackgroundColor);
        final android.graphics.Canvas canvas = new android.graphics.Canvas(cache);
        canvas.translate(-mScrollX, -mScrollY);
        draw(canvas);
        canvas.setBitmap(null);
    }
    /**
     * Records the layer's content now (AOSP): a hardware layer's render node, brought up to
     * date; replay renders it into its kept image when the next frame draws it.
     */
    public void buildLayer() {
        if (mLayerType == LAYER_TYPE_NONE) {
            return;
        }
        if (mAttachInfo == null) {
            throw new IllegalStateException("This view must be attached to a window first");
        }
        if (getWidth() == 0 || getHeight() == 0) {
            return;
        }
        updateDisplayListIfDirty();
    }
    /**
     * AOSP: an explicit layout direction always resolves; an inherited one resolves only
     * through a parent that can resolve its own (a detached view can't).
     */
    public boolean canResolveLayoutDirection() {
        if (mRawLayoutDirection != LAYOUT_DIRECTION_INHERIT) {
            return true;
        }
        return mParent != null && mParent.canResolveLayoutDirection();
    }
    /** AOSP: as {@link #canResolveLayoutDirection()}, for the raw text alignment. */
    public boolean canResolveTextAlignment() {
        if (mTextAlignment != TEXT_ALIGNMENT_INHERIT) {
            return true;
        }
        return mParent != null && mParent.canResolveTextAlignment();
    }
    /** AOSP: as {@link #canResolveLayoutDirection()}, for the raw text direction. */
    public boolean canResolveTextDirection() {
        if (mRawTextDirection != TEXT_DIRECTION_INHERIT) {
            return true;
        }
        return mParent != null && mParent.canResolveTextDirection();
    }
    public boolean canScrollHorizontally(int p0) {
        final int offset = computeHorizontalScrollOffset();
        final int range = computeHorizontalScrollRange() - computeHorizontalScrollExtent();
        if (range == 0) return false;
        if (p0 < 0) {
            return offset > 0;
        } else {
            return offset < range - 1;
        }
    }
    public boolean canScrollVertically(int p0) {
        final int offset = computeVerticalScrollOffset();
        final int range = computeVerticalScrollRange() - computeVerticalScrollExtent();
        if (range == 0) return false;
        if (p0 < 0) {
            return offset > 0;
        } else {
            return offset < range - 1;
        }
    }
    /** No-op: no drag is ever in progress ({@link #startDragAndDrop} refuses to start one). */
    public final void cancelDragAndDrop() {
    }
    public boolean checkInputConnectionProxy(android.view.View p0) {
        throw new droiduin.NotImplemented("android.view.View#checkInputConnectionProxy(android.view.View)");
    }
    public void clearAnimation() {
        if (mCurrentAnimation != null) {
            mCurrentAnimation.detach();
        }
        mCurrentAnimation = null;
        invalidateParentCaches();
        invalidateInternal(true);
    }
    public void clearPendingCredentialRequest() {
        mPendingCredentialRequest = null;
        mPendingCredentialCallback = null;
    }
    public void clearViewTranslationCallback() {
        mViewTranslationCallback = null;
    }
    protected int computeHorizontalScrollExtent() {
        return getWidth();
    }
    protected int computeHorizontalScrollOffset() {
        return mScrollX;
    }
    protected int computeHorizontalScrollRange() {
        return getWidth();
    }
    public void computeScroll() {
    }
    public android.view.WindowInsets computeSystemWindowInsets(android.view.WindowInsets p0, android.graphics.Rect p1) {
        // AOSP: where the app lays its content out edge to edge, the window's decor leaves the
        // insets to it (PhoneWindow.sDefaultContentInsetsApplier).
        if ((mOptionalFitsSystemWindows || mFrameworkOptionalFitsSystemWindows)
                && mAttachInfo != null && (!mAttachInfo.contentFitsSystemWindows
                        || (getWindowSystemUiVisibility() & SYSTEM_UI_LAYOUT_FLAGS) != 0)) {
            p1.setEmpty();
            return p0;
        }
        android.graphics.Insets sys = p0.getSystemWindowInsets();
        p1.set(sys.left, sys.top, sys.right, sys.bottom);
        return p0.consumeSystemWindowInsets();
    }
    protected int computeVerticalScrollExtent() {
        return getHeight();
    }
    protected int computeVerticalScrollOffset() {
        return mScrollY;
    }
    protected int computeVerticalScrollRange() {
        return getHeight();
    }
    public android.view.accessibility.AccessibilityNodeInfo createAccessibilityNodeInfo() {
        android.view.accessibility.AccessibilityNodeProvider provider = getAccessibilityNodeProvider();
        if (provider != null) {
            return provider.createAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeProvider.HOST_VIEW_ID);
        }
        android.view.accessibility.AccessibilityNodeInfo info =
                new android.view.accessibility.AccessibilityNodeInfo(this);
        onInitializeAccessibilityNodeInfo(info);
        return info;
    }
    /**
     * AOSP: this view's items ({@link #onCreateContextMenu}, then its listener, with this
     * view's {@link #getContextMenuInfo}), then its ancestors'.
     */
    public void createContextMenu(android.view.ContextMenu menu) {
        final ContextMenu.ContextMenuInfo menuInfo = getContextMenuInfo();
        ((com.android.internal.view.menu.MenuBuilder) menu).setCurrentMenuInfo(menuInfo);
        onCreateContextMenu(menu);
        final ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnCreateContextMenuListener != null) {
            li.mOnCreateContextMenuListener.onCreateContextMenu(menu, this, menuInfo);
        }
        ((com.android.internal.view.menu.MenuBuilder) menu).setCurrentMenuInfo(null);
        if (mParent != null) {
            mParent.createContextMenu(menu);
        }
    }
    @Deprecated public void destroyDrawingCache() {
        mDrawingCache = null;
    }
    public android.view.WindowInsets dispatchApplyWindowInsets(android.view.WindowInsets p0) {
        mApplyingInsets = true;
        try {
            if (mOnApplyWindowInsetsListener != null) {
                return mOnApplyWindowInsetsListener.onApplyWindowInsets(this, p0);
            }
            return onApplyWindowInsets(p0);
        } finally {
            mApplyingInsets = false;
        }
    }
    public boolean dispatchCapturedPointerEvent(android.view.MotionEvent event) {
        if (!hasPointerCapture()) {
            return false;
        }
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnCapturedPointerListener != null
                && li.mOnCapturedPointerListener.onCapturedPointer(this, event)) {
            return true;
        }
        return onCapturedPointerEvent(event);
    }
    public void dispatchConfigurationChanged(android.content.res.Configuration p0) {
        onConfigurationChanged(p0);
    }
    public void dispatchCreateViewTranslationRequest(java.util.Map<android.view.autofill.AutofillId, long[]> p0, int[] p1, android.view.translation.TranslationCapability p2, java.util.List<android.view.translation.ViewTranslationRequest> p3) {
        throw new droiduin.NotImplemented("android.view.View#dispatchCreateViewTranslationRequest(java.util.Map,int[],android.view.translation.TranslationCapability,java.util.List)");
    }
    public void dispatchDisplayHint(int p0) {
        throw new droiduin.NotImplemented("android.view.View#dispatchDisplayHint(int)");
    }
    /** Drag and drop never starts on the desktop yet; the stored listener still gets first say. */
    public boolean dispatchDragEvent(android.view.DragEvent p0) {
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnDragListener != null && isEnabled()
                && li.mOnDragListener.onDrag(this, p0)) {
            return true;
        }
        return onDragEvent(p0);
    }
    public void dispatchDrawableHotspotChanged(float p0, float p1) {
        throw new droiduin.NotImplemented("android.view.View#dispatchDrawableHotspotChanged(float,float)");
    }
    public void dispatchFinishTemporaryDetach() {
        mTemporarilyDetached = false;
        onFinishTemporaryDetach();
    }
    public boolean dispatchKeyShortcutEvent(android.view.KeyEvent p0) {
        return onKeyShortcut(p0.getKeyCode(), p0);
    }
    public boolean dispatchNestedFling(float velocityX, float velocityY, boolean consumed) {
        if (isNestedScrollingEnabled() && mNestedScrollingParent != null) {
            return mNestedScrollingParent.onNestedFling(this, velocityX, velocityY, consumed);
        }
        return false;
    }
    public boolean dispatchNestedPreFling(float velocityX, float velocityY) {
        if (isNestedScrollingEnabled() && mNestedScrollingParent != null) {
            return mNestedScrollingParent.onNestedPreFling(this, velocityX, velocityY);
        }
        return false;
    }
    public boolean dispatchNestedPrePerformAccessibilityAction(int p0, android.os.Bundle p1) {
        return false;
    }
    /** AOSP: offers the parent that accepted the nested scroll a part of the scroll first. */
    public boolean dispatchNestedPreScroll(int dx, int dy, int[] consumed, int[] offsetInWindow) {
        if (isNestedScrollingEnabled() && mNestedScrollingParent != null) {
            if (dx != 0 || dy != 0) {
                int startX = 0;
                int startY = 0;
                if (offsetInWindow != null) {
                    getLocationInWindow(offsetInWindow);
                    startX = offsetInWindow[0];
                    startY = offsetInWindow[1];
                }
                if (consumed == null) {
                    if (mTempNestedScrollConsumed == null) {
                        mTempNestedScrollConsumed = new int[2];
                    }
                    consumed = mTempNestedScrollConsumed;
                }
                consumed[0] = 0;
                consumed[1] = 0;
                mNestedScrollingParent.onNestedPreScroll(this, dx, dy, consumed);
                if (offsetInWindow != null) {
                    getLocationInWindow(offsetInWindow);
                    offsetInWindow[0] -= startX;
                    offsetInWindow[1] -= startY;
                }
                return consumed[0] != 0 || consumed[1] != 0;
            } else if (offsetInWindow != null) {
                offsetInWindow[0] = 0;
                offsetInWindow[1] = 0;
            }
        }
        return false;
    }
    /** AOSP: reports a scroll step to the parent that accepted the nested scroll. */
    public boolean dispatchNestedScroll(int dxConsumed, int dyConsumed, int dxUnconsumed,
            int dyUnconsumed, int[] offsetInWindow) {
        if (isNestedScrollingEnabled() && mNestedScrollingParent != null) {
            if (dxConsumed != 0 || dyConsumed != 0 || dxUnconsumed != 0 || dyUnconsumed != 0) {
                int startX = 0;
                int startY = 0;
                if (offsetInWindow != null) {
                    getLocationInWindow(offsetInWindow);
                    startX = offsetInWindow[0];
                    startY = offsetInWindow[1];
                }
                mNestedScrollingParent.onNestedScroll(this, dxConsumed, dyConsumed,
                        dxUnconsumed, dyUnconsumed);
                if (offsetInWindow != null) {
                    getLocationInWindow(offsetInWindow);
                    offsetInWindow[0] -= startX;
                    offsetInWindow[1] -= startY;
                }
                return true;
            } else if (offsetInWindow != null) {
                offsetInWindow[0] = 0;
                offsetInWindow[1] = 0;
            }
        }
        return false;
    }
    public void dispatchPointerCaptureChanged(boolean hasCapture) {
        onPointerCaptureChange(hasCapture);
    }
    public boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent p0) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            return delegate.dispatchPopulateAccessibilityEvent(this, p0);
        }
        onPopulateAccessibilityEvent(p0);
        return false;
    }
    public void dispatchProvideAutofillStructure(android.view.ViewStructure structure,
            int flags) {
        structure.setAutofillId(getAutofillId());
        onProvideAutofillStructure(structure, flags);
        onProvideAutofillVirtualStructure(structure, flags);
    }
    public void dispatchProvideStructure(android.view.ViewStructure p0) {
        // No assist or content capture service asks for structures.
    }
    protected void dispatchRestoreInstanceState(android.util.SparseArray<android.os.Parcelable> p0) {
        if (mID != NO_ID) {
            android.os.Parcelable state = p0.get(mID);
            if (state != null) {
                mPrivateFlags &= ~PFLAG_SAVE_STATE_CALLED;
                onRestoreInstanceState(state);
                if ((mPrivateFlags & PFLAG_SAVE_STATE_CALLED) == 0) {
                    throw new IllegalStateException(
                            "Derived class did not call super.onRestoreInstanceState()");
                }
            }
        }
    }
    protected void dispatchSaveInstanceState(android.util.SparseArray<android.os.Parcelable> p0) {
        if (mID != NO_ID && mSaveEnabled) {
            mPrivateFlags &= ~PFLAG_SAVE_STATE_CALLED;
            android.os.Parcelable state = onSaveInstanceState();
            if ((mPrivateFlags & PFLAG_SAVE_STATE_CALLED) == 0) {
                throw new IllegalStateException(
                        "Derived class did not call super.onSaveInstanceState()");
            }
            if (state != null) {
                p0.put(mID, state);
            }
        }
    }
    /** As AOSP: a view searches itself; {@link ViewGroup} also searches its children. */
    public void dispatchScrollCaptureSearch(android.graphics.Rect localVisibleRect,
            android.graphics.Point windowOffset,
            java.util.function.Consumer<android.view.ScrollCaptureTarget> targets) {
        onScrollCaptureSearch(localVisibleRect, windowOffset, targets);
    }
    /**
     * AOSP: marks the view temporarily detached (a container is moving it), then
     * {@link #onStartTemporaryDetach}.
     */
    public void dispatchStartTemporaryDetach() {
        mTemporarilyDetached = true;
        onStartTemporaryDetach();
    }
    /** Tells the listener, with the public flags only (AOSP PUBLIC_STATUS_BAR_VISIBILITY_MASK). */
    @Deprecated public void dispatchSystemUiVisibilityChanged(int p0) {
        if (mOnSystemUiVisibilityChangeListener != null) {
            mOnSystemUiVisibilityChangeListener.onSystemUiVisibilityChange(p0 & 0x00003ff7);
        }
    }
    public boolean dispatchTrackballEvent(android.view.MotionEvent p0) {
        return onTrackballEvent(p0);
    }
    /** The focused view's last chance at an arrow key no view took: not taken (AOSP). */
    public boolean dispatchUnhandledMove(android.view.View p0, int p1) {
        return false;
    }
    protected void dispatchVisibilityChanged(android.view.View p0, int p1) {
        throw new droiduin.NotImplemented("android.view.View#dispatchVisibilityChanged(android.view.View,int)");
    }
    public void dispatchWindowInsetsAnimationEnd(android.view.WindowInsetsAnimation p0) {
        if (mWindowInsetsAnimationCallback != null) mWindowInsetsAnimationCallback.onEnd(p0);
    }
    public void dispatchWindowInsetsAnimationPrepare(android.view.WindowInsetsAnimation p0) {
        if (mWindowInsetsAnimationCallback != null) mWindowInsetsAnimationCallback.onPrepare(p0);
    }
    public android.view.WindowInsets dispatchWindowInsetsAnimationProgress(android.view.WindowInsets p0, java.util.List<android.view.WindowInsetsAnimation> p1) {
        return mWindowInsetsAnimationCallback != null
                ? mWindowInsetsAnimationCallback.onProgress(p0, p1) : p0;
    }
    public android.view.WindowInsetsAnimation.Bounds dispatchWindowInsetsAnimationStart(android.view.WindowInsetsAnimation p0, android.view.WindowInsetsAnimation.Bounds p1) {
        return mWindowInsetsAnimationCallback != null
                ? mWindowInsetsAnimationCallback.onStart(p0, p1) : p1;
    }
    @Deprecated public void dispatchWindowSystemUiVisiblityChanged(int p0) {
        onWindowSystemUiVisibilityChanged(p0);
    }
    public void dispatchWindowVisibilityChanged(int p0) {
        onWindowVisibilityChanged(p0);
    }
    /**
     * The dispatcher of this view's window (Activity or Dialog), null while detached. Walks to
     * the window root directly rather than through each {@code ViewGroup}.
     */
    public final android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcher() {
        ViewParent parent = getParent();
        while (parent instanceof View v) {
            parent = v.getParent();
        }
        return parent instanceof droiduin.view.ViewRoot root
                ? root.findOnBackInvokedDispatcherForChild(this, this) : null;
    }
    public void findViewsWithText(java.util.ArrayList<android.view.View> p0, CharSequence p1, int p2) {
        if (getAccessibilityNodeProvider() != null) {
            if ((p2 & FIND_VIEWS_WITH_ACCESSIBILITY_NODE_PROVIDERS) != 0) {
                p0.add(this);
            }
        } else if ((p2 & FIND_VIEWS_WITH_CONTENT_DESCRIPTION) != 0
                && (p1 != null && p1.length() > 0)) {
            CharSequence description = getContentDescription();
            if (description != null && description.length() > 0) {
                String searchedLowerCase = p1.toString().toLowerCase();
                String contentDescriptionLowerCase = description.toString().toLowerCase();
                if (contentDescriptionLowerCase.contains(searchedLowerCase)) {
                    p0.add(this);
                }
            }
        }
    }
    /**
     * AOSP: called directly (an app's override chain), goes through
     * {@link #dispatchApplyWindowInsets}; called from {@link #onApplyWindowInsets}, fits the
     * view to the insets ({@link #fitSystemWindowsInt}).
     */
    @Deprecated protected boolean fitSystemWindows(android.graphics.Rect p0) {
        if (!mApplyingInsets) {
            if (p0 == null) {
                // Null insets are consumed by definition.
                return false;
            }
            mFittingSystemWindows = true;
            try {
                return dispatchApplyWindowInsets(new WindowInsets.Builder()
                        .setSystemWindowInsets(android.graphics.Insets.of(p0)).build())
                        .isConsumed();
            } finally {
                mFittingSystemWindows = false;
            }
        }
        return fitSystemWindowsInt(p0);
    }

    /**
     * AOSP: a view that fits system windows takes the insets as its padding and consumes
     * them.
     */
    private boolean fitSystemWindowsInt(android.graphics.Rect insets) {
        if (!mFitsSystemWindows) {
            return false;
        }
        final android.graphics.Rect localInsets = new android.graphics.Rect();
        final WindowInsets inner = computeSystemWindowInsets(new WindowInsets.Builder()
                .setSystemWindowInsets(android.graphics.Insets.of(insets)).build(), localInsets);
        final android.graphics.Insets left = inner.getSystemWindowInsets();
        insets.set(left.left, left.top, left.right, left.bottom);
        applyInsets(localInsets);
        return inner.isSystemWindowInsetsConsumed();
    }

    /** AOSP: the insets become the view's padding. */
    private void applyInsets(android.graphics.Rect insets) {
        mUserPaddingStart = UNDEFINED_PADDING;
        mUserPaddingEnd = UNDEFINED_PADDING;
        internalSetPadding(insets.left, insets.top, insets.right, insets.bottom);
    }
    public void forceHasOverlappingRendering(boolean p0) {
        mForcedOverlappingRendering = p0;
    }
    /**
     * Removes what this view covers from {@code region} (window coordinates), as AOSP: its
     * bounds when it draws (widened for a shadow when raised), else its opaque background's.
     */
    public boolean gatherTransparentRegion(android.graphics.Region region) {
        if (region == null || mAttachInfo == null) {
            return true;
        }
        int[] loc = new int[2];
        getLocationInWindow(loc);
        if (!willNotDraw()) {
            int shadow = getZ() > 0 ? (int) getZ() : 0;
            region.op(loc[0] - shadow, loc[1] - shadow, loc[0] + getWidth() + shadow,
                    loc[1] + getHeight() + shadow * 3, android.graphics.Region.Op.DIFFERENCE);
        } else if (mBackground != null
                && mBackground.getOpacity() != android.graphics.PixelFormat.TRANSPARENT) {
            android.graphics.Rect b = mBackground.getBounds();
            region.op(loc[0] + b.left, loc[1] + b.top, loc[0] + b.right, loc[1] + b.bottom,
                    android.graphics.Region.Op.DIFFERENCE);
        }
        return true;
    }
    public void generateDisplayHash(String p0, android.graphics.Rect p1, java.util.concurrent.Executor p2, android.view.displayhash.DisplayHashResultCallback p3) {
        throw new droiduin.NotImplemented("android.view.View#generateDisplayHash(java.lang.String,android.graphics.Rect,java.util.concurrent.Executor,android.view.displayhash.DisplayHashResultCallback)");
    }
    public android.view.View.AccessibilityDelegate getAccessibilityDelegate() {
        return mAccessibility != null ? mAccessibility.delegate : null;
    }
    public int getAccessibilityLiveRegion() {
        return mAccessibility != null ? mAccessibility.liveRegion : ACCESSIBILITY_LIVE_REGION_NONE;
    }
    public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider() {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        return delegate != null ? delegate.getAccessibilityNodeProvider(this) : null;
    }
    public CharSequence getAccessibilityPaneTitle() {
        return mAccessibility != null ? mAccessibility.paneTitle : null;
    }
    public int getAccessibilityTraversalAfter() {
        return mAccessibility != null ? mAccessibility.traversalAfter : NO_ID;
    }
    public int getAccessibilityTraversalBefore() {
        return mAccessibility != null ? mAccessibility.traversalBefore : NO_ID;
    }
    public String getAllowedHandwritingDelegatePackageName() {
        return handwriting().delegatePackage;
    }
    public String getAllowedHandwritingDelegatorPackageName() {
        return handwriting().delegatorPackage;
    }
    public android.view.animation.Animation getAnimation() {
        return mCurrentAnimation;
    }
    public android.graphics.Matrix getAnimationMatrix() {
        return mAnimationMatrix;
    }
    public android.os.IBinder getApplicationWindowToken() {
        final droiduin.view.AttachInfo ai = mAttachInfo;
        if (ai == null) {
            return null;
        }
        return ai.panelParentWindowToken != null ? ai.panelParentWindowToken : ai.windowToken;
    }
    public int[] getAttributeResolutionStack(int p0) {
        throw new droiduin.NotImplemented("android.view.View#getAttributeResolutionStack(int)");
    }
    public java.util.Map<java.lang.Integer, java.lang.Integer> getAttributeSourceResourceMap() {
        throw new droiduin.NotImplemented("android.view.View#getAttributeSourceResourceMap()");
    }
    public String[] getAutofillHints() {
        return mAutofillHints;
    }
    public final android.view.autofill.AutofillId getAutofillId() {
        if (mAutofillId == null) {
            mAutofillId = new android.view.autofill.AutofillId(getAutofillViewId());
        }
        return mAutofillId;
    }

    /** AOSP hidden: this view's autofill id number, unique in the process. */
    private int getAutofillViewId() {
        if (mAutofillViewId == NO_ID) {
            synchronized (View.class) {
                if (sLastAutofillId == Integer.MAX_VALUE - 1) {
                    sLastAutofillId = Integer.MAX_VALUE / 2;
                }
                mAutofillViewId = ++sLastAutofillId;
            }
        }
        return mAutofillViewId;
    }
    public int getAutofillType() {
        return AUTOFILL_TYPE_NONE;
    }
    public android.view.autofill.AutofillValue getAutofillValue() {
        return null;
    }
    public android.graphics.BlendMode getBackgroundTintBlendMode() {
        throw new droiduin.NotImplemented("android.view.View#getBackgroundTintBlendMode()");
    }
    protected float getBottomFadingEdgeStrength() {
        return computeVerticalScrollOffset() + computeVerticalScrollExtent()
                < computeVerticalScrollRange() ? 1.0f : 0.0f;
    }
    protected int getBottomPaddingOffset() {
        return 0;
    }
    /** AOSP: 8 inches at the display's density by default (8 × densityDpi px). */
    public float getCameraDistance() {
        return mCameraDistance * mResources.getDisplayMetrics().densityDpi;
    }
    public android.graphics.Rect getClipBounds() {
        return mClipBounds != null ? new android.graphics.Rect(mClipBounds) : null;
    }
    public boolean getClipBounds(android.graphics.Rect p0) {
        if (mClipBounds != null) {
            p0.set(mClipBounds);
            return true;
        }
        return false;
    }
    public final boolean getClipToOutline() {
        return mClipToOutline;
    }
    public final android.view.contentcapture.ContentCaptureSession getContentCaptureSession() {
        return null; // content capture is off
    }
    public final int getContentSensitivity() {
        return mContentSensitivity;
    }
    protected android.view.ContextMenu.ContextMenuInfo getContextMenuInfo() {
        return null;
    }
    public final boolean getDefaultFocusHighlightEnabled() {
        return mDefaultFocusHighlight;
    }
    public android.view.Display getDisplay() {
        return mAttachInfo != null ? mAttachInfo.display : null;
    }
    @Deprecated public android.graphics.Bitmap getDrawingCache() {
        return getDrawingCache(false);
    }
    /** AOSP: built first when the cache is enabled; else the last one built, or null. */
    @Deprecated public android.graphics.Bitmap getDrawingCache(boolean p0) {
        if (mWillNotCacheDrawing) {
            return null;
        }
        if (mDrawingCacheEnabled) {
            buildDrawingCache(p0);
        }
        return mDrawingCache;
    }
    @Deprecated public int getDrawingCacheBackgroundColor() {
        return mDrawingCacheBackgroundColor;
    }
    @Deprecated public int getDrawingCacheQuality() {
        return mDrawingCacheQuality;
    }
    public int getExplicitStyle() {
        throw new droiduin.NotImplemented("android.view.View#getExplicitStyle()");
    }
    public boolean getFilterTouchesWhenObscured() {
        throw new droiduin.NotImplemented("android.view.View#getFilterTouchesWhenObscured()");
    }
    public boolean getFitsSystemWindows() {
        return mFitsSystemWindows;
    }
    public java.util.ArrayList<android.view.View> getFocusables(int direction) {
        java.util.ArrayList<View> result = new java.util.ArrayList<>(24);
        addFocusables(result, direction);
        return result;
    }
    public int getForegroundGravity() {
        return mForegroundGravity;
    }
    public android.graphics.BlendMode getForegroundTintBlendMode() {
        return mForegroundTintBlendMode;
    }
    public android.content.res.ColorStateList getForegroundTintList() {
        return mForegroundTint;
    }
    public android.graphics.PorterDuff.Mode getForegroundTintMode() {
        return mForegroundTintBlendMode != null
                ? android.graphics.drawable.Drawable.porterDuff(mForegroundTintBlendMode) : null;
    }
    public float getFrameContentVelocity() {
        return Math.max(mFrameContentVelocity, 0f);
    }
    /**
     * As AOSP: this view's bounds in window coordinates, cut by its ancestors as their
     * {@code getChildVisibleRect} says (a group's bounds cut only when its parent clips its
     * children, then its padding and clip bounds).
     */
    public boolean getGlobalVisibleRect(android.graphics.Rect p0, android.graphics.Point p1) {
        final int width = mRight - mLeft;
        final int height = mBottom - mTop;
        if (width > 0 && height > 0) {
            p0.set(0, 0, width, height);
            if (p1 != null) {
                p1.set(-mScrollX, -mScrollY);
            }
            return mParent == null || mParent.getChildVisibleRect(this, p0, p1);
        }
        return false;
    }
    public final boolean getGlobalVisibleRect(android.graphics.Rect p0) {
        return getGlobalVisibleRect(p0, null);
    }
    public float getHandwritingBoundsOffsetBottom() {
        return handwriting().bottom;
    }
    public float getHandwritingBoundsOffsetLeft() {
        return handwriting().left;
    }
    public float getHandwritingBoundsOffsetRight() {
        return handwriting().right;
    }
    public float getHandwritingBoundsOffsetTop() {
        return handwriting().top;
    }
    public int getHandwritingDelegateFlags() {
        return handwriting().delegateFlags;
    }
    public Runnable getHandwritingDelegatorCallback() {
        return handwriting().delegatorCallback;
    }
    public final boolean getHasOverlappingRendering() {
        return mForcedOverlappingRendering != null ? mForcedOverlappingRendering
                : hasOverlappingRendering();
    }
    public int getHorizontalFadingEdgeLength() {
        return mHorizontalFadingEdge && mScrollCache != null ? mScrollCache.fadingEdgeLength : 0;
    }
    protected int getHorizontalScrollbarHeight() {
        final ScrollabilityCache cache = mScrollCache;
        if (cache == null || cache.scrollBar == null) {
            return 0;
        }
        final int size = cache.scrollBar.getSize(false);
        return size <= 0 ? cache.scrollBarSize : size;
    }
    public android.graphics.drawable.Drawable getHorizontalScrollbarThumbDrawable() {
        return mScrollCache != null && mScrollCache.scrollBar != null
                ? mScrollCache.scrollBar.getHorizontalThumbDrawable() : null;
    }
    public android.graphics.drawable.Drawable getHorizontalScrollbarTrackDrawable() {
        return mScrollCache != null && mScrollCache.scrollBar != null
                ? mScrollCache.scrollBar.getHorizontalTrackDrawable() : null;
    }
    public int getImportantForAccessibility() {
        return mAccessibility != null ? mAccessibility.importantForAccessibility
                : IMPORTANT_FOR_ACCESSIBILITY_AUTO;
    }
    public int getImportantForAutofill() {
        return mImportantForAutofill;
    }
    public int getImportantForContentCapture() {
        return mImportantForContentCapture;
    }
    public boolean getKeepScreenOn() {
        return mKeepScreenOn;
    }
    public int getLabelFor() {
        return mAccessibility != null ? mAccessibility.labelFor : NO_ID;
    }
    public int getLayerType() {
        return mLayerType;
    }
    protected float getLeftFadingEdgeStrength() {
        return computeHorizontalScrollOffset() > 0 ? 1.0f : 0.0f;
    }
    protected int getLeftPaddingOffset() {
        return 0;
    }
    public final boolean getLocalVisibleRect(android.graphics.Rect p0) {
        android.graphics.Point offset = new android.graphics.Point();
        if (getGlobalVisibleRect(p0, offset)) {
            p0.offset(-offset.x, -offset.y);
            return true;
        }
        return false;
    }
    /** AOSP: the location in the window plus the window's surface insets (its shadow room). */
    public void getLocationInSurface(int[] p0) {
        getLocationInWindow(p0);
        // ponytail: sub-window attributes only; Activity windows keep theirs private in
        // ViewRoot (0 unless a dialog-themed Activity sets an elevation).
        final WindowManager.LayoutParams attrs = mAttachInfo != null
                ? mAttachInfo.root.getWindowParams() : null;
        if (attrs != null) {
            p0[0] += attrs.surfaceInsets.left;
            p0[1] += attrs.surfaceInsets.top;
        }
    }
    /** The transform, as the render node applies it (AOSP), 3D rotations included. */
    public android.graphics.Matrix getMatrix() {
        if (mMatrix == null) {
            mMatrix = new android.graphics.Matrix();
        }
        mRenderNode.getMatrix(mMatrix);
        return mMatrix;
    }
    /** Hidden AOSP: the inverse of {@link #getMatrix()}, in a cached instance. */
    @droiduin.Internal
    public final android.graphics.Matrix getInverseMatrix() {
        if (mInverseMatrix == null) {
            mInverseMatrix = new android.graphics.Matrix();
        }
        mRenderNode.getInverseMatrix(mInverseMatrix);
        return mInverseMatrix;
    }
    public int getNextClusterForwardId() {
        return mNextClusterForwardId;
    }
    public int getNextFocusDownId() {
        return mNextFocusDownId;
    }
    public int getNextFocusForwardId() {
        return mNextFocusForwardId;
    }
    public int getNextFocusLeftId() {
        return mNextFocusLeftId;
    }
    public int getNextFocusRightId() {
        return mNextFocusRightId;
    }
    public int getNextFocusUpId() {
        return mNextFocusUpId;
    }
    public int getOutlineAmbientShadowColor() {
        return mAmbientShadowColor;
    }
    public android.view.ViewOutlineProvider getOutlineProvider() {
        return mOutlineProvider;
    }
    public int getOutlineSpotShadowColor() {
        return mSpotShadowColor;
    }
    public int getOverScrollMode() {
        return mOverScrollMode;
    }
    /** Created by {@link #getOverlay}; drawn after the content, under the foreground. */
    ViewOverlay mOverlay;

    public android.view.ViewOverlay getOverlay() {
        if (mOverlay == null) {
            mOverlay = new ViewOverlay(mContext, this);
        }
        return mOverlay;
    }

    /** Draws a non-empty overlay over the content (AOSP: after dispatchDraw, before the foreground). */
    final void drawOverlay(Canvas canvas) {
        final ViewOverlay overlay = mOverlay;
        if (overlay != null && !overlay.isEmpty()) {
            overlay.getOverlayView().dispatchDraw(canvas);
        }
    }
    public android.view.ViewParent getParentForAccessibility() {
        return ViewAccessibility.parentForAccessibility(this);
    }
    public final android.os.OutcomeReceiver<android.credentials.GetCredentialResponse, android.credentials.GetCredentialException> getPendingCredentialCallback() {
        return mPendingCredentialCallback;
    }
    public final android.credentials.GetCredentialRequest getPendingCredentialRequest() {
        return mPendingCredentialRequest;
    }
    public float getPivotX() {
        return mPivotExplicit ? mPivotX : (mRight - mLeft) / 2f;
    }
    public float getPivotY() {
        return mPivotExplicit ? mPivotY : (mBottom - mTop) / 2f;
    }
    public android.view.PointerIcon getPointerIcon() {
        return mPointerIcon;
    }
    public final java.util.List<android.graphics.Rect> getPreferKeepClearRects() {
        return mKeepClear.rects();
    }
    public String[] getReceiveContentMimeTypes() {
        return mReceiveContentMimeTypes;
    }
    public float getRequestedFrameRate() {
        return mRequestedFrameRate;
    }
    public final boolean getRevealOnFocusHint() {
        return mRevealOnFocusHint;
    }
    protected float getRightFadingEdgeStrength() {
        return computeHorizontalScrollOffset() + computeHorizontalScrollExtent()
                < computeHorizontalScrollRange() ? 1.0f : 0.0f;
    }
    protected int getRightPaddingOffset() {
        return 0;
    }
    /** The window's root (its {@link ViewRootImpl}) while attached, else null, as AOSP's. */
    public android.view.AttachedSurfaceControl getRootSurfaceControl() {
        return mAttachInfo != null ? mAttachInfo.root : null;
    }
    /** Hidden AOSP: the attached window's {@link ViewRootImpl}, else null. */
    @droiduin.Internal
    public ViewRootImpl getViewRootImpl() {
        return mAttachInfo != null ? mAttachInfo.root : null;
    }
    public android.view.WindowInsets getRootWindowInsets() {
        if (mAttachInfo == null) {
            return null;
        }
        View root = getRootView();
        return WindowInsets.forFrame(root.getWidth(), root.getHeight());
    }
    public float getRotationX() {
        return mRotationX;
    }
    public float getRotationY() {
        return mRotationY;
    }
    public int getScrollBarDefaultDelayBeforeFade() {
        return mScrollCache == null ? ViewConfiguration.getScrollDefaultDelay()
                : mScrollCache.scrollBarDefaultDelayBeforeFade;
    }
    public int getScrollBarFadeDuration() {
        return mScrollCache == null ? ViewConfiguration.getScrollBarFadeDuration()
                : mScrollCache.scrollBarFadeDuration;
    }
    /** The scroll bar width (stored only: scroll bars are not drawn), by default the system's. */
    public int getScrollBarSize() {
        return mScrollCache == null ? ViewConfiguration.get(mContext).getScaledScrollBarSize()
                : mScrollCache.scrollBarSize;
    }
    public int getScrollBarStyle() {
        return mScrollBarStyle;
    }
    public int getScrollCaptureHint() {
        return mScrollCaptureHint;
    }
    public int getScrollIndicators() {
        return mScrollIndicators;
    }
    public int getSolidColor() {
        return 0;
    }
    public int getSourceLayoutResId() {
        throw new droiduin.NotImplemented("android.view.View#getSourceLayoutResId()");
    }
    public final CharSequence getStateDescription() {
        return mStateDescription;
    }
    public android.animation.StateListAnimator getStateListAnimator() {
        return mStateListAnimator;
    }
    public CharSequence getSupplementalDescription() {
        throw new droiduin.NotImplemented("android.view.View#getSupplementalDescription()");
    }
    public java.util.List<android.graphics.Rect> getSystemGestureExclusionRects() {
        return mGestureExclusion.rects();
    }
    @Deprecated public int getSystemUiVisibility() {
        return mSystemUiVisibility;
    }
    public CharSequence getTooltipText() {
        return mTooltipText;
    }
    protected float getTopFadingEdgeStrength() {
        return computeVerticalScrollOffset() > 0 ? 1.0f : 0.0f;
    }
    protected int getTopPaddingOffset() {
        return 0;
    }
    public android.view.TouchDelegate getTouchDelegate() {
        return mTouchDelegate;
    }
    public java.util.ArrayList<android.view.View> getTouchables() {
        java.util.ArrayList<View> result = new java.util.ArrayList<>();
        addTouchables(result);
        return result;
    }
    /** A second alpha that transitions set, multiplied into {@link #getAlpha} when drawing. */
    public float getTransitionAlpha() {
        return mTransitionAlpha;
    }
    public String getTransitionName() {
        return mTransitionName;
    }
    /** AOSP returns the RenderNode's id; ours is a per-process counter, unique the same way. */
    public long getUniqueDrawingId() {
        if (mUniqueDrawingId == 0) {
            mUniqueDrawingId = sNextDrawingId.incrementAndGet();
        }
        return mUniqueDrawingId;
    }
    public int getVerticalFadingEdgeLength() {
        return mVerticalFadingEdge && mScrollCache != null ? mScrollCache.fadingEdgeLength : 0;
    }
    public int getVerticalScrollbarPosition() {
        return mVerticalScrollbarPosition;
    }
    public android.graphics.drawable.Drawable getVerticalScrollbarThumbDrawable() {
        return mScrollCache != null && mScrollCache.scrollBar != null
                ? mScrollCache.scrollBar.getVerticalThumbDrawable() : null;
    }
    public android.graphics.drawable.Drawable getVerticalScrollbarTrackDrawable() {
        return mScrollCache != null && mScrollCache.scrollBar != null
                ? mScrollCache.scrollBar.getVerticalTrackDrawable() : null;
    }
    public int getVerticalScrollbarWidth() {
        final ScrollabilityCache cache = mScrollCache;
        if (cache == null || cache.scrollBar == null) {
            return 0;
        }
        final int size = cache.scrollBar.getSize(true);
        return size <= 0 ? cache.scrollBarSize : size;
    }
    public android.view.translation.ViewTranslationResponse getViewTranslationResponse() {
        throw new droiduin.NotImplemented("android.view.View#getViewTranslationResponse()");
    }
    /** The window's id while attached (AOSP: null when detached). */
    public android.view.WindowId getWindowId() {
        return mAttachInfo != null ? WindowId.of(mAttachInfo) : null;
    }
    /**
     * As AOSP: the window's controller once attached, else the parent's (a parent
     * {@link ViewRootImpl} answers between {@code WindowManager.addView} and the first
     * traversal); null for a view in no window.
     */
    public android.view.WindowInsetsController getWindowInsetsController() {
        if (mAttachInfo != null) {
            return mAttachInfo.root.getInsetsController();
        }
        if (mParent instanceof View parent) {
            return parent.getWindowInsetsController();
        }
        if (mParent instanceof ViewRootImpl root) {
            return root.getInsetsController();
        }
        return null;
    }
    /**
     * As AOSP: the system UI flags the window's visible views ask for, without the ones it
     * disables, plus those its translucent bar flags imply (collected by the window's root).
     */
    @Deprecated public int getWindowSystemUiVisibility() {
        return mAttachInfo != null ? mAttachInfo.systemUiVisibility : 0;
    }
    public android.os.IBinder getWindowToken() {
        return mAttachInfo != null ? mAttachInfo.windowToken : null;
    }
    public int getWindowVisibility() {
        return mAttachInfo != null ? mAttachInfo.windowVisibility : GONE;
    }
    public void getWindowVisibleDisplayFrame(android.graphics.Rect p0) {
        // The Activity window is the display: its bounds, in screen coordinates (those of
        // getLocationOnScreen) as in AOSP, whatever window this view is in.
        final droiduin.view.AttachInfo ai = mAttachInfo;
        if (ai == null) {
            final android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            p0.set(0, 0, dm.widthPixels, dm.heightPixels);
            return;
        }
        droiduin.view.ViewRoot top = ai.root;
        while (top.getParentRoot() != null) {
            top = top.getParentRoot();
        }
        p0.set(0, 0, top.getWidth(), top.getHeight());
    }
    /** Focusability is never "auto" here, so explicit and plain focusability agree. */
    public boolean hasExplicitFocusable() {
        return hasFocusable();
    }
    public boolean hasNestedScrollingParent() {
        return mNestedScrollingParent != null;
    }
    public boolean hasOverlappingRendering() {
        return true;
    }
    /** The window's pointer capture (granted asynchronously to a focused window). */
    public boolean hasPointerCapture() {
        final droiduin.view.AttachInfo ai = mAttachInfo;
        return ai != null && ai.root.hasPointerCapture();
    }
    public boolean hasTransientState() {
        return mTransientStateCount > 0;
    }
    /** Rebuilds the outline from the provider before the next draw. */
    public void invalidateOutline() {
        mOutlineDirty = true;
        invalidateViewProperty();
    }
    public boolean isAccessibilityDataSensitive() {
        return mAccessibility != null
                && mAccessibility.dataSensitive == ACCESSIBILITY_DATA_SENSITIVE_YES;
    }
    public boolean isAccessibilityFocused() {
        return false; // no accessibility service focuses views
    }
    public boolean isAccessibilityHeading() {
        return mAccessibility != null && mAccessibility.heading;
    }
    public boolean isAutoHandwritingEnabled() {
        throw new droiduin.NotImplemented("android.view.View#isAutoHandwritingEnabled()");
    }
    /** As AOSP without its sensitive-autofill-hint check for AUTO (screen sharing hides nothing here). */
    public final boolean isContentSensitive() {
        return mContentSensitivity == CONTENT_SENSITIVITY_SENSITIVE;
    }
    public boolean isCredential() {
        return mIsCredential;
    }
    /** Invalidated (or laid out again) since it last drew. */
    /** AOSP: invalidated (or a descendant was) and not drawn since. */
    public boolean isDirty() {
        return (mPrivateFlags & PFLAG_DIRTY_MASK) != 0;
    }

    /** Hidden AOSP: whether the resolved layout direction is RTL (never, here). */
    @droiduin.Internal
    public boolean isLayoutRtl() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
    }

    /**
     * Hidden AOSP hook: the view's drawables take {@code layoutDirection}; called once the
     * direction is resolved, at the first measure after attach.
     */
    @droiduin.Internal
    public void onResolveDrawables(int layoutDirection) {
    }

    /** Hidden AOSP: the parent records again (a property it applies changed). */
    @droiduin.Internal
    protected void invalidateParentIfNeeded() {
        if (isHardwareAccelerated() && mParent instanceof View) {
            ((View) mParent).invalidateInternal(true);
        }
    }

    /**
     * Hidden AOSP: whether the window has a listener fitting the content to its insets: the
     * default one of a window whose decor fits system windows ({@code PhoneWindow}).
     */
    @droiduin.Internal
    public boolean hasContentOnApplyWindowInsetsListener() {
        return mAttachInfo != null && mAttachInfo.contentFitsSystemWindows;
    }

    /**
     * Hidden AOSP: system UI flags the window disables ({@link #getWindowSystemUiVisibility}
     * leaves them out).
     */
    @droiduin.Internal
    public void setDisabledSystemUiVisibility(int flags) {
        if (mAttachInfo != null && mAttachInfo.disabledSystemUiVisibility != flags) {
            mAttachInfo.disabledSystemUiVisibility = flags;
            if (mParent != null) {
                mParent.recomputeViewAttributes(this);
            }
        }
    }
    @Deprecated public boolean isDrawingCacheEnabled() {
        return mDrawingCacheEnabled;
    }
    public final boolean isFocusedByDefault() {
        return mFocusedByDefault;
    }
    public boolean isForceDarkAllowed() {
        return mForceDarkAllowed;
    }
    public boolean isHandwritingDelegate() {
        return handwriting().isDelegate;
    }
    public boolean isHapticFeedbackEnabled() {
        return mHapticFeedbackEnabled;
    }
    /**
     * True once attached: windows always render through Skia (GPU, or the same recorded path
     * in software), with the hardware-only features (outlines, shadows, render nodes).
     */
    public boolean isHardwareAccelerated() {
        return mAttachInfo != null;
    }
    public boolean isHorizontalFadingEdgeEnabled() {
        return mHorizontalFadingEdge;
    }
    public boolean isHorizontalScrollBarEnabled() {
        return mHorizontalScrollBar;
    }
    /**
     * Hidden AOSP {@code includeForAccessibility()}: whether this view is a node of the
     * accessibility tree: important for accessibility, or any view when the request asks for
     * views not important for accessibility too ({@code uiautomator dump}, not compressed).
     */
    @droiduin.Internal
    public boolean includeForAccessibility() {
        if (mAttachInfo == null) {
            return false;
        }
        return mAttachInfo.includeNotImportantViews || isImportantForAccessibility();
    }

    public boolean isImportantForAccessibility() {
        return ViewAccessibility.isImportant(this);
    }
    public final boolean isImportantForAutofill() {
        // AOSP: a parent excluding its descendants hides this view.
        ViewParent parent = mParent;
        while (parent instanceof View v) {
            int p = v.getImportantForAutofill();
            if (p == IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    || p == IMPORTANT_FOR_AUTOFILL_YES_EXCLUDE_DESCENDANTS) {
                return false;
            }
            parent = parent.getParent();
        }
        int importance = getImportantForAutofill();
        if (importance == IMPORTANT_FOR_AUTOFILL_YES_EXCLUDE_DESCENDANTS
                || importance == IMPORTANT_FOR_AUTOFILL_YES) {
            return true;
        }
        if (importance != IMPORTANT_FOR_AUTOFILL_AUTO) {
            return false;
        }
        // AUTO: a view with a resource id of the app's own, or autofill hints, is important.
        int id = mID;
        if (id != NO_ID && !isViewIdGenerated(id)) {
            try {
                android.content.res.Resources res = getResources();
                String entry = res.getResourceEntryName(id);
                String pkg = res.getResourcePackageName(id);
                if (entry != null && pkg != null && pkg.equals(mContext.getPackageName())) {
                    return true;
                }
            } catch (android.content.res.Resources.NotFoundException e) {
                // not a resource id
            }
        }
        return getAutofillHints() != null;
    }

    /** AOSP: ids from {@link #generateViewId} have no package byte. */
    private static boolean isViewIdGenerated(int id) {
        return (id & 0xFF000000) == 0 && (id & 0x00FFFFFF) != 0;
    }
    public final boolean isImportantForContentCapture() {
        return false; // content capture is off
    }
    public boolean isInEditMode() {
        return false;
    }
    public final boolean isKeyboardNavigationCluster() {
        return mKeyboardNavigationCluster;
    }
    public boolean isNestedScrollingEnabled() {
        return mNestedScrollingEnabled;
    }
    public boolean isOpaque() {
        return false;
    }
    protected boolean isPaddingOffsetRequired() {
        return false;
    }

    /** Where the vertical fading edges start and how far they span (AOSP). */
    int getFadeTop(boolean offsetRequired) {
        int top = mPaddingTop;
        if (offsetRequired) {
            top += getTopPaddingOffset();
        }
        return top;
    }

    int getFadeHeight(boolean offsetRequired) {
        int padding = mPaddingTop;
        if (offsetRequired) {
            padding += getTopPaddingOffset();
        }
        return mBottom - mTop - mPaddingBottom - padding;
    }
    public boolean isPivotSet() {
        return mPivotExplicit;
    }
    public final boolean isPreferKeepClear() {
        return mKeepClear.whole;
    }
    public boolean isSaveEnabled() {
        return mSaveEnabled;
    }
    public boolean isSaveFromParentEnabled() {
        return mSaveFromParentEnabled;
    }
    public boolean isScreenReaderFocusable() {
        return mAccessibility != null && mAccessibility.screenReaderFocusable;
    }
    public boolean isScrollContainer() {
        return mScrollContainer;
    }
    public boolean isScrollbarFadingEnabled() {
        return mScrollCache != null && mScrollCache.fadeScrollBars;
    }
    public final boolean isShowingLayoutBounds() {
        return false;
    }
    public boolean isSoundEffectsEnabled() {
        return mSoundEffectsEnabled;
    }
    public final boolean isTemporarilyDetached() {
        return mTemporarilyDetached;
    }
    /**
     * AOSP resolves text alignment on attach/measure and leaves an inherited value unresolved
     * while it can't be; ours resolves on read, so it is resolved exactly when it can be.
     */
    public boolean isTextAlignmentResolved() {
        return canResolveTextAlignment();
    }
    /** As {@link #isTextAlignmentResolved()}, for the text direction. */
    public boolean isTextDirectionResolved() {
        return canResolveTextDirection();
    }
    public boolean isVerticalFadingEdgeEnabled() {
        return mVerticalFadingEdge;
    }
    public boolean isVerticalScrollBarEnabled() {
        return mVerticalScrollBar;
    }
    public boolean isVisibleToUserForAutofill(int virtualId) {
        return isShown();
    }
    // ponytail: no cluster navigation yet (FocusFinder lacks it), so the search ends at the
    // top of the view tree with no cluster; walk the tree's clusters there when it lands.
    public android.view.View keyboardNavigationClusterSearch(android.view.View currentCluster, int direction) {
        if (isKeyboardNavigationCluster()) {
            currentCluster = this;
        }
        return mParent instanceof View parent
                ? parent.keyboardNavigationClusterSearch(currentCluster, direction) : null;
    }
    protected void onAnimationEnd() {
        mPrivateFlags &= ~PFLAG_ANIMATION_STARTED;
    }
    protected void onAnimationStart() {
        mPrivateFlags |= PFLAG_ANIMATION_STARTED;
    }
    /**
     * AOSP: a view that fits system windows takes the insets as its padding and consumes them,
     * through {@link #fitSystemWindows}, which apps override. The views inside it then keep the
     * padding they have, even those that ask to fit system windows too.
     */
    public android.view.WindowInsets onApplyWindowInsets(android.view.WindowInsets p0) {
        if (mFrameworkOptionalFitsSystemWindows && mFitsSystemWindows) {
            final android.graphics.Rect localInsets = new android.graphics.Rect();
            final WindowInsets result = computeSystemWindowInsets(p0, localInsets);
            applyInsets(localInsets);
            return result;
        }
        final android.graphics.Insets sys = p0.getSystemWindowInsets();
        final android.graphics.Rect rect =
                new android.graphics.Rect(sys.left, sys.top, sys.right, sys.bottom);
        if (mFittingSystemWindows ? fitSystemWindowsInt(rect) : fitSystemWindows(rect)) {
            return p0.consumeSystemWindowInsets();
        }
        return p0;
    }
    public void onCancelPendingInputEvents() {
        throw new droiduin.NotImplemented("android.view.View#onCancelPendingInputEvents()");
    }
    public boolean onCapturedPointerEvent(android.view.MotionEvent event) {
        return false;
    }
    public boolean onCheckIsTextEditor() {
        return false;
    }
    protected void onConfigurationChanged(android.content.res.Configuration p0) {
    }
    protected void onCreateContextMenu(android.view.ContextMenu menu) {
    }
    public android.view.inputmethod.InputConnection onCreateInputConnection(android.view.inputmethod.EditorInfo p0) {
        return null;
    }
    public void onCreateViewTranslationRequest(int[] p0, java.util.function.Consumer<android.view.translation.ViewTranslationRequest> p1) {
        throw new droiduin.NotImplemented("android.view.View#onCreateViewTranslationRequest(int[],java.util.function.Consumer)");
    }
    public void onCreateVirtualViewTranslationRequests(long[] p0, int[] p1, java.util.function.Consumer<android.view.translation.ViewTranslationRequest> p2) {
        throw new droiduin.NotImplemented("android.view.View#onCreateVirtualViewTranslationRequests(long[],int[],java.util.function.Consumer)");
    }
    protected void onDisplayHint(int p0) {
        throw new droiduin.NotImplemented("android.view.View#onDisplayHint(int)");
    }
    public boolean onDragEvent(android.view.DragEvent p0) {
        return false;
    }
    /**
     * Draws the scroll bars while they show (AOSP): opaque, or fading (and drawn again each
     * frame until faded out), from the {@code computeScroll*} range, offset and extent.
     */
    protected final void onDrawScrollBars(android.graphics.Canvas canvas) {
        final ScrollabilityCache cache = mScrollCache;
        if (cache == null || cache.state == ScrollabilityCache.OFF || cache.scrollBar == null) {
            return;
        }
        boolean invalidate = false;
        if (cache.state == ScrollabilityCache.FADING) {
            final int alpha = cache.fadeAlpha();
            if (alpha < 0) {
                cache.state = ScrollabilityCache.OFF;
            } else {
                cache.scrollBar.mutate().setAlpha(alpha);
            }
            // Fading scroll bars draw again next frame.
            invalidate = true;
        } else {
            // On, maybe after a fade: opaque again.
            cache.scrollBar.mutate().setAlpha(255);
        }
        final boolean drawHorizontalScrollBar = isHorizontalScrollBarEnabled();
        final boolean drawVerticalScrollBar = isVerticalScrollBarEnabled()
                && !isVerticalScrollBarHidden();
        final android.widget.ScrollBarDrawable scrollBar = cache.scrollBar;
        final Rect bounds = cache.mScrollBarBounds;
        if (drawHorizontalScrollBar) {
            scrollBar.setParameters(computeHorizontalScrollRange(),
                    computeHorizontalScrollOffset(), computeHorizontalScrollExtent(), false);
            getHorizontalScrollBarBounds(bounds);
            onDrawHorizontalScrollBar(canvas, scrollBar, bounds.left, bounds.top, bounds.right,
                    bounds.bottom);
        }
        if (drawVerticalScrollBar) {
            scrollBar.setParameters(computeVerticalScrollRange(), computeVerticalScrollOffset(),
                    computeVerticalScrollExtent(), true);
            getVerticalScrollBarBounds(bounds);
            onDrawVerticalScrollBar(canvas, scrollBar, bounds.left, bounds.top, bounds.right,
                    bounds.bottom);
        }
        if (invalidate && (drawHorizontalScrollBar || drawVerticalScrollBar)) {
            invalidateInternal(true);
        }
    }

    /** Hidden AOSP hook: hides the vertical scroll bar (a list's fast scroller). */
    @droiduin.Internal
    protected boolean isVerticalScrollBarHidden() {
        return false;
    }

    /** Hidden AOSP hooks drawing each scroll bar. */
    @droiduin.Internal
    protected void onDrawHorizontalScrollBar(Canvas canvas,
            android.graphics.drawable.Drawable scrollBar, int l, int t, int r, int b) {
        scrollBar.setBounds(l, t, r, b);
        scrollBar.draw(canvas);
    }

    @droiduin.Internal
    protected void onDrawVerticalScrollBar(Canvas canvas,
            android.graphics.drawable.Drawable scrollBar, int l, int t, int r, int b) {
        scrollBar.setBounds(l, t, r, b);
        scrollBar.draw(canvas);
    }

    /** AOSP {@code getHorizontalScrollBarBounds}: along the bottom, inside the padding. */
    private void getHorizontalScrollBarBounds(Rect bounds) {
        final int inside = isScrollBarOutside() ? 0 : ~0;
        final boolean drawVerticalScrollBar = isVerticalScrollBarEnabled()
                && !isVerticalScrollBarHidden();
        final int size = getHorizontalScrollbarHeight();
        final int verticalScrollBarGap = drawVerticalScrollBar ? getVerticalScrollbarWidth() : 0;
        final int width = mRight - mLeft;
        final int height = mBottom - mTop;
        bounds.top = mScrollY + height - size - (mPaddingBottom & inside);
        bounds.left = mScrollX + (mPaddingLeft & inside);
        bounds.right = mScrollX + width - (mPaddingRight & inside) - verticalScrollBarGap;
        bounds.bottom = bounds.top + size;
    }

    /** AOSP {@code getStraightVerticalScrollBarBounds}: along the right edge (LTR). */
    private void getVerticalScrollBarBounds(Rect bounds) {
        final int inside = isScrollBarOutside() ? 0 : ~0;
        final int size = getVerticalScrollbarWidth();
        final int width = mRight - mLeft;
        final int height = mBottom - mTop;
        if (mVerticalScrollbarPosition == SCROLLBAR_POSITION_LEFT) {
            bounds.left = mScrollX + (mPaddingLeft & inside);
        } else {
            bounds.left = mScrollX + width - size - (mPaddingRight & inside);
        }
        bounds.top = mScrollY + (mPaddingTop & inside);
        bounds.right = bounds.left + size;
        bounds.bottom = mScrollY + height - (mPaddingBottom & inside);
    }

    /** The scroll bar style is outside the padding ({@code SCROLLBARS_OUTSIDE_MASK}). */
    private boolean isScrollBarOutside() {
        return (mScrollBarStyle & 0x02000000) != 0;
    }
    public void onFinishTemporaryDetach() {
    }
    public void onInitializeAccessibilityEvent(android.view.accessibility.AccessibilityEvent p0) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            delegate.onInitializeAccessibilityEvent(this, p0);
        } else {
            onInitializeAccessibilityEventInternal(p0);
        }
    }
    public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo p0) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            delegate.onInitializeAccessibilityNodeInfo(this, p0);
        } else {
            onInitializeAccessibilityNodeInfoInternal(p0);
        }
    }
    protected void onOverScrolled(int p0, int p1, boolean p2, boolean p3) {
    }
    public void onPointerCaptureChange(boolean hasCapture) {
    }
    public void onPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent p0) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            delegate.onPopulateAccessibilityEvent(this, p0);
        } else {
            onPopulateAccessibilityEventInternal(p0);
        }
    }

    /** AOSP: the default of {@link #onPopulateAccessibilityEvent} (views add their text). */
    @droiduin.Internal
    public void onPopulateAccessibilityEventInternal(
            android.view.accessibility.AccessibilityEvent event) {
    }
    public void onProvideAutofillStructure(android.view.ViewStructure structure, int flags) {
        onProvideStructure(structure, VIEW_STRUCTURE_FOR_AUTOFILL, flags);
    }

    /** AOSP hidden: what {@link #onProvideStructure} is for. */
    @droiduin.Internal
    protected static final int VIEW_STRUCTURE_FOR_ASSIST = 0;
    @droiduin.Internal
    protected static final int VIEW_STRUCTURE_FOR_AUTOFILL = 1;

    /** AOSP hidden: fills {@code structure} with this view's own state. */
    @droiduin.Internal
    protected void onProvideStructure(android.view.ViewStructure structure, int viewFor,
            int flags) {
        final int id = mID;
        if (id != NO_ID && !isViewIdGenerated(id)) {
            String pkg;
            String type;
            String entry;
            try {
                final android.content.res.Resources res = getResources();
                entry = res.getResourceEntryName(id);
                type = res.getResourceTypeName(id);
                pkg = res.getResourcePackageName(id);
            } catch (android.content.res.Resources.NotFoundException e) {
                entry = type = pkg = null;
            }
            structure.setId(id, pkg, type, entry);
        } else {
            structure.setId(id, null, null, null);
        }
        if (viewFor == VIEW_STRUCTURE_FOR_AUTOFILL) {
            final int autofillType = getAutofillType();
            if (autofillType != AUTOFILL_TYPE_NONE) {
                structure.setAutofillType(autofillType);
                structure.setAutofillHints(getAutofillHints());
                structure.setAutofillValue(getAutofillValue());
            }
            structure.setImportantForAutofill(getImportantForAutofill());
        }
        int ignoredParentLeft = 0;
        int ignoredParentTop = 0;
        if (viewFor == VIEW_STRUCTURE_FOR_AUTOFILL
                && (flags & AUTOFILL_FLAG_INCLUDE_NOT_IMPORTANT_VIEWS) == 0) {
            // AOSP: a node's position is relative to its nearest parent in the structure.
            ViewParent viewParent = getParent();
            View parentGroup = viewParent instanceof View v ? v : null;
            while (parentGroup != null && !parentGroup.isImportantForAutofill()) {
                ignoredParentLeft += parentGroup.mLeft - parentGroup.mScrollX;
                ignoredParentTop += parentGroup.mTop - parentGroup.mScrollY;
                viewParent = parentGroup.getParent();
                if (viewParent instanceof View v) {
                    parentGroup = v;
                } else {
                    break;
                }
            }
        }
        structure.setDimens(ignoredParentLeft + mLeft, ignoredParentTop + mTop, mScrollX,
                mScrollY, mRight - mLeft, mBottom - mTop);
        if (viewFor == VIEW_STRUCTURE_FOR_ASSIST) {
            structure.setElevation(getZ());
        }
        structure.setVisibility(getVisibility());
        structure.setEnabled(isEnabled());
        if (isClickable()) {
            structure.setClickable(true);
        }
        if (isFocusable()) {
            structure.setFocusable(true);
        }
        if (isFocused()) {
            structure.setFocused(true);
        }
        if (isAccessibilityFocused()) {
            structure.setAccessibilityFocused(true);
        }
        if (isSelected()) {
            structure.setSelected(true);
        }
        if (isActivated()) {
            structure.setActivated(true);
        }
        if (isLongClickable()) {
            structure.setLongClickable(true);
        }
        if (this instanceof android.widget.Checkable c) {
            structure.setCheckable(true);
            if (c.isChecked()) {
                structure.setChecked(true);
            }
        }
        if (isOpaque()) {
            structure.setOpaque(true);
        }
        if (isContextClickable()) {
            structure.setContextClickable(true);
        }
        structure.setClassName(getAccessibilityClassName().toString());
        structure.setContentDescription(getContentDescription());
    }
    public void onProvideAutofillVirtualStructure(android.view.ViewStructure structure,
            int flags) {
    }
    public void onProvideContentCaptureStructure(android.view.ViewStructure p0, int p1) {
    }
    public void onProvideStructure(android.view.ViewStructure p0) {
    }
    public void onProvideVirtualStructure(android.view.ViewStructure p0) {
    }
    public android.view.ContentInfo onReceiveContent(android.view.ContentInfo p0) {
        return p0;
    }
    /**
     * AOSP's View and ViewGroup behavior in one place: a group asks the topmost child under
     * the pointer first (in that child's coordinates), then falls back to its own icon. The
     * scroll bar thumb's arrow is not special-cased (scroll bars take no pointer input here).
     */
    public android.view.PointerIcon onResolvePointerIcon(android.view.MotionEvent event, int pointerIndex) {
        if (this instanceof ViewGroup group) {
            final float x = event.getX(pointerIndex);
            final float y = event.getY(pointerIndex);
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                final View child = group.getChildAt(i);
                if (!child.canReceivePointerEvents()
                        || !group.isTransformedTouchPointInView(x, y, child, null)) {
                    continue;
                }
                final MotionEvent local = group.getTransformedMotionEvent(event, child);
                final PointerIcon icon = child.onResolvePointerIcon(local, pointerIndex);
                local.recycle();
                if (icon != null) {
                    return icon;
                }
            }
        }
        return mPointerIcon;
    }
    protected void onRestoreInstanceState(android.os.Parcelable p0) {
        mPrivateFlags |= PFLAG_SAVE_STATE_CALLED;
        if (p0 != null && !(p0 instanceof AbsSavedState)) {
            throw new IllegalArgumentException("Wrong state class, expecting View State but "
                    + "received " + p0.getClass().toString() + " instead. This usually happens "
                    + "when two views of different type have the same id in the same hierarchy. "
                    + "This view's id is " + resolveId(getId()) + ". Make sure other views do "
                    + "not use the same id.");
        }
    }

    private String resolveId(int id) {
        try {
            return mContext.getResources().getResourceName(id);
        } catch (RuntimeException e) {
            return "#" + Integer.toHexString(id);
        }
    }
    public void onRtlPropertiesChanged(int p0) {
    }
    protected android.os.Parcelable onSaveInstanceState() {
        mPrivateFlags |= PFLAG_SAVE_STATE_CALLED;
        return BaseSavedState.EMPTY_STATE;
    }
    public void onScreenStateChanged(int p0) {
        throw new droiduin.NotImplemented("android.view.View#onScreenStateChanged(int)");
    }
    /**
     * As AOSP, minus the framework's own callbacks for standard scrolling containers
     * ({@code ScrollCaptureInternal}): only a callback the app set makes this view a target.
     * Nothing on the desktop starts a search (no long screenshots); apps may run one themselves.
     */
    public void onScrollCaptureSearch(android.graphics.Rect localVisibleRect,
            android.graphics.Point windowOffset,
            java.util.function.Consumer<android.view.ScrollCaptureTarget> targets) {
        if ((getScrollCaptureHint() & SCROLL_CAPTURE_HINT_EXCLUDE) != 0) {
            return;
        }
        if (mClipBounds != null && !localVisibleRect.intersect(mClipBounds)) {
            return;
        }
        android.view.ScrollCaptureCallback callback =
                mListenerInfo == null ? null : mListenerInfo.mScrollCaptureCallback;
        if (callback != null) {
            targets.accept(new android.view.ScrollCaptureTarget(this,
                    new android.graphics.Rect(localVisibleRect),
                    new android.graphics.Point(windowOffset.x, windowOffset.y), callback));
        }
    }
    protected boolean onSetAlpha(int p0) {
        return false;
    }
    public void onStartTemporaryDetach() {
        removeUnsetPressCallback();
        mPrivateFlags |= PFLAG_CANCEL_NEXT_UP_EVENT;
    }
    public boolean onTrackballEvent(android.view.MotionEvent p0) {
        return false;
    }
    public void onViewTranslationResponse(android.view.translation.ViewTranslationResponse p0) {
        throw new droiduin.NotImplemented("android.view.View#onViewTranslationResponse(android.view.translation.ViewTranslationResponse)");
    }
    public void onVirtualViewTranslationResponses(android.util.LongSparseArray<android.view.translation.ViewTranslationResponse> p0) {
        throw new droiduin.NotImplemented("android.view.View#onVirtualViewTranslationResponses(android.util.LongSparseArray)");
    }
    /**
     * AOSP: tells this view (and a ViewGroup its visible children) whether it can be seen;
     * dispatched when its window is hidden or shown. Returns whether this view can be.
     */
    boolean dispatchVisibilityAggregated(boolean isVisible) {
        final boolean thisVisible = getVisibility() == VISIBLE;
        if (thisVisible || !isVisible) {
            onVisibilityAggregated(isVisible);
        }
        return thisVisible && isVisible;
    }
    public void onVisibilityAggregated(boolean p0) {
        if (p0 && mAttachInfo != null) {
            initialAwakenScrollBars();
        }
        // AOSP: autofill tracks its fields' visibility (SaveInfo FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE).
        if (mAttachInfo != null && isAutofillable()) {
            getAutofillManager().notifyViewVisibilityChanged(this, p0);
        }
    }

    /** AOSP: scroll bars show when a view first appears, four times as long before fading. */
    private boolean initialAwakenScrollBars() {
        return mScrollCache != null
                && awakenScrollBars(mScrollCache.scrollBarDefaultDelayBeforeFade * 4, true);
    }
    @Deprecated public void onWindowSystemUiVisibilityChanged(int p0) {
    }
    protected void onWindowVisibilityChanged(int p0) {
    }
    protected boolean overScrollBy(int p0, int p1, int p2, int p3, int p4, int p5, int p6, int p7, boolean p8) {
        final int overScrollMode = mOverScrollMode;
        final boolean canScrollHorizontal =
                computeHorizontalScrollRange() > computeHorizontalScrollExtent();
        final boolean canScrollVertical =
                computeVerticalScrollRange() > computeVerticalScrollExtent();
        final boolean overScrollHorizontal = overScrollMode == OVER_SCROLL_ALWAYS
                || (overScrollMode == OVER_SCROLL_IF_CONTENT_SCROLLS && canScrollHorizontal);
        final boolean overScrollVertical = overScrollMode == OVER_SCROLL_ALWAYS
                || (overScrollMode == OVER_SCROLL_IF_CONTENT_SCROLLS && canScrollVertical);
        int newScrollX = p2 + p0;
        if (!overScrollHorizontal) {
            p6 = 0;
        }
        int newScrollY = p3 + p1;
        if (!overScrollVertical) {
            p7 = 0;
        }
        // Clamp values if at the limits and record
        final int left = -p6;
        final int right = p6 + p4;
        final int top = -p7;
        final int bottom = p7 + p5;
        boolean clampedX = false;
        if (newScrollX > right) {
            newScrollX = right;
            clampedX = true;
        } else if (newScrollX < left) {
            newScrollX = left;
            clampedX = true;
        }
        boolean clampedY = false;
        if (newScrollY > bottom) {
            newScrollY = bottom;
            clampedY = true;
        } else if (newScrollY < top) {
            newScrollY = top;
            clampedY = true;
        }
        onOverScrolled(newScrollX, newScrollY, clampedX, clampedY);
        return clampedX || clampedY;
    }
    public boolean performAccessibilityAction(int p0, android.os.Bundle p1) {
        final AccessibilityDelegate delegate = getAccessibilityDelegate();
        if (delegate != null) {
            return delegate.performAccessibilityAction(this, p0, p1);
        }
        return performAccessibilityActionInternal(p0, p1);
    }
    public boolean performContextClick(float x, float y) {
        return performContextClick();
    }
    public boolean performContextClick() {
        boolean handled = false;
        ListenerInfo li = mListenerInfo;
        if (li != null && li.mOnContextClickListener != null) {
            handled = li.mOnContextClickListener.onContextClick(View.this);
        }
        if (handled) {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        }
        return handled;
    }
    /** AOSP: a listener registered for the payload's MIME type first, then onReceiveContent. */
    public android.view.ContentInfo performReceiveContent(android.view.ContentInfo p0) {
        if (mOnReceiveContentListener != null && mReceiveContentMimeTypes != null) {
            for (String type : mReceiveContentMimeTypes) {
                if (p0.getClip().getDescription().hasMimeType(type)) {
                    return mOnReceiveContentListener.onReceiveContent(this, p0);
                }
            }
        }
        return onReceiveContent(p0);
    }
    public void postInvalidate(int p0, int p1, int p2, int p3) {
        postInvalidate();
    }
    public void postInvalidateDelayed(long p0, int p1, int p2, int p3, int p4) {
        postInvalidateDelayed(p0);
    }
    public void postInvalidateOnAnimation(int p0, int p1, int p2, int p3) {
        postInvalidateOnAnimation();
    }
    public void releasePointerCapture() {
        final droiduin.view.AttachInfo ai = mAttachInfo;
        if (ai != null) {
            ai.root.requestPointerCapture(false);
        }
    }
    public void removeOnUnhandledKeyEventListener(android.view.View.OnUnhandledKeyEventListener p0) {
    }
    public void reportAppJankStats(android.app.jank.AppJankStats p0) {
        throw new droiduin.NotImplemented("android.view.View#reportAppJankStats(android.app.jank.AppJankStats)");
    }
    public void requestApplyInsets() {
        requestFitSystemWindows();
    }
    @Deprecated public void requestFitSystemWindows() {
        if (mParent != null) {
            mParent.requestFitSystemWindows();
        }
    }
    /** AOSP: leaves touch mode (as the window's ensureTouchMode(false)), then takes focus. */
    public final boolean requestFocusFromTouch() {
        if (mAttachInfo != null && mAttachInfo.inTouchMode) {
            mAttachInfo.inTouchMode = false;
            mAttachInfo.treeObserver.dispatchOnTouchModeChanged(false);
        }
        return requestFocus(View.FOCUS_DOWN);
    }
    public void requestPointerCapture() {
        final droiduin.view.AttachInfo ai = mAttachInfo;
        if (ai != null) {
            ai.root.requestPointerCapture(true);
        }
    }
    public boolean requestRectangleOnScreen(android.graphics.Rect p0) {
        return requestRectangleOnScreen(p0, false);
    }
    /** AOSP: asks each ancestor in turn to bring the rectangle (moved into its space) on screen. */
    public boolean requestRectangleOnScreen(android.graphics.Rect p0, boolean p1) {
        if (mParent == null) {
            return false;
        }
        View child = this;
        android.graphics.RectF position = new android.graphics.RectF(p0);
        android.graphics.Rect rect = new android.graphics.Rect();
        ViewParent parent = mParent;
        boolean scrolled = false;
        while (parent != null) {
            rect.set((int) position.left, (int) position.top, (int) position.right, (int) position.bottom);
            scrolled |= parent.requestChildRectangleOnScreen(child, rect, p1);
            if (!(parent instanceof View)) {
                break;
            }
            position.offset(child.mLeft - child.mScrollX, child.mTop - child.mScrollY);
            child = (View) parent;
            parent = child.mParent;
        }
        return scrolled;
    }
    /**
     * Asks for the rest of {@code event}'s gesture to be delivered unbatched: each pointer
     * motion as it arrives instead of one batch per frame (AOSP sets
     * {@code AttachInfo.mUnbufferedDispatchRequested}, which ViewRootImpl reads after the
     * dispatch). Only a DOWN or MOVE from a pointer source, while attached, asks.
     */
    public final void requestUnbufferedDispatch(android.view.MotionEvent event) {
        final int action = event.getAction();
        if (mAttachInfo == null
                || action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE
                || !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            return;
        }
        mAttachInfo.unbufferedDispatchRequested = true;
    }
    /**
     * Asks for events from {@code source} (input source classes) to reach the window
     * unbatched while this view is attached; {@code SOURCE_CLASS_NONE} withdraws it.
     */
    public final void requestUnbufferedDispatch(int source) {
        if (mUnbufferedInputSource == source) {
            return;
        }
        mUnbufferedInputSource = source;
        if (mAttachInfo != null) {
            mAttachInfo.setUnbufferedSource(this, source);
        }
    }
    public void resetPivot() {
        if (mPivotExplicit) {
            mPivotExplicit = false;
            invalidateViewProperty();
        }
    }
    public boolean restoreDefaultFocus() {
        return requestFocus(View.FOCUS_DOWN);
    }
    public void restoreHierarchyState(android.util.SparseArray<android.os.Parcelable> p0) {
        dispatchRestoreInstanceState(p0);
    }
    public final void saveAttributeDataForStyleable(android.content.Context p0, int[] p1, android.util.AttributeSet p2, android.content.res.TypedArray p3, int p4, int p5) {
        // Only the layout inspector reads saved attribute data (debug view attributes).
    }
    public void saveHierarchyState(android.util.SparseArray<android.os.Parcelable> p0) {
        dispatchSaveInstanceState(p0);
    }
    public void setAccessibilityDataSensitive(int p0) {
        accessibility().dataSensitive = p0;
    }
    public void setAccessibilityDelegate(android.view.View.AccessibilityDelegate p0) {
        accessibility().delegate = p0;
    }
    public void setAccessibilityHeading(boolean p0) {
        accessibility().heading = p0;
    }
    public void setAccessibilityLiveRegion(int p0) {
        accessibility().liveRegion = p0;
    }
    public void setAccessibilityPaneTitle(CharSequence p0) {
        accessibility().paneTitle = p0;
        ViewAccessibility.notifyStateChanged(this,
                android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE);
    }
    public void setAccessibilityTraversalAfter(int p0) {
        accessibility().traversalAfter = p0;
    }
    public void setAccessibilityTraversalBefore(int p0) {
        accessibility().traversalBefore = p0;
    }

    /** AOSP: the default of {@link #onInitializeAccessibilityEvent}; widgets extend it. */
    @droiduin.Internal
    public void onInitializeAccessibilityEventInternal(
            android.view.accessibility.AccessibilityEvent event) {
        ViewAccessibility.initializeEvent(this, event);
    }

    /** AOSP: the default of {@link #onInitializeAccessibilityNodeInfo}; widgets extend it. */
    @droiduin.Internal
    public void onInitializeAccessibilityNodeInfoInternal(
            android.view.accessibility.AccessibilityNodeInfo info) {
        ViewAccessibility.initializeNodeInfo(this, info);
    }

    /** AOSP: the default of {@link #performAccessibilityAction}; widgets extend it. */
    @droiduin.Internal
    public boolean performAccessibilityActionInternal(int action, android.os.Bundle arguments) {
        return ViewAccessibility.performAction(this, action, arguments);
    }
    public void setAllowClickWhenDisabled(boolean p0) {
        throw new droiduin.NotImplemented("android.view.View#setAllowClickWhenDisabled(boolean)");
    }
    public void setAllowedHandwritingDelegatePackage(String p0) {
        handwriting().delegatePackage = p0;
    }
    public void setAllowedHandwritingDelegatorPackage(String p0) {
        handwriting().delegatorPackage = p0;
    }
    /** Sets the animation to play when this view is next drawn; does not start it. */
    public void setAnimation(android.view.animation.Animation animation) {
        mCurrentAnimation = animation;
        if (animation != null) {
            animation.reset();
        }
    }
    /**
     * A matrix applied after the view's position and before its own transform when drawing
     * (AOSP's render node order), as transitions set it; touch ignores it, as on Android.
     */
    public void setAnimationMatrix(android.graphics.Matrix p0) {
        mAnimationMatrix = p0 != null ? new android.graphics.Matrix(p0) : null;
        if (!mAnimatingTransform) {
            mRenderNode.setAnimationMatrix(mAnimationMatrix);
        }
        invalidateViewProperty();
    }
    public void setAutoHandwritingEnabled(boolean p0) {
    }
    public void setAutofillHints(java.lang.String... p0) {
        mAutofillHints = p0;
    }
    public void setAutofillId(android.view.autofill.AutofillId id) {
        if (id != null && id.isVirtual()) {
            throw new IllegalStateException("Cannot set autofill id assigned to virtual views");
        }
        if (id == null && mAutofillId == null) {
            return;
        }
        if (isAttachedToWindow()) {
            throw new IllegalStateException("Cannot set autofill id when view is attached");
        }
        mAutofillId = id;
        mAutofillViewId = id != null ? id.getViewId() : NO_ID;
    }
    public void setBackgroundTintBlendMode(android.graphics.BlendMode p0) {
        throw new droiduin.NotImplemented("android.view.View#setBackgroundTintBlendMode(android.graphics.BlendMode)");
    }
    /** AOSP: the node keeps the distance in inches, {@code distance} / densityDpi. */
    public void setCameraDistance(float p0) {
        final float distance = Math.abs(p0) / mResources.getDisplayMetrics().densityDpi;
        if (mCameraDistance != distance) {
            mCameraDistance = distance;
            invalidateViewProperty();
        }
    }
    public void setClipBounds(android.graphics.Rect p0) {
        mClipBounds = p0 != null ? new android.graphics.Rect(p0) : null;
        invalidateViewProperty();
    }
    public void setClipToOutline(boolean clipToOutline) {
        if (mClipToOutline != clipToOutline) {
            mClipToOutline = clipToOutline;
            invalidateViewProperty();
        }
    }
    public void setContentCaptureSession(android.view.contentcapture.ContentCaptureSession p0) {
    }
    public final void setContentSensitivity(int mode) {
        mContentSensitivity = mode;
    }
    public void setDefaultFocusHighlightEnabled(boolean p0) {
        mDefaultFocusHighlight = p0;
    }
    @Deprecated public void setDrawingCacheBackgroundColor(int p0) {
        mDrawingCacheBackgroundColor = p0;
    }
    @Deprecated public void setDrawingCacheEnabled(boolean p0) {
        if (mDrawingCacheEnabled != p0) {
            destroyDrawingCache();
        }
        mDrawingCacheEnabled = p0;
    }
    /** Stored only: the cache is always ARGB_8888. */
    @Deprecated public void setDrawingCacheQuality(int p0) {
        mDrawingCacheQuality = p0;
    }
    public void setElevation(float p0) {
        if (mElevation != p0) {
            mElevation = p0;
            invalidateViewProperty();
        }
    }
    public void setFadingEdgeLength(int length) {
        getScrollCache().fadingEdgeLength = length;
    }
    public void setFilterTouchesWhenObscured(boolean p0) {
    }
    public void setFitsSystemWindows(boolean p0) {
        mFitsSystemWindows = p0;
    }
    /** Hidden AOSP: AppCompat calls it by reflection on the decor it puts in the window. */
    @droiduin.Internal
    public void makeOptionalFitsSystemWindows() {
        mOptionalFitsSystemWindows = true;
    }
    /** Hidden AOSP: {@code PhoneWindow} calls it on its decor. */
    @droiduin.Internal
    public void makeFrameworkOptionalFitsSystemWindows() {
        mFrameworkOptionalFitsSystemWindows = true;
    }
    public void setFocusedByDefault(boolean p0) {
        mFocusedByDefault = p0;
    }
    public void setForceDarkAllowed(boolean p0) {
        if (mForceDarkAllowed != p0) {
            mForceDarkAllowed = p0;
            invalidateViewProperty();
        }
    }
    public void setForegroundGravity(int gravity) {
        if ((gravity & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == 0) {
            gravity |= Gravity.START;
        }
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) == 0) {
            gravity |= Gravity.TOP;
        }
        if (mForegroundGravity != gravity) {
            mForegroundGravity = gravity;
            requestLayout();
        }
    }
    public void setForegroundTintBlendMode(android.graphics.BlendMode blendMode) {
        mForegroundTintBlendMode = blendMode;
        mHasForegroundTintMode = true;
        applyForegroundTint();
    }
    public void setForegroundTintList(android.content.res.ColorStateList tint) {
        mForegroundTint = tint;
        mHasForegroundTintList = true;
        applyForegroundTint();
    }
    public void setForegroundTintMode(android.graphics.PorterDuff.Mode tintMode) {
        setForegroundTintBlendMode(tintMode != null
                ? android.graphics.drawable.Drawable.blendOf(tintMode) : null);
    }
    public void setFrameContentVelocity(float p0) {
        mFrameContentVelocity = p0;
    }
    /**
     * Stylus handwriting settings, stored only: there is no handwriting input method. Bounds
     * offsets default to 0 here (AOSP: 10 dp vertical, 40 dp horizontal for editors).
     */
    private static final class HandwritingState {
        float left;
        float top;
        float right;
        float bottom;
        boolean isDelegate;
        int delegateFlags;
        Runnable delegatorCallback;
        String delegatePackage;
        String delegatorPackage;

        void setBoundsOffsets(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    /** Made on first use: few views ever touch handwriting settings. */
    private HandwritingState mHandwriting;

    private HandwritingState handwriting() {
        if (mHandwriting == null) {
            mHandwriting = new HandwritingState();
        }
        return mHandwriting;
    }

    public void setHandwritingBoundsOffsets(float p0, float p1, float p2, float p3) {
        handwriting().setBoundsOffsets(p0, p1, p2, p3);
    }
    public void setHandwritingDelegateFlags(int p0) {
        handwriting().delegateFlags = p0;
    }
    public void setHandwritingDelegatorCallback(Runnable p0) {
        handwriting().delegatorCallback = p0;
    }
    public void setHapticFeedbackEnabled(boolean p0) {
        mHapticFeedbackEnabled = p0;
    }
    /** AOSP: counted; the parent hears when it changes (it counts children with it). */
    public void setHasTransientState(boolean hasTransientState) {
        final boolean oldHasTransientState = hasTransientState();
        mTransientStateCount = hasTransientState ? mTransientStateCount + 1
                : mTransientStateCount - 1;
        if (mTransientStateCount < 0) {
            mTransientStateCount = 0;
            android.util.Log.e(VIEW_LOG_TAG, "hasTransientState decremented below 0: "
                    + "unmatched pair of setHasTransientState calls");
        } else if ((hasTransientState && mTransientStateCount == 1)
                || (!hasTransientState && mTransientStateCount == 0)) {
            final boolean newHasTransientState = hasTransientState();
            if (mParent != null && newHasTransientState != oldHasTransientState) {
                mParent.childHasTransientStateChanged(this, newHasTransientState);
            }
        }
    }
    public void setHorizontalFadingEdgeEnabled(boolean horizontalFadingEdgeEnabled) {
        if (horizontalFadingEdgeEnabled) {
            getScrollCache();
        }
        mHorizontalFadingEdge = horizontalFadingEdgeEnabled;
    }
    public void setHorizontalScrollBarEnabled(boolean p0) {
        mHorizontalScrollBar = p0;
    }
    public void setHorizontalScrollbarThumbDrawable(android.graphics.drawable.Drawable drawable) {
        scrollBar().setHorizontalThumbDrawable(drawable);
    }
    public void setHorizontalScrollbarTrackDrawable(android.graphics.drawable.Drawable drawable) {
        scrollBar().setHorizontalTrackDrawable(drawable);
    }
    public void setImportantForAccessibility(int p0) {
        accessibility().importantForAccessibility = p0;
    }
    public void setImportantForAutofill(int p0) {
        mImportantForAutofill = p0;
    }
    public void setImportantForContentCapture(int mode) {
        mImportantForContentCapture = mode;
    }
    public void setIsCredential(boolean p0) {
        mIsCredential = p0;
    }
    public void setIsHandwritingDelegate(boolean p0) {
        handwriting().isDelegate = p0;
    }
    public void setKeepScreenOn(boolean p0) {
        if (mKeepScreenOn != p0) {
            mKeepScreenOn = p0;
            if (mAttachInfo != null) {
                mAttachInfo.root.windowAttributesChanged();
            }
        }
    }
    public void setKeyboardNavigationCluster(boolean p0) {
        mKeyboardNavigationCluster = p0;
    }
    public void setLabelFor(int p0) {
        accessibility().labelFor = p0;
    }
    /**
     * The paint the view's layer is drawn back with (its alpha, blend mode and color filter),
     * as AOSP. Takes effect only while the view has a layer.
     */
    public void setLayerPaint(android.graphics.Paint p0) {
        mLayerPaint = p0;
        if (getLayerType() != LAYER_TYPE_NONE) {
            invalidateViewProperty();
        }
    }
    /**
     * As AOSP, a view with a layer (software or hardware alike) draws into an offscreen
     * buffer that is then drawn back with {@code p1}: blend modes inside it, such as an
     * eraser's CLEAR or a fade's DST_OUT, act on the view's own drawing only, never on what is
     * beneath it in the window. The buffer is the view's render node, kept rendered between
     * frames and drawn again only when the view's drawing changes: a hardware layer by the
     * renderer, a software one by the CPU into a bitmap.
     */
    public void setLayerType(int p0, android.graphics.Paint p1) {
        if (p0 < LAYER_TYPE_NONE || p0 > LAYER_TYPE_HARDWARE) {
            throw new IllegalArgumentException("Layer type can only be one of: LAYER_TYPE_NONE, "
                    + "LAYER_TYPE_SOFTWARE or LAYER_TYPE_HARDWARE");
        }
        if (p0 == mLayerType) {
            setLayerPaint(p1);
            return;
        }
        mLayerType = p0;
        mLayerPaint = p0 == LAYER_TYPE_NONE ? null : p1;
        syncRenderNodeProperties();
        // draw() differs on a layer (AOSP): the parent records again.
        invalidateParentCaches();
        invalidateInternal(true);
    }
    public final void setLeftTopRightBottom(int p0, int p1, int p2, int p3) {
        setFrame(p0, p1, p2, p3);
    }
    public void setNestedScrollingEnabled(boolean enabled) {
        if (!enabled) {
            stopNestedScroll();
        }
        mNestedScrollingEnabled = enabled;
    }
    public void setNextClusterForwardId(int nextClusterForwardId) {
        mNextClusterForwardId = nextClusterForwardId;
    }
    public void setNextFocusDownId(int p0) {
        mNextFocusDownId = p0;
    }
    public void setNextFocusForwardId(int p0) {
        mNextFocusForwardId = p0;
    }
    public void setNextFocusLeftId(int p0) {
        mNextFocusLeftId = p0;
    }
    public void setNextFocusRightId(int p0) {
        mNextFocusRightId = p0;
    }
    public void setNextFocusUpId(int p0) {
        mNextFocusUpId = p0;
    }

    /**
     * AOSP findUserSetNextFocus: the view {@code android:nextFocus*} names for
     * {@code direction}, or for backward the view whose nextFocusForward names this one.
     * ponytail: ids resolve from {@code root} (AOSP searches inside-out from this view first).
     */
    View findUserSetNextFocus(View root, int direction) {
        int id;
        switch (direction) {
            case FOCUS_LEFT -> id = mNextFocusLeftId;
            case FOCUS_RIGHT -> id = mNextFocusRightId;
            case FOCUS_UP -> id = mNextFocusUpId;
            case FOCUS_DOWN -> id = mNextFocusDownId;
            case FOCUS_FORWARD -> id = mNextFocusForwardId;
            case FOCUS_BACKWARD -> {
                return mID == NO_ID ? null : findForwardingTo(root, mID);
            }
            default -> id = NO_ID;
        }
        return id == NO_ID ? null : root.findViewById(id);
    }

    private static View findForwardingTo(View v, int id) {
        if (v.mNextFocusForwardId == id) {
            return v;
        }
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findForwardingTo(g.getChildAt(i), id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
    public void setOnApplyWindowInsetsListener(android.view.View.OnApplyWindowInsetsListener p0) {
        mOnApplyWindowInsetsListener = p0;
    }
    public void setOnCapturedPointerListener(android.view.View.OnCapturedPointerListener l) {
        getListenerInfo().mOnCapturedPointerListener = l;
    }
    public void setOnContextClickListener(android.view.View.OnContextClickListener l) {
        if (!isContextClickable()) {
            setContextClickable(true);
        }
        getListenerInfo().mOnContextClickListener = l;
    }
    public void setOnCreateContextMenuListener(OnCreateContextMenuListener l) {
        if (!isLongClickable()) {
            setLongClickable(true);
        }
        getListenerInfo().mOnCreateContextMenuListener = l;
    }
    /** Kept for AOSP parity; no drag and drop source dispatches DragEvents yet. */
    public void setOnDragListener(android.view.View.OnDragListener l) {
        getListenerInfo().mOnDragListener = l;
    }
    public void setOnReceiveContentListener(String[] p0, android.view.OnReceiveContentListener p1) {
        mReceiveContentMimeTypes = p0;
        mOnReceiveContentListener = p1;
    }
    /**
     * Stored; the desktop's bars never change visibility, so it hears only
     * {@link #dispatchSystemUiVisibilityChanged} calls.
     */
    @Deprecated public void setOnSystemUiVisibilityChangeListener(android.view.View.OnSystemUiVisibilityChangeListener p0) {
        mOnSystemUiVisibilityChangeListener = p0;
    }
    public void setOutlineAmbientShadowColor(int color) {
        if (mAmbientShadowColor != color) {
            mAmbientShadowColor = color;
            invalidateViewProperty();
        }
    }
    public void setOutlineProvider(android.view.ViewOutlineProvider provider) {
        mOutlineProvider = provider;
        invalidateOutline();
    }

    /** AOSP: the {@code android:outlineProvider} enum. */
    private void setOutlineProviderFromAttribute(int providerInt) {
        switch (providerInt) {
            case 0: // background
                mOutlineProvider = ViewOutlineProvider.BACKGROUND;
                break;
            case 1: // none
                mOutlineProvider = null;
                break;
            case 2: // bounds
                mOutlineProvider = ViewOutlineProvider.BOUNDS;
                break;
            case 3: // paddedBounds
                mOutlineProvider = ViewOutlineProvider.PADDED_BOUNDS;
                break;
        }
    }
    public void setOutlineSpotShadowColor(int color) {
        if (mSpotShadowColor != color) {
            mSpotShadowColor = color;
            invalidateViewProperty();
        }
    }
    public void setOverScrollMode(int p0) {
        if (p0 != OVER_SCROLL_ALWAYS && p0 != OVER_SCROLL_IF_CONTENT_SCROLLS
                && p0 != OVER_SCROLL_NEVER) {
            throw new IllegalArgumentException("Invalid overscroll mode " + p0);
        }
        mOverScrollMode = p0;
    }
    /**
     * Kept as AOSP keeps it, each option's candidate query data naming this view's autofill
     * id ({@code CredentialProviderService.EXTRA_AUTOFILL_ID}). Droiduin's autofill doesn't
     * offer Credential Manager entries for the field yet: the request is never sent and the
     * callback never called.
     */
    public void setPendingCredentialRequest(android.credentials.GetCredentialRequest p0, android.os.OutcomeReceiver<android.credentials.GetCredentialResponse, android.credentials.GetCredentialException> p1) {
        java.util.Objects.requireNonNull(p0, "request must not be null");
        java.util.Objects.requireNonNull(p1, "callback must not be null");
        android.view.autofill.AutofillId id = getAutofillId();
        for (android.credentials.CredentialOption option : p0.getCredentialOptions()) {
            android.os.Bundle query = option.getCandidateQueryData();
            java.util.ArrayList<android.view.autofill.AutofillId> ids = query.getParcelableArrayList(
                    "android.service.credentials.extra.AUTOFILL_ID",
                    android.view.autofill.AutofillId.class);
            if (ids == null) {
                ids = new java.util.ArrayList<>();
            }
            if (id != null && !ids.contains(id)) {
                ids.add(id);
            }
            query.putParcelableArrayList("android.service.credentials.extra.AUTOFILL_ID", ids);
        }
        mPendingCredentialRequest = p0;
        mPendingCredentialCallback = p1;
    }
    public void setPivotX(float p0) {
        mPivotX = p0;
        mPivotExplicit = true;
        invalidateViewProperty();
    }
    public void setPivotY(float p0) {
        mPivotY = p0;
        mPivotExplicit = true;
        invalidateViewProperty();
    }
    public void setPointerIcon(android.view.PointerIcon p0) {
        mPointerIcon = p0;
    }
    public final void setPreferKeepClear(boolean p0) {
        mKeepClear.whole = p0;
    }
    public final void setPreferKeepClearRects(java.util.List<android.graphics.Rect> p0) {
        mKeepClear.set(p0);
    }
    /** Draws this view through a layer filtered by {@code p0} (see RenderEffect). */
    public void setRenderEffect(android.graphics.RenderEffect p0) {
        if (mRenderEffect != p0) {
            mRenderEffect = p0;
            invalidateViewProperty();
        }
    }
    public void setRequestedFrameRate(float p0) {
        mRequestedFrameRate = p0;
    }
    public final void setRevealOnFocusHint(boolean p0) {
        mRevealOnFocusHint = p0;
    }
    public void setRotation(float p0) {
        if (mRotation != p0) {
            mRotation = p0;
            invalidateViewProperty();
        }
    }
    public void setRotationX(float p0) {
        if (mRotationX != p0) {
            mRotationX = p0;
            invalidateViewProperty();
        }
    }
    public void setRotationY(float p0) {
        if (mRotationY != p0) {
            mRotationY = p0;
            invalidateViewProperty();
        }
    }
    public void setSaveEnabled(boolean p0) {
        mSaveEnabled = p0;
    }
    public void setSaveFromParentEnabled(boolean p0) {
        mSaveFromParentEnabled = p0;
    }
    public void setScaleX(float p0) {
        if (mScaleX != p0) {
            mScaleX = p0;
            invalidateViewProperty();
        }
    }
    public void setScaleY(float p0) {
        if (mScaleY != p0) {
            mScaleY = p0;
            invalidateViewProperty();
        }
    }
    public void setScreenReaderFocusable(boolean p0) {
        accessibility().screenReaderFocusable = p0;
    }
    public void setScrollBarDefaultDelayBeforeFade(int scrollBarDefaultDelayBeforeFade) {
        getScrollCache().scrollBarDefaultDelayBeforeFade = scrollBarDefaultDelayBeforeFade;
    }
    public void setScrollBarFadeDuration(int scrollBarFadeDuration) {
        getScrollCache().scrollBarFadeDuration = scrollBarFadeDuration;
    }
    public void setScrollBarSize(int scrollBarSize) {
        getScrollCache().scrollBarSize = scrollBarSize;
    }
    public void setScrollBarStyle(int p0) {
        mScrollBarStyle = p0;
    }
    /** Kept for {@link #onScrollCaptureSearch} (GeckoView sets one when attached, issue #5). */
    public final void setScrollCaptureCallback(android.view.ScrollCaptureCallback callback) {
        getListenerInfo().mScrollCaptureCallback = callback;
    }
    /** Kept for {@link ScrollCaptureTarget}; nothing captures scrolling content here. */
    public void setScrollCaptureHint(int p0) {
        mScrollCaptureHint = p0;
    }
    public void setScrollContainer(boolean p0) {
        // Only matters for resizing around a soft keyboard, which a desktop does not show.
        mScrollContainer = p0;
    }
    public void setScrollIndicators(int indicators) {
        setScrollIndicators(indicators, SCROLL_INDICATORS_MASK);
    }
    /** AOSP: the indicators in {@code mask} set to {@code indicators}'s. */
    public void setScrollIndicators(int indicators, int mask) {
        mask &= SCROLL_INDICATORS_MASK;
        final int updated = (indicators & mask) | (mScrollIndicators & ~mask);
        if (mScrollIndicators != updated) {
            mScrollIndicators = updated;
            if ((indicators & mask) != 0) {
                initializeScrollIndicators();
            }
            invalidate();
        }
    }

    /** AOSP: a 1 dp foreground-colored rectangle, the framework's scroll indicator. */
    private void initializeScrollIndicators() {
        if (mScrollIndicatorDrawable == null) {
            final int id = droiduin.view.PrivateRes.id(mResources, "drawable",
                    "scroll_indicator_material");
            if (id != 0) {
                mScrollIndicatorDrawable = mContext.getDrawable(id);
            }
        }
    }

    /**
     * AOSP {@code onDrawScrollIndicators}: each enabled indicator along its edge while the view
     * can scroll that way.
     */
    private void onDrawScrollIndicators(Canvas c) {
        final android.graphics.drawable.Drawable dr = mScrollIndicatorDrawable;
        if (mScrollIndicators == 0 || dr == null || mAttachInfo == null) {
            return;
        }
        final int h = dr.getIntrinsicHeight();
        final int w = dr.getIntrinsicWidth();
        final int left = mScrollX;
        final int right = mScrollX + mRight - mLeft;
        final int top = mScrollY;
        final int bottom = mScrollY + mBottom - mTop;
        if ((mScrollIndicators & SCROLL_INDICATOR_TOP) != 0 && canScrollVertically(-1)) {
            dr.setBounds(left, top, right, top + h);
            dr.draw(c);
        }
        if ((mScrollIndicators & SCROLL_INDICATOR_BOTTOM) != 0 && canScrollVertically(1)) {
            dr.setBounds(left, bottom - h, right, bottom);
            dr.draw(c);
        }
        // LTR: start is left, end is right.
        if ((mScrollIndicators & (SCROLL_INDICATOR_LEFT | SCROLL_INDICATOR_START)) != 0
                && canScrollHorizontally(-1)) {
            dr.setBounds(left, top, left + w, bottom);
            dr.draw(c);
        }
        if ((mScrollIndicators & (SCROLL_INDICATOR_RIGHT | SCROLL_INDICATOR_END)) != 0
                && canScrollHorizontally(1)) {
            dr.setBounds(right - w, top, right, bottom);
            dr.draw(c);
        }
    }
    public void setScrollbarFadingEnabled(boolean fadeScrollbars) {
        final ScrollabilityCache cache = getScrollCache();
        cache.fadeScrollBars = fadeScrollbars;
        cache.state = fadeScrollbars ? ScrollabilityCache.OFF : ScrollabilityCache.ON;
    }
    public void setSoundEffectsEnabled(boolean p0) {
        mSoundEffectsEnabled = p0;
    }
    public void setStateDescription(CharSequence p0) {
        if (java.util.Objects.equals(mStateDescription, p0)) {
            return;
        }
        mStateDescription = p0;
        ViewAccessibility.notifyStateChanged(this,
                android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION);
    }
    /**
     * Runs {@code stateListAnimator} on this view's drawable state changes (AOSP): a Button's
     * resting elevation and press lift, an app bar's shadow.
     */
    public void setStateListAnimator(android.animation.StateListAnimator stateListAnimator) {
        if (mStateListAnimator == stateListAnimator) {
            return;
        }
        if (mStateListAnimator != null) {
            mStateListAnimator.setTarget(null);
        }
        mStateListAnimator = stateListAnimator;
        if (stateListAnimator != null) {
            stateListAnimator.setTarget(this);
            if (isAttachedToWindow()) {
                stateListAnimator.setState(getDrawableState());
            }
        }
    }
    public void setSupplementalDescription(CharSequence p0) {
        throw new droiduin.NotImplemented("android.view.View#setSupplementalDescription(java.lang.CharSequence)");
    }
    public void setSystemGestureExclusionRects(java.util.List<android.graphics.Rect> p0) {
        mGestureExclusion.set(p0);
    }
    @Deprecated public void setSystemUiVisibility(int p0) {
        if (p0 != mSystemUiVisibility) {
            mSystemUiVisibility = p0;
            // As AOSP: the window collects its views' flags again.
            if (mParent != null && mAttachInfo != null
                    && !mAttachInfo.recomputeGlobalAttributes) {
                mParent.recomputeViewAttributes(this);
            }
        }
    }
    public void setTextAlignment(int p0) {
        if (mTextAlignment != p0) {
            mTextAlignment = p0;
            requestLayout();
            invalidate();
        }
    }
    public void setTextDirection(int p0) {
        // First-strong is always applied; the raw value only feeds canResolveTextDirection().
        mRawTextDirection = p0;
    }
    public void setTooltipText(CharSequence p0) {
        mTooltipText = p0;
    }
    public void setTouchDelegate(android.view.TouchDelegate p0) {
        mTouchDelegate = p0;
    }
    public void setTransitionAlpha(float p0) {
        if (mTransitionAlpha != p0) {
            mTransitionAlpha = p0;
            invalidateViewProperty();
        }
    }
    public final void setTransitionName(String p0) {
        mTransitionName = p0;
    }
    /** The visibility without a layout or listeners, as transitions set it (AOSP). */
    public void setTransitionVisibility(int p0) {
        mViewFlags = (mViewFlags & ~F_VISIBILITY_MASK) | (p0 & F_VISIBILITY_MASK);
        // The parent's recording draws the view, or no longer does.
        if (mParent instanceof View) {
            ((View) mParent).invalidateInternal(true);
        }
    }
    public void setTranslationZ(float p0) {
        if (mTranslationZ != p0) {
            mTranslationZ = p0;
            invalidateViewProperty();
        }
    }
    public void setVerticalFadingEdgeEnabled(boolean verticalFadingEdgeEnabled) {
        if (verticalFadingEdgeEnabled) {
            getScrollCache();
        }
        mVerticalFadingEdge = verticalFadingEdgeEnabled;
    }
    public void setVerticalScrollBarEnabled(boolean p0) {
        mVerticalScrollBar = p0;
    }
    public void setVerticalScrollbarPosition(int position) {
        mVerticalScrollbarPosition = position;
    }
    public void setVerticalScrollbarThumbDrawable(android.graphics.drawable.Drawable drawable) {
        scrollBar().setVerticalThumbDrawable(drawable);
    }
    public void setVerticalScrollbarTrackDrawable(android.graphics.drawable.Drawable drawable) {
        scrollBar().setVerticalTrackDrawable(drawable);
    }

    /** The scroll bar drawable, made on first use (AOSP). */
    private android.widget.ScrollBarDrawable scrollBar() {
        final ScrollabilityCache cache = getScrollCache();
        if (cache.scrollBar == null) {
            cache.scrollBar = new android.widget.ScrollBarDrawable();
            cache.scrollBar.setState(getDrawableState());
            cache.scrollBar.setCallback(this);
        }
        return cache.scrollBar;
    }

    private ScrollabilityCache getScrollCache() {
        if (mScrollCache == null) {
            mScrollCache = new ScrollabilityCache(ViewConfiguration.get(mContext), this);
        }
        return mScrollCache;
    }
    public void setViewTranslationCallback(android.view.translation.ViewTranslationCallback p0) {
        mViewTranslationCallback = p0;
    }
    @Deprecated public void setWillNotCacheDrawing(boolean p0) {
        mWillNotCacheDrawing = p0;
    }
    public void setWindowInsetsAnimationCallback(android.view.WindowInsetsAnimation.Callback p0) {
        mWindowInsetsAnimationCallback = p0;
    }

    /** True when this view's insets-animation callback stops dispatch to its subtree. */
    final boolean stopsInsetsAnimationDispatch() {
        return mWindowInsetsAnimationCallback != null && mWindowInsetsAnimationCallback.getDispatchMode()
                == WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP;
    }
    public void setZ(float p0) {
        setTranslationZ(p0 - mElevation);
    }
    public boolean showContextMenu() {
        return getParent() != null && getParent().showContextMenuForChild(this);
    }

    /** At ({@code x}, {@code y}) in this view's coordinates. */
    public boolean showContextMenu(float x, float y) {
        return getParent() != null && getParent().showContextMenuForChild(this, x, y);
    }
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback p0) {
        return startActionMode(p0, android.view.ActionMode.TYPE_PRIMARY);
    }
    /** AOSP: the parent chain decides; our window root starts none (null). */
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback p0, int p1) {
        return mParent != null ? mParent.startActionModeForChild(this, p0, p1) : null;
    }
    /** Starts {@code animation} on the next frame this view draws. */
    public void startAnimation(android.view.animation.Animation animation) {
        animation.setStartTime(Animation.START_ON_FIRST_FRAME);
        setAnimation(animation);
        invalidateParentCaches();
        invalidateInternal(true);
    }
    @Deprecated public final boolean startDrag(android.content.ClipData p0, android.view.View.DragShadowBuilder p1, Object p2, int p3) {
        return startDragAndDrop(p0, p1, p2, p3);
    }
    /**
     * False, AOSP's answer when the window manager does not start the drag: there is no drag
     * and drop between or within windows here yet.
     */
    public final boolean startDragAndDrop(android.content.ClipData p0, android.view.View.DragShadowBuilder p1, Object p2, int p3) {
        if (mAttachInfo == null) {
            android.util.Log.w(VIEW_LOG_TAG, "startDragAndDrop called on a detached view.");
            return false;
        }
        android.util.Log.w(VIEW_LOG_TAG, "Unable to initiate drag: drag and drop is not supported");
        return false;
    }
    /**
     * AOSP: finds the nearest ancestor that takes a nested scroll along {@code axes}
     * ({@link ViewParent#onStartNestedScroll}); true when one did (or one already has).
     */
    public boolean startNestedScroll(int axes) {
        if (hasNestedScrollingParent()) {
            return true;
        }
        if (isNestedScrollingEnabled()) {
            ViewParent p = getParent();
            View child = this;
            while (p != null) {
                try {
                    if (p.onStartNestedScroll(child, this, axes)) {
                        mNestedScrollingParent = p;
                        p.onNestedScrollAccepted(child, this, axes);
                        return true;
                    }
                } catch (AbstractMethodError e) {
                    android.util.Log.e(VIEW_LOG_TAG, "ViewParent " + p + " does not implement "
                            + "interface method onStartNestedScroll", e);
                }
                if (p instanceof View) {
                    child = (View) p;
                }
                p = p.getParent();
            }
        }
        return false;
    }
    public void stopNestedScroll() {
        if (mNestedScrollingParent != null) {
            mNestedScrollingParent.onStopNestedScroll(this);
            mNestedScrollingParent = null;
        }
    }
    /** AOSP: this view's local space to window space, ancestors' scroll and transforms included. */
    public void transformMatrixToGlobal(android.graphics.Matrix p0) {
        if (mParent instanceof View vp) {
            vp.transformMatrixToGlobal(p0);
            p0.preTranslate(-vp.mScrollX, -vp.mScrollY);
        }
        p0.preTranslate(mLeft, mTop);
        if (!isTransformIdentity()) {
            p0.preConcat(getMatrix());
        }
    }
    /** AOSP: window space to this view's local space (inverse of transformMatrixToGlobal). */
    public void transformMatrixToLocal(android.graphics.Matrix p0) {
        if (mParent instanceof View vp) {
            vp.transformMatrixToLocal(p0);
            p0.postTranslate(vp.mScrollX, vp.mScrollY);
        }
        p0.postTranslate(-mLeft, -mTop);
        if (!isTransformIdentity()) {
            android.graphics.Matrix inverse = new android.graphics.Matrix();
            getMatrix().invert(inverse);
            p0.postConcat(inverse);
        }
    }
    public final void updateDragShadow(android.view.View.DragShadowBuilder p0) {
        if (mAttachInfo == null) {
            android.util.Log.w(VIEW_LOG_TAG, "updateDragShadow called on a detached view.");
            return;
        }
        android.util.Log.e(VIEW_LOG_TAG, "No active drag");
    }
    @Deprecated public boolean willNotCacheDrawing() {
        return mWillNotCacheDrawing;
    }
    /** AOSP: by default each method does what the host view would do without a delegate. */
    public static class AccessibilityDelegate {
        public AccessibilityDelegate() {
        }
        public void addExtraDataToAccessibilityNodeInfo(android.view.View p0, android.view.accessibility.AccessibilityNodeInfo p1, String p2, android.os.Bundle p3) {
            p0.addExtraDataToAccessibilityNodeInfo(p1, p2, p3);
        }
        public boolean dispatchPopulateAccessibilityEvent(android.view.View p0, android.view.accessibility.AccessibilityEvent p1) {
            p0.onPopulateAccessibilityEvent(p1);
            return false;
        }
        public android.view.accessibility.AccessibilityNodeProvider getAccessibilityNodeProvider(android.view.View p0) {
            return null;
        }
        public void onInitializeAccessibilityEvent(android.view.View p0, android.view.accessibility.AccessibilityEvent p1) {
            p0.onInitializeAccessibilityEventInternal(p1);
        }
        public void onInitializeAccessibilityNodeInfo(android.view.View p0, android.view.accessibility.AccessibilityNodeInfo p1) {
            p0.onInitializeAccessibilityNodeInfoInternal(p1);
        }
        public void onPopulateAccessibilityEvent(android.view.View p0, android.view.accessibility.AccessibilityEvent p1) {
            p0.onPopulateAccessibilityEventInternal(p1);
        }
        public boolean onRequestSendAccessibilityEvent(android.view.ViewGroup p0, android.view.View p1, android.view.accessibility.AccessibilityEvent p2) {
            return true;
        }
        public boolean performAccessibilityAction(android.view.View p0, int p1, android.os.Bundle p2) {
            return p0.performAccessibilityActionInternal(p1, p2);
        }
        public void sendAccessibilityEvent(android.view.View p0, int p1) {
            p0.sendAccessibilityEventInternal(p1);
        }
        public void sendAccessibilityEventUnchecked(android.view.View p0, android.view.accessibility.AccessibilityEvent p1) {
            p0.sendAccessibilityEventUncheckedInternal(p1);
        }
    }
    /** Base class for View state; AOSP's extra fields (autofill, activity request) are not kept. */
    public static class BaseSavedState extends android.view.AbsSavedState {
        public static final android.os.Parcelable.Creator<android.view.View.BaseSavedState> CREATOR =
                new android.os.Parcelable.ClassLoaderCreator<BaseSavedState>() {
                    @Override
                    public BaseSavedState createFromParcel(android.os.Parcel in) {
                        return new BaseSavedState(in);
                    }

                    @Override
                    public BaseSavedState createFromParcel(android.os.Parcel in,
                            ClassLoader loader) {
                        return new BaseSavedState(in, loader);
                    }

                    @Override
                    public BaseSavedState[] newArray(int size) {
                        return new BaseSavedState[size];
                    }
                };
        public BaseSavedState(android.os.Parcel p0) {
            this(p0, null);
        }
        public BaseSavedState(android.os.Parcel p0, ClassLoader p1) {
            super(p0, p1);
        }
        public BaseSavedState(android.os.Parcelable p0) {
            super(p0);
        }
    }
    public static class DragShadowBuilder {
        private final java.lang.ref.WeakReference<View> mView;

        public DragShadowBuilder(android.view.View p0) {
            mView = new java.lang.ref.WeakReference<View>(p0);
        }
        public DragShadowBuilder() {
            mView = new java.lang.ref.WeakReference<View>(null);
        }
        public final android.view.View getView() {
            return mView.get();
        }
        public void onDrawShadow(android.graphics.Canvas p0) {
            final View view = mView.get();
            if (view != null) {
                view.draw(p0);
            } else {
                android.util.Log.e(View.VIEW_LOG_TAG, "Asked to draw drag shadow but no view");
            }
        }
        public void onProvideShadowMetrics(android.graphics.Point p0, android.graphics.Point p1) {
            final View view = mView.get();
            if (view != null) {
                p0.set(view.getWidth(), view.getHeight());
                p1.set(p0.x / 2, p0.y / 2);
            } else {
                android.util.Log.e(View.VIEW_LOG_TAG, "Asked for drag thumb metrics but no view");
            }
        }
    }
    public static interface OnApplyWindowInsetsListener {
        public android.view.WindowInsets onApplyWindowInsets(android.view.View p0, android.view.WindowInsets p1);
    }
    public static interface OnCapturedPointerListener {
        public boolean onCapturedPointer(android.view.View p0, android.view.MotionEvent p1);
    }
    public static interface OnContextClickListener {
        public boolean onContextClick(android.view.View p0);
    }
    public static interface OnCreateContextMenuListener {
        public void onCreateContextMenu(android.view.ContextMenu p0, android.view.View p1, android.view.ContextMenu.ContextMenuInfo p2);
    }
    public static interface OnDragListener {
        public boolean onDrag(android.view.View p0, android.view.DragEvent p1);
    }
    public static interface OnGenericMotionListener {
        public boolean onGenericMotion(android.view.View p0, android.view.MotionEvent p1);
    }
    public static interface OnHoverListener {
        public boolean onHover(android.view.View p0, android.view.MotionEvent p1);
    }
    public static interface OnLongClickListener {
        public boolean onLongClick(android.view.View p0);
        public default boolean onLongClickUseDefaultHapticFeedback(android.view.View p0) {
            throw new droiduin.NotImplemented("android.view.View.OnLongClickListener#onLongClickUseDefaultHapticFeedback(android.view.View)");
        }
    }
    @Deprecated public static interface OnSystemUiVisibilityChangeListener {
        @Deprecated public void onSystemUiVisibilityChange(int p0);
    }
    public static interface OnUnhandledKeyEventListener {
        public boolean onUnhandledKeyEvent(android.view.View p0, android.view.KeyEvent p1);
    }

    /**
     * Rects a view asks the system to keep its gestures away from (gesture exclusion) or to keep
     * clear of floating windows (keep-clear). A desktop has neither edge-swipe gestures nor
     * floating system windows, so they are only stored and returned, as Compose and AndroidX
     * expect.
     */
    private static final class Rects {
        private java.util.List<android.graphics.Rect> mRects = java.util.Collections.emptyList();
        boolean whole;

        void set(java.util.List<android.graphics.Rect> rects) {
            java.util.ArrayList<android.graphics.Rect> copy = new java.util.ArrayList<>();
            if (rects != null) {
                for (android.graphics.Rect r : rects) {
                    copy.add(new android.graphics.Rect(r));
                }
            }
            mRects = copy;
        }

        java.util.List<android.graphics.Rect> rects() {
            return mRects;
        }
    }

    private final Rects mGestureExclusion = new Rects();
    private final Rects mKeepClear = new Rects();
}
