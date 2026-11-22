package android.os;

/**
 * Device and release identity. Droiduin presents itself as an Android 15 (API 35) x86_64
 * desktop device; strings name Droiduin rather than imitate a real product. The values are
 * plain {@code static final} fields, so framework code compiled against them inlines them,
 * while apps read them at run time as they do on Android.
 */

public class Build {
    public static final String UNKNOWN = "unknown";
    public static final int BACKPORTED_FIX_STATUS_FIXED = 1;
    public static final int BACKPORTED_FIX_STATUS_NOT_APPLICABLE = 2;
    public static final int BACKPORTED_FIX_STATUS_NOT_FIXED = 3;
    public static final int BACKPORTED_FIX_STATUS_UNKNOWN = 0;
    public static final String BOARD = "droiduin";
    public static final String BOOTLOADER = UNKNOWN;
    public static final String BRAND = "droiduin";
    @Deprecated public static final String CPU_ABI = "x86_64";
    @Deprecated public static final String CPU_ABI2 = "";
    public static final String DEVICE = "droiduin";
    public static final String DISPLAY = "droiduin";
    public static final String FINGERPRINT = "droiduin/droiduin/droiduin:15/AP4A/0:user/release-keys";
    public static final String HARDWARE = "droiduin";
    public static final String HOST = "localhost";
    public static final String ID = "AP4A";
    public static final String MANUFACTURER = "Droiduin";
    public static final String MODEL = "Droiduin";
    public static final String ODM_SKU = UNKNOWN;
    public static final String PRODUCT = "droiduin";
    @Deprecated public static final String RADIO = UNKNOWN;
    @Deprecated public static final String SERIAL = UNKNOWN;
    public static final String SKU = UNKNOWN;
    public static final String SOC_MANUFACTURER = UNKNOWN;
    public static final String SOC_MODEL = UNKNOWN;
    public static final String[] SUPPORTED_32_BIT_ABIS = {};
    public static final String[] SUPPORTED_64_BIT_ABIS = {"x86_64"};
    public static final String[] SUPPORTED_ABIS = {"x86_64"};
    public static final String TAGS = "release-keys";
    public static final long TIME = 0L;
    public static final String TYPE = "user";
    public static final String USER = "droiduin";
    public Build() {
        throw new droiduin.NotImplemented("android.os.Build#<init>()");
    }
    public static int getBackportedFixStatus(long p0) {
        throw new droiduin.NotImplemented("android.os.Build#getBackportedFixStatus(long)");
    }
    public static java.util.List<android.os.Build.Partition> getFingerprintedPartitions() {
        throw new droiduin.NotImplemented("android.os.Build#getFingerprintedPartitions()");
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
    public static String getSerial() {
        throw new droiduin.NotImplemented("android.os.Build#getSerial()");
    }
    public static class Partition {
        public static final String PARTITION_NAME_SYSTEM = "system";
        Partition() {
        }
        public long getBuildTimeMillis() {
            throw new droiduin.NotImplemented("android.os.Build.Partition#getBuildTimeMillis()");
        }
        public String getFingerprint() {
            throw new droiduin.NotImplemented("android.os.Build.Partition#getFingerprint()");
        }
        public String getName() {
            throw new droiduin.NotImplemented("android.os.Build.Partition#getName()");
        }
    }
    public static class VERSION {
        public static final String BASE_OS = "";
        public static final String CODENAME = "REL";
        public static final String INCREMENTAL = "0";
        public static final int MEDIA_PERFORMANCE_CLASS = 0;
        public static final int PREVIEW_SDK_INT = 0;
        public static final String RELEASE = "15";
        public static final String RELEASE_OR_CODENAME = "15";
        public static final String RELEASE_OR_PREVIEW_DISPLAY = "15";
        @Deprecated public static final String SDK = "35";
        public static final int SDK_INT = 35;
        public static final int SDK_INT_FULL = 3500000;
        public static final String SECURITY_PATCH = "2026-11-01";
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
