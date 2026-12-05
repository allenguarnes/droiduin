package com.example.tls;

import android.net.ssl.SSLSockets;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.net.ssl.HandshakeCompletedEvent;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Asks a TLS server that offers h2 and http/1.1 for h2 through each way Android apps' network
 * stacks turn ALPN on, over an {@code SSLContext.getInstance("TLS")} that trusts the server's
 * certificate (as an app's own pinned or custom-trust client makes it): the platform API
 * ({@code android.net.ssl.SSLSockets} with {@code SSLParameters}, OkHttp 4/5's Android 10
 * path), Conscrypt's hidden socket methods (OkHttp 3's {@code AndroidPlatform}, looked up as
 * its {@code OptionalMethod} does: public methods of the socket's class), HttpsURLConnection,
 * and OkHttp itself (each version in a class loader of its own). One line per stack; one more
 * for a handshake listener that checks the finished session with the default hostname
 * verifier, as certificate pinning libraries do. Then the
 * same server over plain {@code http:} through HttpURLConnection and each OkHttp: the app
 * targets API 35 and has no network security config, so cleartext traffic is not permitted
 * and the stacks that honor the policy refuse before connecting.
 */
public final class Probe {
    /** Where the probe's lines go. */
    public interface Out {
        void line(String line);
    }

    private static final String[] PROTOCOLS = {"h2", "http/1.1"};

    private final String host;
    private final int port;
    private final SSLContext tls;
    private final X509TrustManager trust;
    private final Out out;

    public Probe(String host, int port, byte[] cert, Out out) throws Exception {
        this.host = host;
        this.port = port;
        this.out = out;
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setCertificateEntry("server", CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(cert)));
        TrustManagerFactory tmf =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(store);
        TrustManager[] tms = tmf.getTrustManagers();
        trust = (X509TrustManager) tms[0];
        tls = SSLContext.getInstance("TLS");
        tls.init(null, tms, null);
    }

    /** Runs every stack: the OkHttp ones from {@code okhttp} (name to its class loader). */
    public void run(Map<String, ClassLoader> okhttp) {
        try (SSLSocket socket = socket()) {
            out.line("context provider=" + tls.getProvider().getName() + " socket="
                    + socket.getClass().getName());
        } catch (Exception e) {
            failed("context", e);
        }
        try {
            sslSockets();
        } catch (Exception e) {
            failed("sslsockets", e);
        }
        try {
            conscrypt();
        } catch (Exception e) {
            failed("conscrypt", e);
        }
        try {
            listener();
        } catch (Exception e) {
            failed("listener", e);
        }
        try {
            urlConnection();
        } catch (Exception e) {
            failed("httpsurlconnection", e);
        }
        for (Map.Entry<String, ClassLoader> e : okhttp.entrySet()) {
            try {
                Method fetch = e.getValue().loadClass("com.example.tls.okhttp.Runner").getMethod(
                        "fetch", String.class, javax.net.ssl.SSLSocketFactory.class,
                        X509TrustManager.class);
                out.line(e.getKey() + " "
                        + fetch.invoke(null, url(), tls.getSocketFactory(), trust));
            } catch (Exception x) {
                failed(e.getKey(), x);
            }
        }
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(cleartextUrl()).openConnection();
            out.line("httpurlconnection cleartext code=" + c.getResponseCode());
        } catch (Exception e) {
            failed("httpurlconnection cleartext", e);
        }
        for (Map.Entry<String, ClassLoader> e : okhttp.entrySet()) {
            try {
                Method fetch = e.getValue().loadClass("com.example.tls.okhttp.Runner").getMethod(
                        "fetch", String.class, javax.net.ssl.SSLSocketFactory.class,
                        X509TrustManager.class);
                out.line(e.getKey() + " cleartext "
                        + fetch.invoke(null, cleartextUrl(), tls.getSocketFactory(), trust));
            } catch (Exception x) {
                failed(e.getKey() + " cleartext", x);
            }
        }
    }

    private String url() {
        return "https://" + host + ":" + port + "/";
    }

    private String cleartextUrl() {
        return "http://" + host + ":" + port + "/";
    }

    private SSLSocket socket() throws Exception {
        return (SSLSocket) tls.getSocketFactory().createSocket(host, port);
    }

    /** The platform API: OkHttp 4/5's Android10SocketAdapter. */
    private void sslSockets() throws Exception {
        try (SSLSocket socket = socket()) {
            boolean supported = SSLSockets.isSupportedSocket(socket);
            if (supported) {
                SSLSockets.setUseSessionTickets(socket, true);
            }
            SSLParameters params = socket.getSSLParameters();
            params.setApplicationProtocols(PROTOCOLS);
            socket.setSSLParameters(params);
            socket.startHandshake();
            out.line("sslsockets supported=" + supported + " protocol="
                    + socket.getApplicationProtocol() + " keying=" + SSLSockets
                            .exportKeyingMaterial(socket, "EXPORTER-probe", null, 16).length);
        }
    }

    /** Conscrypt's hidden methods, as OkHttp 3's AndroidPlatform finds and calls them. */
    private void conscrypt() throws Exception {
        try (SSLSocket socket = socket()) {
            Method tickets = method(socket, "setUseSessionTickets", boolean.class);
            Method hostname = method(socket, "setHostname", String.class);
            Method setAlpn = method(socket, "setAlpnProtocols", byte[].class);
            Method getAlpn = method(socket, "getAlpnSelectedProtocol");
            List<String> found = new ArrayList<>();
            for (Method m : new Method[] {tickets, hostname, setAlpn, getAlpn}) {
                if (m != null) {
                    found.add(m.getName());
                }
            }
            if (tickets != null) {
                tickets.invoke(socket, true);
            }
            if (hostname != null) {
                hostname.invoke(socket, host);
            }
            if (setAlpn != null) {
                setAlpn.invoke(socket, (Object) lengthPrefixed(PROTOCOLS));
            }
            socket.startHandshake();
            byte[] selected = getAlpn == null ? null : (byte[]) getAlpn.invoke(socket);
            out.line("conscrypt methods=" + (found.isEmpty() ? "none" : String.join(",", found))
                    + " protocol=" + (selected == null ? null
                            : new String(selected, StandardCharsets.UTF_8)));
        }
    }

    /**
     * A pinning library's check after the handshake: a listener on the platform socket asks
     * the default hostname verifier about the event's session, for the server's name and for
     * another one.
     */
    private void listener() throws Exception {
        java.util.concurrent.CompletableFuture<HandshakeCompletedEvent> done =
                new java.util.concurrent.CompletableFuture<>();
        try (SSLSocket socket = socket()) {
            socket.addHandshakeCompletedListener(done::complete);
            socket.startHandshake();
            HandshakeCompletedEvent event = done.get(30, java.util.concurrent.TimeUnit.SECONDS);
            HostnameVerifier verifier = HttpsURLConnection.getDefaultHostnameVerifier();
            out.line("listener socket=" + (event.getSocket() == socket ? "same" : "other")
                    + " verifier=" + verifier.getClass().getName()
                    + " " + host + "=" + verifier.verify(host, event.getSession())
                    + " example.com=" + verifier.verify("example.com", event.getSession()));
        }
    }

    /** OkHttp's OptionalMethod: a public method of a public class, or none. */
    private static Method method(Object target, String name, Class<?>... params) {
        try {
            Method m = target.getClass().getMethod(name, params);
            if (Modifier.isPublic(m.getModifiers())
                    && Modifier.isPublic(m.getDeclaringClass().getModifiers())) {
                return m;
            }
        } catch (NoSuchMethodException e) {
            // Not this socket's.
        }
        return null;
    }

    private static byte[] lengthPrefixed(String[] protocols) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String p : protocols) {
            out.write(p.length());
            out.write(p.getBytes(StandardCharsets.US_ASCII), 0, p.length());
        }
        return out.toByteArray();
    }

    private void urlConnection() throws Exception {
        HttpsURLConnection c = (HttpsURLConnection) new URL(url()).openConnection();
        c.setSSLSocketFactory(tls.getSocketFactory());
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            for (int n; (n = in.read(buf)) > 0; ) {
                body.write(buf, 0, n);
            }
            out.line("httpsurlconnection body=" + body.toString("UTF-8"));
        } finally {
            c.disconnect();
        }
    }

    private void failed(String stack, Throwable e) {
        while (e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null) {
            e = e.getCause();
        }
        out.line(stack + " failed " + e);
    }
}
