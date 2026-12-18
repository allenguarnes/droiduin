package com.example.integrity;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.play.core.integrity.protocol.IExpressIntegrityService;
import com.google.android.play.core.integrity.protocol.IExpressIntegrityServiceCallback;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * The client of tests/framework/play-integrity.sh: binds the express Integrity service of
 * com.android.vending twice — once naming microG's class explicitly, once with only the bind
 * action and setPackage — and asks each bind for an express token. A token's JWS is verified
 * against the component's pinned public key, and its payload must report evaluationType
 * BASIC with the verified-boot verdict true; each shape then logs exactly one
 * "PLAY_INTEGRITY_REPORT MEETS_BASIC_INTEGRITY" line (or a FAIL line naming the reason).
 * Without the component installed no bind resolves, and each shape logs
 * "PI_BIND <shape> NO_COMPONENT" instead. See tests/framework/play-integrity.sh.
 */
public class MainActivity extends Activity {
    private static final String TAG = "IntegrityClient";
    private static final String VENDING = "com.android.vending";
    // microG's vending-app service class at v0.3.18.252432, the name a Play-core style client
    // names when it binds the express service explicitly.
    private static final String EXPRESS_CLASS =
            "com.google.android.finsky.expressintegrityservice.ExpressIntegrityService";
    private static final String ACTION =
            "com.google.android.play.core.expressintegrityservice.BIND_EXPRESS_INTEGRITY_SERVICE";

    private static void log(String s) {
        Log.d(TAG, s);
    }

    /** One bind, waited out. */
    private final class Waiter implements ServiceConnection {
        final CountDownLatch connected = new CountDownLatch(1);
        volatile ComponentName name;
        volatile IBinder binder;

        @Override
        public void onServiceConnected(ComponentName n, IBinder service) {
            name = n;
            binder = service;
            connected.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {}
    }

    /** The callback's first reply bundle. */
    private final class Reply extends IExpressIntegrityServiceCallback.Stub {
        final CountDownLatch replied = new CountDownLatch(1);
        volatile Bundle bundle;

        @Override
        public void onRequestExpressIntegrityToken(Bundle b) {
            bundle = b;
            replied.countDown();
        }

        @Override
        public void onWarmUpExpressIntegrityToken(Bundle b) {}

        @Override
        public void onRequestIntegrityToken(Bundle b) {}
    }

    /** One bind shape, its token request, and the report line. */
    private void probe(String shape, Intent intent) throws Exception {
        Waiter w = new Waiter();
        if (!bindService(intent, w, Context.BIND_AUTO_CREATE)) {
            log("PI_BIND " + shape + " NO_COMPONENT");
            return;
        }
        if (!w.connected.await(90, TimeUnit.SECONDS)) {
            log("PI_BIND " + shape + " NO_CONNECT");
            log("PLAY_INTEGRITY_REPORT FAIL connect_timeout " + shape);
            return;
        }
        IExpressIntegrityService service = IExpressIntegrityService.Stub.asInterface(w.binder);
        Bundle request = new Bundle();
        request.putString("package.name", getPackageName());
        request.putString("nonce", "pi-" + shape + "-" + System.currentTimeMillis());
        request.putLong("cloud.prj", 123456789012L);
        Reply reply = new Reply();
        try {
            service.requestExpressIntegrityToken(request, reply);
        } catch (RemoteException e) {
            log("PI_BIND " + shape + " DEAD " + e);
            log("PLAY_INTEGRITY_REPORT FAIL binder_dead " + shape);
            unbindService(w);
            return;
        }
        if (!reply.replied.await(20, TimeUnit.SECONDS)) {
            log("PI_BIND " + shape + " NO_REPLY");
            log("PLAY_INTEGRITY_REPORT FAIL callback_timeout " + shape);
            unbindService(w);
            return;
        }
        unbindService(w);
        Bundle result = reply.bundle;
        String token = result == null ? null : result.getString("token");
        if (token == null) {
            log("PI_BIND " + shape + " SERVICE_ERROR "
                    + (result == null ? "no bundle" : result.getInt("error", -100)));
            log("PLAY_INTEGRITY_REPORT FAIL service_error " + shape);
            return;
        }
        log("PI_BIND " + shape + " TOKEN_OK");
        String bad = verdict(token);
        if (bad == null) {
            log("PLAY_INTEGRITY_REPORT MEETS_BASIC_INTEGRITY");
        } else {
            log("PLAY_INTEGRITY_REPORT FAIL " + bad + " " + shape);
        }
    }

    /** null when the JWS verifies under the pinned key and its verdicts say basic integrity. */
    private String verdict(String token) {
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            return "bad_jws";
        }
        byte[] signature;
        String payload;
        try {
            signature = Base64.getUrlDecoder().decode(parts[2]);
            payload = new String(Base64.getUrlDecoder().decode(parts[1]),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | NullPointerException e) {
            return "bad_base64";
        }
        if (signature.length != 64) {
            return "bad_signature_form";
        }
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(pinnedKey());
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(toDer(signature))) {
                return "bad_signature";
            }
        } catch (Exception e) {
            return "signature_check_" + e.getClass().getSimpleName();
        }
        try {
            JSONObject verdicts = new JSONObject(payload).optJSONObject("verdicts");
            if (verdicts == null) {
                return "no_verdicts";
            }
            if (!"BASIC".equals(verdicts.optString("evaluationType"))) {
                return "evaluationType=" + verdicts.optString("evaluationType");
            }
            if (!verdicts.optBoolean("isVerifiedBootParamsTextuallyIntended")) {
                return "verified_boot_verdict_false";
            }
            if (!getPackageName().equals(new JSONObject(payload).optString("packageName"))) {
                return "packageName_mismatch";
            }
        } catch (Exception e) {
            return "payload_" + e.getClass().getSimpleName();
        }
        return null;
    }

    private volatile PublicKey key;

    /** The pinned token key: the public key of the component repo's token-signing.p12 cert. */
    private PublicKey pinnedKey() throws Exception {
        PublicKey k = key;
        if (k != null) {
            return k;
        }
        byte[] der = readRaw(R.raw.token_pubkey);
        k = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
        key = k;
        return k;
    }

    private byte[] readRaw(int id) throws Exception {
        try (InputStream in = getResources().openRawResource(id)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n = in.read(buf); n >= 0; n = in.read(buf)) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /**
     * The JWS raw 64-byte r||s signature as the DER SEQUENCE JCA expects: each 32-byte half
     * becomes an INTEGER, stripped of leading zeros and given a sign byte when needed.
     */
    private static byte[] toDer(byte[] raw) {
        byte[] r = derInteger(raw, 0);
        byte[] s = derInteger(raw, 32);
        byte[] der = new byte[2 + r.length + s.length];
        der[0] = 0x30;
        der[1] = (byte) (r.length + s.length);
        System.arraycopy(r, 0, der, 2, r.length);
        System.arraycopy(s, 0, der, 2 + r.length, s.length);
        return der;
    }

    private static byte[] derInteger(byte[] raw, int at) {
        int start = at;
        while (start < at + 31 && raw[start] == 0x00) {
            start++;
        }
        boolean sign = (raw[start] & 0x80) != 0;
        byte[] out = new byte[2 + (at + 32 - start) + (sign ? 1 : 0)];
        out[0] = 0x02;
        out[1] = (byte) (at + 32 - start + (sign ? 1 : 0));
        System.arraycopy(raw, start, out, 2 + (sign ? 1 : 0), at + 32 - start);
        return out;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    probe("explicit", new Intent(ACTION).setComponent(
                            new ComponentName(VENDING, EXPRESS_CLASS)));
                    probe("setpackage", new Intent(ACTION).setPackage(VENDING));
                } catch (Exception e) {
                    log("error " + e);
                }
                finish();
            }
        }).start();
    }
}
