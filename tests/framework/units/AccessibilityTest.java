import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;

/** State-only accessibility: nodes and events keep values; the manager is off. */
public class AccessibilityTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        AccessibilityNodeInfo n = new AccessibilityNodeInfo();
        n.setText("hi");
        n.setCheckable(true);
        n.setChecked(true);
        n.setClassName("android.widget.CheckBox");
        n.addAction(AccessibilityAction.ACTION_CLICK);
        n.addAction(new AccessibilityAction(0x7f000001, "custom"));
        n.addAction(AccessibilityNodeInfo.ACTION_FOCUS | AccessibilityNodeInfo.ACTION_SELECT);
        n.setCollectionItemInfo(new AccessibilityNodeInfo.CollectionItemInfo.Builder()
                .setRowIndex(2).setSelected(true).build());
        n.setTextSelection(1, 2);
        check("hi".contentEquals(n.getText()) && n.isCheckable() && n.isChecked(), "values");
        check(n.getActionList().size() == 4, "actions " + n.getActionList());
        check(n.getActions() == (AccessibilityNodeInfo.ACTION_CLICK
                | AccessibilityNodeInfo.ACTION_FOCUS | AccessibilityNodeInfo.ACTION_SELECT),
                "legacy action bits");
        n.removeAction(AccessibilityAction.ACTION_CLICK);
        check(n.getActionList().size() == 3, "remove action");
        check(AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId()
                == android.R.id.accessibilityActionShowOnScreen, "framework action ids");
        check(n.getCollectionItemInfo().getRowIndex() == 2, "collection item");
        AccessibilityNodeInfo copy = new AccessibilityNodeInfo(n);
        check(copy.isChecked() && copy.getTextSelectionEnd() == 2
                && copy.getActionList().size() == 3, "copy");

        AccessibilityEvent e = new AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED);
        e.getText().add("x");
        e.setChecked(true);
        AccessibilityEvent ec = new AccessibilityEvent(e);
        check(ec.getEventType() == AccessibilityEvent.TYPE_VIEW_CLICKED && ec.isChecked()
                && ec.getText().size() == 1, "event copy");
        check("TYPE_VIEW_CLICKED".equals(
                AccessibilityEvent.eventTypeToString(AccessibilityEvent.TYPE_VIEW_CLICKED)),
                "event type name");

        AccessibilityManager am = AccessibilityManager.getInstance();
        check(!am.isEnabled() && !am.isTouchExplorationEnabled(), "disabled");
        AccessibilityManager.AccessibilityStateChangeListener l = enabled -> { };
        check(am.addAccessibilityStateChangeListener(l)
                && am.removeAccessibilityStateChangeListener(l), "listeners kept");
        System.out.println("ok: AccessibilityTest");
    }
}
