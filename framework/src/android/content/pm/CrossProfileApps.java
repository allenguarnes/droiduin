package android.content.pm;

/**
 * Cross-profile apps service of a single-user system: the app's user has no other profiles
 * (no work or clone profile), so there is no target profile, the app can't request the
 * interact-across-profiles access, and starting an activity in another profile is refused
 * with a {@link SecurityException}, as Android refuses a user outside the profile group.
 */
public class CrossProfileApps {
    public static final String ACTION_CAN_INTERACT_ACROSS_PROFILES_CHANGED = "android.content.pm.action.CAN_INTERACT_ACROSS_PROFILES_CHANGED";

    private static final CrossProfileApps INSTANCE = new CrossProfileApps();

    CrossProfileApps() {
    }

    /** The {@code crossprofileapps} service. */
    @droiduin.Internal
    public static CrossProfileApps get() {
        return INSTANCE;
    }

    private static SecurityException notTarget(android.os.UserHandle user) {
        return new SecurityException(user + " is not a valid target user profile");
    }

    public boolean canInteractAcrossProfiles() {
        return false;
    }
    public boolean canRequestInteractAcrossProfiles() {
        return false;
    }
    public android.content.Intent createRequestInteractAcrossProfilesIntent() {
        throw new SecurityException("The calling package can not request to interact across profiles.");
    }
    public android.graphics.drawable.Drawable getProfileSwitchingIconDrawable(android.os.UserHandle p0) {
        throw notTarget(p0);
    }
    public CharSequence getProfileSwitchingLabel(android.os.UserHandle p0) {
        throw notTarget(p0);
    }
    /** None: no other profiles. */
    public java.util.List<android.os.UserHandle> getTargetUserProfiles() {
        return new java.util.ArrayList<>();
    }
    public boolean isManagedProfile(android.os.UserHandle p0) {
        return false;
    }
    public boolean isProfile(android.os.UserHandle p0) {
        return false;
    }
    public void startActivity(android.content.Intent p0, android.os.UserHandle p1, android.app.Activity p2) {
        throw notTarget(p1);
    }
    public void startActivity(android.content.Intent p0, android.os.UserHandle p1, android.app.Activity p2, android.os.Bundle p3) {
        throw notTarget(p1);
    }
    public void startMainActivity(android.content.ComponentName p0, android.os.UserHandle p1) {
        throw notTarget(p1);
    }
    public void startMainActivity(android.content.ComponentName p0, android.os.UserHandle p1, android.app.Activity p2, android.os.Bundle p3) {
        throw notTarget(p1);
    }
}
