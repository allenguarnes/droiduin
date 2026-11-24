package com.example.system;

import android.app.Activity;
import android.app.Fragment;
import android.app.SearchManager;
import android.app.SearchableInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.media.session.MediaSession;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.util.AttributeSet;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/**
 * App core members: navigation sound constants, searchable meta-data, a ResourcesLoader table
 * (Material Components' pattern: a memfd), Activity members (media controller, docking,
 * accessibility event, key events), package answers, a {@code <fragment>} layout tag, a
 * TabHost, shared element snapshots, a ShareActionProvider's sub-menu, and
 * DownloadManager against a loopback HTTP server (a redirect, a request header, a 404).
 */
final class AppCore {
    private AppCore() {}

    static void log(Activity a) throws Exception {
        String bad;
        try {
            SoundEffectConstants.getContantForFocusDirection(0);
            bad = "none";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        Log.d(MainActivity.TAG, "appCore sounds="
                + SoundEffectConstants.getContantForFocusDirection(View.FOCUS_RIGHT) + ","
                + SoundEffectConstants.getContantForFocusDirection(View.FOCUS_FORWARD) + ","
                + SoundEffectConstants.getContantForFocusDirection(View.FOCUS_UP) + ","
                + SoundEffectConstants.getConstantForFocusDirection(View.FOCUS_RIGHT, true) + ","
                + SoundEffectConstants.getConstantForFocusDirection(View.FOCUS_BACKWARD, true)
                + " bad=" + bad);
        search(a);
        loader(a);
        activity(a);
        packages(a);
        fragmentTag(a);
        widgets(a);
        download(a);
    }

    private static void search(Activity a) {
        SearchManager sm = a.getSystemService(SearchManager.class);
        SearchableInfo si = sm.getSearchableInfo(new ComponentName(a, MainActivity.class));
        Parcel p = Parcel.obtain();
        si.writeToParcel(p, 0);
        p.setDataPosition(0);
        SearchableInfo back = SearchableInfo.CREATOR.createFromParcel(p);
        p.recycle();
        Log.d(MainActivity.TAG, "appCore search hint=" + a.getString(si.getHintId())
                + " activity=" + si.getSearchActivity().getShortClassName()
                + " input=" + si.getInputType() + " ime=" + si.getImeOptions()
                + " rewrite=" + si.shouldRewriteQueryFromText() + ","
                + si.shouldRewriteQueryFromData() + " voice=" + si.getVoiceSearchEnabled()
                + "," + si.getVoiceSearchLaunchRecognizer() + ","
                + si.getVoiceSearchLaunchWebSearch() + "," + si.getVoiceMaxResults()
                + " suggest=" + si.getSuggestAuthority() + "," + si.getSuggestPackage() + ","
                + si.getSuggestSelection() + "," + si.getSuggestThreshold() + ","
                + si.getSuggestPath() + " parcel=" + (back.getHintId() == si.getHintId())
                + "," + back.getSuggestAuthority() + " redirect="
                + sm.getSearchableInfo(new ComponentName(a, Redirect.class)).getSearchActivity()
                        .getShortClassName()
                + " none=" + sm.getSearchableInfo(new ComponentName(a, Plain.class)));
    }

    private static void loader(Activity a) throws Exception {
        Resources res = a.getResources();
        int id = res.getIdentifier("probe", "color", a.getPackageName());
        int before = res.getColor(id, null);
        byte[] table;
        try (InputStream in = a.getAssets().open("loader.arsc")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            table = out.toByteArray();
        }
        FileDescriptor memfd = Os.memfd_create("temp.arsc", 0);
        ResourcesProvider provider;
        try (FileOutputStream w = new FileOutputStream(memfd)) {
            w.write(table);
            try (ParcelFileDescriptor pfd = ParcelFileDescriptor.dup(memfd)) {
                provider = ResourcesProvider.loadFromTable(pfd, null);
            }
        }
        ResourcesLoader loader = new ResourcesLoader();
        loader.addProvider(provider);
        res.addLoaders(loader);
        res.addLoaders(loader);
        int added = res.getColor(id, null);
        String inUse;
        try {
            provider.close();
            inUse = "closed";
        } catch (IllegalStateException e) {
            inUse = "IllegalState";
        }
        loader.removeProvider(provider);
        int emptied = res.getColor(id, null);
        loader.addProvider(provider);
        int refilled = res.getColor(id, null);
        res.removeLoaders(loader);
        int removed = res.getColor(id, null);
        loader.clearProviders();
        provider.close();
        Log.d(MainActivity.TAG, "appCore loader before=" + Integer.toHexString(before)
                + " added=" + Integer.toHexString(added) + " close=" + inUse
                + " emptied=" + Integer.toHexString(emptied)
                + " refilled=" + Integer.toHexString(refilled)
                + " removed=" + Integer.toHexString(removed)
                + " providers=" + loader.getProviders().size());
    }

    private static void activity(Activity a) {
        MediaSession session = new MediaSession(a, "core");
        android.media.session.MediaController controller = session.getController();
        a.setMediaController(controller);
        boolean media = a.getMediaController() == controller;
        a.setMediaController(null);
        session.release();
        boolean dock = a.shouldDockBigOverlays();
        a.setShouldDockBigOverlays(false);
        boolean docked = a.shouldDockBigOverlays();
        a.setShouldDockBigOverlays(true);
        AccessibilityEvent e = new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        boolean populated = a.dispatchPopulateAccessibilityEvent(e);
        a.takeKeyEvents(true);
        Log.d(MainActivity.TAG, "appCore activity media=" + media + " dock=" + dock + ","
                + docked + " a11y=" + populated + "," + e.getClassName() + ","
                + e.getPackageName() + "," + e.getText());
    }

    private static void packages(Activity a) {
        PackageManager pm = a.getPackageManager();
        String missing;
        try {
            pm.isPackageSuspended("com.example.missing");
            missing = "found";
        } catch (PackageManager.NameNotFoundException e) {
            missing = "NameNotFound";
        }
        int target;
        try {
            target = pm.getTargetSdkVersion(a.getPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            target = -1;
        }
        Log.d(MainActivity.TAG, "appCore packages target=" + target + " suspended="
                + pm.isPackageSuspended() + "," + missing + " archive="
                + pm.getPackageArchiveInfo(a.getPackageCodePath(), 0).packageName
                + " autoRevoke=" + pm.isAutoRevokeWhitelisted());
    }

    private static void fragmentTag(Activity a) {
        int layout = a.getResources().getIdentifier("fragment_tag", "layout",
                a.getPackageName());
        ViewGroup root = (ViewGroup) a.getLayoutInflater().inflate(layout, null);
        Fragment f = a.getFragmentManager().findFragmentByTag("inflated");
        View child = root.getChildAt(0);
        Log.d(MainActivity.TAG, "appCore fragmentTag found=" + (f instanceof TagFragment)
                + " inflated=" + (f instanceof TagFragment && ((TagFragment) f).inflated)
                + " view=" + ((TextView) child).getText() + " tag=" + child.getTag()
                + " same=" + (f != null && f.getView() == child));
    }

    private static void widgets(Activity a) {
        // As apps inflate it: the one-argument constructor has no tab layout (AOSP too).
        android.widget.TabHost host = new android.widget.TabHost(a, null);
        android.widget.LinearLayout column = new android.widget.LinearLayout(a);
        android.widget.TabWidget tabs = new android.widget.TabWidget(a);
        tabs.setId(android.R.id.tabs);
        android.widget.FrameLayout content = new android.widget.FrameLayout(a);
        content.setId(android.R.id.tabcontent);
        column.addView(tabs);
        column.addView(content);
        host.addView(column);
        host.setup();
        StringBuilder changes = new StringBuilder();
        host.setOnTabChangedListener(tag -> changes.append(tag));
        for (String tag : new String[] {"a", "b"}) {
            host.addTab(host.newTabSpec(tag).setIndicator(tag.toUpperCase())
                    .setContent(t -> {
                        TextView v = new TextView(a);
                        v.setText("page " + t);
                        return v;
                    }));
        }
        host.setCurrentTabByTag("b");
        TextView indicator = (TextView) tabs.getChildTabViewAt(1).findViewById(android.R.id.title);
        String tabLine = host.getCurrentTabTag() + "," + host.getCurrentTab() + ","
                + tabs.getTabCount() + "," + indicator.getText() + ","
                + ((TextView) host.getCurrentView()).getText() + "," + changes;

        android.app.SharedElementCallback callback = new android.app.SharedElementCallback() {};
        android.widget.ImageView image = new android.widget.ImageView(a);
        android.graphics.Bitmap red = android.graphics.Bitmap.createBitmap(4, 3,
                android.graphics.Bitmap.Config.ARGB_8888);
        red.eraseColor(0xffff0000);
        image.setImageBitmap(red);
        android.os.Parcelable snap = callback.onCaptureSharedElementSnapshot(image,
                new android.graphics.Matrix(), new android.graphics.RectF(0, 0, 4, 3));
        View snapView = callback.onCreateSnapshotView(a, snap);
        View plain = new View(a);
        plain.setBackgroundColor(0xff00ff00);
        plain.layout(0, 0, 5, 2);
        android.os.Parcelable viewSnap = callback.onCaptureSharedElementSnapshot(plain,
                new android.graphics.Matrix(), new android.graphics.RectF(0, 0, 5, 2));
        android.graphics.Bitmap viewBitmap = (android.graphics.Bitmap) viewSnap;
        String snapLine = (snap instanceof Bundle) + "," + snapView.getClass().getSimpleName()
                + "," + viewBitmap.getWidth() + "x" + viewBitmap.getHeight() + ","
                + Integer.toHexString(viewBitmap.getPixel(2, 1)) + ","
                + callback.onCreateSnapshotView(a, viewSnap).getClass().getSimpleName();

        android.widget.ShareActionProvider share = new android.widget.ShareActionProvider(a);
        share.setShareHistoryFileName("history.xml");
        share.setShareIntent(new android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "hi"));
        android.view.SubMenu sub = new android.widget.PopupMenu(a, plain).getMenu()
                .addSubMenu("Share");
        share.onPrepareSubMenu(sub);
        Log.d(MainActivity.TAG, "appCore widgets tabs=" + tabLine + " snapshot=" + snapLine
                + " share=" + share.hasSubMenu() + "," + (share.onCreateActionView() == null)
                + "," + sub.size() + "," + sub.getItem(0).getTitle() + " backup=" + backupAgent(a));
    }

    /** An app's backup agent and its helpers can be made (nothing runs them). */
    private static String backupAgent(Context a) {
        android.app.backup.BackupAgentHelper agent = new android.app.backup.BackupAgentHelper() {
            @Override
            public void onCreate() {
                addHelper("prefs", new android.app.backup.SharedPreferencesBackupHelper(a, "p"));
                addHelper("files", new android.app.backup.FileBackupHelper(a, "f"));
            }
        };
        agent.onCreate();
        return String.valueOf(agent.getBaseContext());
    }

    /**
     * Serves {@code /r} (a redirect to {@code /hello.txt}), {@code /hello.txt} (echoing the
     * X-Probe header) and 404 for anything else, one connection at a time.
     */
    private static java.net.ServerSocket server() throws java.io.IOException {
        java.net.ServerSocket server = new java.net.ServerSocket(0, 8,
                java.net.InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            while (true) {
                try (java.net.Socket s = server.accept()) {
                    java.io.BufferedReader in = new java.io.BufferedReader(
                            new java.io.InputStreamReader(s.getInputStream(), "UTF-8"));
                    String path = in.readLine().split(" ")[1];
                    String probe = "";
                    for (String h; (h = in.readLine()) != null && !h.isEmpty(); ) {
                        if (h.toLowerCase(java.util.Locale.ROOT).startsWith("x-probe:")) {
                            probe = h.substring(8).trim();
                        }
                    }
                    String head;
                    String body = "";
                    if (path.equals("/r")) {
                        head = "HTTP/1.1 302 Found\r\nLocation: /hello.txt";
                    } else if (path.equals("/hello.txt")) {
                        body = "hello " + probe;
                        head = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8";
                    } else {
                        head = "HTTP/1.1 404 Not Found";
                    }
                    s.getOutputStream().write((head + "\r\nContent-Length: " + body.length()
                            + "\r\nConnection: close\r\n\r\n" + body).getBytes("UTF-8"));
                } catch (java.io.IOException e) {
                    return;
                }
            }
        }, "http");
        t.setDaemon(true);
        t.start();
        return server;
    }

    /** Waits for download {@code id} to end; its cursor row. */
    private static android.database.Cursor finished(android.app.DownloadManager dm, long id)
            throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            android.database.Cursor c = dm.query(new android.app.DownloadManager.Query()
                    .setFilterById(id));
            c.moveToFirst();
            int status = c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS));
            if (status == android.app.DownloadManager.STATUS_SUCCESSFUL
                    || status == android.app.DownloadManager.STATUS_FAILED) {
                return c;
            }
            c.close();
            Thread.sleep(10);
        }
        throw new IllegalStateException("download " + id + " did not finish");
    }

    private static void download(Activity a) throws Exception {
        android.app.DownloadManager dm = a.getSystemService(android.app.DownloadManager.class);
        a.registerReceiver(new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, android.content.Intent intent) {
                Log.d(MainActivity.TAG, "appCore downloadComplete id=" + intent.getLongExtra(
                        android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1));
                context.unregisterReceiver(this);
            }
        }, new android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                Context.RECEIVER_EXPORTED);
        java.net.ServerSocket server = server();
        String base = "http://127.0.0.1:" + server.getLocalPort();
        long id = dm.enqueue(new android.app.DownloadManager.Request(Uri.parse(base + "/r"))
                .addRequestHeader("X-Probe", "world").setTitle("Hello")
                .setDestinationInExternalFilesDir(a, null, "hello.txt"));
        android.database.Cursor c = finished(dm, id);
        java.io.File file = new java.io.File(Uri.parse(c.getString(c.getColumnIndexOrThrow(
                android.app.DownloadManager.COLUMN_LOCAL_URI))).getPath());
        String text;
        try (InputStream in = a.getContentResolver().openInputStream(
                dm.getUriForDownloadedFile(id))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int b; (b = in.read()) >= 0; ) {
                out.write(b);
            }
            text = out.toString("UTF-8");
        }
        String row = c.getString(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TITLE))
                + "," + c.getLong(c.getColumnIndexOrThrow(
                        android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                + "," + dm.getMimeTypeForDownloadedFile(id) + "," + file.getName();
        c.close();
        long missing = dm.enqueue(new android.app.DownloadManager.Request(
                Uri.parse(base + "/missing")));
        c = finished(dm, missing);
        String failed = c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS))
                + "," + c.getInt(c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_REASON));
        c.close();
        server.close();
        String bad;
        try {
            new android.app.DownloadManager.Request(Uri.parse("ftp://example.com/a"));
            bad = "accepted";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        int removed = dm.remove(id, missing);
        Log.d(MainActivity.TAG, "appCore download text=" + text + " row=" + row
                + " failed=" + failed + " bad=" + bad + " removed=" + removed + ","
                + file.exists() + " left=" + dm.query(new android.app.DownloadManager.Query())
                        .getCount());
    }

    /** Created by the {@code <fragment>} tag of layout/fragment_tag. */
    public static class TagFragment extends Fragment {
        boolean inflated;

        @Override
        public void onInflate(Context context, AttributeSet attrs, Bundle savedInstanceState) {
            super.onInflate(context, attrs, savedInstanceState);
            inflated = attrs != null;
        }

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
            TextView t = new TextView(inflater.getContext());
            t.setText("tagged");
            return t;
        }
    }

    /** Searchable through android.app.default_searchable (MainActivity's meta-data). */
    public static class Redirect extends Activity {
    }

    /** Neither searchable nor redirecting. */
    public static class Plain extends Activity {
    }
}
