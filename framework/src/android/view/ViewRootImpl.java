package android.view;

/**
 * The hidden AOSP class ({@code @hide}) at the top of every window's view hierarchy: the
 * parent of the window's root view (an Activity window's decor view). Apps walk a view's
 * parents and stop at {@code parent instanceof ViewRootImpl}, else cast the parent to
 * {@link View} (Instagram), so every Droiduin window root is one: {@code droiduin.view.ViewRoot}
 * extends this and does the work. Holds what AOSP has here and apps read: {@link #mView} and
 * {@link #getView()}. Not public API.
 */
@droiduin.Internal
public abstract class ViewRootImpl implements ViewParent {
    /** AOSP {@code mView}: the window's root view, whose parent this is. */
    protected final View mView;

    protected ViewRootImpl(View view) {
        mView = view;
    }

    /** AOSP {@code getView}: the window's root view. */
    public View getView() {
        return mView;
    }
}
