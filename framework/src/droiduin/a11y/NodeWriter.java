package droiduin.a11y;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewParent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;

/**
 * Encodes accessibility node snapshots for the AT-SPI bridge (its {@code a11y/node.rs}
 * decodes them): an int count, then per node its id, parent, window kind, flags, checked
 * state, window bounds, selection, input type, strings, actions, children, range,
 * collection and item info, and label relations. Big-endian; strings are a byte length (-1
 * for null) and UTF-8. Runs on the UI thread.
 */
final class NodeWriter {
    /** Window kinds. */
    private static final int VIEW = 0;
    private static final int FRAME = 1;
    private static final int DIALOG = 2;
    private static final int POPUP = 3;
    private static final int APPLICATION = 4;

    /** Flag bits. */
    private static final int CHECKABLE = 1;
    private static final int CLICKABLE = 1 << 1;
    private static final int EDITABLE = 1 << 2;
    private static final int ENABLED = 1 << 3;
    private static final int FOCUSABLE = 1 << 4;
    private static final int FOCUSED = 1 << 5;
    private static final int SELECTED = 1 << 6;
    private static final int SCROLLABLE = 1 << 7;
    private static final int PASSWORD = 1 << 8;
    private static final int VISIBLE = 1 << 9;
    private static final int HEADING = 1 << 10;
    private static final int MULTI_LINE = 1 << 11;
    private static final int TEXT_SELECTABLE = 1 << 12;
    private static final int CONTENT_INVALID = 1 << 13;
    private static final int CAN_OPEN_POPUP = 1 << 14;
    private static final int SHOWING_HINT = 1 << 15;
    private static final int ACTIVE = 1 << 16;
    private static final int MODAL = 1 << 17;
    private static final int EXPANDED = 1 << 18;
    private static final int COLLAPSED = 1 << 19;
    private static final int FIELD_REQUIRED = 1 << 20;

    /** Children prefetched with a node, at most: lists are virtualized, this is a bound. */
    private static final int MAX_PREFETCH = 512;

    private final ByteArrayOutputStream mBytes = new ByteArrayOutputStream(4096);
    private final DataOutputStream mOut = new DataOutputStream(mBytes);
    private final HashSet<Long> mWritten = new HashSet<>();
    private final Rect mRect = new Rect();

    private NodeWriter() {
    }

    /** The snapshots of {@code ids} (and their children when asked); gone nodes are left out. */
    static byte[] write(long[] ids, boolean children, List<View> windows, String appName) {
        final NodeWriter w = new NodeWriter();
        try {
            for (long id : ids) {
                final long[] kids = w.node(id, windows, appName);
                if (children && kids != null) {
                    for (int i = 0; i < kids.length && i < MAX_PREFETCH; i++) {
                        w.node(kids[i], windows, appName);
                    }
                }
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(w.mBytes.size() + 4);
            new DataOutputStream(out).writeInt(w.mWritten.size());
            w.mBytes.writeTo(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e); // in-memory streams
        }
    }

    /** Writes node {@code id} unless written already or gone; returns its children. */
    private long[] node(long id, List<View> windows, String appName) throws IOException {
        if (id == NodeIds.APP) {
            final long[] roots = new long[windows.size()];
            for (int i = 0; i < roots.length; i++) {
                roots[i] = NodeIds.of(windows.get(i), NodeIds.HOST);
            }
            if (mWritten.add(id)) {
                writeApplication(appName, roots);
            }
            return roots;
        }
        final View view = NodeIds.view(id);
        if (view == null || !view.isAttachedToWindow()) {
            return null;
        }
        final int virtualId = NodeIds.virtualId(id);
        final AccessibilityNodeInfo info = AccessibilityNodeInfo.nodeFor(view, virtualId);
        if (info == null) {
            return null;
        }
        final long[] kids = new long[info.getChildCount()];
        for (int i = 0; i < kids.length; i++) {
            kids[i] = info.getChildNodeId(i);
        }
        if (mWritten.add(id)) {
            write(id, view, virtualId, info, kids, windows);
        }
        return kids;
    }

    private void writeApplication(String name, long[] roots) throws IOException {
        final DataOutputStream o = mOut;
        o.writeLong(NodeIds.APP);
        o.writeLong(-1);
        o.writeInt(APPLICATION);
        o.writeInt(ENABLED | VISIBLE);
        o.writeInt(0);
        for (int i = 0; i < 4; i++) {
            o.writeInt(0);
        }
        o.writeInt(-1);
        o.writeInt(-1);
        o.writeInt(0);
        string(""); // class
        string(name); // text
        for (int i = 0; i < 7; i++) {
            string(null);
        }
        o.writeInt(0); // actions
        o.writeInt(roots.length);
        for (long root : roots) {
            o.writeLong(root);
        }
        noExtras();
    }

    private void write(long id, View view, int virtualId, AccessibilityNodeInfo info,
            long[] kids, List<View> windows) throws IOException {
        final DataOutputStream o = mOut;
        final boolean root = virtualId == NodeIds.HOST && windows.contains(view);
        int kind = VIEW;
        CharSequence title = info.getPaneTitle();
        int flags = flags(info);
        if (root) {
            final WindowManager.LayoutParams params =
                    view.getLayoutParams() instanceof WindowManager.LayoutParams
                    ? (WindowManager.LayoutParams) view.getLayoutParams() : null;
            final int type = params != null ? params.type
                    : WindowManager.LayoutParams.TYPE_BASE_APPLICATION;
            if (type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION) {
                kind = FRAME;
            } else if (type < WindowManager.LayoutParams.FIRST_SUB_WINDOW) {
                kind = DIALOG;
                flags |= MODAL;
            } else {
                kind = POPUP;
            }
            if (params != null && params.getTitle() != null && params.getTitle().length() > 0) {
                title = params.getTitle();
            } else if (activity(view.getContext()) != null) {
                title = activity(view.getContext()).getTitle();
            }
            if (view.hasWindowFocus()) {
                flags |= ACTIVE;
            }
        }
        o.writeLong(id);
        o.writeLong(root ? NodeIds.APP : parent(view, virtualId, info));
        o.writeInt(kind);
        o.writeInt(flags);
        o.writeInt(info.getChecked());
        info.getBoundsInWindow(mRect);
        if (mRect.isEmpty()) {
            info.getBoundsInScreen(mRect);
        }
        o.writeInt(mRect.left);
        o.writeInt(mRect.top);
        o.writeInt(mRect.right);
        o.writeInt(mRect.bottom);
        o.writeInt(info.getTextSelectionStart());
        o.writeInt(info.getTextSelectionEnd());
        o.writeInt(info.getInputType());
        string(info.getClassName());
        CharSequence text = info.getText();
        if (text != null && info.isPassword()) {
            // Screen readers get bullets for passwords, never the characters.
            final char[] bullets = new char[text.length()];
            java.util.Arrays.fill(bullets, '•');
            text = new String(bullets);
        }
        string(text);
        string(info.getContentDescription());
        string(info.getHintText());
        string(info.getStateDescription());
        string(title);
        string(info.getViewIdResourceName());
        string(info.getError());
        string(info.getTooltipText());
        final List<AccessibilityNodeInfo.AccessibilityAction> actions = info.getActionList();
        o.writeInt(actions.size());
        for (int i = 0; i < actions.size(); i++) {
            o.writeInt(actions.get(i).getId());
            string(actions.get(i).getLabel());
        }
        o.writeInt(kids.length);
        for (long kid : kids) {
            o.writeLong(kid);
        }
        final AccessibilityNodeInfo.RangeInfo range = info.getRangeInfo();
        o.writeInt(range != null ? range.getType() : -1);
        o.writeFloat(range != null ? range.getMin() : 0);
        o.writeFloat(range != null ? range.getMax() : 0);
        o.writeFloat(range != null ? range.getCurrent() : 0);
        final AccessibilityNodeInfo.CollectionInfo collection = info.getCollectionInfo();
        o.writeInt(collection != null ? collection.getRowCount() : -1);
        o.writeInt(collection != null ? collection.getColumnCount() : 0);
        o.writeInt(collection != null ? collection.getSelectionMode() : 0);
        final AccessibilityNodeInfo.CollectionItemInfo item = info.getCollectionItemInfo();
        o.writeInt(item != null ? item.getRowIndex() : -1);
        o.writeInt(item != null ? item.getColumnIndex() : 0);
        o.writeLong(info.getLabeledByNodeId());
        o.writeLong(info.getLabelForNodeId());
    }

    /** Range, collection, item and relations of a node without them. */
    private void noExtras() throws IOException {
        final DataOutputStream o = mOut;
        o.writeInt(-1);
        o.writeFloat(0);
        o.writeFloat(0);
        o.writeFloat(0);
        o.writeInt(-1);
        o.writeInt(0);
        o.writeInt(0);
        o.writeInt(-1);
        o.writeInt(0);
        o.writeLong(-1);
        o.writeLong(-1);
    }

    /**
     * The node's parent: for a view, its nearest ancestor in the tree (what the view's own
     * node says may be a view left out of it); for a virtual node, what its provider set, else
     * its host view.
     */
    private static long parent(View view, int virtualId, AccessibilityNodeInfo info) {
        if (virtualId != NodeIds.HOST) {
            final long parent = info.getParentNodeId();
            return parent != -1 ? parent : NodeIds.of(view, NodeIds.HOST);
        }
        final ViewParent parent = view.getParentForAccessibility();
        return parent instanceof View ? NodeIds.of((View) parent, NodeIds.HOST) : -1;
    }

    /** The Activity a window's context belongs to, or null. */
    private static android.app.Activity activity(android.content.Context context) {
        while (context instanceof android.content.ContextWrapper) {
            if (context instanceof android.app.Activity) {
                return (android.app.Activity) context;
            }
            context = ((android.content.ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    private static int flags(AccessibilityNodeInfo info) {
        int f = 0;
        if (info.isCheckable()) f |= CHECKABLE;
        if (info.isClickable()) f |= CLICKABLE;
        if (info.isEditable()) f |= EDITABLE;
        if (info.isEnabled()) f |= ENABLED;
        if (info.isFocusable()) f |= FOCUSABLE;
        if (info.isFocused()) f |= FOCUSED;
        if (info.isSelected()) f |= SELECTED;
        if (info.isScrollable()) f |= SCROLLABLE;
        if (info.isPassword()) f |= PASSWORD;
        if (info.isVisibleToUser()) f |= VISIBLE;
        if (info.isHeading()) f |= HEADING;
        if (info.isMultiLine()) f |= MULTI_LINE;
        if (info.isTextSelectable()) f |= TEXT_SELECTABLE;
        if (info.isContentInvalid()) f |= CONTENT_INVALID;
        if (info.canOpenPopup()) f |= CAN_OPEN_POPUP;
        if (info.isShowingHintText()) f |= SHOWING_HINT;
        if (info.isFieldRequired()) f |= FIELD_REQUIRED;
        switch (info.getExpandedState()) {
            case AccessibilityNodeInfo.EXPANDED_STATE_COLLAPSED:
                f |= COLLAPSED;
                break;
            case AccessibilityNodeInfo.EXPANDED_STATE_PARTIAL:
            case AccessibilityNodeInfo.EXPANDED_STATE_FULL:
                f |= EXPANDED;
                break;
            default:
                break;
        }
        return f;
    }

    private void string(CharSequence s) throws IOException {
        if (s == null) {
            mOut.writeInt(-1);
            return;
        }
        final byte[] bytes = s.toString().getBytes(StandardCharsets.UTF_8);
        mOut.writeInt(bytes.length);
        mOut.write(bytes);
    }
}
