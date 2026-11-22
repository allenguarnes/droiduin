package android.content;

import droiduin.display.Clipboard;

/**
 * The clipboard, bridged to the host's (the Wayland selection, {@link Clipboard}): a clip set
 * here is offered to other clients as text (and HTML when its first item has some), and a
 * selection another client sets is read back as a plain-text clip, once per change, when the
 * app asks for it. Our own selection is answered in-process. Listeners fire for our own
 * changes (on the calling thread) and for other clients' (on the main thread). Without a
 * display the clipboard is in-process only.
 */
public class ClipboardManager extends android.text.ClipboardManager {
    private static final Object sLock = new Object();
    /** The clip this process set last; null once another client took the selection over. */
    private static ClipData sPrimaryClip;
    /** This process set or cleared the clip since the host selection last changed. */
    private static boolean sOwner;
    /** The foreign selection, read once per change. */
    private static ClipData sHostClip;
    private static final java.util.ArrayList<OnPrimaryClipChangedListener> sListeners =
            new java.util.ArrayList<>();

    static {
        Clipboard.setListener(new Runnable() {
            @Override
            public void run() {
                synchronized (sLock) {
                    sPrimaryClip = null;
                    sOwner = false;
                    sHostClip = null;
                }
                notifyListeners();
            }
        });
    }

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
        synchronized (sLock) {
            sPrimaryClip = null;
            sOwner = true;
        }
        Clipboard.clear();
        notifyListeners();
    }
    public android.content.ClipData getPrimaryClip() {
        int state = hostState();
        if (state != Clipboard.TEXT) {
            synchronized (sLock) {
                return state == Clipboard.OTHER ? null : sPrimaryClip;
            }
        }
        synchronized (sLock) {
            if (sHostClip != null) {
                return sHostClip;
            }
        }
        // Outside the lock: the owner may take a while to answer.
        String text = Clipboard.readText();
        if (text == null) {
            return null;
        }
        ClipData clip = ClipData.newPlainText(null, text);
        synchronized (sLock) {
            if (sHostClip == null && !sOwner) {
                sHostClip = clip;
            }
        }
        return clip;
    }
    public android.content.ClipDescription getPrimaryClipDescription() {
        int state = hostState();
        if (state == Clipboard.TEXT) {
            return new ClipDescription(null, new String[] {ClipDescription.MIMETYPE_TEXT_PLAIN});
        }
        ClipData clip = state == Clipboard.OTHER ? null : ownClip();
        return clip != null ? clip.getDescription() : null;
    }
    @Deprecated public CharSequence getText() {
        ClipData clip = getPrimaryClip();
        return clip != null && clip.getItemCount() > 0
                ? clip.getItemAt(0).coerceToText(mContext) : null;
    }
    public boolean hasPrimaryClip() {
        int state = hostState();
        return state == Clipboard.TEXT || (state != Clipboard.OTHER && ownClip() != null);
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
        synchronized (sLock) {
            sPrimaryClip = p0;
            sOwner = true;
            sHostClip = null;
        }
        // Items as text, one per line (as a paste joins them); HTML from the first item.
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < p0.getItemCount(); i++) {
            if (i > 0) {
                text.append('\n');
            }
            text.append(p0.getItemAt(i).coerceToText(mContext));
        }
        String html = p0.getItemCount() > 0 ? p0.getItemAt(0).getHtmlText() : null;
        Clipboard.set(text.toString(), html);
        notifyListeners();
    }
    @Deprecated public void setText(CharSequence p0) {
        setPrimaryClip(ClipData.newPlainText(null, p0));
    }

    /**
     * The host selection's state, with our own recent set or clear taking precedence: the
     * compositor echoes it back only later (or never, without keyboard focus).
     */
    private static int hostState() {
        synchronized (sLock) {
            if (sOwner) {
                return Clipboard.OWN;
            }
        }
        int state = Clipboard.state();
        return state == Clipboard.HEADLESS || state == Clipboard.NONE ? Clipboard.OWN : state;
    }

    private static ClipData ownClip() {
        synchronized (sLock) {
            return sPrimaryClip;
        }
    }

    private static void notifyListeners() {
        Object[] listeners;
        synchronized (sListeners) {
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
