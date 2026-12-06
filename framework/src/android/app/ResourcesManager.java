/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/app/ResourcesManager.java @ android-15.0.0_r36
package android.app;

import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.ResourcesImpl;
import android.util.DisplayMetrics;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * The hidden process-wide registry of Resources ({@code @hide} on Android), which apps
 * compiled against hidden APIs call directly and reach by reflection: Facebook adds its
 * FbResources to {@code mResourceReferences} after taking over the app Resources' impl.
 * It also keeps the impls of the Resources made for an override configuration
 * ({@code createConfigurationContext}) and of other packages' Resources, each with its
 * override, and brings them to every new global configuration
 * ({@link #applyConfigurationToResources}), as AOSP does for all of a process's impls. The
 * app's own Resources and the Activities' are configured by their windows instead. Every
 * reference is weak: a Resources nobody holds stays collectable. Not public API.
 */
@droiduin.Internal
public class ResourcesManager {
    private static final ResourcesManager INSTANCE = new ResourcesManager();

    /** AOSP's field: the non-Activity Resources, weakly; guarded by this. */
    private final ArrayList<WeakReference<Resources>> mResourceReferences = new ArrayList<>();

    /**
     * AOSP's {@code mResourceImpls}, keyed by override configuration only (the rest of AOSP's
     * ResourcesKey, paths and display, never changes here); guarded by this.
     */
    private final ArrayList<ImplRef> mResourceImpls = new ArrayList<>();

    /** The configuration each impl is updated to; reused, guarded by this. */
    private final Configuration mTmpConfig = new Configuration();

    /** An impl, weakly, and the override configuration applied on top of the global one. */
    private static final class ImplRef extends WeakReference<ResourcesImpl> {
        /** Null for none. */
        final Configuration override;

        ImplRef(ResourcesImpl impl, Configuration override) {
            super(impl);
            this.override = override;
        }
    }

    private ResourcesManager() {}

    public static ResourcesManager getInstance() {
        return INSTANCE;
    }

    /** Tracks {@code resources}, dropping references to collected ones. */
    public synchronized void addResources(Resources resources) {
        mResourceReferences.removeIf(ref -> ref.get() == null);
        mResourceReferences.add(new WeakReference<>(resources));
    }

    /**
     * Brings {@code resources}' impl to every later global configuration with
     * {@code override} (kept, not copied; null for none) on top, as AOSP's impls follow their
     * ResourcesKey's override.
     */
    public synchronized void addResourcesImpl(Resources resources, Configuration override) {
        for (int i = mResourceImpls.size() - 1; i >= 0; i--) {
            if (mResourceImpls.get(i).get() == null) {
                mResourceImpls.remove(i);
            }
        }
        mResourceImpls.add(new ImplRef(resources.getImpl(), override));
    }

    /**
     * As AOSP's {@code applyConfigurationToResources} (from its loop over the impls): each
     * tracked impl takes the new global {@code config} with its own override on top, and the
     * display's {@code metrics}, of which an override density replaces the display's
     * ({@code ResourcesImpl.updateConfiguration}). The caller updates the system Resources.
     * Called once per configuration change, before it is delivered to components.
     */
    public synchronized void applyConfigurationToResources(Configuration config,
            DisplayMetrics metrics) {
        Configuration tmpConfig = mTmpConfig;
        for (int i = mResourceImpls.size() - 1; i >= 0; i--) {
            ImplRef ref = mResourceImpls.get(i);
            ResourcesImpl impl = ref.get();
            if (impl == null) {
                mResourceImpls.remove(i);
                continue;
            }
            tmpConfig.setTo(config);
            if (ref.override != null) {
                tmpConfig.updateFrom(ref.override);
            }
            impl.updateConfiguration(tmpConfig, metrics);
        }
    }
}
