package com.example.system;

import android.app.Activity;
import android.app.Fragment;
import android.app.SearchManager;
import android.app.SearchableInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.media.session.MediaSession;
import android.os.Bundle;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.util.AttributeSet;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/**
 * App core members: navigation sound constants, searchable meta-data, a ResourcesLoader table
 * (Material Components' pattern: a memfd), Activity members (media controller, docking,
 * accessibility event, key events), package answers and a {@code <fragment>} layout tag.
 */
final class AppCore {
    private AppCore() {}

    static void log(Activity a) throws Exception {
        String bad;
        try {
            SoundEffectConstants.getContantForFocusDirection(0);
            bad = "none";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        Log.d(MainActivity.TAG, "appCore sounds="
                + SoundEffectConstants.getContantForFocusDirection(View.FOCUS_RIGHT) + ","
                + SoundEffectConstants.getContantForFocusDirection(View.FOCUS_FORWARD) + ","
                + SoundEffectConstants.getContantForFocusDirection(View.FOCUS_UP) + ","
                + SoundEffectConstants.getConstantForFocusDirection(View.FOCUS_RIGHT, true) + ","
                + SoundEffectConstants.getConstantForFocusDirection(View.FOCUS_BACKWARD, true)
                + " bad=" + bad);
        search(a);
        loader(a);
        activity(a);
        packages(a);
        fragmentTag(a);
    }

    private static void search(Activity a) {
        SearchManager sm = a.getSystemService(SearchManager.class);
        SearchableInfo si = sm.getSearchableInfo(new ComponentName(a, MainActivity.class));
        Parcel p = Parcel.obtain();
        si.writeToParcel(p, 0);
        p.setDataPosition(0);
        SearchableInfo back = SearchableInfo.CREATOR.createFromParcel(p);
        p.recycle();
        Log.d(MainActivity.TAG, "appCore search hint=" + a.getString(si.getHintId())
                + " activity=" + si.getSearchActivity().getShortClassName()
                + " input=" + si.getInputType() + " ime=" + si.getImeOptions()
                + " rewrite=" + si.shouldRewriteQueryFromText() + ","
                + si.shouldRewriteQueryFromData() + " voice=" + si.getVoiceSearchEnabled()
                + "," + si.getVoiceSearchLaunchRecognizer() + ","
                + si.getVoiceSearchLaunchWebSearch() + "," + si.getVoiceMaxResults()
                + " suggest=" + si.getSuggestAuthority() + "," + si.getSuggestPackage() + ","
                + si.getSuggestSelection() + "," + si.getSuggestThreshold() + ","
                + si.getSuggestPath() + " parcel=" + (back.getHintId() == si.getHintId())
                + "," + back.getSuggestAuthority() + " redirect="
                + sm.getSearchableInfo(new ComponentName(a, Redirect.class)).getSearchActivity()
                        .getShortClassName()
                + " none=" + sm.getSearchableInfo(new ComponentName(a, Plain.class)));
    }

    private static void loader(Activity a) throws Exception {
        Resources res = a.getResources();
        int id = res.getIdentifier("probe", "color", a.getPackageName());
        int before = res.getColor(id, null);
        byte[] table;
        try (InputStream in = a.getAssets().open("loader.arsc")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            table = out.toByteArray();
        }
        FileDescriptor memfd = Os.memfd_create("temp.arsc", 0);
        ResourcesProvider provider;
        try (FileOutputStream w = new FileOutputStream(memfd)) {
            w.write(table);
            try (ParcelFileDescriptor pfd = ParcelFileDescriptor.dup(memfd)) {
                provider = ResourcesProvider.loadFromTable(pfd, null);
            }
        }
        ResourcesLoader loader = new ResourcesLoader();
        loader.addProvider(provider);
        res.addLoaders(loader);
        res.addLoaders(loader);
        int added = res.getColor(id, null);
        String inUse;
        try {
            provider.close();
            inUse = "closed";
        } catch (IllegalStateException e) {
            inUse = "IllegalState";
        }
        loader.removeProvider(provider);
        int emptied = res.getColor(id, null);
        loader.addProvider(provider);
        int refilled = res.getColor(id, null);
        res.removeLoaders(loader);
        int removed = res.getColor(id, null);
        loader.clearProviders();
        provider.close();
        Log.d(MainActivity.TAG, "appCore loader before=" + Integer.toHexString(before)
                + " added=" + Integer.toHexString(added) + " close=" + inUse
                + " emptied=" + Integer.toHexString(emptied)
                + " refilled=" + Integer.toHexString(refilled)
                + " removed=" + Integer.toHexString(removed)
                + " providers=" + loader.getProviders().size());
    }

    private static void activity(Activity a) {
        MediaSession session = new MediaSession(a, "core");
        android.media.session.MediaController controller = session.getController();
        a.setMediaController(controller);
        boolean media = a.getMediaController() == controller;
        a.setMediaController(null);
        session.release();
        boolean dock = a.shouldDockBigOverlays();
        a.setShouldDockBigOverlays(false);
        boolean docked = a.shouldDockBigOverlays();
        a.setShouldDockBigOverlays(true);
        AccessibilityEvent e = new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        boolean populated = a.dispatchPopulateAccessibilityEvent(e);
        a.takeKeyEvents(true);
        Log.d(MainActivity.TAG, "appCore activity media=" + media + " dock=" + dock + ","
                + docked + " a11y=" + populated + "," + e.getClassName() + ","
                + e.getPackageName() + "," + e.getText());
    }

    private static void packages(Activity a) {
        PackageManager pm = a.getPackageManager();
        String missing;
        try {
            pm.isPackageSuspended("com.example.missing");
            missing = "found";
        } catch (PackageManager.NameNotFoundException e) {
            missing = "NameNotFound";
        }
        int target;
        try {
            target = pm.getTargetSdkVersion(a.getPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            target = -1;
        }
        Log.d(MainActivity.TAG, "appCore packages target=" + target + " suspended="
                + pm.isPackageSuspended() + "," + missing + " archive="
                + pm.getPackageArchiveInfo(a.getPackageCodePath(), 0).packageName
                + " autoRevoke=" + pm.isAutoRevokeWhitelisted());
    }

    private static void fragmentTag(Activity a) {
        int layout = a.getResources().getIdentifier("fragment_tag", "layout",
                a.getPackageName());
        ViewGroup root = (ViewGroup) a.getLayoutInflater().inflate(layout, null);
        Fragment f = a.getFragmentManager().findFragmentByTag("inflated");
        View child = root.getChildAt(0);
        Log.d(MainActivity.TAG, "appCore fragmentTag found=" + (f instanceof TagFragment)
                + " inflated=" + (f instanceof TagFragment && ((TagFragment) f).inflated)
                + " view=" + ((TextView) child).getText() + " tag=" + child.getTag()
                + " same=" + (f != null && f.getView() == child));
    }

    /** Created by the {@code <fragment>} tag of layout/fragment_tag. */
    public static class TagFragment extends Fragment {
        boolean inflated;

        @Override
        public void onInflate(Context context, AttributeSet attrs, Bundle savedInstanceState) {
            super.onInflate(context, attrs, savedInstanceState);
            inflated = attrs != null;
        }

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
            TextView t = new TextView(inflater.getContext());
            t.setText("tagged");
            return t;
        }
    }

    /** Searchable through android.app.default_searchable (MainActivity's meta-data). */
    public static class Redirect extends Activity {
    }

    /** Neither searchable nor redirecting. */
    public static class Plain extends Activity {
    }
}
