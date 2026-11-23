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
 * snapshots). With -Dpopup.crash=1 the PopupMenu's Gamma item throws (for the explorer
 * check). With -Dpopup.actionbar=1 the Activity runs on Theme.Material.Light, whose window
 * decor has the framework action bar: the label as title, a subtitle, the up button and an
 * options menu with one action item and two overflow items. With -Dpopup.picker=date or =time
 * a DatePickerDialog (on 2025-03-14) or a 12-hour TimePickerDialog (at 9:30) opens from
 * onCreate; the date or time OK delivers is logged. With -Dpopup.prefs=probe or =live it
 * starts {@link PrefsActivity} instead and finishes.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Popup";
    private int mDialogs;
    private int mMenus;
    private long mToastShownAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        final boolean actionBar = System.getProperty("popup.actionbar") != null;
        if (actionBar) {
            setTheme(android.R.style.Theme_Material_Light);
        }
        super.onCreate(savedInstanceState);
        if (System.getProperty("popup.prefs") != null) {
            startActivity(new android.content.Intent(this, PrefsActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        if (actionBar) {
            getActionBar().setSubtitle("Sub");
            getActionBar().setDisplayHomeAsUpEnabled(true);
            Log.d(TAG, "action bar " + getActionBar().getTitle() + " options="
                    + getActionBar().getDisplayOptions());
        }
        findViewById(R.id.dialog).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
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
                showMenu(v);
            }
        });
        findViewById(R.id.popup).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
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
        if (System.getProperty("popup.permission") != null) {
            requestPermissions(new String[] {"android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.CAMERA"}, 7);
        }
        final String picker = System.getProperty("popup.picker");
        if ("date".equals(picker)) {
            showDatePicker();
        } else if ("time".equals(picker)) {
            showTimePicker();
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

    private void showMenu(View anchor) {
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
}
