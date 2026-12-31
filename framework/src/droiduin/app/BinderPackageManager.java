package droiduin.app;

import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.IPackageManager;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;

/**
 * {@link IPackageManager} over the app's {@link PackageManager}, so both give the same answers
 * and the same visibility of other packages. There is one user: {@code userId} is not read.
 * Installed before any app code runs, as Android's binder is reachable from the start. Not
 * public API.
 */
@droiduin.Internal
public final class BinderPackageManager implements IPackageManager {
    private static volatile BinderPackageManager sCurrent;

    private final PackageManager mPackages;

    private BinderPackageManager(PackageManager packages) {
        mPackages = packages;
    }

    /** Called once by the bootstrap. */
    static void install(PackageManager packages) {
        sCurrent = new BinderPackageManager(packages);
    }

    /** Null in a process without an app. */
    public static IPackageManager current() {
        return sCurrent;
    }

    @Override
    public android.os.IBinder asBinder() {
        return android.os.ServiceManager.getService("package");
    }

    @Override
    public PackageInfo getPackageInfo(String packageName, long flags, int userId) {
        try {
            return mPackages.getPackageInfo(packageName, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public ApplicationInfo getApplicationInfo(String packageName, long flags, int userId) {
        try {
            return mPackages.getApplicationInfo(packageName, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public int getPackageUid(String packageName, long flags, int userId) {
        try {
            return mPackages.getPackageUid(packageName, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    @Override
    public ActivityInfo getActivityInfo(ComponentName className, long flags, int userId) {
        try {
            return mPackages.getActivityInfo(className, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public ActivityInfo getReceiverInfo(ComponentName className, long flags, int userId) {
        try {
            return mPackages.getReceiverInfo(className, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public ServiceInfo getServiceInfo(ComponentName className, long flags, int userId) {
        try {
            return mPackages.getServiceInfo(className, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public ProviderInfo getProviderInfo(ComponentName className, long flags, int userId) {
        try {
            return mPackages.getProviderInfo(className, (int) flags);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public String[] getPackagesForUid(int uid) {
        return mPackages.getPackagesForUid(uid);
    }

    @Override
    public String getNameForUid(int uid) {
        return mPackages.getNameForUid(uid);
    }

    @Override
    public String getInstallerPackageName(String packageName) {
        return mPackages.getInstallerPackageName(packageName);
    }

    @Override
    public InstallSourceInfo getInstallSourceInfo(String packageName, int userId) {
        try {
            return mPackages.getInstallSourceInfo(packageName);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @Override
    public int checkPermission(String permName, String pkgName, int userId) {
        return mPackages.checkPermission(permName, pkgName);
    }

    @Override
    public int checkSignatures(String pkg1, String pkg2, int userId) {
        return mPackages.checkSignatures(pkg1, pkg2);
    }

    @Override
    public boolean hasSigningCertificate(String packageName, byte[] signingCertificate,
            int flags) {
        return mPackages.hasSigningCertificate(packageName, signingCertificate, flags);
    }

    @Override
    public boolean hasSystemFeature(String name, int version) {
        return mPackages.hasSystemFeature(name, version);
    }

    @Override
    public boolean isPackageAvailable(String packageName, int userId) {
        return getApplicationInfo(packageName, 0, userId) != null;
    }
}
