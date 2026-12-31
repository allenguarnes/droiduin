package android.content.pm;

import android.content.ComponentName;
import android.os.RemoteException;

/**
 * The hidden binder interface of the system package manager ({@code @hide} on Android), which
 * apps and their native code reach through {@code ActivityThread.getPackageManager()}, mostly to
 * read their own package. These are the queries of Android 15's interface answered here; an
 * unknown name answers null (or -1), as the system's does. Not public API.
 */
@droiduin.Internal
public interface IPackageManager extends android.os.IInterface {
    PackageInfo getPackageInfo(String packageName, long flags, int userId)
            throws RemoteException;

    ApplicationInfo getApplicationInfo(String packageName, long flags, int userId)
            throws RemoteException;

    int getPackageUid(String packageName, long flags, int userId) throws RemoteException;

    ActivityInfo getActivityInfo(ComponentName className, long flags, int userId)
            throws RemoteException;

    ActivityInfo getReceiverInfo(ComponentName className, long flags, int userId)
            throws RemoteException;

    ServiceInfo getServiceInfo(ComponentName className, long flags, int userId)
            throws RemoteException;

    ProviderInfo getProviderInfo(ComponentName className, long flags, int userId)
            throws RemoteException;

    String[] getPackagesForUid(int uid) throws RemoteException;

    String getNameForUid(int uid) throws RemoteException;

    String getInstallerPackageName(String packageName) throws RemoteException;

    InstallSourceInfo getInstallSourceInfo(String packageName, int userId)
            throws RemoteException;

    int checkPermission(String permName, String pkgName, int userId) throws RemoteException;

    int checkSignatures(String pkg1, String pkg2, int userId) throws RemoteException;

    boolean hasSigningCertificate(String packageName, byte[] signingCertificate, int flags)
            throws RemoteException;

    boolean hasSystemFeature(String name, int version) throws RemoteException;

    boolean isPackageAvailable(String packageName, int userId) throws RemoteException;
}
