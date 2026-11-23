package droiduin.explore;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.AbsSpinner;
import android.widget.AdapterView;
import android.widget.TextView;

import droiduin.view.ViewRoot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.TreeSet;

/**
 * One look at the app's topmost touchable window, for the {@link Explorer}: which screen it
 * is and the controls on it, in tree order. Main thread only.
 *
 * <p>A screen is its window (the Activity class, plus {@code dialog} or {@code popup} for a
 * sub-window) and a hash of the set of (class, resource id) of its visible views: not text,
 * not how many of each (repeated cells) or in which order, and of a collection
 * ({@code AdapterView}, {@code RecyclerView}) only the collection itself, so list contents
 * never make a new screen.
 *
 * <p>Controls are enabled views visible in the window that are clickable, long-clickable
 * or text editors, and likewise the virtual nodes of views with an
 * {@code AccessibilityNodeProvider} (Compose content, touch helpers; the explorer turns
 * accessibility on so Compose provides them), whose classes join the signature too. A collection offers one item per distinct item layout (structural hash of
 * the item), except in sub-windows, where every visible item is one (menus, choice lists), up
 * to {@link #MAX_SUB_ITEMS}. A control's key (screen, resource id or tree path, class) names
 * it across launches.
 *
 * <p>Scrollable containers (enabled visible views that can scroll either way, and scrollable
 * virtual nodes) are two controls each, after all the others: a {@code fling} (a touch drag
 * over two thirds of the container, fast enough to fling) and a {@code wheel} ({@link
 * #WHEEL_DETENTS} mouse-wheel detents), down (right) while the container can scroll that way,
 * else back. Vertical when it scrolls vertically, else horizontal.
 */
final class Screen {
    /** Sub-window collections with more items than this are treated like Activity ones. */
    private static final int MAX_SUB_ITEMS = 16;
    private static final int MAX_TEXT = 24;
    private static final int MAX_NODE_DEPTH = 64;
    static final int WHEEL_DETENTS = 3;

    final ViewRoot root;
    final String id;
    final ArrayList<Control> controls = new ArrayList<>();

    /** A view to act on: {@link #action} at window ({@code x, y}) and screen coordinates. */
    static final class Control {
        final String key;
        final String action;
        final String desc;
        final int x;
        final int y;
        final int screenX;
        final int screenY;

        Control(String key, String action, String desc, int x, int y, int screenX, int screenY) {
            this.key = key;
            this.action = action;
            this.desc = desc;
            this.x = x;
            this.y = y;
            this.screenX = screenX;
            this.screenY = screenY;
        }
    }

    private final Resources mRes;
    private final boolean mSub;
    private final Rect mRect = new Rect();
    private final int[] mLoc = new int[2];
    /** Controls found while hashing: key without the screen prefix, center, action, desc. */
    private final ArrayList<Object[]> mFound = new ArrayList<>();
    /** Scroll controls found, likewise; they follow the others. */
    private final ArrayList<Object[]> mScrolls = new ArrayList<>();
    /** The window's offset on the screen (sub-windows), and its size. */
    private final int mWindowX;
    private final int mWindowY;
    private final int mWidth;
    private final int mHeight;
    private final HashSet<String> mKeys = new HashSet<>();

    private Screen(ViewRoot root) {
        this.root = root;
        View top = root.getView();
        mRes = top.getResources();
        WindowManager.LayoutParams params = root.getWindowParams();
        mSub = params != null;
        String kind = params == null ? ""
                : params.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW
                        && params.type <= WindowManager.LayoutParams.LAST_SUB_WINDOW
                        || params.type >= WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW
                        ? "/popup" : "/dialog";
        Activity a = activityOf(top.getContext());
        top.getLocationOnScreen(mLoc);
        mWindowX = mLoc[0];
        mWindowY = mLoc[1];
        mWidth = root.getWidth();
        mHeight = root.getHeight();
        TreeSet<String> sig = new TreeSet<>();
        walk(top, "0", sig);
        mFound.addAll(mScrolls);
        StringBuilder all = new StringBuilder(1024);
        for (String v : sig) {
            all.append(v).append(';');
        }
        id = (a != null ? a.getClass().getName() : top.getClass().getName()) + kind + ":"
                + Long.toHexString(hash(all));
        for (Object[] f : mFound) {
            int x = (Integer) f[1];
            int y = (Integer) f[2];
            controls.add(new Control(id + "/" + f[0], (String) f[3], (String) f[4], x, y,
                    x + mWindowX, y + mWindowY));
        }
    }

    /** The topmost touchable window now; null when the app has none. */
    static Screen scan() {
        ViewRoot root = WindowManagerGlobal.getInstance().topTouchable();
        return root == null || !root.getView().isAttachedToWindow() ? null : new Screen(root);
    }

    Control find(String key) {
        for (Control c : controls) {
            if (c.key.equals(key)) {
                return c;
            }
        }
        return null;
    }

    private void walk(View v, String path, TreeSet<String> sig) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        String id = ViewRoot.idName(mRes, v.getId());
        sig.add(id != null ? v.getClass().getName() + '#' + id : v.getClass().getName());
        boolean collection = v instanceof ViewGroup && isCollection(v);
        // A Spinner is one control (it opens its list); other collections offer their items.
        String action = collection && !(v instanceof AbsSpinner) ? null : actionOf(v);
        String name = id != null ? id : "@" + path;
        if (v.isEnabled() && v.getGlobalVisibleRect(mRect)) {
            boolean vertical = v.canScrollVertically(1) || v.canScrollVertically(-1);
            if (vertical || v.canScrollHorizontally(1) || v.canScrollHorizontally(-1)) {
                scroll(name + "/" + v.getClass().getName(), mRect, vertical,
                        vertical ? v.canScrollVertically(1) : v.canScrollHorizontally(1),
                        describe(v));
            }
        }
        AccessibilityNodeProvider provider = v.getAccessibilityNodeProvider();
        if (provider != null) {
            // Virtual nodes (Compose, touch helpers).
            nodes(v, provider, AccessibilityNodeProvider.HOST_VIEW_ID, name + "/node", 0, sig);
        }
        if (action != null) {
            add(name, v, action);
            // A long press that does something else: a control of its own.
            if (!action.equals("long") && v.isLongClickable() && v.hasOnLongClickListeners()) {
                add(name, v, "long");
            }
            if (collection) {
                return;
            }
        }
        if (!(v instanceof ViewGroup)) {
            return;
        }
        ViewGroup g = (ViewGroup) v;
        int n = g.getChildCount();
        if (collection) {
            items(g, name);
            return;
        }
        for (int i = 0; i < n; i++) {
            walk(g.getChildAt(i), path + "." + i, sig);
        }
    }

    /** A collection's items as controls: one per item layout, or each of a sub-window's. */
    private void items(ViewGroup g, String name) {
        int n = g.getChildCount();
        boolean each = mSub && n <= MAX_SUB_ITEMS;
        HashSet<Long> layouts = new HashSet<>();
        for (int i = 0; i < n; i++) {
            View child = g.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || !child.isEnabled()
                    || !child.getGlobalVisibleRect(mRect)) {
                continue;
            }
            String item;
            if (each) {
                item = "item" + i;
            } else {
                StringBuilder s = new StringBuilder(256);
                structure(child, s);
                long layout = hash(s);
                if (!layouts.add(layout)) {
                    continue;
                }
                item = "item:" + Long.toHexString(layout);
            }
            add(name + "/" + item, child, "tap");
            // Context menus: a long press on the first item.
            if (layouts.size() <= 1 && g.isLongClickable()) {
                add(name + "/" + item, child, "long");
            }
        }
    }

    /** Classes and ids of a subtree, for item layouts. */
    private void structure(View v, StringBuilder sig) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        sig.append(v.getClass().getName()).append('#').append(v.getId());
        if (v instanceof ViewGroup g && !isCollection(v)) {
            sig.append('(');
            for (int i = 0, n = g.getChildCount(); i < n; i++) {
                structure(g.getChildAt(i), sig);
            }
            sig.append(')');
        }
    }

    private void add(String name, View v, String action) {
        if (v.getGlobalVisibleRect(mRect)) {
            add(name + "/" + v.getClass().getName(), mRect, action, describe(v));
        }
    }

    private void add(String key, Rect r, String action, String desc) {
        if (action.equals("long")) {
            key += "/long";
        }
        if (mKeys.add(key)) {
            mFound.add(new Object[] {key, r.centerX(), r.centerY(), action, desc});
        }
    }

    /**
     * A scrollable container's {@code fling} and {@code wheel} controls ({@code action:dx:dy}:
     * the finger's move in px, or detents, positive right and down), forward or back.
     */
    private void scroll(String key, Rect r, boolean vertical, boolean forward, String desc) {
        int sign = forward ? 1 : -1;
        // Forward moves the finger up (left): the content follows it.
        int d = -sign * (vertical ? r.height() : r.width()) * 2 / 3;
        int dx = vertical ? 0 : d;
        int dy = vertical ? d : 0;
        int w = sign * WHEEL_DETENTS;
        if (mKeys.add(key + "/fling")) {
            mScrolls.add(new Object[] {key + "/fling", r.centerX() - dx / 2,
                    r.centerY() - dy / 2, "fling:" + dx + ":" + dy, desc});
        }
        if (mKeys.add(key + "/wheel")) {
            mScrolls.add(new Object[] {key + "/wheel", r.centerX(), r.centerY(),
                    "wheel:" + (vertical ? 0 : w) + ":" + (vertical ? w : 0), desc});
        }
    }

    /**
     * A provider's virtual node {@code vid} of {@code host} and its descendants: their classes
     * into the signature, actionable ones as controls, and of a collection only the first
     * visible item of a scrollable one. Returns whether the node is visible.
     */
    private boolean nodes(View host, AccessibilityNodeProvider p, int vid, String path,
            int depth, TreeSet<String> sig) {
        AccessibilityNodeInfo n = depth > MAX_NODE_DEPTH ? null : p.createAccessibilityNodeInfo(vid);
        if (n == null || !n.isVisibleToUser()) {
            return false;
        }
        String cls = String.valueOf(n.getClassName());
        // Only a scrollable collection counts as a list: Compose reports selectable groups
        // (navigation bars, tab rows) as collections too, and each of their items matters.
        boolean list = n.getCollectionInfo() != null && n.isScrollable();
        sig.add("node" + depth + ":" + cls + (list ? "[]" : ""));
        String action = vid == AccessibilityNodeProvider.HOST_VIEW_ID || !n.isEnabled() ? null
                : n.isEditable() ? "edit" : n.isClickable() || n.isCheckable() ? "tap"
                : n.isLongClickable() ? "long" : null;
        if (action != null) {
            n.getBoundsInScreen(mRect);
            mRect.offset(-mWindowX, -mWindowY);
            if (mRect.intersect(0, 0, mWidth, mHeight)) {
                CharSequence text = n.getContentDescription();
                if (text == null || text.length() == 0) {
                    text = n.getText();
                }
                add(path + "/" + cls, mRect, action, describe(cls, null, text));
            }
        }
        if (vid != AccessibilityNodeProvider.HOST_VIEW_ID && n.isScrollable()) {
            boolean forward = false;
            boolean vertical = false;
            boolean horizontal = false;
            for (AccessibilityAction a : n.getActionList()) {
                int aid = a.getId();
                forward |= aid == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                vertical |= aid == android.R.id.accessibilityActionScrollUp
                        || aid == android.R.id.accessibilityActionScrollDown;
                horizontal |= aid == android.R.id.accessibilityActionScrollLeft
                        || aid == android.R.id.accessibilityActionScrollRight;
            }
            n.getBoundsInScreen(mRect);
            mRect.offset(-mWindowX, -mWindowY);
            if (mRect.intersect(0, 0, mWidth, mHeight)) {
                scroll(path + "/" + cls, mRect, vertical || !horizontal, forward,
                        describe(cls, null, n.getContentDescription()));
            }
        }
        int self = host.getAccessibilityViewId();
        for (int i = 0, count = n.getChildCount(); i < count; i++) {
            long child = n.getChildNodeId(i);
            // Real child views are walked as views.
            if ((int) child == self && nodes(host, p, (int) (child >>> 32), path + "." + i,
                    depth + 1, sig) && list) {
                break;
            }
        }
        return true;
    }

    /** {@code edit}, {@code tap} or {@code long}, or null for a view that takes no action. */
    private static String actionOf(View v) {
        if (!v.isEnabled()) {
            return null;
        }
        if (v.onCheckIsTextEditor() && v instanceof TextView) {
            return "edit";
        }
        if (v.isClickable()) {
            return "tap";
        }
        return v.isLongClickable() ? "long" : null;
    }

    private static boolean isCollection(View v) {
        if (v instanceof AdapterView) {
            return true;
        }
        for (Class<?> c = v.getClass(); c != null && c != View.class; c = c.getSuperclass()) {
            if (c.getName().endsWith(".RecyclerView")) {
                return true;
            }
        }
        return false;
    }

    private String describe(View v) {
        CharSequence text = v.getContentDescription();
        if ((text == null || text.length() == 0) && v instanceof TextView tv) {
            text = tv.getText();
        }
        if ((text == null || text.length() == 0) && v instanceof ViewGroup g) {
            text = firstText(g);
        }
        return describe(v.getClass().getName(), ViewRoot.idName(mRes, v.getId()), text);
    }

    /** {@code Class#id "text"}: short, one line, without the step separators. */
    private static String describe(String cls, String id, CharSequence text) {
        StringBuilder sb = new StringBuilder(cls.substring(cls.lastIndexOf('.') + 1));
        if (id != null) {
            sb.append('#').append(id.substring(id.indexOf('/') + 1));
        }
        if (text != null && text.length() > 0) {
            String t = text.toString();
            if (t.length() > MAX_TEXT) {
                t = t.substring(0, MAX_TEXT) + "...";
            }
            sb.append(" \"").append(t).append('"');
        }
        return Explorer.clean(sb.toString(), true);
    }

    private static CharSequence firstText(ViewGroup g) {
        for (int i = 0, n = g.getChildCount(); i < n; i++) {
            View c = g.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (c instanceof TextView tv && tv.getText() != null && tv.getText().length() > 0) {
                return tv.getText();
            }
            if (c instanceof ViewGroup cg) {
                CharSequence t = firstText(cg);
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }

    private static Activity activityOf(Context c) {
        while (c instanceof ContextWrapper w) {
            if (c instanceof Activity a) {
                return a;
            }
            c = w.getBaseContext();
        }
        return null;
    }

    /** 64-bit FNV-1a. */
    private static long hash(CharSequence s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0, n = s.length(); i < n; i++) {
            h = (h ^ s.charAt(i)) * 0x100000001b3L;
        }
        return h;
    }
}
