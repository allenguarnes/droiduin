package android.app;

@Deprecated /** The platform fragment manager; {@link FragmentManagerImpl} is the Activity's. */
public abstract class FragmentManager {
    @Deprecated public static final int POP_BACK_STACK_INCLUSIVE = 1;
    @Deprecated public FragmentManager() {
    }
    @Deprecated public abstract void addOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener p0);
    @Deprecated public abstract android.app.FragmentTransaction beginTransaction();
    @Deprecated public abstract void dump(String p0, java.io.FileDescriptor p1, java.io.PrintWriter p2, String[] p3);
    @Deprecated public static void enableDebugLogging(boolean p0) {
        throw new droiduin.NotImplemented("android.app.FragmentManager#enableDebugLogging(boolean)");
    }
    @Deprecated public abstract boolean executePendingTransactions();
    @Deprecated public abstract android.app.Fragment findFragmentById(int p0);
    @Deprecated public abstract android.app.Fragment findFragmentByTag(String p0);
    @Deprecated public abstract android.app.FragmentManager.BackStackEntry getBackStackEntryAt(int p0);
    @Deprecated public abstract int getBackStackEntryCount();
    @Deprecated public abstract android.app.Fragment getFragment(android.os.Bundle p0, String p1);
    @Deprecated public abstract java.util.List<android.app.Fragment> getFragments();
    @Deprecated public abstract android.app.Fragment getPrimaryNavigationFragment();
    @Deprecated public void invalidateOptionsMenu() {
        throw new droiduin.NotImplemented("android.app.FragmentManager#invalidateOptionsMenu()");
    }
    @Deprecated public abstract boolean isDestroyed();
    @Deprecated public abstract boolean isStateSaved();
    @Deprecated public abstract void popBackStack();
    @Deprecated public abstract void popBackStack(String p0, int p1);
    @Deprecated public abstract void popBackStack(int p0, int p1);
    @Deprecated public abstract boolean popBackStackImmediate();
    @Deprecated public abstract boolean popBackStackImmediate(String p0, int p1);
    @Deprecated public abstract boolean popBackStackImmediate(int p0, int p1);
    @Deprecated public abstract void putFragment(android.os.Bundle p0, String p1, android.app.Fragment p2);
    @Deprecated public abstract void registerFragmentLifecycleCallbacks(android.app.FragmentManager.FragmentLifecycleCallbacks p0, boolean p1);
    @Deprecated public abstract void removeOnBackStackChangedListener(android.app.FragmentManager.OnBackStackChangedListener p0);
    @Deprecated public abstract android.app.Fragment.SavedState saveFragmentInstanceState(android.app.Fragment p0);
    @Deprecated public abstract void unregisterFragmentLifecycleCallbacks(android.app.FragmentManager.FragmentLifecycleCallbacks p0);
    @Deprecated public static interface BackStackEntry {
        @Deprecated public CharSequence getBreadCrumbShortTitle();
        @Deprecated public int getBreadCrumbShortTitleRes();
        @Deprecated public CharSequence getBreadCrumbTitle();
        @Deprecated public int getBreadCrumbTitleRes();
        @Deprecated public int getId();
        @Deprecated public String getName();
    }
    @Deprecated public abstract static class FragmentLifecycleCallbacks {
        @Deprecated public FragmentLifecycleCallbacks() {
        }
        @Deprecated public void onFragmentActivityCreated(android.app.FragmentManager p0, android.app.Fragment p1, android.os.Bundle p2) {
        }
        @Deprecated public void onFragmentAttached(android.app.FragmentManager p0, android.app.Fragment p1, android.content.Context p2) {
        }
        @Deprecated public void onFragmentCreated(android.app.FragmentManager p0, android.app.Fragment p1, android.os.Bundle p2) {
        }
        @Deprecated public void onFragmentDestroyed(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
        @Deprecated public void onFragmentDetached(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
        @Deprecated public void onFragmentPaused(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
        @Deprecated public void onFragmentPreAttached(android.app.FragmentManager p0, android.app.Fragment p1, android.content.Context p2) {
        }
        @Deprecated public void onFragmentPreCreated(android.app.FragmentManager p0, android.app.Fragment p1, android.os.Bundle p2) {
        }
        @Deprecated public void onFragmentResumed(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
        @Deprecated public void onFragmentSaveInstanceState(android.app.FragmentManager p0, android.app.Fragment p1, android.os.Bundle p2) {
        }
        @Deprecated public void onFragmentStarted(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
        @Deprecated public void onFragmentStopped(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
        @Deprecated public void onFragmentViewCreated(android.app.FragmentManager p0, android.app.Fragment p1, android.view.View p2, android.os.Bundle p3) {
        }
        @Deprecated public void onFragmentViewDestroyed(android.app.FragmentManager p0, android.app.Fragment p1) {
        }
    }
    @Deprecated public static interface OnBackStackChangedListener {
        @Deprecated public void onBackStackChanged();
    }
}
