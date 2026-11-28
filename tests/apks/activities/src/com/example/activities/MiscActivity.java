package com.example.activities;

import android.app.AlertDialog;
import android.app.Dialog;
import android.os.Bundle;

/**
 * The misc phase's checks, one per resume: managed dialogs (showDialog creates once and
 * prepares on every show; a showing dialog comes back after recreate; removeDialog forgets
 * it), the Window.Callback panel defaults, default key modes, transition overrides (stored), the
 * requested orientation (manifest, then stored), window modes, start records and bubble metadata,
 * fragments (headless and in a container), activity options, action modes and the desktop
 * no-ops and answers, Second started through an IntentSender for a result, Second started by
 * a fragment for its result, a createPendingResult intent sent, Android libcore's sun.misc
 * Base64 classes (renamed by the translator), then Back.
 */
public class MiscActivity extends LoggingActivity {
    /** A primary action mode that declines to start: the window starts none (AOSP). */
    private static final android.view.ActionMode.Callback DECLINED_MODE =
            new android.view.ActionMode.Callback() {
                @Override
                public boolean onCreateActionMode(android.view.ActionMode m, android.view.Menu menu) {
                    return false;
                }

                @Override
                public boolean onPrepareActionMode(android.view.ActionMode m, android.view.Menu menu) {
                    return false;
                }

                @Override
                public boolean onActionItemClicked(android.view.ActionMode m, android.view.MenuItem item) {
                    return false;
                }

                @Override
                public void onDestroyActionMode(android.view.ActionMode m) {
                }
            };

    /** The phase's progress, across the recreated instances. */
    static int sStep;
    /** The createPendingResult intent, sent once. */
    static android.app.PendingIntent sPending;
    /** The dialogs this instance created, by id. */
    final android.util.SparseArray<Dialog> mDialogs = new android.util.SparseArray<>();

    /** A dialog shown while Second runs for a result. */
    private Dialog mStopDialog;

    @Override
    protected void onStop() {
        super.onStop();
        if (mStopDialog != null) {
            log("stopped dialog window="
                    + mStopDialog.getWindow().getDecorView().getWindowVisibility());
        }
    }

    @Override
    int color() {
        return 0xff30c060;
    }

    @Override
    protected void onResume() {
        super.onResume();
        later(new Runnable() {
            @Override
            public void run() {
                next();
            }
        });
    }

    private void next() {
        switch (sStep++) {
            case 0: {
                Bundle a = new Bundle();
                a.putString("v", "a");
                showDialog(1, a);
                dismissDialog(1);
                Bundle b = new Bundle();
                b.putString("v", "b");
                showDialog(1, b);
                log("dialogs showing=" + mDialogs.get(1).isShowing() + " none="
                        + showDialog(2, null) + " missing=" + missingDialog(9));
                recreate();
                break;
            }
            case 1:
                log("restored showing=" + mDialogs.get(1).isShowing());
                removeDialog(1);
                log("removed showing=" + mDialogs.get(1).isShowing() + " dismiss="
                        + missingDialog(1));
                panels();
                keys();
                overridePendingTransition(0, 0);
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_CLOSE);
                String bad;
                try {
                    overrideActivityTransition(7, 0, 0);
                    bad = "ok";
                } catch (IllegalArgumentException e) {
                    bad = "IllegalArgument";
                }
                log("transitions bad=" + bad);
                int manifest = getRequestedOrientation();
                setRequestedOrientation(
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
                log("orientation manifest=" + manifest + " requested="
                        + getRequestedOrientation());
                modes();
                break;
            case 2: {
                // Back from Second, started through an IntentSender for a result. A dialog
                // shown meanwhile is stopped with this Activity (window visibility GONE).
                mStopDialog = new Dialog(this);
                mStopDialog.show();
                Asker asker = new Asker();
                getFragmentManager().beginTransaction().add(asker, "asker").commitNow();
                asker.startActivityForResult(new android.content.Intent(this,
                        SecondActivity.class).putExtra("q", "result"), 3);
                break;
            }
            case 3: {
                // Back from Second, its result delivered to the fragment.
                log("restarted dialog window="
                        + mStopDialog.getWindow().getDecorView().getWindowVisibility());
                mStopDialog.dismiss();
                mStopDialog = null;
                sPending = createPendingResult(5,
                        new android.content.Intent().putExtra("a", "pending"),
                        android.app.PendingIntent.FLAG_ONE_SHOT);
                android.app.PendingIntent same = createPendingResult(5,
                        new android.content.Intent().putExtra("a", "other"),
                        android.app.PendingIntent.FLAG_NO_CREATE);
                log("pending same=" + (same == sPending) + " activity=" + sPending.isActivity());
                try {
                    sPending.send(this, 42, new android.content.Intent().putExtra("b", "x"));
                } catch (android.app.PendingIntent.CanceledException e) {
                    log("pending " + e);
                }
                break;
            }
            case 4: {
                // Resumed again after the pending result.
                String again;
                try {
                    sPending.send(43);
                    again = "sent";
                } catch (android.app.PendingIntent.CanceledException e) {
                    again = "Canceled";
                }
                log("pending again=" + again);
                base64();
                pressBack();
                break;
            }
            default:
                break;
        }
    }

    /**
     * Window modes (never multi-window or picture-in-picture), app start records (none kept,
     * listeners accepted), a notification's bubble metadata (stored) and fragment lifecycle
     * callbacks; startActivityIfNeeded for itself (not started).
     */
    private void modes() {
        android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
        java.util.function.Consumer<android.app.ApplicationStartInfo> listener =
                new java.util.function.Consumer<android.app.ApplicationStartInfo>() {
                    @Override
                    public void accept(android.app.ApplicationStartInfo info) {
                        log("start info " + info);
                    }
                };
        am.addApplicationStartInfoCompletionListener(getMainExecutor(), listener);
        am.removeApplicationStartInfoCompletionListener(listener);
        android.app.Notification.BubbleMetadata bubble =
                new android.app.Notification.BubbleMetadata.Builder("chat")
                        .setDesiredHeight(300).setAutoExpandBubble(true).build();
        android.app.Notification n = new android.app.Notification.Builder(this, "c")
                .setBubbleMetadata(bubble).build();
        String noTarget;
        try {
            new android.app.Notification.BubbleMetadata.Builder().build();
            noTarget = "built";
        } catch (NullPointerException e) {
            noTarget = "NullPointer";
        }
        final StringBuilder events = new StringBuilder();
        android.app.FragmentManager.FragmentLifecycleCallbacks callbacks =
                new android.app.FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentAttached(android.app.FragmentManager fm,
                            android.app.Fragment f, android.content.Context context) {
                        events.append(" attached");
                    }

                    @Override
                    public void onFragmentCreated(android.app.FragmentManager fm,
                            android.app.Fragment f, Bundle state) {
                        events.append(" created");
                    }

                    @Override
                    public void onFragmentResumed(android.app.FragmentManager fm,
                            android.app.Fragment f) {
                        events.append(" resumed:" + f.getTag());
                    }
                };
        getFragmentManager().registerFragmentLifecycleCallbacks(callbacks, true);
        getFragmentManager().beginTransaction().add(new android.app.Fragment(), "headless")
                .commit();
        getFragmentManager().executePendingTransactions();
        getFragmentManager().unregisterFragmentLifecycleCallbacks(callbacks);
        log("fragments" + events);
        // Once the decor is attached: fragment views and action modes need the window.
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                containerFragments();
                members();
            }
        });
        log("modes multi=" + isInMultiWindowMode() + " pip=" + isInPictureInPictureMode()
                + " starts=" + am.getHistoricalProcessStartReasons(5).size()
                + " bubble=" + n.getBubbleMetadata().getShortcutId() + ","
                + n.getBubbleMetadata().getDesiredHeight() + ","
                + n.getBubbleMetadata().getAutoExpandBubble() + ","
                + n.getBubbleMetadata().isNotificationSuppressed() + " noTarget=" + noTarget
                + " ifNeeded=" + startActivityIfNeeded(
                        new android.content.Intent(this, MiscActivity.class), 1));
    }

    /** A fragment with a view, as {@link #containerFragments} adds them. */
    public static class Shown extends android.app.Fragment {
        static final StringBuilder sEvents = new StringBuilder();

        @Override
        public android.view.View onCreateView(android.view.LayoutInflater inflater,
                android.view.ViewGroup container, Bundle state) {
            sEvents.append(" view:").append(getTag()).append(container != null ? "+parent" : "");
            android.view.View v = new android.view.View(inflater.getContext());
            v.setTag(getTag());
            return v;
        }

        @Override
        public void onDestroyView() {
            super.onDestroyView();
            sEvents.append(" destroyView:").append(getTag());
        }
    }

    /**
     * Fragments in a container: add puts the view in it, replace takes the old one down
     * (onDestroyView, view out, detached) and puts the new one in, remove empties it.
     */
    private void containerFragments() {
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setId(android.view.View.generateViewId());
        addContentView(box, new android.view.ViewGroup.LayoutParams(10, 10));
        android.app.FragmentManager fm = getFragmentManager();
        Shown a = new Shown();
        fm.beginTransaction().add(box.getId(), a, "a").commit();
        fm.executePendingTransactions();
        String added = (a.getView().getParent() == box) + "," + (a.getId() == box.getId()) + ","
                + (fm.findFragmentById(box.getId()) == a) + "," + a.isVisible();
        Shown b = new Shown();
        fm.beginTransaction().replace(box.getId(), b, "b").commit();
        fm.executePendingTransactions();
        String replaced = a.isAdded() + "," + (a.getView() == null) + "," + box.getChildCount()
                + "," + box.getChildAt(0).getTag() + "," + (fm.findFragmentById(box.getId()) == b);
        fm.beginTransaction().remove(b).commit();
        fm.executePendingTransactions();
        log("fragments container" + Shown.sEvents + " added=" + added + " replaced=" + replaced
                + " removed=" + box.getChildCount() + "," + b.isRemoving() + ","
                + fm.findFragmentById(box.getId()));
        // A fragment with an options menu adds its items to the Activity's menu and gets
        // their clicks; with its menu hidden it adds none.
        WithMenu m = new WithMenu();
        fm.beginTransaction().add(m, "menu").commit();
        fm.executePendingTransactions();
        android.view.Menu menu = new android.widget.PopupMenu(this, box).getMenu();
        boolean shown = onCreatePanelMenu(android.view.Window.FEATURE_OPTIONS_PANEL, menu);
        boolean selected = onMenuItemSelected(android.view.Window.FEATURE_OPTIONS_PANEL,
                menu.findItem(4242));
        m.setMenuVisibility(false);
        android.view.Menu hidden = new android.widget.PopupMenu(this, box).getMenu();
        onCreatePanelMenu(android.view.Window.FEATURE_OPTIONS_PANEL, hidden);
        log("fragments menu shown=" + shown + " item=" + (menu.findItem(4242) != null)
                + " selected=" + selected + " picked=" + m.picked + " hidden="
                + (hidden.findItem(4242) == null));
        dialogFragments(fm);
    }

    /**
     * A DialogFragment shows its view in its dialog while started; dismissing it (or its
     * dialog) removes the fragment. Target fragments are kept.
     */
    private void dialogFragments(android.app.FragmentManager fm) {
        android.app.DialogFragment d = new android.app.DialogFragment() {
            @Override
            public android.view.View onCreateView(android.view.LayoutInflater inflater,
                    android.view.ViewGroup container, Bundle state) {
                android.view.View v = new android.view.View(inflater.getContext());
                v.setTag("content");
                return v;
            }
        };
        d.show(fm, "dialog");
        fm.executePendingTransactions();
        android.app.Dialog dialog = d.getDialog();
        String shown = d.getShowsDialog() + "," + dialog.isShowing() + ","
                + (dialog.findViewById(android.R.id.content) != null
                        && d.getView().getParent() != null);
        d.dismiss();
        fm.executePendingTransactions();
        String dismissed = dialog.isShowing() + "," + d.getDialog() + "," + d.isAdded();
        final android.app.DialogFragment e = new android.app.DialogFragment();
        e.show(fm, "user");
        fm.executePendingTransactions();
        e.getDialog().dismiss(); // as the user closing it; the listener runs from the queue
        final String first = "fragments dialog shown=" + shown + " dismissed=" + dismissed;
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                getFragmentManager().executePendingTransactions();
                android.app.Fragment target = new android.app.Fragment();
                e.setTargetFragment(target, 7);
                log(first + " user=" + e.isAdded() + " target="
                        + (e.getTargetFragment() == target) + "," + e.getTargetRequestCode());
            }
        });
    }

    /** A fragment adding one options-menu item, id 4242. */
    public static class WithMenu extends android.app.Fragment {
        boolean picked;

        @Override
        public void onCreate(Bundle state) {
            super.onCreate(state);
            setHasOptionsMenu(true);
        }

        @Override
        public void onCreateOptionsMenu(android.view.Menu menu, android.view.MenuInflater inflater) {
            menu.add(0, 4242, 0, "Fragment item");
        }

        @Override
        public boolean onOptionsItemSelected(android.view.MenuItem item) {
            picked = item.getItemId() == 4242;
            return picked;
        }
    }

    private int mModeRequests;

    @Override
    public android.view.ActionMode onWindowStartingActionMode(
            android.view.ActionMode.Callback callback, int type) {
        mModeRequests++;
        return super.onWindowStartingActionMode(callback, type);
    }

    /**
     * Activity options (recorded into their bundle), an action mode asked of the window
     * callback (started in the decor action bar), and the members a desktop has no use for (lock screen, touch outside, backup,
     * legacy media buttons): accepted without effect.
     */
    private void members() {
        Bundle custom = android.app.ActivityOptions.makeCustomAnimation(this, 1, 2).toBundle();
        android.view.ActionMode mode = startActionMode(new android.view.ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(android.view.ActionMode m, android.view.Menu menu) {
                return true;
            }

            @Override
            public boolean onPrepareActionMode(android.view.ActionMode m, android.view.Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(android.view.ActionMode m,
                    android.view.MenuItem item) {
                return false;
            }

            @Override
            public void onDestroyActionMode(android.view.ActionMode m) {
            }
        });
        setShowWhenLocked(true);
        setInheritShowWhenLocked(true);
        setTurnScreenOn(true);
        setFinishOnTouchOutside(true);
        android.app.backup.BackupManager backup = new android.app.backup.BackupManager(this);
        backup.dataChanged();
        android.app.backup.BackupManager.dataChanged(getPackageName());
        android.media.AudioManager audio = getSystemService(android.media.AudioManager.class);
        android.content.ComponentName receiver =
                new android.content.ComponentName(this, MiscActivity.class);
        audio.registerMediaButtonEventReceiver(receiver);
        audio.unregisterMediaButtonEventReceiver(receiver);
        log("members options=" + custom.getInt("android:activity.animType") + ","
                + custom.getInt("android:activity.animEnterRes") + ","
                + custom.getInt("android:activity.animExitRes") + " display="
                + android.app.ActivityOptions.makeBasic().setLaunchDisplayId(0)
                        .getLaunchDisplayId()
                + " actionMode=" + (mode != null ? mode.getType() : null) + "," + mModeRequests
                + " restore=" + backup.requestRestore(null));
        // The primary mode shows in the decor action bar's context bar; finished here, or
        // Back would finish it before the Activity (AOSP DecorView).
        if (mode != null) {
            mode.finish();
        }
        desktop();
        android.app.PendingIntent pending = android.app.PendingIntent.getActivity(this, 0,
                new android.content.Intent(this, SecondActivity.class).putExtra("q", "result"),
                android.app.PendingIntent.FLAG_IMMUTABLE);
        try {
            startIntentSenderForResult(pending.getIntentSender(), 9, null, 0, 0, 0);
        } catch (android.content.IntentSender.SendIntentException e) {
            log("intent sender " + e);
        }
    }

    /**
     * What a desktop window answers: no picture-in-picture, bubbles or voice interaction;
     * immersive mode stored; per-Activity preferences; a splash screen object; the state dump;
     * trackball events unhandled.
     */
    private void desktop() {
        boolean pip = enterPictureInPictureMode((android.app.PictureInPictureParams) null);
        enterPictureInPictureMode();
        setPictureInPictureParams(null);
        boolean manifestImmersive = isImmersive();
        setImmersive(true);
        getPreferences(MODE_PRIVATE).edit().putInt("x", 1).commit();
        java.io.StringWriter dump = new java.io.StringWriter();
        java.io.PrintWriter writer = new java.io.PrintWriter(dump);
        dump("  ", null, writer, new String[0]);
        writer.flush();
        String state = dump.toString();
        android.view.MotionEvent ball = android.view.MotionEvent.obtain(0, 0,
                android.view.MotionEvent.ACTION_MOVE, 1, 0, 0);
        log("desktop pip=" + pip + "," + getMaxNumPictureInPictureActions() + " bubble="
                + isLaunchedFromBubble() + " voice=" + getVoiceInteractor() + ","
                + isVoiceInteraction() + "," + isVoiceInteractionRoot() + ","
                + isLocalVoiceInteractionSupported() + " immersive=" + manifestImmersive + ","
                + isImmersive() + " prefs=" + getSharedPreferences("MiscActivity", MODE_PRIVATE)
                        .getInt("x", 0)
                + " splash=" + (getSplashScreen() == getSplashScreen()) + " dump="
                + state.startsWith("  Local Activity ") + ","
                + state.contains("    mResumed=true mStopped=false mFinished=false")
                + " trackball=" + dispatchTrackballEvent(ball));
        ball.recycle();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        log("onActivityResult " + requestCode + " " + resultCode + " "
                + (data != null ? data.getStringExtra("a") : null));
    }

    /** Started Second for its result, which comes back here, not to the Activity. */
    public static class Asker extends android.app.Fragment {
        @Override
        public void onActivityResult(int requestCode, int resultCode,
                android.content.Intent data) {
            ((MiscActivity) getActivity()).log("fragment result " + requestCode + " "
                    + resultCode + " " + data.getStringExtra("a"));
        }
    }

    /**
     * sun.misc.BASE64Encoder/Decoder (Android libcore; the translator renames them to the
     * framework's): 60 bytes take a full line (76 characters, then a line break) and a short
     * one, which only encodeBuffer ends; decoding gives the bytes back.
     */
    private void base64() {
        byte[] data = new byte[60];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 7);
        }
        sun.misc.BASE64Encoder encoder = new sun.misc.BASE64Encoder();
        String plain = encoder.encode(data);
        String buffer = encoder.encodeBuffer(data);
        String round;
        try {
            round = String.valueOf(java.util.Arrays.equals(data,
                    new sun.misc.BASE64Decoder().decodeBuffer(buffer)));
        } catch (java.io.IOException e) {
            round = e.toString();
        }
        log("base64 class=" + encoder.getClass().getName() + " encode=" + plain.length() + ","
                + plain.indexOf('\n') + " buffer=" + buffer.length() + ","
                + buffer.endsWith("\n") + " round=" + round + " short="
                + encoder.encode(new byte[] {1, 2, 3}));
    }

    /** Calls the panel callbacks as the window does; the options menu has one item. */
    private void panels() {
        android.view.Menu menu = new android.widget.PopupMenu(this, getWindow().getDecorView())
                .getMenu();
        final int options = android.view.Window.FEATURE_OPTIONS_PANEL;
        final int context = android.view.Window.FEATURE_CONTEXT_MENU;
        java.util.List<android.view.KeyboardShortcutGroup> shortcuts = new java.util.ArrayList<>();
        log("panels view=" + onCreatePanelView(options)
                + " create=" + onCreatePanelMenu(options, menu) + "/" + onCreatePanelMenu(context, menu)
                + " items=" + menu.size()
                + " prepare=" + onPreparePanel(options, null, menu) + "/"
                + onPreparePanel(context, null, menu)
                + " opened=" + onMenuOpened(options, menu)
                + " mode=" + onWindowStartingActionMode(DECLINED_MODE)
                + " search=" + onSearchRequested());
        onActionModeStarted(null);
        onActionModeFinished(null);
        onPointerCaptureChanged(true);
        onProvideKeyboardShortcuts(shortcuts, menu, 0);
        log("panels selected=" + onMenuItemSelected(options, menu.getItem(0))
                + " shortcuts=" + shortcuts.size());
        onPanelClosed(options, menu);
    }

    /**
     * setDefaultKeyMode: unhandled keys are dropped by default; in shortcut mode Ctrl+letter runs
     * the options menu item with that shortcut; a bad mode is refused. Key shortcut dispatch
     * from the decor reaches the options menu in any mode.
     */
    private void keys() {
        // Ctrl+F: an alphabetic shortcut's default modifier is Ctrl.
        android.view.KeyEvent f = new android.view.KeyEvent(0, 0,
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_F, 0,
                android.view.KeyEvent.META_CTRL_ON);
        android.view.KeyEvent g = new android.view.KeyEvent(0, 0,
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_G, 0,
                android.view.KeyEvent.META_CTRL_ON);
        boolean disabled = onKeyDown(f.getKeyCode(), f);
        setDefaultKeyMode(DEFAULT_KEYS_SHORTCUT);
        boolean other = onKeyDown(g.getKeyCode(), g);
        boolean shortcut = onKeyDown(f.getKeyCode(), f);
        String bad;
        try {
            setDefaultKeyMode(9);
            bad = "ok";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        setDefaultKeyMode(DEFAULT_KEYS_DISABLE);
        // A Ctrl chord the views leave goes through the decor to the Activity, then the
        // options menu's shortcuts.
        boolean decor = getWindow().getDecorView().dispatchKeyShortcutEvent(f);
        boolean decorOther = getWindow().getDecorView().dispatchKeyShortcutEvent(g);
        log("keys disabled=" + disabled + " other=" + other + " shortcut=" + shortcut
                + " bad=" + bad + " decor=" + decor + "," + decorOther);
    }

    @Override
    public boolean onKeyShortcut(int keyCode, android.view.KeyEvent event) {
        log("onKeyShortcut " + keyCode);
        return super.onKeyShortcut(keyCode, event);
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        menu.add(0, 5, 0, "Five").setAlphabeticShortcut('f');
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == 4242) {
            return false; // the fragment's item: left to the fragment
        }
        log("onOptionsItemSelected " + item.getItemId());
        return true;
    }

    @Override
    public void onOptionsMenuClosed(android.view.Menu menu) {
        log("onOptionsMenuClosed " + menu.size());
    }

    private String missingDialog(int id) {
        try {
            dismissDialog(id);
            return "ok";
        } catch (IllegalArgumentException e) {
            return "IllegalArgument";
        }
    }

    @Override
    protected Dialog onCreateDialog(int id, Bundle args) {
        log("onCreateDialog " + id + " args=" + (args != null ? args.getString("v") : null));
        if (id != 1) {
            return super.onCreateDialog(id, args);
        }
        Dialog d = new AlertDialog.Builder(this).setTitle("Managed").setMessage("one").create();
        mDialogs.put(id, d);
        return d;
    }

    @Override
    protected void onPrepareDialog(int id, Dialog dialog, Bundle args) {
        super.onPrepareDialog(id, dialog, args);
        log("onPrepareDialog " + id + " args=" + (args != null ? args.getString("v") : null)
                + " owner=" + (dialog.getOwnerActivity() == this));
    }
}
