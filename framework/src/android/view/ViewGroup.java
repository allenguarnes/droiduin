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

// Derived from AOSP frameworks/base/core/java/android/view/ViewGroup.java @ android-15.0.0_r36

package android.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.animation.Animation;
import android.view.animation.LayoutAnimationController;
import android.view.animation.Transformation;

import droiduin.view.AttachInfo;
import droiduin.view.TouchTrace;

/**
 * A view that contains other views. Child management, measure helpers
 * ({@link #getChildMeasureSpec} ported exactly), drawing with child translation and clip to
 * padding, touch dispatch with interception and touch targets, hover dispatch with hover
 * targets and generic pointer events to the child under the pointer (ported from AOSP), plus
 * focus and key routing. There are no layout transitions, animations or custom drawing
 * order; children draw and receive touches in index order.
 */
public abstract class ViewGroup extends android.view.View implements android.view.ViewManager, android.view.ViewParent {
    public static final int FOCUS_AFTER_DESCENDANTS = 262144;
    public static final int FOCUS_BEFORE_DESCENDANTS = 131072;
    public static final int FOCUS_BLOCK_DESCENDANTS = 393216;
    public static final int LAYOUT_MODE_CLIP_BOUNDS = 0;
    public static final int LAYOUT_MODE_OPTICAL_BOUNDS = 1;
    @Deprecated public static final int PERSISTENT_ALL_CACHES = 3;
    @Deprecated public static final int PERSISTENT_ANIMATION_CACHE = 1;
    @Deprecated public static final int PERSISTENT_NO_CACHE = 0;
    @Deprecated public static final int PERSISTENT_SCROLLING_CACHE = 2;
    private static final int FLAG_CLIP_CHILDREN = 0x1;
    private static final int FLAG_CLIP_TO_PADDING = 0x2;
    private static final int FLAG_RUN_ANIMATION = 0x8;
    private static final int FLAG_ANIMATION_DONE = 0x10;
    private static final int FLAG_NOTIFY_ANIMATION_LISTENER = 0x200;
    private static final int FLAG_USE_CHILD_DRAWING_ORDER = 0x400;
    // Stored only (AOSP): drawing caches are unused since API 28.
    private static final int FLAG_ANIMATION_CACHE = 0x40;
    private static final int FLAG_ALWAYS_DRAWN_WITH_CACHE = 0x4000;
    private static final int FLAG_CHILDREN_DRAWN_WITH_CACHE = 0x8000;
    /** Children are drawn with {@link #getChildStaticTransformation} (AOSP, hidden). */
    static final int FLAG_SUPPORT_STATIC_TRANSFORMATIONS = 0x800;
    /** The axes of the nested scroll this group accepted (AOSP). */
    private int mNestedScrollAxes;
    // Reused by buildOrderedChildList.
    private java.util.ArrayList<View> mPreSortedChildren;
    private static final int FLAG_PADDING_NOT_NULL = 0x20;
    private static final int FLAG_ADD_STATES_FROM_CHILDREN = 0x2000;
    private static final int FLAG_MASK_FOCUSABILITY = 0x60000;
    private static final int FLAG_DISALLOW_INTERCEPT = 0x80000;
    private static final int FLAG_SPLIT_MOTION_EVENTS = 0x200000;
    // Set while this group's own attach callbacks run: a child they add is attached by the
    // dispatch that follows, not by addView too (AOSP).
    private static final int FLAG_PREVENT_DISPATCH_ATTACHED_TO_WINDOW = 0x400000;
    private static final int FLAG_TOUCHSCREEN_BLOCKS_FOCUS = 0x4000000;
    private static final int FLAG_LAYOUT_SUPPRESSED = 0x40000000;
    protected static final int CLIP_TO_PADDING_MASK = FLAG_CLIP_TO_PADDING | FLAG_PADDING_NOT_NULL;
    private static final int ARRAY_INITIAL_CAPACITY = 12;
    private static final int ARRAY_CAPACITY_INCREMENT = 12;

    private static final int[] LAYOUT_ATTRS = {
        android.R.attr.layout_width,
        android.R.attr.layout_height,
    };
    private static final int[] GROUP_ATTRS = {
        android.R.attr.clipChildren,
        android.R.attr.clipToPadding,
        android.R.attr.addStatesFromChildren,
        android.R.attr.descendantFocusability,
        android.R.attr.splitMotionEvents,
        android.R.attr.layoutAnimation,
        android.R.attr.animateLayoutChanges,
    };
    private static final int[] DESCENDANT_FOCUSABILITY_FLAGS = {
        FOCUS_BEFORE_DESCENDANTS, FOCUS_AFTER_DESCENDANTS, FOCUS_BLOCK_DESCENDANTS
    };

    int mGroupFlags;
    private int mPersistentDrawingCache = PERSISTENT_SCROLLING_CACHE;
    private View[] mChildren = new View[ARRAY_INITIAL_CAPACITY];
    private int mChildrenCount;
    /** Children that have transient state ({@link #childHasTransientStateChanged}). */
    private int mChildCountWithTransientState;
    private View mFocused;
    private OnHierarchyChangeListener mOnHierarchyChangeListener;
    /** First touch target in the linked list of touch targets. */
    private TouchTarget mFirstTouchTarget;
    /** First hover target in the linked list of hover targets. */
    private HoverTarget mFirstHoverTarget;
    /** Whether this view group itself is hovered (none of its children takes the hover). */
    private boolean mHoveredSelf;
    private int mLayoutMode = LAYOUT_MODE_CLIP_BOUNDS;
    private boolean mLayoutCalledWhileSuppressed;
    /** Reused for every child's view animation step (AOSP). */
    private Transformation mChildTransformation;
    /** Removed children still drawn while their view animation runs. */
    private java.util.ArrayList<View> mDisappearingChildren;
    /** Views kept drawn after removal while a LayoutTransition runs (AOSP). */
    private java.util.ArrayList<View> mTransitioningViews;
    /** Transitioning views hidden rather than removed: kept attached at the end (AOSP). */
    private java.util.ArrayList<View> mVisibilityChangingChildren;
    private LayoutAnimationController mLayoutAnimationController;
    private Boolean mTransitionGroup;
    private Animation.AnimationListener mAnimationListener;

    public ViewGroup(android.content.Context context) {
        this(context, null);
    }

    public ViewGroup(android.content.Context context, android.util.AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ViewGroup(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public ViewGroup(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initViewGroup();
        final TypedArray a = context.obtainStyledAttributes(attrs, GROUP_ATTRS, defStyleAttr,
                defStyleRes);
        final int n = a.getIndexCount();
        for (int i = 0; i < n; i++) {
            int attr = a.getIndex(i);
            switch (attr) {
                case 0:
                    setClipChildren(a.getBoolean(attr, true));
                    break;
                case 1:
                    setClipToPadding(a.getBoolean(attr, true));
                    break;
                case 2:
                    setAddStatesFromChildren(a.getBoolean(attr, false));
                    break;
                case 3:
                    setDescendantFocusability(DESCENDANT_FOCUSABILITY_FLAGS[a.getInt(attr, 0)]);
                    break;
                case 4:
                    setMotionEventSplittingEnabled(a.getBoolean(attr, false));
                    break;
                case 5: {
                    final int id = a.getResourceId(attr, -1);
                    if (id > 0) {
                        setLayoutAnimation(
                                android.view.animation.AnimationUtils.loadLayoutAnimation(
                                        context, id));
                    }
                    break;
                }
                case 6:
                    if (a.getBoolean(attr, false)) {
                        setLayoutTransition(new android.animation.LayoutTransition());
                    }
                    break;
                default:
                    break;
            }
        }
        a.recycle();
    }

    private void initViewGroup() {
        // ViewGroup doesn't draw by default. The flag itself, as AOSP's setFlags: a subclass's
        // setWillNotDraw override would run before its own constructor (Chromium's
        // CompositorView reads a field it has not set yet).
        mViewFlags |= F_WILL_NOT_DRAW;
        mGroupFlags |= FLAG_CLIP_CHILDREN;
        mGroupFlags |= FLAG_CLIP_TO_PADDING;
        mGroupFlags |= FLAG_ANIMATION_DONE;
        mGroupFlags |= FLAG_ANIMATION_CACHE;
        mGroupFlags |= FLAG_ALWAYS_DRAWN_WITH_CACHE;
        mGroupFlags |= FOCUS_BEFORE_DESCENDANTS;
        mGroupFlags |= FLAG_SPLIT_MOTION_EVENTS;
    }

    // ---------------------------------------------------------------------------------------
    // Children

    public int getChildCount() {
        return mChildrenCount;
    }

    public android.view.View getChildAt(int index) {
        if (index < 0 || index >= mChildrenCount) {
            return null;
        }
        return mChildren[index];
    }

    public int indexOfChild(android.view.View child) {
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            if (children[i] == child) {
                return i;
            }
        }
        return -1;
    }

    public void addView(android.view.View child) {
        addView(child, -1);
    }

    public void addView(android.view.View child, int index) {
        if (child == null) {
            throw new IllegalArgumentException("Cannot add a null child view to a ViewGroup");
        }
        LayoutParams params = child.getLayoutParams();
        if (params == null) {
            params = generateDefaultLayoutParams();
            if (params == null) {
                throw new IllegalArgumentException(
                        "generateDefaultLayoutParams() cannot return null");
            }
        }
        addView(child, index, params);
    }

    public void addView(android.view.View child, int width, int height) {
        final LayoutParams params = generateDefaultLayoutParams();
        params.width = width;
        params.height = height;
        addView(child, -1, params);
    }

    public void addView(android.view.View child, android.view.ViewGroup.LayoutParams params) {
        addView(child, -1, params);
    }

    public void addView(android.view.View child, int index, android.view.ViewGroup.LayoutParams params) {
        if (child == null) {
            throw new IllegalArgumentException("Cannot add a null child view to a ViewGroup");
        }
        // addViewInner() will call child.requestLayout() when setting the new LayoutParams,
        // therefore, we call requestLayout() on ourselves before, so that the child's request
        // will be blocked at our level.
        requestLayout();
        invalidateInternal();
        addViewInner(child, index, params, false);
    }

    public void updateViewLayout(android.view.View view, android.view.ViewGroup.LayoutParams params) {
        if (!checkLayoutParams(params)) {
            throw new IllegalArgumentException("Invalid LayoutParams supplied to " + this);
        }
        if (view.mParent != this) {
            throw new IllegalArgumentException("Given view not a child of " + this);
        }
        view.setLayoutParams(params);
    }

    protected boolean addViewInLayout(android.view.View child, int index, android.view.ViewGroup.LayoutParams params) {
        return addViewInLayout(child, index, params, false);
    }

    protected boolean addViewInLayout(android.view.View child, int index, android.view.ViewGroup.LayoutParams params, boolean preventRequestLayout) {
        if (child == null) {
            throw new IllegalArgumentException("Cannot add a null child view to a ViewGroup");
        }
        child.mParent = null;
        addViewInner(child, index, params, preventRequestLayout);
        return true;
    }

    private void addViewInner(View child, int index, LayoutParams params,
            boolean preventRequestLayout) {
        if (mTransition != null) {
            // Don't prevent other add transitions from completing, but cancel remove
            // transitions to let them complete the process before we add to the container
            mTransition.cancel(android.animation.LayoutTransition.DISAPPEARING);
        }
        if (child.getParent() != null) {
            throw new IllegalStateException("The specified child already has a parent. "
                    + "You must call removeView() on the child's parent first.");
        }
        if (mTransition != null) {
            mTransition.addChild(this, child);
        }
        if (!checkLayoutParams(params)) {
            params = generateLayoutParams(params);
        }
        if (preventRequestLayout) {
            child.mLayoutParams = params;
            child.resolveLayoutParams();
        } else {
            child.setLayoutParams(params);
        }
        if (index < 0) {
            index = mChildrenCount;
        }
        addInArray(child, index);
        // Tell our children.
        if (preventRequestLayout) {
            child.assignParent(this);
        } else {
            child.mParent = this;
        }
        if (child.hasFocus()) {
            requestChildFocus(child, child.findFocus());
        }
        AttachInfo ai = mAttachInfo;
        if (ai != null && (mGroupFlags & FLAG_PREVENT_DISPATCH_ATTACHED_TO_WINDOW) == 0) {
            child.dispatchAttachedToWindow(ai, getVisibility());
        }
        dispatchViewAdded(child);
        // Last, as AOSP: a child may answer by replacing itself in this group (lazy stubs do).
        if (child.hasTransientState()) {
            childHasTransientStateChanged(child, true);
        }
    }

    private void addInArray(View child, int index) {
        // Every way children come and go passes here or clears the array: the group records
        // again when next drawn (attachViewToParent alone invalidates nothing).
        mPrivateFlags |= PFLAG_INVALIDATED;
        View[] children = mChildren;
        final int count = mChildrenCount;
        final int size = children.length;
        if (index == count) {
            if (size == count) {
                mChildren = new View[size + ARRAY_CAPACITY_INCREMENT];
                System.arraycopy(children, 0, mChildren, 0, size);
                children = mChildren;
            }
            children[mChildrenCount++] = child;
        } else if (index < count) {
            if (size == count) {
                mChildren = new View[size + ARRAY_CAPACITY_INCREMENT];
                System.arraycopy(children, 0, mChildren, 0, index);
                System.arraycopy(children, index, mChildren, index + 1, count - index);
                children = mChildren;
            } else {
                System.arraycopy(children, index, children, index + 1, count - index);
            }
            children[index] = child;
            mChildrenCount++;
        } else {
            throw new IndexOutOfBoundsException("index=" + index + " count=" + count);
        }
    }

    private void removeFromArray(int start, int count) {
        final View[] children = mChildren;
        final int childrenCount = mChildrenCount;
        start = Math.max(0, start);
        final int end = Math.min(childrenCount, start + count);
        if (start == end) {
            return;
        }
        mPrivateFlags |= PFLAG_INVALIDATED;
        // A transitioning view keeps its parent until endViewTransition (AOSP).
        if (end == childrenCount) {
            for (int i = start; i < end; i++) {
                if (!isViewTransitioning(children[i])) {
                    children[i].mParent = null;
                }
                children[i] = null;
            }
        } else {
            for (int i = start; i < end; i++) {
                if (!isViewTransitioning(children[i])) {
                    children[i].mParent = null;
                }
            }
            System.arraycopy(children, end, children, start, childrenCount - end);
            for (int i = childrenCount - (end - start); i < childrenCount; i++) {
                children[i] = null;
            }
        }
        mChildrenCount -= (end - start);
    }

    private void dispatchViewAdded(View child) {
        onViewAdded(child);
        if (mOnHierarchyChangeListener != null) {
            mOnHierarchyChangeListener.onChildViewAdded(this, child);
        }
    }

    private void dispatchViewRemoved(View child) {
        onViewRemoved(child);
        if (mOnHierarchyChangeListener != null) {
            mOnHierarchyChangeListener.onChildViewRemoved(this, child);
        }
    }

    public void onViewAdded(android.view.View child) {
    }

    public void onViewRemoved(android.view.View child) {
    }

    public void setOnHierarchyChangeListener(android.view.ViewGroup.OnHierarchyChangeListener listener) {
        mOnHierarchyChangeListener = listener;
    }

    public void removeView(android.view.View view) {
        if (removeViewInternal(view)) {
            requestLayout();
            invalidateInternal();
        }
    }

    public void removeViewInLayout(android.view.View view) {
        removeViewInternal(view);
    }

    public void removeViewsInLayout(int start, int count) {
        removeViewsInternal(start, count);
    }

    public void removeViewAt(int index) {
        removeViewInternal(index, getChildAt(index));
        requestLayout();
        invalidateInternal();
    }

    public void removeViews(int start, int count) {
        removeViewsInternal(start, count);
        requestLayout();
        invalidateInternal();
    }

    private boolean removeViewInternal(View view) {
        final int index = indexOfChild(view);
        if (index >= 0) {
            removeViewInternal(index, view);
            return true;
        }
        return false;
    }

    private void removeViewInternal(int index, View view) {
        if (mTransition != null) {
            mTransition.removeChild(this, view);
        }
        boolean clearChildFocus = false;
        if (view == mFocused) {
            view.unFocus(null);
            clearChildFocus = true;
        }
        cancelTouchTarget(view);
        cancelHoverTarget(view);
        if (view.getAnimation() != null || isViewTransitioning(view)) {
            addDisappearingView(view);
        } else if (view.mAttachInfo != null) {
            view.dispatchDetachedFromWindow();
        }
        if (view.hasTransientState()) {
            childHasTransientStateChanged(view, false);
        }
        removeFromArray(index, 1);
        if (clearChildFocus) {
            clearChildFocus(view);
        }
        dispatchViewRemoved(view);
    }

    private void removeViewsInternal(int start, int count) {
        final int end = start + count;
        if (start < 0 || count < 0 || end > mChildrenCount) {
            throw new IndexOutOfBoundsException();
        }
        final View focused = mFocused;
        final boolean detach = mAttachInfo != null;
        boolean clearChildFocus = false;
        final View[] children = mChildren;
        for (int i = start; i < end; i++) {
            final View view = children[i];
            if (mTransition != null) {
                mTransition.removeChild(this, view);
            }
            if (view == focused) {
                view.unFocus(null);
                clearChildFocus = true;
            }
            cancelTouchTarget(view);
            cancelHoverTarget(view);
            if (view.getAnimation() != null || isViewTransitioning(view)) {
                addDisappearingView(view);
            } else if (detach) {
                view.dispatchDetachedFromWindow();
            }
            if (view.hasTransientState()) {
                childHasTransientStateChanged(view, false);
            }
            dispatchViewRemoved(view);
        }
        removeFromArray(start, count);
        if (clearChildFocus) {
            clearChildFocus(focused);
        }
    }

    public void removeAllViews() {
        removeAllViewsInLayout();
        requestLayout();
        invalidateInternal();
    }

    public void removeAllViewsInLayout() {
        final int count = mChildrenCount;
        if (count <= 0) {
            return;
        }
        final View[] children = mChildren;
        mChildrenCount = 0;
        mPrivateFlags |= PFLAG_INVALIDATED;
        final View focused = mFocused;
        final boolean detach = mAttachInfo != null;
        boolean clearChildFocus = false;
        for (int i = count - 1; i >= 0; i--) {
            final View view = children[i];
            if (mTransition != null) {
                mTransition.removeChild(this, view);
            }
            if (view == focused) {
                view.unFocus(null);
                clearChildFocus = true;
            }
            cancelTouchTarget(view);
            cancelHoverTarget(view);
            if (view.getAnimation() != null || isViewTransitioning(view)) {
                addDisappearingView(view);
            } else if (detach) {
                view.dispatchDetachedFromWindow();
            }
            if (view.hasTransientState()) {
                childHasTransientStateChanged(view, false);
            }
            dispatchViewRemoved(view);
            view.mParent = null;
            children[i] = null;
        }
        if (clearChildFocus) {
            clearChildFocus(focused);
        }
    }

    protected void removeDetachedView(android.view.View child, boolean animate) {
        if (mTransition != null) {
            mTransition.removeChild(this, child);
        }
        if (child == mFocused) {
            child.clearFocus();
        }
        cancelTouchTarget(child);
        if ((animate && child.getAnimation() != null) || isViewTransitioning(child)) {
            addDisappearingView(child);
        } else if (child.mAttachInfo != null) {
            child.dispatchDetachedFromWindow();
        }
        if (child.hasTransientState()) {
            childHasTransientStateChanged(child, false);
        }
        dispatchViewRemoved(child);
    }

    protected void attachViewToParent(android.view.View child, int index, android.view.ViewGroup.LayoutParams params) {
        child.mLayoutParams = params;
        child.resolveLayoutParams();
        if (index < 0) {
            index = mChildrenCount;
        }
        addInArray(child, index);
        child.mParent = this;
        // AOSP: the child records again where it is attached.
        child.mPrivateFlags = (child.mPrivateFlags & ~PFLAG_DIRTY_MASK
                & ~PFLAG_DRAWING_CACHE_VALID) | PFLAG_DRAWN | PFLAG_INVALIDATED;
        if (child.hasFocus()) {
            requestChildFocus(child, child.findFocus());
        }
    }

    protected void detachViewFromParent(android.view.View child) {
        removeFromArray(indexOfChild(child), 1);
    }

    protected void detachViewFromParent(int index) {
        removeFromArray(index, 1);
    }

    protected void detachViewsFromParent(int start, int count) {
        removeFromArray(start, count);
    }

    protected void detachAllViewsFromParent() {
        final int count = mChildrenCount;
        if (count <= 0) {
            return;
        }
        final View[] children = mChildren;
        mChildrenCount = 0;
        mPrivateFlags |= PFLAG_INVALIDATED;
        for (int i = count - 1; i >= 0; i--) {
            children[i].mParent = null;
            children[i] = null;
        }
    }

    public void bringChildToFront(android.view.View child) {
        final int index = indexOfChild(child);
        if (index >= 0) {
            removeFromArray(index, 1);
            addInArray(child, mChildrenCount);
            child.mParent = this;
            requestLayout();
            invalidate();
        }
    }

    @Override
    @droiduin.Internal
    @SuppressWarnings("unchecked")
    protected <T extends View> T findViewTraversal(int id) {
        if (id == mID) {
            return (T) this;
        }
        final View[] where = mChildren;
        final int len = mChildrenCount;
        for (int i = 0; i < len; i++) {
            View v = where[i];
            if ((v.mPrivateFlags & PFLAG_IS_ROOT_NAMESPACE) == 0) {
                v = v.findViewById(id);
                if (v != null) {
                    return (T) v;
                }
            }
        }
        return null;
    }

    @Override
    public void findViewsWithText(java.util.ArrayList<View> outViews, CharSequence text, int flags) {
        super.findViewsWithText(outViews, text, flags);
        final int childrenCount = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < childrenCount; i++) {
            View child = children[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE
                    && (child.mPrivateFlags & PFLAG_IS_ROOT_NAMESPACE) == 0) {
                child.findViewsWithText(outViews, text, flags);
            }
        }
    }

    @Override
    public void dispatchStartTemporaryDetach() {
        super.dispatchStartTemporaryDetach();
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            children[i].dispatchStartTemporaryDetach();
        }
    }

    @Override
    public void dispatchFinishTemporaryDetach() {
        super.dispatchFinishTemporaryDetach();
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            children[i].dispatchFinishTemporaryDetach();
        }
    }

    @Override
    @droiduin.Internal
    @SuppressWarnings("unchecked")
    protected <T extends View> T findViewWithTagTraversal(Object tag) {
        if (tag != null && tag.equals(getTag())) {
            return (T) this;
        }
        final View[] where = mChildren;
        final int len = mChildrenCount;
        for (int i = 0; i < len; i++) {
            View v = where[i];
            if ((v.mPrivateFlags & PFLAG_IS_ROOT_NAMESPACE) == 0) {
                v = v.findViewWithTag(tag);
                if (v != null) {
                    return (T) v;
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------
    // Layout params

    protected boolean checkLayoutParams(android.view.ViewGroup.LayoutParams p) {
        return p != null;
    }

    protected android.view.ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    public android.view.ViewGroup.LayoutParams generateLayoutParams(android.util.AttributeSet attrs) {
        return new LayoutParams(getContext(), attrs);
    }

    protected android.view.ViewGroup.LayoutParams generateLayoutParams(android.view.ViewGroup.LayoutParams p) {
        return p;
    }

    /** Called by a child's {@code setLayoutParams} (AOSP hidden API). */
    @droiduin.Internal
    protected void onSetLayoutParams(View child, LayoutParams layoutParams) {
        requestLayout();
    }

    // ---------------------------------------------------------------------------------------
    // Measure and layout

    protected void measureChildren(int widthMeasureSpec, int heightMeasureSpec) {
        final int size = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < size; ++i) {
            final View child = children[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) != GONE) {
                measureChild(child, widthMeasureSpec, heightMeasureSpec);
            }
        }
    }

    protected void measureChild(android.view.View child, int parentWidthMeasureSpec, int parentHeightMeasureSpec) {
        final LayoutParams lp = child.getLayoutParams();
        final int childWidthMeasureSpec = getChildMeasureSpec(parentWidthMeasureSpec,
                mPaddingLeft + mPaddingRight, lp.width);
        final int childHeightMeasureSpec = getChildMeasureSpec(parentHeightMeasureSpec,
                mPaddingTop + mPaddingBottom, lp.height);
        child.measure(childWidthMeasureSpec, childHeightMeasureSpec);
    }

    protected void measureChildWithMargins(android.view.View child, int parentWidthMeasureSpec, int widthUsed, int parentHeightMeasureSpec, int heightUsed) {
        final MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
        final int childWidthMeasureSpec = getChildMeasureSpec(parentWidthMeasureSpec,
                mPaddingLeft + mPaddingRight + lp.leftMargin + lp.rightMargin + widthUsed,
                lp.width);
        final int childHeightMeasureSpec = getChildMeasureSpec(parentHeightMeasureSpec,
                mPaddingTop + mPaddingBottom + lp.topMargin + lp.bottomMargin + heightUsed,
                lp.height);
        child.measure(childWidthMeasureSpec, childHeightMeasureSpec);
    }

    public static int getChildMeasureSpec(int spec, int padding, int childDimension) {
        int specMode = MeasureSpec.getMode(spec);
        int specSize = MeasureSpec.getSize(spec);

        int size = Math.max(0, specSize - padding);

        int resultSize = 0;
        int resultMode = 0;

        switch (specMode) {
        // Parent has imposed an exact size on us
        case MeasureSpec.EXACTLY:
            if (childDimension >= 0) {
                resultSize = childDimension;
                resultMode = MeasureSpec.EXACTLY;
            } else if (childDimension == LayoutParams.MATCH_PARENT) {
                // Child wants to be our size. So be it.
                resultSize = size;
                resultMode = MeasureSpec.EXACTLY;
            } else if (childDimension == LayoutParams.WRAP_CONTENT) {
                // Child wants to determine its own size. It can't be
                // bigger than us.
                resultSize = size;
                resultMode = MeasureSpec.AT_MOST;
            }
            break;

        // Parent has imposed a maximum size on us
        case MeasureSpec.AT_MOST:
            if (childDimension >= 0) {
                // Child wants a specific size... so be it
                resultSize = childDimension;
                resultMode = MeasureSpec.EXACTLY;
            } else if (childDimension == LayoutParams.MATCH_PARENT) {
                // Child wants to be our size, but our size is not fixed.
                // Constrain child to not be bigger than us.
                resultSize = size;
                resultMode = MeasureSpec.AT_MOST;
            } else if (childDimension == LayoutParams.WRAP_CONTENT) {
                // Child wants to determine its own size. It can't be
                // bigger than us.
                resultSize = size;
                resultMode = MeasureSpec.AT_MOST;
            }
            break;

        // Parent asked to see how big we want to be
        case MeasureSpec.UNSPECIFIED:
            if (childDimension >= 0) {
                // Child wants a specific size... let them have it
                resultSize = childDimension;
                resultMode = MeasureSpec.EXACTLY;
            } else if (childDimension == LayoutParams.MATCH_PARENT) {
                // Child wants to be our size... find out how big it should
                // be (targetSdk >= M: the size is passed on, not zeroed).
                resultSize = size;
                resultMode = MeasureSpec.UNSPECIFIED;
            } else if (childDimension == LayoutParams.WRAP_CONTENT) {
                // Child wants to determine its own size.... find out how
                // big it should be
                resultSize = size;
                resultMode = MeasureSpec.UNSPECIFIED;
            }
            break;
        }
        return MeasureSpec.makeMeasureSpec(resultSize, resultMode);
    }

    @Override
    public final void layout(int l, int t, int r, int b) {
        if ((mGroupFlags & FLAG_LAYOUT_SUPPRESSED) == 0
                && (mTransition == null || !mTransition.isChangingLayout())) {
            if (mTransition != null) {
                mTransition.layoutChange(this);
            }
            super.layout(l, t, r, b);
        } else {
            // Record the fact that we noop'd it; request layout when transition finishes.
            mLayoutCalledWhileSuppressed = true;
        }
    }

    @Override
    protected abstract void onLayout(boolean changed, int l, int t, int r, int b);

    public void suppressLayout(boolean suppress) {
        if (suppress) {
            mGroupFlags |= FLAG_LAYOUT_SUPPRESSED;
        } else {
            mGroupFlags &= ~FLAG_LAYOUT_SUPPRESSED;
            if (mLayoutCalledWhileSuppressed) {
                requestLayout();
                mLayoutCalledWhileSuppressed = false;
            }
        }
    }

    public boolean isLayoutSuppressed() {
        return (mGroupFlags & FLAG_LAYOUT_SUPPRESSED) != 0;
    }

    // ---------------------------------------------------------------------------------------
    // Drawing

    @Override
    protected void dispatchDraw(android.graphics.Canvas canvas) {
        final int childrenCount = mChildrenCount;
        final View[] children = mChildren;
        if ((mGroupFlags & FLAG_RUN_ANIMATION) != 0 && canAnimate()) {
            startLayoutAnimationNow(children, childrenCount);
        }
        int clipSaveCount = 0;
        final boolean clipToPadding = (mGroupFlags & CLIP_TO_PADDING_MASK) == CLIP_TO_PADDING_MASK;
        if (clipToPadding) {
            clipSaveCount = canvas.save();
            canvas.clipRect(mScrollX + mPaddingLeft, mScrollY + mPaddingTop,
                    mScrollX + mRight - mLeft - mPaddingRight,
                    mScrollY + mBottom - mTop - mPaddingBottom);
        }
        // The children's animations are drawn now.
        mPrivateFlags &= ~PFLAG_DRAW_ANIMATION;
        final long drawingTime = getDrawingTime();
        // A reorder section: render nodes sort by Z at replay, casting their shadows, as
        // hwui's reorder barriers. Software drawing sorts here (AOSP).
        canvas.enableZ();
        final java.util.ArrayList<View> preorderedList = drawsWithRenderNode(canvas)
                ? null : buildOrderedChildList();
        final boolean customOrder = preorderedList == null && isChildrenDrawingOrderEnabled();
        for (int i = 0; i < childrenCount; i++) {
            final int childIndex = getAndVerifyPreorderedIndex(childrenCount, i, customOrder);
            final View child = getAndVerifyPreorderedView(preorderedList, children, childIndex);
            // A hidden child still draws while its view animation runs (AOSP).
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE
                    || child.getAnimation() != null) {
                drawChild(canvas, child, drawingTime);
            }
        }
        if (preorderedList != null) {
            preorderedList.clear();
        }
        final java.util.ArrayList<View> disappearing = mDisappearingChildren;
        if (disappearing != null) {
            // Backwards: drawing a child that finishes removes it from the list.
            for (int i = disappearing.size() - 1; i >= 0; i--) {
                drawChild(canvas, disappearing.get(i), drawingTime);
            }
        }
        canvas.disableZ();
        if (clipToPadding) {
            canvas.restoreToCount(clipSaveCount);
        }
        if ((mGroupFlags & (FLAG_ANIMATION_DONE | FLAG_NOTIFY_ANIMATION_LISTENER)) == 0
                && mLayoutAnimationController.isDone()) {
            // AOSP notifies after the next frame: drawChild invalidates once more at the end.
            mGroupFlags |= FLAG_NOTIFY_ANIMATION_LISTENER;
            post(this::notifyAnimationListener);
        }
    }

    /**
     * AOSP: brings the render nodes of the children drawn (and the overlay's, and those
     * animating out) up to date without recording this group again.
     */
    @Override
    void dispatchGetDisplayList() {
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            final View child = children[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE || child.getAnimation() != null) {
                recreateChildDisplayList(child);
            }
        }
        if (mOverlay != null) {
            recreateChildDisplayList(mOverlay.getOverlayView());
        }
        final java.util.ArrayList<View> disappearing = mDisappearingChildren;
        if (disappearing != null) {
            for (int i = 0, n = disappearing.size(); i < n; i++) {
                recreateChildDisplayList(disappearing.get(i));
            }
        }
    }

    private static void recreateChildDisplayList(View child) {
        child.mRecreateDisplayList = (child.mPrivateFlags & PFLAG_INVALIDATED) != 0;
        child.mPrivateFlags &= ~PFLAG_INVALIDATED;
        child.updateDisplayListIfDirty();
        child.mRecreateDisplayList = false;
    }

    /** Binds the layout animation to the visible children and starts it (AOSP dispatchDraw). */
    private void startLayoutAnimationNow(View[] children, int count) {
        for (int i = 0; i < count; i++) {
            final View child = children[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE) {
                attachLayoutAnimationParameters(child, child.getLayoutParams(), i, count);
                child.setAnimation(mLayoutAnimationController.getAnimationForView(child));
            }
        }
        final LayoutAnimationController controller = mLayoutAnimationController;
        controller.start();
        mGroupFlags &= ~(FLAG_RUN_ANIMATION | FLAG_ANIMATION_DONE);
        if (mAnimationListener != null) {
            mAnimationListener.onAnimationStart(controller.getAnimation());
        }
    }

    private void notifyAnimationListener() {
        mGroupFlags &= ~FLAG_NOTIFY_ANIMATION_LISTENER;
        mGroupFlags |= FLAG_ANIMATION_DONE;
        if (mAnimationListener != null) {
            final Animation.AnimationListener listener = mAnimationListener;
            final Animation animation = mLayoutAnimationController.getAnimation();
            post(() -> listener.onAnimationEnd(animation));
        }
        invalidateInternal();
    }

    /** The transformation every child's view animation step writes into (AOSP). */
    final Transformation getChildTransformation() {
        if (mChildTransformation == null) {
            mChildTransformation = new Transformation();
        }
        return mChildTransformation;
    }

    /**
     * Ends {@code view}'s animation after its last frame (AOSP): detaches it if it was a
     * disappearing child, clears the animation unless it fills after, and calls
     * {@link View#onAnimationEnd}.
     */
    void finishAnimatingView(View view, Animation animation) {
        final java.util.ArrayList<View> disappearing = mDisappearingChildren;
        if (disappearing != null && disappearing.remove(view)) {
            if (view.mAttachInfo != null) {
                view.dispatchDetachedFromWindow();
            }
            view.clearAnimation();
            invalidateInternal();
        }
        if (animation != null && !animation.getFillAfter()) {
            view.clearAnimation();
        }
        if ((view.mPrivateFlags & PFLAG_ANIMATION_STARTED) != 0) {
            view.onAnimationEnd();
            view.mPrivateFlags &= ~PFLAG_ANIMATION_STARTED;
            // Draw one more frame after the animation is done.
            invalidateInternal();
        }
    }

    private void addDisappearingView(View view) {
        if (mDisappearingChildren == null) {
            mDisappearingChildren = new java.util.ArrayList<>();
        }
        mDisappearingChildren.add(view);
    }

    /**
     * The children in drawing order: custom order if enabled, then stably sorted by Z
     * ({@link View#getZ}); null when no child has a Z (draw in index or custom order). The
     * list is reused; callers clear it when done (AOSP).
     */
    java.util.ArrayList<View> buildOrderedChildList() {
        final int childrenCount = mChildrenCount;
        if (childrenCount <= 1 || !hasChildWithZ()) {
            return null;
        }
        if (mPreSortedChildren == null) {
            mPreSortedChildren = new java.util.ArrayList<>(childrenCount);
        } else {
            // callers should clear, so clear shouldn't be necessary, but for safety...
            mPreSortedChildren.clear();
            mPreSortedChildren.ensureCapacity(childrenCount);
        }
        final boolean customOrder = isChildrenDrawingOrderEnabled();
        for (int i = 0; i < childrenCount; i++) {
            // add next child (in child order) to end of list
            final int childIndex = getAndVerifyPreorderedIndex(childrenCount, i, customOrder);
            final View nextChild = mChildren[childIndex];
            final float currentZ = nextChild.getZ();
            // insert ahead of any Views with greater Z
            int insertIndex = i;
            while (insertIndex > 0 && mPreSortedChildren.get(insertIndex - 1).getZ() > currentZ) {
                insertIndex--;
            }
            mPreSortedChildren.add(insertIndex, nextChild);
        }
        return mPreSortedChildren;
    }

    private boolean hasChildWithZ() {
        for (int i = 0; i < mChildrenCount; i++) {
            if (mChildren[i].getZ() != 0) {
                return true;
            }
        }
        return false;
    }

    private int getAndVerifyPreorderedIndex(int childrenCount, int i, boolean customOrder) {
        if (!customOrder) {
            return i;
        }
        final int childIndex = getChildDrawingOrder(childrenCount, i);
        if (childIndex >= childrenCount) {
            throw new IndexOutOfBoundsException("getChildDrawingOrder() returned invalid index "
                    + childIndex + " (child count is " + childrenCount + ")");
        }
        return childIndex;
    }

    private static View getAndVerifyPreorderedView(java.util.ArrayList<View> preorderedList,
            View[] children, int childIndex) {
        if (preorderedList == null) {
            return children[childIndex];
        }
        final View child = preorderedList.get(childIndex);
        if (child == null) {
            throw new RuntimeException("Invalid preorderedList contained null child at index "
                    + childIndex);
        }
        return child;
    }

    protected boolean drawChild(android.graphics.Canvas canvas, android.view.View child, long drawingTime) {
        return child.draw(canvas, this, drawingTime);
    }

    public boolean getClipChildren() {
        return ((mGroupFlags & FLAG_CLIP_CHILDREN) != 0);
    }

    public void setClipChildren(boolean clipChildren) {
        if (clipChildren != getClipChildren()) {
            setGroupFlag(FLAG_CLIP_CHILDREN, clipChildren);
            // AOSP: the children's nodes clip to their bounds as this group clips them.
            for (int i = 0; i < mChildrenCount; i++) {
                mChildren[i].mRenderNode.setClipToBounds(clipChildren);
            }
            invalidateInternal();
        }
    }

    public boolean getClipToPadding() {
        return (mGroupFlags & FLAG_CLIP_TO_PADDING) != 0;
    }

    /**
     * As AOSP (with its {@code scrollCaptureTargetZOrderFix}): this group first, then its visible
     * children in drawing order, each with the rect moved into its coordinates and clipped.
     */
    @Override
    public void dispatchScrollCaptureSearch(android.graphics.Rect localVisibleRect,
            android.graphics.Point windowOffset,
            java.util.function.Consumer<ScrollCaptureTarget> targets) {
        if (getVisibility() != View.VISIBLE) {
            return;
        }
        if (getClipToPadding() && !localVisibleRect.intersect(mPaddingLeft, mPaddingTop,
                (mRight - mLeft) - mPaddingRight, (mBottom - mTop) - mPaddingBottom)) {
            return;
        }
        super.dispatchScrollCaptureSearch(localVisibleRect, windowOffset, targets);
        final int childrenCount = mChildrenCount;
        if (childrenCount == 0
                || (getScrollCaptureHint() & SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS) != 0) {
            return;
        }
        final java.util.ArrayList<View> preorderedList = buildOrderedChildList();
        final boolean customOrder = preorderedList == null && isChildrenDrawingOrderEnabled();
        final View[] children = mChildren;
        final android.graphics.Rect tmpRect = new android.graphics.Rect();
        for (int i = 0; i < childrenCount; i++) {
            final int childIndex = getAndVerifyPreorderedIndex(childrenCount, i, customOrder);
            final View child = getAndVerifyPreorderedView(preorderedList, children, childIndex);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            tmpRect.set(localVisibleRect);
            final int dx = child.mLeft - mScrollX;
            final int dy = child.mTop - mScrollY;
            tmpRect.offset(-dx, -dy);
            final android.graphics.Point childWindowOffset =
                    new android.graphics.Point(windowOffset.x + dx, windowOffset.y + dy);
            if (!getClipChildren()
                    || tmpRect.intersect(0, 0, child.getWidth(), child.getHeight())) {
                child.dispatchScrollCaptureSearch(tmpRect, childWindowOffset, targets);
            }
        }
        if (preorderedList != null) {
            preorderedList.clear();
        }
    }

    public void setClipToPadding(boolean clipToPadding) {
        setGroupFlag(FLAG_CLIP_TO_PADDING, clipToPadding);
        invalidateInternal();
    }

    private void setGroupFlag(int flag, boolean value) {
        if (value) {
            mGroupFlags |= flag;
        } else {
            mGroupFlags &= ~flag;
        }
    }

    @Override
    @droiduin.Internal
    protected void internalSetPadding(int left, int top, int right, int bottom) {
        super.internalSetPadding(left, top, right, bottom);
        setGroupFlag(FLAG_PADDING_NOT_NULL,
                (mPaddingLeft | mPaddingTop | mPaddingRight | mPaddingBottom) != 0);
    }

    @Override
    void dispatchAttachedToWindow(AttachInfo info, int visibility) {
        if (!readyToAttach(info)) {
            return;
        }
        mGroupFlags |= FLAG_PREVENT_DISPATCH_ATTACHED_TO_WINDOW;
        super.dispatchAttachedToWindow(info, visibility);
        mGroupFlags &= ~FLAG_PREVENT_DISPATCH_ATTACHED_TO_WINDOW;
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            final View child = children[i];
            child.dispatchAttachedToWindow(info,
                    Math.max(visibility, child.mViewFlags & F_VISIBILITY_MASK));
        }
    }

    @Override
    public void dispatchWindowVisibilityChanged(int visibility) {
        super.dispatchWindowVisibilityChanged(visibility);
        final View[] children = mChildren;
        final int count = mChildrenCount;
        for (int i = 0; i < count; i++) {
            children[i].dispatchWindowVisibilityChanged(visibility);
        }
    }

    @Override
    boolean dispatchVisibilityAggregated(boolean isVisible) {
        isVisible = super.dispatchVisibilityAggregated(isVisible);
        final View[] children = mChildren;
        final int count = mChildrenCount;
        for (int i = 0; i < count; i++) {
            // Hidden children already know they can't be seen.
            if (children[i].getVisibility() == VISIBLE) {
                children[i].dispatchVisibilityAggregated(isVisible);
            }
        }
        return isVisible;
    }

    @Override
    public void jumpDrawablesToCurrentState() {
        super.jumpDrawablesToCurrentState();
        final View[] children = mChildren;
        final int count = mChildrenCount;
        for (int i = 0; i < count; i++) {
            children[i].jumpDrawablesToCurrentState();
        }
    }

    @Override
    void dispatchDetachedFromWindow() {
        cancelAndClearTouchTargets(null);
        exitHoverTargets();
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            children[i].dispatchDetachedFromWindow();
        }
        // Children removed while animating leave with the window too (AOSP).
        clearDisappearingChildren();
        super.dispatchDetachedFromWindow();
    }

    // ---------------------------------------------------------------------------------------
    // State propagation

    @Override
    protected void dispatchSetPressed(boolean pressed) {
        final View[] children = mChildren;
        final int count = mChildrenCount;
        for (int i = 0; i < count; i++) {
            final View child = children[i];
            // Children that are clickable on their own should not
            // show a pressed state when their parent view does.
            if (!pressed || (!child.isClickable() && !child.isLongClickable())) {
                child.setPressed(pressed);
            }
        }
    }

    public void dispatchSetSelected(boolean selected) {
        final View[] children = mChildren;
        final int count = mChildrenCount;
        for (int i = 0; i < count; i++) {
            children[i].setSelected(selected);
        }
    }

    public void dispatchSetActivated(boolean activated) {
        final View[] children = mChildren;
        final int count = mChildrenCount;
        for (int i = 0; i < count; i++) {
            children[i].setActivated(activated);
        }
    }

    public void childDrawableStateChanged(android.view.View child) {
        if ((mGroupFlags & FLAG_ADD_STATES_FROM_CHILDREN) != 0) {
            refreshDrawableState();
        }
    }

    public boolean addStatesFromChildren() {
        return (mGroupFlags & FLAG_ADD_STATES_FROM_CHILDREN) != 0;
    }

    public void setAddStatesFromChildren(boolean addsStates) {
        setGroupFlag(FLAG_ADD_STATES_FROM_CHILDREN, addsStates);
        refreshDrawableState();
    }

    @Override
    public void dispatchPointerCaptureChanged(boolean hasCapture) {
        super.dispatchPointerCaptureChanged(hasCapture);
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            children[i].dispatchPointerCaptureChanged(hasCapture);
        }
    }

    /** AOSP: the focused view gets captured events, as keys. */
    @Override
    public boolean dispatchCapturedPointerEvent(MotionEvent event) {
        if ((mPrivateFlags & (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS))
                == (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS)) {
            return super.dispatchCapturedPointerEvent(event);
        } else if (mFocused != null && (mFocused.mPrivateFlags & PFLAG_HAS_BOUNDS)
                == PFLAG_HAS_BOUNDS) {
            return mFocused.dispatchCapturedPointerEvent(event);
        }
        return false;
    }

    @Override
    public void dispatchWindowFocusChanged(boolean hasFocus) {
        super.dispatchWindowFocusChanged(hasFocus);
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            children[i].dispatchWindowFocusChanged(hasFocus);
        }
    }

    /** Called by a child whose visibility changed (AOSP hidden API). */
    @droiduin.Internal
    protected void onChildVisibilityChanged(View child, int oldVisibility, int newVisibility) {
        if (mTransition != null) {
            if (newVisibility == VISIBLE) {
                mTransition.showChild(this, child, oldVisibility);
            } else {
                mTransition.hideChild(this, child, newVisibility);
                if (isViewTransitioning(child)) {
                    // Only track this on disappearing views - appearing views are already visible
                    // and don't need special handling during drawChild()
                    if (mVisibilityChangingChildren == null) {
                        mVisibilityChangingChildren = new java.util.ArrayList<>();
                    }
                    mVisibilityChangingChildren.add(child);
                    addDisappearingView(child);
                }
            }
        }
    }

    public boolean shouldDelayChildPressedState() {
        return true;
    }

    // ---------------------------------------------------------------------------------------
    // Touch

    public boolean onInterceptTouchEvent(android.view.MotionEvent ev) {
        return false;
    }

    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        if (disallowIntercept == ((mGroupFlags & FLAG_DISALLOW_INTERCEPT) != 0)) {
            // We're already in this state, assume our ancestors are too
            return;
        }
        setGroupFlag(FLAG_DISALLOW_INTERCEPT, disallowIntercept);
        // Pass it up to our parent
        if (mParent != null) {
            mParent.requestDisallowInterceptTouchEvent(disallowIntercept);
        }
    }

    public boolean isMotionEventSplittingEnabled() {
        return (mGroupFlags & FLAG_SPLIT_MOTION_EVENTS) == FLAG_SPLIT_MOTION_EVENTS;
    }

    public void setMotionEventSplittingEnabled(boolean split) {
        setGroupFlag(FLAG_SPLIT_MOTION_EVENTS, split);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        boolean handled = false;
        if (onFilterTouchEventForSecurity(ev)) {
            final int action = ev.getAction();
            final int actionMasked = action & MotionEvent.ACTION_MASK;

            // Handle an initial down.
            if (actionMasked == MotionEvent.ACTION_DOWN) {
                // Throw away all previous state when starting a new touch gesture.
                // The framework may have dropped the up or cancel event for the previous
                // gesture due to an app switch, ANR, or some other state change.
                cancelAndClearTouchTargets(ev);
                resetTouchState();
            }

            // Check for interception.
            final boolean intercepted;
            if (actionMasked == MotionEvent.ACTION_DOWN || mFirstTouchTarget != null) {
                final boolean disallowIntercept = (mGroupFlags & FLAG_DISALLOW_INTERCEPT) != 0;
                if (!disallowIntercept) {
                    intercepted = onInterceptTouchEvent(ev);
                    ev.setAction(action); // restore action in case it was changed
                    if (TouchTrace.ON && intercepted) {
                        TouchTrace.intercepted(this);
                    }
                } else {
                    intercepted = false;
                }
            } else {
                // There are no touch targets and this action is not an initial down
                // so this view group continues to intercept touches.
                intercepted = true;
            }

            // Check for cancelation.
            final boolean canceled = resetCancelNextUpFlag(this)
                    || actionMasked == MotionEvent.ACTION_CANCEL;

            // Update list of touch targets for pointer down, if needed.
            final boolean isMouseEvent = ev.getSource() == InputDevice.SOURCE_MOUSE;
            final boolean split = (mGroupFlags & FLAG_SPLIT_MOTION_EVENTS) != 0
                    && !isMouseEvent;
            TouchTarget newTouchTarget = null;
            boolean alreadyDispatchedToNewTouchTarget = false;
            if (!canceled && !intercepted) {
                if (actionMasked == MotionEvent.ACTION_DOWN
                        || (split && actionMasked == MotionEvent.ACTION_POINTER_DOWN)
                        || actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                    final int actionIndex = ev.getActionIndex(); // always 0 for down
                    final int idBitsToAssign = split ? 1 << ev.getPointerId(actionIndex)
                            : TouchTarget.ALL_POINTER_IDS;

                    // Clean up earlier touch targets for this pointer id in case they
                    // have become out of sync.
                    removePointersFromTouchTargets(idBitsToAssign);

                    final int childrenCount = mChildrenCount;
                    if (newTouchTarget == null && childrenCount != 0) {
                        final float x = ev.getX(actionIndex);
                        final float y = ev.getY(actionIndex);
                        // Find a child that can receive the event.
                        // Scan children from front to back.
                        final java.util.ArrayList<View> preorderedList =
                                buildOrderedChildList();
                        final boolean customOrder = preorderedList == null
                                && isChildrenDrawingOrderEnabled();
                        final View[] children = mChildren;
                        for (int i = childrenCount - 1; i >= 0; i--) {
                            final int childIndex = getAndVerifyPreorderedIndex(
                                    childrenCount, i, customOrder);
                            final View child = getAndVerifyPreorderedView(
                                    preorderedList, children, childIndex);
                            if (!child.canReceivePointerEvents()
                                    || !isTransformedTouchPointInView(x, y, child, null)) {
                                continue;
                            }

                            newTouchTarget = getTouchTarget(child);
                            if (newTouchTarget != null) {
                                // Child is already receiving touch within its bounds.
                                // Give it the new pointer in addition to the ones it is
                                // handling.
                                newTouchTarget.pointerIdBits |= idBitsToAssign;
                                break;
                            }

                            resetCancelNextUpFlag(child);
                            if (dispatchTransformedTouchEvent(ev, false, child, idBitsToAssign)) {
                                // Child wants to receive touch within its bounds.
                                newTouchTarget = addTouchTarget(child, idBitsToAssign);
                                alreadyDispatchedToNewTouchTarget = true;
                                break;
                            }
                        }
                        if (preorderedList != null) {
                            preorderedList.clear();
                        }
                    }

                    if (newTouchTarget == null && mFirstTouchTarget != null) {
                        // Did not find a child to receive the event.
                        // Assign the pointer to the least recently added target.
                        newTouchTarget = mFirstTouchTarget;
                        while (newTouchTarget.next != null) {
                            newTouchTarget = newTouchTarget.next;
                        }
                        newTouchTarget.pointerIdBits |= idBitsToAssign;
                    }
                }
            }

            // Dispatch to touch targets.
            if (mFirstTouchTarget == null) {
                // No touch targets so treat this as an ordinary view.
                handled = dispatchTransformedTouchEvent(ev, canceled, null,
                        TouchTarget.ALL_POINTER_IDS);
            } else {
                // Dispatch to touch targets, excluding the new touch target if we already
                // dispatched to it.  Cancel touch targets if necessary.
                TouchTarget predecessor = null;
                TouchTarget target = mFirstTouchTarget;
                while (target != null) {
                    final TouchTarget next = target.next;
                    if (alreadyDispatchedToNewTouchTarget && target == newTouchTarget) {
                        handled = true;
                    } else {
                        final boolean cancelChild = resetCancelNextUpFlag(target.child)
                                || intercepted;
                        if (dispatchTransformedTouchEvent(ev, cancelChild,
                                target.child, target.pointerIdBits)) {
                            handled = true;
                        }
                        if (cancelChild) {
                            if (predecessor == null) {
                                mFirstTouchTarget = next;
                            } else {
                                predecessor.next = next;
                            }
                            target.recycle();
                            target = next;
                            continue;
                        }
                    }
                    predecessor = target;
                    target = next;
                }
            }

            // Update list of touch targets for pointer up or cancel, if needed.
            if (canceled
                    || actionMasked == MotionEvent.ACTION_UP
                    || actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                resetTouchState();
            } else if (split && actionMasked == MotionEvent.ACTION_POINTER_UP) {
                final int actionIndex = ev.getActionIndex();
                final int idBitsToRemove = 1 << ev.getPointerId(actionIndex);
                removePointersFromTouchTargets(idBitsToRemove);
            }
        }
        return handled;
    }

    /** Resets all touch state in preparation for a new cycle. */
    private void resetTouchState() {
        clearTouchTargets();
        resetCancelNextUpFlag(this);
        mGroupFlags &= ~FLAG_DISALLOW_INTERCEPT;
    }

    /** Resets the cancel next up flag; returns true if it was set. */
    private static boolean resetCancelNextUpFlag(View view) {
        if ((view.mPrivateFlags & PFLAG_CANCEL_NEXT_UP_EVENT) != 0) {
            view.mPrivateFlags &= ~PFLAG_CANCEL_NEXT_UP_EVENT;
            return true;
        }
        return false;
    }

    /** Clears all touch targets. */
    private void clearTouchTargets() {
        TouchTarget target = mFirstTouchTarget;
        if (target != null) {
            do {
                TouchTarget next = target.next;
                target.recycle();
                target = next;
            } while (target != null);
            mFirstTouchTarget = null;
        }
    }

    /** Cancels and clears all touch targets. */
    private void cancelAndClearTouchTargets(MotionEvent event) {
        if (mFirstTouchTarget != null) {
            boolean syntheticEvent = false;
            if (event == null) {
                final long now = SystemClock.uptimeMillis();
                event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0.0f, 0.0f, 0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                syntheticEvent = true;
            }
            for (TouchTarget target = mFirstTouchTarget; target != null; target = target.next) {
                resetCancelNextUpFlag(target.child);
                dispatchTransformedTouchEvent(event, true, target.child, target.pointerIdBits);
            }
            clearTouchTargets();
            if (syntheticEvent) {
                event.recycle();
            }
        }
    }

    /** The touch target for the specified child view, or null if not found. */
    private TouchTarget getTouchTarget(View child) {
        for (TouchTarget target = mFirstTouchTarget; target != null; target = target.next) {
            if (target.child == child) {
                return target;
            }
        }
        return null;
    }

    /** Adds a touch target for the specified child to the beginning of the list. */
    private TouchTarget addTouchTarget(View child, int pointerIdBits) {
        final TouchTarget target = TouchTarget.obtain(child, pointerIdBits);
        target.next = mFirstTouchTarget;
        mFirstTouchTarget = target;
        return target;
    }

    /** Removes the pointer ids from consideration. */
    private void removePointersFromTouchTargets(int pointerIdBits) {
        TouchTarget predecessor = null;
        TouchTarget target = mFirstTouchTarget;
        while (target != null) {
            final TouchTarget next = target.next;
            if ((target.pointerIdBits & pointerIdBits) != 0) {
                target.pointerIdBits &= ~pointerIdBits;
                if (target.pointerIdBits == 0) {
                    if (predecessor == null) {
                        mFirstTouchTarget = next;
                    } else {
                        predecessor.next = next;
                    }
                    target.recycle();
                    target = next;
                    continue;
                }
            }
            predecessor = target;
            target = next;
        }
    }

    private void cancelTouchTarget(View view) {
        TouchTarget predecessor = null;
        TouchTarget target = mFirstTouchTarget;
        while (target != null) {
            final TouchTarget next = target.next;
            if (target.child == view) {
                if (predecessor == null) {
                    mFirstTouchTarget = next;
                } else {
                    predecessor.next = next;
                }
                target.recycle();

                final long now = SystemClock.uptimeMillis();
                MotionEvent event = MotionEvent.obtain(now, now,
                        MotionEvent.ACTION_CANCEL, 0.0f, 0.0f, 0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                view.dispatchTouchEvent(event);
                event.recycle();
                return;
            }
            predecessor = target;
            target = next;
        }
    }

    // Lazily-created holder for point computations (as AOSP's mTempLocationF).
    private float[] mTempLocationF;

    private float[] getTempLocationF() {
        if (mTempLocationF == null) {
            mTempLocationF = new float[2];
        }
        return mTempLocationF;
    }

    /**
     * Hidden AOSP: whether a child contains the point {@code (x, y)} of this view's
     * coordinates once mapped into the child's (scroll, position and inverse matrix).
     */
    @droiduin.Internal
    protected boolean isTransformedTouchPointInView(float x, float y, View child,
            android.graphics.PointF outLocalPoint) {
        final float[] point = getTempLocationF();
        point[0] = x;
        point[1] = y;
        transformPointToViewLocal(point, child);
        final boolean isInView = child.pointInView(point[0], point[1]);
        if (isInView && outLocalPoint != null) {
            outLocalPoint.set(point[0], point[1]);
        }
        return isInView;
    }

    /**
     * Transforms a motion event into the coordinate space of a particular child view,
     * filters out irrelevant pointer ids, and overrides its action if necessary.
     * If child is null, assumes the MotionEvent will be sent to this ViewGroup instead.
     */
    private boolean dispatchTransformedTouchEvent(MotionEvent event, boolean cancel,
            View child, int desiredPointerIdBits) {
        final int oldAction = event.getAction();
        try {
            final boolean handled;

            // Canceling motions is a special case.  We don't need to perform any
            // transformations or filtering.  The important part is the action, not the
            // contents.
            if (cancel) {
                event.setAction(MotionEvent.ACTION_CANCEL);
            }

            // Calculate the number of pointers to deliver.
            final int oldPointerIdBits = event.getPointerIdBits();
            int newPointerIdBits = oldPointerIdBits & desiredPointerIdBits;

            // If for some reason we ended up in an inconsistent state where it looks like we
            // might produce a motion event with no pointers in it, then drop the event.
            if (newPointerIdBits == 0) {
                if (event.getAction() != MotionEvent.ACTION_CANCEL) {
                    return false;
                } else {
                    // Cancel all pointers.
                    newPointerIdBits = oldPointerIdBits;
                }
            }

            // If the number of pointers is the same and we don't need to perform any fancy
            // irreversible transformations, then we can reuse the motion event for this
            // dispatch as long as we are careful to revert any changes we make.
            final MotionEvent transformedEvent;
            if (newPointerIdBits == oldPointerIdBits) {
                if (child == null || child.hasIdentityMatrix()) {
                    if (child == null) {
                        handled = super.dispatchTouchEvent(event);
                    } else {
                        final float offsetX = mScrollX - child.mLeft;
                        final float offsetY = mScrollY - child.mTop;
                        event.offsetLocation(offsetX, offsetY);

                        handled = child.dispatchTouchEvent(event);

                        event.offsetLocation(-offsetX, -offsetY);
                    }
                    if (TouchTrace.ON && handled && !cancel) {
                        TouchTrace.handled(child != null ? child : this);
                    }
                    return handled;
                }
                transformedEvent = MotionEvent.obtain(event);
            } else {
                transformedEvent = event.split(newPointerIdBits);
            }

            // Perform any necessary transformations and dispatch.
            if (child == null) {
                handled = super.dispatchTouchEvent(transformedEvent);
            } else {
                final float offsetX = mScrollX - child.mLeft;
                final float offsetY = mScrollY - child.mTop;
                transformedEvent.offsetLocation(offsetX, offsetY);
                if (!child.hasIdentityMatrix()) {
                    transformedEvent.transform(child.getInverseMatrix());
                }

                handled = child.dispatchTouchEvent(transformedEvent);
            }

            // Done.
            transformedEvent.recycle();
            if (TouchTrace.ON && handled && !cancel) {
                TouchTrace.handled(child != null ? child : this);
            }
            return handled;

        } finally {
            event.setAction(oldAction);
        }
    }

    /* Describes a touched view and the ids of the pointers that it has captured. */
    private static final class TouchTarget {
        private static final int MAX_RECYCLED = 32;
        private static final Object sRecycleLock = new Object[0];
        private static TouchTarget sRecycleBin;
        private static int sRecycledCount;

        static final int ALL_POINTER_IDS = -1; // all ones

        // The touched child view.
        View child;

        // The combined bit mask of pointer ids for all pointers captured by the target.
        int pointerIdBits;

        // The next target in the target list.
        TouchTarget next;

        private TouchTarget() {
        }

        static TouchTarget obtain(View child, int pointerIdBits) {
            if (child == null) {
                throw new IllegalArgumentException("child must be non-null");
            }
            final TouchTarget target;
            synchronized (sRecycleLock) {
                if (sRecycleBin == null) {
                    target = new TouchTarget();
                } else {
                    target = sRecycleBin;
                    sRecycleBin = target.next;
                    sRecycledCount--;
                    target.next = null;
                }
            }
            target.child = child;
            target.pointerIdBits = pointerIdBits;
            return target;
        }

        void recycle() {
            if (child == null) {
                throw new IllegalStateException("already recycled once");
            }
            synchronized (sRecycleLock) {
                if (sRecycledCount < MAX_RECYCLED) {
                    next = sRecycleBin;
                    sRecycleBin = this;
                    sRecycledCount += 1;
                } else {
                    next = null;
                }
                child = null;
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Hover and generic pointer events

    @Override
    protected boolean dispatchHoverEvent(MotionEvent event) {
        final int action = event.getAction();

        // First check whether the view group wants to intercept the hover event.
        final boolean interceptHover = onInterceptHoverEvent(event);
        event.setAction(action); // restore action in case it was changed

        boolean handled = false;

        // Send events to the hovered children and build a new list of hover targets until
        // one is found that handles the event.
        HoverTarget firstOldHoverTarget = mFirstHoverTarget;
        mFirstHoverTarget = null;
        if (!interceptHover && action != MotionEvent.ACTION_HOVER_EXIT) {
            final float x = event.getX(0);
            final float y = event.getY(0);
            final int childrenCount = mChildrenCount;
            if (childrenCount != 0) {
                final java.util.ArrayList<View> preorderedList = buildOrderedChildList();
                final boolean customOrder = preorderedList == null
                        && isChildrenDrawingOrderEnabled();
                final View[] children = mChildren;
                HoverTarget lastHoverTarget = null;
                for (int i = childrenCount - 1; i >= 0; i--) {
                    final int childIndex = getAndVerifyPreorderedIndex(childrenCount, i,
                            customOrder);
                    final View child = getAndVerifyPreorderedView(preorderedList, children,
                            childIndex);
                    if (!child.canReceivePointerEvents()
                            || !isTransformedTouchPointInView(x, y, child, null)) {
                        continue;
                    }

                    // Obtain a hover target for this child.  Dequeue it from the
                    // old hover target list if the child was previously hovered.
                    HoverTarget hoverTarget = firstOldHoverTarget;
                    final boolean wasHovered;
                    for (HoverTarget predecessor = null; ;) {
                        if (hoverTarget == null) {
                            hoverTarget = HoverTarget.obtain(child);
                            wasHovered = false;
                            break;
                        }

                        if (hoverTarget.child == child) {
                            if (predecessor != null) {
                                predecessor.next = hoverTarget.next;
                            } else {
                                firstOldHoverTarget = hoverTarget.next;
                            }
                            hoverTarget.next = null;
                            wasHovered = true;
                            break;
                        }

                        predecessor = hoverTarget;
                        hoverTarget = hoverTarget.next;
                    }

                    // Enqueue the hover target onto the new hover target list.
                    if (lastHoverTarget != null) {
                        lastHoverTarget.next = hoverTarget;
                    } else {
                        mFirstHoverTarget = hoverTarget;
                    }
                    lastHoverTarget = hoverTarget;

                    // Dispatch the event to the child.
                    if (action == MotionEvent.ACTION_HOVER_ENTER) {
                        if (!wasHovered) {
                            // Send the enter as is.
                            handled |= dispatchTransformedGenericPointerEvent(
                                    event, child); // enter
                        }
                    } else if (action == MotionEvent.ACTION_HOVER_MOVE) {
                        if (!wasHovered) {
                            // Synthesize an enter from a move.
                            event.setAction(MotionEvent.ACTION_HOVER_ENTER);
                            handled |= dispatchTransformedGenericPointerEvent(
                                    event, child); // enter
                            event.setAction(action);

                            handled |= dispatchTransformedGenericPointerEvent(
                                    event, child); // move
                        } else {
                            // Send the move as is.
                            handled |= dispatchTransformedGenericPointerEvent(event, child);
                        }
                    }
                    if (handled) {
                        break;
                    }
                }
                if (preorderedList != null) {
                    preorderedList.clear();
                }
            }
        }

        // Send exit events to all previously hovered children that are no longer hovered.
        while (firstOldHoverTarget != null) {
            final View child = firstOldHoverTarget.child;

            // Exit the old hovered child.
            if (action == MotionEvent.ACTION_HOVER_EXIT) {
                // Send the exit as is.
                handled |= dispatchTransformedGenericPointerEvent(
                        event, child); // exit
            } else {
                // Synthesize an exit from a move or enter.
                // Ignore the result because hover focus has moved to a different view.
                if (action == MotionEvent.ACTION_HOVER_MOVE) {
                    final boolean hoverExitPending = event.isHoverExitPending();
                    event.setHoverExitPending(true);
                    dispatchTransformedGenericPointerEvent(
                            event, child); // move
                    event.setHoverExitPending(hoverExitPending);
                }
                event.setAction(MotionEvent.ACTION_HOVER_EXIT);
                dispatchTransformedGenericPointerEvent(
                        event, child); // exit
                event.setAction(action);
            }

            final HoverTarget nextOldHoverTarget = firstOldHoverTarget.next;
            firstOldHoverTarget.recycle();
            firstOldHoverTarget = nextOldHoverTarget;
        }

        // Send events to the view group itself if no children have handled it and the view group
        // itself is not currently being hover-exited.
        boolean newHoveredSelf = !handled
                && (action != MotionEvent.ACTION_HOVER_EXIT) && !event.isHoverExitPending();
        if (newHoveredSelf == mHoveredSelf) {
            if (newHoveredSelf) {
                // Send event to the view group as before.
                handled |= super.dispatchHoverEvent(event);
            }
        } else {
            if (mHoveredSelf) {
                // Exit the view group.
                if (action == MotionEvent.ACTION_HOVER_EXIT) {
                    // Send the exit as is.
                    handled |= super.dispatchHoverEvent(event); // exit
                } else {
                    // Synthesize an exit from a move or enter.
                    // Ignore the result because hover focus is moving to a different view.
                    if (action == MotionEvent.ACTION_HOVER_MOVE) {
                        super.dispatchHoverEvent(event); // move
                    }
                    event.setAction(MotionEvent.ACTION_HOVER_EXIT);
                    super.dispatchHoverEvent(event); // exit
                    event.setAction(action);
                }
                mHoveredSelf = false;
            }

            if (newHoveredSelf) {
                // Enter the view group.
                if (action == MotionEvent.ACTION_HOVER_ENTER) {
                    // Send the enter as is.
                    handled |= super.dispatchHoverEvent(event); // enter
                    mHoveredSelf = true;
                } else if (action == MotionEvent.ACTION_HOVER_MOVE) {
                    // Synthesize an enter from a move.
                    event.setAction(MotionEvent.ACTION_HOVER_ENTER);
                    handled |= super.dispatchHoverEvent(event); // enter
                    event.setAction(action);

                    handled |= super.dispatchHoverEvent(event); // move
                    mHoveredSelf = true;
                }
            }
        }
        return handled;
    }

    private void exitHoverTargets() {
        if (mHoveredSelf || mFirstHoverTarget != null) {
            final long now = SystemClock.uptimeMillis();
            MotionEvent event = MotionEvent.obtain(now, now,
                    MotionEvent.ACTION_HOVER_EXIT, 0.0f, 0.0f, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            dispatchHoverEvent(event);
            event.recycle();
        }
    }

    private void cancelHoverTarget(View view) {
        HoverTarget predecessor = null;
        HoverTarget target = mFirstHoverTarget;
        while (target != null) {
            final HoverTarget next = target.next;
            if (target.child == view) {
                if (predecessor == null) {
                    mFirstHoverTarget = next;
                } else {
                    predecessor.next = next;
                }
                target.recycle();

                final long now = SystemClock.uptimeMillis();
                MotionEvent event = MotionEvent.obtain(now, now,
                        MotionEvent.ACTION_HOVER_EXIT, 0.0f, 0.0f, 0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                view.dispatchHoverEvent(event);
                event.recycle();
                return;
            }
            predecessor = target;
            target = next;
        }
    }

    @Override
    boolean hasHoveredChild() {
        return mFirstHoverTarget != null;
    }

    @Override
    protected boolean dispatchGenericPointerEvent(MotionEvent event) {
        // Send the event to the child under the pointer.
        final int childrenCount = mChildrenCount;
        if (childrenCount != 0) {
            final float x = event.getX(0);
            final float y = event.getY(0);
            final java.util.ArrayList<View> preorderedList = buildOrderedChildList();
            final boolean customOrder = preorderedList == null
                    && isChildrenDrawingOrderEnabled();
            final View[] children = mChildren;
            for (int i = childrenCount - 1; i >= 0; i--) {
                final int childIndex = getAndVerifyPreorderedIndex(childrenCount, i, customOrder);
                final View child = getAndVerifyPreorderedView(preorderedList, children,
                        childIndex);
                if (!child.canReceivePointerEvents()
                        || !isTransformedTouchPointInView(x, y, child, null)) {
                    continue;
                }

                if (dispatchTransformedGenericPointerEvent(event, child)) {
                    if (preorderedList != null) {
                        preorderedList.clear();
                    }
                    return true;
                }
            }
            if (preorderedList != null) {
                preorderedList.clear();
            }
        }

        // No child handled the event.  Send it to this view group.
        return super.dispatchGenericPointerEvent(event);
    }

    @Override
    protected boolean dispatchGenericFocusedEvent(MotionEvent event) {
        // Send the event to the focused child or to this view group if it has focus.
        if ((mPrivateFlags & (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS))
                == (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS)) {
            return super.dispatchGenericFocusedEvent(event);
        } else if (mFocused != null && (mFocused.mPrivateFlags & PFLAG_HAS_BOUNDS)
                == PFLAG_HAS_BOUNDS) {
            return mFocused.dispatchGenericMotionEvent(event);
        }
        return false;
    }

    /** Dispatches a generic pointer event to a child, in the child's coordinates. */
    private boolean dispatchTransformedGenericPointerEvent(MotionEvent event, View child) {
        boolean handled;
        if (!child.hasIdentityMatrix()) {
            MotionEvent transformedEvent = getTransformedMotionEvent(event, child);
            handled = child.dispatchGenericMotionEvent(transformedEvent);
            transformedEvent.recycle();
        } else {
            final float offsetX = mScrollX - child.mLeft;
            final float offsetY = mScrollY - child.mTop;
            event.offsetLocation(offsetX, offsetY);
            handled = child.dispatchGenericMotionEvent(event);
            event.offsetLocation(-offsetX, -offsetY);
        }
        return handled;
    }

    /** AOSP: a copy of {@code event} in {@code child}'s coordinates; the caller recycles it. */
    MotionEvent getTransformedMotionEvent(MotionEvent event, View child) {
        final float offsetX = mScrollX - child.mLeft;
        final float offsetY = mScrollY - child.mTop;
        final MotionEvent transformedEvent = MotionEvent.obtain(event);
        transformedEvent.offsetLocation(offsetX, offsetY);
        if (!child.hasIdentityMatrix()) {
            transformedEvent.transform(child.getInverseMatrix());
        }
        return transformedEvent;
    }

    /* Describes a hovered view. */
    private static final class HoverTarget {
        private static final int MAX_RECYCLED = 32;
        private static final Object sRecycleLock = new Object[0];
        private static HoverTarget sRecycleBin;
        private static int sRecycledCount;

        // The hovered child view.
        View child;

        // The next target in the target list.
        HoverTarget next;

        private HoverTarget() {
        }

        static HoverTarget obtain(View child) {
            if (child == null) {
                throw new IllegalArgumentException("child must be non-null");
            }
            final HoverTarget target;
            synchronized (sRecycleLock) {
                if (sRecycleBin == null) {
                    target = new HoverTarget();
                } else {
                    target = sRecycleBin;
                    sRecycleBin = target.next;
                    sRecycledCount--;
                    target.next = null;
                }
            }
            target.child = child;
            return target;
        }

        void recycle() {
            if (child == null) {
                throw new IllegalStateException("already recycled once");
            }
            synchronized (sRecycleLock) {
                if (sRecycledCount < MAX_RECYCLED) {
                    next = sRecycleBin;
                    sRecycleBin = this;
                    sRecycledCount += 1;
                } else {
                    next = null;
                }
                child = null;
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Focus and keys

    public int getDescendantFocusability() {
        return mGroupFlags & FLAG_MASK_FOCUSABILITY;
    }

    public void setDescendantFocusability(int focusability) {
        switch (focusability) {
            case FOCUS_BEFORE_DESCENDANTS:
            case FOCUS_AFTER_DESCENDANTS:
            case FOCUS_BLOCK_DESCENDANTS:
                break;
            default:
                throw new IllegalArgumentException("must be one of FOCUS_BEFORE_DESCENDANTS, "
                        + "FOCUS_AFTER_DESCENDANTS, FOCUS_BLOCK_DESCENDANTS");
        }
        mGroupFlags &= ~FLAG_MASK_FOCUSABILITY;
        mGroupFlags |= (focusability & FLAG_MASK_FOCUSABILITY);
    }

    public android.view.View getFocusedChild() {
        return mFocused;
    }

    @Override
    public boolean hasFocus() {
        return (mPrivateFlags & PFLAG_FOCUSED) != 0 || mFocused != null;
    }

    @Override
    public android.view.View findFocus() {
        if (isFocused()) {
            return this;
        }
        if (mFocused != null) {
            return mFocused.findFocus();
        }
        return null;
    }

    @Override
    void unFocus(View focused) {
        if (mFocused == null) {
            super.unFocus(focused);
        } else {
            mFocused.unFocus(focused);
            mFocused = null;
        }
    }

    @Override
    public void clearFocus() {
        if (mFocused == null) {
            super.clearFocus();
        } else {
            View focused = mFocused;
            mFocused = null;
            focused.clearFocus();
        }
    }

    @Override
    public boolean requestFocus(int direction, android.graphics.Rect previouslyFocusedRect) {
        int descendantFocusability = getDescendantFocusability();
        switch (descendantFocusability) {
            case FOCUS_BLOCK_DESCENDANTS:
                return super.requestFocus(direction, previouslyFocusedRect);
            case FOCUS_BEFORE_DESCENDANTS: {
                final boolean took = super.requestFocus(direction, previouslyFocusedRect);
                return took || onRequestFocusInDescendants(direction, previouslyFocusedRect);
            }
            case FOCUS_AFTER_DESCENDANTS: {
                final boolean took = onRequestFocusInDescendants(direction, previouslyFocusedRect);
                return took || super.requestFocus(direction, previouslyFocusedRect);
            }
            default:
                throw new IllegalStateException("descendant focusability must be "
                        + "one of FOCUS_BEFORE_DESCENDANTS, FOCUS_AFTER_DESCENDANTS, "
                        + "FOCUS_BLOCK_DESCENDANTS but is " + descendantFocusability);
        }
    }

    protected boolean onRequestFocusInDescendants(int direction, android.graphics.Rect previouslyFocusedRect) {
        int index;
        int increment;
        int end;
        int count = mChildrenCount;
        if ((direction & FOCUS_FORWARD) != 0) {
            index = 0;
            increment = 1;
            end = count;
        } else {
            index = count - 1;
            increment = -1;
            end = -1;
        }
        final View[] children = mChildren;
        for (int i = index; i != end; i += increment) {
            View child = children[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE) {
                if (child.requestFocus(direction, previouslyFocusedRect)) {
                    return true;
                }
            }
        }
        return false;
    }

    public void requestChildFocus(android.view.View child, android.view.View focused) {
        if (getDescendantFocusability() == FOCUS_BLOCK_DESCENDANTS) {
            return;
        }
        // Unfocus us, if necessary
        super.unFocus(focused);
        // We had a previous notion of who had focus. Clear it.
        if (mFocused != child) {
            if (mFocused != null) {
                mFocused.unFocus(focused);
            }
            mFocused = child;
        }
        if (mParent != null) {
            mParent.requestChildFocus(this, focused);
        }
    }

    public void clearChildFocus(android.view.View child) {
        mFocused = null;
        if (mParent != null) {
            mParent.clearChildFocus(this);
        }
    }

    public void focusableViewAvailable(android.view.View v) {
        if (mParent != null) {
            mParent.focusableViewAvailable(v);
        }
    }

    public android.view.View focusSearch(android.view.View focused, int direction) {
        if (mParent != null) {
            return mParent.focusSearch(focused, direction);
        }
        return null;
    }

    @Override
    public void addFocusables(java.util.ArrayList<android.view.View> views, int direction, int focusableMode) {
        final int descendantFocusability = getDescendantFocusability();
        if (descendantFocusability == FOCUS_BLOCK_DESCENDANTS) {
            super.addFocusables(views, direction, focusableMode);
            return;
        }
        if (descendantFocusability == FOCUS_BEFORE_DESCENDANTS) {
            super.addFocusables(views, direction, focusableMode);
        }
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            final View child = children[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE) {
                child.addFocusables(views, direction, focusableMode);
            }
        }
        if (descendantFocusability == FOCUS_AFTER_DESCENDANTS) {
            super.addFocusables(views, direction, focusableMode);
        }
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if ((mPrivateFlags & (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS))
                == (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS)) {
            return super.dispatchKeyEvent(event);
        } else if (mFocused != null && (mFocused.mPrivateFlags & PFLAG_HAS_BOUNDS)
                == PFLAG_HAS_BOUNDS) {
            return mFocused.dispatchKeyEvent(event);
        }
        return false;
    }

    @Override
    public void dispatchProvideAutofillStructure(android.view.ViewStructure structure,
            int flags) {
        super.dispatchProvideAutofillStructure(structure, flags);
        // AOSP: a group that provided its own (virtual) children keeps them.
        if (structure.getChildCount() != 0 || !isLaidOut()) {
            return;
        }
        java.util.ArrayList<View> children = new java.util.ArrayList<>();
        populateChildrenForAutofill(children, flags);
        final int count = children.size();
        structure.setChildCount(count);
        for (int i = 0; i < count; i++) {
            children.get(i).dispatchProvideAutofillStructure(structure.newChild(i), flags);
        }
    }

    /**
     * AOSP: the descendants in the autofill structure under this group: each child important
     * for autofill (all of them with {@code AUTOFILL_FLAG_INCLUDE_NOT_IMPORTANT_VIEWS}), else
     * its own such descendants.
     */
    private void populateChildrenForAutofill(java.util.ArrayList<View> list, int flags) {
        final int childrenCount = mChildrenCount;
        if (childrenCount <= 0) {
            return;
        }
        final java.util.ArrayList<View> ordered = buildOrderedChildList();
        final View[] preordered = ordered != null ? ordered.toArray(new View[0]) : null;
        if (ordered != null) {
            ordered.clear();
        }
        final boolean customOrder = preordered == null && isChildrenDrawingOrderEnabled();
        for (int i = 0; i < childrenCount; i++) {
            final int childIndex = getAndVerifyPreorderedIndex(childrenCount, i, customOrder);
            final View child = preordered == null ? mChildren[childIndex] : preordered[childIndex];
            if ((flags & AUTOFILL_FLAG_INCLUDE_NOT_IMPORTANT_VIEWS) != 0
                    || child.isImportantForAutofill()) {
                list.add(child);
            } else if (child instanceof ViewGroup g) {
                g.populateChildrenForAutofill(list, flags);
            }
        }
    }

    /** AOSP: the visible children in the node tree, ordered by location on screen. */
    @Override
    public void addChildrenForAccessibility(java.util.ArrayList<View> outChildren) {
        if (getAccessibilityNodeProvider() != null) {
            return;
        }
        for (View child : ViewLocationHolder.sortedChildren(this)) {
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE) {
                if (child.includeForAccessibility()) {
                    outChildren.add(child);
                } else {
                    child.addChildrenForAccessibility(outChildren);
                }
            }
        }
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return ViewGroup.class.getName();
    }

    /** AOSP (targetSdk 30+): every child gets the insets unless this view consumed them. */
    @Override
    public android.view.WindowInsets dispatchApplyWindowInsets(android.view.WindowInsets insets) {
        insets = super.dispatchApplyWindowInsets(insets);
        if (insets.isConsumed()) {
            return insets;
        }
        for (int i = 0; i < mChildrenCount; i++) {
            mChildren[i].dispatchApplyWindowInsets(insets);
        }
        return insets;
    }

    @droiduin.Internal
    @Override
    public void makeOptionalFitsSystemWindows() {
        super.makeOptionalFitsSystemWindows();
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].makeOptionalFitsSystemWindows();
    }

    @droiduin.Internal
    @Override
    public void makeFrameworkOptionalFitsSystemWindows() {
        super.makeFrameworkOptionalFitsSystemWindows();
        for (int i = 0; i < mChildrenCount; i++) {
            mChildren[i].makeFrameworkOptionalFitsSystemWindows();
        }
    }

    @Override
    public void dispatchConfigurationChanged(android.content.res.Configuration newConfig) {
        super.dispatchConfigurationChanged(newConfig);
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchConfigurationChanged(newConfig);
    }

    @Deprecated
    @Override
    public void dispatchSystemUiVisibilityChanged(int visible) {
        super.dispatchSystemUiVisibilityChanged(visible);
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchSystemUiVisibilityChanged(visible);
    }

    @Deprecated
    @Override
    public void dispatchWindowSystemUiVisiblityChanged(int visible) {
        super.dispatchWindowSystemUiVisiblityChanged(visible);
        for (int i = 0; i < mChildrenCount; i++) {
            mChildren[i].dispatchWindowSystemUiVisiblityChanged(visible);
        }
    }

    /** AOSP: insets-animation events reach the subtree unless this view's callback stops them. */
    @Override
    public void dispatchWindowInsetsAnimationPrepare(WindowInsetsAnimation animation) {
        super.dispatchWindowInsetsAnimationPrepare(animation);
        if (stopsInsetsAnimationDispatch()) return;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationPrepare(animation);
    }

    @Override
    public WindowInsetsAnimation.Bounds dispatchWindowInsetsAnimationStart(
            WindowInsetsAnimation animation, WindowInsetsAnimation.Bounds bounds) {
        bounds = super.dispatchWindowInsetsAnimationStart(animation, bounds);
        if (stopsInsetsAnimationDispatch()) return bounds;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationStart(animation, bounds);
        return bounds;
    }

    @Override
    public WindowInsets dispatchWindowInsetsAnimationProgress(
            WindowInsets insets, java.util.List<WindowInsetsAnimation> running) {
        insets = super.dispatchWindowInsetsAnimationProgress(insets, running);
        if (stopsInsetsAnimationDispatch()) return insets;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationProgress(insets, running);
        return insets;
    }

    @Override
    public void dispatchWindowInsetsAnimationEnd(WindowInsetsAnimation animation) {
        super.dispatchWindowInsetsAnimationEnd(animation);
        if (stopsInsetsAnimationDispatch()) return;
        for (int i = 0; i < mChildrenCount; i++) mChildren[i].dispatchWindowInsetsAnimationEnd(animation);
    }

    @Override
    public boolean dispatchKeyShortcutEvent(android.view.KeyEvent event) {
        if ((mPrivateFlags & (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS))
                == (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS)) {
            return super.dispatchKeyShortcutEvent(event);
        } else if (mFocused != null && (mFocused.mPrivateFlags & PFLAG_HAS_BOUNDS)
                == PFLAG_HAS_BOUNDS) {
            return mFocused.dispatchKeyShortcutEvent(event);
        }
        return false;
    }

    @Override
    public boolean dispatchKeyEventPreIme(android.view.KeyEvent event) {
        if ((mPrivateFlags & (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS))
                == (PFLAG_FOCUSED | PFLAG_HAS_BOUNDS)) {
            return super.dispatchKeyEventPreIme(event);
        } else if (mFocused != null && (mFocused.mPrivateFlags & PFLAG_HAS_BOUNDS)
                == PFLAG_HAS_BOUNDS) {
            return mFocused.dispatchKeyEventPreIme(event);
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------
    // ViewParent members with no Droiduin behavior yet

    @Deprecated public final void invalidateChild(android.view.View child, android.graphics.Rect dirty) {
        onDescendantInvalidated(child, child);
    }

    @Deprecated public android.view.ViewParent invalidateChildInParent(int[] location, android.graphics.Rect dirty) {
        invalidateInternal();
        return null;
    }

    /**
     * AOSP (hardware path): marks this group dirty, its recording to be checked again (only
     * the invalidated descendant records again; see {@link View#updateDisplayListIfDirty}),
     * and passes the call up (the root redraws). A group with a software layer records again
     * whole.
     */
    public void onDescendantInvalidated(android.view.View child, android.view.View target) {
        mPrivateFlags |= (target.mPrivateFlags & PFLAG_DRAW_ANIMATION);
        if ((target.mPrivateFlags & ~PFLAG_DIRTY_MASK) != 0) {
            mPrivateFlags = (mPrivateFlags & ~PFLAG_DIRTY_MASK) | PFLAG_DIRTY;
            mPrivateFlags &= ~PFLAG_DRAWING_CACHE_VALID;
        }
        if (getLayerType() == LAYER_TYPE_SOFTWARE) {
            mPrivateFlags |= PFLAG_INVALIDATED | PFLAG_DIRTY;
            target = this;
        }
        if (mParent != null) {
            mParent.onDescendantInvalidated(this, target);
        }
    }

    /** As AOSP: passed up to the window's root, which collects its views' attributes again. */
    public void recomputeViewAttributes(android.view.View child) {
        if (mAttachInfo != null && !mAttachInfo.recomputeGlobalAttributes && mParent != null) {
            mParent.recomputeViewAttributes(this);
        }
    }

    /** As AOSP: passed up to the window's root (a SurfaceView asks for its hole). */
    public void requestTransparentRegion(android.view.View child) {
        if (child != null && mParent != null) {
            mParent.requestTransparentRegion(this);
        }
    }

    public boolean requestChildRectangleOnScreen(android.view.View child, android.graphics.Rect rectangle, boolean immediate) {
        return false;
    }

    /** AOSP: counts the children with transient state; passes a change of this group's up. */
    public void childHasTransientStateChanged(android.view.View child, boolean childHasTransientState) {
        final boolean oldHasTransientState = hasTransientState();
        if (childHasTransientState) {
            mChildCountWithTransientState++;
        } else {
            mChildCountWithTransientState--;
        }
        final boolean newHasTransientState = hasTransientState();
        if (mParent != null && oldHasTransientState != newHasTransientState) {
            mParent.childHasTransientStateChanged(this, newHasTransientState);
        }
    }

    @Override
    public boolean hasTransientState() {
        return mChildCountWithTransientState > 0 || super.hasTransientState();
    }

    public boolean showContextMenuForChild(android.view.View originalView) {
        return mParent != null && mParent.showContextMenuForChild(originalView);
    }

    public boolean showContextMenuForChild(android.view.View originalView, float x, float y) {
        return mParent != null && mParent.showContextMenuForChild(originalView, x, y);
    }

    /** AOSP: this group may veto ({@link #onRequestSendAccessibilityEvent}), then up. */
    public boolean requestSendAccessibilityEvent(android.view.View child, android.view.accessibility.AccessibilityEvent event) {
        final ViewParent parent = mParent;
        if (parent == null || !onRequestSendAccessibilityEvent(child, event)) {
            return false;
        }
        return parent.requestSendAccessibilityEvent(this, event);
    }

    public void notifySubtreeAccessibilityStateChanged(android.view.View child, android.view.View source, int changeType) {
    }

    public boolean onStartNestedScroll(android.view.View child, android.view.View target, int nestedScrollAxes) {
        return false;
    }

    public void onNestedScrollAccepted(android.view.View child, android.view.View target, int axes) {
        mNestedScrollAxes = axes;
    }

    /** AOSP: also ends a nested scroll this group passed up. */
    public void onStopNestedScroll(android.view.View child) {
        stopNestedScroll();
        mNestedScrollAxes = 0;
    }

    /** AOSP: passed up the tree by default, as each of these. */
    public void onNestedScroll(android.view.View target, int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed) {
        dispatchNestedScroll(dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, null);
    }

    public void onNestedPreScroll(android.view.View target, int dx, int dy, int[] consumed) {
        dispatchNestedPreScroll(dx, dy, consumed, null);
    }

    public boolean onNestedFling(android.view.View target, float velocityX, float velocityY, boolean consumed) {
        return dispatchNestedFling(velocityX, velocityY, consumed);
    }

    public boolean onNestedPreFling(android.view.View target, float velocityX, float velocityY) {
        return dispatchNestedPreFling(velocityX, velocityY);
    }

    public int getNestedScrollAxes() {
        return mNestedScrollAxes;
    }

    /**
     * Hidden AOSP: moves every child by {@code offset} vertically, their render nodes along,
     * without laying out (a list scrolling its rows).
     */
    @droiduin.Internal
    public void offsetChildrenTopAndBottom(int offset) {
        final int count = mChildrenCount;
        final View[] children = mChildren;
        for (int i = 0; i < count; i++) {
            final View v = children[i];
            v.mTop += offset;
            v.mBottom += offset;
            v.mRenderNode.offsetTopAndBottom(offset);
        }
        if (count > 0) {
            invalidateViewProperty();
        }
    }

    /** Hidden AOSP: {@code point} from this group's coordinates to {@code child}'s. */
    @droiduin.Internal
    public void transformPointToViewLocal(float[] point, View child) {
        point[0] += mScrollX - child.mLeft;
        point[1] += mScrollY - child.mTop;
        if (!child.hasIdentityMatrix()) {
            child.getInverseMatrix().mapPoints(point);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Layout params

    public static class LayoutParams {
        @Deprecated public static final int FILL_PARENT = -1;
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public int height;
        public android.view.animation.LayoutAnimationController.AnimationParameters layoutAnimationParameters;
        public int width;

        public LayoutParams(android.content.Context c, android.util.AttributeSet attrs) {
            TypedArray a = c.obtainStyledAttributes(attrs, LAYOUT_ATTRS);
            setBaseAttributes(a, 0, 1);
            a.recycle();
        }

        public LayoutParams(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public LayoutParams(android.view.ViewGroup.LayoutParams source) {
            this.width = source.width;
            this.height = source.height;
        }

        LayoutParams() {
        }

        protected void setBaseAttributes(android.content.res.TypedArray a, int widthAttr, int heightAttr) {
            width = a.getLayoutDimension(widthAttr, "layout_width");
            height = a.getLayoutDimension(heightAttr, "layout_height");
        }

        public void resolveLayoutDirection(int layoutDirection) {
        }
    }

    public static class MarginLayoutParams extends android.view.ViewGroup.LayoutParams {
        private static final int[] MARGIN_ATTRS = {
            android.R.attr.layout_width,
            android.R.attr.layout_height,
            android.R.attr.layout_margin,
            android.R.attr.layout_marginLeft,
            android.R.attr.layout_marginTop,
            android.R.attr.layout_marginRight,
            android.R.attr.layout_marginBottom,
            android.R.attr.layout_marginStart,
            android.R.attr.layout_marginEnd,
            android.R.attr.layout_marginHorizontal,
            android.R.attr.layout_marginVertical,
        };
        /** Unset start/end margin (AOSP {@code DEFAULT_MARGIN_RELATIVE}). */
        private static final int DEFAULT_MARGIN_RELATIVE = Integer.MIN_VALUE;

        public int bottomMargin;
        public int leftMargin;
        public int rightMargin;
        public int topMargin;
        private int startMargin = DEFAULT_MARGIN_RELATIVE;
        private int endMargin = DEFAULT_MARGIN_RELATIVE;

        public MarginLayoutParams(android.content.Context c, android.util.AttributeSet attrs) {
            super();
            TypedArray a = c.obtainStyledAttributes(attrs, MARGIN_ATTRS);
            setBaseAttributes(a, 0, 1);
            int margin = a.getDimensionPixelSize(2, -1);
            if (margin >= 0) {
                leftMargin = margin;
                topMargin = margin;
                rightMargin = margin;
                bottomMargin = margin;
            } else {
                int horizontalMargin = a.getDimensionPixelSize(9, -1);
                int verticalMargin = a.getDimensionPixelSize(10, -1);
                if (horizontalMargin >= 0) {
                    leftMargin = horizontalMargin;
                    rightMargin = horizontalMargin;
                } else {
                    leftMargin = a.getDimensionPixelSize(3, 0);
                    rightMargin = a.getDimensionPixelSize(5, 0);
                    startMargin = a.getDimensionPixelSize(7, DEFAULT_MARGIN_RELATIVE);
                    endMargin = a.getDimensionPixelSize(8, DEFAULT_MARGIN_RELATIVE);
                    resolveRelative();
                }
                if (verticalMargin >= 0) {
                    topMargin = verticalMargin;
                    bottomMargin = verticalMargin;
                } else {
                    topMargin = a.getDimensionPixelSize(4, 0);
                    bottomMargin = a.getDimensionPixelSize(6, 0);
                }
            }
            a.recycle();
        }

        public MarginLayoutParams(int width, int height) {
            super(width, height);
        }

        public MarginLayoutParams(android.view.ViewGroup.MarginLayoutParams source) {
            this.width = source.width;
            this.height = source.height;
            this.leftMargin = source.leftMargin;
            this.topMargin = source.topMargin;
            this.rightMargin = source.rightMargin;
            this.bottomMargin = source.bottomMargin;
            this.startMargin = source.startMargin;
            this.endMargin = source.endMargin;
        }

        public MarginLayoutParams(android.view.ViewGroup.LayoutParams source) {
            super(source);
        }

        /** LTR: start and end margins, when set, replace left and right. */
        private void resolveRelative() {
            if (startMargin != DEFAULT_MARGIN_RELATIVE) {
                leftMargin = startMargin;
            }
            if (endMargin != DEFAULT_MARGIN_RELATIVE) {
                rightMargin = endMargin;
            }
        }

        public void setMargins(int left, int top, int right, int bottom) {
            leftMargin = left;
            topMargin = top;
            rightMargin = right;
            bottomMargin = bottom;
            startMargin = DEFAULT_MARGIN_RELATIVE;
            endMargin = DEFAULT_MARGIN_RELATIVE;
        }

        public void setMarginStart(int start) {
            startMargin = start;
            resolveRelative();
        }

        public int getMarginStart() {
            return startMargin != DEFAULT_MARGIN_RELATIVE ? startMargin : leftMargin;
        }

        public void setMarginEnd(int end) {
            endMargin = end;
            resolveRelative();
        }

        public int getMarginEnd() {
            return endMargin != DEFAULT_MARGIN_RELATIVE ? endMargin : rightMargin;
        }

        public boolean isMarginRelative() {
            return startMargin != DEFAULT_MARGIN_RELATIVE || endMargin != DEFAULT_MARGIN_RELATIVE;
        }

        public void setLayoutDirection(int layoutDirection) {
        }

        public int getLayoutDirection() {
            return LAYOUT_DIRECTION_LTR;
        }

        @Override
        public void resolveLayoutDirection(int layoutDirection) {
            resolveRelative();
        }
    }

    public static interface OnHierarchyChangeListener {
        public void onChildViewAdded(android.view.View parent, android.view.View child);
        public void onChildViewRemoved(android.view.View parent, android.view.View child);
    }
    protected void attachLayoutAnimationParameters(android.view.View child, android.view.ViewGroup.LayoutParams params, int index, int count) {
        LayoutAnimationController.AnimationParameters animationParams =
                params.layoutAnimationParameters;
        if (animationParams == null) {
            animationParams = new LayoutAnimationController.AnimationParameters();
            params.layoutAnimationParameters = animationParams;
        }
        animationParams.count = count;
        animationParams.index = index;
    }
    protected boolean canAnimate() {
        return mLayoutAnimationController != null;
    }
    protected void cleanupLayoutState(android.view.View p0) {
        // AOSP clears the child's forced-layout flag; a pending forced layout is harmless here.
    }
    public void clearDisappearingChildren() {
        final java.util.ArrayList<View> disappearing = mDisappearingChildren;
        if (disappearing != null) {
            for (int i = disappearing.size() - 1; i >= 0; i--) {
                final View view = disappearing.get(i);
                disappearing.remove(i);
                if (view.mAttachInfo != null) {
                    view.dispatchDetachedFromWindow();
                }
                view.clearAnimation();
            }
            invalidate();
        }
    }
    protected void debug(int p0) {
        throw new droiduin.NotImplemented("android.view.ViewGroup#debug(int)");
    }
    protected void dispatchFreezeSelfOnly(android.util.SparseArray<android.os.Parcelable> p0) {
        super.dispatchSaveInstanceState(p0);
    }

    @Override
    protected void dispatchSaveInstanceState(android.util.SparseArray<android.os.Parcelable> p0) {
        super.dispatchSaveInstanceState(p0);
        for (int i = 0; i < mChildrenCount; i++) {
            View c = mChildren[i];
            if (c.isSaveFromParentEnabled()) {
                c.dispatchSaveInstanceState(p0);
            }
        }
    }

    @Override
    protected void dispatchRestoreInstanceState(
            android.util.SparseArray<android.os.Parcelable> p0) {
        super.dispatchRestoreInstanceState(p0);
        for (int i = 0; i < mChildrenCount; i++) {
            View c = mChildren[i];
            if (c.isSaveFromParentEnabled()) {
                c.dispatchRestoreInstanceState(p0);
            }
        }
    }
    protected void dispatchThawSelfOnly(android.util.SparseArray<android.os.Parcelable> p0) {
        super.dispatchRestoreInstanceState(p0);
    }
    /** Finally removes a view kept drawn by {@link #startViewTransition} (AOSP). */
    public void endViewTransition(android.view.View view) {
        if (mTransitioningViews != null) {
            mTransitioningViews.remove(view);
            final java.util.ArrayList<View> disappearingChildren = mDisappearingChildren;
            if (disappearingChildren != null && disappearingChildren.contains(view)) {
                disappearingChildren.remove(view);
                if (mVisibilityChangingChildren != null
                        && mVisibilityChangingChildren.contains(view)) {
                    mVisibilityChangingChildren.remove(view);
                } else {
                    if (view.mAttachInfo != null) {
                        view.dispatchDetachedFromWindow();
                    }
                    if (view.mParent != null) {
                        view.mParent = null;
                    }
                }
                invalidate();
            }
        }
    }
    public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcherForChild(android.view.View p0, android.view.View p1) {
        // AOSP: walk up to the window, whose root returns its dispatcher.
        ViewParent parent = getParent();
        return parent != null ? parent.findOnBackInvokedDispatcherForChild(this, p1) : null;
    }
    /**
     * The child index to draw at {@code drawingPosition} when the drawing order is enabled;
     * also the reverse order touch and hover hit-testing walk (AOSP).
     */
    protected int getChildDrawingOrder(int childCount, int drawingPosition) {
        return drawingPosition;
    }
    public final int getChildDrawingOrder(int drawingPosition) {
        return getChildDrawingOrder(getChildCount(), drawingPosition);
    }
    /** Consulted when drawing a child once {@link #setStaticTransformationsEnabled} is set. */
    protected boolean getChildStaticTransformation(android.view.View child, android.view.animation.Transformation t) {
        return false;
    }
    public boolean getChildVisibleRect(android.view.View p0, android.graphics.Rect p1, android.graphics.Point p2) {
        // AOSP's walk: r (in the child's coordinates) goes through the child's transform
        // (translation, scale, rotation: the bounding rect) into this group's coordinates, is
        // cut by its bounds, padding and clip bounds, rounded out, and goes up to the parent.
        final android.graphics.RectF rect = new android.graphics.RectF(p1);
        final boolean transformed = !p0.isTransformIdentity();
        if (transformed) {
            p0.getMatrix().mapRect(rect);
        }
        final int dx = p0.mLeft - mScrollX;
        final int dy = p0.mTop - mScrollY;
        rect.offset(dx, dy);
        if (p2 != null) {
            if (transformed) {
                float[] position = {p2.x, p2.y};
                p0.getMatrix().mapPoints(position);
                p2.x = Math.round(position[0]);
                p2.y = Math.round(position[1]);
            }
            p2.offset(dx, dy);
        }
        final int width = mRight - mLeft;
        final int height = mBottom - mTop;
        boolean rectIsVisible = true;
        if (mParent == null || (mParent instanceof ViewGroup && ((ViewGroup) mParent).getClipChildren())) {
            rectIsVisible = rect.intersect(0, 0, width, height);
        }
        // AOSP CLIP_TO_PADDING_MASK: clipped to the padding only when there is some.
        if (rectIsVisible && getClipToPadding()
                && (mPaddingLeft | mPaddingTop | mPaddingRight | mPaddingBottom) != 0) {
            rectIsVisible = rect.intersect(mPaddingLeft, mPaddingTop,
                    width - mPaddingRight, height - mPaddingBottom);
        }
        android.graphics.Rect clip = getClipBounds();
        if (rectIsVisible && clip != null) {
            rectIsVisible = rect.intersect(clip.left, clip.top, clip.right, clip.bottom);
        }
        p1.set((int) Math.floor(rect.left), (int) Math.floor(rect.top),
                (int) Math.ceil(rect.right), (int) Math.ceil(rect.bottom));
        if (rectIsVisible && mParent != null) {
            rectIsVisible = mParent.getChildVisibleRect(this, p1, p2);
        }
        return rectIsVisible;
    }
    public android.view.animation.LayoutAnimationController getLayoutAnimation() {
        return mLayoutAnimationController;
    }
    public android.view.animation.Animation.AnimationListener getLayoutAnimationListener() {
        return mAnimationListener;
    }
    /** Optical bounds are not supported: {@code LAYOUT_MODE_OPTICAL_BOUNDS} lays out as clip bounds. */
    public int getLayoutMode() {
        return mLayoutMode;
    }
    private android.animation.LayoutTransition mTransition;

    public android.animation.LayoutTransition getLayoutTransition() {
        return mTransition;
    }
    @Override
    public android.view.ViewGroupOverlay getOverlay() {
        if (mOverlay == null) {
            mOverlay = new ViewGroupOverlay(getContext(), this);
        }
        return (ViewGroupOverlay) mOverlay;
    }
    @Deprecated public int getPersistentDrawingCache() {
        return mPersistentDrawingCache;
    }
    public boolean getTouchscreenBlocksFocus() {
        return (mGroupFlags & FLAG_TOUCHSCREEN_BLOCKS_FOCUS) != 0;
    }
    @Deprecated public boolean isAlwaysDrawnWithCacheEnabled() {
        return (mGroupFlags & FLAG_ALWAYS_DRAWN_WITH_CACHE) != 0;
    }
    @Deprecated public boolean isAnimationCacheEnabled() {
        return (mGroupFlags & FLAG_ANIMATION_CACHE) != 0;
    }
    protected boolean isChildrenDrawingOrderEnabled() {
        return (mGroupFlags & FLAG_USE_CHILD_DRAWING_ORDER) == FLAG_USE_CHILD_DRAWING_ORDER;
    }
    @Deprecated protected boolean isChildrenDrawnWithCacheEnabled() {
        return (mGroupFlags & FLAG_CHILDREN_DRAWN_WITH_CACHE) != 0;
    }
    /** AOSP: explicit flag, else a background, a transition name or an outline makes a group. */
    public boolean isTransitionGroup() {
        if (mTransitionGroup != null) {
            return mTransitionGroup;
        }
        return getBackground() != null || getTransitionName() != null;
    }
    public final void offsetDescendantRectToMyCoords(android.view.View p0, android.graphics.Rect p1) {
        offsetRectBetweenParentAndChild(p0, p1, true, false);
    }
    public final void offsetRectIntoDescendantCoords(android.view.View p0, android.graphics.Rect p1) {
        offsetRectBetweenParentAndChild(p0, p1, false, false);
    }

    /** AOSP: offsets {@code rect} between this view's and a descendant's coordinates. */
    void offsetRectBetweenParentAndChild(View descendant, android.graphics.Rect rect,
            boolean offsetFromChildToParent, boolean clipToBounds) {

        // already in the same coord system :)
        if (descendant == this) {
            return;
        }

        android.view.ViewParent theParent = descendant.mParent;

        // search and offset up to the parent
        while ((theParent != null)
                && (theParent instanceof View)
                && (theParent != this)) {

            if (offsetFromChildToParent) {
                rect.offset(descendant.mLeft - descendant.mScrollX,
                        descendant.mTop - descendant.mScrollY);
                if (clipToBounds) {
                    View p = (View) theParent;
                    boolean intersected = rect.intersect(0, 0, p.mRight - p.mLeft,
                            p.mBottom - p.mTop);
                    if (!intersected) {
                        rect.setEmpty();
                    }
                }
            } else {
                if (clipToBounds) {
                    View p = (View) theParent;
                    boolean intersected = rect.intersect(0, 0, p.mRight - p.mLeft,
                            p.mBottom - p.mTop);
                    if (!intersected) {
                        rect.setEmpty();
                    }
                }
                rect.offset(descendant.mScrollX - descendant.mLeft,
                        descendant.mScrollY - descendant.mTop);
            }

            descendant = (View) theParent;
            theParent = descendant.mParent;
        }

        // now that we are up to this view, need to offset one more time
        // to get into our coordinate space
        if (theParent == this) {
            if (offsetFromChildToParent) {
                rect.offset(descendant.mLeft - descendant.mScrollX,
                        descendant.mTop - descendant.mScrollY);
            } else {
                rect.offset(descendant.mScrollX - descendant.mLeft,
                        descendant.mScrollY - descendant.mTop);
            }
        } else {
            throw new IllegalArgumentException("parameter must be a descendant of this view");
        }
    }

    @Override
    public void addTouchables(java.util.ArrayList<View> views) {
        super.addTouchables(views);
        for (int i = 0; i < mChildrenCount; i++) {
            final View child = mChildren[i];
            if ((child.mViewFlags & F_VISIBILITY_MASK) == VISIBLE) {
                child.addTouchables(views);
            }
        }
    }
    /** Views have no scroll bars, so there is nothing to intercept by default. */
    public boolean onInterceptHoverEvent(android.view.MotionEvent event) {
        return false;
    }
    public boolean onNestedPrePerformAccessibilityAction(android.view.View p0, int p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.view.ViewGroup#onNestedPrePerformAccessibilityAction(android.view.View,int,android.os.Bundle)");
    }
    public boolean onRequestSendAccessibilityEvent(android.view.View p0, android.view.accessibility.AccessibilityEvent p1) {
        AccessibilityDelegate delegate = getAccessibilityDelegate();
        return delegate == null || delegate.onRequestSendAccessibilityEvent(this, p0, p1);
    }
    public void propagateRequestedFrameRate(float p0, boolean p1) {
        throw new droiduin.NotImplemented("android.view.ViewGroup#propagateRequestedFrameRate(float,boolean)");
    }
    public void scheduleLayoutAnimation() {
        mGroupFlags |= FLAG_RUN_ANIMATION;
    }
    @Deprecated public void setAlwaysDrawnWithCacheEnabled(boolean p0) {
        setGroupFlag(FLAG_ALWAYS_DRAWN_WITH_CACHE, p0);
    }
    @Deprecated public void setAnimationCacheEnabled(boolean p0) {
        setGroupFlag(FLAG_ANIMATION_CACHE, p0);
    }
    @Deprecated protected void setChildrenDrawingCacheEnabled(boolean p0) {
    }
    protected void setChildrenDrawingOrderEnabled(boolean enabled) {
        setGroupFlag(FLAG_USE_CHILD_DRAWING_ORDER, enabled);
    }
    @Deprecated protected void setChildrenDrawnWithCacheEnabled(boolean p0) {
        setGroupFlag(FLAG_CHILDREN_DRAWN_WITH_CACHE, p0);
    }
    public void setLayoutAnimation(android.view.animation.LayoutAnimationController controller) {
        mLayoutAnimationController = controller;
        if (controller != null) {
            mGroupFlags |= FLAG_RUN_ANIMATION;
        }
    }
    public void setLayoutAnimationListener(android.view.animation.Animation.AnimationListener animationListener) {
        mAnimationListener = animationListener;
    }
    public void setLayoutMode(int layoutMode) {
        if (mLayoutMode != layoutMode) {
            mLayoutMode = layoutMode;
            requestLayout();
        }
    }
    public void setLayoutTransition(android.animation.LayoutTransition transition) {
        if (mTransition != null) {
            android.animation.LayoutTransition previousTransition = mTransition;
            previousTransition.cancel();
            previousTransition.removeTransitionListener(mLayoutTransitionListener);
        }
        mTransition = transition;
        if (mTransition != null) {
            mTransition.addTransitionListener(mLayoutTransitionListener);
        }
    }

    /** Keeps disappearing children drawn until their transition ends (AOSP). */
    private final android.animation.LayoutTransition.TransitionListener mLayoutTransitionListener =
            new android.animation.LayoutTransition.TransitionListener() {
        @Override
        public void startTransition(android.animation.LayoutTransition transition,
                ViewGroup container, View view, int transitionType) {
            // We only care about disappearing items, since we need special logic to keep
            // those items visible after they've been 'removed'
            if (transitionType == android.animation.LayoutTransition.DISAPPEARING) {
                startViewTransition(view);
            }
        }

        @Override
        public void endTransition(android.animation.LayoutTransition transition,
                ViewGroup container, View view, int transitionType) {
            if (mLayoutCalledWhileSuppressed && !transition.isChangingLayout()) {
                requestLayout();
                mLayoutCalledWhileSuppressed = false;
            }
            if (transitionType == android.animation.LayoutTransition.DISAPPEARING
                    && mTransitioningViews != null) {
                endViewTransition(view);
            }
        }
    };
    @Deprecated public void setPersistentDrawingCache(int p0) {
        mPersistentDrawingCache = p0 & PERSISTENT_ALL_CACHES;
    }
    protected void setStaticTransformationsEnabled(boolean p0) {
        setGroupFlag(FLAG_SUPPORT_STATIC_TRANSFORMATIONS, p0);
    }
    public void setTouchscreenBlocksFocus(boolean p0) {
        // Stored only: focus search does not consult it yet.
        if (p0) {
            mGroupFlags |= FLAG_TOUCHSCREEN_BLOCKS_FOCUS;
        } else {
            mGroupFlags &= ~FLAG_TOUCHSCREEN_BLOCKS_FOCUS;
        }
    }
    public void setTransitionGroup(boolean p0) {
        mTransitionGroup = p0;
    }
    public android.view.ActionMode startActionModeForChild(android.view.View p0, android.view.ActionMode.Callback p1) {
        return mParent != null ? mParent.startActionModeForChild(p0, p1) : null;
    }
    public android.view.ActionMode startActionModeForChild(android.view.View p0, android.view.ActionMode.Callback p1, int p2) {
        return mParent != null ? mParent.startActionModeForChild(p0, p1, p2) : null;
    }
    public void startLayoutAnimation() {
        if (mLayoutAnimationController != null) {
            mGroupFlags |= FLAG_RUN_ANIMATION;
            requestLayout();
        }
    }
    /** Keeps {@code view} drawn after it is removed, until {@link #endViewTransition} (AOSP). */
    public void startViewTransition(android.view.View view) {
        if (view.mParent == this) {
            if (mTransitioningViews == null) {
                mTransitioningViews = new java.util.ArrayList<>();
            }
            mTransitioningViews.add(view);
        }
    }

    /** Whether {@code view} is kept drawn by {@link #startViewTransition} (AOSP). */
    boolean isViewTransitioning(View view) {
        return mTransitioningViews != null && mTransitioningViews.contains(view);
    }
}
