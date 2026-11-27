package droiduin.app;

import android.os.RemoteException;

/**
 * A call to another app's provider failed because its process died: the {@link RemoteException}
 * ({@code DeadObjectException}) Android's {@code IContentProvider} would throw, carried through
 * {@link android.content.ContentProvider} methods, which can't declare it. As on Android,
 * {@link android.content.ContentProviderClient} rethrows the RemoteException and
 * {@link android.content.ContentResolver} returns its dead-provider results (null, -1).
 */
public final class DeadProviderException extends IllegalStateException {
    DeadProviderException(String authority, RemoteException cause) {
        super("Provider " + authority + " died", cause);
    }

    /** The RemoteException the call failed with. */
    public RemoteException remote() {
        return (RemoteException) getCause();
    }
}
