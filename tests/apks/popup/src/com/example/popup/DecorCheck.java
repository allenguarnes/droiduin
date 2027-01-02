package com.example.popup;

import android.app.ActionBar;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.FrameLayout;

/**
 * The window decor as AOSP's PhoneWindow builds it (-Dpopup.decor=<mode>, headless). Logs
 * "decor <depth> <class>[#<id>] <left> <top> <right> <bottom>" for every view from the decor
 * down to the content, after the first layout:
 * <ul>
 * <li>{@code toolbar}: Theme.DeviceDefault.Light, whose action bar gets screen_toolbar
 *     (ActionBarOverlayLayout, the ActionBarContainer and its Toolbar over the content, which
 *     edge-to-edge enforcement at targetSdk 35 lays out under the bar); then
 *     {@code ActionBar.hide()}, and after its animation "decor hidden showing=<b>
 *     container=<visibility> content <top>";</li>
 * <li>{@code optout}: the same theme opting out of edge-to-edge enforcement
 *     ({@code windowOptOutEdgeToEdgeEnforcement}): the content below the bar;</li>
 * <li>{@code stable}: the opted-out theme with {@code SYSTEM_UI_FLAG_LAYOUT_STABLE} on the
 *     decor (as androidx's {@code WindowCompat.setDecorFitsSystemWindows(false)} sets it): the
 *     window reports the flag ("decor stable window=<flags>") and the content lays out under
 *     the bar;</li>
 * <li>{@code overlay}: the same with FEATURE_ACTION_BAR_OVERLAY (the content under the bar);
 *     </li>
 * <li>{@code title}: Theme.Light, a title and no action bar: screen_title's title bar;</li>
 * <li>{@code foreground}: a FrameLayout whose fill-gravity foreground has padding (10, 20,
 *     30, 40) lays its child out inside it: "decor foreground child <l> <t> <r> <b>".</li>
 * <li>{@code fits}, {@code fitsoptout}: a theme that sets {@code fitsSystemWindows}, which
 *     reaches every view, edge to edge and not: "decor fits outer <padding> inner <padding>
 *     decor <padding>" of two nested views given padding 1 2 3 4, and of the decor, whose
 *     background has padding 10 20 30 40.</li>
 * <li>{@code active}: {@code Window.isActive}, which React Native's modal asks of its dialog:
 *     "decor active created=<b> resumed=<b> dialog=<b>" of the Activity's window in onCreate
 *     and once laid out, and of a shown Dialog's; then "decor active children=<b> <b> <b>" of
 *     the Activity's {@code hasChildren} and of two windows it contains, the second one made
 *     active after the first.</li>
 * </ul>
 * Then finishes.
 */
final class DecorCheck {
    private static final String TAG = "Popup";

    private DecorCheck() {}

    /** Before {@code super.onCreate}: the mode's theme. */
    static void theme(Activity activity, String mode) {
        if (mode.equals("title")) {
            activity.setTheme(android.R.style.Theme_Light);
        } else if (mode.equals("fits")) {
            activity.setTheme(R.style.DecorFits);
        } else if (mode.equals("fitsoptout")) {
            activity.setTheme(R.style.DecorFitsOptOut);
        } else if (mode.equals("optout") || mode.equals("stable")) {
            activity.setTheme(R.style.DecorOptOut);
        } else {
            activity.setTheme(android.R.style.Theme_DeviceDefault_Light);
        }
    }

    static void run(final Activity activity, final String mode) {
        if (mode.equals("overlay")) {
            activity.requestWindowFeature(Window.FEATURE_ACTION_BAR_OVERLAY);
        }
        final FrameLayout content = new FrameLayout(activity);
        final View child = new View(activity);
        content.addView(child, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final boolean fits = mode.startsWith("fits");
        final boolean activeInOnCreate = activity.getWindow().isActive();
        if (fits) {
            content.setPadding(1, 2, 3, 4);
            child.setPadding(1, 2, 3, 4);
            activity.getWindow().setBackgroundDrawable(
                    new InsetDrawable(new ColorDrawable(0xffffffff), 10, 20, 30, 40));
        }
        if (mode.equals("foreground")) {
            content.setForeground(new InsetDrawable(new ColorDrawable(0x40000000),
                    10, 20, 30, 40));
            // AOSP's FrameLayout takes the foreground's padding when its gravity becomes FILL.
            content.setForegroundGravity(Gravity.TOP);
            content.setForegroundGravity(Gravity.FILL);
        }
        activity.setTitle("Decor");
        activity.setContentView(content);
        final View decor = activity.getWindow().getDecorView();
        if (mode.equals("stable")) {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        content.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        content.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        if (mode.equals("foreground")) {
                            Log.d(TAG, "decor foreground child " + child.getLeft() + " "
                                    + child.getTop() + " " + child.getRight() + " "
                                    + child.getBottom());
                            activity.finish();
                            return;
                        }
                        if (fits) {
                            Log.d(TAG, "decor fits outer " + padding(content) + " inner "
                                    + padding(child) + " decor " + padding(decor));
                            activity.finish();
                            return;
                        }
                        if (mode.equals("active")) {
                            logActive(activity, activeInOnCreate);
                            activity.finish();
                            return;
                        }
                        log(decor, 0);
                        if (mode.equals("stable")) {
                            Log.d(TAG, "decor stable window=" + child.getWindowSystemUiVisibility());
                        }
                        if (!mode.equals("toolbar")) {
                            activity.finish();
                            return;
                        }
                        final ActionBar bar = activity.getActionBar();
                        bar.hide();
                        decor.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                final View container = decor.findViewById(
                                        activity.getResources().getIdentifier(
                                                "action_bar_container", "id", "android"));
                                final View frame = decor.findViewById(android.R.id.content);
                                Log.d(TAG, "decor hidden showing=" + bar.isShowing()
                                        + " container=" + container.getVisibility()
                                        + " content " + frame.getTop());
                                activity.finish();
                            }
                        }, 1000);
                    }
                });
    }

    private static void logActive(Activity activity, boolean created) {
        final Window window = activity.getWindow();
        final Dialog dialog = new Dialog(activity);
        dialog.setContentView(new View(activity));
        dialog.show();
        Log.d(TAG, "decor active created=" + created + " resumed=" + window.isActive()
                + " dialog=" + dialog.getWindow().isActive());
        dialog.dismiss();
        final Window first = new Dialog(activity).getWindow();
        final Window second = new Dialog(activity).getWindow();
        first.setContainer(window);
        second.setContainer(window);
        first.makeActive();
        second.makeActive();
        Log.d(TAG, "decor active children=" + window.hasChildren() + " " + first.isActive()
                + " " + second.isActive());
    }

    private static String padding(View v) {
        return v.getPaddingLeft() + " " + v.getPaddingTop() + " " + v.getPaddingRight() + " "
                + v.getPaddingBottom();
    }

    private static void log(View view, int depth) {
        String id = "";
        if (view.getId() != View.NO_ID) {
            try {
                id = "#" + view.getResources().getResourceEntryName(view.getId());
            } catch (android.content.res.Resources.NotFoundException e) {
                id = "#" + view.getId();
            }
        }
        Log.d(TAG, "decor " + depth + " " + view.getClass().getSimpleName() + id + " "
                + view.getLeft() + " " + view.getTop() + " " + view.getRight() + " "
                + view.getBottom() + (view.getVisibility() == View.GONE ? " gone" : ""));
        if (view instanceof ViewGroup && view.getId() != android.R.id.content) {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                log(group.getChildAt(i), depth + 1);
            }
        }
    }
}
