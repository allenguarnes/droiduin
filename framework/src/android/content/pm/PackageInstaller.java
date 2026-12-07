package android.content.pm;

import android.content.Intent;
import android.content.IntentSender;
import android.net.Uri;
import android.util.Log;

import droiduin.app.InstalledPackages;

import java.io.File;
import java.io.IOException;

/**
 * The app's package installer: sessions it writes one APK to and commits, and uninstalls of
 * packages it installed. Sessions live in the app's process (none survive it); their files
 * are staged in its {@code code_cache/package_installer/<id>/}.
 *
 * <p>A commit installs the APK into the prefix as {@code droiduin install} does (through the
 * sandbox host, which checks it) and reports to the status {@link IntentSender} with
 * {@link #EXTRA_STATUS}, {@link #EXTRA_SESSION_ID} and {@link #EXTRA_PACKAGE_NAME}, then
 * broadcasts {@link Intent#ACTION_PACKAGE_ADDED} (and {@link Intent#ACTION_PACKAGE_REPLACED})
 * to the app. Installing needs the app's "install unknown apps" access
 * ({@link PackageManager#canRequestPackageInstalls}): the app must request
 * {@code REQUEST_INSTALL_PACKAGES} (else {@link #STATUS_FAILURE}), and until the user turns
 * the app's "Install other apps" switch on in the hub, the commit reports
 * {@link #STATUS_PENDING_USER_ACTION} with a confirmation intent (which opens that page)
 * and waits up to ten minutes for it, then installs or reports
 * {@link #STATUS_FAILURE_ABORTED}. The switch is the master switch: a first install by the
 * app (or one over a package another installer installed) also asks the user, outside the
 * app (its name, icon and this app's name), and Cancel reports
 * {@link #STATUS_FAILURE_ABORTED}; an update of a package the app installed doesn't ask, as
 * Android 12+ allows without user action. A session may hold a base APK and its splits (or splits of an
 * installed package of the same version); one whose native code is for other ABIs only
 * reports {@link #STATUS_FAILURE_INCOMPATIBLE} ({@code INSTALL_FAILED_NO_MATCHING_ABIS}), as
 * on Android, and so does one whose native code for this PC is incomplete (it needs ARM
 * translation). Multi-package, staged and archive sessions are not
 * supported. Uninstalling needs {@code REQUEST_DELETE_PACKAGES} and works for packages the
 * app installed ({@link #STATUS_FAILURE_BLOCKED} otherwise).
 */
public class PackageInstaller {
    public static final String ACTION_SESSION_COMMITTED = "android.content.pm.action.SESSION_COMMITTED";
    public static final String ACTION_SESSION_DETAILS = "android.content.pm.action.SESSION_DETAILS";
    public static final String ACTION_SESSION_UPDATED = "android.content.pm.action.SESSION_UPDATED";
    public static final String EXTRA_INSTALL_CONSTRAINTS = "android.content.pm.extra.INSTALL_CONSTRAINTS";
    public static final String EXTRA_INSTALL_CONSTRAINTS_RESULT = "android.content.pm.extra.INSTALL_CONSTRAINTS_RESULT";
    public static final String EXTRA_OTHER_PACKAGE_NAME = "android.content.pm.extra.OTHER_PACKAGE_NAME";
    public static final String EXTRA_PACKAGE_NAME = "android.content.pm.extra.PACKAGE_NAME";
    public static final String EXTRA_PRE_APPROVAL = "android.content.pm.extra.PRE_APPROVAL";
    public static final String EXTRA_SESSION = "android.content.pm.extra.SESSION";
    public static final String EXTRA_SESSION_ID = "android.content.pm.extra.SESSION_ID";
    public static final String EXTRA_STATUS = "android.content.pm.extra.STATUS";
    public static final String EXTRA_STATUS_MESSAGE = "android.content.pm.extra.STATUS_MESSAGE";
    public static final String EXTRA_STORAGE_PATH = "android.content.pm.extra.STORAGE_PATH";
    public static final String EXTRA_UNARCHIVE_ALL_USERS = "android.content.pm.extra.UNARCHIVE_ALL_USERS";
    public static final String EXTRA_UNARCHIVE_ID = "android.content.pm.extra.UNARCHIVE_ID";
    public static final String EXTRA_UNARCHIVE_PACKAGE_NAME = "android.content.pm.extra.UNARCHIVE_PACKAGE_NAME";
    public static final String EXTRA_UNARCHIVE_STATUS = "android.content.pm.extra.UNARCHIVE_STATUS";
    public static final int PACKAGE_SOURCE_DOWNLOADED_FILE = 4;
    public static final int PACKAGE_SOURCE_LOCAL_FILE = 3;
    public static final int PACKAGE_SOURCE_OTHER = 1;
    public static final int PACKAGE_SOURCE_STORE = 2;
    public static final int PACKAGE_SOURCE_UNSPECIFIED = 0;
    public static final int STATUS_FAILURE = 1;
    public static final int STATUS_FAILURE_ABORTED = 3;
    public static final int STATUS_FAILURE_BLOCKED = 2;
    public static final int STATUS_FAILURE_CONFLICT = 5;
    public static final int STATUS_FAILURE_INCOMPATIBLE = 7;
    public static final int STATUS_FAILURE_INVALID = 4;
    public static final int STATUS_FAILURE_STORAGE = 6;
    public static final int STATUS_FAILURE_TIMEOUT = 8;
    public static final int STATUS_PENDING_USER_ACTION = -1;
    public static final int STATUS_SUCCESS = 0;
    public static final int UNARCHIVAL_ERROR_INSTALLER_DISABLED = 4;
    public static final int UNARCHIVAL_ERROR_INSTALLER_UNINSTALLED = 5;
    public static final int UNARCHIVAL_ERROR_INSUFFICIENT_STORAGE = 2;
    public static final int UNARCHIVAL_ERROR_NO_CONNECTIVITY = 3;
    public static final int UNARCHIVAL_ERROR_USER_ACTION_NEEDED = 1;
    public static final int UNARCHIVAL_GENERIC_ERROR = 100;
    public static final int UNARCHIVAL_OK = 0;
    private static final String TAG = "PackageInstaller";
    private static final java.util.Random RANDOM = new java.util.Random();
    /** AOSP hidden {@code ACTION_CONFIRM_INSTALL}: the intent a pending session starts. */
    private static final String ACTION_CONFIRM_INSTALL =
            "android.content.pm.action.CONFIRM_INSTALL";
    /** How long a commit waits for the user to allow installs, and how often it looks. */
    private static final long USER_ACTION_TIMEOUT_MS = 10 * 60 * 1000;
    private static final long USER_ACTION_POLL_MS = 500;

    private final String mPackageName;
    private final File mDataDir;
    private final PackageManager mPm;
    private final java.util.function.Consumer<Intent> mBroadcast;
    private final java.util.HashMap<Integer, State> mSessions = new java.util.HashMap<>();
    private final java.util.ArrayList<Callback> mCallbacks = new java.util.ArrayList<>();

    /**
     * The installer of app {@code packageName} (data dir {@code dataDir}), with its package
     * manager and a way to broadcast to it.
     */
    @droiduin.Internal
    public PackageInstaller(String packageName, File dataDir, PackageManager pm,
            java.util.function.Consumer<Intent> broadcast) {
        mPackageName = packageName;
        mDataDir = dataDir;
        mPm = pm;
        mBroadcast = broadcast;
    }

    /** The session {@code id}, which must be one of the app's. */
    private State state(int id) {
        synchronized (mSessions) {
            State s = mSessions.get(id);
            if (s == null) {
                throw new SecurityException("Caller has no access to session " + id);
            }
            return s;
        }
    }

    private java.util.List<Callback> callbacks() {
        synchronized (mCallbacks) {
            return new java.util.ArrayList<>(mCallbacks);
        }
    }

    /** Forgets session {@code s} and its files, and tells the callbacks. */
    private void finished(State s, boolean success) {
        synchronized (mSessions) {
            mSessions.remove(s.id);
        }
        delete(s.dir);
        for (Callback c : callbacks()) {
            c.post(() -> c.callback.onFinished(s.id, success));
        }
    }

    private static void delete(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                delete(c);
            }
        }
        f.delete();
    }

    /** Seals {@code s} and installs it in the background (see the class docs). */
    void commit(State s, IntentSender receiver) {
        java.util.Objects.requireNonNull(receiver, "statusReceiver cannot be null");
        s.seal();
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                ok = install(s, receiver);
            } catch (RuntimeException e) {
                Log.w(TAG, "Session " + s.id + " failed", e);
                send(receiver, s.status(STATUS_FAILURE, String.valueOf(e)));
            } finally {
                finished(s, ok);
            }
        }, "PackageInstaller-" + s.id);
        t.setDaemon(true);
        t.start();
    }

    /**
     * Installs the session's APKs (a base APK and its splits, which the install checks belong
     * together) and reports how that went; whether it was installed.
     */
    private boolean install(State s, IntentSender receiver) {
        String[] names = s.dir.list();
        if (names == null || names.length == 0) {
            send(receiver, s.status(STATUS_FAILURE_INVALID, "No APK was written"));
            return false;
        }
        java.util.Arrays.sort(names);
        String[] apks = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            apks[i] = new File(s.dir, names[i]).getPath();
        }
        PackageInfo info = mPm.getPackageArchiveInfo(apks[0], 0);
        if (info == null) {
            send(receiver, s.status(STATUS_FAILURE_INVALID, "Not a readable APK"));
            return false;
        }
        s.packageName = info.packageName;
        if (s.params.mAppPackageName != null && !s.params.mAppPackageName.equals(s.packageName)) {
            send(receiver, s.status(STATUS_FAILURE_INVALID, "The APK is " + s.packageName
                    + ", not " + s.params.mAppPackageName));
            return false;
        }
        if (!requests(android.Manifest.permission.REQUEST_INSTALL_PACKAGES)) {
            send(receiver, s.status(STATUS_FAILURE, mPackageName
                    + " does not request " + android.Manifest.permission.REQUEST_INSTALL_PACKAGES));
            return false;
        }
        if (!mPm.canRequestPackageInstalls()) {
            Log.i(TAG, "Session " + s.id + " waits for the user to allow " + mPackageName
                    + " to install apps");
            Intent confirm = new Intent(ACTION_CONFIRM_INSTALL).putExtra(EXTRA_SESSION_ID, s.id);
            send(receiver, s.status(STATUS_PENDING_USER_ACTION, null)
                    .putExtra(Intent.EXTRA_INTENT, confirm));
            if (!awaitUser(s)) {
                send(receiver, s.status(STATUS_FAILURE_ABORTED,
                        "The user did not allow " + mPackageName + " to install apps"));
                return false;
            }
        }
        boolean replacing = installed(s.packageName);
        String error = InstalledPackages.install(apks, mPackageName, false);
        if (error != null) {
            int code = error.contains("update incompatible")
                    || error.contains("it can't be replaced") ? STATUS_FAILURE_CONFLICT
                    : error.contains("may not install") ? STATUS_FAILURE_BLOCKED
                    : error.contains("the user cancelled") ? STATUS_FAILURE_ABORTED
                    : error.contains("this device's ABI)") ? STATUS_FAILURE_INCOMPATIBLE
                    : STATUS_FAILURE;
            if (code == STATUS_FAILURE_INCOMPATIBLE) {
                // Native code for other ABIs only, or incomplete for ours (it needs ARM
                // translation): Android's code, then why.
                error = "INSTALL_FAILED_NO_MATCHING_ABIS: "
                        + error.substring(Math.max(0, error.indexOf("native code")));
            }
            Log.w(TAG, "Session " + s.id + ": " + error);
            send(receiver, s.status(code, error));
            return false;
        }
        Log.i(TAG, "Session " + s.id + " installed " + s.packageName);
        broadcast(Intent.ACTION_PACKAGE_ADDED, s.packageName, replacing);
        if (replacing) {
            broadcast(Intent.ACTION_PACKAGE_REPLACED, s.packageName, true);
        }
        send(receiver, s.status(STATUS_SUCCESS, "INSTALL_SUCCEEDED"));
        return true;
    }

    /** Waits for the app's "install unknown apps" access; false when abandoned or late. */
    private boolean awaitUser(State s) {
        long deadline = System.currentTimeMillis() + USER_ACTION_TIMEOUT_MS;
        while (!mPm.canRequestPackageInstalls()) {
            if (s.abandoned() || System.currentTimeMillis() > deadline) {
                return false;
            }
            try {
                Thread.sleep(USER_ACTION_POLL_MS);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return true;
    }

    /** Whether the app's manifest requests {@code permission}. */
    private boolean requests(String permission) {
        try {
            String[] requested = mPm.getPackageInfo(mPackageName,
                    PackageManager.GET_PERMISSIONS).requestedPermissions;
            return requested != null && java.util.Arrays.asList(requested).contains(permission);
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private boolean installed(String packageName) {
        try {
            mPm.getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void uninstallPackage(String packageName, IntentSender receiver) {
        if (!requests(android.Manifest.permission.REQUEST_DELETE_PACKAGES)) {
            throw new SecurityException(mPackageName + " does not request "
                    + android.Manifest.permission.REQUEST_DELETE_PACKAGES);
        }
        Thread t = new Thread(() -> {
            String error = InstalledPackages.uninstall(packageName, mPackageName);
            send(receiver, new Intent().putExtra(EXTRA_PACKAGE_NAME, packageName)
                    .putExtra(EXTRA_STATUS, error == null ? STATUS_SUCCESS : STATUS_FAILURE_BLOCKED)
                    .putExtra(EXTRA_STATUS_MESSAGE, error == null ? "DELETE_SUCCEEDED" : error));
        }, "PackageInstaller-uninstall");
        t.setDaemon(true);
        t.start();
    }

    /** A package broadcast to the app, as the system sends it. */
    private void broadcast(String action, String packageName, boolean replacing) {
        Intent intent = new Intent(action, Uri.fromParts("package", packageName, null))
                .putExtra(Intent.EXTRA_UID, android.os.Process.myUid());
        if (replacing) {
            intent.putExtra(Intent.EXTRA_REPLACING, true);
        }
        mBroadcast.accept(intent);
    }

    /** Sends {@code fillIn} through the app's status receiver. */
    private static void send(IntentSender receiver, Intent fillIn) {
        if (receiver == null) {
            return;
        }
        try {
            receiver.sendIntent(null, 0, fillIn, null, null);
        } catch (IntentSender.SendIntentException e) {
            Log.w(TAG, "Status not delivered: " + e);
        }
    }

    /** A session's state. */
    private static final class State {
        final int id;
        final SessionParams params;
        final File dir;
        final long created = System.currentTimeMillis();
        volatile String packageName;
        volatile float progress;
        private boolean mCommitted;
        private boolean mAbandoned;

        State(int id, SessionParams params, File dir) {
            this.id = id;
            this.params = params;
            this.dir = dir;
        }

        synchronized void checkOpen() {
            if (mCommitted || mAbandoned) {
                throw new SecurityException("Session " + id + " was committed or abandoned");
            }
        }

        synchronized void seal() {
            checkOpen();
            mCommitted = true;
        }

        synchronized void abandon() {
            mAbandoned = true;
        }

        synchronized boolean abandoned() {
            return mAbandoned;
        }

        synchronized boolean committed() {
            return mCommitted;
        }

        /** The session's file {@code name}. */
        File file(String name) {
            if (name == null || name.isEmpty() || name.contains("/") || name.equals(".")
                    || name.equals("..")) {
                throw new IllegalArgumentException("Invalid name: " + name);
            }
            return new File(dir, name);
        }

        SessionInfo info(String installer) {
            SessionInfo info = new SessionInfo();
            info.mSessionId = id;
            info.mParams = params;
            info.mAppPackageName = packageName != null ? packageName : params.mAppPackageName;
            info.mInstallerPackageName = installer;
            info.mCreated = created;
            info.mProgress = progress;
            info.mCommitted = committed();
            info.mActive = committed();
            return info;
        }

        /** The fill-in intent of a status. */
        Intent status(int status, String message) {
            Intent out = new Intent().putExtra(EXTRA_SESSION_ID, id).putExtra(EXTRA_STATUS, status);
            if (message != null) {
                out.putExtra(EXTRA_STATUS_MESSAGE, message);
            }
            if (packageName != null) {
                out.putExtra(EXTRA_PACKAGE_NAME, packageName);
            }
            return out;
        }
    }

    /** A registered {@link SessionCallback} and the handler it runs on. */
    private static final class Callback {
        final SessionCallback callback;
        final android.os.Handler handler;

        Callback(SessionCallback callback, android.os.Handler handler) {
            this.callback = callback;
            this.handler = handler;
        }

        void post(Runnable r) {
            handler.post(r);
        }
    }
    public void abandonSession(int p0) {
        State s = state(p0);
        boolean committed = s.committed();
        s.abandon();
        // A committed session's install thread finishes it.
        if (!committed) {
            finished(s, false);
        }
    }
    public void checkInstallConstraints(java.util.List<java.lang.String> p0, android.content.pm.PackageInstaller.InstallConstraints p1, java.util.concurrent.Executor p2, java.util.function.Consumer<android.content.pm.PackageInstaller.InstallConstraintsResult> p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#checkInstallConstraints(java.util.List,android.content.pm.PackageInstaller.InstallConstraints,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void commitSessionAfterInstallConstraintsAreMet(int p0, android.content.IntentSender p1, android.content.pm.PackageInstaller.InstallConstraints p2, long p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#commitSessionAfterInstallConstraintsAreMet(int,android.content.IntentSender,android.content.pm.PackageInstaller.InstallConstraints,long)");
    }
    public int createSession(android.content.pm.PackageInstaller.SessionParams p0) throws java.io.IOException {
        if (p0.mMode != SessionParams.MODE_FULL_INSTALL) {
            throw new IllegalArgumentException("Only full installs are supported here");
        }
        State s;
        synchronized (mSessions) {
            int id;
            do {
                id = RANDOM.nextInt(Integer.MAX_VALUE - 1) + 1;
            } while (mSessions.containsKey(id));
            s = new State(id, p0, new java.io.File(mDataDir, "code_cache/package_installer/" + id));
            mSessions.put(id, s);
        }
        if (!s.dir.mkdirs() && !s.dir.isDirectory()) {
            throw new java.io.IOException("Cannot create " + s.dir);
        }
        for (Callback c : callbacks()) {
            c.post(() -> c.callback.onCreated(s.id));
        }
        return s.id;
    }
    @Deprecated public android.content.pm.PackageInstaller.SessionInfo getActiveStagedSession() {
        return null;
    }
    public java.util.List<android.content.pm.PackageInstaller.SessionInfo> getActiveStagedSessions() {
        return new java.util.ArrayList<>();
    }
    public java.util.List<android.content.pm.PackageInstaller.SessionInfo> getAllSessions() {
        return getMySessions();
    }
    public java.util.List<android.content.pm.PackageInstaller.SessionInfo> getMySessions() {
        java.util.ArrayList<SessionInfo> out = new java.util.ArrayList<>();
        synchronized (mSessions) {
            for (State s : mSessions.values()) {
                out.add(s.info(mPackageName));
            }
        }
        return out;
    }
    public android.content.pm.PackageInstaller.SessionInfo getSessionInfo(int p0) {
        synchronized (mSessions) {
            State s = mSessions.get(p0);
            return s != null ? s.info(mPackageName) : null;
        }
    }
    public java.util.List<android.content.pm.PackageInstaller.SessionInfo> getStagedSessions() {
        return new java.util.ArrayList<>();
    }
    public void installExistingPackage(String p0, int p1, android.content.IntentSender p2) {
        // Packages are installed for the one user there is.
        Intent status = new Intent().putExtra(EXTRA_PACKAGE_NAME, p0)
                .putExtra(EXTRA_STATUS, STATUS_FAILURE)
                .putExtra(EXTRA_STATUS_MESSAGE, "No other users to install for");
        send(p2, status);
    }
    public void installPackageArchived(android.content.pm.ArchivedPackageInfo p0, android.content.pm.PackageInstaller.SessionParams p1, android.content.IntentSender p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#installPackageArchived(android.content.pm.ArchivedPackageInfo,android.content.pm.PackageInstaller.SessionParams,android.content.IntentSender)");
    }
    public android.content.pm.PackageInstaller.Session openSession(int p0) throws java.io.IOException {
        State s = state(p0);
        if (s.committed()) {
            throw new SecurityException("Session " + p0 + " was committed");
        }
        return new Session(this, s);
    }
    public void registerSessionCallback(android.content.pm.PackageInstaller.SessionCallback p0) {
        registerSessionCallback(p0, new android.os.Handler(android.os.Looper.getMainLooper()));
    }
    public void registerSessionCallback(android.content.pm.PackageInstaller.SessionCallback p0, android.os.Handler p1) {
        synchronized (mCallbacks) {
            mCallbacks.add(new Callback(p0, p1));
        }
    }
    public void reportUnarchivalState(android.content.pm.PackageInstaller.UnarchivalState p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#reportUnarchivalState(android.content.pm.PackageInstaller.UnarchivalState)");
    }
    public void reportUnarchivalStatus(int p0, int p1, long p2, android.app.PendingIntent p3) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#reportUnarchivalStatus(int,int,long,android.app.PendingIntent)");
    }
    public void requestArchive(String p0, android.content.IntentSender p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#requestArchive(java.lang.String,android.content.IntentSender)");
    }
    public void requestUnarchive(String p0, android.content.IntentSender p1) throws java.io.IOException, android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#requestUnarchive(java.lang.String,android.content.IntentSender)");
    }
    public void uninstall(String p0, android.content.IntentSender p1) {
        uninstallPackage(p0, p1);
    }
    public void uninstall(android.content.pm.VersionedPackage p0, android.content.IntentSender p1) {
        uninstallPackage(p0.getPackageName(), p1);
    }
    public void uninstall(android.content.pm.VersionedPackage p0, int p1, android.content.IntentSender p2) {
        uninstallPackage(p0.getPackageName(), p2);
    }
    public void uninstallExistingPackage(String p0, android.content.IntentSender p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#uninstallExistingPackage(java.lang.String,android.content.IntentSender)");
    }
    public void unregisterSessionCallback(android.content.pm.PackageInstaller.SessionCallback p0) {
        synchronized (mCallbacks) {
            mCallbacks.removeIf(c -> c.callback == p0);
        }
    }
    public void updateSessionAppIcon(int p0, android.graphics.Bitmap p1) {
        state(p0).params.mAppIcon = p1;
    }
    public void updateSessionAppLabel(int p0, CharSequence p1) {
        state(p0).params.mAppLabel = p1;
    }
    public void waitForInstallConstraints(java.util.List<java.lang.String> p0, android.content.pm.PackageInstaller.InstallConstraints p1, android.content.IntentSender p2, long p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageInstaller#waitForInstallConstraints(java.util.List,android.content.pm.PackageInstaller.InstallConstraints,android.content.IntentSender,long)");
    }
    public static final class InstallConstraints implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.PackageInstaller.InstallConstraints> CREATOR = null;
        public static final android.content.pm.PackageInstaller.InstallConstraints GENTLE_UPDATE = null;
        InstallConstraints() {
        }
        public int describeContents() {
            return 0;
        }
        public boolean isAppNotForegroundRequired() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints#isAppNotForegroundRequired()");
        }
        public boolean isAppNotInteractingRequired() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints#isAppNotInteractingRequired()");
        }
        public boolean isAppNotTopVisibleRequired() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints#isAppNotTopVisibleRequired()");
        }
        public boolean isDeviceIdleRequired() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints#isDeviceIdleRequired()");
        }
        public boolean isNotInCallRequired() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints#isNotInCallRequired()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints#writeToParcel(android.os.Parcel,int)");
        }
        public static final class Builder {
            public Builder() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#<init>()");
            }
            public android.content.pm.PackageInstaller.InstallConstraints build() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#build()");
            }
            public android.content.pm.PackageInstaller.InstallConstraints.Builder setAppNotForegroundRequired() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#setAppNotForegroundRequired()");
            }
            public android.content.pm.PackageInstaller.InstallConstraints.Builder setAppNotInteractingRequired() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#setAppNotInteractingRequired()");
            }
            public android.content.pm.PackageInstaller.InstallConstraints.Builder setAppNotTopVisibleRequired() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#setAppNotTopVisibleRequired()");
            }
            public android.content.pm.PackageInstaller.InstallConstraints.Builder setDeviceIdleRequired() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#setDeviceIdleRequired()");
            }
            public android.content.pm.PackageInstaller.InstallConstraints.Builder setNotInCallRequired() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraints.Builder#setNotInCallRequired()");
            }
        }
    }
    public static final class InstallConstraintsResult implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.PackageInstaller.InstallConstraintsResult> CREATOR = null;
        InstallConstraintsResult() {
        }
        public boolean areAllConstraintsSatisfied() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraintsResult#areAllConstraintsSatisfied()");
        }
        public int describeContents() {
            return 0;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.InstallConstraintsResult#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static final class PreapprovalDetails implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.PackageInstaller.PreapprovalDetails> CREATOR = null;
        PreapprovalDetails() {
        }
        public int describeContents() {
            return 0;
        }
        public android.graphics.Bitmap getIcon() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails#getIcon()");
        }
        public CharSequence getLabel() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails#getLabel()");
        }
        public android.icu.util.ULocale getLocale() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails#getLocale()");
        }
        public String getPackageName() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails#getPackageName()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails#writeToParcel(android.os.Parcel,int)");
        }
        public static final class Builder {
            public Builder() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails.Builder#<init>()");
            }
            public android.content.pm.PackageInstaller.PreapprovalDetails build() {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails.Builder#build()");
            }
            public android.content.pm.PackageInstaller.PreapprovalDetails.Builder setIcon(android.graphics.Bitmap p0) {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails.Builder#setIcon(android.graphics.Bitmap)");
            }
            public android.content.pm.PackageInstaller.PreapprovalDetails.Builder setLabel(CharSequence p0) {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails.Builder#setLabel(java.lang.CharSequence)");
            }
            public android.content.pm.PackageInstaller.PreapprovalDetails.Builder setLocale(android.icu.util.ULocale p0) {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails.Builder#setLocale(android.icu.util.ULocale)");
            }
            public android.content.pm.PackageInstaller.PreapprovalDetails.Builder setPackageName(String p0) {
                throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.PreapprovalDetails.Builder#setPackageName(java.lang.String)");
            }
        }
    }
    public static class Session implements java.io.Closeable {
        private final PackageInstaller mInstaller;
        private final State mState;

        Session(PackageInstaller installer, State state) {
            mInstaller = installer;
            mState = state;
        }
        public void abandon() {
            mInstaller.abandonSession(mState.id);
        }
        public void addChildSessionId(int p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#addChildSessionId(int)");
        }
        public void close() {
            // Nothing held open: streams are the caller's to close.
        }
        public void commit(android.content.IntentSender p0) {
            mInstaller.commit(mState, p0);
        }
        public void fsync(java.io.OutputStream p0) throws java.io.IOException {
            if (!(p0 instanceof java.io.FileOutputStream f)) {
                throw new IllegalArgumentException("Unrecognized stream");
            }
            f.getFD().sync();
        }
        public android.os.PersistableBundle getAppMetadata() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#getAppMetadata()");
        }
        public int[] getChildSessionIds() {
            return new int[0];
        }
        public String[] getNames() throws java.io.IOException {
            String[] names = mState.dir.list();
            return names != null ? names : new String[0];
        }
        public int getParentSessionId() {
            return SessionInfo.INVALID_ID;
        }
        public boolean isApplicationEnabledSettingPersistent() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#isApplicationEnabledSettingPersistent()");
        }
        public boolean isMultiPackage() {
            return false;
        }
        public boolean isRequestUpdateOwnership() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#isRequestUpdateOwnership()");
        }
        public boolean isStaged() {
            return false;
        }
        public java.io.InputStream openRead(String p0) throws java.io.IOException {
            return new java.io.FileInputStream(mState.file(p0));
        }
        public java.io.OutputStream openWrite(String p0, long p1, long p2) throws java.io.IOException {
            mState.checkOpen();
            java.io.RandomAccessFile file = new java.io.RandomAccessFile(mState.file(p0), "rw");
            file.seek(p1);
            return new java.io.FileOutputStream(file.getFD()) {
                @Override
                public void close() throws java.io.IOException {
                    super.close();
                    file.close();
                }
            };
        }
        public void removeChildSessionId(int p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#removeChildSessionId(int)");
        }
        public void removeSplit(String p0) throws java.io.IOException {
            mState.checkOpen();
            java.nio.file.Files.deleteIfExists(mState.file(p0).toPath());
        }
        public void requestChecksums(String p0, int p1, java.util.List<java.security.cert.Certificate> p2, java.util.concurrent.Executor p3, android.content.pm.PackageManager.OnChecksumsReadyListener p4) throws java.security.cert.CertificateEncodingException, java.io.FileNotFoundException {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#requestChecksums(java.lang.String,int,java.util.List,java.util.concurrent.Executor,android.content.pm.PackageManager.OnChecksumsReadyListener)");
        }
        public void requestUserPreapproval(android.content.pm.PackageInstaller.PreapprovalDetails p0, android.content.IntentSender p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#requestUserPreapproval(android.content.pm.PackageInstaller.PreapprovalDetails,android.content.IntentSender)");
        }
        public void setAppMetadata(android.os.PersistableBundle p0) throws java.io.IOException {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#setAppMetadata(android.os.PersistableBundle)");
        }
        @Deprecated public void setChecksums(String p0, java.util.List<android.content.pm.Checksum> p1, byte[] p2) throws java.io.IOException {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#setChecksums(java.lang.String,java.util.List,byte[])");
        }
        public void setStagingProgress(float p0) {
            mState.progress = p0;
        }
        public void transfer(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.Session#transfer(java.lang.String)");
        }
    }
    public abstract static class SessionCallback {
        public SessionCallback() {
        }
        public abstract void onActiveChanged(int p0, boolean p1);
        public abstract void onBadgingChanged(int p0);
        public abstract void onCreated(int p0);
        public abstract void onFinished(int p0, boolean p1);
        public abstract void onProgressChanged(int p0, float p1);
    }
    public static class SessionInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.PackageInstaller.SessionInfo> CREATOR = null;
        public static final int INVALID_ID = -1;
        public static final int SESSION_ACTIVATION_FAILED = 2;
        public static final int SESSION_CONFLICT = 4;
        public static final int SESSION_NO_ERROR = 0;
        public static final int SESSION_UNKNOWN_ERROR = 3;
        public static final int SESSION_VERIFICATION_FAILED = 1;
        @Deprecated public static final int STAGED_SESSION_ACTIVATION_FAILED = 2;
        @Deprecated public static final int STAGED_SESSION_CONFLICT = 4;
        @Deprecated public static final int STAGED_SESSION_NO_ERROR = 0;
        @Deprecated public static final int STAGED_SESSION_UNKNOWN = 3;
        @Deprecated public static final int STAGED_SESSION_VERIFICATION_FAILED = 1;
        int mSessionId;
        String mAppPackageName;
        String mInstallerPackageName;
        SessionParams mParams;
        long mCreated;
        float mProgress;
        boolean mActive;
        boolean mCommitted;

        SessionInfo() {
        }
        public android.content.Intent createDetailsIntent() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#createDetailsIntent()");
        }
        public int describeContents() {
            return 0;
        }
        public android.graphics.Bitmap getAppIcon() {
            return mParams.mAppIcon;
        }
        public CharSequence getAppLabel() {
            return mParams.mAppLabel;
        }
        public String getAppPackageName() {
            return mAppPackageName;
        }
        public int[] getChildSessionIds() {
            return new int[0];
        }
        public long getCreatedMillis() {
            return mCreated;
        }
        public boolean getDontKillApp() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#getDontKillApp()");
        }
        public int getInstallLocation() {
            return mParams.mInstallLocation;
        }
        public int getInstallReason() {
            return mParams.mInstallReason;
        }
        public String getInstallerAttributionTag() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#getInstallerAttributionTag()");
        }
        public String getInstallerPackageName() {
            return mInstallerPackageName;
        }
        public int getInstallerUid() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#getInstallerUid()");
        }
        public int getMode() {
            return mParams.mMode;
        }
        public int getOriginatingUid() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#getOriginatingUid()");
        }
        public android.net.Uri getOriginatingUri() {
            return mParams.mOriginatingUri;
        }
        public int getPackageSource() {
            return mParams.mPackageSource;
        }
        public int getParentSessionId() {
            return SessionInfo.INVALID_ID;
        }
        public float getProgress() {
            return mProgress;
        }
        public android.net.Uri getReferrerUri() {
            return mParams.mReferrerUri;
        }
        public int getRequireUserAction() {
            return mParams.mRequireUserAction;
        }
        public int getSessionId() {
            return mSessionId;
        }
        public long getSize() {
            return mParams.mSize;
        }
        public int getStagedSessionErrorCode() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#getStagedSessionErrorCode()");
        }
        public String getStagedSessionErrorMessage() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#getStagedSessionErrorMessage()");
        }
        public long getUpdatedMillis() {
            return mCreated;
        }
        public android.os.UserHandle getUser() {
            return android.os.Process.myUserHandle();
        }
        public boolean hasParentSessionId() {
            return false;
        }
        public boolean isActive() {
            return mActive;
        }
        public boolean isApplicationEnabledSettingPersistent() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#isApplicationEnabledSettingPersistent()");
        }
        public boolean isAutoInstallDependenciesEnabled() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#isAutoInstallDependenciesEnabled()");
        }
        public boolean isCommitted() {
            return mCommitted;
        }
        public boolean isMultiPackage() {
            return false;
        }
        public boolean isPreApprovalRequested() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#isPreApprovalRequested()");
        }
        public boolean isRequestUpdateOwnership() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#isRequestUpdateOwnership()");
        }
        public boolean isSealed() {
            return mCommitted;
        }
        public boolean isStaged() {
            return false;
        }
        public boolean isStagedSessionActive() {
            return false;
        }
        public boolean isStagedSessionApplied() {
            return false;
        }
        public boolean isStagedSessionFailed() {
            return false;
        }
        public boolean isStagedSessionReady() {
            return false;
        }
        public boolean isUnarchival() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#isUnarchival()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class SessionParams implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.PackageInstaller.SessionParams> CREATOR = null;
        public static final int MODE_FULL_INSTALL = 1;
        public static final int MODE_INHERIT_EXISTING = 2;
        public static final int PERMISSION_STATE_DEFAULT = 0;
        public static final int PERMISSION_STATE_DENIED = 2;
        public static final int PERMISSION_STATE_GRANTED = 1;
        public static final java.util.Set<java.lang.String> RESTRICTED_PERMISSIONS_ALL = null;
        public static final int USER_ACTION_NOT_REQUIRED = 2;
        public static final int USER_ACTION_REQUIRED = 1;
        public static final int USER_ACTION_UNSPECIFIED = 0;
        final int mMode;
        android.graphics.Bitmap mAppIcon;
        CharSequence mAppLabel;
        String mAppPackageName;
        int mInstallLocation = PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY;
        int mInstallReason = PackageManager.INSTALL_REASON_UNKNOWN;
        Uri mOriginatingUri;
        Uri mReferrerUri;
        int mPackageSource = PACKAGE_SOURCE_UNSPECIFIED;
        int mRequireUserAction = USER_ACTION_UNSPECIFIED;
        long mSize = -1;
        public SessionParams(int p0) {
            mMode = p0;
        }
        public int describeContents() {
            return 0;
        }
        public void setAppIcon(android.graphics.Bitmap p0) {
            mAppIcon = p0;
        }
        public void setAppLabel(CharSequence p0) {
            mAppLabel = p0;
        }
        public void setAppPackageName(String p0) {
            mAppPackageName = p0;
        }
        public void setApplicationEnabledSettingPersistent() {
            // Apps have no enabled state of their own here, so an update has none to reset.
        }
        public void setAutoInstallDependenciesEnabled(boolean p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#setAutoInstallDependenciesEnabled(boolean)");
        }
        @Deprecated public void setAutoRevokePermissionsMode(boolean p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#setAutoRevokePermissionsMode(boolean)");
        }
        public void setDontKillApp(boolean p0) {
            // The installer never kills apps here.
        }
        public void setInstallLocation(int p0) {
            mInstallLocation = p0;
        }
        public void setInstallReason(int p0) {
            mInstallReason = p0;
        }
        public void setInstallScenario(int p0) {
            // Scheduling hints: installs run at once here.
        }
        public void setInstallerPackageName(String p0) {
            // The installer of record is the app that commits.
        }
        public void setMultiPackage() {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#setMultiPackage()");
        }
        public void setOriginatingUid(int p0) {
            // One uid.
        }
        public void setOriginatingUri(android.net.Uri p0) {
            mOriginatingUri = p0;
        }
        public void setPackageSource(int p0) {
            mPackageSource = p0;
        }
        public android.content.pm.PackageInstaller.SessionParams setPermissionState(String p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#setPermissionState(java.lang.String,int)");
        }
        public void setReferrerUri(android.net.Uri p0) {
            mReferrerUri = p0;
        }
        public void setRequestUpdateOwnership(boolean p0) {
            // No update ownership: the installer of record is kept.
        }
        public void setRequireUserAction(int p0) {
            mRequireUserAction = p0;
        }
        public void setSize(long p0) {
            mSize = p0;
        }
        public void setUnarchiveId(int p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#setUnarchiveId(int)");
        }
        public void setWhitelistedRestrictedPermissions(java.util.Set<java.lang.String> p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#setWhitelistedRestrictedPermissions(java.util.Set)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.SessionParams#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static final class UnarchivalState {
        UnarchivalState() {
        }
        public static android.content.pm.PackageInstaller.UnarchivalState createGenericErrorState(int p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.UnarchivalState#createGenericErrorState(int)");
        }
        public static android.content.pm.PackageInstaller.UnarchivalState createInsufficientStorageState(int p0, long p1, android.app.PendingIntent p2) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.UnarchivalState#createInsufficientStorageState(int,long,android.app.PendingIntent)");
        }
        public static android.content.pm.PackageInstaller.UnarchivalState createNoConnectivityState(int p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.UnarchivalState#createNoConnectivityState(int)");
        }
        public static android.content.pm.PackageInstaller.UnarchivalState createOkState(int p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.UnarchivalState#createOkState(int)");
        }
        public static android.content.pm.PackageInstaller.UnarchivalState createUserActionRequiredState(int p0, android.app.PendingIntent p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageInstaller.UnarchivalState#createUserActionRequiredState(int,android.app.PendingIntent)");
        }
    }
}
