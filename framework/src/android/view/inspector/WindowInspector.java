package android.view.inspector;

/** The app's window root views, for inspection tools and libraries that walk every window. */
public final class WindowInspector {
    WindowInspector() {
    }
    /** The root view of every window of the process, bottom to top. */
    public static java.util.List<android.view.View> getGlobalWindowViews() {
        return android.view.WindowManagerGlobal.getInstance().getWindowViews();
    }
}
