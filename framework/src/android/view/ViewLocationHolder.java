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

import android.graphics.Rect;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.Collections;
import java.util.function.Predicate;

/**
 * AOSP {@code ViewGroup.ViewLocationHolder} and {@code ChildListForAccessibility}: a view with
 * its bounds in a parent's coordinates, ordered top-to-bottom and left-to-right in stripes, the
 * order of a parent's children in the accessibility node tree. Unpooled: node trees are built
 * on request, not per frame.
 */
final class ViewLocationHolder implements Comparable<ViewLocationHolder> {
    private static final int COMPARISON_STRATEGY_STRIPE = 1;
    private static final int COMPARISON_STRATEGY_LOCATION = 2;

    private static int sComparisonStrategy = COMPARISON_STRATEGY_STRIPE;

    private final Rect mLocation = new Rect();
    private final ViewGroup mRoot;
    private final View mView;
    private final int mLayoutDirection;

    private ViewLocationHolder(ViewGroup root, View view) {
        view.getDrawingRect(mLocation);
        root.offsetDescendantRectToMyCoords(view, mLocation);
        mView = view;
        mRoot = root;
        mLayoutDirection = root.getLayoutDirection();
    }

    /** AOSP {@code ChildListForAccessibility.obtain(parent, true)}: the children, sorted. */
    static View[] sortedChildren(ViewGroup parent) {
        final int childCount = parent.getChildCount();
        final ArrayList<ViewLocationHolder> holders = new ArrayList<>(childCount);
        for (int i = 0; i < childCount; i++) {
            holders.add(new ViewLocationHolder(parent, parent.getChildAt(i)));
        }
        // This is gross but the least risky solution. The current comparison
        // strategy breaks transitivity but produces very good results. (AOSP)
        try {
            sComparisonStrategy = COMPARISON_STRATEGY_STRIPE;
            Collections.sort(holders);
        } catch (IllegalArgumentException iae) {
            // Note that in practice this occurs extremely rarely in a couple
            // of pathological cases.
            sComparisonStrategy = COMPARISON_STRATEGY_LOCATION;
            Collections.sort(holders);
        }
        final View[] children = new View[childCount];
        for (int i = 0; i < childCount; i++) {
            children[i] = holders.get(i).mView;
        }
        return children;
    }

    @Override
    public int compareTo(ViewLocationHolder another) {
        // This instance is greater than an invalid argument.
        if (another == null) {
            return 1;
        }
        int boundsResult = compareBoundsOfTree(this, another);
        if (boundsResult != 0) {
            return boundsResult;
        }
        // Just break the tie somehow. The accessibility ids are unique
        // and stable, hence this is deterministic tie breaking.
        return mView.getAccessibilityViewId() - another.mView.getAccessibilityViewId();
    }

    /** Compares two views by their bounds, breaking ties by the bounds of their children. */
    private static int compareBoundsOfTree(ViewLocationHolder holder1,
            ViewLocationHolder holder2) {
        if (sComparisonStrategy == COMPARISON_STRATEGY_STRIPE) {
            // First is above second.
            if (holder1.mLocation.bottom - holder2.mLocation.top <= 0) {
                return -1;
            }
            // First is below second.
            if (holder1.mLocation.top - holder2.mLocation.bottom >= 0) {
                return 1;
            }
        }
        // We are ordering left-to-right, top-to-bottom.
        if (holder1.mLayoutDirection == View.LAYOUT_DIRECTION_LTR) {
            final int leftDifference = holder1.mLocation.left - holder2.mLocation.left;
            if (leftDifference != 0) {
                return leftDifference;
            }
        } else { // RTL
            final int rightDifference = holder1.mLocation.right - holder2.mLocation.right;
            if (rightDifference != 0) {
                return -rightDifference;
            }
        }
        // We are ordering left-to-right, top-to-bottom.
        final int topDifference = holder1.mLocation.top - holder2.mLocation.top;
        if (topDifference != 0) {
            return topDifference;
        }
        // Break tie by height.
        final int heightDiference = holder1.mLocation.height() - holder2.mLocation.height();
        if (heightDiference != 0) {
            return -heightDiference;
        }
        // Break tie by width.
        final int widthDifference = holder1.mLocation.width() - holder2.mLocation.width();
        if (widthDifference != 0) {
            return -widthDifference;
        }
        // Find a child of each view with different screen bounds.
        final Rect view1Bounds = new Rect();
        final Rect view2Bounds = new Rect();
        final Rect tempRect = new Rect();
        boundsOnScreen(holder1.mView, view1Bounds);
        boundsOnScreen(holder2.mView, view2Bounds);
        final View child1 = findByPredicate(holder1.mView, (view) -> {
            boundsOnScreen(view, tempRect);
            return !tempRect.equals(view1Bounds);
        });
        final View child2 = findByPredicate(holder2.mView, (view) -> {
            boundsOnScreen(view, tempRect);
            return !tempRect.equals(view2Bounds);
        });
        // Compare the children recursively
        if ((child1 != null) && (child2 != null)) {
            return compareBoundsOfTree(new ViewLocationHolder(holder1.mRoot, child1),
                    new ViewLocationHolder(holder1.mRoot, child2));
        }
        // If only one has a child, use that one
        if (child1 != null) {
            return 1;
        }
        if (child2 != null) {
            return -1;
        }
        // Give up
        return 0;
    }

    /**
     * AOSP {@code View.getBoundsOnScreen(rect, true)}, in window coordinates (a window's views
     * share its offset on the screen, so comparisons come out the same).
     */
    private static void boundsOnScreen(View v, Rect out) {
        final RectF position = new RectF(0, 0, v.getWidth(), v.getHeight());
        ViewAccessibility.mapRectToWindowClipped(v, position);
        position.round(out);
    }

    /** AOSP {@code findViewByPredicateTraversal(predicate, null)}: depth first, self first. */
    private static View findByPredicate(View v, Predicate<View> predicate) {
        if (predicate.test(v)) {
            return v;
        }
        if (v instanceof ViewGroup g) {
            for (int i = 0, n = g.getChildCount(); i < n; i++) {
                final View c = g.getChildAt(i);
                if ((c.mPrivateFlags & View.PFLAG_IS_ROOT_NAMESPACE) == 0) {
                    final View found = findByPredicate(c, predicate);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }
}
