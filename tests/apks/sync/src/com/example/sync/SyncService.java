package com.example.sync;

import android.accounts.Account;
import android.app.Service;
import android.content.AbstractThreadedSyncAdapter;
import android.content.ContentProviderClient;
import android.content.Intent;
import android.content.SyncResult;
import android.os.Bundle;
import android.os.IBinder;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The sync adapter (auto-initializing, so an initialization sync only marks the account
 * syncable). Extras steer a sync: "slow" takes 800 ms, "fail" ends in a soft error (an I/O
 * exception), "hard" in a hard one (a parse exception); "tag" is recorded.
 */
public class SyncService extends Service {
    static final AtomicInteger sPerformed = new AtomicInteger();
    static volatile String sLast = "";

    private static Adapter sAdapter;

    @Override
    public void onCreate() {
        synchronized (SyncService.class) {
            if (sAdapter == null) {
                sAdapter = new Adapter(this);
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return sAdapter.getSyncAdapterBinder();
    }

    static final class Adapter extends AbstractThreadedSyncAdapter {
        Adapter(Service service) {
            super(service, true);
        }

        @Override
        public void onPerformSync(Account account, Bundle extras, String authority,
                ContentProviderClient provider, SyncResult result) {
            sLast = "thread " + Thread.currentThread().getName().replaceAll("[0-9]+$", "N")
                    + " provider " + (provider != null) + " tag " + extras.getString("tag")
                    + " upload " + extras.getBoolean("upload");
            if (extras.getBoolean("slow")) {
                try {
                    Thread.sleep(800);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (extras.getBoolean("fail")) {
                result.stats.numIoExceptions++;
            }
            if (extras.getBoolean("hard")) {
                result.stats.numParseExceptions++;
            }
            sPerformed.incrementAndGet();
        }
    }
}
