package com.example.a11y;

import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

/**
 * A view with virtual nodes, as Compose has: its node info for virtual node {@link #UNSEEN}
 * (not among the host's children, so no tree walk reaches it) logs that it was built, as
 * Compose warns when a child's info is built before its parent's. {@link #changeUnseen}
 * sends a content change for it: an event for a node no assistive technology has seen, which
 * the bridge must not fetch.
 */
final class VirtualView extends View {
    static final int UNSEEN = 5;

    VirtualView(Context context) {
        super(context);
        setContentDescription("Virtual");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @Override
    public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return new AccessibilityNodeProvider() {
            @Override
            public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
                AccessibilityNodeInfo info = new AccessibilityNodeInfo(VirtualView.this, id);
                if (id == HOST_VIEW_ID) {
                    onInitializeAccessibilityNodeInfo(info);
                    return info;
                }
                if (id == UNSEEN) {
                    Log.d("A11yTest", "virtual " + id + " built");
                }
                info.setParent(VirtualView.this);
                info.setContentDescription("Virtual " + id);
                return info;
            }
        };
    }

    /** A content change of node {@link #UNSEEN}. */
    void changeUnseen() {
        AccessibilityManager am = getContext().getSystemService(AccessibilityManager.class);
        if (!am.isEnabled()) {
            return;
        }
        AccessibilityEvent event =
                AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        event.setSource(this, UNSEEN);
        am.sendAccessibilityEvent(event);
        Log.d("A11yTest", "virtual change sent");
    }
}
