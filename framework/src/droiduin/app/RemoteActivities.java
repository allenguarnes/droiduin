package droiduin.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Binder;
import android.os.Parcel;

/**
 * Starting another app's activity through droiduin-system's activity manager
 * ({@link AmClient}), for an intent no activity of this app takes, and this app's own activity
 * of another of its processes started for a result ({@link ActivityTask}). For
 * {@code startActivityForResult} the caller passes a {@link ResultTo} binder; the broker
 * calls it with the activity's result (or {@code RESULT_CANCELED} if the other app's process
 * died first), which the caller gets in {@code onActivityResult}. The other side runs in
 * {@link Launcher#startForOtherApp} and {@link ActivityTask}.
 *
 * <p>A start Android puts in the caller's task (for a result, or from an Activity without
 * {@code FLAG_ACTIVITY_NEW_TASK}) names the caller's window ({@link
 * droiduin.display.Window#exportedHandle}): a window the other app opens for it is a modal
 * child of the caller's, not a window of its own.
 */
final class RemoteActivities {
    private RemoteActivities() {}

    /**
     * Whether another app took {@code intent}. Throws SecurityException when its activity
     * is not exported or needs a permission the app lacks.
     */
    static boolean start(Activity caller, Intent intent, int requestCode) {
        ResultTo to = caller != null && requestCode >= 0 ? new ResultTo(caller) : null;
        boolean inTask = caller != null
                && (requestCode >= 0 || (intent.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) == 0);
        String window = inTask ? droiduin.display.Window.exportedHandle() : null;
        int status = AmClient.startActivity(intent, to, requestCode, window);
        if (status == AmClient.RESULT_DENIED) {
            throw new SecurityException("Permission Denial: starting " + intent
                    + ": not exported, or a permission is required");
        }
        return status == AmClient.RESULT_OK;
    }

    /**
     * Starts this app's activity {@code intent} in another of its processes for a result going
     * to {@code result} on {@code main}. Whether the broker accepted the start.
     */
    static boolean startForCallback(Intent intent,
            java.util.function.BiConsumer<Integer, Intent> result, ClassLoader loader,
            android.os.Handler main) {
        Binder to = new CallbackResultTo(result, loader, main);
        int status = AmClient.startActivity(intent, to, 0,
                droiduin.display.Window.exportedHandle());
        return status == AmClient.RESULT_OK;
    }

    /** A binder through which the broker delivers an activity's result to {@code caller}. */
    static Binder resultReceiver(Activity caller) {
        return new ResultTo(caller);
    }

    /** Where the broker sends a callback-started activity's result. */
    private static final class CallbackResultTo extends Binder {
        final java.util.function.BiConsumer<Integer, Intent> mResult;
        final ClassLoader mLoader;
        final android.os.Handler mMain;

        CallbackResultTo(java.util.function.BiConsumer<Integer, Intent> result,
                ClassLoader loader, android.os.Handler main) {
            mResult = result;
            mLoader = loader;
            mMain = main;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (!AmClient.fromSystem() || code != AmClient.SEND_RESULT) {
                return false;
            }
            data.readInt(); // requestCode
            int resultCode = data.readInt();
            Intent result = data.readInt() != 0 ? AmClient.readIntent(data, mLoader) : null;
            if (android.util.Log.DIAGNOSTICS) {
                android.util.Log.i("RemoteActivities", "Callback result " + resultCode
                        + " from another process");
            }
            mMain.post(() -> mResult.accept(resultCode, result));
            return true;
        }
    }

    /** Where the broker sends an activity's result. */
    private static final class ResultTo extends Binder {
        final Activity mCaller;

        ResultTo(Activity caller) {
            mCaller = caller;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (!AmClient.fromSystem() || code != AmClient.SEND_RESULT) {
                return false;
            }
            int requestCode = data.readInt();
            int resultCode = data.readInt();
            Intent result = data.readInt() != 0
                    ? AmClient.readIntent(data, mCaller.getClassLoader()) : null;
            if (android.util.Log.DIAGNOSTICS) {
                android.util.Log.i("RemoteActivities", "Result " + resultCode + " for request "
                        + requestCode + " from another app");
            }
            ActivityTask.postResult(mCaller, requestCode, resultCode, result);
            return true;
        }
    }
}
