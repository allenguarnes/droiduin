package android.app;

import java.util.ArrayList;

/**
 * The Activity's framework {@link FragmentManager}. Transactions add fragments (by tag
 * without a container, as Jetpack Lifecycle's {@code ReportFragment} is, or into a container
 * view), replace a container's fragments and remove fragments; they run at the next loop turn
 * or {@code executePendingTransactions}. Fragments follow the Activity's lifecycle state and
 * are reported to lifecycle callbacks; hide and show hide and show their views. The back
 * stack, attach/detach, animations, state saving and child managers are not implemented: the
 * back stack stays empty (popping it does nothing, its listeners never fire) and transitions
 * are ignored.
 */
final class FragmentManagerImpl extends FragmentManager {
    static final int INITIALIZING = 0;
    static final int CREATED = 1;
    static final int ACTIVITY_CREATED = 2;
    static final int STARTED = 3;
    static final int RESUMED = 4;

    private final Activity mActivity;
    private final ArrayList<Fragment> mAdded = new ArrayList<>();
    private final ArrayList<Transaction> mPending = new ArrayList<>();
    private final ArrayList<FragmentLifecycleCallbacks> mLifecycleCallbacks = new ArrayList<>();
    private int mState = INITIALIZING;
    private boolean mDestroyed;
    private boolean mExecutePosted;

    FragmentManagerImpl(Activity activity) {
        mActivity = activity;
    }

    /** Moves the manager and its fragments to {@code state}. */
    void dispatchState(int state) {
        mState = state;
        execPending();
        for (Fragment f : new ArrayList<>(mAdded)) {
            f.moveToState(state);
        }
    }

    /** A fragment lifecycle event, for {@link #dispatchLifecycle}. */
    enum Event {
        PRE_ATTACHED, ATTACHED, PRE_CREATED, CREATED, VIEW_CREATED, ACTIVITY_CREATED, STARTED,
        RESUMED, PAUSED, STOPPED, VIEW_DESTROYED, DESTROYED, DETACHED
    }

    /** Tells the registered lifecycle callbacks that {@code f} reached {@code event}. */
    @SuppressWarnings("deprecation")
    void dispatchLifecycle(Fragment f, Event event) {
        for (FragmentLifecycleCallbacks c : new ArrayList<>(mLifecycleCallbacks)) {
            switch (event) {
                case PRE_ATTACHED -> c.onFragmentPreAttached(this, f, mActivity);
                case ATTACHED -> c.onFragmentAttached(this, f, mActivity);
                case PRE_CREATED -> c.onFragmentPreCreated(this, f, null);
                case CREATED -> c.onFragmentCreated(this, f, null);
                case VIEW_CREATED -> c.onFragmentViewCreated(this, f, f.getView(), null);
                case VIEW_DESTROYED -> c.onFragmentViewDestroyed(this, f);
                case ACTIVITY_CREATED -> c.onFragmentActivityCreated(this, f, null);
                case STARTED -> c.onFragmentStarted(this, f);
                case RESUMED -> c.onFragmentResumed(this, f);
                case PAUSED -> c.onFragmentPaused(this, f);
                case STOPPED -> c.onFragmentStopped(this, f);
                case DESTROYED -> c.onFragmentDestroyed(this, f);
                case DETACHED -> c.onFragmentDetached(this, f);
            }
        }
    }

    void dispatchDestroy() {
        mDestroyed = true;
        dispatchState(INITIALIZING);
    }

    private void execPending() {
        while (!mPending.isEmpty()) {
            Transaction t = mPending.remove(0);
            for (Op op : t.mOps) {
                switch (op.cmd) {
                    case OP_ADD -> add(op);
                    case OP_REPLACE -> {
                        for (Fragment f : new ArrayList<>(mAdded)) {
                            if (f.getId() == op.containerId && f != op.fragment) {
                                remove(f);
                            }
                        }
                        if (!mAdded.contains(op.fragment)) {
                            add(op);
                        }
                    }
                    case OP_HIDE -> op.fragment.setHidden(true);
                    case OP_SHOW -> op.fragment.setHidden(false);
                    default -> remove(op.fragment);
                }
            }
            for (Runnable r : t.mOnCommit) {
                r.run();
            }
        }
    }

    private void add(Op op) {
        if (mAdded.contains(op.fragment)) {
            throw new IllegalStateException("Fragment already added: " + op.fragment);
        }
        op.fragment.attachTo(mActivity, this, op.tag, op.containerId);
        mAdded.add(op.fragment);
        op.fragment.moveToState(mState);
        if (op.fragment.hasVisibleMenu()) {
            mActivity.invalidateOptionsMenu();
        }
    }

    /** Takes {@code f} down to detached (AOSP, without the back stack keeping it created). */
    private void remove(Fragment f) {
        if (!mAdded.remove(f)) {
            return;
        }
        f.setRemoving();
        f.moveToState(INITIALIZING);
        if (f.hasVisibleMenu()) {
            mActivity.invalidateOptionsMenu();
        }
    }

    /** The {@code Fragment} styleable's name, id and tag ({@code <fragment>} attributes). */
    private static droiduin.view.PrivateRes.Styleable sFragmentAttrs;

    /**
     * Inflates a {@code <fragment>} tag (AOSP FragmentManagerImpl.onCreateView): instantiates
     * the named fragment, adds it with the tag's id (or the parent's) and tag, and returns its
     * view, created as soon as the fragment is. A fragment of that id or tag that is already
     * added (as after a configuration change) is reused. Null for any other tag.
     */
    android.view.View onCreateView(android.view.View parent, String name,
            android.content.Context context, android.util.AttributeSet attrs) {
        if (!"fragment".equals(name)) {
            return null;
        }
        if (sFragmentAttrs == null) {
            sFragmentAttrs = droiduin.view.PrivateRes.styleable(
                    android.content.res.Resources.getSystem(), "name", "id", "tag");
        }
        String fname = attrs.getAttributeValue(null, "class");
        android.content.res.TypedArray a = context.obtainStyledAttributes(attrs,
                sFragmentAttrs.ids);
        if (fname == null) {
            fname = a.getString(sFragmentAttrs.index("name"));
        }
        int id = a.getResourceId(sFragmentAttrs.index("id"), android.view.View.NO_ID);
        String tag = a.getString(sFragmentAttrs.index("tag"));
        a.recycle();
        int containerId = parent != null ? parent.getId() : 0;
        if (containerId == android.view.View.NO_ID && id == android.view.View.NO_ID
                && tag == null) {
            throw new IllegalArgumentException(attrs.getPositionDescription()
                    + ": Must specify unique android:id, android:tag, or have a parent with"
                    + " an id for " + fname);
        }
        Fragment fragment = id != android.view.View.NO_ID ? findFragmentById(id) : null;
        if (fragment == null && tag != null) {
            fragment = findFragmentByTag(tag);
        }
        if (fragment == null && containerId != android.view.View.NO_ID) {
            fragment = findFragmentById(containerId);
        }
        if (fragment == null) {
            fragment = Fragment.instantiate(context, fname, null);
            fragment.setFromLayout();
            fragment.attachTo(mActivity, this, tag, id != 0 ? id : containerId);
            fragment.onInflate(context, attrs, null);
            mAdded.add(fragment);
            // AOSP: at least CREATED, so the fragment has its view to return.
            fragment.moveToState(Math.max(mState, CREATED));
            if (fragment.hasVisibleMenu()) {
                mActivity.invalidateOptionsMenu();
            }
        } else if (fragment.getView() != null && fragment.getView().getParent() != null) {
            throw new IllegalArgumentException(attrs.getPositionDescription()
                    + ": Duplicate id 0x" + Integer.toHexString(id) + ", tag " + tag
                    + ", or parent id 0x" + Integer.toHexString(containerId)
                    + " with another fragment for " + fname);
        } else {
            fragment.setFromLayout();
            fragment.onInflate(context, attrs, null);
            fragment.moveToState(Math.max(mState, CREATED));
        }
        android.view.View view = fragment.getView();
        if (view == null) {
            throw new IllegalStateException("Fragment " + fname + " did not create a view.");
        }
        if (id != 0) {
            view.setId(id);
        }
        if (view.getTag() == null) {
            view.setTag(tag);
        }
        return view;
    }

    // Options menu items of added fragments (AOSP FragmentManagerImpl's dispatch*OptionsMenu).

    /** Lets fragments with a visible menu add their items; whether any did. */
    boolean dispatchCreateOptionsMenu(android.view.Menu menu, android.view.MenuInflater inflater) {
        boolean show = false;
        for (Fragment f : new ArrayList<>(mAdded)) {
            if (f.hasVisibleMenu()) {
                show = true;
                f.onCreateOptionsMenu(menu, inflater);
            }
        }
        return show;
    }

    boolean dispatchPrepareOptionsMenu(android.view.Menu menu) {
        boolean show = false;
        for (Fragment f : new ArrayList<>(mAdded)) {
            if (f.hasVisibleMenu()) {
                show = true;
                f.onPrepareOptionsMenu(menu);
            }
        }
        return show;
    }

    /** The first fragment that handles {@code item}. */
    boolean dispatchOptionsItemSelected(android.view.MenuItem item) {
        for (Fragment f : new ArrayList<>(mAdded)) {
            if (f.hasVisibleMenu() && f.onOptionsItemSelected(item)) {
                return true;
            }
        }
        return false;
    }

    void dispatchOptionsMenuClosed(android.view.Menu menu) {
        for (Fragment f : new ArrayList<>(mAdded)) {
            if (f.hasVisibleMenu()) {
                f.onOptionsMenuClosed(menu);
            }
        }
    }

    @Override
    public void addOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener p0) {
        // The back stack never changes, so its listeners are never called.
    }

    @Override
    public android.app.FragmentTransaction beginTransaction() {
        return new Transaction();
    }

    @Override
    public void dump(String p0, java.io.FileDescriptor p1, java.io.PrintWriter p2, String[] p3) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#dump(java.lang.String,java.io.FileDescriptor,java.io.PrintWriter,java.lang.String[])");
    }

    @Override
    public boolean executePendingTransactions() {
        boolean any = !mPending.isEmpty();
        execPending();
        return any;
    }

    /** The last added fragment in container {@code p0}, then pending adds (AOSP order). */
    @Override
    public android.app.Fragment findFragmentById(int p0) {
        for (int i = mAdded.size() - 1; i >= 0; i--) {
            if (mAdded.get(i).getId() == p0) {
                return mAdded.get(i);
            }
        }
        for (Transaction t : mPending) {
            for (Op op : t.mOps) {
                if (op.cmd != OP_REMOVE && op.containerId == p0) {
                    return op.fragment;
                }
            }
        }
        return null;
    }

    @Override
    public android.app.Fragment findFragmentByTag(String p0) {
        if (p0 == null) {
            return null;
        }
        for (int i = mAdded.size() - 1; i >= 0; i--) {
            if (p0.equals(mAdded.get(i).getTag())) {
                return mAdded.get(i);
            }
        }
        for (Transaction t : mPending) {
            for (Op op : t.mOps) {
                if (op.cmd != OP_REMOVE && p0.equals(op.tag)) {
                    return op.fragment;
                }
            }
        }
        return null;
    }

    @Override
    public android.app.FragmentManager.BackStackEntry getBackStackEntryAt(int p0) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#getBackStackEntryAt(int)");
    }

    @Override
    public int getBackStackEntryCount() {
        return 0;
    }

    @Override
    public android.app.Fragment getFragment(android.os.Bundle p0, String p1) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#getFragment(android.os.Bundle,java.lang.String)");
    }

    @Override
    public java.util.List<android.app.Fragment> getFragments() {
        return new ArrayList<>(mAdded);
    }

    @Override
    public android.app.Fragment getPrimaryNavigationFragment() {
        throw new droiduin.NotImplemented("android.app.FragmentManager#getPrimaryNavigationFragment()");
    }

    @Override
    public boolean isDestroyed() {
        return mDestroyed;
    }

    @Override
    public boolean isStateSaved() {
        return false;
    }

    @Override
    public void popBackStack() {
        // The back stack is always empty.
    }

    @Override
    public void popBackStack(String p0, int p1) {
        // The back stack is always empty.
    }

    @Override
    public void popBackStack(int p0, int p1) {
        // The back stack is always empty.
    }

    @Override
    public boolean popBackStackImmediate() {
        // The back stack is always empty.
        return false;
    }

    @Override
    public boolean popBackStackImmediate(String p0, int p1) {
        // The back stack is always empty.
        return false;
    }

    @Override
    public boolean popBackStackImmediate(int p0, int p1) {
        // The back stack is always empty.
        return false;
    }

    @Override
    public void putFragment(android.os.Bundle p0, String p1, android.app.Fragment p2) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#putFragment(android.os.Bundle,java.lang.String,android.app.Fragment)");
    }

    @Override
    public void registerFragmentLifecycleCallbacks(android.app.FragmentManager.FragmentLifecycleCallbacks p0, boolean p1) {
        // No child managers, so recursive registrations see only these fragments.
        mLifecycleCallbacks.add(p0);
    }

    @Override
    public void removeOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener p0) {
        // Never called (see addOnBackStackChangedListener).
    }

    @Override
    public android.app.Fragment.SavedState saveFragmentInstanceState(android.app.Fragment p0) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#saveFragmentInstanceState(android.app.Fragment)");
    }

    @Override
    public void unregisterFragmentLifecycleCallbacks(android.app.FragmentManager.FragmentLifecycleCallbacks p0) {
        mLifecycleCallbacks.remove(p0);
    }


    private static final int OP_ADD = 1;
    private static final int OP_REPLACE = 2;
    private static final int OP_REMOVE = 3;
    private static final int OP_HIDE = 4;
    private static final int OP_SHOW = 5;

    /** One step of a transaction; {@code containerId} 0 for a headless fragment. */
    private record Op(int cmd, Fragment fragment, int containerId, String tag) {
    }

    /** Adds, replaces and removes; runs at the next loop turn or executePendingTransactions. */
    private final class Transaction extends FragmentTransaction {
        final ArrayList<Op> mOps = new ArrayList<>();
        final ArrayList<Runnable> mOnCommit = new ArrayList<>();
        private boolean mCommitted;
        private boolean mAddToBackStackAllowed = true;

        private int schedule() {
            if (mCommitted) {
                throw new IllegalStateException("commit already called");
            }
            mCommitted = true;
            mPending.add(this);
            if (!mExecutePosted) {
                mExecutePosted = true;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    mExecutePosted = false;
                    execPending();
                });
            }
            return -1;
        }

        /** AOSP's checks: a fragment keeps its tag and container once it has them. */
        private FragmentTransaction op(int cmd, int containerId, Fragment f, String tag) {
            if (tag != null && f.getTag() != null && !tag.equals(f.getTag())) {
                throw new IllegalStateException("Can't change tag of fragment " + f
                        + ": was " + f.getTag() + " now " + tag);
            }
            if (containerId == android.view.View.NO_ID) {
                throw new IllegalArgumentException("Can't add fragment " + f
                        + " with tag " + tag + " to container view with no id");
            }
            if (containerId != 0 && f.getId() != 0 && f.getId() != containerId) {
                throw new IllegalStateException("Can't change container ID of fragment " + f
                        + ": was " + f.getId() + " now " + containerId);
            }
            mOps.add(new Op(cmd, f, containerId, tag != null ? tag : f.getTag()));
            return this;
        }

        @Override
        public android.app.FragmentTransaction add(android.app.Fragment p0, String p1) {
            return op(OP_ADD, 0, p0, p1);
        }

        @Override
        public android.app.FragmentTransaction add(int p0, android.app.Fragment p1) {
            return op(OP_ADD, p0, p1, null);
        }

        @Override
        public android.app.FragmentTransaction add(int p0, android.app.Fragment p1, String p2) {
            return op(OP_ADD, p0, p1, p2);
        }

        @Override
        public android.app.FragmentTransaction addSharedElement(android.view.View p0, String p1) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#addSharedElement(android.view.View,java.lang.String)");
        }

        @Override
        public android.app.FragmentTransaction addToBackStack(String p0) {
            if (!mAddToBackStackAllowed) {
                throw new IllegalStateException(
                        "This FragmentTransaction is not allowed to be added to the back stack.");
            }
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#addToBackStack(java.lang.String)");
        }

        @Override
        public android.app.FragmentTransaction attach(android.app.Fragment p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#attach(android.app.Fragment)");
        }

        @Override
        public int commit() {
            return schedule();
        }

        @Override
        public int commitAllowingStateLoss() {
            return schedule();
        }

        @Override
        public void commitNow() {
            schedule();
            execPending();
        }

        @Override
        public void commitNowAllowingStateLoss() {
            commitNow();
        }

        @Override
        public android.app.FragmentTransaction detach(android.app.Fragment p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#detach(android.app.Fragment)");
        }

        @Override
        public android.app.FragmentTransaction disallowAddToBackStack() {
            mAddToBackStackAllowed = false;
            return this;
        }

        @Override
        public android.app.FragmentTransaction hide(android.app.Fragment p0) {
            mOps.add(new Op(OP_HIDE, p0, 0, null));
            return this;
        }

        @Override
        public boolean isAddToBackStackAllowed() {
            return mAddToBackStackAllowed;
        }

        @Override
        public boolean isEmpty() {
            return mOps.isEmpty();
        }

        @Override
        public android.app.FragmentTransaction remove(android.app.Fragment p0) {
            mOps.add(new Op(OP_REMOVE, p0, 0, null));
            return this;
        }

        @Override
        public android.app.FragmentTransaction replace(int p0, android.app.Fragment p1) {
            return replace(p0, p1, null);
        }

        @Override
        public android.app.FragmentTransaction replace(int p0, android.app.Fragment p1, String p2) {
            if (p0 == 0) {
                throw new IllegalArgumentException("Must use non-zero containerViewId");
            }
            return op(OP_REPLACE, p0, p1, p2);
        }

        @Override
        public android.app.FragmentTransaction runOnCommit(Runnable p0) {
            mOnCommit.add(p0);
            return this;
        }

        @Override
        public android.app.FragmentTransaction setBreadCrumbShortTitle(int p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setBreadCrumbShortTitle(int)");
        }

        @Override
        public android.app.FragmentTransaction setBreadCrumbShortTitle(CharSequence p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setBreadCrumbShortTitle(java.lang.CharSequence)");
        }

        @Override
        public android.app.FragmentTransaction setBreadCrumbTitle(int p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setBreadCrumbTitle(int)");
        }

        @Override
        public android.app.FragmentTransaction setBreadCrumbTitle(CharSequence p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setBreadCrumbTitle(java.lang.CharSequence)");
        }

        @Override
        public android.app.FragmentTransaction setCustomAnimations(int p0, int p1) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setCustomAnimations(int,int)");
        }

        @Override
        public android.app.FragmentTransaction setCustomAnimations(int p0, int p1, int p2, int p3) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setCustomAnimations(int,int,int,int)");
        }

        @Override
        public android.app.FragmentTransaction setPrimaryNavigationFragment(android.app.Fragment p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setPrimaryNavigationFragment(android.app.Fragment)");
        }

        @Override
        public android.app.FragmentTransaction setReorderingAllowed(boolean p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setReorderingAllowed(boolean)");
        }

        @Override
        public android.app.FragmentTransaction setTransition(int p0) {
            return this; // transitions are not played
        }

        @Override
        public android.app.FragmentTransaction setTransitionStyle(int p0) {
            return this; // transitions are not played
        }

        @Override
        public android.app.FragmentTransaction show(android.app.Fragment p0) {
            mOps.add(new Op(OP_SHOW, p0, 0, null));
            return this;
        }
    }
}
