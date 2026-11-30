package android.content.pm;

import java.util.ArrayList;
import java.util.List;

/**
 * The app's shortcuts: dynamic shortcuts can be set, added, updated, removed and listed (with
 * AOSP's mandatory fields and per-activity limit), and shortcuts disabled and enabled again.
 * The desktop shows them as actions of the app's desktop entry: the dynamic ones and the
 * disabled ids persist in {@code <data dir>/.droiduin_shortcuts} (one record per line,
 * tab-separated, {@code \\}, tab and newline escaped: {@code dynamic <id> <short label>
 * <intent options>...} as {@link droiduin.app.Launcher#intentArgs} writes them, and
 * {@code disabled <id>}), and each change runs {@code droiduin desktop-entry <package>}, which
 * rewrites the entry with them and the manifest's static shortcuts. Only the last intent of a
 * shortcut is kept, with its string, int, long and boolean extras; icons of dynamic
 * shortcuts are not shown. Usage reports are dropped.
 *
 * <p>Pinning ({@link #requestPinShortcut}) is Android's launcher flow with Droiduin as the
 * launcher: the shortcut is stored as a {@code pinned <id> <short label> <intent options>...}
 * record, its icon staged for the desktop ({@link droiduin.app.PinnedShortcuts}), and the
 * user asked in Droiduin's dialog outside the app; on Add it becomes an entry of its own in
 * the app menu and the result intent is sent, on Cancel nothing happens. A pinned shortcut
 * stays pinned until the user removes it (the hub) or the app is uninstalled: updating it
 * changes its entry's label and icon, disabling it hides the entry. Pinned ids are the
 * desktop's ({@link droiduin.app.PinnedShortcuts#pinned}); records of others are kept for
 * requests in flight.
 */
public class ShortcutManager {
    public static final int FLAG_MATCH_CACHED = 8;
    public static final int FLAG_MATCH_DYNAMIC = 2;
    public static final int FLAG_MATCH_MANIFEST = 1;
    public static final int FLAG_MATCH_PINNED = 4;

    /** AOSP {@code ShortcutService.DEFAULT_MAX_SHORTCUTS_PER_ACTIVITY}. */
    private static final int MAX_SHORTCUTS_PER_ACTIVITY = 15;
    /** AOSP {@code ShortcutService.DEFAULT_MAX_ICON_DIMENSION_DP}. */
    private static final int MAX_ICON_DIMENSION_DP = 96;

    private static ShortcutManager sInstance;

    /** Desktop entry rewrites run one at a time (each reads the store when it runs). */
    private static final Object DESKTOP_ENTRY_LOCK = new Object();

    /** Dynamic shortcuts in publish order; guarded by {@code this}. */
    private final ArrayList<ShortcutInfo> mDynamic = new ArrayList<>();
    /** Shortcuts the app asked to pin, as last asked or updated; guarded by {@code this}. */
    private final ArrayList<ShortcutInfo> mPinned = new ArrayList<>();
    /** Disabled shortcut ids; guarded by {@code this}. */
    private final java.util.LinkedHashSet<String> mDisabled = new java.util.LinkedHashSet<>();
    private final android.content.Context mContext;
    private final float mDensity;
    private final String mPackageName;
    private final java.io.File mStore;
    /** The store's text as last read or written; guarded by {@code this}. */
    private String mStored = "";

    ShortcutManager(android.content.Context context) {
        mContext = context;
        mDensity = context.getResources().getDisplayMetrics().density;
        mPackageName = context.getPackageName();
        mStore = new java.io.File(context.getDataDir(), ".droiduin_shortcuts");
        load(context);
    }

    /** The process-wide manager (the {@code shortcut} system service). */
    @droiduin.Internal
    public static synchronized ShortcutManager get(android.content.Context context) {
        if (sInstance == null) {
            sInstance = new ShortcutManager(context.getApplicationContext());
        }
        return sInstance;
    }

    public synchronized boolean addDynamicShortcuts(List<ShortcutInfo> shortcutInfoList) {
        checkAll(shortcutInfoList);
        int added = 0;
        for (ShortcutInfo s : shortcutInfoList) {
            if (indexOf(s.getId()) < 0) {
                added++;
            }
        }
        checkCount(mDynamic.size() + added);
        final long now = System.currentTimeMillis();
        for (ShortcutInfo s : shortcutInfoList) {
            final int at = indexOf(s.getId());
            if (at >= 0) {
                mDynamic.set(at, s.asDynamic(now));
            } else {
                mDynamic.add(s.asDynamic(now));
            }
        }
        persist();
        return true;
    }

    /** AOSP's intent for a {@code CREATE_SHORTCUT} activity's result: the pin request. */
    public synchronized android.content.Intent createShortcutResultIntent(
            android.content.pm.ShortcutInfo shortcut) {
        java.util.Objects.requireNonNull(shortcut, "shortcut");
        ShortcutInfo full = complete(shortcut);
        full.enforceMandatoryFields();
        return new android.content.Intent().putExtra(LauncherApps.EXTRA_PIN_ITEM_REQUEST,
                new LauncherApps.PinItemRequest(full));
    }
    /** AOSP: disabled shortcuts leave the dynamic set; manifest ones leave the desktop. */
    public synchronized void disableShortcuts(List<String> shortcutIds) {
        mDisabled.addAll(shortcutIds);
        removeDynamicShortcuts(shortcutIds);
    }

    public void disableShortcuts(List<String> shortcutIds, CharSequence disabledMessage) {
        disableShortcuts(shortcutIds);
    }

    /** Shows disabled manifest shortcuts again. */
    public synchronized void enableShortcuts(List<String> shortcutIds) {
        mDisabled.removeAll(shortcutIds);
        persist();
    }

    public synchronized List<ShortcutInfo> getDynamicShortcuts() {
        return new ArrayList<>(mDynamic);
    }

    public int getIconMaxHeight() {
        return Math.round(MAX_ICON_DIMENSION_DP * mDensity);
    }

    public int getIconMaxWidth() {
        return Math.round(MAX_ICON_DIMENSION_DP * mDensity);
    }

    public List<ShortcutInfo> getManifestShortcuts() {
        return new ArrayList<>();
    }

    public int getMaxShortcutCountPerActivity() {
        return MAX_SHORTCUTS_PER_ACTIVITY;
    }

    public List<ShortcutInfo> getPinnedShortcuts() {
        java.util.Set<String> ids = droiduin.app.PinnedShortcuts.pinned();
        synchronized (this) {
            ArrayList<ShortcutInfo> out = new ArrayList<>();
            for (ShortcutInfo s : mPinned) {
                if (ids.contains(s.getId())) {
                    out.add(s.withState(indexOf(s.getId()) >= 0, true,
                            !mDisabled.contains(s.getId())));
                }
            }
            return out;
        }
    }

    public List<ShortcutInfo> getShortcuts(int matchFlags) {
        List<ShortcutInfo> pinned = (matchFlags & FLAG_MATCH_PINNED) != 0 ? getPinnedShortcuts()
                : new ArrayList<ShortcutInfo>();
        synchronized (this) {
            ArrayList<ShortcutInfo> out = new ArrayList<>();
            if ((matchFlags & FLAG_MATCH_DYNAMIC) != 0) {
                out.addAll(mDynamic);
            }
            for (ShortcutInfo s : pinned) {
                if (indexOf(s.getId()) < 0 || (matchFlags & FLAG_MATCH_DYNAMIC) == 0) {
                    out.add(s);
                }
            }
            return out;
        }
    }

    public boolean isRateLimitingActive() {
        return false;
    }

    /** Droiduin's dialog is the launcher that pins shortcuts (to the app menu). */
    public boolean isRequestPinShortcutSupported() {
        return true;
    }

    /** Adds or replaces {@code shortcut}, dropping the lowest-ranked one when full. */
    public synchronized void pushDynamicShortcut(ShortcutInfo shortcut) {
        shortcut.enforceMandatoryFields();
        final int at = indexOf(shortcut.getId());
        if (at >= 0) {
            mDynamic.remove(at);
        } else if (mDynamic.size() >= MAX_SHORTCUTS_PER_ACTIVITY) {
            int last = 0;
            for (int i = 1; i < mDynamic.size(); i++) {
                if (mDynamic.get(i).getRank() >= mDynamic.get(last).getRank()) {
                    last = i;
                }
            }
            mDynamic.remove(last);
        }
        mDynamic.add(shortcut.asDynamic(System.currentTimeMillis()));
        persist();
    }

    public synchronized void removeAllDynamicShortcuts() {
        mDynamic.clear();
        persist();
    }

    public synchronized void removeDynamicShortcuts(List<String> shortcutIds) {
        for (String id : shortcutIds) {
            final int at = indexOf(id);
            if (at >= 0) {
                mDynamic.remove(at);
            }
        }
        persist();
    }

    /** Long-lived shortcuts are kept only as dynamic ones here. */
    public void removeLongLivedShortcuts(List<String> shortcutIds) {
        removeDynamicShortcuts(shortcutIds);
    }

    public void reportShortcutUsed(String shortcutId) {
        // No launcher ranks shortcuts by use.
    }

    /**
     * Asks the user to add {@code shortcut} to the app menu, in the background; on Add sends
     * {@code resultIntent} (AOSP {@code ShortcutRequestPinProcessor}: at once when it is pinned
     * already). Fields it lacks come from the app's shortcut of the same id, as AOSP's. The
     * dialog stands in for the launcher's confirmation, a dialog activity over the app
     * ({@link droiduin.app.ActivityTask#startOutside}): the resumed Activity pauses until the
     * user answers.
     */
    public boolean requestPinShortcut(ShortcutInfo shortcut,
            final android.content.IntentSender resultIntent) {
        java.util.Objects.requireNonNull(shortcut, "shortcut");
        final ShortcutInfo pin;
        synchronized (this) {
            if (mDisabled.contains(shortcut.getId())) {
                throw new IllegalArgumentException(
                        "Shortcut ID=" + shortcut.getId() + " already exists but disabled.");
            }
            pin = complete(shortcut);
            pin.enforceMandatoryFields();
            setPinned(pin);
            persist();
        }
        final droiduin.app.ActivityTask.Outside confirm =
                droiduin.app.ActivityTask.startOutside(null, -1, false);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                droiduin.app.PinnedShortcuts.stageIcons(mContext, pin, mContext.getDataDir());
                boolean pinned = droiduin.app.PinnedShortcuts.request(pin.getId());
                confirm.finish(android.app.Activity.RESULT_CANCELED, null);
                if (!pinned) {
                    android.util.Log.i("ShortcutManager", "Shortcut " + pin.getId()
                            + " not pinned");
                    return;
                }
                android.util.Log.i("ShortcutManager", "Shortcut " + pin.getId() + " pinned");
                if (resultIntent == null) {
                    return;
                }
                try {
                    resultIntent.sendIntent(mContext, 0, null, null, null);
                } catch (android.content.IntentSender.SendIntentException e) {
                    android.util.Log.w("ShortcutManager", "Pin result not sent: " + e);
                }
            }
        }, "PinShortcut");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** {@code shortcut} with the fields it lacks from the app's shortcut of the same id. */
    private ShortcutInfo complete(ShortcutInfo shortcut) {
        int at = indexOf(shortcut.getId());
        ShortcutInfo known = at >= 0 ? mDynamic.get(at) : pinnedRecord(shortcut.getId());
        return known != null ? known.updatedWith(shortcut, System.currentTimeMillis())
                : shortcut;
    }

    private ShortcutInfo pinnedRecord(String id) {
        for (ShortcutInfo s : mPinned) {
            if (s.getId().equals(id)) {
                return s;
            }
        }
        return null;
    }

    private void setPinned(ShortcutInfo s) {
        for (int i = 0; i < mPinned.size(); i++) {
            if (mPinned.get(i).getId().equals(s.getId())) {
                mPinned.set(i, s);
                return;
            }
        }
        mPinned.add(s);
    }

    public synchronized boolean setDynamicShortcuts(List<ShortcutInfo> shortcutInfoList) {
        checkAll(shortcutInfoList);
        checkCount(shortcutInfoList.size());
        final long now = System.currentTimeMillis();
        mDynamic.clear();
        for (ShortcutInfo s : shortcutInfoList) {
            final int at = indexOf(s.getId());
            if (at >= 0) {
                mDynamic.remove(at);
            }
            mDynamic.add(s.asDynamic(now));
        }
        persist();
        return true;
    }

    /**
     * Replaces the dynamic shortcuts with the same ids, and updates the pinned ones with the
     * fields given (their entries' labels, and icons once drawn); others are ignored.
     */
    public synchronized boolean updateShortcuts(List<ShortcutInfo> shortcutInfoList) {
        final long now = System.currentTimeMillis();
        final ArrayList<ShortcutInfo> newIcons = new ArrayList<>();
        for (ShortcutInfo s : shortcutInfoList) {
            final int at = indexOf(s.getId());
            if (at >= 0) {
                mDynamic.set(at, s.asDynamic(now));
            }
            ShortcutInfo pinned = pinnedRecord(s.getId());
            if (pinned != null) {
                setPinned(pinned.updatedWith(s, now));
                if (s.getIcon() != null) {
                    newIcons.add(pinnedRecord(s.getId()));
                }
            }
        }
        persist();
        if (!newIcons.isEmpty()) {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    for (ShortcutInfo s : newIcons) {
                        droiduin.app.PinnedShortcuts.stageIcons(mContext, s,
                                mContext.getDataDir());
                    }
                    rewriteDesktopEntry();
                }
            }, "ShortcutIcons");
            t.setDaemon(true);
            t.start();
        }
        return true;
    }

    /** Reads the store a previous run of the app left. */
    private void load(android.content.Context context) {
        try {
            mStored = new String(java.nio.file.Files.readAllBytes(mStore.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return; // none yet
        }
        for (String line : mStored.split("\n")) {
            String[] f = line.split("\t", -1);
            for (int i = 0; i < f.length; i++) {
                f[i] = unescape(f[i]);
            }
            if (f.length >= 3 && f[0].equals("dynamic")) {
                android.content.Intent intent = droiduin.app.Launcher.parseIntent(mPackageName,
                        f, 3);
                mDynamic.add(new ShortcutInfo.Builder(context, f[1]).setShortLabel(f[2])
                        .setIntent(intent).build().asDynamic(0));
            } else if (f.length >= 3 && f[0].equals("pinned")) {
                android.content.Intent intent = droiduin.app.Launcher.parseIntent(mPackageName,
                        f, 3);
                mPinned.add(new ShortcutInfo.Builder(context, f[1]).setShortLabel(f[2])
                        .setIntent(intent).build());
            } else if (f.length == 2 && f[0].equals("disabled")) {
                mDisabled.add(f[1]);
            }
        }
    }

    /** Writes the store if it changed and has the desktop entry rewritten. */
    private void persist() {
        StringBuilder out = new StringBuilder();
        for (ShortcutInfo s : mDynamic) {
            out.append("dynamic\t").append(escape(s.getId())).append('\t')
                    .append(escape(String.valueOf(s.getShortLabel())));
            for (String arg : droiduin.app.Launcher.intentArgs(s.getIntent(), mPackageName)) {
                out.append('\t').append(escape(arg));
            }
            out.append('\n');
        }
        for (ShortcutInfo s : mPinned) {
            out.append("pinned\t").append(escape(s.getId())).append('\t')
                    .append(escape(String.valueOf(s.getShortLabel())));
            for (String arg : droiduin.app.Launcher.intentArgs(s.getIntent(), mPackageName)) {
                out.append('\t').append(escape(arg));
            }
            out.append('\n');
        }
        for (String id : mDisabled) {
            out.append("disabled\t").append(escape(id)).append('\n');
        }
        String text = out.toString();
        if (text.equals(mStored)) {
            return;
        }
        try {
            java.io.File tmp = new java.io.File(mStore.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(),
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Files.move(tmp.toPath(), mStore.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            mStored = text;
        } catch (java.io.IOException e) {
            android.util.Log.w("ShortcutManager", "Shortcuts not stored: " + e);
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                rewriteDesktopEntry();
            }
        }, "ShortcutsDesktopEntry");
        t.setDaemon(true);
        t.start();
    }

    /** Runs {@code droiduin desktop-entry} (this process's binary): the store changed. */
    private void rewriteDesktopEntry() {
        synchronized (DESKTOP_ENTRY_LOCK) {
            try {
                String exe = droiduin.runtime.ProcessLauncher.droiduin();
                Process p = new ProcessBuilder(exe, "desktop-entry", mPackageName)
                        .inheritIO().start();
                if (p.waitFor() != 0) {
                    android.util.Log.w("ShortcutManager", "desktop-entry exited " + p.exitValue());
                }
            } catch (java.io.IOException | InterruptedException e) {
                android.util.Log.w("ShortcutManager", "Desktop entry not updated: " + e);
            }
        }
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    private static String unescape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                out.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private int indexOf(String id) {
        for (int i = 0; i < mDynamic.size(); i++) {
            if (mDynamic.get(i).getId().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    private static void checkAll(List<ShortcutInfo> shortcuts) {
        for (ShortcutInfo s : shortcuts) {
            s.enforceMandatoryFields();
        }
    }

    private static void checkCount(int count) {
        if (count > MAX_SHORTCUTS_PER_ACTIVITY) {
            throw new IllegalArgumentException("Max number of dynamic shortcuts exceeded");
        }
    }
}
