package droiduin.app;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentCallbacks2;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code onTrimMemory} for the process's components, as AOSP's
 * {@code ActivityThread.handleTrimMemory}: the Application (which passes it to the callbacks
 * registered with it), then the Activities, the services and the content providers.
 *
 * <p>The one level sent is {@link ComponentCallbacks2#TRIM_MEMORY_UI_HIDDEN}, when the task's
 * window was hidden and its Activities stopped ({@link ActivityTask}), which is when AOSP's
 * activity manager sends it ({@code AppProfiler.trimMemoryUiHiddenIfNecessaryLSP}: the
 * process no longer shows any UI). Apps and their libraries drop what only a visible UI needs
 * on it: image loaders their bitmap caches, Compose its image and text caches. The levels for
 * a device running low on memory are not sent: nothing here watches the host's memory.
 */
final class MemoryTrim {
    private static final String TAG = "ActivityTask";

    private MemoryTrim() {}

    /** The window is hidden and {@code activities} (bottom to top, all created) stopped. */
    static void uiHidden(List<Activity> activities) {
        ArrayList<ComponentCallbacks2> callbacks = new ArrayList<>();
        Application app = Services.application();
        if (app != null) {
            callbacks.add(app);
        }
        for (Activity activity : activities) {
            if (!activity.isFinishing()) {
                callbacks.add(activity);
            }
        }
        Services.collectCallbacks(callbacks);
        Providers.collectCallbacks(callbacks);
        for (ComponentCallbacks2 callback : callbacks) {
            try {
                callback.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
            } catch (droiduin.NotImplemented e) {
                // Ours to add, not the app's failure: the other components still trim.
                Log.w(TAG, "onTrimMemory of " + callback.getClass().getName(), e);
            }
        }
    }
}
