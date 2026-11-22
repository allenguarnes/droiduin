package android.view.accessibility;

/**
 * Nodes of a view's virtual descendants (Compose and custom-drawn views report their content
 * this way). Every method does nothing by default; {@code HOST_VIEW_ID} names the view
 * itself.
 */
public abstract class AccessibilityNodeProvider {
    public static final int HOST_VIEW_ID = -1;

    public AccessibilityNodeProvider() {
    }

    public void addExtraDataToAccessibilityNodeInfo(int virtualViewId,
            android.view.accessibility.AccessibilityNodeInfo info, String extraDataKey,
            android.os.Bundle arguments) {
    }

    public android.view.accessibility.AccessibilityNodeInfo createAccessibilityNodeInfo(
            int virtualViewId) {
        return null;
    }

    public java.util.List<android.view.accessibility.AccessibilityNodeInfo>
            findAccessibilityNodeInfosByText(String text, int virtualViewId) {
        return null;
    }

    public android.view.accessibility.AccessibilityNodeInfo findFocus(int focus) {
        return null;
    }

    public boolean performAction(int virtualViewId, int action, android.os.Bundle arguments) {
        return false;
    }
}
