package android.app;

/**
 * A notification: what {@link Builder} built, as plain fields and extras (the same keys
 * Android uses, so apps that read {@link #extras} back find titles, text and style data).
 * {@link NotificationManager} shows it as a desktop notification. Styles leave their data in
 * the extras, under {@link #EXTRA_TEMPLATE}; RemoteViews are kept but never drawn.
 */
public class Notification implements android.os.Parcelable {
    public static final android.media.AudioAttributes AUDIO_ATTRIBUTES_DEFAULT =
            new android.media.AudioAttributes.Builder()
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .build();
    public static final int BADGE_ICON_LARGE = 2;
    public static final int BADGE_ICON_NONE = 0;
    public static final int BADGE_ICON_SMALL = 1;
    public static final String CATEGORY_ALARM = "alarm";
    public static final String CATEGORY_CALL = "call";
    public static final String CATEGORY_EMAIL = "email";
    public static final String CATEGORY_ERROR = "err";
    public static final String CATEGORY_EVENT = "event";
    public static final String CATEGORY_LOCATION_SHARING = "location_sharing";
    public static final String CATEGORY_MESSAGE = "msg";
    public static final String CATEGORY_MISSED_CALL = "missed_call";
    public static final String CATEGORY_NAVIGATION = "navigation";
    public static final String CATEGORY_PROGRESS = "progress";
    public static final String CATEGORY_PROMO = "promo";
    public static final String CATEGORY_RECOMMENDATION = "recommendation";
    public static final String CATEGORY_REMINDER = "reminder";
    public static final String CATEGORY_SERVICE = "service";
    public static final String CATEGORY_SOCIAL = "social";
    public static final String CATEGORY_STATUS = "status";
    public static final String CATEGORY_STOPWATCH = "stopwatch";
    public static final String CATEGORY_SYSTEM = "sys";
    public static final String CATEGORY_TRANSPORT = "transport";
    public static final String CATEGORY_VOICEMAIL = "voicemail";
    public static final String CATEGORY_WORKOUT = "workout";
    public static final int COLOR_DEFAULT = 0;
    public static final android.os.Parcelable.Creator<android.app.Notification> CREATOR = null;
    public static final int DEFAULT_ALL = -1;
    public static final int DEFAULT_LIGHTS = 4;
    public static final int DEFAULT_SOUND = 1;
    public static final int DEFAULT_VIBRATE = 2;
    public static final String EXTRA_ANSWER_COLOR = "android.answerColor";
    public static final String EXTRA_ANSWER_INTENT = "android.answerIntent";
    public static final String EXTRA_AUDIO_CONTENTS_URI = "android.audioContents";
    public static final String EXTRA_BACKGROUND_IMAGE_URI = "android.backgroundImageUri";
    public static final String EXTRA_BIG_TEXT = "android.bigText";
    public static final String EXTRA_CALL_IS_VIDEO = "android.callIsVideo";
    public static final String EXTRA_CALL_PERSON = "android.callPerson";
    public static final String EXTRA_CALL_TYPE = "android.callType";
    public static final String EXTRA_CHANNEL_GROUP_ID = "android.intent.extra.CHANNEL_GROUP_ID";
    public static final String EXTRA_CHANNEL_ID = "android.intent.extra.CHANNEL_ID";
    public static final String EXTRA_CHRONOMETER_COUNT_DOWN = "android.chronometerCountDown";
    public static final String EXTRA_COLORIZED = "android.colorized";
    public static final String EXTRA_COMPACT_ACTIONS = "android.compactActions";
    public static final String EXTRA_CONVERSATION_TITLE = "android.conversationTitle";
    public static final String EXTRA_DECLINE_COLOR = "android.declineColor";
    public static final String EXTRA_DECLINE_INTENT = "android.declineIntent";
    public static final String EXTRA_HANG_UP_INTENT = "android.hangUpIntent";
    public static final String EXTRA_HISTORIC_MESSAGES = "android.messages.historic";
    public static final String EXTRA_INFO_TEXT = "android.infoText";
    public static final String EXTRA_IS_GROUP_CONVERSATION = "android.isGroupConversation";
    @Deprecated public static final String EXTRA_LARGE_ICON = "android.largeIcon";
    public static final String EXTRA_LARGE_ICON_BIG = "android.largeIcon.big";
    public static final String EXTRA_MEDIA_SESSION = "android.mediaSession";
    public static final String EXTRA_MESSAGES = "android.messages";
    public static final String EXTRA_MESSAGING_PERSON = "android.messagingUser";
    public static final String EXTRA_NOTIFICATION_ID = "android.intent.extra.NOTIFICATION_ID";
    public static final String EXTRA_NOTIFICATION_TAG = "android.intent.extra.NOTIFICATION_TAG";
    @Deprecated public static final String EXTRA_PEOPLE = "android.people";
    public static final String EXTRA_PEOPLE_LIST = "android.people.list";
    public static final String EXTRA_PICTURE = "android.picture";
    public static final String EXTRA_PICTURE_CONTENT_DESCRIPTION = "android.pictureContentDescription";
    public static final String EXTRA_PICTURE_ICON = "android.pictureIcon";
    public static final String EXTRA_PROGRESS = "android.progress";
    public static final String EXTRA_PROGRESS_INDETERMINATE = "android.progressIndeterminate";
    public static final String EXTRA_PROGRESS_MAX = "android.progressMax";
    public static final String EXTRA_REMOTE_INPUT_DRAFT = "android.remoteInputDraft";
    public static final String EXTRA_REMOTE_INPUT_HISTORY = "android.remoteInputHistory";
    @Deprecated public static final String EXTRA_SELF_DISPLAY_NAME = "android.selfDisplayName";
    public static final String EXTRA_SHOW_BIG_PICTURE_WHEN_COLLAPSED = "android.showBigPictureWhenCollapsed";
    public static final String EXTRA_SHOW_CHRONOMETER = "android.showChronometer";
    public static final String EXTRA_SHOW_WHEN = "android.showWhen";
    @Deprecated public static final String EXTRA_SMALL_ICON = "android.icon";
    public static final String EXTRA_SUB_TEXT = "android.subText";
    public static final String EXTRA_SUMMARY_TEXT = "android.summaryText";
    public static final String EXTRA_TEMPLATE = "android.template";
    public static final String EXTRA_TEXT = "android.text";
    public static final String EXTRA_TEXT_LINES = "android.textLines";
    public static final String EXTRA_TITLE = "android.title";
    public static final String EXTRA_TITLE_BIG = "android.title.big";
    public static final String EXTRA_VERIFICATION_ICON = "android.verificationIcon";
    public static final String EXTRA_VERIFICATION_TEXT = "android.verificationText";
    public static final int FLAG_AUTO_CANCEL = 16;
    public static final int FLAG_BUBBLE = 4096;
    public static final int FLAG_FOREGROUND_SERVICE = 64;
    public static final int FLAG_GROUP_SUMMARY = 512;
    @Deprecated public static final int FLAG_HIGH_PRIORITY = 128;
    public static final int FLAG_INSISTENT = 4;
    public static final int FLAG_LOCAL_ONLY = 256;
    public static final int FLAG_NO_CLEAR = 32;
    public static final int FLAG_ONGOING_EVENT = 2;
    public static final int FLAG_ONLY_ALERT_ONCE = 8;
    public static final int FLAG_PROMOTED_ONGOING = 262144;
    @Deprecated public static final int FLAG_SHOW_LIGHTS = 1;
    public static final int FOREGROUND_SERVICE_DEFAULT = 0;
    public static final int FOREGROUND_SERVICE_DEFERRED = 2;
    public static final int FOREGROUND_SERVICE_IMMEDIATE = 1;
    public static final int GROUP_ALERT_ALL = 0;
    public static final int GROUP_ALERT_CHILDREN = 2;
    public static final int GROUP_ALERT_SUMMARY = 1;
    public static final String INTENT_CATEGORY_NOTIFICATION_PREFERENCES = "android.intent.category.NOTIFICATION_PREFERENCES";
    @Deprecated public static final int PRIORITY_DEFAULT = 0;
    @Deprecated public static final int PRIORITY_HIGH = 1;
    @Deprecated public static final int PRIORITY_LOW = -1;
    @Deprecated public static final int PRIORITY_MAX = 2;
    @Deprecated public static final int PRIORITY_MIN = -2;
    @Deprecated public static final int STREAM_DEFAULT = -1;
    public static final int VISIBILITY_PRIVATE = 0;
    public static final int VISIBILITY_PUBLIC = 1;
    public static final int VISIBILITY_SECRET = -1;
    public android.app.Notification.Action[] actions;
    @Deprecated public android.media.AudioAttributes audioAttributes = AUDIO_ATTRIBUTES_DEFAULT;
    @Deprecated public int audioStreamType;
    @Deprecated public android.widget.RemoteViews bigContentView;
    public String category;
    public int color;
    public android.app.PendingIntent contentIntent;
    @Deprecated public android.widget.RemoteViews contentView;
    @Deprecated public int defaults;
    public android.app.PendingIntent deleteIntent;
    public android.os.Bundle extras;
    public int flags;
    public android.app.PendingIntent fullScreenIntent;
    @Deprecated public android.widget.RemoteViews headsUpContentView;
    @Deprecated public int icon;
    public int iconLevel;
    @Deprecated public android.graphics.Bitmap largeIcon;
    @Deprecated public int ledARGB;
    @Deprecated public int ledOffMS;
    @Deprecated public int ledOnMS;
    public int number;
    @Deprecated public int priority;
    public android.app.Notification publicVersion;
    @Deprecated public android.net.Uri sound;
    public CharSequence tickerText;
    @Deprecated public android.widget.RemoteViews tickerView;
    @Deprecated public long[] vibrate;
    public int visibility;
    public long when;
    private String mChannelId;
    private String mGroupKey;
    private String mSortKey;
    private long mTimeout;
    private android.graphics.drawable.Icon mSmallIcon;
    private android.graphics.drawable.Icon mLargeIcon;
    private String mShortcutId;
    private BubbleMetadata mBubbleMetadata;
    private int mBadgeIcon;
    private int mGroupAlert;
    private CharSequence mSettingsText;
    private android.content.LocusId mLocusId;
    private String mShortCriticalText;
    private boolean mAllowSystemActions = true;
    public Notification() {
        when = System.currentTimeMillis();
        priority = PRIORITY_DEFAULT;
        extras = new android.os.Bundle();
    }
    @Deprecated public Notification(int p0, CharSequence p1, long p2) {
        this();
        icon = p0;
        tickerText = p1;
        when = p2;
    }
    public Notification(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.app.Notification#<init>(android.os.Parcel)");
    }
    public android.app.Notification clone() {
        Notification n = new Notification();
        n.when = when;
        n.icon = icon;
        n.iconLevel = iconLevel;
        n.number = number;
        n.contentIntent = contentIntent;
        n.deleteIntent = deleteIntent;
        n.fullScreenIntent = fullScreenIntent;
        n.tickerText = tickerText;
        n.tickerView = tickerView;
        n.contentView = contentView;
        n.bigContentView = bigContentView;
        n.headsUpContentView = headsUpContentView;
        n.largeIcon = largeIcon;
        n.sound = sound;
        n.audioStreamType = audioStreamType;
        n.audioAttributes = audioAttributes;
        n.vibrate = vibrate == null ? null : vibrate.clone();
        n.ledARGB = ledARGB;
        n.ledOnMS = ledOnMS;
        n.ledOffMS = ledOffMS;
        n.defaults = defaults;
        n.flags = flags;
        n.priority = priority;
        n.category = category;
        n.color = color;
        n.visibility = visibility;
        n.publicVersion = publicVersion == null ? null : publicVersion.clone();
        n.extras = extras == null ? null : new android.os.Bundle(extras);
        n.actions = actions == null ? null : actions.clone();
        n.mChannelId = mChannelId;
        n.mGroupKey = mGroupKey;
        n.mSortKey = mSortKey;
        n.mTimeout = mTimeout;
        n.mSmallIcon = mSmallIcon;
        n.mLargeIcon = mLargeIcon;
        n.mShortcutId = mShortcutId;
        n.mBubbleMetadata = mBubbleMetadata;
        n.mBadgeIcon = mBadgeIcon;
        n.mGroupAlert = mGroupAlert;
        n.mSettingsText = mSettingsText;
        n.mLocusId = mLocusId;
        n.mShortCriticalText = mShortCriticalText;
        n.mAllowSystemActions = mAllowSystemActions;
        return n;
    }
    public int describeContents() {
        return 0;
    }
    public android.util.Pair<android.app.RemoteInput, android.app.Notification.Action> findRemoteInputActionPair(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Notification#findRemoteInputActionPair(boolean)");
    }
    public boolean getAllowSystemGeneratedContextualActions() {
        return mAllowSystemActions;
    }
    public int getBadgeIconType() {
        return mBadgeIcon;
    }
    public android.app.Notification.BubbleMetadata getBubbleMetadata() {
        return mBubbleMetadata;
    }
    public String getChannelId() {
        return mChannelId;
    }
    public java.util.List<android.app.Notification.Action> getContextualActions() {
        java.util.List<Action> contextual = new java.util.ArrayList<>();
        if (actions != null) {
            for (Action a : actions) {
                if (a.isContextual()) {
                    contextual.add(a);
                }
            }
        }
        return contextual;
    }
    public String getGroup() {
        return mGroupKey;
    }
    public int getGroupAlertBehavior() {
        return mGroupAlert;
    }
    public android.graphics.drawable.Icon getLargeIcon() {
        return mLargeIcon;
    }
    public android.content.LocusId getLocusId() {
        return mLocusId;
    }
    public CharSequence getSettingsText() {
        return mSettingsText;
    }
    public String getShortCriticalText() {
        return mShortCriticalText;
    }
    public String getShortcutId() {
        return mShortcutId;
    }
    public android.graphics.drawable.Icon getSmallIcon() {
        return mSmallIcon;
    }
    public String getSortKey() {
        return mSortKey;
    }
    public long getTimeoutAfter() {
        return mTimeout;
    }
    public boolean hasImage() {
        return mLargeIcon != null || extras.getParcelable(EXTRA_PICTURE) != null;
    }
    public boolean hasPromotableCharacteristics() {
        throw new droiduin.NotImplemented("android.app.Notification#hasPromotableCharacteristics()");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.Notification#writeToParcel(android.os.Parcel,int)");
    }
    public static class Action implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.Notification.Action> CREATOR = null;
        public static final int SEMANTIC_ACTION_ARCHIVE = 5;
        public static final int SEMANTIC_ACTION_CALL = 10;
        public static final int SEMANTIC_ACTION_DELETE = 4;
        public static final int SEMANTIC_ACTION_MARK_AS_READ = 2;
        public static final int SEMANTIC_ACTION_MARK_AS_UNREAD = 3;
        public static final int SEMANTIC_ACTION_MUTE = 6;
        public static final int SEMANTIC_ACTION_NONE = 0;
        public static final int SEMANTIC_ACTION_REPLY = 1;
        public static final int SEMANTIC_ACTION_THUMBS_DOWN = 9;
        public static final int SEMANTIC_ACTION_THUMBS_UP = 8;
        public static final int SEMANTIC_ACTION_UNMUTE = 7;
        public android.app.PendingIntent actionIntent;
        @Deprecated public int icon;
        public CharSequence title;
        private android.graphics.drawable.Icon mIcon;
        private android.os.Bundle mExtras = new android.os.Bundle();
        private RemoteInput[] mRemoteInputs;
        private boolean mAllowGeneratedReplies = true;
        private int mSemanticAction;
        private boolean mContextual;
        private boolean mAuthRequired;
        @Deprecated public Action(int p0, CharSequence p1, android.app.PendingIntent p2) {
            icon = p0;
            if (p0 != 0) {
                mIcon = android.graphics.drawable.Icon.createWithResource("", p0);
            }
            title = p1;
            actionIntent = p2;
        }
        public android.app.Notification.Action clone() {
            return new Builder(this).build();
        }
        public int describeContents() {
            return 0;
        }
        public boolean getAllowGeneratedReplies() {
            return mAllowGeneratedReplies;
        }
        public android.app.RemoteInput[] getDataOnlyRemoteInputs() {
            return null;
        }
        public android.os.Bundle getExtras() {
            return mExtras;
        }
        public android.graphics.drawable.Icon getIcon() {
            return mIcon;
        }
        public android.app.RemoteInput[] getRemoteInputs() {
            return mRemoteInputs;
        }
        public int getSemanticAction() {
            return mSemanticAction;
        }
        public boolean isAuthenticationRequired() {
            return mAuthRequired;
        }
        public boolean isContextual() {
            return mContextual;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.Notification.Action#writeToParcel(android.os.Parcel,int)");
        }
        public static final class Builder {
            private final android.graphics.drawable.Icon mIcon;
            private final CharSequence mTitle;
            private final android.app.PendingIntent mIntent;
            private final android.os.Bundle mExtras = new android.os.Bundle();
            private final java.util.ArrayList<RemoteInput> mRemoteInputs = new java.util.ArrayList<>();
            private boolean mAllowGeneratedReplies = true;
            private int mSemanticAction;
            private boolean mContextual;
            private boolean mAuthRequired;
            @Deprecated public Builder(int p0, CharSequence p1, android.app.PendingIntent p2) {
                this(p0 == 0 ? null : android.graphics.drawable.Icon.createWithResource("", p0), p1, p2);
            }
            public Builder(android.graphics.drawable.Icon p0, CharSequence p1, android.app.PendingIntent p2) {
                mIcon = p0;
                mTitle = p1;
                mIntent = p2;
            }
            public Builder(android.app.Notification.Action p0) {
                this(p0.getIcon(), p0.title, p0.actionIntent);
                mExtras.putAll(p0.mExtras);
                if (p0.mRemoteInputs != null) {
                    java.util.Collections.addAll(mRemoteInputs, p0.mRemoteInputs);
                }
                mAllowGeneratedReplies = p0.mAllowGeneratedReplies;
                mSemanticAction = p0.mSemanticAction;
                mContextual = p0.mContextual;
                mAuthRequired = p0.mAuthRequired;
            }
            public android.app.Notification.Action.Builder addExtras(android.os.Bundle p0) {
                if (p0 != null) {
                    mExtras.putAll(p0);
                }
                return this;
            }
            public android.app.Notification.Action.Builder addRemoteInput(android.app.RemoteInput p0) {
                mRemoteInputs.add(p0);
                return this;
            }
            public android.app.Notification.Action build() {
                boolean resource = mIcon != null
                        && mIcon.getType() == android.graphics.drawable.Icon.TYPE_RESOURCE;
                Action a = new Action(resource ? mIcon.getResId() : 0, mTitle, mIntent);
                a.mIcon = mIcon;
                a.mExtras = new android.os.Bundle(mExtras);
                a.mRemoteInputs = mRemoteInputs.isEmpty() ? null : mRemoteInputs.toArray(new RemoteInput[0]);
                a.mAllowGeneratedReplies = mAllowGeneratedReplies;
                a.mSemanticAction = mSemanticAction;
                a.mContextual = mContextual;
                a.mAuthRequired = mAuthRequired;
                return a;
            }
            public android.app.Notification.Action.Builder extend(android.app.Notification.Action.Extender p0) {
                return p0.extend(this);
            }
            public android.os.Bundle getExtras() {
                return mExtras;
            }
            public android.app.Notification.Action.Builder setAllowGeneratedReplies(boolean p0) {
                mAllowGeneratedReplies = p0;
                return this;
            }
            public android.app.Notification.Action.Builder setAuthenticationRequired(boolean p0) {
                mAuthRequired = p0;
                return this;
            }
            public android.app.Notification.Action.Builder setContextual(boolean p0) {
                mContextual = p0;
                return this;
            }
            public android.app.Notification.Action.Builder setSemanticAction(int p0) {
                mSemanticAction = p0;
                return this;
            }
        }
        public static interface Extender {
            public android.app.Notification.Action.Builder extend(android.app.Notification.Action.Builder p0);
        }
        public static final class WearableExtender implements android.app.Notification.Action.Extender {
            public WearableExtender() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#<init>()");
            }
            public WearableExtender(android.app.Notification.Action p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#<init>(android.app.Notification.Action)");
            }
            public android.app.Notification.Action.WearableExtender clone() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#clone()");
            }
            public android.app.Notification.Action.Builder extend(android.app.Notification.Action.Builder p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#extend(android.app.Notification.Action.Builder)");
            }
            @Deprecated public CharSequence getCancelLabel() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#getCancelLabel()");
            }
            @Deprecated public CharSequence getConfirmLabel() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#getConfirmLabel()");
            }
            public boolean getHintDisplayActionInline() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#getHintDisplayActionInline()");
            }
            public boolean getHintLaunchesActivity() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#getHintLaunchesActivity()");
            }
            @Deprecated public CharSequence getInProgressLabel() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#getInProgressLabel()");
            }
            public boolean isAvailableOffline() {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#isAvailableOffline()");
            }
            public android.app.Notification.Action.WearableExtender setAvailableOffline(boolean p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#setAvailableOffline(boolean)");
            }
            @Deprecated public android.app.Notification.Action.WearableExtender setCancelLabel(CharSequence p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#setCancelLabel(java.lang.CharSequence)");
            }
            @Deprecated public android.app.Notification.Action.WearableExtender setConfirmLabel(CharSequence p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#setConfirmLabel(java.lang.CharSequence)");
            }
            public android.app.Notification.Action.WearableExtender setHintDisplayActionInline(boolean p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#setHintDisplayActionInline(boolean)");
            }
            public android.app.Notification.Action.WearableExtender setHintLaunchesActivity(boolean p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#setHintLaunchesActivity(boolean)");
            }
            @Deprecated public android.app.Notification.Action.WearableExtender setInProgressLabel(CharSequence p0) {
                throw new droiduin.NotImplemented("android.app.Notification.Action.WearableExtender#setInProgressLabel(java.lang.CharSequence)");
            }
        }
    }
    public static class BigPictureStyle extends android.app.Notification.Style {
        private android.graphics.Bitmap mPicture;
        private android.graphics.drawable.Icon mPictureIcon;
        private android.graphics.drawable.Icon mBigLargeIcon;
        private boolean mBigLargeIconSet;
        private CharSequence mPictureDescription;
        private boolean mShowWhenCollapsed;

        @Override
        void addExtras(android.os.Bundle extras) {
            super.addExtras(extras);
            if (mPicture != null) {
                extras.putParcelable(EXTRA_PICTURE, mPicture);
            }
            if (mPictureIcon != null) {
                extras.putParcelable(EXTRA_PICTURE_ICON, mPictureIcon);
            }
            if (mBigLargeIconSet) {
                extras.putParcelable(EXTRA_LARGE_ICON_BIG, mBigLargeIcon);
            }
            extras.putCharSequence(EXTRA_PICTURE_CONTENT_DESCRIPTION, mPictureDescription);
            extras.putBoolean(EXTRA_SHOW_BIG_PICTURE_WHEN_COLLAPSED, mShowWhenCollapsed);
        }
        public BigPictureStyle() {
        }
        @Deprecated public BigPictureStyle(android.app.Notification.Builder p0) {
            setBuilder(p0);
        }
        public android.app.Notification.BigPictureStyle bigLargeIcon(android.graphics.Bitmap p0) {
            return bigLargeIcon(p0 == null ? null : android.graphics.drawable.Icon.createWithBitmap(p0));
        }
        public android.app.Notification.BigPictureStyle bigLargeIcon(android.graphics.drawable.Icon p0) {
            mBigLargeIcon = p0;
            mBigLargeIconSet = true;
            return this;
        }
        public android.app.Notification.BigPictureStyle bigPicture(android.graphics.Bitmap p0) {
            mPicture = p0;
            mPictureIcon = null;
            return this;
        }
        public android.app.Notification.BigPictureStyle bigPicture(android.graphics.drawable.Icon p0) {
            mPictureIcon = p0;
            mPicture = p0 == null ? null : p0.getBitmap();
            return this;
        }
        public android.app.Notification.BigPictureStyle setBigContentTitle(CharSequence p0) {
            internalSetBigContentTitle(p0);
            return this;
        }
        public android.app.Notification.BigPictureStyle setContentDescription(CharSequence p0) {
            mPictureDescription = p0;
            return this;
        }
        public android.app.Notification.BigPictureStyle setSummaryText(CharSequence p0) {
            internalSetSummaryText(p0);
            return this;
        }
        public android.app.Notification.BigPictureStyle showBigPictureWhenCollapsed(boolean p0) {
            mShowWhenCollapsed = p0;
            return this;
        }
    }
    public static class BigTextStyle extends android.app.Notification.Style {
        private CharSequence mBigText;

        @Override
        void addExtras(android.os.Bundle extras) {
            super.addExtras(extras);
            extras.putCharSequence(EXTRA_BIG_TEXT, mBigText);
        }
        public BigTextStyle() {
        }
        @Deprecated public BigTextStyle(android.app.Notification.Builder p0) {
            setBuilder(p0);
        }
        public android.app.Notification.BigTextStyle bigText(CharSequence p0) {
            mBigText = p0;
            return this;
        }
        public android.app.Notification.BigTextStyle setBigContentTitle(CharSequence p0) {
            internalSetBigContentTitle(p0);
            return this;
        }
        public android.app.Notification.BigTextStyle setSummaryText(CharSequence p0) {
            internalSetSummaryText(p0);
            return this;
        }
    }
    /**
     * How a notification shows as a bubble: a shortcut or an intent and icon, size and flags.
     * Stored only; the desktop has no bubbles.
     */
    public static final class BubbleMetadata implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.Notification.BubbleMetadata> CREATOR = null;
        private static final int FLAG_AUTO_EXPAND_BUBBLE = 0x1;
        private static final int FLAG_SUPPRESS_NOTIFICATION = 0x2;
        private static final int FLAG_SUPPRESSABLE_BUBBLE = 0x4;
        private String mShortcutId;
        private android.app.PendingIntent mIntent;
        private android.graphics.drawable.Icon mIcon;
        private int mDesiredHeight;
        private int mDesiredHeightResId;
        private android.app.PendingIntent mDeleteIntent;
        private int mFlags;
        BubbleMetadata() {
        }
        public int describeContents() {
            return 0;
        }
        public boolean getAutoExpandBubble() {
            return (mFlags & FLAG_AUTO_EXPAND_BUBBLE) != 0;
        }
        public android.app.PendingIntent getDeleteIntent() {
            return mDeleteIntent;
        }
        public int getDesiredHeight() {
            return mDesiredHeight;
        }
        public int getDesiredHeightResId() {
            return mDesiredHeightResId;
        }
        public android.graphics.drawable.Icon getIcon() {
            return mIcon;
        }
        public android.app.PendingIntent getIntent() {
            return mIntent;
        }
        public String getShortcutId() {
            return mShortcutId;
        }
        public boolean isBubbleSuppressable() {
            return (mFlags & FLAG_SUPPRESSABLE_BUBBLE) != 0;
        }
        /** Never suppressed: nothing shows bubbles. */
        public boolean isBubbleSuppressed() {
            return false;
        }
        public boolean isNotificationSuppressed() {
            return (mFlags & FLAG_SUPPRESS_NOTIFICATION) != 0;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.Notification.BubbleMetadata#writeToParcel(android.os.Parcel,int)");
        }
        public static final class Builder {
            private final BubbleMetadata mB = new BubbleMetadata();

            @Deprecated public Builder() {
            }
            public Builder(String p0) {
                if (p0 == null || p0.isEmpty()) {
                    throw new NullPointerException("Bubble requires a non-null shortcut id");
                }
                mB.mShortcutId = p0;
            }
            public Builder(android.app.PendingIntent p0, android.graphics.drawable.Icon p1) {
                if (p0 == null) {
                    throw new NullPointerException("Bubble requires non-null pending intent");
                }
                if (p1 == null) {
                    throw new NullPointerException("Bubbles require non-null icon");
                }
                mB.mIntent = p0;
                mB.mIcon = p1;
            }
            public android.app.Notification.BubbleMetadata build() {
                if (mB.mShortcutId == null && mB.mIntent == null) {
                    throw new NullPointerException(
                            "Must supply pending intent or shortcut to bubble");
                }
                if (mB.mShortcutId == null && mB.mIcon == null) {
                    throw new NullPointerException("Must supply an icon or shortcut for the bubble");
                }
                BubbleMetadata b = new BubbleMetadata();
                b.mShortcutId = mB.mShortcutId;
                b.mIntent = mB.mIntent;
                b.mIcon = mB.mIcon;
                b.mDesiredHeight = mB.mDesiredHeight;
                b.mDesiredHeightResId = mB.mDesiredHeightResId;
                b.mDeleteIntent = mB.mDeleteIntent;
                b.mFlags = mB.mFlags;
                return b;
            }
            public android.app.Notification.BubbleMetadata.Builder setAutoExpandBubble(boolean p0) {
                return flag(FLAG_AUTO_EXPAND_BUBBLE, p0);
            }
            public android.app.Notification.BubbleMetadata.Builder setDeleteIntent(android.app.PendingIntent p0) {
                mB.mDeleteIntent = p0;
                return this;
            }
            /** As AOSP: a height in dp clears a resource height, and the other way round. */
            public android.app.Notification.BubbleMetadata.Builder setDesiredHeight(int p0) {
                mB.mDesiredHeight = Math.max(p0, 0);
                mB.mDesiredHeightResId = 0;
                return this;
            }
            public android.app.Notification.BubbleMetadata.Builder setDesiredHeightResId(int p0) {
                mB.mDesiredHeightResId = p0;
                mB.mDesiredHeight = 0;
                return this;
            }
            public android.app.Notification.BubbleMetadata.Builder setIcon(android.graphics.drawable.Icon p0) {
                if (mB.mShortcutId != null) {
                    throw new IllegalStateException(
                            "Created as a shortcut bubble, cannot set an Icon");
                }
                if (p0 == null) {
                    throw new NullPointerException("Bubbles require non-null icon");
                }
                mB.mIcon = p0;
                return this;
            }
            public android.app.Notification.BubbleMetadata.Builder setIntent(android.app.PendingIntent p0) {
                if (mB.mShortcutId != null) {
                    throw new IllegalStateException(
                            "Created as a shortcut bubble, cannot set a PendingIntent");
                }
                if (p0 == null) {
                    throw new NullPointerException("Bubble requires non-null pending intent");
                }
                mB.mIntent = p0;
                return this;
            }
            public android.app.Notification.BubbleMetadata.Builder setSuppressNotification(boolean p0) {
                return flag(FLAG_SUPPRESS_NOTIFICATION, p0);
            }
            public android.app.Notification.BubbleMetadata.Builder setSuppressableBubble(boolean p0) {
                return flag(FLAG_SUPPRESSABLE_BUBBLE, p0);
            }

            private Builder flag(int flag, boolean on) {
                mB.mFlags = on ? mB.mFlags | flag : mB.mFlags & ~flag;
                return this;
            }
        }
    }
    public static class Builder {
        private final android.content.Context mContext;
        private Notification mN = new Notification();
        private android.os.Bundle mUserExtras = new android.os.Bundle();
        private final java.util.ArrayList<Action> mActions = new java.util.ArrayList<>();
        private final java.util.ArrayList<Person> mPersons = new java.util.ArrayList<>();
        private Style mStyle;
        public Builder(android.content.Context p0, String p1) {
            mContext = p0;
            mN.mChannelId = p1;
        }
        @Deprecated public Builder(android.content.Context p0) {
            this(p0, (String) null);
        }
        @Deprecated public android.app.Notification.Builder addAction(int p0, CharSequence p1, android.app.PendingIntent p2) {
            mActions.add(new Action(p0, p1, p2));
            return this;
        }
        public android.app.Notification.Builder addAction(android.app.Notification.Action p0) {
            if (p0 != null) {
                mActions.add(p0);
            }
            return this;
        }
        public android.app.Notification.Builder addExtras(android.os.Bundle p0) {
            if (p0 != null) {
                mUserExtras.putAll(p0);
            }
            return this;
        }
        @Deprecated public android.app.Notification.Builder addPerson(String p0) {
            return addPerson(new Person.Builder().setUri(p0).build());
        }
        public android.app.Notification.Builder addPerson(android.app.Person p0) {
            mPersons.add(p0);
            return this;
        }
        public android.app.Notification build() {
            Notification n = mN.clone();
            android.os.Bundle extras = new android.os.Bundle(mUserExtras);
            extras.putAll(mN.extras);
            if (!mPersons.isEmpty()) {
                extras.putParcelableArrayList(EXTRA_PEOPLE_LIST, new java.util.ArrayList<>(mPersons));
            }
            if (mStyle != null) {
                mStyle.addExtras(extras);
                extras.putString(EXTRA_TEMPLATE, mStyle.getClass().getName());
            }
            n.extras = extras;
            n.actions = mActions.isEmpty() ? null : mActions.toArray(new Action[0]);
            return n;
        }
        /**
         * The custom view when one is set, else a standard template. AOSP's material templates
         * are built from internal widgets this framework lacks, so the template is the legacy
         * one framework-res still has ({@code notification_intruder_content}): the icon, the
         * title and the text in the status bar's text appearances, without actions. The big
         * view shows the style's big title and text (or inbox lines).
         */
        @Deprecated public android.widget.RemoteViews createBigContentView() {
            if (mN.bigContentView != null) {
                return mN.bigContentView;
            }
            return standardView(true);
        }
        /** The custom view when one is set, else a standard template (see createBigContentView). */
        @Deprecated public android.widget.RemoteViews createContentView() {
            if (mN.contentView != null) {
                return mN.contentView;
            }
            return standardView(false);
        }
        /** The custom view when one is set, else a standard template (see createBigContentView). */
        @Deprecated public android.widget.RemoteViews createHeadsUpContentView() {
            if (mN.headsUpContentView != null) {
                return mN.headsUpContentView;
            }
            return standardView(false);
        }

        private android.widget.RemoteViews standardView(boolean big) {
            android.os.Bundle extras = new android.os.Bundle(mN.extras);
            if (mStyle != null) {
                mStyle.addExtras(extras);
            }
            android.widget.RemoteViews rv = new android.widget.RemoteViews("android",
                    droiduin.view.PrivateRes.id("layout", "notification_intruder_content"));
            android.graphics.drawable.Icon icon = mN.mLargeIcon != null ? mN.mLargeIcon
                    : mN.mSmallIcon;
            if (icon != null) {
                rv.setImageViewIcon(android.R.id.icon, icon);
            }
            CharSequence title = extras.getCharSequence(EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(EXTRA_TEXT);
            if (big) {
                CharSequence bigTitle = extras.getCharSequence(EXTRA_TITLE_BIG);
                title = bigTitle != null ? bigTitle : title;
                CharSequence[] lines = extras.getCharSequenceArray(EXTRA_TEXT_LINES);
                if (extras.getCharSequence(EXTRA_BIG_TEXT) != null) {
                    text = extras.getCharSequence(EXTRA_BIG_TEXT);
                } else if (lines != null && lines.length > 0) {
                    text = android.text.TextUtils.join("\n", lines);
                }
            }
            rv.setTextViewText(android.R.id.title, title);
            rv.setTextViewText(droiduin.view.PrivateRes.id("id", "text"), text);
            return rv;
        }
        public android.app.Notification.Builder extend(android.app.Notification.Extender p0) {
            p0.extend(this);
            return this;
        }
        public android.os.Bundle getExtras() {
            return mUserExtras;
        }
        @Deprecated public android.app.Notification getNotification() {
            return build();
        }
        public android.app.Notification.Style getStyle() {
            return mStyle;
        }
        public static android.app.Notification.Builder recoverBuilder(android.content.Context p0, android.app.Notification p1) {
            // AOSP's adopting constructor, without restoring the Style object: its extras (template
            // included) stay in the notification's extras, so a rebuilt notification keeps them.
            Builder b = new Builder(p0, p1.getChannelId());
            b.mN = p1.clone();
            if (p1.actions != null) {
                java.util.Collections.addAll(b.mActions, p1.actions);
            }
            java.util.ArrayList<Person> people = p1.extras.getParcelableArrayList(EXTRA_PEOPLE_LIST, Person.class);
            if (people != null) {
                b.mPersons.addAll(people);
            }
            return b;
        }
        public android.app.Notification.Builder setActions(android.app.Notification.Action... p0) {
            mActions.clear();
            for (Action a : p0) {
                addAction(a);
            }
            return this;
        }
        public android.app.Notification.Builder setAllowSystemGeneratedContextualActions(boolean p0) {
            mN.mAllowSystemActions = p0;
            return this;
        }
        public android.app.Notification.Builder setAutoCancel(boolean p0) {
            return setFlag(FLAG_AUTO_CANCEL, p0);
        }
        public android.app.Notification.Builder setBadgeIconType(int p0) {
            mN.mBadgeIcon = p0;
            return this;
        }
        public android.app.Notification.Builder setBubbleMetadata(android.app.Notification.BubbleMetadata p0) {
            mN.mBubbleMetadata = p0;
            return this;
        }
        public android.app.Notification.Builder setCategory(String p0) {
            mN.category = p0;
            return this;
        }
        public android.app.Notification.Builder setChannelId(String p0) {
            mN.mChannelId = p0;
            return this;
        }
        public android.app.Notification.Builder setChronometerCountDown(boolean p0) {
            mN.extras.putBoolean(EXTRA_CHRONOMETER_COUNT_DOWN, p0);
            return this;
        }
        public android.app.Notification.Builder setColor(int p0) {
            mN.color = p0;
            return this;
        }
        public android.app.Notification.Builder setColorized(boolean p0) {
            mN.extras.putBoolean(EXTRA_COLORIZED, p0);
            return this;
        }
        @Deprecated public android.app.Notification.Builder setContent(android.widget.RemoteViews p0) {
            mN.contentView = p0;
            return this;
        }
        @Deprecated public android.app.Notification.Builder setContentInfo(CharSequence p0) {
            mN.extras.putCharSequence(EXTRA_INFO_TEXT, p0);
            return this;
        }
        public android.app.Notification.Builder setContentIntent(android.app.PendingIntent p0) {
            mN.contentIntent = p0;
            return this;
        }
        public android.app.Notification.Builder setContentText(CharSequence p0) {
            mN.extras.putCharSequence(EXTRA_TEXT, p0);
            return this;
        }
        public android.app.Notification.Builder setContentTitle(CharSequence p0) {
            mN.extras.putCharSequence(EXTRA_TITLE, p0);
            return this;
        }
        public android.app.Notification.Builder setCustomBigContentView(android.widget.RemoteViews p0) {
            mN.bigContentView = p0;
            return this;
        }
        public android.app.Notification.Builder setCustomContentView(android.widget.RemoteViews p0) {
            mN.contentView = p0;
            return this;
        }
        public android.app.Notification.Builder setCustomHeadsUpContentView(android.widget.RemoteViews p0) {
            mN.headsUpContentView = p0;
            return this;
        }
        @Deprecated public android.app.Notification.Builder setDefaults(int p0) {
            mN.defaults = p0;
            return this;
        }
        public android.app.Notification.Builder setDeleteIntent(android.app.PendingIntent p0) {
            mN.deleteIntent = p0;
            return this;
        }
        public android.app.Notification.Builder setExtras(android.os.Bundle p0) {
            mUserExtras = p0 == null ? new android.os.Bundle() : new android.os.Bundle(p0);
            return this;
        }
        public android.app.Notification.Builder setFlag(int p0, boolean p1) {
            if (p1) {
                mN.flags |= p0;
            } else {
                mN.flags &= ~p0;
            }
            return this;
        }
        public android.app.Notification.Builder setForegroundServiceBehavior(int p0) {
            return this;
        }
        public android.app.Notification.Builder setFullScreenIntent(android.app.PendingIntent p0, boolean p1) {
            mN.fullScreenIntent = p0;
            return setFlag(FLAG_HIGH_PRIORITY, p1);
        }
        public android.app.Notification.Builder setGroup(String p0) {
            mN.mGroupKey = p0;
            return this;
        }
        public android.app.Notification.Builder setGroupAlertBehavior(int p0) {
            mN.mGroupAlert = p0;
            return this;
        }
        public android.app.Notification.Builder setGroupSummary(boolean p0) {
            return setFlag(FLAG_GROUP_SUMMARY, p0);
        }
        public android.app.Notification.Builder setLargeIcon(android.graphics.Bitmap p0) {
            mN.largeIcon = p0;
            mN.mLargeIcon = p0 == null ? null : android.graphics.drawable.Icon.createWithBitmap(p0);
            return this;
        }
        public android.app.Notification.Builder setLargeIcon(android.graphics.drawable.Icon p0) {
            mN.mLargeIcon = p0;
            mN.largeIcon = p0 == null ? null : p0.getBitmap();
            return this;
        }
        @Deprecated public android.app.Notification.Builder setLights(int p0, int p1, int p2) {
            mN.ledARGB = p0;
            mN.ledOnMS = p1;
            mN.ledOffMS = p2;
            return setFlag(FLAG_SHOW_LIGHTS, p1 != 0 || p2 != 0);
        }
        public android.app.Notification.Builder setLocalOnly(boolean p0) {
            return setFlag(FLAG_LOCAL_ONLY, p0);
        }
        public android.app.Notification.Builder setLocusId(android.content.LocusId p0) {
            mN.mLocusId = p0;
            return this;
        }
        public android.app.Notification.Builder setNumber(int p0) {
            mN.number = p0;
            return this;
        }
        public android.app.Notification.Builder setOngoing(boolean p0) {
            return setFlag(FLAG_ONGOING_EVENT, p0);
        }
        public android.app.Notification.Builder setOnlyAlertOnce(boolean p0) {
            return setFlag(FLAG_ONLY_ALERT_ONCE, p0);
        }
        @Deprecated public android.app.Notification.Builder setPriority(int p0) {
            mN.priority = p0;
            return this;
        }
        public android.app.Notification.Builder setProgress(int p0, int p1, boolean p2) {
            mN.extras.putInt(EXTRA_PROGRESS, p1);
            mN.extras.putInt(EXTRA_PROGRESS_MAX, p0);
            mN.extras.putBoolean(EXTRA_PROGRESS_INDETERMINATE, p2);
            return this;
        }
        public android.app.Notification.Builder setPublicVersion(android.app.Notification p0) {
            mN.publicVersion = p0 == null ? null : p0.clone();
            return this;
        }
        public android.app.Notification.Builder setRemoteInputHistory(CharSequence[] p0) {
            mN.extras.putCharSequenceArray(EXTRA_REMOTE_INPUT_HISTORY, p0);
            return this;
        }
        public android.app.Notification.Builder setSettingsText(CharSequence p0) {
            mN.mSettingsText = p0;
            return this;
        }
        public android.app.Notification.Builder setShortCriticalText(String p0) {
            mN.mShortCriticalText = p0;
            return this;
        }
        public android.app.Notification.Builder setShortcutId(String p0) {
            mN.mShortcutId = p0;
            return this;
        }
        public android.app.Notification.Builder setShowWhen(boolean p0) {
            mN.extras.putBoolean(EXTRA_SHOW_WHEN, p0);
            return this;
        }
        public android.app.Notification.Builder setSmallIcon(int p0) {
            mN.icon = p0;
            mN.mSmallIcon = p0 == 0 ? null : android.graphics.drawable.Icon.createWithResource(mContext, p0);
            return this;
        }
        public android.app.Notification.Builder setSmallIcon(int p0, int p1) {
            mN.iconLevel = p1;
            return setSmallIcon(p0);
        }
        public android.app.Notification.Builder setSmallIcon(android.graphics.drawable.Icon p0) {
            mN.mSmallIcon = p0;
            if (p0 != null && p0.getType() == android.graphics.drawable.Icon.TYPE_RESOURCE) {
                mN.icon = p0.getResId();
            }
            return this;
        }
        public android.app.Notification.Builder setSortKey(String p0) {
            mN.mSortKey = p0;
            return this;
        }
        @Deprecated public android.app.Notification.Builder setSound(android.net.Uri p0) {
            mN.sound = p0;
            return this;
        }
        @Deprecated public android.app.Notification.Builder setSound(android.net.Uri p0, int p1) {
            mN.sound = p0;
            mN.audioStreamType = p1;
            return this;
        }
        @Deprecated public android.app.Notification.Builder setSound(android.net.Uri p0, android.media.AudioAttributes p1) {
            mN.sound = p0;
            mN.audioAttributes = p1;
            return this;
        }
        public android.app.Notification.Builder setStyle(android.app.Notification.Style p0) {
            if (mStyle != p0) {
                mStyle = p0;
                if (p0 != null) {
                    p0.setBuilder(this);
                }
            }
            return this;
        }
        public android.app.Notification.Builder setSubText(CharSequence p0) {
            mN.extras.putCharSequence(EXTRA_SUB_TEXT, p0);
            return this;
        }
        public android.app.Notification.Builder setTicker(CharSequence p0) {
            mN.tickerText = p0;
            return this;
        }
        @Deprecated public android.app.Notification.Builder setTicker(CharSequence p0, android.widget.RemoteViews p1) {
            mN.tickerText = p0;
            mN.tickerView = p1;
            return this;
        }
        public android.app.Notification.Builder setTimeoutAfter(long p0) {
            mN.mTimeout = p0;
            return this;
        }
        public android.app.Notification.Builder setUsesChronometer(boolean p0) {
            mN.extras.putBoolean(EXTRA_SHOW_CHRONOMETER, p0);
            return this;
        }
        @Deprecated public android.app.Notification.Builder setVibrate(long[] p0) {
            mN.vibrate = p0;
            return this;
        }
        public android.app.Notification.Builder setVisibility(int p0) {
            mN.visibility = p0;
            return this;
        }
        public android.app.Notification.Builder setWhen(long p0) {
            mN.when = p0;
            return this;
        }
    }
    /**
     * A call: the caller, and the intents the call buttons send. The desktop notification shows
     * the caller as its title (when the app set none) and offers Decline and Answer for an
     * incoming or screening call, Hang up for an ongoing one, before the app's own actions.
     */
    public static class CallStyle extends android.app.Notification.Style {
        public static final int CALL_TYPE_INCOMING = 1;
        public static final int CALL_TYPE_ONGOING = 2;
        public static final int CALL_TYPE_SCREENING = 3;
        public static final int CALL_TYPE_UNKNOWN = 0;
        private int mCallType;
        private android.app.Person mPerson;
        private android.app.PendingIntent mAnswerIntent;
        private android.app.PendingIntent mDeclineIntent;
        private android.app.PendingIntent mHangUpIntent;
        private boolean mIsVideo;
        private Integer mAnswerButtonColor;
        private Integer mDeclineButtonColor;
        private android.graphics.drawable.Icon mVerificationIcon;
        private CharSequence mVerificationText;

        CallStyle() {
        }

        private static CallStyle of(int type, android.app.Person person,
                android.app.PendingIntent hangUp, android.app.PendingIntent decline,
                android.app.PendingIntent answer) {
            if (person == null || android.text.TextUtils.isEmpty(person.getName())) {
                throw new IllegalArgumentException("person must have a non-empty a name");
            }
            CallStyle style = new CallStyle();
            style.mCallType = type;
            style.mPerson = person;
            style.mHangUpIntent = hangUp;
            style.mDeclineIntent = decline;
            style.mAnswerIntent = answer;
            return style;
        }

        @Override
        void addExtras(android.os.Bundle extras) {
            super.addExtras(extras);
            extras.putInt(EXTRA_CALL_TYPE, mCallType);
            extras.putBoolean(EXTRA_CALL_IS_VIDEO, mIsVideo);
            extras.putParcelable(EXTRA_CALL_PERSON, mPerson);
            if (mVerificationIcon != null) {
                extras.putParcelable(EXTRA_VERIFICATION_ICON, mVerificationIcon);
            }
            if (mVerificationText != null) {
                extras.putCharSequence(EXTRA_VERIFICATION_TEXT, mVerificationText);
            }
            extras.putParcelable(EXTRA_ANSWER_INTENT, mAnswerIntent);
            extras.putParcelable(EXTRA_DECLINE_INTENT, mDeclineIntent);
            extras.putParcelable(EXTRA_HANG_UP_INTENT, mHangUpIntent);
            if (mAnswerButtonColor != null) {
                extras.putInt(EXTRA_ANSWER_COLOR, mAnswerButtonColor);
            }
            if (mDeclineButtonColor != null) {
                extras.putInt(EXTRA_DECLINE_COLOR, mDeclineButtonColor);
            }
        }
        public static android.app.Notification.CallStyle forIncomingCall(android.app.Person p0, android.app.PendingIntent p1, android.app.PendingIntent p2) {
            return of(CALL_TYPE_INCOMING, p0, null,
                    java.util.Objects.requireNonNull(p1, "declineIntent is required"),
                    java.util.Objects.requireNonNull(p2, "answerIntent is required"));
        }
        public static android.app.Notification.CallStyle forOngoingCall(android.app.Person p0, android.app.PendingIntent p1) {
            return of(CALL_TYPE_ONGOING, p0,
                    java.util.Objects.requireNonNull(p1, "hangUpIntent is required"), null, null);
        }
        public static android.app.Notification.CallStyle forScreeningCall(android.app.Person p0, android.app.PendingIntent p1, android.app.PendingIntent p2) {
            return of(CALL_TYPE_SCREENING, p0,
                    java.util.Objects.requireNonNull(p1, "hangUpIntent is required"), null,
                    java.util.Objects.requireNonNull(p2, "answerIntent is required"));
        }
        public android.app.Notification.CallStyle setAnswerButtonColorHint(int p0) {
            mAnswerButtonColor = p0;
            return this;
        }
        public android.app.Notification.CallStyle setDeclineButtonColorHint(int p0) {
            mDeclineButtonColor = p0;
            return this;
        }
        public android.app.Notification.CallStyle setIsVideo(boolean p0) {
            mIsVideo = p0;
            return this;
        }
        public android.app.Notification.CallStyle setVerificationIcon(android.graphics.drawable.Icon p0) {
            mVerificationIcon = p0;
            return this;
        }
        public android.app.Notification.CallStyle setVerificationText(CharSequence p0) {
            mVerificationText = p0;
            return this;
        }
    }
    public static final class CarExtender implements android.app.Notification.Extender {
        public CarExtender() {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#<init>()");
        }
        public CarExtender(android.app.Notification p0) {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#<init>(android.app.Notification)");
        }
        public android.app.Notification.Builder extend(android.app.Notification.Builder p0) {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#extend(android.app.Notification.Builder)");
        }
        public int getColor() {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#getColor()");
        }
        public android.graphics.Bitmap getLargeIcon() {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#getLargeIcon()");
        }
        public android.app.Notification.CarExtender.UnreadConversation getUnreadConversation() {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#getUnreadConversation()");
        }
        public android.app.Notification.CarExtender setColor(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#setColor(int)");
        }
        public android.app.Notification.CarExtender setLargeIcon(android.graphics.Bitmap p0) {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#setLargeIcon(android.graphics.Bitmap)");
        }
        public android.app.Notification.CarExtender setUnreadConversation(android.app.Notification.CarExtender.UnreadConversation p0) {
            throw new droiduin.NotImplemented("android.app.Notification.CarExtender#setUnreadConversation(android.app.Notification.CarExtender.UnreadConversation)");
        }
        public static class Builder {
            public Builder(String p0) {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.Builder#<init>(java.lang.String)");
            }
            public android.app.Notification.CarExtender.Builder addMessage(String p0) {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.Builder#addMessage(java.lang.String)");
            }
            public android.app.Notification.CarExtender.UnreadConversation build() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.Builder#build()");
            }
            public android.app.Notification.CarExtender.Builder setLatestTimestamp(long p0) {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.Builder#setLatestTimestamp(long)");
            }
            public android.app.Notification.CarExtender.Builder setReadPendingIntent(android.app.PendingIntent p0) {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.Builder#setReadPendingIntent(android.app.PendingIntent)");
            }
            public android.app.Notification.CarExtender.Builder setReplyAction(android.app.PendingIntent p0, android.app.RemoteInput p1) {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.Builder#setReplyAction(android.app.PendingIntent,android.app.RemoteInput)");
            }
        }
        public static class UnreadConversation {
            UnreadConversation() {
            }
            public long getLatestTimestamp() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getLatestTimestamp()");
            }
            public String[] getMessages() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getMessages()");
            }
            public String getParticipant() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getParticipant()");
            }
            public String[] getParticipants() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getParticipants()");
            }
            public android.app.PendingIntent getReadPendingIntent() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getReadPendingIntent()");
            }
            public android.app.RemoteInput getRemoteInput() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getRemoteInput()");
            }
            public android.app.PendingIntent getReplyPendingIntent() {
                throw new droiduin.NotImplemented("android.app.Notification.CarExtender.UnreadConversation#getReplyPendingIntent()");
            }
        }
    }
    public static class DecoratedCustomViewStyle extends android.app.Notification.Style {
        public DecoratedCustomViewStyle() {
        }
    }
    public static class DecoratedMediaCustomViewStyle extends android.app.Notification.MediaStyle {
        public DecoratedMediaCustomViewStyle() {
        }
    }
    public static interface Extender {
        public android.app.Notification.Builder extend(android.app.Notification.Builder p0);
    }
    public static class InboxStyle extends android.app.Notification.Style {
        private final java.util.ArrayList<CharSequence> mLines = new java.util.ArrayList<>();

        @Override
        void addExtras(android.os.Bundle extras) {
            super.addExtras(extras);
            extras.putCharSequenceArray(EXTRA_TEXT_LINES, mLines.toArray(new CharSequence[0]));
        }
        public InboxStyle() {
        }
        @Deprecated public InboxStyle(android.app.Notification.Builder p0) {
            setBuilder(p0);
        }
        public android.app.Notification.InboxStyle addLine(CharSequence p0) {
            mLines.add(p0);
            return this;
        }
        public android.app.Notification.InboxStyle setBigContentTitle(CharSequence p0) {
            internalSetBigContentTitle(p0);
            return this;
        }
        public android.app.Notification.InboxStyle setSummaryText(CharSequence p0) {
            internalSetSummaryText(p0);
            return this;
        }
    }
    public static class MediaStyle extends android.app.Notification.Style {
        private android.media.session.MediaSession.Token mToken;
        private int[] mCompactActions;

        @Override
        void addExtras(android.os.Bundle extras) {
            super.addExtras(extras);
            if (mToken != null) {
                extras.putParcelable(EXTRA_MEDIA_SESSION, mToken);
            }
            if (mCompactActions != null) {
                extras.putIntArray(EXTRA_COMPACT_ACTIONS, mCompactActions);
            }
        }
        public MediaStyle() {
        }
        @Deprecated public MediaStyle(android.app.Notification.Builder p0) {
            setBuilder(p0);
        }
        public android.app.Notification.MediaStyle setMediaSession(android.media.session.MediaSession.Token p0) {
            mToken = p0;
            return this;
        }
        public android.app.Notification.MediaStyle setRemotePlaybackInfo(CharSequence p0, int p1, android.app.PendingIntent p2) {
            return this;
        }
        public android.app.Notification.MediaStyle setShowActionsInCompactView(int... p0) {
            mCompactActions = p0;
            return this;
        }
    }
    public static class MessagingStyle extends android.app.Notification.Style {
        public static final int MAXIMUM_RETAINED_MESSAGES = 25;
        private final Person mUser;
        private CharSequence mConversationTitle;
        private Boolean mGroupConversation;
        private final java.util.ArrayList<Message> mMessages = new java.util.ArrayList<>();
        private final java.util.ArrayList<Message> mHistoric = new java.util.ArrayList<>();

        @Override
        void addExtras(android.os.Bundle extras) {
            super.addExtras(extras);
            extras.putCharSequence(EXTRA_SELF_DISPLAY_NAME, mUser.getName());
            extras.putParcelable(EXTRA_MESSAGING_PERSON, mUser);
            extras.putCharSequence(EXTRA_CONVERSATION_TITLE, mConversationTitle);
            extras.putParcelableArray(EXTRA_MESSAGES, Message.toBundles(mMessages));
            extras.putParcelableArray(EXTRA_HISTORIC_MESSAGES, Message.toBundles(mHistoric));
            extras.putBoolean(EXTRA_IS_GROUP_CONVERSATION, isGroupConversation());
        }

        private static void addTrimmed(java.util.List<Message> list, Message m) {
            if (m != null) {
                list.add(m);
                if (list.size() > MAXIMUM_RETAINED_MESSAGES) {
                    list.remove(0);
                }
            }
        }
        @Deprecated public MessagingStyle(CharSequence p0) {
            this(new Person.Builder().setName(p0).build());
        }
        public MessagingStyle(android.app.Person p0) {
            mUser = p0;
        }
        public android.app.Notification.MessagingStyle addHistoricMessage(android.app.Notification.MessagingStyle.Message p0) {
            addTrimmed(mHistoric, p0);
            return this;
        }
        @Deprecated public android.app.Notification.MessagingStyle addMessage(CharSequence p0, long p1, CharSequence p2) {
            return addMessage(new Message(p0, p1, p2));
        }
        public android.app.Notification.MessagingStyle addMessage(CharSequence p0, long p1, android.app.Person p2) {
            return addMessage(new Message(p0, p1, p2));
        }
        public android.app.Notification.MessagingStyle addMessage(android.app.Notification.MessagingStyle.Message p0) {
            addTrimmed(mMessages, p0);
            return this;
        }
        public CharSequence getConversationTitle() {
            return mConversationTitle;
        }
        public java.util.List<android.app.Notification.MessagingStyle.Message> getHistoricMessages() {
            return mHistoric;
        }
        public java.util.List<android.app.Notification.MessagingStyle.Message> getMessages() {
            return mMessages;
        }
        public android.app.Person getUser() {
            return mUser;
        }
        @Deprecated public CharSequence getUserDisplayName() {
            return mUser.getName();
        }
        public boolean isGroupConversation() {
            return mGroupConversation != null ? mGroupConversation : mConversationTitle != null;
        }
        public android.app.Notification.MessagingStyle setConversationTitle(CharSequence p0) {
            mConversationTitle = p0;
            return this;
        }
        public android.app.Notification.MessagingStyle setGroupConversation(boolean p0) {
            mGroupConversation = p0;
            return this;
        }
        public static final class Message {
            private final CharSequence mText;
            private final long mTimestamp;
            private final Person mSender;
            private final android.os.Bundle mExtras = new android.os.Bundle();
            private String mDataMimeType;
            private android.net.Uri mDataUri;

            static android.os.Bundle[] toBundles(java.util.List<Message> messages) {
                android.os.Bundle[] bundles = new android.os.Bundle[messages.size()];
                for (int i = 0; i < bundles.length; i++) {
                    Message m = messages.get(i);
                    android.os.Bundle b = new android.os.Bundle();
                    b.putCharSequence("text", m.mText);
                    b.putLong("time", m.mTimestamp);
                    if (m.mSender != null) {
                        b.putCharSequence("sender", m.mSender.getName());
                        b.putParcelable("sender_person", m.mSender);
                    }
                    if (m.mDataMimeType != null) {
                        b.putString("type", m.mDataMimeType);
                        b.putParcelable("uri", m.mDataUri);
                    }
                    b.putBundle("extras", m.mExtras);
                    bundles[i] = b;
                }
                return bundles;
            }
            @Deprecated public Message(CharSequence p0, long p1, CharSequence p2) {
                this(p0, p1, p2 == null ? null : new Person.Builder().setName(p2).build());
            }
            public Message(CharSequence p0, long p1, android.app.Person p2) {
                mText = p0;
                mTimestamp = p1;
                mSender = p2;
            }
            public String getDataMimeType() {
                return mDataMimeType;
            }
            public android.net.Uri getDataUri() {
                return mDataUri;
            }
            public android.os.Bundle getExtras() {
                return mExtras;
            }
            public static java.util.List<android.app.Notification.MessagingStyle.Message> getMessagesFromBundleArray(android.os.Parcelable[] p0) {
                java.util.List<Message> messages = new java.util.ArrayList<>();
                if (p0 == null) {
                    return messages;
                }
                for (android.os.Parcelable p : p0) {
                    if (!(p instanceof android.os.Bundle)) {
                        continue;
                    }
                    android.os.Bundle b = (android.os.Bundle) p;
                    if (!b.containsKey("text") || !b.containsKey("time")) {
                        continue;
                    }
                    Person sender = b.getParcelable("sender_person");
                    if (sender == null && b.getCharSequence("sender") != null) {
                        sender = new Person.Builder().setName(b.getCharSequence("sender")).build();
                    }
                    Message m = new Message(b.getCharSequence("text"), b.getLong("time"), sender);
                    if (b.containsKey("type")) {
                        m.setData(b.getString("type"), (android.net.Uri) b.getParcelable("uri"));
                    }
                    android.os.Bundle extras = b.getBundle("extras");
                    if (extras != null) {
                        m.mExtras.putAll(extras);
                    }
                    messages.add(m);
                }
                return messages;
            }
            @Deprecated public CharSequence getSender() {
                return mSender == null ? null : mSender.getName();
            }
            public android.app.Person getSenderPerson() {
                return mSender;
            }
            public CharSequence getText() {
                return mText;
            }
            public long getTimestamp() {
                return mTimestamp;
            }
            public android.app.Notification.MessagingStyle.Message setData(String p0, android.net.Uri p1) {
                mDataMimeType = p0;
                mDataUri = p1;
                return this;
            }
        }
    }
    /**
     * A progress bar with segments and points (data only: desktop notification servers show
     * no custom progress). AOSP's maximum is the segments' total length, else 100.
     */
    public static class ProgressStyle extends android.app.Notification.Style {
        private final java.util.ArrayList<Point> mPoints = new java.util.ArrayList<>();
        private final java.util.ArrayList<Segment> mSegments = new java.util.ArrayList<>();
        private int mProgress;
        private boolean mIndeterminate;
        private boolean mStyledByProgress = true;
        private android.graphics.drawable.Icon mStartIcon;
        private android.graphics.drawable.Icon mEndIcon;
        private android.graphics.drawable.Icon mTrackerIcon;
        public ProgressStyle() {
        }
        public android.app.Notification.ProgressStyle addProgressPoint(android.app.Notification.ProgressStyle.Point p0) {
            mPoints.add(p0);
            return this;
        }
        public android.app.Notification.ProgressStyle addProgressSegment(android.app.Notification.ProgressStyle.Segment p0) {
            mSegments.add(p0);
            return this;
        }
        public int getProgress() {
            return mProgress;
        }
        public android.graphics.drawable.Icon getProgressEndIcon() {
            return mEndIcon;
        }
        public int getProgressMax() {
            if (mSegments.isEmpty()) {
                return 100;
            }
            int max = 0;
            for (Segment segment : mSegments) {
                max += segment.mLength;
            }
            return max;
        }
        public java.util.List<android.app.Notification.ProgressStyle.Point> getProgressPoints() {
            return mPoints;
        }
        public java.util.List<android.app.Notification.ProgressStyle.Segment> getProgressSegments() {
            return mSegments;
        }
        public android.graphics.drawable.Icon getProgressStartIcon() {
            return mStartIcon;
        }
        public android.graphics.drawable.Icon getProgressTrackerIcon() {
            return mTrackerIcon;
        }
        public boolean isProgressIndeterminate() {
            return mIndeterminate;
        }
        public boolean isStyledByProgress() {
            return mStyledByProgress;
        }
        public android.app.Notification.ProgressStyle setProgress(int p0) {
            mProgress = p0;
            return this;
        }
        public android.app.Notification.ProgressStyle setProgressEndIcon(android.graphics.drawable.Icon p0) {
            mEndIcon = p0;
            return this;
        }
        public android.app.Notification.ProgressStyle setProgressIndeterminate(boolean p0) {
            mIndeterminate = p0;
            return this;
        }
        public android.app.Notification.ProgressStyle setProgressPoints(java.util.List<android.app.Notification.ProgressStyle.Point> p0) {
            mPoints.clear();
            mPoints.addAll(p0);
            return this;
        }
        public android.app.Notification.ProgressStyle setProgressSegments(java.util.List<android.app.Notification.ProgressStyle.Segment> p0) {
            mSegments.clear();
            mSegments.addAll(p0);
            return this;
        }
        public android.app.Notification.ProgressStyle setProgressStartIcon(android.graphics.drawable.Icon p0) {
            mStartIcon = p0;
            return this;
        }
        public android.app.Notification.ProgressStyle setProgressTrackerIcon(android.graphics.drawable.Icon p0) {
            mTrackerIcon = p0;
            return this;
        }
        public android.app.Notification.ProgressStyle setStyledByProgress(boolean p0) {
            mStyledByProgress = p0;
            return this;
        }
        public static final class Point {
            private final int mPosition;
            private int mId;
            private int mColor;
            public Point(int p0) {
                mPosition = p0;
            }
            public int getColor() {
                return mColor;
            }
            public int getId() {
                return mId;
            }
            public int getPosition() {
                return mPosition;
            }
            public android.app.Notification.ProgressStyle.Point setColor(int p0) {
                mColor = p0;
                return this;
            }
            public android.app.Notification.ProgressStyle.Point setId(int p0) {
                mId = p0;
                return this;
            }
        }
        public static final class Segment {
            private final int mLength;
            private int mId;
            private int mColor;
            public Segment(int p0) {
                mLength = p0;
            }
            public int getColor() {
                return mColor;
            }
            public int getId() {
                return mId;
            }
            public int getLength() {
                return mLength;
            }
            public android.app.Notification.ProgressStyle.Segment setColor(int p0) {
                mColor = p0;
                return this;
            }
            public android.app.Notification.ProgressStyle.Segment setId(int p0) {
                mId = p0;
                return this;
            }
        }
    }
    public abstract static class Style {
        protected android.app.Notification.Builder mBuilder;
        @Deprecated public Style() {
        }
        private CharSequence mBigContentTitle;
        private CharSequence mSummaryText;

        /** Writes this style's data into the notification's extras at build time. */
        void addExtras(android.os.Bundle extras) {
            if (mBigContentTitle != null) {
                extras.putCharSequence(EXTRA_TITLE_BIG, mBigContentTitle);
            }
            if (mSummaryText != null) {
                extras.putCharSequence(EXTRA_SUMMARY_TEXT, mSummaryText);
            }
        }
        public android.app.Notification build() {
            checkBuilder();
            return mBuilder.build();
        }
        protected void checkBuilder() {
            if (mBuilder == null) {
                throw new IllegalArgumentException("Style requires a valid Builder object");
            }
        }
        protected android.widget.RemoteViews getStandardView(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.Style#getStandardView(int)");
        }
        protected void internalSetBigContentTitle(CharSequence p0) {
            mBigContentTitle = p0;
        }
        protected void internalSetSummaryText(CharSequence p0) {
            mSummaryText = p0;
        }
        public void setBuilder(android.app.Notification.Builder p0) {
            if (mBuilder != p0) {
                mBuilder = p0;
                if (p0 != null) {
                    p0.setStyle(this);
                }
            }
        }
    }
    public static final class TvExtender implements android.app.Notification.Extender {
        public TvExtender() {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#<init>()");
        }
        public TvExtender(android.app.Notification p0) {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#<init>(android.app.Notification)");
        }
        public android.app.Notification.Builder extend(android.app.Notification.Builder p0) {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#extend(android.app.Notification.Builder)");
        }
        public String getChannelId() {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#getChannelId()");
        }
        public android.app.PendingIntent getContentIntent() {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#getContentIntent()");
        }
        public android.app.PendingIntent getDeleteIntent() {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#getDeleteIntent()");
        }
        public boolean isAvailableOnTv() {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#isAvailableOnTv()");
        }
        public boolean isSuppressShowOverApps() {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#isSuppressShowOverApps()");
        }
        public android.app.Notification.TvExtender setChannelId(String p0) {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#setChannelId(java.lang.String)");
        }
        public android.app.Notification.TvExtender setContentIntent(android.app.PendingIntent p0) {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#setContentIntent(android.app.PendingIntent)");
        }
        public android.app.Notification.TvExtender setDeleteIntent(android.app.PendingIntent p0) {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#setDeleteIntent(android.app.PendingIntent)");
        }
        public android.app.Notification.TvExtender setSuppressShowOverApps(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.TvExtender#setSuppressShowOverApps(boolean)");
        }
    }
    public static final class WearableExtender implements android.app.Notification.Extender {
        @Deprecated public static final int SCREEN_TIMEOUT_LONG = -1;
        @Deprecated public static final int SCREEN_TIMEOUT_SHORT = 0;
        @Deprecated public static final int SIZE_DEFAULT = 0;
        @Deprecated public static final int SIZE_FULL_SCREEN = 5;
        @Deprecated public static final int SIZE_LARGE = 4;
        @Deprecated public static final int SIZE_MEDIUM = 3;
        @Deprecated public static final int SIZE_SMALL = 2;
        @Deprecated public static final int SIZE_XSMALL = 1;
        public static final int UNSET_ACTION_INDEX = -1;
        public WearableExtender() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#<init>()");
        }
        public WearableExtender(android.app.Notification p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#<init>(android.app.Notification)");
        }
        public android.app.Notification.WearableExtender addAction(android.app.Notification.Action p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#addAction(android.app.Notification.Action)");
        }
        public android.app.Notification.WearableExtender addActions(java.util.List<android.app.Notification.Action> p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#addActions(java.util.List)");
        }
        @Deprecated public android.app.Notification.WearableExtender addPage(android.app.Notification p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#addPage(android.app.Notification)");
        }
        @Deprecated public android.app.Notification.WearableExtender addPages(java.util.List<android.app.Notification> p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#addPages(java.util.List)");
        }
        public android.app.Notification.WearableExtender clearActions() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#clearActions()");
        }
        @Deprecated public android.app.Notification.WearableExtender clearPages() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#clearPages()");
        }
        public android.app.Notification.WearableExtender clone() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#clone()");
        }
        public android.app.Notification.Builder extend(android.app.Notification.Builder p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#extend(android.app.Notification.Builder)");
        }
        public java.util.List<android.app.Notification.Action> getActions() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getActions()");
        }
        public String getBridgeTag() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getBridgeTag()");
        }
        public int getContentAction() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getContentAction()");
        }
        @Deprecated public int getContentIcon() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getContentIcon()");
        }
        @Deprecated public int getContentIconGravity() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getContentIconGravity()");
        }
        public boolean getContentIntentAvailableOffline() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getContentIntentAvailableOffline()");
        }
        @Deprecated public int getCustomContentHeight() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getCustomContentHeight()");
        }
        @Deprecated public int getCustomSizePreset() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getCustomSizePreset()");
        }
        public String getDismissalId() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getDismissalId()");
        }
        @Deprecated public android.app.PendingIntent getDisplayIntent() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getDisplayIntent()");
        }
        @Deprecated public int getGravity() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getGravity()");
        }
        @Deprecated public boolean getHintAmbientBigPicture() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getHintAmbientBigPicture()");
        }
        @Deprecated public boolean getHintAvoidBackgroundClipping() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getHintAvoidBackgroundClipping()");
        }
        public boolean getHintContentIntentLaunchesActivity() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getHintContentIntentLaunchesActivity()");
        }
        @Deprecated public boolean getHintHideIcon() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getHintHideIcon()");
        }
        @Deprecated public int getHintScreenTimeout() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getHintScreenTimeout()");
        }
        @Deprecated public boolean getHintShowBackgroundOnly() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getHintShowBackgroundOnly()");
        }
        @Deprecated public java.util.List<android.app.Notification> getPages() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getPages()");
        }
        public boolean getStartScrollBottom() {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#getStartScrollBottom()");
        }
        public android.app.Notification.WearableExtender setBridgeTag(String p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setBridgeTag(java.lang.String)");
        }
        public android.app.Notification.WearableExtender setContentAction(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setContentAction(int)");
        }
        @Deprecated public android.app.Notification.WearableExtender setContentIcon(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setContentIcon(int)");
        }
        @Deprecated public android.app.Notification.WearableExtender setContentIconGravity(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setContentIconGravity(int)");
        }
        public android.app.Notification.WearableExtender setContentIntentAvailableOffline(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setContentIntentAvailableOffline(boolean)");
        }
        @Deprecated public android.app.Notification.WearableExtender setCustomContentHeight(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setCustomContentHeight(int)");
        }
        @Deprecated public android.app.Notification.WearableExtender setCustomSizePreset(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setCustomSizePreset(int)");
        }
        public android.app.Notification.WearableExtender setDismissalId(String p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setDismissalId(java.lang.String)");
        }
        @Deprecated public android.app.Notification.WearableExtender setDisplayIntent(android.app.PendingIntent p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setDisplayIntent(android.app.PendingIntent)");
        }
        @Deprecated public android.app.Notification.WearableExtender setGravity(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setGravity(int)");
        }
        @Deprecated public android.app.Notification.WearableExtender setHintAmbientBigPicture(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setHintAmbientBigPicture(boolean)");
        }
        @Deprecated public android.app.Notification.WearableExtender setHintAvoidBackgroundClipping(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setHintAvoidBackgroundClipping(boolean)");
        }
        public android.app.Notification.WearableExtender setHintContentIntentLaunchesActivity(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setHintContentIntentLaunchesActivity(boolean)");
        }
        @Deprecated public android.app.Notification.WearableExtender setHintHideIcon(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setHintHideIcon(boolean)");
        }
        @Deprecated public android.app.Notification.WearableExtender setHintScreenTimeout(int p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setHintScreenTimeout(int)");
        }
        @Deprecated public android.app.Notification.WearableExtender setHintShowBackgroundOnly(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setHintShowBackgroundOnly(boolean)");
        }
        public android.app.Notification.WearableExtender setStartScrollBottom(boolean p0) {
            throw new droiduin.NotImplemented("android.app.Notification.WearableExtender#setStartScrollBottom(boolean)");
        }
    }
}
