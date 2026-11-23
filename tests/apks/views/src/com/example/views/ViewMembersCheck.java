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
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.Magnifier;
import android.widget.TextView;

/**
 * View members apps reach through transitions and older APIs: window ids, transition alpha
 * and visibility and the animation matrix (pixels of a drawing cache), ListView header lookup
 * before layout, TextView.getLayout of a view measured but not laid out, TextView errors, key
 * events for characters, the circular reveal, the magnifier (never shown) and a floating
 * window's title layout with its pixel format. One log line each.
 */
final class ViewMembersCheck {
    private static final String TAG = "Views";

    private ViewMembersCheck() {
    }

    static void run(MainActivity a) {
        windowId(a);
        transitions(a);
        listHeaders(a);
        measuredLayout(a);
        errors(a);
        keyEvents();
        reveal(a);
        magnifier(a);
        dialogTitle(a);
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

    /** A red 10x10 child at the top left of a 20x20 parent, drawn into the parent's cache. */
    private static void transitions(MainActivity a) {
        FrameLayout parent = new FrameLayout(a);
        View child = new View(a);
        child.setBackgroundColor(Color.RED);
        parent.addView(child, new ViewGroup.LayoutParams(10, 10));
        int exactly = View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY);
        parent.measure(exactly, exactly);
        parent.layout(0, 0, 20, 20);
        parent.setDrawingCacheEnabled(true);
        Bitmap cache = parent.getDrawingCache();
        String plain = hex(cache.getPixel(5, 5));
        child.setTransitionAlpha(0f);
        String hidden = hex(parent.getDrawingCache().getPixel(5, 5));
        child.setTransitionAlpha(1f);
        Matrix m = new Matrix();
        m.setTranslate(10, 10);
        child.setAnimationMatrix(m);
        Bitmap moved = parent.getDrawingCache();
        String matrix = hex(moved.getPixel(5, 5)) + "," + hex(moved.getPixel(15, 15));
        child.setTransitionVisibility(View.INVISIBLE);
        boolean reused = moved == cache;
        parent.setDrawingCacheEnabled(false);
        Log.d(TAG, "transitions cache=" + plain + " alpha0=" + hidden + " alpha="
                + child.getTransitionAlpha() + " matrix=" + matrix + " visibility="
                + child.getVisibility() + "," + parent.isLayoutRequested() + " reused=" + reused
                + " disabled=" + parent.getDrawingCache());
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

    private static String hex(int color) {
        return Integer.toHexString(color);
    }
}
