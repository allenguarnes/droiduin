package android.app;

import java.util.ArrayList;

/**
 * The Activity's framework {@link FragmentManager}, for headless fragments only: fragments
 * added by tag without a container (as Jetpack Lifecycle's {@code ReportFragment} is). They
 * follow the Activity's lifecycle state and are reported to lifecycle callbacks. Containers, the back stack, state saving and child
 * managers are not implemented.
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
        PRE_ATTACHED, ATTACHED, PRE_CREATED, CREATED, ACTIVITY_CREATED, STARTED, RESUMED, PAUSED,
        STOPPED, DESTROYED, DETACHED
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
            for (int i = 0; i < t.mAdds.size(); i++) {
                Fragment f = t.mAdds.get(i);
                f.attachTo(mActivity, this, t.mTags.get(i));
                mAdded.add(f);
                f.moveToState(mState);
            }
            for (Runnable r : t.mOnCommit) {
                r.run();
            }
        }
    }

    @Override
    public void addOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener p0) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#addOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener)");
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

    @Override
    public android.app.Fragment findFragmentById(int p0) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#findFragmentById(int)");
    }

    @Override
    public android.app.Fragment findFragmentByTag(String p0) {
        for (Transaction t : mPending) {
            int i = t.mTags.indexOf(p0);
            if (p0 != null && i >= 0) {
                return t.mAdds.get(i);
            }
        }
        for (int i = mAdded.size() - 1; i >= 0; i--) {
            if (p0 != null && p0.equals(mAdded.get(i).getTag())) {
                return mAdded.get(i);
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
        throw new droiduin.NotImplemented("android.app.FragmentManager#popBackStack()");
    }

    @Override
    public void popBackStack(String p0, int p1) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#popBackStack(java.lang.String,int)");
    }

    @Override
    public void popBackStack(int p0, int p1) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#popBackStack(int,int)");
    }

    @Override
    public boolean popBackStackImmediate() {
        throw new droiduin.NotImplemented("android.app.FragmentManager#popBackStackImmediate()");
    }

    @Override
    public boolean popBackStackImmediate(String p0, int p1) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#popBackStackImmediate(java.lang.String,int)");
    }

    @Override
    public boolean popBackStackImmediate(int p0, int p1) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#popBackStackImmediate(int,int)");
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
        throw new droiduin.NotImplemented("android.app.FragmentManager#removeOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener)");
    }

    @Override
    public android.app.Fragment.SavedState saveFragmentInstanceState(android.app.Fragment p0) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#saveFragmentInstanceState(android.app.Fragment)");
    }

    @Override
    public void unregisterFragmentLifecycleCallbacks(android.app.FragmentManager.FragmentLifecycleCallbacks p0) {
        mLifecycleCallbacks.remove(p0);
    }


    /** Adds of headless fragments; runs at the next loop turn or executePendingTransactions. */
    private final class Transaction extends FragmentTransaction {
        final ArrayList<Fragment> mAdds = new ArrayList<>();
        final ArrayList<String> mTags = new ArrayList<>();
        final ArrayList<Runnable> mOnCommit = new ArrayList<>();
        private boolean mCommitted;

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

        @Override
        public android.app.FragmentTransaction add(android.app.Fragment p0, String p1) {
            mAdds.add(p0);
            mTags.add(p1);
            return this;
        }

        @Override
        public android.app.FragmentTransaction add(int p0, android.app.Fragment p1) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#add(int,android.app.Fragment)");
        }

        @Override
        public android.app.FragmentTransaction add(int p0, android.app.Fragment p1, String p2) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#add(int,android.app.Fragment,java.lang.String)");
        }

        @Override
        public android.app.FragmentTransaction addSharedElement(android.view.View p0, String p1) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#addSharedElement(android.view.View,java.lang.String)");
        }

        @Override
        public android.app.FragmentTransaction addToBackStack(String p0) {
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
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#disallowAddToBackStack()");
        }

        @Override
        public android.app.FragmentTransaction hide(android.app.Fragment p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#hide(android.app.Fragment)");
        }

        @Override
        public boolean isAddToBackStackAllowed() {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#isAddToBackStackAllowed()");
        }

        @Override
        public boolean isEmpty() {
            return mAdds.isEmpty();
        }

        @Override
        public android.app.FragmentTransaction remove(android.app.Fragment p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#remove(android.app.Fragment)");
        }

        @Override
        public android.app.FragmentTransaction replace(int p0, android.app.Fragment p1) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#replace(int,android.app.Fragment)");
        }

        @Override
        public android.app.FragmentTransaction replace(int p0, android.app.Fragment p1, String p2) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#replace(int,android.app.Fragment,java.lang.String)");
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
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setTransition(int)");
        }

        @Override
        public android.app.FragmentTransaction setTransitionStyle(int p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#setTransitionStyle(int)");
        }

        @Override
        public android.app.FragmentTransaction show(android.app.Fragment p0) {
            throw new droiduin.NotImplemented("android.app.FragmentTransaction#show(android.app.Fragment)");
        }
    }
}
