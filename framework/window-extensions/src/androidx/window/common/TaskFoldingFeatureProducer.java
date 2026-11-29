package androidx.window.common;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;

import androidx.window.common.layout.CommonFoldingFeature;
import androidx.window.common.layout.DisplayFoldFeatureCommon;

import droiduin.app.TaskLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The folding features of the task window, in its coordinates: none, but the Foldable
 * preview's hinge while it is on ({@link TaskLayout#getFoldBounds}), a fold (AOSP's
 * {@code fold-[...]} display feature) flat or half-opened. In place of AOSP's
 * {@code DeviceStateManagerFoldingFeatureProducer}, which reads the device's display features
 * and its posture from the device state service; the task window is the display here.
 * Listeners hear of every layout change, as the size of the window the hinge runs across may
 * have changed with it.
 */
public final class TaskFoldingFeatureProducer extends BaseDataProducer<List<CommonFoldingFeature>> {
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Runnable mLayoutListener = new Runnable() {
        @Override
        public void run() {
            notifyDataChanged(features());
        }
    };

    public TaskFoldingFeatureProducer() {
        TaskLayout.addListener(mLayoutListener);
    }

    /** The features now: the hinge while the Foldable preview is on, else none. */
    private static List<CommonFoldingFeature> features() {
        final List<CommonFoldingFeature> features = new ArrayList<>(1);
        final Rect fold = TaskLayout.getFoldBounds();
        if (fold != null) {
            final int state = TaskLayout.getFoldPosture() == TaskLayout.FOLD_HALF_OPENED
                    ? CommonFoldingFeature.COMMON_STATE_HALF_OPENED
                    : CommonFoldingFeature.COMMON_STATE_FLAT;
            features.add(new CommonFoldingFeature(CommonFoldingFeature.COMMON_TYPE_FOLD, state,
                    fold));
        }
        return features;
    }

    /** AOSP's {@code getDisplayFeatures}: the display's folds, whatever their state. */
    public List<DisplayFoldFeatureCommon> getDisplayFeatures() {
        final List<DisplayFoldFeatureCommon> folds = new ArrayList<>(1);
        for (CommonFoldingFeature fold : features()) {
            folds.add(DisplayFoldFeatureCommon.create(fold, true));
        }
        return folds;
    }

    @Override
    public void getData(Consumer<List<CommonFoldingFeature>> dataConsumer) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dataConsumer.accept(features());
        } else {
            mMain.post(() -> dataConsumer.accept(features()));
        }
    }

    @Override
    public Optional<List<CommonFoldingFeature>> getCurrentData() {
        return Optional.of(features());
    }
}
