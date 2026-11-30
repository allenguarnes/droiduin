package droiduin.app;

import android.database.ContentObserver;
import android.net.Uri;
import android.os.Binder;
import android.os.Parcel;
import android.util.Log;

import java.util.ArrayList;
import java.util.IdentityHashMap;

/**
 * Content observers across apps (AOSP's {@code ContentService}), through droiduin-system's
 * activity manager ({@link AmClient}, the broker's {@code observers}); observers of this
 * process's own providers stay in {@link android.content.ContentResolver}.
 *
 * <p>An observer of a {@code content://} URI that another process serves (another app's
 * provider, Calendar Storage's, or the app's own in another of its processes) is also
 * registered with the broker as an {@link Observer} binder, which hears the changes that
 * process notifies. A change this process notifies on a provider other processes use (one of
 * its exported providers, or another process's) also goes to the broker, which calls back
 * the other processes' observers that may read it. Registrations are made again on a new
 * connection to droiduin-system ({@link #reregister}).
 */
final class RemoteObservers {
    private static final String TAG = "RemoteObservers";

    /** The broker's call to an observer: {@code (uri, flags)}. */
    private static final int ON_CHANGE = 1;

    /** Observers registered with the broker, and their binders. */
    private static final IdentityHashMap<ContentObserver, ArrayList<Observer>> sRegistered =
            new IdentityHashMap<>();

    private RemoteObservers() {}

    /** Whether {@code uri} is served in this process alone (no observer elsewhere hears it). */
    private static boolean local(Uri uri) {
        String authority = uri.getAuthority();
        return !"content".equals(uri.getScheme()) || authority == null
                || !Providers.isShared(authority);
    }

    /** Registers {@code observer} of {@code uri} with the broker, unless {@code uri} is local. */
    static void register(Uri uri, boolean descendants, ContentObserver observer) {
        if (local(uri) || Providers.isOwn(uri.getAuthority())) {
            return;
        }
        Observer o = new Observer(observer, uri, descendants);
        if (!o.register()) {
            return;
        }
        synchronized (sRegistered) {
            sRegistered.computeIfAbsent(observer, k -> new ArrayList<>()).add(o);
        }
    }

    static void unregister(ContentObserver observer) {
        ArrayList<Observer> list;
        synchronized (sRegistered) {
            list = sRegistered.remove(observer);
        }
        if (list == null) {
            return;
        }
        for (Observer o : list) {
            o.mGone = true;
            Parcel p = Parcel.obtain();
            p.writeStrongBinder(o);
            AmClient.callInt(AmClient.UNREGISTER_OBSERVER, p, 0);
        }
    }

    /** Tells the broker about a change of {@code uri}, unless only this process serves it. */
    static void notifyChange(Uri uri, int flags) {
        if (local(uri)) {
            return;
        }
        Parcel p = Parcel.obtain();
        p.writeString(uri.toString());
        p.writeInt(flags);
        AmClient.post(AmClient.NOTIFY_CHANGE, p);
    }

    /** Registers every observer again (a new connection to droiduin-system). */
    static void reregister() {
        ArrayList<Observer> all = new ArrayList<>();
        synchronized (sRegistered) {
            for (ArrayList<Observer> list : sRegistered.values()) {
                all.addAll(list);
            }
        }
        for (Observer o : all) {
            if (!o.mGone && !o.register()) {
                Log.w(TAG, "Observer of " + o.mUri + " not registered again");
            }
        }
    }

    /** An observer's binder: the broker's change calls, dispatched as the observer asks. */
    private static final class Observer extends Binder {
        final ContentObserver mObserver;
        final Uri mUri;
        final boolean mDescendants;
        volatile boolean mGone;

        Observer(ContentObserver observer, Uri uri, boolean descendants) {
            mObserver = observer;
            mUri = uri;
            mDescendants = descendants;
        }

        boolean register() {
            Parcel p = Parcel.obtain();
            p.writeStrongBinder(this);
            p.writeString(mUri.toString());
            p.writeInt(mDescendants ? 1 : 0);
            return AmClient.callInt(AmClient.REGISTER_OBSERVER, p, AmClient.RESULT_FAILED)
                    == AmClient.RESULT_OK;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (!AmClient.fromSystem() || code != ON_CHANGE) {
                return false;
            }
            Uri uri = Uri.parse(data.readString());
            int changeFlags = data.readInt();
            if (!mGone) {
                mObserver.dispatchChange(false, java.util.List.of(uri), changeFlags);
            }
            return true;
        }
    }
}
