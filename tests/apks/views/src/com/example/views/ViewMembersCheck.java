package com.example.views;

import android.animation.Animator;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.util.Log;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.Gallery;
import android.widget.ListView;
import android.widget.Magnifier;
import android.widget.TextView;

/**
 * View members apps reach through transitions and older APIs: window ids, transition alpha
 * and visibility and the animation matrix (pixels of a drawing cache), ListView header lookup
 * before layout, TextView.getLayout of a view measured but not laid out, when setText lays
 * out again (AOSP's checkForRelayout), TextView errors, key
 * events for characters, a Gallery (laid out around its selection, unselected items drawn at
 * their static-transformation alpha) and ViewGroup's deprecated drawing-cache flags, the circular reveal, the magnifier (never shown), a floating
 * window's title layout with its pixel format, drag and drop (refused; DragEvent and the
 * shadow builder as values), display cutouts and rounded corners (none on a window; app-made
 * values), no status or navigation bar in any source an app can ask (the framework's bar
 * dimens by name, the window's insets, stable insets, its metrics and visible frame), ContentInfo, an ActionProvider's defaults, temporary detach, overscroll clamping,
 * fading edges, visible rects, views by content description, ImageView.setFrame from a
 * subclass, a KeyEvent through a Parcel, and dirty state, the transparent region, content
 * sensitivity, scroll bar drawables and the root surface control (none),
 * invalidation reaching each ancestor's onDescendantInvalidated (Compose's AndroidView
 * holders re-record their layer there), WindowManagerGlobal's mViews swapped for a spy, the
 * hidden ViewRootImpl as the decor view's parent (reached by a parent walk, getView), and
 * a disappearing view moved into an overlay, padding in RTL compatibility mode (the app
 * doesn't declare supportsRtl: explicit left/right padding beats start/end), and accessibility
 * node bounds clipped to the ancestors, with a view they hide entirely not visible to the user
 * (and one inside an empty group whose parent doesn't clip its children, as Compose's
 * AndroidView holders are, visible), and a TextView's node text as displayed (all caps), and a scroll capture search.
 * One log line each.
 */
final class ViewMembersCheck {
    private static final String TAG = "Views";

    private ViewMembersCheck() {
    }

    static void run(MainActivity a) {
        windowId(a);
        transitions(a);
        gallery(a);
        listHeaders(a);
        measuredLayout(a);
        textRelayout(a);
        errors(a);
        keyEvents();
        reveal(a);
        magnifier(a);
        dialogTitle(a);
        drag(a);
        cutout(a);
        systemBars(a);
        contentInfo();
        actionProvider(a);
        detachAndScroll(a);
        imageFrame(a);
        keyParcel();
        windowSurface(a);
        descendantInvalidated(a);
        rootViewsSpy(a);
        windowRoot(a);
        overlayMove(a);
        rtlPadding(a);
        clippedNodes(a);
        transformedNodeText(a);
        transformedLocation(a);
        scrollCapture(a);
    }

    private static final android.view.ScrollCaptureCallback CAPTURE =
            new android.view.ScrollCaptureCallback() {
                @Override
                public void onScrollCaptureSearch(android.os.CancellationSignal signal,
                        java.util.function.Consumer<android.graphics.Rect> onReady) {
                }

                @Override
                public void onScrollCaptureStart(android.view.ScrollCaptureSession session,
                        android.os.CancellationSignal signal, Runnable onReady) {
                }

                @Override
                public void onScrollCaptureImageRequest(android.view.ScrollCaptureSession session,
                        android.os.CancellationSignal signal, android.graphics.Rect area,
                        java.util.function.Consumer<android.graphics.Rect> onComplete) {
                }

                @Override
                public void onScrollCaptureEnd(Runnable onReady) {
                }
            };

    /**
     * Scroll capture search as AOSP (GeckoView sets a callback when attached, issue #5): only a
     * view with a callback is a target, at its offset with its visible rect; hints and
     * visibility leave it out.
     */
    private static void scrollCapture(MainActivity a) {
        FrameLayout root = new FrameLayout(a);
        View plain = new View(a);
        View page = new View(a);
        root.addView(plain);
        root.addView(page);
        root.layout(0, 0, 200, 300);
        plain.layout(0, 0, 200, 40);
        page.layout(0, 40, 200, 300);
        StringBuilder sb = new StringBuilder("scrollCapture none=" + captureSearch(root));
        page.setScrollCaptureCallback(CAPTURE);
        sb.append(" page=").append(captureSearch(root));
        page.setScrollCaptureHint(View.SCROLL_CAPTURE_HINT_EXCLUDE);
        sb.append(" excluded=").append(captureSearch(root));
        page.setScrollCaptureHint(View.SCROLL_CAPTURE_HINT_AUTO);
        root.setScrollCaptureHint(View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS);
        sb.append(" descendants=").append(captureSearch(root));
        root.setScrollCaptureHint(View.SCROLL_CAPTURE_HINT_AUTO);
        page.setVisibility(View.GONE);
        sb.append(" gone=").append(captureSearch(root));
        page.setVisibility(View.VISIBLE);
        page.setScrollCaptureCallback(null);
        sb.append(" cleared=").append(captureSearch(root));
        Log.d(TAG, sb.toString());
    }

    /** The targets a search from {@code root} finds, as "view@offset:rect" or "-". */
    private static String captureSearch(View root) {
        StringBuilder sb = new StringBuilder();
        root.dispatchScrollCaptureSearch(
                new android.graphics.Rect(0, 0, root.getWidth(), root.getHeight()),
                new android.graphics.Point(0, 0), t -> {
                    if (sb.length() > 0) {
                        sb.append(';');
                    }
                    sb.append(t.getContainingView() == root ? "root" : "child")
                            .append(t.getCallback() == CAPTURE ? "" : "?")
                            .append('@').append(t.getPositionInWindow().x).append(',')
                            .append(t.getPositionInWindow().y).append(':')
                            .append(t.getLocalVisibleRect().toShortString());
                });
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /**
     * getLocationInWindow/OnScreen/InSurface and transformMatrixToGlobal/ToLocal of a view
     * under scaled, rotated, translated and scrolled ancestors, against AOSP's formulas
     * (RenderProperties: translate(t + pivot) * rotate * scale * translate(-pivot); the
     * pivot is the center unless set; parents subtract their scroll).
     */
    private static void transformedLocation(MainActivity a) {
        ViewGroup content = a.findViewById(android.R.id.content);
        FrameLayout outer = new FrameLayout(a);
        FrameLayout inner = new FrameLayout(a);
        View leaf = new View(a);
        inner.addView(leaf);
        outer.addView(inner);
        content.addView(outer);
        outer.layout(10, 20, 410, 320);
        inner.layout(30, 40, 230, 190);
        leaf.layout(15, 25, 75, 65);
        outer.setScaleX(1.5f);
        outer.setScaleY(0.75f);
        outer.setRotation(30);
        outer.setTranslationX(7);
        outer.setTranslationY(-4);
        outer.setScrollX(3);
        inner.setPivotX(0);
        inner.setPivotY(10);
        inner.setScaleX(2);
        inner.setScaleY(2);
        inner.setRotation(-15);
        inner.setTranslationY(3);
        inner.setScrollY(5);
        leaf.setRotation(45);
        leaf.setScaleX(0.5f);
        leaf.setTranslationX(2);

        // Leaf's (0, 0) up to content's coordinates, then content's place in the window.
        double[] p = {0, 0};
        map(p, leaf);
        map(p, inner);
        map(p, outer);
        int[] base = new int[2];
        content.getLocationInWindow(base);
        long ex = Math.round(p[0] + base[0]);
        long ey = Math.round(p[1] + base[1]);
        int[] win = new int[2];
        leaf.getLocationInWindow(win);
        int[] screen = new int[2];
        leaf.getLocationOnScreen(screen);
        int[] contentScreen = new int[2];
        content.getLocationOnScreen(contentScreen);
        int[] surface = new int[2];
        leaf.getLocationInSurface(surface);

        Matrix global = new Matrix();
        leaf.transformMatrixToGlobal(global);
        float[] g = {0, 0};
        global.mapPoints(g);
        Matrix local = new Matrix();
        leaf.transformMatrixToLocal(local);
        float[] back = {g[0], g[1]};
        local.mapPoints(back);
        int[] detached = {9, 9};
        new View(a).getLocationInWindow(detached);
        content.removeView(outer);
        Log.d(TAG, "transformedLocation window=" + (win[0] == ex && win[1] == ey)
                + " screen=" + (screen[0] - win[0] == contentScreen[0] - base[0]
                        && screen[1] - win[1] == contentScreen[1] - base[1])
                + " surface=" + (surface[0] == win[0] && surface[1] == win[1])
                + " global=" + (Math.abs(g[0] - base[0] - p[0]) < 0.01
                        && Math.abs(g[1] - base[1] - p[1]) < 0.01)
                + " local=" + (Math.abs(back[0]) < 0.01 && Math.abs(back[1]) < 0.01)
                + " detached=" + detached[0] + "," + detached[1]
                + " at=" + win[0] + "," + win[1] + "/" + ex + "," + ey);
    }

    /** {@code p} from {@code v}'s coordinates to its parent's, by AOSP's formulas. */
    private static void map(double[] p, View v) {
        double px = v.isPivotSet() ? v.getPivotX() : v.getWidth() / 2.0;
        double py = v.isPivotSet() ? v.getPivotY() : v.getHeight() / 2.0;
        double r = Math.toRadians(v.getRotation());
        double x = (p[0] - px) * v.getScaleX();
        double y = (p[1] - py) * v.getScaleY();
        p[0] = x * Math.cos(r) - y * Math.sin(r) + px + v.getTranslationX() + v.getLeft();
        p[1] = x * Math.sin(r) + y * Math.cos(r) + py + v.getTranslationY() + v.getTop();
        ViewGroup parent = (ViewGroup) v.getParent();
        p[0] -= parent.getScrollX();
        p[1] -= parent.getScrollY();
    }

    private static void transformedNodeText(MainActivity a) {
        android.widget.Button b = new android.widget.Button(a);
        b.setText("Cancel");
        b.setAllCaps(true);
        Log.d(TAG, "nodeText " + b.createAccessibilityNodeInfo().getText() + " own="
                + b.getText());
    }

    private static void clippedNodes(MainActivity a) {
        ViewGroup content = a.findViewById(android.R.id.content);
        FrameLayout frame = new FrameLayout(a);
        View half = new View(a);
        View out = new View(a);
        frame.addView(half);
        frame.addView(out);
        content.addView(frame);
        frame.layout(0, 0, 100, 100);
        half.layout(0, 80, 100, 180);
        out.layout(0, 150, 100, 250);
        android.graphics.Rect f = new android.graphics.Rect();
        android.graphics.Rect h = new android.graphics.Rect();
        frame.createAccessibilityNodeInfo().getBoundsInScreen(f);
        android.view.accessibility.AccessibilityNodeInfo halfInfo =
                half.createAccessibilityNodeInfo();
        halfInfo.getBoundsInScreen(h);
        // An empty group under a parent that doesn't clip its children cuts nothing (AOSP
        // getChildVisibleRect).
        FrameLayout noClip = new FrameLayout(a);
        noClip.setClipChildren(false);
        FrameLayout empty = new FrameLayout(a);
        View held = new View(a);
        empty.addView(held);
        noClip.addView(empty);
        content.addView(noClip);
        noClip.layout(0, 0, 100, 100);
        empty.layout(0, 0, 0, 0);
        held.layout(0, 0, 50, 50);
        Log.d(TAG, "clippedNodes half=" + (h.top - f.top) + "-" + (h.bottom - f.top) + ","
                + halfInfo.isVisibleToUser() + " out="
                + out.createAccessibilityNodeInfo().isVisibleToUser() + " unclipped="
                + held.createAccessibilityNodeInfo().isVisibleToUser());
        content.removeView(frame);
        content.removeView(noClip);
    }

    private static void rtlPadding(MainActivity a) {
        View root = a.getLayoutInflater().inflate(R.layout.rtl_padding, null);
        View both = root.findViewById(R.id.pad_both);
        View start = root.findViewById(R.id.pad_start);
        Log.d(TAG, "rtlPadding left=" + both.getPaddingLeft() + "," + both.getPaddingRight()
                + " start=" + start.getPaddingLeft() + "," + start.getPaddingRight());
    }

    private static void windowId(MainActivity a) {
        View w1 = a.findViewById(R.id.w1);
        android.view.WindowId id = w1.getWindowId();
        id.registerFocusObserver(new android.view.WindowId.FocusObserver() {
            @Override
            public void onFocusGained(android.view.WindowId w) {
            }

            @Override
            public void onFocusLost(android.view.WindowId w) {
            }
        });
        Log.d(TAG, "windowId same=" + (id == a.findViewById(R.id.button).getWindowId())
                + " detached=" + new View(a).getWindowId());
    }

    /**
     * A red 10x10 child at the top left of a 20x20 parent, drawn into the parent's cache. At
     * alpha 0 the child shows nothing, but its onDraw still runs, as in AOSP (apps ready state
     * there before fading a view in: uHabits' time picker).
     */
    private static void transitions(MainActivity a) {
        FrameLayout parent = new FrameLayout(a);
        final int[] draws = new int[1];
        View child = new View(a) {
            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                draws[0]++;
            }
        };
        child.setBackgroundColor(Color.RED);
        parent.addView(child, new ViewGroup.LayoutParams(10, 10));
        int exactly = View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY);
        parent.measure(exactly, exactly);
        parent.layout(0, 0, 20, 20);
        parent.setDrawingCacheEnabled(true);
        Bitmap cache = parent.getDrawingCache();
        String plain = hex(cache.getPixel(5, 5));
        child.setTransitionAlpha(0f);
        int before = draws[0];
        String hidden = hex(parent.getDrawingCache().getPixel(5, 5));
        boolean drawnHidden = draws[0] > before;
        child.setTransitionAlpha(1f);
        Matrix m = new Matrix();
        m.setTranslate(10, 10);
        child.setAnimationMatrix(m);
        Bitmap moved = parent.getDrawingCache();
        String matrix = hex(moved.getPixel(5, 5)) + "," + hex(moved.getPixel(15, 15));
        child.setTransitionVisibility(View.INVISIBLE);
        boolean reused = moved == cache;
        parent.setDrawingCacheEnabled(false);
        Log.d(TAG, "transitions cache=" + plain + " alpha0=" + hidden + "," + drawnHidden
                + " alpha="
                + child.getTransitionAlpha() + " matrix=" + matrix + " visibility="
                + child.getVisibility() + "," + parent.isLayoutRequested() + " reused=" + reused
                + " disabled=" + parent.getDrawingCache());
    }

    /**
     * Three 40 px items in a 120 px Gallery, the second selected: it is centered, its
     * neighbors are drawn at the unselected alpha (0.5) through getChildStaticTransformation.
     */
    private static void gallery(MainActivity a) {
        Gallery g = new Gallery(a);
        g.setSpacing(0);
        g.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return 3;
            }

            @Override
            public Object getItem(int position) {
                return position;
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convert, ViewGroup parent) {
                View v = new View(a);
                v.setBackgroundColor(Color.RED);
                v.setLayoutParams(new Gallery.LayoutParams(40, 20));
                return v;
            }
        });
        g.setSelection(1);
        g.measure(View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY));
        g.layout(0, 0, 120, 20);
        g.setDrawingCacheEnabled(true);
        Bitmap px = g.getDrawingCache();
        String pixels = hex(px.getPixel(60, 10)) + "," + hex(px.getPixel(20, 10)) + ","
                + hex(px.getPixel(100, 10));
        g.setDrawingCacheEnabled(false);
        FrameLayout f = new FrameLayout(a);
        boolean defaults = f.isAnimationCacheEnabled() && f.isAlwaysDrawnWithCacheEnabled()
                && f.getPersistentDrawingCache() == ViewGroup.PERSISTENT_SCROLLING_CACHE;
        f.setAnimationCacheEnabled(false);
        f.setAlwaysDrawnWithCacheEnabled(false);
        f.setPersistentDrawingCache(ViewGroup.PERSISTENT_ALL_CACHES | 4);
        Log.d(TAG, "gallery children=" + g.getChildCount() + " selected="
                + g.getSelectedItemPosition() + " pixels=" + pixels + " caches=" + defaults + ","
                + f.isAnimationCacheEnabled() + "," + f.isAlwaysDrawnWithCacheEnabled() + ","
                + f.getPersistentDrawingCache());
    }

    private static void listHeaders(MainActivity a) {
        ListView list = new ListView(a);
        TextView header = new TextView(a);
        header.setId(View.generateViewId());
        header.setTag("head");
        list.addHeaderView(header);
        TextView footer = new TextView(a);
        footer.setId(View.generateViewId());
        list.addFooterView(footer);
        Log.d(TAG, "listHeaders byId=" + (list.findViewById(header.getId()) == header) + ","
                + (list.findViewById(footer.getId()) == footer) + " byTag="
                + (list.findViewWithTag("head") == header));
    }

    /** As in a ViewSwitcher's GONE child: measured, never laid out, then its text changes. */
    private static void measuredLayout(MainActivity a) {
        TextView t = new TextView(a);
        t.setText("one");
        String before = String.valueOf(t.getLayout());
        t.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        t.setText("two words");
        android.text.Layout layout = t.getLayout();
        Log.d(TAG, "measuredLayout before=" + before + " laidOut=" + t.isLaidOut() + " text="
                + layout.getText() + " lines=" + layout.getLineCount());
    }

    /**
     * AOSP's checkForRelayout: a laid-out TextView of fixed width gets new text without a layout
     * pass while its height stays (or is fixed), and requests one when its height or a
     * wrap_content width can change. Whether each setText left a layout requested.
     */
    private static void textRelayout(MainActivity a) {
        FrameLayout parent = new FrameLayout(a);
        TextView wide = new TextView(a);
        TextView fixed = new TextView(a);
        TextView wrap = new TextView(a);
        parent.addView(wide, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(fixed, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                60));
        parent.addView(wrap, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        for (TextView t : new TextView[] {wide, fixed, wrap}) {
            t.setText("0:01");
        }
        parent.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
        parent.layout(0, 0, 400, 400);
        StringBuilder out = new StringBuilder("textRelayout");
        wide.setText("0:02");
        out.append(" sameHeight=").append(wide.isLayoutRequested()).append(',')
                .append(wide.getLayout().getText());
        wide.setText("0:03\nmore");
        out.append(" taller=").append(wide.isLayoutRequested());
        fixed.setText("0:02\nmore");
        out.append(" fixedHeight=").append(fixed.isLayoutRequested()).append(',')
                .append(fixed.getLayout().getLineCount());
        wrap.setText("0:02");
        out.append(" wrapWidth=").append(wrap.isLayoutRequested());
        Log.d(TAG, out.toString());
    }

    private static void errors(MainActivity a) {
        EditText e = new EditText(a);
        e.setError("Bad");
        String set = e.getError() + "," + (e.getCompoundDrawables()[2] != null) + ","
                + e.getTooltipText();
        e.setError(null);
        Log.d(TAG, "error set=" + set + " cleared=" + e.getError() + ","
                + e.getCompoundDrawables()[2] + "," + e.getTooltipText());
    }

    private static void keyEvents() {
        KeyCharacterMap map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        StringBuilder sb = new StringBuilder("keyEvents aB=");
        for (KeyEvent e : map.getEvents("aB".toCharArray())) {
            sb.append(e.getKeyCode()).append(e.getAction() == KeyEvent.ACTION_DOWN ? 'd' : 'u')
                    .append(e.isShiftPressed() ? "s " : " ");
        }
        sb.append("none=").append(map.getEvents(new char[] {'一'}));
        Log.d(TAG, sb.toString());
    }

    private static void reveal(MainActivity a) {
        View v = new View(a);
        v.layout(0, 0, 20, 20);
        Animator anim = ViewAnimationUtils.createCircularReveal(v, 10, 10, 0, 20);
        anim.start();
        boolean running = v.getClipToOutline();
        android.graphics.Outline outline = new android.graphics.Outline();
        v.getOutlineProvider().getOutline(v, outline);
        anim.end();
        android.graphics.Rect r = new android.graphics.Rect();
        outline.getRect(r);
        Log.d(TAG, "reveal clip=" + running + "," + v.getClipToOutline() + " start=" + r
                + " provider=" + (v.getOutlineProvider()
                        == android.view.ViewOutlineProvider.BACKGROUND));
    }

    private static void magnifier(MainActivity a) {
        Magnifier m = new Magnifier.Builder(a.findViewById(R.id.w1)).setSize(80, 40).build();
        m.show(10, 10);
        Log.d(TAG, "magnifier position=" + m.getPosition() + " size=" + m.getWidth() + "x"
                + m.getHeight() + " zoom=" + m.getZoom() + " source=" + m.getSourceWidth());
        m.dismiss();
    }

    /** A floating window with a title: framework dialog_title_material as its decor layout. */
    private static void dialogTitle(MainActivity a) {
        Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        d.setTitle("Titled");
        d.setContentView(new View(a));
        d.getWindow().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        TextView title = d.findViewById(android.R.id.title);
        Log.d(TAG, "dialogTitle title=" + title.getText() + " format="
                + d.getWindow().getAttributes().format);
    }

    private static void drag(MainActivity a) {
        View w1 = a.findViewById(R.id.w1);
        android.content.ClipData clip = android.content.ClipData.newPlainText("label", "text");
        boolean started = w1.startDragAndDrop(clip, new View.DragShadowBuilder(w1), null, 0);
        View.DragShadowBuilder shadow = new View.DragShadowBuilder(w1);
        android.graphics.Point size = new android.graphics.Point();
        android.graphics.Point touch = new android.graphics.Point();
        shadow.onProvideShadowMetrics(size, touch);
        // A DragEvent as AOSP parcels one: action, x, y, offsets, flags, result, clip, desc.
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeInt(android.view.DragEvent.ACTION_DROP);
        p.writeFloat(12.5f);
        p.writeFloat(7f);
        p.writeFloat(0f);
        p.writeFloat(0f);
        p.writeInt(0);
        p.writeInt(1);
        p.writeInt(1);
        clip.writeToParcel(p, 0);
        p.writeInt(1);
        clip.getDescription().writeToParcel(p, 0);
        p.writeInt(0);
        p.writeInt(0);
        p.setDataPosition(0);
        android.view.DragEvent e = android.view.DragEvent.CREATOR.createFromParcel(p);
        p.recycle();
        Log.d(TAG, "drag started=" + started + " shadow=" + size.x + "x" + size.y + "@" + touch.x
                + "," + touch.y + " view=" + (shadow.getView() == w1) + " event=" + e.getAction()
                + "," + e.getX() + "," + e.getY() + "," + e.getResult() + ","
                + e.getClipData().getItemAt(0).getText() + ","
                + e.getClipDescription().getLabel() + "," + e.getLocalState()
                + " permissions=" + a.requestDragAndDropPermissions(e));
    }

    private static void cutout(MainActivity a) {
        android.view.DisplayCutout c = new android.view.DisplayCutout(
                android.graphics.Insets.of(0, 80, 0, 0), null,
                new android.graphics.Rect(400, 0, 680, 80), null, null);
        android.view.DisplayCutout old = new android.view.DisplayCutout(
                new android.graphics.Rect(0, 0, 0, 60),
                java.util.Collections.singletonList(new android.graphics.Rect(300, 1860, 500, 1920)));
        android.graphics.Path path = new android.graphics.Path();
        android.view.DisplayCutout built = new android.view.DisplayCutout.Builder()
                .setSafeInsets(android.graphics.Insets.of(0, 80, 0, 0))
                .setBoundingRectTop(new android.graphics.Rect(400, 0, 680, 80))
                .setCutoutPath(path).build();
        android.view.RoundedCorner corner = new android.view.RoundedCorner(
                android.view.RoundedCorner.POSITION_TOP_RIGHT, 40, 1040, 40);
        android.view.WindowInsets insets = a.getWindow().getDecorView().getRootWindowInsets();
        Log.d(TAG, "cutout window=" + (insets == null ? "no insets" : insets.getDisplayCutout()
                + "," + insets.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT))
                + " top=" + c.getSafeInsetTop() + " rects=" + c.getBoundingRects()
                + " left=" + c.getBoundingRectLeft().isEmpty() + " waterfall="
                + c.getWaterfallInsets() + " path=" + c.getCutoutPath() + " old="
                + old.getSafeInsetBottom() + "," + old.getBoundingRectBottom().left
                + " built=" + built.equals(c) + "," + (built.getCutoutPath() == path)
                + " corner=" + corner.getPosition() + "," + corner.getRadius() + ","
                + corner.getCenter());
    }

    /**
     * The window shows no status or navigation bar, so every source an app can ask agrees:
     * the bar heights and width read by name (as Grab's and Instagram's headers do), the root
     * insets (shown, ignoring visibility, stable, legacy system window), the window metrics'
     * insets, the cutout and the visible display frame.
     */
    private static void systemBars(MainActivity a) {
        android.content.res.Resources res = a.getResources();
        StringBuilder dimens = new StringBuilder();
        for (String name : new String[] {"status_bar_height", "status_bar_height_portrait",
                "status_bar_height_landscape", "navigation_bar_height",
                "navigation_bar_height_landscape", "navigation_bar_width",
                "navigation_bar_frame_height"}) {
            int id = res.getIdentifier(name, "dimen", "android");
            dimens.append(dimens.length() == 0 ? "" : ",")
                    .append(id == 0 ? "missing" : String.valueOf(res.getDimensionPixelSize(id)));
        }
        int showNav = res.getIdentifier("config_showNavigationBar", "bool", "android");
        View decor = a.getWindow().getDecorView();
        android.view.WindowInsets root = decor.getRootWindowInsets();
        int status = android.view.WindowInsets.Type.statusBars();
        int nav = android.view.WindowInsets.Type.navigationBars();
        int bars = android.view.WindowInsets.Type.systemBars()
                | android.view.WindowInsets.Type.displayCutout();
        android.view.WindowInsets metrics =
                a.getWindowManager().getCurrentWindowMetrics().getWindowInsets();
        android.graphics.Rect frame = new android.graphics.Rect();
        decor.getWindowVisibleDisplayFrame(frame);
        Log.d(TAG, "systemBars dimens=" + dimens + " showNav="
                + (showNav != 0 && res.getBoolean(showNav))
                + " root=" + root.getInsets(status) + "," + root.getInsets(nav) + ","
                + root.getInsetsIgnoringVisibility(bars).equals(android.graphics.Insets.NONE)
                + " stable=" + root.getStableInsets().equals(android.graphics.Insets.NONE)
                + " system=" + root.getSystemWindowInsets().equals(android.graphics.Insets.NONE)
                + " metrics=" + metrics.getInsetsIgnoringVisibility(bars)
                        .equals(android.graphics.Insets.NONE)
                + " cutout=" + a.getDisplay().getCutout() + "," + root.getDisplayCutout()
                + " frame=" + (frame.top == 0 && frame.bottom == decor.getHeight()));
    }

    private static void contentInfo() {
        android.content.ClipData clip = android.content.ClipData.newPlainText("l", "pasted");
        android.os.Bundle extras = new android.os.Bundle();
        extras.putInt("k", 3);
        android.view.ContentInfo info = new android.view.ContentInfo.Builder(clip,
                android.view.ContentInfo.SOURCE_CLIPBOARD)
                .setFlags(android.view.ContentInfo.FLAG_CONVERT_TO_PLAIN_TEXT)
                .setLinkUri(android.net.Uri.parse("https://x.org/a"))
                .setExtras(extras).build();
        android.os.Parcel p = android.os.Parcel.obtain();
        info.writeToParcel(p, 0);
        p.setDataPosition(0);
        android.view.ContentInfo back = android.view.ContentInfo.CREATOR.createFromParcel(p);
        p.recycle();
        android.view.ContentInfo copy = new android.view.ContentInfo.Builder(info)
                .setSource(android.view.ContentInfo.SOURCE_APP).build();
        String bad;
        try {
            new android.view.ContentInfo.Builder(clip, 9).build();
            bad = "accepted";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        Log.d(TAG, "contentInfo " + info.getSource() + "," + info.getFlags() + ","
                + info.getLinkUri() + "," + info.getExtras().getInt("k") + " parcel="
                + back.getClip().getItemAt(0).getText() + "," + back.getSource() + ","
                + back.getLinkUri() + "," + back.getExtras().getInt("k") + " copy="
                + copy.getSource() + "," + (copy.getClip() == clip) + " badSource=" + bad);
    }

    private static void actionProvider(MainActivity a) {
        final View action = new View(a);
        final boolean[] visible = {true};
        android.view.ActionProvider provider = new android.view.ActionProvider(a) {
            @Override
            @SuppressWarnings("deprecation")
            public View onCreateActionView() {
                return action;
            }

            @Override
            public boolean overridesItemVisibility() {
                return true;
            }

            @Override
            public boolean isVisible() {
                return visible[0];
            }
        };
        final StringBuilder changes = new StringBuilder();
        provider.setVisibilityListener(new android.view.ActionProvider.VisibilityListener() {
            @Override
            public void onActionProviderVisibilityChanged(boolean isVisible) {
                changes.append(isVisible);
            }
        });
        visible[0] = false;
        provider.refreshVisibility();
        android.widget.PopupMenu popup = new android.widget.PopupMenu(a, action);
        android.view.MenuItem item = popup.getMenu().add("Item");
        item.setActionProvider(provider);
        Log.d(TAG, "actionProvider view=" + (provider.onCreateActionView(item) == action)
                + " subMenu=" + provider.hasSubMenu() + " default="
                + provider.onPerformDefaultAction() + " changes=" + changes
                + " itemVisible=" + item.isVisible() + " itemView=" + (item.getActionView() == action));
    }

    /** RecyclerView-style temporary detach, overscroll, fading edges, visible rects, text. */
    private static void detachAndScroll(MainActivity a) {
        final StringBuilder calls = new StringBuilder();
        FrameLayout parent = new FrameLayout(a);
        View child = new View(a) {
            @Override
            public void onStartTemporaryDetach() {
                super.onStartTemporaryDetach();
                calls.append("start:").append(isTemporarilyDetached()).append(' ');
            }

            @Override
            public void onFinishTemporaryDetach() {
                super.onFinishTemporaryDetach();
                calls.append("finish:").append(isTemporarilyDetached());
            }
        };
        child.setContentDescription("Delete row");
        parent.addView(child);
        parent.dispatchStartTemporaryDetach();
        parent.dispatchFinishTemporaryDetach();

        OverScroller scroller = new OverScroller(a);
        scroller.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        boolean clamped = scroller.over(50);
        int[] scrolled = scroller.scrolled;

        View faded = new View(a);
        faded.setVerticalFadingEdgeEnabled(true);

        java.util.ArrayList<View> found = new java.util.ArrayList<>();
        parent.findViewsWithText(found, "delete", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);

        View w1 = a.findViewById(R.id.w1);
        android.graphics.Rect r = new android.graphics.Rect(0, 0, w1.getWidth(), w1.getHeight());
        android.graphics.Point offset = new android.graphics.Point();
        boolean visible = ((ViewGroup) w1.getParent()).getChildVisibleRect(w1, r, offset);
        android.graphics.Rect global = new android.graphics.Rect();
        w1.getGlobalVisibleRect(global);

        android.view.ViewConfiguration vc = android.view.ViewConfiguration.get(a);
        float density = a.getResources().getDisplayMetrics().density;
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        child.forceHasOverlappingRendering(false);
        Log.d(TAG, "detachAndScroll detach=" + calls + " now=" + child.isTemporarilyDetached()
                + " overScroll=" + clamped + "," + scrolled[0] + "," + scrolled[1] + ","
                + scrolled[2] + scrolled[3] + " fading=" + faded.isVerticalFadingEdgeEnabled()
                + "," + faded.isHorizontalFadingEdgeEnabled() + " found=" + found.size()
                + " visibleRect=" + visible + "," + r.equals(global) + "," + offset
                + " overlapping=" + child.getHasOverlappingRendering() + ","
                + w1.getHasOverlappingRendering() + " handwriting="
                + (vc.getScaledHandwritingSlop() == (int) (2 * density + 0.5f)) + ","
                + (vc.getScaledHandwritingGestureLineMargin() == (int) (16 * density + 0.5f))
                + " cache=" + (vc.getScaledMaximumDrawingCacheSize()
                        == 4 * dm.widthPixels * dm.heightPixels));
    }

    /** A subclass's setFrame override reaching ImageView's, which fits the drawable. */
    private static void imageFrame(MainActivity a) {
        FramedImage image = new FramedImage(a);
        image.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        image.setImageDrawable(new android.graphics.drawable.ColorDrawable(Color.RED) {
            @Override
            public int getIntrinsicWidth() {
                return 10;
            }

            @Override
            public int getIntrinsicHeight() {
                return 10;
            }
        });
        boolean first = image.place(0, 0, 40, 30);
        boolean again = image.place(0, 0, 40, 30);
        Log.d(TAG, "imageFrame changed=" + first + "," + again + " size=" + image.getWidth()
                + "x" + image.getHeight() + " drawable=" + image.getDrawable().getBounds());
    }

    private static void keyParcel() {
        KeyEvent k = new KeyEvent(5, 9, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A, 2,
                KeyEvent.META_SHIFT_ON, 3, 40, KeyEvent.FLAG_FROM_SYSTEM,
                android.view.InputDevice.SOURCE_GAMEPAD);
        android.os.Parcel p = android.os.Parcel.obtain();
        k.writeToParcel(p, 0);
        p.setDataPosition(0);
        KeyEvent back = KeyEvent.CREATOR.createFromParcel(p);
        p.recycle();
        Log.d(TAG, "keyParcel " + back.getDownTime() + "," + back.getEventTime() + ","
                + back.getAction() + "," + back.getKeyCode() + "," + back.getRepeatCount() + ","
                + back.getMetaState() + "," + back.getDeviceId() + "," + back.getScanCode() + ","
                + back.getFlags() + "," + back.getSource() + " gamepad="
                + KeyEvent.isGamepadButton(KeyEvent.KEYCODE_BUTTON_A) + ","
                + KeyEvent.isGamepadButton(KeyEvent.KEYCODE_A) + " media="
                + KeyEvent.isMediaSessionKey(KeyEvent.KEYCODE_MEDIA_PLAY) + ","
                + KeyEvent.isMediaSessionKey(KeyEvent.KEYCODE_VOLUME_UP));
    }

    private static void windowSurface(MainActivity a) {
        View w1 = a.findViewById(R.id.w1);
        w1.invalidate();
        boolean dirty = w1.isDirty();
        int[] at = new int[2];
        w1.getLocationInWindow(at);
        android.graphics.Region region = new android.graphics.Region(0, 0, 10000, 10000);
        w1.gatherTransparentRegion(region);
        boolean covered = !region.contains(at[0] + w1.getWidth() / 2, at[1] + w1.getHeight() / 2)
                && region.contains(at[0] + w1.getWidth() + 1, at[1] + w1.getHeight() / 2);
        boolean auto = w1.isContentSensitive();
        w1.setContentSensitivity(View.CONTENT_SENSITIVITY_SENSITIVE);
        android.graphics.drawable.ColorDrawable thumb =
                new android.graphics.drawable.ColorDrawable(Color.RED);
        w1.setVerticalScrollbarThumbDrawable(thumb);
        Log.d(TAG, "windowSurface dirty=" + dirty + " covered=" + covered + " sensitive=" + auto
                + "," + w1.isContentSensitive() + "," + w1.getContentSensitivity()
                + " thumb=" + (w1.getVerticalScrollbarThumbDrawable() == thumb)
                + " root=" + (w1.getRootSurfaceControl() != null));
        w1.setContentSensitivity(View.CONTENT_SENSITIVITY_AUTO);
    }

    private static void descendantInvalidated(MainActivity a) {
        final StringBuilder heard = new StringBuilder();
        final View leaf = new View(a);
        final FrameLayout inner = new FrameLayout(a);
        FrameLayout outer = new FrameLayout(a) {
            @Override
            public void onDescendantInvalidated(View child, View target) {
                heard.append(child == inner).append(',').append(target == leaf).append(' ');
                super.onDescendantInvalidated(child, target);
            }
        };
        inner.addView(leaf, 10, 10);
        outer.addView(inner);
        ViewGroup content = a.findViewById(android.R.id.content);
        content.addView(outer);
        // As on Android, a view invalidates its ancestors once laid out and drawn (one not yet
        // drawn, with an invalidation pending since it was added, does nothing).
        outer.measure(View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY));
        outer.layout(0, 0, 20, 20);
        outer.draw(new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(20, 20, android.graphics.Bitmap.Config.ARGB_8888)));
        heard.setLength(0);
        leaf.invalidate();
        Log.d(TAG, "descendantInvalidated heard=" + heard.toString().trim()
                + " innerDirty=" + inner.isDirty());
        content.removeView(outer);
    }

    /** Overscrolls by {@code dy} from 90 of a 0..100 range with 20 px of overscroll. */
    /**
     * Square's Curtains (under LeakCanary) swaps WindowManagerGlobal's hidden mViews for a list
     * of its own to hear root views come and go: a dialog shown and dismissed is heard.
     */
    @SuppressWarnings("unchecked")
    private static void rootViewsSpy(MainActivity a) {
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object instance = global.getMethod("getInstance").invoke(null);
            java.lang.reflect.Field field = global.getDeclaredField("mViews");
            field.setAccessible(true);
            java.util.ArrayList<View> views = (java.util.ArrayList<View>) field.get(instance);
            final StringBuilder heard = new StringBuilder();
            field.set(instance, new java.util.ArrayList<View>(views) {
                @Override
                public boolean add(View v) {
                    heard.append(" +").append(v.getClass().getSimpleName());
                    return super.add(v);
                }

                @Override
                public View remove(int index) {
                    View v = super.remove(index);
                    heard.append(" -").append(v.getClass().getSimpleName());
                    return v;
                }
            });
            Dialog dialog = new Dialog(a);
            dialog.setContentView(new View(a));
            dialog.show();
            dialog.dismiss();
            field.set(instance, views);
            Log.d(TAG, "rootViews windows=" + !views.isEmpty() + " heard=" + heard);
        } catch (ReflectiveOperationException e) {
            Log.d(TAG, "rootViews " + e);
        }
    }

    /**
     * The decor view's parent is the hidden android.view.ViewRootImpl, as on Android: Instagram
     * walks a view's parents until one is a ViewRootImpl and casts every other one to View.
     * Its hidden getView() answers the decor view.
     */
    private static void windowRoot(MainActivity a) {
        try {
            Class<?> rootImpl = Class.forName("android.view.ViewRootImpl");
            View decor = a.getWindow().getDecorView();
            android.view.ViewParent p = a.findViewById(R.id.w1).getParent();
            int depth = 1;
            while (!rootImpl.isInstance(p)) {
                p = ((View) p).getParent();
                depth++;
            }
            Object view = rootImpl.getMethod("getView").invoke(p);
            Log.d(TAG, "windowRoot decorParent=" + (p == decor.getParent()) + " getView="
                    + (view == decor) + " depth=" + depth);
        } catch (ReflectiveOperationException e) {
            Log.d(TAG, "windowRoot " + e);
        }
    }

    /**
     * A view moved into a ViewGroupOverlay while its old parent still animates it out (it stays
     * attached as a disappearing child), as Spotify moves its loading view: AOSP's
     * OverlayViewGroup.add attaches it again (onAttachedToWindow twice, no detach between).
     */
    private static void overlayMove(MainActivity a) {
        ViewGroup content = a.findViewById(android.R.id.content);
        FrameLayout parent = new FrameLayout(a);
        content.addView(parent);
        final int[] calls = new int[2];
        View child = new View(a) {
            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                calls[0]++;
            }

            @Override
            protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                calls[1]++;
            }
        };
        parent.addView(child);
        child.startAnimation(new android.view.animation.AlphaAnimation(1, 0));
        content.getOverlay().add(child);
        Log.d(TAG, "overlayMove attached=" + calls[0] + " detached=" + calls[1] + " now="
                + child.isAttachedToWindow() + " moved=" + (child.getParent() != parent));
        content.getOverlay().remove(child);
        content.removeView(parent);
    }

    private static final class OverScroller extends View {
        final int[] scrolled = new int[4];

        OverScroller(android.content.Context c) {
            super(c);
        }

        boolean over(int dy) {
            return overScrollBy(0, dy, 0, 90, 0, 100, 0, 20, true);
        }

        @Override
        protected void onOverScrolled(int x, int y, boolean cx, boolean cy) {
            scrolled[0] = x;
            scrolled[1] = y;
            scrolled[2] = cx ? 1 : 0;
            scrolled[3] = cy ? 1 : 0;
        }
    }

    private static final class FramedImage extends android.widget.ImageView {
        FramedImage(android.content.Context c) {
            super(c);
        }

        boolean place(int l, int t, int r, int b) {
            return setFrame(l, t, r, b);
        }
    }

    private static String hex(int color) {
        return Integer.toHexString(color);
    }
}
