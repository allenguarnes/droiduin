package android.view;

import android.content.Context;
import android.os.IBinder;
import android.os.Looper;
import android.window.InputTransferToken;
import android.window.TrustedPresentationThresholds;

import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * A context's {@link WindowManager} (AOSP {@code WindowManagerImpl}): it forwards to the app's
 * {@link WindowManagerGlobal}, naming the {@link Window} it belongs to (an Activity's or a
 * dialog's), whose window becomes the parent of the windows added here.
 */
@droiduin.Internal
public final class WindowManagerImpl implements WindowManager {
    private final WindowManagerGlobal mGlobal = WindowManagerGlobal.getInstance();
    private final Context mContext;
    private final Window mParentWindow;

    public WindowManagerImpl(Context context) {
        this(context, null);
    }

    private WindowManagerImpl(Context context, Window parentWindow) {
        mContext = context;
        mParentWindow = parentWindow;
    }

    /** The window manager of {@code parentWindow}, a window of this context. */
    public WindowManagerImpl createLocalWindowManager(Window parentWindow) {
        return new WindowManagerImpl(mContext, parentWindow);
    }

    @Override
    public void addView(View view, ViewGroup.LayoutParams params) {
        mGlobal.addView(view, params, mParentWindow);
    }

    @Override
    public void updateViewLayout(View view, ViewGroup.LayoutParams params) {
        mGlobal.updateViewLayout(view, params);
    }

    @Override
    public void removeView(View view) {
        mGlobal.removeView(view, false);
    }

    @Override
    public void removeViewImmediate(View view) {
        mGlobal.removeView(view, true);
    }

    /**
     * The window's bounds with no insets: an embedded Activity's place in the task window
     * (Activity Embedding, {@code droiduin.app.TaskLayout}), else the window's size.
     */
    @Override
    public WindowMetrics getCurrentWindowMetrics() {
        final android.graphics.Rect embedded = droiduin.app.TaskLayout.embeddedBoundsOf(mContext);
        if (embedded == null) {
            return WindowManager.super.getCurrentWindowMetrics();
        }
        return new WindowMetrics(embedded, new WindowInsets.Builder().build(),
                mContext.getResources().getDisplayMetrics().density);
    }

    /**
     * The context's display, as AOSP's {@code mContext.getDisplayNoVerify()}: through its base
     * context, not an Activity's {@code getResources} override (whose metrics the app may
     * keep from before a resize).
     */
    @Override
    @Deprecated
    public Display getDefaultDisplay() {
        return mContext.getDisplay();
    }

    // The interface's other defaults, declared here as AOSP does: reflection helpers such as
    // Unity's search only the declared methods of the object's class and its superclasses.

    @Override
    public WindowMetrics getMaximumWindowMetrics() {
        return WindowManager.super.getMaximumWindowMetrics();
    }

    @Override
    public void addCrossWindowBlurEnabledListener(Consumer<Boolean> listener) {
        WindowManager.super.addCrossWindowBlurEnabledListener(listener);
    }

    @Override
    public void addCrossWindowBlurEnabledListener(Executor executor, Consumer<Boolean> listener) {
        WindowManager.super.addCrossWindowBlurEnabledListener(executor, listener);
    }

    @Override
    public void removeCrossWindowBlurEnabledListener(Consumer<Boolean> listener) {
        WindowManager.super.removeCrossWindowBlurEnabledListener(listener);
    }

    @Override
    public boolean isCrossWindowBlurEnabled() {
        return WindowManager.super.isCrossWindowBlurEnabled();
    }

    @Override
    public void addProposedRotationListener(Executor executor, IntConsumer listener) {
        WindowManager.super.addProposedRotationListener(executor, listener);
    }

    @Override
    public void removeProposedRotationListener(IntConsumer listener) {
        WindowManager.super.removeProposedRotationListener(listener);
    }

    @Override
    public int addScreenRecordingCallback(Executor executor, Consumer<Integer> callback) {
        return WindowManager.super.addScreenRecordingCallback(executor, callback);
    }

    @Override
    public void removeScreenRecordingCallback(Consumer<Integer> callback) {
        WindowManager.super.removeScreenRecordingCallback(callback);
    }

    @Override
    public void registerTrustedPresentationListener(IBinder window,
            TrustedPresentationThresholds thresholds, Executor executor,
            Consumer<Boolean> listener) {
        WindowManager.super.registerTrustedPresentationListener(
                window, thresholds, executor, listener);
    }

    @Override
    public void unregisterTrustedPresentationListener(Consumer<Boolean> listener) {
        WindowManager.super.unregisterTrustedPresentationListener(listener);
    }

    @Override
    public InputTransferToken registerBatchedSurfaceControlInputReceiver(
            InputTransferToken hostToken, SurfaceControl surfaceControl,
            Choreographer choreographer, SurfaceControlInputReceiver receiver) {
        return WindowManager.super.registerBatchedSurfaceControlInputReceiver(
                hostToken, surfaceControl, choreographer, receiver);
    }

    @Override
    public InputTransferToken registerUnbatchedSurfaceControlInputReceiver(
            InputTransferToken hostToken, SurfaceControl surfaceControl, Looper looper,
            SurfaceControlInputReceiver receiver) {
        return WindowManager.super.registerUnbatchedSurfaceControlInputReceiver(
                hostToken, surfaceControl, looper, receiver);
    }

    @Override
    public void unregisterSurfaceControlInputReceiver(SurfaceControl surfaceControl) {
        WindowManager.super.unregisterSurfaceControlInputReceiver(surfaceControl);
    }

    @Override
    public boolean transferTouchGesture(InputTransferToken from, InputTransferToken to) {
        return WindowManager.super.transferTouchGesture(from, to);
    }
}
