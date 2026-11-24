package android.hardware.biometrics;

/**
 * Biometric availability as AOSP's auth service answers on a device without biometric
 * sensors and without a screen lock: a desktop has neither a fingerprint reader Android can
 * use nor an Android lock screen ({@code KeyguardManager.isDeviceSecure} is false). Asking for
 * a biometric gives {@link #BIOMETRIC_ERROR_NO_HARDWARE}; asking for the device credential gives
 * {@link #BIOMETRIC_ERROR_NONE_ENROLLED} (AOSP's "no device credential", as the manager reports
 * it). Apps then take their no-biometrics path (hide the app-lock option, use a password).
 */
public class BiometricManager {
    public static final int BIOMETRIC_ERROR_HW_UNAVAILABLE = 1;
    public static final int BIOMETRIC_ERROR_IDENTITY_CHECK_NOT_ACTIVE = 20;
    public static final int BIOMETRIC_ERROR_NONE_ENROLLED = 11;
    public static final int BIOMETRIC_ERROR_NOT_ENABLED_FOR_APPS = 21;
    public static final int BIOMETRIC_ERROR_NO_HARDWARE = 12;
    public static final int BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED = 15;
    public static final long BIOMETRIC_NO_AUTHENTICATION = -1L;
    public static final int BIOMETRIC_SUCCESS = 0;

    private static final BiometricManager INSTANCE = new BiometricManager();

    BiometricManager() {
    }

    /** The process's (stateless) instance behind {@code Context.BIOMETRIC_SERVICE}. */
    @droiduin.Internal
    public static BiometricManager get() {
        return INSTANCE;
    }

    /** {@link #canAuthenticate(int)} for {@code BIOMETRIC_WEAK}, as AOSP does. */
    @Deprecated public int canAuthenticate() {
        return canAuthenticate(Authenticators.BIOMETRIC_WEAK);
    }

    public int canAuthenticate(int authenticators) {
        return (authenticators & Authenticators.DEVICE_CREDENTIAL) != 0
                ? BIOMETRIC_ERROR_NONE_ENROLLED
                : BIOMETRIC_ERROR_NO_HARDWARE;
    }

    /** Never authenticated: there is nothing to authenticate with. */
    public long getLastAuthenticationTime(int authenticators) {
        final int allowed = Authenticators.DEVICE_CREDENTIAL | Authenticators.BIOMETRIC_STRONG;
        if (authenticators == 0 || (allowed & authenticators) != authenticators) {
            throw new IllegalArgumentException(
                    "Only BIOMETRIC_STRONG and DEVICE_CREDENTIAL authenticators may be used.");
        }
        return BIOMETRIC_NO_AUTHENTICATION;
    }

    public android.hardware.biometrics.BiometricManager.Strings getStrings(int p0) {
        throw new droiduin.NotImplemented("android.hardware.biometrics.BiometricManager#getStrings(int)");
    }

    public static interface Authenticators {
        public static final int BIOMETRIC_STRONG = 15;
        public static final int BIOMETRIC_WEAK = 255;
        public static final int DEVICE_CREDENTIAL = 32768;
        public static final int IDENTITY_CHECK = 65536;
    }

    public static class Strings {
        Strings() {
        }
        public CharSequence getButtonLabel() {
            throw new droiduin.NotImplemented("android.hardware.biometrics.BiometricManager.Strings#getButtonLabel()");
        }
        public CharSequence getPromptMessage() {
            throw new droiduin.NotImplemented("android.hardware.biometrics.BiometricManager.Strings#getPromptMessage()");
        }
        public CharSequence getSettingName() {
            throw new droiduin.NotImplemented("android.hardware.biometrics.BiometricManager.Strings#getSettingName()");
        }
    }
}
