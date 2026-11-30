package android.app;

/**
 * A framework (deprecated) Fragment, managed by {@link FragmentManagerImpl}: it gets
 * attach/create/start/resume callbacks and the reverse as its Activity moves. One added to a
 * container gets a view ({@link #onCreateView}) put into the container before
 * {@link #onActivityCreated}, and removed after {@link #onDestroyView}; one without a
 * container gets an unattached view. Activities it starts for a result report back to its
 * {@link #onActivityResult} through its Activity. Menus, transitions, child managers and state
 * saving are not implemented.
 */
@Deprecated public class Fragment implements android.content.ComponentCallbacks2, android.view.View.OnCreateContextMenuListener {
    @Deprecated public Fragment() {
    }
    @Deprecated public void dump(String p0, java.io.FileDescriptor p1, java.io.PrintWriter p2, String[] p3) {
        p2.print(p0);
        p2.print("mFragmentId=#");
        p2.print(Integer.toHexString(mContainerId));
        p2.print(" mTag=");
        p2.println(mTag);
        p2.print(p0);
        p2.print("mState=");
        p2.print(mState);
        p2.print(" mRemoving=");
        p2.print(mRemoving);
        p2.print(" mUserVisibleHint=");
        p2.println(mUserVisibleHint);
        if (mTarget != null) {
            p2.print(p0);
            p2.print("mTarget=");
            p2.print(mTarget);
            p2.print(" mTargetRequestCode=");
            p2.println(mTargetRequestCode);
        }
        if (mView != null) {
            p2.print(p0);
            p2.print("mView=");
            p2.println(mView);
        }
    }
    @Deprecated public final boolean equals(Object p0) {
        return super.equals(p0);
    }
    @Deprecated public final android.app.Activity getActivity() {
        return mActivity;
    }
    @Deprecated public boolean getAllowEnterTransitionOverlap() {
        throw new droiduin.NotImplemented("android.app.Fragment#getAllowEnterTransitionOverlap()");
    }
    @Deprecated public boolean getAllowReturnTransitionOverlap() {
        throw new droiduin.NotImplemented("android.app.Fragment#getAllowReturnTransitionOverlap()");
    }
    @Deprecated public final android.os.Bundle getArguments() {
        return mArguments;
    }
    @Deprecated public final android.app.FragmentManager getChildFragmentManager() {
        throw new droiduin.NotImplemented("android.app.Fragment#getChildFragmentManager()");
    }
    @Deprecated public android.content.Context getContext() {
        return mActivity;
    }
    @Deprecated public android.transition.Transition getEnterTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#getEnterTransition()");
    }
    @Deprecated public android.transition.Transition getExitTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#getExitTransition()");
    }
    @Deprecated public final android.app.FragmentManager getFragmentManager() {
        return mFragmentManager;
    }
    @Deprecated public final Object getHost() {
        return mActivity;
    }
    /** The container's id; 0 for a headless fragment. */
    @Deprecated public final int getId() {
        return mContainerId;
    }
    @Deprecated public final android.view.LayoutInflater getLayoutInflater() {
        if (mLayoutInflater == null) {
            mLayoutInflater = onGetLayoutInflater(null);
        }
        return mLayoutInflater;
    }
    @Deprecated public android.app.LoaderManager getLoaderManager() {
        throw new droiduin.NotImplemented("android.app.Fragment#getLoaderManager()");
    }
    @Deprecated public final android.app.Fragment getParentFragment() {
        return null;
    }
    @Deprecated public android.transition.Transition getReenterTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#getReenterTransition()");
    }
    @Deprecated public final android.content.res.Resources getResources() {
        if (mActivity == null) {
            throw new IllegalStateException("Fragment " + this + " not attached to Activity");
        }
        return mActivity.getResources();
    }
    @Deprecated public final boolean getRetainInstance() {
        return false;
    }
    @Deprecated public android.transition.Transition getReturnTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#getReturnTransition()");
    }
    @Deprecated public android.transition.Transition getSharedElementEnterTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#getSharedElementEnterTransition()");
    }
    @Deprecated public android.transition.Transition getSharedElementReturnTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#getSharedElementReturnTransition()");
    }
    @Deprecated public final String getString(int p0) {
        return getResources().getString(p0);
    }
    @Deprecated public final String getString(int p0, java.lang.Object... p1) {
        return getResources().getString(p0, p1);
    }
    @Deprecated public final String getTag() {
        return mTag;
    }
    @Deprecated public final android.app.Fragment getTargetFragment() {
        return mTarget;
    }
    @Deprecated public final int getTargetRequestCode() {
        return mTargetRequestCode;
    }
    @Deprecated public final CharSequence getText(int p0) {
        return getResources().getText(p0);
    }
    @Deprecated public boolean getUserVisibleHint() {
        return mUserVisibleHint;
    }
    @Deprecated public android.view.View getView() {
        return mView;
    }
    @Deprecated public final int hashCode() {
        return super.hashCode();
    }
    @Deprecated public static android.app.Fragment instantiate(android.content.Context p0, String p1) {
        return instantiate(p0, p1, null);
    }
    /** The class {@code p1}, from the context's class loader, made with its empty constructor. */
    @Deprecated public static android.app.Fragment instantiate(android.content.Context p0, String p1, android.os.Bundle p2) {
        final Class<?> c;
        try {
            c = p0.getClassLoader().loadClass(p1);
        } catch (ClassNotFoundException e) {
            throw new InstantiationException("Unable to instantiate fragment " + p1
                    + ": make sure class name exists", e);
        }
        if (!Fragment.class.isAssignableFrom(c)) {
            throw new InstantiationException("Trying to instantiate a class " + p1
                    + " that is not a Fragment", new ClassCastException());
        }
        final Fragment f;
        try {
            f = (Fragment) c.getConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new InstantiationException("Unable to instantiate fragment " + p1
                    + ": make sure class name exists, is public, and has an empty constructor"
                    + " that is public", e);
        }
        if (p2 != null) {
            p2.setClassLoader(c.getClassLoader());
            f.setArguments(p2);
        }
        return f;
    }
    @Deprecated public final boolean isAdded() {
        return mActivity != null;
    }
    @Deprecated public final boolean isDetached() {
        return false;
    }
    @Deprecated public final boolean isHidden() {
        return mHidden;
    }
    @Deprecated public final boolean isInLayout() {
        return false;
    }
    @Deprecated public final boolean isRemoving() {
        return mRemoving;
    }
    @Deprecated public final boolean isResumed() {
        return mState >= FragmentManagerImpl.RESUMED;
    }
    @Deprecated public final boolean isStateSaved() {
        return false;
    }
    /** Added, with a view that is attached to its window and visible. */
    @Deprecated public final boolean isVisible() {
        return isAdded() && mView != null && mView.getWindowToken() != null
                && mView.getVisibility() == android.view.View.VISIBLE;
    }
    @Deprecated public void onActivityCreated(android.os.Bundle p0) {
        mCalled = true;
    }
    @Deprecated public void onActivityResult(int p0, int p1, android.content.Intent p2) {
    }
    @Deprecated public void onAttach(android.content.Context p0) {
        mCalled = true;
        if (p0 instanceof Activity a) {
            mCalled = false;
            onAttach(a);
        }
    }
    @Deprecated public void onAttach(android.app.Activity p0) {
        mCalled = true;
    }
    @Deprecated public void onAttachFragment(android.app.Fragment p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#onAttachFragment(android.app.Fragment)");
    }
    @Deprecated public void onConfigurationChanged(android.content.res.Configuration p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#onConfigurationChanged(android.content.res.Configuration)");
    }
    @Deprecated public boolean onContextItemSelected(android.view.MenuItem p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#onContextItemSelected(android.view.MenuItem)");
    }
    @Deprecated public void onCreate(android.os.Bundle p0) {
        mCalled = true;
    }
    @Deprecated public android.animation.Animator onCreateAnimator(int p0, boolean p1, int p2) {
        throw new droiduin.NotImplemented("android.app.Fragment#onCreateAnimator(int,boolean,int)");
    }
    @Deprecated public void onCreateContextMenu(android.view.ContextMenu p0, android.view.View p1, android.view.ContextMenu.ContextMenuInfo p2) {
        throw new droiduin.NotImplemented("android.app.Fragment#onCreateContextMenu(android.view.ContextMenu,android.view.View,android.view.ContextMenu.ContextMenuInfo)");
    }
    @Deprecated public void onCreateOptionsMenu(android.view.Menu p0, android.view.MenuInflater p1) {
    }
    @Deprecated public android.view.View onCreateView(android.view.LayoutInflater p0, android.view.ViewGroup p1, android.os.Bundle p2) {
        return null;
    }
    @Deprecated public void onDestroy() {
        mCalled = true;
    }
    @Deprecated public void onDestroyOptionsMenu() {
    }
    @Deprecated public void onDestroyView() {
        mCalled = true;
    }
    @Deprecated public void onDetach() {
        mCalled = true;
    }
    /** The Activity's inflater (AOSP clones it for the child manager, which is not here). */
    @Deprecated public android.view.LayoutInflater onGetLayoutInflater(android.os.Bundle p0) {
        if (mActivity == null) {
            throw new IllegalStateException("onGetLayoutInflater() cannot be executed until the"
                    + " Fragment is attached to the FragmentManager.");
        }
        return mActivity.getLayoutInflater();
    }
    @Deprecated public void onHiddenChanged(boolean p0) {
    }
    @Deprecated public void onInflate(android.util.AttributeSet p0, android.os.Bundle p1) {
        mCalled = true;
    }
    @Deprecated public void onInflate(android.content.Context p0, android.util.AttributeSet p1, android.os.Bundle p2) {
        // AOSP, without the transitions the <fragment> tag may name (transitions are ignored).
        onInflate(p1, p2);
        mCalled = true;
        if (mActivity != null) {
            mCalled = false;
            onInflate(mActivity, p1, p2);
        }
    }
    @Deprecated public void onInflate(android.app.Activity p0, android.util.AttributeSet p1, android.os.Bundle p2) {
        mCalled = true;
    }
    @Deprecated public void onLowMemory() {
        throw new droiduin.NotImplemented("android.app.Fragment#onLowMemory()");
    }
    @Deprecated public void onMultiWindowModeChanged(boolean p0, android.content.res.Configuration p1) {
        throw new droiduin.NotImplemented("android.app.Fragment#onMultiWindowModeChanged(boolean,android.content.res.Configuration)");
    }
    @Deprecated public void onMultiWindowModeChanged(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#onMultiWindowModeChanged(boolean)");
    }
    @Deprecated public boolean onOptionsItemSelected(android.view.MenuItem p0) {
        return false;
    }
    @Deprecated public void onOptionsMenuClosed(android.view.Menu p0) {
    }
    @Deprecated public void onPause() {
        mCalled = true;
    }
    @Deprecated public void onPictureInPictureModeChanged(boolean p0, android.content.res.Configuration p1) {
        throw new droiduin.NotImplemented("android.app.Fragment#onPictureInPictureModeChanged(boolean,android.content.res.Configuration)");
    }
    @Deprecated public void onPictureInPictureModeChanged(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#onPictureInPictureModeChanged(boolean)");
    }
    @Deprecated public void onPrepareOptionsMenu(android.view.Menu p0) {
    }
    @Deprecated public void onRequestPermissionsResult(int p0, String[] p1, int[] p2) {
        throw new droiduin.NotImplemented("android.app.Fragment#onRequestPermissionsResult(int,java.lang.String[],int[])");
    }
    @Deprecated public void onResume() {
        mCalled = true;
    }
    @Deprecated public void onSaveInstanceState(android.os.Bundle p0) {
    }
    @Deprecated public void onStart() {
        mCalled = true;
    }
    @Deprecated public void onStop() {
        mCalled = true;
    }
    @Deprecated public void onTrimMemory(int p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#onTrimMemory(int)");
    }
    @Deprecated public void onViewCreated(android.view.View p0, android.os.Bundle p1) {
    }
    @Deprecated public void onViewStateRestored(android.os.Bundle p0) {
        mCalled = true;
    }
    @Deprecated public void postponeEnterTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#postponeEnterTransition()");
    }
    @Deprecated public void registerForContextMenu(android.view.View p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#registerForContextMenu(android.view.View)");
    }
    @Deprecated public final void requestPermissions(String[] p0, int p1) {
        throw new droiduin.NotImplemented("android.app.Fragment#requestPermissions(java.lang.String[],int)");
    }
    @Deprecated public void setAllowEnterTransitionOverlap(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setAllowEnterTransitionOverlap(boolean)");
    }
    @Deprecated public void setAllowReturnTransitionOverlap(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setAllowReturnTransitionOverlap(boolean)");
    }
    @Deprecated public void setArguments(android.os.Bundle p0) {
        if (mActivity != null) {
            throw new IllegalStateException("Fragment already active");
        }
        mArguments = p0;
    }
    @Deprecated public void setEnterSharedElementCallback(android.app.SharedElementCallback p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setEnterSharedElementCallback(android.app.SharedElementCallback)");
    }
    @Deprecated public void setEnterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setEnterTransition(android.transition.Transition)");
    }
    @Deprecated public void setExitSharedElementCallback(android.app.SharedElementCallback p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setExitSharedElementCallback(android.app.SharedElementCallback)");
    }
    @Deprecated public void setExitTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setExitTransition(android.transition.Transition)");
    }
    /**
     * AOSP: the fragment adds items to the Activity's options menu (its option-menu callbacks
     * are called through the fragment manager); the menu is rebuilt when this changes.
     */
    @Deprecated public void setHasOptionsMenu(boolean p0) {
        if (mHasMenu != p0) {
            mHasMenu = p0;
            invalidateHostMenu();
        }
    }
    @Deprecated public void setInitialSavedState(android.app.Fragment.SavedState p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setInitialSavedState(android.app.Fragment.SavedState)");
    }
    @Deprecated public void setMenuVisibility(boolean p0) {
        if (mMenuVisible != p0) {
            mMenuVisible = p0;
            if (mHasMenu) {
                invalidateHostMenu();
            }
        }
    }

    private boolean mHasMenu;
    private boolean mMenuVisible = true;

    /** It contributes to the options menu now (AOSP: has a menu, visible, not hidden). */
    boolean hasVisibleMenu() {
        return mHasMenu && mMenuVisible && !isHidden();
    }

    private void invalidateHostMenu() {
        if (isAdded() && !isHidden()) {
            mActivity.invalidateOptionsMenu();
        }
    }
    @Deprecated public void setReenterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setReenterTransition(android.transition.Transition)");
    }
    @Deprecated public void setRetainInstance(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setRetainInstance(boolean)");
    }
    @Deprecated public void setReturnTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setReturnTransition(android.transition.Transition)");
    }
    @Deprecated public void setSharedElementEnterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setSharedElementEnterTransition(android.transition.Transition)");
    }
    @Deprecated public void setSharedElementReturnTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#setSharedElementReturnTransition(android.transition.Transition)");
    }
    @Deprecated public void setTargetFragment(android.app.Fragment p0, int p1) {
        FragmentManager mine = getFragmentManager();
        FragmentManager theirs = p0 != null ? p0.getFragmentManager() : null;
        if (mine != null && theirs != null && mine != theirs) {
            throw new IllegalArgumentException("Fragment " + p0
                    + " must share the same FragmentManager to be set as a target fragment");
        }
        for (Fragment check = p0; check != null; check = check.mTarget) {
            if (check == this) {
                throw new IllegalArgumentException("Setting " + p0 + " as the target of " + this
                        + " would create a target cycle");
            }
        }
        mTarget = p0;
        mTargetRequestCode = p1;
    }
    @Deprecated public void setUserVisibleHint(boolean p0) {
        mUserVisibleHint = p0;
    }
    @Deprecated public boolean shouldShowRequestPermissionRationale(String p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#shouldShowRequestPermissionRationale(java.lang.String)");
    }
    @Deprecated public void startActivity(android.content.Intent p0) {
        startActivity(p0, null);
    }
    @Deprecated public void startActivity(android.content.Intent p0, android.os.Bundle p1) {
        host().startActivityFromFragment(this, p0, -1, p1);
    }
    @Deprecated public void startActivityForResult(android.content.Intent p0, int p1) {
        startActivityForResult(p0, p1, null);
    }
    /** Through the Activity, which hands the result to {@link #onActivityResult} (AOSP). */
    @Deprecated public void startActivityForResult(android.content.Intent p0, int p1, android.os.Bundle p2) {
        host().startActivityFromFragment(this, p0, p1, p2);
    }
    @Deprecated public void startIntentSenderForResult(android.content.IntentSender p0, int p1, android.content.Intent p2, int p3, int p4, int p5, android.os.Bundle p6) throws android.content.IntentSender.SendIntentException {
        host().startIntentSenderFromFragment(this, p0, p1, p2, p3, p4);
    }

    /** The Activity this is attached to; as AOSP, starting from a detached fragment fails. */
    private Activity host() {
        if (mActivity == null) {
            throw new IllegalStateException("Fragment " + this + " not attached to Activity");
        }
        return mActivity;
    }
    @Deprecated public void startPostponedEnterTransition() {
        throw new droiduin.NotImplemented("android.app.Fragment#startPostponedEnterTransition()");
    }
    @Deprecated public void unregisterForContextMenu(android.view.View p0) {
        throw new droiduin.NotImplemented("android.app.Fragment#unregisterForContextMenu(android.view.View)");
    }

    private Activity mActivity;
    private FragmentManager mFragmentManager;
    private String mTag;
    private android.os.Bundle mArguments;
    private int mState = FragmentManagerImpl.INITIALIZING;
    private boolean mCalled;

    private int mContainerId;
    private android.view.View mView;
    private android.view.ViewGroup mContainer;
    private android.view.LayoutInflater mLayoutInflater;
    private boolean mRemoving;
    private boolean mHidden;
    /** Created by a {@code <fragment>} tag: its view belongs to the inflated layout. */
    private boolean mFromLayout;
    private Fragment mTarget;
    private int mTargetRequestCode;
    private boolean mUserVisibleHint = true;

    void attachTo(Activity activity, FragmentManager manager, String tag, int containerId) {
        mActivity = activity;
        mFragmentManager = manager;
        mTag = tag;
        mContainerId = containerId;
        mRemoving = false;
    }

    /**
     * Marks a fragment of a {@code <fragment>} tag: it creates its view once created, for the
     * inflater to place, instead of adding it to a container on the way to ACTIVITY_CREATED.
     */
    void setFromLayout() {
        mFromLayout = true;
    }

    boolean isFromLayout() {
        return mFromLayout;
    }

    /** Set while a remove or replace takes the fragment down. */
    void setRemoving() {
        mRemoving = true;
    }

    /**
     * The fragment's view from {@link #onCreateView}, added to its container if it has one
     * (AOSP: on the way to ACTIVITY_CREATED, so the Activity's content view exists). A
     * fragment without a container gets its view too and keeps it unattached, as a
     * DialogFragment's dialog content.
     */
    private void createView() {
        android.view.ViewGroup container = null;
        if (mContainerId != 0 && !mFromLayout) {
            container = mActivity.findViewById(mContainerId);
            if (container == null) {
                throw new IllegalArgumentException("No view found for id 0x"
                        + Integer.toHexString(mContainerId) + " for fragment " + this);
            }
        }
        mContainer = container;
        mView = onCreateView(getLayoutInflater(), container, null);
        if (mView != null) {
            if (mHidden) {
                mView.setVisibility(android.view.View.GONE);
            }
            if (container != null) {
                container.addView(mView);
            }
            onViewCreated(mView, null);
            ((FragmentManagerImpl) mFragmentManager).dispatchLifecycle(this,
                    FragmentManagerImpl.Event.VIEW_CREATED);
        }
    }

    /**
     * Hides or shows the fragment ({@code FragmentTransaction.hide}/{@code show}): its view
     * goes or comes back, then {@link #onHiddenChanged}, as AOSP's FragmentManager does
     * (without animations).
     */
    void setHidden(boolean hidden) {
        if (mHidden == hidden) {
            return;
        }
        mHidden = hidden;
        if (mView != null) {
            mView.setVisibility(hidden ? android.view.View.GONE : android.view.View.VISIBLE);
        }
        onHiddenChanged(hidden);
    }

    /** Takes the view down: {@link #onDestroyView}, then out of its container. */
    private void destroyView() {
        call("onDestroyView()", this::onDestroyView);
        ((FragmentManagerImpl) mFragmentManager).dispatchLifecycle(this,
                FragmentManagerImpl.Event.VIEW_DESTROYED);
        if (mView != null && mContainer != null) {
            mContainer.removeView(mView);
        }
        mView = null;
        mContainer = null;
        mLayoutInflater = null;
    }

    /** Runs the lifecycle callbacks between the current state and {@code state}. */
    void moveToState(int state) {
        FragmentManagerImpl fm = (FragmentManagerImpl) mFragmentManager;
        while (mState < state) {
            switch (++mState) {
                case FragmentManagerImpl.CREATED -> {
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.PRE_ATTACHED);
                    call("onAttach()", () -> onAttach((android.content.Context) mActivity));
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.ATTACHED);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.PRE_CREATED);
                    call("onCreate()", () -> onCreate(null));
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.CREATED);
                    if (mFromLayout) {
                        createView();
                    }
                }
                case FragmentManagerImpl.ACTIVITY_CREATED -> {
                    if (!mFromLayout || mView == null) {
                        createView();
                    }
                    call("onActivityCreated()", () -> onActivityCreated(null));
                    if (mView != null) {
                        call("onViewStateRestored()", () -> onViewStateRestored(null));
                    }
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.ACTIVITY_CREATED);
                }
                case FragmentManagerImpl.STARTED -> {
                    call("onStart()", this::onStart);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.STARTED);
                }
                case FragmentManagerImpl.RESUMED -> {
                    call("onResume()", this::onResume);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.RESUMED);
                }
                default -> { }
            }
        }
        while (mState > state) {
            switch (mState--) {
                case FragmentManagerImpl.RESUMED -> {
                    call("onPause()", this::onPause);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.PAUSED);
                }
                case FragmentManagerImpl.STARTED -> {
                    call("onStop()", this::onStop);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.STOPPED);
                }
                case FragmentManagerImpl.ACTIVITY_CREATED -> destroyView();
                case FragmentManagerImpl.CREATED -> {
                    call("onDestroy()", this::onDestroy);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.DESTROYED);
                    call("onDetach()", this::onDetach);
                    fm.dispatchLifecycle(this, FragmentManagerImpl.Event.DETACHED);
                    mActivity = null;
                    mFragmentManager = null;
                }
                default -> { }
            }
        }
    }

    private void call(String method, Runnable callback) {
        mCalled = false;
        callback.run();
        if (!mCalled) {
            throw new android.util.SuperNotCalledException("Fragment " + this
                    + " did not call through to super." + method);
        }
    }

    @Deprecated public static class InstantiationException extends android.util.AndroidRuntimeException {
        @Deprecated public InstantiationException(String p0, Exception p1) {
            super(p0, p1);
        }
    }
    @Deprecated public static class SavedState implements android.os.Parcelable {
        @Deprecated public static final android.os.Parcelable.ClassLoaderCreator<android.app.Fragment.SavedState> CREATOR = null;
        SavedState() {
        }
        @Deprecated public int describeContents() {
            throw new droiduin.NotImplemented("android.app.Fragment.SavedState#describeContents()");
        }
        @Deprecated public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.Fragment.SavedState#writeToParcel(android.os.Parcel,int)");
        }
    }
}
