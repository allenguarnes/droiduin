package com.example.gl;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.ArrayList;

/**
 * Layers kept between frames must be drawn again whenever anything inside them changed (run at
 * density 1). Four hardware-layer panels on a teal (#00897b) root:
 * <ul>
 * <li>A (20,20) 360x60: a {@link Strip}, a RecyclerView-like horizontal list of 60 px cells
 * (adapter position p shows {@code PALETTE[(p + 3 * generation) % 8]}). Space scrolls it 90 px
 * over 15 frames, recycling cells that leave on the left as the ones entering on the right;
 * then the panel fades out ({@code animate().alpha(0).withLayer()}), every cell is rebound in
 * place while it is invisible, as RecyclerView's change pass does (scrap: detached from the
 * list, rebound, attached again at the same bounds, inside the layout its adapter's change
 * notice requests), and it fades back in.
 * <li>B (20,100) 360x60: the same list, rebound in place while its layer is kept.
 * <li>C (20,180) 100x60: a red 40x40 child at (10,10) inside a group that does not pass
 * {@code onDescendantInvalidated} up but redraws itself instead (as Compose's AndroidView
 * holder invalidates its layer); it turns blue.
 * <li>D (140,180) 100x60: a red 40x40 child at (10,10) that turns blue, after which the app
 * draws the panel into a Bitmap (a snapshot) before the next frame.
 * </ul>
 * Logs "stale ready rendered=R reused=U" once the layers are kept (U counts kept images drawn
 * again), and "stale done rendered=R reused=U" after the fade.
 */
public class StaleLayerActivity extends Activity {
    static final int[] PALETTE = {
        0xffe53935, 0xff1e88e5, 0xff43a047, 0xfffdd835,
        0xff8e24aa, 0xff6d4c41, 0xff3949ab, 0xffff9800,
    };
    static final int CELL = 60;

    FrameLayout panelA;
    Strip stripA, stripB;
    View childC, childD;
    FrameLayout panelD;
    boolean started;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff00897b);
        panelA = panel(root, 20, 20, 360);
        stripA = new Strip(this);
        panelA.addView(stripA);
        FrameLayout panelB = panel(root, 20, 100, 360);
        stripB = new Strip(this);
        panelB.addView(stripB);

        FrameLayout panelC = panel(root, 20, 180, 100);
        FrameLayout blocker = new FrameLayout(this) {
            @Override
            public void onDescendantInvalidated(View child, View target) {
                // Not passed up: the host redraws by other means.
                invalidate();
            }
        };
        panelC.addView(blocker);
        childC = child(blocker);

        panelD = panel(root, 140, 180, 100);
        childD = child(panelD);
        setContentView(root);

        root.postOnAnimation(new Runnable() {
            int frame;

            @Override
            public void run() {
                if (++frame < 5) {
                    // Frames that draw only the root: the panels' layers are kept and reused.
                    root.invalidate();
                    root.postOnAnimation(this);
                    return;
                }
                Log.d(MainActivity.TAG, "stale ready " + stats());
            }
        });
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode != KeyEvent.KEYCODE_SPACE || started) {
            return super.onKeyDown(keyCode, event);
        }
        started = true;
        stripB.rebindInPlace();
        childC.setBackgroundColor(0xff1e88e5);
        childD.setBackgroundColor(0xff1e88e5);
        Bitmap snapshot = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888);
        panelD.draw(new Canvas(snapshot));
        stripA.postOnAnimation(new Runnable() {
            int frame;

            @Override
            public void run() {
                if (frame++ < 15) {
                    stripA.scrollBy(6);
                    stripA.postOnAnimation(this);
                    return;
                }
                Log.d(MainActivity.TAG, "stale scrolled first=" + stripA.first);
                panelA.animate().alpha(0f).setDuration(150).withLayer().withEndAction(() -> {
                    stripA.rebindInPlace();
                    panelA.animate().alpha(1f).setDuration(150).withLayer()
                            .withEndAction(() -> panelA.postOnAnimation(() -> panelA
                                    .postOnAnimation(() -> Log.d(MainActivity.TAG,
                                            "stale done " + stats()))));
                });
            }
        });
        return true;
    }

    /** A white hardware-layer panel of {@code w x 60} at (x, y). */
    private FrameLayout panel(FrameLayout root, int x, int y, int w) {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(0xffffffff);
        panel.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, 60);
        lp.setMargins(x, y, 0, 0);
        root.addView(panel, lp);
        return panel;
    }

    /** A red 40x40 child at (10,10) of {@code parent}. */
    private View child(FrameLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(0xffe53935);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(40, 40);
        lp.setMargins(10, 10, 0, 0);
        parent.addView(v, lp);
        return v;
    }

    /** droiduin's layer counters, read by reflection (no SDK API). */
    private static String stats() {
        try {
            long[] s = (long[]) Class.forName("droiduin.graphics.Debug").getMethod("layerStats")
                    .invoke(null);
            return "rendered=" + s[0] + " reused=" + s[1];
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    /** A list cell: fills with its bound color, as an image a holder binds. */
    static final class Cell extends View {
        int color;

        Cell(Context context) {
            super(context);
        }

        void bind(int position, int generation) {
            color = PALETTE[(position + 3 * generation) % PALETTE.length];
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(color);
        }
    }

    /**
     * A horizontal list of {@link #CELL} px cells, recycling as RecyclerView does: cells
     * scrolled out are detached into a scrap list and attached again, rebound, where cells
     * come in; {@link #rebindInPlace} is RecyclerView's change pass, run by the layout the
 * adapter's change notice requests (as on Android, a view rebound while detached from its
 * list is drawn again only through that request).
     */
    static final class Strip extends ViewGroup {
        final ArrayList<Cell> scrap = new ArrayList<>();
        /** The adapter position of the first child, and how far the list scrolled past it. */
        int first, offset, generation;

        Strip(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            fill();
            for (int i = 0; i < getChildCount(); i++) {
                place(getChildAt(i), i);
            }
        }

        private void place(View cell, int index) {
            int left = index * CELL - offset;
            cell.measure(MeasureSpec.makeMeasureSpec(CELL, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(getHeight(), MeasureSpec.EXACTLY));
            cell.layout(left, 0, left + CELL, getHeight());
        }

        /** Adds cells until the list's width is covered. */
        private void fill() {
            while (getChildCount() * CELL - offset < getWidth()) {
                int index = getChildCount();
                Cell cell;
                if (scrap.isEmpty()) {
                    cell = new Cell(getContext());
                    cell.bind(first + index, generation);
                    addViewInLayout(cell, -1, new LayoutParams(CELL, CELL), true);
                } else {
                    cell = scrap.remove(scrap.size() - 1);
                    cell.bind(first + index, generation);
                    attachViewToParent(cell, -1, cell.getLayoutParams());
                }
                place(cell, index);
            }
        }

        void scrollBy(int dx) {
            offset += dx;
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).offsetLeftAndRight(-dx);
            }
            while (getChildCount() > 0 && getChildAt(0).getRight() <= 0) {
                Cell gone = (Cell) getChildAt(0);
                detachViewFromParent(0);
                scrap.add(gone);
                first++;
                offset -= CELL;
            }
            fill();
        }

        void rebindInPlace() {
            requestLayout();
            generation++;
            int n = getChildCount();
            Cell[] cells = new Cell[n];
            for (int i = 0; i < n; i++) {
                cells[i] = (Cell) getChildAt(i);
            }
            detachAllViewsFromParent();
            for (int i = 0; i < n; i++) {
                cells[i].bind(first + i, generation);
                attachViewToParent(cells[i], i, cells[i].getLayoutParams());
                place(cells[i], i);
            }
        }
    }
}
