package android.app;

/**
 * The lock screen as an app sees it while it runs on the desktop: never locked and not
 * secured by an Android credential (the desktop's own lock screen hides every window; apps
 * don't run behind it). Lock state listeners are accepted and never called, since the state
 * never changes.
 */
public class KeyguardManager {
    private static final KeyguardManager INSTANCE = new KeyguardManager();

    KeyguardManager() {
    }

    /** The process's instance, for {@code Context.getSystemService}. */
    @droiduin.Internal
    public static KeyguardManager get() {
        return INSTANCE;
    }
    public void addDeviceLockedStateListener(java.util.concurrent.Executor p0, android.app.KeyguardManager.DeviceLockedStateListener p1) {
        java.util.Objects.requireNonNull(p1);
    }
    public void addKeyguardLockedStateListener(java.util.concurrent.Executor p0, android.app.KeyguardManager.KeyguardLockedStateListener p1) {
        java.util.Objects.requireNonNull(p1);
    }
    @Deprecated public android.content.Intent createConfirmDeviceCredentialIntent(CharSequence p0, CharSequence p1) {
        return null; // no credential to confirm, as AOSP for an insecure device
    }
    @Deprecated public void exitKeyguardSecurely(android.app.KeyguardManager.OnKeyguardExitResult p0) {
        throw new droiduin.NotImplemented("android.app.KeyguardManager#exitKeyguardSecurely(android.app.KeyguardManager.OnKeyguardExitResult)");
    }
    @Deprecated public boolean inKeyguardRestrictedInputMode() {
        return false;
    }
    public boolean isDeviceLocked() {
        return false;
    }
    public boolean isDeviceSecure() {
        return false;
    }
    public boolean isKeyguardLocked() {
        return false;
    }
    public boolean isKeyguardSecure() {
        return false;
    }
    @Deprecated public android.app.KeyguardManager.KeyguardLock newKeyguardLock(String p0) {
        throw new droiduin.NotImplemented("android.app.KeyguardManager#newKeyguardLock(java.lang.String)");
    }
    public void removeDeviceLockedStateListener(android.app.KeyguardManager.DeviceLockedStateListener p0) {
        java.util.Objects.requireNonNull(p0);
    }
    public void removeKeyguardLockedStateListener(android.app.KeyguardManager.KeyguardLockedStateListener p0) {
        java.util.Objects.requireNonNull(p0);
    }
    public void requestDismissKeyguard(android.app.Activity p0, android.app.KeyguardManager.KeyguardDismissCallback p1) {
        // AOSP (PhoneWindowManager.dismissKeyguardLw): with no keyguard showing, the request fails.
        if (p1 != null) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(p1::onDismissError);
        }
    }
    @java.lang.FunctionalInterface public static interface DeviceLockedStateListener {
        public void onDeviceLockedStateChanged(boolean p0);
    }
    public abstract static class KeyguardDismissCallback {
        public KeyguardDismissCallback() {
        }
        public void onDismissCancelled() {
            // empty, as AOSP's
        }
        public void onDismissError() {
            // empty, as AOSP's
        }
        public void onDismissSucceeded() {
            // empty, as AOSP's
        }
    }
    @Deprecated public class KeyguardLock {
        KeyguardLock() {
        }
        @Deprecated public void disableKeyguard() {
            throw new droiduin.NotImplemented("android.app.KeyguardManager.KeyguardLock#disableKeyguard()");
        }
        @Deprecated public void reenableKeyguard() {
            throw new droiduin.NotImplemented("android.app.KeyguardManager.KeyguardLock#reenableKeyguard()");
        }
    }
    @java.lang.FunctionalInterface public static interface KeyguardLockedStateListener {
        public void onKeyguardLockedStateChanged(boolean p0);
    }
    @Deprecated public static interface OnKeyguardExitResult {
        @Deprecated public void onKeyguardExitResult(boolean p0);
    }
}
