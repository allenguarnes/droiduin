/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package android.content.pm;

/** The app as its manifest declares it: plain data (see droiduin.app.ContextImpl). */
public class ApplicationInfo extends android.content.pm.PackageItemInfo implements android.os.Parcelable {
    public static final int CATEGORY_ACCESSIBILITY = 8;
    public static final int CATEGORY_AUDIO = 1;
    public static final int CATEGORY_GAME = 0;
    public static final int CATEGORY_IMAGE = 3;
    public static final int CATEGORY_MAPS = 6;
    public static final int CATEGORY_NEWS = 5;
    public static final int CATEGORY_PRODUCTIVITY = 7;
    public static final int CATEGORY_SOCIAL = 4;
    public static final int CATEGORY_UNDEFINED = -1;
    public static final int CATEGORY_VIDEO = 2;
    public static final android.os.Parcelable.Creator<android.content.pm.ApplicationInfo> CREATOR = null;
    public static final int FLAG_ALLOW_BACKUP = 32768;
    public static final int FLAG_ALLOW_CLEAR_USER_DATA = 64;
    public static final int FLAG_ALLOW_TASK_REPARENTING = 32;
    public static final int FLAG_DEBUGGABLE = 2;
    public static final int FLAG_EXTERNAL_STORAGE = 262144;
    public static final int FLAG_EXTRACT_NATIVE_LIBS = 268435456;
    public static final int FLAG_FACTORY_TEST = 16;
    public static final int FLAG_FULL_BACKUP_ONLY = 67108864;
    public static final int FLAG_HARDWARE_ACCELERATED = 536870912;
    public static final int FLAG_HAS_CODE = 4;
    public static final int FLAG_INSTALLED = 8388608;
    public static final int FLAG_IS_DATA_ONLY = 16777216;
    @Deprecated public static final int FLAG_IS_GAME = 33554432;
    public static final int FLAG_KILL_AFTER_RESTORE = 65536;
    public static final int FLAG_LARGE_HEAP = 1048576;
    public static final int FLAG_MULTIARCH = -2147483648;
    public static final int FLAG_PERSISTENT = 8;
    public static final int FLAG_RESIZEABLE_FOR_SCREENS = 4096;
    public static final int FLAG_RESTORE_ANY_VERSION = 131072;
    public static final int FLAG_STOPPED = 2097152;
    public static final int FLAG_SUPPORTS_LARGE_SCREENS = 2048;
    public static final int FLAG_SUPPORTS_NORMAL_SCREENS = 1024;
    public static final int FLAG_SUPPORTS_RTL = 4194304;
    @Deprecated public static final int FLAG_SUPPORTS_SCREEN_DENSITIES = 8192;
    public static final int FLAG_SUPPORTS_SMALL_SCREENS = 512;
    public static final int FLAG_SUPPORTS_XLARGE_SCREENS = 524288;
    public static final int FLAG_SUSPENDED = 1073741824;
    public static final int FLAG_SYSTEM = 1;
    public static final int FLAG_TEST_ONLY = 256;
    public static final int FLAG_UPDATED_SYSTEM_APP = 128;
    public static final int FLAG_USES_CLEARTEXT_TRAFFIC = 134217728;
    public static final int FLAG_VM_SAFE_MODE = 16384;
    public static final int GWP_ASAN_ALWAYS = 1;
    public static final int GWP_ASAN_DEFAULT = -1;
    public static final int GWP_ASAN_NEVER = 0;
    public static final int MEMTAG_ASYNC = 1;
    public static final int MEMTAG_DEFAULT = -1;
    public static final int MEMTAG_OFF = 0;
    public static final int MEMTAG_SYNC = 2;
    public static final int RAW_EXTERNAL_STORAGE_ACCESS_DEFAULT = 0;
    public static final int RAW_EXTERNAL_STORAGE_ACCESS_NOT_REQUESTED = 2;
    public static final int RAW_EXTERNAL_STORAGE_ACCESS_REQUESTED = 1;
    public static final int ZEROINIT_DEFAULT = -1;
    public static final int ZEROINIT_DISABLED = 0;
    public static final int ZEROINIT_ENABLED = 1;
    public String appComponentFactory;
    public String backupAgentName;
    public int category;
    public String className;
    public int compatibleWidthLimitDp;
    public int compileSdkVersion;
    public String compileSdkVersionCodename;
    public String dataDir;
    public int descriptionRes;
    public String deviceProtectedDataDir;
    public boolean enabled;
    public int flags;
    public int largestWidthLimitDp;
    public String manageSpaceActivityName;
    public int minSdkVersion;
    public String nativeLibraryDir;
    /**
     * AOSP's hidden field: the dir of the package's native libraries, a dir per instruction
     * set beneath ({@code /data/app/<pkg>/lib}), whose {@link #nativeLibraryDir} is the
     * primary ABI's ({@code lib/x86_64}). Apps read it by reflection.
     */
    @droiduin.Internal
    public String nativeLibraryRootDir;
    /**
     * AOSP's hidden field: the ABI the package's native libraries were installed for (null
     * without native code). SoLoader reads it by reflection.
     */
    @droiduin.Internal
    public String primaryCpuAbi;
    /**
     * AOSP's hidden field: the {@code <application android:localeConfig>} XML resource, 0
     * if none ({@link android.app.LocaleConfig} reads it).
     */
    @droiduin.Internal
    public int localeConfigRes;
    /**
     * AOSP's hidden field: the {@code <application android:networkSecurityConfig>} XML
     * resource, 0 if none ({@code android.security.net.config.ManifestConfigSource}).
     */
    @droiduin.Internal
    public int networkSecurityConfigRes;
    /**
     * AOSP's hidden field: {@code PRIVATE_FLAG_*} bits, of which {@link #PRIVATE_FLAG_PRIVILEGED}
     * is set (apps read it by reflection to tell privileged system apps).
     */
    @droiduin.Internal
    public int privateFlags;
    /** AOSP's hidden flag: a privileged system app ({@code /system/priv-app}). */
    @droiduin.Internal
    public static final int PRIVATE_FLAG_PRIVILEGED = 1 << 3;
    /**
     * AOSP's hidden flag: {@code <manifest android:isolatedSplits>}, its feature splits load
     * through class loaders of their own ({@code droiduin.app.SplitLoaders}).
     */
    @droiduin.Internal
    public static final int PRIVATE_FLAG_ISOLATED_SPLIT_LOADING = 1 << 15;
    public String permission;
    public String processName;
    public String publicSourceDir;
    public int requiresSmallestWidthDp;
    public String[] sharedLibraryFiles;
    public String sourceDir;
    public String[] splitNames;
    public String[] splitPublicSourceDirs;
    public String[] splitSourceDirs;
    public java.util.UUID storageUuid;
    public int targetSdkVersion;
    public String taskAffinity;
    public int theme;
    public int uiOptions;
    public int uid;
    public ApplicationInfo() {
    }
    public ApplicationInfo(android.content.pm.ApplicationInfo p0) {
        super(p0);
        appComponentFactory = p0.appComponentFactory;
        backupAgentName = p0.backupAgentName;
        category = p0.category;
        className = p0.className;
        compatibleWidthLimitDp = p0.compatibleWidthLimitDp;
        compileSdkVersion = p0.compileSdkVersion;
        compileSdkVersionCodename = p0.compileSdkVersionCodename;
        dataDir = p0.dataDir;
        descriptionRes = p0.descriptionRes;
        deviceProtectedDataDir = p0.deviceProtectedDataDir;
        enabled = p0.enabled;
        flags = p0.flags;
        privateFlags = p0.privateFlags;
        largestWidthLimitDp = p0.largestWidthLimitDp;
        manageSpaceActivityName = p0.manageSpaceActivityName;
        minSdkVersion = p0.minSdkVersion;
        nativeLibraryDir = p0.nativeLibraryDir;
        nativeLibraryRootDir = p0.nativeLibraryRootDir;
        primaryCpuAbi = p0.primaryCpuAbi;
        localeConfigRes = p0.localeConfigRes;
        networkSecurityConfigRes = p0.networkSecurityConfigRes;
        permission = p0.permission;
        processName = p0.processName;
        publicSourceDir = p0.publicSourceDir;
        requiresSmallestWidthDp = p0.requiresSmallestWidthDp;
        sharedLibraryFiles = p0.sharedLibraryFiles;
        sourceDir = p0.sourceDir;
        splitNames = p0.splitNames;
        splitPublicSourceDirs = p0.splitPublicSourceDirs;
        splitSourceDirs = p0.splitSourceDirs;
        storageUuid = p0.storageUuid;
        targetSdkVersion = p0.targetSdkVersion;
        taskAffinity = p0.taskAffinity;
        theme = p0.theme;
        uiOptions = p0.uiOptions;
        uid = p0.uid;
    }
    public boolean areAttributionsUserVisible() {
        return false; // the manifest default; attributions are not read here
    }
    public int describeContents() {
        return 0;
    }
    // Derived from AOSP frameworks/base/core/java/android/content/pm/ApplicationInfo.java @ android-15.0.0_r36
    // (dump with DUMP_FLAG_ALL), less the lines for fields this class does not keep.
    // TrustKit reads networkSecurityConfigRes from this output.
    public void dump(android.util.Printer pw, String prefix) {
        super.dumpFront(pw, prefix);
        if (className != null) {
            pw.println(prefix + "className=" + className);
        }
        if (permission != null) {
            pw.println(prefix + "permission=" + permission);
        }
        pw.println(prefix + "processName=" + processName);
        pw.println(prefix + "taskAffinity=" + taskAffinity);
        pw.println(prefix + "uid=" + uid + " flags=0x" + Integer.toHexString(flags)
                + " privateFlags=0x" + Integer.toHexString(privateFlags)
                + " theme=0x" + Integer.toHexString(theme));
        pw.println(prefix + "requiresSmallestWidthDp=" + requiresSmallestWidthDp
                + " compatibleWidthLimitDp=" + compatibleWidthLimitDp
                + " largestWidthLimitDp=" + largestWidthLimitDp);
        pw.println(prefix + "sourceDir=" + sourceDir);
        if (!java.util.Objects.equals(sourceDir, publicSourceDir)) {
            pw.println(prefix + "publicSourceDir=" + publicSourceDir);
        }
        if (splitSourceDirs != null && splitSourceDirs.length > 0) {
            pw.println(prefix + "splitSourceDirs=" + java.util.Arrays.toString(splitSourceDirs));
        }
        if (splitPublicSourceDirs != null && splitPublicSourceDirs.length > 0
                && !java.util.Arrays.equals(splitSourceDirs, splitPublicSourceDirs)) {
            pw.println(prefix + "splitPublicSourceDirs="
                    + java.util.Arrays.toString(splitPublicSourceDirs));
        }
        pw.println(prefix + "dataDir=" + dataDir);
        pw.println(prefix + "deviceProtectedDataDir=" + deviceProtectedDataDir);
        if (sharedLibraryFiles != null) {
            pw.println(prefix + "sharedLibraryFiles=" + java.util.Arrays.toString(sharedLibraryFiles));
        }
        pw.println(prefix + "enabled=" + enabled
                + " minSdkVersion=" + minSdkVersion
                + " targetSdkVersion=" + targetSdkVersion);
        if (manageSpaceActivityName != null) {
            pw.println(prefix + "manageSpaceActivityName=" + manageSpaceActivityName);
        }
        if (descriptionRes != 0) {
            pw.println(prefix + "description=0x" + Integer.toHexString(descriptionRes));
        }
        if (uiOptions != 0) {
            pw.println(prefix + "uiOptions=0x" + Integer.toHexString(uiOptions));
        }
        pw.println(prefix + "supportsRtl=" + ((flags & FLAG_SUPPORTS_RTL) != 0 ? "true" : "false"));
        if (networkSecurityConfigRes != 0) {
            pw.println(prefix + "networkSecurityConfigRes=0x"
                    + Integer.toHexString(networkSecurityConfigRes));
        }
        if (category != CATEGORY_UNDEFINED) {
            pw.println(prefix + "category=" + category);
        }
        pw.println(prefix + "allowsPlaybackCapture="
                + (isAudioPlaybackCaptureAllowed() ? "true" : "false"));
        if (localeConfigRes != 0) {
            pw.println(prefix + "localeConfigRes=0x" + Integer.toHexString(localeConfigRes));
        }
        super.dumpBack(pw, prefix);
    }
    public static CharSequence getCategoryTitle(android.content.Context p0, int p1) {
        String name = switch (p1) {
            case CATEGORY_GAME -> "app_category_game";
            case CATEGORY_AUDIO -> "app_category_audio";
            case CATEGORY_VIDEO -> "app_category_video";
            case CATEGORY_IMAGE -> "app_category_image";
            case CATEGORY_SOCIAL -> "app_category_social";
            case CATEGORY_NEWS -> "app_category_news";
            case CATEGORY_MAPS -> "app_category_maps";
            case CATEGORY_PRODUCTIVITY -> "app_category_productivity";
            case CATEGORY_ACCESSIBILITY -> "app_category_accessibility";
            default -> null;
        };
        int id = name == null ? 0
                : android.content.res.Resources.getSystem().getIdentifier(name, "string", "android");
        return id != 0 ? android.content.res.Resources.getSystem().getText(id) : null;
    }
    public int getGwpAsanMode() {
        return GWP_ASAN_DEFAULT;
    }
    public java.util.Set<java.lang.String> getKnownActivityEmbeddingCerts() {
        return java.util.Collections.emptySet();
    }
    /** AOSP's hidden {@code getLocaleConfigRes}: {@link #localeConfigRes}. */
    @droiduin.Internal
    public int getLocaleConfigRes() {
        return localeConfigRes;
    }
    public int getMemtagMode() {
        return MEMTAG_DEFAULT;
    }
    public int getNativeHeapZeroInitialized() {
        return ZEROINIT_DEFAULT;
    }
    public int getRequestRawExternalStorageAccess() {
        return RAW_EXTERNAL_STORAGE_ACCESS_DEFAULT;
    }
    public boolean isAudioPlaybackCaptureAllowed() {
        // The manifest default: allowed from API 29 on.
        return targetSdkVersion >= 29;
    }
    public boolean isProfileable() {
        return true; // AOSP default: profileable by the system
    }
    public boolean isProfileableByShell() {
        return (flags & FLAG_DEBUGGABLE) != 0;
    }
    public boolean isResourceOverlay() {
        return false;
    }
    public boolean isVirtualPreload() {
        return false;
    }
    public CharSequence loadDescription(android.content.pm.PackageManager p0) {
        return descriptionRes != 0 ? p0.getText(packageName, descriptionRes, this) : null;
    }
    public static class DisplayNameComparator implements java.util.Comparator<android.content.pm.ApplicationInfo> {
        private static final java.text.Collator COLLATOR = java.text.Collator.getInstance();
        private final android.content.pm.PackageManager mPm;
        public DisplayNameComparator(android.content.pm.PackageManager p0) {
            mPm = p0;
        }
        public final int compare(android.content.pm.ApplicationInfo p0, android.content.pm.ApplicationInfo p1) {
            CharSequence a = mPm.getApplicationLabel(p0);
            CharSequence b = mPm.getApplicationLabel(p1);
            return COLLATOR.compare((a != null ? a : p0.packageName).toString(),
                    (b != null ? b : p1.packageName).toString());
        }
    }
}
