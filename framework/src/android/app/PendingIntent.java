package android.app;

/**
 * An intent this app hands out to be sent later, by itself or by another app. Identity is
 * Android's: the same
 * kind, request code and intent ({@link Intent#filterEquals}) return the same PendingIntent,
 * subject to {@code FLAG_NO_CREATE}, {@code FLAG_CANCEL_CURRENT} and
 * {@code FLAG_UPDATE_CURRENT}. Sending starts the activities or service, or sends the
 * broadcast, through the app's context; one from {@code Activity.createPendingResult} delivers
 * a result to its Activity. A fill-in intent goes through
 * {@link android.content.Intent#fillIn} with this PendingIntent's flags, as on Android. A
 * {@link android.os.Parcel} carries its token binder: in this process it reads back as the
 * same instance; in another app as a remote one whose {@link #send} asks the creator's
 * process to send it, so it acts with the creator's identity (as Android's activity manager
 * does). It lives as long as its creator's process. Who created a remote one comes from
 * droiduin-system, which knows which app owns the token, never from the creator's word.
 */
public final class PendingIntent implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.PendingIntent> CREATOR =
            new android.os.Parcelable.Creator<PendingIntent>() {
                public PendingIntent createFromParcel(android.os.Parcel in) {
                    return readPendingIntentOrNullFromParcel(in);
                }
                public PendingIntent[] newArray(int size) {
                    return new PendingIntent[size];
                }
            };
    public static final int FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT = 16777216;
    public static final int FLAG_CANCEL_CURRENT = 268435456;
    public static final int FLAG_IMMUTABLE = 67108864;
    public static final int FLAG_MUTABLE = 33554432;
    public static final int FLAG_NO_CREATE = 536870912;
    public static final int FLAG_ONE_SHOT = 1073741824;
    public static final int FLAG_UPDATE_CURRENT = 134217728;
    private PendingIntent(int kind, int requestCode, android.content.Intent[] intents, int flags,
            android.content.Context context, android.app.Activity resultTo) {
        mToken = new Token(this);
        mKind = kind;
        mResultTo = resultTo;
        mRequestCode = requestCode;
        mIntents = intents;
        mFlags = flags;
        mContext = context;
    }
    public void cancel() {
        if (!(mToken instanceof Token)) {
            throw new SecurityException("Only its creator can cancel " + this);
        }
        synchronized (sAll) {
            sAll.remove(this);
            mCanceled = true;
        }
    }
    public int describeContents() {
        return 0;
    }
    public static android.app.PendingIntent getActivities(android.content.Context p0, int p1, android.content.Intent[] p2, int p3) {
        return getActivities(p0, p1, p2, p3, null);
    }
    public static android.app.PendingIntent getActivities(android.content.Context p0, int p1, android.content.Intent[] p2, int p3, android.os.Bundle p4) {
        return get(KIND_ACTIVITY, p0, p1, p2, p3, null);
    }
    public static android.app.PendingIntent getActivity(android.content.Context p0, int p1, android.content.Intent p2, int p3) {
        return getActivity(p0, p1, p2, p3, null);
    }
    public static android.app.PendingIntent getActivity(android.content.Context p0, int p1, android.content.Intent p2, int p3, android.os.Bundle p4) {
        return get(KIND_ACTIVITY, p0, p1, new android.content.Intent[] {p2}, p3, null);
    }
    public static android.app.PendingIntent getBroadcast(android.content.Context p0, int p1, android.content.Intent p2, int p3) {
        return get(KIND_BROADCAST, p0, p1, new android.content.Intent[] {p2}, p3, null);
    }
    public String getCreatorPackage() {
        if (!(mToken instanceof Token)) {
            return (String) droiduin.app.AmClient.binderOwner(mToken)[1];
        }
        return mContext.getPackageName();
    }
    public int getCreatorUid() {
        if (!(mToken instanceof Token)) {
            return (Integer) droiduin.app.AmClient.binderOwner(mToken)[0];
        }
        return android.os.Process.myUid();
    }
    public android.os.UserHandle getCreatorUserHandle() {
        return android.os.Process.myUserHandle();
    }
    public static android.app.PendingIntent getForegroundService(android.content.Context p0, int p1, android.content.Intent p2, int p3) {
        return get(KIND_FOREGROUND_SERVICE, p0, p1, new android.content.Intent[] {p2}, p3, null);
    }
    public android.content.IntentSender getIntentSender() {
        return new android.content.IntentSender(this);
    }
    public static android.app.PendingIntent getService(android.content.Context p0, int p1, android.content.Intent p2, int p3) {
        return get(KIND_SERVICE, p0, p1, new android.content.Intent[] {p2}, p3, null);
    }
    @Deprecated public String getTargetPackage() {
        return getCreatorPackage();
    }
    public boolean isActivity() {
        return kind() == KIND_ACTIVITY;
    }
    public boolean isBroadcast() {
        return kind() == KIND_BROADCAST;
    }
    public boolean isForegroundService() {
        return kind() == KIND_FOREGROUND_SERVICE;
    }
    public boolean isImmutable() {
        return (flags() & FLAG_IMMUTABLE) != 0;
    }
    public boolean isService() {
        return kind() == KIND_SERVICE;
    }
    public static android.app.PendingIntent readPendingIntentOrNullFromParcel(android.os.Parcel p0) {
        android.os.IBinder b = p0.readStrongBinder();
        if (b == null) {
            return null;
        }
        return b instanceof Token ? ((Token) b).mIntent : new PendingIntent(b);
    }
    public void send() throws android.app.PendingIntent.CanceledException {
        send(null, 0, null, null, null, null, null);
    }
    public void send(int p0) throws android.app.PendingIntent.CanceledException {
        send(null, p0, null, null, null, null, null);
    }
    public void send(android.content.Context p0, int p1, android.content.Intent p2) throws android.app.PendingIntent.CanceledException {
        send(p0, p1, p2, null, null, null, null);
    }
    public void send(android.os.Bundle p0) throws android.app.PendingIntent.CanceledException {
        send(null, 0, null, null, null, null, p0);
    }
    public void send(int p0, android.app.PendingIntent.OnFinished p1, android.os.Handler p2) throws android.app.PendingIntent.CanceledException {
        send(null, p0, null, p1, p2, null, null);
    }
    public void send(android.content.Context p0, int p1, android.content.Intent p2, android.app.PendingIntent.OnFinished p3, android.os.Handler p4) throws android.app.PendingIntent.CanceledException {
        send(p0, p1, p2, p3, p4, null, null);
    }
    public void send(android.content.Context p0, int p1, android.content.Intent p2, android.app.PendingIntent.OnFinished p3, android.os.Handler p4, String p5) throws android.app.PendingIntent.CanceledException {
        send(p0, p1, p2, p3, p4, p5, null);
    }
    public void send(android.content.Context p0, int p1, android.content.Intent p2, android.app.PendingIntent.OnFinished p3, android.os.Handler p4, String p5, android.os.Bundle p6) throws android.app.PendingIntent.CanceledException {
        if (!(mToken instanceof Token)) {
            sendRemote(p1, p2, p3, p4, p5);
            return;
        }
        send(p1, p2, p3, p4, p5, null, -1, 0, 0);
    }

    /**
     * {@code Activity.createPendingResult}: sending it delivers a result to {@code activity}
     * under {@code requestCode}, with the send's code as result code and {@code data} (filled
     * in) as data. Identity includes the Activity, as AOSP's includes its token.
     */
    @droiduin.Internal
    public static PendingIntent getActivityResult(android.app.Activity activity,
            int requestCode, android.content.Intent data, int flags) {
        return get(KIND_RESULT, activity, requestCode,
                new android.content.Intent[] {data != null ? data : new android.content.Intent()},
                flags, activity);
    }

    /**
     * {@code Activity.startIntentSenderForResult}: sends this as {@link #send}, an activity
     * one with its result to {@code resultTo} under {@code requestCode}; {@code flagsValues}
     * replace the fill-in intent's flags in {@code flagsMask} (not URI grant flags), as AOSP.
     */
    @droiduin.Internal
    public void sendForResult(android.app.Activity resultTo, int requestCode,
            android.content.Intent fillIn, int flagsMask, int flagsValues)
            throws CanceledException {
        send(0, fillIn, null, null, null, resultTo, requestCode, flagsMask, flagsValues);
    }

    private void send(int p1, android.content.Intent p2, OnFinished p3, android.os.Handler p4,
            String p5, android.app.Activity resultTo, int requestCode, int flagsMask,
            int flagsValues) throws CanceledException {
        final android.content.Intent[] intents;
        synchronized (sAll) {
            if (mCanceled) {
                throw new CanceledException();
            }
            intents = new android.content.Intent[mIntents.length];
            for (int i = 0; i < intents.length; i++) {
                intents[i] = new android.content.Intent(mIntents[i]);
            }
            if ((mFlags & FLAG_ONE_SHOT) != 0) {
                sAll.remove(this);
                mCanceled = true;
            }
        }
        final android.content.Intent intent = intents[intents.length - 1];
        if (p2 != null && !isImmutable()) {
            intent.fillIn(p2, mFlags);
        }
        int mask = flagsMask & ~(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        intent.setFlags((intent.getFlags() & ~mask) | (flagsValues & mask));
        final int code = p1;
        final OnFinished finished = p3;
        switch (mKind) {
            case KIND_ACTIVITY -> {
                if (resultTo != null) {
                    droiduin.app.ActivityTask.startActivities(resultTo, intents, requestCode);
                } else {
                    mContext.startActivities(intents);
                }
            }
            case KIND_RESULT -> droiduin.app.ActivityTask.postResult(mResultTo, mRequestCode,
                    code, intent);
            case KIND_SERVICE -> mContext.startService(intent);
            case KIND_FOREGROUND_SERVICE -> mContext.startForegroundService(intent);
            default -> {
                if (finished == null) {
                    mContext.sendBroadcast(intent, p5);
                } else {
                    mContext.sendOrderedBroadcast(intent, p5,
                            new android.content.BroadcastReceiver() {
                                @Override
                                public void onReceive(android.content.Context context,
                                        android.content.Intent result) {
                                    finished.onSendFinished(PendingIntent.this, result,
                                            getResultCode(), getResultData(),
                                            getResultExtras(false));
                                }
                            }, p4, code, null, null);
                }
                return;
            }
        }
        if (finished != null) {
            android.os.Handler handler = p4 != null ? p4
                    : new android.os.Handler(mContext.getMainLooper());
            handler.post(() -> finished.onSendFinished(this, intent, code, null, null));
        }
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof PendingIntent other && other.mToken == mToken;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(mToken);
    }

    public static void writePendingIntentOrNullToParcel(android.app.PendingIntent p0, android.os.Parcel p1) {
        p1.writeStrongBinder(p0 != null ? p0.mToken : null);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeStrongBinder(mToken);
    }
    public static class CanceledException extends android.util.AndroidException {
        public CanceledException() {
            super();
        }
        public CanceledException(String p0) {
            super(p0);
        }
        public CanceledException(Exception p0) {
            super(p0);
        }
    }
    public static interface OnFinished {
        public void onSendFinished(android.app.PendingIntent p0, android.content.Intent p1, int p2, String p3, android.os.Bundle p4);
    }

    private static final int KIND_ACTIVITY = 1;
    private static final int KIND_BROADCAST = 2;
    private static final int KIND_SERVICE = 3;
    private static final int KIND_FOREGROUND_SERVICE = 4;
    /** {@code Activity.createPendingResult}'s ({@link #getActivityResult}). */
    private static final int KIND_RESULT = 5;

    /** Every live PendingIntent, for the identity rule. */
    private static final java.util.ArrayList<PendingIntent> sAll = new java.util.ArrayList<>();

    private final int mKind;
    private final int mRequestCode;
    private android.content.Intent[] mIntents;
    private final int mFlags;
    private final android.content.Context mContext;
    /** The Activity a {@link #KIND_RESULT} one delivers to; null for other kinds. */
    private final android.app.Activity mResultTo;
    private boolean mCanceled;

    private static PendingIntent get(int kind, android.content.Context context, int requestCode,
            android.content.Intent[] intents, int flags, android.app.Activity resultTo) {
        android.content.Intent[] copies = new android.content.Intent[intents.length];
        for (int i = 0; i < intents.length; i++) {
            copies[i] = new android.content.Intent(intents[i]);
        }
        android.content.Intent key = copies[copies.length - 1];
        android.content.Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        synchronized (sAll) {
            PendingIntent existing = null;
            for (PendingIntent p : sAll) {
                if (p.mKind == kind && p.mRequestCode == requestCode && p.mResultTo == resultTo
                        && p.mIntents[p.mIntents.length - 1].filterEquals(key)) {
                    existing = p;
                    break;
                }
            }
            if ((flags & FLAG_NO_CREATE) != 0) {
                return existing;
            }
            if (existing != null && (flags & FLAG_CANCEL_CURRENT) != 0) {
                sAll.remove(existing);
                existing.mCanceled = true;
                existing = null;
            }
            if (existing != null) {
                if ((flags & FLAG_UPDATE_CURRENT) != 0) {
                    existing.mIntents = copies;
                }
                return existing;
            }
            PendingIntent created = new PendingIntent(kind, requestCode, copies, flags, app, resultTo);
            sAll.add(created);
            return created;
        }
    }

    @Override
    public String toString() {
        if (!(mToken instanceof Token)) {
            return "PendingIntent{remote " + mToken + "}";
        }
        return "PendingIntent{" + mKind + " " + mIntents[mIntents.length - 1] + "}";
    }

    /**
     * What a parcel carries for this PendingIntent, as AOSP's IIntentSender binder: a
     * {@link Token} for one created here, else the creator's token in another process.
     */
    private final android.os.IBinder mToken;

    /** A PendingIntent of another app, by its token. */
    private PendingIntent(android.os.IBinder remote) {
        mToken = remote;
        mKind = 0;
        mRequestCode = 0;
        mFlags = 0;
        mContext = null;
        mResultTo = null;
    }

    // Calls on a token from another process.
    private static final int REMOTE_SEND = 1;
    private static final int REMOTE_INFO = 2;

    /** The kind and flags of a remote one, asked once. */
    private int[] mRemoteInfo;

    private int kind() {
        return mToken instanceof Token ? mKind : remoteInfo()[0];
    }

    private int flags() {
        return mToken instanceof Token ? mFlags : remoteInfo()[1];
    }

    private synchronized int[] remoteInfo() {
        if (mRemoteInfo == null) {
            android.os.Parcel reply = transactRemote(REMOTE_INFO, null);
            mRemoteInfo = reply == null ? new int[2] : new int[] {reply.readInt(), reply.readInt()};
            if (reply != null) {
                reply.recycle();
            }
        }
        return mRemoteInfo;
    }

    /** Calls the creator's token; the reply (null if its process is gone). */
    private android.os.Parcel transactRemote(int code, android.os.Parcel data) {
        android.os.Parcel d = data != null ? data : android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            mToken.transact(code, d, reply, 0);
            reply.setDataPosition(0);
            return reply;
        } catch (android.os.RemoteException e) {
            reply.recycle();
            return null;
        } finally {
            d.recycle();
        }
    }

    /** Asks the creator's process to send it (it acts as its creator). */
    private void sendRemote(int code, android.content.Intent fillIn, OnFinished finished,
            android.os.Handler handler, String requiredPermission) throws CanceledException {
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeInt(code);
        p.writeInt(fillIn != null ? 1 : 0);
        if (fillIn != null) {
            fillIn.writeToParcel(p, 0);
        }
        p.writeString(requiredPermission);
        android.os.Parcel reply = transactRemote(REMOTE_SEND, p);
        boolean sent = reply != null && reply.readInt() == 1;
        if (reply != null) {
            reply.recycle();
        }
        if (!sent) {
            throw new CanceledException();
        }
        if (finished != null) {
            Runnable r = () -> finished.onSendFinished(this, fillIn, code, null, null);
            if (handler != null) {
                handler.post(r);
            } else {
                r.run();
            }
        }
    }

    private static final class Token extends android.os.Binder {
        final PendingIntent mIntent;

        Token(PendingIntent intent) {
            mIntent = intent;
        }

        /** Another app sends, asks about or cancels this PendingIntent. */
        @Override
        protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply,
                int flags) throws android.os.RemoteException {
            switch (code) {
                case REMOTE_SEND -> {
                    int resultCode = data.readInt();
                    android.content.Intent fillIn = data.readInt() != 0
                            ? android.content.Intent.CREATOR.createFromParcel(data) : null;
                    String permission = data.readString();
                    long identity = android.os.Binder.clearCallingIdentity();
                    try {
                        mIntent.send(resultCode, fillIn, null, null, permission, null, -1, 0, 0);
                        reply.writeInt(1);
                    } catch (CanceledException e) {
                        reply.writeInt(0);
                    } finally {
                        android.os.Binder.restoreCallingIdentity(identity);
                    }
                }
                case REMOTE_INFO -> {
                    reply.writeInt(mIntent.mKind);
                    reply.writeInt(mIntent.mFlags);
                }
                default -> {
                    return super.onTransact(code, data, reply, flags);
                }
            }
            return true;
        }
    }
}
