package com.example.animation;

import android.animation.Animator;
import android.animation.AnimatorInflater;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.LayoutTransition;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.TimeAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.AnimatedStateListDrawable;
import android.graphics.drawable.AnimatedVectorDrawable;
import android.graphics.drawable.AnimationDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.util.FloatProperty;
import android.util.Log;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.AnimationSet;
import android.view.animation.AnimationUtils;
import android.view.animation.AnticipateInterpolator;
import android.view.animation.AnticipateOvershootInterpolator;
import android.view.animation.BounceInterpolator;
import android.view.animation.CycleInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.view.animation.Transformation;
import android.view.animation.TranslateAnimation;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import droiduin.view.Frames;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Drives the animation framework with a manual frame clock: it installs a frame driver that
 * only counts requests, and runs frames itself with {@link Frames#doFrame} at fixed times. Logs
 * interpolated values at known fractions, AnimatorSet ordering, inflated animators (keyframes,
 * path motion), animated vectors (a rotation, a trim, a path morph) rendered mid-animation, a
 * patterned ripple mid-enter (soft edge), mid-exit, after its exit and focused, an animated
 * selector (the framework checkbox) from
 * unchecked to checked, frame animations and transitions, View.animate(), view animations
 * (android.view.animation) drawn through a parent, and the frame
 * requests of an idle app. Then times 20 concurrent animators and an animated vector frame.
 * Expects density 2 (xhdpi).
 */
public class MainActivity extends Activity {
    static final String TAG = "Animation";
    private static final int W = 400;
    private static final int H = 200;

    private long mBase;
    private final ArrayList<Drawable.Callback> mCallbacks = new ArrayList<>();
    private int mFrameRequests;
    private View mView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (System.getProperty("animation.live") != null) {
            setTheme(android.R.style.Theme_Material_Light_NoActionBar);
            super.onCreate(savedInstanceState);
            live();
            return;
        }
        super.onCreate(savedInstanceState);
        mView = new View(this);
        setContentView(mView);
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                try {
                    // The frame clock: requests are counted, frames run by hand.
                    Frames.setDriver(new Runnable() {
                        @Override
                        public void run() {
                            mFrameRequests++;
                        }
                    });
                    mBase = System.nanoTime();
                    frame(0);
                    check();
                    checkIdle();
                } catch (Throwable e) {
                    Log.e(TAG, "failed", e);
                    finish();
                }
            }
        });
    }

    /**
     * The live check (animation.sh under cage): an unchecked framework CheckBox to click and a
     * twin checked from the start, with animations 10 times slower. Logs whether onDraw gets a
     * hardware-accelerated canvas, both positions, the click, and the frames drawn while the
     * checkbox transition ran.
     */
    private void live() {
        try {
            setDurationScale(10f);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        // The canvas a window hands View.onDraw is hardware accelerated, as on a phone.
        FrameLayout root = new FrameLayout(this) {
            private boolean mLogged;

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (!mLogged) {
                    mLogged = true;
                    log("live onDraw accelerated=" + canvas.isHardwareAccelerated());
                }
            }
        };
        root.setBackgroundColor(Color.WHITE);
        final CheckBox box = new CheckBox(this);
        final CheckBox twin = new CheckBox(this);
        twin.setChecked(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = 200;
        lp.topMargin = 200;
        root.addView(box, lp);
        lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = 400;
        lp.topMargin = 200;
        root.addView(twin, lp);
        setContentView(root);
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                log("live checked=" + checked);
            }
        });
        final int[] frames = new int[1];
        root.getViewTreeObserver().addOnDrawListener(
                new android.view.ViewTreeObserver.OnDrawListener() {
                    @Override
                    public void onDraw() {
                        Drawable d = box.getButtonDrawable().getCurrent();
                        boolean running = d instanceof Animatable2
                                && ((Animatable2) d).isRunning();
                        if (running) {
                            frames[0]++;
                        } else if (frames[0] > 0) {
                            log("live animated frames=" + frames[0]);
                            frames[0] = -1_000_000;
                        }
                    }
                });
        root.post(new Runnable() {
            @Override
            public void run() {
                int[] a = new int[2];
                int[] b = new int[2];
                box.getLocationInWindow(a);
                twin.getLocationInWindow(b);
                log("live box " + a[0] + " " + a[1] + " " + box.getWidth() + " "
                        + box.getHeight() + " twin " + b[0] + " " + b[1]);
            }
        });
    }

    /**
     * Keeps {@code cb} for the whole run: a Drawable holds its callback weakly (AOSP), so one
     * referenced only from there can be collected mid-check and its counts stop.
     */
    private Drawable.Callback keep(Drawable.Callback cb) {
        mCallbacks.add(cb);
        return cb;
    }

    /** Runs the frame at {@code ms} after the base time. */
    private void frame(long ms) {
        Frames.doFrame(mBase + ms * 1_000_000L);
    }

    /** Runs {@code r} inside the frame at {@code ms}, where the animation clock reads it. */
    private void inFrame(long ms, final Runnable r) {
        android.view.Choreographer.getInstance().postFrameCallback(
                new android.view.Choreographer.FrameCallback() {
                    @Override
                    public void doFrame(long frameTimeNanos) {
                        r.run();
                    }
                });
        frame(ms);
    }

    private static String f3(float v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }

    private static String hex(int c) {
        return String.format("%08x", c);
    }

    private static void log(String s) {
        Log.d(TAG, s);
    }

    /** A target with a float, a color and a point, found by reflection. */
    public static class Target {
        float mValue;
        int mColor;
        float mX;
        float mY;

        public void setValue(float v) {
            mValue = v;
        }

        public float getValue() {
            return mValue;
        }

        public void setColor(int c) {
            mColor = c;
        }

        public int getColor() {
            return mColor;
        }

        public void setX(float x) {
            mX = x;
        }

        public void setY(float y) {
            mY = y;
        }
    }

    static final FloatProperty<Target> VALUE = new FloatProperty<Target>("value") {
        @Override
        public void setValue(Target t, float v) {
            t.mValue = v;
        }

        @Override
        public Float get(Target t) {
            return t.mValue;
        }
    };

    private void check() throws Exception {
        interpolators();
        long t = valueAnimators(1000);
        t = sets(t + 1000);
        t = inflated(t + 1000);
        t = vectors(t + 1000);
        t = vectorProperties(t + 1000);
        t = ripple(t + 1000);
        t = buttonRipple(t + 1000);
        t = selectors(t + 1000);
        t = widgets(t + 1000);
        t = layoutTransitions(t + 1000);
        t = frameAnimations(t + 1000);
        t = viewAnimate(t + 1000);
        t = viewAnimations(t + 1000);
        time(t + 1000);
    }

    // ---- interpolators ----

    private void interpolators() {
        Interpolator[] all = {new LinearInterpolator(), new AccelerateInterpolator(),
            new AccelerateInterpolator(2), new DecelerateInterpolator(),
            new AccelerateDecelerateInterpolator(), new OvershootInterpolator(),
            new AnticipateInterpolator(), new AnticipateOvershootInterpolator(),
            new BounceInterpolator(), new CycleInterpolator(1),
            new PathInterpolator(0.4f, 0f, 0.2f, 1f), new PathInterpolator(0.5f, 1f),
            AnimationUtils.loadInterpolator(this, android.R.interpolator.fast_out_slow_in),
            AnimationUtils.loadInterpolator(this, android.R.interpolator.linear_out_slow_in),
            AnimationUtils.loadInterpolator(this, android.R.interpolator.accelerate_quad),
            AnimationUtils.loadInterpolator(this, android.R.interpolator.overshoot)};
        float[] at = {0.25f, 0.5f, 0.75f};
        for (Interpolator i : all) {
            StringBuilder sb = new StringBuilder("interpolator ")
                    .append(i.getClass().getSimpleName());
            for (float x : at) {
                sb.append(' ').append(f3(i.getInterpolation(x)));
            }
            log(sb.toString());
        }
        log("interpolator cached=" + (AnimationUtils.loadInterpolator(this,
                android.R.interpolator.fast_out_slow_in) == all[12]));
        log("duration scale " + ValueAnimator.getDurationScale() + " enabled="
                + ValueAnimator.areAnimatorsEnabled());
    }

    // ---- value and object animators ----

    private long valueAnimators(long t) {
        ValueAnimator a = ValueAnimator.ofFloat(0, 100);
        a.setDuration(1000);
        a.setInterpolator(new LinearInterpolator());
        final ArrayList<String> events = new ArrayList<>();
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator animation) {
                events.add("start");
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                events.add("end");
            }
        });
        a.start();
        log("value started=" + a.isStarted() + " running=" + a.isRunning() + " value="
                + a.getAnimatedValue() + " events=" + events);
        frame(t);
        frame(t + 250);
        log("value linear 25% = " + a.getAnimatedValue() + " fraction="
                + f3(a.getAnimatedFraction()));
        a.pause();
        frame(t + 500);
        frame(t + 700);
        log("value paused = " + a.getAnimatedValue() + " paused=" + a.isPaused());
        a.resume();
        frame(t + 800);
        frame(t + 900);
        // Paused from its first frame after pause() (500) to resume() (800): 600 ms played.
        log("value resumed = " + a.getAnimatedValue());
        a.setCurrentFraction(0.8f);
        log("value seek 80% = " + a.getAnimatedValue());
        frame(t + 1000);
        frame(t + 1500);
        log("value end = " + a.getAnimatedValue() + " running=" + a.isRunning()
                + " events=" + events);
        t += 2000;

        // Default interpolator (accelerate-decelerate), repeat and reverse modes.
        ValueAnimator b = ValueAnimator.ofInt(0, 10);
        b.setDuration(400);
        b.setRepeatCount(2);
        b.setRepeatMode(ValueAnimator.REVERSE);
        b.setInterpolator(null);
        final int[] repeats = new int[1];
        b.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationRepeat(Animator animation) {
                repeats[0]++;
            }
        });
        b.start();
        frame(t);
        StringBuilder sb = new StringBuilder("repeat reverse");
        for (long ms = 100; ms <= 1300; ms += 200) {
            frame(t + ms);
            sb.append(' ').append(b.getAnimatedValue());
        }
        log(sb + " repeats=" + repeats[0] + " running=" + b.isRunning());
        t += 2000;

        // Start delay, reverse(), setCurrentPlayTime.
        ValueAnimator c = ValueAnimator.ofFloat(0, 1);
        c.setDuration(200);
        c.setStartDelay(100);
        c.setInterpolator(new LinearInterpolator());
        c.start();
        frame(t);
        frame(t + 50);
        String delayed = f3((Float) c.getAnimatedValue()) + " running=" + c.isRunning();
        frame(t + 200);
        final ValueAnimator reversed = c;
        log("delay before=" + delayed + " after 50%=" + f3((Float) c.getAnimatedValue()));
        inFrame(t + 220, new Runnable() {
            @Override
            public void run() {
                reversed.reverse();
            }
        });
        frame(t + 250);
        frame(t + 300);
        log("reverse at 60% then 80 ms = " + f3((Float) c.getAnimatedValue()));
        frame(t + 500);
        c.setCurrentPlayTime(150);
        log("playtime 75% = " + f3((Float) c.getAnimatedValue()) + " running="
                + c.isRunning());
        t += 1000;

        // ObjectAnimator: reflection, Property, argb, multiple holders, auto-cancel.
        Target target = new Target();
        ObjectAnimator byName = ObjectAnimator.ofFloat(target, "value", 10, 20);
        byName.setAutoCancel(true);
        byName.setDuration(100);
        byName.setInterpolator(new LinearInterpolator());
        ObjectAnimator color = ObjectAnimator.ofArgb(target, "color", 0xFF000000, 0xFFFFFFFF);
        color.setDuration(100);
        color.setInterpolator(new LinearInterpolator());
        byName.start();
        color.start();
        frame(t);
        frame(t + 50);
        log("object by name 50% = " + f3(target.mValue) + " argb=" + hex(target.mColor));
        ObjectAnimator byProperty = ObjectAnimator.ofFloat(target, VALUE, 100);
        byProperty.setDuration(100);
        byProperty.setInterpolator(new LinearInterpolator());
        byProperty.setAutoCancel(true);
        byProperty.start();
        log("object auto-cancel name running=" + byName.isRunning() + " start value="
                + f3(target.mValue));
        frame(t + 60);
        frame(t + 110);
        log("object property 50% = " + f3(target.mValue));
        frame(t + 200);
        log("object property end = " + f3(target.mValue) + " argb=" + hex(target.mColor));
        Target point = new Target();
        ObjectAnimator holders = ObjectAnimator.ofPropertyValuesHolder(point,
                PropertyValuesHolder.ofFloat("x", 0, 10), PropertyValuesHolder.ofFloat("y", 0, 20));
        holders.setDuration(100);
        holders.setInterpolator(new LinearInterpolator());
        holders.start();
        frame(t + 300);
        frame(t + 375);
        log("object holders 75% = " + f3(point.mX) + "," + f3(point.mY));
        Path p = new Path();
        p.moveTo(0, 0);
        p.lineTo(100, 0);
        p.lineTo(100, 100);
        ObjectAnimator motion = ObjectAnimator.ofFloat(point, "x", "y", p);
        motion.setDuration(200);
        motion.setInterpolator(new LinearInterpolator());
        motion.start();
        frame(t + 400);
        frame(t + 550);
        log("object path 75% = " + f3(point.mX) + "," + f3(point.mY));
        TimeAnimator time = new TimeAnimator();
        final long[] total = new long[2];
        time.setTimeListener(new TimeAnimator.TimeListener() {
            @Override
            public void onTimeUpdate(TimeAnimator animation, long totalTime, long deltaTime) {
                total[0] = totalTime;
                total[1] = deltaTime;
            }
        });
        final TimeAnimator started = time;
        inFrame(t + 600, new Runnable() {
            @Override
            public void run() {
                started.start();
            }
        });
        frame(t + 616);
        frame(t + 650);
        time.end();
        log("time animator total=" + total[0] + " delta=" + total[1]);
        frame(t + 700);
        return t + 1000;
    }

    // ---- animator sets ----

    private ValueAnimator named(final String name, long duration, final ArrayList<String> out,
            final long[] now) {
        ValueAnimator a = ValueAnimator.ofFloat(0, 1);
        a.setDuration(duration);
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator animation) {
                out.add(name + "+" + now[0]);
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                out.add(name + "-" + now[0]);
            }
        });
        return a;
    }

    /** Runs frames every 50 ms from {@code t} until {@code set} ends; returns the end time. */
    private long runSet(Animator set, long t, long[] now) {
        return t + runSetFrom(set, mBase + t * 1_000_000L, now);
    }

    /**
     * Runs frames every 50 ms from the frame time {@code startNanos} until {@code set} ends;
     * returns the milliseconds run.
     */
    private long runSetFrom(Animator set, long startNanos, long[] now) {
        long ms = 0;
        now[0] = 0;
        set.start();
        Frames.doFrame(startNanos);
        while (set.isStarted() && ms < 5000) {
            ms += 50;
            now[0] = ms;
            Frames.doFrame(startNanos + ms * 1_000_000L);
        }
        return ms;
    }

    private long sets(long t) {
        final long[] now = new long[1];
        ArrayList<String> ev = new ArrayList<>();
        ValueAnimator a = named("a", 100, ev, now);
        ValueAnimator b = named("b", 200, ev, now);
        ValueAnimator c = named("c", 100, ev, now);
        ValueAnimator d = named("d", 100, ev, now);
        AnimatorSet set = new AnimatorSet();
        set.play(b).with(c).after(a);
        set.play(d).after(b);
        log("set duration=" + set.getTotalDuration() + " children="
                + set.getChildAnimations().size());
        t = runSet(set, t, now);
        log("set play/with/after " + ev);

        ev.clear();
        AnimatorSet seq = new AnimatorSet();
        seq.playSequentially(named("x", 100, ev, now), named("y", 100, ev, now),
                named("z", 100, ev, now));
        t = runSet(seq, t + 500, now);
        log("set sequentially " + ev);

        ev.clear();
        AnimatorSet together = new AnimatorSet();
        ValueAnimator late = named("late", 100, ev, now);
        late.setStartDelay(100);
        together.playTogether(named("p", 100, ev, now), late);
        together.setStartDelay(50);
        // At a fixed frame time past 2^24 ms (float has 2 ms steps there) with an odd first
        // frame, whatever the machine's uptime: the frame exactly at the end of the start
        // delay must start the children.
        runSetFrom(together, ((1L << 24) + 3) * 1_000_000L, now);
        log("set together " + ev);

        ev.clear();
        AnimatorSet nested = new AnimatorSet();
        AnimatorSet inner = new AnimatorSet();
        inner.playSequentially(named("i1", 100, ev, now), named("i2", 100, ev, now));
        nested.play(named("o", 100, ev, now)).before(inner);
        t = runSet(nested, t + 500, now);
        log("set nested " + ev);
        ev.clear();
        AnimatorSet ended = new AnimatorSet();
        Target target = new Target();
        ObjectAnimator v = ObjectAnimator.ofFloat(target, "value", 0, 5);
        ended.playSequentially(named("e", 100, ev, now), v);
        now[0] = 0;
        ended.start();
        ended.end();
        log("set end() value=" + f3(target.mValue) + " " + ev + " started=" + ended.isStarted());
        return t;
    }

    // ---- inflated animators ----

    private long inflated(long t) {
        Target target = new Target();
        Animator set = AnimatorInflater.loadAnimator(this, R.animator.keyframes);
        set.setTarget(target);
        log("inflated " + set.getClass().getSimpleName() + " duration="
                + set.getTotalDuration());
        set.start();
        frame(t);
        StringBuilder sb = new StringBuilder("inflated keyframes");
        for (long ms : new long[] {250, 500, 750}) {
            frame(t + ms);
            sb.append(' ').append(f3(target.mValue));
        }
        log(sb.toString());
        frame(t + 1000);
        sb = new StringBuilder("inflated path");
        for (long ms : new long[] {1250, 1500, 1750}) {
            frame(t + ms);
            sb.append(' ').append(f3(target.mX)).append(',').append(f3(target.mY));
        }
        log(sb.toString());
        frame(t + 2100);
        log("inflated running=" + set.isRunning());
        Path p = new Path();
        p.moveTo(0, 0);
        p.lineTo(30, 40);
        p.lineTo(30, 100);
        PathMeasure pm = new PathMeasure(p, false);
        float[] pos = new float[2];
        float[] tan = new float[2];
        pm.getPosTan(25, pos, tan);
        Path seg = new Path();
        boolean ok = pm.getSegment(25, 75, seg, true);
        float[] approx = p.approximate(0.5f);
        log("path measure length=" + f3(pm.getLength()) + " pos=" + f3(pos[0]) + ","
                + f3(pos[1]) + " tan=" + f3(tan[0]) + "," + f3(tan[1]) + " segment=" + ok
                + " closed=" + pm.isClosed() + " next=" + pm.nextContour() + " approx points="
                + approx.length / 3);
        return t + 2500;
    }

    // ---- animated vectors ----

    private long vectors(long t) throws Exception {
        final AnimatedVectorDrawable spin = (AnimatedVectorDrawable) getDrawable(
                R.drawable.spin_avd);
        final int[] invalidations = new int[1];
        Drawable.Callback cb = new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
                invalidations[0]++;
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {}

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {}
        };
        spin.setCallback(keep(cb));
        final ArrayList<String> events = new ArrayList<>();
        spin.registerAnimationCallback(new Animatable2.AnimationCallback() {
            @Override
            public void onAnimationStart(Drawable drawable) {
                events.add("start");
            }

            @Override
            public void onAnimationEnd(Drawable drawable) {
                events.add("end");
            }
        });
        AnimatedVectorDrawable morph = (AnimatedVectorDrawable) getDrawable(
                R.drawable.morph_avd);
        spin.start();
        morph.start();
        log("avd running=" + spin.isRunning() + " events=" + events);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(W, H);
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        c.drawRect(0, 0, W, H, white);
        // Initial frame, then 50%.
        frame(t);
        spin.setBounds(0, 0, 48, 48);
        spin.draw(c);
        morph.setBounds(0, 60, 96, 156);
        morph.draw(c);
        frame(t + 500);
        spin.setBounds(60, 0, 108, 48);
        spin.draw(c);
        morph.setBounds(120, 60, 216, 156);
        morph.draw(c);
        int during = invalidations[0];
        frame(t + 1000);
        frame(t + 1050);
        spin.setBounds(120, 0, 168, 48);
        spin.draw(c);
        morph.setBounds(240, 60, 336, 156);
        morph.draw(c);
        int afterEnd = invalidations[0];
        spin.draw(c);
        log("avd invalidations while running=" + (during > 0) + " after end="
                + (invalidations[0] - afterEnd) + " running=" + spin.isRunning() + " events="
                + events);
        // reset() returns to the start values; stop() jumps to the end.
        spin.reset();
        spin.setBounds(180, 0, 228, 48);
        spin.draw(c);
        spin.start();
        frame(t + 1100);
        spin.stop();
        spin.setBounds(240, 0, 288, 48);
        spin.draw(c);
        log("avd reset/stop running=" + spin.isRunning() + " events=" + events);
        // Animator duration scale 0 (animations off): one frame lands on the end value.
        Method setScale = ValueAnimator.class.getMethod("setDurationScale", float.class);
        setScale.invoke(null, 0f);
        AnimatedVectorDrawable off = (AnimatedVectorDrawable) getDrawable(R.drawable.spin_avd);
        off.start();
        frame(t + 1150);
        off.setBounds(300, 0, 348, 48);
        off.draw(c);
        log("avd scale 0 running after one frame=" + off.isRunning());
        setScale.invoke(null, 1f);
        dl.endRecording();
        Bitmap png = render(dl, "avd");
        // The bar (x 10..14 of 24, 2 px per unit) about the center: vertical at 0, 45 degrees
        // at 50%, horizontal at the end.
        probe(png, "avd 0% top", 24, 6);
        probe(png, "avd 0% diagonal", 32, 15);
        probe(png, "avd 50% top", 60 + 24, 6);
        probe(png, "avd 50% diagonal", 60 + 32, 15);
        probe(png, "avd 50% other diagonal", 60 + 10, 10);
        probe(png, "avd end top", 120 + 24, 6);
        probe(png, "avd end side", 120 + 6, 24);
        probe(png, "avd reset top", 180 + 24, 6);
        probe(png, "avd stop side", 240 + 6, 24);
        probe(png, "avd scale 0 top", 300 + 24, 6);
        probe(png, "avd scale 0 side", 300 + 6, 24);
        // morph (4 px per unit): a square to a diamond, blue to green; a trimmed line.
        probe(png, "morph 0% corner", 4 * 5, 60 + 4 * 5);
        probe(png, "morph 50% center", 120 + 48, 60 + 48);
        probe(png, "morph 50% corner", 120 + 4 * 5, 60 + 4 * 5);
        probe(png, "morph 50% top", 120 + 4 * 14, 60 + 4 * 6);
        probe(png, "morph end tip", 240 + 4 * 12, 60 + 4 * 1);
        probe(png, "morph end corner", 240 + 4 * 5, 60 + 4 * 5);
        probe(png, "trim 0% left", 4 * 4, 60 + 4 * 23);
        probe(png, "trim 50% left", 120 + 4 * 4, 60 + 4 * 23);
        probe(png, "trim 50% right", 120 + 4 * 20, 60 + 4 * 23);
        probe(png, "trim end right", 240 + 4 * 20, 60 + 4 * 23);
        frame(t + 1200);
        return t + 1500;
    }

    /** Hidden API: a vector node's animatable property, read through its Property object. */
    private static Object nodeValue(AnimatedVectorDrawable avd, String target, String name)
            throws Exception {
        Object state = field(avd, "mState");
        Object vd = field(state, "mVectorDrawable");
        Method byName = vd.getClass().getDeclaredMethod("getTargetByName", String.class);
        byName.setAccessible(true);
        Object node = byName.invoke(vd, target);
        Method getProperty = null;
        for (Class<?> k = node.getClass(); getProperty == null && k != null;
                k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getName().equals("getProperty")) {
                    getProperty = m;
                }
            }
        }
        getProperty.setAccessible(true);
        Object v = ((android.util.Property) getProperty.invoke(node, name)).get(node);
        return v instanceof Integer ? hex((Integer) v) : f3((Float) v);
    }

    private static Object field(Object o, String name) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    /**
     * Every animatable vector attribute at 50% (group transforms, path paints and trims, the
     * root alpha; some animators give only an end value, so the start is read back), the
     * invalidations of a start delay (none: nothing changes), and in pixels a clip path morph,
     * a fill alpha and a stroke width.
     */
    private long vectorProperties(long t) throws Exception {
        final AnimatedVectorDrawable props = (AnimatedVectorDrawable) getDrawable(
                R.drawable.props_avd);
        final int[] invalidations = new int[1];
        props.setCallback(keep(new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
                invalidations[0]++;
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {}

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {}
        }));
        props.setBounds(0, 0, 48, 48);
        props.start();
        frame(t);
        int started = invalidations[0];
        for (long ms = 16; ms <= 96; ms += 16) {
            frame(t + ms);
        }
        int delay = invalidations[0] - started;
        frame(t + 200);
        String[][] all = {
            {"g", "rotation", "pivotX", "pivotY", "scaleX", "scaleY", "translateX",
                "translateY"},
            {"p", "strokeWidth", "strokeColor", "strokeAlpha", "fillColor", "fillAlpha",
                "trimPathStart", "trimPathEnd", "trimPathOffset"},
            {"root", "alpha"},
        };
        for (String[] names : all) {
            StringBuilder sb = new StringBuilder("vector props " + names[0] + " 50%:");
            for (int i = 1; i < names.length; i++) {
                sb.append(' ').append(names[i]).append('=')
                        .append(nodeValue(props, names[0], names[i]));
            }
            log(sb.toString());
        }
        int during = invalidations[0];
        frame(t + 300);
        frame(t + 316);
        int ended = invalidations[0];
        frame(t + 332);
        frame(t + 348);
        log("vector props invalidations delay=" + delay + " running=" + (during > started)
                + " after end=" + (invalidations[0] - ended) + " running=" + props.isRunning()
                + " rotation=" + nodeValue(props, "g", "rotation"));

        AnimatedVectorDrawable paint = (AnimatedVectorDrawable) getDrawable(
                R.drawable.paint_avd);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(W, H);
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        c.drawRect(0, 0, W, H, white);
        paint.start();
        frame(t + 400);
        paint.setBounds(0, 0, 80, 80);
        paint.draw(c);
        frame(t + 500);
        paint.setBounds(100, 0, 180, 80);
        paint.draw(c);
        dl.endRecording();
        Bitmap png = render(dl, "vector-props");
        // 4 px per unit: the clip's right edge 10 -> 15, fill alpha 1 -> 0.5, stroke 1 -> 3.
        probe(png, "clip 0% at 12.5", 50, 20);
        probe(png, "clip 50% at 12.5", 100 + 50, 20);
        probe(png, "clip 50% at 17.5", 100 + 70, 20);
        log("probe fill alpha 0% blue=" + hex(png.getPixel(20, 20)) + " 50% half blue="
                + near(png.getPixel(100 + 20, 20), 0xff8080ff));
        probe(png, "stroke 0% at 16", 40, 64);
        probe(png, "stroke 50% at 16", 100 + 40, 64);
        probe(png, "stroke 50% at 17", 100 + 40, 68);
        frame(t + 700);
        frame(t + 716);
        return t + 800;
    }

    private Bitmap render(DisplayList dl, String name) {
        String out = System.getProperty("animation.out") + "/" + name + ".png";
        Debug.renderPng(dl, W, H, out);
        return BitmapFactory.decodeFile(out);
    }

    private static void probe(Bitmap png, String name, int x, int y) {
        log("probe " + name + " = " + hex(png.getPixel(x, y)));
    }

    /** Within 8 per channel of {@code expected}; logs the pixel when not. */
    private static boolean near(int got, int expected) {
        for (int s = 0; s < 32; s += 8) {
            if (Math.abs((got >>> s & 0xff) - (expected >>> s & 0xff)) > 8) {
                return false;
            }
        }
        return true;
    }

    // ---- ripple ----

    /**
     * Android 12+'s patterned ripple on a hardware canvas (sessions start when the drawable is
     * drawn, as on Android): its wave has a soft edge (smoothstep over half to one and a half
     * times its radius), it fades out after the release, and focus fades in a 20% background.
     */
    private long ripple(long t) {
        RippleDrawable r = new RippleDrawable(ColorStateList.valueOf(0xFF0000FF), null,
                new ColorDrawable(Color.WHITE));
        final int[] invalidations = new int[1];
        r.setCallback(keep(new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
                invalidations[0]++;
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {}

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {}
        }));
        r.setBounds(0, 0, 100, 100);
        DisplayList dl = DisplayList.forWindow();
        Canvas c = dl.beginRecording(W, H);
        log("ripple canvas accelerated=" + c.isHardwareAccelerated());
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        c.drawRect(0, 0, W, H, white);
        // Draws that only start or exit sessions go to a scratch hardware list.
        final DisplayList scratch = DisplayList.forWindow();
        final RippleDrawable ripple = r;
        final int[] pressedState = {android.R.attr.state_enabled, android.R.attr.state_pressed};
        final int[] enabled = {android.R.attr.state_enabled};
        inFrame(t, new Runnable() {
            @Override
            public void run() {
                ripple.setHotspot(10, 10);
                ripple.setState(pressedState);
                ripple.draw(scratch.beginRecording(W, H));
                scratch.endRecording();
            }
        });
        for (long ms = 16; ms <= 224; ms += 16) {
            frame(t + ms);
        }
        frame(t + 225);
        r.draw(c);
        int pressed = invalidations[0];
        // Released at 300 ms: the exit waits for the 450 ms enter, then runs 375 ms.
        inFrame(t + 300, new Runnable() {
            @Override
            public void run() {
                ripple.setState(enabled);
                ripple.draw(scratch.beginRecording(W, H));
                scratch.endRecording();
            }
        });
        for (long ms = 316; ms <= 624; ms += 16) {
            frame(t + ms);
        }
        frame(t + 637);
        c.save();
        c.translate(100, 0);
        r.draw(c);
        c.restore();
        for (long ms = 640; ms <= 880; ms += 16) {
            frame(t + ms);
        }
        int count = invalidations[0];
        frame(t + 1000);
        c.save();
        c.translate(200, 0);
        r.draw(c);
        c.restore();
        log("ripple invalidations pressed=" + (pressed > 1) + " after exit="
                + (invalidations[0] - count));
        // Focus (without window focus) fades a 20% background in over 80 ms.
        r.setState(new int[] {android.R.attr.state_enabled, android.R.attr.state_focused});
        inFrame(t + 1100, new Runnable() {
            @Override
            public void run() {
                ripple.draw(scratch.beginRecording(W, H));
                scratch.endRecording();
            }
        });
        // The animator starts on the next frame (1116 ms) and ends 80 ms later.
        frame(t + 1116);
        frame(t + 1200);
        frame(t + 1250);
        c.save();
        c.translate(300, 0);
        r.draw(c);
        c.restore();
        r.setState(enabled);
        frame(t + 1300);
        frame(t + 1400);
        dl.endRecording();
        Bitmap png = render(dl, "ripple");
        // 225 ms into the enter: progress 0.5 * fast_out_slow_in(225 / 450), the center moved
        // most of the way from the touch (10, 10) to (50, 50): opaque around (41, 41), then a
        // soft edge fading out towards the corner.
        int core = png.getPixel(41, 41);
        log("ripple mid core blue=" + (Color.blue(core) == 255) + " opaque="
                + (Color.red(core) < 0x10));
        int edge = png.getPixel(84, 84);
        int corner = png.getPixel(99, 99);
        log("ripple mid soft edge=" + (Color.red(edge) > 0x60 && Color.red(edge) < 0xE0)
                + " corner fainter=" + (Color.red(corner) > Color.red(edge)));
        // Distinct shades along the diagonal: a soft gradient, not a solid circle's AA edge.
        java.util.HashSet<Integer> shades = new java.util.HashSet<>();
        for (int d = 41; d < 100; d++) {
            shades.add(Color.red(png.getPixel(d, d)));
        }
        log("ripple mid gradient shades>20=" + (shades.size() > 20));
        // 637 ms: the exit at 0.5 + 0.5 * 187 / 375 = 0.75: fade 1 - (0.75 - 0.4) / 0.6, a wave
        // of radius 121 around the center covering the bounds.
        int fading = png.getPixel(100 + 50, 50);
        log("ripple exit fading blue=" + (Color.blue(fading) == 255) + " red~149="
                + (Math.abs(Color.red(fading) - 149) <= 12));
        probe(png, "ripple exited center", 200 + 50, 50);
        int focused = png.getPixel(300 + 50, 50);
        log("ripple focus center blue=" + (Color.blue(focused) == 255) + " red=" + Color.red(focused)
                + " (20%: ~204)");
        return t + 1500;
    }

    /**
     * The Material theme's Button background (ripple > inset > rounded shape, no mask layer)
     * pressed: the ripple is masked by the content (its alpha, through an ALPHA_8 mask shader),
     * so it darkens the shape but not the transparent inset around it.
     */
    private long buttonRipple(long t) {
        int id = getResources().getIdentifier("btn_default_material", "drawable", "android");
        Drawable bg = new android.view.ContextThemeWrapper(this,
                android.R.style.Theme_Material_Light).getDrawable(id);
        bg.setBounds(0, 0, 100, 100);
        final Drawable button = bg;
        final DisplayList scratch = DisplayList.forWindow();
        DisplayList dl = DisplayList.forWindow();
        Canvas c = dl.beginRecording(W, H);
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        c.drawRect(0, 0, W, H, white);
        button.setState(new int[] {android.R.attr.state_enabled});
        button.draw(c);
        inFrame(t, new Runnable() {
            @Override
            public void run() {
                button.setHotspot(50, 50);
                button.setState(new int[] {android.R.attr.state_enabled,
                    android.R.attr.state_pressed});
                button.draw(scratch.beginRecording(W, H));
                scratch.endRecording();
            }
        });
        for (long ms = 16; ms <= 304; ms += 16) {
            frame(t + ms);
        }
        c.save();
        c.translate(100, 0);
        button.draw(c);
        c.restore();
        button.setState(new int[] {android.R.attr.state_enabled});
        button.jumpToCurrentState();
        dl.endRecording();
        Bitmap png = render(dl, "button-ripple");
        int normal = png.getPixel(50, 50);
        int pressed = png.getPixel(150, 50);
        // colorControlHighlight is black at 20%: 0xd6 * 0.8 ~ 171 under the wave.
        log("button ripple " + bg.getClass().getSimpleName() + " normal=" + hex(normal)
                + " pressed red~171=" + (Math.abs(Color.red(pressed) - 171) <= 8));
        probe(png, "button ripple inset normal", 2, 50);
        probe(png, "button ripple inset pressed", 102, 50);
        return t + 400;
    }

    // ---- animated selectors ----

    private long selectors(long t) {
        int id = getResources().getIdentifier("btn_check_material_anim", "drawable", "android");
        Drawable check = getDrawable(id);
        log("checkbox " + check.getClass().getSimpleName() + " " + check.getIntrinsicWidth()
                + "x" + check.getIntrinsicHeight());
        int[] unchecked = {android.R.attr.state_enabled};
        int[] checked = {android.R.attr.state_enabled, android.R.attr.state_checked};
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(W, H);
        int w = check.getIntrinsicWidth();
        check.setState(unchecked);
        check.jumpToCurrentState();
        check.setBounds(0, 0, w, w);
        check.draw(c);
        String rest = check.getCurrent().getClass().getSimpleName();
        boolean changed = check.setState(checked);
        Drawable cur = check.getCurrent();
        log("checkbox unchecked shows " + rest + "; checked changed=" + changed + " shows "
                + cur.getClass().getSimpleName() + " running="
                + (cur instanceof Animatable2 && ((Animatable2) cur).isRunning()));
        frame(t);
        frame(t + 150);
        check.setBounds(w + 10, 0, 2 * w + 10, w);
        check.draw(c);
        for (long ms = 166; ms <= 1000; ms += 16) {
            frame(t + ms);
        }
        check.setBounds(2 * w + 20, 0, 3 * w + 20, w);
        check.draw(c);
        log("checkbox after transition running="
                + (cur instanceof Animatable2 && ((Animatable2) cur).isRunning()));
        check.jumpToCurrentState();
        Drawable settled = check.getCurrent();
        check.setBounds(3 * w + 30, 0, 4 * w + 30, w);
        check.draw(c);
        log("checkbox settled shows " + settled.getClass().getSimpleName());
        // Checked to unchecked runs the reverse transition.
        check.setState(unchecked);
        log("checkbox unchecking shows " + check.getCurrent().getClass().getSimpleName()
                + " running=" + ((Animatable2) check.getCurrent()).isRunning());
        for (long ms = 1100; ms <= 2000; ms += 16) {
            frame(t + ms);
        }
        check.jumpToCurrentState();

        // An app selector whose transition is a frame animation.
        AnimatedStateListDrawable sel = (AnimatedStateListDrawable) getDrawable(
                R.drawable.selector);
        sel.setState(unchecked);
        sel.jumpToCurrentState();
        sel.setState(checked);
        Drawable frames = sel.getCurrent();
        frame(t + 2100);
        frame(t + 2250);
        int mid = frames.getCurrent() instanceof ColorDrawable
                ? ((ColorDrawable) frames.getCurrent()).getColor() : 0;
        frame(t + 2400);
        frame(t + 2500);
        sel.jumpToCurrentState();
        log("selector transition " + frames.getClass().getSimpleName() + " mid frame="
                + hex(mid) + " settled=" + sel.getCurrent().getClass().getSimpleName());
        dl.endRecording();
        Bitmap png = render(dl, "checkbox");
        // The box outline is drawn unchecked; checked fills it (except the check mark).
        int box = png.getPixel(w / 2, w / 2);
        int edge = png.getPixel(w / 4 + 1, w / 2);
        int endBox = png.getPixel(2 * w + 20 + w / 4 + 1, w / 2 + w / 8);
        int settledBox = png.getPixel(3 * w + 30 + w / 4 + 1, w / 2 + w / 8);
        log("probe checkbox unchecked inside transparent=" + (Color.alpha(box) == 0)
                + " edge drawn=" + (Color.alpha(edge) > 200));
        log("probe checkbox end filled=" + (Color.alpha(endBox) > 200) + " matches settled="
                + near(endBox, settledBox));
        return t + 2600;
    }

    // ---- framework compound buttons ----

    /**
     * Framework CheckBox, RadioButton and Switch attached to the window, laid out by hand: one
     * unchecked button is checked (a click) and drawn at the start, mid-animation and the end;
     * a twin checked before attaching (no animation) is the reference end state.
     */
    private long widgets(long t) {
        CompoundButton[] buttons = {new CheckBox(this), new RadioButton(this), new Switch(this)};
        CompoundButton[] twins = {new CheckBox(this), new RadioButton(this), new Switch(this)};
        String[] names = {"checkbox", "radio", "switch"};
        FrameLayout host = new FrameLayout(this);
        host.setBackgroundColor(Color.WHITE);
        for (int i = 0; i < 3; i++) {
            twins[i].setChecked(true);
            host.addView(buttons[i], new FrameLayout.LayoutParams(120, 64));
            host.addView(twins[i], new FrameLayout.LayoutParams(120, 64));
        }
        // Checked in XML: like the twins, attaching jumps it to its checked state.
        View xml = getLayoutInflater().inflate(R.layout.checked, host, false);
        host.addView(xml, new FrameLayout.LayoutParams(70, 64));
        addContentView(host, new FrameLayout.LayoutParams(W, H));
        host.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
        host.layout(0, 0, W, H);
        for (int i = 0; i < 3; i++) {
            buttons[i].layout(0, i * 64, 120, i * 64 + 64);
            twins[i].layout(200, i * 64, 320, i * 64 + 64);
        }
        xml.layout(330, 0, 400, 64);
        frame(t);
        Bitmap start = drawAt(t + 16, host, "widgets-start");
        inFrame(t + 32, new Runnable() {
            @Override
            public void run() {
                for (CompoundButton b : buttons) {
                    b.performClick();
                }
            }
        });
        frame(t + 48);
        Bitmap mid = drawAt(t + 32 + 120, host, "widgets-mid");
        for (long ms = 200; ms <= 1500; ms += 16) {
            frame(t + ms);
        }
        Bitmap end = drawAt(t + 1516, host, "widgets-end");
        for (int i = 0; i < 3; i++) {
            int y = i * 64;
            log("widget " + names[i] + " checked=" + buttons[i].isChecked() + " mid differs"
                    + " start=" + !sameRegion(mid, start, 0, y, 120, 64) + " end="
                    + !sameRegion(mid, end, 0, y, 120, 64) + "; end exact="
                    + sameRegionAt(end, 0, 200, y, 120, 64) + " twin first frame at end="
                    + sameRegionBetween(start, 200, end, 0, y, 120, 64));
        }
        // The 64x64 box drawable of the XML-checked CheckBox on the first frame.
        log("widget xml checkbox checked=" + ((CompoundButton) xml).isChecked()
                + " first frame at end=" + sameRegionBetween(start, 330, end, 0, 0, 64, 64));
        ((android.view.ViewGroup) host.getParent()).removeView(host);
        return t + 1600;
    }

    /**
     * LayoutTransition on a vertical LinearLayout attached to the window (frames run the real
     * traversals): every type 200 ms, linear, no delays. A child added on top fades in while
     * the other moves down; a removed child stays drawn while it fades out and is detached at
     * the end; a hidden child fades out and stays attached; a taller child (CHANGING) grows.
     * Values and pixels at 50%. Then animateLayoutChanges from XML.
     */
    private long layoutTransitions(long t) {
        LinearLayout host = new LinearLayout(this);
        host.setOrientation(LinearLayout.VERTICAL);
        host.setBackgroundColor(Color.WHITE);
        View a = new View(this);
        a.setBackgroundColor(Color.RED);
        View b = new View(this);
        b.setBackgroundColor(Color.BLUE);
        host.addView(a, new LinearLayout.LayoutParams(100, 40));
        addContentView(host, new FrameLayout.LayoutParams(100, 200));
        frame(t);
        LayoutTransition lt = new LayoutTransition();
        lt.enableTransitionType(LayoutTransition.CHANGING);
        lt.setDuration(200);
        int[] types = {LayoutTransition.APPEARING, LayoutTransition.DISAPPEARING,
            LayoutTransition.CHANGE_APPEARING, LayoutTransition.CHANGE_DISAPPEARING,
            LayoutTransition.CHANGING};
        for (int type : types) {
            lt.setStartDelay(type, 0);
            lt.setInterpolator(type, new LinearInterpolator());
        }
        final ArrayList<String> events = new ArrayList<>();
        lt.addTransitionListener(new LayoutTransition.TransitionListener() {
            @Override
            public void startTransition(LayoutTransition tr, android.view.ViewGroup c, View v,
                    int type) {
                events.add((v == a ? "a" : "b") + "+" + type);
            }

            @Override
            public void endTransition(LayoutTransition tr, android.view.ViewGroup c, View v,
                    int type) {
                events.add((v == a ? "a" : "b") + "-" + type);
            }
        });
        host.setLayoutTransition(lt);
        frame(t + 16);

        // Each change is made in a frame's animation phase (at t + 32 here) and laid out by
        // that frame's traversal (AOSP). Animators started during the animation phase or the
        // traversal take their first step, and their start time, from the next frame (t + 48),
        // so 50% is at t + 148.
        // Appearing: b added above a; a moves down 40 px.
        inFrame(t + 32, new Runnable() {
            @Override
            public void run() {
                host.addView(b, 0, new LinearLayout.LayoutParams(100, 40));
            }
        });
        frame(t + 32 + 16);
        Bitmap mid = drawAt(t + 148, host, "layout-add");
        log("layout add 50% b alpha=" + f3(b.getAlpha()) + " a top=" + a.getTop()
                + " running=" + lt.isRunning());
        log("probe layout add b half blue=" + near(mid.getPixel(50, 10), 0xff8080ff)
                + " a moved=" + hex(mid.getPixel(50, 50)) + " below=" + hex(mid.getPixel(50, 65)));
        for (long ms = 164; ms <= 300; ms += 16) {
            frame(t + ms);
        }
        log("layout add end b alpha=" + f3(b.getAlpha()) + " a top=" + a.getTop()
                + " running=" + lt.isRunning() + " events=" + events);
        events.clear();

        // Disappearing: b removed; drawn while it fades, a moves back up.
        inFrame(t + 332, new Runnable() {
            @Override
            public void run() {
                host.removeView(b);
            }
        });
        frame(t + 332 + 16);
        mid = drawAt(t + 448, host, "layout-remove");
        log("layout remove 50% children=" + host.getChildCount() + " b parent kept="
                + (b.getParent() == host) + " attached=" + b.isAttachedToWindow() + " alpha="
                + f3(b.getAlpha()) + " a top=" + a.getTop());
        log("probe layout remove b half blue=" + near(mid.getPixel(50, 10), 0xff8080ff)
                + " a at 50=" + hex(mid.getPixel(50, 50)));
        for (long ms = 464; ms <= 600; ms += 16) {
            frame(t + ms);
        }
        Bitmap end = drawAt(t + 616, host, "layout-removed");
        log("layout remove end b parent=" + b.getParent() + " attached="
                + b.isAttachedToWindow() + " a top=" + a.getTop() + " top pixel="
                + hex(end.getPixel(50, 10)) + " events=" + events);
        events.clear();

        // Hidden: a fades out and stays a child, attached.
        host.addView(b, new LinearLayout.LayoutParams(100, 40));
        for (long ms = 632; ms <= 900; ms += 16) {
            frame(t + ms);
        }
        events.clear();
        inFrame(t + 916, new Runnable() {
            @Override
            public void run() {
                a.setVisibility(View.GONE);
            }
        });
        frame(t + 916 + 16);
        frame(t + 1032);
        log("layout hide 50% a alpha=" + f3(a.getAlpha()) + " b top=" + b.getTop());
        for (long ms = 1048; ms <= 1200; ms += 16) {
            frame(t + ms);
        }
        log("layout hide end a child=" + (a.getParent() == host) + " attached="
                + a.isAttachedToWindow() + " visibility=" + a.getVisibility() + " b top="
                + b.getTop() + " events=" + events);
        events.clear();

        // Changing: b grows from 40 to 80 px.
        inFrame(t + 1216, new Runnable() {
            @Override
            public void run() {
                b.setLayoutParams(new LinearLayout.LayoutParams(100, 80));
            }
        });
        frame(t + 1216 + 16);
        frame(t + 1332);
        log("layout change 50% b bottom=" + b.getBottom());
        for (long ms = 1348; ms <= 1500; ms += 16) {
            frame(t + ms);
        }
        log("layout change end b bottom=" + b.getBottom() + " events=" + events);
        ((android.view.ViewGroup) host.getParent()).removeView(host);

        View inflated = getLayoutInflater().inflate(R.layout.animated, null);
        log("layout xml animateLayoutChanges transition="
                + (((android.view.ViewGroup) inflated).getLayoutTransition() != null));
        frame(t + 1516);
        return t + 1600;
    }

    private static boolean sameRegion(Bitmap a, Bitmap b, int x, int y, int w, int h) {
        for (int j = y; j < y + h; j++) {
            for (int i = x; i < x + w; i++) {
                if (a.getPixel(i, j) != b.getPixel(i, j)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether the region at {@code x0} equals the one at {@code x1} in the same bitmap. */
    private static boolean sameRegionAt(Bitmap a, int x0, int x1, int y, int w, int h) {
        for (int j = y; j < y + h; j++) {
            for (int i = 0; i < w; i++) {
                if (a.getPixel(x0 + i, j) != a.getPixel(x1 + i, j)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether the region at {@code ax} in {@code a} equals the one at {@code bx} in {@code b}. */
    private static boolean sameRegionBetween(Bitmap a, int ax, Bitmap b, int bx, int y, int w,
            int h) {
        for (int j = y; j < y + h; j++) {
            for (int i = 0; i < w; i++) {
                if (a.getPixel(ax + i, j) != b.getPixel(bx + i, j)) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- frame animations, transitions ----

    private long frameAnimations(long t) {
        AnimationDrawable ad = (AnimationDrawable) getDrawable(R.drawable.frames);
        final ArrayList<Runnable> scheduled = new ArrayList<>();
        final long[] when = new long[1];
        ad.setCallback(keep(new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {}

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long at) {
                scheduled.add(what);
                when[0] = at;
            }

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {
                scheduled.remove(what);
            }
        }));
        ad.start();
        StringBuilder sb = new StringBuilder("frames " + ad.getNumberOfFrames() + " oneshot="
                + ad.isOneShot() + " running=" + ad.isRunning() + ":");
        for (int i = 0; i < 3; i++) {
            sb.append(' ').append(hex(((ColorDrawable) ad.getCurrent()).getColor()));
            if (!scheduled.isEmpty()) {
                scheduled.remove(0).run();
            }
        }
        log(sb + " running=" + ad.isRunning());

        TransitionDrawable td = (TransitionDrawable) getDrawable(R.drawable.fade);
        td.setBounds(0, 0, 10, 10);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(W, H);
        td.draw(c);
        td.setCrossFadeEnabled(true);
        // Transitions run on uptime: the first draw starts it, one 2 ms later ends it.
        td.startTransition(2);
        td.draw(c);
        android.os.SystemClock.sleep(5);
        c.translate(20, 0);
        td.draw(c);
        td.resetTransition();
        c.translate(20, 0);
        td.draw(c);
        dl.endRecording();
        Bitmap png = render(dl, "transition");
        log("transition crossfade=" + td.isCrossFadeEnabled() + " first="
                + hex(png.getPixel(5, 5)) + " second=" + hex(png.getPixel(25, 5)) + " reset="
                + hex(png.getPixel(45, 5)));
        return t;
    }

    // ---- View.animate() ----

    private long viewAnimate(long t) {
        mView.animate().alpha(0.5f).translationX(40).setDuration(200)
                .setInterpolator(new LinearInterpolator()).start();
        frame(t);
        frame(t + 100);
        String mid = f3(mView.getAlpha()) + "," + f3(mView.getTranslationX());
        frame(t + 200);
        frame(t + 250);
        log("view animate mid=" + mid + " end=" + f3(mView.getAlpha()) + ","
                + f3(mView.getTranslationX()));
        mView.animate().translationXBy(-40).setDuration(100).start();
        frame(t + 300);
        frame(t + 450);
        log("view animate by end=" + f3(mView.getTranslationX()));
        t += 500;

        // Every property, not only translation and alpha.
        final View v = mView;
        v.animate().rotation(30).rotationX(20).scaleX(2).scaleY(0.5f).z(8).setDuration(200)
                .setInterpolator(new LinearInterpolator()).start();
        frame(t);
        frame(t + 100);
        mid = transform(v);
        frame(t + 200);
        frame(t + 250);
        log("view animate transform mid=" + mid + " end=" + transform(v));
        t += 300;

        // A card flip chained through an end action, as Instagram's reels icons do: turn
        // edge-on (90), swap, then turn back from -90 to 0. Left at 90 the view is invisible.
        final String[] edge = new String[1];
        v.animate().rotationY(90).setDuration(100).setInterpolator(new LinearInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        edge[0] = f3(v.getRotationY());
                        v.setRotationY(-90);
                        v.animate().rotationY(0).setDuration(100)
                                .setInterpolator(new LinearInterpolator()).start();
                    }
                }).start();
        frame(t);
        frame(t + 50);
        String flip = f3(v.getRotationY());
        frame(t + 100);
        frame(t + 150);
        frame(t + 200);
        flip += "," + f3(v.getRotationY());
        frame(t + 250);
        log("view animate flip half=" + flip.split(",")[0] + " edge=" + edge[0] + " back half="
                + flip.split(",")[1] + " end=" + f3(v.getRotationY()));
        v.setRotation(0);
        v.setRotationX(0);
        v.setScaleX(1);
        v.setScaleY(1);
        v.setTranslationZ(0);
        return t + 300;
    }

    private static String transform(View v) {
        return f3(v.getRotation()) + "," + f3(v.getRotationX()) + "," + f3(v.getScaleX()) + ","
                + f3(v.getScaleY()) + "," + f3(v.getZ());
    }

    // ---- view animations (android.view.animation) ----

    /** A red square that logs the view animation callbacks. */
    static class Square extends View {
        final StringBuilder events = new StringBuilder();

        Square(android.content.Context c) {
            super(c);
            setBackgroundColor(Color.RED);
        }

        @Override
        protected void onAnimationStart() {
            super.onAnimationStart();
            events.append("start ");
        }

        @Override
        protected void onAnimationEnd() {
            super.onAnimationEnd();
            events.append("end");
        }
    }

    /** A listener that records its calls. */
    static class Events implements Animation.AnimationListener {
        final ArrayList<String> list = new ArrayList<>();

        @Override
        public void onAnimationStart(Animation a) {
            list.add("start");
        }

        @Override
        public void onAnimationEnd(Animation a) {
            list.add("end");
        }

        @Override
        public void onAnimationRepeat(Animation a) {
            list.add("repeat");
        }
    }

    /** Draws {@code box} inside the frame at {@code ms} (the animation clock) and renders it. */
    private Bitmap drawAt(long ms, final View box, final String name) {
        final DisplayList dl = new DisplayList();
        inFrame(ms, new Runnable() {
            @Override
            public void run() {
                Canvas c = dl.beginRecording(W, H);
                box.draw(c);
                dl.endRecording();
            }
        });
        return name == null ? null : render(dl, name);
    }

    private static void setDurationScale(float scale) throws Exception {
        // Hidden API: compiled against android.jar, called by reflection.
        ValueAnimator.class.getMethod("setDurationScale", float.class).invoke(null, scale);
    }

    private long viewAnimations(long t) throws Exception {
        // A 100x40 white box with a 20x20 red square at its origin, laid out by hand.
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(Color.WHITE);
        Square sq = new Square(this);
        box.addView(sq, new FrameLayout.LayoutParams(20, 20));
        box.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY));
        box.layout(0, 0, 100, 40);

        // Translate by 40 px over 200 ms, filled after: the drawn pixels move and stay.
        TranslateAnimation move = new TranslateAnimation(0, 40, 0, 0);
        move.setDuration(200);
        move.setInterpolator(new LinearInterpolator());
        move.setFillAfter(true);
        Events moveEvents = new Events();
        move.setAnimationListener(moveEvents);
        sq.startAnimation(move);
        log("view anim set=" + (sq.getAnimation() == move) + " started=" + move.hasStarted());
        drawAt(t, box, null);
        Bitmap mid = drawAt(t + 100, box, "view-translate-mid");
        Bitmap end = drawAt(t + 250, box, "view-translate-end");
        log("view anim translate mid: at 25 " + hex(mid.getPixel(25, 10)) + " at 5 "
                + hex(mid.getPixel(5, 10)) + "; end: at 45 " + hex(end.getPixel(45, 10))
                + " at 25 " + hex(end.getPixel(25, 10)));
        Bitmap after = drawAt(t + 300, box, null);
        log("view anim fillAfter kept=" + (sq.getAnimation() == move) + " ended="
                + move.hasEnded() + " events=" + moveEvents.list + " view=" + sq.events);
        sq.clearAnimation();
        sq.events.setLength(0);

        // Alpha 1 -> 0 over 200 ms on a square hidden right after it starts: still drawn while
        // the animation runs, then gone; no fill after, so the animation is cleared.
        AlphaAnimation fade = new AlphaAnimation(1f, 0f);
        fade.setDuration(200);
        fade.setInterpolator(new LinearInterpolator());
        Events fadeEvents = new Events();
        fade.setAnimationListener(fadeEvents);
        sq.startAnimation(fade);
        sq.setVisibility(View.GONE);
        drawAt(t + 400, box, null);
        Bitmap half = drawAt(t + 500, box, "view-alpha-mid");
        drawAt(t + 650, box, null);
        Bitmap gone = drawAt(t + 700, box, "view-alpha-end");
        int p = half.getPixel(5, 10);
        log("view anim alpha mid near half red=" + near(p, 0xffff8080) + " end="
                + hex(gone.getPixel(5, 10)) + " cleared=" + (sq.getAnimation() == null)
                + " events=" + fadeEvents.list + " view=" + sq.events);
        sq.setVisibility(View.VISIBLE);
        sq.events.setLength(0);

        // Duration scale 0: the animation ends on its first frame.
        setDurationScale(0f);
        TranslateAnimation jump = new TranslateAnimation(0, 40, 0, 0);
        jump.setDuration(10_000);
        jump.setFillAfter(true);
        Events jumpEvents = new Events();
        jump.setAnimationListener(jumpEvents);
        sq.startAnimation(jump);
        Bitmap jumped = drawAt(t + 800, box, "view-scale0");
        setDurationScale(1f);
        log("view anim scale 0 ended=" + jump.hasEnded() + " events=" + jumpEvents.list
                + " at 45 " + hex(jumped.getPixel(45, 10)));
        sq.clearAnimation();

        // XML: <set> with %p, %, interpolator, fillAfter and a start offset.
        Animation x = AnimationUtils.loadAnimation(this, R.anim.slide_fade);
        AnimationSet set = (AnimationSet) x;
        x.initialize(20, 20, 100, 40);
        Transformation tr = new Transformation();
        x.getTransformation(1000, tr);
        x.getTransformation(1100, tr);
        float[] v = new float[9];
        tr.getMatrix().getValues(v);
        String midStr = f3(v[Matrix.MSCALE_X]) + "," + f3(v[Matrix.MTRANS_X]) + ","
                + f3(v[Matrix.MTRANS_Y]) + " alpha=" + f3(tr.getAlpha());
        x.getTransformation(1300, tr);
        tr.getMatrix().getValues(v);
        log("view anim xml " + set.getAnimations().size() + " children duration="
                + x.computeDurationHint() + " fillAfter=" + x.getFillAfter() + " mid="
                + midStr + " end=" + f3(v[Matrix.MSCALE_X]) + "," + f3(v[Matrix.MSKEW_X]) + ","
                + f3(v[Matrix.MTRANS_X]) + " ended=" + x.hasEnded());

        // Per-frame cost of a running translate + alpha set drawn through the parent.
        AnimationSet run = new AnimationSet(true);
        run.addAnimation(new TranslateAnimation(0, 40, 0, 0));
        run.addAnimation(new AlphaAnimation(1f, 0.5f));
        run.setDuration(1_000_000);
        sq.startAnimation(run);
        final DisplayList dl = new DisplayList();
        final FrameLayout fbox = box;
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean)
                java.lang.management.ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().getId();
        long ms = t + 1000;
        long bytes = 0;
        long nanos = 0;
        for (int i = 0; i < 3000; i++) {
            final long[] cost = new long[2];
            inFrame(ms += 16, new Runnable() {
                @Override
                public void run() {
                    long b0 = mx.getThreadAllocatedBytes(tid);
                    long n0 = System.nanoTime();
                    Canvas c = dl.beginRecording(W, H);
                    fbox.draw(c);
                    dl.endRecording();
                    cost[0] = System.nanoTime() - n0;
                    cost[1] = mx.getThreadAllocatedBytes(tid) - b0;
                }
            });
            if (i >= 1000) {
                nanos += cost[0];
                bytes += cost[1];
            }
        }
        Log.i(TAG, "view animation (translate + alpha, 2 views): draw record " + nanos / 2000
                + " ns, " + bytes / 2000 + " bytes allocated per frame");
        // The animation step itself allocates nothing; the frame baseline is ~12-14 bytes.
        log("view anim steady draw allocation under 32 bytes=" + (bytes / 2000 < 32));
        sq.clearAnimation();
        return ms + 100;
    }

    // ---- idle ----

    private void checkIdle() {
        // Settle: frames until nothing is pending, then wait without running frames.
        frame(9_000_000);
        frame(9_000_016);
        mFrameRequests = 0;
        new Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                Object running;
                try {
                    // Hidden API: compiled against android.jar, called by reflection.
                    running = ValueAnimator.class.getMethod("getCurrentAnimationsCount")
                            .invoke(null);
                } catch (ReflectiveOperationException e) {
                    running = e;
                }
                log("idle frame requests=" + mFrameRequests + " animators=" + running);
                finish();
            }
        }, 300);
    }

    // ---- timings ----

    private void time(long t) {
        // 20 concurrent infinite animators: 10 by Property, 10 by name (method handles).
        Target[] targets = new Target[20];
        ObjectAnimator[] anims = new ObjectAnimator[20];
        for (int i = 0; i < 20; i++) {
            targets[i] = new Target();
            anims[i] = i < 10 ? ObjectAnimator.ofFloat(targets[i], VALUE, 0, 100)
                    : ObjectAnimator.ofFloat(targets[i], "value", 0, 100);
            anims[i].setDuration(1000);
            anims[i].setRepeatCount(ValueAnimator.INFINITE);
            anims[i].setRepeatMode(ValueAnimator.REVERSE);
            anims[i].start();
        }
        long ms = t;
        for (int i = 0; i < 5000; i++) {
            frame(ms += 16);
        }
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean)
                java.lang.management.ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().getId();
        int n = 2000;
        long bytes0 = mx.getThreadAllocatedBytes(tid);
        long cpu0 = mx.getCurrentThreadCpuTime();
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            frame(ms += 16);
        }
        long wall = (System.nanoTime() - t0) / n;
        long cpu = (mx.getCurrentThreadCpuTime() - cpu0) / n;
        long bytes = (mx.getThreadAllocatedBytes(tid) - bytes0) / n;
        Log.i(TAG, "20 animators: frame " + wall + " ns wall, " + cpu + " ns cpu, " + bytes
                + " bytes allocated per frame");
        log("steady frame allocation under 16 bytes=" + (bytes < 16));
        for (ObjectAnimator a : anims) {
            a.cancel();
        }

        // An animated vector frame: the animators' update plus the draw record, and the replay.
        AnimatedVectorDrawable avd = (AnimatedVectorDrawable) getDrawable(R.drawable.morph_avd);
        avd.setBounds(0, 0, 96, 96);
        DisplayList dl = new DisplayList();
        long update = 0;
        long draw = 0;
        long avdBytes = 0;
        long drawBytes = 0;
        int frames = 0;
        for (int round = 0; round < 40; round++) {
            avd.start();
            frame(ms += 16);
            for (int i = 0; i < 60; i++) {
                long b0 = mx.getThreadAllocatedBytes(tid);
                long u0 = System.nanoTime();
                frame(ms += 16);
                long u1 = System.nanoTime();
                long b1 = mx.getThreadAllocatedBytes(tid);
                Canvas c = dl.beginRecording(96, 96);
                avd.draw(c);
                dl.endRecording();
                long u2 = System.nanoTime();
                if (round >= 20) {
                    update += u1 - u0;
                    draw += u2 - u1;
                    avdBytes += b1 - b0;
                    drawBytes += mx.getThreadAllocatedBytes(tid) - b1;
                    frames++;
                }
            }
            avd.stop();
        }
        long replay = Debug.rasterReplayNanos(dl, 96, 96, 50);
        Log.i(TAG, "avd 96 px (morph + trim + color): animator update " + update / frames
                + " ns, draw record " + draw / frames + " ns (" + dl.size()
                + " bytes), raster replay " + replay + " ns; allocated per frame: update "
                + avdBytes / frames + " bytes, draw " + drawBytes / frames + " bytes");
        frame(ms += 16);
        frame(ms += 16);
    }
}
