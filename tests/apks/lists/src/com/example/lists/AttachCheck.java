package com.example.lists;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.widget.FrameLayout;
import java.util.HashSet;
import java.util.Set;

/**
 * Attach bookkeeping, checked with a view that throws on a second attach like RecyclerView
 * (whose onAttachedToWindow adds it to GapWorker's list and fails if it is already there). Each
 * path must attach a view once and detach it before it can attach again:
 * <ul>
 *   <li>a child added by its parent's own onAttachedToWindow, during the Activity window's
 *       first traversal and when the parent is added to an attached group;</li>
 *   <li>a child removed while animating (kept as a disappearing child) whose group then
 *       leaves the window: it is detached with the group and can be added again;</li>
 *   <li>a window removed during its own first traversal: its tree is detached, so adding the
 *       same view as a window again attaches it once.</li>
 *   <li>a view added with {@code WindowManager.addView} has its window's insets controller
 *       right after addView and once attached: the same one, not the Activity's.</li>
 * </ul>
 */
final class AttachCheck {
    private AttachCheck() {}

    /** Attached once at most, like RecyclerView with GapWorker. */
    static final class Worker extends View {
        private static final Set<Worker> sAttached = new HashSet<>();
        int attaches;

        Worker(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!sAttached.add(this)) {
                throw new IllegalStateException("Worker already present in worker list!");
            }
            attaches++;
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            sAttached.remove(this);
        }
    }

    /** Builds its worker child when it is first attached, like a lazily built view. */
    static final class LazyHost extends FrameLayout {
        Worker worker;

        LazyHost(Context context) {
            super(context);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (worker == null) {
                worker = new Worker(getContext());
                addView(worker);
            }
        }
    }

    private static LazyHost sInWindow;

    /** Adds a hidden lazy host to {@code root} before the window's first traversal. */
    static void install(ViewGroup root) {
        sInWindow = new LazyHost(root.getContext());
        sInWindow.setVisibility(View.GONE);
        root.addView(sInWindow);
    }

    /** Runs the attached-window checks, logs one line, then runs {@code next}. */
    static void run(final Activity activity, final ViewGroup root, final Runnable next) {
        final StringBuilder out = new StringBuilder("attach");
        out.append(" window=").append(sInWindow.worker.attaches);

        // A lazy host added to an attached group.
        LazyHost added = new LazyHost(activity);
        root.addView(added, new ViewGroup.LayoutParams(0, 0));
        out.append(" added=").append(added.worker.attaches);
        root.removeView(added);

        // A disappearing child leaves the window with its group.
        FrameLayout box = new FrameLayout(activity);
        root.addView(box, new ViewGroup.LayoutParams(0, 0));
        Worker moving = new Worker(activity);
        box.addView(moving);
        AlphaAnimation fade = new AlphaAnimation(1, 0);
        fade.setDuration(60_000);
        moving.startAnimation(fade);
        box.removeView(moving);
        out.append(" disappearing=").append(moving.isAttachedToWindow());
        root.removeView(box);
        out.append(',').append(moving.isAttachedToWindow());
        moving.clearAnimation();
        root.addView(moving, new ViewGroup.LayoutParams(0, 0));
        out.append(',').append(moving.attaches);
        root.removeView(moving);

        // A window removed during its first traversal, then added again.
        final WindowManager wm = activity.getWindowManager();
        final FrameLayout content = new FrameLayout(activity);
        final Worker inDying = new Worker(activity);
        content.addView(inDying);
        final ViewTreeObserver.OnGlobalLayoutListener remove =
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        content.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        wm.removeViewImmediate(content);
                    }
                };
        content.getViewTreeObserver().addOnGlobalLayoutListener(remove);
        wm.addView(content, new WindowManager.LayoutParams(40, 40));
        afterFrame(new Runnable() {
            @Override
            public void run() {
                out.append(" dying=").append(inDying.isAttachedToWindow());
                wm.addView(content, new WindowManager.LayoutParams(40, 40));
                final WindowInsetsController added = barsBehavior(content);
                afterFrame(new Runnable() {
                    @Override
                    public void run() {
                        out.append(',').append(inDying.attaches);
                        WindowInsetsController attached = barsBehavior(content);
                        out.append(" insets=").append(added != null).append(',')
                                .append(attached == added).append(',')
                                .append(attached != activity.getWindow().getInsetsController())
                                .append(',').append(attached.getSystemBarsBehavior());
                        wm.removeView(content);
                        Log.d(MainActivity.TAG, out.toString());
                        next.run();
                    }
                });
            }
        });
    }

    /**
     * The controller of the window {@code root} is added to (as Candy Crush's popup asks
     * between addView and the first traversal, and after), with its bars swipe-revealed.
     */
    private static WindowInsetsController barsBehavior(View root) {
        WindowInsetsController c = root.getWindowInsetsController();
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        return c;
    }

    /** Runs {@code r} after the next frame's traversals. */
    private static void afterFrame(final Runnable r) {
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                new Handler(Looper.getMainLooper()).post(r);
            }
        });
    }
}
