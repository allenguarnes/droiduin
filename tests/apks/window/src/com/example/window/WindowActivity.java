package com.example.window;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;

import androidx.window.extensions.WindowExtensions;
import androidx.window.extensions.WindowExtensionsProvider;
import androidx.window.extensions.core.util.function.Consumer;
import androidx.window.extensions.embedding.ActivityEmbeddingComponent;
import androidx.window.extensions.layout.DisplayFeature;
import androidx.window.extensions.layout.FoldingFeature;
import androidx.window.extensions.layout.WindowLayoutInfo;

/**
 * One of the app's activities: a full-size view of its color that logs presses, and logs
 * its lifecycle, its window bounds whenever the view gets a new size ({@code D/WinExt: <name>
 * window <bounds> view <w>x<h>}), every WindowLayoutInfo it gets ({@code D/WinExt: <name>
 * layout <bounds> folds=<n> [fold=<bounds> state=<1 flat|2 half-opened> type=<1 fold>]...})
 * and every configuration change it handles ({@code D/WinExt: <name> configuration <w>x<h>
 * dp}). Each creation logs its number for the class, the number of the instance whose saved
 * state it got (none when created fresh) and what the one before retained for it
 * ({@code onRetainNonConfigurationInstance}: its number): {@code D/WinExt: <name> created
 * <bounds> embedded=<b> #<n> state=<#m|none> retained=<#m|none>}.
 */
abstract class WindowActivity extends Activity {
    static final String TAG = "WinExt";
    /** Creations per activity class. */
    private static final java.util.HashMap<String, Integer> sCreations = new java.util.HashMap<>();
    private Consumer<WindowLayoutInfo> mLayout;
    /** This instance's number among its class's creations. */
    private int mNumber;

    abstract String name();

    abstract int color();

    /** A press was released on the view. */
    void onTouched() {
    }

    /** The system's window extensions, or null when the device has none. */
    static WindowExtensions extensions() {
        try {
            return WindowExtensionsProvider.getWindowExtensions();
        } catch (NoClassDefFoundError e) {
            return null;
        }
    }

    String bounds() {
        return getWindowManager().getCurrentWindowMetrics().getBounds().toShortString();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        View view = new View(this) {
            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    Log.d(TAG, name() + " touch " + (int) event.getX() + "," + (int) event.getY());
                    onTouched();
                }
                return true;
            }
        };
        view.setBackgroundColor(color());
        // Each new size the view is laid out at, with the window's bounds then.
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                Log.d(TAG, name() + " window " + bounds() + " view " + (r - l) + "x" + (b - t));
            }
        });
        setContentView(view);
        WindowExtensions ext = extensions();
        ActivityEmbeddingComponent embedding = ext != null
                ? ext.getActivityEmbeddingComponent() : null;
        mNumber = sCreations.merge(name(), 1, Integer::sum);
        Object retained = getLastNonConfigurationInstance();
        Log.d(TAG, name() + " created " + bounds() + " embedded="
                + (embedding != null && embedding.isActivityEmbedded(this)) + " #" + mNumber
                + " state=" + (savedInstanceState != null
                        ? "#" + savedInstanceState.getInt("number") : "none")
                + " retained=" + (retained != null ? "#" + retained : "none"));
        if (ext != null) {
            mLayout = info -> Log.d(TAG, name() + " layout " + bounds() + " " + describe(info));
            ext.getWindowLayoutComponent().addWindowLayoutInfoListener(this, mLayout);
        }
    }

    static String describe(WindowLayoutInfo info) {
        StringBuilder sb = new StringBuilder("folds=").append(info.getDisplayFeatures().size());
        for (DisplayFeature f : info.getDisplayFeatures()) {
            if (f instanceof FoldingFeature fold) {
                sb.append(" fold=").append(fold.getBounds().toShortString())
                        .append(" state=").append(fold.getState())
                        .append(" type=").append(fold.getType());
            }
        }
        return sb.toString();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("number", mNumber);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return mNumber;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        Log.d(TAG, name() + " configuration " + config.screenWidthDp + "x"
                + config.screenHeightDp + " dp");
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(TAG, name() + " resumed");
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(TAG, name() + " paused");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(TAG, name() + " stopped");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mLayout != null) {
            extensions().getWindowLayoutComponent().removeWindowLayoutInfoListener(mLayout);
        }
        Log.d(TAG, name() + " destroyed");
    }
}
