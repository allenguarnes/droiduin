package droiduin.explore;

import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

import droiduin.view.AttachInfo;
import droiduin.view.ViewRoot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;

/**
 * UI dumps on request ({@code -Ddroiduin.ui_dump=<dir>}), for {@code tests/fidelity}, which
 * compares an app with the same app on a reference Android device. Off unless that property is
 * set.
 *
 * <p>A daemon thread looks for {@code <dir>/request} every {@link #POLL_MS}; the file holds a
 * name. It then writes, from the main thread, every window of the app (bottom to top) as:
 * <ul>
 * <li>{@code <name>.views.txt}: the view hierarchy in the format of Android's
 * {@code dumpsys activity top} ("View Hierarchy"): one line per view, indented two spaces per
 * level, {@code class{hash V.E...... ........ left,top-right,bottom #id pkg:id/name}} with
 * the bounds relative to the parent and {@code V}, {@code I} or {@code G} for the visibility.
 * Each window starts with a {@code Window x,y WxH type=N} line (its offset on the screen and
 * its {@link WindowManager.LayoutParams#type}: activities are {@code TYPE_BASE_APPLICATION}).</li>
 * <li>{@code <name>.a11y.xml}: the accessibility nodes in the format of {@code uiautomator
 * dump} (not compressed: the node tree built with views not important for accessibility too,
 * so every view, children in the node tree's order by location; Compose semantics through the
 * views' {@link AccessibilityNodeProvider}), skipping nodes not visible to the user and
 * windows that can't take focus (toasts, tooltips, non-focusable popups): {@code uiautomator
 * dump} has the active window only.</li>
 * </ul>
 * Accessibility is turned on for the dump, as {@code uiautomator} does on Android, so Compose
 * builds its semantics. Then the request file is deleted and {@code I/UiDump: wrote <name>}
 * logged.
 */
@droiduin.Internal
public final class UiDump {
    private static final String TAG = "UiDump";
    private static final String DIR = System.getProperty("droiduin.ui_dump");
    /** Whether dumps are served in this process. */
    public static final boolean ENABLED = DIR != null;
    private static final long POLL_MS = 100;
    /** How long Compose gets to build its semantics after accessibility is turned on. */
    private static final long A11Y_SETTLE_MS = 500;
    private static final int MAX_NODE_DEPTH = 128;

    private final Handler mMain;
    private final StringBuilder mViews = new StringBuilder(16384);
    private final StringBuilder mNodes = new StringBuilder(32768);
    private final Rect mRect = new Rect();
    private int mOffsetX;
    private int mOffsetY;
    private String mPackage = "";

    private UiDump(Looper main) {
        mMain = new Handler(main);
    }

    /** Starts serving requests; called on the main thread. */
    public static void start(Looper main) {
        final UiDump d = new UiDump(main);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                d.serve();
            }
        }, "UiDump");
        t.setDaemon(true);
        t.start();
    }

    private void serve() {
        Path dir = Paths.get(DIR);
        Path request = dir.resolve("request");
        boolean a11y = false;
        while (true) {
            try {
                Thread.sleep(POLL_MS);
                if (!Files.exists(request)) {
                    continue;
                }
                String name = new String(Files.readAllBytes(request), StandardCharsets.UTF_8)
                        .trim();
                if (!a11y) {
                    a11y = true;
                    onMain(new Runnable() {
                        @Override
                        public void run() {
                            // As uiautomator's UiAutomation: accessibility on, but no
                            // enabled service for apps to see (Compose hides its
                            // AndroidView holders from one).
                            AccessibilityManager.setState(true, 0, false);
                        }
                    });
                    Thread.sleep(A11Y_SETTLE_MS);
                }
                onMain(new Runnable() {
                    @Override
                    public void run() {
                        dumpAll();
                    }
                });
                write(dir.resolve(name + ".views.txt"), mViews);
                write(dir.resolve(name + ".a11y.xml"), mNodes);
                Files.delete(request);
                Log.i(TAG, "wrote " + name);
            } catch (Exception e) {
                Log.w(TAG, "dump failed: " + e);
                try {
                    Files.deleteIfExists(request);
                } catch (IOException ignored) {
                    // Retried at the next poll.
                }
            }
        }
    }

    private void onMain(Runnable r) throws Exception {
        FutureTask<Void> task = new FutureTask<>(r, null);
        mMain.post(task);
        task.get();
    }

    private static void write(Path file, StringBuilder text) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(tmp, text.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private void dumpAll() {
        mViews.setLength(0);
        mNodes.setLength(0);
        mNodes.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">");
        List<View> windows = WindowManagerGlobal.getInstance().getWindowViews();
        int[] loc = new int[2];
        for (View root : windows) {
            if (!root.isAttachedToWindow()) {
                continue;
            }
            mPackage = root.getContext().getPackageName();
            root.getLocationOnScreen(loc);
            WindowManager.LayoutParams lp = root.getLayoutParams() instanceof
                    WindowManager.LayoutParams p ? p : null;
            int type = lp != null ? lp.type : WindowManager.LayoutParams.TYPE_BASE_APPLICATION;
            boolean focusable = lp == null
                    || (lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
            mViews.append("Window ").append(loc[0]).append(',').append(loc[1]).append(' ')
                    .append(root.getWidth()).append('x').append(root.getHeight())
                    .append(" type=").append(type).append('\n');
            views(root, 1, root.getResources());
            AttachInfo attachInfo = root.getParent() instanceof ViewRoot vr
                    ? vr.attachInfo() : null;
            if (root.isShown() && attachInfo != null && focusable) {
                // Accessibility bounds of a sub-window come out relative to the window, not
                // the screen: shift them by the window's offset, so the dump says where nodes
                // are (logged, as it is a difference from Android).
                mOffsetX = mOffsetY = 0;
                AccessibilityNodeInfo n = root.createAccessibilityNodeInfo();
                if (n != null) {
                    n.getBoundsInScreen(mRect);
                    if (mRect.left != loc[0] || mRect.top != loc[1]) {
                        mOffsetX = loc[0] - mRect.left;
                        mOffsetY = loc[1] - mRect.top;
                        Log.w(TAG, "window at " + loc[0] + "," + loc[1]
                                + ": accessibility bounds shifted by " + mOffsetX + "," + mOffsetY);
                    }
                }
                // As uiautomator's UiAutomation (FLAG_INCLUDE_NOT_IMPORTANT_VIEWS).
                attachInfo.includeNotImportantViews = true;
                try {
                    view(root, 0);
                } finally {
                    attachInfo.includeNotImportantViews = false;
                }
            }
        }
        mNodes.append("</hierarchy>");
    }

    /** One line per view, AOSP {@code View.toString()} with the layout bounds. */
    private void views(View v, int depth, Resources res) {
        for (int i = 0; i < depth; i++) {
            mViews.append("  ");
        }
        int vis = v.getVisibility();
        mViews.append(v.getClass().getName()).append('{')
                .append(Integer.toHexString(System.identityHashCode(v))).append(' ')
                .append(vis == View.VISIBLE ? 'V' : vis == View.INVISIBLE ? 'I' : 'G')
                .append(".E...... ........ ")
                .append(v.getLeft()).append(',').append(v.getTop()).append('-')
                .append(v.getRight()).append(',').append(v.getBottom());
        String id = ViewRoot.idName(res, v.getId());
        if (id != null) {
            mViews.append(" #").append(Integer.toHexString(v.getId())).append(' ').append(id);
        }
        mViews.append("}\n");
        if (v instanceof ViewGroup g) {
            for (int i = 0, n = g.getChildCount(); i < n; i++) {
                views(g.getChildAt(i), depth + 1, res);
            }
        }
    }

    /**
     * A view's node, then its children: its provider's virtual nodes, or its node children
     * ({@link View#addChildrenForAccessibility}). As uiautomator's dump, a node's index is its
     * place among all its parent's node children, skipped ones included.
     */
    private void view(View v, int index) {
        AccessibilityNodeInfo n = v.createAccessibilityNodeInfo();
        if (n == null) {
            return;
        }
        open(n, index);
        AccessibilityNodeProvider p = v.getAccessibilityNodeProvider();
        if (p != null) {
            children(v, p, n, 0);
        } else {
            ArrayList<View> children = new ArrayList<>();
            v.addChildrenForAccessibility(children);
            for (int i = 0, count = children.size(); i < count; i++) {
                View c = children.get(i);
                if (visibleToUser(c)) {
                    view(c, i);
                }
            }
        }
        mNodes.append("</node>");
    }

    private void children(View host, AccessibilityNodeProvider p, AccessibilityNodeInfo n,
            int depth) {
        int self = host.getAccessibilityViewId();
        for (int i = 0, count = n.getChildCount(); i < count; i++) {
            long id = n.getChildNodeId(i);
            if ((int) id != self) {
                View c = findByAccessibilityId(host, (int) id);
                if (c != null && visibleToUser(c)) {
                    view(c, i);
                }
                continue;
            }
            AccessibilityNodeInfo c = depth > MAX_NODE_DEPTH ? null
                    : p.createAccessibilityNodeInfo((int) (id >>> 32));
            if (c == null || !c.isVisibleToUser()) {
                continue;
            }
            open(c, i);
            children(host, p, c, depth + 1);
            mNodes.append("</node>");
        }
    }

    /**
     * As uiautomator's dump, which skips a child whose node is not visible to the user (hidden,
     * transparent, or scrolled or clipped out of sight).
     */
    private static boolean visibleToUser(View v) {
        if (!v.isShown()) {
            return false;
        }
        AccessibilityNodeInfo n = v.createAccessibilityNodeInfo();
        return n != null && n.isVisibleToUser();
    }

    private static View findByAccessibilityId(View v, int id) {
        if (v.getAccessibilityViewId() == id) {
            return v;
        }
        if (v instanceof ViewGroup g) {
            for (int i = 0, n = g.getChildCount(); i < n; i++) {
                View found = findByAccessibilityId(g.getChildAt(i), id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void open(AccessibilityNodeInfo n, int index) {
        n.getBoundsInScreen(mRect);
        mRect.offset(mOffsetX, mOffsetY);
        mNodes.append("<node index=\"").append(index).append('"');
        attr("text", n.getText());
        attr("resource-id", n.getViewIdResourceName());
        attr("class", n.getClassName());
        attr("package", mPackage);
        attr("content-desc", n.getContentDescription());
        attr("checkable", n.isCheckable());
        attr("checked", n.isChecked());
        attr("clickable", n.isClickable());
        attr("enabled", n.isEnabled());
        attr("focusable", n.isFocusable());
        attr("focused", n.isFocused());
        attr("scrollable", n.isScrollable());
        attr("long-clickable", n.isLongClickable());
        attr("password", n.isPassword());
        attr("selected", n.isSelected());
        mNodes.append(" bounds=\"[").append(mRect.left).append(',').append(mRect.top)
                .append("][").append(mRect.right).append(',').append(mRect.bottom)
                .append("]\">");
    }

    private void attr(String name, boolean value) {
        mNodes.append(' ').append(name).append("=\"").append(value).append('"');
    }

    private void attr(String name, CharSequence value) {
        mNodes.append(' ').append(name).append("=\"");
        if (value != null) {
            for (int i = 0, n = value.length(); i < n; i++) {
                char c = value.charAt(i);
                switch (c) {
                    case '&': mNodes.append("&amp;"); break;
                    case '<': mNodes.append("&lt;"); break;
                    case '>': mNodes.append("&gt;"); break;
                    case '"': mNodes.append("&quot;"); break;
                    case '\n': mNodes.append("&#10;"); break;
                    default:
                        if (c >= ' ' || c == '\t') {
                            mNodes.append(c);
                        }
                }
            }
        }
        mNodes.append('"');
    }
}
