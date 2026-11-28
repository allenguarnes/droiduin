package com.example.relayout;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * Views that request layout while the window lays out, for tests/framework/relayout.sh, as a
 * toolbar whose menu is filled in during layout. The tree (sizes in px):
 * <pre>
 * group (FrameLayout)
 *   bar (FrameLayout 400x60) > row (FrameLayout) > menu (LinearLayout, wrap, at the end)
 *   fab (View 60x60, bottom end): adds the pending item to the menu in its onLayout
 * </pre>
 * <ul>
 * <li>first frame: the fab adds item1 (40 wide) while laid out after the bar; item1 is laid
 * out before the first draw. item1 grows to 80 when first laid out (a request during the
 * second pass), which shows in a later frame;
 * <li>then: row's layout request is left pending ({@code forceLayout}, so its ancestors
 * are not laid out again) and the fab is laid out again from its own request, adding item2;
 * item2's request stops at row, and must still get laid out;
 * <li>last: a GONE view (late, 50x30) is shown and a runnable posted on it, which must see it
 * laid out.
 * </ul>
 * Logs one line per check (tag Relayout), then finishes.
 */
public class MainActivity extends Activity {
    static final String TAG = "Relayout";

    private final Handler mHandler = new Handler();
    private LinearLayout mMenu;
    private View mPending;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final FrameLayout group = new FrameLayout(this);
        FrameLayout bar = new FrameLayout(this);
        final FrameLayout row = new FrameLayout(this);
        mMenu = new LinearLayout(this);
        row.addView(mMenu, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
        bar.addView(row, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        group.addView(bar, new FrameLayout.LayoutParams(400, 60));
        final View fab = new View(this) {
            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                if (mPending != null) {
                    View item = mPending;
                    mPending = null;
                    mMenu.addView(item);
                }
            }
        };
        fab.setBackgroundColor(Color.BLUE);
        group.addView(fab, new FrameLayout.LayoutParams(60, 60, Gravity.BOTTOM | Gravity.END));
        final View late = new View(this);
        late.setVisibility(View.GONE);
        group.addView(late, new FrameLayout.LayoutParams(50, 30, Gravity.CENTER));
        setContentView(group);

        final Item item1 = new Item(this, 40, 80);
        final Item item2 = new Item(this, 40, 40);
        mPending = item1;
        group.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        group.getViewTreeObserver().removeOnPreDrawListener(this);
                        Log.d(TAG, "first draw item1=" + item1.getWidth() + " laidOut="
                                + item1.isLaidOut());
                        mHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                row.forceLayout();
                                mPending = item2;
                                fab.requestLayout();
                            }
                        }, 200);
                        mHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                Log.d(TAG, "later item1=" + item1.getWidth() + " item2="
                                        + item2.getWidth() + " laidOut=" + item2.isLaidOut());
                                // Right after a frame (the next one a frame period away):
                                // shown, then a post, which runs after the layout that shows
                                // it (the scheduled traversal's sync barrier), as Material's
                                // SearchBar expects when it animates from the view's bounds.
                                Choreographer.getInstance().postFrameCallback(
                                        t -> mHandler.post(() -> {
                                            late.setVisibility(View.VISIBLE);
                                            late.post(() -> {
                                                Log.d(TAG, "posted after show late="
                                                        + late.getWidth() + "x"
                                                        + late.getHeight());
                                                finish();
                                            });
                                        }));
                            }
                        }, 600);
                        return true;
                    }
                });
    }

    /** A menu item {@code width} wide that grows to {@code grown} when first laid out. */
    static final class Item extends View {
        private int mWidth;
        private final int mGrown;

        Item(Context context, int width, int grown) {
            super(context);
            mWidth = width;
            mGrown = grown;
            setBackgroundColor(Color.RED);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(mWidth, 40);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            if (mWidth != mGrown) {
                mWidth = mGrown;
                requestLayout();
            }
        }
    }
}
