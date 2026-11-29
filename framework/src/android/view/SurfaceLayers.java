package android.view;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;

import droiduin.display.Subsurface;
import droiduin.view.ViewRoot;

import java.util.ArrayList;
import java.util.Collections;

/**
 * The SurfaceControl layer tree (SurfaceFlinger's, in process) and its composition onto
 * Wayland subsurfaces. Each window has a root layer ({@link ViewRootImpl#getSurfaceControl}, the
 * window's own surface); a SurfaceView with a surface has a layer under it at its composition
 * order (-2 below the window, -1 media overlay, 1 on top), whose content is the view's
 * subsurface; layers built with {@link SurfaceControl.Builder} are buffer layers whose content
 * is a subsurface of their own, made when a producer first needs it ({@code Surface(SurfaceControl)},
 * {@code Transaction.setBuffer}) and shown once the layer is in a window.
 *
 * <p>The tree is flattened as SurfaceFlinger draws it: a layer's children with a negative z
 * below its own content, the others above it, siblings by z then by when they were added. Each
 * buffer layer becomes one subsurface of the window, placed at its position composed down the
 * tree (position and scale), clipped by its own and its ancestors' crops (a SurfaceView layer
 * clips to the view's visible rect, the root to the window), with its alpha multiplied down
 * the tree; subsurfaces are then stacked in the flattened order around the window's surface.
 * A layer that is hidden, fully transparent or clipped away, or not under a window root at all
 * (offscreen: built without a parent, reparented to null, or under a released SurfaceView
 * layer), is unmapped; its producers keep drawing into it and it shows again once it is
 * placed. A layer goes for good when every SurfaceControl handle on it is released while it
 * has no parent.
 *
 * <p>Threads: the tree changes under {@link #LOCK} from any thread (transactions are applied
 * on the main thread, in order); composition runs on the main thread (it uses the display
 * connection), after which the window commits a frame for the placement and stacking to land.
 */
final class SurfaceLayers {
    static final Object LOCK = new Object();

    static final int ROOT = 0;
    static final int VIEW = 1;
    static final int BUFFER = 2;

    /** Window roots with changes to compose; under {@link #LOCK}. */
    private static final ArrayList<Layer> sDirty = new ArrayList<>();
    private static boolean sPosted;
    private static Handler sMain;

    private SurfaceLayers() {}

    /** A layer: a node of the tree. */
    static final class Layer {
        final int kind;
        final String name;
        /** The window of a root layer; null once the window is gone. */
        ViewRootImpl window;
        Layer parent;
        final ArrayList<Layer> children = new ArrayList<>();
        int z;
        float x;
        float y;
        float scaleX = 1;
        float scaleY = 1;
        float alpha = 1;
        /** Layer-space crop, null for none. */
        Rect crop;
        boolean visible = true;
        int bufferWidth;
        int bufferHeight;
        boolean opaque;
        /** SurfaceControl handles on it. */
        int refs;
        boolean removed;
        /**
         * The content's native surface: a buffer layer's own (0 until needed), a SurfaceView
         * layer's view surface (owned by the view).
         */
        long handle;
        /** A SurfaceView layer: the view's rect origin and visible rect in the window, px. */
        int viewX;
        int viewY;
        final Rect viewClip = new Rect();
        /** Composition: the window this buffer layer was last placed in, and how. */
        ViewRootImpl placedIn;
        final int[] placed = new int[11];
        /** A root's buffer layers placed by its last composition, and its stacking. */
        ArrayList<Layer> composed;
        long[] stacked;
        int stackedWindowAt = -1;
        /** {@code Transaction.setBuffer}'s producer, made on first use. */
        Surface bufferSurface;

        Layer(int kind, String name) {
            this.kind = kind;
            this.name = name;
        }

        @Override
        public String toString() {
            return "Layer(" + name + ")";
        }
    }

    /** A window's root layer. */
    static Layer forWindow(ViewRootImpl window) {
        Layer l = new Layer(ROOT, "ViewRoot");
        l.window = window;
        return l;
    }

    /** A SurfaceView's layer under its window's root, with the view's surface as content. */
    static Layer forView(SurfaceView view, ViewRootImpl window, long handle, int z) {
        Layer root = window.surfaceLayer();
        Layer l = new Layer(VIEW, "SurfaceView[" + view + "]");
        synchronized (LOCK) {
            l.handle = handle;
            l.z = z;
            attach(l, root);
        }
        return l;
    }

    /** The window root above {@code l}, or null when it is offscreen. Under {@link #LOCK}. */
    static Layer rootOf(Layer l) {
        while (l.parent != null) {
            l = l.parent;
        }
        return l.kind == ROOT && l.window != null ? l : null;
    }

    /** Marks {@code l}'s window for composition. Under {@link #LOCK}. */
    static void dirty(Layer l) {
        Layer root = l == null ? null : rootOf(l);
        if (root != null && !sDirty.contains(root)) {
            sDirty.add(root);
        }
    }

    /** Makes {@code child} a child of {@code parent} (null: offscreen). Under {@link #LOCK}. */
    static void attach(Layer child, Layer parent) {
        if (child.parent == parent) {
            return;
        }
        for (Layer p = parent; p != null; p = p.parent) {
            if (p == child) {
                throw new IllegalArgumentException("a layer can't be its own ancestor");
            }
        }
        dirty(child); // the old window unmaps it
        if (child.parent != null) {
            child.parent.children.remove(child);
        }
        child.parent = parent;
        if (parent != null) {
            parent.children.add(child);
            dirty(child);
        } else {
            destroyIfGone(child);
        }
    }

    /** Drops a SurfaceControl handle on {@code l}. Under {@link #LOCK}. */
    static void release(Layer l) {
        l.refs--;
        destroyIfGone(l);
    }

    /**
     * Removes a layer with no handle and no parent for good (AOSP: its last reference went
     * while offscreen): its surface is abandoned; its children stay offscreen under it.
     */
    private static void destroyIfGone(Layer l) {
        if (l.refs > 0 || l.parent != null || l.removed || l.kind == ROOT) {
            return;
        }
        l.removed = true;
        if (l.kind == BUFFER && l.handle != 0) {
            final long handle = l.handle;
            final Surface producer = l.bufferSurface;
            l.handle = 0;
            l.bufferSurface = null;
            runOnMain(() -> {
                Subsurface.destroy(handle);
                Subsurface.release(handle);
                if (producer != null) {
                    producer.release();
                }
            });
        }
    }

    /**
     * A new reference to a buffer layer's surface, made (in no window) on first use, sized to
     * the layer's buffer; 0 for a removed layer. Under {@link #LOCK}.
     */
    static long retainContent(Layer l) {
        if (l.kind != BUFFER || l.removed) {
            return 0;
        }
        if (l.handle == 0) {
            l.handle = Subsurface.createDetached(Math.max(1, l.bufferWidth),
                    Math.max(1, l.bufferHeight));
            dirty(l);
        }
        return Subsurface.retain(l.handle);
    }

    /** Sets a buffer layer's buffer size (what its producers draw at). Under {@link #LOCK}. */
    static void setBufferSize(Layer l, int width, int height) {
        l.bufferWidth = width;
        l.bufferHeight = height;
        if (l.handle != 0) {
            Subsurface.resize(l.handle, Math.max(1, width), Math.max(1, height));
        }
        dirty(l);
    }

    /** Composes the windows with changes now (main thread), or soon from the main thread. */
    static void commit() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            composeDirty(false);
            return;
        }
        synchronized (LOCK) {
            if (sPosted || sDirty.isEmpty()) {
                return;
            }
            sPosted = true;
        }
        runOnMain(() -> composeDirty(false));
    }

    /**
     * Composes {@code window} now, as its SurfaceView re-placed its surface during a traversal
     * (the frame being drawn commits the result). Main thread.
     */
    static void composeInTraversal(ViewRootImpl window) {
        Layer root;
        synchronized (LOCK) {
            root = window.surfaceLayerIfAny();
            if (root == null) {
                return;
            }
            sDirty.remove(root);
        }
        compose(root, true);
    }

    /** Runs {@code r} on the main thread: now when on it, else posted. */
    static void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        Handler h;
        synchronized (LOCK) {
            if (sMain == null) {
                sMain = new Handler(Looper.getMainLooper());
            }
            h = sMain;
        }
        h.post(r);
    }

    private static void composeDirty(boolean inTraversal) {
        Layer[] roots;
        synchronized (LOCK) {
            sPosted = false;
            if (sDirty.isEmpty()) {
                return;
            }
            roots = sDirty.toArray(new Layer[0]);
            sDirty.clear();
        }
        for (Layer root : roots) {
            compose(root, inTraversal);
        }
    }

    /** The window is gone: its layers are unmapped and its tree is offscreen. Main thread. */
    static void windowRemoved(Layer root) {
        synchronized (LOCK) {
            if (root.composed != null) {
                for (Layer l : root.composed) {
                    unmap(l);
                }
                root.composed = null;
            }
            root.window = null;
            sDirty.remove(root);
        }
    }

    private static void unmap(Layer l) {
        if (l.placedIn != null && l.handle != 0 && l.placed[9] > 0) {
            Subsurface.place(l.handle, (ViewRoot) l.placedIn, 0, 0, 1, 1, 1, 1, false, false,
                    new Rect(), 1f);
        }
        l.placedIn = null;
        java.util.Arrays.fill(l.placed, 0);
    }

    /** One flattening of a window's tree. */
    private static final class Pass {
        final ViewRootImpl window;
        /** Content surfaces bottom first, and where the window's own goes among them. */
        final ArrayList<Layer> order = new ArrayList<>();
        int windowAt = -1;
        final ArrayList<Layer> buffers = new ArrayList<>();
        boolean hasBuffers;
        boolean changed;

        Pass(ViewRootImpl window) {
            this.window = window;
        }
    }

    private static void compose(Layer root, boolean inTraversal) {
        boolean changed;
        ViewRootImpl window;
        synchronized (LOCK) {
            window = root.window;
            if (window == null) {
                return;
            }
            View top = window.getView();
            int[] at = new int[2];
            top.getLocationInWindow(at);
            Pass pass = new Pass(window);
            Rect clip = new Rect(at[0], at[1], at[0] + top.getWidth(), at[1] + top.getHeight());
            visit(pass, root, at[0], at[1], 1, 1, clip, 1, true);
            ArrayList<Layer> old = root.composed;
            if (old != null) {
                for (Layer l : old) {
                    if (!pass.buffers.contains(l) && l.placedIn == window) {
                        unmap(l);
                        pass.changed = true;
                    }
                }
            }
            root.composed = pass.buffers;
            changed = pass.changed;
            if (pass.hasBuffers || root.stacked != null) {
                long[] handles = new long[pass.order.size()];
                for (int i = 0; i < handles.length; i++) {
                    handles[i] = pass.order.get(i).handle;
                }
                if (changed || pass.windowAt != root.stackedWindowAt
                        || !java.util.Arrays.equals(handles, root.stacked)) {
                    Subsurface.restack((ViewRoot) window, handles, pass.windowAt);
                    root.stacked = pass.hasBuffers ? handles : null;
                    root.stackedWindowAt = pass.windowAt;
                    changed = true;
                }
            }
        }
        if (changed && !inTraversal) {
            ((ViewRoot) window).invalidate(); // position and stacking land with its next frame
        }
    }

    /**
     * Flattens {@code l} at origin ({@code ox}, {@code oy}) and scale, inside {@code clip}
     * (window px), with the alpha above it, shown if {@code shown}.
     */
    private static void visit(Pass pass, Layer l, float ox, float oy, float sx, float sy,
            Rect clip, float alpha, boolean shown) {
        Rect childClip = clip;
        switch (l.kind) {
            case VIEW:
                ox = l.viewX;
                oy = l.viewY;
                childClip = new Rect(l.viewClip);
                if (!childClip.intersect(clip)) {
                    childClip.setEmpty();
                }
                shown &= l.visible && l.handle != 0;
                break;
            case BUFFER:
                ox += l.x * sx;
                oy += l.y * sy;
                sx *= l.scaleX;
                sy *= l.scaleY;
                alpha *= l.alpha;
                shown &= l.visible && alpha > 0;
                if (l.crop != null) {
                    childClip = new Rect(
                            Math.round(ox + l.crop.left * sx), Math.round(oy + l.crop.top * sy),
                            Math.round(ox + l.crop.right * sx),
                            Math.round(oy + l.crop.bottom * sy));
                    if (!childClip.intersect(clip)) {
                        childClip.setEmpty();
                    }
                }
                break;
            default:
                break;
        }
        ArrayList<Layer> sorted = new ArrayList<>(l.children);
        Collections.sort(sorted, (a, b) -> Integer.compare(a.z, b.z));
        int i = 0;
        for (; i < sorted.size() && sorted.get(i).z < 0; i++) {
            visit(pass, sorted.get(i), ox, oy, sx, sy, childClip, alpha, shown);
        }
        switch (l.kind) {
            case ROOT:
                pass.windowAt = pass.order.size();
                break;
            case VIEW:
                if (l.handle != 0 && shown) {
                    pass.order.add(l);
                }
                break;
            default:
                place(pass, l, ox, oy, sx, sy, childClip, alpha, shown);
                break;
        }
        for (; i < sorted.size(); i++) {
            visit(pass, sorted.get(i), ox, oy, sx, sy, childClip, alpha, shown);
        }
    }

    /** Places a buffer layer's surface (unmapped when not shown). */
    private static void place(Pass pass, Layer l, float ox, float oy, float sx, float sy,
            Rect clip, float alpha, boolean shown) {
        pass.hasBuffers = true;
        if (l.handle == 0) {
            return;
        }
        int bw = Math.max(1, l.bufferWidth);
        int bh = Math.max(1, l.bufferHeight);
        Rect rect = new Rect(Math.round(ox), Math.round(oy),
                Math.round(ox + bw * Math.abs(sx)), Math.round(oy + bh * Math.abs(sy)));
        Rect visible = new Rect(rect);
        if (!shown || rect.isEmpty() || !visible.intersect(clip)) {
            visible.setEmpty();
        }
        pass.buffers.add(l);
        boolean above = pass.windowAt >= 0;
        if (!visible.isEmpty()) {
            pass.order.add(l);
        }
        int[] want = {rect.left, rect.top, rect.width(), rect.height(), bw, bh,
                (above ? 1 : 0) | (l.opaque ? 2 : 0), visible.left, visible.top,
                visible.width() > 0 ? visible.width() : 0,
                Float.floatToIntBits(visible.isEmpty() ? 0f : Math.min(1f, alpha))};
        if (visible.isEmpty()) {
            want[10] = 0;
        }
        if (l.placedIn == pass.window && java.util.Arrays.equals(want, l.placed)) {
            return;
        }
        if (visible.isEmpty() && l.placedIn != pass.window) {
            // Never shown here: nothing to unmap (it may still be placed in another window).
            if (l.placedIn != null) {
                unmap(l);
            }
            return;
        }
        Subsurface.place(l.handle, (ViewRoot) pass.window, rect.left, rect.top, rect.width(),
                rect.height(), bw, bh, above, l.opaque, visible, Math.min(1f, alpha));
        l.placedIn = pass.window;
        System.arraycopy(want, 0, l.placed, 0, want.length);
        pass.changed = true;
    }
}
