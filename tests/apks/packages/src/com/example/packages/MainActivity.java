package com.example.packages;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import dalvik.system.PathClassLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reads its plugin (assets/ext.apk) as an APK file, installs it through a PackageInstaller
 * session, finds it among the installed packages, loads its class and uninstalls it; logs
 * what it sees for tests/framework/packages.sh. The intent extra {@code step} picks the run:
 * {@code refused} (no "install unknown apps" access: the commit waits for the user, and the
 * app abandons it), {@code install} (with the access) or {@code uninstall}; {@code splits}
 * installs the split app (assets/split/: a base APK and its splits) through one session;
 * {@code delete} asks the system to uninstall itself (refused), then the plugin twice through
 * ACTION_UNINSTALL_PACKAGE and ACTION_DELETE (the test cancels, then confirms the dialog);
 * {@code reinstall} uninstalls the plugin and installs it again in one run; {@code abis}
 * commits the split app with an arm64-v8a split only (assets/abi/), then with an x86_64 split
 * that lacks a library of its arm64-v8a split (assets/abi-extra/), both refused; {@code view}
 * installs the plugin with ACTION_VIEW of its APK through the app's own provider ({@link
 * Files}), then tries a copy signed by someone else (assets/ext-other.apk) with
 * ACTION_INSTALL_PACKAGE, and its file: URI (refused); {@code self-update} opens files/update.apk (a newer version of this
 * app, which the test puts there) as an updater does and waits to be ended. Its own
 * lifecycle is logged under {@link #LIFE}.
 */
public class MainActivity extends Activity {
    static final String TAG = "Packages";
    static final String LIFE = "PackagesLife";
    static final String EXT = "com.example.packages.ext";
    static final String FEATURE = "com.example.packages.extension";
    static final String STATUS = "com.example.packages.STATUS";
    static final String SPLIT = "com.example.packages.split";
    /** Another installed app the test sets up, which this one must not see. */
    static final String UNRELATED = "com.example.dexload";

    private final BlockingQueue<Intent> mStatuses = new LinkedBlockingQueue<>();
    private final BlockingQueue<Intent> mPackageEvents = new LinkedBlockingQueue<>();
    private final BlockingQueue<String> mResults = new LinkedBlockingQueue<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                mStatuses.add(intent);
            }
        }, new IntentFilter(STATUS), Context.RECEIVER_EXPORTED);
        IntentFilter events = new IntentFilter();
        events.addAction(Intent.ACTION_PACKAGE_ADDED);
        events.addAction(Intent.ACTION_PACKAGE_REMOVED);
        events.addDataScheme("package");
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                mPackageEvents.add(intent);
            }
        }, events, Context.RECEIVER_EXPORTED);
        String step = getIntent().getStringExtra("step");
        new Thread(() -> {
            try {
                if ("refused".equals(step)) {
                    refused();
                } else if ("install".equals(step)) {
                    install();
                } else if ("uninstall".equals(step)) {
                    uninstall();
                } else if ("splits".equals(step)) {
                    splits();
                } else if ("delete".equals(step)) {
                    delete();
                } else if ("reinstall".equals(step)) {
                    reinstall();
                } else if ("abis".equals(step)) {
                    abis();
                } else if ("view".equals(step)) {
                    view();
                } else if ("self-update".equals(step)) {
                    selfUpdate();
                } else {
                    Log.e(TAG, "unknown step " + step);
                }
            } catch (Throwable e) {
                Log.e(TAG, "failed", e);
            }
            runOnUiThread(this::finish);
        }).start();
    }

    private void log(String line) {
        Log.d(TAG, line);
    }

    private File extFile() throws Exception {
        File out = new File(getCacheDir(), "ext.apk");
        try (InputStream in = getAssets().open("ext.apk");
                OutputStream o = new FileOutputStream(out)) {
            copy(in, o);
        }
        return out;
    }

    /**
     * The platform package as androidx.media's caller checks read it: a system package of the
     * system uid with one platform certificate that signs nothing of the app.
     */
    private void platform() throws Exception {
        PackageManager pm = getPackageManager();
        PackageInfo p = pm.getPackageInfo("android", PackageManager.GET_SIGNATURES
                | PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_PERMISSIONS);
        ApplicationInfo ai = p.applicationInfo;
        log("platform " + p.packageName + " sdk=" + (p.getLongVersionCode()
                == android.os.Build.VERSION.SDK_INT) + " release="
                + android.os.Build.VERSION.RELEASE.equals(p.versionName) + " system="
                + ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) + " uid=" + ai.uid
                + " packageUid=" + pm.getPackageUid("android", 0) + " label="
                + pm.getApplicationLabel(ai));
        log("platform signatures=" + p.signatures.length + " same="
                + p.signatures[0].equals(p.signingInfo.getApkContentsSigners()[0])
                + " self=" + pm.checkSignatures("android", "android")
                + " app=" + pm.checkSignatures("android", getPackageName())
                + " byUid=" + pm.checkSignatures(android.os.Process.SYSTEM_UID,
                        android.os.Process.myUid())
                + " forUid=" + Arrays.toString(pm.getPackagesForUid(
                        android.os.Process.SYSTEM_UID)));
    }

    /**
     * The app's own APK checksums: the SHA-256 and MD5 asked for (the Merkle root asked for
     * with them is not available), handed over off the main thread, and an unknown
     * package refused.
     */
    private void checksums() throws Exception {
        PackageManager pm = getPackageManager();
        java.util.concurrent.SynchronousQueue<String> done =
                new java.util.concurrent.SynchronousQueue<>();
        pm.requestChecksums(getPackageName(), true,
                android.content.pm.Checksum.TYPE_WHOLE_SHA256
                        | android.content.pm.Checksum.TYPE_WHOLE_MD5
                        | android.content.pm.Checksum.TYPE_WHOLE_MERKLE_ROOT_4K_SHA256,
                PackageManager.TRUST_NONE, list -> {
                    StringBuilder out = new StringBuilder();
                    for (android.content.pm.ApkChecksum c : list) {
                        out.append(' ').append(c.getSplitName()).append(':')
                                .append(c.getType()).append(':');
                        for (byte b : c.getValue()) {
                            out.append(String.format("%02x", b));
                        }
                    }
                    try {
                        done.put(out + " installer=" + list.get(0).getInstallerPackageName()
                                + " main=" + (android.os.Looper.myLooper()
                                        == android.os.Looper.getMainLooper()));
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                });
        String unknown;
        try {
            pm.requestChecksums("com.example.nope", false, 8, PackageManager.TRUST_ALL,
                    list -> { });
            unknown = "found";
        } catch (PackageManager.NameNotFoundException e) {
            unknown = "NameNotFound";
        }
        log("checksums" + done.take() + " unknown=" + unknown);
    }

    /** The plugin as an APK file, then a commit without the access, abandoned. */
    private void refused() throws Exception {
        platform();
        checksums();
        PackageManager pm = getPackageManager();
        File apk = extFile();
        int flags = PackageManager.GET_META_DATA | PackageManager.GET_SIGNING_CERTIFICATES
                | PackageManager.GET_SIGNATURES | PackageManager.GET_CONFIGURATIONS;
        PackageInfo a = pm.getPackageArchiveInfo(apk.getPath(),
                PackageManager.PackageInfoFlags.of(flags));
        ApplicationInfo ai = a.applicationInfo;
        log("archive " + a.packageName + " " + a.versionName + " code=" + a.getLongVersionCode()
                + " class=" + ai.metaData.getString("com.example.packages.class")
                + " nsfw=" + ai.metaData.getInt("com.example.packages.nsfw")
                + " features=" + features(a));
        log("archive paths source=" + apk.getPath().equals(ai.sourceDir)
                + " public=" + apk.getPath().equals(ai.publicSourceDir)
                + " lib=" + ai.nativeLibraryDir + " label=" + pm.getApplicationLabel(ai)
                + " icon=" + (pm.getApplicationIcon(ai) != null));
        log("archive signing scheme=" + (a.signingInfo.hasMultipleSigners() ? "multi" : "one")
                + " signers=" + a.signingInfo.getApkContentsSigners().length
                + " signatures=" + a.signatures.length
                + " same=" + a.signatures[0].equals(a.signingInfo.getApkContentsSigners()[0]));
        log("before visible=" + visible(EXT) + " canInstall=" + pm.canRequestPackageInstalls());
        // The host refuses app code that goes around the session and its check.
        Object bypass = Class.forName("droiduin.app.InstalledPackages")
                .getMethod("install", String[].class, String.class, boolean.class)
                .invoke(null, new String[] {apk.getPath()}, getPackageName(), false);
        log("bypass refused=" + (bypass != null));
        int id = commit(apk);
        Intent pending = status();
        Intent confirm = pending.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        log("status " + pending.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " confirm="
                + (confirm != null ? confirm.getAction() : null) + " session="
                + (confirm != null
                        && confirm.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0) == id));
        pm.getPackageInstaller().abandonSession(id);
        Intent aborted = status();
        log("status " + aborted.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " after="
                + visible(EXT) + " sessions=" + pm.getPackageInstaller().getMySessions().size());
    }

    /** A commit with the access, then the installed plugin, its code and visibility. */
    private void install() throws Exception {
        PackageManager pm = getPackageManager();
        File apk = extFile();
        PackageInfo archive = pm.getPackageArchiveInfo(apk.getPath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        log("canInstall=" + pm.canRequestPackageInstalls());
        int id = commit(apk);
        Intent done = status();
        log("status " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " "
                + done.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) + " session="
                + (done.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0) == id));
        Intent added = mPackageEvents.poll(10, TimeUnit.SECONDS);
        log("event " + (added != null ? added.getAction() + " " + added.getData() : null));

        PackageInfo p = pm.getPackageInfo(EXT, PackageManager.GET_META_DATA
                | PackageManager.GET_SIGNING_CERTIFICATES);
        ApplicationInfo ai = p.applicationInfo;
        log("installed " + p.packageName + " " + p.versionName + " label="
                + pm.getApplicationLabel(ai) + " installer=" + pm.getInstallerPackageName(EXT)
                + " lib=" + libraryDirs(ai)
                + " sameSigner=" + Arrays.equals(
                        p.signingInfo.getApkContentsSigners(),
                        archive.signingInfo.getApkContentsSigners()));
        List<String> found = new ArrayList<>();
        for (PackageInfo i : pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(
                PackageManager.GET_CONFIGURATIONS | PackageManager.GET_META_DATA))) {
            if (features(i).contains(FEATURE)) {
                found.add(i.packageName + ":" + i.applicationInfo.metaData
                        .getString("com.example.packages.class"));
            }
        }
        log("extensions " + found + " unrelated=" + visible(UNRELATED));

        String cls = ai.metaData.getString("com.example.packages.class");
        ClassLoader loader = new PathClassLoader(ai.sourceDir, null, getClassLoader());
        log("load " + greet(loader.loadClass(EXT + cls)));
        Context ext = createPackageContext(EXT,
                Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
        log("context " + ext.getPackageName() + " " + greet(ext.getClassLoader()
                .loadClass(EXT + cls)) + " label=" + ext.getResources().getString(ai.labelRes)
                + " http=" + ext.getClassLoader().loadClass(EXT + ".Http").getMethod("version")
                        .invoke(null) + " host=" + ext.getPackageManager().getApplicationInfo(
                                getPackageName(), PackageManager.GET_META_DATA).packageName);
        String secure;
        try {
            createPackageContext(EXT, Context.CONTEXT_INCLUDE_CODE);
            secure = "allowed";
        } catch (SecurityException e) {
            secure = "SecurityException";
        }
        String unrelated;
        try {
            createPackageContext(UNRELATED, 0);
            unrelated = "found";
        } catch (PackageManager.NameNotFoundException e) {
            unrelated = "NameNotFound";
        }
        log("context withoutIgnoreSecurity=" + secure + " unrelated=" + unrelated);
    }

    private void uninstall() throws Exception {
        PackageManager pm = getPackageManager();
        log("before visible=" + visible(EXT));
        pm.getPackageInstaller().uninstall(EXT, statusSender(1).getIntentSender());
        Intent done = status();
        Intent removed = mPackageEvents.poll(10, TimeUnit.SECONDS);
        log("uninstall " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " event="
                + (removed != null ? removed.getAction() + " " + removed.getData() : null)
                + " after=" + visible(EXT));
    }

    /** Uninstalls the plugin, installs it again; then it is visible, resources and all. */
    private void reinstall() throws Exception {
        PackageManager pm = getPackageManager();
        log("reinstall before visible=" + visible(EXT));
        pm.getPackageInstaller().uninstall(EXT, statusSender(1).getIntentSender());
        log("reinstall uninstall " + status().getIntExtra(PackageInstaller.EXTRA_STATUS, 99)
                + " after=" + visible(EXT));
        commit(extFile());
        Intent done = status();
        log("reinstall status " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " "
                + done.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        PackageInfo p = pm.getPackageInfo(EXT, PackageManager.GET_META_DATA);
        ApplicationInfo ai = p.applicationInfo;
        Context ext = createPackageContext(EXT, 0);
        log("reinstall installed " + p.versionName + " label=" + pm.getApplicationLabel(ai)
                + " res=" + ext.getResources().getString(ai.labelRes)
                + " class=" + ai.metaData.getString("com.example.packages.class"));
    }

    /**
     * The split app with native code for arm64-v8a only, then with x86_64 code that lacks a
     * library its arm64-v8a code has: both refused, nothing installed.
     */
    private void abis() throws Exception {
        commitAssets("split/base.apk", "abi/split_config.arm64_v8a.apk");
        Intent done = status();
        log("abis status " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " "
                + done.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                + " installed=" + visible(SPLIT));
        commitAssets("split/base.apk", "abi/split_config.x86_64.apk",
                "abi-extra/split_config.arm64_v8a.apk");
        done = status();
        log("abis incomplete status " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " "
                + done.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                + " installed=" + visible(SPLIT));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(LIFE, "resume");
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(LIFE, "pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(LIFE, "stop");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(LIFE, "result " + requestCode);
        mResults.add(requestCode + " " + resultCode + " result="
                + (data != null ? data.getIntExtra("android.intent.extra.INSTALL_RESULT", 99)
                        : null));
    }

    /** Asks the system to uninstall {@code pkg} for a result; what came back. */
    private String askDelete(String action, String pkg, int code) throws InterruptedException {
        Intent intent = new Intent(action, android.net.Uri.parse("package:" + pkg))
                .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        runOnUiThread(() -> startActivityForResult(intent, code));
        return mResults.poll(120, TimeUnit.SECONDS);
    }

    private void delete() throws Exception {
        log("delete self " + askDelete(Intent.ACTION_DELETE, getPackageName(), 1));
        log("delete cancel " + askDelete(Intent.ACTION_UNINSTALL_PACKAGE, EXT, 2)
                + " after=" + visible(EXT));
        log("delete ok " + askDelete(Intent.ACTION_DELETE, EXT, 3));
        Intent removed = mPackageEvents.poll(10, TimeUnit.SECONDS);
        log("delete event=" + (removed != null ? removed.getAction() + " " + removed.getData()
                : null) + " after=" + visible(EXT));
    }

    static final String APK = "application/vnd.android.package-archive";

    /** {@code name} in the app's files dir, through its provider. */
    private static android.net.Uri file(String name) {
        return android.net.Uri.parse("content://com.example.packages.files/" + name);
    }

    /** Asks the system to install with {@code intent}, for a result; what came back. */
    private String askInstall(Intent intent, int code) throws InterruptedException {
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        runOnUiThread(() -> startActivityForResult(intent, code));
        return mResults.poll(120, TimeUnit.SECONDS);
    }

    private void view() throws Exception {
        for (String name : new String[] {"ext.apk", "ext-other.apk"}) {
            try (InputStream in = getAssets().open(name);
                    OutputStream out = new FileOutputStream(new File(getFilesDir(), name))) {
                copy(in, out);
            }
        }
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(file("ext.apk"), APK);
        android.content.ComponentName handler = view.resolveActivity(getPackageManager());
        log("view resolves " + (handler != null ? handler.flattenToShortString() : null));
        log("view install " + askInstall(view, 4));
        Intent added = mPackageEvents.poll(10, TimeUnit.SECONDS);
        log("view event=" + (added != null ? added.getAction() + " " + added.getData() : null)
                + " installed=" + visible(EXT));
        log("view other signer " + askInstall(
                new Intent(Intent.ACTION_INSTALL_PACKAGE, file("ext-other.apk")), 5));
        // A file: URI, as Android 15 answers it for an app targeting API 24+.
        Intent byPath = new Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.fromFile(
                new File(getFilesDir(), "ext.apk")), APK);
        String thrown = "nothing";
        try {
            startActivity(byPath);
        } catch (RuntimeException e) {
            thrown = e.getClass().getName();
        }
        log("view file resolves=" + (byPath.resolveActivity(getPackageManager()) != null)
                + " start=" + thrown);
    }

    /** As an app's updater: its newer version opened as it is, then it waits to be ended. */
    private void selfUpdate() throws Exception {
        try (OutputStream out = new FileOutputStream(new File(getFilesDir(), "marker"))) {
            out.write('1');
        }
        log("self-update version " + getPackageManager().getPackageInfo(getPackageName(), 0)
                .getLongVersionCode());
        getApplicationContext().startActivity(new Intent(Intent.ACTION_VIEW)
                .setDataAndType(file("update.apk"), APK)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
        Thread.sleep(120_000);
        log("self-update not ended");
    }

    /** The split app's base APK and splits, written to one session and committed. */
    private void splits() throws Exception {
        String[] assets = getAssets().list("split");
        for (int i = 0; i < assets.length; i++) {
            assets[i] = "split/" + assets[i];
        }
        String[] names = commitAssets(assets);
        Arrays.sort(names);
        log("split session names=" + Arrays.toString(names));
        Intent done = status();
        log("split status " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99) + " "
                + done.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) + " "
                + done.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        PackageInfo p = getPackageManager().getPackageInfo(SPLIT, 0);
        log("split installed " + p.versionName + " splits=" + Arrays.toString(p.splitNames)
                + " sources=" + p.applicationInfo.splitSourceDirs.length);
        // The app installed it, so it sees it: its launch intent starts it on the host.
        Intent launch = getPackageManager().getLaunchIntentForPackage(SPLIT);
        log("split launch " + launch.getComponent().flattenToShortString());
        startActivity(launch);
    }

    /** Writes the split app's APKs {@code assets} to a new session and commits it; its names. */
    private String[] commitAssets(String... assets) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(SPLIT);
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            for (String asset : assets) {
                String name = asset.substring(asset.lastIndexOf('/') + 1);
                try (InputStream in = getAssets().open(asset);
                        OutputStream out = session.openWrite(name, 0, -1)) {
                    copy(in, out);
                    session.fsync(out);
                }
            }
            String[] names = session.getNames();
            session.commit(statusSender(id).getIntentSender());
            return names;
        }
    }

    /** Writes {@code apk} to a new session and commits it; the session id. */
    private int commit(File apk) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        params.setSize(apk.length());
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new java.io.FileInputStream(apk);
                    OutputStream out = session.openWrite("ext.apk", 0, apk.length())) {
                copy(in, out);
                session.fsync(out);
            }
            log("session names=" + Arrays.toString(session.getNames())
                    + " info=" + (installer.getSessionInfo(id) != null));
            session.commit(statusSender(id).getIntentSender());
        }
        return id;
    }

    private PendingIntent statusSender(int code) {
        return PendingIntent.getBroadcast(this, code,
                new Intent(STATUS).setPackage(getPackageName()), PendingIntent.FLAG_MUTABLE);
    }

    private Intent status() throws InterruptedException {
        Intent i = mStatuses.poll(120, TimeUnit.SECONDS);
        if (i == null) {
            throw new IllegalStateException("no status");
        }
        return i;
    }

    private boolean visible(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
        }
    }

    /**
     * Whether the package's native library dirs are Android's: nativeLibraryRootDir (a hidden
     * field, read by reflection as apps do) its app dir's lib/, nativeLibraryDir its x86_64/.
     */
    private static boolean libraryDirs(ApplicationInfo ai) throws Exception {
        String root = (String) ApplicationInfo.class.getField("nativeLibraryRootDir").get(ai);
        return root.endsWith("/data/app/" + ai.packageName + "/lib")
                && ai.nativeLibraryDir.equals(root + "/x86_64");
    }

    private static List<String> features(PackageInfo p) {
        List<String> out = new ArrayList<>();
        for (FeatureInfo f : p.reqFeatures != null ? p.reqFeatures : new FeatureInfo[0]) {
            out.add(f.name);
        }
        return out;
    }

    private static String greet(Class<?> c) throws Exception {
        Object o = c.getDeclaredConstructor().newInstance();
        return (String) c.getMethod("greet", String.class).invoke(o, "app");
    }
}
