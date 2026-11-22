package com.example.drawables;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;

/**
 * View trees laid out off-window, drawn into a recording canvas and replayed to a PNG: the
 * child drawing order (a group drawing its children reversed, and hit-testing a tap in the
 * same reversed order) and Z order (the elevated first child drawn over its sibling).
 */
final class ViewDrawing {
    private static final String TAG = MainActivity.TAG;

    private ViewDrawing() {}

    /** A frame that draws (and hit-tests) its children in reverse. */
    static final class ReversedFrame extends FrameLayout {
        ReversedFrame(Context context) {
            super(context);
            setChildrenDrawingOrderEnabled(true);
        }

        @Override
        protected int getChildDrawingOrder(int childCount, int drawingPosition) {
            return childCount - 1 - drawingPosition;
        }
    }

    static void check(Context context, String outBase) {
        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Color.WHITE);

        // Two full-size children of a reversed frame: index 0 (red) ends up on top.
        ReversedFrame reversed = new ReversedFrame(context);
        View red = tile(context, Color.RED, "red");
        View blue = tile(context, Color.BLUE, "blue");
        reversed.addView(red, new FrameLayout.LayoutParams(40, 40));
        reversed.addView(blue, new FrameLayout.LayoutParams(40, 40));
        root.addView(reversed, frame(40, 40, 0, 0));

        // Z order: the green first child has elevation, so it draws over the yellow one.
        FrameLayout z = new FrameLayout(context);
        View green = tile(context, Color.GREEN, "green");
        green.setElevation(4);
        View yellow = tile(context, Color.YELLOW, "yellow");
        z.addView(green, new FrameLayout.LayoutParams(40, 40));
        z.addView(yellow, new FrameLayout.LayoutParams(40, 40));
        root.addView(z, frame(40, 40, 60, 0));

        Bitmap png = render(root, 120, 60, outBase + "-views.png");
        probe(png, "order reversed", 20, 20);
        probe(png, "order z", 80, 20);
        Log.d(TAG, "order tap reversed=" + tap(reversed, 20, 20) + " z=" + tap(z, 20, 20));
    }

    private static View tile(Context context, int color, String name) {
        View v = new View(context);
        v.setBackgroundColor(color);
        v.setTag(name);
        v.setOnClickListener(x -> { });
        return v;
    }

    private static FrameLayout.LayoutParams frame(int w, int h, int left, int top) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = left;
        lp.topMargin = top;
        return lp;
    }

    private static Bitmap render(View root, int w, int h, String out) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(w, h);
        root.draw(c);
        dl.endRecording();
        Debug.renderPng(dl, w, h, out);
        return BitmapFactory.decodeFile(out);
    }

    /** The tag of the child that takes a tap at ({@code x}, {@code y}) in {@code group}. */
    private static String tap(ViewGroup group, float x, float y) {
        final String[] hit = {"none"};
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            child.setOnTouchListener((v, e) -> {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    hit[0] = (String) v.getTag();
                }
                return true;
            });
        }
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        group.dispatchTouchEvent(down);
        MotionEvent up = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, x, y, 0);
        group.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        return hit[0];
    }

    private static void probe(Bitmap png, String name, int x, int y) {
        Log.d(TAG, "probe " + name + " = " + String.format("%08x", png.getPixel(x, y)));
    }
}
