/*
 * Copyright (C) 2019 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/content/res/loader/ResourcesLoader.java @ android-15.0.0_r36
package android.content.res.loader;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * A container of {@link ResourcesProvider}s whose resources take precedence over the APKs'
 * once the loader is added to a {@code Resources} ({@code Resources#addLoaders}); providers
 * added later take precedence over earlier ones. A change of providers updates every
 * {@code Resources} the loader is added to.
 */
public class ResourcesLoader {
    private final Object mLock = new Object();
    private ResourcesProvider[] mPreviousProviders;
    private ResourcesProvider[] mProviders;
    private final ArrayList<WeakReference<Object>> mCallbackKeys = new ArrayList<>();
    private final ArrayList<UpdateCallbacks> mCallbacks = new ArrayList<>();

    /** Told when the providers of a loader change (AOSP's hidden interface). */
    @droiduin.Internal
    public interface UpdateCallbacks {
        void onLoaderUpdated(ResourcesLoader loader);
    }

    public ResourcesLoader() {
    }

    public List<ResourcesProvider> getProviders() {
        synchronized (mLock) {
            return mProviders == null ? Collections.emptyList() : Arrays.asList(mProviders);
        }
    }

    public void addProvider(ResourcesProvider resourcesProvider) {
        synchronized (mLock) {
            ResourcesProvider[] next = mProviders == null ? new ResourcesProvider[1]
                    : Arrays.copyOf(mProviders, mProviders.length + 1);
            next[next.length - 1] = resourcesProvider;
            mProviders = next;
            notifyProvidersChangedLocked();
        }
    }

    public void removeProvider(ResourcesProvider resourcesProvider) {
        synchronized (mLock) {
            if (mProviders != null) {
                ArrayList<ResourcesProvider> next = new ArrayList<>(Arrays.asList(mProviders));
                next.remove(resourcesProvider);
                mProviders = next.isEmpty() ? null : next.toArray(new ResourcesProvider[0]);
            }
            notifyProvidersChangedLocked();
        }
    }

    public void setProviders(List<ResourcesProvider> resourcesProviders) {
        synchronized (mLock) {
            mProviders = resourcesProviders.toArray(new ResourcesProvider[0]);
            notifyProvidersChangedLocked();
        }
    }

    public void clearProviders() {
        synchronized (mLock) {
            mProviders = null;
            notifyProvidersChangedLocked();
        }
    }

    /** Calls {@code callbacks} on provider changes while {@code instance} is reachable. */
    @droiduin.Internal
    public void registerOnProvidersChangedCallback(Object instance, UpdateCallbacks callbacks) {
        synchronized (mLock) {
            mCallbackKeys.add(new WeakReference<>(instance));
            mCallbacks.add(callbacks);
        }
    }

    @droiduin.Internal
    public void unregisterOnProvidersChangedCallback(Object instance) {
        synchronized (mLock) {
            for (int i = 0; i < mCallbackKeys.size(); i++) {
                if (mCallbackKeys.get(i).get() == instance) {
                    mCallbackKeys.remove(i);
                    mCallbacks.remove(i);
                    return;
                }
            }
        }
    }

    private static boolean arrayEquals(ResourcesProvider[] a1, ResourcesProvider[] a2) {
        if (a1 == a2) {
            return true;
        }
        if (a1 == null || a2 == null || a1.length != a2.length) {
            return false;
        }
        // The same instances in the same order: providers have no content equivalence.
        for (int i = 0; i < a1.length; i++) {
            if (a1[i] != a2[i]) {
                return false;
            }
        }
        return true;
    }

    private void notifyProvidersChangedLocked() {
        if (arrayEquals(mPreviousProviders, mProviders)) {
            return;
        }
        if (mProviders != null) {
            for (ResourcesProvider p : mProviders) {
                p.incrementRefCount();
            }
        }
        // After incrementing the new ones, so providers in both stay referenced.
        if (mPreviousProviders != null) {
            for (ResourcesProvider p : mPreviousProviders) {
                p.decrementRefCount();
            }
        }
        mPreviousProviders = mProviders;
        LinkedHashSet<UpdateCallbacks> unique = new LinkedHashSet<>();
        for (int i = mCallbackKeys.size() - 1; i >= 0; i--) {
            if (mCallbackKeys.get(i).get() == null) {
                mCallbackKeys.remove(i);
                mCallbacks.remove(i);
            } else {
                unique.add(mCallbacks.get(i));
            }
        }
        for (UpdateCallbacks c : unique) {
            c.onLoaderUpdated(this);
        }
    }
}
