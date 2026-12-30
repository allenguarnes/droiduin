package android.os;

/**
 * Device and release identity. Droiduin presents itself as an Android 15 (API 35) desktop
 * device of the host's ABI ({@code ro.product.cpu.abi}) whose strings name Droiduin, unless
 * the user chose a phone profile for the app in the hub. As on Android, the identity fields come from system properties
 * ({@link SystemProperties}, {@code ro.product.model} and so on), read once when the class
 * initializes, so they are not compile-time constants: framework code reads them at run time
 * like apps do. The literals are Droiduin's own values, for a JVM without the runtime's
 * natives. The release, SDK level and ABIs never change.
 */

public class Build {
    public static final String UNKNOWN = "unknown";
    public static final int BACKPORTED_FIX_STATUS_FIXED = 1;
    public static final int BACKPORTED_FIX_STATUS_NOT_APPLICABLE = 2;
    public static final int BACKPORTED_FIX_STATUS_NOT_FIXED = 3;
    public static final int BACKPORTED_FIX_STATUS_UNKNOWN = 0;
    public static final String BOARD = getString("ro.product.board", "droiduin");
    public static final String BOOTLOADER = getString("ro.bootloader", UNKNOWN);
    public static final String BRAND = getString("ro.product.brand", "droiduin");
    // As ART's native bridge resets them for an app it runs (the launcher's droiduin.app_abi,
    // when the arm64 bridge runs all this app's native code).
    @Deprecated public static final String CPU_ABI = System.getProperty("droiduin.app_abi",
            getString("ro.product.cpu.abi", "x86_64"));
    @Deprecated public static final String CPU_ABI2 =
            System.getProperty("droiduin.app_abi") != null ? "" : secondAbi();
    public static final String DEVICE = getString("ro.product.device", "droiduin");
    public static final String DISPLAY = getString("ro.build.display.id", "droiduin");
    public static final String FINGERPRINT = getString("ro.build.fingerprint",
            "droiduin/droiduin/droiduin:15/AP4A/0:user/release-keys");
    public static final String HARDWARE = getString("ro.hardware", "droiduin");
    public static final String HOST = getString("ro.build.host", "localhost");
    public static final String ID = getString("ro.build.id", "AP4A");
    public static final String MANUFACTURER = getString("ro.product.manufacturer", "Droiduin");
    public static final String MODEL = getString("ro.product.model", "Droiduin");
    public static final String ODM_SKU = UNKNOWN;
    public static final String PRODUCT = getString("ro.product.name", "droiduin");
    @Deprecated public static final String RADIO = UNKNOWN;
    @Deprecated public static final String SERIAL = UNKNOWN;
    public static final String SKU = UNKNOWN;
    public static final String SOC_MANUFACTURER = getString("ro.soc.manufacturer", UNKNOWN);
    public static final String SOC_MODEL = getString("ro.soc.model", UNKNOWN);
    public static final String[] SUPPORTED_32_BIT_ABIS = {};
    // As AOSP: from the ABI list properties (the host's, then arm64-v8a when ARM translation
    // is usable; arm64-v8a alone when it runs all this app's native code).
    public static final String[] SUPPORTED_64_BIT_ABIS = getStringList("ro.product.cpu.abilist64", "x86_64");
    public static final String[] SUPPORTED_ABIS = getStringList("ro.product.cpu.abilist", "x86_64");
    public static final String TAGS = getString("ro.build.tags", "release-keys");
    public static final long TIME = 0L;
    public static final String TYPE = getString("ro.build.type", "user");
    public static final String USER = getString("ro.build.user", "droiduin");
    public Build() {
        throw new droiduin.NotImplemented("android.os.Build#<init>()");
    }
    /** System property {@code property}, or {@code def} when it is unset. */
    private static String getString(String property, String def) {
        return SystemProperties.get(property, def);
    }

    /** The second ABI of the device's list, or "" (AOSP's CPU_ABI2). */
    private static String secondAbi() {
        String[] abis = getStringList("ro.product.cpu.abilist", CPU_ABI);
        return abis.length > 1 ? abis[1] : "";
    }

    /** The comma-separated list in system property {@code property}, or {@code def} alone. */
    private static String[] getStringList(String property, String def) {
        String value = SystemProperties.get(property, "");
        return value.isEmpty() ? new String[] {def} : value.split(",");
    }
    public static int getBackportedFixStatus(long p0) {
        throw new droiduin.NotImplemented("android.os.Build#getBackportedFixStatus(long)");
    }
    /**
     * The partitions among AOSP's update candidates (bootimage, odm, product, system_ext,
     * system, vendor) whose {@code ro.<name>.build.fingerprint} is set, as AOSP lists them
     * (Build.java @ android-15.0.0_r36).
     */
    public static java.util.List<android.os.Build.Partition> getFingerprintedPartitions() {
        java.util.ArrayList<Partition> partitions = new java.util.ArrayList<>();
        String[] names = {"bootimage", "odm", "product", "system_ext",
                Partition.PARTITION_NAME_SYSTEM, "vendor"};
        for (String name : names) {
            String fingerprint = SystemProperties.get("ro." + name + ".build.fingerprint");
            if (fingerprint.isEmpty()) {
                continue;
            }
            long time = getLong("ro." + name + ".build.date.utc") * 1000;
            partitions.add(new Partition(name, fingerprint, time));
        }
        return partitions;
    }

    /** System property {@code property} as a number, or -1 (AOSP's Build.getLong). */
    private static long getLong(String property) {
        try {
            return Long.parseLong(SystemProperties.get(property));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
    public static int getMajorSdkVersion(int p0) {
        throw new droiduin.NotImplemented("android.os.Build#getMajorSdkVersion(int)");
    }
    public static int getMinorSdkVersion(int p0) {
        throw new droiduin.NotImplemented("android.os.Build#getMinorSdkVersion(int)");
    }
    public static String getRadioVersion() {
        return null;
    }
    /**
     * Refused, as Android refuses every app without the privileged phone-state permission
     * since API 29 (no app here holds it); callers catch the SecurityException and go on
     * without a serial number.
     */
    public static String getSerial() {
        throw new SecurityException("getSerial: The user " + android.os.Process.myUid()
                + " does not meet the requirements to access device identifiers.");
    }
    public static class Partition {
        public static final String PARTITION_NAME_SYSTEM = "system";
        private final String mName;
        private final String mFingerprint;
        private final long mTimeMs;
        private Partition(String name, String fingerprint, long timeMs) {
            mName = name;
            mFingerprint = fingerprint;
            mTimeMs = timeMs;
        }
        public long getBuildTimeMillis() {
            return mTimeMs;
        }
        public String getFingerprint() {
            return mFingerprint;
        }
        public String getName() {
            return mName;
        }
        @Override
        public boolean equals(Object o) {
            return o instanceof Partition op && mName.equals(op.mName)
                    && mFingerprint.equals(op.mFingerprint) && mTimeMs == op.mTimeMs;
        }
        @Override
        public int hashCode() {
            return java.util.Objects.hash(mName, mFingerprint, mTimeMs);
        }
    }
    public static class VERSION {
        public static final String BASE_OS = Build.getString("ro.build.version.base_os", "");
        public static final String CODENAME = "REL";
        public static final String INCREMENTAL =
                Build.getString("ro.build.version.incremental", "0");
        public static final int MEDIA_PERFORMANCE_CLASS = 0;
        public static final int PREVIEW_SDK_INT = 0;
        public static final String RELEASE = "15";
        public static final String RELEASE_OR_CODENAME = "15";
        public static final String RELEASE_OR_PREVIEW_DISPLAY = "15";
        @Deprecated public static final String SDK = "35";
        public static final int SDK_INT = 35;
        public static final int SDK_INT_FULL = 3500000;
        public static final String SECURITY_PATCH =
                Build.getString("ro.build.version.security_patch", "2026-12-01");
        public VERSION() {
            throw new droiduin.NotImplemented("android.os.Build.VERSION#<init>()");
        }
    }
    public static class VERSION_CODES {
        public static final int BAKLAVA = 10000;
        public static final int BASE = 1;
        public static final int BASE_1_1 = 2;
        public static final int CUPCAKE = 3;
        public static final int CUR_DEVELOPMENT = 10000;
        public static final int DONUT = 4;
        public static final int ECLAIR = 5;
        public static final int ECLAIR_0_1 = 6;
        public static final int ECLAIR_MR1 = 7;
        public static final int FROYO = 8;
        public static final int GINGERBREAD = 9;
        public static final int GINGERBREAD_MR1 = 10;
        public static final int HONEYCOMB = 11;
        public static final int HONEYCOMB_MR1 = 12;
        public static final int HONEYCOMB_MR2 = 13;
        public static final int ICE_CREAM_SANDWICH = 14;
        public static final int ICE_CREAM_SANDWICH_MR1 = 15;
        public static final int JELLY_BEAN = 16;
        public static final int JELLY_BEAN_MR1 = 17;
        public static final int JELLY_BEAN_MR2 = 18;
        public static final int KITKAT = 19;
        public static final int KITKAT_WATCH = 20;
        public static final int LOLLIPOP = 21;
        public static final int LOLLIPOP_MR1 = 22;
        public static final int M = 23;
        public static final int N = 24;
        public static final int N_MR1 = 25;
        public static final int O = 26;
        public static final int O_MR1 = 27;
        public static final int P = 28;
        public static final int Q = 29;
        public static final int R = 30;
        public static final int S = 31;
        public static final int S_V2 = 32;
        public static final int TIRAMISU = 33;
        public static final int UPSIDE_DOWN_CAKE = 34;
        public static final int VANILLA_ICE_CREAM = 35;
        public VERSION_CODES() {
            throw new droiduin.NotImplemented("android.os.Build.VERSION_CODES#<init>()");
        }
    }
    public static class VERSION_CODES_FULL {
        public static final int BAKLAVA = 1000000000;
        public static final int BASE = 100000;
        public static final int BASE_1_1 = 200000;
        public static final int CUPCAKE = 300000;
        public static final int DONUT = 400000;
        public static final int ECLAIR = 500000;
        public static final int ECLAIR_0_1 = 600000;
        public static final int ECLAIR_MR1 = 700000;
        public static final int FROYO = 800000;
        public static final int GINGERBREAD = 900000;
        public static final int GINGERBREAD_MR1 = 1000000;
        public static final int HONEYCOMB = 1100000;
        public static final int HONEYCOMB_MR1 = 1200000;
        public static final int HONEYCOMB_MR2 = 1300000;
        public static final int ICE_CREAM_SANDWICH = 1400000;
        public static final int ICE_CREAM_SANDWICH_MR1 = 1500000;
        public static final int JELLY_BEAN = 1600000;
        public static final int JELLY_BEAN_MR1 = 1700000;
        public static final int JELLY_BEAN_MR2 = 1800000;
        public static final int KITKAT = 1900000;
        public static final int KITKAT_WATCH = 2000000;
        public static final int LOLLIPOP = 2100000;
        public static final int LOLLIPOP_MR1 = 2200000;
        public static final int M = 2300000;
        public static final int N = 2400000;
        public static final int N_MR1 = 2500000;
        public static final int O = 2600000;
        public static final int O_MR1 = 2700000;
        public static final int P = 2800000;
        public static final int Q = 2900000;
        public static final int R = 3000000;
        public static final int S = 3100000;
        public static final int S_V2 = 3200000;
        public static final int TIRAMISU = 3300000;
        public static final int UPSIDE_DOWN_CAKE = 3400000;
        public static final int VANILLA_ICE_CREAM = 3500000;
        VERSION_CODES_FULL() {
        }
    }
}
