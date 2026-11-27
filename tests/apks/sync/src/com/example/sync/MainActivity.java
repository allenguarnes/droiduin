package com.example.sync;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.PeriodicSync;
import android.content.SyncAdapterType;
import android.content.SyncInfo;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The first run goes through the sync settings and operations; the second (a new process)
 * reads the settings back and adds an account while it runs.
 */
public class MainActivity extends Activity {
    static final String TYPE = "com.example.sync";
    static final String AUTH = "com.example.sync.items";

    private volatile int mSeen;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        File marker = new File(getFilesDir(), "ran");
        final boolean again = marker.exists();
        new Thread(() -> {
            try {
                if (again) {
                    second();
                } else {
                    marker.createNewFile();
                    first();
                }
            } catch (Exception e) {
                Log.e("Sync", "failed", e);
                log("failed " + e);
            }
            runOnUiThread(this::finish);
        }).start();
    }

    private void first() throws Exception {
        Account sam = new Account("sam", TYPE);
        StringBuilder types = new StringBuilder();
        for (SyncAdapterType t : ContentResolver.getSyncAdapterTypes()) {
            types.append(t.authority).append('/').append(t.accountType).append(" visible ")
                    .append(t.isUserVisible()).append(" uploads ").append(t.supportsUploading())
                    .append(" parallel ").append(t.allowParallelSyncs()).append(" always ")
                    .append(t.isAlwaysSyncable());
        }
        log("adapters " + types);
        log("before syncable " + ContentResolver.getIsSyncable(sam, AUTH) + " master "
                + ContentResolver.getMasterSyncAutomatically() + " auto "
                + ContentResolver.getSyncAutomatically(sam, AUTH) + " unknown authority "
                + ContentResolver.getIsSyncable(sam, "com.example.none"));
        Object handle = ContentResolver.addStatusChangeListener(
                ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE
                        | ContentResolver.SYNC_OBSERVER_TYPE_PENDING
                        | ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS,
                which -> mSeen |= which);

        // Added: an initialization sync marks it syncable (the adapter auto-initializes).
        boolean added = AccountManager.get(this).addAccountExplicitly(sam, null, null);
        boolean init = waitFor(() -> ContentResolver.getIsSyncable(sam, AUTH) == 1);
        log("added " + added + " initialized " + init + " performed "
                + SyncService.sPerformed.get());

        // Automatic sync off: only a manual sync runs.
        ContentResolver.requestSync(sam, AUTH, new Bundle());
        Thread.sleep(1500);
        log("auto off: performed " + SyncService.sPerformed.get() + " pending "
                + ContentResolver.isSyncPending(sam, AUTH));
        Bundle manual = new Bundle();
        manual.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true);
        manual.putBoolean("slow", true);
        manual.putString("tag", "manual");
        ContentResolver.requestSync(sam, AUTH, manual);
        boolean active = waitFor(() -> ContentResolver.isSyncActive(sam, AUTH));
        List<SyncInfo> current = ContentResolver.getCurrentSyncs();
        String info = current.size() + " " + (current.isEmpty() ? null
                : current.get(0).authority + " " + current.get(0).account.equals(sam));
        boolean ended = waitFor(() -> !ContentResolver.isSyncActive(sam, AUTH));
        log("manual: active " + active + " current " + info + " ended " + ended + " performed "
                + SyncService.sPerformed.get() + " " + SyncService.sLast);

        // Turning automatic sync on syncs.
        ContentResolver.setSyncAutomatically(sam, AUTH, true);
        boolean auto = waitFor(() -> SyncService.sPerformed.get() == 2);
        log("auto on: synced " + auto + " auto " + ContentResolver.getSyncAutomatically(sam, AUTH)
                + " " + SyncService.sLast);
        waitFor(() -> !ContentResolver.isSyncActive(sam, AUTH));

        // A change notified with syncToNetwork (the default) schedules an upload sync.
        getContentResolver().notifyChange(Uri.parse("content://" + AUTH + "/items"), null);
        boolean pending = waitFor(() -> ContentResolver.isSyncPending(sam, AUTH));
        ContentResolver.cancelSync(sam, AUTH);
        boolean canceled = waitFor(() -> !ContentResolver.isSyncPending(sam, AUTH));
        getContentResolver().notifyChange(Uri.parse("content://" + AUTH + "/items"), null, false);
        Thread.sleep(500);
        log("change: upload pending " + pending + " canceled " + canceled
                + " without syncToNetwork " + ContentResolver.isSyncPending(sam, AUTH));

        // A soft error is retried after a back-off; a hard error is not.
        Bundle fail = new Bundle();
        fail.putBoolean("fail", true);
        ContentResolver.requestSync(sam, AUTH, fail);
        boolean failed = waitFor(() -> SyncService.sPerformed.get() == 3
                && !ContentResolver.isSyncActive(sam, AUTH));
        boolean retry = waitFor(() -> ContentResolver.isSyncPending(sam, AUTH));
        ContentResolver.cancelSync(sam, AUTH);
        waitFor(() -> !ContentResolver.isSyncPending(sam, AUTH));
        Bundle hard = new Bundle();
        hard.putBoolean("hard", true);
        ContentResolver.requestSync(sam, AUTH, hard);
        boolean hardFailed = waitFor(() -> SyncService.sPerformed.get() == 4
                && !ContentResolver.isSyncActive(sam, AUTH));
        Thread.sleep(500);
        log("errors: soft " + failed + " retry pending " + retry + " hard " + hardFailed
                + " retry pending " + ContentResolver.isSyncPending(sam, AUTH));

        // The master switch: off, nothing syncs; on again, a sync.
        ContentResolver.setMasterSyncAutomatically(false);
        ContentResolver.requestSync(sam, AUTH, new Bundle());
        Thread.sleep(1500);
        int off = SyncService.sPerformed.get();
        ContentResolver.setMasterSyncAutomatically(true);
        boolean on = waitFor(() -> SyncService.sPerformed.get() == 5);
        log("master: off performed " + off + " on synced " + on + " master "
                + ContentResolver.getMasterSyncAutomatically());

        // Periodic syncs: at least 15 minutes apart, one per extras.
        Bundle p = new Bundle();
        p.putInt("p", 1);
        ContentResolver.addPeriodicSync(sam, AUTH, p, 60);
        ContentResolver.addPeriodicSync(sam, AUTH, new Bundle(), 7200);
        String periodic = periodic(sam);
        ContentResolver.removePeriodicSync(sam, AUTH, p);
        log("periodic " + periodic + " after remove " + periodic(sam));
        try {
            Bundle bad = new Bundle();
            bad.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true);
            ContentResolver.addPeriodicSync(sam, AUTH, bad, 3600);
            log("periodic manual accepted");
        } catch (IllegalArgumentException e) {
            log("periodic manual refused");
        }
        Thread.sleep(300);
        ContentResolver.removeStatusChangeListener(handle);
        log("listener heard " + mSeen);
    }

    private void second() throws Exception {
        Account sam = new Account("sam", TYPE);
        log("kept: master " + ContentResolver.getMasterSyncAutomatically() + " syncable "
                + ContentResolver.getIsSyncable(sam, AUTH) + " auto "
                + ContentResolver.getSyncAutomatically(sam, AUTH) + " periodic "
                + periodic(sam));
        // An account added while the app runs gets its initialization sync.
        Thread.sleep(2000);
        Account tia = new Account("tia", TYPE);
        AccountManager.get(this).addAccountExplicitly(tia, null, null);
        boolean init = waitFor(() -> ContentResolver.getIsSyncable(tia, AUTH) == 1);
        Thread.sleep(500);
        log("added tia initialized " + init + " auto "
                + ContentResolver.getSyncAutomatically(tia, AUTH) + " performed "
                + SyncService.sPerformed.get());
    }

    private static String periodic(Account account) {
        StringBuilder sb = new StringBuilder();
        for (PeriodicSync s : ContentResolver.getPeriodicSyncs(account, AUTH)) {
            sb.append('[').append(s.period).append(' ').append(s.extras.getInt("p")).append(']');
        }
        return sb.toString();
    }

    private static boolean waitFor(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(100);
        }
        return false;
    }

    private static void log(String s) {
        Log.d("Sync", s);
    }
}
