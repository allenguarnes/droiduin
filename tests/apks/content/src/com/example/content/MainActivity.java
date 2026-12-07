package com.example.content;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SearchRecentSuggestionsProvider;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.database.Cursor;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.provider.BlockedNumberContract;
import android.provider.CalendarContract;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.SearchRecentSuggestions;
import android.provider.Telephony;
import android.provider.UserDictionary;
import android.util.Log;
import android.util.Xml;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import org.xmlpull.v1.XmlPullParser;

/**
 * Content and resource plumbing, one log line per area: preferences, resources, storage, files,
 * assets, fonts, intents, permissions, the app's and Android's built-in content providers.
 * Then the permission result (posted), then broadcasts, then finishes.
 */
public class MainActivity extends Activity {
    static final String TAG = "Content";

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    /** Logs each broadcast it receives; optionally appends to the result or aborts. */
    /** Result receivers of the ordered broadcasts that ran (the unregister step waits for them). */
    private static int sResults;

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
            if (mName.startsWith("result")) {
                sResults++;
            }
        }
    }

    private final Receiver mR1 = new Receiver("r1", false);
    private final Receiver mR2 = new Receiver("r2", false);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences();
        arrays();
        plurals();
        storage();
        statFsAndFeatures();
        files();
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        Log.d(TAG, "display modes=" + wm.getDefaultDisplay().getSupportedModes().length
                + " system=" + Resources.getSystem().getString(android.R.string.ok)
                + " systemHasApp="
                + (Resources.getSystem().getIdentifier("words", "array", getPackageName()) != 0));
        protectedStorage();
        parseIntent();
        assets();
        permissions();
        fillIn();
        resolveType();
        Log.d(TAG, ProviderHook.run(this));
        recentSuggestions();
        systemProviders();
        documents();
        parcels();
        labels();
        urlQuery();
        cursorWindowSize();
        Signatures.log(this);
    }

    /** ComponentName, Intent (extras through the Bundle) and ActivityInfo through a Parcel. */
    private void parcels() {
        StringBuilder sb = new StringBuilder("parcels");
        ComponentName cn = new ComponentName(this, MainActivity.class);
        Intent in = new Intent("act.X", android.net.Uri.parse("x://y/z"))
                .setComponent(cn).addCategory("cat.A").addFlags(0x10000000)
                .putExtra("s", "str").putExtra("i", 7).putExtra("cn", cn);
        in.setSelector(new Intent("act.SEL"));
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeParcelable(cn, 0);
        ComponentName.writeToParcel(null, p);
        in.writeToParcel(p, 0);
        try {
            p.writeParcelable(getPackageManager().getActivityInfo(cn, 0), 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
        p.setDataPosition(0);
        ComponentName cn2 = p.readParcelable(getClassLoader());
        sb.append(" cn=").append(cn.equals(cn2)).append(" null=")
                .append(ComponentName.readFromParcel(p));
        Intent out = Intent.CREATOR.createFromParcel(p);
        out.setExtrasClassLoader(getClassLoader());
        sb.append(" intent=").append(out.filterEquals(in)).append(' ').append(out.getAction())
                .append(' ').append(out.getData()).append(' ').append(out.getCategories())
                .append(" flags=").append(Integer.toHexString(out.getFlags()))
                .append(" extras=").append(out.getStringExtra("s")).append(',')
                .append(out.getIntExtra("i", 0)).append(',')
                .append(cn.equals(out.getParcelableExtra("cn")))
                .append(" selector=").append(out.getSelector().getAction());
        android.content.pm.ActivityInfo ai = p.readParcelable(getClassLoader());
        sb.append(" activity=").append(ai.name).append(',').append(ai.exported).append(',')
                .append(ai.screenOrientation).append(" left=").append(p.dataAvail());
        p.recycle();
        Log.d(TAG, sb.toString());
    }

    /** Labels and icons load through the PackageManager; components fall back to the app's. */
    /** UrlQuerySanitizer: parsing, unescaping, sanitizers, repeated parameters. */
    private void urlQuery() {
        android.net.UrlQuerySanitizer q = new android.net.UrlQuerySanitizer(
                "https://x.org/p?a=1&b=two+words&c=%3Cb%3E&a=2&skip");
        android.net.UrlQuerySanitizer first = new android.net.UrlQuerySanitizer();
        first.setAllowUnregisteredParamaters(true);
        first.setPreferFirstRepeatedParameter(true);
        first.parseQuery("a=1&a=2&u=%E2%82%AC");
        android.net.UrlQuerySanitizer reg = new android.net.UrlQuerySanitizer();
        reg.registerParameter("k", android.net.UrlQuerySanitizer.getAllButNulLegal());
        reg.parseUrl("http://h/?k=%3Cx%3E&z=1");
        android.util.Log.d(TAG, "urlQuery a=" + q.getValue("a") + " b=" + q.getValue("b")
                + " c=" + q.getValue("c") + " skip=" + q.hasParameter("skip")
                + " set=" + new java.util.TreeSet<>(q.getParameterSet())
                + " first=" + first.getValue("a") + " u=" + first.getValue("u")
                + " reg=" + reg.getValue("k") + "," + reg.hasParameter("z")
                + " unescape=" + q.unescape("a+b%2Fc%zz"));
    }

    /**
     * CursorWindow's hidden sCursorWindowSize, raised by reflection as apps do: a 3 MB blob
     * fits a default window only after the raise.
     */
    private void cursorWindowSize() {
        byte[] blob = new byte[3 * 1024 * 1024];
        String result;
        try {
            java.lang.reflect.Field f =
                    android.database.CursorWindow.class.getDeclaredField("sCursorWindowSize");
            f.setAccessible(true);
            boolean before = fits(blob);
            Object old = f.get(null);
            f.set(null, 100 * 1024 * 1024);
            boolean after = fits(blob);
            f.set(null, old);
            result = "before=" + before + " after=" + after;
        } catch (ReflectiveOperationException e) {
            result = e.toString();
        }
        Log.d(TAG, "cursorWindow " + result);
    }

    private static boolean fits(byte[] blob) {
        android.database.CursorWindow w = new android.database.CursorWindow("t");
        try {
            w.setNumColumns(1);
            return w.allocRow() && w.putBlob(blob, 0, 0);
        } finally {
            w.close();
        }
    }

    private void labels() {
        android.content.pm.PackageManager pm = getPackageManager();
        try {
            android.content.pm.ActivityInfo ai = pm.getActivityInfo(
                    new ComponentName(this, MainActivity.class), 0);
            android.content.pm.PackageItemInfo bare = new android.content.pm.PackageItemInfo();
            bare.packageName = getPackageName();
            Log.d(TAG, "labels app=" + getApplicationInfo().loadLabel(pm)
                    + " activity=" + ai.loadLabel(pm)
                    + " bare=" + bare.loadLabel(pm)
                    + " icon=" + (ai.loadIcon(pm) != null) + ","
                    + (ai.loadUnbadgedIcon(pm) != null)
                    + " logo=" + ai.loadLogo(pm));
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            Log.d(TAG, "labels " + e);
        }
    }

    // ---- preferences, resources, storage ----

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
        aospPreferences();
    }

    /**
     * assets/aosp_prefs.xml is what Android's XmlUtils.writeMapXml (FastXmlSerializer) writes
     * for the values checked here. It reads back, and a rewrite of the same map is byte for
     * byte the same file.
     */
    private void aospPreferences() {
        try {
            byte[] aosp = readAll(getAssets().open("aosp_prefs.xml"));
            File file = new File(new File(getDataDir(), "shared_prefs"), "aosp.xml");
            file.getParentFile().mkdirs();
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                out.write(aosp);
            }
            SharedPreferences p = getSharedPreferences("aosp", MODE_PRIVATE);
            String line = "prefs aosp s=" + p.getString("s", null) + " i=" + p.getInt("i", 0)
                    + " l=" + p.getLong("l", 0) + " f=" + p.getFloat("f", 0)
                    + " b=" + p.getBoolean("b", false) + " empty=[" + p.getString("empty", null)
                    + "] set=" + new TreeSet<>(p.getStringSet("set", null))
                    + " eset=" + p.getStringSet("eset", null)
                    + " mid=" + "a\nb".equals(p.getString("mid\nline", null))
                    + " esc=" + "a<b>&c\"d'e\tf\rg\u0001h \u00e9 \u6f22 \uD83D\uDE00".equals(
                            p.getString("esc<&>\"'", null))
                    + " size=" + p.getAll().size();
            p.edit().putBoolean("b", false).commit();
            p.edit().putBoolean("b", true).commit();
            Log.d(TAG, line + " rewrite=" + Arrays.equals(aosp, readAll(
                    new java.io.FileInputStream(file))));
        } catch (IOException e) {
            Log.d(TAG, "prefs aosp " + e);
        }
    }

    /** Reads and closes {@code in}, in small reads. */
    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4];
            for (int n; (n = s.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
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

    /**
     * Plurals: English one/other; Russian (values-ru) one/few/many by CLDR rules; a language
     * whose category the default bag lacks (Arabic zero/two/few) falls back to other; a
     * missing category without other throws.
     */
    private void plurals() {
        StringBuilder sb = new StringBuilder("plurals");
        Resources res = getResources();
        sb.append(" en=").append(res.getQuantityString(R.plurals.files, 1, 1)).append('|')
                .append(res.getQuantityString(R.plurals.files, 0, 0)).append('|')
                .append(res.getQuantityText(R.plurals.files, 5));
        Resources ru = localized("ru");
        sb.append(" ru=");
        for (int n : new int[] {1, 2, 5, 11, 21, 22, 112}) {
            sb.append(ru.getQuantityString(R.plurals.files, n, n)).append('|');
        }
        Resources ar = localized("ar");
        sb.append(" ar=").append(ar.getQuantityString(R.plurals.files, 0)).append('|')
                .append(ar.getQuantityString(R.plurals.files, 1)).append('|')
                .append(ar.getQuantityString(R.plurals.files, 2));
        sb.append(" one=").append(res.getQuantityString(R.plurals.only_one, 1));
        try {
            res.getQuantityString(R.plurals.only_one, 3);
            sb.append(" missing=found");
        } catch (Resources.NotFoundException e) {
            sb.append(" missing=").append(e.getMessage().replaceAll("0x[0-9a-f]+", "N"));
        }
        Log.d(TAG, sb.toString());
    }

    private Resources localized(String language) {
        android.content.res.Configuration config = new android.content.res.Configuration(
                getResources().getConfiguration());
        config.setLocale(new java.util.Locale(language));
        return createConfigurationContext(config).getResources();
    }

    /**
     * StatFs on the data dir (consistent sizes, a bad path refused), the system feature list
     * (agrees with hasSystemFeature) and persisted URI permissions (accepted, none listed).
     */
    private void statFsAndFeatures() {
        StringBuilder sb = new StringBuilder("statfs");
        android.os.StatFs fs = new android.os.StatFs(getFilesDir().getPath());
        sb.append(" sizes=").append(fs.getTotalBytes() > 0
                && fs.getAvailableBytes() <= fs.getFreeBytes()
                && fs.getFreeBytes() <= fs.getTotalBytes())
                .append(" blocks=").append(fs.getBlockCountLong() * fs.getBlockSizeLong()
                        <= fs.getTotalBytes() && fs.getAvailableBlocksLong() > 0);
        try {
            new android.os.StatFs("/nonexistent/droiduin");
            sb.append(" bad=ok");
        } catch (IllegalArgumentException e) {
            sb.append(" bad=IllegalArgument");
        }
        android.content.pm.PackageManager pm = getPackageManager();
        sb.append(" features=");
        boolean agree = true;
        for (android.content.pm.FeatureInfo f : pm.getSystemAvailableFeatures()) {
            sb.append(f.name.replace("android.hardware.", "")).append(',');
            agree &= pm.hasSystemFeature(f.name);
        }
        android.net.Uri doc = android.net.Uri.parse("content://com.example.docs/document/1");
        getContentResolver().takePersistableUriPermission(doc,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        sb.append(" agree=").append(agree).append(" persisted=")
                .append(getContentResolver().getPersistedUriPermissions().size());
        Log.d(TAG, sb.toString());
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
                    .append(getExternalMediaDirs()[0].equals(new File(
                            Environment.getExternalStorageDirectory(),
                            "Android/media/com.example.content")));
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

    /** Device-protected storage and PackageManager flags. */
    private void protectedStorage() {
        Context device = createDeviceProtectedStorageContext();
        Log.d(TAG, "protected " + device.isDeviceProtectedStorage() + " base="
                + isDeviceProtectedStorage() + " sameDir=" + device.getFilesDir().equals(getFilesDir())
                + " flags=" + PackageManager.PackageInfoFlags.of(5).getValue()
                + "," + PackageManager.ApplicationInfoFlags.of(3).getValue());
    }

    /** Intent.parseIntent from an {@code <intent>} in XML resources. */
    private void parseIntent() {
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

    // ---- assets, raw resources, fonts ----

    private static String text(InputStream in) throws IOException {
        return new String(readAll(in), "UTF-8").trim();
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

    // ---- permissions ----

    /**
     * Runtime permissions with the prefix's default (Allow privately without asking) for
     * camera and contacts, anything not requested denied; the test sets calendar to Don't
     * allow (may ask again), SMS to Don't allow for good, and notifications to Don't allow.
     * The request answers camera and SMS without a dialog.
     */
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
        android.app.NotificationManager nm =
                getSystemService(android.app.NotificationManager.class);
        nm.notify(7, new android.app.Notification.Builder(this, "c")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("x").build());
        Log.d(TAG, "permissions calendar=" + checkSelfPermission("android.permission.READ_CALENDAR")
                + "," + shouldShowRequestPermissionRationale("android.permission.READ_CALENDAR")
                + " sms=" + checkSelfPermission("android.permission.READ_SMS")
                + "," + shouldShowRequestPermissionRationale("android.permission.READ_SMS")
                + " notifications=" + checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                + "," + nm.areNotificationsEnabled() + " posted=" + nm.getActiveNotifications().length);
        requestPermissions(new String[] {"android.permission.CAMERA",
                "android.permission.RECORD_AUDIO", "android.permission.READ_SMS"}, 42);
        Log.d(TAG, "permissions requested");
    }

    /** Posted on the main thread after onCreate; the broadcasts follow. */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        boolean main = Looper.myLooper() == Looper.getMainLooper();
        Log.d(TAG, "permissions result " + requestCode + " " + Arrays.toString(permissions)
                + " " + Arrays.toString(grantResults) + " onMain=" + main);
        broadcasts();
    }

    // ---- intents ----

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

    // ---- content providers ----

    /**
     * Answers {@code vnd.content/item} for every URI (Intent.resolveType through it); a query
     * answers with the URI's last segment, an insert with the URI plus the value of "v", a call
     * with its method and argument ({@link ProviderHook}).
     */
    public static final class Types extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public String getType(Uri uri) {
            return "vnd.content/item";
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] args,
                String sortOrder) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(
                    new String[] {"segment"});
            c.addRow(new Object[] {uri.getLastPathSegment()});
            return c;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return uri.buildUpon().appendPath(values.getAsString("v")).build();
        }

        @Override
        public Bundle call(String method, String arg, Bundle extras) {
            Bundle answer = new Bundle();
            answer.putString("answer", method + ":" + arg);
            return answer;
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

    /** The app's recent search suggestions, as SearchView suggests them. */
    public static final class Recent extends SearchRecentSuggestionsProvider {
        public Recent() {
            setupSuggestions("com.example.content.recent", DATABASE_MODE_QUERIES);
        }
    }

    /** SearchRecentSuggestions: a query saved (in the background), suggested, cleared. */
    private void recentSuggestions() {
        SearchRecentSuggestions recent = new SearchRecentSuggestions(this,
                "com.example.content.recent", SearchRecentSuggestionsProvider.DATABASE_MODE_QUERIES);
        recent.saveRecentQuery("lofi beats", null);
        Uri suggest = Uri.parse("content://com.example.content.recent/search_suggest_query");
        String text = null;
        for (int i = 0; i < 100 && text == null; i++) {
            try (Cursor c = getContentResolver().query(suggest, null, null,
                    new String[] {"lofi"}, null)) {
                if (c.moveToFirst()) {
                    text = c.getString(c.getColumnIndexOrThrow("suggest_text_1"));
                }
            }
            if (text == null) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        recent.clearHistory();
        int left = -1;
        try (Cursor c = getContentResolver().query(suggest, null, null, new String[] {""}, null)) {
            left = c.getCount();
        }
        Log.d(TAG, "recentSuggestions suggested=" + text + " cleared=" + (left == 0));
    }

    /** Intent.resolveType through the app's provider. */
    private void resolveType() {
        Uri content = Uri.parse("content://com.example.content.types/7");
        Log.d(TAG, "type content=" + new Intent(Intent.ACTION_VIEW, content)
                .resolveType(getContentResolver())
                + " explicit=" + new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(content, "text/plain").resolveType(this)
                + " file=" + new Intent(Intent.ACTION_VIEW, Uri.parse("file:///x.txt"))
                        .resolveType(this)
                + " ifNeeded=" + new Intent(Intent.ACTION_VIEW, content)
                        .resolveTypeIfNeeded(getContentResolver())
                + "," + new Intent(Intent.ACTION_VIEW, content).setClass(this, MainActivity.class)
                        .resolveTypeIfNeeded(getContentResolver()));
    }

    /** {@code <count>,<has column>} of a default-projection query. */
    private static String empty(ContentResolver cr, Uri uri, String column) {
        try (Cursor c = cr.query(uri, null, null, null, null)) {
            // No provider (Calendar Storage for an APK run without an install).
            return c == null ? "null" : c.getCount() + "," + (c.getColumnIndex(column) >= 0);
        } catch (SecurityException e) {
            return "SecurityException";
        }
    }

    /**
     * Android's built-in providers: contract URIs, empty cursors (default and requested
     * projections), contract MIME types, writes dropped, files never found; its empty
     * contacts it may read (allowed privately: a store of its own). The test denies the
     * calendar, and no app is allowed the calendar, contacts or call log, so no Calendar or
     * Contacts Storage is installed: no calendar or call log provider at all.
     */
    private void systemProviders() {
        ContentResolver cr = getContentResolver();
        Uri[] contract = {ContactsContract.AUTHORITY_URI, ContactsContract.Contacts.CONTENT_URI,
                ContactsContract.Contacts.CONTENT_FILTER_URI, ContactsContract.RawContacts.CONTENT_URI,
                ContactsContract.Data.CONTENT_URI, ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_URI,
                ContactsContract.Groups.CONTENT_URI, ContactsContract.Profile.CONTENT_URI,
                CallLog.CONTENT_URI, CallLog.Calls.CONTENT_URI, CallLog.Calls.CONTENT_FILTER_URI,
                MediaStore.AUTHORITY_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.Images.Media.INTERNAL_CONTENT_URI, UserDictionary.Words.CONTENT_URI,
                CalendarContract.CONTENT_URI, CalendarContract.Events.CONTENT_URI,
                CalendarContract.Calendars.CONTENT_URI, CalendarContract.Instances.CONTENT_URI,
                BlockedNumberContract.BlockedNumbers.CONTENT_URI, Telephony.Sms.CONTENT_URI,
                Telephony.Sms.Inbox.CONTENT_URI, Telephony.Mms.CONTENT_URI,
                Telephony.Threads.CONTENT_URI};
        int unset = 0;
        for (Uri u : contract) {
            unset += u == null ? 1 : 0;
        }
        Log.d(TAG, "providers uris unset=" + unset + " " + ContactsContract.Contacts.CONTENT_URI
                + " " + ContactsContract.CommonDataKinds.Phone.CONTENT_URI + " "
                + CallLog.Calls.CONTENT_URI_WITH_VOICEMAIL + " "
                + MediaStore.Images.Media.EXTERNAL_CONTENT_URI + " "
                + MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL, 3) + " "
                + MediaStore.Audio.Playlists.Members.getContentUri("external", 2) + " "
                + MediaStore.getVolumeName(MediaStore.Video.Media.INTERNAL_CONTENT_URI) + " "
                + CalendarContract.Instances.CONTENT_URI + " " + Telephony.Sms.Inbox.CONTENT_URI
                + " " + ContactsContract.Contacts.getLookupUri(4, "key"));

        Uri lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode("+1 555"));
        Log.d(TAG, "providers query contacts="
                + empty(cr, ContactsContract.Contacts.CONTENT_URI,
                        ContactsContract.Contacts.DISPLAY_NAME)
                + " phones=" + empty(cr, ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        ContactsContract.CommonDataKinds.Phone.NUMBER)
                + " lookup=" + empty(cr, lookup, ContactsContract.PhoneLookup.NUMBER)
                + " calls=" + empty(cr, CallLog.Calls.CONTENT_URI, CallLog.Calls.NUMBER)
                + " images=" + empty(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        MediaStore.Images.Media.DISPLAY_NAME)
                + " words=" + empty(cr, UserDictionary.Words.CONTENT_URI, UserDictionary.Words.WORD)
                + " events=" + empty(cr, CalendarContract.Events.CONTENT_URI,
                        CalendarContract.Events.TITLE)
                + " blocked=" + empty(cr, BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                        BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER)
                + " sms=" + empty(cr, Telephony.Sms.Inbox.CONTENT_URI, Telephony.Sms.BODY));

        String projected;
        try (Cursor c = cr.query(UserDictionary.Words.CONTENT_URI, new String[] {
                UserDictionary.Words._ID, UserDictionary.Words.WORD, "custom"},
                UserDictionary.Words.FREQUENCY + "=?", new String[] {"1"},
                UserDictionary.Words.DEFAULT_SORT_ORDER)) {
            projected = Arrays.toString(c.getColumnNames()) + " first=" + c.moveToFirst();
        }
        String missing;
        try {
            cr.openInputStream(ContentUris.withAppendedId(
                    ContactsContract.DisplayPhoto.CONTENT_URI, 1));
            missing = "opened";
        } catch (FileNotFoundException e) {
            missing = "FileNotFound";
        }
        ContentValues values = new ContentValues();
        values.put(CallLog.Calls.NUMBER, "123");
        Log.d(TAG, "providers projection=" + projected
                + " types=" + cr.getType(ContactsContract.Contacts.CONTENT_URI) + ","
                + cr.getType(ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, 5))
                + "," + cr.getType(ContentUris.withAppendedId(CallLog.Calls.CONTENT_URI, 2)) + ","
                + cr.getType(ContactsContract.CommonDataKinds.Phone.CONTENT_URI) + ","
                + cr.getType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI) + ","
                + cr.getType(Telephony.Sms.CONTENT_URI) + ","
                + cr.getType(CalendarContract.Events.CONTENT_URI)
                + " insert=" + cr.insert(Telephony.Sms.CONTENT_URI, values)
                + " update=" + cr.update(UserDictionary.Words.CONTENT_URI, values, null, null)
                + " delete=" + cr.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, null)
                + " bulk=" + cr.bulkInsert(UserDictionary.Words.CONTENT_URI,
                        new ContentValues[] {values})
                + " file=" + missing + " unknown=" + cr.query(Uri.parse("content://nope/x"),
                        null, null, null, null)
                + " blockedOk=" + BlockedNumberContract.canCurrentUserBlockNumbers(this));
    }

    /** DocumentsContract's pure URI helpers. */
    private void documents() {
        Uri doc = DocumentsContract.buildDocumentUri("com.x.docs", "root:a b");
        Uri tree = DocumentsContract.buildTreeDocumentUri("com.x.docs", "root:");
        Uri inTree = DocumentsContract.buildDocumentUriUsingTree(tree, "root:c");
        Uri search = DocumentsContract.buildSearchDocumentsUri("com.x.docs", "r", "q x");
        String bad;
        try {
            DocumentsContract.getDocumentId(tree);
            bad = "accepted";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        Log.d(TAG, "documents doc=" + doc + " id=" + DocumentsContract.getDocumentId(doc)
                + " tree=" + inTree + " treeId=" + DocumentsContract.getTreeDocumentId(inTree)
                + "," + DocumentsContract.getDocumentId(inTree) + " isTree="
                + DocumentsContract.isTreeUri(inTree) + "," + DocumentsContract.isTreeUri(doc)
                + " children=" + DocumentsContract.buildChildDocumentsUri("com.x.docs", "d")
                + " search=" + DocumentsContract.getSearchDocumentsQuery(search)
                + " root=" + DocumentsContract.getRootId(DocumentsContract.buildRootUri("a", "r"))
                + " isDocument=" + DocumentsContract.isDocumentUri(this, doc) + " bad=" + bad);
    }

    // ---- broadcasts ----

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
                // Both ordered broadcasts end with their result receiver; under load that can
                // take longer than the delay, so wait for both.
                if (sResults < 2) {
                    mHandler.postDelayed(this, 10);
                    return;
                }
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
