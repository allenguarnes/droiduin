/*
 * Copyright (C) 2006 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/content/ContentProviderNative.java @ android-15.0.0_r36

package android.content;

import android.os.Binder;
import android.os.IBinder;

/**
 * The binder base of a provider's {@link IContentProvider} transport ({@code @hide} on
 * Android), which {@link ContentProvider#getIContentProvider} returns. Only the local side:
 * calls reach the transport in-process, and another app's provider is already a
 * {@link ContentProvider} proxy here ({@code droiduin.app.RemoteProviders}), so there is no
 * {@code onTransact} dispatch and no {@code ContentProviderProxy}. Not public API.
 */
@droiduin.Internal
public abstract class ContentProviderNative extends Binder implements IContentProvider {
    public ContentProviderNative() {
        attachInterface(this, descriptor);
    }

    /**
     * The transport behind {@code obj} when it is a provider transport of this process; null
     * otherwise (AOSP wraps any other binder in a {@code ContentProviderProxy}, whose
     * transactions no provider here answers).
     */
    public static IContentProvider asInterface(IBinder obj) {
        if (obj == null) {
            return null;
        }
        return (IContentProvider) obj.queryLocalInterface(descriptor);
    }

    /** Gets the name of the content provider. */
    public abstract String getProviderName();

    @Override
    public IBinder asBinder() {
        return this;
    }
}
