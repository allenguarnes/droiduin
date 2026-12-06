package com.example.surfacecontrol;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;

import java.util.ArrayList;

/**
 * SurfaceView lifecycle guarantees (tests/framework/surfacecontrol.sh, headless): every
 * SurfaceView here has a {@link Checker} callback that does what video players do,
 * {@code new Surface(getSurfaceControl())} in surfaceCreated, and checks AOSP's contract:
 * created and destroyed alternate (changed only in between), and the view's SurfaceControl is
 * valid from before surfaceCreated until after surfaceDestroyed, the same one throughout. The
 * views are {@link PlayerView}s, whose own video layer follows what the view is told of its
 * window: surfaceCreated must come after the view was last told its window is visible (AOSP
 * tells it on every attach and creates the surface at a later pre-draw). The steps below drive the sequences a feed of videos goes through: visibility flips, detach
 * and reattach (in one frame, across frames, into another parent, from a pre-draw listener),
 * a recycling list scrolled, the Activity stopped and started, and relaunched by
 * {@code recreate()} with a pooled SurfaceView moved into the new instance. Each step logs
 * "step NAME"; the end logs "done: created C destroyed D violations V", every broken rule
 * "VIOLATION: ...".
 *
 * <p>First, the exact callbacks of each cause that can change a SurfaceView's surface (AOSP
 * android-15 {@code SurfaceView.updateSurface}), on a probe view with a {@link Recorder}: each
 * case step logs "case NAME: EVENTS" (created, changed, redraw, destroyed, and this
 * Activity's onPause/onStop/onRestart/onStart/onResume) once the next step starts, with the
 * default lifecycle and with {@link SurfaceView#SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT}.
 */
public class LifecycleActivity extends Activity {
    static final String TAG = "ScLife";

    /** Survive the relaunch, as a view pool and its player would. */
    static SurfaceView sPooled;
    static Checker sPooledChecker;
    static boolean sRelaunched;
    static boolean sSecondRelaunch;
    static int sViolations;
    static int sCreated;
    static int sDestroyed;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ArrayList<Runnable> mSteps = new ArrayList<>();
    private FrameLayout mRoot;
    private FrameLayout mOther;
    private FrameLayout mProbeParent;
    private PlayerView mProbe;
    /** The case step running (its events are logged when the next step starts), or null. */
    private String mCase;
    private final StringBuilder mEvents = new StringBuilder();

    /** Records the callbacks (and lifecycle events) of the case running. */
    private void event(String what) {
        if (mCase != null) {
            mEvents.append(mEvents.length() == 0 ? "" : " ").append(what);
        }
    }

    /** Logs the case that ran ("case NAME: EVENTS", "-" for none) and starts no other. */
    private void endCase() {
        if (mCase != null) {
            Log.d(TAG, "case " + mCase + ": " + (mEvents.length() == 0 ? "-" : mEvents));
            mCase = null;
            mEvents.setLength(0);
        }
    }

    /** A SurfaceHolder callback recording what the probe view is told. */
    final class Recorder implements SurfaceHolder.Callback2 {
        @Override
        public void surfaceCreated(SurfaceHolder holder) {
            event("created");
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            event("changed");
        }

        @Override
        public void surfaceRedrawNeeded(SurfaceHolder holder) {
            event("redraw");
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            event("destroyed");
        }
    }

    @Override
    protected void onPause() {
        event("onPause");
        super.onPause();
    }

    @Override
    protected void onStop() {
        event("onStop");
        super.onStop();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        event("onRestart");
    }

    @Override
    protected void onStart() {
        super.onStart();
        event("onStart");
    }

    @Override
    protected void onResume() {
        super.onResume();
        event("onResume");
    }

    static void violation(String what) {
        sViolations++;
        Log.e(TAG, "VIOLATION: " + what);
    }

    /**
     * A video view as players write them: its video layer (a SurfaceControl of its own, put
     * under the view's) lives while the view's window shows it, built when the view is told
     * its window is visible and released when told it is gone (AOSP tells it so on attach and
     * detach too), and surfaceCreated gives the decoder {@code new Surface(layer)}.
     */
    static final class PlayerView extends SurfaceView {
        int mWindowVisibility = View.GONE;
        SurfaceControl mVideo;

        PlayerView(Context context) {
            super(context);
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            mWindowVisibility = visibility;
            if (visibility == View.VISIBLE && (mVideo == null || !mVideo.isValid())) {
                mVideo = new SurfaceControl.Builder().setName("video").setBufferSize(16, 16)
                        .build();
            } else if (visibility != View.VISIBLE && mVideo != null) {
                mVideo.release(); // the reference stays: the next VISIBLE builds a new one
            }
        }
    }

    /** A SurfaceHolder callback checking the contract for one view. */
    static final class Checker implements SurfaceHolder.Callback {
        final String mName;
        final SurfaceView mView;
        boolean mCreated;
        SurfaceControl mControl;
        Surface mSurface;

        Checker(String name, SurfaceView view) {
            mName = name;
            mView = view;
            view.getHolder().addCallback(this);
        }

        @Override
        public void surfaceCreated(SurfaceHolder holder) {
            sCreated++;
            if (mCreated) {
                violation(mName + ": surfaceCreated twice without surfaceDestroyed");
            }
            mCreated = true;
            SurfaceControl sc = mView.getSurfaceControl();
            if (sc == null || !sc.isValid()) {
                violation(mName + ": surfaceCreated with control " + sc
                        + (sc != null ? " (released)" : ""));
            }
            mControl = sc;
            try {
                mSurface = new Surface(sc);
            } catch (RuntimeException e) {
                violation(mName + ": new Surface(getSurfaceControl()) in surfaceCreated threw "
                        + e);
            }
            if (mView instanceof PlayerView) {
                PlayerView p = (PlayerView) mView;
                if (p.mWindowVisibility != View.VISIBLE) {
                    violation(mName + ": surfaceCreated while last told its window is "
                            + p.mWindowVisibility);
                }
                try {
                    new Surface(p.mVideo).release();
                } catch (RuntimeException e) {
                    violation(mName + ": new Surface(video layer) in surfaceCreated threw " + e);
                }
            }
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            if (!mCreated) {
                violation(mName + ": surfaceChanged without surfaceCreated");
            }
            check("surfaceChanged");
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            sDestroyed++;
            if (!mCreated) {
                violation(mName + ": surfaceDestroyed without surfaceCreated");
            }
            check("surfaceDestroyed");
            mCreated = false;
            mControl = null;
            if (mSurface != null) {
                mSurface.release();
                mSurface = null;
            }
        }

        private void check(String where) {
            SurfaceControl sc = mView.getSurfaceControl();
            if (sc == null || !sc.isValid() || (mControl != null && sc != mControl)) {
                violation(mName + ": " + where + " with control " + sc
                        + (sc == null ? "" : sc.isValid() ? " (another one)" : " (released)"));
            }
            if (mControl != null && !mControl.isValid()) {
                violation(mName + ": " + where + ": the control given at creation was released");
            }
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        mRoot = new FrameLayout(this);
        mOther = new FrameLayout(this);
        column.addView(mRoot, new LinearLayout.LayoutParams(300, 200));
        column.addView(mOther, new LinearLayout.LayoutParams(300, 200));
        if (!sRelaunched) {
            mProbeParent = new FrameLayout(this);
            mProbe = new PlayerView(this);
            new Checker("probe", mProbe);
            mProbe.getHolder().addCallback(new Recorder());
            mProbeParent.addView(mProbe, new FrameLayout.LayoutParams(300, 100));
            column.addView(mProbeParent, new LinearLayout.LayoutParams(300, 100));
        }
        if (sPooled == null) {
            sPooled = new PlayerView(getApplicationContext());
            sPooledChecker = new Checker("pooled", sPooled);
        } else if (sPooled.getParent() != null) {
            // A pool hands the view to the new Activity: out of the old one's tree first.
            ((ViewGroup) sPooled.getParent()).removeView(sPooled);
        }
        mRoot.addView(sPooled, new FrameLayout.LayoutParams(300, 200));
        setContentView(column);
        if (sRelaunched) {
            step("after relaunch", null);
            afterRelaunch();
        } else {
            beforeRelaunch();
        }
        mHandler.postDelayed(this::runNext, 300);
    }

    private void step(final String name, final Runnable r) {
        mSteps.add(() -> {
            endCase();
            Log.d(TAG, "step " + name);
            if (r != null) {
                r.run();
            }
        });
    }

    /** A step whose callbacks are logged as "case NAME: ..." when the next step starts. */
    private void caseStep(final String name, final Runnable r) {
        mSteps.add(() -> {
            endCase();
            Log.d(TAG, "step " + name);
            mCase = name;
            r.run();
        });
    }

    /** A step that lets the case running go on (an Activity stopping or starting). */
    private void waitStep() {
        mSteps.add(() -> Log.d(TAG, "step wait"));
    }

    /**
     * One case per cause that can change the surface, default lifecycle first, then
     * FOLLOWS_ATTACHMENT; the expected events are in tests/framework/surfacecontrol.sh.
     */
    private void surfaceCauses() {
        final PlayerView v = mProbe;
        final FrameLayout parent = mProbeParent;
        for (final String mode : new String[] {"default", "attachment"}) {
            if (mode.equals("attachment")) {
                caseStep("attachment: own gone", () -> v.setVisibility(View.GONE));
                caseStep("attachment: lifecycle set while gone", () ->
                        v.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT));
                caseStep("attachment: own visible from gone", () -> v.setVisibility(View.VISIBLE));
            }
            final String p = mode + ": ";
            caseStep(p + "own invisible", () -> v.setVisibility(View.INVISIBLE));
            caseStep(p + "own visible", () -> v.setVisibility(View.VISIBLE));
            caseStep(p + "own gone", () -> v.setVisibility(View.GONE));
            caseStep(p + "own visible again", () -> v.setVisibility(View.VISIBLE));
            caseStep(p + "ancestor invisible", () -> parent.setVisibility(View.INVISIBLE));
            caseStep(p + "ancestor visible", () -> parent.setVisibility(View.VISIBLE));
            caseStep(p + "ancestor gone", () -> parent.setVisibility(View.GONE));
            caseStep(p + "ancestor visible from gone", () -> parent.setVisibility(View.VISIBLE));
            caseStep(p + "alpha 0", () -> v.setAlpha(0f));
            caseStep(p + "alpha 1", () -> v.setAlpha(1f));
            caseStep(p + "zero size", () -> v.setLayoutParams(new FrameLayout.LayoutParams(0, 0)));
            caseStep(p + "size back", () ->
                    v.setLayoutParams(new FrameLayout.LayoutParams(300, 100)));
            caseStep(p + "resize", () -> v.setLayoutParams(new FrameLayout.LayoutParams(200, 100)));
            caseStep(p + "resize back", () ->
                    v.setLayoutParams(new FrameLayout.LayoutParams(300, 100)));
            caseStep(p + "activity stop", () ->
                    startActivity(new Intent(this, CoverActivity.class)));
            waitStep();
            caseStep(p + "activity start", () -> CoverActivity.finishIt());
            waitStep();
            caseStep(p + "detach", () -> parent.removeView(v));
            caseStep(p + "attach", () ->
                    parent.addView(v, new FrameLayout.LayoutParams(300, 100)));
        }
        caseStep("attachment: own invisible before default", () ->
                v.setVisibility(View.INVISIBLE));
        caseStep("default: lifecycle set while invisible", () ->
                v.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_DEFAULT));
        caseStep("default: own visible after attachment", () -> v.setVisibility(View.VISIBLE));
        caseStep("probe removed", () ->
                ((ViewGroup) mProbeParent.getParent()).removeView(mProbeParent));
    }

    private void runNext() {
        if (mSteps.isEmpty()) {
            return;
        }
        mSteps.remove(0).run();
        mHandler.postDelayed(this::runNext, 150);
    }

    private void beforeRelaunch() {
        final SurfaceView v = sPooled;
        surfaceCauses();
        step("invisible", () -> v.setVisibility(View.INVISIBLE));
        step("visible", () -> v.setVisibility(View.VISIBLE));
        step("gone and visible in one frame", () -> {
            v.setVisibility(View.GONE);
            v.setVisibility(View.VISIBLE);
        });
        step("parent invisible", () -> mRoot.setVisibility(View.INVISIBLE));
        step("parent visible", () -> mRoot.setVisibility(View.VISIBLE));
        step("reattach in one frame", () -> {
            mRoot.removeView(v);
            mRoot.addView(v, new FrameLayout.LayoutParams(300, 200));
        });
        step("detach", () -> mRoot.removeView(v));
        step("attach to another parent", () ->
                mOther.addView(v, new FrameLayout.LayoutParams(300, 200)));
        step("move back from a pre-draw listener", () -> {
            final ViewTreeObserver vto = mRoot.getViewTreeObserver();
            vto.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    mRoot.getViewTreeObserver().removeOnPreDrawListener(this);
                    mOther.removeView(v);
                    mRoot.addView(v, new FrameLayout.LayoutParams(300, 200));
                    return true;
                }
            });
            mRoot.invalidate();
        });
        step("recycling list", this::showList);
        for (int i = 0; i < 12; i++) {
            final int dy = i % 6 < 3 ? 130 : -130;
            step("scroll " + i, () -> mList.scrollListBy(dy));
        }
        step("list gone", () -> {
            mOther.removeView(mList);
            mList = null;
        });
        step("stop", () -> startActivity(new Intent(this, CoverActivity.class)));
        step("wait", null);
        step("start", () -> CoverActivity.finishIt());
        step("wait", null);
        step("relaunch", () -> {
            sRelaunched = true;
            recreate();
        });
    }

    private void afterRelaunch() {
        step("invisible after relaunch", () -> sPooled.setVisibility(View.INVISIBLE));
        step("visible after relaunch", () -> sPooled.setVisibility(View.VISIBLE));
        if (!sSecondRelaunch) {
            step("relaunch again", () -> {
                sSecondRelaunch = true;
                recreate();
            });
        } else {
            step("finish", this::finishAll);
        }
    }

    private void finishAll() {
        sPooled.setVisibility(View.GONE);
        mHandler.postDelayed(() -> {
            Log.d(TAG, "done: created " + sCreated + " destroyed " + sDestroyed
                    + " violations " + sViolations);
            finish();
        }, 300);
    }

    private ListView mList;

    /** A recycling list of SurfaceView rows (each with its Checker), 3 visible at a time. */
    private void showList() {
        mList = new ListView(this);
        mList.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return 30;
            }

            @Override
            public Object getItem(int position) {
                return position;
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                if (convertView != null) {
                    return convertView;
                }
                Context c = parent.getContext();
                SurfaceView row = new PlayerView(c);
                row.setLayoutParams(new ListView.LayoutParams(300, 70));
                new Checker("row@" + Integer.toHexString(System.identityHashCode(row)), row);
                return row;
            }
        });
        mOther.addView(mList, new FrameLayout.LayoutParams(300, 200));
    }

    /** An opaque Activity over this one, to stop and start it. */
    public static class CoverActivity extends Activity {
        static CoverActivity sInstance;

        static void finishIt() {
            if (sInstance != null) {
                sInstance.finish();
            }
        }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            sInstance = this;
            View v = new View(this);
            v.setBackgroundColor(0xff000000);
            setContentView(v);
        }

        @Override
        protected void onDestroy() {
            sInstance = null;
            super.onDestroy();
        }
    }
}
