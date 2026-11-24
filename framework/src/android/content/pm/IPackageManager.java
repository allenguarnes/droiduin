package android.content.pm;

/**
 * The hidden binder interface of the system package manager ({@code @hide} on Android). Only
 * the type exists, for apps that call {@code ActivityThread.getPackageManager()}, which
 * returns null here. Not public API.
 */
@droiduin.Internal
public interface IPackageManager extends android.os.IInterface {
}
