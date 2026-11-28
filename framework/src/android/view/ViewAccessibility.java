package android.view;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;

/**
 * The accessibility half of {@link View}, which AOSP keeps in View itself: a view's
 * accessibility settings (allocated on first use, so most views carry none), and the
 * default node info, actions and events behind View's public accessibility API.
 *
 * <p>Events only go out while an assistive technology listens for their type
 * ({@link AccessibilityManager#isEnabled}, {@link AccessibilityManager#wants}), so views pay
 * one static read per would-be event otherwise.
 */
final class ViewAccessibility {
    /** AOSP {@code View.POPULATING_ACCESSIBILITY_EVENT_TYPES}. */
    private static final int POPULATING_EVENT_TYPES = AccessibilityEvent.TYPE_VIEW_CLICKED
            | AccessibilityEvent.TYPE_VIEW_LONG_CLICKED | AccessibilityEvent.TYPE_VIEW_SELECTED
            | AccessibilityEvent.TYPE_VIEW_FOCUSED | AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            | AccessibilityEvent.TYPE_VIEW_HOVER_ENTER | AccessibilityEvent.TYPE_VIEW_HOVER_EXIT
            | AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            | AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
            | AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
            | AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY;

    int importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO;
    int liveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE;
    View.AccessibilityDelegate delegate;
    int traversalBefore = View.NO_ID;
    int traversalAfter = View.NO_ID;
    int dataSensitive = View.ACCESSIBILITY_DATA_SENSITIVE_AUTO;
    int labelFor = View.NO_ID;
    boolean heading;
    boolean screenReaderFocusable;
    CharSequence paneTitle;
    /** The view's accessibility id ({@code droiduin.a11y.NodeIds}), 0 until asked for. */
    int id;

    /** AOSP {@code isImportantForAccessibility}; a content description also counts. */
    static boolean isImportant(View v) {
        final int mode = v.getImportantForAccessibility();
        if (mode == View.IMPORTANT_FOR_ACCESSIBILITY_NO
                || mode == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) {
            return false;
        }
        ViewParent parent = v.mParent;
        while (parent instanceof View) {
            if (((View) parent).getImportantForAccessibility()
                    == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) {
                return false;
            }
            parent = parent.getParent();
        }
        final ViewAccessibility a = v.mAccessibility;
        // AOSP's setContentDescription turns AUTO into YES; a description from XML counts too.
        final CharSequence description = v.getContentDescription();
        return mode == View.IMPORTANT_FOR_ACCESSIBILITY_YES
                || v.isClickable() || v.isLongClickable() || v.isFocusable()
                || v.hasListenersForAccessibility()
                || v.getAccessibilityNodeProvider() != null
                || (a != null && (a.delegate != null
                        || a.liveRegion != View.ACCESSIBILITY_LIVE_REGION_NONE
                        || a.paneTitle != null || a.heading))
                || (description != null && description.length() > 0);
    }

    /**
     * AOSP {@code mapRectFromViewToWindowCoords(rect, true)}: {@code rect}, in {@code v}'s
     * coordinates, mapped into its window's and clipped to each ancestor's bounds.
     */
    static void mapRectToWindowClipped(View v, android.graphics.RectF rect) {
        android.graphics.Matrix matrix = v.getMatrix();
        if (!matrix.isIdentity()) {
            matrix.mapRect(rect);
        }
        rect.offset(v.mLeft, v.mTop);
        ViewParent parent = v.mParent;
        while (parent instanceof View) {
            final View parentView = (View) parent;
            rect.offset(-parentView.mScrollX, -parentView.mScrollY);
            rect.left = Math.max(rect.left, 0);
            rect.top = Math.max(rect.top, 0);
            rect.right = Math.min(rect.right, parentView.getWidth());
            rect.bottom = Math.min(rect.bottom, parentView.getHeight());
            matrix = parentView.getMatrix();
            if (!matrix.isIdentity()) {
                matrix.mapRect(rect);
            }
            rect.offset(parentView.mLeft, parentView.mTop);
            parent = parentView.mParent;
        }
    }

    /**
     * AOSP {@code View.isVisibleToUser}: attached to a visible window, it and its ancestors
     * visible and not transparent, and not entirely clipped by its ancestors.
     */
    static boolean isVisibleToUser(View v) {
        final droiduin.view.AttachInfo attachInfo = v.mAttachInfo;
        if (attachInfo == null || attachInfo.windowVisibility != View.VISIBLE) {
            return false;
        }
        Object current = v;
        while (current instanceof View) {
            final View view = (View) current;
            if (view.getAlpha() <= 0 || view.getTransitionAlpha() <= 0
                    || view.getVisibility() != View.VISIBLE) {
                return false;
            }
            current = view.mParent;
        }
        return v.getGlobalVisibleRect(new Rect(), null);
    }

    /** AOSP {@code getParentForAccessibility}: the nearest ancestor in the node tree. */
    static ViewParent parentForAccessibility(View v) {
        ViewParent parent = v.mParent;
        while (parent instanceof View) {
            final View view = (View) parent;
            if (view.isImportantForAccessibility() || view.mParent instanceof droiduin.view.ViewRoot) {
                return parent;
            }
            parent = view.mParent;
        }
        return parent;
    }

    /** AOSP {@code onInitializeAccessibilityNodeInfoInternal}, without accessibility focus. */
    static void initializeNodeInfo(View v, AccessibilityNodeInfo info) {
        final Rect bounds = new Rect();
        v.getDrawingRect(bounds);
        info.setBoundsInParent(bounds);
        // AOSP getBoundsInWindow(bounds, true): the part of the view its ancestors show.
        final android.graphics.RectF position = new android.graphics.RectF(0, 0, v.getWidth(),
                v.getHeight());
        mapRectToWindowClipped(v, position);
        bounds.set(Math.round(position.left), Math.round(position.top),
                Math.round(position.right), Math.round(position.bottom));
        info.setBoundsInWindow(bounds);
        // The window's place on screen is the compositor's: screen bounds are the window's.
        info.setBoundsInScreen(bounds);
        final ViewParent parent = parentForAccessibility(v);
        if (parent instanceof View) {
            info.setParent((View) parent);
        }
        final int viewId = v.getId();
        if (viewId != View.NO_ID) {
            try {
                info.setViewIdResourceName(v.getResources().getResourceName(viewId));
            } catch (RuntimeException e) {
                // Generated ids have no name.
            }
            final View label = findLabelFor(v.getRootView(), viewId);
            if (label != null) {
                info.setLabeledBy(label);
            }
        }
        final ViewAccessibility a = v.mAccessibility;
        if (a != null && a.labelFor != View.NO_ID) {
            final View labeled = v.getRootView().findViewById(a.labelFor);
            if (labeled != null) {
                info.setLabelFor(labeled);
            }
        }
        info.setPackageName(v.getContext().getPackageName());
        info.setClassName(v.getAccessibilityClassName());
        info.setStateDescription(v.getStateDescription());
        info.setContentDescription(v.getContentDescription());
        info.setTooltipText(v.getTooltipText());
        info.setEnabled(v.isEnabled());
        info.setClickable(v.isClickable());
        info.setFocusable(v.isFocusable());
        info.setFocused(v.isFocused());
        info.setSelected(v.isSelected());
        info.setLongClickable(v.isLongClickable());
        info.setContextClickable(v.isContextClickable());
        info.setVisibleToUser(isVisibleToUser(v));
        info.setImportantForAccessibility(v.isImportantForAccessibility());
        info.setAccessibilityDataSensitive(v.isAccessibilityDataSensitive());
        if (a != null) {
            info.setLiveRegion(a.liveRegion);
            info.setHeading(a.heading);
            info.setPaneTitle(a.paneTitle);
            info.setScreenReaderFocusable(a.screenReaderFocusable);
        }
        if (v.isFocusable()) {
            info.addAction(v.isFocused() ? AccessibilityAction.ACTION_CLEAR_FOCUS
                    : AccessibilityAction.ACTION_FOCUS);
        }
        if (v.isClickable() && v.isEnabled()) {
            info.addAction(AccessibilityAction.ACTION_CLICK);
        }
        if (v.isLongClickable() && v.isEnabled()) {
            info.addAction(AccessibilityAction.ACTION_LONG_CLICK);
        }
        if (v.isContextClickable() && v.isEnabled()) {
            info.addAction(AccessibilityAction.ACTION_CONTEXT_CLICK);
        }
        if (a != null && a.traversalBefore != View.NO_ID) {
            info.setTraversalBefore(v.getRootView().findViewById(a.traversalBefore));
        }
        if (a != null && a.traversalAfter != View.NO_ID) {
            info.setTraversalAfter(v.getRootView().findViewById(a.traversalAfter));
        }
        final java.util.ArrayList<View> children = new java.util.ArrayList<>();
        v.addChildrenForAccessibility(children);
        for (int i = 0; i < children.size(); i++) {
            info.addChild(children.get(i));
        }
    }

    /** The view under {@code root} that is the label of view id {@code id}. */
    private static View findLabelFor(View root, int id) {
        final ViewAccessibility a = root.mAccessibility;
        if (a != null && a.labelFor == id) {
            return root;
        }
        if (root instanceof ViewGroup) {
            final ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                final View found = findLabelFor(group.getChildAt(i), id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** AOSP {@code onInitializeAccessibilityEventInternal}: the source and its basic state. */
    static void initializeEvent(View v, AccessibilityEvent event) {
        event.setSource(v);
        event.setClassName(v.getAccessibilityClassName());
        event.setPackageName(v.getContext().getPackageName());
        event.setEnabled(v.isEnabled());
        event.setContentDescription(v.getContentDescription());
        event.setScrollX(v.getScrollX());
        event.setScrollY(v.getScrollY());
    }

    /** AOSP {@code performAccessibilityActionInternal} for click, focus and selection. */
    static boolean performAction(View v, int action, Bundle arguments) {
        switch (action) {
            case AccessibilityNodeInfo.ACTION_CLICK:
                // AOSP: handled once a clickable view clicked, listener or not.
                if (v.isClickable() && v.isEnabled()) {
                    v.performClick();
                    return true;
                }
                return false;
            case AccessibilityNodeInfo.ACTION_LONG_CLICK:
                return v.isLongClickable() && v.isEnabled() && v.performLongClick();
            case AccessibilityNodeInfo.ACTION_FOCUS:
                // AOSP: the window leaves touch mode first (ensureTouchMode(false)).
                return !v.isFocused() && v.requestFocusFromTouch();
            case AccessibilityNodeInfo.ACTION_CLEAR_FOCUS:
                if (v.isFocused()) {
                    v.clearFocus();
                    return true;
                }
                return false;
            case AccessibilityNodeInfo.ACTION_SELECT:
                if (!v.isSelected()) {
                    v.setSelected(true);
                    return v.isSelected();
                }
                return false;
            case AccessibilityNodeInfo.ACTION_CLEAR_SELECTION:
                if (v.isSelected()) {
                    v.setSelected(false);
                    return !v.isSelected();
                }
                return false;
            default:
                if (action == android.R.id.accessibilityActionContextClick) {
                    return v.isContextClickable() && v.isEnabled() && v.performContextClick();
                }
                return false;
        }
    }

    /** AOSP {@code sendAccessibilityEventInternal}: only for listened-to event types. */
    static void send(View v, int eventType) {
        if (AccessibilityManager.wants(eventType)) {
            v.sendAccessibilityEventUnchecked(AccessibilityEvent.obtain(eventType));
        }
    }

    /** AOSP {@code sendAccessibilityEventUncheckedInternal}: filled in, then up the tree. */
    static void sendUnchecked(View v, AccessibilityEvent event) {
        final boolean paneDisappeared =
                event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && (event.getContentChangeTypes()
                        & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED) != 0;
        if (!v.isShown() && !paneDisappeared) {
            return;
        }
        v.onInitializeAccessibilityEvent(event);
        if ((event.getEventType() & POPULATING_EVENT_TYPES) != 0) {
            v.dispatchPopulateAccessibilityEvent(event);
        }
        final ViewParent parent = v.getParent();
        if (parent != null) {
            parent.requestSendAccessibilityEvent(v, event);
        }
    }

    /**
     * AOSP {@code notifyViewAccessibilityStateChangedIfNeeded}: a content change of
     * {@code changeType}. The bridge coalesces bursts (AOSP throttles here).
     */
    static void notifyStateChanged(View v, int changeType) {
        if (!AccessibilityManager.wants(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                || v.mAttachInfo == null) {
            return;
        }
        final AccessibilityEvent event =
                AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        event.setContentChangeTypes(changeType);
        v.sendAccessibilityEventUnchecked(event);
    }

    /** AOSP {@code announceForAccessibility}: a {@code TYPE_ANNOUNCEMENT} with the text. */
    static void announce(View v, CharSequence text) {
        if (AccessibilityManager.wants(AccessibilityEvent.TYPE_ANNOUNCEMENT)
                && v.mParent != null) {
            final AccessibilityEvent event =
                    AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT);
            v.onInitializeAccessibilityEvent(event);
            event.getText().add(text);
            event.setContentDescription(null);
            v.mParent.requestSendAccessibilityEvent(v, event);
        }
    }
}
