package com.example.dns;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Looks host names up over and over for tests/framework/dns.sh, which changes the DNS
 * settings while it runs: each round resolves every name of the {@code names} extra
 * (comma-separated) with {@link InetAddress#getAllByName} and logs
 * {@code <name>=<addresses, sorted and comma-separated, or the exception's class> ...}
 * (tag Dns) whenever that line changes. The test runs it with the JDK's address cache off.
 */
public class MainActivity extends Activity {
    static final String TAG = "Dns";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String extra = getIntent().getStringExtra("names");
        final String[] names = extra == null ? new String[0] : extra.split(",");
        Thread probe = new Thread(new Runnable() {
            @Override
            public void run() {
                String last = null;
                while (true) {
                    StringBuilder line = new StringBuilder();
                    for (String name : names) {
                        if (line.length() > 0) {
                            line.append(' ');
                        }
                        line.append(name).append('=').append(resolve(name));
                    }
                    if (!line.toString().equals(last)) {
                        last = line.toString();
                        Log.d(TAG, last);
                    }
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "probe");
        probe.setDaemon(true);
        probe.start();
    }

    private static String resolve(String name) {
        try {
            List<String> found = new ArrayList<>();
            for (InetAddress a : InetAddress.getAllByName(name)) {
                found.add(a.getHostAddress());
            }
            Collections.sort(found);
            StringBuilder out = new StringBuilder();
            for (String a : found) {
                if (out.length() > 0) {
                    out.append(',');
                }
                out.append(a);
            }
            return out.toString();
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }
}
