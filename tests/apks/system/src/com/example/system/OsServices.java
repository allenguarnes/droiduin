package com.example.system;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerFuture;
import android.app.GrammaticalInflectionManager;
import android.app.role.RoleManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Accounts: a type without an authenticator here (reads and writes refused, authenticator
 * requests failing through their futures and callbacks) and the app's own authenticator type
 * (explicit add, password, user data, cached tokens, listener, rename, visibility, removal),
 * the role and grammatical inflection services, the
 * master sync switch, pipes and socket pairs (also through a Parcel), and shared memory.
 */
final class OsServices {
    static void log(Context context) throws Exception {
        AccountManager am = AccountManager.get(context);
        Account ada = new Account("ada", "com.example.system");
        HandlerThread thread = new HandlerThread("accounts");
        thread.start();
        CountDownLatch called = new CountDownLatch(1);
        AccountManagerFuture<Bundle> future = am.getAuthToken(ada, "full", null, false,
                f -> called.countDown(), new Handler(thread.getLooper()));
        String token;
        try {
            future.getResult();
            token = "result";
        } catch (android.accounts.AuthenticatorException e) {
            token = "AuthenticatorException:" + e.getMessage();
        }
        boolean callback = called.await(5, TimeUnit.SECONDS);
        thread.quit();
        Bundle none = am.getAuthTokenByFeatures("com.example.system", "full", null, null, null,
                null, null, null).getResult();
        Intent choose = AccountManager.newChooseAccountIntent(null, null, null, null, null, null,
                null);
        Log.d(MainActivity.TAG, "osServices accounts service="
                + (context.getSystemService(Context.ACCOUNT_SERVICE) == am) + " userData="
                + attempt(() -> am.getUserData(ada, "k")) + " added="
                + attempt(() -> am.addAccountExplicitly(ada, "pw", null)) + " removed="
                + attempt(() -> am.removeAccountExplicitly(ada)) + " visibility="
                + attempt(() -> am.getAccountVisibility(ada, "x")) + " token=" + token + " callback=" + callback
                + " features=" + none.getString(AccountManager.KEY_ACCOUNT_NAME) + ","
                + none.getString(AccountManager.KEY_AUTHTOKEN) + " choose="
                + choose.getComponent().flattenToShortString());
        ownAccounts(am);

        RoleManager roles = context.getSystemService(RoleManager.class);
        GrammaticalInflectionManager grammar =
                context.getSystemService(GrammaticalInflectionManager.class);
        int before = grammar.getApplicationGrammaticalGender();
        grammar.setRequestedApplicationGrammaticalGender(
                android.content.res.Configuration.GRAMMATICAL_GENDER_FEMININE);
        ContentResolver.setMasterSyncAutomatically(false);
        boolean master = ContentResolver.getMasterSyncAutomatically();
        ContentResolver.setMasterSyncAutomatically(true);
        Log.d(MainActivity.TAG, "osServices role=" + roles.isRoleAvailable(RoleManager.ROLE_SMS)
                + "," + roles.isRoleHeld(RoleManager.ROLE_BROWSER) + " grammar=" + before + ","
                + grammar.getApplicationGrammaticalGender() + "," + grammar.getSystemGrammaticalGender()
                + " masterSync=" + master + " adapters="
                + ContentResolver.getSyncAdapterTypes().length);

        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        Parcel parcel = Parcel.obtain();
        pipe[1].writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        ParcelFileDescriptor writer = ParcelFileDescriptor.CREATOR.createFromParcel(parcel);
        boolean own = writer.getFd() != pipe[1].getFd();
        pipe[1].close();
        try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(writer)) {
            out.write("hi".getBytes());
        }
        String piped = read(pipe[0]);
        ParcelFileDescriptor[] pair = ParcelFileDescriptor.createSocketPair();
        try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pair[0])) {
            out.write("yo".getBytes());
        }
        Log.d(MainActivity.TAG, "osServices fds pipe=" + piped + " parcelDup=" + own + " socket="
                + read(pair[1]));

        SharedMemory shm = SharedMemory.create("system", 4096);
        ByteBuffer rw = shm.mapReadWrite();
        rw.putInt(0, 42);
        int seen = shm.mapReadOnly().getInt(0);
        shm.setProtect(OsConstants.PROT_READ);
        String readOnly;
        try {
            shm.mapReadWrite();
            readOnly = "mapped";
        } catch (ErrnoException e) {
            readOnly = OsConstants.errnoName(e.errno);
        }
        parcel = Parcel.obtain();
        shm.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        SharedMemory copy = SharedMemory.CREATOR.createFromParcel(parcel);
        shm.close();
        extras(context);
        android.content.pm.PackageManager pm = context.getPackageManager();
        android.content.pm.ApplicationInfo self = context.getApplicationInfo();
        Log.d(MainActivity.TAG, "osServices appInfo category="
                + android.content.pm.ApplicationInfo.getCategoryTitle(context,
                        android.content.pm.ApplicationInfo.CATEGORY_GAME)
                + " description=" + self.loadDescription(pm) + " compare="
                + new android.content.pm.ApplicationInfo.DisplayNameComparator(pm).compare(self, self));
        Log.d(MainActivity.TAG, "osServices shm size=" + copy.getSize() + " shared=" + seen
                + " readOnly=" + readOnly + " copy=" + copy.mapReadOnly().getInt(0));
        copy.close();
        // Android's Bundle is an ArrayMap: removing keys while iterating keySet() never throws
        // (apps do it, e.g. to strip extras); a removed slot reads as a null key.
        android.os.Bundle strip = new android.os.Bundle();
        strip.putInt("a", 1);
        strip.putInt("b", 2);
        strip.putInt("c", 3);
        for (String key : strip.keySet()) {
            if (!"b".equals(key)) {
                strip.remove(key);
            }
        }
        Log.d(MainActivity.TAG, "osServices bundle strip=" + new java.util.ArrayList<>(strip.keySet()));
        absent(context);
        logcat();
        pm(context);
        shell(context);
    }

    /** The authenticator this app declares; never bound here. */
    public static final class Authenticator extends android.app.Service {
        @Override
        public android.os.IBinder onBind(Intent intent) {
            return null;
        }
    }

    /** Accounts of the app's own authenticator type, as its package may manage them. */
    private static void ownAccounts(AccountManager am) throws Exception {
        String type = "com.example.system.account";
        Account bob = new Account("bob", type);
        android.accounts.AuthenticatorDescription[] auths = am.getAuthenticatorTypes();
        // Called once the main thread is free: the change broadcast arrives there, as on
        // Android, so the listener can't be awaited here.
        am.addOnAccountsUpdatedListener(new android.accounts.OnAccountsUpdateListener() {
            @Override
            public void onAccountsUpdated(Account[] accounts) {
                Log.d(MainActivity.TAG, "osServices accountsListener heard=true");
                am.removeOnAccountsUpdatedListener(this);
            }
        }, null, false, new String[] {type});
        Bundle data = new Bundle();
        data.putString("k", "v");
        boolean added = am.addAccountExplicitly(bob, "pw", data);
        boolean again = am.addAccountExplicitly(bob, "other", null);
        am.setAuthToken(bob, "full", "t1");
        String cached = am.getAuthToken(bob, "full", null, false, null, null).getResult()
                .getString(AccountManager.KEY_AUTHTOKEN);
        am.invalidateAuthToken(type, "t1");
        String invalidated = am.peekAuthToken(bob, "full");
        am.setAuthToken(bob, "full", "t2");
        am.setPassword(bob, "pw2");
        String afterPassword = am.peekAuthToken(bob, "full");
        Account robert = am.renameAccount(bob, "robert", null, null).getResult();
        Log.d(MainActivity.TAG, "osServices ownAccounts auth=" + auths.length + ":"
                + auths[0].type + "," + auths[0].packageName + "," + auths[0].customTokens
                + " added=" + added + "," + again
                + " password=" + am.getPassword(robert) + " userData=" + am.getUserData(robert, "k")
                + " token=" + cached + "," + invalidated + "," + afterPassword + " renamed="
                + robert.name + "," + am.getPreviousName(robert) + "," + am.getAccountsByType(type).length
                + " visibility=" + am.getAccountVisibility(robert, "com.example.system") + ","
                + am.setAccountVisibility(robert, "x", AccountManager.VISIBILITY_VISIBLE) + ","
                + am.getAccountVisibility(robert, "x") + " removed=" + am.removeAccountExplicitly(robert)
                + " left=" + am.getAccounts().length);
    }

    /**
     * Platform features a desktop lacks, as AOSP answers without them: no biometric hardware,
     * no fingerprint, print, content capture, translation or credential service, captioning
     * off, no USB device, no Vulkan features headless; PrintedPdfDocument page geometry; a
     * scroll capture target.
     */
    /** Whether the Vulkan features are reported, by name and in the available list. */
    static String vulkan(android.content.pm.PackageManager pm) {
        int listed = 0;
        for (android.content.pm.FeatureInfo f : pm.getSystemAvailableFeatures()) {
            if (f.name != null && f.name.startsWith("android.hardware.vulkan.")) listed++;
        }
        return pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
                + "," + pm.hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x400003)
                + "," + pm.hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_COMPUTE)
                + "," + listed;
    }

    static void absent(Context context) throws Exception {
        android.hardware.biometrics.BiometricManager bio =
                context.getSystemService(android.hardware.biometrics.BiometricManager.class);
        android.print.PrintManager print =
                (android.print.PrintManager) context.getSystemService(Context.PRINT_SERVICE);
        android.print.PrintAttributes attrs = new android.print.PrintAttributes.Builder()
                .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(new android.print.PrintAttributes.Margins(500, 1000, 500, 1000))
                .build();
        android.print.pdf.PrintedPdfDocument pdf =
                new android.print.pdf.PrintedPdfDocument(context, attrs);
        android.graphics.pdf.PdfDocument.Page page = pdf.startPage(2);
        String pageInfo = pdf.getPageWidth() + "x" + pdf.getPageHeight() + ","
                + pdf.getPageContentRect().toShortString() + ","
                + page.getInfo().getPageNumber();
        pdf.finishPage(page);
        pdf.close();
        android.view.accessibility.CaptioningManager captions =
                context.getSystemService(android.view.accessibility.CaptioningManager.class);
        android.view.accessibility.CaptioningManager.CaptioningChangeListener listener =
                new android.view.accessibility.CaptioningManager.CaptioningChangeListener() {};
        captions.addCaptioningChangeListener(listener);
        captions.removeCaptioningChangeListener(listener);
        android.view.accessibility.CaptioningManager.CaptionStyle style = captions.getUserStyle();
        android.hardware.usb.UsbManager usb =
                (android.hardware.usb.UsbManager) context.getSystemService(Context.USB_SERVICE);
        android.nfc.NfcManager nfc =
                (android.nfc.NfcManager) context.getSystemService(Context.NFC_SERVICE);
        android.view.View view = new android.view.View(context);
        android.view.ScrollCaptureTarget target = new android.view.ScrollCaptureTarget(view,
                new android.graphics.Rect(0, 0, 10, 10), new android.graphics.Point(1, 2),
                new android.view.ScrollCaptureCallback() {
                    @Override public void onScrollCaptureSearch(
                            android.os.CancellationSignal signal,
                            java.util.function.Consumer<android.graphics.Rect> onReady) {}
                    @Override public void onScrollCaptureStart(
                            android.view.ScrollCaptureSession session,
                            android.os.CancellationSignal signal, Runnable onReady) {}
                    @Override public void onScrollCaptureImageRequest(
                            android.view.ScrollCaptureSession session,
                            android.os.CancellationSignal signal, android.graphics.Rect captureArea,
                            java.util.function.Consumer<android.graphics.Rect> onComplete) {}
                    @Override public void onScrollCaptureEnd(Runnable onReady) {}
                });
        target.setScrollBounds(new android.graphics.Rect(0, 0, 5, 5));
        android.service.quicksettings.TileService.requestListeningState(context,
                new android.content.ComponentName(context, MainActivity.class));
        Log.d(MainActivity.TAG, "osServices absent biometric="
                + (bio == context.getSystemService(Context.BIOMETRIC_SERVICE)) + ","
                + bio.canAuthenticate(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK)
                + " fingerprint=" + context.getSystemService("fingerprint")
                + " print=" + print.print("job", null, null) + "," + print.getPrintJobs().size()
                + " pdf=" + pageInfo
                + " capture=" + context.getSystemService("content_capture") + ","
                + context.getSystemService(
                        android.view.contentcapture.ContentCaptureManager.class)
                + " translation=" + context.getSystemService("translation")
                + " credential=" + (context.getSystemService(Context.CREDENTIAL_SERVICE) != null)
                + " captions=" + captions.isEnabled() + "," + captions.getLocale() + ","
                + captions.getFontScale() + "," + Integer.toHexString(style.foregroundColor)
                + "," + style.hasWindowColor()
                + " usb=" + usb.getDeviceList().size() + "," + usb.getAccessoryList()
                + " nfc=" + context.getPackageManager().hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_NFC) + ","
                + nfc.getDefaultAdapter() + ","
                + android.nfc.NfcAdapter.getDefaultAdapter(context)
                + " sip=" + android.net.sip.SipManager.isApiSupported(context) + ","
                + android.net.sip.SipManager.newInstance(context)
                + " identity=" + android.security.identity.IdentityCredentialStore
                        .getInstance(context)
                + " vulkan=" + vulkan(context.getPackageManager())
                + " scroll=" + target.getHint() + "," + target.getScrollBounds().width() + ","
                + (target.getContainingView() == view));
    }

    /**
     * {@code logcat} as crash reporters and log viewers run it: the process's own lines in
     * logcat's formats, filtered by tag, level, buffer and pid; a bad option; following.
     */
    static void logcat() throws Exception {
        String pid = String.valueOf(android.os.Process.myPid());
        Log.i("SysLogcat", "first\nsecond");
        Log.d("SysLogcat", "quiet");
        Log.w("SysOther", "other");
        Runtime rt = Runtime.getRuntime();
        String brief = output(rt.exec("logcat -d -v brief SysLogcat:I *:S"))
                .replaceAll("\\( *" + pid + "\\)", "(pid)");
        String time = output(new ProcessBuilder("/system/bin/logcat", "-d", "-v", "time", "-t",
                "1", "-s", "SysOther").start())
                .replaceAll("\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} ", "<time> ")
                .replaceAll("\\( *" + pid + "\\)", "(pid)");
        String otherPid = output(rt.exec(new String[] {"logcat", "-d", "--pid=1", "-s", "SysOther"}));
        String crash = output(rt.exec("logcat -d -b crash"));
        Process bad = rt.exec("logcat -x");
        String badErr = readAll(bad.getErrorStream()).trim();
        // Following: lines logged after the start arrive; -m ends it.
        Process follow = rt.exec("logcat -v tag -m 2 SysFollow *:S");
        Log.i("SysFollow", "a");
        Log.e("SysFollow", "b");
        String followed = output(follow);
        Process forever = rt.exec("logcat SysNever:V *:S");
        forever.destroy();
        Log.d(MainActivity.TAG, "osServices logcat brief=" + brief + " time=" + time
                + " otherPid=" + otherPid + " crash=" + crash + " bad=" + bad.waitFor() + ","
                + badErr + " follow=" + followed + " destroyed=" + forever.waitFor() + ","
                + forever.getInputStream().read());
    }

    /**
     * {@code pm} as apps run it: its own package's path, a package it can't see, the packages
     * it sees (third-party ones with their paths too), and a command that needs the shell.
     */
    static void pm(Context context) throws Exception {
        Runtime rt = Runtime.getRuntime();
        String self = output(rt.exec("pm path " + context.getPackageName()));
        String none = output(rt.exec(new String[] {"/system/bin/pm", "path", "com.example.none"}));
        String list = output(rt.exec("pm list packages"));
        String third = output(new ProcessBuilder("pm", "list", "packages", "-f", "-3").start());
        Process install = rt.exec("pm install x.apk");
        String installErr = readAll(install.getErrorStream()).trim().replace('\n', '|');
        Log.d(MainActivity.TAG, "osServices pm path=" + self + " none=" + none + " list=" + list
                + " third=" + third + " install=" + install.waitFor() + "," + installErr);
    }

    /**
     * Android's tools run by a shell, as apps and SDKs start them ({@code sh -c "..."}): getprop
     * (the SDK level), logcat (the app's own line) and pm (its own path).
     */
    static void shell(Context context) throws Exception {
        Runtime rt = Runtime.getRuntime();
        String sdk = output(rt.exec(new String[] {"sh", "-c", "getprop ro.build.version.sdk"}));
        Log.i("SysShell", "line");
        String log = output(new ProcessBuilder("/system/bin/sh", "-c",
                "logcat -d -v tag -s 'SysShell:I'").start());
        String path = output(rt.exec(new String[] {"/system/bin/sh", "-c",
                "pm path \"" + context.getPackageName() + "\""}));
        Log.d(MainActivity.TAG, "osServices shell getprop="
                + sdk.equals(android.os.Build.VERSION.SDK_INT + "|0") + " logcat=" + log
                + " pm=" + path);
    }

    /** A process's output, its lines joined with {@code |}, then its exit status. */
    private static String output(Process p) throws Exception {
        return readAll(p.getInputStream()).replace('\n', '|') + p.waitFor();
    }

    private static String readAll(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) >= 0; ) {
            out.write(buf, 0, n);
        }
        return out.toString("UTF-8");
    }

    /** {@code <extra>} tags of an XML resource into a Bundle (Resources.parseBundleExtras). */
    static void extras(Context context) throws Exception {
        android.content.res.Resources res = context.getResources();
        android.content.res.XmlResourceParser parser = res.getXml(
                res.getIdentifier("extras", "xml", context.getPackageName()));
        while (parser.next() != org.xmlpull.v1.XmlPullParser.START_TAG) {
            // to <extras>
        }
        Bundle b = new Bundle();
        res.parseBundleExtras(parser, b);
        Log.d(MainActivity.TAG, "osServices extras keys=" + new java.util.TreeSet<>(b.keySet())
                + " s=" + b.getCharSequence("s") + " b=" + b.getBoolean("b") + " i=" + b.getInt("i")
                + " f=" + b.getFloat("f"));
    }

    /** {@code call}'s result, or the simple name of what it threw. */
    private static String attempt(java.util.concurrent.Callable<?> call) {
        try {
            return String.valueOf(call.call());
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String read(ParcelFileDescriptor fd) throws java.io.IOException {
        try (FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            return new String(buf, 0, Math.max(n, 0));
        }
    }
}
