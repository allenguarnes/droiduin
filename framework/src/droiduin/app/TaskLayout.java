package droiduin.app;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.IBinder;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The app task's window layout as Jetpack WindowManager's window extensions see it (the
 * {@code androidx.window.extensions} system library, built from framework/window-extensions):
 * the task window's bounds, each activity's bounds in it, and the Foldable preview's hinge.
 *
 * <p>Activity Embedding: an activity may take a part of the task window instead of all of it
 * ({@link #setBounds}), as AOSP's TaskFragments place the activities in them. That part is the
 * activity's window: its root is measured and drawn there and takes the input there
 * ({@link droiduin.view.ViewRoot#setEmbeddedBounds}), and its Resources' configuration and
 * metrics have that size, as AOSP's {@code TaskFragment.computeConfigResourceOverrides} gives
 * an embedded activity. An activity the ones above it don't cover stays visible, and resumed
 * when none of them overlaps it (two activities side by side are both resumed, as Android
 * 10+'s multi-resume has them). The library's split controller is the organizer
 * ({@link Organizer}, the role of AOSP's {@code TaskFragmentOrganizer}): the task asks it
 * where an activity goes before starting it, and tells it when the window was resized, before
 * the activities hear of the configuration change.
 *
 * <p>The hinge: while the title bar's Foldable preview is on, the task window has a fold
 * across the middle of its longer side, zero wide, as a Pixel Fold reports its inner screen's
 * ({@link #getFoldBounds}), flat or half-opened ({@link #getFoldPosture}). The task window is
 * the display here: a desktop window is all an app's display is.
 *
 * <p>Main thread only, but for the getters of the task's bounds and the fold.
 */
public final class TaskLayout {
    public static final int FOLD_NONE = 0;
    public static final int FOLD_FLAT = 1;
    public static final int FOLD_HALF_OPENED = 2;

    /** Decides where activities go in the task window (the split controller). */
    public interface Organizer {
        /**
         * {@code intent}, resolved to {@code info}, is about to start an activity in the task,
         * from {@code caller} (null when not started by one of the task's activities), in a
         * record whose token will be {@code token} ({@link TaskLayout#getToken}). Returns the
         * bounds the new activity takes in the task window, or null to fill it; it may move
         * other activities first ({@link TaskLayout#setBounds}).
         */
        Rect onStartActivity(Activity caller, Intent intent, ActivityInfo info, IBinder token);

        /**
         * The record with {@code token} left the task (its activity finished, or was cleared
         * from the stack), before the task updates what shows: other activities may take its
         * place ({@link TaskLayout#setBounds}) or finish with it.
         */
        void onActivityRemoved(IBinder token);

        /**
         * The task window was resized, or the fold changed: activities may need other bounds.
         * Runs before the activities hear of the configuration change.
         */
        void onTaskResized();
    }

    private static Organizer sOrganizer;
    private static final CopyOnWriteArrayList<Runnable> sListeners =
            new CopyOnWriteArrayList<>();

    private TaskLayout() {
    }

    /** Makes {@code organizer} decide where activities go; null: they fill the window. */
    public static void setOrganizer(Organizer organizer) {
        sOrganizer = organizer;
    }

    static Organizer organizer() {
        return sOrganizer;
    }

    /**
     * Runs {@code listener} on the main thread whenever the layout changed: the task window's
     * size, the fold, or an activity's bounds.
     */
    public static void addListener(Runnable listener) {
        sListeners.addIfAbsent(listener);
    }

    public static void removeListener(Runnable listener) {
        sListeners.remove(listener);
    }

    /** Tells the listeners the layout changed. */
    static void changed() {
        for (Runnable listener : sListeners) {
            listener.run();
        }
    }

    /** The Foldable preview was turned on or off, or its posture changed. */
    public static void foldChanged() {
        ActivityTask task = ActivityTask.current();
        if (task != null) {
            task.taskResized();
        } else {
            changed();
        }
    }

    /** The task window's bounds, px: at 0, 0, its size. */
    public static Rect getTaskBounds() {
        ActivityTask task = ActivityTask.current();
        return task != null ? task.taskBounds() : new Rect();
    }

    /** {@link #FOLD_NONE}, {@link #FOLD_FLAT} or {@link #FOLD_HALF_OPENED}. */
    public static int getFoldPosture() {
        ActivityTask task = ActivityTask.current();
        return task != null ? task.foldPosture() : FOLD_NONE;
    }

    /**
     * The hinge in the task window, px, or null without one: across the middle of the longer
     * side, zero wide (vertical in a landscape window, horizontal in a portrait one).
     */
    public static Rect getFoldBounds() {
        if (getFoldPosture() == FOLD_NONE) {
            return null;
        }
        Rect task = getTaskBounds();
        if (task.isEmpty()) {
            return null;
        }
        if (task.width() >= task.height()) {
            int x = task.centerX();
            return new Rect(x, task.top, x, task.bottom);
        }
        int y = task.centerY();
        return new Rect(task.left, y, task.right, y);
    }

    /**
     * {@code activity}'s bounds in the task window: its own (embedded), else the task's; the
     * task's for an activity not in the task.
     */
    public static Rect getBounds(Activity activity) {
        ActivityTask task = ActivityTask.current();
        return task != null ? task.boundsOf(activity) : new Rect();
    }

    /** Whether {@code activity} has bounds of its own, short of the task window. */
    public static boolean isEmbedded(Activity activity) {
        ActivityTask task = ActivityTask.current();
        return task != null && task.isEmbedded(activity);
    }

    /**
     * Gives {@code activity} {@code bounds} in the task window (null, or the task's: it fills
     * it). Its window moves there, its configuration follows (it may relaunch, as for any
     * size change), and the task's visibility is updated. Nothing for an activity not in the
     * task.
     */
    public static void setBounds(Activity activity, Rect bounds) {
        ActivityTask task = ActivityTask.current();
        if (task != null) {
            task.setBounds(activity, bounds);
        }
    }

    /**
     * {@code activity}'s token: the same for the record it runs in across relaunches (AOSP's
     * activity token); null for an activity not in the task.
     */
    public static IBinder getToken(Activity activity) {
        ActivityTask task = ActivityTask.current();
        return task != null ? task.tokenOf(activity) : null;
    }

    /** The current activity of the record with {@code token}, or null. */
    public static Activity getActivity(IBinder token) {
        ActivityTask task = ActivityTask.current();
        return task != null ? task.activityOf(token) : null;
    }

    /** The task's live activities, bottom first. */
    public static List<Activity> getActivities() {
        ActivityTask task = ActivityTask.current();
        return task != null ? task.activities() : List.of();
    }

    /**
     * The window bounds of {@code context}'s activity (an Activity, or a context wrapping
     * one) when it is embedded, else null.
     */
    public static Rect embeddedBoundsOf(Context context) {
        while (context instanceof ContextWrapper wrapper && !(context instanceof Activity)) {
            context = wrapper.getBaseContext();
        }
        if (context instanceof Activity activity && isEmbedded(activity)) {
            return getBounds(activity);
        }
        return null;
    }
}
