package com.example.components;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import java.util.Arrays;

/** A widget provider no host ever binds: logs what each APPWIDGET_* broadcast calls. */
public class Widget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        Log.d(App.TAG, "widget onUpdate " + Arrays.toString(ids) + " manager="
                + (manager == AppWidgetManager.getInstance(context)));
    }

    @Override
    public void onEnabled(Context context) {
        Log.d(App.TAG, "widget onEnabled");
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        Log.d(App.TAG, "widget onDeleted " + Arrays.toString(ids));
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id,
            Bundle options) {
        Log.d(App.TAG, "widget onAppWidgetOptionsChanged " + id + " minWidth="
                + options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH));
    }

    @Override
    public void onRestored(Context context, int[] oldIds, int[] newIds) {
        Log.d(App.TAG, "widget onRestored " + Arrays.toString(oldIds) + " -> "
                + Arrays.toString(newIds));
    }

    @Override
    public void onDisabled(Context context) {
        Log.d(App.TAG, "widget onDisabled");
        MainActivity.next();
    }
}
