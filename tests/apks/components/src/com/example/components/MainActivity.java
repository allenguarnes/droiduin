package com.example.components;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

/**
 * Checks providers, package info and system services in onCreate, then walks the
 * asynchronous steps (services, receiver, alarm, job, network) one at a time, each started
 * when the previous one reports to {@link #next}, and finishes.
 */
public class MainActivity extends Activity {
    private static final String TAG = App.TAG;
    private static final String DATA = "content://com.example.components.data/names";
    private static MainActivity sCurrent;
    private int mStep;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sCurrent = this;
        try {
            providers();
            files();
            assets();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        packages();
        activityManager();
        systemServices();
        launcherApps();
        mediaRouters();
        next();
    }

    /** The current step reported done: run the next one (from the main loop). */
    static void next() {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                sCurrent.step(sCurrent.mStep++);
            }
        });
    }

    private void providers() {
        ContentResolver cr = getContentResolver();
        Uri names = Uri.parse(DATA);
        final int[] changes = new int[1];
        cr.registerContentObserver(names, true, new ContentObserver(null) {
            @Override
            public void onChange(boolean self) {
                changes[0]++;
            }
        });
        ContentValues v = new ContentValues();
        v.put("name", "ada");
        Uri first = cr.insert(names, v);
        v.put("name", "bob");
        cr.insert(Uri.parse("content://com.example.components.data2/names"), v);
        StringBuilder rows = new StringBuilder();
        try (Cursor c = cr.query(names, null, null, null, null)) {
            while (c.moveToNext()) {
                rows.append(c.getInt(0)).append('=').append(c.getString(1)).append(' ');
            }
        }
        int bob;
        try (Cursor c = cr.query(names, null, "name=?", new String[] {"bob"}, null)) {
            bob = c.getCount();
        }
        Log.d(TAG, "provider insert=" + first + " rows=" + rows + "bob=" + bob
                + " type=" + cr.getType(names) + " changes=" + changes[0]
                + " call=" + cr.call(names, "hi", "x", null).getString("echo"));
        String unknown;
        try {
            cr.insert(Uri.parse("content://nobody/x"), v);
            unknown = "inserted";
        } catch (IllegalArgumentException e) {
            unknown = "IllegalArgument";
        }
        Log.d(TAG, "provider async " + asyncQuery(cr, names));
        Log.d(TAG, "provider unknown query=" + cr.query(Uri.parse("content://nobody/x"), null,
                null, null, null) + " type=" + cr.getType(Uri.parse("content://nobody/x"))
                + " insert=" + unknown + " disabled="
                + cr.acquireContentProviderClient("com.example.components.disabled"));
    }

    /**
     * AsyncQueryHandler: a query on its worker thread, the result on the handler's own looper
     * (a HandlerThread here, so the main thread can wait for it).
     */
    private static String asyncQuery(final ContentResolver cr, final Uri names) {
        final android.os.HandlerThread thread = new android.os.HandlerThread("async");
        thread.start();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final String[] result = new String[1];
        new Handler(thread.getLooper()).post(new Runnable() {
            @Override
            public void run() {
                new android.content.AsyncQueryHandler(cr) {
                    @Override
                    protected void onQueryComplete(int token, Object cookie, Cursor cursor) {
                        result[0] = "token=" + token + " cookie=" + cookie + " rows="
                                + cursor.getCount() + " looper="
                                + (Looper.myLooper() == thread.getLooper());
                        cursor.close();
                        done.countDown();
                    }
                }.startQuery(7, "c", names, null, null, null, null);
            }
        });
        try {
            done.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        thread.quit();
        return result[0];
    }

    private void files() throws IOException {
        File file = new File(getFilesDir(), "note.txt");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write("file text\n".getBytes("UTF-8"));
        }
        ContentResolver cr = getContentResolver();
        String viaFile = readLine(cr.openInputStream(Uri.fromFile(file)));
        String viaRes = readLine(cr.openInputStream(
                Uri.parse("android.resource://" + getPackageName() + "/raw/hello")));
        Uri shared = Uri.parse("content://com.example.components.files/note.txt");
        String viaFd;
        try (ParcelFileDescriptor fd = cr.openFileDescriptor(shared, "r")) {
            viaFd = readLine(new FileInputStream(fd.getFileDescriptor())) + " size="
                    + fd.getStatSize();
        }
        String viaStream = readLine(cr.openInputStream(shared));
        Uri blob = Uri.parse("content://com.example.components.data/blob/1");
        try (java.io.OutputStream out = cr.openOutputStream(blob)) {
            out.write("blob text\n".getBytes("UTF-8"));
        }
        String viaAsset = readLine(cr.openInputStream(blob));
        String missing;
        try {
            cr.openInputStream(Uri.parse("content://nobody/x"));
            missing = "opened";
        } catch (FileNotFoundException e) {
            missing = "FileNotFound";
        }
        Log.d(TAG, "streams file=" + viaFile + " res=" + viaRes + " fd=" + viaFd
                + " provider=" + viaStream + " assetOnly=" + viaAsset + " type=" + cr.getType(shared)
                + " unknown=" + missing);
    }

    /**
     * Asset descriptors (provider files as typed opens, raw resources) and a batch of
     * operations on the Data provider, the second insert naming the first's row.
     */
    private void assets() throws Exception {
        ContentResolver cr = getContentResolver();
        Uri shared = Uri.parse("content://com.example.components.files/note.txt");
        String asset;
        try (android.content.res.AssetFileDescriptor afd = cr.openAssetFileDescriptor(shared, "r")) {
            asset = readLine(afd.createInputStream()) + "," + afd.getLength();
        }
        String image;
        try {
            cr.openTypedAssetFileDescriptor(shared, "image/*", null);
            image = "opened";
        } catch (FileNotFoundException e) {
            image = "FileNotFound";
        }
        long raw;
        try (android.content.res.AssetFileDescriptor afd = cr.openAssetFileDescriptor(
                Uri.parse("android.resource://" + getPackageName() + "/raw/hello"), "r")) {
            raw = afd.getLength();
        }
        Uri names = Uri.parse(DATA);
        java.util.ArrayList<android.content.ContentProviderOperation> ops =
                new java.util.ArrayList<>();
        ops.add(android.content.ContentProviderOperation.newInsert(names)
                .withValue("name", "cy").build());
        ops.add(android.content.ContentProviderOperation.newInsert(names)
                .withValueBackReference("name", 0).build());
        android.content.ContentProviderResult[] results =
                cr.applyBatch("com.example.components.data", ops);
        String unknown;
        try {
            cr.applyBatch("nobody", ops);
            unknown = "applied";
        } catch (IllegalArgumentException e) {
            unknown = "IllegalArgument";
        }
        String last;
        try (Cursor c = cr.query(names, null, null, null, null)) {
            c.moveToLast();
            last = c.getString(1);
        }
        Log.d(TAG, "assets typed=" + asset + " image=" + image + " raw=" + (raw > 0)
                + " batch=" + results[0].uri.getLastPathSegment() + ","
                + results[1].uri.getLastPathSegment() + " backRef=" + last + " unknown=" + unknown);
    }

    private static String readLine(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            return r.readLine();
        }
    }

    private void packages() {
        PackageManager pm = getPackageManager();
        try {
            PackageInfo info = pm.getPackageInfo(getPackageName(),
                    PackageManager.GET_SERVICES | PackageManager.GET_PROVIDERS
                            | PackageManager.GET_RECEIVERS);
            ProviderInfo data = pm.getProviderInfo(
                    new ComponentName(this, "com.example.components.Providers$Data"),
                    PackageManager.GET_META_DATA);
            Bundle m = data.metaData;
            Log.d(TAG, "package version=" + info.versionName + "/" + info.getLongVersionCode()
                    + " services=" + info.services.length + " providers="
                    + info.providers.length + " receivers=" + info.receivers.length
                    + " activities=" + info.activities
                    + " resolve=" + pm.resolveContentProvider("com.example.components.data2", 0)
                            .name
                    + " meta greeting=" + m.getString("greeting") + " count=" + m.getInt("count")
                    + " flag=" + m.getBoolean("flag") + " label=" + m.getString("label")
                    + " res=" + (m.getInt("res") == R.string.label));
        } catch (PackageManager.NameNotFoundException e) {
            throw new RuntimeException(e);
        }
        String property;
        try {
            PackageManager.Property split = pm.getProperty("com.example.split", getPackageName());
            PackageManager.Property res = pm.getProperty("com.example.res",
                    new ComponentName(this, "com.example.components.Providers$Data"));
            String missing;
            try {
                pm.getProperty("com.example.res", getPackageName());
                missing = "found";
            } catch (PackageManager.NameNotFoundException e) {
                missing = "NameNotFound";
            }
            property = "split=" + split.isBoolean() + "/" + split.getBoolean() + " res="
                    + (res.isResourceId() && res.getResourceId() == R.string.label) + "/"
                    + res.getClassName() + " missing=" + missing + " query="
                    + pm.queryProviderProperty("com.example.res").size() + ","
                    + pm.queryApplicationProperty("com.example.res").size();
        } catch (PackageManager.NameNotFoundException e) {
            property = "NameNotFound " + e.getMessage();
        }
        Log.d(TAG, "package property " + property);
        String other;
        try {
            pm.getPackageInfo("com.example.other", 0);
            other = "found";
        } catch (PackageManager.NameNotFoundException e) {
            other = "NameNotFound";
        }
        ComponentName ping = new ComponentName(this, Ping.class);
        pm.setComponentEnabledSetting(ping, PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        int disabled = pm.queryBroadcastReceivers(
                new Intent("com.example.components.PING"), 0).size();
        pm.setComponentEnabledSetting(ping, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP);
        Log.d(TAG, "package other=" + other + " receivers disabled=" + disabled + " default="
                + pm.queryBroadcastReceivers(new Intent("com.example.components.PING"), 0)
                        .size()
                + " services=" + pm.queryIntentServices(
                        new Intent("com.example.components.BIND"), 0).size());
    }

    private void activityManager() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mem);
        // The memory classes against the VM's real limit (droiduin's -Xmx).
        Log.d(TAG, "activity manager class=" + am.getMemoryClass() + " large="
                + am.getLargeMemoryClass() + " max=" + (Runtime.getRuntime().maxMemory() >> 20)
                + " lowRam="
                + am.isLowRamDevice() + " mem=" + (mem.totalMem > 0 && mem.availMem > 0)
                + " processes=" + am.getRunningAppProcesses().size()
                + " monkey=" + ActivityManager.isUserAMonkey()
                + " same=" + (getSystemService(ActivityManager.class) == am));
    }

    /**
     * Every system service by name and by class, from the application context: present, of
     * its class, the same instance both ways, and an unknown name is null; fingerprint is null
     * from targetSdk O on, as on a device without a fingerprint reader.
     */
    private void systemServices() {
        Object[] services = {
            LAYOUT_INFLATER_SERVICE, android.view.LayoutInflater.class,
            WINDOW_SERVICE, android.view.WindowManager.class,
            ACCESSIBILITY_SERVICE, android.view.accessibility.AccessibilityManager.class,
            CLIPBOARD_SERVICE, android.content.ClipboardManager.class,
            JOB_SCHEDULER_SERVICE, JobScheduler.class,
            WIFI_SERVICE, android.net.wifi.WifiManager.class,
            SHORTCUT_SERVICE, android.content.pm.ShortcutManager.class,
            ACTIVITY_SERVICE, ActivityManager.class,
            ALARM_SERVICE, AlarmManager.class,
            CONNECTIVITY_SERVICE, ConnectivityManager.class,
            NOTIFICATION_SERVICE, android.app.NotificationManager.class,
            AUDIO_SERVICE, android.media.AudioManager.class,
            APPWIDGET_SERVICE, android.appwidget.AppWidgetManager.class,
            TELEPHONY_SERVICE, android.telephony.TelephonyManager.class,
            TELEPHONY_SUBSCRIPTION_SERVICE, android.telephony.SubscriptionManager.class,
            TELECOM_SERVICE, android.telecom.TelecomManager.class,
            DEVICE_POLICY_SERVICE, android.app.admin.DevicePolicyManager.class,
            USER_SERVICE, android.os.UserManager.class,
            RESTRICTIONS_SERVICE, android.content.RestrictionsManager.class,
            LAUNCHER_APPS_SERVICE, android.content.pm.LauncherApps.class,
            CROSS_PROFILE_APPS_SERVICE, android.content.pm.CrossProfileApps.class,
            MEDIA_ROUTER_SERVICE, android.media.MediaRouter.class,
            SEARCH_SERVICE, android.app.SearchManager.class,
            MEDIA_SESSION_SERVICE, android.media.session.MediaSessionManager.class,
            MEDIA_PROJECTION_SERVICE, android.media.projection.MediaProjectionManager.class,
            DROPBOX_SERVICE, android.os.DropBoxManager.class,
            TEXT_SERVICES_MANAGER_SERVICE, android.view.textservice.TextServicesManager.class,
            VIRTUAL_DEVICE_SERVICE, android.companion.virtual.VirtualDeviceManager.class,
            GAME_SERVICE, android.app.GameManager.class,
        };
        Context app = getApplicationContext();
        StringBuilder bad = new StringBuilder();
        for (int i = 0; i < services.length; i += 2) {
            String name = (String) services[i];
            Class<?> type = (Class<?>) services[i + 1];
            Object byName = app.getSystemService(name);
            if (!type.isInstance(byName) || app.getSystemService(type) != byName
                    || !name.equals(app.getSystemServiceName(type))) {
                bad.append(' ').append(name);
            }
        }
        Log.d(TAG, "system services n=" + services.length / 2 + " bad=[" + bad + " ] unknown="
                + app.getSystemService("nope") + "/" + app.getSystemServiceName(String.class)
                + " searchable=" + app.getSystemService(android.app.SearchManager.class)
                        .getSearchableInfo(getComponentName())
                // FINGERPRINT_SERVICE, which the build's SDK no longer exposes.
                + " fingerprint=" + app.getSystemService("fingerprint")
                // appCategory sets the category; isGame only the deprecated flag (AOSP), so
                // the game manager sees no game.
                + " category=" + getApplicationInfo().category + " isGame="
                + ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_IS_GAME)
                        != 0)
                + " gameMode=" + app.getSystemService(android.app.GameManager.class)
                        .getGameMode());
    }

    /** The inert launcher service: only this app, one profile, no shortcuts. */
    private void launcherApps() {
        android.content.pm.LauncherApps la = (android.content.pm.LauncherApps)
                getSystemService(LAUNCHER_APPS_SERVICE);
        android.os.UserHandle me = android.os.Process.myUserHandle();
        java.util.List<android.content.pm.LauncherActivityInfo> all = la.getActivityList(null, me);
        android.content.pm.LauncherActivityInfo main = all.get(0);
        la.registerCallback(new android.content.pm.LauncherApps.Callback() {
            @Override
            public void onPackageRemoved(String p, android.os.UserHandle u) {
            }

            @Override
            public void onPackageAdded(String p, android.os.UserHandle u) {
            }

            @Override
            public void onPackageChanged(String p, android.os.UserHandle u) {
            }

            @Override
            public void onPackagesAvailable(String[] p, android.os.UserHandle u, boolean r) {
            }

            @Override
            public void onPackagesUnavailable(String[] p, android.os.UserHandle u, boolean r) {
            }
        });
        Log.d(TAG, "launcher apps=" + all.size() + " main=" + main.getComponentName().getShortClassName()
                + " label=" + main.getLabel() + " user=" + main.getUser().equals(me)
                + " other=" + la.getActivityList("com.example.other", me).size()
                + " profiles=" + la.getProfiles().equals(java.util.Collections.singletonList(me))
                + " enabled=" + la.isPackageEnabled(getPackageName(), me) + "/"
                + la.isPackageEnabled("com.example.other", me)
                + " activity=" + la.isActivityEnabled(getComponentName(), me)
                + " shortcuts=" + la.getShortcuts(new android.content.pm.LauncherApps.ShortcutQuery()
                        .setPackage(getPackageName()), me).size());
    }

    /** No routes but the device's own: MediaRouter2 has none, MediaRouter only the device. */
    private void mediaRouters() {
        android.media.MediaRouter2 r2 = android.media.MediaRouter2.getInstance(this);
        android.media.RouteDiscoveryPreference pref = new android.media.RouteDiscoveryPreference
                .Builder(java.util.Arrays.asList(android.media.MediaRoute2Info.FEATURE_LIVE_AUDIO, ""),
                        true).build();
        android.media.MediaRouter2.RouteCallback cb = new android.media.MediaRouter2.RouteCallback() {
        };
        r2.registerRouteCallback(getMainExecutor(), cb, pref);
        r2.unregisterRouteCallback(cb);
        android.media.MediaRoute2Info route = new android.media.MediaRoute2Info.Builder("id1", "Cast")
                .addFeature(android.media.MediaRoute2Info.FEATURE_REMOTE_PLAYBACK).setVolumeMax(10).build();
        android.media.MediaRouter old = (android.media.MediaRouter) getSystemService(MEDIA_ROUTER_SERVICE);
        android.media.MediaRouter.RouteInfo device = old.getSelectedRoute(
                android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
        old.addCallback(android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO,
                new android.media.MediaRouter.SimpleCallback());
        Log.d(TAG, "media router2 routes=" + r2.getRoutes().size() + " same="
                + (r2 == android.media.MediaRouter2.getInstance(this)) + " features="
                + pref.getPreferredFeatures() + " scan=" + pref.shouldPerformActiveScan()
                + " equal=" + pref.equals(new android.media.RouteDiscoveryPreference.Builder(pref).build())
                + " route=" + new android.media.MediaRoute2Info.Builder(route).build().equals(route)
                + "/" + route.getFeatures() + "/" + route.getVolumeMax()
                + " router routes=" + old.getRouteCount() + " default=" + (device == old.getDefaultRoute())
                + " category=" + device.getCategory().getName() + " user="
                + old.getSelectedRoute(android.media.MediaRouter.ROUTE_TYPE_USER));
        userRoutes(old);
    }

    /** An app's own route (Spotify Connect): added, selected, volume, removed, with callbacks. */
    private void userRoutes(android.media.MediaRouter router) {
        final StringBuilder events = new StringBuilder();
        android.media.MediaRouter.SimpleCallback cb = new android.media.MediaRouter.SimpleCallback() {
            @Override
            public void onRouteAdded(android.media.MediaRouter r, android.media.MediaRouter.RouteInfo i) {
                events.append(" added:").append(i.getName());
            }

            @Override
            public void onRouteSelected(android.media.MediaRouter r, int type,
                    android.media.MediaRouter.RouteInfo i) {
                events.append(" selected:").append(i.getName());
            }

            @Override
            public void onRouteUnselected(android.media.MediaRouter r, int type,
                    android.media.MediaRouter.RouteInfo i) {
                events.append(" unselected:").append(i.getName());
            }

            @Override
            public void onRouteVolumeChanged(android.media.MediaRouter r,
                    android.media.MediaRouter.RouteInfo i) {
                events.append(" volume:").append(i.getVolume());
            }

            @Override
            public void onRouteRemoved(android.media.MediaRouter r, android.media.MediaRouter.RouteInfo i) {
                events.append(" removed:").append(i.getName());
            }
        };
        router.addCallback(android.media.MediaRouter.ROUTE_TYPE_USER, cb);
        android.media.MediaRouter.RouteCategory category = router.createRouteCategory("Connect", false);
        android.media.MediaRouter.UserRouteInfo route = router.createUserRoute(category);
        route.setName("Kitchen");
        route.setVolumeHandling(android.media.MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE);
        route.setVolumeMax(10);
        final int[] asked = {-1};
        route.setVolumeCallback(new android.media.MediaRouter.VolumeCallback() {
            @Override
            public void onVolumeSetRequest(android.media.MediaRouter.RouteInfo i, int volume) {
                asked[0] = volume;
            }

            @Override
            public void onVolumeUpdateRequest(android.media.MediaRouter.RouteInfo i, int direction) {
            }
        });
        router.addUserRoute(route);
        int routes = router.getRouteCount();
        int categories = router.getCategoryCount();
        router.selectRoute(android.media.MediaRouter.ROUTE_TYPE_USER, route);
        boolean selected = router.getSelectedRoute(android.media.MediaRouter.ROUTE_TYPE_USER) == route;
        route.requestSetVolume(7);
        route.setVolume(asked[0]);
        router.removeUserRoute(route);
        router.removeCallback(cb);
        Log.d(TAG, "media user routes=" + routes + " categories=" + categories + " type="
                + route.getPlaybackType() + " selected=" + selected + " asked=" + asked[0]
                + " after=" + router.getRouteCount() + "/"
                + router.getSelectedRoute(android.media.MediaRouter.ROUTE_TYPE_USER) + " events" + events);
    }

    /**
     * Sticky and runtime-only broadcasts: the battery's sticky intent, an app sticky (sent
     * twice, replaced, then removed), the connectivity service's sticky state reaching a new
     * receiver as initial sticky broadcasts, and CONNECTIVITY_ACTION and a
     * FLAG_RECEIVER_REGISTERED_ONLY broadcast skipping the manifest receiver Ping.
     */
    @SuppressWarnings("deprecation")
    private void stickies() {
        final String action = "com.example.components.STICKY";
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
        Intent none = registerReceiver(null, new IntentFilter(action));
        sendStickyBroadcast(new Intent(action).putExtra("n", 1));
        sendStickyBroadcast(new Intent(action).putExtra("n", 2));
        Log.d(TAG, "sticky battery level=" + (level >= 0 && level <= scale) + " scale=" + scale
                + " none=" + none + " app n=" + registerReceiver(null, new IntentFilter(action))
                        .getIntExtra("n", -1));
        getSystemService(android.net.ConnectivityManager.class);
        IntentFilter filter = new IntentFilter(android.net.ConnectivityManager.CONNECTIVITY_ACTION);
        filter.addAction(action);
        final int[] count = {0};
        Intent first = registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                Log.d(TAG, "sticky receiver " + intent.getAction() + " initial="
                        + isInitialStickyBroadcast());
                if (++count[0] == 2) {
                    removeStickyBroadcast(new Intent(action));
                    Log.d(TAG, "sticky removed=" + (registerReceiver(null,
                            new IntentFilter(action)) == null));
                    // Not to the manifest receiver Ping: the targetSdk rule, and the flag.
                    sendBroadcast(new Intent(Intent.ACTION_BATTERY_CHANGED)
                            .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY));
                    sendBroadcast(new Intent(android.net.ConnectivityManager.CONNECTIVITY_ACTION));
                } else if (count[0] == 3) {
                    final BroadcastReceiver self = this;
                    // After any (wrong) delivery to Ping that the sends above posted.
                    new android.os.Handler(Looper.getMainLooper()).post(() -> {
                        unregisterReceiver(self);
                        next();
                    });
                }
            }
        }, filter);
        Log.d(TAG, "sticky first=" + first.getAction());
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Log.d(TAG, "screen capture consent request=" + request + " result=" + result
                + " projection=" + ((android.media.projection.MediaProjectionManager)
                        getSystemService(MEDIA_PROJECTION_SERVICE)).getMediaProjection(result, data));
        next();
    }

    private void step(int step) {
        switch (step) {
            case 0:
                ActivityManager.RunningAppProcessInfo me =
                        new ActivityManager.RunningAppProcessInfo();
                ActivityManager.getMyMemoryState(me);
                Log.d(TAG, "importance resumed=" + me.importance);
                startService(new Intent(this, Services.Started.class).putExtra("n", 1));
                ComponentName started = startService(
                        new Intent(this, Services.Started.class).putExtra("n", 2));
                Log.d(TAG, "startService returned " + started.getShortClassName()
                        + " missing=" + startService(new Intent("com.example.NONE")
                                .setPackage(getPackageName())));
                break;
            case 1:
                Intent bind = new Intent("com.example.components.BIND").setPackage(
                        getPackageName());
                boolean ok = bindService(bind, new ServiceConnection() {
                    @Override
                    public void onServiceConnected(ComponentName name, IBinder binder) {
                        Services.Bound.Local local = (Services.Bound.Local) binder;
                        // A bound connection's group is taken; an unbound one's is refused.
                        updateServiceGroup(this, 1, 0);
                        unbindService(this);
                        String regroup;
                        try {
                            updateServiceGroup(this, 1, 0);
                            regroup = "taken";
                        } catch (IllegalArgumentException e) {
                            regroup = "refused";
                        }
                        Log.d(TAG, "bound connected " + name.getShortClassName() + " answer="
                                + local.service().answer() + " main="
                                + (Looper.myLooper() == Looper.getMainLooper())
                                + " regroupUnbound=" + regroup);
                    }

                    @Override
                    public void onServiceDisconnected(ComponentName name) {
                        Log.d(TAG, "bound disconnected");
                    }
                }, Context.BIND_AUTO_CREATE);
                // AOSP keeps a failed bind's connection: one unbind of it is quiet, a second
                // one throws (Chrome unbinds after a failed bind).
                ServiceConnection missing = new ServiceConnection() {
                    @Override
                    public void onServiceConnected(ComponentName name, IBinder binder) {
                    }

                    @Override
                    public void onServiceDisconnected(ComponentName name) {
                    }
                };
                boolean missingBound = bindService(new Intent("com.example.NONE")
                        .setPackage(getPackageName()), missing, Context.BIND_AUTO_CREATE);
                StringBuilder unbinds = new StringBuilder();
                for (int i = 0; i < 2; i++) {
                    try {
                        unbindService(missing);
                        unbinds.append(i == 0 ? "quiet" : ",quiet");
                    } catch (IllegalArgumentException e) {
                        unbinds.append(i == 0 ? "threw" : ",threw");
                    }
                }
                Log.d(TAG, "bindService returned " + ok + " missing=" + missingBound
                        + " unbind=" + unbinds);
                break;
            case 2:
                startService(new Intent(this, Services.Work.class).putExtra("item", "w1"));
                break;
            case 3:
                sendBroadcast(new Intent("com.example.components.PING").putExtra("n", 3));
                break;
            case 4:
                AlarmManager alarms = (AlarmManager) getSystemService(ALARM_SERVICE);
                PendingIntent pi = PendingIntent.getBroadcast(this, 0,
                        new Intent(this, Ping.class).setAction("com.example.components.ALARM")
                                .putExtra("n", 4),
                        PendingIntent.FLAG_IMMUTABLE);
                Log.d(TAG, "alarm same=" + (pi == PendingIntent.getBroadcast(this, 0,
                        new Intent(this, Ping.class).setAction("com.example.components.ALARM"),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE)));
                alarms.setExact(AlarmManager.ELAPSED_REALTIME,
                        SystemClock.elapsedRealtime() + 50, pi);
                break;
            case 5:
                JobScheduler js = (JobScheduler) getSystemService(JOB_SCHEDULER_SERVICE);
                js.schedule(new JobInfo.Builder(9,
                        new ComponentName(this, Services.Job.class)).build());
                break;
            case 6:
                // Network state depends on the host: tests/framework/system.sh covers it in
                // a network namespace of its own. Here only what doesn't depend on it.
                stickies();
                break;
            case 7: {
                final android.os.CountDownTimer cancelled = new android.os.CountDownTimer(60, 10) {
                    @Override
                    public void onTick(long left) {
                    }

                    @Override
                    public void onFinish() {
                        Log.d(TAG, "timer cancelled one finished");
                    }
                };
                new android.os.CountDownTimer(120, 50) {
                    private int mTicks;

                    @Override
                    public void onTick(long left) {
                        if (mTicks++ == 0) {
                            cancelled.start();
                            cancelled.cancel();
                        }
                    }

                    @Override
                    public void onFinish() {
                        Log.d(TAG, "timer onFinish ticks>0=" + (mTicks > 0) + " main="
                                + (Looper.myLooper() == Looper.getMainLooper()));
                        next();
                    }
                }.start();
                break;
            }
            case 8: {
                Intent w = new Intent(this, Widget.class);
                sendBroadcast(new Intent(w).setAction("android.appwidget.action.APPWIDGET_ENABLE_AND_UPDATE")
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS, new int[] {3, 4}));
                sendBroadcast(new Intent(w).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE));
                Bundle options = new Bundle();
                options.putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 40);
                sendBroadcast(new Intent(w).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 3)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options));
                sendBroadcast(new Intent(w).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_RESTORED)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_OLD_IDS, new int[] {1})
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS, new int[] {5}));
                sendBroadcast(new Intent(w).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_DELETED)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 4));
                sendBroadcast(new Intent(w).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_DISABLED));
                android.appwidget.AppWidgetProviderInfo info = new android.appwidget.AppWidgetProviderInfo();
                info.provider = w.getComponent();
                info.minWidth = 40;
                android.appwidget.AppWidgetProviderInfo copy = info.clone();
                Log.d(TAG, "widget info clone=" + copy.provider.getShortClassName() + " minWidth="
                        + copy.minWidth + " user=" + copy.getProfile().equals(android.os.Process.myUserHandle()));
                break;
            }
            case 9: {
                android.os.Bundle hints = new android.os.Bundle();
                hints.putBoolean(android.service.media.MediaBrowserService.BrowserRoot.EXTRA_RECENT,
                        true);
                final android.media.browse.MediaBrowser[] b = new android.media.browse.MediaBrowser[1];
                b[0] = new android.media.browse.MediaBrowser(this,
                        new android.content.ComponentName(this, Services.Browser.class),
                        new android.media.browse.MediaBrowser.ConnectionCallback() {
                            @Override
                            public void onConnected() {
                                browse(b[0]);
                            }

                            @Override
                            public void onConnectionFailed() {
                                Log.d(TAG, "browser connection failed");
                                next();
                            }
                        }, hints);
                b[0].connect();
                break;
            }
            case 10:
                // Screen capture is unsupported: its consent answers as declined.
                startActivityForResult(
                        ((android.media.projection.MediaProjectionManager) getSystemService(
                                MEDIA_PROJECTION_SERVICE)).createScreenCaptureIntent(), 10);
                break;
            default:
                Log.d(TAG, "done");
                finish();
        }
    }

    /** A connected browser: root, a paged subscription, then an item the service lacks. */
    private void browse(android.media.browse.MediaBrowser mb) {
        Log.d(TAG, "browser connected root=" + mb.getRoot() + " recent=" + mb.getExtras()
                .getBoolean(android.service.media.MediaBrowserService.BrowserRoot.EXTRA_RECENT)
                + " token=" + mb.getSessionToken());
        Bundle page = new Bundle();
        page.putInt(android.media.browse.MediaBrowser.EXTRA_PAGE, 1);
        page.putInt(android.media.browse.MediaBrowser.EXTRA_PAGE_SIZE, 2);
        mb.subscribe("root", page, new android.media.browse.MediaBrowser.SubscriptionCallback() {
            @Override
            public void onChildrenLoaded(String parentId,
                    java.util.List<android.media.browse.MediaBrowser.MediaItem> items,
                    Bundle options) {
                StringBuilder ids = new StringBuilder();
                for (android.media.browse.MediaBrowser.MediaItem item : items) {
                    ids.append(item.getMediaId()).append(item.isPlayable() ? "+" : "-");
                }
                Log.d(TAG, "browser children " + parentId + " page=" + ids + " main="
                        + (Looper.myLooper() == Looper.getMainLooper()));
                mb.getItem("a", new android.media.browse.MediaBrowser.ItemCallback() {
                    @Override
                    public void onError(String mediaId) {
                        mb.disconnect();
                        Log.d(TAG, "browser item " + mediaId + " error connected="
                                + mb.isConnected());
                        next();
                    }
                });
            }
        });
    }
}
