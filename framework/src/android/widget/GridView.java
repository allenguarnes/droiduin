/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/widget/GridView.java @ android-15.0.0_r36

package android.widget;

import android.content.res.TypedArray;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import droiduin.view.PrivateRes;

/**
 * A vertically scrolling grid (AOSP {@code GridView}), on the compact {@link AbsListView}:
 * rows of {@link #getNumColumns} items laid out top down from the first visible row, the
 * column count and widths from AOSP's {@code determineColumns} (auto-fit and the stretch
 * modes). A row is as tall as its tallest item; items sit at the top of their row and
 * follow the horizontal gravity inside their column. Layout direction is always LTR.
 */
public class GridView extends AbsListView {
    public static final int AUTO_FIT = -1;
    public static final int NO_STRETCH = 0;
    public static final int STRETCH_COLUMN_WIDTH = 2;
    public static final int STRETCH_SPACING = 1;
    public static final int STRETCH_SPACING_UNIFORM = 3;

    private int mNumColumns = AUTO_FIT;
    private int mHorizontalSpacing;
    private int mRequestedHorizontalSpacing;
    private int mVerticalSpacing;
    private int mStretchMode = STRETCH_COLUMN_WIDTH;
    private int mColumnWidth;
    private int mRequestedColumnWidth;
    private int mRequestedNumColumns;
    private int mGravity = Gravity.START;
    private int mWidthMeasureSpec;
    private AdapterDataSetObserver mDataSetObserver;
    private final boolean[] mIsScrap = new boolean[1];

    public GridView(android.content.Context p0) {
        this(p0, null);
    }
    public GridView(android.content.Context p0, android.util.AttributeSet p1) {
        this(p0, p1, android.R.attr.gridViewStyle);
    }
    public GridView(android.content.Context p0, android.util.AttributeSet p1, int p2) {
        this(p0, p1, p2, 0);
    }
    public GridView(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        final PrivateRes.Styleable s = PrivateRes.styleable(context.getResources(),
                "horizontalSpacing", "verticalSpacing", "stretchMode", "columnWidth",
                "numColumns", "gravity");
        final TypedArray a = context.obtainStyledAttributes(attrs, s.ids, defStyleAttr,
                defStyleRes);
        setHorizontalSpacing(a.getDimensionPixelOffset(s.index("horizontalSpacing"), 0));
        setVerticalSpacing(a.getDimensionPixelOffset(s.index("verticalSpacing"), 0));
        final int stretch = a.getInt(s.index("stretchMode"), STRETCH_COLUMN_WIDTH);
        if (stretch >= 0) {
            setStretchMode(stretch);
        }
        final int columnWidth = a.getDimensionPixelOffset(s.index("columnWidth"), -1);
        if (columnWidth > 0) {
            setColumnWidth(columnWidth);
        }
        setNumColumns(a.getInt(s.index("numColumns"), 1));
        final int gravity = a.getInt(s.index("gravity"), -1);
        if (gravity >= 0) {
            setGravity(gravity);
        }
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
        mAdapter = adapter;
        mOldSelectedPosition = INVALID_POSITION;
        mOldSelectedRowId = INVALID_ROW_ID;
        super.setAdapter(adapter);
        if (mAdapter != null) {
            mOldItemCount = mItemCount;
            mItemCount = mAdapter.getCount();
            mDataChanged = true;
            checkFocus();
            mDataSetObserver = new AdapterDataSetObserver();
            mAdapter.registerDataSetObserver(mDataSetObserver);
            mRecycler.setViewTypeCount(mAdapter.getViewTypeCount());
            setSelectedPositionInt(INVALID_POSITION);
            setNextSelectedPositionInt(INVALID_POSITION);
        } else {
            checkFocus();
            checkSelectionChanged();
        }
        requestLayout();
    }

    private void resetList() {
        removeAllViewsInLayout();
        mFirstPosition = 0;
        mDataChanged = false;
        mNeedSync = false;
        setSelectedPositionInt(INVALID_POSITION);
        setNextSelectedPositionInt(INVALID_POSITION);
        mSelectorPosition = INVALID_POSITION;
        mSelectorRect.setEmpty();
        invalidate();
    }

    // ---------------------------------------------------------------------------------------
    // Measure and layout

    /** Sets {@code mNumColumns}, {@code mColumnWidth} and {@code mHorizontalSpacing}. */
    private boolean determineColumns(int availableSpace) {
        final int requestedHorizontalSpacing = mRequestedHorizontalSpacing;
        final int stretchMode = mStretchMode;
        final int requestedColumnWidth = mRequestedColumnWidth;
        boolean didNotInitiallyFit = false;

        if (mRequestedNumColumns == AUTO_FIT) {
            if (requestedColumnWidth > 0) {
                mNumColumns = (availableSpace + requestedHorizontalSpacing)
                        / (requestedColumnWidth + requestedHorizontalSpacing);
            } else {
                mNumColumns = 2;
            }
        } else {
            mNumColumns = mRequestedNumColumns;
        }
        if (mNumColumns <= 0) {
            mNumColumns = 1;
        }

        if (stretchMode == NO_STRETCH) {
            mColumnWidth = requestedColumnWidth;
            mHorizontalSpacing = requestedHorizontalSpacing;
        } else {
            final int spaceLeftOver = availableSpace - (mNumColumns * requestedColumnWidth)
                    - ((mNumColumns - 1) * requestedHorizontalSpacing);
            if (spaceLeftOver < 0) {
                didNotInitiallyFit = true;
            }
            switch (stretchMode) {
                case STRETCH_COLUMN_WIDTH:
                    mColumnWidth = requestedColumnWidth + spaceLeftOver / mNumColumns;
                    mHorizontalSpacing = requestedHorizontalSpacing;
                    break;
                case STRETCH_SPACING:
                    mColumnWidth = requestedColumnWidth;
                    mHorizontalSpacing = requestedHorizontalSpacing + (mNumColumns > 1
                            ? spaceLeftOver / (mNumColumns - 1) : spaceLeftOver);
                    break;
                case STRETCH_SPACING_UNIFORM:
                    mColumnWidth = requestedColumnWidth;
                    mHorizontalSpacing = requestedHorizontalSpacing + (mNumColumns > 1
                            ? spaceLeftOver / (mNumColumns + 1) : spaceLeftOver);
                    break;
                default:
                    break;
            }
        }
        return didNotInitiallyFit;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        if (widthMode == MeasureSpec.UNSPECIFIED) {
            widthSize = Math.max(mColumnWidth, 0) + mListPadding.left + mListPadding.right;
        }
        final boolean didNotInitiallyFit =
                determineColumns(widthSize - mListPadding.left - mListPadding.right);

        int childHeight = 0;
        mItemCount = mAdapter == null ? 0 : mAdapter.getCount();
        final int count = mItemCount;
        if (count > 0) {
            final View child = obtainView(0, mIsScrap);
            final LayoutParams p = (LayoutParams) child.getLayoutParams();
            child.measure(MeasureSpec.makeMeasureSpec(mColumnWidth, MeasureSpec.EXACTLY),
                    childHeightSpec(p));
            childHeight = child.getMeasuredHeight();
            mRecycler.addScrapView(child, -1);
        }

        if (heightMode == MeasureSpec.UNSPECIFIED) {
            heightSize = mListPadding.top + mListPadding.bottom + childHeight;
        } else if (heightMode == MeasureSpec.AT_MOST) {
            int ourSize = mListPadding.top + mListPadding.bottom;
            for (int i = 0; i < count; i += mNumColumns) {
                ourSize += childHeight;
                if (i + mNumColumns < count) {
                    ourSize += mVerticalSpacing;
                }
                if (ourSize >= heightSize) {
                    ourSize = heightSize;
                    break;
                }
            }
            heightSize = ourSize;
        }

        if (widthMode == MeasureSpec.AT_MOST && mRequestedNumColumns != AUTO_FIT) {
            final int ourSize = (mRequestedNumColumns * mColumnWidth)
                    + ((mRequestedNumColumns - 1) * mHorizontalSpacing)
                    + mListPadding.left + mListPadding.right;
            if (ourSize > widthSize || didNotInitiallyFit) {
                widthSize |= MEASURED_STATE_TOO_SMALL;
            }
        }
        setMeasuredDimension(widthSize, heightSize);
        mWidthMeasureSpec = widthMeasureSpec;
    }

    private static int childHeightSpec(ViewGroup.LayoutParams p) {
        return p.height >= 0
                ? MeasureSpec.makeMeasureSpec(p.height, MeasureSpec.EXACTLY)
                : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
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
            // AOSP: a layout whose data has not changed puts the children back as they are,
            // without getView. A binding that requests a layout (an image loader setting its
            // placeholder) would otherwise be bound again by that layout, forever.
            if (mDataChanged || mLayoutMode == LAYOUT_SPECIFIC) {
                recycleAllChildren();
            } else {
                mRecycler.fillActiveViews(getChildCount(), mFirstPosition);
                detachAllViewsFromParent();
            }
            mFirstPosition = rowStart(Math.max(0, Math.min(mFirstPosition, mItemCount - 1)));
            fillDown(mFirstPosition, top);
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

    private int rowStart(int position) {
        return position - position % mNumColumns;
    }

    /** Moves the rows so neither end leaves a gap that more rows could fill. */
    private void correctGaps(int childrenTop, int childrenBottom) {
        if (getChildCount() == 0) {
            return;
        }
        int firstTop = getChildAt(0).getTop();
        if (mFirstPosition == 0 && firstTop > childrenTop) {
            offsetChildren(childrenTop - firstTop);
            fillDown(mFirstPosition + getChildCount(), lastRowBottom() + mVerticalSpacing);
        }
        final int lastBottom = lastRowBottom();
        if (mFirstPosition + getChildCount() == mItemCount && lastBottom < childrenBottom) {
            firstTop = getChildAt(0).getTop();
            int gap = childrenBottom - lastBottom;
            if (mFirstPosition == 0) {
                gap = Math.min(gap, Math.max(0, childrenTop - firstTop));
            }
            if (gap > 0) {
                offsetChildren(gap);
                fillUp(mFirstPosition - 1, getChildAt(0).getTop() - mVerticalSpacing);
                final int newFirstTop = getChildAt(0).getTop();
                if (mFirstPosition == 0 && newFirstTop > childrenTop) {
                    offsetChildren(childrenTop - newFirstTop);
                }
            }
        }
    }

    /** The bottom of the last row: the lowest bottom among its items. */
    private int lastRowBottom() {
        final int count = getChildCount();
        final int last = mFirstPosition + count - 1;
        int bottom = 0;
        for (int i = rowStart(last) - mFirstPosition; i < count; i++) {
            bottom = Math.max(bottom, getChildAt(i).getBottom());
        }
        return bottom;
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
        if (mFirstPosition % mNumColumns != 0 || (mFirstPosition + count) % mNumColumns != 0
                && mFirstPosition + count != mItemCount) {
            // Scrolling recycled part of a row (its items differ in height): lay the rows
            // out again from the first one still partly visible.
            final int top = getChildAt(0).getTop();
            recycleAllChildren();
            mFirstPosition = rowStart(mFirstPosition);
            fillDown(mFirstPosition, top);
            return;
        }
        if (down) {
            fillDown(mFirstPosition + count, lastRowBottom() + mVerticalSpacing);
        } else {
            fillUp(mFirstPosition - 1, getChildAt(0).getTop() - mVerticalSpacing);
        }
    }

    private void fillDown(int pos, int nextTop) {
        final int end = getBottom() - getTop() - mListPadding.bottom;
        while (nextTop < end && pos < mItemCount) {
            nextTop = makeRow(pos, nextTop, true) + mVerticalSpacing;
            pos += mNumColumns;
        }
    }

    private void fillUp(int pos, int nextBottom) {
        final int end = mListPadding.top;
        while (nextBottom > end && pos >= 0) {
            final int start = rowStart(pos);
            nextBottom = makeRow(start, nextBottom, false) - mVerticalSpacing;
            mFirstPosition = start;
            pos = start - 1;
        }
    }

    /**
     * Adds the row starting at {@code startPos} with its top (or bottom, if not
     * {@code flowDown}) at {@code y}. Returns the row's bottom (or top).
     */
    private int makeRow(int startPos, int y, boolean flowDown) {
        final int last = Math.min(startPos + mNumColumns, mItemCount);
        final int index = flowDown ? getChildCount() : 0;
        final int columnSpec = MeasureSpec.makeMeasureSpec(mColumnWidth, MeasureSpec.EXACTLY);
        int rowHeight = 0;
        for (int pos = startPos; pos < last; pos++) {
            View child = mDataChanged ? null : mRecycler.getActiveView(pos);
            if (child == null) {
                child = obtainView(pos, mIsScrap);
            }
            final LayoutParams p = (LayoutParams) child.getLayoutParams();
            final int at = index + pos - startPos;
            if (p.detached) {
                p.detached = false;
                attachViewToParent(child, at, p);
            } else {
                addViewInLayout(child, at, p, true);
            }
            setItemViewChoiceState(child, pos);
            child.measure(ViewGroup.getChildMeasureSpec(columnSpec, 0, p.width),
                    childHeightSpec(p));
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
        }
        final int top = flowDown ? y : y - rowHeight;
        int left = mListPadding.left
                + (mStretchMode == STRETCH_SPACING_UNIFORM ? mHorizontalSpacing : 0);
        final int horizontal = Gravity.getAbsoluteGravity(mGravity, View.LAYOUT_DIRECTION_LTR)
                & Gravity.HORIZONTAL_GRAVITY_MASK;
        for (int pos = startPos; pos < last; pos++) {
            final View child = getChildAt(index + pos - startPos);
            final int w = child.getMeasuredWidth();
            int childLeft = left;
            if (horizontal == Gravity.CENTER_HORIZONTAL) {
                childLeft += (mColumnWidth - w) / 2;
            } else if (horizontal == Gravity.RIGHT) {
                childLeft += mColumnWidth - w;
            }
            child.layout(childLeft, top, childLeft + w, top + child.getMeasuredHeight());
            child.setSelected(pos == mSelectedPosition && !isInTouchMode());
            left += mColumnWidth + mHorizontalSpacing;
        }
        return flowDown ? top + rowHeight : top;
    }

    // ---------------------------------------------------------------------------------------
    // Properties

    public int getColumnWidth() {
        return mColumnWidth;
    }

    public void setColumnWidth(int columnWidth) {
        if (columnWidth != mRequestedColumnWidth) {
            mRequestedColumnWidth = columnWidth;
            requestLayoutIfNecessary();
        }
    }

    public int getRequestedColumnWidth() {
        return mRequestedColumnWidth;
    }

    public int getGravity() {
        return mGravity;
    }

    public void setGravity(int gravity) {
        if (mGravity != gravity) {
            mGravity = gravity;
            requestLayoutIfNecessary();
        }
    }

    public int getHorizontalSpacing() {
        return mHorizontalSpacing;
    }

    public int getRequestedHorizontalSpacing() {
        return mRequestedHorizontalSpacing;
    }

    public void setHorizontalSpacing(int horizontalSpacing) {
        if (horizontalSpacing != mRequestedHorizontalSpacing) {
            mRequestedHorizontalSpacing = horizontalSpacing;
            requestLayoutIfNecessary();
        }
    }

    public int getVerticalSpacing() {
        return mVerticalSpacing;
    }

    public void setVerticalSpacing(int verticalSpacing) {
        if (verticalSpacing != mVerticalSpacing) {
            mVerticalSpacing = verticalSpacing;
            requestLayoutIfNecessary();
        }
    }

    public int getNumColumns() {
        return mNumColumns;
    }

    @Override
    int getColumnsForAccessibility() {
        return mNumColumns;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return GridView.class.getName();
    }

    public void setNumColumns(int numColumns) {
        if (numColumns != mRequestedNumColumns) {
            mRequestedNumColumns = numColumns;
            requestLayoutIfNecessary();
        }
    }

    public int getStretchMode() {
        return mStretchMode;
    }

    public void setStretchMode(int stretchMode) {
        if (stretchMode != mStretchMode) {
            mStretchMode = stretchMode;
            requestLayoutIfNecessary();
        }
    }

    private void requestLayoutIfNecessary() {
        if (getChildCount() > 0) {
            resetList();
            requestLayout();
            invalidate();
        }
    }

    @Override
    public void setSelection(int position) {
        if (mAdapter == null || mItemCount == 0) {
            return;
        }
        setSelectionFromTop(rowStart(Math.max(0, Math.min(position, mItemCount - 1))), 0);
        if (!isInTouchMode() && position >= 0 && position < mItemCount) {
            setSelectedPositionInt(position);
            setNextSelectedPositionInt(position);
        }
    }

    public void smoothScrollByOffset(int offset) {
        smoothScrollToPosition(mFirstPosition + offset);
    }
}
