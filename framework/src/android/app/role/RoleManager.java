package android.app.role;

/**
 * The role service of a desktop: no role (dialer, SMS, browser, home, call screening...) exists
 * here, so none is available or held; a request intent names AOSP's permission controller.
 */
public final class RoleManager {
    public static final String ROLE_ASSISTANT = "android.app.role.ASSISTANT";
    public static final String ROLE_BROWSER = "android.app.role.BROWSER";
    public static final String ROLE_CALL_REDIRECTION = "android.app.role.CALL_REDIRECTION";
    public static final String ROLE_CALL_SCREENING = "android.app.role.CALL_SCREENING";
    public static final String ROLE_DIALER = "android.app.role.DIALER";
    public static final String ROLE_EMERGENCY = "android.app.role.EMERGENCY";
    public static final String ROLE_HOME = "android.app.role.HOME";
    public static final String ROLE_NOTES = "android.app.role.NOTES";
    public static final String ROLE_SMS = "android.app.role.SMS";
    public static final String ROLE_WALLET = "android.app.role.WALLET";
    private static final RoleManager INSTANCE = new RoleManager();

    RoleManager() {
    }

    @droiduin.Internal
    public static RoleManager get() {
        return INSTANCE;
    }
    public android.content.Intent createRequestRoleIntent(String p0) {
        if (android.text.TextUtils.isEmpty(p0)) {
            throw new IllegalArgumentException("roleName cannot be null or empty");
        }
        // AOSP's request, for the permission controller (absent here: nothing answers it).
        android.content.Intent intent = new android.content.Intent("android.app.role.action.REQUEST_ROLE");
        intent.setPackage("com.android.permissioncontroller");
        intent.putExtra("android.intent.extra.ROLE_NAME", p0);
        return intent;
    }
    public boolean isRoleAvailable(String p0) {
        if (android.text.TextUtils.isEmpty(p0)) {
            throw new IllegalArgumentException("roleName cannot be null or empty");
        }
        return false;
    }
    public boolean isRoleHeld(String p0) {
        if (android.text.TextUtils.isEmpty(p0)) {
            throw new IllegalArgumentException("roleName cannot be null or empty");
        }
        return false;
    }
}
