// Accessibility is off: no services run. Listeners are kept; they are never called.
package android.view.accessibility;

public final class AccessibilityManager {
    public static final int FLAG_CONTENT_CONTROLS = 4;
    public static final int FLAG_CONTENT_ICONS = 1;
    public static final int FLAG_CONTENT_TEXT = 2;
    private static final AccessibilityManager sInstance = new AccessibilityManager();
    private final java.util.ArrayList<Object> mListeners = new java.util.ArrayList<>();

    AccessibilityManager() {
    }

    /** The process's manager, as {@code getSystemService(ACCESSIBILITY_SERVICE)} returns it. */
    @droiduin.Internal
    public static AccessibilityManager getInstance() {
        return sInstance;
    }
    public void addAccessibilityRequestPreparer(android.view.accessibility.AccessibilityRequestPreparer p0) {
        mListeners.add(p0);
    }
    public void addAccessibilityServicesStateChangeListener(java.util.concurrent.Executor p0, android.view.accessibility.AccessibilityManager.AccessibilityServicesStateChangeListener p1) {
        mListeners.add(p1);
    }
    public void addAccessibilityServicesStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityServicesStateChangeListener p0) {
        mListeners.add(p0);
    }
    public boolean addAccessibilityStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener p0) {
        return mListeners.add(p0);
    }
    public void addAccessibilityStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener p0, android.os.Handler p1) {
        mListeners.add(p0);
    }
    public void addAudioDescriptionRequestedChangeListener(java.util.concurrent.Executor p0, android.view.accessibility.AccessibilityManager.AudioDescriptionRequestedChangeListener p1) {
        mListeners.add(p1);
    }
    public void addHighContrastTextStateChangeListener(java.util.concurrent.Executor p0, android.view.accessibility.AccessibilityManager.HighContrastTextStateChangeListener p1) {
        mListeners.add(p1);
    }
    public boolean addTouchExplorationStateChangeListener(android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener p0) {
        return mListeners.add(p0);
    }
    public void addTouchExplorationStateChangeListener(android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener p0, android.os.Handler p1) {
        mListeners.add(p0);
    }
    public int getAccessibilityFocusColor() {
        return 0xFF4285F4; // AOSP accessibility_focus_highlight_color
    }
    public int getAccessibilityFocusStrokeWidth() {
        return 4;
    }
    @Deprecated public java.util.List<android.content.pm.ServiceInfo> getAccessibilityServiceList() {
     return java.util.Collections.emptyList();
 }
    public java.util.List<android.accessibilityservice.AccessibilityServiceInfo> getEnabledAccessibilityServiceList(int p0) {
        return java.util.Collections.emptyList();
    }
    public java.util.List<android.accessibilityservice.AccessibilityServiceInfo> getInstalledAccessibilityServiceList() {
        return java.util.Collections.emptyList();
    }
    public int getRecommendedTimeoutMillis(int p0, int p1) {
        return p0;
    }
    public void interrupt() {
    }
    public static boolean isAccessibilityButtonSupported() {
        return false;
    }
    public boolean isAudioDescriptionRequested() {
        return false;
    }
    public boolean isEnabled() {
        return false;
    }
    public boolean isHighContrastTextEnabled() {
        return false;
    }
    public boolean isRequestFromAccessibilityTool() {
        return false;
    }
    public boolean isTouchExplorationEnabled() {
        return false;
    }
    public void removeAccessibilityRequestPreparer(android.view.accessibility.AccessibilityRequestPreparer p0) {
        mListeners.remove(p0);
    }
    public boolean removeAccessibilityServicesStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityServicesStateChangeListener p0) {
        return mListeners.remove(p0);
    }
    public boolean removeAccessibilityStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener p0) {
        return mListeners.remove(p0);
    }
    public boolean removeAudioDescriptionRequestedChangeListener(android.view.accessibility.AccessibilityManager.AudioDescriptionRequestedChangeListener p0) {
        return mListeners.remove(p0);
    }
    public void removeHighContrastTextStateChangeListener(android.view.accessibility.AccessibilityManager.HighContrastTextStateChangeListener p0) {
        mListeners.remove(p0);
    }
    public boolean removeTouchExplorationStateChangeListener(android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener p0) {
        return mListeners.remove(p0);
    }
    public void sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent p0) {
        // AOSP throws when accessibility is off; nothing listens.
        throw new IllegalStateException("Accessibility off. Did you forget to check that?");
    }
    public static interface AccessibilityServicesStateChangeListener {
        public void onAccessibilityServicesStateChanged(android.view.accessibility.AccessibilityManager p0);
    }
    public static interface AccessibilityStateChangeListener {
        public void onAccessibilityStateChanged(boolean p0);
    }
    public static interface AudioDescriptionRequestedChangeListener {
        public void onAudioDescriptionRequestedChanged(boolean p0);
    }
    public static interface HighContrastTextStateChangeListener {
        public void onHighContrastTextStateChanged(boolean p0);
    }
    public static interface TouchExplorationStateChangeListener {
        public void onTouchExplorationStateChanged(boolean p0);
    }
}
