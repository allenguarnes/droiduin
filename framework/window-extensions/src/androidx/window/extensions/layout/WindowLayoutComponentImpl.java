/*
 * Copyright (C) 2021 The Android Open Source Project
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
// Derived from AOSP frameworks/base libs/WindowManager/Jetpack/src/androidx/window/extensions/layout/WindowLayoutComponentImpl.java @ android-15.0.0_r36

package androidx.window.extensions.layout;

import static android.view.Display.DEFAULT_DISPLAY;

import static androidx.window.common.ExtensionHelper.isZero;
import static androidx.window.common.ExtensionHelper.transformToWindowSpaceRect;
import static androidx.window.common.layout.CommonFoldingFeature.COMMON_STATE_FLAT;
import static androidx.window.common.layout.CommonFoldingFeature.COMMON_STATE_HALF_OPENED;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.ArrayMap;
import android.util.Log;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.UiContext;
import androidx.window.common.EmptyLifecycleCallbacksAdapter;
import androidx.window.common.TaskFoldingFeatureProducer;
import androidx.window.common.collections.ListUtil;
import androidx.window.common.layout.CommonFoldingFeature;
import androidx.window.extensions.core.util.function.Consumer;
import androidx.window.extensions.util.DeduplicateConsumer;

import droiduin.app.TaskLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reference implementation of androidx.window.extensions.layout OEM interface for use with
 * WindowManager Jetpack.
 *
 * <p>Droiduin: the display is the task window ({@link TaskLayout}), whose only feature is the
 * Foldable preview's hinge ({@link TaskFoldingFeatureProducer}); an activity's window is its
 * bounds in it (Activity Embedding). Listeners hear again whenever the task's layout changed
 * (its size, the fold, an activity's bounds), which the producer passes on, and when an
 * activity they listen on is created, as AOSP's do on activity configuration changes.
 */
public class WindowLayoutComponentImpl implements WindowLayoutComponent {
    private static final String TAG = WindowLayoutComponentImpl.class.getSimpleName();

    private final Object mLock = new Object();

    @GuardedBy("mLock")
    private final Map<Context, DeduplicateConsumer<WindowLayoutInfo>> mWindowLayoutChangeListeners =
            new ArrayMap<>();

    @GuardedBy("mLock")
    private final TaskFoldingFeatureProducer mFoldingFeatureProducer;

    @GuardedBy("mLock")
    private final List<CommonFoldingFeature> mLastReportedFoldingFeatures = new ArrayList<>();

    @GuardedBy("mLock")
    private final Map<java.util.function.Consumer<WindowLayoutInfo>, Consumer<WindowLayoutInfo>>
            mJavaToExtConsumers = new ArrayMap<>();

    public WindowLayoutComponentImpl(@NonNull Context context,
            @NonNull TaskFoldingFeatureProducer foldingFeatureProducer) {
        ((Application) context.getApplicationContext())
                .registerActivityLifecycleCallbacks(new NotifyOnActivityCreated());
        mFoldingFeatureProducer = foldingFeatureProducer;
        mFoldingFeatureProducer.addDataChangedCallback(this::onDisplayFeaturesChanged);
    }

    /**
     * Adds a listener interested in receiving updates to {@link WindowLayoutInfo}
     *
     * @param activity hosting a {@link android.view.Window}
     * @param consumer interested in receiving updates to {@link WindowLayoutInfo}
     */
    @Override
    public void addWindowLayoutInfoListener(@NonNull Activity activity,
            @NonNull java.util.function.Consumer<WindowLayoutInfo> consumer) {
        final Consumer<WindowLayoutInfo> extConsumer = consumer::accept;
        synchronized (mLock) {
            mJavaToExtConsumers.put(consumer, extConsumer);
        }
        addWindowLayoutInfoListener(activity, extConsumer);
    }

    /**
     * Similar to {@link #addWindowLayoutInfoListener(Activity, java.util.function.Consumer)}, but
     * takes a UI Context as a parameter.
     *
     * Jetpack {@link androidx.window.layout.ExtensionWindowLayoutInfoBackend} makes sure all
     * consumers related to the same {@link Context} gets updated {@link WindowLayoutInfo}
     * together. However only the first registered consumer of a {@link Context} will actually
     * invoke {@link #addWindowLayoutInfoListener(Context, Consumer)}.
     * Here we enforce that {@link #addWindowLayoutInfoListener(Context, Consumer)} can only be
     * called once for each {@link Context}.
     */
    @Override
    public void addWindowLayoutInfoListener(@NonNull @UiContext Context context,
            @NonNull Consumer<WindowLayoutInfo> consumer) {
        synchronized (mLock) {
            if (mWindowLayoutChangeListeners.containsKey(context)
                    // In theory this method can be called on the same consumer with different
                    // context.
                    || containsConsumer(consumer)) {
                return;
            }
            assertUiContext(context);
            Log.d(TAG, "Register WindowLayoutInfoListener on " + context);
            mFoldingFeatureProducer.getData((features) -> {
                WindowLayoutInfo newWindowLayout = getWindowLayoutInfo(context, features);
                consumer.accept(newWindowLayout);
            });
            mWindowLayoutChangeListeners.put(context, new DeduplicateConsumer<>(consumer));
        }
    }

    /**
     * Removes a listener no longer interested in receiving updates.
     *
     * @param consumer no longer interested in receiving updates to {@link WindowLayoutInfo}
     */
    @Override
    public void removeWindowLayoutInfoListener(
            @NonNull java.util.function.Consumer<WindowLayoutInfo> consumer) {
        final Consumer<WindowLayoutInfo> extConsumer;
        synchronized (mLock) {
            extConsumer = mJavaToExtConsumers.remove(consumer);
        }
        if (extConsumer != null) {
            removeWindowLayoutInfoListener(extConsumer);
        }
    }

    /**
     * Removes a listener no longer interested in receiving updates.
     *
     * @param consumer no longer interested in receiving updates to {@link WindowLayoutInfo}
     */
    @Override
    public void removeWindowLayoutInfoListener(@NonNull Consumer<WindowLayoutInfo> consumer) {
        synchronized (mLock) {
            DeduplicateConsumer<WindowLayoutInfo> consumerToRemove = null;
            for (DeduplicateConsumer<WindowLayoutInfo> c : mWindowLayoutChangeListeners.values()) {
                if (c.matchesConsumer(consumer)) {
                    consumerToRemove = c;
                    break;
                }
            }
            if (consumerToRemove != null) {
                mWindowLayoutChangeListeners.values().remove(consumerToRemove);
            }
        }
    }

    @GuardedBy("mLock")
    private boolean containsConsumer(@NonNull Consumer<WindowLayoutInfo> consumer) {
        for (DeduplicateConsumer<WindowLayoutInfo> c : mWindowLayoutChangeListeners.values()) {
            if (c.matchesConsumer(consumer)) {
                return true;
            }
        }
        return false;
    }

    @GuardedBy("mLock")
    @NonNull
    private Set<Context> getContextsListeningForLayoutChanges() {
        return mWindowLayoutChangeListeners.keySet();
    }

    @Nullable
    private Integer convertToExtensionState(int state) {
        if (state == COMMON_STATE_FLAT) {
            return FoldingFeature.STATE_FLAT;
        } else if (state == COMMON_STATE_HALF_OPENED) {
            return FoldingFeature.STATE_HALF_OPENED;
        } else {
            return null;
        }
    }

    private void onDisplayFeaturesChanged(List<CommonFoldingFeature> storedFeatures) {
        synchronized (mLock) {
            mLastReportedFoldingFeatures.clear();
            mLastReportedFoldingFeatures.addAll(storedFeatures);
            for (Context context : getContextsListeningForLayoutChanges()) {
                // Get the WindowLayoutInfo from the activity and pass the value to the
                // layoutConsumer.
                Consumer<WindowLayoutInfo> layoutConsumer = mWindowLayoutChangeListeners.get(
                        context);
                WindowLayoutInfo newWindowLayout = getWindowLayoutInfo(context, storedFeatures);
                layoutConsumer.accept(newWindowLayout);
            }
        }
    }

    /**
     * Translates the {@link DisplayFeature} into a {@link WindowLayoutInfo} when a
     * valid state is found.
     * @param context a proxy for the {@link android.view.Window} that contains the
     * {@link DisplayFeature}.
     */
    @NonNull
    private WindowLayoutInfo getWindowLayoutInfo(@NonNull @UiContext Context context,
            List<CommonFoldingFeature> storedFeatures) {
        List<DisplayFeature> displayFeatureList = getDisplayFeatures(context, storedFeatures);
        return new WindowLayoutInfo(displayFeatureList);
    }

    /**
     * The {@link WindowLayoutInfo} of a window of {@code windowBounds} in the task window (the
     * task's own, for the split controller), from the last reported features.
     */
    @NonNull
    public WindowLayoutInfo getCurrentWindowLayoutInfo(@NonNull Rect windowBounds) {
        synchronized (mLock) {
            return new WindowLayoutInfo(getDisplayFeatures(windowBounds,
                    mLastReportedFoldingFeatures));
        }
    }

    @Override
    @NonNull
    public WindowLayoutInfo getCurrentWindowLayoutInfo(@NonNull @UiContext Context context) {
        assertUiContext(context);
        synchronized (mLock) {
            return getWindowLayoutInfo(context, mLastReportedFoldingFeatures);
        }
    }

    /**
     * The task window's folds: the Foldable preview's, which may be half-opened, while it is
     * on (AOSP builds this once, from the device's display features).
     */
    @Override
    @NonNull
    public SupportedWindowFeatures getSupportedWindowFeatures() {
        final List<DisplayFoldFeature> displayFoldFeatures = ListUtil.map(
                mFoldingFeatureProducer.getDisplayFeatures(), DisplayFoldFeatureUtil::translate);
        return new SupportedWindowFeatures.Builder(displayFoldFeatures).build();
    }

    private void assertUiContext(@NonNull Context context) {
        if (!context.isUiContext()) {
            throw new IllegalArgumentException("Context must be a UI Context with display "
                    + "association, which should be an Activity, WindowContext or "
                    + "InputMethodService");
        }
    }

    /**
     * Returns the display features of {@code context}'s window: an activity's bounds in the
     * task window, any other UI context's the task window itself.
     */
    private List<DisplayFeature> getDisplayFeatures(
            @NonNull @UiContext Context context, List<CommonFoldingFeature> storedFeatures) {
        if (!shouldReportDisplayFeatures(context)) {
            return Collections.emptyList();
        }
        final Activity activity = activityOf(context);
        return getDisplayFeatures(activity != null ? TaskLayout.getBounds(activity)
                : TaskLayout.getTaskBounds(), storedFeatures);
    }

    private List<DisplayFeature> getDisplayFeatures(@NonNull Rect windowBounds,
            List<CommonFoldingFeature> storedFeatures) {
        List<DisplayFeature> features = new ArrayList<>();
        for (CommonFoldingFeature baseFeature : storedFeatures) {
            Integer state = convertToExtensionState(baseFeature.getState());
            if (state == null) {
                continue;
            }
            final Rect featureRect = baseFeature.getRect();
            transformToWindowSpaceRect(windowBounds, featureRect);

            if (isZero(featureRect)) {
                // TODO(b/228641877): Remove guarding when fixed.
                continue;
            }
            if (featureRect.left != 0 && featureRect.top != 0) {
                Log.wtf(TAG, "Bounding rectangle must start at the top or "
                        + "left of the window. BaseFeatureRect: " + baseFeature.getRect()
                        + ", FeatureRect: " + featureRect
                        + ", WindowBounds: " + windowBounds);
                continue;

            }
            if (featureRect.left == 0
                    && featureRect.width() != windowBounds.width()) {
                Log.w(TAG, "Horizontal FoldingFeature must have full width."
                        + " BaseFeatureRect: " + baseFeature.getRect()
                        + ", FeatureRect: " + featureRect
                        + ", WindowBounds: " + windowBounds);
                continue;
            }
            if (featureRect.top == 0
                    && featureRect.height() != windowBounds.height()) {
                Log.w(TAG, "Vertical FoldingFeature must have full height."
                        + " BaseFeatureRect: " + baseFeature.getRect()
                        + ", FeatureRect: " + featureRect
                        + ", WindowBounds: " + windowBounds);
                continue;
            }
            features.add(new FoldingFeature(featureRect, baseFeature.getType(), state));
        }
        return features;
    }

    /**
     * Checks whether display features should be reported for the activity.
     * TODO(b/238948678): Support reporting display features in all windowing modes.
     */
    private boolean shouldReportDisplayFeatures(@NonNull @UiContext Context context) {
        if (!context.isUiContext() || context.getDisplay() == null
                || context.getDisplay().getDisplayId() != DEFAULT_DISPLAY) {
            // Display features are not supported on secondary displays.
            return false;
        }
        // We do not report folding features for Activities in PiP because the bounds are
        // not updated fast enough and the window is too small for the UI to adapt.
        final Activity activity = activityOf(context);
        return activity == null || !activity.isInPictureInPictureMode();
    }

    /** The activity {@code context} is or wraps, or null for another UI context. */
    @Nullable
    private static Activity activityOf(@NonNull Context context) {
        while (!(context instanceof Activity) && context instanceof ContextWrapper wrapper
                && wrapper.getBaseContext() != null) {
            context = wrapper.getBaseContext();
        }
        return context instanceof Activity activity ? activity : null;
    }

    private final class NotifyOnActivityCreated extends EmptyLifecycleCallbacksAdapter {
        @Override
        public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
            super.onActivityCreated(activity, savedInstanceState);
            synchronized (mLock) {
                if (mWindowLayoutChangeListeners.containsKey(activity)) {
                    mFoldingFeatureProducer.getData(
                            WindowLayoutComponentImpl.this::onDisplayFeaturesChanged);
                }
            }
        }
    }
}
