package android.app;

/**
 * An activity: one focused thing the user can do. Its lifecycle is driven by
 * {@code droiduin.app.Launcher}. Each lifecycle method sets {@code mCalled}; an override
 * that does not call through to super fails with {@link android.util.SuperNotCalledException},
 * as on Android. Members without a body here throw {@link droiduin.NotImplemented}.
 */
public class Activity extends android.view.ContextThemeWrapper implements android.content.ComponentCallbacks2, android.view.KeyEvent.Callback, android.view.LayoutInflater.Factory2, android.view.View.OnCreateContextMenuListener, android.view.Window.Callback {
    public static final int DEFAULT_KEYS_DIALER = 1;
    public static final int DEFAULT_KEYS_DISABLE = 0;
    public static final int DEFAULT_KEYS_SEARCH_GLOBAL = 4;
    public static final int DEFAULT_KEYS_SEARCH_LOCAL = 3;
    public static final int DEFAULT_KEYS_SHORTCUT = 2;
    protected static final int[] FOCUSED_STATE_SET = null;
    public static final int FULLSCREEN_MODE_REQUEST_ENTER = 1;
    public static final int FULLSCREEN_MODE_REQUEST_EXIT = 0;
    public static final int OVERRIDE_TRANSITION_CLOSE = 1;
    public static final int OVERRIDE_TRANSITION_OPEN = 0;
    public static final int RESULT_CANCELED = 0;
    public static final int RESULT_FIRST_USER = 1;
    public static final int RESULT_OK = -1;
    public Activity() {
    }
    public void addContentView(android.view.View p0, android.view.ViewGroup.LayoutParams p1) {
        getWindow().addContentView(p0, p1);
    }
    public void clearOverrideActivityTransition(int overrideType) {
        mTransitionOverrides[checkOverrideType(overrideType)] = null;
    }
    public void closeContextMenu() {
        getWindow().closePanel(android.view.Window.FEATURE_CONTEXT_MENU);
    }
    public void closeOptionsMenu() {
        if (mActionBar == null || !mActionBar.closeOptionsMenu()) {
            mWindow.closePanel(android.view.Window.FEATURE_OPTIONS_PANEL);
        }
    }
    /**
     * A PendingIntent whose {@code send(code)} delivers {@link #onActivityResult} to this
     * Activity: {@code p0} as request code, the send's code as result code and {@code p1}
     * (with the send's fill-in) as data, as AOSP.
     */
    public android.app.PendingIntent createPendingResult(int p0, android.content.Intent p1, int p2) {
        return PendingIntent.getActivityResult(this, p0, p1, p2);
    }
    @Deprecated public final void dismissDialog(int id) {
        final ManagedDialog md = mManagedDialogs != null ? mManagedDialogs.get(id) : null;
        if (md == null) {
            throw new IllegalArgumentException("no dialog with id " + id + " was ever "
                    + "shown via Activity#showDialog");
        }
        md.mDialog.dismiss();
    }
    public final void dismissKeyboardShortcutsHelper() {
        if (mShortcutsHelper != null) {
            mShortcutsHelper.dismiss();
            mShortcutsHelper = null;
        }
    }
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent p0) {
        if (getWindow().superDispatchGenericMotionEvent(p0)) {
            return true;
        }
        return onGenericMotionEvent(p0);
    }
    public boolean dispatchKeyEvent(android.view.KeyEvent p0) {
        onUserInteraction();
        if (getWindow().superDispatchKeyEvent(p0)) {
            return true;
        }
        android.view.View decor = mWindow.peekDecorView();
        return p0.dispatch(this, decor != null ? decor.getKeyDispatcherState() : null, this);
    }
    public boolean dispatchKeyShortcutEvent(android.view.KeyEvent p0) {
        onUserInteraction();
        if (getWindow().superDispatchKeyShortcutEvent(p0)) {
            return true;
        }
        return onKeyShortcut(p0.getKeyCode(), p0);
    }
    public boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent p0) {
        // AOSP: the Activity's class, package, full-screen state and title.
        p0.setClassName(getClass().getName());
        p0.setPackageName(getPackageName());
        android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
        p0.setFullScreen(params.width == android.view.ViewGroup.LayoutParams.MATCH_PARENT
                && params.height == android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        CharSequence title = getTitle();
        if (!android.text.TextUtils.isEmpty(title)) {
            p0.getText().add(title);
        }
        return true;
    }
    public boolean dispatchTouchEvent(android.view.MotionEvent p0) {
        if (p0.getAction() == android.view.MotionEvent.ACTION_DOWN) {
            onUserInteraction();
        }
        if (getWindow().superDispatchTouchEvent(p0)) {
            return true;
        }
        return onTouchEvent(p0);
    }
    public boolean dispatchTrackballEvent(android.view.MotionEvent p0) {
        onUserInteraction();
        if (getWindow().superDispatchTrackballEvent(p0)) {
            return true;
        }
        return onTrackballEvent(p0);
    }
    /**
     * AOSP's state dump: lifecycle flags and configuration (not the framework fragments, whose
     * FragmentManager dump is not implemented).
     */
    public void dump(String p0, java.io.FileDescriptor p1, java.io.PrintWriter p2, String[] p3) {
        p2.print(p0);
        p2.print("Local Activity ");
        p2.print(Integer.toHexString(System.identityHashCode(this)));
        p2.println(" State:");
        String inner = p0 + "  ";
        p2.print(inner);
        p2.print("mResumed=");
        p2.print(mResumed);
        p2.print(" mStopped=");
        p2.print(mStarted ? "false" : "true");
        p2.print(" mFinished=");
        p2.println(mFinished);
        p2.print(inner);
        p2.print("mIsInMultiWindowMode=false mIsInPictureInPictureMode=false");
        p2.println();
        p2.print(inner);
        p2.print("mChangingConfigurations=");
        p2.println(mChangingConfigurations);
        p2.print(inner);
        p2.print("mCurrentConfig=");
        p2.println(getResources().getConfiguration());
    }
    /** Does nothing: see {@link #enterPictureInPictureMode(PictureInPictureParams)}. */
    @Deprecated public void enterPictureInPictureMode() {
    }
    /**
     * False, as AOSP answers on a device without {@code FEATURE_PICTURE_IN_PICTURE}: desktop
     * windows have no picture-in-picture mode (the window manager can tile or minimize them).
     */
    public boolean enterPictureInPictureMode(android.app.PictureInPictureParams p0) {
        return false;
    }
    public <T extends android.view.View> T findViewById(int p0) {
        return getWindow().findViewById(p0);
    }
    public void finish() {
        // One finish request per activity: the launcher tears it down once.
        if (mFinished) {
            return;
        }
        mFinished = true;
        // AOSP: an autofill session of this activity commits (or cancels) as it finishes.
        android.view.autofill.AutofillManager.get().onActivityFinishing(this);
        if (mFinishRequest != null) {
            mFinishRequest.run();
        }
    }
    public void finishActivity(int requestCode) {
        droiduin.app.ActivityTask.finishActivity(this, requestCode);
    }
    @Deprecated public void finishActivityFromChild(android.app.Activity p0, int p1) {
        throw new droiduin.NotImplemented("android.app.Activity#finishActivityFromChild(android.app.Activity,int)");
    }
    public void finishAffinity() {
        if (mCallingActivity != null) {
            throw new IllegalStateException("Can not be called to deliver a result");
        }
        droiduin.app.ActivityTask.finishAffinity(this);
    }
    public void finishAfterTransition() {
        finish();
    }
    public void finishAndRemoveTask() {
        droiduin.app.ActivityTask.finishTask(this);
    }
    @Deprecated public void finishFromChild(android.app.Activity p0) {
        throw new droiduin.NotImplemented("android.app.Activity#finishFromChild(android.app.Activity)");
    }
    /** The {@link #setActionBar} toolbar's bar, else the window decor's (null without one). */
    public android.app.ActionBar getActionBar() {
        // Cast through Object: returning the ToolbarActionBar as an ActionBar would have the
        // verifier load both (and the AOT recording link them) for every app, bar or not.
        return mActionBar != null
                ? (android.app.ActionBar) (Object) mActionBar : mWindow.getWindowActionBar();
    }
    public final android.app.Application getApplication() {
        return mApplication;
    }
    public android.app.ComponentCaller getCaller() {
        throw new droiduin.NotImplemented("android.app.Activity#getCaller()");
    }
    public android.content.ComponentName getCallingActivity() {
        return mCallingActivity;
    }
    public String getCallingPackage() {
        return mCallingActivity != null ? mCallingActivity.getPackageName() : null;
    }
    public int getChangingConfigurations() {
        return mConfigChangeFlags;
    }
    public android.content.ComponentName getComponentName() {
        return mComponent;
    }
    public android.transition.Scene getContentScene() {
        throw new droiduin.NotImplemented("android.app.Activity#getContentScene()");
    }
    public android.transition.TransitionManager getContentTransitionManager() {
        throw new droiduin.NotImplemented("android.app.Activity#getContentTransitionManager()");
    }
    public android.app.ComponentCaller getCurrentCaller() {
        throw new droiduin.NotImplemented("android.app.Activity#getCurrentCaller()");
    }
    public android.view.View getCurrentFocus() {
        return mWindow != null ? mWindow.getCurrentFocus() : null;
    }
    @Deprecated public android.app.FragmentManager getFragmentManager() {
        return mFragments;
    }
    public android.app.ComponentCaller getInitialCaller() {
        throw new droiduin.NotImplemented("android.app.Activity#getInitialCaller()");
    }
    public android.content.Intent getIntent() {
        return mIntent;
    }
    public Object getLastNonConfigurationInstance() {
        return mLastNonConfigurationInstance;
    }
    /**
     * Android names the launching app only when it shared its identity
     * ({@code ActivityOptions.setShareIdentityEnabled}) or is this app itself. Nothing shares
     * an identity here, so this is the app's own package for a start by one of its own
     * activities for a result (the one start whose caller the activity knows), else null,
     * as for a start from the home screen.
     */
    public String getLaunchedFromPackage() {
        String caller = getCallingPackage();
        return getPackageName().equals(caller) ? caller : null;
    }
    public int getLaunchedFromUid() {
        return getLaunchedFromPackage() != null ? android.os.Process.myUid()
                : android.os.Process.INVALID_UID;
    }
    public android.view.LayoutInflater getLayoutInflater() {
        return getWindow().getLayoutInflater();
    }
    @Deprecated public android.app.LoaderManager getLoaderManager() {
        if (mLoaderManager == null) {
            mLoaderManager = new LoaderManagerImpl("(root)", mLoadersStarted);
        }
        return mLoaderManager;
    }
    public String getLocalClassName() {
        final String pkg = getPackageName();
        final String cls = mComponent.getClassName();
        int packageLen = pkg.length();
        if (!cls.startsWith(pkg) || cls.length() <= packageLen || cls.charAt(packageLen) != '.') {
            return cls;
        }
        return cls.substring(packageLen + 1);
    }
    /** AOSP's default {@code config_pictureInPictureMaxNumActions}; never used without PiP. */
    public int getMaxNumPictureInPictureActions() {
        return 3;
    }
    public final android.media.session.MediaController getMediaController() {
        return getWindow().getMediaController();
    }
    public android.view.MenuInflater getMenuInflater() {
        return new android.view.MenuInflater(this);
    }
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() {
        return getWindow().getOnBackInvokedDispatcher();
    }
    @Deprecated public final android.app.Activity getParent() {
        return null;
    }
    /** AOSP: the manifest's {@code parentActivityName}; a parent with no parent gets MAIN. */
    public android.content.Intent getParentActivityIntent() {
        final String parentName = mActivityInfo != null ? mActivityInfo.parentActivityName : null;
        if (android.text.TextUtils.isEmpty(parentName)) {
            return null;
        }
        final android.content.ComponentName target =
                new android.content.ComponentName(this, parentName);
        try {
            final android.content.pm.ActivityInfo parentInfo =
                    getPackageManager().getActivityInfo(target, 0);
            return parentInfo.parentActivityName == null
                    ? android.content.Intent.makeMainActivity(target)
                    : new android.content.Intent().setComponent(target);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            android.util.Log.e("Activity", "getParentActivityIntent: bad parentActivityName '"
                    + parentName + "' in manifest");
            return null;
        }
    }
    public android.content.SharedPreferences getPreferences(int p0) {
        return getSharedPreferences(getLocalClassName(), p0);
    }
    /**
     * As AOSP: the intent's EXTRA_REFERRER or EXTRA_REFERRER_NAME, else the calling package
     * as {@code android-app://}; null for a desktop launch (no caller).
     */
    public android.net.Uri getReferrer() {
        android.content.Intent intent = getIntent();
        if (intent != null) {
            try {
                android.net.Uri referrer = intent.getParcelableExtra(android.content.Intent.EXTRA_REFERRER,
                        android.net.Uri.class);
                if (referrer != null) {
                    return referrer;
                }
                String name = intent.getStringExtra(android.content.Intent.EXTRA_REFERRER_NAME);
                if (name != null) {
                    return android.net.Uri.parse(name);
                }
            } catch (RuntimeException e) {
                // A malformed extra: fall back to the caller, as AOSP does.
            }
        }
        String caller = getCallingPackage();
        return caller != null ? android.net.Uri.parse("android-app://" + caller) : null;
    }
    public int getRequestedOrientation() {
        if (mRequestedOrientation != null) {
            return mRequestedOrientation;
        }
        return mActivityInfo != null ? mActivityInfo.screenOrientation
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    }
    public final android.view.SearchEvent getSearchEvent() {
        return mSearchEvent;
    }
    /**
     * This activity's splash screen. None is drawn here (the window shows the activity's
     * content at once), so as on Android when none was shown, the exit listener is never called.
     */
    public final android.window.SplashScreen getSplashScreen() {
        synchronized (this) {
            if (mSplashScreen == null) {
                mSplashScreen = new android.window.SplashScreen() {
                    @Override
                    public void setOnExitAnimationListener(android.window.SplashScreen.OnExitAnimationListener listener) {
                        java.util.Objects.requireNonNull(listener);
                    }

                    @Override
                    public void clearOnExitAnimationListener() {
                    }

                    @Override
                    public void setSplashScreenTheme(int themeId) {
                    }
                };
            }
            return mSplashScreen;
        }
    }
    public int getTaskId() {
        return droiduin.app.ActivityTask.TASK_ID;
    }
    public final CharSequence getTitle() {
        return mTitle;
    }
    public final int getTitleColor() {
        return mTitleColor;
    }
    /** Null: no voice interaction service starts activities here. */
    public android.app.VoiceInteractor getVoiceInteractor() {
        return null;
    }
    public final int getVolumeControlStream() {
        return mVolumeControlStream;
    }
    public android.view.Window getWindow() {
        return mWindow;
    }
    public android.view.WindowManager getWindowManager() {
        return mWindow.getWindowManager();
    }
    public boolean hasWindowFocus() {
        android.view.View decor = mWindow != null ? mWindow.peekDecorView() : null;
        return decor != null && decor.hasWindowFocus();
    }
    public void invalidateOptionsMenu() {
        if (mActionBar == null || !mActionBar.invalidateOptionsMenu()) {
            mWindow.invalidatePanelMenu(android.view.Window.FEATURE_OPTIONS_PANEL);
        }
    }
    public boolean isActivityTransitionRunning() {
        return false;
    }
    public boolean isChangingConfigurations() {
        return mChangingConfigurations;
    }
    @Deprecated public final boolean isChild() {
        return false;
    }
    public boolean isDestroyed() {
        return mDestroyed;
    }
    public boolean isFinishing() {
        return mFinished;
    }
    public boolean isImmersive() {
        return mImmersive != null ? mImmersive
                : mActivityInfo != null
                        && (mActivityInfo.flags & android.content.pm.ActivityInfo.FLAG_IMMERSIVE) != 0;
    }
    public boolean isInMultiWindowMode() {
        return false; // one window per Activity, never split
    }
    public boolean isInPictureInPictureMode() {
        return false;
    }
    /** False: no notification bubbles launch activities here. */
    public boolean isLaunchedFromBubble() {
        return false;
    }
    /** False: there is no voice interaction service. */
    public boolean isLocalVoiceInteractionSupported() {
        return false;
    }
    public boolean isTaskRoot() {
        return droiduin.app.ActivityTask.isTaskRoot(this);
    }
    public boolean isVoiceInteraction() {
        return false;
    }
    public boolean isVoiceInteractionRoot() {
        return false;
    }
    @Deprecated public final android.database.Cursor managedQuery(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4) {
        android.database.Cursor c = getContentResolver().query(p0, p1, p2, p3, p4);
        if (c != null) {
            startManagingCursor(c);
        }
        return c;
    }
    /** Minimizes the task's window, or closes it (see {@code ActivityTask.moveTaskToBack}). */
    public boolean moveTaskToBack(boolean p0) {
        return droiduin.app.ActivityTask.moveTaskToBack(this, p0);
    }
    public boolean navigateUpTo(android.content.Intent upIntent) {
        if (upIntent.getComponent() == null) {
            final android.content.ComponentName dest =
                    upIntent.resolveActivity(getPackageManager());
            if (dest == null) {
                return false;
            }
            upIntent = new android.content.Intent(upIntent).setComponent(dest);
        }
        return droiduin.app.ActivityTask.navigateUpTo(this, upIntent);
    }
    @Deprecated public boolean navigateUpToFromChild(android.app.Activity p0, android.content.Intent p1) {
        throw new droiduin.NotImplemented("android.app.Activity#navigateUpToFromChild(android.app.Activity,android.content.Intent)");
    }
    public void onActionModeFinished(android.view.ActionMode mode) {
    }
    public void onActionModeStarted(android.view.ActionMode mode) {
    }
    public void onActivityReenter(int p0, android.content.Intent p1) {
    }
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
    }
    public void onActivityResult(int requestCode, int resultCode, android.content.Intent data, android.app.ComponentCaller caller) {
        onActivityResult(requestCode, resultCode, data);
    }
    @Deprecated public void onAttachFragment(android.app.Fragment p0) {
    }
    public void onAttachedToWindow() {
    }
    /**
     * AOSP: an expanded action view collapses, else the Activity goes back
     * ({@link #navigateBack}). The framework FragmentManager keeps no back stack to pop.
     */
    @Deprecated public void onBackPressed() {
        android.app.ActionBar bar = getActionBar();
        if (bar != null && bar.collapseActionView()) {
            return;
        }
        navigateBack();
    }

    /**
     * Back that nothing in the app took (AOSP {@code onBackInvoked}, which asks the system).
     * On Android 12+ the system moves a task to the back instead when its root was started from
     * the launcher, to keep it in memory; a desktop window has no launcher behind it, so Back on
     * the last screen closes the window, as the window's Close does: the Activity finishes
     * either way (AOSP's {@code requestFinish}). An app that calls {@link #moveTaskToBack}
     * itself is minimized, or closed where the compositor can't minimize (Hyprland, cage).
     */
    private void navigateBack() {
        finishAfterTransition();
    }
    protected void onChildTitleChanged(android.app.Activity p0, CharSequence p1) {
    }
    public void onConfigurationChanged(android.content.res.Configuration p0) {
        mCalled = true;
    }
    public void onContentChanged() {
    }
    public boolean onContextItemSelected(android.view.MenuItem p0) {
        return false;
    }
    public void onContextMenuClosed(android.view.Menu p0) {
    }
    protected void onCreate(android.os.Bundle savedInstanceState) {
        dispatch(CREATED, savedInstanceState);
        mCalled = true;
        // AOSP: an app that opted in to OnBackInvokedCallbacks gets Back through them only;
        // when none of its own takes it, this default goes back (not onBackPressed).
        if (droiduin.app.ManifestInfo.backCallbackEnabled(this)
                && getOnBackInvokedDispatcher() instanceof droiduin.view.BackDispatcher d) {
            mDefaultBackCallback = this::navigateBack;
            d.registerSystemOnBackInvokedCallback(mDefaultBackCallback);
        }
    }
    public void onCreate(android.os.Bundle savedInstanceState, android.os.PersistableBundle persistentState) {
        onCreate(savedInstanceState);
    }
    public void onCreateContextMenu(android.view.ContextMenu p0, android.view.View p1, android.view.ContextMenu.ContextMenuInfo p2) {
    }
    public CharSequence onCreateDescription() {
        return null;
    }
    @Deprecated protected android.app.Dialog onCreateDialog(int id) {
        return null;
    }
    @Deprecated protected android.app.Dialog onCreateDialog(int id, android.os.Bundle args) {
        return onCreateDialog(id);
    }
    public void onCreateNavigateUpTaskStack(android.app.TaskStackBuilder builder) {
        builder.addParentStack(this);
    }
    public boolean onCreateOptionsMenu(android.view.Menu p0) {
        return true;
    }
    public boolean onCreatePanelMenu(int p0, android.view.Menu p1) {
        if (p0 != android.view.Window.FEATURE_OPTIONS_PANEL) {
            return false;
        }
        // AOSP: the Activity's items, then those of fragments with an options menu.
        boolean show = onCreateOptionsMenu(p1);
        show |= mFragments.dispatchCreateOptionsMenu(p1, getMenuInflater());
        return show;
    }
    public android.view.View onCreatePanelView(int featureId) {
        return null;
    }
    @Deprecated public boolean onCreateThumbnail(android.graphics.Bitmap p0, android.graphics.Canvas p1) {
        return false;
    }
    public android.view.View onCreateView(String p0, android.content.Context p1, android.util.AttributeSet p2) {
        return null;
    }
    public android.view.View onCreateView(android.view.View p0, String p1, android.content.Context p2, android.util.AttributeSet p3) {
        if (!"fragment".equals(p1)) {
            return onCreateView(p1, p2, p3);
        }
        return mFragments.onCreateView(p0, p1, p2, p3);
    }
    protected void onDestroy() {
        mCalled = true;
        if (mManagedDialogs != null) {
            for (int i = 0; i < mManagedDialogs.size(); i++) {
                final Dialog d = mManagedDialogs.valueAt(i).mDialog;
                if (d.isShowing()) {
                    d.dismiss();
                }
            }
            mManagedDialogs = null;
        }
        // AOSP closes the managed cursors here. They are not deactivated on stop and
        // requeried on restart: they keep their rows meanwhile.
        synchronized (mManagedCursors) {
            for (android.database.Cursor c : mManagedCursors) {
                c.close();
            }
            mManagedCursors.clear();
        }
        if (mDefaultBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(mDefaultBackCallback);
            mDefaultBackCallback = null;
        }
        dispatch(DESTROYED, null);
    }
    public void onDetachedFromWindow() {
    }
    public void onEnterAnimationComplete() {
    }
    public boolean onGenericMotionEvent(android.view.MotionEvent p0) {
        return false;
    }
    public void onGetDirectActions(android.os.CancellationSignal p0, java.util.function.Consumer<java.util.List<android.app.DirectAction>> p1) {
        p1.accept(java.util.Collections.emptyList());
    }
    /**
     * Back is tracked for {@link #onKeyUp}; other keys get the {@link #setDefaultKeyMode}
     * handling: menu shortcuts, or typed text that opens the dialer. The search modes find no
     * search UI here (as {@link #onSearchRequested}), so their keys are left unhandled.
     */
    public boolean onKeyDown(int p0, android.view.KeyEvent p1) {
        if (p0 == android.view.KeyEvent.KEYCODE_BACK) {
            p1.startTracking();
            return true;
        }
        switch (mDefaultKeyMode) {
            case DEFAULT_KEYS_SHORTCUT:
                return mWindow.hasFeature(android.view.Window.FEATURE_OPTIONS_PANEL)
                        && mWindow.performPanelShortcut(android.view.Window.FEATURE_OPTIONS_PANEL,
                                p0, p1, android.view.Menu.FLAG_ALWAYS_PERFORM_CLOSE);
            case DEFAULT_KEYS_DIALER:
                return dialKey(p1);
            default:
                return false;
        }
    }

    /** {@link #DEFAULT_KEYS_DIALER}: a typed character opens the dialer with it. */
    private boolean dialKey(android.view.KeyEvent event) {
        if (event.getRepeatCount() != 0 || event.isSystem()) {
            return false;
        }
        int c = event.getUnicodeChar();
        if (c == 0 || Character.isISOControl(c) || Character.isWhitespace(c)) {
            return false;
        }
        android.content.Intent intent = new android.content.Intent(
                android.content.Intent.ACTION_DIAL,
                android.net.Uri.parse("tel:" + new String(Character.toChars(c))));
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        return true;
    }
    public boolean onKeyLongPress(int p0, android.view.KeyEvent p1) {
        return false;
    }
    public boolean onKeyMultiple(int p0, int p1, android.view.KeyEvent p2) {
        return false;
    }
    public boolean onKeyShortcut(int p0, android.view.KeyEvent p1) {
        return false;
    }
    /** Back goes to {@link #onBackPressed} unless the app opted in to back callbacks (AOSP). */
    public boolean onKeyUp(int p0, android.view.KeyEvent p1) {
        if (p0 == android.view.KeyEvent.KEYCODE_BACK && p1.isTracking() && !p1.isCanceled()
                && mDefaultBackCallback == null) {
            onBackPressed();
            return true;
        }
        return false;
    }
    public void onLocalVoiceInteractionStarted() {
    }
    public void onLocalVoiceInteractionStopped() {
    }
    /** Never delivered here; an override's super call is a no-op. */
    public void onLowMemory() {
        mCalled = true;
    }
    public boolean onMenuItemSelected(int p0, android.view.MenuItem p1) {
        switch (p0) {
            case android.view.Window.FEATURE_OPTIONS_PANEL: {
                if (onOptionsItemSelected(p1) || mFragments.dispatchOptionsItemSelected(p1)) {
                    return true;
                }
                // AOSP: an unhandled Home with DISPLAY_HOME_AS_UP navigates up.
                final android.app.ActionBar bar = getActionBar();
                return p1.getItemId() == android.R.id.home && bar != null
                        && (bar.getDisplayOptions() & android.app.ActionBar.DISPLAY_HOME_AS_UP) != 0
                        && onNavigateUp();
            }
            case android.view.Window.FEATURE_CONTEXT_MENU:
                return onContextItemSelected(p1);
            default:
                return false;
        }
    }
    public boolean onMenuOpened(int p0, android.view.Menu p1) {
        return true;
    }
    public void onMultiWindowModeChanged(boolean p0, android.content.res.Configuration p1) {
        onMultiWindowModeChanged(p0);
    }
    @Deprecated public void onMultiWindowModeChanged(boolean p0) {
    }
    /** AOSP: up to the manifest parent, rebuilding the task if its affinity differs. */
    public boolean onNavigateUp() {
        final android.content.Intent upIntent = getParentActivityIntent();
        if (upIntent == null) {
            return false;
        }
        if (mActivityInfo.taskAffinity == null) {
            finish();
        } else if (shouldUpRecreateTask(upIntent)) {
            TaskStackBuilder b = TaskStackBuilder.create(this);
            onCreateNavigateUpTaskStack(b);
            onPrepareNavigateUpTaskStack(b);
            b.startActivities();
            if (mCallingActivity != null) {
                // We can't finishAffinity if we have a result.
                finish();
            } else {
                finishAffinity();
            }
        } else {
            navigateUpTo(upIntent);
        }
        return true;
    }
    @Deprecated public boolean onNavigateUpFromChild(android.app.Activity p0) {
        throw new droiduin.NotImplemented("android.app.Activity#onNavigateUpFromChild(android.app.Activity)");
    }
    protected void onNewIntent(android.content.Intent intent) {
    }
    public void onNewIntent(android.content.Intent intent, android.app.ComponentCaller caller) {
        onNewIntent(intent);
    }
    public boolean onOptionsItemSelected(android.view.MenuItem p0) {
        return false;
    }
    public void onOptionsMenuClosed(android.view.Menu p0) {
    }
    public void onPanelClosed(int p0, android.view.Menu p1) {
        if (p0 == android.view.Window.FEATURE_OPTIONS_PANEL) {
            mFragments.dispatchOptionsMenuClosed(p1);
            onOptionsMenuClosed(p1);
        } else if (p0 == android.view.Window.FEATURE_CONTEXT_MENU) {
            onContextMenuClosed(p1);
        }
    }
    protected void onPause() {
        dispatch(PAUSED, null);
        mCalled = true;
    }
    public void onPerformDirectAction(String p0, android.os.Bundle p1, android.os.CancellationSignal p2, java.util.function.Consumer<android.os.Bundle> p3) {
    }
    public void onPictureInPictureModeChanged(boolean p0, android.content.res.Configuration p1) {
        onPictureInPictureModeChanged(p0);
    }
    @Deprecated public void onPictureInPictureModeChanged(boolean p0) {
    }
    public boolean onPictureInPictureRequested() {
        return false;
    }
    public void onPictureInPictureUiStateChanged(android.app.PictureInPictureUiState p0) {
    }
    /** AOSP: the title reaches the window only now, after the app's onCreate. */
    protected void onPostCreate(android.os.Bundle savedInstanceState) {
        if (!isChild()) {
            mTitleReady = true;
            onTitleChanged(getTitle(), getTitleColor());
        }

        mCalled = true;
    }
    public void onPostCreate(android.os.Bundle savedInstanceState, android.os.PersistableBundle persistentState) {
        onPostCreate(savedInstanceState);
    }
    protected void onPostResume() {
        final android.view.Window window = getWindow();
        if (window != null) {
            window.makeActive();
        }
        mCalled = true;
    }
    @Deprecated protected void onPrepareDialog(int id, android.app.Dialog dialog) {
        dialog.setOwnerActivity(this);
    }
    @Deprecated protected void onPrepareDialog(int id, android.app.Dialog dialog, android.os.Bundle args) {
        onPrepareDialog(id, dialog);
    }
    public void onPrepareNavigateUpTaskStack(android.app.TaskStackBuilder builder) {
    }
    public boolean onPrepareOptionsMenu(android.view.Menu p0) {
        return true;
    }
    public boolean onPreparePanel(int p0, android.view.View p1, android.view.Menu p2) {
        if (p0 != android.view.Window.FEATURE_OPTIONS_PANEL) {
            return true;
        }
        boolean goodToGo = onPrepareOptionsMenu(p2);
        goodToGo |= mFragments.dispatchPrepareOptionsMenu(p2);
        return goodToGo;
    }
    public void onProvideAssistContent(android.app.assist.AssistContent p0) {
    }
    public void onProvideAssistData(android.os.Bundle p0) {
    }
    /** AOSP: the menu's items with an alphabetic shortcut, as one group named for the app. */
    public void onProvideKeyboardShortcuts(java.util.List<android.view.KeyboardShortcutGroup> data, android.view.Menu menu, int deviceId) {
        if (menu == null) {
            return;
        }
        android.view.KeyboardShortcutGroup group = null;
        for (int i = 0; i < menu.size(); i++) {
            final android.view.MenuItem item = menu.getItem(i);
            final CharSequence title = item.getTitle();
            final char alphaShortcut = item.getAlphabeticShortcut();
            if (title != null && alphaShortcut != Character.MIN_VALUE) {
                if (group == null) {
                    final int resource = getApplicationInfo().labelRes;
                    group = new android.view.KeyboardShortcutGroup(
                            resource != 0 ? getString(resource) : null);
                }
                group.addItem(new android.view.KeyboardShortcutInfo(title, alphaShortcut,
                        item.getAlphabeticModifiers()));
            }
        }
        if (group != null) {
            data.add(group);
        }
    }
    /** AOSP leaves this to the Window.Callback default: nothing to do. */
    @Override
    public void onPointerCaptureChanged(boolean hasCapture) {
    }
    public android.net.Uri onProvideReferrer() {
        return null;
    }
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
    }
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults, int deviceId) {
        onRequestPermissionsResult(requestCode, permissions, grantResults);
    }
    protected void onRestart() {
        mCalled = true;
    }
    protected void onRestoreInstanceState(android.os.Bundle p0) {
        android.os.Bundle windowState = p0.getBundle(WINDOW_HIERARCHY_TAG);
        if (windowState != null) {
            mWindow.restoreHierarchyState(windowState);
        }
    }
    public void onRestoreInstanceState(android.os.Bundle p0, android.os.PersistableBundle p1) {
        if (p0 != null) {
            onRestoreInstanceState(p0);
        }
    }
    protected void onResume() {
        dispatch(RESUMED, null);
        mCalled = true;
    }
    public Object onRetainNonConfigurationInstance() {
        return null;
    }
    protected void onSaveInstanceState(android.os.Bundle p0) {
        p0.putBundle(WINDOW_HIERARCHY_TAG, mWindow.saveHierarchyState());
        // ponytail: framework (android.app) Fragments are not saved; AndroidX saves its own.
        dispatch(SAVE_STATE, p0);
    }
    public void onSaveInstanceState(android.os.Bundle p0, android.os.PersistableBundle p1) {
        onSaveInstanceState(p0);
    }
    public boolean onSearchRequested(android.view.SearchEvent searchEvent) {
        mSearchEvent = searchEvent;
        boolean result = onSearchRequested();
        mSearchEvent = null;
        return result;
    }
    /**
     * False: there is no search dialog (AOSP starts one through SearchManager and returns
     * true), so the request is reported as not handled and the app can fall back.
     */
    public boolean onSearchRequested() {
        return false;
    }
    protected void onStart() {
        dispatch(STARTED, null);
        mCalled = true;
        if (!mLoadersStarted) {
            mLoadersStarted = true;
            if (mLoaderManager != null) {
                mLoaderManager.doStart();
            }
        }
    }
    @Deprecated public void onStateNotSaved() {
    }
    protected void onStop() {
        dispatch(STOPPED, null);
        mCalled = true;
    }
    protected void onTitleChanged(CharSequence title, int color) {
        if (mTitleReady) {
            final android.view.Window win = getWindow();
            if (win != null) {
                win.setTitle(title);
                if (color != 0) {
                    win.setTitleColor(color);
                }
            }
            if (mActionBar != null) {
                mActionBar.setWindowTitle(title);
            }
        }
    }
    public void onTopResumedActivityChanged(boolean p0) {
    }
    public boolean onTouchEvent(android.view.MotionEvent event) {
        // AOSP: a floating window that closes on a touch outside finishes its activity.
        if (mWindow.shouldCloseOnTouch(this, event)) {
            finish();
            return true;
        }
        return false;
    }
    public boolean onTrackballEvent(android.view.MotionEvent p0) {
        return false;
    }
    /** Never delivered here (no memory pressure signal); an override's super call is a no-op. */
    public void onTrimMemory(int p0) {
        mCalled = true;
    }
    public void onUserInteraction() {
    }
    protected void onUserLeaveHint() {
    }
    @Deprecated public void onVisibleBehindCanceled() {
        mCalled = true;
    }
    public void onWindowAttributesChanged(android.view.WindowManager.LayoutParams p0) {
        android.view.View decor = mWindow != null ? mWindow.peekDecorView() : null;
        if (decor != null && decor.getParent() != null) {
            getWindowManager().updateViewLayout(decor, p0);
        }
    }
    public void onWindowFocusChanged(boolean p0) {
    }
    /**
     * AOSP: only primary modes are represented in the action bar (the window decor's, which
     * starts them in its context bar; a {@link #setActionBar} toolbar's starts none).
     */
    public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback callback) {
        if (mActionModeTypeStarting == android.view.ActionMode.TYPE_PRIMARY) {
            final android.app.ActionBar actionBar = getActionBar();
            if (actionBar != null) {
                return actionBar.startActionMode(callback);
            }
        }
        return null;
    }
    public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback callback, int type) {
        try {
            mActionModeTypeStarting = type;
            return onWindowStartingActionMode(callback);
        } finally {
            mActionModeTypeStarting = android.view.ActionMode.TYPE_PRIMARY;
        }
    }
    public void openContextMenu(android.view.View p0) {
        p0.showContextMenu();
    }
    public void openOptionsMenu() {
        if (mActionBar == null || !mActionBar.openOptionsMenu()) {
            mWindow.openPanel(android.view.Window.FEATURE_OPTIONS_PANEL, null);
        }
    }
    public void overrideActivityTransition(int overrideType, int enterAnim, int exitAnim) {
        overrideActivityTransition(overrideType, enterAnim, exitAnim,
                android.graphics.Color.TRANSPARENT);
    }
    /** Stored only: activity switches are not animated. */
    public void overrideActivityTransition(int overrideType, int enterAnim, int exitAnim, int backgroundColor) {
        mTransitionOverrides[checkOverrideType(overrideType)] =
                new int[] {enterAnim, exitAnim, backgroundColor};
    }
    @Deprecated public void overridePendingTransition(int enterAnim, int exitAnim) {
        overridePendingTransition(enterAnim, exitAnim, 0);
    }
    /** Stored only: activity switches are not animated. */
    @Deprecated public void overridePendingTransition(int enterAnim, int exitAnim, int backgroundColor) {
        mPendingTransition = new int[] {enterAnim, exitAnim, backgroundColor};
    }
    public void postponeEnterTransition() {
        if (mEnterTransition != null) {
            mEnterTransition.postpone();
        }
    }
    /** Relaunches this Activity with its saved state, as a configuration change would. */
    public void recreate() {
        if (mRecreateRequest != null && !mFinished && !mDestroyed) {
            mRecreateRequest.run();
        }
    }
    public void registerActivityLifecycleCallbacks(android.app.Application.ActivityLifecycleCallbacks callback) {
        synchronized (mActivityLifecycleCallbacks) {
            mActivityLifecycleCallbacks.add(callback);
        }
    }
    public void registerForContextMenu(android.view.View p0) {
        p0.setOnCreateContextMenuListener(this);
    }
    /**
     * Accepted and never called: the desktop does not tell apps when the screen is captured
     * (Android reports only its own screenshot key and gesture).
     */
    public void registerScreenCaptureCallback(java.util.concurrent.Executor p0, android.app.Activity.ScreenCaptureCallback p1) {
        java.util.Objects.requireNonNull(p0, "executor");
        java.util.Objects.requireNonNull(p1, "callback");
    }
    public boolean releaseInstance() {
        throw new droiduin.NotImplemented("android.app.Activity#releaseInstance()");
    }
    @Deprecated public final void removeDialog(int id) {
        final ManagedDialog md = mManagedDialogs != null ? mManagedDialogs.get(id) : null;
        if (md != null) {
            md.mDialog.dismiss();
            mManagedDialogs.remove(id);
        }
    }
    /** Logged once per Activity, as Android's "Fully drawn" line; there is no activity manager. */
    public void reportFullyDrawn() {
        if (!mReportedFullyDrawn) {
            mReportedFullyDrawn = true;
            if (android.util.Log.DIAGNOSTICS) {
                android.util.Log.i("Activity", "Fully drawn " + getComponentName().flattenToShortString());
            }
        }
    }
    /**
     * Null, as AOSP answers for a drag that carries no URI grants: none here does (drag and
     * drop does not start, see {@link android.view.View#startDragAndDrop}).
     */
    public android.view.DragAndDropPermissions requestDragAndDropPermissions(android.view.DragEvent p0) {
        return null;
    }
    /** Desktop windows manage their own fullscreen state; report rejection if a callback was given. */
    public void requestFullscreenMode(int request, android.os.OutcomeReceiver<java.lang.Void, java.lang.Throwable> approvalCallback) {
        if (approvalCallback != null) {
            approvalCallback.onError(new IllegalStateException("fullscreen mode requests are not supported"));
        }
    }
    public final void requestOpenInBrowserEducation() {
        throw new droiduin.NotImplemented("android.app.Activity#requestOpenInBrowserEducation()");
    }
    public final void requestPermissions(String[] permissions, int requestCode) {
        requestPermissions(permissions, requestCode, android.content.Context.DEVICE_ID_DEFAULT);
    }
    /**
     * Groups already answered (or answered by the user's default for new requests) are
     * answered at once; for the others the user is asked in Android's permission dialog,
     * drawn in this window ({@link droiduin.app.Permissions#request}). The results arrive on
     * the main thread.
     */
    public final void requestPermissions(String[] permissions, int requestCode, int deviceId) {
        if (requestCode < 0) {
            throw new IllegalArgumentException("requestCode should be >= 0");
        }
        droiduin.app.Permissions.request(this, permissions.clone(), (names, results) -> {
            if (!isDestroyed()) {
                onRequestPermissionsResult(requestCode, names, results, deviceId);
            }
        });
    }
    public final void requestShowKeyboardShortcuts() {
        dismissKeyboardShortcutsHelper();
        mShortcutsHelper = droiduin.app.KeyboardShortcuts.show(this);
    }
    @Deprecated public boolean requestVisibleBehind(boolean p0) {
        return false;
    }
    public final boolean requestWindowFeature(int p0) {
        return getWindow().requestFeature(p0);
    }
    public final <T extends android.view.View> T requireViewById(int p0) {
        T view = findViewById(p0);
        if (view == null) {
            throw new IllegalArgumentException("ID does not reference a View inside this Activity");
        }
        return view;
    }
    public final void runOnUiThread(Runnable action) {
        if (Thread.currentThread() != mUiThread) {
            mHandler.post(action);
        } else {
            action.run();
        }
    }
    /** AOSP: a toolbar in the layout becomes the action bar, unless the decor has one. */
    public void setActionBar(android.widget.Toolbar p0) {
        if (mWindow.getWindowActionBar() != null) {
            throw new IllegalStateException("This Activity already has an action bar supplied "
                    + "by the window decor. Do not request Window.FEATURE_ACTION_BAR and set "
                    + "android:windowActionBar to false in your theme to use a Toolbar instead.");
        }
        mActionBar = p0 == null ? null : new com.android.internal.app.ToolbarActionBar(p0,
                getTitle(), this);
    }
    public void setAllowCrossUidActivitySwitchFromBelow(boolean p0) {
        throw new droiduin.NotImplemented("android.app.Activity#setAllowCrossUidActivitySwitchFromBelow(boolean)");
    }
    public void setContentTransitionManager(android.transition.TransitionManager p0) {
        throw new droiduin.NotImplemented("android.app.Activity#setContentTransitionManager(android.transition.TransitionManager)");
    }
    public void setContentView(int p0) {
        getWindow().setContentView(p0);
    }
    public void setContentView(android.view.View p0) {
        getWindow().setContentView(p0);
    }
    public void setContentView(android.view.View p0, android.view.ViewGroup.LayoutParams p1) {
        getWindow().setContentView(p0, p1);
    }
    public final void setDefaultKeyMode(int p0) {
        switch (p0) {
            case DEFAULT_KEYS_DISABLE:
            case DEFAULT_KEYS_DIALER:
            case DEFAULT_KEYS_SHORTCUT:
            case DEFAULT_KEYS_SEARCH_LOCAL:
            case DEFAULT_KEYS_SEARCH_GLOBAL:
                mDefaultKeyMode = p0;
                break;
            default:
                throw new IllegalArgumentException();
        }
    }
    public void setEnterSharedElementCallback(android.app.SharedElementCallback p0) {
        // Shared elements don't move (EnterTransition), so the callback is never called.
    }
    public void setExitSharedElementCallback(android.app.SharedElementCallback p0) {
        // See setEnterSharedElementCallback.
    }
    public final void setFeatureDrawable(int p0, android.graphics.drawable.Drawable p1) {
        throw new droiduin.NotImplemented("android.app.Activity#setFeatureDrawable(int,android.graphics.drawable.Drawable)");
    }
    public final void setFeatureDrawableAlpha(int p0, int p1) {
        throw new droiduin.NotImplemented("android.app.Activity#setFeatureDrawableAlpha(int,int)");
    }
    public final void setFeatureDrawableResource(int p0, int p1) {
        throw new droiduin.NotImplemented("android.app.Activity#setFeatureDrawableResource(int,int)");
    }
    public final void setFeatureDrawableUri(int p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.app.Activity#setFeatureDrawableUri(int,android.net.Uri)");
    }
    /**
     * No-op: a dialog-themed Activity is its own desktop window, so there is no outside of it
     * within the app to touch.
     */
    public void setFinishOnTouchOutside(boolean p0) {
    }
    /** Kept for {@link #isImmersive}; desktop windows have no system UI to hide for it. */
    public void setImmersive(boolean p0) {
        mImmersive = p0;
    }
    /** No-op, as {@link #setShowWhenLocked}. */
    public void setInheritShowWhenLocked(boolean p0) {
    }
    public void setIntent(android.content.Intent newIntent) {
        mIntent = newIntent;
    }
    public void setIntent(android.content.Intent p0, android.app.ComponentCaller p1) {
        throw new droiduin.NotImplemented("android.app.Activity#setIntent(android.content.Intent,android.app.ComponentCaller)");
    }
    /**
     * No-op: locus ids link activities to shortcuts and content capture in system UI, which the
     * desktop does not have.
     */
    public void setLocusContext(android.content.LocusId p0, android.os.Bundle p1) {
    }
    public final void setMediaController(android.media.session.MediaController p0) {
        getWindow().setMediaController(p0);
    }
    /** Ignored, as AOSP ignores it on a device without picture-in-picture. */
    public void setPictureInPictureParams(android.app.PictureInPictureParams p0) {
    }
    @Deprecated public final void setProgress(int p0) {
        throw new droiduin.NotImplemented("android.app.Activity#setProgress(int)");
    }
    // Title bar progress (FEATURE_PROGRESS / FEATURE_INDETERMINATE_PROGRESS): there is no
    // title bar to show it in, as with AOSP's action bar themes since API 21; accepted, unshown.
    @Deprecated public final void setProgressBarIndeterminate(boolean p0) {
    }
    @Deprecated public final void setProgressBarIndeterminateVisibility(boolean p0) {
    }
    @Deprecated public final void setProgressBarVisibility(boolean p0) {
    }
    /** No-op: the desktop takes no recents screenshots of the window. */
    public void setRecentsScreenshotEnabled(boolean p0) {
    }
    /**
     * Stored, and the window the Activity is shown in may turn to it: a window whose shape is
     * locked (by the app's size mode in the Hub, or its manifest) takes the new orientation.
     */
    public void setRequestedOrientation(int p0) {
        if (mRequestedOrientation != null && mRequestedOrientation == p0) {
            return;
        }
        mRequestedOrientation = p0;
        droiduin.app.ActivityTask.orientationRequested(this);
    }
    public final void setResult(int resultCode) {
        setResult(resultCode, null);
    }
    public final void setResult(int resultCode, android.content.Intent data) {
        synchronized (this) {
            // On Android finish() sends the result: a later one is never seen (the Facebook
            // SDK's custom tab sets RESULT_CANCELED in onResume after finishing with RESULT_OK).
            if (mFinished) {
                return;
            }
            mResultCode = resultCode;
            mResultData = data;
        }
    }
    @Deprecated public final void setSecondaryProgress(int p0) {
        throw new droiduin.NotImplemented("android.app.Activity#setSecondaryProgress(int)");
    }
    public void setShouldDockBigOverlays(boolean p0) {
        // A desktop window has no picture-in-picture overlays to dock; the choice is kept.
        mShouldDockBigOverlays = p0;
    }
    /** No-op: the desktop's lock screen never shows app windows. */
    public void setShowWhenLocked(boolean p0) {
    }
    /** Kept for the task's window; nothing shows it yet (no recents). */
    public void setTaskDescription(android.app.ActivityManager.TaskDescription p0) {
        mTaskDescription = new android.app.ActivityManager.TaskDescription(p0);
    }
    public void setTitle(CharSequence title) {
        mTitle = title;
        onTitleChanged(title, mTitleColor);
    }
    public void setTitle(int p0) {
        setTitle(getText(p0));
    }
    @Deprecated public void setTitleColor(int textColor) {
        mTitleColor = textColor;
        onTitleChanged(mTitle, textColor);
    }
    /**
     * AOSP: makes a {@code windowIsTranslucent} Activity opaque (the one below stops) or
     * translucent again (it shows and restarts); false, with no effect, for other themes and
     * floating windows.
     */
    public boolean setTranslucent(boolean translucent) {
        android.content.res.TypedArray a = getTheme().obtainStyledAttributes(new int[] {
                android.R.attr.windowIsTranslucent, android.R.attr.windowIsFloating});
        boolean convertible = a.getBoolean(0, false) && !a.getBoolean(1, false);
        a.recycle();
        if (!convertible) {
            return false;
        }
        droiduin.app.ActivityTask.setTranslucent(this, translucent);
        return true;
    }
    /** No-op: an app does not wake the desktop's screen. */
    public void setTurnScreenOn(boolean p0) {
    }
    /**
     * AOSP: whether the Activity's window shows. Before the first resume this only decides
     * whether resuming adds the window; afterwards the window is added (shown) or its decor
     * hidden.
     */
    public void setVisible(boolean p0) {
        if (mVisibleFromClient == p0) {
            return;
        }
        mVisibleFromClient = p0;
        if (mViewRoot == null && !mResumed) {
            return;
        }
        if (p0) {
            makeVisible();
        } else {
            mWindow.getDecorView().setVisibility(android.view.View.INVISIBLE);
        }
    }
    public final void setVolumeControlStream(int p0) {
        // Stored only: volume keys have no stream to adjust yet.
        mVolumeControlStream = p0;
    }
    public void setVrModeEnabled(boolean p0, android.content.ComponentName p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.app.Activity#setVrModeEnabled(boolean,android.content.ComponentName)");
    }
    public boolean shouldDockBigOverlays() {
        return mShouldDockBigOverlays;
    }
    /** True after the user denied the permission's group once (not for good). */
    public boolean shouldShowRequestPermissionRationale(String permission) {
        return droiduin.app.Permissions.shouldShowRationale(permission);
    }
    public boolean shouldShowRequestPermissionRationale(String permission, int deviceId) {
        return shouldShowRequestPermissionRationale(permission);
    }
    /** AOSP: whether the target's task affinity differs from this (one) task's. */
    public boolean shouldUpRecreateTask(android.content.Intent targetIntent) {
        try {
            final android.content.pm.PackageManager pm = getPackageManager();
            android.content.ComponentName cn = targetIntent.getComponent();
            if (cn == null) {
                cn = targetIntent.resolveActivity(pm);
            }
            final android.content.pm.ActivityInfo info = pm.getActivityInfo(cn, 0);
            if (info.taskAffinity == null) {
                return false;
            }
            return !info.taskAffinity.equals(droiduin.app.ActivityTask.taskAffinity());
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }
    public boolean showAssist(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.app.Activity#showAssist(android.os.Bundle)");
    }
    @Deprecated public final void showDialog(int id) {
        showDialog(id, null);
    }
    /** AOSP: creates the dialog once per id, prepares it on every show. */
    @Deprecated public final boolean showDialog(int id, android.os.Bundle args) {
        if (mManagedDialogs == null) {
            mManagedDialogs = new android.util.SparseArray<>();
        }
        ManagedDialog md = mManagedDialogs.get(id);
        if (md == null) {
            md = new ManagedDialog();
            md.mDialog = createDialog(id, null, args);
            if (md.mDialog == null) {
                return false;
            }
            mManagedDialogs.put(id, md);
        }
        md.mArgs = args;
        onPrepareDialog(id, md.mDialog, args);
        md.mDialog.show();
        return true;
    }
    public void showLockTaskEscapeMessage() {
        throw new droiduin.NotImplemented("android.app.Activity#showLockTaskEscapeMessage()");
    }
    /** Through the window's decor and so the window callback (AOSP). */
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback p0) {
        return mWindow.getDecorView().startActionMode(p0);
    }
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback p0, int p1) {
        return mWindow.getDecorView().startActionMode(p0, p1);
    }
    public void startActivityForResult(android.content.Intent intent, int requestCode) {
        startActivityForResult(intent, requestCode, null);
    }
    public void startActivityForResult(android.content.Intent intent, int requestCode, android.os.Bundle options) {
        droiduin.app.ActivityTask.startActivities(this, new android.content.Intent[] {intent},
                requestCode, options);
    }
    @Override
    public void startActivity(android.content.Intent intent) {
        startActivity(intent, null);
    }
    @Override
    public void startActivity(android.content.Intent intent, android.os.Bundle options) {
        startActivityForResult(intent, -1, options);
    }
    @Override
    public void startActivities(android.content.Intent[] intents) {
        startActivities(intents, null);
    }
    @Override
    public void startActivities(android.content.Intent[] intents, android.os.Bundle options) {
        droiduin.app.ActivityTask.startActivities(this, intents, -1, options);
    }
    @Deprecated public void startActivityFromChild(android.app.Activity p0, android.content.Intent p1, int p2) {
        throw new droiduin.NotImplemented("android.app.Activity#startActivityFromChild(android.app.Activity,android.content.Intent,int)");
    }
    @Deprecated public void startActivityFromChild(android.app.Activity p0, android.content.Intent p1, int p2, android.os.Bundle p3) {
        throw new droiduin.NotImplemented("android.app.Activity#startActivityFromChild(android.app.Activity,android.content.Intent,int,android.os.Bundle)");
    }
    @Deprecated public void startActivityFromFragment(android.app.Fragment p0, android.content.Intent p1, int p2) {
        startActivityFromFragment(p0, p1, p2, null);
    }
    /**
     * As AOSP: starts {@code p1} for {@code p0}'s result, which goes to the fragment's
     * {@code onActivityResult} under {@code p2} instead of this Activity's (see
     * {@link #fragmentRequest}).
     */
    @Deprecated public void startActivityFromFragment(android.app.Fragment p0, android.content.Intent p1, int p2, android.os.Bundle p3) {
        droiduin.app.ActivityTask.startActivities(this, new android.content.Intent[] {p1},
                fragmentRequest(p0, p2), p3);
    }
    /** {@code Fragment.startIntentSenderForResult}, as {@link #startActivityFromFragment}. */
    void startIntentSenderFromFragment(Fragment fragment, android.content.IntentSender intent,
            int requestCode, android.content.Intent fillIn, int flagsMask, int flagsValues)
            throws android.content.IntentSender.SendIntentException {
        intent.sendForResult(this, fragmentRequest(fragment, requestCode), fillIn, flagsMask,
                flagsValues);
    }

    /**
     * The request code a fragment's {@code requestCode} travels under: AOSP sends the
     * fragment's id ({@code mWho}) with the request; here a request of this Activity's own
     * in a range apps don't use stands for it, and {@link #dispatchActivityResult} hands its
     * result to the fragment under the fragment's code. -1 (no result) stays -1.
     */
    private int fragmentRequest(Fragment fragment, int requestCode) {
        if (requestCode < 0) {
            return -1;
        }
        int code = FIRST_FRAGMENT_REQUEST + mNextFragmentRequest;
        mNextFragmentRequest = (mNextFragmentRequest + 1) % FRAGMENT_REQUESTS;
        mFragmentRequests.put(code, new FragmentRequest(fragment, requestCode));
        return code;
    }

    /**
     * Delivers a result: to the fragment that asked for it (if it is still added to this
     * Activity, as AOSP finds it by id), else to {@link #onActivityResult}.
     */
    private void dispatchActivityResult(int requestCode, int resultCode,
            android.content.Intent data) {
        FragmentRequest r = mFragmentRequests.get(requestCode);
        if (r == null) {
            onActivityResult(requestCode, resultCode, data);
            return;
        }
        mFragmentRequests.remove(requestCode);
        if (r.fragment().getActivity() == this) {
            r.fragment().onActivityResult(r.requestCode(), resultCode, data);
        }
    }

    private record FragmentRequest(Fragment fragment, int requestCode) {}
    public boolean startActivityIfNeeded(android.content.Intent p0, int p1) {
        return startActivityIfNeeded(p0, p1, null);
    }
    public boolean startActivityIfNeeded(android.content.Intent p0, int p1, android.os.Bundle p2) {
        // As AOSP: not started when the intent resolves to this Activity.
        android.content.pm.ResolveInfo target = getPackageManager().resolveActivity(p0,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        if (target != null && target.activityInfo != null
                && target.activityInfo.packageName.equals(getPackageName())
                && target.activityInfo.name.equals(getComponentName().getClassName())) {
            return false;
        }
        startActivityForResult(p0, p1, p2);
        return true;
    }
    public void startIntentSenderForResult(android.content.IntentSender p0, int p1, android.content.Intent p2, int p3, int p4, int p5) throws android.content.IntentSender.SendIntentException {
        startIntentSenderForResult(p0, p1, p2, p3, p4, p5, null);
    }
    /**
     * As AOSP: an activity sender starts its activity for this one's result under {@code p1};
     * any other is sent as {@link IntentSender#sendIntent} would.
     */
    public void startIntentSenderForResult(android.content.IntentSender p0, int p1, android.content.Intent p2, int p3, int p4, int p5, android.os.Bundle p6) throws android.content.IntentSender.SendIntentException {
        p0.sendForResult(this, p1, p2, p3, p4);
    }
    @Deprecated public void startIntentSenderFromChild(android.app.Activity p0, android.content.IntentSender p1, int p2, android.content.Intent p3, int p4, int p5, int p6) throws android.content.IntentSender.SendIntentException {
        throw new droiduin.NotImplemented("android.app.Activity#startIntentSenderFromChild(android.app.Activity,android.content.IntentSender,int,android.content.Intent,int,int,int)");
    }
    @Deprecated public void startIntentSenderFromChild(android.app.Activity p0, android.content.IntentSender p1, int p2, android.content.Intent p3, int p4, int p5, int p6, android.os.Bundle p7) throws android.content.IntentSender.SendIntentException {
        throw new droiduin.NotImplemented("android.app.Activity#startIntentSenderFromChild(android.app.Activity,android.content.IntentSender,int,android.content.Intent,int,int,int,android.os.Bundle)");
    }
    public void startLocalVoiceInteraction(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.app.Activity#startLocalVoiceInteraction(android.os.Bundle)");
    }
    public void startLockTask() {
        throw new droiduin.NotImplemented("android.app.Activity#startLockTask()");
    }
    @Deprecated public void startManagingCursor(android.database.Cursor p0) {
        synchronized (mManagedCursors) {
            mManagedCursors.add(p0);
        }
    }
    public boolean startNextMatchingActivity(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.app.Activity#startNextMatchingActivity(android.content.Intent)");
    }
    public boolean startNextMatchingActivity(android.content.Intent p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.app.Activity#startNextMatchingActivity(android.content.Intent,android.os.Bundle)");
    }
    public void startPostponedEnterTransition() {
        if (mEnterTransition != null) {
            mEnterTransition.startPostponed();
        }
    }
    public void startSearch(String p0, boolean p1, android.os.Bundle p2, boolean p3) {
        throw new droiduin.NotImplemented("android.app.Activity#startSearch(java.lang.String,boolean,android.os.Bundle,boolean)");
    }
    public void stopLocalVoiceInteraction() {
        throw new droiduin.NotImplemented("android.app.Activity#stopLocalVoiceInteraction()");
    }
    public void stopLockTask() {
        throw new droiduin.NotImplemented("android.app.Activity#stopLockTask()");
    }
    @Deprecated public void stopManagingCursor(android.database.Cursor p0) {
        synchronized (mManagedCursors) {
            mManagedCursors.remove(p0);
        }
    }
    public void takeKeyEvents(boolean p0) {
        getWindow().takeKeyEvents(p0);
    }
    public void triggerSearch(String p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.app.Activity#triggerSearch(java.lang.String,android.os.Bundle)");
    }
    public void unregisterActivityLifecycleCallbacks(android.app.Application.ActivityLifecycleCallbacks callback) {
        synchronized (mActivityLifecycleCallbacks) {
            mActivityLifecycleCallbacks.remove(callback);
        }
    }
    public void unregisterForContextMenu(android.view.View p0) {
        p0.setOnCreateContextMenuListener(null);
    }
    /** Nothing to remove: see {@link #registerScreenCaptureCallback}. */
    public void unregisterScreenCaptureCallback(android.app.Activity.ScreenCaptureCallback p0) {
    }
    public static interface ScreenCaptureCallback {
        public void onScreenCaptured();
    }

    // ---- Launcher-driven state. droiduin.app.Launcher drives the lifecycle through
    // droiduin.app.AppAccess, which Access (below) implements with package access.

    static {
        droiduin.app.AppAccess.install(new Access());
    }

    private static final Object[] NO_CALLBACKS = {};

    private Application mApplication;
    private android.content.Intent mIntent;
    private android.content.ComponentName mComponent;
    private boolean mReportedFullyDrawn;
    /** As AOSP's default {@code config_dockBigOverlayWindows}. */
    private boolean mShouldDockBigOverlays = true;
    private final java.util.ArrayList<android.database.Cursor> mManagedCursors =
            new java.util.ArrayList<>();
    /** {@link #setImmersive}; null for the manifest's FLAG_IMMERSIVE. */
    private Boolean mImmersive;
    private android.window.SplashScreen mSplashScreen;
    /** The last {@link #setTaskDescription}; null until then. */
    private android.app.ActivityManager.TaskDescription mTaskDescription;
    /** This Activity's manifest entry; null if the manifest lacks it. */
    private android.content.pm.ActivityInfo mActivityInfo;
    /** The last {@link #setRequestedOrientation}; null for the manifest's. */
    private Integer mRequestedOrientation;
    private Runnable mFinishRequest;
    private Thread mUiThread;
    private int mVolumeControlStream = android.media.AudioManager.USE_DEFAULT_STREAM_TYPE;
    /** From construction on, as in AOSP: an app's constructor may post through it. */
    private final android.os.Handler mHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    /** The window; its decor view is added to a ViewRoot when the Activity first resumes. */
    private droiduin.view.PhoneWindow mWindow;
    /** The bar of the toolbar given to {@link #setActionBar}. */
    private com.android.internal.app.ToolbarActionBar mActionBar;
    /** The type of the action mode {@link #onWindowStartingActionMode} is starting (AOSP). */
    private int mActionModeTypeStarting = android.view.ActionMode.TYPE_PRIMARY;
    private droiduin.view.ViewRoot mViewRoot;
    private final FragmentManagerImpl mFragments = new FragmentManagerImpl(this);
    /** Set before onCreate when started with a scene transition, else null. */
    private EnterTransition mEnterTransition;
    /** Fragments' pending requests by the code they travel under ({@link #fragmentRequest}). */
    private final android.util.SparseArray<FragmentRequest> mFragmentRequests =
            new android.util.SparseArray<>();
    private int mNextFragmentRequest;
    private static final int FIRST_FRAGMENT_REQUEST = 0x7f000000;
    private static final int FRAGMENT_REQUESTS = 0x10000;
    private CharSequence mTitle;
    /** AOSP: whether {@link #onPostCreate} has run, before which titles stay off the window. */
    private boolean mTitleReady = false;
    /**
     * {@link #overrideActivityTransition} per type (open, close) and the last
     * {@link #overridePendingTransition}, each {enter, exit, background}; nothing animates
     * activity switches yet, so these are kept for when something does.
     */
    private final int[][] mTransitionOverrides = new int[2][];
    private int[] mPendingTransition;
    /** {@link #setDefaultKeyMode}: what {@link #onKeyDown} does with unhandled keys. */
    private int mDefaultKeyMode = DEFAULT_KEYS_DISABLE;
    /** The event of the running {@link #onSearchRequested(android.view.SearchEvent)}. */
    private android.view.SearchEvent mSearchEvent;
    private int mTitleColor;
    private int mResultCode = RESULT_CANCELED;
    private android.content.Intent mResultData;
    /** The Activity that started this one for a result, or null. */
    private android.content.ComponentName mCallingActivity;
    private final java.util.ArrayList<Application.ActivityLifecycleCallbacks> mActivityLifecycleCallbacks =
            new java.util.ArrayList<>();

    /** Set by each lifecycle method of this class; overrides must call through to them. */
    boolean mCalled;
    private boolean mStarted;
    /** Framework loaders: started in onStart, stopped before onStop (AOSP). */
    private LoaderManagerImpl mLoaderManager;
    private boolean mLoadersStarted;
    private boolean mResumed;
    /** This Activity in {@code ActivityThread.mActivities}, from attach to destroy. */
    private ActivityThread.ActivityClientRecord mRecord;
    /** AOSP mVisibleFromClient: the window shows ({@link #setVisible}, windowNoDisplay). */
    private boolean mVisibleFromClient = true;
    private boolean mFinished;
    /** Back's default for an app that opted in to back callbacks ({@link #onCreate}). */
    private android.window.OnBackInvokedCallback mDefaultBackCallback;
    private boolean mDestroyed;
    private Runnable mRecreateRequest;
    private Object mLastNonConfigurationInstance;
    private boolean mChangingConfigurations;
    private int mConfigChangeFlags;
    private static final String WINDOW_HIERARCHY_TAG = "android:viewHierarchyState";
    private static final String SAVED_DIALOG_IDS_KEY = "android:savedDialogIds";
    private static final String SAVED_DIALOGS_TAG = "android:savedDialogs";
    private static final String SAVED_DIALOG_KEY_PREFIX = "android:dialog_";
    private static final String SAVED_DIALOG_ARGS_KEY_PREFIX = "android:dialog_args_";

    /** A dialog of {@link #showDialog}: kept per id until {@link #removeDialog}. */
    private static final class ManagedDialog {
        Dialog mDialog;
        android.os.Bundle mArgs;
    }
    private android.util.SparseArray<ManagedDialog> mManagedDialogs;
    /** The open keyboard shortcuts helper ({@link #requestShowKeyboardShortcuts}). */
    private Dialog mShortcutsHelper;

    private Dialog createDialog(int id, android.os.Bundle state, android.os.Bundle args) {
        final Dialog dialog = onCreateDialog(id, args);
        if (dialog != null) {
            dialog.dispatchOnCreate(state);
        }
        return dialog;
    }

    /** AOSP saveManagedDialogs: each dialog's state and args under its id. */
    private void saveManagedDialogs(android.os.Bundle outState) {
        if (mManagedDialogs == null || mManagedDialogs.size() == 0) {
            return;
        }
        final android.os.Bundle dialogState = new android.os.Bundle();
        final int[] ids = new int[mManagedDialogs.size()];
        for (int i = 0; i < ids.length; i++) {
            final int key = mManagedDialogs.keyAt(i);
            ids[i] = key;
            final ManagedDialog md = mManagedDialogs.valueAt(i);
            dialogState.putBundle(SAVED_DIALOG_KEY_PREFIX + key, md.mDialog.onSaveInstanceState());
            if (md.mArgs != null) {
                dialogState.putBundle(SAVED_DIALOG_ARGS_KEY_PREFIX + key, md.mArgs);
            }
        }
        dialogState.putIntArray(SAVED_DIALOG_IDS_KEY, ids);
        outState.putBundle(SAVED_DIALOGS_TAG, dialogState);
    }

    /** AOSP restoreManagedDialogs: recreates, prepares and restores each saved dialog. */
    private void restoreManagedDialogs(android.os.Bundle savedInstanceState) {
        final android.os.Bundle b = savedInstanceState.getBundle(SAVED_DIALOGS_TAG);
        if (b == null) {
            return;
        }
        final int[] ids = b.getIntArray(SAVED_DIALOG_IDS_KEY);
        mManagedDialogs = new android.util.SparseArray<>(ids.length);
        for (int dialogId : ids) {
            final android.os.Bundle dialogState = b.getBundle(SAVED_DIALOG_KEY_PREFIX + dialogId);
            if (dialogState == null) {
                continue;
            }
            // onRestoreInstanceState below runs dispatchOnCreate itself.
            final ManagedDialog md = new ManagedDialog();
            md.mArgs = b.getBundle(SAVED_DIALOG_ARGS_KEY_PREFIX + dialogId);
            md.mDialog = createDialog(dialogId, dialogState, md.mArgs);
            if (md.mDialog != null) {
                mManagedDialogs.put(dialogId, md);
                onPrepareDialog(dialogId, md.mDialog, md.mArgs);
                md.mDialog.onRestoreInstanceState(dialogState);
            }
        }
    }

    final void attach(android.content.Context base, Application application,
            android.content.Intent intent, android.content.ComponentName component,
            Runnable finishRequest) {
        attachBaseContext(base);
        mApplication = application;
        mIntent = intent;
        mComponent = component;
        try {
            mActivityInfo = getPackageManager().getActivityInfo(component, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
            mActivityInfo = null;
        }
        mTitle = loadLabel(mActivityInfo);
        mFinishRequest = finishRequest;
        mUiThread = Thread.currentThread();
        mWindow = new droiduin.view.PhoneWindow(this);
        mWindow.setCallback(this);
        mWindow.setWindowManager(null, null, null);
        mRecord = ActivityThread.currentActivityThread().attached(this);
    }

    /**
     * AOSP {@code ComponentInfo.loadLabel}, as Android titles a new Activity: its label, else
     * its application's, else its class name.
     */
    private CharSequence loadLabel(android.content.pm.ActivityInfo info) {
        if (info == null) {
            return null;
        }
        if (info.nonLocalizedLabel != null) {
            return info.nonLocalizedLabel;
        }
        try {
            if (info.labelRes != 0) {
                return getResources().getText(info.labelRes);
            }
            final android.content.pm.ApplicationInfo app = info.applicationInfo;
            if (app != null && app.nonLocalizedLabel != null) {
                return app.nonLocalizedLabel;
            }
            if (app != null && app.labelRes != 0) {
                return getResources().getText(app.labelRes);
            }
        } catch (android.content.res.Resources.NotFoundException e) {
            // Fall back to the name, as Android does.
        }
        return info.name;
    }

    final void performCreate(android.os.Bundle icicle) {
        dispatch(PRE_CREATED, icicle);
        mCalled = false;
        mFragments.dispatchState(FragmentManagerImpl.CREATED);
        onCreate(icicle);
        checkCalled("onCreate()");
        // As AOSP performCreate, after onCreate: a theme with windowNoDisplay shows no window
        // unless setVisible(true), and a setVisible(false) from onCreate is undone otherwise
        // (Spotify hides its activities in onCreate and relies on that).
        android.content.res.TypedArray a = getTheme().obtainStyledAttributes(
                new int[] {android.R.attr.windowNoDisplay});
        mVisibleFromClient = !a.getBoolean(0, false);
        a.recycle();
        mFragments.dispatchState(FragmentManagerImpl.ACTIVITY_CREATED);
        dispatch(POST_CREATED, icicle);
    }

    final void performStart() {
        dispatch(PRE_STARTED, null);
        mCalled = false;
        onStart();
        checkCalled("onStart()");
        mFragments.dispatchState(FragmentManagerImpl.STARTED);
        mStarted = true;
        dispatch(POST_STARTED, null);
        if (mEnterTransition != null) {
            mEnterTransition.ready();
        }
        mRecord.stopped = false;
    }

    /** AOSP performRestart: onRestart, then onStart through performStart. */
    final void performRestart() {
        if (mViewRoot != null) {
            android.view.WindowManagerGlobal.getInstance().setStoppedState(mViewRoot, false);
        }
        mCalled = false;
        onRestart();
        checkCalled("onRestart()");
        performStart();
    }

    final void performPostCreate(android.os.Bundle icicle) {
        mCalled = false;
        onPostCreate(icicle);
        checkCalled("onPostCreate()");
    }

    final void performResume() {
        dispatch(PRE_RESUMED, null);
        mCalled = false;
        onResume();
        checkCalled("onResume()");
        mFragments.dispatchState(FragmentManagerImpl.RESUMED);
        mResumed = true;
        mCalled = false;
        onPostResume();
        checkCalled("onPostResume()");
        dispatch(POST_RESUMED, null);
        mRecord.paused = false;
        // AOSP: ActivityThread reports it right after resuming and right before pausing. The
        // resumed Activity is always its task's top one here.
        onTopResumedActivityChanged(true);
        if (mViewRoot == null && mVisibleFromClient) {
            makeVisible();
        }
    }

    /**
     * Adds the decor view as the Activity's window (AOSP: WindowManager.addView after resume),
     * or shows it again after {@code setVisible(false)}.
     */
    private void makeVisible() {
        if (mViewRoot != null) {
            mWindow.getDecorView().setVisibility(android.view.View.VISIBLE);
            return;
        }
        android.view.WindowManager.LayoutParams attrs = mWindow.getAttributes();
        attrs.type = android.view.WindowManager.LayoutParams.TYPE_BASE_APPLICATION;
        getWindowManager().addView(mWindow.getDecorView(), attrs);
        mViewRoot = (droiduin.view.ViewRoot) mWindow.getDecorView().getParent();
        if (mWindow.getOnBackInvokedDispatcher() instanceof droiduin.view.BackDispatcher d) {
            mViewRoot.setBackDispatcher(d);
        }
    }

    @Override
    public Object getSystemService(String name) {
        if (WINDOW_SERVICE.equals(name) && mWindow != null) {
            return mWindow.getWindowManager();
        }
        return super.getSystemService(name);
    }

    final void performPause() {
        if (mResumed) {
            onTopResumedActivityChanged(false);
        }
        dispatch(PRE_PAUSED, null);
        mFragments.dispatchState(FragmentManagerImpl.STARTED);
        mCalled = false;
        onPause();
        checkCalled("onPause()");
        mResumed = false;
        dispatch(POST_PAUSED, null);
        mRecord.paused = true;
    }

    final void performStop() {
        dispatch(PRE_STOPPED, null);
        if (mViewRoot != null) {
            // AOSP: WindowManagerGlobal.setStoppedState before onStop; SurfaceViews' surfaces go,
            // and the Activity's dialogs and popups are hidden with it.
            android.view.WindowManagerGlobal.getInstance().setStoppedState(mViewRoot, true);
        }
        if (mLoadersStarted) {
            mLoadersStarted = false;
            if (mLoaderManager != null) {
                mLoaderManager.doStop();
            }
        }
        mFragments.dispatchState(FragmentManagerImpl.ACTIVITY_CREATED);
        mCalled = false;
        onStop();
        checkCalled("onStop()");
        mStarted = false;
        dispatch(POST_STOPPED, null);
        mRecord.stopped = true;
    }

    final void performDestroy() {
        dispatch(PRE_DESTROYED, null);
        mDestroyed = true;
        mFragments.dispatchDestroy();
        if (mLoaderManager != null) {
            mLoaderManager.doDestroy();
        }
        mCalled = false;
        onDestroy();
        checkCalled("onDestroy()");
        dispatch(POST_DESTROYED, null);
        ActivityThread.currentActivityThread().mActivities.remove(mRecord.token);
        if (mViewRoot != null) {
            mViewRoot.die();
            mViewRoot = null;
        }
    }

    /** AOSP performSaveInstanceState: onSaveInstanceState between the pre/post callbacks. */
    final android.os.Bundle performSaveInstanceState() {
        android.os.Bundle state = new android.os.Bundle();
        dispatch(PRE_SAVE_STATE, state);
        onSaveInstanceState(state);
        saveManagedDialogs(state);
        dispatch(POST_SAVE_STATE, state);
        return state;
    }

    final void performRestoreInstanceState(android.os.Bundle state) {
        onRestoreInstanceState(state);
        restoreManagedDialogs(state);
    }

    final void performConfigurationChanged(android.content.res.Configuration config) {
        mCalled = false;
        onConfigurationChanged(config);
        checkCalled("onConfigurationChanged()");
    }

    /** Pauses, stops and saves the state of an Activity that is relaunched for {@code changes}. */
    final android.os.Bundle performStopForRelaunch(int changes) {
        mChangingConfigurations = true;
        mConfigChangeFlags = changes;
        return performStopForRestart();
    }

    /**
     * Pauses, stops and saves the state of an Activity that restarts, as before its process
     * is restarted: no configuration change.
     */
    final android.os.Bundle performStopForRestart() {
        if (mResumed) {
            performPause();
        }
        if (mStarted) {
            performStop();
        }
        return performSaveInstanceState();
    }

    /** Destroys a relaunched Activity; returns what it retains for its successor. */
    final Object performDestroyForRelaunch() {
        Object retained = onRetainNonConfigurationInstance();
        performDestroy();
        return retained;
    }

    /** Runs whatever of onPause, onStop and onDestroy the current state still needs. */
    final void performTeardown() {
        if (mResumed) {
            performPause();
        }
        if (mStarted) {
            performStop();
        }
        if (!mDestroyed) {
            performDestroy();
        }
    }

    private static int checkOverrideType(int overrideType) {
        if (overrideType != OVERRIDE_TRANSITION_OPEN && overrideType != OVERRIDE_TRANSITION_CLOSE) {
            throw new IllegalArgumentException("Override type must be either open or close");
        }
        return overrideType;
    }

    private void checkCalled(String method) {
        if (!mCalled) {
            throw new android.util.SuperNotCalledException("Activity " + mComponent.toShortString()
                    + " did not call through to super." + method);
        }
    }

    // Activity lifecycle callback events. Setup events (before PRE_PAUSED) go to the
    // Application's callbacks first, then this Activity's in registration order; teardown
    // events go to this Activity's in reverse order, then the Application's, as in AOSP.
    private static final int PRE_CREATED = 0;
    private static final int CREATED = 1;
    private static final int POST_CREATED = 2;
    private static final int PRE_STARTED = 3;
    private static final int STARTED = 4;
    private static final int POST_STARTED = 5;
    private static final int PRE_RESUMED = 6;
    private static final int RESUMED = 7;
    private static final int POST_RESUMED = 8;
    private static final int PRE_PAUSED = 9;
    private static final int PAUSED = 10;
    private static final int POST_PAUSED = 11;
    private static final int PRE_STOPPED = 12;
    private static final int STOPPED = 13;
    private static final int POST_STOPPED = 14;
    private static final int PRE_DESTROYED = 15;
    private static final int DESTROYED = 16;
    private static final int POST_DESTROYED = 17;
    private static final int PRE_SAVE_STATE = 18;
    private static final int SAVE_STATE = 19;
    private static final int POST_SAVE_STATE = 20;

    private void dispatch(int event, android.os.Bundle state) {
        Object[] own;
        synchronized (mActivityLifecycleCallbacks) {
            own = mActivityLifecycleCallbacks.isEmpty()
                    ? NO_CALLBACKS : mActivityLifecycleCallbacks.toArray();
        }
        Object[] app = mApplication != null
                ? mApplication.collectActivityLifecycleCallbacks() : NO_CALLBACKS;
        if (event < PRE_PAUSED) {
            for (Object c : app) {
                deliver((Application.ActivityLifecycleCallbacks) c, event, state);
            }
            for (Object c : own) {
                deliver((Application.ActivityLifecycleCallbacks) c, event, state);
            }
        } else {
            for (int i = own.length - 1; i >= 0; i--) {
                deliver((Application.ActivityLifecycleCallbacks) own[i], event, state);
            }
            for (Object c : app) {
                deliver((Application.ActivityLifecycleCallbacks) c, event, state);
            }
        }
    }

    private void deliver(Application.ActivityLifecycleCallbacks c, int event,
            android.os.Bundle state) {
        switch (event) {
            case PRE_CREATED -> c.onActivityPreCreated(this, state);
            case CREATED -> c.onActivityCreated(this, state);
            case POST_CREATED -> c.onActivityPostCreated(this, state);
            case PRE_STARTED -> c.onActivityPreStarted(this);
            case STARTED -> c.onActivityStarted(this);
            case POST_STARTED -> c.onActivityPostStarted(this);
            case PRE_RESUMED -> c.onActivityPreResumed(this);
            case RESUMED -> c.onActivityResumed(this);
            case POST_RESUMED -> c.onActivityPostResumed(this);
            case PRE_PAUSED -> c.onActivityPrePaused(this);
            case PAUSED -> c.onActivityPaused(this);
            case POST_PAUSED -> c.onActivityPostPaused(this);
            case PRE_STOPPED -> c.onActivityPreStopped(this);
            case STOPPED -> c.onActivityStopped(this);
            case POST_STOPPED -> c.onActivityPostStopped(this);
            case PRE_DESTROYED -> c.onActivityPreDestroyed(this);
            case DESTROYED -> c.onActivityDestroyed(this);
            case POST_DESTROYED -> c.onActivityPostDestroyed(this);
            case PRE_SAVE_STATE -> c.onActivityPreSaveInstanceState(this, state);
            case SAVE_STATE -> c.onActivitySaveInstanceState(this, state);
            case POST_SAVE_STATE -> c.onActivityPostSaveInstanceState(this, state);
            default -> throw new IllegalArgumentException("event " + event);
        }
    }

    private static final class Access extends droiduin.app.AppAccess {
        @Override
        public void attachApplication(Application app, android.content.Context base) {
            app.attach(base);
        }

        @Override
        public void attachActivity(Activity activity, android.content.Context base,
                Application application, android.content.Intent intent,
                android.content.ComponentName component, Runnable finishRequest) {
            activity.attach(base, application, intent, component, finishRequest);
        }

        @Override
        public void performCreate(Activity activity, android.os.Bundle icicle) {
            activity.performCreate(icicle);
        }

        @Override
        public void performStart(Activity activity) {
            activity.performStart();
        }

        @Override
        public void performPostCreate(Activity activity, android.os.Bundle icicle) {
            activity.performPostCreate(icicle);
        }

        @Override
        public void performResume(Activity activity) {
            activity.performResume();
        }

        @Override
        public void performTeardown(Activity activity) {
            activity.performTeardown();
        }

        @Override
        public void setRelaunchState(Activity activity, Runnable recreateRequest,
                Object lastNonConfigurationInstance) {
            activity.mRecreateRequest = recreateRequest;
            activity.mLastNonConfigurationInstance = lastNonConfigurationInstance;
        }

        @Override
        public void performRestoreInstanceState(Activity activity, android.os.Bundle state) {
            activity.performRestoreInstanceState(state);
        }

        @Override
        public void performConfigurationChanged(Activity activity,
                android.content.res.Configuration config) {
            activity.performConfigurationChanged(config);
        }

        @Override
        public android.os.Bundle performStopForRelaunch(Activity activity, int changes) {
            return activity.performStopForRelaunch(changes);
        }

        @Override
        public android.os.Bundle performStopForRestart(Activity activity) {
            return activity.performStopForRestart();
        }

        @Override
        public Object performDestroyForRelaunch(Activity activity) {
            return activity.performDestroyForRelaunch();
        }

        @Override
        public void performPause(Activity activity) {
            activity.performPause();
        }

        @Override
        public void performStop(Activity activity) {
            activity.performStop();
            if (!activity.mFinished) {
                activity.performSaveInstanceState();
            }
        }

        @Override
        public void performRestart(Activity activity) {
            activity.performRestart();
        }

        @Override
        public void performNewIntent(Activity activity, android.content.Intent intent) {
            activity.onNewIntent(intent);
        }

        @Override
        public void performActivityResult(Activity activity, int requestCode, int resultCode,
                android.content.Intent data) {
            activity.dispatchActivityResult(requestCode, resultCode, data);
        }

        @Override
        public int result(Activity activity, android.content.Intent[] data) {
            synchronized (activity) {
                data[0] = activity.mResultData;
                return activity.mResultCode;
            }
        }

        @Override
        public void setFinishing(Activity activity) {
            activity.mFinished = true;
        }

        @Override
        public void setCallingActivity(Activity activity,
                android.content.ComponentName caller) {
            activity.mCallingActivity = caller;
        }

        @Override
        public void setLaunchOptions(Activity activity, android.os.Bundle options) {
            if (options != null && ActivityOptions.isSceneTransition(options)) {
                activity.mEnterTransition = new EnterTransition(activity, options);
            }
        }
    }
}
