package android.content.pm;

import java.util.ArrayList;
import java.util.List;

/**
 * The app's shortcuts, in memory for the life of the process: dynamic shortcuts can be set,
 * added, updated, removed and listed (with AOSP's mandatory fields and per-activity limit).
 * There is no launcher to show them, so nothing is pinned or declared in the manifest, pin
 * requests are unsupported and usage reports are dropped.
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

    /** Dynamic shortcuts in publish order; guarded by {@code this}. */
    private final ArrayList<ShortcutInfo> mDynamic = new ArrayList<>();
    private final float mDensity;

    ShortcutManager(android.content.Context context) {
        mDensity = context.getResources().getDisplayMetrics().density;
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
        return true;
    }

    public android.content.Intent createShortcutResultIntent(android.content.pm.ShortcutInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutManager#createShortcutResultIntent(android.content.pm.ShortcutInfo)");
    }
    public void disableShortcuts(java.util.List<java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutManager#disableShortcuts(java.util.List)");
    }
    public void disableShortcuts(java.util.List<java.lang.String> p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutManager#disableShortcuts(java.util.List,java.lang.CharSequence)");
    }
    public void enableShortcuts(java.util.List<java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutManager#enableShortcuts(java.util.List)");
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
        return new ArrayList<>();
    }

    public synchronized List<ShortcutInfo> getShortcuts(int matchFlags) {
        return (matchFlags & FLAG_MATCH_DYNAMIC) != 0 ? new ArrayList<>(mDynamic)
                : new ArrayList<>();
    }

    public boolean isRateLimitingActive() {
        return false;
    }

    public boolean isRequestPinShortcutSupported() {
        return false;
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
    }

    public synchronized void removeAllDynamicShortcuts() {
        mDynamic.clear();
    }

    public synchronized void removeDynamicShortcuts(List<String> shortcutIds) {
        for (String id : shortcutIds) {
            final int at = indexOf(id);
            if (at >= 0) {
                mDynamic.remove(at);
            }
        }
    }

    /** Long-lived shortcuts are kept only as dynamic ones here. */
    public void removeLongLivedShortcuts(List<String> shortcutIds) {
        removeDynamicShortcuts(shortcutIds);
    }

    public void reportShortcutUsed(String shortcutId) {
        // No launcher ranks shortcuts by use.
    }

    public boolean requestPinShortcut(ShortcutInfo shortcut,
            android.content.IntentSender resultIntent) {
        return false;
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
        return true;
    }

    /** Replaces the dynamic shortcuts with the same ids; others are ignored. */
    public synchronized boolean updateShortcuts(List<ShortcutInfo> shortcutInfoList) {
        final long now = System.currentTimeMillis();
        for (ShortcutInfo s : shortcutInfoList) {
            final int at = indexOf(s.getId());
            if (at >= 0) {
                mDynamic.set(at, s.asDynamic(now));
            }
        }
        return true;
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
