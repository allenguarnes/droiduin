package com.example.views;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;

/**
 * The view draw path as Android's (run at density 2): a framework Button's state list animator
 * (2 dp resting elevation, 4 dp more while pressed), a ScrollView's scroll bar shown after a
 * scroll (and the default fade timing), and, drawn through the window's render nodes: a
 * background projecting backwards (a borderless ripple's way) past its view's and parent's
 * clip onto the nearest ancestor background, a view rotated about X (and the default camera
 * distance), and two overlapping cards at one elevation, whose shadows both fall before
 * either card draws. One log line each.
 */
final class DrawPathCheck {
    private static final String TAG = "Views";

    private DrawPathCheck() {
    }

    static void run(MainActivity a) {
        stateListAnimator(a);
        scrollBars(a);
        renderNodes(a);
        nestedScroll(a);
    }

    /**
     * Nested scrolling (AOSP): a child's scroll start finds the ancestor that takes its axis
     * (through a group that only passes it up), which consumes part of the pre-scroll and hears
     * the stop.
     */
    private static void nestedScroll(MainActivity a) {
        final StringBuilder heard = new StringBuilder();
        FrameLayout outer = new FrameLayout(a) {
            @Override
            public boolean onStartNestedScroll(View child, View target, int axes) {
                heard.append("start ");
                return (axes & View.SCROLL_AXIS_VERTICAL) != 0;
            }

            @Override
            public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {
                consumed[1] = dy / 2;
            }

            @Override
            public void onStopNestedScroll(View child) {
                heard.append("stop");
                super.onStopNestedScroll(child);
            }
        };
        FrameLayout middle = new FrameLayout(a);
        View child = new View(a);
        child.setNestedScrollingEnabled(true);
        middle.addView(child);
        outer.addView(middle);
        boolean horizontal = child.startNestedScroll(View.SCROLL_AXIS_HORIZONTAL);
        boolean vertical = child.startNestedScroll(View.SCROLL_AXIS_VERTICAL);
        int[] consumed = new int[2];
        boolean pre = child.dispatchNestedPreScroll(0, 10, consumed, null);
        child.stopNestedScroll();
        Log.d(TAG, "nestedScroll horizontal=" + horizontal + " vertical=" + vertical
                + " axes=" + outer.getNestedScrollAxes() + " pre=" + pre + "," + consumed[1]
                + " parent=" + child.hasNestedScrollingParent() + " heard=" + heard);
    }

    private static void stateListAnimator(MainActivity a) {
        Button button = a.findViewById(R.id.button);
        button.jumpDrawablesToCurrentState();
        float resting = button.getZ();
        button.setPressed(true);
        button.jumpDrawablesToCurrentState();
        float pressed = button.getZ();
        button.setPressed(false);
        button.jumpDrawablesToCurrentState();
        Log.d(TAG, "stateListAnimator animator=" + (button.getStateListAnimator() != null)
                + " restingZ=" + resting + " pressedZ=" + pressed + " releasedZ=" + button.getZ());
    }

    /** A 100x100 ScrollView over 400 px of white, scrolled to the middle, drawn to a bitmap. */
    private static void scrollBars(MainActivity a) {
        ScrollView scroll = new ScrollView(a);
        View content = new View(a);
        content.setBackgroundColor(Color.WHITE);
        // A ScrollView measures its child's height unspecified: a plain view's is its minimum.
        content.setMinimumHeight(400);
        scroll.addView(content, new ViewGroup.LayoutParams(100, 400));
        scroll.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY));
        scroll.layout(0, 0, 100, 100);
        Bitmap before = draw(scroll);
        scroll.scrollTo(0, 150);
        Bitmap after = draw(scroll);
        // The thumb: a quarter of the height, from 3/8 down, at the right edge.
        Log.d(TAG, "scrollBars vertical=" + scroll.isVerticalScrollBarEnabled()
                + " width=" + scroll.getVerticalScrollbarWidth()
                + " before=" + Integer.toHexString(before.getPixel(98, 50))
                + " after=" + (after.getPixel(98, 50) != Color.WHITE)
                + " beside=" + Integer.toHexString(after.getPixel(50, 50))
                + " fade=" + scroll.getScrollBarDefaultDelayBeforeFade() + "+"
                + scroll.getScrollBarFadeDuration());
    }

    private static Bitmap draw(View v) {
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.translate(-v.getScrollX(), -v.getScrollY());
        v.draw(c);
        return b;
    }

    /**
     * A 200x100 white container, attached, drawn as the window draws (render nodes):
     * <ul>
     * <li>at (20,20) a 20x20 group (no background) holding a 20x20 view whose background
     * projects, a green circle of radius 16 around its center (30,30);
     * <li>at (100,20) a 40x40 red view rotated 60 degrees about X;
     * <li>two 40x40 blue cards at 8 px elevation, at (20,50) and (50,50).
     * </ul>
     */
    private static void renderNodes(MainActivity a) {
        FrameLayout container = new FrameLayout(a);
        container.setBackgroundColor(Color.WHITE);
        FrameLayout group = new FrameLayout(a);
        View projecting = new View(a);
        projecting.setBackground(new Projected());
        group.addView(projecting, new FrameLayout.LayoutParams(20, 20));
        container.addView(group, params(20, 20, 20, 20));
        View rotated = new View(a);
        rotated.setBackgroundColor(Color.RED);
        rotated.setRotationX(60);
        container.addView(rotated, params(100, 20, 40, 40));
        View cardA = card(a);
        View cardB = card(a);
        container.addView(cardA, params(20, 50, 40, 40));
        container.addView(cardB, params(50, 50, 40, 40));
        ViewGroup content = a.findViewById(android.R.id.content);
        content.addView(container, new FrameLayout.LayoutParams(200, 100));
        container.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY));
        container.layout(0, 0, 200, 100);

        // A headless run draws no window frames: set the light as a frame of this window would.
        droiduin.graphics.ShadowLight.beginWindowFrame(a, 0, 0);
        DisplayList dl = DisplayList.forWindow();
        container.draw(dl.beginRecording(200, 100));
        dl.endRecording();
        String out = a.getCacheDir() + "/drawpath.png";
        Debug.renderPng(dl, 200, 100, out);
        Bitmap b = BitmapFactory.decodeFile(out);
        content.removeView(container);
        Log.d(TAG, "projected inside=" + Integer.toHexString(b.getPixel(30, 30))
                + " pastClip=" + Integer.toHexString(b.getPixel(30, 15))
                + " outside=" + Integer.toHexString(b.getPixel(30, 4)));
        Log.d(TAG, "rotationX camera=" + rotated.getCameraDistance()
                + " top=" + Integer.toHexString(b.getPixel(120, 22))
                + " middle=" + Integer.toHexString(b.getPixel(120, 40)));
        // Inside card A, 2 px left of card B: B's shadow drew before A, so A shows clean.
        Log.d(TAG, "shadows cardA=" + Integer.toHexString(b.getPixel(48, 70))
                + " under=" + (b.getPixel(70, 93) != Color.WHITE));
    }

    private static View card(MainActivity a) {
        View v = new View(a);
        v.setBackgroundColor(Color.BLUE);
        v.setElevation(8);
        return v;
    }

    private static FrameLayout.LayoutParams params(int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = x;
        lp.topMargin = y;
        return lp;
    }

    /** Draws a green circle of radius 16 around its center, projecting (as borderless ripples). */
    static final class Projected extends Drawable {
        private final Paint mPaint = new Paint();

        Projected() {
            mPaint.setColor(Color.GREEN);
        }

        @Override
        public boolean isProjected() {
            return true;
        }

        @Override
        public void draw(Canvas canvas) {
            canvas.drawCircle(getBounds().exactCenterX(), getBounds().exactCenterY(), 16, mPaint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
