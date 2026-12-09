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

    public static void main(String[] args) throws Exception {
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

        // A root view whose mParent is a non-View ViewParent (ViewRoot) must return null from
        // getParentForAccessibility(), matching AOSP (apps cast non-null results to View).
        android.view.View root = new android.view.View(null);
        android.view.ViewParent nonViewParent = (android.view.ViewParent)
                java.lang.reflect.Proxy.newProxyInstance(
                        android.view.ViewParent.class.getClassLoader(),
                        new Class<?>[] { android.view.ViewParent.class },
                        (proxy, method, a) -> null);
        java.lang.reflect.Field parentField = android.view.View.class.getDeclaredField("mParent");
        parentField.setAccessible(true);
        parentField.set(root, nonViewParent);
        check(root.getParent() == nonViewParent, "attached to non-View ViewParent");
        check(root.getParentForAccessibility() == null, "root parent for accessibility must be null");

        // ShortcutInfo.Builder.setPerson delegates to setPersons (validates non-null).
        android.content.Context ctx = new android.content.ContextWrapper(null) {
            @Override
            public String getPackageName() {
                return "com.example.test";
            }
        };
        android.app.Person person = new android.app.Person.Builder().setName("Ada").build();
        android.content.pm.ShortcutInfo si = new android.content.pm.ShortcutInfo.Builder(ctx, "id")
                .setShortLabel("Ada")
                .setPerson(person)
                .build();
        check("id".equals(si.getId()), "shortcut id");
        System.out.println("ok: AccessibilityTest");
    }
}
