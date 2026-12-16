package android.app;

/**
 * The {@code notification} service, shown through the desktop's notification server
 * ({@code org.freedesktop.Notifications} on the session bus, natives in
 * {@code natives/notifications.rs}) straight from the app process.
 *
 * <p>Posted notifications are kept here per (tag, id) and reported by
 * {@link #getActiveNotifications}; each one maps to a desktop notification that updates in
 * place. The title, text and style data become the summary and body, the large icon or big
 * picture the image, the content intent the default action and each action a button. A custom
 * layout ({@code bigContentView}, else {@code contentView}) is applied off-screen, laid out at
 * a desktop notification's width (360 dp, at most AOSP's 64 or 256 dp high) and drawn as the
 * image; without a title, its texts become the summary and body. The
 * channel's importance (else the priority) sets urgency: low and min are silent, min is also
 * transient. Clicks and buttons send their PendingIntent on the main thread (then
 * auto-cancel); a dismissal sends the delete intent. Without a session bus or a notification
 * server, notifications are only recorded.
 *
 * <p>Updates are paced so that apps posting progress many times a second (WorkManager
 * foreground notifications, downloads) don't flood the desktop, whose server may reject a
 * client that posts too fast. A new notification, and an update that says something new
 * ({@link #changesContent}), go out at once; progress updates to one notification go out at
 * most every {@link #MIN_UPDATE_INTERVAL_MS}, silently. On top of that, updates of the whole app
 * stay under AOSP's per-package enqueue rate. Where Android drops updates over that rate, an
 * update here waits instead and shows the latest state: the last update always arrives.
 *
 * <p>Channels and groups live in memory for the process lifetime; apps create them at each
 * start, as Android allows. Every app may notify; there is no do-not-disturb state.
 */
public class NotificationManager {
    static {
        droiduin.Native.bind(NotificationManager.class);
    }

    public static final String ACTION_APP_BLOCK_STATE_CHANGED = "android.app.action.APP_BLOCK_STATE_CHANGED";
    public static final String ACTION_AUTOMATIC_ZEN_RULE = "android.app.action.AUTOMATIC_ZEN_RULE";
    public static final String ACTION_AUTOMATIC_ZEN_RULE_STATUS_CHANGED = "android.app.action.AUTOMATIC_ZEN_RULE_STATUS_CHANGED";
    public static final String ACTION_CONSOLIDATED_NOTIFICATION_POLICY_CHANGED = "android.app.action.CONSOLIDATED_NOTIFICATION_POLICY_CHANGED";
    public static final String ACTION_INTERRUPTION_FILTER_CHANGED = "android.app.action.INTERRUPTION_FILTER_CHANGED";
    public static final String ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED = "android.app.action.NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED";
    public static final String ACTION_NOTIFICATION_CHANNEL_GROUP_BLOCK_STATE_CHANGED = "android.app.action.NOTIFICATION_CHANNEL_GROUP_BLOCK_STATE_CHANGED";
    public static final String ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED = "android.app.action.NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED";
    public static final String ACTION_NOTIFICATION_POLICY_CHANGED = "android.app.action.NOTIFICATION_POLICY_CHANGED";
    public static final int AUTOMATIC_RULE_STATUS_ACTIVATED = 4;
    public static final int AUTOMATIC_RULE_STATUS_DEACTIVATED = 5;
    public static final int AUTOMATIC_RULE_STATUS_DISABLED = 2;
    public static final int AUTOMATIC_RULE_STATUS_ENABLED = 1;
    public static final int AUTOMATIC_RULE_STATUS_REMOVED = 3;
    public static final int AUTOMATIC_RULE_STATUS_UNKNOWN = -1;
    public static final int BUBBLE_PREFERENCE_ALL = 1;
    public static final int BUBBLE_PREFERENCE_NONE = 0;
    public static final int BUBBLE_PREFERENCE_SELECTED = 2;
    public static final String EXTRA_AUTOMATIC_RULE_ID = "android.app.extra.AUTOMATIC_RULE_ID";
    public static final String EXTRA_AUTOMATIC_ZEN_RULE_ID = "android.app.extra.AUTOMATIC_ZEN_RULE_ID";
    public static final String EXTRA_AUTOMATIC_ZEN_RULE_STATUS = "android.app.extra.AUTOMATIC_ZEN_RULE_STATUS";
    public static final String EXTRA_BLOCKED_STATE = "android.app.extra.BLOCKED_STATE";
    public static final String EXTRA_NOTIFICATION_CHANNEL_GROUP_ID = "android.app.extra.NOTIFICATION_CHANNEL_GROUP_ID";
    public static final String EXTRA_NOTIFICATION_CHANNEL_ID = "android.app.extra.NOTIFICATION_CHANNEL_ID";
    public static final String EXTRA_NOTIFICATION_POLICY = "android.app.extra.NOTIFICATION_POLICY";
    public static final int IMPORTANCE_DEFAULT = 3;
    public static final int IMPORTANCE_HIGH = 4;
    public static final int IMPORTANCE_LOW = 2;
    public static final int IMPORTANCE_MAX = 5;
    public static final int IMPORTANCE_MIN = 1;
    public static final int IMPORTANCE_NONE = 0;
    public static final int IMPORTANCE_UNSPECIFIED = -1000;
    public static final int INTERRUPTION_FILTER_ALARMS = 4;
    public static final int INTERRUPTION_FILTER_ALL = 1;
    public static final int INTERRUPTION_FILTER_NONE = 3;
    public static final int INTERRUPTION_FILTER_PRIORITY = 2;
    public static final int INTERRUPTION_FILTER_UNKNOWN = 0;
    public static final String META_DATA_AUTOMATIC_RULE_TYPE = "android.service.zen.automatic.ruleType";
    public static final String META_DATA_RULE_INSTANCE_LIMIT = "android.service.zen.automatic.ruleInstanceLimit";
    private static final String TAG = "NotificationManager";
    private static final String DEFAULT_ACTION = "default";
    private static final String ACTION_PREFIX = "action-";
    /** CallStyle buttons: the prefix, then the extra holding the intent. */
    private static final String CALL_ACTION_PREFIX = "call-";
    /** The image sent is scaled down to fit this many pixels on its longer side. */
    private static final int MAX_IMAGE = 256;
    /** The width a custom layout is laid out and drawn at, dp: a desktop notification's. */
    private static final int CUSTOM_WIDTH_DP = 360;
    /** AOSP's height limits of custom layouts, collapsed and expanded, dp. */
    private static final int CUSTOM_HEIGHT_DP = 64;
    private static final int CUSTOM_BIG_HEIGHT_DP = 256;
    /** Messaging-style messages shown, newest last. */
    private static final int MAX_MESSAGES = 5;
    /** {@code NotificationClosed} reasons (Desktop Notifications spec). */
    private static final int CLOSED_EXPIRED = 1;
    private static final int CLOSED_DISMISSED = 2;
    /** nNotify flags. */
    private static final int FLAG_RESIDENT = 1;
    private static final int FLAG_TRANSIENT = 2;
    private static final int FLAG_SILENT = 4;
    /** Progress updates of one notification ({@link #changesContent}): one per this, ms. */
    private static final long MIN_UPDATE_INTERVAL_MS = 500;
    /**
     * Desktop sends per second at most before updates wait: AOSP
     * {@code NotificationManagerService.MAX_PACKAGE_ENQUEUE_RATE} (one app per process).
     */
    private static final int MAX_PACKAGE_ENQUEUE_RATE = 5;
    /** {@link #progressState} values. */
    private static final int PROGRESS_NONE = 0;
    private static final int PROGRESS_INDETERMINATE = 1;
    private static final int PROGRESS_RUNNING = 2;
    private static final int PROGRESS_DONE = 3;

    private static NotificationManager sInstance;

    private final android.content.Context mContext;
    private volatile String mDelegate;
    private final android.os.Handler mHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.LinkedHashMap<String, NotificationChannel> mChannels =
            new java.util.LinkedHashMap<>();
    private final java.util.LinkedHashMap<String, NotificationChannelGroup> mGroups =
            new java.util.LinkedHashMap<>();
    /** Posted notifications by {@link #recordKey}, oldest first. */
    private final java.util.LinkedHashMap<String, Record> mRecords = new java.util.LinkedHashMap<>();
    /** The next desktop key: one per posted (tag, id), reused by updates. */
    private int mNextKey = 1;
    private String mLabel;
    /** Uptimes of the last {@link #MAX_PACKAGE_ENQUEUE_RATE} desktop sends, a ring. */
    private final long[] mSent = new long[MAX_PACKAGE_ENQUEUE_RATE];
    /** The ring's oldest entry, overwritten by the next send. */
    private int mSentNext;

    private static final class Record {
        final String tag;
        final int id;
        final int key;
        Notification n;
        long postTime;
        Runnable timeout;
        /** An action was invoked: a close that follows is the server's, not a dismissal. */
        boolean invoked;
        /** The state last sent to the desktop (null before the first) and its uptime. */
        Notification shown;
        long shownAt;
        /** A paced update waiting for its turn: it sends {@link #n} as it is then. */
        Runnable pending;
        long pendingAt;
        /** The waiting update says something new, so it may alert. */
        boolean pendingAlerts;
        /** Updates replaced before they were sent, for detailed logs. */
        int skipped;

        Record(String tag, int id, int key) {
            this.tag = tag;
            this.id = id;
            this.key = key;
        }
    }

    private NotificationManager(android.content.Context context) {
        mContext = context;
        java.util.Arrays.fill(mSent, Long.MIN_VALUE / 2);
    }

    /** The process's manager (one app per process). */
    @droiduin.Internal
    public static synchronized NotificationManager get(android.content.Context context) {
        if (sInstance == null) {
            android.content.Context app = context.getApplicationContext();
            sInstance = new NotificationManager(app != null ? app : context);
        }
        return sInstance;
    }

    private static String recordKey(String tag, int id) {
        return tag == null ? Integer.toString(id) : id + ":" + tag;
    }

    private synchronized Record byKey(int key) {
        for (Record r : mRecords.values()) {
            if (r.key == key) {
                return r;
            }
        }
        return null;
    }

    private synchronized Record remove(String tag, int id) {
        Record r = mRecords.remove(recordKey(tag, id));
        if (r != null && r.timeout != null) {
            mHandler.removeCallbacks(r.timeout);
        }
        if (r != null && r.pending != null) {
            mHandler.removeCallbacks(r.pending);
            r.pending = null;
        }
        return r;
    }

    /** The channel's importance, else the priority's equivalent (also for unknown channels). */
    private synchronized int importance(Notification n) {
        NotificationChannel channel = n.getChannelId() == null ? null
                : mChannels.get(n.getChannelId());
        if (channel != null) {
            return channel.getImportance();
        }
        if (n.priority <= Notification.PRIORITY_MIN) {
            return IMPORTANCE_MIN;
        }
        if (n.priority == Notification.PRIORITY_LOW) {
            return IMPORTANCE_LOW;
        }
        if (n.priority == Notification.PRIORITY_HIGH) {
            return IMPORTANCE_HIGH;
        }
        return n.priority >= Notification.PRIORITY_MAX ? IMPORTANCE_MAX : IMPORTANCE_DEFAULT;
    }

    private String label() {
        if (mLabel == null) {
            android.content.pm.ApplicationInfo ai = mContext.getApplicationInfo();
            CharSequence label = ai.nonLocalizedLabel;
            if (label == null && ai.labelRes != 0) {
                try {
                    label = mContext.getResources().getText(ai.labelRes);
                } catch (RuntimeException e) {
                    label = null;
                }
            }
            mLabel = label != null ? label.toString() : mContext.getPackageName();
        }
        return mLabel;
    }

    /**
     * Whether update {@code b} says something new next to the shown {@code a}, so it goes out
     * at once and may alert. Only an update that keeps a running progress bar (determinate or
     * not) and its title and style is a progress update; its text usually counts the
     * progress, so it doesn't count.
     */
    private static boolean changesContent(Notification a, Notification b) {
        int progress = progressState(b);
        if (progress == PROGRESS_NONE || progress == PROGRESS_DONE
                || progressState(a) != progress) {
            return true;
        }
        for (String key : new String[] {Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG,
                Notification.EXTRA_TEMPLATE}) {
            if (!extra(a, key).equals(extra(b, key))) {
                return true;
            }
        }
        return false;
    }

    private static String extra(Notification n, String key) {
        Object value = n.extras.get(key);
        return value == null ? "" : value.toString();
    }

    private static int progressState(Notification n) {
        android.os.Bundle e = n.extras;
        if (e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) {
            return PROGRESS_INDETERMINATE;
        }
        int max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        if (max <= 0) {
            return PROGRESS_NONE;
        }
        return e.getInt(Notification.EXTRA_PROGRESS) >= max ? PROGRESS_DONE : PROGRESS_RUNNING;
    }

    /** The earliest uptime the app may send another update without passing its rate. */
    private long nextSendSlot() {
        return mSent[mSentNext] + 1000;
    }

    /** Notes that {@code n} goes to the desktop now for {@code r}. Holds this lock. */
    private void markSent(Record r, Notification n, long now) {
        r.shown = n;
        r.shownAt = now;
        r.pendingAlerts = false;
        r.skipped = 0;
        mSent[mSentNext] = now;
        mSentNext = (mSentNext + 1) % mSent.length;
    }

    /**
     * Sends {@code r}'s latest state at uptime {@code at} or later, unless an update is
     * already waiting to (it sends the latest state too). Holds this lock.
     */
    private void defer(Record r, boolean alerts, long at) {
        r.pendingAlerts |= alerts;
        if (r.pending != null) {
            r.skipped++;
            if (r.pendingAt <= at) {
                return;
            }
            mHandler.removeCallbacks(r.pending);
        } else {
            r.pending = () -> sendPending(r);
        }
        r.pendingAt = at;
        mHandler.postAtTime(r.pending, at);
    }

    /** A waiting update's turn (main thread): sends it, or waits for the app's rate. */
    private void sendPending(Record r) {
        Notification n;
        boolean silent;
        int skipped;
        synchronized (this) {
            if (r.pending == null || mRecords.get(recordKey(r.tag, r.id)) != r) {
                return;
            }
            long now = android.os.SystemClock.uptimeMillis();
            long slot = nextSendSlot();
            if (slot > now) {
                r.pendingAt = slot;
                mHandler.postAtTime(r.pending, slot);
                return;
            }
            r.pending = null;
            n = r.n;
            silent = !r.pendingAlerts || (n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0;
            skipped = r.skipped;
            markSent(r, n, now);
        }
        send(r, n, silent, skipped);
    }

    /**
     * Shows {@code n} for {@code r} if it is still the record's latest state; one send per
     * record at a time, so states reach the desktop in order.
     */
    private void send(Record r, Notification n, boolean silent, int skipped) {
        int importance = importance(n);
        synchronized (r) {
            synchronized (this) {
                if (mRecords.get(recordKey(r.tag, r.id)) != r) {
                    return;
                }
                if (r.n != n) {
                    // A newer state is on its way (sent by its own call or waiting).
                    r.pendingAlerts |= !silent;
                    return;
                }
            }
            if (skipped > 0 && android.util.Log.DIAGNOSTICS) {
                android.util.Log.d(TAG, "Notification " + recordKey(r.tag, r.id) + ": "
                        + skipped + " updates coalesced");
            }
            if (droiduin.app.Permissions.isPrivate(mContext,
                    droiduin.app.Permissions.NOTIFICATIONS)) {
                if (android.util.Log.DIAGNOSTICS) {
                    android.util.Log.i(TAG, "Notification " + recordKey(r.tag, r.id)
                            + " suppressed: notifications are private");
                }
                return;
            }
            if (importance != IMPORTANCE_NONE) {
                show(r.key, n, importance, silent);
            }
        }
    }

    /** Hands {@code n} to the desktop as notification {@code key}. */
    private void show(int key, Notification n, int importance, boolean silent) {
        android.os.Bundle e = n.extras;
        String template = e.getString(Notification.EXTRA_TEMPLATE, "");
        CharSequence title = e.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = e.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence bigTitle = e.getCharSequence(Notification.EXTRA_TITLE_BIG);
        CharSequence body = text;
        android.graphics.Bitmap image = null;
        if (template.equals(Notification.BigTextStyle.class.getName())) {
            body = or(e.getCharSequence(Notification.EXTRA_BIG_TEXT), text);
            title = or(bigTitle, title);
        } else if (template.equals(Notification.InboxStyle.class.getName())) {
            CharSequence[] lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) {
                body = join(java.util.Arrays.asList(lines));
            }
            title = or(bigTitle, title);
        } else if (template.equals(Notification.BigPictureStyle.class.getName())) {
            body = or(e.getCharSequence(Notification.EXTRA_SUMMARY_TEXT), text);
            title = or(bigTitle, title);
            image = e.getParcelable(Notification.EXTRA_PICTURE);
        } else if (template.equals(Notification.MessagingStyle.class.getName())) {
            title = or(e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE), title);
            CharSequence self = e.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME);
            java.util.List<Notification.MessagingStyle.Message> messages =
                    Notification.MessagingStyle.Message.getMessagesFromBundleArray(
                            e.getParcelableArray(Notification.EXTRA_MESSAGES));
            java.util.List<CharSequence> lines = new java.util.ArrayList<>();
            for (Notification.MessagingStyle.Message m : messages.subList(
                    Math.max(0, messages.size() - MAX_MESSAGES), messages.size())) {
                CharSequence sender = or(m.getSender(), self);
                lines.add(sender == null ? m.getText() : sender + ": " + m.getText());
            }
            if (!lines.isEmpty()) {
                body = join(lines);
            }
        }
        CharSequence subText = e.getCharSequence(Notification.EXTRA_SUB_TEXT);
        if (subText != null && subText.length() > 0) {
            body = body == null || body.length() == 0 ? subText : body + "\n" + subText;
        }
        // A custom layout is drawn as the image; its texts stand in for a missing title.
        android.graphics.Bitmap custom = null;
        android.widget.RemoteViews views = n.bigContentView != null ? n.bigContentView
                : n.contentView;
        if (views != null) {
            android.view.View root = applyCustom(views,
                    views == n.bigContentView ? CUSTOM_BIG_HEIGHT_DP : CUSTOM_HEIGHT_DP);
            if (root != null) {
                custom = draw(root);
                if (title == null || title.length() == 0) {
                    java.util.List<CharSequence> texts = new java.util.ArrayList<>();
                    collectTexts(root, texts);
                    if (!texts.isEmpty()) {
                        title = texts.remove(0);
                        if (body == null || body.length() == 0) {
                            body = join(texts);
                        }
                    }
                }
            }
        }
        if (image == null) {
            image = bitmapOf(n.getLargeIcon());
        }

        java.util.List<String> actions = new java.util.ArrayList<>();
        if (n.contentIntent != null) {
            actions.add(DEFAULT_ACTION);
            actions.add("Open");
        }
        int callType = e.getInt(Notification.EXTRA_CALL_TYPE, Notification.CallStyle.CALL_TYPE_UNKNOWN);
        if (callType != Notification.CallStyle.CALL_TYPE_UNKNOWN) {
            if ((title == null || title.length() == 0)
                    && e.getParcelable(Notification.EXTRA_CALL_PERSON) instanceof Person caller) {
                title = caller.getName();
            }
            boolean video = e.getBoolean(Notification.EXTRA_CALL_IS_VIDEO);
            for (String[] button : new String[][] {
                    {Notification.EXTRA_DECLINE_INTENT, "Decline"},
                    {Notification.EXTRA_HANG_UP_INTENT, "Hang up"},
                    {Notification.EXTRA_ANSWER_INTENT, video ? "Answer video" : "Answer"}}) {
                if (e.getParcelable(button[0]) != null) {
                    actions.add(CALL_ACTION_PREFIX + button[0]);
                    actions.add(button[1]);
                }
            }
        }
        if (n.actions != null) {
            for (int i = 0; i < n.actions.length; i++) {
                Notification.Action a = n.actions[i];
                if (a != null && a.actionIntent != null && a.title != null) {
                    actions.add(ACTION_PREFIX + i);
                    actions.add(a.title.toString());
                }
            }
        }
        int flags = 0;
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
            flags |= FLAG_RESIDENT;
        }
        if (importance <= IMPORTANCE_MIN) {
            flags |= FLAG_TRANSIENT;
        }
        if (importance <= IMPORTANCE_LOW || silent) {
            flags |= FLAG_SILENT;
        }
        int urgency = importance <= IMPORTANCE_LOW ? 0 : importance >= IMPORTANCE_MAX ? 2 : 1;
        int max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        int progress = max > 0 && !e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
                ? Math.max(0, Math.min(100, (int) (100L * e.getInt(Notification.EXTRA_PROGRESS) / max)))
                : -1;
        int timeout = (int) Math.min(Integer.MAX_VALUE, Math.max(0, n.getTimeoutAfter()));

        int width = 0;
        int[] pixels = null;
        if (custom != null) {
            // Drawn at the size it is shown at: not scaled down like other images.
            width = custom.getWidth();
            pixels = new int[width * custom.getHeight()];
            custom.readPixels(pixels, 0, width, 0, 0, width, custom.getHeight());
        } else if (image != null && !image.isRecycled()) {
            int w = image.getWidth();
            int h = image.getHeight();
            if (Math.max(w, h) > MAX_IMAGE) {
                float s = MAX_IMAGE / (float) Math.max(w, h);
                image = android.graphics.Bitmap.createScaledBitmap(image,
                        Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
                w = image.getWidth();
                h = image.getHeight();
            }
            pixels = new int[w * h];
            image.readPixels(pixels, 0, w, 0, 0, w, h);
            width = w;
        }
        nNotify(key, label(), mContext.getPackageName(), str(title), str(body),
                actions.toArray(new String[0]), urgency, n.category, flags, progress, timeout,
                width, pixels);
    }

    /**
     * Applies {@code views} off-screen and lays it out at the desktop notification width and
     * at most {@code maxHeightDp} high, as its root asks; null when it fails or is empty.
     */
    private android.view.View applyCustom(android.widget.RemoteViews views, int maxHeightDp) {
        float density = mContext.getResources().getDisplayMetrics().density;
        int width = Math.round(CUSTOM_WIDTH_DP * density);
        int maxHeight = Math.round(maxHeightDp * density);
        try {
            android.widget.FrameLayout parent = new android.widget.FrameLayout(mContext);
            android.view.View root = views.apply(mContext, parent);
            android.view.ViewGroup.LayoutParams lp = root.getLayoutParams();
            int heightSpec = android.view.ViewGroup.getChildMeasureSpec(
                    android.view.View.MeasureSpec.makeMeasureSpec(maxHeight,
                            android.view.View.MeasureSpec.AT_MOST),
                    0, lp != null ? lp.height : android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,
                    android.view.View.MeasureSpec.EXACTLY), heightSpec);
            int height = Math.min(root.getMeasuredHeight(), maxHeight);
            if (height <= 0) {
                return null;
            }
            root.layout(0, 0, width, height);
            return root;
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "Custom notification layout not drawn: " + e);
            return null;
        }
    }

    private static android.graphics.Bitmap draw(android.view.View root) {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(root.getWidth(),
                root.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        root.draw(new android.graphics.Canvas(b));
        return b;
    }

    /** The non-empty texts of the visible TextViews under {@code view}, in layout order. */
    private static void collectTexts(android.view.View view,
            java.util.List<CharSequence> texts) {
        if (view.getVisibility() != android.view.View.VISIBLE) {
            return;
        }
        if (view instanceof android.widget.TextView) {
            CharSequence t = ((android.widget.TextView) view).getText();
            if (t != null && t.length() > 0) {
                texts.add(t);
            }
        } else if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectTexts(g.getChildAt(i), texts);
            }
        }
    }

    private android.graphics.Bitmap bitmapOf(android.graphics.drawable.Icon icon) {
        if (icon == null) {
            return null;
        }
        android.graphics.Bitmap b = icon.getBitmap();
        if (b != null) {
            return b;
        }
        android.graphics.drawable.Drawable d = icon.loadDrawable(mContext);
        return d instanceof android.graphics.drawable.BitmapDrawable
                ? ((android.graphics.drawable.BitmapDrawable) d).getBitmap() : null;
    }

    private static CharSequence or(CharSequence a, CharSequence b) {
        return a != null && a.length() > 0 ? a : b;
    }

    private static String str(CharSequence s) {
        return s == null ? "" : s.toString();
    }

    private static CharSequence join(java.util.List<CharSequence> lines) {
        StringBuilder sb = new StringBuilder();
        for (CharSequence line : lines) {
            if (line != null) {
                sb.append(sb.length() == 0 ? "" : "\n").append(line);
            }
        }
        return sb;
    }

    private static void send(android.app.PendingIntent pi) {
        if (pi == null) {
            return;
        }
        try {
            pi.send();
        } catch (android.app.PendingIntent.CanceledException e) {
            android.util.Log.w(TAG, "PendingIntent was canceled: " + pi);
        }
    }

    /**
     * The desktop invoked {@code action} of notification {@code key} (any thread), with the
     * server's xdg-activation token for the window to take focus with, or null.
     */
    private static void onAction(int key, String action, String activationToken) {
        NotificationManager nm = sInstance;
        if (nm != null) {
            nm.mHandler.post(() -> {
                droiduin.app.ActivityTask.offerActivationToken(activationToken);
                // The user's action: what it sends may start activities, as the PendingIntents
                // Android's system sends for a notification.
                droiduin.app.BackgroundStarts.userAction();
                nm.invoke(key, action);
            });
        }
    }

    /** The desktop closed notification {@code key} for {@code reason} (any thread). */
    private static void onClosed(int key, int reason) {
        NotificationManager nm = sInstance;
        if (nm != null) {
            nm.mHandler.post(() -> nm.closed(key, reason));
        }
    }

    private void invoke(int key, String action) {
        Record r = byKey(key);
        if (r == null) {
            return;
        }
        r.invoked = true;
        Notification n = r.n;
        if (DEFAULT_ACTION.equals(action)) {
            send(n.contentIntent);
            if ((n.flags & Notification.FLAG_AUTO_CANCEL) != 0) {
                cancel(r.tag, r.id);
            }
        } else if (action.startsWith(CALL_ACTION_PREFIX)) {
            if (n.extras.getParcelable(action.substring(CALL_ACTION_PREFIX.length()))
                    instanceof PendingIntent pi) {
                send(pi);
            }
        } else if (action.startsWith(ACTION_PREFIX) && n.actions != null) {
            try {
                int i = Integer.parseInt(action.substring(ACTION_PREFIX.length()));
                if (i >= 0 && i < n.actions.length && n.actions[i] != null) {
                    send(n.actions[i].actionIntent);
                }
            } catch (NumberFormatException e) {
                android.util.Log.w(TAG, "Unknown notification action " + action);
            }
        }
    }

    private void closed(int key, int reason) {
        Record r = byKey(key);
        if (r == null) {
            return;
        }
        if (reason == CLOSED_DISMISSED || reason == CLOSED_EXPIRED && r.n.getTimeoutAfter() > 0) {
            remove(r.tag, r.id);
            if (reason == CLOSED_DISMISSED && !r.invoked) {
                send(r.n.deleteIntent);
            }
        }
    }

    private static native void nNotify(int key, String appName, String packageName,
            String summary, String body, String[] actions, int urgency, String category,
            int flags, int progress, int timeoutMs, int imageWidth, int[] imagePixels);

    private static native void nCancel(int key);
    public String addAutomaticZenRule(android.app.AutomaticZenRule p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#addAutomaticZenRule(android.app.AutomaticZenRule)");
    }
    public boolean areAutomaticZenRulesUserManaged() {
        throw new droiduin.NotImplemented("android.app.NotificationManager#areAutomaticZenRulesUserManaged()");
    }
    @Deprecated public boolean areBubblesAllowed() {
        return false;
    }
    public boolean areBubblesEnabled() {
        return false;
    }
    /** False when the user doesn't allow the app's notifications. */
    public boolean areNotificationsEnabled() {
        return droiduin.app.Permissions.notificationsAllowed(mContext);
    }
    public boolean areNotificationsPaused() {
        return false;
    }
    public boolean canNotifyAsPackage(String p0) {
        return false;
    }
    public boolean canPostPromotedNotifications() {
        return false;
    }
    public boolean canUseFullScreenIntent() {
        return true;
    }
    public void cancel(int p0) {
        cancel(null, p0);
    }
    public void cancel(String p0, int p1) {
        Record r = remove(p0, p1);
        if (r != null) {
            // After a send in progress, so the close is the last word.
            synchronized (r) {
                if (!droiduin.app.Permissions.isPrivate(mContext,
                        droiduin.app.Permissions.NOTIFICATIONS)) {
                    nCancel(r.key);
                }
            }
        }
    }
    public void cancelAll() {
        java.util.List<Record> records;
        synchronized (this) {
            records = new java.util.ArrayList<>(mRecords.values());
        }
        for (Record r : records) {
            cancel(r.tag, r.id);
        }
    }
    public void cancelAsPackage(String p0, String p1, int p2) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#cancelAsPackage(java.lang.String,java.lang.String,int)");
    }
    public synchronized void createNotificationChannel(android.app.NotificationChannel p0) {
        NotificationChannel existing = mChannels.get(p0.getId());
        if (existing == null) {
            mChannels.put(p0.getId(), p0);
            return;
        }
        // As on Android: an existing channel takes the new name, description and a lower
        // importance; a group only if it had none.
        existing.setName(p0.getName());
        existing.setDescription(p0.getDescription());
        if (p0.getImportance() < existing.getImportance()) {
            existing.setImportance(p0.getImportance());
        }
        if (existing.getGroup() == null) {
            existing.setGroup(p0.getGroup());
        }
    }
    public synchronized void createNotificationChannelGroup(android.app.NotificationChannelGroup p0) {
        mGroups.put(p0.getId(), p0);
    }
    public void createNotificationChannelGroups(java.util.List<android.app.NotificationChannelGroup> p0) {
        for (NotificationChannelGroup g : p0) {
            createNotificationChannelGroup(g);
        }
    }
    public void createNotificationChannels(java.util.List<android.app.NotificationChannel> p0) {
        for (NotificationChannel c : p0) {
            createNotificationChannel(c);
        }
    }
    public void deleteNotificationChannel(String p0) {
        java.util.List<Record> posted = new java.util.ArrayList<>();
        synchronized (this) {
            if (mChannels.remove(p0) == null) {
                return;
            }
            for (Record r : mRecords.values()) {
                if (p0.equals(r.n.getChannelId())) {
                    posted.add(r);
                }
            }
        }
        for (Record r : posted) {
            cancel(r.tag, r.id);
        }
    }
    public void deleteNotificationChannelGroup(String p0) {
        java.util.List<String> channels = new java.util.ArrayList<>();
        synchronized (this) {
            mGroups.remove(p0);
            for (NotificationChannel c : mChannels.values()) {
                if (p0.equals(c.getGroup())) {
                    channels.add(c.getId());
                }
            }
        }
        for (String id : channels) {
            deleteNotificationChannel(id);
        }
    }
    public synchronized android.service.notification.StatusBarNotification[] getActiveNotifications() {
        String pkg = mContext.getPackageName();
        int uid = mContext.getApplicationInfo().uid;
        java.util.List<android.service.notification.StatusBarNotification> active =
                new java.util.ArrayList<>();
        for (Record r : mRecords.values()) {
            active.add(new android.service.notification.StatusBarNotification(pkg, pkg, r.id, r.tag,
                    uid, 0, 0, r.n.clone(), null, r.postTime));
        }
        return active.toArray(new android.service.notification.StatusBarNotification[0]);
    }
    public android.app.AutomaticZenRule getAutomaticZenRule(String p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#getAutomaticZenRule(java.lang.String)");
    }
    public int getAutomaticZenRuleState(String p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#getAutomaticZenRuleState(java.lang.String)");
    }
    public java.util.Map<java.lang.String, android.app.AutomaticZenRule> getAutomaticZenRules() {
        return new java.util.HashMap<>();
    }
    public int getBubblePreference() {
        return BUBBLE_PREFERENCE_NONE;
    }
    public android.app.NotificationManager.Policy getConsolidatedNotificationPolicy() {
        throw new droiduin.NotImplemented("android.app.NotificationManager#getConsolidatedNotificationPolicy()");
    }
    public final int getCurrentInterruptionFilter() {
        return INTERRUPTION_FILTER_ALL;
    }
    public int getImportance() {
        return IMPORTANCE_UNSPECIFIED;
    }
    public synchronized android.app.NotificationChannel getNotificationChannel(String p0) {
        return mChannels.get(p0);
    }
    public synchronized android.app.NotificationChannel getNotificationChannel(String p0, String p1) {
        for (NotificationChannel c : mChannels.values()) {
            if (p0.equals(c.getParentChannelId()) && p1 != null && p1.equals(c.getConversationId())) {
                return c;
            }
        }
        return mChannels.get(p0);
    }
    public synchronized android.app.NotificationChannelGroup getNotificationChannelGroup(String p0) {
        NotificationChannelGroup g = mGroups.get(p0);
        if (g == null) {
            return null;
        }
        java.util.List<NotificationChannel> channels = new java.util.ArrayList<>();
        for (NotificationChannel c : mChannels.values()) {
            if (p0.equals(c.getGroup())) {
                channels.add(c);
            }
        }
        return g.withChannels(channels);
    }
    public synchronized java.util.List<android.app.NotificationChannelGroup> getNotificationChannelGroups() {
        java.util.List<NotificationChannelGroup> groups = new java.util.ArrayList<>();
        for (String id : mGroups.keySet()) {
            groups.add(getNotificationChannelGroup(id));
        }
        return groups;
    }
    public synchronized java.util.List<android.app.NotificationChannel> getNotificationChannels() {
        return new java.util.ArrayList<>(mChannels.values());
    }
    /** The package last allowed to post for this app ({@link #setNotificationDelegate}). */
    public String getNotificationDelegate() {
        return mDelegate;
    }
    public android.app.NotificationManager.Policy getNotificationPolicy() {
        throw new droiduin.NotImplemented("android.app.NotificationManager#getNotificationPolicy()");
    }
    public boolean isNotificationListenerAccessGranted(android.content.ComponentName p0) {
        return false;
    }
    public boolean isNotificationPolicyAccessGranted() {
        return false;
    }
    public boolean matchesCallFilter(android.net.Uri p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#matchesCallFilter(android.net.Uri)");
    }
    public void notify(int p0, android.app.Notification p1) {
        notify(null, p0, p1);
    }
    public void notify(String p0, int p1, android.app.Notification p2) {
        if (p2.getSmallIcon() == null && p2.icon == 0) {
            throw new IllegalArgumentException("Invalid notification (no valid small icon): " + p2);
        }
        if (!areNotificationsEnabled()) {
            android.util.Log.i(TAG, "Notification " + recordKey(p0, p1)
                    + " dropped: notifications are not allowed");
            return;
        }
        Notification n = p2.clone();
        Record r;
        boolean silent;
        int skipped;
        synchronized (this) {
            String k = recordKey(p0, p1);
            r = mRecords.get(k);
            if (r == null) {
                r = new Record(p0, p1, mNextKey++);
                mRecords.put(k, r);
            }
            r.n = n;
            r.postTime = System.currentTimeMillis();
            r.invoked = false;
            if (r.timeout != null) {
                mHandler.removeCallbacks(r.timeout);
                r.timeout = null;
            }
            if (n.getTimeoutAfter() > 0) {
                r.timeout = () -> cancel(p0, p1);
                mHandler.postDelayed(r.timeout, n.getTimeoutAfter());
            }
            long now = android.os.SystemClock.uptimeMillis();
            boolean alerts = r.shown == null || changesContent(r.shown, n);
            long at = now;
            if (r.shown != null) {
                // As on Android, only updates are held to the app's rate.
                at = Math.max(alerts ? now : r.shownAt + MIN_UPDATE_INTERVAL_MS, nextSendSlot());
            }
            if (at > now) {
                defer(r, alerts, at);
                return;
            }
            if (r.pending != null) {
                mHandler.removeCallbacks(r.pending);
                r.pending = null;
            }
            silent = !alerts || r.shown != null
                    && (n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0;
            skipped = r.skipped;
            markSent(r, n, now);
        }
        send(r, n, silent, skipped);
    }
    public void notifyAsPackage(String p0, String p1, int p2, android.app.Notification p3) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#notifyAsPackage(java.lang.String,java.lang.String,int,android.app.Notification)");
    }
    public boolean removeAutomaticZenRule(String p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#removeAutomaticZenRule(java.lang.String)");
    }
    public void setAutomaticZenRuleState(String p0, android.service.notification.Condition p1) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#setAutomaticZenRuleState(java.lang.String,android.service.notification.Condition)");
    }
    public final void setInterruptionFilter(int p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#setInterruptionFilter(int)");
    }
    /**
     * Records the package allowed to post for this app, null to revoke. No other app's process
     * posts here, so the delegate is remembered for {@link #getNotificationDelegate} only.
     */
    public void setNotificationDelegate(String p0) {
        mDelegate = p0;
    }
    public void setNotificationPolicy(android.app.NotificationManager.Policy p0) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#setNotificationPolicy(android.app.NotificationManager.Policy)");
    }
    public boolean shouldHideSilentStatusBarIcons() {
        return false;
    }
    public boolean updateAutomaticZenRule(String p0, android.app.AutomaticZenRule p1) {
        throw new droiduin.NotImplemented("android.app.NotificationManager#updateAutomaticZenRule(java.lang.String,android.app.AutomaticZenRule)");
    }
    public static class Policy implements android.os.Parcelable {
        public static final int CONVERSATION_SENDERS_ANYONE = 1;
        public static final int CONVERSATION_SENDERS_IMPORTANT = 2;
        public static final int CONVERSATION_SENDERS_NONE = 3;
        public static final android.os.Parcelable.Creator<android.app.NotificationManager.Policy> CREATOR = null;
        public static final int PRIORITY_CATEGORY_ALARMS = 32;
        public static final int PRIORITY_CATEGORY_CALLS = 8;
        public static final int PRIORITY_CATEGORY_CONVERSATIONS = 256;
        public static final int PRIORITY_CATEGORY_EVENTS = 2;
        public static final int PRIORITY_CATEGORY_MEDIA = 64;
        public static final int PRIORITY_CATEGORY_MESSAGES = 4;
        public static final int PRIORITY_CATEGORY_REMINDERS = 1;
        public static final int PRIORITY_CATEGORY_REPEAT_CALLERS = 16;
        public static final int PRIORITY_CATEGORY_SYSTEM = 128;
        public static final int PRIORITY_SENDERS_ANY = 0;
        public static final int PRIORITY_SENDERS_CONTACTS = 1;
        public static final int PRIORITY_SENDERS_STARRED = 2;
        public static final int SUPPRESSED_EFFECT_AMBIENT = 128;
        public static final int SUPPRESSED_EFFECT_BADGE = 64;
        public static final int SUPPRESSED_EFFECT_FULL_SCREEN_INTENT = 4;
        public static final int SUPPRESSED_EFFECT_LIGHTS = 8;
        public static final int SUPPRESSED_EFFECT_NOTIFICATION_LIST = 256;
        public static final int SUPPRESSED_EFFECT_PEEK = 16;
        @Deprecated public static final int SUPPRESSED_EFFECT_SCREEN_OFF = 1;
        @Deprecated public static final int SUPPRESSED_EFFECT_SCREEN_ON = 2;
        public static final int SUPPRESSED_EFFECT_STATUS_BAR = 32;
        public final int priorityCallSenders;
        public final int priorityCategories;
        public final int priorityConversationSenders;
        public final int priorityMessageSenders;
        public final int suppressedVisualEffects;
        public Policy(int p0, int p1, int p2) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#<init>(int,int,int)");
        }
        public Policy(int p0, int p1, int p2, int p3) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#<init>(int,int,int,int)");
        }
        public Policy(int p0, int p1, int p2, int p3, int p4) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#<init>(int,int,int,int,int)");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#describeContents()");
        }
        public static String priorityCategoriesToString(int p0) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#priorityCategoriesToString(int)");
        }
        public static String prioritySendersToString(int p0) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#prioritySendersToString(int)");
        }
        public static String suppressedEffectsToString(int p0) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#suppressedEffectsToString(int)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.NotificationManager.Policy#writeToParcel(android.os.Parcel,int)");
        }
    }
}
