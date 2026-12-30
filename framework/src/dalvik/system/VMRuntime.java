package dalvik.system;

import android.app.Application;
import java.lang.reflect.Array;

/**
 * ART's hidden runtime interface, for apps and libraries that reach it by reflection or JNI
 * ({@code FindClass("dalvik/system/VMRuntime")}). Answers describe this runtime: 64-bit
 * (the device's first ABI), no hidden-API restrictions (so exemptions are no-ops), not
 * debuggable, and no heap tuning. Raw heap addresses do not exist on HotSpot's moving collectors:
 * {@link #newNonMovableArray} and {@link #addressOf} throw. Nothing here reaches
 * {@code sun.misc.Unsafe}.
 */
public final class VMRuntime {
    private static final VMRuntime THE_ONE = new VMRuntime();

    /** {@code VMRuntime.SDK_VERSION_CUR_DEVELOPMENT}: ART's target SDK until one is set. */
    private static final int SDK_VERSION_CUR_DEVELOPMENT = 10000;

    private volatile int mTargetSdkVersion;
    private volatile float mTargetHeapUtilization = 0.75f;

    private VMRuntime() {}

    public static VMRuntime getRuntime() {
        return THE_ONE;
    }

    public static String getCurrentInstructionSet() {
        // x86_64, or arm64 where a phone profile's ABI list is arm64 alone.
        return getInstructionSet(android.os.Build.SUPPORTED_ABIS[0]);
    }

    public static boolean is64BitInstructionSet(String instructionSet) {
        return "arm64".equals(instructionSet) || "x86_64".equals(instructionSet)
                || "mips64".equals(instructionSet) || "riscv64".equals(instructionSet);
    }

    public static boolean is64BitAbi(String abi) {
        return is64BitInstructionSet(getInstructionSet(abi));
    }

    /** The instruction set of an ABI ({@code arm64-v8a} is {@code arm64}). */
    public static String getInstructionSet(String abi) {
        return switch (abi) {
            case "armeabi", "armeabi-v7a" -> "arm";
            case "arm64-v8a" -> "arm64";
            case "x86" -> "x86";
            case "x86_64" -> "x86_64";
            case "riscv64" -> "riscv64";
            default -> throw new IllegalArgumentException("Unsupported ABI: " + abi);
        };
    }

    public boolean is64Bit() {
        return true;
    }

    public String vmInstructionSet() {
        return getCurrentInstructionSet();
    }

    /** ART's {@code java.vm.version}. */
    public String vmVersion() {
        return "2.1.0";
    }

    public String vmLibrary() {
        return "libart.so";
    }

    public String[] properties() {
        return new String[0];
    }

    public String bootClassPath() {
        return System.getProperty("java.class.path", "");
    }

    public String classPath() {
        return System.getProperty("java.class.path", "");
    }

    /**
     * The app's target SDK: the one set, else the running app's manifest's, else ART's
     * default.
     */
    public int getTargetSdkVersion() {
        int set = mTargetSdkVersion;
        if (set != 0) {
            return set;
        }
        Application app = droiduin.app.Services.application();
        return app != null ? app.getApplicationInfo().targetSdkVersion
                : SDK_VERSION_CUR_DEVELOPMENT;
    }

    public void setTargetSdkVersion(int targetSdkVersion) {
        mTargetSdkVersion = targetSdkVersion;
    }

    /** No-op: there are no hidden-API restrictions to exempt from. */
    public void setHiddenApiExemptions(String[] signaturePrefixes) {
    }

    public void setHiddenApiAccessLogSamplingRate(int rate) {
    }

    public boolean isJavaDebuggable() {
        return false;
    }

    public boolean isNativeDebuggable() {
        return false;
    }

    public boolean isDebuggerActive() {
        return false;
    }

    public float getTargetHeapUtilization() {
        return mTargetHeapUtilization;
    }

    public float setTargetHeapUtilization(float newTarget) {
        float old = mTargetHeapUtilization;
        mTargetHeapUtilization = newTarget;
        return old;
    }

    public void clearGrowthLimit() {
    }

    public void clampGrowthLimit() {
    }

    public void registerNativeAllocation(long bytes) {
    }

    public void registerNativeFree(long bytes) {
    }

    public void requestConcurrentGC() {
    }

    /** An array of exactly {@code minLength} elements: HotSpot arrays have no padding. */
    public Object newUnpaddedArray(Class<?> componentType, int minLength) {
        return Array.newInstance(componentType, minLength);
    }

    /** Throws: HotSpot's collectors move every object. */
    public Object newNonMovableArray(Class<?> componentType, int length) {
        throw new UnsupportedOperationException("VMRuntime.newNonMovableArray: no non-movable"
                + " heap on this runtime");
    }

    /** Throws: objects have no stable address on this runtime. */
    public long addressOf(Object array) {
        throw new UnsupportedOperationException("VMRuntime.addressOf: no stable object"
                + " addresses on this runtime");
    }
}
