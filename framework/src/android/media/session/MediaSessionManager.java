package android.media.session;

public final class MediaSessionManager {
    MediaSessionManager() {
    }
    public void addOnActiveSessionsChangedListener(android.media.session.MediaSessionManager.OnActiveSessionsChangedListener p0, android.content.ComponentName p1) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#addOnActiveSessionsChangedListener(android.media.session.MediaSessionManager.OnActiveSessionsChangedListener,android.content.ComponentName)");
    }
    public void addOnActiveSessionsChangedListener(android.media.session.MediaSessionManager.OnActiveSessionsChangedListener p0, android.content.ComponentName p1, android.os.Handler p2) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#addOnActiveSessionsChangedListener(android.media.session.MediaSessionManager.OnActiveSessionsChangedListener,android.content.ComponentName,android.os.Handler)");
    }
    public void addOnMediaKeyEventSessionChangedListener(java.util.concurrent.Executor p0, android.media.session.MediaSessionManager.OnMediaKeyEventSessionChangedListener p1) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#addOnMediaKeyEventSessionChangedListener(java.util.concurrent.Executor,android.media.session.MediaSessionManager.OnMediaKeyEventSessionChangedListener)");
    }
    public void addOnSession2TokensChangedListener(android.media.session.MediaSessionManager.OnSession2TokensChangedListener p0) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#addOnSession2TokensChangedListener(android.media.session.MediaSessionManager.OnSession2TokensChangedListener)");
    }
    public void addOnSession2TokensChangedListener(android.media.session.MediaSessionManager.OnSession2TokensChangedListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#addOnSession2TokensChangedListener(android.media.session.MediaSessionManager.OnSession2TokensChangedListener,android.os.Handler)");
    }
    public java.util.List<android.media.session.MediaController> getActiveSessions(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#getActiveSessions(android.content.ComponentName)");
    }
    public android.media.session.MediaSession.Token getMediaKeyEventSession() {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#getMediaKeyEventSession()");
    }
    public String getMediaKeyEventSessionPackageName() {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#getMediaKeyEventSessionPackageName()");
    }
    public java.util.List<android.media.Session2Token> getSession2Tokens() {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#getSession2Tokens()");
    }
    public boolean isTrustedForMediaControl(android.media.session.MediaSessionManager.RemoteUserInfo p0) {
        // Only this app's own controllers and the desktop (MPRIS) ever call its sessions.
        return true;
    }
    @Deprecated public void notifySession2Created(android.media.Session2Token p0) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#notifySession2Created(android.media.Session2Token)");
    }
    public void removeOnActiveSessionsChangedListener(android.media.session.MediaSessionManager.OnActiveSessionsChangedListener p0) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#removeOnActiveSessionsChangedListener(android.media.session.MediaSessionManager.OnActiveSessionsChangedListener)");
    }
    public void removeOnMediaKeyEventSessionChangedListener(android.media.session.MediaSessionManager.OnMediaKeyEventSessionChangedListener p0) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#removeOnMediaKeyEventSessionChangedListener(android.media.session.MediaSessionManager.OnMediaKeyEventSessionChangedListener)");
    }
    public void removeOnSession2TokensChangedListener(android.media.session.MediaSessionManager.OnSession2TokensChangedListener p0) {
        throw new droiduin.NotImplemented("android.media.session.MediaSessionManager#removeOnSession2TokensChangedListener(android.media.session.MediaSessionManager.OnSession2TokensChangedListener)");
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
