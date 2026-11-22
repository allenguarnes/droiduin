package com.example.plumbing;

import android.app.Activity;
import android.app.Application;
import android.app.LoaderManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.AsyncTaskLoader;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.Loader;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Region;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.preference.PreferenceManager;
import android.transition.AutoTransition;
import android.transition.Fade;
import android.transition.Slide;
import android.transition.TransitionSet;
import android.util.Log;
import android.util.Xml;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

import org.xmlpull.v1.XmlPullParser;

/**
 * Exercises startup plumbing, one log line per area, then framework loaders (load, restart,
 * destroy), then broadcasts, then finishes.
 */
public class MainActivity extends Activity {
    static final String TAG = "Plumbing";

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    /** Logs each broadcast it receives; optionally appends to the result or aborts. */
    private static final class Receiver extends BroadcastReceiver {
        private final String mName;
        private final boolean mAbort;

        Receiver(String name, boolean abort) {
            mName = name;
            mAbort = abort;
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            String line = "recv " + mName + " " + intent.getAction()
                    + " ordered=" + isOrderedBroadcast();
            if (isOrderedBroadcast() || mName.startsWith("result")) {
                line += " code=" + getResultCode() + " data=" + getResultData();
            }
            if (isOrderedBroadcast()) {
                if (mAbort) {
                    abortBroadcast();
                    line += " abort";
                } else {
                    setResultData(getResultData() + mName.charAt(mName.length() - 1));
                }
            }
            Log.d(TAG, line);
        }
    }

    private final Receiver mR1 = new Receiver("r1", false);
    private final Receiver mR2 = new Receiver("r2", false);

    /** A HandlerThread runs posted work on its own looper and ends on quitSafely(). */
    private void handlerThread() {
        final boolean[] prepared = new boolean[1];
        final String[] ran = new String[1];
        HandlerThread thread = new HandlerThread("Worker") {
            @Override
            protected void onLooperPrepared() {
                prepared[0] = true;
            }
        };
        boolean before = thread.getLooper() == null;
        thread.start();
        Looper looper = thread.getLooper();
        new Handler(looper).post(() -> ran[0] = Thread.currentThread().getName()
                + " tid=" + (Process.myTid() == thread.getThreadId()));
        boolean quit = thread.quitSafely();
        try {
            thread.join(5000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "handlerThread before=" + before + " prepared=" + prepared[0]
                + " own=" + (looper != Looper.getMainLooper()) + " ran=" + ran[0]
                + " quit=" + quit + " alive=" + thread.isAlive()
                + " after=" + (thread.getLooper() == null));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        getWindow().requestFeature(Window.FEATURE_ACTIVITY_TRANSITIONS);
        super.onCreate(savedInstanceState);
        preferences();
        arrays();
        storage();
        Log.d(TAG, "process " + Application.getProcessName() + " "
                + Process.myProcessName() + " pid=" + (Process.myPid() > 0)
                + " tid=" + (Process.myTid() > 0));
        handlerThread();
        overrideConfiguration();
        transitions();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        Log.d(TAG, "display modes=" + wm.getDefaultDisplay().getSupportedModes().length
                + " system=" + Resources.getSystem().getString(android.R.string.ok)
                + " systemHasApp="
                + (Resources.getSystem().getIdentifier("words", "array", getPackageName()) != 0));
        Region region = new Region(0, 0, 10, 10);
        region.op(new Rect(5, 5, 20, 20), Region.Op.INTERSECT);
        Paint paint = new Paint();
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        Log.d(TAG, "graphics region=" + region.getBounds().toShortString()
                + " xfermode=" + (paint.getXfermode() != null));
        jobs();
        services();
        shortcuts();
        getLoaderManager().initLoader(1, null, mLoaderCallbacks);
    }

    // ---- framework loaders ----

    /** Loads "<args>@<thread>" off the main thread. */
    static final class TextLoader extends AsyncTaskLoader<String> {
        private final String mText;
        private String mResult;

        TextLoader(Context context, String text) {
            super(context);
            mText = text;
        }

        @Override
        protected void onStartLoading() {
            if (mResult != null) {
                deliverResult(mResult);
            } else {
                forceLoad();
            }
        }

        @Override
        public String loadInBackground() {
            boolean main = Looper.myLooper() == Looper.getMainLooper();
            return mText + (main ? "@main" : "@background");
        }

        @Override
        public void deliverResult(String data) {
            mResult = data;
            super.deliverResult(data);
        }
    }

    private final LoaderManager.LoaderCallbacks<String> mLoaderCallbacks =
            new LoaderManager.LoaderCallbacks<String>() {
                private int mFinished;

                @Override
                public Loader<String> onCreateLoader(int id, Bundle args) {
                    return new TextLoader(MainActivity.this,
                            args == null ? "first" : args.getString("text"));
                }

                @Override
                public void onLoadFinished(final Loader<String> loader, String data) {
                    boolean main = Looper.myLooper() == Looper.getMainLooper();
                    Log.d(TAG, "loader " + loader.getId() + " finished " + data + " onMain=" + main
                            + " started=" + loader.isStarted());
                    if (++mFinished == 1) {
                        Bundle args = new Bundle();
                        args.putString("text", "second");
                        // Not from inside onLoadFinished (AOSP warns about that).
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                getLoaderManager().restartLoader(1, args, mLoaderCallbacks);
                            }
                        });
                    } else {
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                getLoaderManager().destroyLoader(1);
                                Log.d(TAG, "loader destroyed get=" + getLoaderManager()
                                        .getLoader(1) + " reset=" + loader.isReset());
                                broadcasts();
                            }
                        });
                    }
                }

                @Override
                public void onLoaderReset(Loader<String> loader) {
                    Log.d(TAG, "loader " + loader.getId() + " reset");
                }
            };

    // ---- shortcuts ----

    private ShortcutInfo shortcut(String id, int rank) {
        return new ShortcutInfo.Builder(this, id).setShortLabel("Label " + id)
                .setIntent(new Intent(Intent.ACTION_VIEW).setClass(this, MainActivity.class))
                .setRank(rank).build();
    }

    private void shortcuts() {
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        sm.setDynamicShortcuts(Arrays.asList(shortcut("a", 0), shortcut("b", 1)));
        sm.addDynamicShortcuts(Collections.singletonList(shortcut("c", 2)));
        sm.addDynamicShortcuts(Collections.singletonList(shortcut("a", 3)));
        sm.reportShortcutUsed("a");
        List<String> ids = new ArrayList<>();
        for (ShortcutInfo s : sm.getDynamicShortcuts()) {
            ids.add(s.getId() + ":" + s.getRank() + (s.isDynamic() ? "d" : ""));
        }
        String noAction;
        try {
            sm.addDynamicShortcuts(Collections.singletonList(new ShortcutInfo.Builder(this, "x")
                    .setShortLabel("X").setIntent(new Intent()).build()));
            noAction = "accepted";
        } catch (IllegalArgumentException e) {
            noAction = "IllegalArgument";
        }
        ShortcutInfo first = sm.getDynamicShortcuts().get(0);
        sm.removeDynamicShortcuts(Collections.singletonList("b"));
        int afterRemove = sm.getDynamicShortcuts().size();
        sm.removeAllDynamicShortcuts();
        Log.d(TAG, "shortcuts " + ids + " pkg=" + first.getPackage().equals(getPackageName())
                + " label=" + first.getShortLabel() + " action=" + first.getIntent().getAction()
                + " noAction=" + noAction + " afterRemove=" + afterRemove + " cleared="
                + sm.getDynamicShortcuts().size() + " max=" + sm.getMaxShortcutCountPerActivity()
                + " pin=" + sm.isRequestPinShortcutSupported() + " same="
                + (sm == getApplicationContext().getSystemService(Context.SHORTCUT_SERVICE)));
    }

    /** JobScheduler bookkeeping (a job far in the future, so it never runs here). */
    private void jobs() {
        JobScheduler js = (JobScheduler) getSystemService(JOB_SCHEDULER_SERVICE);
        JobInfo job = new JobInfo.Builder(7, new ComponentName(this, "com.example.plumbing.Jobs"))
                .setMinimumLatency(3_600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        int result = js.schedule(job);
        JobScheduler sync = js.forNamespace("sync");
        sync.schedule(new JobInfo.Builder(7, job.getService()).setPeriodic(1).build());
        String line = "jobs schedule=" + (result == JobScheduler.RESULT_SUCCESS)
                + " pending=" + js.getPendingJob(7) + " all=" + js.getAllPendingJobs().size()
                + " reason=" + js.getPendingJobReason(7)
                + " period=" + sync.getPendingJob(7).getIntervalMillis()
                + " same=" + (getSystemService(JobScheduler.class) == js);
        js.cancel(7);
        line += " cancelled=" + js.getPendingJob(7) + " sync=" + sync.getAllPendingJobs().size();
        js.cancelInAllNamespaces();
        Log.d(TAG, line + " all=" + sync.getAllPendingJobs().size());
    }

    /** Inert Wi-Fi, device-protected storage, PackageManager flags, Intent.parseIntent. */
    private void services() {
        WifiManager wifi = (WifiManager) getSystemService(WIFI_SERVICE);
        Log.d(TAG, "wifi enabled=" + wifi.isWifiEnabled() + " state=" + wifi.getWifiState()
                + " scans=" + wifi.getScanResults().size() + " scan=" + wifi.startScan()
                + " ssid=" + wifi.getConnectionInfo().getSSID()
                + " 5ghz=" + wifi.is5GHzBandSupported());
        Context device = createDeviceProtectedStorageContext();
        Log.d(TAG, "protected " + device.isDeviceProtectedStorage() + " base="
                + isDeviceProtectedStorage() + " sameDir=" + device.getFilesDir().equals(getFilesDir())
                + " flags=" + PackageManager.PackageInfoFlags.of(5).getValue()
                + "," + PackageManager.ApplicationInfoFlags.of(3).getValue());
        String intent;
        try (XmlResourceParser p = getResources().getXml(R.xml.intent)) {
            while (p.next() != XmlPullParser.START_TAG) {
            }
            Intent i = Intent.parseIntent(getResources(), p, Xml.asAttributeSet(p));
            Bundle e = i.getExtras();
            intent = i.getAction() + " " + i.getData() + " " + i.getCategories() + " "
                    + i.getComponent().getShortClassName() + " s=" + e.getCharSequence("s")
                    + " n=" + e.getInt("n") + " b=" + e.getBoolean("b");
        } catch (Exception e) {
            intent = e.toString();
        }
        Log.d(TAG, "intent " + intent);
    }

    private void preferences() {
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(this);
        p.edit().putBoolean("kept", false).commit();
        PreferenceManager.setDefaultValues(this, R.xml.prefs, false);
        String line = "prefs " + PreferenceManager.getDefaultSharedPreferencesName(this)
                + " flag=" + p.getBoolean("flag", false) + " name=" + p.getString("name", null)
                + " choice=" + p.getString("choice", null)
                + " many=" + new TreeSet<>(p.getStringSet("many", null))
                + " kept=" + p.getBoolean("kept", true);
        p.edit().remove("flag").commit();
        PreferenceManager.setDefaultValues(this, R.xml.prefs, false);
        line += " again=" + p.contains("flag");
        PreferenceManager.setDefaultValues(this, R.xml.prefs, true);
        Log.d(TAG, line + " readAgain=" + p.contains("flag"));
    }

    private void arrays() {
        Resources res = getResources();
        TypedArray mixed = res.obtainTypedArray(R.array.mixed);
        String typed = mixed.length() + " " + Integer.toHexString(mixed.getColor(0, 0)) + " "
                + mixed.getDimensionPixelSize(1, 0) + " " + mixed.getString(2);
        mixed.recycle();
        String missing;
        try {
            res.getStringArray(R.string.two);
            missing = "found";
        } catch (Resources.NotFoundException e) {
            missing = "NotFound";
        }
        Log.d(TAG, "arrays " + Arrays.toString(res.getStringArray(R.array.words)) + " "
                + Arrays.toString(res.getIntArray(R.array.numbers)) + " "
                + res.getTextArray(R.array.words)[1] + " typed=" + typed + " string=" + missing);
    }

    private void storage() {
        String root = Environment.getDataDirectory().getParent() + "/";
        File ext = Environment.getExternalStorageDirectory();
        File pictures = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        Log.d(TAG, "storage ext=" + ext.getPath().replace(root, "")
                + " " + Environment.getExternalStorageState()
                + " download=" + Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS).getPath().replace(root, "")
                + " files=" + pictures.getPath().replace(root, "") + " " + pictures.isDirectory()
                + " cache=" + getExternalCacheDir().getPath().replace(root, "")
                + " obb=" + getObbDir().getPath().replace(root, "")
                + " data=" + getDataDir().getPath().replace(root, "")
                + " system=" + Environment.getRootDirectory().getPath().replace(root, ""));
    }

    private void overrideConfiguration() {
        Configuration night = new Configuration();
        night.uiMode = Configuration.UI_MODE_NIGHT_YES | Configuration.UI_MODE_TYPE_NORMAL;
        ContextThemeWrapper wrapper = new ContextThemeWrapper(this, 0);
        wrapper.applyOverrideConfiguration(night);
        String again;
        try {
            wrapper.applyOverrideConfiguration(night);
            again = "accepted";
        } catch (IllegalStateException e) {
            again = "IllegalState";
        }
        Log.d(TAG, "override wrapper=" + isNight(wrapper) + " base=" + isNight(this)
                + " created=" + isNight(createConfigurationContext(night)) + " again=" + again);
    }

    private static boolean isNight(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private void transitions() {
        Window w = getWindow();
        w.setEnterTransition(new Fade());
        w.setExitTransition(new Slide(Gravity.START));
        AutoTransition auto = new AutoTransition();
        w.setSharedElementEnterTransition(auto);
        Log.d(TAG, "transitions feature=" + w.hasFeature(Window.FEATURE_ACTIVITY_TRANSITIONS)
                + " return=" + w.getReturnTransition().getClass().getSimpleName()
                + " reenter=" + w.getReenterTransition().getClass().getSimpleName()
                + " auto=" + auto.getTransitionCount()
                + (auto.getOrdering() == TransitionSet.ORDERING_SEQUENTIAL ? " sequential" : ""));
    }

    private void broadcasts() {
        IntentFilter typed = new IntentFilter("T");
        try {
            typed.addDataType("text/*");
        } catch (IntentFilter.MalformedMimeTypeException e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "filter text=" + (typed.match("T", "text/plain", null, null, null, TAG) >= 0)
                + " image=" + typed.match("T", "image/png", null, null, null, TAG)
                + " action=" + typed.match("U", "text/plain", null, null, null, TAG));

        IntentFilter low = new IntentFilter("A");
        IntentFilter high = new IntentFilter("A");
        high.setPriority(10);
        registerReceiver(mR1, low);
        registerReceiver(mR2, high);
        IntentFilter b = new IntentFilter("B");
        b.setPriority(5);
        registerReceiver(new Receiver("bHigh", true), b);
        registerReceiver(new Receiver("bLow", false), new IntentFilter("B"));

        sendBroadcast(new Intent("A"));
        sendOrderedBroadcast(new Intent("A"), null, new Receiver("resultA", false), null, 5,
                "0", null);
        sendOrderedBroadcast(new Intent("B"), null, new Receiver("resultB", false), null, 7,
                "x", null);
        Log.d(TAG, "sent");
        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                unregisterReceiver(mR1);
                String twice;
                try {
                    unregisterReceiver(mR1);
                    twice = "accepted";
                } catch (IllegalArgumentException e) {
                    twice = "IllegalArgument";
                }
                Log.d(TAG, "unregistered r1, again=" + twice);
                sendBroadcast(new Intent("A"));
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                    }
                }, 50);
            }
        }, 50);
    }
}
