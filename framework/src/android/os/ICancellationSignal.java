package android.os;

/**
 * The hidden binder face of a {@link CancellationSignal} ({@code @hide} on Android, generated
 * there from {@code ICancellationSignal.aidl}), in {@link android.content.IContentProvider}'s
 * signatures. Only the interface exists: provider transports make their own
 * ({@code IContentProvider.createCancellationSignal}). Not public API.
 */
@droiduin.Internal
public interface ICancellationSignal extends IInterface {
    void cancel() throws RemoteException;
}
