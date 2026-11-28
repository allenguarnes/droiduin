package droiduin.security.http;

import java.io.IOException;
import java.net.Proxy;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownServiceException;

/**
 * The {@code http:} handler of app processes: the JDK's, whose connections refuse a host the
 * app's network security policy ({@link libcore.net.NetworkSecurityPolicy}) doesn't permit
 * cleartext traffic to, before connecting to it, with the message of Android's
 * HttpURLConnection (OkHttp's). {@code plainConnect0} runs for every new connection, each hop
 * of a redirect included; a reused keep-alive connection goes to the same host.
 *
 * <p>The JDK finds it through {@code java.protocol.handler.pkgs} ({@code droiduin run}) at the
 * first {@code http:} URL, so a process that makes none never loads it. It extends the JDK's
 * internal classes, which the launcher exports to the framework's module only, and is
 * compiled on its own ({@code framework/build.sh}). An app that sets its own
 * {@code URLStreamHandlerFactory} gets what that factory makes, as on Android.
 */
public final class Handler extends sun.net.www.protocol.http.Handler {
    @Override
    protected URLConnection openConnection(URL u, Proxy p) throws IOException {
        return new Connection(u, p, this);
    }

    private static final class Connection extends sun.net.www.protocol.http.HttpURLConnection {
        Connection(URL u, Proxy p, sun.net.www.protocol.http.Handler handler)
                throws IOException {
            super(u, p, handler);
        }

        @Override
        protected void plainConnect0() throws IOException {
            String host = url.getHost();
            if (host.startsWith("[") && host.endsWith("]")) {
                host = host.substring(1, host.length() - 1); // an IPv6 literal
            }
            if (!libcore.net.NetworkSecurityPolicy.getInstance()
                    .isCleartextTrafficPermitted(host)) {
                throw new UnknownServiceException("CLEARTEXT communication to " + host
                        + " not permitted by network security policy");
            }
            super.plainConnect0();
        }
    }
}
