package android.app;

/**
 * The status bar as an app sees it on the desktop: there is no Android status bar or quick
 * settings panel, so a quick settings tile can't be added (the result AOSP gives when the
 * status bar service is missing) and no note-taking app can be launched to capture content.
 */
public class StatusBarManager {
    public static final int TILE_ADD_REQUEST_ERROR_APP_NOT_IN_FOREGROUND = 1004;
    public static final int TILE_ADD_REQUEST_ERROR_BAD_COMPONENT = 1002;
    public static final int TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE = 1000;
    public static final int TILE_ADD_REQUEST_ERROR_NOT_CURRENT_USER = 1003;
    public static final int TILE_ADD_REQUEST_ERROR_NO_STATUS_BAR_SERVICE = 1005;
    public static final int TILE_ADD_REQUEST_ERROR_REQUEST_IN_PROGRESS = 1001;
    public static final int TILE_ADD_REQUEST_RESULT_TILE_ADDED = 2;
    public static final int TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED = 1;
    public static final int TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED = 0;

    private final String mPackageName;

    StatusBarManager() {
        this(null);
    }

    private StatusBarManager(String packageName) {
        mPackageName = packageName;
    }

    /** The {@code statusbar} service of a context of package {@code packageName}. */
    @droiduin.Internal
    public static StatusBarManager create(android.content.Context context) {
        return new StatusBarManager(context.getPackageName());
    }

    public boolean canLaunchCaptureContentActivityForNote(android.app.Activity p0) {
        java.util.Objects.requireNonNull(p0);
        return false;
    }

    public void requestAddTileService(android.content.ComponentName p0, CharSequence p1,
            android.graphics.drawable.Icon p2, java.util.concurrent.Executor p3,
            java.util.function.Consumer<java.lang.Integer> p4) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        java.util.Objects.requireNonNull(p2);
        java.util.Objects.requireNonNull(p3);
        java.util.Objects.requireNonNull(p4);
        // As AOSP: another package's tile is refused before the service is asked.
        int result = p0.getPackageName().equals(mPackageName)
                ? TILE_ADD_REQUEST_ERROR_NO_STATUS_BAR_SERVICE
                : TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE;
        p3.execute(() -> p4.accept(result));
    }
}
