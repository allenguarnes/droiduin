package droiduin.view;

/**
 * A window token ({@code View.getWindowToken}): a local identity object the window manager
 * matches sub-windows to their parent by. A {@link android.os.Binder}, so apps can pass it to
 * another process (Play services takes the activity's token), where it arrives as a proxy.
 */
final class WindowToken extends android.os.Binder {
}
