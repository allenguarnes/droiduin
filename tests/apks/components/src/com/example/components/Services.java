package com.example.components;

import android.app.IntentService;
import android.app.Service;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/** The app's services; each reports to {@link MainActivity#next} when its part is done. */
final class Services {
    private Services() {}

    /** Started twice; the second start stops it. */
    public static final class Started extends Service {
        @Override
        public void onCreate() {
            Log.d(App.TAG, "started onCreate app=" + (getApplication() instanceof App)
                    + " inflater=" + (android.view.LayoutInflater.from(this).getContext() == this));
        }

        @Override
        public int onStartCommand(Intent intent, int flags, int startId) {
            Log.d(App.TAG, "started onStartCommand id=" + startId + " n="
                    + intent.getIntExtra("n", -1));
            if (startId == 2) {
                Log.d(App.TAG, "started stopSelfResult(1)=" + stopSelfResult(1));
                stopSelf(2);
            }
            return START_NOT_STICKY;
        }

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }

        @Override
        public void onDestroy() {
            Log.d(App.TAG, "started onDestroy");
            MainActivity.next();
        }
    }

    /** A local-binder service. */
    public static final class Bound extends Service {
        final class Local extends Binder {
            Bound service() {
                return Bound.this;
            }
        }

        private final Local mBinder = new Local();

        int answer() {
            return 42;
        }

        @Override
        public IBinder onBind(Intent intent) {
            Log.d(App.TAG, "bound onBind " + intent.getAction());
            return mBinder;
        }

        @Override
        public boolean onUnbind(Intent intent) {
            Log.d(App.TAG, "bound onUnbind");
            return false;
        }

        @Override
        public void onDestroy() {
            Log.d(App.TAG, "bound onDestroy");
            MainActivity.next();
        }
    }

    /** An IntentService: handles off the main thread, stops itself. */
    public static final class Work extends IntentService {
        public Work() {
            super("work");
        }

        @Override
        protected void onHandleIntent(Intent intent) {
            Log.d(App.TAG, "work onHandleIntent " + intent.getStringExtra("item") + " main="
                    + (Looper.myLooper() == Looper.getMainLooper()));
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            Log.d(App.TAG, "work onDestroy");
            MainActivity.next();
        }
    }

    /**
     * A JobService that posts its notification (removed when the job ends) and finishes its
     * job from another thread.
     */
    public static final class Job extends JobService {
        @Override
        public boolean onStartJob(final JobParameters params) {
            Log.d(App.TAG, "job onStartJob id=" + params.getJobId());
            android.app.NotificationManager nm = getSystemService(
                    android.app.NotificationManager.class);
            nm.createNotificationChannel(new android.app.NotificationChannel("jobs", "Jobs",
                    android.app.NotificationManager.IMPORTANCE_LOW));
            String npe;
            try {
                setNotification(params, 77, null, JOB_END_NOTIFICATION_POLICY_REMOVE);
                npe = "none";
            } catch (NullPointerException e) {
                npe = e.getMessage();
            }
            setNotification(params, 77, new android.app.Notification.Builder(this, "jobs")
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("Syncing").build(), JOB_END_NOTIFICATION_POLICY_REMOVE);
            final String thrown = npe;
            // Posted as on Android: it is up once the main thread gets to it.
            new android.os.Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    Log.d(App.TAG, "job notification npe=" + thrown + " active=" + active());
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            jobFinished(params, false);
                        }
                    }).start();
                }
            });
            return true;
        }

        private String active() {
            StringBuilder ids = new StringBuilder();
            for (android.service.notification.StatusBarNotification n : getSystemService(
                    android.app.NotificationManager.class).getActiveNotifications()) {
                ids.append(n.getId()).append(' ');
            }
            return "[" + ids.toString().trim() + "]";
        }

        @Override
        public boolean onStopJob(JobParameters params) {
            return false;
        }

        @Override
        public void onDestroy() {
            Log.d(App.TAG, "job onDestroy active=" + active());
            MainActivity.next();
        }
    }

    /** A media browser service: three playable items under "root", sent later (detached). */
    public static final class Browser extends android.service.media.MediaBrowserService {
        @Override
        public BrowserRoot onGetRoot(String clientPackageName, int clientUid,
                android.os.Bundle rootHints) {
            android.os.Bundle extras = new android.os.Bundle();
            extras.putBoolean(BrowserRoot.EXTRA_RECENT,
                    getBrowserRootHints().getBoolean(BrowserRoot.EXTRA_RECENT));
            return new BrowserRoot("root", extras);
        }

        @Override
        public void onLoadChildren(String parentId,
                Result<java.util.List<android.media.browse.MediaBrowser.MediaItem>> result) {
            result.detach();
            new android.os.Handler(Looper.getMainLooper()).post(() -> {
                java.util.List<android.media.browse.MediaBrowser.MediaItem> items =
                        new java.util.ArrayList<>();
                for (String id : new String[] {"a", "b", "c"}) {
                    items.add(new android.media.browse.MediaBrowser.MediaItem(
                            new android.media.MediaDescription.Builder().setMediaId(id).build(),
                            android.media.browse.MediaBrowser.MediaItem.FLAG_PLAYABLE));
                }
                result.sendResult(items);
            });
        }
    }
}
