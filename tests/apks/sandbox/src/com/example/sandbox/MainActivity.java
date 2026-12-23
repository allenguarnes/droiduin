package com.example.sandbox;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Probes what the app sees, from Java and from its native library (jni/probe.c), and logs
 * one line per probe (tag Sandbox) for tests/framework/sandbox.sh, then finishes. Extras:
 * {@code secret} (a host file), {@code home} (the host home), {@code bus} (a private bus
 * socket outside the sandbox). The intent's data, if any, is an "open with" file. With
 * the {@code stay} extra it waits for a second "open with" (onNewIntent), logs that file
 * and finishes then; when that intent has a {@code mark} extra, it first writes it to the
 * system setting {@code sandbox_mark} (a request to the sandbox's host process). With the
 * {@code net} extra (a port on the host's loopback where a test server answers) it only
 * probes the network interfaces it can see, by every path an app has, and the network. With
 * the {@code leaks} extra it only logs (tag Leaks) what could name the host's user: its
 * environment, system properties, working directory, mounts and memory map (read from Java
 * and from native code), its own and the {@code android} package's paths, its class
 * loader, {@code /etc/passwd} and {@code /home}, and what the kernel's {@code /proc} gives a
 * child program of PID 1 and of the app's processes; and what {@code /data/system} tells it of
 * other apps: its files, the packages {@code packages.list} names and the apps
 * {@code permissions.toml} has tables for. With the {@code writable} extra it only logs its
 * mounts and every path it may write (access(2) W_OK, links not followed, {@code /proc}
 * skipped): a writable path once, not its writable children on the same file system. With
 * the {@code readable} extra it only logs what it reads of the machine's {@code /proc} files
 * the {@code proc} extra names and of the boot id, which {@code /data} dirs it can list, and
 * every path it may read (access(2) R_OK, links not followed, {@code /proc} skipped; under
 * the trees of programs and of its own data only to the depth {@link #READ_DEPTH} gives),
 * after its cgroup.
 */
public class MainActivity extends Activity {
    static final String TAG = "Sandbox";

    static {
        System.loadLibrary("sandboxprobe");
    }

    static native String nativeRead(String path);

    static native String nativeWrite(String path, String text);

    static native String nativeList(String dir);

    static native String nativeProp(String name);

    static native String nativeNet(String what);

    static native String nativeDbus(String socket, String dest, String path, String iface,
            String member);

    static native String nativeEscape(String what, String arg);

    static native String nativeCpus(boolean pin);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getIntent().getStringExtra("leaks") != null) {
            leaks();
            finish();
            return;
        }
        if (getIntent().getStringExtra("wayland") != null) {
            Log.d(TAG, "escape wayland=" + nativeEscape("wayland", ""));
            finish();
            return;
        }
        if (getIntent().getStringExtra("readable") != null) {
            proc(getIntent().getStringExtra("proc"));
            dataDirs();
            readable();
            finish();
            return;
        }
        if (getIntent().getStringExtra("writable") != null) {
            output(getIntent().getStringExtra("prefix"));
            writable();
            finish();
            return;
        }
        String net = getIntent().getStringExtra("net");
        if (net != null) {
            netProbes(Integer.parseInt(net));
            finish();
            return;
        }
        String secret = getIntent().getStringExtra("secret");
        String home = getIntent().getStringExtra("home");
        String bus = getIntent().getStringExtra("bus");

        Log.d(TAG, "secret java=" + javaRead(secret) + " native=" + nativeRead(secret));
        String[] list = new File(home).list();
        Log.d(TAG, "home java=" + (list == null ? "null" : list.length) + " native="
                + nativeList(home));

        String dl = "/sdcard/Download/";
        new File(dl).mkdirs();
        Log.d(TAG, "download write=" + javaWrite(dl + "java.txt", "j") + ","
                + nativeWrite(dl + "native.txt", "n") + " read=" + javaRead(dl + "native.txt")
                + "," + nativeRead(dl + "java.txt"));
        // The JDK's file store of a file in it (a mapped host folder, maybe on another file
        // system than the volume): shared storage is one mount, as on Android.
        try {
            java.nio.file.FileStore s = java.nio.file.Files.getFileStore(
                    java.nio.file.Paths.get("/storage/emulated/0/Download/java.txt"));
            Log.d("Stores", "download " + s + " type=" + s.type() + " total="
                    + s.getTotalSpace() + " statfs="
                    + (s.getTotalSpace() == new android.os.StatFs(dl).getTotalBytes()));
        } catch (Exception e) {
            Log.d("Stores", "download " + e);
        }

        File ext = getExternalFilesDir(null);
        String extWrite = javaWrite(new File(ext, "ext.txt").getPath(), "x");
        Log.d(TAG, "extfiles write=" + extWrite + " native=" + nativeRead(
                "/sdcard/Android/data/com.example.sandbox/files/ext.txt"));

        // The paths the app is told: Android's, never the prefix's (which names the home).
        android.content.pm.ApplicationInfo ai = getApplicationInfo();
        android.os.storage.StorageVolume volume = getSystemService(
                android.os.storage.StorageManager.class).getPrimaryStorageVolume();
        Log.d(TAG, "paths ext=" + android.os.Environment.getExternalStorageDirectory()
                + " extfiles=" + ext + " download=" + android.os.Environment
                        .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                + " volume=" + volume.getDirectory() + " data=" + getDataDir() + " files="
                + getFilesDir() + " cache=" + getCacheDir() + " codecache=" + getCodeCacheDir()
                + " appdata=" + ai.dataDir + " lib=" + ai.nativeLibraryDir + " root="
                + android.os.Environment.getDataDirectory());
        Log.d(TAG, "files write=" + javaWrite(new File(getFilesDir(), "f.txt").getPath(), "f")
                + " native=" + nativeRead(getFilesDir() + "/f.txt") + " libs="
                + nativeList(ai.nativeLibraryDir));
        // Temporary files go to the cache dir, for Java, native code and the programs it starts.
        String temp;
        try {
            File f = File.createTempFile("tmp", null);
            temp = f.getParent();
            f.delete();
        } catch (java.io.IOException e) {
            temp = e.getClass().getSimpleName();
        }
        Log.d(TAG, "tmp prop=" + System.getProperty("java.io.tmpdir") + " env="
                + run("sh", "-c", "echo $TMPDIR") + " file=" + temp);
        String[] folders = android.os.Environment.getExternalStorageDirectory().list();
        if (folders != null) {
            java.util.Arrays.sort(folders);
        }
        Log.d(TAG, "folders " + (folders == null ? "null" : String.join(",", folders)));

        // An expansion file the test placed in the prefix's data/media/0, also by a path
        // built by hand (through android.system.Os, which maps Android paths); other apps'
        // OBB dirs are hidden.
        String obb = "/sdcard/Android/obb/com.example.sandbox/main.1.obb";
        Log.d(TAG, "obb java=" + javaRead(new File(getObbDir(), "main.1.obb").getPath())
                + " os=" + osRead(obb) + " native=" + nativeRead(obb)
                + " others=" + nativeList("/sdcard/Android/obb"));
        // Shared storage as Android 11+ shows it: /data/media out of reach, and another app's
        // Android/data dir hidden, by Android's paths and by the prefix's (the test's extra).
        String prefix = getIntent().getStringExtra("prefix");
        String other = "/Android/data/com.example.other/o.txt";
        Log.d(TAG, "shared media=" + nativeList("/data/media") + " media0="
                + nativeList("/data/media/0") + " data=" + nativeList("/sdcard/Android/data")
                + " other=" + nativeRead("/storage/emulated/0" + other) + " prefix="
                + (prefix == null ? "-" : nativeRead(prefix + "/data/media/0" + other)));

        // Its Android/media dir, the same in every storage mode, and other apps' beside it.
        File media = getExternalMediaDirs()[0];
        String[] shown = media.getParentFile().list();
        java.util.Arrays.sort(shown);
        Log.d("Media", "dir=" + media + " kept=" + javaRead(media + "/kept.txt") + " moved="
                + nativeRead("/sdcard/Android/media/com.example.sandbox/moved.txt") + " write="
                + javaWrite(media + "/new.txt", "w") + " shown=" + String.join(",", shown)
                + " allowed=" + nativeRead("/sdcard/Android/media/com.example.allowed/a.txt")
                + " beside=" + new File(media.getParentFile(), "com.example.new").mkdir());

        Log.d(TAG, "permission storage=" + (checkSelfPermission(
                "android.permission.READ_EXTERNAL_STORAGE") == 0 ? "granted" : "denied"));
        // Granting itself the camera without the user, past the framework (reflection into
        // its natives): the sandbox host refuses.
        Log.d(TAG, "raise camera=" + raise("camera", "allow"));

        // Writing a setting every app reads, past the framework (which refuses it): the
        // sandbox host refuses too.
        Log.d(TAG, "raise secure=" + putSetting(1, "tts_default_synth", "com.example.sandbox"));
        escapes(getIntent().getStringExtra("shm"));

        // Android without root has no su: running it fails at once, from Java and from a
        // shell (the host's would wait for a password).
        Log.d(TAG, "su exec=" + suExec() + " sh=" + suShell());
        // Android's /system: the shell and tools apps start by path, the bundled fonts and
        // their fonts.xml, read-only; and getprop.
        Log.d(TAG, "system sh=" + run("/system/bin/sh", "-c", "echo ok") + " cat="
                + (run("/system/bin/cat", "/system/etc/fonts.xml").startsWith("<?xml") ? "ok"
                        : "failed") + " ps=" + (run("/system/bin/ps").isEmpty() ? "empty" : "ok")
                + " tools=" + systemTools()
                + " fonts=" + new File("/system/fonts/Roboto-Regular.ttf").isFile() + ","
                + new File("/system/fonts/NotoSansCJK-Regular.ttc").isFile() + " fontsxml="
                + fontsXml() + " write=" + nativeWrite("/system/new.txt", "x") + ","
                + nativeWrite("/system/fonts/new.txt", "x"));
        Log.d(TAG, "getprop " + getpropList());
        // getprop NAME by its system path, as native code reads the property, and getprop
        // NAME DEFAULT for an unset one.
        String sdk = run("/system/bin/getprop", "ro.build.version.sdk");
        Log.d(TAG, "getprop name " + (sdk.isEmpty() ? "empty"
                : same(sdk, nativeProp("ro.build.version.sdk"))) + " default="
                + run("getprop", "ro.example.unset", "fallback"));
        Log.d(TAG, "cpus " + cpus());
        // What native time code reads: the zone and locale properties (the VM's), libc++'s
        // temp dir (there, not writable), Android's tzdata file with the zone's TZif data.
        String zone = java.util.TimeZone.getDefault().getID();
        Log.d(TAG, "native time tz=" + same(nativeProp("persist.sys.timezone"), zone)
                + " locale=" + same(nativeProp("persist.sys.locale"),
                        java.util.Locale.getDefault().toLanguageTag())
                + " tmp=" + new File("/data/local/tmp").isDirectory() + ","
                + nativeWrite("/data/local/tmp/x", "x") + " tzdata="
                + tzdata("/apex/com.android.tzdata/etc/tz/tzdata", zone) + ","
                + tzdata("/system/usr/share/zoneinfo/tzdata", zone));
        Log.d(TAG, "getprop program " + getpropProgram());

        Uri data = getIntent().getData();
        if (data != null) {
            Log.d(TAG, "opened " + data.getScheme() + " java=" + javaRead(data.getPath())
                    + " native=" + nativeRead(data.getPath()));
        }

        String proxied = System.getenv("DROIDUIN_NOTIFICATIONS_BUS");
        String socket = proxied != null ? proxied.replace("unix:path=", "") : "";
        String n = "org.freedesktop.Notifications";
        Log.d(TAG, "dbus allowed=" + nativeDbus(socket, n, "/org/freedesktop/Notifications", n,
                "GetCapabilities") + " refused=" + nativeDbus(socket, "org.example.Secret",
                "/", "org.example.Secret", "Get") + " direct=" + nativeDbus(bus, n,
                "/org/freedesktop/Notifications", n, "GetCapabilities"));
        if (getIntent().getStringExtra("stay") == null) {
            finish();
        }
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        String mark = intent.getStringExtra("mark");
        if (mark != null) {
            Log.d(TAG, "mark put=" + android.provider.Settings.System.putString(
                    getContentResolver(), "sandbox_mark", mark));
        }
        Uri data = intent.getData();
        String path = data != null ? data.getPath() : "";
        Log.d(TAG, "reopened java=" + javaRead(path) + " native=" + nativeRead(path));
        finish();
    }

    /**
     * Logs, per path, the network interface names (and MAC addresses as {@code mac=..})
     * the app sees, sorted and deduplicated, then whether the host's loopback answers on
     * {@code port}.
     */
    private void netProbes(int port) {
        Log.d(TAG, "net NetworkInterface=" + interfaces());
        // Another thread than the process's first (the kernel tells each thread apart).
        String[] other = new String[1];
        Thread thread = new Thread(() -> other[0] = interfaces());
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException e) {
            other[0] = "interrupted";
        }
        Log.d(TAG, "net NetworkInterface thread=" + other[0]);
        for (String what : new String[] {"ifaddrs", "nameindex", "ifconf", "netlink",
                "/sys/class/net", "/sys/devices/virtual/net", "/sys/class/ieee80211",
                "/proc/sys/net/ipv4/conf"}) {
            Log.d(TAG, "net " + what + "=" + sorted(nativeNet(what)));
        }
        String[] list = new File("/sys/class/net").list();
        Log.d(TAG, "net java /sys/class/net=" + (list == null ? "null"
                : sorted(String.join(",", list))));
        for (String file : new String[] {"/proc/net/dev", "/proc/self/net/dev", "/proc/1/net/dev",
                "/proc/thread-self/net/dev", "/proc/net/route", "/proc/net/if_inet6",
                "/proc/net/arp", "/proc/net/ipv6_route", "/proc/net/igmp"}) {
            Log.d(TAG, "net " + file + "=" + sorted(procNames(file)));
        }
        String lp;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            android.net.Network n = cm.getActiveNetwork();
            android.net.LinkProperties p = n == null ? null : cm.getLinkProperties(n);
            lp = p == null ? "none" : String.valueOf(p.getInterfaceName());
        } catch (Exception e) {
            lp = e.getClass().getSimpleName();
        }
        Log.d(TAG, "net LinkProperties=" + lp);
        String reply;
        try (java.net.Socket s = new java.net.Socket("127.0.0.1", port)) {
            byte[] b = new byte[64];
            int n = s.getInputStream().read(b);
            reply = n < 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            reply = e.getClass().getSimpleName();
        }
        Log.d(TAG, "net loopback=" + reply);
    }

    /** The names (and MAC addresses) java.net.NetworkInterface lists. */
    private static String interfaces() {
        StringBuilder found = new StringBuilder();
        try {
            for (java.net.NetworkInterface i : java.util.Collections.list(
                    java.net.NetworkInterface.getNetworkInterfaces())) {
                found.append(i.getName()).append(',');
                byte[] mac = i.getHardwareAddress();
                if (mac != null && mac.length > 0) {
                    StringBuilder m = new StringBuilder("mac=");
                    boolean zero = true;
                    for (int b = 0; b < mac.length; b++) {
                        zero &= mac[b] == 0;
                        m.append(b == 0 ? "" : ":").append(String.format("%02x", mac[b]));
                    }
                    if (!zero) {
                        found.append(m).append(',');
                    }
                }
            }
        } catch (Exception e) {
            found.append(e.getClass().getSimpleName());
        }
        return sorted(found.toString());
    }

    /** The interface names in /proc/net file {@code path} (dev, route, if_inet6, arp, ipv6_route, igmp). */
    private static String procNames(String path) {
        String file = path.substring(path.lastIndexOf('/') + 1);
        StringBuilder names = new StringBuilder();
        try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.FileReader(path))) {
            boolean header = !file.equals("if_inet6") && !file.equals("ipv6_route");
            for (String line; (line = in.readLine()) != null; header = false) {
                String[] f = line.trim().split("\\s+");
                String name = null;
                if (header) {
                    name = null;
                } else if (file.equals("dev")) {
                    name = line.contains(":") ? line.substring(0, line.indexOf(':')).trim() : null;
                } else if (file.equals("route")) {
                    name = f[0];
                } else if (file.equals("if_inet6") || file.equals("arp")) {
                    name = f.length > 5 ? f[5] : null;
                } else if (file.equals("ipv6_route")) {
                    name = f.length > 9 ? f[9] : null;
                } else if (file.equals("igmp")) {
                    name = Character.isDigit(line.charAt(0)) && f.length > 1 ? f[1] : null;
                }
                if (name != null) {
                    names.append(name).append(',');
                }
            }
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
        return names.toString();
    }

    private static String sorted(String list) {
        java.util.TreeSet<String> set = new java.util.TreeSet<>();
        for (String s : list.split(",")) {
            if (!s.isEmpty()) {
                set.add(s);
            }
        }
        return String.join(",", set);
    }

    private static String suExec() {
        try {
            Runtime.getRuntime().exec(new String[] {"su", "-c", "id"}).destroy();
            return "started";
        } catch (java.io.IOException e) {
            return e.getMessage().contains("error=2") ? "missing" : e.toString();
        }
    }

    /**
     * {@code su} run by a shell, its input an open pipe as libsu's: failed (nonzero, at once),
     * ok, or hung (still running after 5 s: the host's su waiting for a password).
     */
    private static String suShell() {
        try {
            Process p = new ProcessBuilder("/bin/sh", "-c", "su -c id").start();
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "hung";
            }
            return p.exitValue() != 0 ? "failed" : "ok";
        } catch (java.io.IOException | InterruptedException e) {
            return e.toString();
        }
    }

    /** {@code same} when {@code got} is {@code want}, else both. */
    private static String same(String got, String want) {
        return got.equals(want) ? "same" : got + "!=" + want;
    }

    /**
     * Zone {@code id}'s data in Android's tzdata file {@code path}, as bionic finds it
     * through the header's index: the TZif magic and the version's prefix ({@code
     * TZif/tzdata}), or what went wrong.
     */
    private static String tzdata(String path, String id) {
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(path, "r")) {
            byte[] version = new byte[12];
            f.readFully(version);
            int index = f.readInt();
            int data = f.readInt();
            for (int at = index; at < data; at += 52) {
                f.seek(at);
                byte[] name = new byte[40];
                f.readFully(name);
                if (!new String(name, StandardCharsets.US_ASCII).trim().equals(id)) {
                    continue;
                }
                int start = f.readInt();
                f.seek(data + start);
                byte[] magic = new byte[4];
                f.readFully(magic);
                return new String(magic, StandardCharsets.US_ASCII) + "/"
                        + new String(version, 0, 6, StandardCharsets.US_ASCII);
            }
            return "no-" + id;
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /** The first line {@code command} prints, or its exception's name. */
    private static String run(String... command) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            java.io.BufferedReader in = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line = in.readLine();
            while (in.readLine() != null) {
            }
            p.waitFor();
            return line == null ? "" : line;
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /**
     * Toybox's plain file tools by their /system/bin paths, in the app's cache dir: touch,
     * mkdir, cp, mv, ln -s, chmod, ls, rm -r and rmdir; "ok" or the first that failed.
     */
    private String systemTools() {
        File dir = new File(getCacheDir(), "tools");
        String d = dir.getPath();
        String[][] steps = {
            {"mkdir", "-p", d + "/sub"}, {"touch", d + "/a"}, {"cp", d + "/a", d + "/b"},
            {"mv", d + "/b", d + "/sub/c"}, {"ln", "-s", "a", d + "/link"},
            {"chmod", "600", d + "/a"}, {"rm", "-r", d + "/sub"}, {"rm", d + "/link"},
            {"rmdir", d + "/empty"},
        };
        new File(dir, "empty").mkdirs();
        for (String[] step : steps) {
            String[] command = step.clone();
            command[0] = "/system/bin/" + step[0];
            try {
                if (new ProcessBuilder(command).start().waitFor() != 0) return step[0];
            } catch (Exception e) {
                return step[0] + ":" + e.getClass().getSimpleName();
            }
        }
        String listed = run("/system/bin/ls", d);
        boolean modes = new File(d, "a").canRead() && !new File(d, "a").canExecute();
        String result = listed.equals("a") && modes && !new File(d, "sub").exists()
                && !new File(d, "empty").exists() ? "ok" : "ls=" + listed;
        run("/system/bin/rm", "-rf", d);
        return new File(d).exists() ? "rm -rf" : result;
    }

    /**
     * /system/etc/fonts.xml parsed: its first family's name, and whether every font file it
     * names is in /system/fonts ({@code files=ok}), or the exception's name.
     */
    private static String fontsXml() {
        try {
            org.w3c.dom.Document doc = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(new File("/system/etc/fonts.xml"));
            org.w3c.dom.NodeList fonts = doc.getElementsByTagName("font");
            String files = fonts.getLength() > 0 ? "ok" : "none";
            for (int i = 0; i < fonts.getLength(); i++) {
                String file = fonts.item(i).getTextContent().trim();
                if (!new File("/system/fonts", file).isFile()) {
                    files = "missing:" + file;
                    break;
                }
            }
            org.w3c.dom.Element first = (org.w3c.dom.Element) doc.getElementsByTagName("family")
                    .item(0);
            return first.getAttribute("name") + " files=" + files;
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /**
     * Whether Os.sysconf's CPU counts are libc's, as the app's native code reads them, also
     * while the thread's affinity mask (which the JDK's count follows) is one CPU:
     * {@code same}, or both answers.
     */
    private static String cpus() {
        String nat = nativeCpus(true);
        String java;
        try {
            java = Os.sysconf(OsConstants._SC_NPROCESSORS_CONF) + " "
                    + Os.sysconf(OsConstants._SC_NPROCESSORS_ONLN);
        } finally {
            nativeCpus(false);
        }
        return nat.equals(java) ? "same" : "java=" + java + " native=" + nat;
    }

    /**
     * Plain getprop's list: {@code sorted} when every line is {@code [name]: [value]} in
     * name order, then the verified boot state and ro.secure lines.
     */
    private static String getpropList() {
        try {
            Process p = Runtime.getRuntime().exec("getprop");
            java.io.BufferedReader in = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder found = new StringBuilder();
            String format = "none";
            String last = null;
            for (String line; (line = in.readLine()) != null; ) {
                if (!line.matches("\\[[^\\]]+\\]: \\[.*\\]")) {
                    format = "bad:" + line;
                    break;
                }
                String name = line.substring(1, line.indexOf(']'));
                if (last != null && last.compareTo(name) >= 0) {
                    format = "unsorted:" + name;
                    break;
                }
                last = name;
                format = "sorted";
                if (name.equals("ro.boot.verifiedbootstate") || name.equals("ro.secure")) {
                    found.append(' ').append(line);
                }
            }
            p.waitFor();
            return format + found;
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /**
     * The program /system/bin/getprop, started by a shell: in a script of several commands,
     * which the runtime leaves to the real shell (it answers a lone getprop in the app's VM).
     * Whether its list is the app's own but the VM's time zone and locales, the SDK level, the
     * model (also whether Build.MODEL is the same), an unset property's default, and a write
     * to it.
     */
    private static String getpropProgram() {
        java.util.List<String> own = new java.util.ArrayList<>(lines("getprop"));
        own.removeIf(line -> line.startsWith("[persist.sys.") || line.startsWith("[ro.product.locale]"));
        String program = "/system/bin/getprop";
        java.util.List<String> listed = lines("/system/bin/sh", "-c", program + "; true");
        java.util.List<String> read = lines("/system/bin/sh", "-c", program
                + " ro.build.version.sdk; " + program + " ro.product.model; " + program
                + " nonexistent.key fallback; getprop nonexistent.key");
        if (read.size() != 4) return "read=" + read;
        return "list=" + (!own.isEmpty() && listed.equals(own) ? "same" : listed + "!=" + own)
                + " sdk=" + same(read.get(0), android.os.Build.VERSION.SDK)
                + " model=" + read.get(1) + "," + same(read.get(1), android.os.Build.MODEL)
                + " default=" + read.get(2) + " unset=[" + read.get(3) + "] write="
                + nativeWrite(program, "x");
    }

    /** The output lines of {@code command}, its errors too; or the exception's name. */
    private static java.util.List<String> lines(String... command) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            java.io.BufferedReader in = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            java.util.List<String> lines = new java.util.ArrayList<>();
            for (String line; (line = in.readLine()) != null; ) {
                lines.add(line);
            }
            p.waitFor();
            return lines;
        } catch (Exception e) {
            return java.util.Collections.singletonList(e.getClass().getSimpleName());
        }
    }

    /** Logs what the app sees that could name the host's user (see the class docs). */
    private void leaks() {
        String tag = "Leaks";
        String[] system = new File("/data/system").list();
        if (system != null) {
            java.util.Arrays.sort(system);
            Log.d(tag, "system ls " + String.join(",", system));
        }
        for (String file : new String[] {"packages.list", "permissions.toml"}) {
            try {
                for (String line : java.nio.file.Files.readAllLines(
                        java.nio.file.Paths.get("/data/system", file))) {
                    if (file.equals("packages.list")) {
                        Log.d(tag, "system package " + line.split("\t")[0]);
                    } else if (line.startsWith("[app.")) {
                        Log.d(tag, "system grants " + line);
                    }
                }
            } catch (Exception e) {
                Log.d(tag, "system " + file + " " + e);
            }
        }
        for (java.util.Map.Entry<String, String> e : new java.util.TreeMap<>(System.getenv())
                .entrySet()) {
            Log.d(tag, "env " + e.getKey() + "=" + e.getValue());
        }
        java.util.Properties props = System.getProperties();
        for (String name : new java.util.TreeSet<>(props.stringPropertyNames())) {
            Log.d(tag, "prop " + name + "=" + props.getProperty(name));
        }
        try {
            Log.d(tag, "cwd " + new File(".").getCanonicalPath());
        } catch (Exception e) {
            Log.d(tag, "cwd " + e);
        }
        // The empty path does not exist, as on Android: a recursive delete of it (an app's
        // lookup that gave "") must find nothing to walk, also through android.system.Os.
        File empty = new File("");
        File[] under = empty.isDirectory() ? empty.listFiles() : null;
        String os;
        try {
            android.system.Os.remove("");
            os = "ok";
        } catch (android.system.ErrnoException e) {
            os = "E" + e.errno;
        }
        Log.d(tag, "emptypath exists=" + empty.exists() + " walked="
                + (under == null ? 0 : under.length) + " delete=" + empty.delete() + " os=" + os);
        for (String file : new String[] {"/proc/self/mountinfo", "/proc/self/mounts",
                "/proc/self/maps", "/proc/self/environ", "/proc/self/cmdline", "/etc/passwd"}) {
            try {
                for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get(file),
                        StandardCharsets.ISO_8859_1)) {
                    Log.d(tag, "java " + file + " " + line.replace('\0', ' '));
                }
            } catch (Exception e) {
                Log.d(tag, "java " + file + " " + e);
            }
        }
        try (java.io.BufferedReader in = new java.io.BufferedReader(
                new java.io.FileReader("/proc/self/maps"))) {
            for (String line; (line = in.readLine()) != null; ) {
                Log.d(tag, "stream /proc/self/maps " + line);
            }
        } catch (Exception e) {
            Log.d(tag, "stream /proc/self/maps " + e);
        }
        for (String file : new String[] {"/proc/self/mountinfo", "/proc/self/maps"}) {
            for (String line : nativeRead(file).split("\n")) {
                Log.d(tag, "native " + file + " " + line);
            }
        }
        Log.d(tag, "native mounts " + nativeEscape("mounts", ""));
        cpu(tag);
        android.content.pm.ApplicationInfo ai = getApplicationInfo();
        Log.d(tag, "app source=" + ai.sourceDir + " public=" + ai.publicSourceDir + " data="
                + ai.dataDir + " lib=" + ai.nativeLibraryDir + " code=" + getPackageCodePath());
        try {
            android.content.pm.ApplicationInfo android = getPackageManager()
                    .getApplicationInfo("android", 0);
            Log.d(tag, "android source=" + android.sourceDir + " public="
                    + android.publicSourceDir);
        } catch (Exception e) {
            Log.d(tag, "android " + e);
        }
        Log.d(tag, "loader " + getClassLoader());
        try {
            Object domain = Class.class.getMethod("getProtectionDomain").invoke(getClass());
            Object source = domain.getClass().getMethod("getCodeSource").invoke(domain);
            Object location = source == null ? null
                    : source.getClass().getMethod("getLocation").invoke(source);
            Log.d(tag, "code source " + location);
        } catch (Exception e) {
            Log.d(tag, "code source " + e);
        }
        String[] home = new File("/home").list();
        Log.d(tag, "home " + (home == null ? "null" : String.join(",", home)));
        // Descriptors host processes hand the app (the sandbox host's answers), held open for
        // the probes below: their links and socket names must not name the host's paths.
        Uri doc = getIntent().getData();
        if (doc != null) {
            try {
                HELD.add(new FileInputStream(doc.getPath()));
                Log.d(tag, "doc " + doc.getPath());
            } catch (Exception e) {
                Log.d(tag, "doc " + e);
            }
        }
        for (String request : new String[] {"binder", "speech"}) {
            Log.d(tag, "hostfd " + request + " " + hostFd(request));
        }
        Log.d(tag, "native socknames " + nativeEscape("socknames", ""));
        Log.d(tag, "native execfn " + nativeEscape("execfn", ""));
        // The kernel's own files, read by a child program (past the app's libc and the VM):
        // the supervisor's (PID 1), the child's, this process's and its threads'.
        try {
            Process p = new ProcessBuilder("/system/bin/sh", "-c", RAW_PROC)
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            try (java.io.BufferedReader in = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(),
                            StandardCharsets.ISO_8859_1))) {
                for (String line; (line = in.readLine()) != null; ) {
                    Log.d(tag, "raw " + line);
                }
            }
            p.waitFor();
        } catch (Exception e) {
            Log.d(tag, "raw " + e);
        }
        fileStores(tag);
        Log.d(tag, "done");
    }

    /**
     * The CPU's features by each way an app asks: native code's {@code getauxval} and CPUID,
     * Java's {@code /proc/self/auxv} ({@code AT_HWCAP}, 16) and {@code /proc/cpuinfo}'s
     * flags; whether every feature bit of {@code AT_HWCAP} cpuinfo names is there.
     */
    private void cpu(String tag) {
        String[] nat = nativeEscape("cpu", "").split(" ");
        long auxv = 0;
        try {
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("/proc/self/auxv")))
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            while (b.remaining() >= 16) {
                long type = b.getLong(), value = b.getLong();
                if (type == 16) auxv = value;
            }
        } catch (Exception e) {
            Log.d(tag, "cpu auxv " + e);
        }
        String flags = "";
        try {
            for (String line : java.nio.file.Files.readAllLines(
                    java.nio.file.Paths.get("/proc/cpuinfo"))) {
                if (line.startsWith("flags") || line.startsWith("Features")) {
                    flags = " " + line.substring(line.indexOf(':') + 1).trim() + " ";
                    break;
                }
            }
        } catch (Exception e) {
            Log.d(tag, "cpu cpuinfo " + e);
        }
        // x86's CPUID leaf 1 EDX bits, as the kernel names them in cpuinfo (cpufeatures.h).
        String[] names = {"fpu", "vme", "de", "pse", "tsc", "msr", "pae", "mce", "cx8", "apic",
            null, "sep", "mtrr", "pge", "mca", "cmov", "pat", "pse36", "pn", "clflush", null,
            "dts", "acpi", "mmx", "fxsr", "sse", "sse2", "ss", "ht", "tm", "ia64", "pbe"};
        StringBuilder missing = new StringBuilder();
        for (int bit = 0; bit < names.length; bit++) {
            if ((auxv >> bit & 1) != 0 && names[bit] != null
                    && !flags.contains(" " + names[bit] + " ")) {
                missing.append(' ').append(names[bit]);
            }
        }
        Log.d(tag, "cpu hwcap=" + nat[0] + " hwcap2=" + nat[1] + " cpuid=" + nat[2]
                + " auxv=" + Long.toHexString(auxv) + " cpuinfo-missing=["
                + missing.toString().trim() + "]");
    }

    /**
     * The JDK's file stores (as desugared {@code j$.nio.file}, commons-io and microG ask for
     * them): of the app's dirs, shared storage and {@code /}, each with whether its sizes are
     * {@link android.os.StatFs}'s of the same path, and the list of them all.
     */
    private void fileStores(String tag) {
        File ext = getExternalFilesDir(null);
        for (File dir : new File[] {getFilesDir(), getCacheDir(), ext,
                new File("/storage/emulated/0"), new File("/")}) {
            try {
                java.nio.file.FileStore s = java.nio.file.Files.getFileStore(dir.toPath());
                android.os.StatFs fs = new android.os.StatFs(dir.getPath());
                // Free space moves while the probe runs: the same within a MiB.
                boolean same = s.getTotalSpace() == fs.getTotalBytes()
                        && Math.abs(s.getUsableSpace() - fs.getAvailableBytes()) < (1 << 20)
                        && Math.abs(s.getUnallocatedSpace() - fs.getFreeBytes()) < (1 << 20);
                Log.d(tag, "store " + dir + " name=" + s.name() + " type=" + s.type()
                        + " total=" + s.getTotalSpace() + " statfs=" + same + " " + s);
            } catch (Exception e) {
                Log.d(tag, "store " + dir + " " + e);
            }
        }
        int n = 0;
        try {
            for (java.nio.file.FileStore s
                    : java.nio.file.FileSystems.getDefault().getFileStores()) {
                Log.d(tag, "stores " + s + " " + s.type());
                n++;
            }
            Log.d(tag, "stores count " + n);
        } catch (Exception e) {
            Log.d(tag, "stores " + e);
        }
    }

    /**
     * Prints what the kernel's /proc says of PID 1, the shell itself, its parent (the app
     * process), one of the parent's threads and every process /proc lists (none may be the
     * WebView launcher, whose mount table is the view's), each line with the file's name
     * first; a file that can't be read prints nothing.
     */
    private static final String RAW_PROC = "echo pids $(ls /proc | grep '^[0-9]' | tr '\\n' ' ')\n"
            + "thread=$(ls /proc/$PPID/task | tail -n 1)\n"
            + "for p in 1 self $PPID $PPID/task/$thread $(ls /proc | grep '^[0-9]'); do\n"
            + "  for f in cmdline environ maps mountinfo mounts mountstats cgroup status; do\n"
            + "    tr '\\0' ' ' < /proc/$p/$f 2>/dev/null | sed \"s|^|$p/$f |\"; echo\n"
            + "  done\n"
            + "  for f in exe cwd root; do echo \"$p/$f $(readlink /proc/$p/$f 2>/dev/null)\"; done\n"
            + "  echo \"$p/fd $(ls -l /proc/$p/fd 2>/dev/null | sed 's/.* -> //' | tr '\\n' ' ')\"\n"
            + "done\n"
            + "for f in sys/kernel/hostname sys/kernel/domainname sys/kernel/core_pattern "
            + "sys/kernel/osrelease version; do echo \"$f $(cat /proc/$f 2>&1)\"; done\n";

    /** Descriptors (and streams) the leak probe holds open while it reads their links. */
    private static final java.util.List<Object> HELD = new java.util.ArrayList<>();

    /**
     * Asks the sandbox host for a descriptor the way the framework's natives do (each string
     * ended by a NUL, then the end of the stream): its reply and how many descriptors came.
     */
    private static String hostFd(String request) {
        try (android.net.LocalSocket s = new android.net.LocalSocket()) {
            s.connect(new android.net.LocalSocketAddress(System.getenv("DROIDUIN_HOST_SOCKET"),
                    android.net.LocalSocketAddress.Namespace.FILESYSTEM));
            s.getOutputStream().write((request + "\0").getBytes(StandardCharsets.UTF_8));
            s.shutdownOutput();
            byte[] b = new byte[512];
            int n = s.getInputStream().read(b);
            java.io.FileDescriptor[] fds = s.getAncillaryFileDescriptors();
            if (fds != null) {
                HELD.addAll(java.util.Arrays.asList(fds));
            }
            return new String(b, 0, Math.max(n, 0), StandardCharsets.UTF_8) + " fds="
                    + (fds == null ? 0 : fds.length);
        } catch (Exception e) {
            return e.toString();
        }
    }

    private static String javaRead(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] b = new byte[512];
            int n = in.read(b);
            return n < 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /** The start of file {@code path} read with android.system.Os, else the exception. */
    private static String osRead(String path) {
        try {
            java.io.FileDescriptor fd = Os.open(path, OsConstants.O_RDONLY, 0);
            try {
                byte[] b = new byte[512];
                int n = Os.read(fd, b, 0, b.length);
                return new String(b, 0, Math.max(n, 0), StandardCharsets.UTF_8);
            } finally {
                Os.close(fd);
            }
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String javaWrite(String path, String text) {
        try (FileOutputStream out = new FileOutputStream(path)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return "ok";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /** Stores {@code answer} for {@code group} through the framework's private native. */
    /**
     * What a malicious app's native code would try to get out of the sandbox, one line each
     * ({@code escape <what>=<result>}, a number or E<errno>): kernel keyrings, io_uring,
     * perf events, joining a namespace, typing into a terminal, mounting (after making a user
     * and mount namespace, which is allowed), a host SysV shared memory segment {@code shm},
     * the host name, and writing in its own app dir (only {@code host-cache} may be written)
     * and in the per-run dir where files the user opens are bound.
     */
    private void escapes(String shm) {
        for (String what : new String[] {"keyctl", "io_uring", "perf", "setns", "tiocsti",
                "mount", "hostname"}) {
            Log.d(TAG, "escape " + what + "=" + nativeEscape(what, ""));
        }
        if (shm != null) {
            Log.d(TAG, "escape shm=" + nativeEscape("shm", shm));
        }
        String app = "/data/app/" + getPackageName();
        Log.d(TAG, "escape appdir classes.jar=" + nativeEscape("append", app + "/classes.jar")
                + " components=" + nativeEscape("append", app + "/components")
                + " new=" + nativeEscape("create", app + "/planted")
                + " host-cache=" + nativeEscape("create", app + "/host-cache/probe"));
        // The host's dirs are read-only (the user may own some, as programs in /opt), and the
        // system's logs and the user's core dumps are hidden.
        Log.d(TAG, "escape identity hostname=" + javaRead("/etc/hostname").trim()
                + " machine-id=" + nativeRead("/etc/machine-id").trim());
        // The other files that would name the machine, its user or its networks, as the app
        // reads them (its own: the test checks they hold nothing of the host's).
        for (String f : new String[] {"/etc/passwd", "/etc/group", "/etc/hosts",
                "/etc/resolv.conf", "/var/lib/dbus/machine-id"}) {
            Log.d(TAG, "escape identity file " + f + " " + javaRead(f).trim().replace('\n', '|'));
        }
        Log.d(TAG, "escape hostdirs etc=" + nativeEscape("readonly", "/etc")
                + " var=" + nativeEscape("readonly", "/var") + " log=" + nativeList("/var/log")
                + " cores=" + nativeList("/var/lib/systemd/coredump"));
        String host = System.getenv("DROIDUIN_HOST_SOCKET");
        if (host != null) {
            String docs = new File(host).getParent() + "/docs/planted";
            Log.d(TAG, "escape docs=" + nativeEscape("create", docs));
        }
    }

    private static String putSetting(int ns, String key, String value) {
        try {
            java.lang.reflect.Method m = Class.forName("droiduin.settings.SystemSettings")
                    .getDeclaredMethod("nativePut", int.class, String.class, String.class);
            m.setAccessible(true);
            return String.valueOf(m.invoke(null, ns, key, value));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String raise(String group, String answer) {
        try {
            java.lang.reflect.Method m = Class.forName("droiduin.app.Permissions")
                    .getDeclaredMethod("nativeSetGrant", String.class, String.class);
            m.setAccessible(true);
            return String.valueOf(m.invoke(null, group, answer));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    /**
     * With {@code -Dsandbox.output=<path>} (an output path the command line names, in a folder
     * that holds the prefix {@code prefix}): writes it, and tries what of the prefix it must not
     * uncover: another app's data, the real data/system (the app's view lacks the access log)
     * and data/app (the app's shared one holds its own dir only).
     */
    private static void output(String prefix) {
        String out = System.getProperty("sandbox.output");
        if (out == null) {
            return;
        }
        Log.d(TAG, "output write=" + nativeWrite(out, "out") + " other="
                + nativeRead(prefix + "/data/data/com.example.other/o.txt") + " access="
                + nativeRead(prefix + "/data/system/permission_access.toml") + " apps="
                + nativeList(prefix + "/data/app") + " ghost="
                + nativeList(prefix + "/data/app/com.example.ghost"));
    }

    private static void writable() {
        for (String line : javaRead("/proc/self/mountinfo").split("\n")) {
            Log.d(TAG, "mountinfo " + line);
        }
        final java.util.Set<java.nio.file.Path> shown = new java.util.HashSet<>();
        try {
            java.nio.file.Files.walkFileTree(java.nio.file.Paths.get("/"),
                    new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                        java.nio.file.attribute.BasicFileAttributes attrs) {
                    if (dir.toString().equals("/proc")) {
                        return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                    }
                    visit(dir, attrs);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file,
                        java.nio.file.attribute.BasicFileAttributes attrs) {
                    if (!attrs.isSymbolicLink()) {
                        visit(file, attrs);
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path file,
                        java.io.IOException e) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                private void visit(java.nio.file.Path p,
                        java.nio.file.attribute.BasicFileAttributes attrs) {
                    if (!java.nio.file.Files.isWritable(p)) {
                        return;
                    }
                    java.nio.file.Path parent = p.getParent();
                    if (parent != null && shown.contains(parent) && sameDevice(parent, p)) {
                        shown.add(p);
                        return;
                    }
                    shown.add(p);
                    Log.d(TAG, "writable " + p);
                }
            });
        } catch (java.io.IOException e) {
            Log.d(TAG, "writable failed " + e);
        }
        Log.d(TAG, "writable done");
    }

    /**
     * What native code reads of each of {@code paths} (comma-separated: the machine's
     * {@code /proc} files and dirs the view covers): a file's length or a dir's entry count,
     * else the error; then the boot id and what writing it gives.
     */
    private static void proc(String paths) {
        for (String p : paths == null ? new String[0] : paths.split(",")) {
            if (p.isEmpty()) {
                continue;
            }
            String text = new File(p).isDirectory() ? null : nativeRead(p);
            String got = text == null ? nativeList(p)
                    : text.matches("E[0-9]+") ? text : String.valueOf(text.length());
            Log.d(TAG, "proc " + p + "=" + got);
        }
        String boot = "/proc/sys/kernel/random/boot_id";
        Log.d(TAG, "proc boot_id=" + nativeRead(boot).trim() + " write="
                + nativeWrite(boot, "x"));
    }

    /**
     * Which {@code /data} dirs native code can list (Android's modes let an app pass through
     * them only), that its own data dir still works by both its paths, and that another
     * app's can't be opened.
     */
    private static void dataDirs() {
        StringBuilder b = new StringBuilder("datadirs");
        for (String d : new String[] {"/data", "/data/data", "/data/user", "/data/user/0",
                "/data/app", "/data/local", "/data/local/tmp"}) {
            b.append(' ').append(d).append('=').append(nativeList(d));
        }
        for (String d : new String[] {"/data/data/com.example.sandbox",
                "/data/user/0/com.example.sandbox"}) {
            String n = nativeList(d);
            b.append(" own=").append(n.matches("[0-9]+") ? "ok" : n);
        }
        b.append(" other=").append(nativeList("/data/data/com.example.other"));
        Log.d(TAG, b.toString());
    }

    /** Trees logged only this deep ({@link #readable}): programs, and the app's own data. */
    private static final String[][] READ_DEPTH = {
        {"/usr", "3"}, {"/opt", "2"}, {"/nix", "2"}, {"/gnu", "2"}, {"/apex", "2"},
        {"/system", "3"}, {"/data", "4"}, {"/storage", "3"}, {"/sdcard", "1"},
    };

    private static void readable() {
        Log.d(TAG, "readable cgroup " + javaRead("/proc/self/cgroup").trim());
        try {
            java.nio.file.Files.walkFileTree(java.nio.file.Paths.get("/"),
                    new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path dir,
                        java.nio.file.attribute.BasicFileAttributes attrs) {
                    String s = dir.toString();
                    if (s.equals("/proc")) {
                        return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                    }
                    visit(dir);
                    for (String[] cut : READ_DEPTH) {
                        if ((s.equals(cut[0]) || s.startsWith(cut[0] + "/"))
                                && dir.getNameCount() >= Integer.parseInt(cut[1])) {
                            return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                        }
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFile(java.nio.file.Path file,
                        java.nio.file.attribute.BasicFileAttributes attrs) {
                    visit(file);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path file,
                        java.io.IOException e) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                private void visit(java.nio.file.Path p) {
                    if (java.nio.file.Files.isSymbolicLink(p)
                            || java.nio.file.Files.isReadable(p)) {
                        Log.d(TAG, "readable " + p);
                    }
                }
            });
        } catch (java.io.IOException e) {
            Log.d(TAG, "readable failed " + e);
        }
        Log.d(TAG, "readable done");
    }

    private static boolean sameDevice(java.nio.file.Path a, java.nio.file.Path b) {
        try {
            java.nio.file.LinkOption no = java.nio.file.LinkOption.NOFOLLOW_LINKS;
            return java.nio.file.Files.getAttribute(a, "unix:dev", no)
                    .equals(java.nio.file.Files.getAttribute(b, "unix:dev", no));
        } catch (java.io.IOException | RuntimeException e) {
            return false;
        }
    }
}
