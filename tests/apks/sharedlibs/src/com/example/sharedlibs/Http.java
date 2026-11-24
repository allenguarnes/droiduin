package com.example.sharedlibs;

import org.apache.http.HttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.InputStreamEntity;
import org.apache.http.impl.client.DefaultHttpClient;
import org.apache.http.util.EntityUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;

/** org.apache.http.legacy against a one-request HTTP server on the loopback interface. */
final class Http {
    /**
     * A GET through HttpURLConnection with chunked streaming set, as the Facebook SDK sends
     * Graph requests: Android sends it without a body (the JDK alone would fail it).
     */
    static String getChunked() throws Exception {
        final ServerSocket server = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        Thread serve = new Thread(new Runnable() {
            @Override
            public void run() {
                try (Socket s = server.accept()) {
                    InputStream in = s.getInputStream();
                    StringBuilder head = new StringBuilder();
                    while (!head.toString().endsWith("\r\n\r\n")) {
                        head.append((char) in.read());
                    }
                    String reply = head.substring(0, head.indexOf(" "));
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + reply.length()
                            + "\r\nConnection: close\r\n\r\n" + reply).getBytes("UTF-8"));
                    out.flush();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        });
        serve.start();
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                    "http://127.0.0.1:" + server.getLocalPort() + "/me").openConnection();
            c.setChunkedStreamingMode(0);
            int code = c.getResponseCode();
            StringBuilder reply = new StringBuilder();
            try (InputStream in = c.getInputStream()) {
                for (int b; (b = in.read()) >= 0; ) {
                    reply.append((char) b);
                }
            }
            return "get " + code + " " + reply;
        } finally {
            serve.join();
            server.close();
        }
    }

    /** POSTs {@code body}; returns the status and the server's reply (what it received). */
    static String post(String body) throws Exception {
        final ServerSocket server = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
        Thread serve = new Thread(new Runnable() {
            @Override
            public void run() {
                try (Socket s = server.accept()) {
                    InputStream in = s.getInputStream();
                    StringBuilder head = new StringBuilder();
                    while (!head.toString().endsWith("\r\n\r\n")) {
                        head.append((char) in.read());
                    }
                    String h = head.toString().toLowerCase();
                    int at = h.indexOf("content-length: ") + "content-length: ".length();
                    int length = Integer.parseInt(h.substring(at, h.indexOf('\r', at)));
                    byte[] got = new byte[length];
                    for (int n = 0; n < length; ) {
                        n += in.read(got, n, length - n);
                    }
                    String reply = "got " + new String(got, "UTF-8");
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + reply.length()
                            + "\r\nConnection: close\r\n\r\n" + reply).getBytes("UTF-8"));
                    out.flush();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        });
        serve.start();
        DefaultHttpClient client = new DefaultHttpClient();
        try {
            HttpPost post = new HttpPost("http://127.0.0.1:" + server.getLocalPort() + "/echo");
            byte[] bytes = body.getBytes("UTF-8");
            post.setEntity(new InputStreamEntity(new ByteArrayInputStream(bytes), bytes.length));
            HttpResponse response = client.execute(post);
            return "http " + response.getStatusLine().getStatusCode() + " "
                    + EntityUtils.toString(response.getEntity());
        } finally {
            client.getConnectionManager().shutdown();
            serve.join();
            server.close();
        }
    }
}
