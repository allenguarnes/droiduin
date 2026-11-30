/*
 * Copyright (C) 2014 The Android Open Source Project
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

// Derived from AOSP frameworks/base/media/java/android/media/session/MediaSessionManager.java and
// services/core/java/com/android/server/media/MediaSessionService.java @ android-15.0.0_r36

package android.media.session;

import android.content.ComponentName;
import android.content.Context;
import android.media.Session2Token;
import android.os.Handler;
import android.os.Process;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * The media session service as an ordinary app sees it. Listing other apps' sessions, the
 * media key session and their change listeners need {@code MEDIA_CONTENT_CONTROL} (signature
 * and privileged) or an enabled notification listener, and an app has neither, so those calls
 * throw AOSP's {@link SecurityException}. Session2 tokens: only {@code MediaSession2} makes
 * ones the service lists, and no app session here is one, so the list is empty.
 */
public final class MediaSessionManager {
    private final Context mContext;

    private MediaSessionManager(Context context) {
        mContext = context;
    }

    @droiduin.Internal
    public static MediaSessionManager create(Context context) {
        return new MediaSessionManager(context);
    }

    @Deprecated
    public void notifySession2Created(Session2Token token) {
        // Does nothing (as AOSP).
    }

    public List<MediaController> getActiveSessions(ComponentName notificationListener) {
        enforceSessionsRequest(notificationListener);
        return new ArrayList<>();
    }

    public MediaSession.Token getMediaKeyEventSession() {
        enforceMediaPermissions();
        return null;
    }

    public String getMediaKeyEventSessionPackageName() {
        enforceMediaPermissions();
        return "";
    }

    public List<Session2Token> getSession2Tokens() {
        return new ArrayList<>();
    }

    public void addOnActiveSessionsChangedListener(OnActiveSessionsChangedListener sessionListener,
            ComponentName notificationListener) {
        addOnActiveSessionsChangedListener(sessionListener, notificationListener, null);
    }

    public void addOnActiveSessionsChangedListener(OnActiveSessionsChangedListener sessionListener,
            ComponentName notificationListener, Handler handler) {
        Objects.requireNonNull(sessionListener, "sessionListener shouldn't be null");
        enforceSessionsRequest(notificationListener);
    }

    public void removeOnActiveSessionsChangedListener(
            OnActiveSessionsChangedListener sessionListener) {
        Objects.requireNonNull(sessionListener, "sessionListener shouldn't be null");
    }

    public void addOnSession2TokensChangedListener(OnSession2TokensChangedListener listener) {
        addOnSession2TokensChangedListener(listener, new Handler());
    }

    public void addOnSession2TokensChangedListener(OnSession2TokensChangedListener listener,
            Handler handler) {
        Objects.requireNonNull(handler, "handler shouldn't be null");
        // Kept by AOSP's service until removed; it never fires here (no Session2 tokens).
        Objects.requireNonNull(listener, "listener shouldn't be null");
    }

    public void removeOnSession2TokensChangedListener(OnSession2TokensChangedListener listener) {
        Objects.requireNonNull(listener, "listener shouldn't be null");
    }

    public void addOnMediaKeyEventSessionChangedListener(Executor executor,
            OnMediaKeyEventSessionChangedListener listener) {
        Objects.requireNonNull(executor, "executor shouldn't be null");
        Objects.requireNonNull(listener, "listener shouldn't be null");
        enforceMediaPermissions();
    }

    public void removeOnMediaKeyEventSessionChangedListener(
            OnMediaKeyEventSessionChangedListener listener) {
        Objects.requireNonNull(listener, "listener shouldn't be null");
    }

    public boolean isTrustedForMediaControl(MediaSessionManager.RemoteUserInfo p0) {
        // Only this app's own controllers and the desktop (MPRIS) ever call its sessions.
        return true;
    }

    /** MediaSessionService.verifySessionsRequest: the listener must be the caller's own. */
    private void enforceSessionsRequest(ComponentName notificationListener) {
        if (notificationListener != null) {
            String packageName = notificationListener.getPackageName();
            if (!packageName.equals(mContext.getPackageName())) {
                throw new SecurityException("Package " + packageName
                        + " does not belong to " + Process.myUid());
            }
        }
        enforceMediaPermissions();
    }

    /**
     * MediaSessionService.enforceMediaPermissions for an app without MEDIA_CONTENT_CONTROL or
     * an enabled notification listener.
     */
    private static void enforceMediaPermissions() {
        throw new SecurityException("Missing permission to control media.");
    }

    public static interface OnActiveSessionsChangedListener {
        public void onActiveSessionsChanged(java.util.List<android.media.session.MediaController> p0);
    }
    public static interface OnMediaKeyEventSessionChangedListener {
        public void onMediaKeyEventSessionChanged(String p0, android.media.session.MediaSession.Token p1);
    }
    public static interface OnSession2TokensChangedListener {
        public void onSession2TokensChanged(java.util.List<android.media.Session2Token> p0);
    }
    public static final class RemoteUserInfo {
        private final String mPackageName;
        private final int mPid;
        private final int mUid;

        public RemoteUserInfo(String p0, int p1, int p2) {
            if (p0 == null || p0.isEmpty()) throw new IllegalArgumentException("packageName shouldn't be empty");
            mPackageName = p0;
            mPid = p1;
            mUid = p2;
        }
        public String getPackageName() {
            return mPackageName;
        }
        public int getPid() {
            return mPid;
        }
        public int getUid() {
            return mUid;
        }
        @Override
        public boolean equals(Object o) {
            return o instanceof RemoteUserInfo r && r.mPackageName.equals(mPackageName) && r.mPid == mPid && r.mUid == mUid;
        }
        @Override
        public int hashCode() {
            return java.util.Objects.hash(mPackageName, mPid, mUid);
        }
    }
}
