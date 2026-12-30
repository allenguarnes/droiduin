package droiduin.security;

import android.security.keystore.KeyProperties;
import android.security.keystore.UserNotAuthenticatedException;

import java.security.GeneralSecurityException;
import java.security.Signature;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;

/**
 * The user authentications the keystore's authentication-bound keys ({@link AuthBoundKey}) are
 * unlocked by: when the user last authenticated in this process, and how, and which operation a
 * {@code BiometricPrompt.CryptoObject} was unlocked for. The {@code KeyProperties.AUTH_*} bits
 * are {@code BiometricPrompt}'s {@code AUTHENTICATION_RESULT_TYPE_*}.
 *
 * <p>As in Android's keystore2, a key with a validity duration needs an authentication of one of
 * its types within that time when an operation begins; one without needs each operation
 * authenticated by itself.
 */
@droiduin.Internal
public final class UserAuth {
    /** Set while {@link #operation} asks a cipher or the like for its operation. */
    private static final ThreadLocal<Operation[]> ASKING = new ThreadLocal<>();

    /** The last authentication of each type (credential, biometric), null before the first. */
    private static final Moment[] sLast = new Moment[2];

    private UserAuth() {
    }

    /**
     * An instant on both clocks: the monotonic one can't be set back but stops while the PC
     * sleeps, the wall clock doesn't stop.
     */
    private record Moment(long nanos, long millis) {
        static Moment now() {
            return new Moment(System.nanoTime(), System.currentTimeMillis());
        }

        /** Whether it is no more than {@code seconds} ago, by either clock. */
        boolean within(int seconds) {
            Moment now = now();
            return now.nanos - nanos <= seconds * 1_000_000_000L
                    && now.millis - millis <= seconds * 1000L;
        }
    }

    /**
     * The operation {@code crypto} (a cipher, signature, MAC or key agreement) is initialized
     * for, to hand to {@link #authenticated}; null when it isn't one with an
     * authentication-bound key.
     */
    public static Object operation(Object crypto) {
        Operation[] found = new Operation[1];
        ASKING.set(found);
        try {
            // Any getter that reaches the implementation, which then calls Gate.answer.
            if (crypto instanceof Cipher cipher) {
                cipher.getBlockSize();
            } else if (crypto instanceof Signature signature) {
                signature.getParameters();
            } else if (crypto instanceof Mac mac) {
                mac.getMacLength();
            } else if (crypto instanceof KeyAgreement agreement
                    && agreement.getProvider() instanceof KeystoreProvider) {
                // It has no getter; ours takes this as the question, and always throws.
                agreement.generateSecret((String) null);
            }
        } catch (RuntimeException | GeneralSecurityException e) {
            // Our key agreement's, once it answered, or another implementation's, which has no
            // operation of ours.
        } finally {
            ASKING.remove();
        }
        return found[0];
    }

    /**
     * The user authenticated with {@code type} (one {@code KeyProperties.AUTH_*} bit), for
     * {@code operation} (from {@link #operation}) unless that is null.
     */
    public static void authenticated(int type, Object operation) {
        synchronized (sLast) {
            for (int i = 0; i < sLast.length; i++) {
                if ((type & 1 << i) != 0) sLast[i] = Moment.now();
            }
        }
        if (operation instanceof Operation op && (op.key.authType() & type) != 0) {
            op.authorized = true;
        }
    }

    /** Whether the user authenticated with one of {@code types} in the last {@code seconds}. */
    static boolean recent(int types, int seconds) {
        synchronized (sLast) {
            for (int i = 0; i < sLast.length; i++) {
                if ((types & 1 << i) != 0 && sLast[i] != null && sLast[i].within(seconds)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * When the user last authenticated with one of {@code types}, in
     * {@code SystemClock.elapsedRealtime} milliseconds; {@code never} if they didn't.
     */
    public static long lastTime(int types, long never) {
        synchronized (sLast) {
            Moment last = null;
            for (int i = 0; i < sLast.length; i++) {
                if ((types & 1 << i) != 0 && sLast[i] != null
                        && (last == null || sLast[i].nanos - last.nanos > 0)) {
                    last = sLast[i];
                }
            }
            // elapsedRealtime is nanoTime in milliseconds.
            return last == null ? never : last.nanos / 1_000_000L;
        }
    }

    static UserNotAuthenticatedException notAuthenticated() {
        return new UserNotAuthenticatedException("User not authenticated");
    }

    /** One use of a key, from its initialization to its result. */
    private static final class Operation {
        final AuthBoundKey key;
        volatile boolean authorized;

        Operation(AuthBoundKey key) {
            this.key = key;
        }
    }

    /** What a cipher, signature, MAC or key agreement asks before it uses its key. */
    static final class Gate {
        /** Null with a key that needs no authentication. */
        private Operation mOperation;

        /**
         * Begins an operation with {@code key} and returns the key for the JDK's implementation.
         * One with a validity duration needs its authentication now, as on Android; one
         * without is only authenticated afterwards ({@link #check}).
         */
        java.security.Key begin(java.security.Key key) throws UserNotAuthenticatedException {
            mOperation = null;
            if (!(key instanceof AuthBoundKey bound)) return key;
            Operation op = new Operation(bound);
            if (bound.authSeconds() > 0) {
                if (!recent(bound.authType(), bound.authSeconds())) throw notAuthenticated();
                op.authorized = true;
            }
            mOperation = op;
            return bound.material();
        }

        /** Throws unless the operation is authenticated. */
        void check() throws UserNotAuthenticatedException {
            Operation op = mOperation;
            if (op == null || op.authorized) return;
            int seconds = op.key.authSeconds();
            if (seconds <= 0 || !recent(op.key.authType(), seconds)) throw notAuthenticated();
            op.authorized = true;
        }

        /** The operation ended: the next one with the same key is authenticated anew. */
        void end() {
            if (mOperation != null) mOperation = new Operation(mOperation.key);
        }

        /** Answers {@link UserAuth#operation}, when that is asking. */
        void answer() {
            Operation[] asking = ASKING.get();
            if (asking != null) asking[0] = mOperation;
        }
    }
}
