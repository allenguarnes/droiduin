package android.app;

import android.content.res.Resources;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * The hidden process-wide registry of Resources ({@code @hide} on Android), which apps
 * compiled against hidden APIs call directly and reach by reflection: Facebook adds its
 * FbResources to {@code mResourceReferences} after taking over the app Resources' impl.
 * Here it only tracks the app's non-Activity Resources, as AOSP's {@code createResources}
 * does; Droiduin applies configuration changes to them itself. Not public API.
 */
@droiduin.Internal
public class ResourcesManager {
    private static final ResourcesManager INSTANCE = new ResourcesManager();

    /** AOSP's field: the non-Activity Resources, weakly; guarded by this. */
    private final ArrayList<WeakReference<Resources>> mResourceReferences = new ArrayList<>();

    private ResourcesManager() {}

    public static ResourcesManager getInstance() {
        return INSTANCE;
    }

    /** Tracks {@code resources}, dropping references to collected ones. */
    public synchronized void addResources(Resources resources) {
        mResourceReferences.removeIf(ref -> ref.get() == null);
        mResourceReferences.add(new WeakReference<>(resources));
    }
}
