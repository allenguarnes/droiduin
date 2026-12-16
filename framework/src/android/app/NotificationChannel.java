package android.app;

/**
 * A notification channel: its importance sets how notifications posted to it show on the
 * desktop (urgency, silence). Kept in memory by {@code NotificationManager}; apps recreate
 * their channels at each start, as Android lets them.
 */
public final class NotificationChannel implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.NotificationChannel> CREATOR = null;
    public static final String DEFAULT_CHANNEL_ID = "miscellaneous";
    public static final String EDIT_CONVERSATION = "conversation";
    public static final String EDIT_IMPORTANCE = "importance";
    public static final String EDIT_LAUNCHER = "launcher";
    public static final String EDIT_LOCKED_DEVICE = "locked";
    public static final String EDIT_SOUND = "sound";
    public static final String EDIT_VIBRATION = "vibration";
    public static final String EDIT_ZEN = "zen";
    private final String mId;
    private CharSequence mName;
    private int mImportance;
    private String mDescription;
    private String mGroup;
    private boolean mShowBadge = true;
    private boolean mBypassDnd;
    private boolean mLights;
    private int mLightColor;
    private boolean mVibration;
    private long[] mVibrationPattern;
    private android.os.VibrationEffect mVibrationEffect;
    private android.net.Uri mSound = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI;
    private android.media.AudioAttributes mAudioAttributes = Notification.AUDIO_ATTRIBUTES_DEFAULT;
    private int mLockscreenVisibility = -1000;
    private boolean mBubbles;
    private boolean mBlockable;
    private String mParentId;
    private String mConversationId;
    public NotificationChannel(String p0, CharSequence p1, int p2) {
        if (p2 < NotificationManager.IMPORTANCE_NONE || p2 > NotificationManager.IMPORTANCE_MAX) {
            throw new IllegalArgumentException("Invalid importance level");
        }
        mId = p0;
        mName = p1;
        mImportance = p2;
    }
    public boolean canBubble() {
        return mBubbles;
    }
    public boolean canBypassDnd() {
        return mBypassDnd;
    }
    public boolean canShowBadge() {
        return mShowBadge;
    }
    public int describeContents() {
        return 0;
    }
    public void enableLights(boolean p0) {
        mLights = p0;
    }
    public void enableVibration(boolean p0) {
        mVibration = p0;
    }
    public android.media.AudioAttributes getAudioAttributes() {
        return mAudioAttributes;
    }
    public String getConversationId() {
        return mConversationId;
    }
    public String getDescription() {
        return mDescription;
    }
    public String getGroup() {
        return mGroup;
    }
    public String getId() {
        return mId;
    }
    public int getImportance() {
        return mImportance;
    }
    public int getLightColor() {
        return mLightColor;
    }
    public int getLockscreenVisibility() {
        return mLockscreenVisibility;
    }
    public CharSequence getName() {
        return mName;
    }
    public String getParentChannelId() {
        return mParentId;
    }
    public android.net.Uri getSound() {
        return mSound;
    }
    public android.os.VibrationEffect getVibrationEffect() {
        return mVibrationEffect;
    }
    public long[] getVibrationPattern() {
        return mVibrationPattern;
    }
    public boolean hasUserSetImportance() {
        return false;
    }
    public boolean hasUserSetSound() {
        return false;
    }
    public boolean isBlockable() {
        return mBlockable;
    }
    public boolean isConversation() {
        return mParentId != null;
    }
    public boolean isDemoted() {
        return false;
    }
    public boolean isImportantConversation() {
        return false;
    }
    public void setAllowBubbles(boolean p0) {
        mBubbles = p0;
    }
    public void setBlockable(boolean p0) {
        mBlockable = p0;
    }
    public void setBypassDnd(boolean p0) {
        mBypassDnd = p0;
    }
    public void setConversationId(String p0, String p1) {
        mParentId = p0;
        mConversationId = p1;
    }
    public void setDescription(String p0) {
        mDescription = p0;
    }
    public void setGroup(String p0) {
        mGroup = p0;
    }
    public void setImportance(int p0) {
        mImportance = p0;
    }
    public void setLightColor(int p0) {
        mLightColor = p0;
    }
    public void setLockscreenVisibility(int p0) {
        mLockscreenVisibility = p0;
    }
    public void setName(CharSequence p0) {
        mName = p0;
    }
    public void setShowBadge(boolean p0) {
        mShowBadge = p0;
    }
    public void setSound(android.net.Uri p0, android.media.AudioAttributes p1) {
        mSound = p0;
        mAudioAttributes = p1;
    }
    public void setVibrationEffect(android.os.VibrationEffect p0) {
        mVibrationEffect = p0;
        mVibration = p0 != null;
    }
    public void setVibrationPattern(long[] p0) {
        mVibrationPattern = p0;
        mVibration = p0 != null && p0.length > 0;
    }
    public boolean shouldShowLights() {
        return mLights;
    }
    public boolean shouldVibrate() {
        return mVibration;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.NotificationChannel#writeToParcel(android.os.Parcel,int)");
    }
}
