package com.example.drawables;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroupOverlay;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import droiduin.graphics.ShadowLight;

/**
 * View trees drawn by hand into a recording canvas and replayed to a PNG: the
 * child drawing order (a group drawing its children reversed, and hit-testing a tap in the
 * same reversed order), Z order (the elevated first child drawn over its sibling), clipping
 * to a round-rect outline, foreground gravity (appcompat's content overlay), tint and
 * foregroundInsidePadding, view overlays (drawables and a view drawn above a group's children,
 * invalidation forwarded to the host, clear), a frame that rounds its background by wrapping
 * whatever {@code setBackground} gets (so {@code setBackgroundColor} must go through it, as on
 * Android: a pill, clipped by a path or by a render node's outline), and elevation shadows (a white card: darker below than above, as
 * the light is above the window; another with red shadow colors), render node shadows in
 * and out of a reorder section, and a view blurred by a render effect. Also times recording
 * and replaying ten elevated cards.
 */
final class ViewDrawing {
    private static final String TAG = MainActivity.TAG;

    private ViewDrawing() {}

    /** A view counting dirty-rect invalidations (an overlay forwards its own to its host). */
    static final class Counting extends View {
        int invalidations;

        Counting(Context context) {
            super(context);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void invalidate(android.graphics.Rect dirty) {
            invalidations++;
            super.invalidate(dirty);
        }
    }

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

    /**
     * A frame rounding its background, as apps' rounded-corner layouts do: {@code setBackground}
     * wraps the drawable in one clipped to a round rect (radius 16 on a 30 px high frame: a
     * pill), so a plain {@code setBackgroundColor} is rounded too.
     */
    static final class RoundedFrame extends FrameLayout {
        private final boolean mNode;

        RoundedFrame(Context context, boolean node) {
            super(context);
            mNode = node;
        }

        @Override
        public void setBackground(Drawable background) {
            super.setBackground(background == null ? null : new Rounded(background, mNode));
        }
    }

    /** Draws its drawable clipped to a round rect: by a path, or by a render node's outline. */
    private static final class Rounded extends DrawableWrapper {
        private static final float RADIUS = 16;
        private final boolean mNode;
        private final Path mPath = new Path();
        private final RenderNode mRenderNode = new RenderNode("rounded");

        Rounded(Drawable drawable, boolean node) {
            super(drawable);
            mNode = node;
            mRenderNode.setClipToOutline(true);
        }

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            if (mNode) {
                Outline outline = new Outline();
                outline.setRoundRect(0, 0, w, h, RADIUS);
                outline.setAlpha(1);
                mRenderNode.setOutline(outline);
                mRenderNode.setPosition(0, 0, w, h);
                super.draw(mRenderNode.beginRecording());
                mRenderNode.endRecording();
                canvas.drawRenderNode(mRenderNode);
                return;
            }
            float[] radii = new float[8];
            java.util.Arrays.fill(radii, RADIUS);
            mPath.rewind();
            mPath.addRoundRect(0, 0, w, h, radii, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(mPath);
            super.draw(canvas);
            canvas.restore();
        }
    }

    /**
     * Builds the tree, attaches it as {@code activity}'s content (views build their outlines
     * only while attached, as AOSP's), then once attached draws and probes it and runs
     * {@code then}.
     */
    static void check(Activity activity, String outBase, Runnable then) {
        final Context context = activity;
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

        // Clip to a round-rect outline (radius 15): the corners keep the white root.
        View clipped = new View(context);
        clipped.setBackgroundColor(Color.BLUE);
        clipped.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 15);
            }
        });
        clipped.setClipToOutline(true);
        root.addView(clipped, frame(40, 40, 120, 0));

        // Foregrounds: a white color under appcompat's windowContentOverlay gravity
        // (fill_horizontal|top) has no intrinsic height, so it draws nothing over the blue
        // child; under the default fill gravity it covers it.
        root.addView(foregrounded(context, Gravity.FILL_HORIZONTAL | Gravity.TOP),
                frame(40, 40, 0, 60));
        root.addView(foregrounded(context, -1), frame(40, 40, 60, 60));
        // Foreground tint: the white foreground tinted green (SRC_IN).
        FrameLayout tintedForeground = foregrounded(context, -1);
        tintedForeground.setForegroundTintList(
                android.content.res.ColorStateList.valueOf(Color.GREEN));
        root.addView(tintedForeground, frame(40, 40, 120, 60));
        // foregroundInsidePadding: false in the framework's screen_simple content frame (a
        // private attribute), so its foreground stays inside the padding; a plain FrameLayout
        // (true) covers the padding too.
        ViewGroup screen = (ViewGroup) android.view.LayoutInflater.from(context).inflate(
                context.getResources().getIdentifier("screen_simple", "layout", "android"),
                null);
        FrameLayout content = screen.findViewById(android.R.id.content);
        screen.removeView(content);
        root.addView(padded(content), frame(40, 40, 180, 60));
        root.addView(padded(new FrameLayout(context)), frame(40, 40, 240, 60));

        // Overlays draw above the content: a group's overlay drawable and view over its blue
        // child, a plain view's overlay drawable over its yellow background, and a cleared one.
        FrameLayout group = new FrameLayout(context);
        group.addView(tile(context, Color.BLUE, "under"), new FrameLayout.LayoutParams(40, 40));
        root.addView(group, frame(40, 40, 120, 120));
        ColorDrawable overDrawable = new ColorDrawable(Color.RED);
        overDrawable.setBounds(0, 0, 20, 40);
        ViewGroupOverlay overlay = group.getOverlay();
        overlay.add(overDrawable);
        FrameLayout oldParent = new FrameLayout(context);
        View overView = tile(context, Color.GREEN, "over");
        oldParent.addView(overView);
        overlay.add(overView);
        overView.layout(20, 0, 40, 40);
        Counting host = new Counting(context);
        host.setBackgroundColor(Color.YELLOW);
        root.addView(host, frame(40, 40, 180, 120));
        ColorDrawable hostDrawable = new ColorDrawable(Color.RED);
        hostDrawable.setBounds(0, 0, 40, 20);
        host.getOverlay().add(hostDrawable);
        host.getOverlay().add(hostDrawable); // a no-op
        hostDrawable.invalidateSelf();
        FrameLayout cleared = new FrameLayout(context);
        cleared.addView(tile(context, Color.BLUE, "kept"), new FrameLayout.LayoutParams(40, 40));
        root.addView(cleared, frame(40, 40, 240, 120));
        ColorDrawable gone = new ColorDrawable(Color.RED);
        gone.setBounds(0, 0, 40, 40);
        cleared.getOverlay().add(gone);
        cleared.getOverlay().add(tile(context, Color.GREEN, "gone"));
        cleared.getOverlay().clear();
        Log.d(TAG, "overlay same=" + (group.getOverlay() == overlay) + " moved="
                + (oldParent.getChildCount() == 0 && overView.getParent() != oldParent)
                + " invalidations=" + host.invalidations + " callback="
                + (gone.getCallback() == null));

        // Rounded frames (a recording timer's pill): a color set before and after.
        for (int i = 0; i < 2; i++) {
            RoundedFrame pill = new RoundedFrame(context, i == 1);
            pill.setBackgroundColor(Color.GRAY);
            pill.setBackgroundColor(0xffff0169);
            root.addView(pill, frame(60, 30, i * 80, 180));
        }

        // Elevated cards (outline from a ColorDrawable background), low in the canvas so the
        // spot shadow falls visibly below them.
        View card = new View(context);
        card.setBackgroundColor(Color.WHITE);
        card.setElevation(16);
        root.addView(card, frame(40, 40, 180, 300));
        View tinted = new View(context);
        tinted.setBackgroundColor(Color.WHITE);
        tinted.setElevation(16);
        tinted.setOutlineAmbientShadowColor(Color.RED);
        tinted.setOutlineSpotShadowColor(Color.RED);
        root.addView(tinted, frame(40, 40, 240, 300));

        activity.setContentView(root);
        root.post(() -> {
            try {
                probe(context, root, reversed, z, outBase);
            } catch (RuntimeException e) {
                Log.e(TAG, "failed", e);
            }
            then.run();
        });
    }

    private static void probe(Context context, FrameLayout root, ViewGroup reversed, ViewGroup z,
            String outBase) {
        // A window's canvas, as a live frame: attached views draw through their render nodes
        // (shadows, outline clips); a software canvas draws neither, as AOSP's.
        Bitmap png = render(root, 300, 400, outBase + "-views.png", true);
        probe(png, "order reversed", 20, 20);
        probe(png, "order z", 80, 20);
        Log.d(TAG, "order tap reversed=" + tap(reversed, 20, 20) + " z=" + tap(z, 20, 20));
        probe(png, "outline clip corner", 121, 1);
        probe(png, "outline clip center", 140, 20);
        probe(png, "pill path corner", 2, 182);
        probe(png, "pill path center", 30, 195);
        probe(png, "pill node corner", 82, 182);
        probe(png, "pill node center", 110, 195);
        probe(png, "foreground top gravity", 20, 80);
        probe(png, "foreground fill", 80, 80);
        probe(png, "foreground tint", 140, 80);
        probe(png, "foreground in padding false", 185, 65);
        probe(png, "foreground in padding true", 245, 65);
        probe(png, "overlay drawable", 130, 140);
        probe(png, "overlay view", 150, 140);
        probe(png, "overlay on view", 190, 130);
        probe(png, "overlay view content", 190, 150);
        probe(png, "overlay cleared", 260, 140);
        // The card spans y 300..340; the light is at the top of the canvas.
        int above = png.getPixel(200, 297);
        int below = png.getPixel(200, 342); // both 2.5 px from the card
        int far = png.getPixel(200, 398);
        int redBelow = png.getPixel(260, 342);
        Log.d(TAG, "shadow below darker=" + (Color.red(below) < Color.red(above) - 8)
                + " above shaded=" + (Color.red(above) < 255) + " far clear="
                + (far == Color.WHITE) + " card=" + String.format("%08x", png.getPixel(200, 320))
                + " gray=" + (Color.red(below) == Color.green(below)));
        Log.d(TAG, "shadow colored red=" + (Color.red(redBelow) > Color.green(redBelow) + 8));
        checkNodeShadowsAndEffects(context, outBase);
        Log.i(TAG, "shadow pixels above=" + String.format("%08x", above) + " below="
                + String.format("%08x", below) + " red below=" + String.format("%08x", redBelow));
        timeCards(context);
    }

    /**
     * Render nodes and effects as Compose draws them: a window frame's canvas reports
     * hardware acceleration; an elevated node casts its shadow only inside a reorder section
     * (enableZ); a view blurred by a render effect spreads its red square past its edges.
     */
    private static void checkNodeShadowsAndEffects(Context context, String outBase) {
        DisplayList dl = DisplayList.forWindow();
        Canvas c = dl.beginRecording(200, 120);
        boolean accelerated = c.isHardwareAccelerated();
        c.drawColor(Color.WHITE);
        RenderNode node = new RenderNode("card");
        node.setPosition(0, 0, 40, 40);
        Outline outline = new Outline();
        outline.setRect(0, 0, 40, 40);
        outline.setAlpha(1); // a new outline casts no shadow (alpha 0), as on Android
        node.setOutline(outline);
        node.setElevation(16);
        RecordingCanvas rc = node.beginRecording();
        rc.drawColor(Color.WHITE);
        node.endRecording();
        ShadowLight.beginWindowFrame(context, 0, 0);
        c.translate(20, 40);
        c.drawRenderNode(node); // outside a reorder section: no shadow
        c.translate(100, 0);
        c.enableZ();
        c.drawRenderNode(node);
        c.disableZ();
        dl.endRecording();
        Debug.renderPng(dl, 200, 120, outBase + "-nodes.png");
        Bitmap png = BitmapFactory.decodeFile(outBase + "-nodes.png");
        // Both cards span y 40..80; 3 px below them.
        int plain = png.getPixel(40, 83);
        int inZ = png.getPixel(140, 83);
        Log.d(TAG, "node shadow accelerated=" + accelerated + " outside z=" + String.format(
                "%08x", plain) + " in z darker=" + (Color.red(inZ) < Color.red(plain) - 8));

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Color.WHITE);
        FrameLayout blurred = new FrameLayout(context);
        View square = new View(context);
        square.setBackgroundColor(Color.RED);
        blurred.addView(square, frame(20, 20, 10, 10));
        blurred.setRenderEffect(RenderEffect.createBlurEffect(6, 6, Shader.TileMode.DECAL));
        root.addView(blurred, frame(40, 40, 0, 0));
        png = render(root, 60, 60, outBase + "-effect.png");
        int edge = png.getPixel(7, 20); // 3 px left of the square
        Log.d(TAG, "effect blur spread=" + (Color.green(edge) < 250 && Color.red(edge) > 250)
                + " far clear=" + (png.getPixel(55, 55) == Color.WHITE));
    }

    /** Record and raster replay cost of a 360x800 screen of ten elevated cards (I/ line). */
    private static void timeCards(Context context) {
        for (int elevation : new int[] {0, 8}) {
            FrameLayout root = new FrameLayout(context);
            root.setBackgroundColor(0xfff5f5f5);
            for (int i = 0; i < 10; i++) {
                View card = new View(context);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.WHITE);
                bg.setCornerRadius(8);
                card.setBackground(bg);
                card.setElevation(elevation);
                root.addView(card, frame(320, 64, 20, 10 + i * 78));
            }
            root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 360, 800);
            DisplayList dl = new DisplayList();
            long record = 0;
            for (int k = 0; k < 400; k++) {
                long t = System.nanoTime();
                Canvas c = dl.beginRecording(360, 800);
                root.draw(c);
                dl.endRecording();
                if (k >= 200) {
                    record += (System.nanoTime() - t) / 200;
                }
            }
            long replay = Debug.rasterReplayNanos(dl, 360, 800, 50);
            Log.i(TAG, "10 cards elevation " + elevation + ": record " + record / 1000
                    + " us, raster replay " + replay / 1000 + " us, " + dl.size() + " bytes");
        }
    }

    /** A frame with a blue child under a white foreground, gravity {@code gravity} (-1: default). */
    private static FrameLayout foregrounded(Context context, int gravity) {
        FrameLayout f = new FrameLayout(context);
        f.addView(tile(context, Color.BLUE, "fg"), new FrameLayout.LayoutParams(40, 40));
        f.setForeground(new ColorDrawable(Color.WHITE));
        if (gravity != -1) {
            f.setForegroundGravity(gravity);
        }
        return f;
    }

    /** {@code f} red, with 10 px padding and a white foreground over the whole frame. */
    private static FrameLayout padded(FrameLayout f) {
        f.setBackgroundColor(Color.RED);
        f.setPadding(10, 10, 10, 10);
        f.setForeground(new ColorDrawable(Color.WHITE));
        f.setForegroundGravity(Gravity.FILL);
        return f;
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
        return render(root, w, h, out, false);
    }

    /** {@code root} laid out at {@code w x h}, drawn into a window's canvas when {@code window}. */
    private static Bitmap render(View root, int w, int h, String out, boolean window) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
        DisplayList dl = window ? DisplayList.forWindow() : new DisplayList();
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
