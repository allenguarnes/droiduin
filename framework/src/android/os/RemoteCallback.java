/*
 * Copyright (C) 2010 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/os/RemoteCallback.java @ android-15.0.0_r36

package android.os;

/**
 * A one-shot result callback ({@code @hide @SystemApi} on Android), in
 * {@link android.content.IContentProvider}'s asynchronous calls. In-process only: the result
 * goes to the listener, on the handler when one is given; the binder form
 * ({@code IRemoteCallback}, parceling) is left out. Not public API.
 */
@droiduin.Internal
public final class RemoteCallback {

    public interface OnResultListener {
        void onResult(Bundle result);
    }

    private final OnResultListener mListener;
    private final Handler mHandler;

    public RemoteCallback(OnResultListener listener) {
        this(listener, null);
    }

    public RemoteCallback(OnResultListener listener, Handler handler) {
        if (listener == null) {
            throw new NullPointerException("listener cannot be null");
        }
        mListener = listener;
        mHandler = handler;
    }

    public void sendResult(final Bundle result) {
        if (mHandler != null) {
            mHandler.post(() -> mListener.onResult(result));
        } else {
            mListener.onResult(result);
        }
    }
}
