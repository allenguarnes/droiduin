package test.overlay.client;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import java.security.MessageDigest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The client of tests/framework/overlay.sh: binds services through the broker and logs one
 * "D/OverlayClient:" line per check — which component each bind connects to, what
 * resolveService says, and the component package's signing certificates. The test runs the
 * app again after the component was removed: the same checks must then reach the target
 * package's own service.
 */
public class MainActivity extends Activity {
    private static final String TAG = "OverlayClient";
    private static final String P = "test.overlay.provider";
    private static final String T = "test.overlay.target";
    private static final String GMS = "com.google.android.gms";
    private static final String MAIN = "com.example.overlay.MAIN";
    private static final String NONE = "com.example.overlay.NONE";
    private static final String PLAIN = "com.example.overlay.PLAIN";
    private static final String STATE = "com.google.android.gms.trustagent.StateApi";

    private static void log(String s) {
        Log.d(TAG, s);
    }

    /** One bind, waited out: what onServiceConnected reports as the connected component. */
    private final class Waiter implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        volatile ComponentName name;

        @Override
        public void onServiceConnected(ComponentName n, IBinder service) {
            name = n;
            connected.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {}
    }

    private void bind(String label, Intent intent) throws InterruptedException {
        intent.putExtra("caller", getPackageName());
        Waiter w = new Waiter();
        boolean accepted = bindService(intent, w, Context.BIND_AUTO_CREATE);
        if (!accepted) {
            log("bind " + label + " refused");
            return;
        }
        if (!w.connected.await(90, TimeUnit.SECONDS)) {
            log("bind " + label + " timeout");
            return;
        }
        log("bind " + label + " -> " + w.name.getPackageName() + "/"
                + w.name.getClassName());
        unbindService(w);
    }

    private void resolve(String label, Intent intent) {
        ResolveInfo ri = getPackageManager().resolveService(intent, 0);
        log("resolve " + label + " -> " + (ri == null ? "none"
                : ri.serviceInfo.packageName + "/" + ri.serviceInfo.name));
    }

    private void signatures(String label, String pkg) {
        PackageInfo info;
        try {
            info = getPackageManager().getPackageInfo(pkg,
                    PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException e) {
            log("signatures " + label + " missing");
            return;
        }
        StringBuilder hashes = new StringBuilder();
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            for (Signature s : info.signatures) {
                hashes.append(' ');
                for (byte b : sha256.digest(s.toByteArray())) {
                    hashes.append(String.format("%02x", b));
                }
            }
        } catch (Exception e) {
            log("signatures " + label + " error " + e);
            return;
        }
        log("signatures " + label + " n=" + info.signatures.length + hashes
                + " multiple=" + (info.signingInfo == null ? "null"
                        : String.valueOf(info.signingInfo.hasMultipleSigners()))
                + " installer=" + getPackageManager().getInstallerPackageName(pkg));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    checks();
                } catch (Exception e) {
                    log("error " + e);
                }
                finish();
            }
        }).start();
    }

    private void checks() throws Exception {
        // A bind naming a package that is not installed at all (com.google.android.gms, as
        // Play Integrity's client names it) and the action its overlay meta-data claims.
        bind("gms", new Intent(STATE).setComponent(
                new ComponentName(GMS, GMS + ".trustagent.StateApi")));
        // A bind naming the overlaid package's own service for the claimed action: the
        // component's service answers instead.
        bind("main", new Intent(MAIN).setComponent(
                new ComponentName(T, T + ".TargetService")));
        // Implicit, restricted to the package by setPackage: same for the claimed action...
        bind("implicit main", new Intent(MAIN).setPackage(T));
        // ...and not for an action no meta-data claims: the package's own service answers.
        bind("none", new Intent(NONE).setPackage(T));
        // The client app's own droiduin.overlay meta-data, ignored: installed with a plain
        // `droiduin install`, not as a component.
        bind("plain", new Intent(PLAIN).setPackage(T));
        // resolveService finds it as any other package's service (only it has the filter).
        resolve("state", new Intent(STATE));
        // startService follows the same redirect.
        Intent start = new Intent(MAIN).setComponent(new ComponentName(T, T + ".TargetService"))
                .putExtra("caller", getPackageName());
        ComponentName started = startService(start);
        log("started -> " + (started == null ? "none"
                : started.getPackageName() + "/" + started.getClassName()));
        stopService(start);
        // The component presents Google's pinned certificate (FAKE_PACKAGE_SIGNATURE);
        // packages.list records droiduin-component as its installer, which
        // getInstallerPackageName hides from apps (as it hides adb installs).
        signatures("provider", P);
        signatures("target", T);
    }
}
