package com.example.notifications;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.widget.RemoteViews;

/**
 * Creates channels and posts notifications, then waits for the desktop (a fake server in the
 * test) to click and dismiss them: the PendingIntents land in {@link Events}. With
 * {@code -Dnotifications.offline=1} it finishes right after posting. With
 * {@code -Dnotifications.progress=1} it instead posts a burst of progress updates (see
 * {@link #progress}).
 */
public class MainActivity extends Activity {
    static final String TAG = "Notifications";
    private static MainActivity sCurrent;
    private NotificationManager mNm;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sCurrent = this;
        mNm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Log.d(TAG, "service same=" + (mNm == getSystemService(NotificationManager.class))
                + " enabled=" + mNm.areNotificationsEnabled());

        mNm.createNotificationChannelGroup(new NotificationChannelGroup("g", "Group"));
        NotificationChannel chat = new NotificationChannel("chat", "Chat",
                NotificationManager.IMPORTANCE_HIGH);
        chat.setGroup("g");
        mNm.createNotificationChannel(chat);
        mNm.createNotificationChannel(new NotificationChannel("quiet", "Quiet",
                NotificationManager.IMPORTANCE_LOW));
        mNm.createNotificationChannel(new NotificationChannel("min", "Min",
                NotificationManager.IMPORTANCE_MIN));
        mNm.createNotificationChannel(new NotificationChannel("gone", "Gone",
                NotificationManager.IMPORTANCE_DEFAULT));
        mNm.deleteNotificationChannel("gone");
        // Recreating lowers the importance, never raises it.
        mNm.createNotificationChannel(new NotificationChannel("quiet", "Quiet 2",
                NotificationManager.IMPORTANCE_HIGH));
        StringBuilder channels = new StringBuilder();
        for (NotificationChannel c : mNm.getNotificationChannels()) {
            channels.append(' ').append(c.getId()).append(':').append(c.getName()).append(':')
                    .append(c.getImportance()).append(':').append(c.getGroup());
        }
        Log.d(TAG, "channels" + channels + " group="
                + mNm.getNotificationChannelGroup("g").getChannels().size());
        if (System.getProperty("notifications.progress") != null) {
            new Thread(this::progress).start();
            return;
        }

        Bitmap icon = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888);
        icon.eraseColor(Color.RED);
        Notification.Builder a = new Notification.Builder(this, "chat")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Hello")
                .setContentText("World")
                .setSubText("sub")
                .setLargeIcon(icon)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(event(1, "click"))
                .setDeleteIntent(event(2, "delete-a"))
                .addAction(new Notification.Action.Builder(null, "Reply", event(3, "reply"))
                        .build());
        mNm.notify(1, a.build());
        // An update replaces the same desktop notification.
        a.setStyle(new Notification.BigTextStyle().setBigContentTitle("Big title")
                .bigText("Big <text> & more"));
        mNm.notify(1, a.build());

        mNm.notify("t", 2, new Notification.Builder(this, "quiet")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Progress")
                .setProgress(200, 60, false)
                .setOngoing(true)
                .build());
        mNm.cancel("t", 2);

        mNm.notify(3, new Notification.Builder(this, "min")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Dismiss me")
                .setStyle(new Notification.InboxStyle().addLine("one").addLine("two"))
                .setTimeoutAfter(60000)
                .setDeleteIntent(event(4, "delete"))
                .build());

        StringBuilder active = new StringBuilder();
        for (StatusBarNotification s : mNm.getActiveNotifications()) {
            active.append(' ').append(s.getId()).append(':').append(s.getTag()).append(':')
                    .append(s.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE))
                    .append(':').append(s.getNotification().getChannelId());
        }
        Log.d(TAG, "active" + active);

        // A custom layout without a title: drawn as the image (360 dp wide, 40 dp high), its
        // texts as the summary and body. Cancelled right away.
        RemoteViews custom = new RemoteViews(getPackageName(), R.layout.custom);
        custom.setTextViewText(R.id.custom_title, "Custom title");
        custom.setTextViewText(R.id.custom_text, "Custom text");
        mNm.notify(4, new Notification.Builder(this, "quiet")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setCustomContentView(custom)
                .build());
        mNm.cancel(4);
        Log.d(TAG, "posted");
        if (System.getProperty("notifications.offline") != null) {
            finishTest();
        } else {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                Log.d(TAG, "timed out");
                finishTest();
            }, 60000);
        }
    }

    /**
     * From a worker thread, as WorkManager does: a progress notification updated 100 times in
     * about 2 s, then (after the last state had time to arrive) a new title with
     * only-alert-once, a cancel, and a notification the test's server refuses at first, whose
     * dismissal ends the test.
     */
    private void progress() {
        Notification.Builder b = new Notification.Builder(this, "chat")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Downloading")
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        long start = android.os.SystemClock.uptimeMillis();
        for (int i = 0; i < 100; i++) {
            mNm.notify(5, b.setContentText(i + " / 100").setProgress(100, i, false).build());
            sleep(20);
        }
        Log.d(TAG, "progress posted in " + (android.os.SystemClock.uptimeMillis() - start)
                + " ms");
        sleep(1500);
        mNm.notify(5, b.setContentTitle("Installing").setContentText("")
                .setProgress(0, 0, false).build());
        sleep(200);
        mNm.cancel(5);
        mNm.notify(6, new Notification.Builder(this, "chat")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Retry")
                .setDeleteIntent(event(5, "delete"))
                .build());
        Log.d(TAG, "retry posted");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private PendingIntent event(int code, String what) {
        return PendingIntent.getBroadcast(this, code,
                new Intent(this, Events.class).putExtra("what", what),
                PendingIntent.FLAG_IMMUTABLE);
    }

    static void finishTest() {
        MainActivity a = sCurrent;
        Log.d(TAG, "done active=" + a.mNm.getActiveNotifications().length);
        a.finish();
    }
}
