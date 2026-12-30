import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

/**
 * The PackageManager features that follow the PC's hardware (fingerprint reader, accelerometer,
 * gyroscope): absent without natives, and each there with its stand-in, in hasSystemFeature and
 * getSystemAvailableFeatures alike.
 */
public class SystemFeaturesTest {
    static final int CREDENTIAL = 1;
    static final int BIOMETRIC = 2;

    static int available;

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("droiduin.headless", "1");
        noWebView();
        PackageManager pm = packageManager();
        expect(pm, "headless", false, false, false);

        mockAuthentication();
        available = CREDENTIAL;
        expect(pm, "a password only", false, false, false);
        available = CREDENTIAL | BIOMETRIC;
        expect(pm, "an enrolled finger", true, false, false);
        available = 0;

        sensors(Sensor.TYPE_ACCELEROMETER);
        expect(pm, "an accelerometer", false, true, false);
        sensors(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE);
        expect(pm, "both sensors", false, true, true);
        System.out.println("ok SystemFeaturesTest");
    }

    static void expect(PackageManager pm, String when, boolean finger, boolean accelerometer,
            boolean gyroscope) {
        expect(pm, when, PackageManager.FEATURE_FINGERPRINT, finger);
        expect(pm, when, PackageManager.FEATURE_SENSOR_ACCELEROMETER, accelerometer);
        expect(pm, when, PackageManager.FEATURE_SENSOR_GYROSCOPE, gyroscope);
    }

    static void expect(PackageManager pm, String when, String feature, boolean want) {
        check(pm.hasSystemFeature(feature) == want, when + ": has " + feature);
        check(!pm.hasSystemFeature(feature, 1), when + ": has a version 1 of " + feature);
        boolean listed = false;
        for (FeatureInfo f : pm.getSystemAvailableFeatures()) {
            listed |= feature.equals(f.name);
        }
        check(listed == want, when + ": lists " + feature);
    }

    static PackageManager packageManager() throws Exception {
        Class<?> resources = Class.forName("droiduin.app.ContextImpl$SharedResources");
        Constructor<?> r = resources.getDeclaredConstructor(String.class, String.class,
                android.util.DisplayMetrics.class);
        r.setAccessible(true);
        Constructor<?> c = Class.forName("droiduin.app.ApplicationPackageManager")
                .getDeclaredConstructor(resources, String.class, java.io.File.class);
        c.setAccessible(true);
        return (PackageManager) c.newInstance(r.newInstance("none.apk", null, null),
                "com.example.app", new java.io.File("none"));
    }

    /** The other features' probe that needs natives: as probed, without the component. */
    static void noWebView() throws Exception {
        Field known = Class.forName("android.webkit.WebViewHost")
                .getDeclaredField("sVersionKnown");
        known.setAccessible(true);
        known.set(null, true);
    }

    static void mockAuthentication() throws Exception {
        Class<?> backend = Class.forName(
                "android.hardware.biometrics.BiometricManager$Host$Backend");
        Field field = Class.forName("android.hardware.biometrics.BiometricManager$Host")
                .getDeclaredField("sBackend");
        field.setAccessible(true);
        field.set(null, Proxy.newProxyInstance(backend.getClassLoader(),
                new Class<?>[] {backend}, (proxy, method, args) -> {
                    check(method.getName().equals("available"),
                            "a feature check authenticates: " + method.getName());
                    return available;
                }));
    }

    static void sensors(int... types) throws Exception {
        Constructor<Sensor> c = Sensor.class.getDeclaredConstructor(
                String.class, int.class, int.class, float.class, float.class);
        c.setAccessible(true);
        Sensor[] list = new Sensor[types.length];
        for (int i = 0; i < types.length; i++) {
            list[i] = c.newInstance("sensor " + i, types[i], i, 1f, 1f);
        }
        Field field = SensorManager.class.getDeclaredField("sSensors");
        field.setAccessible(true);
        field.set(null, list);
    }
}
