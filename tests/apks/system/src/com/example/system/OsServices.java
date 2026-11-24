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
 * A device without accounts (reads empty, writes refused, authenticator requests failing
 * through their futures and callbacks), the role and grammatical inflection services, the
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
                + am.getUserData(ada, "k") + " added=" + am.addAccountExplicitly(ada, "pw", null)
                + " removed=" + am.removeAccountExplicitly(ada) + " visibility="
                + am.getAccountVisibility(ada, "x") + " token=" + token + " callback=" + callback
                + " features=" + none.getString(AccountManager.KEY_ACCOUNT_NAME) + ","
                + none.getString(AccountManager.KEY_AUTHTOKEN) + " choose="
                + choose.getComponent().flattenToShortString());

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

    private static String read(ParcelFileDescriptor fd) throws java.io.IOException {
        try (FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            return new String(buf, 0, Math.max(n, 0));
        }
    }
}
