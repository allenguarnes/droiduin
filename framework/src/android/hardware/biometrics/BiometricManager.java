package android.hardware.biometrics;

/**
 * Authenticating the desktop's user, as AOSP's auth service answers for the device's: the
 * device credential is the desktop's password prompt (polkit), biometrics are its fingerprint
 * reader (fprintd) once a finger is enrolled ({@code crates/droiduin/src/host_auth.rs}).
 * Without them this is a device without biometric sensors and without a screen lock: asking for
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
        if (Host.usable(authenticators) != 0) {
            return BIOMETRIC_SUCCESS;
        }
        return (authenticators & Authenticators.DEVICE_CREDENTIAL) != 0
                ? BIOMETRIC_ERROR_NONE_ENROLLED
                : BIOMETRIC_ERROR_NO_HARDWARE;
    }

    /** Whether the user has a credential: {@code KeyguardManager.isDeviceSecure}. */
    @droiduin.Internal
    public static boolean isDeviceSecure() {
        return (Host.available() & Host.CREDENTIAL) != 0;
    }

    /**
     * Whether the user enrolled a finger: {@code PackageManager.FEATURE_FINGERPRINT}. Never
     * asks the user for anything.
     */
    @droiduin.Internal
    public static boolean hasBiometric() {
        return (Host.available() & Host.BIOMETRIC) != 0;
    }

    /**
     * When the user last authenticated with one of {@code authenticators}, on
     * {@code SystemClock.elapsedRealtime}'s clock. Only authentications this process asked for
     * are known, so not the desktop's own unlocking or another app's.
     */
    public long getLastAuthenticationTime(int authenticators) {
        final int allowed = Authenticators.DEVICE_CREDENTIAL | Authenticators.BIOMETRIC_STRONG;
        if (authenticators == 0 || (allowed & authenticators) != authenticators) {
            throw new IllegalArgumentException(
                    "Only BIOMETRIC_STRONG and DEVICE_CREDENTIAL authenticators may be used.");
        }
        int types = ((authenticators & Authenticators.DEVICE_CREDENTIAL) != 0
                ? BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL : 0)
                | ((authenticators & Authenticators.BIOMETRIC_STRONG) != 0
                ? BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC : 0);
        return droiduin.security.UserAuth.lastTime(types, BIOMETRIC_NO_AUTHENTICATION);
    }

    public android.hardware.biometrics.BiometricManager.Strings getStrings(int p0) {
        throw new droiduin.NotImplemented("android.hardware.biometrics.BiometricManager#getStrings(int)");
    }

    /** The desktop's user authentication. */
    static final class Host {
        static {
            droiduin.Native.bind(Host.class);
        }

        static final int CREDENTIAL = 1;
        static final int BIOMETRIC = 2;

        /** Stands in for the natives (unit tests). */
        interface Backend {
            /** {@link #CREDENTIAL} and {@link #BIOMETRIC}, as the user has them. */
            int available();

            /** Starts asking the user: a handle for the others, or -1. */
            int begin(boolean biometric, boolean credential);

            /** Waits for a {@code AUTHENTICATION_RESULT_TYPE_*}, or a negated error. */
            int await(int handle);

            /** Ends an {@link #await} on another thread, and the asking. */
            void cancel(int handle);

            void close(int handle);
        }

        static Backend sBackend = new Backend() {
            @Override
            public int available() {
                try {
                    return nAvailable();
                } catch (UnsatisfiedLinkError e) {
                    return 0; // outside Droiduin's runtime
                }
            }

            @Override
            public int begin(boolean biometric, boolean credential) {
                return nBegin(biometric, credential);
            }

            @Override
            public int await(int handle) {
                return nWait(handle);
            }

            @Override
            public void cancel(int handle) {
                nCancel(handle);
            }

            @Override
            public void close(int handle) {
                nClose(handle);
            }
        };

        private Host() {
        }

        static int available() {
            return sBackend.available();
        }

        /** What the user has of what {@code authenticators} allows. */
        static int usable(int authenticators) {
            int allowed = ((authenticators & Authenticators.DEVICE_CREDENTIAL) != 0
                    ? CREDENTIAL : 0)
                    | ((authenticators & Authenticators.BIOMETRIC_WEAK) != 0 ? BIOMETRIC : 0);
            return allowed == 0 ? 0 : allowed & available();
        }

        private static native int nAvailable();
        private static native int nBegin(boolean biometric, boolean credential);
        private static native int nWait(int socket);
        private static native void nCancel(int socket);
        private static native void nClose(int socket);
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
