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
 *
 * <p>Then the Java heap gives back what the trimmed app no longer uses ({@link #shrinkHeap}),
 * where Android's runtime trims its heap once the process's state turns background
 * ({@code Heap::UpdateProcessState}). Native memory needs nothing here: glibc's heaps are
 * trimmed a few seconds after looper activity (the launcher's {@code heap_trim}, which the
 * messages of hiding wake), and the render thread frees Skia's GPU cache once frames stop.
 */
final class MemoryTrim {
    private static final String TAG = "ActivityTask";

    /** The heap's free-space bounds while hidden, in percent of the heap after a GC. */
    private static final String HIDDEN_MIN_FREE = "0";
    private static final String HIDDEN_MAX_FREE = "10";
    /**
     * The least the heap must have grown past its initial size for a shrink: below it, the
     * marking cycle's new GC threads and freshly touched regions cost more than it frees
     * (calc: +3 MB).
     */
    private static final long MIN_GROWTH = 4 << 20;

    /** The VM's own bounds while the heap is shrunk ({@link #shrinkHeap}), else null. */
    private static String sMinFree;
    private static String sMaxFree;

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
        shrinkHeap();
    }

    /**
     * Shrinks the Java heap to what is live plus {@link #HIDDEN_MAX_FREE}: its free-space
     * bounds (G1 resizes to them after a marking cycle) are lowered until {@link #shown}, and a
     * marking cycle runs (System.gc is concurrent here, see the launcher's VM flags). Only
     * while hidden: shown, the default bounds keep the headroom a busy UI allocates into.
     */
    private static void shrinkHeap() {
        try {
            com.sun.management.HotSpotDiagnosticMXBean vm = vm();
            long initial = Long.parseLong(vm.getVMOption("InitialHeapSize").getValue());
            long committed = Runtime.getRuntime().totalMemory();
            if (committed - initial < MIN_GROWTH) {
                return;
            }
            Log.i(TAG, "Window hidden: shrinking the Java heap (" + (committed >> 20) + " MB)");
            if (sMinFree == null) {
                sMinFree = vm.getVMOption("MinHeapFreeRatio").getValue();
                sMaxFree = vm.getVMOption("MaxHeapFreeRatio").getValue();
            }
            // Min first: the VM refuses a minimum above the maximum.
            vm.setVMOption("MinHeapFreeRatio", HIDDEN_MIN_FREE);
            vm.setVMOption("MaxHeapFreeRatio", HIDDEN_MAX_FREE);
        } catch (RuntimeException e) {
            Log.w(TAG, "heap bounds: " + e);
            return;
        }
        System.gc();
    }

    /**
     * The task's window is shown again: the heap's default bounds come back.
     * shortcut: per task, as BackgroundStarts: with two task windows, one hidden shrinks the
     * heap while the other shows; count the shown tasks if apps with several windows matter.
     */
    static void shown() {
        if (sMinFree == null) {
            return;
        }
        try {
            com.sun.management.HotSpotDiagnosticMXBean vm = vm();
            vm.setVMOption("MaxHeapFreeRatio", sMaxFree);
            vm.setVMOption("MinHeapFreeRatio", sMinFree);
        } catch (RuntimeException e) {
            Log.w(TAG, "heap bounds: " + e);
        }
        sMinFree = sMaxFree = null;
    }

    private static com.sun.management.HotSpotDiagnosticMXBean vm() {
        return java.lang.management.ManagementFactory.getPlatformMXBean(
                com.sun.management.HotSpotDiagnosticMXBean.class);
    }
}
