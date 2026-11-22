package android.view.autofill;

/**
 * The {@code autofill} service. Droiduin has no autofill services, so autofill is disabled:
 * {@link #isEnabled} is false, requests and notifications are ignored, getters return
 * nothing.
 */
public final class AutofillManager {
    public static final String EXTRA_ASSIST_STRUCTURE = "android.view.autofill.extra.ASSIST_STRUCTURE";
    public static final String EXTRA_AUTHENTICATION_RESULT = "android.view.autofill.extra.AUTHENTICATION_RESULT";
    public static final String EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET = "android.view.autofill.extra.AUTHENTICATION_RESULT_EPHEMERAL_DATASET";
    public static final String EXTRA_CLIENT_STATE = "android.view.autofill.extra.CLIENT_STATE";
    public static final String EXTRA_INLINE_SUGGESTIONS_REQUEST = "android.view.autofill.extra.INLINE_SUGGESTIONS_REQUEST";
    private static final AutofillManager INSTANCE = new AutofillManager();

    AutofillManager() {
    }

    /** The process-wide (stateless) instance behind {@code Context.AUTOFILL_SERVICE}. */
    @droiduin.Internal
    public static AutofillManager get() {
        return INSTANCE;
    }
    public void cancel() {
    }
    public void commit() {
    }
    public void disableAutofillServices() {
    }
    public android.content.ComponentName getAutofillServiceComponentName() {
        return null;
    }
    public java.util.List<java.lang.String> getAvailableFieldClassificationAlgorithms() {
        return java.util.Collections.emptyList();
    }
    public String getDefaultFieldClassificationAlgorithm() {
        return null;
    }
    public android.view.autofill.AutofillId getNextAutofillId() {
        return null;
    }
    public android.service.autofill.UserData getUserData() {
        return null;
    }
    public String getUserDataId() {
        return null;
    }
    public boolean hasEnabledAutofillServices() {
        return false;
    }
    public boolean isAutofillSupported() {
        return false;
    }
    public boolean isEnabled() {
        return false;
    }
    public boolean isFieldClassificationEnabled() {
        return false;
    }
    public void notifyValueChanged(android.view.View p0) {
    }
    public void notifyValueChanged(android.view.View p0, int p1, android.view.autofill.AutofillValue p2) {
    }
    public void notifyViewClicked(android.view.View p0) {
    }
    public void notifyViewClicked(android.view.View p0, int p1) {
    }
    public void notifyViewEntered(android.view.View p0) {
    }
    public void notifyViewEntered(android.view.View p0, int p1, android.graphics.Rect p2) {
    }
    public void notifyViewExited(android.view.View p0) {
    }
    public void notifyViewExited(android.view.View p0, int p1) {
    }
    public void notifyViewVisibilityChanged(android.view.View p0, boolean p1) {
    }
    public void notifyViewVisibilityChanged(android.view.View p0, int p1, boolean p2) {
    }
    @Deprecated public void notifyVirtualViewsReady(android.view.View p0, android.util.SparseArray<android.view.autofill.VirtualViewFillInfo> p1) {
    }
    public void registerCallback(android.view.autofill.AutofillManager.AutofillCallback p0) {
    }
    public void requestAutofill(android.view.View p0) {
    }
    public void requestAutofill(android.view.View p0, int p1, android.graphics.Rect p2) {
    }
    public void setUserData(android.service.autofill.UserData p0) {
    }
    @Deprecated public boolean showAutofillDialog(android.view.View p0) {
        return false;
    }
    @Deprecated public boolean showAutofillDialog(android.view.View p0, int p1) {
        return false;
    }
    public void unregisterCallback(android.view.autofill.AutofillManager.AutofillCallback p0) {
    }
    public abstract static class AutofillCallback {
        public static final int EVENT_INPUT_HIDDEN = 2;
        public static final int EVENT_INPUT_SHOWN = 1;
        public static final int EVENT_INPUT_UNAVAILABLE = 3;
        public AutofillCallback() {
        }
        public void onAutofillEvent(android.view.View p0, int p1) {
        }
        public void onAutofillEvent(android.view.View p0, int p1, int p2) {
        }
    }
}
