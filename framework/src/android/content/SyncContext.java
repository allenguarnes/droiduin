/*
 * Copyright (C) 2008 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/content/SyncContext.java @ android-15.0.0_r36

package android.content;

import android.os.Binder;
import android.os.IBinder;

/**
 * A running sync's link back to the sync manager. Droiduin: the manager is the app's own
 * ({@code droiduin.app.SyncManager}), in the adapter's process, so the link is a callback
 * instead of AOSP's {@code ISyncContext} binder; {@link #getSyncContextBinder} is a token that
 * identifies the sync for cancelation.
 */
public class SyncContext {
    /** How a sync manager hears a sync end. */
    @droiduin.Internal
    public interface Listener {
        void onFinished(SyncResult result);
    }

    private final Listener mListener;
    private final Binder mToken = new Binder();

    @droiduin.Internal
    public SyncContext(Listener listener) {
        mListener = listener;
    }

    /**
     * Signal that the corresponding sync session is completed.
     * @param result information about this sync session
     */
    public void onFinished(SyncResult result) {
        mListener.onFinished(result);
    }

    public IBinder getSyncContextBinder() {
        return mToken;
    }
}
