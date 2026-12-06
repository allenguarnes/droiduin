package com.example.popup;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.ContextMenu;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

/**
 * Sub-window test app: the buttons open an AlertDialog, a PopupMenu, a PopupWindow and a
 * Toast, and a list's rows and the Toast button have a context menu (long-press, or a right
 * click); every outcome is logged with tag
 * "Popup" (dismissals numbered, the toast's time on screen in ms). A long-press on the Popup
 * button opens an elevated, non-focusable PopupWindow whose shadow lies over the Menu button.
 * A long-press on the Dialog button opens a dialog with an EditText, whose text OK logs, and a
 * Spinner, whose dropdown (a popup of the dialog) logs the picked item. With
 * -Dpopup.dialog=1 the dialog opens from onCreate (for headless
 * snapshots); with -Dpopup.hold=<ms> too, a pre-draw listener cancels the Activity's draws for
 * that long, as a splash screen's keep-on-screen condition does. With -Dpopup.crash=1 the PopupMenu's Gamma item throws (for the explorer
 * check), and the four buttons throw when clicked before onCreate's background work is done:
 * a thread computing for 500 ms, then posting its result, as an app loads its database. With -Dpopup.actionbar=1 the Activity runs on Theme.Material.Light, whose window
 * decor has the framework action bar: the label as title, a subtitle, the up button and an
 * options menu with one action item and two overflow items; it binds {@link BoundService}
 * in onCreate and logs the connection and each menu preparation. With -Dpopup.picker=date or =time
 * a DatePickerDialog (on 2025-03-14) or a 12-hour TimePickerDialog (at 9:30) opens from
 * onCreate; the date or time OK delivers is logged. With -Dpopup.prefs=probe or =live it
 * starts {@link PrefsActivity} instead and finishes. With -Dpopup.toolbar=1 it runs
 * {@link ToolbarCheck} instead, with -Dpopup.decor=<mode> {@link DecorCheck}. With -Dpopup.media=1 a MediaController
 * anchored to the content runs through {@link #showMediaController} and stays up; with
 * -Dpopup.media=live it is only shown, for real input. With -Dpopup.location=1 a drop-down
 * PopupWindow, a popup nested in it and one at a fixed place log their content views' screen
 * and window locations ({@link #showLocationPopups}). With -Dpopup.fixed=1 a dialog on the
 * FixedSize dialog theme logs its size; with -Dpopup.dialogactivity=1 a dialog-themed
 * {@link DialogActivity} starts over this one, with -Dpopup.translucent=1 a
 * {@link TranslucentActivity} showing a dialog. With -Dpopup.stacking=1 windows open in an
 * order that tests their stacking ({@link #showStacking}). With -Dpopup.permission=1 it
 * asks for location and camera ({@link #onRequestPermissionsResult}), its pauses and resumes
 * logged too. With -Dpopup.cover a dialog shows with a {@link CoverActivity} started over this
 * one ({@link #showCovered}).
 */
public class MainActivity extends Activity {
    private static final String TAG = "Popup";
    private int mDialogs;
    private int mMenus;
    /** The full-window dialog that takes no input, while shown. */
    private android.app.Dialog mNoInput;
    private long mToastShownAt;
    /** The action bar mode's service is connected. */
    private boolean mServiceConnected;
    /** False while the -Dpopup.crash=1 background work runs. */
    private boolean mLoaded = true;
    /** The -Dpopup.cover dialog and Activity were shown. */
    private boolean mCovered;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        final boolean actionBar = System.getProperty("popup.actionbar") != null;
        if (actionBar) {
            setTheme(android.R.style.Theme_Material_Light);
        }
        final String decor = System.getProperty("popup.decor");
        if (decor != null) {
            DecorCheck.theme(this, decor);
        }
        super.onCreate(savedInstanceState);
        if (actionBar) {
            // As apps that build their content once a service of theirs is connected (Ghost
            // Commander): the menu is first prepared after the connection, as on Android.
            bindService(new android.content.Intent(this, BoundService.class),
                    new android.content.ServiceConnection() {
                        @Override
                        public void onServiceConnected(android.content.ComponentName name,
                                android.os.IBinder service) {
                            mServiceConnected = true;
                            Log.d(TAG, "service connected");
                        }

                        @Override
                        public void onServiceDisconnected(android.content.ComponentName name) {
                        }
                    }, BIND_AUTO_CREATE);
        }
        if (decor != null) {
            DecorCheck.run(this, decor);
            return;
        }
        if (System.getProperty("popup.toolbar") != null) {
            ToolbarCheck.run(this);
            return;
        }
        if (System.getProperty("popup.prefs") != null) {
            startActivity(new android.content.Intent(this, PrefsActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        if (System.getProperty("popup.crash") != null) {
            loadInBackground();
        }
        if (actionBar) {
            getActionBar().setSubtitle("Sub");
            getActionBar().setDisplayHomeAsUpEnabled(true);
            Log.d(TAG, "action bar " + getActionBar().getTitle() + " options="
                    + getActionBar().getDisplayOptions());
        }
        findViewById(R.id.dialog).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requireLoaded();
                showDialog();
            }
        });
        findViewById(R.id.dialog).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showEditDialog();
                return true;
            }
        });
        findViewById(R.id.menu).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requireLoaded();
                showMenu(v);
            }
        });
        findViewById(R.id.popup).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requireLoaded();
                showPopup(v);
            }
        });
        findViewById(R.id.popup).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showShadowPopup(v);
                return true;
            }
        });
        findViewById(R.id.toast).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requireLoaded();
                showToast();
            }
        });
        ListView list = findViewById(R.id.list);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1,
                new String[] {"One", "Two", "Three"}));
        registerForContextMenu(list);
        // A secondary (right) mouse press opens it too, without clicking the button.
        registerForContextMenu(findViewById(R.id.toast));
        if (System.getProperty("popup.dialog") != null) {
            showDialog();
        }
        final String hold = System.getProperty("popup.hold");
        if (hold != null) {
            // As androidx SplashScreen's keep-on-screen condition: the Activity's draws are
            // canceled until the time is up, while a dialog shows.
            final long until = android.os.SystemClock.uptimeMillis() + Long.parseLong(hold);
            final View content = findViewById(android.R.id.content);
            content.getViewTreeObserver().addOnPreDrawListener(
                    new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            if (android.os.SystemClock.uptimeMillis() < until) {
                                return false;
                            }
                            content.getViewTreeObserver().removeOnPreDrawListener(this);
                            Log.d(TAG, "hold released");
                            return true;
                        }
                    });
        }
        if (System.getProperty("popup.location") != null) {
            showLocationPopups();
        }
        if (System.getProperty("popup.stacking") != null) {
            showStacking();
        }
        if (System.getProperty("popup.media") != null) {
            showMediaController("live".equals(System.getProperty("popup.media")));
        }
        if (System.getProperty("popup.permission") != null) {
            requestPermissions(new String[] {"android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.CAMERA"}, 7);
        }
        if (System.getProperty("popup.wrapdialog") != null) {
            showWrapDialog();
        }
        if (System.getProperty("popup.fixed") != null) {
            showFixedSizeDialog();
        }
        if (System.getProperty("popup.dialogactivity") != null) {
            startActivity(new android.content.Intent(this, DialogActivity.class));
        }
        if (System.getProperty("popup.translucent") != null) {
            startActivity(new android.content.Intent(this, TranslucentActivity.class));
        }
        final String cover = System.getProperty("popup.cover");
        if (cover != null && cover.startsWith("create")) {
            showCovered(cover);
        } else if (cover != null && cover.startsWith("post")) {
            getWindow().getDecorView().post(new Runnable() {
                @Override
                public void run() {
                    showCovered(cover);
                }
            });
        }
        final String picker = System.getProperty("popup.picker");
        if ("date".equals(picker)) {
            showDatePicker();
        } else if ("time".equals(picker)) {
            showTimePicker();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        final String cover = System.getProperty("popup.cover");
        if (cover != null && cover.startsWith("resume") && !mCovered) {
            showCovered(cover);
        }
        if (System.getProperty("popup.permission") != null) {
            Log.d(TAG, "resume");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (System.getProperty("popup.permission") != null) {
            Log.d(TAG, "pause");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        Log.d(TAG, "permissions " + requestCode + " " + java.util.Arrays.toString(permissions)
                + " " + java.util.Arrays.toString(grantResults) + " location="
                + checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") + " rationale="
                + shouldShowRequestPermissionRationale("android.permission.CAMERA"));
    }

    private void showDatePicker() {
        DatePickerDialog dialog = new DatePickerDialog(this,
                new DatePickerDialog.OnDateSetListener() {
                    @Override
                    public void onDateSet(DatePicker view, int year, int month, int day) {
                        Log.d(TAG, "date set " + year + "-" + (month + 1) + "-" + day);
                    }
                }, 2025, 2, 14);
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Log.d(TAG, "date picker shown");
            }
        });
        dialog.show();
    }

    /**
     * As Compose's Dialog: a non-floating theme, the window's width set to WRAP_CONTENT and
     * content that fills whatever width it gets, which is config_prefDialogWidth.
     */
    private void showWrapDialog() {
        android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_Material_Light_NoActionBar);
        dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        View content = new View(this) {
            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                Log.d(TAG, "wrap dialog width=" + (r - l));
            }
        };
        dialog.setContentView(content, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 100));
        dialog.show();
    }

    private void showTimePicker() {
        TimePickerDialog dialog = new TimePickerDialog(this,
                new TimePickerDialog.OnTimeSetListener() {
                    @Override
                    public void onTimeSet(TimePicker view, int hour, int minute) {
                        Log.d(TAG, "time set " + hour + ":" + minute);
                    }
                }, 9, 30, false);
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                Log.d(TAG, "time picker shown");
            }
        });
        dialog.show();
    }

    private void loadInBackground() {
        mLoaded = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                long end = System.nanoTime() + 500_000_000L;
                long n = 0;
                while (System.nanoTime() < end) {
                    n++;
                }
                final long result = n;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        mLoaded = result > 0;
                    }
                });
            }
        }, "loader").start();
    }

    private void requireLoaded() {
        if (!mLoaded) {
            throw new IllegalStateException("clicked before the background work");
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (getActionBar() == null) {
            return false;
        }
        getMenuInflater().inflate(R.menu.options, menu);
        Log.d(TAG, "options menu created");
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        Log.d(TAG, "options menu prepared, service connected " + mServiceConnected);
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        Log.d(TAG, "option " + (item.getItemId() == android.R.id.home ? "home"
                : item.getTitle()));
        return true;
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo info) {
        if (v.getId() == R.id.toast) {
            menu.setHeaderTitle("Button");
            menu.add(Menu.NONE, 3, Menu.NONE, "Copy");
            Log.d(TAG, "context menu for button");
            return;
        }
        AdapterView.AdapterContextMenuInfo item = (AdapterView.AdapterContextMenuInfo) info;
        menu.setHeaderTitle("Row " + item.position);
        menu.add(Menu.NONE, 1, Menu.NONE, "Edit");
        menu.add(Menu.NONE, 2, Menu.NONE, "Delete");
        Log.d(TAG, "context menu for " + item.position);
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        if (item.getItemId() == 3) {
            Log.d(TAG, "context Copy");
            return true;
        }
        AdapterView.AdapterContextMenuInfo info =
                (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        Log.d(TAG, "context " + item.getTitle() + " position=" + info.position + " id="
                + info.id + " target=" + ((TextView) info.targetView).getText());
        return true;
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
        Log.d(TAG, "context menu closed");
    }

    /**
     * -Dpopup.cover=<when>[,translucent][,plain][,finish]: shows a dialog (the AlertDialog, or
     * with "plain" a Dialog with a green content view) and in the same message starts a
     * {@link CoverActivity} over this one (translucent with "translucent"; finishing itself
     * when resumed with "finish"), from onCreate ("create"), onResume ("resume") or a message
     * posted from onCreate ("post"). Once the cover is gone the dialog shows over this
     * Activity and takes input, as on Android.
     */
    private void showCovered(String cover) {
        mCovered = true;
        if (cover.contains("plain")) {
            final android.app.Dialog d = new android.app.Dialog(this);
            View green = new View(this);
            green.setBackgroundColor(0xff2e7d32);
            green.setMinimumWidth(300);
            green.setMinimumHeight(200);
            green.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Log.d(TAG, "plain dialog clicked");
                    d.dismiss();
                }
            });
            d.setContentView(green);
            d.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface di) {
                    Log.d(TAG, "plain dialog dismissed");
                }
            });
            d.show();
            Log.d(TAG, "plain dialog shown");
        } else {
            showDialog();
        }
        startActivity(new android.content.Intent(this, cover.contains("translucent")
                ? CoverActivity.Translucent.class : CoverActivity.class));
    }

    private void showDialog() {
        DialogInterface.OnClickListener buttons = new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                Log.d(TAG, which == DialogInterface.BUTTON_POSITIVE ? "dialog OK" : "dialog Cancel");
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Title")
                .setMessage("Message text")
                .setPositiveButton("OK", buttons)
                .setNegativeButton("Cancel", buttons)
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface d) {
                        Log.d(TAG, "dialog canceled");
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface d) {
                        Log.d(TAG, "dialog dismissed " + ++mDialogs);
                    }
                })
                .create();
        dialog.show();
        Log.d(TAG, "dialog shown");
    }

    /**
     * A dialog on the framework's (hidden) Theme.Material.Light.Dialog.FixedSize, whose fixed
     * width (100 %, minor) and height (80 %, major) attributes size its window; logs its size.
     */
    private void showFixedSizeDialog() {
        final int theme = getResources().getIdentifier("Theme.Material.Light.Dialog.FixedSize",
                "style", "android");
        final android.app.Dialog dialog = new android.app.Dialog(this, theme);
        TextView text = new TextView(dialog.getContext());
        text.setText("Fixed size");
        dialog.setContentView(text);
        dialog.show();
        final View decor = dialog.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        decor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        Log.d(TAG, "fixed dialog " + decor.getWidth() + "x" + decor.getHeight());
                    }
                });
    }

    /** A dialog with an EditText (focused), whose text OK logs, and a Spinner. */
    private void showEditDialog() {
        final EditText edit = new EditText(this);
        edit.setSingleLine();
        Spinner spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                new String[] {"Red", "Green", "Blue"}));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Log.d(TAG, "spinner " + parent.getItemAtPosition(position));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(edit);
        content.addView(spinner);
        new AlertDialog.Builder(this)
                .setTitle("Name")
                .setView(content)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Log.d(TAG, "edit OK text=" + edit.getText());
                    }
                })
                .show();
        edit.requestFocus();
        Log.d(TAG, "edit dialog shown");
    }

    /**
     * A full-window dialog that takes no input (FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE set
     * before it shows, as androidx DialogFragment's STYLE_NO_INPUT does): presses go through
     * it to the Activity below. The Menu button dismisses it.
     */
    private void showNoInputDialog() {
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        TextView content = new TextView(this);
        content.setText("No input");
        dialog.setContentView(content);
        android.view.Window window = dialog.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.show();
        mNoInput = dialog;
        Log.d(TAG, "input-less dialog shown");
    }

    private void showMenu(View anchor) {
        if (mNoInput != null) {
            mNoInput.dismiss();
            mNoInput = null;
            Log.d(TAG, "input-less dialog dismissed");
        }
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.inflate(R.menu.popup);
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                Log.d(TAG, "menu " + item.getTitle());
                if (System.getProperty("popup.crash") != null
                        && item.getItemId() == R.id.gamma) {
                    throw new IllegalStateException("planted crash");
                }
                return true;
            }
        });
        menu.setOnDismissListener(new PopupMenu.OnDismissListener() {
            @Override
            public void onDismiss(PopupMenu m) {
                Log.d(TAG, "menu dismissed " + ++mMenus);
            }
        });
        menu.show();
        Log.d(TAG, "menu shown");
    }

    /**
     * A PopupWindow with a rounded, half-transparent green background. Its text redraws for
     * the first frames, so every buffer of the surface gets drawn more than once: a translucent
     * pixel must keep its color, and the corners must show the window behind.
     */
    private void showPopup(View anchor) {
        float density = getResources().getDisplayMetrics().density;
        TextView content = new TextView(this) {
            private int mFrames;

            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                if (++mFrames < 20) {
                    postInvalidateOnAnimation();
                }
            }
        };
        content.setText("Popup window");
        content.setTextColor(Color.WHITE);
        content.setGravity(Gravity.CENTER);
        PopupWindow popup = new PopupWindow(content, Math.round(200 * density),
                Math.round(100 * density), true);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x802e7d32);
        background.setCornerRadius(16 * density);
        popup.setBackgroundDrawable(background);
        popup.setOutsideTouchable(true);
        popup.setOnDismissListener(new PopupWindow.OnDismissListener() {
            @Override
            public void onDismiss() {
                Log.d(TAG, "popup dismissed");
            }
        });
        popup.showAsDropDown(anchor);
        Log.d(TAG, "popup shown");
    }

    /**
     * A white, elevated (16 dp), non-focusable PopupWindow over the top of the window: its
     * shadow falls on the Menu button, which a click there must reach. A click on it
     * dismisses it.
     */
    private void showShadowPopup(View anchor) {
        float density = getResources().getDisplayMetrics().density;
        TextView content = new TextView(this);
        content.setText("Shadow");
        content.setGravity(Gravity.CENTER);
        final PopupWindow popup = new PopupWindow(content, Math.round(200 * density),
                Math.round(80 * density), false);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        popup.setBackgroundDrawable(background);
        popup.setElevation(16 * density);
        content.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                popup.dismiss();
                Log.d(TAG, "shadow popup dismissed");
                showNoInputDialog();
            }
        });
        popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, Math.round(24 * density),
                Math.round(20 * density));
        Log.d(TAG, "shadow popup shown");
    }

    private void showToast() {
        // The application context, as apps often use: its own window service shows it.
        Toast toast = Toast.makeText(getApplicationContext(), R.string.toast,
                Toast.LENGTH_SHORT);
        toast.addCallback(new Toast.Callback() {
            @Override
            public void onToastShown() {
                mToastShownAt = SystemClock.uptimeMillis();
                Log.d(TAG, "toast shown");
            }

            @Override
            public void onToastHidden() {
                Log.d(TAG, "toast hidden after "
                        + (SystemClock.uptimeMillis() - mToastShownAt) + " ms");
            }
        });
        toast.show();
    }

    /**
     * A MediaController over a fake player (2:05 long, at 1:05): Back hides it, a 200 ms
     * timeout hides it, then shown for good, its play/pause button, a media key, fast forward
     * and next are used; each step and player call is logged. {@code live}: only shown.
     */
    private void showMediaController(final boolean live) {
        final android.widget.MediaController mc = new android.widget.MediaController(this);
        final boolean[] playing = {false};
        mc.setMediaPlayer(new android.widget.MediaController.MediaPlayerControl() {
            @Override public void start() {
                playing[0] = true;
                Log.d(TAG, "media start");
            }
            @Override public void pause() {
                playing[0] = false;
                Log.d(TAG, "media pause");
            }
            @Override public int getDuration() {
                return 125000;
            }
            @Override public int getCurrentPosition() {
                return 65000;
            }
            @Override public void seekTo(int pos) {
                Log.d(TAG, "media seek " + pos);
            }
            @Override public boolean isPlaying() {
                return playing[0];
            }
            @Override public int getBufferPercentage() {
                return 50;
            }
            @Override public boolean canPause() {
                return true;
            }
            @Override public boolean canSeekBackward() {
                return true;
            }
            @Override public boolean canSeekForward() {
                return true;
            }
            @Override public int getAudioSessionId() {
                return 0;
            }
        });
        mc.setPrevNextListeners(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "media next");
            }
        }, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "media prev");
            }
        });
        final View anchor = findViewById(android.R.id.content);
        mc.setAnchorView(anchor);
        anchor.post(new Runnable() {
            @Override
            public void run() {
                mc.show(0);
                if (live) {
                    Log.d(TAG, "media live");
                    return;
                }
                boolean shown = mc.isShowing();
                mc.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                        android.view.KeyEvent.KEYCODE_BACK));
                Log.d(TAG, "media shown=" + shown + " back=" + mc.isShowing());
                mc.show(200);
                anchor.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        Log.d(TAG, "media timeout=" + mc.isShowing());
                        mc.show(0);
                        View pause = mc.findViewById(id("pause"));
                        TextView current = mc.findViewById(id("time_current"));
                        TextView end = mc.findViewById(id("time"));
                        Log.d(TAG, "media time=" + current.getText() + "/" + end.getText()
                                + " button=" + pause.getContentDescription());
                        pause.performClick();
                        Log.d(TAG, "media button=" + pause.getContentDescription());
                        mc.dispatchKeyEvent(new android.view.KeyEvent(
                                android.view.KeyEvent.ACTION_DOWN,
                                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE));
                        mc.findViewById(id("ffwd")).performClick();
                        mc.findViewById(id("next")).performClick();
                        Log.d(TAG, "media button=" + pause.getContentDescription());
                        // Where it is on screen when attached again (before its window's
                        // first measure) and once laid out: at the bottom of the anchor.
                        mc.addOnAttachStateChangeListener(
                                new View.OnAttachStateChangeListener() {
                                    @Override
                                    public void onViewAttachedToWindow(View v) {
                                        mc.removeOnAttachStateChangeListener(this);
                                        logMediaLocation(mc, anchor);
                                    }

                                    @Override
                                    public void onViewDetachedFromWindow(View v) {
                                    }
                                });
                        mc.hide();
                        mc.show(0);
                        anchor.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                logMediaLocation(mc, anchor);
                            }
                        }, 300);
                    }
                }, 600);
            }
        });
    }

    /**
     * A red 100x40 PopupWindow dropped down below the Menu button at (10, 7), a blue 60x30 one
     * dropped down below the red one's content at (5, 3), and a green 50x20 one shown at
     * (30, 40) of the window: each content view's screen and window location and visible
     * display frame are logged, with the anchor's. Sizes are px (run at density 1).
     */
    private void showLocationPopups() {
        final View anchor = findViewById(R.id.menu);
        anchor.post(new Runnable() {
            @Override
            public void run() {
                final TextView first = new TextView(MainActivity.this);
                final PopupWindow drop = new PopupWindow(first, 100, 40, false);
                drop.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                        Color.RED));
                drop.showAsDropDown(anchor, 10, 7);
                final TextView second = new TextView(MainActivity.this);
                final PopupWindow nested = new PopupWindow(second, 60, 30, false);
                nested.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                        Color.BLUE));
                final TextView third = new TextView(MainActivity.this);
                final PopupWindow fixed = new PopupWindow(third, 50, 20, false);
                fixed.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                        Color.GREEN));
                fixed.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, 30, 40);
                first.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        nested.showAsDropDown(first, 5, 3);
                        second.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                logLocation("anchor", anchor);
                                logLocation("drop", first);
                                logLocation("nested", second);
                                logLocation("fixed", third);
                                Log.d(TAG, "location done");
                            }
                        }, 300);
                    }
                }, 300);
            }
        });
    }

    /**
     * Stacking as Android's window manager does it: a green PopupWindow on the Activity
     * (200x200 at 20,250), then a blue 300x300 dialog without dim, centered (60,300), which
     * covers it; then a yellow 80x80 PopupWindow dropped below a view in the dialog (at
     * 80,360), over the dialog; then a magenta 100x100 PopupWindow on the Activity at
     * 300,560, below the dialog. Dismissing the dialog dismisses the yellow popup; Escape then
     * finishes.
     */
    private void showStacking() {
        final View content = findViewById(android.R.id.content);
        content.post(new Runnable() {
            @Override
            public void run() {
                final PopupWindow under = colorPopup(Color.GREEN, 200, 200);
                under.showAtLocation(content, Gravity.TOP | Gravity.LEFT, 20, 250);
                content.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        showStackingDialog(content);
                    }
                }, 300);
            }
        });
    }

    private void showStackingDialog(final View content) {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        final android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        final View anchor = new View(this);
        frame.addView(anchor, new android.widget.FrameLayout.LayoutParams(40, 40));
        ((android.widget.FrameLayout.LayoutParams) anchor.getLayoutParams()).leftMargin = 20;
        ((android.widget.FrameLayout.LayoutParams) anchor.getLayoutParams()).topMargin = 20;
        dialog.setContentView(frame);
        final android.view.Window window = dialog.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLUE));
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setElevation(0);
        final PopupWindow over = colorPopup(Color.YELLOW, 80, 80);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                over.dismiss();
                Log.d(TAG, "stacking dialog dismissed");
            }
        });
        dialog.show();
        window.setLayout(300, 300);
        content.postDelayed(new Runnable() {
            @Override
            public void run() {
                over.showAsDropDown(anchor);
                colorPopup(Color.MAGENTA, 100, 100)
                        .showAtLocation(content, Gravity.TOP | Gravity.LEFT, 300, 560);
                content.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        Log.d(TAG, "stacking shown");
                    }
                }, 300);
            }
        }, 300);
    }

    private PopupWindow colorPopup(int color, int width, int height) {
        final PopupWindow popup = new PopupWindow(new View(this), width, height, false);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(color));
        return popup;
    }

    private static void logMediaLocation(View mc, View anchor) {
        int[] at = new int[2];
        int[] anchorAt = new int[2];
        mc.getLocationOnScreen(at);
        anchor.getLocationOnScreen(anchorAt);
        Log.d(TAG, "media at=" + at[0] + "," + at[1] + " anchor bottom="
                + (anchorAt[1] + anchor.getHeight()));
    }

    private static void logLocation(String name, View v) {
        int[] screen = new int[2];
        int[] window = new int[2];
        v.getLocationOnScreen(screen);
        v.getLocationInWindow(window);
        android.graphics.Rect frame = new android.graphics.Rect();
        v.getWindowVisibleDisplayFrame(frame);
        Log.d(TAG, "location " + name + " screen=" + screen[0] + "," + screen[1] + " window="
                + window[0] + "," + window[1] + " frame=" + frame.toShortString());
    }

    /** A framework id, as apps look up MediaController's buttons. */
    private int id(String name) {
        return getResources().getIdentifier(name, "id", "android");
    }
}
