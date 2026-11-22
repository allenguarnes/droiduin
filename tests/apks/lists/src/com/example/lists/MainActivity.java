package com.example.lists;

import android.app.Activity;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.GridView;
import android.widget.ListView;
import android.widget.SimpleCursorAdapter;
import android.widget.Spinner;
import android.widget.TextView;

/**
 * A ListView of 100 items (ArrayAdapter counting getView calls and recycled convert views), a
 * 3-column GridView, a dropdown Spinner and a ListView bound to an in-memory SQLite cursor
 * through SimpleCursorAdapter. Logs one line per check under {@link #TAG}.
 *
 * <p>By default, after the first layout it checks the layout, scrolls the list
 * programmatically, times scrolling, long-presses and taps an item with synthetic touch
 * events, then finishes. With {@code -Dlists.live=1} it only logs item clicks and the first
 * visible position while real input (tests/framework/lists.sh, wl-inject) drives it.
 */
public class MainActivity extends Activity {
    static final String TAG = "Lists";
    static final boolean LIVE = "1".equals(System.getProperty("lists.live"));

    private ListView mList;
    private int mGetViews;
    private int mRecycled;
    private int mLastFirst = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        final String[] items = new String[100];
        for (int i = 0; i < items.length; i++) {
            items[i] = "Item " + i;
        }
        mList = (ListView) findViewById(R.id.list);
        mList.setAdapter(new ArrayAdapter<String>(this, R.layout.row, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                mGetViews++;
                if (convertView != null) {
                    mRecycled++;
                }
                return super.getView(position, convertView, parent);
            }
        });
        mList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Log.d(TAG, "click " + position + " " + ((TextView) view).getText());
            }
        });
        mList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position,
                    long id) {
                Log.d(TAG, "long click " + position);
                return true;
            }
        });
        mList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
            }

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {
                if (first != mLastFirst && mLastFirst >= 0 && LIVE) {
                    Log.d(TAG, "first " + first);
                }
                mLastFirst = first;
            }
        });

        final String[] cells = new String[9];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = "Cell " + i;
        }
        ((GridView) findViewById(R.id.grid)).setAdapter(
                new ArrayAdapter<String>(this, R.layout.row, cells));

        final Spinner spinner = (Spinner) findViewById(R.id.spinner);
        final ArrayAdapter<String> fruit = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, new String[] {"Apple", "Banana", "Cherry"});
        fruit.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(fruit);
        spinner.setSelection(1);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Log.d(TAG, "spinner selected " + position + " "
                        + ((TextView) view).getText());
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        final SQLiteDatabase db = SQLiteDatabase.create(null);
        db.execSQL("CREATE TABLE items (_id INTEGER PRIMARY KEY, name TEXT)");
        for (int i = 0; i < 5; i++) {
            db.execSQL("INSERT INTO items (name) VALUES (?)", new Object[] {"row " + i});
        }
        final Cursor cursor = db.rawQuery("SELECT _id, name FROM items ORDER BY _id", null);
        ((ListView) findViewById(R.id.cursor_list)).setAdapter(new SimpleCursorAdapter(this,
                R.layout.row, cursor, new String[] {"name"}, new int[] {android.R.id.text1}, 0));

        if (!LIVE) {
            // Runs once the window is attached, after its first traversal.
            getWindow().getDecorView().post(new Runnable() {
                @Override
                public void run() {
                    checkLayout();
                }
            });
        }
    }

    private static String bounds(View v) {
        return "[" + v.getLeft() + "," + v.getTop() + "][" + v.getRight() + "," + v.getBottom()
                + "]";
    }

    private static String text(View v) {
        return String.valueOf(((TextView) v).getText());
    }

    private void checkLayout() {
        ListView list = mList;
        Log.d(TAG, "list children=" + list.getChildCount() + " first="
                + list.getFirstVisiblePosition() + " last=" + list.getLastVisiblePosition()
                + " child3=" + bounds(list.getChildAt(3)) + " " + text(list.getChildAt(3))
                + " getView=" + mGetViews + " recycled=" + mRecycled);

        GridView grid = (GridView) findViewById(R.id.grid);
        Log.d(TAG, "grid columns=" + grid.getNumColumns() + " width=" + grid.getColumnWidth()
                + " children=" + grid.getChildCount() + " cell4=" + bounds(grid.getChildAt(4))
                + " " + text(grid.getChildAt(4)) + " cell8=" + bounds(grid.getChildAt(8)));

        Spinner spinner = (Spinner) findViewById(R.id.spinner);
        Log.d(TAG, "spinner position=" + spinner.getSelectedItemPosition() + " item="
                + spinner.getSelectedItem() + " view=" + text(spinner.getSelectedView())
                + " children=" + spinner.getChildCount());

        ListView cursorList = (ListView) findViewById(R.id.cursor_list);
        Log.d(TAG, "cursor children=" + cursorList.getChildCount() + " first="
                + text(cursorList.getChildAt(0)) + " third=" + text(cursorList.getChildAt(2))
                + " id2=" + cursorList.getItemIdAtPosition(2));

        mGetViews = 0;
        mRecycled = 0;
        list.setSelection(50);
        afterLayout(new Runnable() {
            @Override
            public void run() {
                checkScrolled();
            }
        });
    }

    private void checkScrolled() {
        ListView list = mList;
        Log.d(TAG, "setSelection(50) first=" + list.getFirstVisiblePosition() + " child0="
                + text(list.getChildAt(0)) + " getView=" + mGetViews + " recycled="
                + mRecycled);
        list.smoothScrollToPosition(70);
        Log.d(TAG, "smoothScrollToPosition(70) last=" + list.getLastVisiblePosition()
                + " bottom=" + list.getChildAt(list.getChildCount() - 1).getBottom());

        // Scrolling: every new row must come from a recycled view.
        mGetViews = 0;
        mRecycled = 0;
        int steps = 0;
        long start = System.nanoTime();
        while (list.canScrollList(-1)) {
            list.scrollListBy(-13);
            steps++;
        }
        while (list.canScrollList(1)) {
            list.scrollListBy(13);
            steps++;
        }
        long took = System.nanoTime() - start;
        Log.d(TAG, "scrolled top and bottom: first=" + list.getFirstVisiblePosition()
                + " last=" + list.getLastVisiblePosition() + " new views="
                + (mGetViews - mRecycled));
        Log.i(TAG, "scroll steps=" + steps + " getView=" + mGetViews + " avg "
                + took / steps / 1000 + " us/step");

        list.setSelection(0);
        afterLayout(new Runnable() {
            @Override
            public void run() {
                pressItem(2, 700);
            }
        });
    }

    /** Runs {@code r} after the next layout pass. */
    private void afterLayout(final Runnable r) {
        final ViewTreeObserver vto = mList.getViewTreeObserver();
        vto.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                vto.removeOnGlobalLayoutListener(this);
                mList.post(r);
            }
        });
    }

    /** Synthetic touch: DOWN on item {@code position}, UP {@code ms} later. */
    private void pressItem(final int position, final long ms) {
        View child = mList.getChildAt(position - mList.getFirstVisiblePosition());
        final float x = child.getWidth() / 2f;
        final float y = child.getTop() + child.getHeight() / 2f;
        final long down = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        mList.dispatchTouchEvent(ev);
        ev.recycle();
        mList.postDelayed(new Runnable() {
            @Override
            public void run() {
                MotionEvent up = MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_UP, x, y, 0);
                mList.dispatchTouchEvent(up);
                up.recycle();
                if (ms > 100) {
                    // The long press consumed the gesture; now a plain tap.
                    pressItem(3, 50);
                } else {
                    mList.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            finish();
                        }
                    }, 300);
                }
            }
        }, ms);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "onDestroy");
    }
}
