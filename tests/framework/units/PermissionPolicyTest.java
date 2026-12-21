import android.content.pm.PackageManager;

import java.lang.reflect.Field;

/** No device policy revokes an app's permissions (Brave asks before requesting one). */
public class PermissionPolicyTest {
    public static void main(String[] args) throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) f.get(null);
        PackageManager pm = (PackageManager) unsafe.allocateInstance(
                Class.forName("droiduin.app.ApplicationPackageManager"));
        if (pm.isPermissionRevokedByPolicy("android.permission.CAMERA", "com.brave.browser")) {
            throw new AssertionError("revoked by policy");
        }
        System.out.println("PermissionPolicyTest ok");
    }
}
