package com.example.lists;

import android.app.Activity;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.ExpandableListView;
import android.widget.GridView;
import android.widget.ListView;
import android.widget.MultiAutoCompleteTextView;
import android.widget.SimpleExpandableListAdapter;
import android.widget.SimpleCursorAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A ListView of 100 items (ArrayAdapter counting getView calls and recycled convert views), a
 * 3-column GridView, a dropdown Spinner and a ListView bound to an in-memory SQLite cursor
 * through SimpleCursorAdapter, an AutoCompleteTextView, a MultiAutoCompleteTextView and an
 * ExpandableListView (SimpleExpandableListAdapter) whose group indicator records its draws. Logs one line per check under
 * {@link #TAG}.
 *
 * <p>By default, after the first layout it checks the layout, scrolls the list
 * programmatically, completes a word in the AutoCompleteTextView, times scrolling, long-presses and taps an item with synthetic touch
 * events, checks attach bookkeeping ({@link AttachCheck}) and what lists show
 * ({@link ListLookCheck}), then finishes. With {@code -Dlists.live=1} it only logs item clicks and the first
 * visible position while real input (tests/framework/lists.sh, wl-inject) drives it, plus
 * touchpad scrolls: the window's two-finger-swipe MotionEvents (action, source, tool type,
 * classification, gesture scroll distance), the list's fling and where it came to rest, and
 * the ACTION_SCROLL a view that only handles generic motion (below the lists) gets.
 */
public class MainActivity extends Activity {
    static final String TAG = "Lists";
    static final boolean LIVE = "1".equals(System.getProperty("lists.live"));

    private ListView mList;
    private int mGetViews;
    private int mGridGetViews;
    private int mRecycled;
    private int mLastFirst = -1;
    private boolean mFlung;
    private int mSwipeMoves;
    private ExpandableListView mExpandable;
    /** What the group indicator drew since the last {@link #indicatorDraws()}. */
    private final StringBuilder mIndicatorDraws = new StringBuilder();

    /** A group indicator that records the bounds and expanded state of each draw. */
    private final class RecordingIndicator extends Drawable {
        private boolean mExpanded;

        @Override
        public void draw(Canvas canvas) {
            mIndicatorDraws.append(' ').append(getBounds().toShortString())
                    .append(mExpanded ? "+" : "-");
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] state) {
            boolean expanded = false;
            for (int s : state) {
                expanded |= s == android.R.attr.state_expanded;
            }
            mExpanded = expanded;
            return true;
        }

        @Override
        public int getIntrinsicWidth() {
            return 24;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (LIVE && ev.getClassification() == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE) {
            final int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                mSwipeMoves = 0;
            }
            if (action != MotionEvent.ACTION_MOVE || mSwipeMoves++ == 0) {
                Log.d(TAG, "swipe " + MotionEvent.actionToString(action) + " source=0x"
                        + Integer.toHexString(ev.getSource()) + " tool=" + ev.getToolType(0)
                        + " gestureDy>0="
                        + (ev.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE) > 0)
                        + (action == MotionEvent.ACTION_UP ? " moves=" + mSwipeMoves : ""));
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (LIVE && (action == MotionEvent.ACTION_HOVER_ENTER
                || action == MotionEvent.ACTION_HOVER_EXIT)) {
            Log.d(TAG, MotionEvent.actionToString(action));
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (LIVE) {
            // Handles only generic motion: a touchpad scroll reaches it as ACTION_SCROLL.
            View pad = new View(this) {
                @Override
                public boolean onGenericMotionEvent(MotionEvent e) {
                    if (e.getActionMasked() != MotionEvent.ACTION_SCROLL) {
                        return false;
                    }
                    Log.d(TAG, "pad scroll down=" + (e.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0));
                    return true;
                }
            };
            ((ViewGroup) findViewById(R.id.root)).addView(pad,
                    new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40));
        }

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
                View row = super.getView(position, convertView, parent);
                if (LIVE) {
                    // Rows the stretch check can tell apart: even red, odd green.
                    row.setBackgroundColor(position % 2 == 0 ? 0xffe04040 : 0xff40a040);
                }
                return row;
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
                if (!LIVE) {
                    return;
                }
                if (scrollState == SCROLL_STATE_FLING) {
                    mFlung = true;
                    Log.d(TAG, "fling at " + view.getFirstVisiblePosition());
                } else if (scrollState == SCROLL_STATE_IDLE && mFlung) {
                    mFlung = false;
                    Log.d(TAG, "rest at " + view.getFirstVisiblePosition());
                }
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
                new ArrayAdapter<String>(this, R.layout.row, cells) {
                    @Override
                    public View getView(int position, View convertView, ViewGroup parent) {
                        mGridGetViews++;
                        return super.getView(position, convertView, parent);
                    }
                });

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

        final AutoCompleteTextView auto = (AutoCompleteTextView) findViewById(R.id.auto);
        auto.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_dropdown_item_1line,
                new String[] {"Apple", "Apricot", "Banana", "Blueberry", "Cherry"}));

        final MultiAutoCompleteTextView multi =
                (MultiAutoCompleteTextView) findViewById(R.id.multi);
        multi.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_dropdown_item_1line,
                new String[] {"Apple", "Apricot", "Banana", "Blueberry", "Cherry"}));
        multi.setTokenizer(new MultiAutoCompleteTextView.CommaTokenizer());

        setUpExpandable();

        if (!LIVE) {
            AttachCheck.install((ViewGroup) findViewById(R.id.root));
            // Runs once the window is attached, after its first traversal.
            getWindow().getDecorView().post(new Runnable() {
                @Override
                public void run() {
                    checkLayout();
                }
            });
        }
    }

    private static Map<String, String> entry(String name) {
        return Collections.singletonMap("name", name);
    }

    /** Groups Fruit (Apple, Banana, Cherry) and Veg (Kale, Leek), 40 px rows. */
    private void setUpExpandable() {
        List<Map<String, String>> groups = new ArrayList<>();
        List<List<Map<String, String>>> children = new ArrayList<>();
        String[][] data = {{"Fruit", "Apple", "Banana", "Cherry"}, {"Veg", "Kale", "Leek"}};
        for (String[] group : data) {
            groups.add(entry(group[0]));
            List<Map<String, String>> kids = new ArrayList<>();
            for (int i = 1; i < group.length; i++) {
                kids.add(entry(group[i]));
            }
            children.add(kids);
        }
        String[] from = {"name"};
        int[] to = {android.R.id.text1};
        mExpandable = (ExpandableListView) findViewById(R.id.expandable);
        mExpandable.setAdapter(new SimpleExpandableListAdapter(this, groups, R.layout.row, from,
                to, children, R.layout.row, from, to));
        if (!LIVE) {
            mExpandable.setGroupIndicator(new RecordingIndicator());
        }
        mExpandable.setOnGroupClickListener(new ExpandableListView.OnGroupClickListener() {
            @Override
            public boolean onGroupClick(ExpandableListView parent, View v, int group, long id) {
                Log.d(TAG, "group click " + group + " " + text(v));
                return false;
            }
        });
        mExpandable.setOnGroupExpandListener(new ExpandableListView.OnGroupExpandListener() {
            @Override
            public void onGroupExpand(int group) {
                Log.d(TAG, "group expand " + group);
            }
        });
        mExpandable.setOnChildClickListener(new ExpandableListView.OnChildClickListener() {
            @Override
            public boolean onChildClick(ExpandableListView parent, View v, int group,
                    int child, long id) {
                Log.d(TAG, "child click " + group + "/" + child + " " + text(v) + " id=" + id);
                return true;
            }
        });
    }

    /** Draws the expandable list offscreen (headless runs draw nothing) and returns the
     * group indicator draws. */
    private String indicatorDraws() {
        try {
            Object list = Class.forName("droiduin.graphics.DisplayList").getConstructor()
                    .newInstance();
            Canvas c = (Canvas) list.getClass().getMethod("beginRecording", int.class, int.class)
                    .invoke(list, mExpandable.getWidth(), mExpandable.getHeight());
            mExpandable.draw(c);
            list.getClass().getMethod("endRecording").invoke(list);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        String draws = mIndicatorDraws.toString();
        mIndicatorDraws.setLength(0);
        return draws;
    }

    private static String bounds(View v) {
        return "[" + v.getLeft() + "," + v.getTop() + "][" + v.getRight() + "," + v.getBottom()
                + "]";
    }

    private static String text(View v) {
        return String.valueOf(((TextView) v).getText());
    }

    /**
     * The getView calls of a measure and layout with unchanged data: one, as on Android, for
     * the scrap view the measure sizes the cells with; the children are put back as they are.
     * (An image loader's binding requests a layout; were that layout to bind the children
     * again, it would cancel and restart every load, every frame.)
     */
    private int gridRelayoutGetViews(GridView grid) {
        final int before = mGridGetViews;
        final View cell = grid.getChildAt(4);
        grid.requestLayout();
        grid.measure(View.MeasureSpec.makeMeasureSpec(grid.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(grid.getHeight(), View.MeasureSpec.EXACTLY));
        grid.layout(grid.getLeft(), grid.getTop(), grid.getRight(), grid.getBottom());
        return grid.getChildAt(4) == cell ? mGridGetViews - before : -1;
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
                + " " + text(grid.getChildAt(4)) + " cell8=" + bounds(grid.getChildAt(8))
                + " relayout getView=" + gridRelayoutGetViews(grid));

        Spinner spinner = (Spinner) findViewById(R.id.spinner);
        Log.d(TAG, "spinner position=" + spinner.getSelectedItemPosition() + " item="
                + spinner.getSelectedItem() + " view=" + text(spinner.getSelectedView())
                + " children=" + spinner.getChildCount());

        ListView cursorList = (ListView) findViewById(R.id.cursor_list);
        Log.d(TAG, "cursor children=" + cursorList.getChildCount() + " first="
                + text(cursorList.getChildAt(0)) + " third=" + text(cursorList.getChildAt(2))
                + " id2=" + cursorList.getItemIdAtPosition(2));

        checkAutoComplete(0);
    }

    /** Types "Ap": the filter (on its own thread) leaves 2 suggestions; picks the second. */
    private void checkAutoComplete(final int waited) {
        final AutoCompleteTextView auto = (AutoCompleteTextView) findViewById(R.id.auto);
        if (waited == 0) {
            auto.requestFocus();
            auto.setText("Ap");
            auto.setSelection(2);
        }
        if (!auto.isPopupShowing() && waited < 3000) {
            auto.postDelayed(new Runnable() {
                @Override
                public void run() {
                    checkAutoComplete(waited + 20);
                }
            }, 20);
            return;
        }
        if (waited >= 0) {
            // The dropdown lays out on the next frame; keys go to it after that.
            afterFrame(new Runnable() {
                @Override
                public void run() {
                    checkAutoComplete(-1);
                }
            });
            return;
        }
        Log.d(TAG, "auto popup=" + auto.isPopupShowing() + " suggestions="
                + auto.getAdapter().getCount() + " first=" + auto.getAdapter().getItem(0));
        // Arrow keys move through the dropdown (out of touch mode), Enter completes.
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN);
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN);
        sendKey(KeyEvent.KEYCODE_ENTER);
        Log.d(TAG, "auto completed text=" + auto.getText() + " popup=" + auto.isPopupShowing());
        checkMultiAutoComplete(0);
    }

    /** The second comma-separated token "Ch" completes to "Cherry, ". */
    private void checkMultiAutoComplete(final int waited) {
        final MultiAutoCompleteTextView multi =
                (MultiAutoCompleteTextView) findViewById(R.id.multi);
        if (waited == 0) {
            multi.requestFocus();
            multi.setText("Banana, C");
            multi.setSelection(multi.length());
            // Typed, so the filter sees the token at the cursor.
            sendKey(KeyEvent.KEYCODE_H);
        }
        if (!multi.isPopupShowing() && waited < 3000) {
            multi.postDelayed(new Runnable() {
                @Override
                public void run() {
                    checkMultiAutoComplete(waited + 20);
                }
            }, 20);
            return;
        }
        if (waited >= 0) {
            afterFrame(new Runnable() {
                @Override
                public void run() {
                    checkMultiAutoComplete(-1);
                }
            });
            return;
        }
        Log.d(TAG, "multi popup=" + multi.isPopupShowing() + " suggestions="
                + multi.getAdapter().getCount() + " first=" + multi.getAdapter().getItem(0));
        sendKey(KeyEvent.KEYCODE_DPAD_DOWN);
        sendKey(KeyEvent.KEYCODE_ENTER);
        Log.d(TAG, "multi completed text=[" + multi.getText() + "] popup="
                + multi.isPopupShowing());
        mList.requestFocus();
        afterLayout(new Runnable() {
            @Override
            public void run() {
                checkExpandable();
            }
        });
        mExpandable.invalidate();
        mExpandable.requestLayout();
    }

    /** Taps group Fruit open, then taps its first child (Apple). */
    private void checkExpandable() {
        final ExpandableListView elv = mExpandable;
        Log.d(TAG, "expandable children=" + elv.getChildCount() + " count=" + elv.getCount()
                + " indicator" + indicatorDraws());
        tap(elv, 20, new Runnable() {
            @Override
            public void run() {
                afterFrame(new Runnable() {
                    @Override
                    public void run() {
                        checkExpanded();
                    }
                });
            }
        });
    }

    private void checkExpanded() {
        final ExpandableListView elv = mExpandable;
        long packed = elv.getExpandableListPosition(2);
        Log.d(TAG, "expanded=" + elv.isGroupExpanded(0) + " children=" + elv.getChildCount()
                + " count=" + elv.getCount() + " row2=" + text(elv.getChildAt(2))
                + " packed2=" + ExpandableListView.getPackedPositionType(packed) + ","
                + ExpandableListView.getPackedPositionGroup(packed) + ","
                + ExpandableListView.getPackedPositionChild(packed)
                + " flat(0,2)=" + elv.getFlatListPosition(
                        ExpandableListView.getPackedPositionForChild(0, 2))
                + " flat(group 1)=" + elv.getFlatListPosition(
                        ExpandableListView.getPackedPositionForGroup(1))
                + " indicator" + indicatorDraws());
        tap(elv, 60, new Runnable() {
            @Override
            public void run() {
                scrollList();
            }
        });
    }

    /** A synthetic tap on {@code list} at height {@code y}, then {@code next}. */
    private void tap(final AbsListView list, final float y, final Runnable next) {
        final float x = list.getWidth() / 2f;
        final long down = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        list.dispatchTouchEvent(ev);
        ev.recycle();
        list.postDelayed(new Runnable() {
            @Override
            public void run() {
                MotionEvent up = MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_UP, x, y, 0);
                list.dispatchTouchEvent(up);
                up.recycle();
                // The click lands after the pressed-state duration (64 ms).
                list.postDelayed(next, 200);
            }
        }, 50);
    }

    private void scrollList() {
        ListView list = mList;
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

    /** A key press through the window root's key entry point that the display bridge uses. */
    private void sendKey(int keyCode) {
        Object root = getWindow().getDecorView().getParent();
        try {
            java.lang.reflect.Method dispatchKey =
                    root.getClass().getMethod("dispatchKey", KeyEvent.class);
            long now = SystemClock.uptimeMillis();
            dispatchKey.invoke(root, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            dispatchKey.invoke(root, new KeyEvent(now, now + 50, KeyEvent.ACTION_UP, keyCode, 0));
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    /** Runs {@code r} after the next frame's traversals (sub-windows included). */
    private void afterFrame(final Runnable r) {
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                mList.post(r);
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
                            AttachCheck.run(MainActivity.this,
                                    (ViewGroup) findViewById(R.id.root), new Runnable() {
                                        @Override
                                        public void run() {
                                            ListLookCheck.run(MainActivity.this, mList);
                                            finish();
                                        }
                                    });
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
