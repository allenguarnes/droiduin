package android.view.accessibility;

/**
 * Accessibility is on while a desktop assistive technology listens to the app's events over
 * AT-SPI ({@code droiduin.a11y.AtSpi} tells): {@link #isEnabled} is true, state listeners
 * hear of it, and views send the event types it listens to. There is no touch exploration
 * (a desktop screen reader follows keyboard focus), and no Android accessibility service.
 */
public final class AccessibilityManager {
    public static final int FLAG_CONTENT_CONTROLS = 4;
    public static final int FLAG_CONTENT_ICONS = 1;
    public static final int FLAG_CONTENT_TEXT = 2;
    private static final AccessibilityManager sInstance = new AccessibilityManager();
    private static volatile boolean sEnabled;
    /** The {@link AccessibilityEvent} types listened to, while enabled. */
    private static volatile int sEventMask;
    /**
     * Whether the client is an assistive technology, which apps see as an enabled service
     * ({@link #getEnabledAccessibilityServiceList}); an automation client is not, as Android's
     * UiAutomation (uiautomator) is not.
     */
    private static volatile boolean sServiceListed = true;
    private final java.util.ArrayList<Object> mListeners = new java.util.ArrayList<>();
    /** State and services listeners with their handler (null: called directly). */
    private final java.util.ArrayList<Object[]> mStateListeners = new java.util.ArrayList<>();

    AccessibilityManager() {
    }

    /** The process's manager, as {@code getSystemService(ACCESSIBILITY_SERVICE)} returns it. */
    @droiduin.Internal
    public static AccessibilityManager getInstance() {
        return sInstance;
    }

    /** Someone listens to events of {@code eventType}: views send them only then. */
    @droiduin.Internal
    public static boolean wants(int eventType) {
        return sEnabled && (sEventMask & eventType) != 0;
    }

    /**
     * The bridge's state (on the main thread): whether assistive technologies listen, and to
     * which event types. Listeners hear of enabled-state changes.
     */
    @droiduin.Internal
    public static void setState(boolean enabled, int eventMask) {
        setState(enabled, eventMask, true);
    }

    /**
     * {@link #setState(boolean, int)} for a client that is ({@code service}) an assistive
     * technology, or an automation client that apps don't see as an enabled service (the
     * fidelity dump, as uiautomator's UiAutomation).
     */
    @droiduin.Internal
    public static void setState(boolean enabled, int eventMask, boolean service) {
        sServiceListed = service;
        sEventMask = eventMask;
        if (sEnabled == enabled) {
            return;
        }
        sEnabled = enabled;
        final Object[][] listeners;
        synchronized (sInstance.mStateListeners) {
            listeners = sInstance.mStateListeners.toArray(new Object[0][]);
        }
        for (final Object[] entry : listeners) {
            final Runnable notify = new Runnable() {
                @Override
                public void run() {
                    if (entry[0] instanceof AccessibilityStateChangeListener) {
                        ((AccessibilityStateChangeListener) entry[0])
                                .onAccessibilityStateChanged(enabled);
                    } else {
                        ((AccessibilityServicesStateChangeListener) entry[0])
                                .onAccessibilityServicesStateChanged(sInstance);
                    }
                }
            };
            if (entry[1] instanceof android.os.Handler) {
                ((android.os.Handler) entry[1]).post(notify);
            } else if (entry[1] instanceof java.util.concurrent.Executor) {
                ((java.util.concurrent.Executor) entry[1]).execute(notify);
            } else {
                notify.run();
            }
        }
    }

    private boolean addStateListener(Object listener, Object handler) {
        synchronized (mStateListeners) {
            for (Object[] entry : mStateListeners) {
                if (entry[0] == listener) {
                    return false;
                }
            }
            return mStateListeners.add(new Object[] {listener, handler});
        }
    }

    private boolean removeStateListener(Object listener) {
        synchronized (mStateListeners) {
            for (int i = 0; i < mStateListeners.size(); i++) {
                if (mStateListeners.get(i)[0] == listener) {
                    mStateListeners.remove(i);
                    return true;
                }
            }
            return false;
        }
    }
    public void addAccessibilityRequestPreparer(android.view.accessibility.AccessibilityRequestPreparer p0) {
        mListeners.add(p0);
    }
    public void addAccessibilityServicesStateChangeListener(java.util.concurrent.Executor p0, android.view.accessibility.AccessibilityManager.AccessibilityServicesStateChangeListener p1) {
        addStateListener(p1, p0);
    }
    public void addAccessibilityServicesStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityServicesStateChangeListener p0) {
        addStateListener(p0, null);
    }
    public boolean addAccessibilityStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener p0) {
        return addStateListener(p0, null);
    }
    public void addAccessibilityStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener p0, android.os.Handler p1) {
        addStateListener(p0, p1);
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
    /**
     * While enabled, one entry stands for the desktop assistive technology (Compose and
     * other toolkits build their trees only when this is not empty): spoken feedback, no touch
     * exploration ({@code AccessibilityServiceInfo.forAtSpi}). Filtered by feedback type as
     * on Android.
     */
    public java.util.List<android.accessibilityservice.AccessibilityServiceInfo> getEnabledAccessibilityServiceList(int p0) {
        if (!sEnabled || !sServiceListed) {
            return java.util.Collections.emptyList();
        }
        // A fresh info per call: its fields are public and mutable.
        android.accessibilityservice.AccessibilityServiceInfo info =
                android.accessibilityservice.AccessibilityServiceInfo.forAtSpi();
        return (info.feedbackType & p0) != 0 ? java.util.List.of(info)
                : java.util.Collections.emptyList();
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
        return sEnabled;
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
        return removeStateListener(p0);
    }
    public boolean removeAccessibilityStateChangeListener(android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener p0) {
        return removeStateListener(p0);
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
        if (!sEnabled) {
            throw new IllegalStateException("Accessibility off. Did you forget to check that?");
        }
        if (p0.getEventTime() == 0) {
            p0.setEventTime(android.os.SystemClock.uptimeMillis());
        }
        droiduin.a11y.AtSpi.send(p0);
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
