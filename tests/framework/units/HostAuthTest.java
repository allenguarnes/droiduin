import android.app.KeyguardManager;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricManager.Authenticators;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * KeyguardManager, BiometricManager and BiometricPrompt over a stand-in for the desktop's user
 * authentication, and without one (headless), where the device is not secure.
 */
public class HostAuthTest {
    static final int CREDENTIAL = 1;
    static final int BIOMETRIC = 2;

    static volatile int available;
    /** What the user's answer is; {@link #HANG} until cancelled. */
    static volatile int answer;
    static final int HANG = 1000;
    static volatile String began;
    static volatile Thread waited;
    static CountDownLatch asking;
    static CountDownLatch cancelled;
    static CountDownLatch closed;

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        KeyguardManager km = KeyguardManager.get();
        BiometricManager bm = BiometricManager.get();
        int both = Authenticators.BIOMETRIC_STRONG | Authenticators.DEVICE_CREDENTIAL;

        check(!km.isDeviceSecure() && !km.isKeyguardSecure(), "headless is not secure");
        check(km.createConfirmDeviceCredentialIntent("Title", "Why") == null,
                "headless confirmation");
        check(bm.canAuthenticate(both) == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
                "headless credential");
        check(bm.canAuthenticate() == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
                "headless biometric");

        mock();
        lastTime(bm);
        available = CREDENTIAL;
        check(km.isDeviceSecure() && km.isKeyguardSecure() && !km.isDeviceLocked(), "secure");
        check(bm.canAuthenticate(both) == BiometricManager.BIOMETRIC_SUCCESS, "credential");
        check(bm.canAuthenticate(Authenticators.BIOMETRIC_WEAK)
                == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, "no biometric");
        Intent confirm = km.createConfirmDeviceCredentialIntent("Title", null);
        check("android.app.action.CONFIRM_DEVICE_CREDENTIAL".equals(confirm.getAction())
                && "Title".equals(confirm.getCharSequenceExtra("android.app.extra.TITLE"))
                && !confirm.hasExtra("android.app.extra.DESCRIPTION"), "confirmation: " + confirm);
        available = BIOMETRIC;
        check(!km.isDeviceSecure(), "a finger is no credential");
        check(km.createConfirmDeviceCredentialIntent(null, null) == null,
                "no confirmation with a finger only");
        check(bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS, "biometric");
        check(bm.canAuthenticate(both) == BiometricManager.BIOMETRIC_SUCCESS, "either");
        check(bm.canAuthenticate(Authenticators.DEVICE_CREDENTIAL)
                == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, "no credential");

        BiometricPrompt.CryptoObject crypto = new BiometricPrompt.CryptoObject(
                javax.crypto.Mac.getInstance("HmacSHA256"));
        available = CREDENTIAL | BIOMETRIC;
        answer = BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC;
        check(ask(prompt(0), crypto).equals("ok 2 true"), "crypto");
        check(began.equals("true false"), "biometric only: " + began);
        check(waited != Thread.currentThread(), "waited off the caller's thread");
        answer = BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL;
        check(ask(prompt(both), null).equals("ok 1 false"), "credential result");
        check(began.equals("true true"), "both: " + began);
        available = CREDENTIAL;
        check(ask(prompt(both), null).equals("ok 1 false") && began.equals("false true"),
                "only what the user has: " + began);
        check(ask(prompt(0), null).equals("error 12 Biometric hardware unavailable"),
                "not available");
        answer = -BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED;
        check(ask(prompt(both), null).equals("error 10 Authentication canceled"), "dismissed");

        // Cancelling ends the wait and reports nothing.
        answer = HANG;
        BlockingQueue<String> results = new LinkedBlockingQueue<>();
        CancellationSignal cancel = new CancellationSignal();
        reset();
        CountDownLatch executed = new CountDownLatch(1);
        prompt(both).authenticate(cancel, r -> {
            r.run();
            executed.countDown();
        }, callback(results));
        await(asking, "asking");
        cancel.cancel();
        await(cancelled, "cancelled");
        await(closed, "closed");
        await(executed, "executed");
        check(results.isEmpty(), "cancelled reports nothing: " + results);
        System.out.println("ok HostAuthTest");
    }

    /** getLastAuthenticationTime, while nobody has authenticated in this process yet. */
    private static void lastTime(BiometricManager bm) throws Exception {
        available = CREDENTIAL | BIOMETRIC;
        int credential = Authenticators.DEVICE_CREDENTIAL;
        int biometric = Authenticators.BIOMETRIC_STRONG;
        long never = BiometricManager.BIOMETRIC_NO_AUTHENTICATION;
        answer = -BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED;
        ask(prompt(credential), null);
        for (int types : new int[] {credential, biometric, credential | biometric}) {
            check(bm.getLastAuthenticationTime(types) == never, "never authenticated: " + types);
        }

        long before = SystemClock.elapsedRealtime();
        answer = BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL;
        check(ask(prompt(credential), null).equals("ok 1 false"), "password");
        long password = bm.getLastAuthenticationTime(credential);
        check(password >= before && password <= SystemClock.elapsedRealtime(),
                "password at " + password + ", asked at " + before);
        check(bm.getLastAuthenticationTime(biometric) == never, "a password is no biometric");
        check(bm.getLastAuthenticationTime(credential | biometric) == password, "either: password");

        Thread.sleep(5); // so that the two times differ
        before = SystemClock.elapsedRealtime();
        answer = BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC;
        check(ask(prompt(biometric), null).equals("ok 2 false"), "finger");
        long finger = bm.getLastAuthenticationTime(biometric);
        check(finger >= before && finger <= SystemClock.elapsedRealtime(),
                "finger at " + finger + ", asked at " + before);
        check(bm.getLastAuthenticationTime(credential) == password, "a finger is no password");
        check(bm.getLastAuthenticationTime(credential | biometric) == finger, "either: the later");

        for (int types : new int[] {0, Authenticators.BIOMETRIC_WEAK,
                credential | Authenticators.BIOMETRIC_WEAK}) {
            try {
                bm.getLastAuthenticationTime(types);
                check(false, "took authenticators " + types);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    static void await(CountDownLatch latch, String what) throws Exception {
        check(latch.await(10, TimeUnit.SECONDS), what);
    }

    static void reset() {
        asking = new CountDownLatch(1);
        cancelled = new CountDownLatch(1);
        closed = new CountDownLatch(1);
    }

    static BiometricPrompt prompt(int authenticators) {
        Executor direct = Runnable::run;
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(null).setTitle("Unlock")
                .setAllowedAuthenticators(authenticators);
        return (authenticators & Authenticators.DEVICE_CREDENTIAL) != 0 ? b.build()
                : b.setNegativeButton("Cancel", direct, (d, w) -> {}).build();
    }

    static String ask(BiometricPrompt prompt, BiometricPrompt.CryptoObject crypto)
            throws Exception {
        reset();
        BlockingQueue<String> results = new LinkedBlockingQueue<>();
        if (crypto != null) {
            prompt.authenticate(crypto, new CancellationSignal(), Runnable::run,
                    callback(results));
        } else {
            prompt.authenticate(new CancellationSignal(), Runnable::run, callback(results));
        }
        String result = results.poll(10, TimeUnit.SECONDS);
        check(result != null, "no result");
        return result;
    }

    static BiometricPrompt.AuthenticationCallback callback(BlockingQueue<String> results) {
        return new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                results.add("ok " + result.getAuthenticationType() + " "
                        + (result.getCryptoObject() != null));
            }

            @Override
            public void onAuthenticationError(int code, CharSequence message) {
                results.add("error " + code + " " + message);
            }
        };
    }

    /** Puts the stand-in in place of the natives. */
    static void mock() throws Exception {
        Class<?> backend = Class.forName(
                "android.hardware.biometrics.BiometricManager$Host$Backend");
        Field field = Class.forName("android.hardware.biometrics.BiometricManager$Host")
                .getDeclaredField("sBackend");
        field.setAccessible(true);
        field.set(null, Proxy.newProxyInstance(backend.getClassLoader(),
                new Class<?>[] {backend}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "available":
                            return available;
                        case "begin":
                            began = args[0] + " " + args[1];
                            return 7;
                        case "await":
                            waited = Thread.currentThread();
                            asking.countDown();
                            if (answer == HANG) {
                                cancelled.await();
                                return -BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE;
                            }
                            return answer;
                        case "cancel":
                            cancelled.countDown();
                            return null;
                        case "close":
                            closed.countDown();
                            return null;
                        default:
                            throw new AssertionError(method);
                    }
                }));
    }
}
