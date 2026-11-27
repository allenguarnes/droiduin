package com.example.popup;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ActionMenuView;
import android.widget.LinearLayout;
import android.widget.Toolbar;

/**
 * Standalone {@link Toolbar}s laid out as AOSP lays them out (-Dpopup.toolbar=1, headless):
 * logs "toolbar <name> <child> <left> <top> <right> <bottom>" in the toolbar's coordinates for
 * a toolbar with a navigation icon, title, subtitle, two action items and an overflow item;
 * the heights of an empty toolbar and of an empty collapsible one (as tabs make it); and how
 * many of five ifRoom items get action buttons at 360 dp and at 600 dp screen widths
 * (ActionBarPolicy's max action buttons). Then finishes.
 */
final class ToolbarCheck {
    private static final String TAG = "Popup";

    private ToolbarCheck() {}

    static void run(final Activity activity) {
        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);

        final Toolbar full = new Toolbar(activity);
        final TypedArray a = activity.obtainStyledAttributes(
                new int[] {android.R.attr.homeAsUpIndicator});
        full.setNavigationIcon(a.getDrawable(0));
        a.recycle();
        full.setTitle("Title");
        full.setSubtitle("Subtitle");
        final Menu menu = full.getMenu();
        menu.add(0, 1, 0, "One").setIcon(icon()).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 2, 0, "Two").setIcon(icon()).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 3, 0, "Three");
        column.addView(full);

        final Toolbar empty = new Toolbar(activity);
        column.addView(empty);
        final Toolbar collapsible = new Toolbar(activity);
        try {
            Toolbar.class.getMethod("setCollapsible", boolean.class).invoke(collapsible, true);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        column.addView(collapsible);

        final Toolbar narrow = ifRoomToolbar(activity, 360);
        column.addView(narrow);
        final Toolbar wide = ifRoomToolbar(activity, 600);
        column.addView(wide);

        activity.setContentView(column);
        column.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        column.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        Log.d(TAG, "toolbar full " + full.getWidth() + "x" + full.getHeight());
                        logChildren("full", full);
                        Log.d(TAG, "toolbar empty height " + empty.getHeight());
                        Log.d(TAG, "toolbar collapsible height " + collapsible.getHeight());
                        Log.d(TAG, "toolbar actions 360dp " + actionButtons(narrow)
                                + " 600dp " + actionButtons(wide));
                        activity.finish();
                    }
                });
    }

    private static Toolbar ifRoomToolbar(Activity activity, int widthDp) {
        final Configuration config = new Configuration(
                activity.getResources().getConfiguration());
        config.screenWidthDp = widthDp;
        config.smallestScreenWidthDp = widthDp;
        final Context context = activity.createConfigurationContext(config);
        final Toolbar toolbar = new Toolbar(new android.view.ContextThemeWrapper(context,
                android.R.style.Theme_Material_Light_NoActionBar));
        for (int i = 0; i < 5; i++) {
            toolbar.getMenu().add(0, 10 + i, 0, "Item " + i).setIcon(icon())
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        }
        return toolbar;
    }

    /** A 24x24 icon. */
    private static Drawable icon() {
        final ShapeDrawable d = new ShapeDrawable();
        d.setIntrinsicWidth(24);
        d.setIntrinsicHeight(24);
        d.getPaint().setColor(0xff202020);
        return d;
    }

    /** The action menu's children that are not the overflow button. */
    private static int actionButtons(Toolbar toolbar) {
        final ActionMenuView menu = actionMenu(toolbar);
        int n = 0;
        for (int i = 0; i < menu.getChildCount(); i++) {
            final View child = menu.getChildAt(i);
            if (child.getContentDescription() == null
                    || !child.getContentDescription().toString().equals("More options")) {
                n++;
            }
        }
        return n;
    }

    private static ActionMenuView actionMenu(Toolbar toolbar) {
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            if (toolbar.getChildAt(i) instanceof ActionMenuView) {
                return (ActionMenuView) toolbar.getChildAt(i);
            }
        }
        throw new AssertionError("no ActionMenuView");
    }

    private static void logChildren(String name, Toolbar toolbar) {
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            final View child = toolbar.getChildAt(i);
            Log.d(TAG, "toolbar " + name + " " + describe(child) + " " + child.getLeft() + " "
                    + child.getTop() + " " + child.getRight() + " " + child.getBottom());
            if (child instanceof ActionMenuView) {
                final ViewGroup menu = (ViewGroup) child;
                for (int j = 0; j < menu.getChildCount(); j++) {
                    final View item = menu.getChildAt(j);
                    Log.d(TAG, "toolbar " + name + " menu/" + describe(item) + " "
                            + (child.getLeft() + item.getLeft()) + " "
                            + (child.getTop() + item.getTop()) + " "
                            + (child.getLeft() + item.getRight()) + " "
                            + (child.getTop() + item.getBottom()));
                }
            }
        }
    }

    private static String describe(View v) {
        if (v instanceof android.widget.TextView
                && ((android.widget.TextView) v).getText().length() > 0) {
            return v.getClass().getSimpleName() + "[" + ((android.widget.TextView) v).getText()
                    + "]";
        }
        final CharSequence description = v.getContentDescription();
        return v.getClass().getSimpleName()
                + (description != null ? "[" + description + "]" : "");
    }
}
