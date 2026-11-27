package com.example.lists;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EdgeEffect;
import android.widget.ListView;

/**
 * ListView behavior that shows on screen, as AOSP's ListView draws and lays it out (logged
 * under {@link MainActivity#TAG}):
 * <ul>
 * <li>{@code dividers}: a 100x200 list of three 40 px rows with a 2 px divider draws a divider
 *     below every row, the last one included, and skips the dividers next to a disabled row;
 * <li>{@code stack}: with stackFromBottom the rows end at the list's bottom;
 * <li>{@code choice}: in single choice mode the checked row is activated (rows that are not
 *     Checkable), and a click moves the activation;
 * <li>{@code stretch}: dragging a list at its top further down pulls its top edge effect (the
 *     Android 12+ stretch: the rows stay in place), dragging back releases the pull before
 *     the list scrolls, and lifting lets it recede.
 * </ul>
 * The first three lay out lists of their own (not attached) and record the draws into a
 * {@link Picture}; the stretch drags the activity's attached list with synthetic touches.
 */
final class ListLookCheck {
    private ListLookCheck() {}

    static void run(Context context, ListView attached) {
        dividers(context, false);
        dividers(context, true);
        stack(context);
        choice(context);
        stretch(attached);
    }

    /** A divider that records the bounds of each draw. */
    private static final class RecordingDivider extends ColorDrawable {
        final StringBuilder draws = new StringBuilder();

        RecordingDivider() {
            super(0xff000000);
        }

        @Override
        public void draw(Canvas canvas) {
            draws.append(' ').append(getBounds().toShortString());
        }
    }

    /** Three 40 px rows; {@code disabledMiddle}: the middle one is not enabled. */
    private static final class Rows extends BaseAdapter {
        private final boolean mDisabledMiddle;

        Rows(boolean disabledMiddle) {
            mDisabledMiddle = disabledMiddle;
        }

        @Override
        public int getCount() {
            return 3;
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
        public boolean areAllItemsEnabled() {
            return !mDisabledMiddle;
        }

        @Override
        public boolean isEnabled(int position) {
            return !mDisabledMiddle || position != 1;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView : new View(parent.getContext());
            v.setLayoutParams(new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 40));
            return v;
        }
    }

    private static ListView list(Context context, boolean disabledMiddle, RecordingDivider d) {
        ListView list = new ListView(context);
        list.setDivider(d);
        list.setDividerHeight(2);
        list.setAdapter(new Rows(disabledMiddle));
        return list;
    }

    private static void layout(ListView list) {
        list.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 100, 200);
    }

    private static String rows(ListView list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            sb.append(' ').append(c.getTop()).append("..").append(c.getBottom());
        }
        return sb.toString();
    }

    private static void dividers(Context context, boolean disabledMiddle) {
        RecordingDivider d = new RecordingDivider();
        ListView list = list(context, disabledMiddle, d);
        layout(list);
        Picture p = new Picture();
        list.draw(p.beginRecording(100, 200));
        p.endRecording();
        Log.d(MainActivity.TAG, "dividers" + (disabledMiddle ? " disabled middle" : "")
                + " rows" + rows(list) + " drawn" + d.draws);
    }

    private static void stack(Context context) {
        ListView list = list(context, false, new RecordingDivider());
        list.setStackFromBottom(true);
        layout(list);
        Log.d(MainActivity.TAG, "stack from bottom rows" + rows(list));
    }

    private static String activated(ListView list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.getChildCount(); i++) {
            sb.append(list.getChildAt(i).isActivated() ? '1' : '0');
        }
        return sb.toString();
    }

    private static void choice(Context context) {
        ListView list = list(context, false, new RecordingDivider());
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        layout(list);
        list.setItemChecked(1, true);
        layout(list);
        String checked = activated(list);
        list.performItemClick(list.getChildAt(2), 2, 2);
        Log.d(MainActivity.TAG, "choice activated " + checked + ", after click "
                + activated(list) + " checked=" + list.getCheckedItemPosition());
    }

    private static float topPull(ListView list) {
        try {
            // AOSP's hidden field (tests read it; apps reflect on it).
            EdgeEffect top = (EdgeEffect) AbsListView.class.getField("mEdgeGlowTop").get(list);
            return top.getDistance();
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static void touch(ListView list, long down, int action, float y) {
        MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                list.getWidth() - 10, y, 0);
        list.dispatchTouchEvent(ev);
        ev.recycle();
    }

    private static void stretch(ListView list) {
        list.setSelection(0);
        layout0(list);
        final long down = SystemClock.uptimeMillis();
        touch(list, down, MotionEvent.ACTION_DOWN, 20);
        for (int y = 40; y <= 220; y += 20) {
            touch(list, down, MotionEvent.ACTION_MOVE, y);
        }
        final float pulled = topPull(list);
        final int pulledTop = list.getChildAt(0).getTop();
        for (int y = 200; y >= 20; y -= 20) {
            touch(list, down, MotionEvent.ACTION_MOVE, y);
        }
        final float back = topPull(list);
        touch(list, down, MotionEvent.ACTION_UP, 20);
        Log.d(MainActivity.TAG, "stretch pulled=" + (pulled > 0.3f) + " first="
                + list.getFirstVisiblePosition() + " top=" + pulledTop + ", dragged back pull="
                + back + " first=" + list.getFirstVisiblePosition() + " scrollY="
                + list.getScrollY());
    }

    /** Lays the attached list out now (its setSelection(0) is otherwise the next frame's). */
    private static void layout0(ListView list) {
        list.measure(View.MeasureSpec.makeMeasureSpec(list.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(list.getHeight(), View.MeasureSpec.EXACTLY));
        list.layout(list.getLeft(), list.getTop(), list.getRight(), list.getBottom());
    }
}
