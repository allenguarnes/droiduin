package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.LongSparseArray;
import android.util.SparseBooleanArray;
import android.util.StateSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import droiduin.view.PrivateRes;

import java.util.ArrayList;
import java.util.List;

/**
 * Base of scrolling item lists (AOSP {@code AbsListView}), a compact implementation: children
 * come from the adapter through a recycler of scrap views per view type and are laid out by
 * the subclass ({@link #layoutChildren}); dragging, flinging ({@link OverScroller}) and the
 * mouse wheel scroll them by moving children and filling the gaps. A tap presses the item,
 * then clicks it ({@link #performItemClick}), which also updates single and multiple choice
 * state; checked state reaches {@link Checkable} items (else activation). The selector
 * drawable marks the pressed item, and in non-touch mode the selected one; arrow keys move
 * the selection and Enter clicks it; holding a press long-clicks the item. Text filtering
 * filters a {@link Filterable} adapter (without AOSP's popup). Saved state keeps the scroll
 * position, selection, choices and filter text.
 *
 * <p>Not implemented: fast scroll, edge effects, transcript mode, stack-from-bottom, the
 * scrolling cache, accessibility and multi-choice action modes.
 */
public abstract class AbsListView extends android.widget.AdapterView<android.widget.ListAdapter> implements android.widget.Filter.FilterListener, android.text.TextWatcher, android.view.ViewTreeObserver.OnGlobalLayoutListener, android.view.ViewTreeObserver.OnTouchModeChangeListener {
    public static final int CHOICE_MODE_MULTIPLE = 2;
    public static final int CHOICE_MODE_MULTIPLE_MODAL = 3;
    public static final int CHOICE_MODE_NONE = 0;
    public static final int CHOICE_MODE_SINGLE = 1;
    public static final int TRANSCRIPT_MODE_ALWAYS_SCROLL = 2;
    public static final int TRANSCRIPT_MODE_DISABLED = 0;
    public static final int TRANSCRIPT_MODE_NORMAL = 1;

    static final int TOUCH_MODE_REST = -1;
    static final int TOUCH_MODE_DOWN = 0;
    static final int TOUCH_MODE_TAP = 1;
    static final int TOUCH_MODE_DONE_WAITING = 2;
    static final int TOUCH_MODE_SCROLL = 3;
    static final int TOUCH_MODE_FLING = 4;

    ListAdapter mAdapter;
    final RecycleBin mRecycler = new RecycleBin();
    /** Padding of the list's content area. */
    final Rect mListPadding = new Rect();
    Drawable mSelector;
    final Rect mSelectorRect = new Rect();
    int mSelectorPosition = INVALID_POSITION;
    boolean mDrawSelectorOnTop;
    boolean mIsChildViewEnabled;
    int mChoiceMode = CHOICE_MODE_NONE;
    SparseBooleanArray mCheckStates;
    LongSparseArray<Integer> mCheckedIdStates;
    int mCheckedItemCount;
    int mMotionPosition = INVALID_POSITION;
    int mTouchMode = TOUCH_MODE_REST;
    int mCacheColorHint;
    private int mMotionX;
    private int mMotionY;
    private int mLastY;
    private int mActivePointerId = -1;
    private final int mTouchSlop;
    private final int mMinimumVelocity;
    private final int mMaximumVelocity;
    private VelocityTracker mVelocityTracker;
    private OverScroller mScroller;
    private int mLastFlingY;
    private int mTranscriptMode;
    private boolean mStackFromBottom;
    private boolean mSmoothScrollbar = true;
    private boolean mScrollingCacheEnabled;
    private boolean mTextFilterEnabled;
    private boolean mFastScrollEnabled;
    private boolean mFastScrollAlwaysVisible;
    private OnScrollListener mOnScrollListener;
    private int mLastScrollState = OnScrollListener.SCROLL_STATE_IDLE;
    private float mVelocityScale = 1.0f;
    private String mFilterText;
    private int mTopEdgeEffectColor;
    private int mBottomEdgeEffectColor;

    private final Runnable mCheckForTap = new Runnable() {
        @Override
        public void run() {
            if (mTouchMode != TOUCH_MODE_DOWN) {
                return;
            }
            mTouchMode = TOUCH_MODE_TAP;
            final View child = getChildAt(mMotionPosition - mFirstPosition);
            if (child != null) {
                if (!mDataChanged) {
                    child.setPressed(true);
                    setPressed(true);
                    layoutChildren();
                    positionSelector(mMotionPosition, child);
                    refreshDrawableState();
                }
                mTouchMode = TOUCH_MODE_DONE_WAITING;
                if (isLongClickable() && !mDataChanged) {
                    postDelayed(mCheckForLongPress, ViewConfiguration.getLongPressTimeout()
                            - ViewConfiguration.getTapTimeout());
                }
            }
        }
    };

    /** AOSP {@code CheckForLongPress}: a press held on an item long-clicks it. */
    private final Runnable mCheckForLongPress = new Runnable() {
        @Override
        public void run() {
            if (mTouchMode != TOUCH_MODE_DONE_WAITING) {
                return;
            }
            final int position = mMotionPosition;
            final View child = getChildAt(position - mFirstPosition);
            if (child == null || mDataChanged || mAdapter == null || position >= mItemCount) {
                return;
            }
            if (performLongPress(child, position, mAdapter.getItemId(position), mMotionX,
                    mMotionY)) {
                mTouchMode = TOUCH_MODE_REST;
                setPressed(false);
                child.setPressed(false);
                updateSelectorState();
            }
        }
    };

    /**
     * AOSP: the item long-click listener, else the context menu with an
     * {@link AdapterView.AdapterContextMenuInfo} for the item, at ({@code x}, {@code y}) in
     * list coordinates unless they are NaN.
     */
    boolean performLongPress(View child, int position, long id, float x, float y) {
        boolean handled = false;
        if (mOnItemLongClickListener != null) {
            handled = mOnItemLongClickListener.onItemLongClick(this, child, position, id);
        }
        if (!handled) {
            mContextMenuInfo = new AdapterContextMenuInfo(child, position, id);
            handled = Float.isNaN(x) || Float.isNaN(y) ? super.showContextMenuForChild(this)
                    : super.showContextMenuForChild(this, x, y);
        }
        if (handled) {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        }
        return handled;
    }

    // ---- context menus (AOSP) ----

    /** The info of the item whose context menu is being built. */
    private android.view.ContextMenu.ContextMenuInfo mContextMenuInfo;

    @Override
    protected android.view.ContextMenu.ContextMenuInfo getContextMenuInfo() {
        return mContextMenuInfo;
    }

    @Override
    public boolean showContextMenu() {
        return showContextMenuInternal(0, 0, false);
    }

    @Override
    public boolean showContextMenu(float x, float y) {
        return showContextMenuInternal(x, y, true);
    }

    private boolean showContextMenuInternal(float x, float y, boolean useOffsets) {
        final int position = pointToPosition((int) x, (int) y);
        if (position != INVALID_POSITION && mAdapter != null) {
            final long id = mAdapter.getItemId(position);
            final View child = getChildAt(position - mFirstPosition);
            if (child != null) {
                mContextMenuInfo = new AdapterContextMenuInfo(child, position, id);
                return useOffsets ? super.showContextMenuForChild(this, x, y)
                        : super.showContextMenuForChild(this);
            }
        }
        return useOffsets ? super.showContextMenu(x, y) : super.showContextMenu();
    }

    @Override
    public boolean showContextMenuForChild(View originalView) {
        return showContextMenuForChildInternal(originalView, 0, 0, false);
    }

    @Override
    public boolean showContextMenuForChild(View originalView, float x, float y) {
        return showContextMenuForChildInternal(originalView, x, y, true);
    }

    private boolean showContextMenuForChildInternal(View originalView, float x, float y,
            boolean useOffsets) {
        final int longPressPosition = getPositionForView(originalView);
        if (longPressPosition < 0 || mAdapter == null) {
            return false;
        }
        final long longPressId = mAdapter.getItemId(longPressPosition);
        boolean handled = false;
        if (mOnItemLongClickListener != null) {
            handled = mOnItemLongClickListener.onItemLongClick(this, originalView,
                    longPressPosition, longPressId);
        }
        if (!handled) {
            final View child = getChildAt(longPressPosition - mFirstPosition);
            mContextMenuInfo = new AdapterContextMenuInfo(child, longPressPosition, longPressId);
            handled = useOffsets ? super.showContextMenuForChild(originalView, x, y)
                    : super.showContextMenuForChild(originalView);
        }
        return handled;
    }

    private final Runnable mFlingRunnable = new Runnable() {
        @Override
        public void run() {
            if (mTouchMode != TOUCH_MODE_FLING || mScroller == null) {
                return;
            }
            if (mDataChanged) {
                layoutChildren();
            }
            final boolean more = mScroller.computeScrollOffset();
            final int y = mScroller.getCurrY();
            final int delta = y - mLastFlingY;
            mLastFlingY = y;
            final boolean atEnd = delta != 0 && trackMotionScroll(-delta);
            if (more && !atEnd) {
                postOnAnimation(this);
            } else {
                endFling();
            }
        }
    };

    public AbsListView(android.content.Context p0) {
        this(p0, null);
    }
    public AbsListView(android.content.Context p0, android.util.AttributeSet p1) {
        this(p0, p1, android.R.attr.absListViewStyle);
    }
    public AbsListView(android.content.Context p0, android.util.AttributeSet p1, int p2) {
        this(p0, p1, p2, 0);
    }
    public AbsListView(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setClickable(true);
        setFocusableInTouchMode(true);
        setWillNotDraw(false);
        final ViewConfiguration vc = ViewConfiguration.get(context);
        mTouchSlop = vc.getScaledTouchSlop();
        mMinimumVelocity = vc.getScaledMinimumFlingVelocity();
        mMaximumVelocity = vc.getScaledMaximumFlingVelocity();
        final PrivateRes.Styleable s = styleable(context);
        final TypedArray a = context.obtainStyledAttributes(attrs, s.ids, defStyleAttr,
                defStyleRes);
        final Drawable selector = a.getDrawable(s.index("listSelector"));
        if (selector != null) {
            setSelector(selector);
        }
        mDrawSelectorOnTop = a.getBoolean(s.index("drawSelectorOnTop"), false);
        mStackFromBottom = a.getBoolean(s.index("stackFromBottom"), false);
        mScrollingCacheEnabled = a.getBoolean(s.index("scrollingCache"), true);
        mTextFilterEnabled = a.getBoolean(s.index("textFilterEnabled"), false);
        mTranscriptMode = a.getInt(s.index("transcriptMode"), TRANSCRIPT_MODE_DISABLED);
        mCacheColorHint = a.getColor(s.index("cacheColorHint"), 0);
        mSmoothScrollbar = a.getBoolean(s.index("smoothScrollbar"), true);
        setChoiceMode(a.getInt(s.index("choiceMode"), CHOICE_MODE_NONE));
        mFastScrollEnabled = a.getBoolean(s.index("fastScrollEnabled"), false);
        a.recycle();
    }

    private static PrivateRes.Styleable sStyleable;

    private static PrivateRes.Styleable styleable(Context context) {
        if (sStyleable == null) {
            sStyleable = PrivateRes.styleable(context.getResources(), "listSelector",
                    "drawSelectorOnTop", "stackFromBottom", "scrollingCache",
                    "textFilterEnabled", "transcriptMode", "cacheColorHint", "smoothScrollbar",
                    "choiceMode", "fastScrollEnabled");
        }
        return sStyleable;
    }

    // ---------------------------------------------------------------------------------------
    // Adapter and recycling

    @Override
    public void setAdapter(android.widget.ListAdapter adapter) {
        if (adapter != null && mChoiceMode != CHOICE_MODE_NONE && adapter.hasStableIds()
                && mCheckedIdStates == null) {
            mCheckedIdStates = new LongSparseArray<>();
        }
        clearChoices();
    }

    /**
     * The view for {@code position}: a recycled scrap view handed to the adapter, or a new
     * one. {@code isScrap[0]} tells whether the adapter returned the scrap view.
     */
    View obtainView(int position, boolean[] isScrap) {
        isScrap[0] = false;
        final View scrap = mRecycler.getScrapView(position);
        final View child = mAdapter.getView(position, scrap, this);
        if (scrap != null) {
            if (child != scrap) {
                mRecycler.addScrapView(scrap, position);
            } else {
                isScrap[0] = true;
            }
        }
        ViewGroup.LayoutParams vlp = child.getLayoutParams();
        LayoutParams lp;
        if (vlp == null) {
            lp = (LayoutParams) generateDefaultLayoutParams();
        } else if (!checkLayoutParams(vlp)) {
            lp = (LayoutParams) generateLayoutParams(vlp);
        } else {
            lp = (LayoutParams) vlp;
        }
        lp.viewType = mAdapter.getItemViewType(position);
        lp.itemId = mAdapter.hasStableIds() ? mAdapter.getItemId(position) : -1;
        child.setLayoutParams(lp);
        // AOSP: items without a delegate of their own act through the list.
        if (child.getAccessibilityDelegate() == null) {
            if (mItemAccessibilityDelegate == null) {
                mItemAccessibilityDelegate = new ListItemAccessibilityDelegate();
            }
            child.setAccessibilityDelegate(mItemAccessibilityDelegate);
        }
        return child;
    }

    /** Applies choice state to an item view. */
    void setItemViewChoiceState(View child, int position) {
        if (mChoiceMode == CHOICE_MODE_NONE || mCheckStates == null) {
            return;
        }
        final boolean checked = mCheckStates.get(position, false);
        if (child instanceof Checkable) {
            ((Checkable) child).setChecked(checked);
        } else {
            child.setActivated(checked);
        }
    }

    @Override
    protected void handleDataChanged() {
        mRecycler.clear();
        if (mItemCount == 0) {
            mFirstPosition = 0;
            mSelectedPosition = INVALID_POSITION;
            mNextSelectedPosition = INVALID_POSITION;
            mSelectorRect.setEmpty();
        } else {
            if (mFirstPosition >= mItemCount) {
                mFirstPosition = Math.max(0, mItemCount - 1);
            }
            if (mSelectedPosition >= mItemCount) {
                mSelectedPosition = mItemCount - 1;
                mNextSelectedPosition = mSelectedPosition;
            }
        }
        if (mChoiceMode != CHOICE_MODE_NONE && mAdapter != null && mAdapter.hasStableIds()) {
            confirmCheckedPositionsById();
        }
    }

    private void confirmCheckedPositionsById() {
        if (mCheckedIdStates == null) {
            return;
        }
        mCheckStates.clear();
        for (int i = 0; i < mCheckedIdStates.size(); i++) {
            final long id = mCheckedIdStates.keyAt(i);
            final int pos = mCheckedIdStates.valueAt(i);
            if (pos < mItemCount && id == mAdapter.getItemId(pos)) {
                mCheckStates.put(pos, true);
            } else {
                for (int p = 0; p < mItemCount; p++) {
                    if (id == mAdapter.getItemId(p)) {
                        mCheckStates.put(p, true);
                        mCheckedIdStates.setValueAt(i, p);
                        break;
                    }
                }
            }
        }
    }

    /**
     * Scrap views by view type, reused for positions scrolled into view, and during a layout
     * whose data has not changed the active views: the children of the last layout, put back
     * as they are without {@code getView}, so a binding that requests a layout cannot loop.
     */
    final class RecycleBin {
        private ArrayList<View>[] mScrap = newScrap(1);
        private RecyclerListener mListener;
        private View[] mActiveViews = new View[0];
        private int mFirstActivePosition;

        @SuppressWarnings("unchecked")
        private ArrayList<View>[] newScrap(int types) {
            ArrayList<View>[] scrap = new ArrayList[types];
            for (int i = 0; i < types; i++) {
                scrap[i] = new ArrayList<>();
            }
            return scrap;
        }

        void setViewTypeCount(int count) {
            mScrap = newScrap(Math.max(1, count));
        }

        View getScrapView(int position) {
            final int type = mAdapter.getItemViewType(position);
            if (type < 0 || type >= mScrap.length) {
                return null;
            }
            final ArrayList<View> list = mScrap[type];
            return list.isEmpty() ? null : list.remove(list.size() - 1);
        }

        void addScrapView(View scrap, int position) {
            final ViewGroup.LayoutParams vlp = scrap.getLayoutParams();
            if (!(vlp instanceof LayoutParams)) {
                return;
            }
            final int type = ((LayoutParams) vlp).viewType;
            if (type < 0 || type >= mScrap.length) {
                return;
            }
            scrap.setPressed(false);
            scrap.setActivated(false);
            mScrap[type].add(scrap);
            if (mListener != null) {
                mListener.onMovedToScrapHeap(scrap);
            }
        }

        /** Keeps the first {@code count} children as the active views and marks them detached. */
        void fillActiveViews(int count, int firstPosition) {
            if (mActiveViews.length < count) {
                mActiveViews = new View[count];
            }
            mFirstActivePosition = firstPosition;
            for (int i = 0; i < count; i++) {
                final View child = getChildAt(i);
                markDetached(child);
                mActiveViews[i] = child;
            }
        }

        /** The active view of {@code position}, taken out of the active views; null if none. */
        View getActiveView(int position) {
            final int index = position - mFirstActivePosition;
            if (index < 0 || index >= mActiveViews.length) {
                return null;
            }
            final View view = mActiveViews[index];
            mActiveViews[index] = null;
            return view;
        }

        /** Moves the active views the layout did not take back to the scrap views. */
        void scrapActiveViews() {
            for (int i = 0; i < mActiveViews.length; i++) {
                final View view = mActiveViews[i];
                if (view == null) {
                    continue;
                }
                mActiveViews[i] = null;
                final ViewGroup.LayoutParams lp = view.getLayoutParams();
                if (mAdapter != null && !(lp instanceof LayoutParams
                        && ((LayoutParams) lp).viewType < 0)) {
                    addScrapView(view, mFirstActivePosition + i);
                }
            }
        }

        void clear() {
            for (ArrayList<View> list : mScrap) {
                for (int i = 0, n = list.size(); i < n; i++) {
                    final View scrap = list.get(i);
                    if (((LayoutParams) scrap.getLayoutParams()).detached) {
                        ((LayoutParams) scrap.getLayoutParams()).detached = false;
                        removeDetachedView(scrap, false);
                    }
                }
                list.clear();
            }
        }

        void reclaim(List<View> views) {
            for (ArrayList<View> list : mScrap) {
                views.addAll(list);
                list.clear();
            }
        }
    }

    /** Moves every child to the recycler and detaches it. */
    void recycleAllChildren() {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            final View child = getChildAt(i);
            markDetached(child);
            if (mAdapter != null && !(child.getLayoutParams() instanceof LayoutParams
                    && ((LayoutParams) child.getLayoutParams()).viewType < 0)) {
                mRecycler.addScrapView(child, mFirstPosition + i);
            }
        }
        detachAllViewsFromParent();
    }

    // ---------------------------------------------------------------------------------------
    // Layout and scrolling

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (mSelector == null) {
            useDefaultSelector();
        }
        mListPadding.set(getPaddingLeft(), getPaddingTop(), getPaddingRight(),
                getPaddingBottom());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        mInLayout = true;
        try {
            if (changed) {
                for (int i = 0, n = getChildCount(); i < n; i++) {
                    getChildAt(i).forceLayout();
                }
            }
            layoutChildren();
        } finally {
            mInLayout = false;
        }
    }

    protected void layoutChildren() {
    }

    @Override
    public void requestLayout() {
        if (!mBlockLayoutRequests && !mInLayout) {
            super.requestLayout();
        }
    }

    /**
     * Scrolls the children by {@code deltaY} px (positive: content moves down). Returns true
     * when the list was already at that end and could not move.
     */
    boolean trackMotionScroll(int deltaY) {
        final int count = getChildCount();
        if (count == 0 || deltaY == 0) {
            return true;
        }
        final int top = mListPadding.top;
        final int bottom = getHeight() - mListPadding.bottom;
        final int firstTop = getChildAt(0).getTop();
        final int lastBottom = getChildAt(count - 1).getBottom();
        if (deltaY > 0) {
            // Content moves down: limited by the first item reaching the top.
            if (mFirstPosition == 0) {
                deltaY = Math.min(deltaY, top - firstTop);
            }
        } else {
            if (mFirstPosition + count >= mItemCount) {
                deltaY = Math.max(deltaY, Math.min(0, bottom - lastBottom));
            }
        }
        if (deltaY == 0) {
            return true;
        }
        for (int i = 0; i < count; i++) {
            getChildAt(i).offsetTopAndBottom(deltaY);
        }
        // Recycle children scrolled out of view.
        if (deltaY < 0) {
            int n = 0;
            while (n < getChildCount() - 1 && getChildAt(n).getBottom() < top) {
                n++;
            }
            for (int i = 0; i < n; i++) {
                final View child = getChildAt(0);
                markDetached(child);
                mRecycler.addScrapView(child, mFirstPosition);
                detachViewFromParent(0);
                mFirstPosition++;
            }
        } else {
            int last = getChildCount() - 1;
            while (last > 0 && getChildAt(last).getTop() > bottom) {
                final View child = getChildAt(last);
                markDetached(child);
                mRecycler.addScrapView(child, mFirstPosition + last);
                detachViewFromParent(last);
                last--;
            }
        }
        fillGap(deltaY < 0);
        mSelectorRect.setEmpty();
        invalidate();
        awakenScrollBars();
        invokeOnItemScrollListener();
        return false;
    }

    private static void markDetached(View child) {
        if (child.getLayoutParams() instanceof LayoutParams) {
            ((LayoutParams) child.getLayoutParams()).detached = true;
        }
    }

    /** Adds views to fill the space the last scroll opened, below if {@code down}. */
    void fillGap(boolean down) {
    }

    void invokeOnItemScrollListener() {
        if (mOnScrollListener != null) {
            mOnScrollListener.onScroll(this, mFirstPosition, getChildCount(), mItemCount);
        }
        onScrollChanged(0, 0, 0, 0);
    }

    void reportScrollStateChange(int newState) {
        if (newState != mLastScrollState && mOnScrollListener != null) {
            mLastScrollState = newState;
            mOnScrollListener.onScrollStateChanged(this, newState);
        }
    }

    private void endFling() {
        mTouchMode = TOUCH_MODE_REST;
        removeCallbacks(mFlingRunnable);
        reportScrollStateChange(OnScrollListener.SCROLL_STATE_IDLE);
    }

    @Override
    protected int computeVerticalScrollExtent() {
        final int count = getChildCount();
        if (count == 0) {
            return 0;
        }
        int extent = count * 100;
        View view = getChildAt(0);
        if (view.getHeight() > 0) {
            extent += view.getTop() * 100 / view.getHeight();
        }
        view = getChildAt(count - 1);
        if (view.getHeight() > 0) {
            extent -= (view.getBottom() - getHeight()) * 100 / view.getHeight();
        }
        return extent;
    }

    @Override
    protected int computeVerticalScrollOffset() {
        final int count = getChildCount();
        if (count == 0 || mItemCount == 0) {
            return 0;
        }
        final View first = getChildAt(0);
        final int height = Math.max(1, first.getHeight());
        return Math.max(mFirstPosition * 100 - first.getTop() * 100 / height, 0);
    }

    @Override
    protected int computeVerticalScrollRange() {
        return Math.max(mItemCount * 100, 0);
    }

    // ---------------------------------------------------------------------------------------
    // Selector

    private void useDefaultSelector() {
        final android.util.TypedValue tv = new android.util.TypedValue();
        if (getContext().getTheme().resolveAttribute(android.R.attr.listChoiceBackgroundIndicator,
                tv, true) && tv.resourceId != 0) {
            setSelector(getContext().getDrawable(tv.resourceId));
        }
    }

    void hideSelector() {
        if (mSelectedPosition != INVALID_POSITION) {
            setSelectedPositionInt(INVALID_POSITION);
            setNextSelectedPositionInt(INVALID_POSITION);
            mSelectorRect.setEmpty();
            mSelectorPosition = INVALID_POSITION;
            invalidate();
        }
    }

    boolean shouldShowSelector() {
        return (isFocused() && !isInTouchMode()) || (touchModeDrawsInPressedState() && isPressed());
    }

    boolean touchModeDrawsInPressedState() {
        return mTouchMode == TOUCH_MODE_TAP || mTouchMode == TOUCH_MODE_DONE_WAITING;
    }

    void positionSelector(int position, View sel) {
        if (position != INVALID_POSITION) {
            mSelectorPosition = position;
        }
        mSelectorRect.set(sel.getLeft(), sel.getTop(), sel.getRight(), sel.getBottom());
        if (sel instanceof SelectionBoundsAdjuster) {
            ((SelectionBoundsAdjuster) sel).adjustListItemSelectionBounds(mSelectorRect);
        }
        if (sel.isEnabled() != mIsChildViewEnabled) {
            mIsChildViewEnabled = !mIsChildViewEnabled;
            if (getSelectedItemPosition() != INVALID_POSITION) {
                refreshDrawableState();
            }
        }
        invalidate();
    }

    /** AOSP's hidden overload, which AndroidX's DropDownListView calls by reflection. */
    void positionSelector(int position, View sel, boolean manageHotspot, float x, float y) {
        positionSelector(position, sel);
        if (manageHotspot && mSelector != null && position != INVALID_POSITION) {
            mSelector.setHotspot(x, y);
        }
    }

    void positionSelectorLikeTouch(int position, View sel, float x, float y) {
        positionSelector(position, sel);
        if (mSelector != null && position != INVALID_POSITION) {
            mSelector.setHotspot(x, y);
        }
    }

    void updateSelectorState() {
        if (mSelector != null) {
            if (shouldShowSelector()) {
                mSelector.setState(getDrawableStateForSelector());
            } else {
                mSelector.setState(StateSet.NOTHING);
            }
        }
    }

    private int[] getDrawableStateForSelector() {
        if (mIsChildViewEnabled) {
            return super.getDrawableState();
        }
        final int[] state = onCreateDrawableState(0);
        int enabled = -1;
        for (int i = state.length - 1; i >= 0; i--) {
            if (state[i] == android.R.attr.state_enabled) {
                enabled = i;
                break;
            }
        }
        if (enabled >= 0) {
            System.arraycopy(state, enabled + 1, state, enabled, state.length - enabled - 1);
        }
        return state;
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        updateSelectorState();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        final boolean drawSelector = mSelector != null && !mSelectorRect.isEmpty()
                && shouldShowSelector();
        if (drawSelector && !mDrawSelectorOnTop) {
            drawSelector(canvas);
        }
        super.dispatchDraw(canvas);
        if (drawSelector && mDrawSelectorOnTop) {
            drawSelector(canvas);
        }
    }

    private void drawSelector(Canvas canvas) {
        mSelector.setBounds(mSelectorRect);
        mSelector.draw(canvas);
    }

    @Override
    public boolean verifyDrawable(android.graphics.drawable.Drawable p0) {
        return mSelector == p0 || super.verifyDrawable(p0);
    }

    @Override
    public void jumpDrawablesToCurrentState() {
        super.jumpDrawablesToCurrentState();
        if (mSelector != null) {
            mSelector.jumpToCurrentState();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Input

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (mTouchMode == TOUCH_MODE_FLING) {
                    return true;
                }
                startMotion(ev);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (mTouchMode == TOUCH_MODE_DOWN) {
                    final int i = ev.findPointerIndex(mActivePointerId);
                    if (i >= 0 && startScrollIfNeeded((int) ev.getY(i))) {
                        return true;
                    }
                }
                return false;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                mTouchMode = TOUCH_MODE_REST;
                mActivePointerId = -1;
                recycleVelocityTracker();
                return false;
            default:
                return false;
        }
    }

    private void startMotion(MotionEvent ev) {
        mActivePointerId = ev.getPointerId(0);
        mMotionX = (int) ev.getX();
        mMotionY = (int) ev.getY();
        mLastY = mMotionY;
        mMotionPosition = pointToPosition(mMotionX, mMotionY);
        mTouchMode = TOUCH_MODE_DOWN;
        if (mVelocityTracker == null) {
            mVelocityTracker = VelocityTracker.obtain();
        } else {
            mVelocityTracker.clear();
        }
        mVelocityTracker.addMovement(ev);
    }

    private boolean startScrollIfNeeded(int y) {
        if (Math.abs(y - mMotionY) <= mTouchSlop) {
            return false;
        }
        mTouchMode = TOUCH_MODE_SCROLL;
        mLastY = y;
        removeCallbacks(mCheckForTap);
        removeCallbacks(mCheckForLongPress);
        setPressed(false);
        final View motionView = getChildAt(mMotionPosition - mFirstPosition);
        if (motionView != null) {
            motionView.setPressed(false);
        }
        reportScrollStateChange(OnScrollListener.SCROLL_STATE_TOUCH_SCROLL);
        final android.view.ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled()) {
            return isClickable() || isLongClickable();
        }
        if (mVelocityTracker == null) {
            mVelocityTracker = VelocityTracker.obtain();
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (mTouchMode == TOUCH_MODE_FLING) {
                    mScroller.abortAnimation();
                    endFling();
                    startMotion(ev);
                    mTouchMode = TOUCH_MODE_SCROLL;
                    return true;
                }
                startMotion(ev);
                if (mMotionPosition != INVALID_POSITION && !mDataChanged) {
                    postDelayed(mCheckForTap, ViewConfiguration.getTapTimeout());
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                mVelocityTracker.addMovement(ev);
                final int i = ev.findPointerIndex(mActivePointerId);
                if (i < 0) {
                    return true;
                }
                final int y = (int) ev.getY(i);
                if (mTouchMode == TOUCH_MODE_DOWN || mTouchMode == TOUCH_MODE_TAP
                        || mTouchMode == TOUCH_MODE_DONE_WAITING) {
                    if (!startScrollIfNeeded(y)) {
                        final int x = (int) ev.getX(i);
                        final View child = getChildAt(mMotionPosition - mFirstPosition);
                        if (child != null && !pointInChild(child, x, y)) {
                            // Moved off the item: no click.
                            child.setPressed(false);
                            setPressed(false);
                            removeCallbacks(mCheckForTap);
                            removeCallbacks(mCheckForLongPress);
                            mTouchMode = TOUCH_MODE_REST;
                            updateSelectorState();
                        }
                    }
                }
                if (mTouchMode == TOUCH_MODE_SCROLL) {
                    final int delta = y - mLastY;
                    mLastY = y;
                    trackMotionScroll(delta);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                onTouchUp(ev);
                recycleVelocityTracker();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(mCheckForTap);
                removeCallbacks(mCheckForLongPress);
                setPressed(false);
                final View child = getChildAt(mMotionPosition - mFirstPosition);
                if (child != null) {
                    child.setPressed(false);
                }
                if (mTouchMode == TOUCH_MODE_SCROLL) {
                    reportScrollStateChange(OnScrollListener.SCROLL_STATE_IDLE);
                }
                mTouchMode = TOUCH_MODE_REST;
                updateSelectorState();
                recycleVelocityTracker();
                return true;
            default:
                return true;
        }
    }

    private static boolean pointInChild(View child, int x, int y) {
        return x >= child.getLeft() && x < child.getRight() && y >= child.getTop()
                && y < child.getBottom();
    }

    private void onTouchUp(MotionEvent ev) {
        switch (mTouchMode) {
            case TOUCH_MODE_DOWN:
            case TOUCH_MODE_TAP:
            case TOUCH_MODE_DONE_WAITING: {
                removeCallbacks(mCheckForTap);
                removeCallbacks(mCheckForLongPress);
                final int position = mMotionPosition;
                final View child = getChildAt(position - mFirstPosition);
                if (child != null && !mDataChanged
                        && mAdapter != null && position < mItemCount
                        && mAdapter.isEnabled(position)) {
                    child.setPressed(true);
                    setPressed(true);
                    positionSelector(position, child);
                    mTouchMode = TOUCH_MODE_TAP;
                    refreshDrawableState();
                    final long id = mAdapter.getItemId(position);
                    final View clicked = child;
                    // Show the pressed state for a moment, then click (AOSP PerformClick).
                    postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            mTouchMode = TOUCH_MODE_REST;
                            clicked.setPressed(false);
                            setPressed(false);
                            updateSelectorState();
                            invalidate();
                            if (mAdapter != null && position < mItemCount
                                    && isAttachedToWindow()) {
                                performItemClick(clicked, position, id);
                            }
                        }
                    }, ViewConfiguration.getPressedStateDuration());
                    return;
                }
                if (child != null) {
                    child.setPressed(false);
                }
                setPressed(false);
                mTouchMode = TOUCH_MODE_REST;
                updateSelectorState();
                return;
            }
            case TOUCH_MODE_SCROLL: {
                mVelocityTracker.addMovement(ev);
                mVelocityTracker.computeCurrentVelocity(1000, mMaximumVelocity);
                final int velocity = (int) (mVelocityTracker.getYVelocity(mActivePointerId)
                        * mVelocityScale);
                if (Math.abs(velocity) > mMinimumVelocity) {
                    fling(-velocity);
                } else {
                    mTouchMode = TOUCH_MODE_REST;
                    reportScrollStateChange(OnScrollListener.SCROLL_STATE_IDLE);
                }
                return;
            }
            default:
                mTouchMode = TOUCH_MODE_REST;
        }
    }

    private void recycleVelocityTracker() {
        if (mVelocityTracker != null) {
            mVelocityTracker.recycle();
            mVelocityTracker = null;
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_SCROLL
                && mTouchMode == TOUCH_MODE_REST) {
            final float v = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            final int delta = Math.round(v
                    * ViewConfiguration.get(getContext()).getScaledVerticalScrollFactor());
            if (delta != 0 && !trackMotionScroll(delta)) {
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (event.hasNoModifiers() && mItemCount > 0) {
                    return moveSelection(keyCode == KeyEvent.KEYCODE_DPAD_DOWN);
                }
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (mSelectedPosition != INVALID_POSITION && mSelectedPosition < mItemCount) {
                    event.startTracking();
                    return true;
                }
                break;
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                final int position = mSelectedPosition;
                if (position != INVALID_POSITION && position < mItemCount && isEnabled()) {
                    final View child = getChildAt(position - mFirstPosition);
                    if (child != null) {
                        performItemClick(child, position, mAdapter.getItemId(position));
                        child.setPressed(false);
                    }
                    setPressed(false);
                    return true;
                }
                break;
            default:
                break;
        }
        return super.onKeyUp(keyCode, event);
    }

    /** Moves the selection to the next enabled item up or down; scrolls it into view. */
    boolean moveSelection(boolean down) {
        int position = mSelectedPosition == INVALID_POSITION
                ? (down ? -1 : mItemCount) : mSelectedPosition;
        do {
            position += down ? 1 : -1;
        } while (position >= 0 && position < mItemCount && !mAdapter.isEnabled(position));
        if (position < 0 || position >= mItemCount) {
            return false;
        }
        setSelectedPositionInt(position);
        setNextSelectedPositionInt(position);
        ensureVisible(position);
        final View sel = getChildAt(position - mFirstPosition);
        if (sel != null) {
            positionSelector(position, sel);
        }
        updateSelectorState();
        selectionChanged();
        return true;
    }

    /** Scrolls so the item at {@code position} is fully visible. */
    void ensureVisible(int position) {
        if (position < mFirstPosition) {
            setSelectionFromTop(position, 0);
            layoutChildren();
            return;
        }
        final int last = mFirstPosition + getChildCount() - 1;
        if (position > last && getChildCount() > 0) {
            while (mFirstPosition + getChildCount() - 1 < position
                    && !trackMotionScroll(-Math.max(1, getChildAt(getChildCount() - 1).getHeight()))) {
                // keep scrolling down
            }
        }
        final View child = getChildAt(position - mFirstPosition);
        if (child == null) {
            return;
        }
        final int bottom = getHeight() - mListPadding.bottom;
        if (child.getBottom() > bottom) {
            trackMotionScroll(bottom - child.getBottom());
        } else if (child.getTop() < mListPadding.top) {
            trackMotionScroll(mListPadding.top - child.getTop());
        }
    }

    @Override
    public void onTouchModeChanged(boolean p0) {
        if (p0) {
            mSelectorRect.setEmpty();
        }
        updateSelectorState();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnTouchModeChangeListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        getViewTreeObserver().removeOnTouchModeChangeListener(this);
        removeCallbacks(mCheckForTap);
        removeCallbacks(mCheckForLongPress);
        endFling();
        mRecycler.clear();
    }

    @Override
    public void onGlobalLayout() {
    }

    // ---------------------------------------------------------------------------------------
    // Clicks and choices

    @Override
    public boolean performItemClick(View view, int position, long id) {
        boolean handled = false;
        boolean dispatchItemClick = true;
        if (mChoiceMode != CHOICE_MODE_NONE && mCheckStates != null) {
            handled = true;
            boolean checkedStateChanged = false;
            if (mChoiceMode == CHOICE_MODE_MULTIPLE || mChoiceMode == CHOICE_MODE_MULTIPLE_MODAL) {
                final boolean checked = !mCheckStates.get(position, false);
                mCheckStates.put(position, checked);
                if (mCheckedIdStates != null && mAdapter.hasStableIds()) {
                    if (checked) {
                        mCheckedIdStates.put(mAdapter.getItemId(position), position);
                    } else {
                        mCheckedIdStates.delete(mAdapter.getItemId(position));
                    }
                }
                mCheckedItemCount += checked ? 1 : -1;
                checkedStateChanged = true;
            } else if (mChoiceMode == CHOICE_MODE_SINGLE) {
                final boolean checked = !mCheckStates.get(position, false);
                if (checked) {
                    mCheckStates.clear();
                    mCheckStates.put(position, true);
                    if (mCheckedIdStates != null && mAdapter.hasStableIds()) {
                        mCheckedIdStates.clear();
                        mCheckedIdStates.put(mAdapter.getItemId(position), position);
                    }
                    mCheckedItemCount = 1;
                } else if (mCheckStates.size() == 0 || !mCheckStates.valueAt(0)) {
                    mCheckedItemCount = 0;
                }
                checkedStateChanged = true;
            }
            if (checkedStateChanged) {
                updateOnScreenCheckedViews();
            }
        }
        if (dispatchItemClick) {
            handled |= super.performItemClick(view, position, id);
        }
        return handled;
    }

    private void updateOnScreenCheckedViews() {
        for (int i = 0, n = getChildCount(); i < n; i++) {
            setItemViewChoiceState(getChildAt(i), mFirstPosition + i);
        }
    }

    public void clearChoices() {
        if (mCheckStates != null) {
            mCheckStates.clear();
        }
        if (mCheckedIdStates != null) {
            mCheckedIdStates.clear();
        }
        mCheckedItemCount = 0;
        updateOnScreenCheckedViews();
    }

    public int getCheckedItemCount() {
        return mCheckedItemCount;
    }

    public long[] getCheckedItemIds() {
        if (mChoiceMode == CHOICE_MODE_NONE || mCheckedIdStates == null || mAdapter == null) {
            return new long[0];
        }
        final long[] ids = new long[mCheckedIdStates.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = mCheckedIdStates.keyAt(i);
        }
        return ids;
    }

    public int getCheckedItemPosition() {
        if (mChoiceMode == CHOICE_MODE_SINGLE && mCheckStates != null
                && mCheckStates.size() == 1 && mCheckStates.valueAt(0)) {
            return mCheckStates.keyAt(0);
        }
        return INVALID_POSITION;
    }

    public android.util.SparseBooleanArray getCheckedItemPositions() {
        return mChoiceMode != CHOICE_MODE_NONE ? mCheckStates : null;
    }

    public int getChoiceMode() {
        return mChoiceMode;
    }

    public boolean isItemChecked(int p0) {
        return mChoiceMode != CHOICE_MODE_NONE && mCheckStates != null && mCheckStates.get(p0);
    }

    public void setChoiceMode(int p0) {
        mChoiceMode = p0;
        if (mChoiceMode != CHOICE_MODE_NONE) {
            if (mCheckStates == null) {
                mCheckStates = new SparseBooleanArray(0);
            }
            if (mCheckedIdStates == null && mAdapter != null && mAdapter.hasStableIds()) {
                mCheckedIdStates = new LongSparseArray<>(0);
            }
        }
    }

    public void setItemChecked(int position, boolean value) {
        if (mChoiceMode == CHOICE_MODE_NONE) {
            return;
        }
        if (mChoiceMode == CHOICE_MODE_MULTIPLE || mChoiceMode == CHOICE_MODE_MULTIPLE_MODAL) {
            final boolean old = mCheckStates.get(position);
            mCheckStates.put(position, value);
            if (mCheckedIdStates != null && mAdapter.hasStableIds()) {
                if (value) {
                    mCheckedIdStates.put(mAdapter.getItemId(position), position);
                } else {
                    mCheckedIdStates.delete(mAdapter.getItemId(position));
                }
            }
            if (old != value) {
                mCheckedItemCount += value ? 1 : -1;
            }
        } else {
            final boolean updateIds = mCheckedIdStates != null && mAdapter.hasStableIds();
            if (value || isItemChecked(position)) {
                mCheckStates.clear();
                if (updateIds) {
                    mCheckedIdStates.clear();
                }
            }
            if (value) {
                mCheckStates.put(position, true);
                if (updateIds) {
                    mCheckedIdStates.put(mAdapter.getItemId(position), position);
                }
                mCheckedItemCount = 1;
            } else if (mCheckStates.size() == 0 || !mCheckStates.valueAt(0)) {
                mCheckedItemCount = 0;
            }
        }
        if (!mInLayout && !mBlockLayoutRequests) {
            updateOnScreenCheckedViews();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Simple properties

    @Override
    public android.widget.AbsListView.LayoutParams generateLayoutParams(android.util.AttributeSet p0) {
        return new AbsListView.LayoutParams(getContext(), p0);
    }

    @Override
    protected ViewGroup.LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        return new AbsListView.LayoutParams(p);
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0);
    }

    @Override
    protected boolean checkLayoutParams(ViewGroup.LayoutParams p) {
        return p instanceof AbsListView.LayoutParams;
    }

    public boolean canScrollList(int direction) {
        final int count = getChildCount();
        if (count == 0) {
            return false;
        }
        if (direction > 0) {
            return mFirstPosition + count < mItemCount
                    || getChildAt(count - 1).getBottom() > getHeight() - mListPadding.bottom;
        }
        return mFirstPosition > 0 || getChildAt(0).getTop() < mListPadding.top;
    }

    public void scrollListBy(int y) {
        trackMotionScroll(-y);
    }

    public void fling(int velocityY) {
        if (mScroller == null) {
            mScroller = new OverScroller(getContext());
        }
        mLastFlingY = 0;
        mScroller.fling(0, 0, 0, velocityY, 0, 0, Integer.MIN_VALUE, Integer.MAX_VALUE);
        mTouchMode = TOUCH_MODE_FLING;
        reportScrollStateChange(OnScrollListener.SCROLL_STATE_FLING);
        postOnAnimation(mFlingRunnable);
    }

    public void smoothScrollBy(int distance, int duration) {
        trackMotionScroll(-distance);
    }

    public void smoothScrollToPosition(int position) {
        ensureVisible(Math.max(0, Math.min(position, mItemCount - 1)));
    }

    public void smoothScrollToPosition(int position, int boundPosition) {
        smoothScrollToPosition(position);
    }

    public void smoothScrollToPositionFromTop(int position, int offset, int duration) {
        setSelectionFromTop(position, offset);
    }

    public void smoothScrollToPositionFromTop(int position, int offset) {
        setSelectionFromTop(position, offset);
    }

    public void setSelectionFromTop(int position, int y) {
        if (mAdapter == null) {
            return;
        }
        mFirstPosition = Math.max(0, Math.min(position, mItemCount - 1));
        mSpecificTop = mListPadding.top + y;
        mLayoutMode = LAYOUT_SPECIFIC;
        requestLayout();
    }

    /** {@link #layoutChildren}: keep the first item's offset, or place one at a given top. */
    static final int LAYOUT_NORMAL = 0;
    static final int LAYOUT_SPECIFIC = 1;
    int mLayoutMode = LAYOUT_NORMAL;

    public int getCacheColorHint() {
        return mCacheColorHint;
    }

    public void setCacheColorHint(int p0) {
        mCacheColorHint = p0;
    }

    public int getListPaddingBottom() {
        return mListPadding.bottom;
    }

    public int getListPaddingLeft() {
        return mListPadding.left;
    }

    public int getListPaddingRight() {
        return mListPadding.right;
    }

    public int getListPaddingTop() {
        return mListPadding.top;
    }

    @Override
    public View getSelectedView() {
        if (mItemCount > 0 && mSelectedPosition >= 0) {
            return getChildAt(mSelectedPosition - mFirstPosition);
        }
        return null;
    }

    public android.graphics.drawable.Drawable getSelector() {
        return mSelector;
    }

    public void setSelector(int p0) {
        setSelector(getContext().getDrawable(p0));
    }

    public void setSelector(android.graphics.drawable.Drawable sel) {
        if (mSelector != null) {
            mSelector.setCallback(null);
            unscheduleDrawable(mSelector);
        }
        mSelector = sel;
        if (sel != null) {
            sel.setCallback(this);
            updateSelectorState();
        }
    }

    public int getTranscriptMode() {
        return mTranscriptMode;
    }

    public void setTranscriptMode(int p0) {
        mTranscriptMode = p0;
    }

    public void invalidateViews() {
        mDataChanged = true;
        rememberSyncState();
        requestLayout();
        invalidate();
    }

    public boolean isDrawSelectorOnTop() {
        return mDrawSelectorOnTop;
    }

    public void setDrawSelectorOnTop(boolean p0) {
        mDrawSelectorOnTop = p0;
    }

    public boolean isFastScrollAlwaysVisible() {
        return mFastScrollAlwaysVisible;
    }

    public void setFastScrollAlwaysVisible(boolean p0) {
        mFastScrollAlwaysVisible = p0;
    }

    public boolean isFastScrollEnabled() {
        return mFastScrollEnabled;
    }

    public void setFastScrollEnabled(boolean p0) {
        mFastScrollEnabled = p0;
    }

    public boolean isScrollingCacheEnabled() {
        return mScrollingCacheEnabled;
    }

    public void setScrollingCacheEnabled(boolean p0) {
        mScrollingCacheEnabled = p0;
    }

    public boolean isSelectedChildViewEnabled() {
        return mIsChildViewEnabled;
    }

    public void setSelectedChildViewEnabled(boolean p0) {
        mIsChildViewEnabled = p0;
    }

    public boolean isSmoothScrollbarEnabled() {
        return mSmoothScrollbar;
    }

    public void setSmoothScrollbarEnabled(boolean p0) {
        mSmoothScrollbar = p0;
    }

    public boolean isStackFromBottom() {
        return mStackFromBottom;
    }

    public void setStackFromBottom(boolean p0) {
        mStackFromBottom = p0;
    }

    public boolean isTextFilterEnabled() {
        return mTextFilterEnabled;
    }

    public void setTextFilterEnabled(boolean p0) {
        mTextFilterEnabled = p0;
    }

    public boolean hasTextFilter() {
        return mFilterText != null;
    }

    @Override
    protected boolean isInFilterMode() {
        return mFilterText != null && mFilterText.length() > 0;
    }

    public CharSequence getTextFilter() {
        return mFilterText;
    }

    public void clearTextFilter() {
        if (mFilterText != null) {
            setFilterText(null);
        }
    }

    /**
     * Filters the adapter (if it is {@link Filterable}) by {@code filterText}; null or empty
     * clears the filter. AOSP also shows the text in a popup, which is not implemented.
     */
    public void setFilterText(String filterText) {
        mFilterText = filterText == null || filterText.isEmpty() ? null : filterText;
        if (mTextFilterEnabled && mAdapter instanceof Filterable) {
            final Filter f = ((Filterable) mAdapter).getFilter();
            if (f != null) {
                f.filter(mFilterText, this);
            }
        }
    }

    public void setOnScrollListener(android.widget.AbsListView.OnScrollListener p0) {
        mOnScrollListener = p0;
        invokeOnItemScrollListener();
    }

    public void setRecyclerListener(android.widget.AbsListView.RecyclerListener p0) {
        mRecycler.mListener = p0;
    }

    public void reclaimViews(java.util.List<android.view.View> views) {
        for (int i = 0, n = getChildCount(); i < n; i++) {
            views.add(getChildAt(i));
        }
        mRecycler.reclaim(views);
        removeAllViewsInLayout();
    }

    public void setFriction(float p0) {
    }

    public void setVelocityScale(float p0) {
        mVelocityScale = p0;
    }

    public void deferNotifyDataSetChanged() {
    }

    public void setScrollIndicators(android.view.View p0, android.view.View p1) {
    }

    @Override
    public void afterTextChanged(android.text.Editable p0) {
    }

    @Override
    public void beforeTextChanged(CharSequence p0, int p1, int p2, int p3) {
    }

    @Override
    public void onTextChanged(CharSequence p0, int p1, int p2, int p3) {
    }

    @Override
    public void onFilterComplete(int p0) {
    }

    public int pointToPosition(int x, int y) {
        for (int i = getChildCount() - 1; i >= 0; i--) {
            final View child = getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && pointInChild(child, x, y)) {
                return mFirstPosition + i;
            }
        }
        return INVALID_POSITION;
    }

    public long pointToRowId(int x, int y) {
        final int position = pointToPosition(x, y);
        return position >= 0 ? mAdapter.getItemId(position) : INVALID_ROW_ID;
    }

    public static class LayoutParams extends android.view.ViewGroup.LayoutParams {
        /** The adapter view type of the item; negative for headers and footers. */
        int viewType;
        long itemId = -1;
        /** This list detached the view (it is scrap, or waits to be re-attached). */
        boolean detached;

        public LayoutParams(android.content.Context p0, android.util.AttributeSet p1) {
            super(p0, p1);
        }
        public LayoutParams(int p0, int p1) {
            super(p0, p1);
        }
        public LayoutParams(int p0, int p1, int p2) {
            super(p0, p1);
            viewType = p2;
        }
        public LayoutParams(android.view.ViewGroup.LayoutParams p0) {
            super(p0);
        }
    }

    public static interface MultiChoiceModeListener extends android.view.ActionMode.Callback {
        public void onItemCheckedStateChanged(android.view.ActionMode p0, int p1, long p2, boolean p3);
    }

    public static interface OnScrollListener {
        public static final int SCROLL_STATE_FLING = 2;
        public static final int SCROLL_STATE_IDLE = 0;
        public static final int SCROLL_STATE_TOUCH_SCROLL = 1;
        public void onScroll(android.widget.AbsListView p0, int p1, int p2, int p3);
        public void onScrollStateChanged(android.widget.AbsListView p0, int p1);
    }

    public static interface RecyclerListener {
        public void onMovedToScrapHeap(android.view.View p0);
    }

    public static interface SelectionBoundsAdjuster {
        public void adjustListItemSelectionBounds(android.graphics.Rect p0);
    }

    public int getBottomEdgeEffectColor() {
        return mBottomEdgeEffectColor;
    }

    public int getTopEdgeEffectColor() {
        return mTopEdgeEffectColor;
    }

    @Override
    public android.os.Parcelable onSaveInstanceState() {
        final SavedState ss = new SavedState(super.onSaveInstanceState());
        ss.firstPosition = mFirstPosition;
        ss.viewTop = getChildCount() > 0 ? getChildAt(0).getTop() - mListPadding.top : 0;
        ss.selectedPosition = mSelectedPosition;
        ss.checkState = mCheckStates != null ? mCheckStates.clone() : null;
        ss.checkedItemCount = mCheckedItemCount;
        ss.filter = mFilterText;
        return ss;
    }

    @Override
    public void onRestoreInstanceState(android.os.Parcelable state) {
        if (!(state instanceof SavedState)) {
            super.onRestoreInstanceState(state);
            return;
        }
        final SavedState ss = (SavedState) state;
        super.onRestoreInstanceState(ss.getSuperState());
        mFirstPosition = Math.max(0, ss.firstPosition);
        mSpecificTop = mListPadding.top + ss.viewTop;
        mLayoutMode = LAYOUT_SPECIFIC;
        if (ss.selectedPosition >= 0 && !isInTouchMode()) {
            setSelectedPositionInt(ss.selectedPosition);
            setNextSelectedPositionInt(ss.selectedPosition);
        }
        if (ss.checkState != null) {
            mCheckStates = ss.checkState;
            mCheckedItemCount = ss.checkedItemCount;
        }
        if (ss.filter != null) {
            setFilterText(ss.filter);
        }
        requestLayout();
    }

    /** The scroll position, selection, choices and filter text (a subset of AOSP's). */
    static class SavedState extends BaseSavedState {
        int firstPosition;
        int viewTop;
        int selectedPosition;
        SparseBooleanArray checkState;
        int checkedItemCount;
        String filter;

        SavedState(android.os.Parcelable superState) {
            super(superState);
        }

        private SavedState(android.os.Parcel in) {
            super(in);
            firstPosition = in.readInt();
            viewTop = in.readInt();
            selectedPosition = in.readInt();
            checkState = in.readSparseBooleanArray();
            checkedItemCount = in.readInt();
            filter = in.readString();
        }

        @Override
        public void writeToParcel(android.os.Parcel out, int flags) {
            super.writeToParcel(out, flags);
            out.writeInt(firstPosition);
            out.writeInt(viewTop);
            out.writeInt(selectedPosition);
            out.writeSparseBooleanArray(checkState);
            out.writeInt(checkedItemCount);
            out.writeString(filter);
        }

        public static final android.os.Parcelable.Creator<SavedState> CREATOR =
                new android.os.Parcelable.Creator<SavedState>() {
            @Override
            public SavedState createFromParcel(android.os.Parcel in) {
                return new SavedState(in);
            }

            @Override
            public SavedState[] newArray(int size) {
                return new SavedState[size];
            }
        };
    }

    // ---------------------------------------------------------------------------------------
    // Accessibility: the list is a collection, its item views are its items.

    /** Item views' delegate (AOSP {@code ListItemAccessibilityDelegate}), made on first use. */
    private ListItemAccessibilityDelegate mItemAccessibilityDelegate;

    @Override
    public CharSequence getAccessibilityClassName() {
        return AbsListView.class.getName();
    }

    /** Columns of the collection: one, or a grid's. */
    int getColumnsForAccessibility() {
        return 1;
    }

    /** AOSP {@code getSelectionModeForAccessibility}. */
    private int getSelectionModeForAccessibility() {
        switch (getChoiceMode()) {
            case CHOICE_MODE_SINGLE:
                return android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE;
            case CHOICE_MODE_MULTIPLE:
            case CHOICE_MODE_MULTIPLE_MODAL:
                return android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_MULTIPLE;
            default:
                return android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_NONE;
        }
    }

    /** @hide AOSP: scroll actions, the collection, and no click on the list itself. */
    @Override
    @droiduin.Internal
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfoInternal(info);
        if (isEnabled()) {
            if (canScrollList(-1)) {
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
                info.setScrollable(true);
            }
            if (canScrollList(1)) {
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
                info.setScrollable(true);
            }
        }
        info.removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
        info.setClickable(false);
        final int columns = Math.max(1, getColumnsForAccessibility());
        info.setCollectionInfo(new android.view.accessibility.AccessibilityNodeInfo.CollectionInfo(
                (getCount() + columns - 1) / columns, columns, false,
                getSelectionModeForAccessibility()));
    }

    /** @hide AOSP: scrolling by a page. */
    @Override
    @droiduin.Internal
    public boolean performAccessibilityActionInternal(int action, android.os.Bundle arguments) {
        if (super.performAccessibilityActionInternal(action, arguments)) {
            return true;
        }
        final int page = getHeight() - mListPadding.top - mListPadding.bottom;
        switch (action) {
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:
                if (isEnabled() && canScrollList(1)) {
                    smoothScrollBy(page, 0);
                    return true;
                }
                return false;
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD:
                if (isEnabled() && canScrollList(-1)) {
                    smoothScrollBy(-page, 0);
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    /** AOSP: an item's position, selection, and its click and long click on the list. */
    public void onInitializeAccessibilityNodeInfoForItem(android.view.View view, int position, android.view.accessibility.AccessibilityNodeInfo info) {
        if (position == INVALID_POSITION) {
            return;
        }
        final boolean actionable = isEnabled() && mAdapter != null && position < mAdapter.getCount()
                && mAdapter.isEnabled(position);
        final int columns = Math.max(1, getColumnsForAccessibility());
        final boolean selected = position == getSelectedItemPosition()
                || (getChoiceMode() != CHOICE_MODE_NONE && isItemChecked(position));
        info.setCollectionItemInfo(new android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo(
                position / columns, 1, position % columns, 1, false, selected));
        info.setSelected(selected);
        if (actionable) {
            info.addAction(selected
                    ? android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_SELECTION
                    : android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SELECT);
            info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            info.setClickable(true);
            if (isLongClickable()) {
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);
                info.setLongClickable(true);
            }
        }
    }

    /** AOSP {@code ListItemAccessibilityDelegate}: items act through the list. */
    private final class ListItemAccessibilityDelegate extends View.AccessibilityDelegate {
        @Override
        public void onInitializeAccessibilityNodeInfo(View host,
                android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            onInitializeAccessibilityNodeInfoForItem(host, getPositionForView(host), info);
        }

        @Override
        public boolean performAccessibilityAction(View host, int action, android.os.Bundle args) {
            if (super.performAccessibilityAction(host, action, args)) {
                return true;
            }
            final int position = getPositionForView(host);
            if (position == INVALID_POSITION || mAdapter == null || !isEnabled()
                    || position >= mAdapter.getCount() || !mAdapter.isEnabled(position)) {
                return false;
            }
            final long id = mAdapter.getItemId(position);
            switch (action) {
                case android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK:
                    return performItemClick(host, position, id);
                case android.view.accessibility.AccessibilityNodeInfo.ACTION_SELECT:
                    setSelection(position);
                    return true;
                case android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK:
                    return isLongClickable() && host.performLongClick();
                default:
                    return false;
            }
        }
    }

    public void setBottomEdgeEffectColor(int p0) {
        mBottomEdgeEffectColor = p0;
    }

    public void setEdgeEffectColor(int p0) {
        mTopEdgeEffectColor = p0;
        mBottomEdgeEffectColor = p0;
    }

    /** No effect: the fast scroller is not drawn. */
    public void setFastScrollStyle(int p0) {
    }

    /** No effect: the modal multi-choice action mode is not implemented. */
    public void setMultiChoiceModeListener(android.widget.AbsListView.MultiChoiceModeListener p0) {
    }

    public void setTopEdgeEffectColor(int p0) {
        mTopEdgeEffectColor = p0;
    }

    // ---- not implemented yet ----

    /** The adapter of {@link #setRemoteViewsAdapter}, set as the adapter once connected. */
    private RemoteViewsAdapter mRemoteAdapter;
    private android.content.Intent.FilterComparison mRemoteIntent;

    /** As AOSP: shows the remote adapter once its service is connected. */
    public boolean onRemoteAdapterConnected() {
        if (mRemoteAdapter != null && mRemoteAdapter != mAdapter) {
            setAdapter(mRemoteAdapter);
            return false;
        }
        return mRemoteAdapter != null;
    }

    /** As AOSP: the items shown so far stay. */
    public void onRemoteAdapterDisconnected() {
    }

    /**
     * Items from the {@link RemoteViewsService} that {@code p0} names, bound in this process;
     * the same intent again keeps the current adapter.
     */
    public void setRemoteViewsAdapter(android.content.Intent p0) {
        android.content.Intent.FilterComparison key = new android.content.Intent.FilterComparison(p0);
        if (mRemoteAdapter != null && key.equals(mRemoteIntent)) {
            return;
        }
        mRemoteIntent = key;
        mRemoteAdapter = new RemoteViewsAdapter(getContext(), p0, this);
    }


}
