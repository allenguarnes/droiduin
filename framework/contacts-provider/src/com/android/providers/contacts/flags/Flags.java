package com.android.providers.contacts.flags;

/**
 * The feature flags Contacts Storage reads, at their android-15.0.0_r36 values: AOSP generates
 * this class from contactsprovider_flags.aconfig, whose flags are all off in that release. Also
 * {@code android.provider.Flags.newDefaultAccountApiEnabled}, the framework flag of the default
 * account API (off too).
 */
public final class Flags {
    private Flags() {}

    public static boolean cp2AccountMoveFlag() {
        return false;
    }

    public static boolean cp2AccountMoveSyncStubFlag() {
        return false;
    }

    public static boolean enableNewDefaultAccountRuleFlag() {
        return false;
    }

    public static boolean cp2SyncSearchIndexFlag() {
        return false;
    }

    public static boolean disableMoveToIneligibleDefaultAccountFlag() {
        return false;
    }

    public static boolean cp2AccountMoveDeleteNonCommonDataRowsFlag() {
        return false;
    }

    /** {@code android.provider.Flags.newDefaultAccountApiEnabled}. */
    public static boolean newDefaultAccountApiEnabled() {
        return false;
    }
}
