package android.widget;

import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.SparseBooleanArray;
import android.view.View;
import android.view.ViewGroup;

import droiduin.view.PrivateRes;

import java.util.ArrayList;

/**
 * A vertically scrolling list (AOSP {@code ListView}), on the compact {@link AbsListView}:
 * items are laid out top down from the first visible position, separated by the divider,
 * with header and footer views through a {@link HeaderViewListAdapter}. Measuring with
 * {@code AT_MOST} height sums the item heights ({@link #measureHeightOfChildren}), which is
 * how dialogs and popup menus size their lists. Overscroll headers and footers and
 * {@code setItemsCanFocus} are recorded but have no effect.
 */
public class ListView extends android.widget.AbsListView {
    @Override
    public CharSequence getAccessibilityClassName() {
        return ListView.class.getName();
    }

    /** The longest a single key press scrolls, as a fraction of the list's height. */
    private static final float MAX_SCROLL_FACTOR = 0.33f;
    static final int NO_POSITION = -1;

    private final ArrayList<FixedViewInfo> mHeaderViewInfos = new ArrayList<>();
    private final ArrayList<FixedViewInfo> mFooterViewInfos = new ArrayList<>();
    Drawable mDivider;
    int mDividerHeight;
    private boolean mHeaderDividersEnabled = true;
    private boolean mFooterDividersEnabled = true;
    private boolean mItemsCanFocus;
    private Drawable mOverScrollHeader;
    private Drawable mOverScrollFooter;
    private AdapterDataSetObserver mDataSetObserver;
    private int mWidthMeasureSpec;
    private final boolean[] mIsScrap = new boolean[1];
    private final Rect mTempRect = new Rect();

    public ListView(android.content.Context p0) {
        this(p0, null);
    }
    public ListView(android.content.Context p0, android.util.AttributeSet p1) {
        this(p0, p1, android.R.attr.listViewStyle);
    }
    public ListView(android.content.Context p0, android.util.AttributeSet p1, int p2) {
        this(p0, p1, p2, 0);
    }
    public ListView(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        final PrivateRes.Styleable s = PrivateRes.styleable(context.getResources(), "entries",
                "divider", "dividerHeight", "headerDividersEnabled", "footerDividersEnabled");
        final TypedArray a = context.obtainStyledAttributes(attrs, s.ids, defStyleAttr,
                defStyleRes);
        final CharSequence[] entries = a.getTextArray(s.index("entries"));
        if (entries != null) {
            setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_list_item_1,
                    entries));
        }
        final Drawable d = a.getDrawable(s.index("divider"));
        if (d != null) {
            setDivider(d);
        }
        final int dividerHeight = a.getDimensionPixelSize(s.index("dividerHeight"), 0);
        if (dividerHeight != 0) {
            setDividerHeight(dividerHeight);
        }
        mHeaderDividersEnabled = a.getBoolean(s.index("headerDividersEnabled"), true);
        mFooterDividersEnabled = a.getBoolean(s.index("footerDividersEnabled"), true);
        a.recycle();
    }

    // ---------------------------------------------------------------------------------------
    // Adapter

    @Override
    public android.widget.ListAdapter getAdapter() {
        return mAdapter;
    }

    @Override
    public void setAdapter(android.widget.ListAdapter adapter) {
        if (mAdapter != null && mDataSetObserver != null) {
            mAdapter.unregisterDataSetObserver(mDataSetObserver);
        }
        resetList();
        mRecycler.clear();
        if (!mHeaderViewInfos.isEmpty() || !mFooterViewInfos.isEmpty()) {
            mAdapter = new HeaderViewListAdapter(mHeaderViewInfos, mFooterViewInfos, adapter);
        } else {
            mAdapter = adapter;
        }
        mOldSelectedPosition = INVALID_POSITION;
        mOldSelectedRowId = INVALID_ROW_ID;
        super.setAdapter(adapter);
        if (mAdapter != null) {
            mOldItemCount = mItemCount;
            mItemCount = mAdapter.getCount();
            checkFocus();
            mDataSetObserver = new AdapterDataSetObserver();
            mAdapter.registerDataSetObserver(mDataSetObserver);
            mRecycler.setViewTypeCount(mAdapter.getViewTypeCount());
            final int position = isInTouchMode() ? INVALID_POSITION
                    : lookForSelectablePosition(0, true);
            setSelectedPositionInt(position);
            setNextSelectedPositionInt(position);
            if (mItemCount == 0) {
                checkSelectionChanged();
            }
        } else {
            checkFocus();
            checkSelectionChanged();
        }
        requestLayout();
    }

    /** Clears the children and positions (AOSP {@code resetList}). */
    void resetList() {
        removeAllViewsInLayout();
        mFirstPosition = 0;
        mDataChanged = false;
        mNeedSync = false;
        mOldSelectedPosition = INVALID_POSITION;
        mOldSelectedRowId = INVALID_ROW_ID;
        setSelectedPositionInt(INVALID_POSITION);
        setNextSelectedPositionInt(INVALID_POSITION);
        mSelectorPosition = INVALID_POSITION;
        mSelectorRect.setEmpty();
        invalidate();
    }

    /**
     * The first enabled position from {@code position} on, looking down or up;
     * {@code INVALID_POSITION} if there is none.
     */
    int lookForSelectablePosition(int position, boolean lookDown) {
        final ListAdapter adapter = mAdapter;
        if (adapter == null || isInTouchMode()) {
            return INVALID_POSITION;
        }
        final int count = adapter.getCount();
        if (!adapter.areAllItemsEnabled()) {
            if (lookDown) {
                position = Math.max(0, position);
                while (position < count && !adapter.isEnabled(position)) {
                    position++;
                }
            } else {
                position = Math.min(position, count - 1);
                while (position >= 0 && !adapter.isEnabled(position)) {
                    position--;
                }
            }
        }
        return position < 0 || position >= count ? INVALID_POSITION : position;
    }

    public void addHeaderView(android.view.View v, Object data, boolean isSelectable) {
        final FixedViewInfo info = new FixedViewInfo();
        info.view = v;
        info.data = data;
        info.isSelectable = isSelectable;
        mHeaderViewInfos.add(info);
        wrapForFixedViews();
    }

    public void addHeaderView(android.view.View v) {
        addHeaderView(v, null, true);
    }

    public void addFooterView(android.view.View v, Object data, boolean isSelectable) {
        final FixedViewInfo info = new FixedViewInfo();
        info.view = v;
        info.data = data;
        info.isSelectable = isSelectable;
        mFooterViewInfos.add(info);
        wrapForFixedViews();
    }

    public void addFooterView(android.view.View v) {
        addFooterView(v, null, true);
    }

    private void wrapForFixedViews() {
        if (mAdapter != null) {
            if (!(mAdapter instanceof HeaderViewListAdapter)) {
                setAdapter(mAdapter);
            } else if (mDataSetObserver != null) {
                mDataSetObserver.onChanged();
            }
        }
    }

    public boolean removeHeaderView(android.view.View v) {
        return removeFixedView(v, mHeaderViewInfos, true);
    }

    public boolean removeFooterView(android.view.View v) {
        return removeFixedView(v, mFooterViewInfos, false);
    }

    private boolean removeFixedView(View v, ArrayList<FixedViewInfo> where, boolean header) {
        for (int i = 0; i < where.size(); i++) {
            if (where.get(i).view == v) {
                where.remove(i);
                if (mAdapter instanceof HeaderViewListAdapter) {
                    final HeaderViewListAdapter wrapper = (HeaderViewListAdapter) mAdapter;
                    if (header ? wrapper.removeHeader(v) : wrapper.removeFooter(v)) {
                        if (mDataSetObserver != null) {
                            mDataSetObserver.onChanged();
                        }
                    }
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Header and footer views are found before the list has laid them out (or while they are
     * scrolled off), as on Android: apps fill in a header right after {@code addHeaderView}.
     */
    @Override
    @droiduin.Internal
    protected <T extends View> T findViewTraversal(int id) {
        T v = super.findViewTraversal(id);
        if (v == null) {
            v = findInFixedViews(mHeaderViewInfos, id, null);
        }
        if (v == null) {
            v = findInFixedViews(mFooterViewInfos, id, null);
        }
        return v;
    }

    @Override
    @droiduin.Internal
    protected <T extends View> T findViewWithTagTraversal(Object tag) {
        T v = super.findViewWithTagTraversal(tag);
        if (v == null) {
            v = findInFixedViews(mHeaderViewInfos, 0, tag);
        }
        if (v == null) {
            v = findInFixedViews(mFooterViewInfos, 0, tag);
        }
        return v;
    }

    /** The view with {@code id} (or {@code tag}, if not null) in {@code where}'s views. */
    private static <T extends View> T findInFixedViews(ArrayList<FixedViewInfo> where, int id,
            Object tag) {
        for (int i = 0; i < where.size(); i++) {
            final View fixed = where.get(i).view;
            final T v = tag != null ? fixed.findViewWithTag(tag) : fixed.findViewById(id);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    public int getHeaderViewsCount() {
        return mHeaderViewInfos.size();
    }

    public int getFooterViewsCount() {
        return mFooterViewInfos.size();
    }

    // ---------------------------------------------------------------------------------------
    // Measure and layout

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);
        int childWidth = 0;
        int childHeight = 0;
        int childState = 0;
        mItemCount = mAdapter == null ? 0 : mAdapter.getCount();
        if (mItemCount > 0 && (widthMode == MeasureSpec.UNSPECIFIED
                || heightMode == MeasureSpec.UNSPECIFIED)) {
            final View child = obtainView(0, mIsScrap);
            measureScrapChild(child, 0, widthMeasureSpec, heightSize);
            childWidth = child.getMeasuredWidth();
            childHeight = child.getMeasuredHeight();
            childState = combineMeasuredStates(childState, child.getMeasuredState());
            mRecycler.addScrapView(child, 0);
        }
        if (widthMode == MeasureSpec.UNSPECIFIED) {
            widthSize = mListPadding.left + mListPadding.right + childWidth;
        } else {
            widthSize |= (childState & MEASURED_STATE_MASK);
        }
        if (heightMode == MeasureSpec.UNSPECIFIED) {
            heightSize = mListPadding.top + mListPadding.bottom + childHeight;
        }
        if (heightMode == MeasureSpec.AT_MOST) {
            heightSize = measureHeightOfChildren(widthMeasureSpec, 0, NO_POSITION, heightSize,
                    -1);
        }
        setMeasuredDimension(widthSize, heightSize);
        mWidthMeasureSpec = widthMeasureSpec;
    }

    private void measureScrapChild(View child, int position, int widthMeasureSpec,
            int heightHint) {
        LayoutParams p = (LayoutParams) child.getLayoutParams();
        if (p == null) {
            p = (LayoutParams) generateDefaultLayoutParams();
            child.setLayoutParams(p);
        }
        p.viewType = mAdapter.getItemViewType(position);
        final int childWidthSpec = ViewGroup.getChildMeasureSpec(widthMeasureSpec,
                mListPadding.left + mListPadding.right, p.width);
        final int childHeightSpec = p.height > 0
                ? MeasureSpec.makeMeasureSpec(p.height, MeasureSpec.EXACTLY)
                : MeasureSpec.makeMeasureSpec(heightHint, MeasureSpec.UNSPECIFIED);
        child.measure(childWidthSpec, childHeightSpec);
        child.forceLayout();
    }

    /**
     * The height of items {@code startPosition} to {@code endPosition} (inclusive, or the
     * last item for {@code NO_POSITION}) plus padding and dividers, at most {@code maxHeight}
     * (AOSP {@code measureHeightOfChildren}). A partially fitting item at or after
     * {@code disallowPartialChildPosition} is dropped from the height.
     */
    @droiduin.Internal
    public final int measureHeightOfChildren(int widthMeasureSpec, int startPosition,
            int endPosition, int maxHeight, int disallowPartialChildPosition) {
        final ListAdapter adapter = mAdapter;
        if (adapter == null) {
            return mListPadding.top + mListPadding.bottom;
        }
        int returnedHeight = mListPadding.top + mListPadding.bottom;
        final int dividerHeight = mDividerHeight;
        int prevHeightWithoutPartialChild = 0;
        endPosition = endPosition == NO_POSITION ? adapter.getCount() - 1 : endPosition;
        for (int i = startPosition; i <= endPosition; ++i) {
            final View child = obtainView(i, mIsScrap);
            measureScrapChild(child, i, widthMeasureSpec, maxHeight);
            if (i > 0) {
                returnedHeight += dividerHeight;
            }
            mRecycler.addScrapView(child, -1);
            returnedHeight += child.getMeasuredHeight();
            if (returnedHeight >= maxHeight) {
                return disallowPartialChildPosition >= 0
                        && i > disallowPartialChildPosition
                        && prevHeightWithoutPartialChild > 0
                        && returnedHeight != maxHeight
                        ? prevHeightWithoutPartialChild : maxHeight;
            }
            if (disallowPartialChildPosition >= 0 && i >= disallowPartialChildPosition) {
                prevHeightWithoutPartialChild = returnedHeight;
            }
        }
        return returnedHeight;
    }

    @Override
    protected void layoutChildren() {
        if (mBlockLayoutRequests) {
            return;
        }
        mBlockLayoutRequests = true;
        try {
            invalidate();
            if (mAdapter == null) {
                resetList();
                invokeOnItemScrollListener();
                return;
            }
            final int childrenTop = mListPadding.top;
            final int childrenBottom = getBottom() - getTop() - mListPadding.bottom;
            int top;
            if (mLayoutMode == LAYOUT_SPECIFIC) {
                top = mSpecificTop;
            } else if (getChildCount() > 0) {
                top = getChildAt(0).getTop();
            } else {
                top = childrenTop;
            }
            if (mDataChanged) {
                handleDataChanged();
            }
            if (mItemCount == 0) {
                resetList();
                invokeOnItemScrollListener();
                return;
            }
            if (mItemCount != mAdapter.getCount()) {
                throw new IllegalStateException("The content of the adapter has changed but "
                        + "ListView did not receive a notification. Make sure the content of "
                        + "your adapter is not modified from a background thread, but only "
                        + "from the UI thread. [in ListView(" + getId() + ", " + getClass()
                        + ") with Adapter(" + mAdapter.getClass() + ")]");
            }
            // A jump (setSelectionFromTop, restored state) moved mFirstPosition away from the
            // children's positions, so only a layout in place reuses them.
            if (mDataChanged || mLayoutMode == LAYOUT_SPECIFIC) {
                recycleAllChildren();
            } else {
                mRecycler.fillActiveViews(getChildCount(), mFirstPosition);
                detachAllViewsFromParent();
            }
            mFirstPosition = Math.max(0, Math.min(mFirstPosition, mItemCount - 1));
            fillDown(mFirstPosition, top);
            // Items above a first child placed below the top (setSelectionFromTop).
            if (getChildCount() > 0) {
                fillUp(mFirstPosition - 1, getChildAt(0).getTop() - mDividerHeight);
            }
            correctGaps(childrenTop, childrenBottom);
            mRecycler.scrapActiveViews();
            mLayoutMode = LAYOUT_NORMAL;
            mDataChanged = false;
            mNeedSync = false;
            setNextSelectedPositionInt(mSelectedPosition);
            final View sel = mSelectedPosition >= 0
                    ? getChildAt(mSelectedPosition - mFirstPosition) : null;
            if (sel != null && !isInTouchMode()) {
                positionSelector(mSelectedPosition, sel);
            } else if (touchModeDrawsInPressedState() && mMotionPosition >= mFirstPosition
                    && getChildAt(mMotionPosition - mFirstPosition) != null) {
                positionSelector(mMotionPosition, getChildAt(mMotionPosition - mFirstPosition));
            } else {
                mSelectorPosition = INVALID_POSITION;
                mSelectorRect.setEmpty();
            }
            updateSelectorState();
            invokeOnItemScrollListener();
            checkSelectionChanged();
        } finally {
            mBlockLayoutRequests = false;
        }
    }

    /** Moves the children so neither end leaves a gap that more items could fill. */
    private void correctGaps(int childrenTop, int childrenBottom) {
        final int count = getChildCount();
        if (count == 0) {
            return;
        }
        int firstTop = getChildAt(0).getTop();
        if (mFirstPosition == 0 && firstTop > childrenTop) {
            offsetChildren(childrenTop - firstTop);
            fillDown(mFirstPosition + getChildCount(),
                    getChildAt(getChildCount() - 1).getBottom() + mDividerHeight);
        }
        final int lastBottom = getChildAt(getChildCount() - 1).getBottom();
        final boolean lastVisible = mFirstPosition + getChildCount() == mItemCount;
        if (lastVisible && lastBottom < childrenBottom) {
            firstTop = getChildAt(0).getTop();
            int gap = childrenBottom - lastBottom;
            if (mFirstPosition == 0) {
                gap = Math.min(gap, Math.max(0, childrenTop - firstTop));
            }
            if (gap > 0) {
                offsetChildren(gap);
                fillUp(mFirstPosition - 1, getChildAt(0).getTop() - mDividerHeight);
                final int newFirstTop = getChildAt(0).getTop();
                if (mFirstPosition == 0 && newFirstTop > childrenTop) {
                    offsetChildren(childrenTop - newFirstTop);
                }
            }
        }
    }

    private void offsetChildren(int dy) {
        for (int i = 0, n = getChildCount(); i < n; i++) {
            getChildAt(i).offsetTopAndBottom(dy);
        }
    }

    @Override
    void fillGap(boolean down) {
        final int count = getChildCount();
        if (count == 0) {
            return;
        }
        if (down) {
            fillDown(mFirstPosition + count, getChildAt(count - 1).getBottom() + mDividerHeight);
        } else {
            fillUp(mFirstPosition - 1, getChildAt(0).getTop() - mDividerHeight);
        }
    }

    private void fillDown(int pos, int nextTop) {
        final int end = getBottom() - getTop() - mListPadding.bottom;
        while (nextTop < end && pos < mItemCount) {
            final View child = makeAndAddView(pos, nextTop, true);
            nextTop = child.getBottom() + mDividerHeight;
            pos++;
        }
    }

    private void fillUp(int pos, int nextBottom) {
        final int end = mListPadding.top;
        while (nextBottom > end && pos >= 0) {
            final View child = makeAndAddView(pos, nextBottom, false);
            nextBottom = child.getTop() - mDividerHeight;
            mFirstPosition = pos;
            pos--;
        }
    }

    /** Adds the view for {@code position} with its top (or bottom, if not down) at {@code y}. */
    private View makeAndAddView(int position, int y, boolean flowDown) {
        View child = mDataChanged ? null : mRecycler.getActiveView(position);
        if (child == null) {
            child = obtainView(position, mIsScrap);
        }
        final LayoutParams p = (LayoutParams) child.getLayoutParams();
        if (p.detached) {
            // A child this list detached (recycled, or a header kept by its adapter).
            p.detached = false;
            attachViewToParent(child, flowDown ? -1 : 0, p);
        } else {
            addViewInLayout(child, flowDown ? -1 : 0, p, true);
        }
        setItemViewChoiceState(child, position);
        final int childWidthSpec = ViewGroup.getChildMeasureSpec(mWidthMeasureSpec,
                mListPadding.left + mListPadding.right, p.width);
        final int childHeightSpec = p.height > 0
                ? MeasureSpec.makeMeasureSpec(p.height, MeasureSpec.EXACTLY)
                : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        child.measure(childWidthSpec, childHeightSpec);
        final int w = child.getMeasuredWidth();
        final int h = child.getMeasuredHeight();
        final int childTop = flowDown ? y : y - h;
        final int childLeft = mListPadding.left;
        child.layout(childLeft, childTop, childLeft + w, childTop + h);
        child.setSelected(position == mSelectedPosition && !isInTouchMode());
        return child;
    }

    // ---------------------------------------------------------------------------------------
    // Drawing

    @Override
    protected void dispatchDraw(Canvas canvas) {
        final Drawable divider = mDivider;
        final int count = getChildCount();
        if (divider != null && mDividerHeight > 0 && count > 1) {
            final int left = mListPadding.left;
            final int right = getRight() - getLeft() - mListPadding.right;
            final int headers = mHeaderViewInfos.size();
            final int footerLimit = mItemCount - mFooterViewInfos.size();
            for (int i = 0; i < count - 1; i++) {
                final int position = mFirstPosition + i;
                final boolean isHeader = position < headers;
                final boolean isFooter = position >= footerLimit;
                if ((isHeader && !mHeaderDividersEnabled)
                        || (isFooter && !mFooterDividersEnabled)) {
                    continue;
                }
                final int bottom = getChildAt(i).getBottom();
                mTempRect.set(left, bottom, right, bottom + mDividerHeight);
                drawDivider(canvas, mTempRect, i);
            }
        }
        super.dispatchDraw(canvas);
    }

    /** Draws the divider below child {@code childIndex} (ExpandableListView overrides it). */
    void drawDivider(Canvas canvas, Rect bounds, int childIndex) {
        final Drawable divider = mDivider;
        divider.setBounds(bounds);
        divider.draw(canvas);
    }

    public android.graphics.drawable.Drawable getDivider() {
        return mDivider;
    }

    public void setDivider(android.graphics.drawable.Drawable divider) {
        mDividerHeight = divider != null ? divider.getIntrinsicHeight() : 0;
        if (mDividerHeight < 0) {
            mDividerHeight = 0;
        }
        mDivider = divider;
        requestLayout();
        invalidate();
    }

    public int getDividerHeight() {
        return mDividerHeight;
    }

    public void setDividerHeight(int height) {
        mDividerHeight = height;
        requestLayout();
        invalidate();
    }

    public boolean areFooterDividersEnabled() {
        return mFooterDividersEnabled;
    }

    public boolean areHeaderDividersEnabled() {
        return mHeaderDividersEnabled;
    }

    public void setFooterDividersEnabled(boolean p0) {
        mFooterDividersEnabled = p0;
        invalidate();
    }

    public void setHeaderDividersEnabled(boolean p0) {
        mHeaderDividersEnabled = p0;
        invalidate();
    }

    public boolean getItemsCanFocus() {
        return mItemsCanFocus;
    }

    public void setItemsCanFocus(boolean p0) {
        mItemsCanFocus = p0;
    }

    public int getMaxScrollAmount() {
        return (int) (MAX_SCROLL_FACTOR * (getBottom() - getTop()));
    }

    public android.graphics.drawable.Drawable getOverscrollFooter() {
        return mOverScrollFooter;
    }

    public android.graphics.drawable.Drawable getOverscrollHeader() {
        return mOverScrollHeader;
    }

    public void setOverscrollFooter(android.graphics.drawable.Drawable p0) {
        mOverScrollFooter = p0;
    }

    public void setOverscrollHeader(android.graphics.drawable.Drawable p0) {
        mOverScrollHeader = p0;
    }

    @Override
    public void setSelection(int position) {
        setSelectionFromTop(position, 0);
        if (!isInTouchMode() && mAdapter != null && position >= 0 && position < mItemCount) {
            setSelectedPositionInt(position);
            setNextSelectedPositionInt(position);
        }
    }

    public void setSelectionAfterHeaderView() {
        setSelection(mHeaderViewInfos.size());
    }

    public void smoothScrollByOffset(int offset) {
        smoothScrollToPosition(mFirstPosition + offset);
    }

    public class FixedViewInfo {
        public android.view.View view;
        public Object data;
        public boolean isSelectable;

        public FixedViewInfo() {
        }
    }

    @Deprecated public long[] getCheckItemIds() {
        if (mAdapter != null && mAdapter.hasStableIds()) {
            return getCheckedItemIds();
        }
        if (mChoiceMode == CHOICE_MODE_NONE || mCheckStates == null || mAdapter == null) {
            return new long[0];
        }
        final SparseBooleanArray states = mCheckStates;
        int checked = 0;
        for (int i = 0; i < states.size(); i++) {
            if (states.valueAt(i)) {
                checked++;
            }
        }
        final long[] ids = new long[checked];
        for (int i = 0, k = 0; i < states.size(); i++) {
            if (states.valueAt(i)) {
                ids[k++] = mAdapter.getItemId(states.keyAt(i));
            }
        }
        return ids;
    }
}
