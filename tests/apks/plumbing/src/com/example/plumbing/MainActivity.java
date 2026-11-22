package com.example.plumbing;

import android.app.Activity;
import android.app.Application;
import android.app.LoaderManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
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
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.AsyncTask;
import android.os.Binder;
import android.os.Bundle;
import android.os.Parcel;
import android.os.UserHandle;
import android.os.UserManager;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.StrictMode;
import android.preference.PreferenceManager;
import android.transition.AutoTransition;
import android.transition.Fade;
import android.transition.Slide;
import android.text.format.Formatter;
import android.transition.TransitionSet;
import android.util.Log;
import android.util.LruCache;
import android.util.Xml;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toolbar;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.concurrent.CountDownLatch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONStringer;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;
import org.xmlpull.v1.XmlSerializer;
import org.xmlpull.v1.sax2.Driver;

/**
 * Exercises startup plumbing, one log line per area, then framework loaders (load, restart,
 * destroy), then AsyncTasks, then broadcasts, then finishes.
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
        if (System.getProperty("plumbing.crash") != null) {
            crash();
            return;
        }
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
        matrix();
        jobs();
        services();
        shortcuts();
        assets();
        permissions();
        users();
        fillIn();
        sax();
        json();
        xml();
        formatter();
        audio();
        canvas();
        compat();
        canvasBatch();
        longColors();
        telephony();
        files();
        services2();
        dateFormat();
        getLoaderManager().initLoader(1, null, mLoaderCallbacks);
    }

    // ---- permissions ----

    /** Install-time grants: what the manifest requests is granted, anything else denied. */
    private void permissions() {
        PackageManager pm = getPackageManager();
        String enforce;
        try {
            enforceCallingOrSelfPermission("android.permission.RECORD_AUDIO", "mic");
            enforce = "passed";
        } catch (SecurityException e) {
            enforce = e.getMessage();
        }
        String info = "";
        try {
            info = pm.getPermissionInfo("android.permission.CAMERA", 0).packageName;
            pm.getPermissionInfo("com.other.PERMISSION", 0);
        } catch (PackageManager.NameNotFoundException e) {
            info += ",NameNotFound";
        }
        Log.d(TAG, "permissions camera=" + checkSelfPermission("android.permission.CAMERA")
                + " contacts=" + checkSelfPermission("android.permission.READ_CONTACTS")
                + " audio=" + checkSelfPermission("android.permission.RECORD_AUDIO")
                + " pm=" + pm.checkPermission("android.permission.CAMERA", getPackageName())
                + "," + pm.checkPermission("android.permission.CAMERA", "com.other")
                + " calling=" + checkCallingPermission("android.permission.CAMERA")
                + " callingOrSelf=" + checkCallingOrSelfPermission("android.permission.CAMERA")
                + " rationale=" + shouldShowRequestPermissionRationale("android.permission.CAMERA")
                + " info=" + info + " enforce=" + enforce);
        requestPermissions(new String[] {"android.permission.CAMERA",
                "android.permission.RECORD_AUDIO"}, 42);
        Log.d(TAG, "permissions requested");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        boolean main = Looper.myLooper() == Looper.getMainLooper();
        Log.d(TAG, "permissions result " + requestCode + " " + Arrays.toString(permissions)
                + " " + Arrays.toString(grantResults) + " onMain=" + main);
    }

    // ---- matrix ----

    private static String values(Matrix m) {
        float[] v = new float[9];
        m.getValues(v);
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < 9; i++) {
            float r = Math.round(v[i] * 1000) / 1000f;
            b.append(i == 0 ? "" : ",").append(r == 0 ? "0" : Float.toString(r).replace(".0", ""));
        }
        return b.append("]").toString();
    }

    /** SkMatrix results: rect-to-rect fits, poly-to-poly, inverse, mapped rects and vectors. */
    private void matrix() {
        RectF src = new RectF(0, 0, 100, 50);
        RectF dst = new RectF(0, 0, 200, 200);
        Matrix m = new Matrix();
        StringBuilder line = new StringBuilder("matrix");
        for (Matrix.ScaleToFit stf : Matrix.ScaleToFit.values()) {
            m.setRectToRect(src, dst, stf);
            line.append(' ').append(stf).append('=').append(values(m));
        }
        boolean empty = m.setRectToRect(new RectF(), dst, Matrix.ScaleToFit.FILL);
        line.append(" empty=").append(empty).append(m.isIdentity());
        m.setPolyToPoly(new float[] {0, 0, 1, 0}, 0, new float[] {0, 0, 0, 2}, 0, 2);
        line.append(" poly2=").append(values(m));
        m.setPolyToPoly(new float[] {0, 0, 1, 0, 0, 1}, 0, new float[] {1, 1, 3, 1, 2, 4}, 0, 3);
        line.append(" poly3=").append(values(m));
        float[] quad = {0, 0, 10, 0, 8, 10, 2, 10};
        boolean ok4 = m.setPolyToPoly(new float[] {0, 0, 10, 0, 10, 10, 0, 10}, 0, quad, 0, 4);
        float[] pts = {0, 0, 10, 0, 10, 10, 0, 10};
        m.mapPoints(pts);
        boolean hit = true;
        for (int i = 0; i < 8; i++) {
            hit &= Math.abs(pts[i] - quad[i]) < 1e-3f;
        }
        line.append(" poly4=").append(ok4).append(hit).append(m.isAffine())
                .append(" poly5=");
        try {
            m.setPolyToPoly(new float[10], 0, new float[10], 0, 5);
            line.append("accepted");
        } catch (IllegalArgumentException e) {
            line.append("IllegalArgument");
        }
        Matrix a = new Matrix();
        a.setScale(2, 4);
        a.postTranslate(10, 20);
        Matrix inv = new Matrix();
        line.append(" inv=").append(a.invert(inv)).append(values(inv));
        a.setRotate(90);
        RectF r = new RectF(0, 0, 10, 20);
        line.append(" mapRect=").append(a.mapRect(r)).append(r.toShortString());
        a.setSkew(1, 0);
        r.set(0, 0, 10, 10);
        line.append(" skew=").append(a.mapRect(r)).append(r.toShortString());
        a.setSinCos(1, 0, 5, 5);
        line.append(" sincos=").append(values(a));
        float[] vec = {1, 0};
        a.setTranslate(5, 5);
        a.mapVectors(vec);
        Matrix z = new Matrix();
        z.setValues(new float[] {-0f, 0, 0, 0, 1, 0, 0, 0, 1});
        Matrix zero = new Matrix();
        zero.setScale(0, 1);
        line.append(" vec=").append(vec[0]).append(',').append(vec[1])
                .append(" eq=").append(z.equals(zero)).append(z.hashCode() == zero.hashCode())
                .append(" stays=").append(zero.rectStaysRect());
        Log.d(TAG, line.toString());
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
                                asyncTasks();
                            }
                        });
                    }
                }

                @Override
                public void onLoaderReset(Loader<String> loader) {
                    Log.d(TAG, "loader " + loader.getId() + " reset");
                }
            };

    // ---- assets, raw resources, fonts ----

    private static String text(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4];
            for (int n; (n = in.read(buf)) > 0;) {
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8").trim();
        } finally {
            in.close();
        }
    }

    private static int width(TextView tv) {
        tv.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        return tv.getMeasuredWidth();
    }

    private void assets() {
        try {
            final AssetManager am = getAssets();
            List<String> root = new ArrayList<>(Arrays.asList(am.list("")));
            int system = Resources.getSystem().getAssets().list("").length;
            root.removeAll(Arrays.asList(Resources.getSystem().getAssets().list("")));
            Log.d(TAG, "assets same=" + (am == getResources().getAssets()) + " root=" + root
                    + " system=" + (system > 0) + " dir=" + Arrays.toString(am.list("dir/"))
                    + " nested=" + Arrays.toString(am.list("dir/nested"))
                    + " missing=" + am.list("missing").length);

            InputStream in = am.open("greeting.txt");
            int avail = in.available();
            in.mark(0);
            long skipped = in.skip(6);
            String rest = text(in);
            final String[] background = new String[1];
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        background[0] = text(am.open("dir/nested/deep.txt"));
                    } catch (IOException e) {
                        background[0] = e.toString();
                    }
                }
            });
            t.start();
            t.join();
            in = am.open("greeting.txt", AssetManager.ACCESS_BUFFER);
            in.mark(0);
            in.read();
            in.reset();
            String missing;
            try {
                am.open("missing.txt");
                missing = "opened";
            } catch (FileNotFoundException e) {
                missing = "FileNotFound";
            }
            Log.d(TAG, "assets open=" + text(in) + " avail=" + avail + " skip=" + skipped
                    + " rest=" + rest + " thread=" + background[0] + " missing=" + missing);

            AssetFileDescriptor fd = am.openFd("stored.bin");
            String fdLine = "assets fd len=" + fd.getLength() + " offset=" + (fd.getStartOffset() > 0)
                    + " text=" + text(fd.createInputStream());
            try {
                am.openFd("packed.txt");
                fdLine += " compressed=opened";
            } catch (FileNotFoundException e) {
                fdLine += " compressed=" + e.getMessage();
            }
            Log.d(TAG, fdLine);

            Uri byName = Uri.parse("android.resource://" + getPackageName() + "/raw/raw_note");
            Uri byId = Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.raw_note);
            Log.d(TAG, "raw " + text(getResources().openRawResource(R.raw.raw_note))
                    + " name=" + text(getContentResolver().openInputStream(byName))
                    + " id=" + text(getContentResolver().openInputStream(byId)));

            Typeface mono = Typeface.createFromAsset(am, "fonts/mono.ttf");
            TextView tv = new TextView(this);
            tv.setText("iiiiiiii");
            int roboto = width(tv);
            tv.setTypeface(mono);
            int monoWidth = width(tv);
            Typeface bold = Typeface.create(mono, Typeface.BOLD);
            String notFound;
            try {
                Typeface.createFromAsset(am, "fonts/missing.ttf");
                notFound = "created";
            } catch (RuntimeException e) {
                notFound = e.getMessage();
            }
            Font font = new Font.Builder(am, "fonts/mono.ttf").build();
            Log.d(TAG, "fonts wider=" + (monoWidth > roboto) + " cached="
                    + (mono == Typeface.createFromAsset(am, "fonts/mono.ttf"))
                    + " family=" + mono.getSystemFontFamilyName() + " weight=" + mono.getWeight()
                    + " bold=" + bold.isBold() + "," + (bold != mono)
                    + " builder=" + new Typeface.Builder(am, "fonts/mono.ttf").setWeight(700)
                            .build().getWeight()
                    + " font=" + font.getStyle().getWeight() + " missing=" + notFound);
        } catch (IOException | InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    // ---- AsyncTask ----

    private static boolean onMain() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    /**
     * A serial task: pre-execute, two progress updates and the result arrive on the main thread
     * in order. Then a parallel task cancelled while it runs gets onCancelled, not the result.
     * Then broadcasts.
     */
    private void asyncTasks() {
        final AsyncTask<String, Integer, String> task = new AsyncTask<String, Integer, String>() {
            @Override
            protected void onPreExecute() {
                Log.d(TAG, "async pre main=" + onMain());
            }

            @Override
            protected String doInBackground(String... params) {
                publishProgress(1);
                publishProgress(2);
                return params[0] + "@" + (onMain() ? "main" : "background");
            }

            @Override
            protected void onProgressUpdate(Integer... values) {
                Log.d(TAG, "async progress " + values[0] + " main=" + onMain());
            }

            @Override
            protected void onPostExecute(String result) {
                String got;
                try {
                    got = get();
                } catch (Exception e) {
                    got = e.toString();
                }
                Log.d(TAG, "async post " + result + " main=" + onMain() + " status="
                        + getStatus() + " get=" + got);
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        cancelledTask();
                    }
                });
            }
        };
        task.execute("work");
    }

    private void cancelledTask() {
        final CountDownLatch release = new CountDownLatch(1);
        final AsyncTask<Void, Void, String> task = new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... params) {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "late";
            }

            @Override
            protected void onPostExecute(String result) {
                Log.d(TAG, "async cancelled task delivered " + result);
            }

            @Override
            protected void onCancelled(String result) {
                Log.d(TAG, "async cancelled main=" + onMain() + " isCancelled=" + isCancelled());
                broadcasts();
            }
        };
        task.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
        boolean cancelled = task.cancel(false);
        release.countDown();
        Log.d(TAG, "async cancel=" + cancelled + " again=" + task.cancel(false));
    }

    // ---- users ----

    private void users() {
        UserHandle me = Process.myUserHandle();
        String hidden;
        try {
            hidden = UserHandle.class.getMethod("myUserId").invoke(null) + ","
                    + UserHandle.class.getMethod("getIdentifier").invoke(me);
        } catch (ReflectiveOperationException e) {
            hidden = e.toString();
        }
        Parcel parcel = Parcel.obtain();
        me.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        boolean parceled = me.equals(UserHandle.CREATOR.createFromParcel(parcel));
        parcel.recycle();
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent("users"),
                PendingIntent.FLAG_IMMUTABLE);
        UserManager um = (UserManager) getSystemService(USER_SERVICE);
        Log.d(TAG, "users me=" + me + " hidden=" + hidden + " parcel=" + parceled
                + " forUid=" + me.equals(UserHandle.getUserHandleForUid(Process.myUid()))
                + " binder=" + me.equals(Binder.getCallingUserHandle())
                + " creator=" + me.equals(pi.getCreatorUserHandle())
                + " service=" + (um == getSystemService(UserManager.class))
                + " unlocked=" + um.isUserUnlocked() + " profiles=" + um.getUserProfiles()
                + " managed=" + um.isManagedProfile() + " name=" + um.getUserName());
        pi.cancel();
    }

    // ---- Intent.fillIn ----

    private void fillIn() {
        Intent fill = new Intent("act", Uri.parse("x:/y"));
        fill.addCategory("C");
        fill.setPackage("p");
        fill.setComponent(new ComponentName("p", "p.A"));
        fill.setIdentifier("id");
        fill.setSourceBounds(new Rect(1, 2, 3, 4));
        fill.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        fill.putExtra("k", "fill");
        fill.putExtra("f", 1);

        Intent empty = new Intent();
        empty.putExtra("k", "own");
        int plain = empty.fillIn(fill, 0);
        Intent own = new Intent("own", Uri.parse("own:/z"));
        int forced = own.fillIn(fill, Intent.FILL_IN_ACTION | Intent.FILL_IN_COMPONENT);

        Intent withSelector = new Intent();
        withSelector.setSelector(new Intent("sel"));
        Intent hasPackage = new Intent().setPackage("q");
        int blocked = hasPackage.fillIn(withSelector, Intent.FILL_IN_SELECTOR);
        Intent target = new Intent();
        int selector = target.fillIn(withSelector, Intent.FILL_IN_SELECTOR);
        String conflict;
        try {
            target.setPackage("q");
            conflict = "accepted";
        } catch (IllegalArgumentException e) {
            conflict = "IllegalArgument";
        }
        Log.d(TAG, "fillIn plain=" + plain + " " + empty.getAction() + " " + empty.getData()
                + " " + empty.getCategories() + " pkg=" + empty.getPackage()
                + " cmp=" + empty.getComponent() + " id=" + empty.getIdentifier()
                + " bounds=" + empty.getSourceBounds().toShortString()
                + " flags=" + Integer.toHexString(empty.getFlags())
                + " k=" + empty.getStringExtra("k") + " f=" + empty.getIntExtra("f", 0)
                + " forced=" + forced + " " + own.getAction() + " " + own.getData()
                + " cmp=" + own.getComponent().flattenToShortString()
                + " blocked=" + blocked + " selector=" + selector + " "
                + target.getSelector().getAction() + " setPackage=" + conflict);
    }

    // ---- SAX through XmlPull ----

    private void sax() {
        final StringBuilder events = new StringBuilder();
        try {
            Driver driver = new Driver();
            driver.setContentHandler(new DefaultHandler() {
                @Override
                public void startPrefixMapping(String prefix, String uri) {
                    events.append(" pm(").append(prefix).append('=').append(uri).append(')');
                }

                @Override
                public void endPrefixMapping(String prefix) {
                    events.append(" /pm(").append(prefix).append(')');
                }

                @Override
                public void startElement(String uri, String localName, String qName,
                        Attributes attributes) {
                    events.append(" <").append(uri).append('|').append(qName);
                    for (int i = 0; i < attributes.getLength(); i++) {
                        events.append(' ').append(attributes.getQName(i)).append('=')
                                .append(attributes.getValue(i));
                    }
                    events.append('>');
                }

                @Override
                public void endElement(String uri, String localName, String qName) {
                    events.append(" </").append(qName).append('>');
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    events.append(" [").append(ch, start, length).append(']');
                }

                @Override
                public void endDocument() {
                    events.append(" end");
                }
            });
            driver.parse(new InputSource(new StringReader("<?xml version=\"1.0\"?>\n"
                    + "<!-- c --><root xmlns:p=\"urn:p\"><p:item n=\"1\">a&amp;<![CDATA[<b>]]>"
                    + "</p:item><item/></root>\n")));
        } catch (Exception e) {
            events.append(' ').append(e);
        }
        Log.d(TAG, "sax" + events);
    }

    // ---- org.json ----

    private void json() {
        StringBuilder sb = new StringBuilder("json");
        try {
            JSONObject o = new JSONObject("{\"a\":1,\"b\":[true,null,2.5,\"x\\\"y\\u00e9\"],"
                    + "\"c\":{\"d\":9007199254740993}}");
            JSONArray b = o.getJSONArray("b");
            sb.append(" a=").append(o.getInt("a")).append(" b=").append(b.length()).append(',')
                    .append(b.getBoolean(0)).append(',').append(b.isNull(1)).append(',')
                    .append(b.getDouble(2)).append(',').append(b.getString(3).equals("x\"y\u00e9"))
                    .append(" long=").append(o.getJSONObject("c").getLong("d"));
            o.put("e", 1.0).put("f", "</t>\n").put("g", Long.MAX_VALUE).put("h", 0.1);
            sb.append(" str=").append(o.toString().replace("\u00e9", "(e)"));
            sb.append(" indent=").append(new JSONObject()
                    .put("k", new JSONArray().put(1).put(new JSONObject())).toString(2)
                    .replace("\n", "|"));
            sb.append(" opt=").append(o.optInt("missing", -1)).append(',').append(o.optString("a"))
                    .append(',').append(o.opt("zz")).append(',').append(o.optDouble("a"));
            try {
                o.getString("missing");
            } catch (JSONException e) {
                sb.append(" err=").append(e.getMessage());
            }
            try {
                o.getInt("f");
            } catch (JSONException e) {
                sb.append(" err2=").append(e.getMessage().replace("\n", "|"));
            }
            try {
                new JSONObject("{bad");
            } catch (JSONException e) {
                sb.append(" err3=").append(e.getMessage().replace('\'', '`'));
            }
            sb.append(" stringer=").append(new JSONStringer().object().key("n").value(3)
                    .key("l").array().value(false).endArray().endObject());
        } catch (JSONException e) {
            sb.append(' ').append(e);
        }
        Log.d(TAG, sb.toString());
    }

    // ---- XmlSerializer, Xml.parse ----

    private void xml() {
        StringBuilder sb = new StringBuilder("xml");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            XmlSerializer s = Xml.newSerializer();
            s.setOutput(out, "utf-8");
            s.startDocument(null, true);
            s.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true);
            s.setPrefix("a", "urn:a");
            s.startTag(null, "map");
            s.attribute("urn:a", "k", "v\"<&\t");
            s.startTag(null, "string").attribute(null, "name", "x").text("a<b&c>\u00e9")
                    .endTag(null, "string");
            s.startTag("urn:b", "e").attribute("urn:b", "q", "1").endTag("urn:b", "e");
            s.comment(" hi ");
            s.cdsect("x]]>y");
            s.endTag(null, "map");
            s.endDocument();
            sb.append(" doc=").append(new String(out.toByteArray(), "UTF-8")
                    .replace("\r\n", "|").replace("\u00e9", "(e)").replace('\'', '`'));
            StringWriter w = new StringWriter();
            s = XmlPullParserFactory.newInstance().newSerializer();
            s.setOutput(w);
            s.startTag(null, "t").text("\u00e9\ud83d\ude00").endTag(null, "t").flush();
            sb.append(" writer=").append(w);
        } catch (Exception e) {
            sb.append(' ').append(e);
        }
        final StringBuilder events = new StringBuilder();
        try {
            Xml.parse("<a x='1'><b>t</b></a>", new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName,
                        Attributes attributes) {
                    events.append('<').append(localName).append(attributes.getLength());
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    events.append('[').append(ch, start, length).append(']');
                }

                @Override
                public void endDocument() {
                    events.append(" end");
                }
            });
        } catch (Exception e) {
            events.append(' ').append(e);
        }
        sb.append(" parse=").append(events);
        Log.d(TAG, sb.toString());
    }

    // ---- Formatter ----

    private void formatter() {
        StringBuilder sb = new StringBuilder("formatter");
        for (long size : new long[] {0, 899, 901, 1500, 10_500_000, 123_456_789, -2048}) {
            sb.append(' ').append(Formatter.formatFileSize(this, size)).append('/')
                    .append(Formatter.formatShortFileSize(this, size));
        }
        sb.append(" ip=").append(Formatter.formatIpAddress(0x0100A8C0))
                .append(" null=").append(Formatter.formatFileSize(null, 1).isEmpty());
        Log.d(TAG, sb.toString());
    }

    // ---- inert audio and widget services ----

    private void audio() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int before = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 9, 0);
        int set = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 99, 0);
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAcceptsDelayedFocusGain(true).build();
        int stream = getVolumeControlStream();
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        AppWidgetManager widgets = AppWidgetManager.getInstance(this);
        widgets.updateAppWidget(new int[] {1}, null);
        Log.d(TAG, "audio music=" + before + "/" + am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                + " set=" + set + " clamped=" + am.getStreamVolume(AudioManager.STREAM_MUSIC)
                + " focus=" + am.requestAudioFocus(request) + "," + request.getFocusGain() + ","
                + request.acceptsDelayedFocusGain() + "," + am.abandonAudioFocusRequest(request)
                + " music=" + am.isMusicActive() + " ringer=" + am.getRingerMode()
                + " devices=" + am.getDevices(AudioManager.GET_DEVICES_ALL).length
                + " same=" + (getSystemService(AudioManager.class) == am)
                + " stream=" + stream + "," + getVolumeControlStream()
                + " widgets ids=" + widgets.getAppWidgetIds(new ComponentName(this,
                        MainActivity.class)).length
                + " pin=" + widgets.isRequestPinAppWidgetSupported()
                + " providers=" + widgets.getInstalledProviders().size()
                + " same=" + (getSystemService(APPWIDGET_SERVICE) == widgets));
    }

    // ---- Canvas into a bitmap ----

    private void canvas() {
        Canvas c = new Canvas();
        String empty = c.getWidth() + "x" + c.getHeight();
        c.drawColor(0xff000000);
        Bitmap bm = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        c.setBitmap(bm);
        c.drawColor(0xff0000ff);
        Paint p = new Paint();
        p.setColor(0xffff0000);
        c.save();
        c.translate(2, 0);
        c.drawRect(0, 0, 2, 2, p);
        c.restore();
        c.translate(0, 2);
        c.clipRect(0, 0, 1, 2);
        c.drawColor(0xff00ff00);
        p.setColor(0xffffff00);
        c.drawRect(0, 0, 4, 2, p);
        StringBuilder px = new StringBuilder();
        for (int[] at : new int[][] {{0, 0}, {2, 0}, {3, 1}, {1, 1}, {0, 2}, {1, 2}, {0, 3}}) {
            px.append(' ').append(Integer.toHexString(bm.getPixel(at[0], at[1])));
        }
        Bitmap small = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        new Canvas(small).drawBitmap(bm, -1, -1, null);
        px.append(" small=").append(Integer.toHexString(small.getPixel(0, 0)));
        String immutable;
        try {
            new Canvas(Bitmap.createBitmap(bm, 0, 0, 2, 2).copy(Bitmap.Config.ARGB_8888, false));
            immutable = "ok";
        } catch (IllegalStateException e) {
            immutable = "IllegalState";
        }
        Log.d(TAG, "canvas empty=" + empty + " size=" + c.getWidth() + "x" + c.getHeight()
                + " pixels" + px + " immutable=" + immutable);
    }

    // ---- small compat classes ----

    /** Answers {@code vnd.plumbing/item} for every URI (Intent.resolveType through it). */
    public static final class Types extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public String getType(Uri uri) {
            return "vnd.plumbing/item";
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] args,
                String sortOrder) {
            return null;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String selection, String[] args) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection, String[] args) {
            return 0;
        }
    }

    /** Chains to the framework's default handler (as crash reporters do), then crashes. */
    private void crash() {
        Thread.UncaughtExceptionHandler fallback = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            Log.d(TAG, "crash chained " + t.getName() + " " + e.getMessage());
            fallback.uncaughtException(t, e);
        });
        Thread crasher = new Thread(() -> {
            throw new IllegalStateException("plumbing crash");
        }, "crasher");
        crasher.start();
    }

    private void compat() {
        StringBuilder sb = new StringBuilder("compat lru");
        StringBuilder events = new StringBuilder();
        LruCache<String, String> lru = new LruCache<String, String>(5) {
            @Override
            protected int sizeOf(String key, String value) {
                return value.length();
            }

            @Override
            protected String create(String key) {
                return key.startsWith("c") ? key.toUpperCase() : null;
            }

            @Override
            protected void entryRemoved(boolean evicted, String key, String oldValue,
                    String newValue) {
                events.append(evicted ? " evict:" : " drop:").append(key);
            }
        };
        lru.put("a", "11");
        lru.put("b", "22");
        lru.get("a");
        lru.put("d", "33");
        sb.append(" keys=").append(lru.snapshot().keySet()).append(" size=").append(lru.size());
        String created = lru.get("cx");
        String miss = lru.get("zz");
        String removed = lru.remove("d");
        lru.resize(1);
        sb.append(" created=").append(created).append(" miss=").append(miss).append(" removed=")
                .append(removed).append(" keys=").append(lru.snapshot().keySet()).append(events)
                .append(' ').append(lru);

        StrictMode.ThreadPolicy before = StrictMode.getThreadPolicy();
        StrictMode.ThreadPolicy policy = new StrictMode.ThreadPolicy.Builder().detectAll()
                .permitDiskReads().penaltyLog().penaltyDeath().build();
        StrictMode.setThreadPolicy(policy);
        StrictMode.ThreadPolicy old = StrictMode.allowThreadDiskWrites();
        StrictMode.ThreadPolicy relaxed = StrictMode.getThreadPolicy();
        StrictMode.setThreadPolicy(old);
        StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().detectLeakedClosableObjects()
                .detectAll().penaltyLog().setClassInstanceLimit(MainActivity.class, 1).build());
        StrictMode.noteSlowCall("plumbing");
        sb.append(" strict lax=").append(before == StrictMode.ThreadPolicy.LAX)
                .append(" old=").append(old == policy).append(" relaxed=")
                .append(relaxed != policy).append(" back=")
                .append(StrictMode.getThreadPolicy() == policy).append(" vm=")
                .append(StrictMode.getVmPolicy() != StrictMode.VmPolicy.LAX);
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX);
        StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX);

        Uri content = Uri.parse("content://com.example.plumbing.types/7");
        sb.append(" type content=").append(new Intent(Intent.ACTION_VIEW, content)
                .resolveType(getContentResolver()))
                .append(" explicit=").append(new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(content, "text/plain").resolveType(this))
                .append(" file=").append(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("file:///x.txt")).resolveType(this))
                .append(" ifNeeded=").append(new Intent(Intent.ACTION_VIEW, content)
                        .resolveTypeIfNeeded(getContentResolver()))
                .append(",").append(new Intent(Intent.ACTION_VIEW, content)
                        .setClass(this, MainActivity.class)
                        .resolveTypeIfNeeded(getContentResolver()));

        Path a = new Path();
        a.addRect(0, 0, 4, 4, Path.Direction.CW);
        Path b = new Path();
        b.addRect(2, 2, 6, 6, Path.Direction.CW);
        RectF bounds = new RectF();
        Path r = new Path();
        sb.append(" pathOp intersect=").append(r.op(a, b, Path.Op.INTERSECT));
        r.computeBounds(bounds, true);
        sb.append(bounds.toShortString());
        Path diff = new Path(a);
        diff.op(b, Path.Op.DIFFERENCE);
        diff.computeBounds(bounds, true);
        sb.append(" difference=").append(bounds.toShortString());
        Path union = new Path(a);
        union.op(b, Path.Op.UNION);
        union.computeBounds(bounds, true);
        sb.append(" union=").append(bounds.toShortString());
        Path far = new Path(b);
        far.offset(10, 0);
        Path none = new Path(a);
        none.op(far, Path.Op.INTERSECT);
        Path circle = new Path();
        circle.addCircle(3, 3, 3, Path.Direction.CW);
        Path xor = new Path();
        xor.op(circle, a, Path.Op.XOR);
        xor.computeBounds(bounds, true);
        sb.append(" empty=").append(none.isEmpty()).append(" xor=").append(bounds.toShortString());
        Bitmap bm = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888);
        Paint fill = new Paint();
        fill.setColor(0xff00ff00);
        new Canvas(bm).drawPath(diff, fill);
        sb.append(" pixels ").append(Integer.toHexString(bm.getPixel(1, 1))).append(' ')
                .append(Integer.toHexString(bm.getPixel(3, 3))).append(' ')
                .append(Integer.toHexString(bm.getPixel(3, 1)));

        TextClock clock = new TextClock(this);
        sb.append(" clock defaults=").append(clock.getFormat12Hour()).append(',')
                .append(clock.getFormat24Hour()).append(" default=")
                .append(clock.getText().length() == 0);
        clock.setTimeZone("UTC");
        clock.setFormat12Hour("'k:'k A");
        clock.setFormat24Hour("'k:'k A");
        String expect = "k:" + new java.text.SimpleDateFormat("H a", java.util.Locale.US) {
            {
                setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            }
        }.format(new java.util.Date());
        sb.append(" zone=").append(clock.getTimeZone()).append(" text=")
                .append(clock.getText().toString().equals(expect));

        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle("T");
        toolbar.setSubtitle("S");
        toolbar.getMenu().add("one").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        toolbar.getMenu().add("two");
        String setBar;
        try {
            setActionBar(toolbar);
            setBar = "ok";
        } catch (IllegalStateException e) {
            setBar = "IllegalState";
        }
        sb.append(" toolbar ").append(toolbar.getTitle()).append('/')
                .append(toolbar.getSubtitle()).append(" menu=").append(toolbar.getMenu().size())
                .append(" setActionBar=").append(setBar).append(" bar=")
                .append(getActionBar().getTitle()).append(',')
                .append(getActionBar().isShowing());

        sb.append(" crashHandler=").append(Thread.getDefaultUncaughtExceptionHandler() != null);
        Log.d(TAG, sb.toString());
    }

    /**
     * Bitmap canvases batch their draws until the pixels are read: many draws then a read, a
     * path clip and a difference clip that stay exact across reads (also inside a save), the
     * generation id, a worker thread drawing while this one reads. Times a 500-op draw + read.
     */
    private void canvasBatch() {
        Bitmap bm = Bitmap.createBitmap(25, 20, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint p = new Paint();
        long best = Long.MAX_VALUE;
        int last = 0;
        for (int rep = 0; rep < 30; rep++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < 500; i++) {
                p.setColor(0xff000000 | i);
                c.drawRect(i % 25, i / 25, i % 25 + 1, i / 25 + 1, p);
            }
            last = bm.getPixel(24, 19);
            best = Math.min(best, System.nanoTime() - t0);
        }
        String many = Integer.toHexString(bm.getPixel(0, 0)) + "," + Integer.toHexString(last);

        Bitmap clip = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        clip.eraseColor(0xffffffff);
        int gen0 = clip.getGenerationId();
        Canvas cc = new Canvas(clip);
        android.graphics.Path circle = new android.graphics.Path();
        circle.addCircle(10, 10, 8, android.graphics.Path.Direction.CW);
        cc.clipPath(circle);
        cc.clipOutRect(9, 9, 11, 11);
        p.setColor(0xffff0000);
        for (int i = 0; i < 50; i++) {
            cc.drawPaint(p);
        }
        int genPending = clip.getGenerationId();
        String first = Integer.toHexString(clip.getPixel(3, 3)) + ","
                + Integer.toHexString(clip.getPixel(10, 10)) + ","
                + Integer.toHexString(clip.getPixel(10, 5));
        int gen1 = clip.getGenerationId();
        cc.save();
        cc.translate(1, 0);
        cc.clipRect(0, 0, 10, 20);
        p.setColor(0xff0000ff);
        cc.drawPaint(p);
        String inSave = Integer.toHexString(clip.getPixel(3, 3)) + ","
                + Integer.toHexString(clip.getPixel(6, 10));
        cc.drawPaint(p);
        cc.restore();
        p.setColor(0xff00ff00);
        cc.drawPaint(p);
        String after = Integer.toHexString(clip.getPixel(3, 3)) + ","
                + Integer.toHexString(clip.getPixel(10, 10)) + ","
                + Integer.toHexString(clip.getPixel(14, 10));

        final Bitmap shared = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        final Canvas wc = new Canvas(shared);
        final int[] errors = {0};
        Thread worker = new Thread(() -> {
            Paint wp = new Paint();
            for (int i = 0; i < 2000; i++) {
                wp.setColor(0xff000000 | (i & 0xff));
                wc.save();
                wc.clipRect(0, 0, 4, 8);
                wc.drawRect(0, 0, 8, 8, wp);
                wc.restore();
            }
            wp.setColor(0xff123456);
            wc.drawPaint(wp);
        });
        worker.start();
        int reads = 0;
        while (worker.isAlive()) {
            try {
                int px = shared.getPixel(6, 0);
                if (px != 0 && px != 0xff123456) {
                    errors[0]++;
                }
            } catch (RuntimeException e) {
                errors[0]++;
            }
            reads++;
        }
        try {
            worker.join();
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "canvas batch many=" + many + " clip=" + first + " inSave=" + inSave
                + " after=" + after + " gen pending=" + (genPending == gen0) + " flushed="
                + (gen1 != gen0) + " worker=" + Integer.toHexString(shared.getPixel(1, 1))
                + "," + Integer.toHexString(shared.getPixel(6, 1)) + " errors=" + errors[0]);
        Log.i(TAG, "canvas batch 500 ops + read " + best / 1000 + " us (best of 30), worker reads "
                + reads);
    }

    /** Long colors and color spaces (AOSP math), a long paint color and a drawn shadow layer. */
    private void longColors() {
        android.graphics.ColorSpace srgb =
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
        android.graphics.ColorSpace p3 =
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3);
        long packed = android.graphics.Color.pack(0xff336699);
        long red = android.graphics.Color.pack(1f, 0f, 0f, 1f, p3);
        float[] lin = android.graphics.ColorSpace.connect(srgb,
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.LINEAR_SRGB))
                .transform(0.5f, 0.5f, 0.5f);
        Paint p = new Paint();
        p.setColor(red);
        String paint = Integer.toHexString(p.getColor()) + "," + (p.getColorLong() == red);
        p.setColor(0xff00ff00);
        paint += "," + (p.getColorLong() == android.graphics.Color.pack(0xff00ff00));
        Bitmap bm = Bitmap.createBitmap(20, 12, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        p.setColor(0xffff0000);
        p.setShadowLayer(1, 8, 0, android.graphics.Color.pack(0xff0000ff));
        c.drawRect(2, 4, 8, 8, p);
        String shadow = p.getShadowLayerRadius() + "," + p.getShadowLayerDx() + ","
                + Integer.toHexString(p.getShadowLayerColor()) + " drawn="
                + Integer.toHexString(bm.getPixel(5, 6)) + "," + Integer.toHexString(bm.getPixel(13, 6))
                + "," + Integer.toHexString(bm.getPixel(5, 1));
        p.clearShadowLayer();
        Log.d(TAG, "colors srgb=" + android.graphics.Color.isSrgb(packed) + " red="
                + android.graphics.Color.red(packed) + " argb="
                + Integer.toHexString(android.graphics.Color.toArgb(packed)) + " p3="
                + android.graphics.Color.colorSpace(red).getName() + ","
                + android.graphics.Color.isSrgb(red) + ","
                + android.graphics.Color.isWideGamut(red) + " p3red="
                + Integer.toHexString(android.graphics.Color.toArgb(red)) + " valueOf="
                + android.graphics.Color.valueOf(red).getColorSpace().getId() + " convert="
                + android.graphics.Color.valueOf(android.graphics.Color.convert(0xffff0000, p3))
                + " linear=" + String.format(java.util.Locale.ROOT, "%.4f", lin[0])
                + " paint=" + paint + " shadow=" + shadow + " cleared="
                + p.getShadowLayerRadius());
    }

    /** The inert phone, subscription and telecom services. */
    private void telephony() {
        android.telephony.TelephonyManager tm =
                (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        tm.listen(new android.telephony.PhoneStateListener() {
            @Override
            public void onCallStateChanged(int state, String number) {
                Log.d(TAG, "telephony unexpected call state");
            }
        }, android.telephony.PhoneStateListener.LISTEN_CALL_STATE);
        android.telephony.SubscriptionManager sm =
                getSystemService(android.telephony.SubscriptionManager.class);
        sm.addOnSubscriptionsChangedListener(
                new android.telephony.SubscriptionManager.OnSubscriptionsChangedListener());
        android.telecom.TelecomManager tc =
                (android.telecom.TelecomManager) getSystemService(TELECOM_SERVICE);
        Log.d(TAG, "telephony type=" + tm.getPhoneType() + " sim=" + tm.getSimState()
                + " operator=[" + tm.getNetworkOperatorName() + "] line1=" + tm.getLine1Number()
                + " voice=" + tm.isVoiceCapable() + " sms=" + tm.isSmsCapable() + " country="
                + tm.getNetworkCountryIso().equals(java.util.Locale.getDefault().getCountry()
                        .toLowerCase(java.util.Locale.ROOT))
                + " sub=" + (tm.createForSubscriptionId(3) == tm)
                + " same=" + (getSystemService(android.telephony.TelephonyManager.class) == tm)
                + " subs=" + sm.getActiveSubscriptionInfoList().size() + ","
                + sm.getActiveSubscriptionInfoCount() + " defaults="
                + android.telephony.SubscriptionManager.getDefaultSubscriptionId() + ","
                + android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId() + ","
                + android.telephony.SubscriptionManager.getDefaultVoiceSubscriptionId() + ","
                + android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
                + " from=" + (android.telephony.SubscriptionManager.from(this) == sm)
                + " dialer=" + tc.getDefaultDialerPackage() + " inCall=" + tc.isInCall());
    }

    // ---- more system services ----

    private void services2() {
        StringBuilder sb = new StringBuilder("services2");
        android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager)
                getSystemService(DEVICE_POLICY_SERVICE);
        ComponentName admin = new ComponentName(this, MainActivity.class);
        sb.append(" admin same=")
                .append(dpm == getSystemService(android.app.admin.DevicePolicyManager.class))
                .append(" active=").append(dpm.isAdminActive(admin))
                .append(" admins=").append(dpm.getActiveAdmins())
                .append(" camera=").append(dpm.getCameraDisabled(null))
                .append(" encryption=").append(dpm.getStorageEncryptionStatus())
                .append(" owner=").append(dpm.isDeviceOwnerApp(getPackageName())).append(',')
                .append(dpm.isProfileOwnerApp(getPackageName()))
                .append(" quality=").append(dpm.getPasswordQuality(admin));
        android.app.ActivityManager.TaskDescription td =
                new android.app.ActivityManager.TaskDescription.Builder().setLabel("L")
                        .setPrimaryColor(0xff112233).setBackgroundColor(0xff445566)
                        .setStatusBarColor(0x80000001).setNavigationBarColor(2).setIcon(7)
                        .build();
        setTaskDescription(td);
        android.app.ActivityManager.TaskDescription copy =
                new android.app.ActivityManager.TaskDescription(td);
        sb.append(" task ").append(copy.getLabel()).append(' ')
                .append(Integer.toHexString(copy.getPrimaryColor())).append(' ')
                .append(Integer.toHexString(copy.getBackgroundColor())).append(' ')
                .append(Integer.toHexString(copy.getStatusBarColor())).append(' ')
                .append(copy.getNavigationBarColor()).append(" icon=").append(copy.getIcon())
                .append(" old=").append(new android.app.ActivityManager.TaskDescription("O",
                        null, 0xff000000).getLabel());
        try {
            new android.app.ActivityManager.TaskDescription("T", 0, 0x10ffffff);
            sb.append(" translucent=ok");
        } catch (RuntimeException e) {
            sb.append(" translucent=").append(e.getMessage().replace('\'', '`'));
        }
        final StringBuilder actions = new StringBuilder();
        android.widget.EditText edit = new android.widget.EditText(this);
        edit.setOnEditorActionListener(new android.widget.TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(android.widget.TextView v, int actionId,
                    android.view.KeyEvent event) {
                actions.append(actionId).append(event == null ? "" : "key");
                return true;
            }
        });
        edit.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        sb.append(" editorAction=").append(actions);
        sb.append(" title=").append(getTitle());
        Log.d(TAG, sb.toString());
    }

    // ---- android.text.format.DateFormat ----

    private void dateFormat() {
        StringBuilder sb = new StringBuilder("dateFormat");
        java.util.Calendar cal = java.util.Calendar.getInstance(
                java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.US);
        cal.clear();
        cal.set(2024, java.util.Calendar.MARCH, 5, 19, 8, 9); // a Tuesday
        sb.append(" [").append(android.text.format.DateFormat.format("yyyy-MM-dd kk:mm:ss", cal))
                .append("] [").append(android.text.format.DateFormat.format(
                        "EEEE, MMMM d, yy h:mm a 'at' z zzzz", cal))
                .append("] [").append(android.text.format.DateFormat.format(
                        "EEE c MMM LLLLL M K A", cal))
                .append("] spanned=").append(android.text.format.DateFormat.format(
                        new android.text.SpannableString("yy"), cal)
                        instanceof android.text.Spanned)
                .append(" long=").append(android.text.format.DateFormat.format("yyyy",
                        cal.getTimeInMillis()))
                .append(" date=").append(android.text.format.DateFormat.format("yyyy",
                        cal.getTime()));
        String[][] skeletons = {
            {"en-US", "MMMd"}, {"en-US", "hm"}, {"en-US", "Hm"}, {"en-US", "jms"},
            {"en-US", "dMMMMyyyy"}, {"de-DE", "dMMMMyyyy"}, {"en-GB", "yMd"},
            {"en-US", "EEEEMMMMd"}, {"fr-FR", "MMMEd"},
        };
        for (String[] k : skeletons) {
            sb.append(" ").append(k[0]).append(':').append(k[1]).append('=')
                    .append(android.text.format.DateFormat.getBestDateTimePattern(
                            java.util.Locale.forLanguageTag(k[0]), k[1]));
        }
        sb.append(" order=").append(new String(
                android.text.format.DateFormat.getDateFormatOrder(this)))
                .append(" time=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getTimeFormat(this)).toPattern())
                .append(" short=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getDateFormat(this)).toPattern())
                .append(" medium=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getMediumDateFormat(this)).toPattern())
                .append(" long=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getLongDateFormat(this)).toPattern());
        Log.d(TAG, sb.toString());
    }

    // ---- app private files ----

    private void files() {
        StringBuilder sb = new StringBuilder("files");
        try {
            for (String name : fileList()) {
                deleteFile(name);
            }
            try (java.io.FileOutputStream out = openFileOutput("a.txt", MODE_PRIVATE)) {
                out.write("one".getBytes());
            }
            try (java.io.FileOutputStream out = openFileOutput("a.txt", MODE_APPEND)) {
                out.write("+two".getBytes());
            }
            byte[] buf = new byte[32];
            int n;
            try (java.io.FileInputStream in = openFileInput("a.txt")) {
                n = in.read(buf);
            }
            sb.append(" read=").append(new String(buf, 0, n));
            sb.append(" list=").append(java.util.Arrays.toString(fileList()));
            sb.append(" path=").append(getFileStreamPath("a.txt")
                    .equals(new java.io.File(getFilesDir(), "a.txt")));
            try {
                openFileOutput("w.txt", MODE_WORLD_READABLE);
                sb.append(" world=ok");
            } catch (SecurityException e) {
                sb.append(" world=").append(e.getMessage());
            }
            try {
                openFileInput("x/y");
            } catch (IllegalArgumentException e) {
                sb.append(" sep=IllegalArgument");
            }
            try {
                openFileInput("missing.txt");
            } catch (java.io.FileNotFoundException e) {
                sb.append(" missing=FileNotFound");
            }
            sb.append(" deleted=").append(deleteFile("a.txt")).append(deleteFile("a.txt"));
            String data = getDataDir().getPath();
            java.io.File dir = getDir("blobs", MODE_PRIVATE);
            sb.append(" dir=").append(dir.getPath().replace(data, "<data>"))
                    .append(',').append(dir.isDirectory());
            sb.append(" noBackup=")
                    .append(getNoBackupFilesDir().getPath().replace(data, "<data>"));
            sb.append(" dirs=").append(getExternalFilesDirs(null)[0]
                    .equals(getExternalFilesDir(null))).append(',')
                    .append(getExternalCacheDirs()[0].equals(getExternalCacheDir())).append(',')
                    .append(getObbDirs()[0].equals(getObbDir())).append(',')
                    .append(getExternalMediaDirs()[0].getPath()
                            .endsWith("data/media/0/Android/media/com.example.plumbing"));
            openOrCreateDatabase("f.db", MODE_PRIVATE, null).close();
            sb.append(" db=").append(java.util.Arrays.asList(databaseList()).contains("f.db"))
                    .append(',').append(getDatabasePath("f.db").getPath()
                            .replace(data, "<data>"))
                    .append(',').append(deleteDatabase("f.db"));
        } catch (java.io.IOException e) {
            sb.append(" error=").append(e);
        }
        Log.d(TAG, sb.toString());
    }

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
