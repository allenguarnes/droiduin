package android.content;

/**
 * The clipboard. ponytail: in-process (shared by the app's contexts, lost at exit); bridge it
 * to the Wayland data device in the display layer to copy between apps.
 */
public class ClipboardManager extends android.text.ClipboardManager {
    private static ClipData sPrimaryClip;
    private static final java.util.ArrayList<OnPrimaryClipChangedListener> sListeners =
            new java.util.ArrayList<>();

    private final Context mContext;

    /** The clipboard as {@code context}'s {@code getSystemService(CLIPBOARD_SERVICE)} returns it. */
    @droiduin.Internal
    public ClipboardManager(Context context) {
        mContext = context;
    }

    public void addPrimaryClipChangedListener(android.content.ClipboardManager.OnPrimaryClipChangedListener p0) {
        synchronized (sListeners) {
            sListeners.add(p0);
        }
    }
    public void clearPrimaryClip() {
        setClip(null);
    }
    public android.content.ClipData getPrimaryClip() {
        synchronized (sListeners) {
            return sPrimaryClip;
        }
    }
    public android.content.ClipDescription getPrimaryClipDescription() {
        ClipData clip = getPrimaryClip();
        return clip != null ? clip.getDescription() : null;
    }
    @Deprecated public CharSequence getText() {
        ClipData clip = getPrimaryClip();
        return clip != null && clip.getItemCount() > 0
                ? clip.getItemAt(0).coerceToText(mContext) : null;
    }
    public boolean hasPrimaryClip() {
        return getPrimaryClip() != null;
    }
    @Deprecated public boolean hasText() {
        ClipDescription d = getPrimaryClipDescription();
        return d != null && d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN);
    }
    public void removePrimaryClipChangedListener(android.content.ClipboardManager.OnPrimaryClipChangedListener p0) {
        synchronized (sListeners) {
            sListeners.remove(p0);
        }
    }
    public void setPrimaryClip(android.content.ClipData p0) {
        if (p0 == null) {
            throw new NullPointerException("clip is null");
        }
        p0.getDescription().setTimestamp(System.currentTimeMillis());
        setClip(p0);
    }
    @Deprecated public void setText(CharSequence p0) {
        setPrimaryClip(ClipData.newPlainText(null, p0));
    }

    private static void setClip(ClipData clip) {
        Object[] listeners;
        synchronized (sListeners) {
            sPrimaryClip = clip;
            listeners = sListeners.toArray();
        }
        for (Object l : listeners) {
            ((OnPrimaryClipChangedListener) l).onPrimaryClipChanged();
        }
    }

    public static interface OnPrimaryClipChangedListener {
        public void onPrimaryClipChanged();
    }
}
