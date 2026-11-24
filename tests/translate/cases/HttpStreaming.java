// HTTP streaming modes: the translator turns HttpURLConnection.setChunkedStreamingMode/
// setFixedLengthStreamingMode and URLConnection.setDoOutput into calls of
// droiduin.runtime.UrlConnections with the receiver first, which applies a streaming mode
// only once output is on (Android ignores one on a request without a body, where the JDK
// fails it: tests/framework/sharedlibs.sh checks that). Here both halves agree: a mode set
// before or after setDoOutput(true) is used, and a request without one is plain.
//@runtime UrlConnections
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;

public class HttpStreaming {
    /** Serves one request; answers with its method, framing and body. */
    static Thread serve(final ServerSocket server) {
        Thread t = new Thread(() -> {
            try (Socket s = server.accept()) {
                InputStream in = s.getInputStream();
                StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n")) {
                    head.append((char) in.read());
                }
                String h = head.toString().toLowerCase();
                String framing = h.contains("transfer-encoding: chunked") ? "chunked"
                        : h.contains("content-length: ") ? "length" : "none";
                StringBuilder body = new StringBuilder();
                if (framing.equals("chunked")) {
                    for (;;) {
                        StringBuilder size = new StringBuilder();
                        for (int c; (c = in.read()) != '\n'; ) {
                            if (c != '\r') {
                                size.append((char) c);
                            }
                        }
                        int n = Integer.parseInt(size.toString().trim(), 16);
                        for (int i = 0; i < n; i++) {
                            body.append((char) in.read());
                        }
                        in.read();
                        in.read();
                        if (n == 0) {
                            break;
                        }
                    }
                } else if (framing.equals("length")) {
                    int at = h.indexOf("content-length: ") + 16;
                    int n = Integer.parseInt(h.substring(at, h.indexOf('\r', at)));
                    for (int i = 0; i < n; i++) {
                        body.append((char) in.read());
                    }
                }
                String reply = head.substring(0, head.indexOf(" ")) + " " + framing + " [" + body + "]";
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + reply.length()
                        + "\r\nConnection: close\r\n\r\n" + reply).getBytes("UTF-8"));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        t.start();
        return t;
    }

    interface Setup {
        void apply(HttpURLConnection c) throws Exception;
    }

    static void request(String what, Setup setup, String body) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread t = serve(server);
            HttpURLConnection c = (HttpURLConnection)
                    new URL("http://127.0.0.1:" + server.getLocalPort() + "/").openConnection();
            setup.apply(c);
            if (body != null) {
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes("UTF-8"));
                }
            }
            StringBuilder reply = new StringBuilder();
            try (InputStream in = c.getInputStream()) {
                for (int b; (b = in.read()) >= 0; ) {
                    reply.append((char) b);
                }
            }
            System.out.println(what + ": " + c.getResponseCode() + " " + reply);
            t.join();
        }
    }

    public static void main(String[] args) throws Exception {
        request("get", c -> {}, null);
        request("chunked after output", c -> {
            c.setDoOutput(true);
            c.setChunkedStreamingMode(0);
        }, "abc");
        request("chunked before output", c -> {
            c.setChunkedStreamingMode(4);
            c.setDoOutput(true);
        }, "abcdef");
        request("fixed before output", c -> {
            c.setFixedLengthStreamingMode(2);
            URLConnection u = c;
            u.setDoOutput(true);
        }, "hi");
        request("fixed long", c -> {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(3L);
        }, "xyz");
        request("no mode", c -> c.setDoOutput(true), "plain");
    }
}
