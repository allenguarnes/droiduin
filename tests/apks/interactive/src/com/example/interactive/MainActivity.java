package com.example.interactive;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.Selection;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.util.TypedValue;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Manual input check: the Button counts clicks; key presses are echoed. With the system
 * property {@code interactive.clipboard} set, a focused EditText is added and clipboard
 * changes and the EditText's text are logged (tag {@code Clip}). With
 * {@code interactive.links}, the window shows two link TextViews at the top-left (tag
 * {@code Links}); with {@code interactive.back}, OnBackInvokedCallbacks take Back (tag
 * {@code Back}); the Activity opts in to them, so Back that none of its own takes finishes it
 * without {@code onBackPressed} (both logged, tag {@code Back}). With
 * {@code interactive.totask}, a callback moves the task to the back instead, as apps do on
 * their root screen, logs the answer and then finishes (tag {@code Back});
 * with {@code interactive.select}, a selectable (non-editable) TextView fills the
 * window's top-left and clipboard changes are logged (tag {@code Select}). With
 * {@code interactive.awake}, the digit keys 1 to 7 step through wake locks and
 * keep-screen-on (tag {@code Awake}, see {@link #awakeStep}). With {@code interactive.ime}, a
 * focused EditText is fed input method edits through the input method manager's display
 * entry, as the compositor's text-input events would be (tag {@code Ime}, see
 * {@link #driveIme}). With {@code interactive.cursor}, rows of views with pointer icons fill
 * the top of the window ({@link #showPointerIcons}). With {@code interactive.busy}, the first
 * click blocks the main thread for 10 s and later clicks log the hover moves the window saw
 * since the previous one (tag {@code Busy}, see {@link #watchHovers}). With
 * {@code interactive.window}, each layout logs the size the app sees and each touch down its
 * position (tag {@code Size}), and the R key toggles the requested orientation between
 * portrait and landscape. Where no input can be sent (a floating compositor), the value
 * {@code turn} requests portrait a second after the Activity starts and finishes a second
 * after that, and {@code exit} only finishes a second after it starts. With
 * {@code interactive.drag}, a row of chips scrolls sideways ({@link #showChipRow}, tag
 * {@code Drag}). With {@code interactive.pull}, a stand-in for a Compose pull-to-refresh
 * list sits above a plain Button ({@link #showPull}, tag {@code Pull}). With
 * {@code interactive.close}, the Activity starts {@link CloseService} and
 * a click starts {@link SecondActivity}; both Activities log their destruction (tag
 * {@code Close}), and the main one's {@code onDestroy} applies a SharedPreferences write
 * ({@code close.xml}: {@code destroyed} = {@code main}); a non-daemon HandlerThread the app
 * never quits stays in its native poll, and a shutdown hook would log {@code shutdown hook}
 * (an app process ends as Android kills it: neither waits for that thread nor runs hooks). With {@code interactive.spin}, an indeterminate ProgressBar spins under the
 * Button; a number is how long, in ms, before the Activity finishes. With
 * {@code interactive.overlay}, the Activity starts {@link OverlayService}, which shows an
 * overlay window and finishes the Activity (tag {@code Overlay}). With
 * {@code interactive.cover}, a full-size window covers the Activity once it is shown
 * ({@link CoverWindow}). With {@code interactive.layouts}, the input method's subtypes are
 * logged at start and on each {@code ACTION_INPUT_METHOD_CHANGED} and
 * {@code selected_input_method_subtype} change (tag {@code Layouts}, see {@link #logLayouts}).
 * With {@code interactive.enter}, text fields check what Enter does ({@link EnterFields}).
 * With {@code interactive.multitouch}, two-finger touch frames are fed to the display bridge
 * and the batched touch events logged ({@link MultiTouch}).
 * With {@code interactive.events}, each touch and generic motion event the Activity gets is
 * logged with its action, source, tool type and button state (tag {@code Events}).
 * With {@code interactive.kill}, {@code onDestroy} ends the process
 * ({@code Process.killProcess(myPid())}), as Unity's player does.
 * With {@code interactive.metrics}, a configuration context (French) and another package's
 * context made by the first Activity are kept, and each window layout change logs their
 * display metrics and screen width (tag {@code Held}, see {@link #logHeld}).
 * Stops and restarts are logged (tag {@code Life}).
 */
public class MainActivity extends Activity {
    private TextView status;
    private int clicks;
    /** Hover moves since the last click ({@code interactive.busy}). */
    private int hovers;
    private final StringBuilder typed = new StringBuilder();
    private android.os.PowerManager.WakeLock screenLock;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The system Resources follow the display's density, as the app's do: apps size
        // bitmaps with one and draw them with the other (Instagram's icons). A context for
        // another locale (as apps with an in-app language make) has the display's metrics
        // too: Lazada keeps its width for good to size its product gallery.
        android.content.res.Configuration french = new android.content.res.Configuration();
        french.setLocale(java.util.Locale.FRANCE);
        android.util.DisplayMetrics app = getResources().getDisplayMetrics();
        Context frenchContext = createConfigurationContext(french);
        android.util.DisplayMetrics locale = frenchContext.getResources().getDisplayMetrics();
        if (System.getProperty("interactive.metrics") != null) {
            logHeld(frenchContext);
        }
        Log.d("Density", "app=" + app.density + "/" + app.widthPixels + " system="
                + android.content.res.Resources.getSystem().getDisplayMetrics().density
                + " locale=" + locale.density + "/" + locale.widthPixels);
        setContentView(R.layout.activity_main);
        status = (TextView) findViewById(R.id.status);
        findViewById(R.id.button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clicks++;
                status.setText("Clicked " + clicks + (clicks == 1 ? " time" : " times"));
                Log.d("Input", "click " + clicks);
                if (System.getProperty("interactive.title") != null) {
                    setTitle("Clicked " + clicks);
                }
                if (System.getProperty("interactive.busy") != null) {
                    busyClick(v);
                }
                if (System.getProperty("interactive.close") != null) {
                    startActivity(new android.content.Intent(MainActivity.this,
                            SecondActivity.class));
                }
            }
        });
        if (System.getProperty("interactive.close") != null) {
            startService(new android.content.Intent(this, CloseService.class));
            new android.os.HandlerThread("Stray").start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> Log.d("Close", "shutdown hook")));
        }
        if (System.getProperty("interactive.overlay") != null) {
            OverlayService.activity = this;
            startService(new android.content.Intent(this, OverlayService.class));
        }
        String spin = System.getProperty("interactive.spin");
        if (spin != null) {
            ((LinearLayout) status.getParent()).addView(new android.widget.ProgressBar(this));
            try {
                status.postDelayed(this::finish, Long.parseLong(spin));
            } catch (NumberFormatException e) {
                // Spins until closed.
            }
        }
        if (System.getProperty("interactive.clipboard") != null) {
            addClipboardCheck();
        }
        if (System.getProperty("interactive.links") != null) {
            showLinks();
        }
        if (System.getProperty("interactive.back") != null) {
            registerBackCallbacks();
        }
        if (System.getProperty("interactive.totask") != null) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, new OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            // Apps fall back to finishing when this is refused, which loops
                            // when their own Back handling sends them here again.
                            Log.d("Back", "moveTaskToBack " + moveTaskToBack(true));
                            finish();
                        }
                    });
        }
        if (System.getProperty("interactive.select") != null) {
            showSelectable();
        }
        if (System.getProperty("interactive.awake") != null) {
            checkWakeLockCounting();
        }
        if (System.getProperty("interactive.ime") != null) {
            addImeCheck();
        }
        if (System.getProperty("interactive.cursor") != null) {
            showPointerIcons();
        }
        if (System.getProperty("interactive.busy") != null) {
            watchHovers();
        }
        if (System.getProperty("interactive.window") != null) {
            logSize();
        }
        if (System.getProperty("interactive.drag") != null) {
            showChipRow();
        }
        if (System.getProperty("interactive.pull") != null) {
            showPull();
        }
        if (System.getProperty("interactive.layouts") != null) {
            watchLayouts();
        }
        if (System.getProperty("interactive.enter") != null) {
            EnterFields.show(this);
        }
        if (System.getProperty("interactive.transformed") != null) {
            showTransformed();
        }
        if (System.getProperty("interactive.multitouch") != null) {
            MultiTouch.start(this);
        }
        if (System.getProperty("interactive.fullscreen") != null) {
            startActivity(new android.content.Intent(this, FullscreenVideo.class));
        }
        final String cover = System.getProperty("interactive.cover");
        if (cover != null) {
            status.post(new Runnable() {
                @Override
                public void run() {
                    CoverWindow.show(MainActivity.this, cover.equals("alt"));
                }
            });
        }
    }

    /**
     * A clickable FrameLayout filling the window with a clickable 200x100 View at (400, 200),
     * scaled 1.5 and rotated 90 degrees about its centre: on screen it covers
     * [425,100][575,400]. Logs the root's clicks, and the View's clicks, hover entries and
     * DOWNs in its own (untransformed) coordinates.
     */
    private void showTransformed() {
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d("Xform", "root click");
            }
        });
        View box = new View(this) {
            @Override
            public boolean onTouchEvent(android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    Log.d("Xform", "down " + Math.round(event.getX()) + " "
                            + Math.round(event.getY()));
                }
                return super.onTouchEvent(event);
            }

            @Override
            public boolean onHoverEvent(android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_HOVER_ENTER) {
                    Log.d("Xform", "hover " + Math.round(event.getX()) + " "
                            + Math.round(event.getY()));
                }
                return super.onHoverEvent(event);
            }
        };
        box.setBackgroundColor(0xff3366cc);
        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d("Xform", "click");
            }
        });
        android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(200, 100);
        lp.leftMargin = 400;
        lp.topMargin = 200;
        root.addView(box, lp);
        box.setScaleX(1.5f);
        box.setScaleY(1.5f);
        box.setRotation(90);
        setContentView(root);
    }

    /**
     * An {@link androidx.compose.ui.platform.PullStandIn} 300 px tall across the window's top
     * and, below it, a Button 100 px tall that logs its clicks.
     */
    private void showPull() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(new androidx.compose.ui.platform.PullStandIn(this),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 300));
        android.widget.Button plain = new android.widget.Button(this);
        plain.setText("Plain");
        plain.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d("Pull", "plain click");
            }
        });
        root.addView(plain, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 100));
        setContentView(root);
    }

    /**
     * A HorizontalScrollView 100 px tall across the window's top with 30 Buttons ("Chip 0"
     * to "Chip 29") 150 px wide. Logs each gesture's DOWN (tool type, source, buttons, the
     * pointer type Compose would see) and UP (scroll
     * position), chip clicks and long clicks, and each ACTION_SCROLL (axes, Shift) with
     * whether it moved the row.
     */
    private void showChipRow() {
        final android.widget.HorizontalScrollView row =
                new android.widget.HorizontalScrollView(this) {
                    @Override
                    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                            Log.d("Drag", "down tool=" + e.getToolType(0) + " source=0x"
                                    + Integer.toHexString(e.getSource()) + " buttons="
                                    + e.getButtonState() + " compose=" + composeType(e));
                        }
                        boolean handled = super.dispatchTouchEvent(e);
                        if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                            Log.d("Drag", "up scrollX=" + getScrollX());
                        }
                        return handled;
                    }

                    @Override
                    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
                        if (e.getActionMasked() != android.view.MotionEvent.ACTION_SCROLL) {
                            return super.dispatchGenericMotionEvent(e);
                        }
                        int before = getScrollX();
                        boolean handled = super.dispatchGenericMotionEvent(e);
                        Log.d("Drag", "wheel h="
                                + e.getAxisValue(android.view.MotionEvent.AXIS_HSCROLL)
                                + " v=" + e.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL)
                                + " shift=" + ((e.getMetaState() & KeyEvent.META_SHIFT_ON) != 0)
                                + " moved=" + (getScrollX() > before));
                        return handled;
                    }
                };
        LinearLayout chips = new LinearLayout(this);
        for (int i = 0; i < 30; i++) {
            final android.widget.Button chip = new android.widget.Button(this);
            chip.setText("Chip " + i);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Log.d("Drag", "click " + chip.getText());
                }
            });
            chip.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    Log.d("Drag", "long " + chip.getText());
                    return true;
                }
            });
            chips.addView(chip, new LinearLayout.LayoutParams(150, 100));
        }
        row.addView(chips);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                100));
        setContentView(root);
    }

    /**
     * The pointer type newer Compose ({@code MotionEventAdapter}) gives a DOWN's pointer: a
     * finger from a mouse or touchpad source is a touch only in a fake finger gesture (no
     * buttons held), else a mouse, which Compose's scrollables and pagers never drag for.
     */
    /** The contexts {@link #logHeld} reports, made by the first Activity. */
    private static Context heldLocale;
    private static Context heldPackage;

    /**
     * Keeps {@code locale} and a context of the hello test app (installed beside), made now,
     * then on each layout change of this Activity's window logs what they report: an app
     * keeps such contexts across window changes (AppCompat's for an in-app language), and
     * their Resources must follow the window as the app's do, keeping their override (the
     * locale).
     */
    private void logHeld(Context locale) {
        if (heldLocale == null) {
            heldLocale = locale;
            try {
                heldPackage = createPackageContext("com.example.hello", 0);
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }
        getWindow().getDecorView().addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot,
                    int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) {
                    android.content.res.Resources fr = heldLocale.getResources();
                    android.content.res.Resources pkg = heldPackage.getResources();
                    Log.d("Held", "locale=" + metrics(fr) + "/"
                            + fr.getConfiguration().getLocales().get(0).getLanguage()
                            + " package=" + metrics(pkg));
                }
            }
        });
    }

    /** density/widthPixels/screenWidthDp. */
    private static String metrics(android.content.res.Resources res) {
        android.util.DisplayMetrics m = res.getDisplayMetrics();
        return m.density + "/" + m.widthPixels + "/" + res.getConfiguration().screenWidthDp;
    }

    private static String composeType(android.view.MotionEvent e) {
        switch (e.getToolType(0)) {
            case android.view.MotionEvent.TOOL_TYPE_FINGER:
                boolean pointerSource = e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)
                        || e.isFromSource(android.view.InputDevice.SOURCE_TOUCHPAD);
                return pointerSource && e.getButtonState() != 0 ? "mouse" : "touch";
            case android.view.MotionEvent.TOOL_TYPE_MOUSE:
                return "mouse";
            default:
                return "other";
        }
    }

    /** Logs the display size the app sees whenever its content is laid out at a new size. */
    private void logSize() {
        final String mode = System.getProperty("interactive.window");
        final android.os.Handler handler = new android.os.Handler();
        final Runnable finish = new Runnable() {
            @Override
            public void run() {
                finish();
            }
        };
        if ("turn".equals(mode)) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Log.d("Size", "request orientation "
                            + android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                    setRequestedOrientation(
                            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                    handler.postDelayed(finish, 1000);
                }
            }, 1000);
        } else if ("exit".equals(mode)) {
            handler.postDelayed(finish, 1000);
        }
        getWindow().getDecorView().addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private String last;

            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot,
                    int or, int ob) {
                android.content.res.Configuration c = getResources().getConfiguration();
                android.util.DisplayMetrics m = getResources().getDisplayMetrics();
                String size = c.screenWidthDp + "x" + c.screenHeightDp + " dp, "
                        + m.widthPixels + "x" + m.heightPixels + " px, view " + (r - l) + "x"
                        + (b - t) + ", " + (c.orientation
                        == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        ? "landscape" : "portrait");
                if (!size.equals(last)) {
                    last = size;
                    Log.d("Size", size);
                }
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (System.getProperty("interactive.window") != null
                && e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            Log.d("Size", "touch " + Math.round(e.getX()) + "," + Math.round(e.getY()));
        }
        logEvent("touch", e);
        if (System.getProperty("interactive.multitouch") != null) {
            MultiTouch.log(e);
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        logEvent("generic", e);
        return super.dispatchGenericMotionEvent(e);
    }

    /** {@code interactive.events}: one line per event (class comment). */
    private static void logEvent(String kind, android.view.MotionEvent e) {
        if (System.getProperty("interactive.events") != null) {
            Log.d("Events", kind + " action=" + e.getActionMasked() + " source=0x"
                    + Integer.toHexString(e.getSource()) + " tool=" + e.getToolType(0)
                    + " buttons=" + e.getButtonState());
        }
    }

    /**
     * Wraps the content in a layout that counts the hover moves dispatched to the window,
     * whichever view is under the pointer.
     */
    private void watchHovers() {
        View root = (View) status.getParent();
        ((android.view.ViewGroup) root.getParent()).removeView(root);
        android.widget.FrameLayout counter = new android.widget.FrameLayout(this) {
            @Override
            public boolean dispatchHoverEvent(android.view.MotionEvent e) {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_HOVER_MOVE) {
                    hovers++;
                }
                return super.dispatchHoverEvent(e);
            }
        };
        counter.addView(root);
        setContentView(counter);
    }

    /**
     * The first click blocks the main thread for 10 s, as an app doing heavy work there; the
     * others log the hover moves since the previous click. The fourth turns the window green,
     * which shows it still renders.
     */
    private void busyClick(View button) {
        Log.d("Busy", "click " + clicks + " hovers " + hovers);
        hovers = 0;
        if (clicks == 1) {
            Log.d("Busy", "blocking");
            android.os.SystemClock.sleep(10_000);
            Log.d("Busy", "unblocked");
        } else if (clicks == 4) {
            ((View) status.getParent()).setBackgroundColor(0xff00ff00);
        }
    }

    /**
     * Rows of 100 px from the top, each with its own pointer icon: a Button with the hand, a
     * view with a 16x16 magenta bitmap icon (hot spot at its top-left), and a view that hides
     * the pointer; the space below has none (the arrow).
     */
    private void showPointerIcons() {
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        android.widget.Button hand = new android.widget.Button(this);
        hand.setText("Hand");
        hand.setPointerIcon(android.view.PointerIcon.getSystemIcon(this,
                android.view.PointerIcon.TYPE_HAND));
        View custom = new View(this);
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(16, 16,
                android.graphics.Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xffff00ff);
        custom.setPointerIcon(android.view.PointerIcon.create(bitmap, 0, 0));
        View hidden = new View(this);
        hidden.setPointerIcon(android.view.PointerIcon.getSystemIcon(this,
                android.view.PointerIcon.TYPE_NULL));
        for (View row : new View[] {hand, custom, hidden}) {
            rows.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 100));
        }
        setContentView(rows);
    }

    /** A focused EditText that, once the input method manager serves it, gets {@link #driveIme}. */
    /** Logs the subtypes now, on ACTION_INPUT_METHOD_CHANGED and on subtype setting changes. */
    private void watchLayouts() {
        logLayouts("start");
        registerReceiver(new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, android.content.Intent intent) {
                logLayouts("broadcast " + intent.getStringExtra("input_method_id"));
            }
        }, new android.content.IntentFilter(android.content.Intent.ACTION_INPUT_METHOD_CHANGED));
        getContentResolver().registerContentObserver(
                android.provider.Settings.Secure.getUriFor(
                        android.provider.Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE),
                false, new android.database.ContentObserver(new android.os.Handler(getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        logLayouts("observer");
                    }
                });
    }

    /**
     * Logs {@code why}, then each enabled subtype as {@code KeyboardLayoutSet/languageTag},
     * the current one with its name and ASCII capability, and whether
     * {@code selected_input_method_subtype} names it.
     */
    private void logLayouts(String why) {
        android.view.inputmethod.InputMethodManager imm =
                getSystemService(android.view.inputmethod.InputMethodManager.class);
        StringBuilder all = new StringBuilder();
        for (android.view.inputmethod.InputMethodSubtype st
                : imm.getEnabledInputMethodSubtypeList(null, true)) {
            all.append(all.length() == 0 ? "" : " ").append(layoutOf(st));
        }
        android.view.inputmethod.InputMethodSubtype current = imm.getCurrentInputMethodSubtype();
        String setting = android.provider.Settings.Secure.getString(getContentResolver(),
                android.provider.Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE);
        Log.d("Layouts", why + " subtypes=[" + all + "] current=" + layoutOf(current)
                + " name=" + current.getDisplayName(this, getPackageName(),
                        getApplicationInfo())
                + " ascii=" + current.isAsciiCapable()
                + " info=" + imm.getCurrentInputMethodInfo().getSubtypeCount()
                + " setting=" + String.valueOf(current.hashCode()).equals(setting));
    }

    private static String layoutOf(android.view.inputmethod.InputMethodSubtype st) {
        return st.getExtraValueOf("KeyboardLayoutSet") + "/" + st.getLanguageTag();
    }

    private void addImeCheck() {
        final EditText edit = new EditText(this);
        ((LinearLayout) status.getParent()).addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        edit.requestFocus();
        final android.view.inputmethod.InputMethodManager imm =
                getSystemService(android.view.inputmethod.InputMethodManager.class);
        edit.postDelayed(new Runnable() {
            private int tries;

            @Override
            public void run() {
                if (imm.isAcceptingText() || ++tries > 50) {
                    Log.d("Ime", "served=" + imm.isAcceptingText() + " active="
                            + imm.isActive(edit) + " editor=" + edit.onCheckIsTextEditor());
                    driveIme(imm, edit);
                } else {
                    edit.postDelayed(this, 50);
                }
            }
        }, 50);
    }

    /**
     * The edits a pinyin input method makes typing "nihao", then corrections, as
     * {@code zwp_text_input_v3} events after their conversion to UTF-16 (the display calls
     * {@code onTextInput(window, preedit, cursorBegin, cursorEnd, commit, deleteBefore,
     * deleteAfter)}; the window is the editor's, -1 when headless).
     */
    private void driveIme(android.view.inputmethod.InputMethodManager imm, EditText edit) {
        java.lang.reflect.Method done;
        try {
            done = imm.getClass().getMethod("onTextInput", int.class, String.class, int.class,
                    int.class, String.class, int.class, int.class);
        } catch (NoSuchMethodException e) {
            Log.d("Ime", "no onTextInput");
            return;
        }
        Object[][] steps = {
            {"preedit", -1, "ni", 2, 2, null, 0, 0},
            {"preedit2", -1, "nihao", 5, 5, null, 0, 0},
            {"commit", -1, null, -1, -1, "\u4f60\u597d", 0, 0},
            {"caret", -1, "ma", 1, 1, null, 0, 0},
            {"replace", -1, null, -1, -1, "!", 1, 0},
            {"emoji", -1, null, -1, -1, "\ud83d\ude00", 0, 0},
            {"delete", -1, null, -1, -1, null, 2, 0},
            {"other-window", 7, null, -1, -1, "x", 0, 0},
            {"clear", -1, "zz", 2, 2, null, 0, 0},
            {"cleared", -1, null, -1, -1, null, 0, 0},
        };
        for (Object[] s : steps) {
            try {
                done.invoke(imm, s[1], s[2], s[3], s[4], s[5], s[6], s[7]);
            } catch (ReflectiveOperationException e) {
                Log.d("Ime", s[0] + " failed: " + e.getCause());
                return;
            }
            android.text.Editable t = edit.getText();
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < t.length(); i++) {
                hex.append(i == 0 ? "" : " ").append(Integer.toHexString(t.charAt(i)));
            }
            Log.d("Ime", s[0] + " text=[" + hex + "] sel=" + edit.getSelectionStart() + "-"
                    + edit.getSelectionEnd() + " composing="
                    + android.view.inputmethod.BaseInputConnection.getComposingSpanStart(t) + "-"
                    + android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(t)
                    + " underlined=" + (t.getSpans(0, t.length(),
                            android.text.style.UnderlineSpan.class).length > 0));
        }
        finish();
    }

    /** Reference counting, timeouts aside, and the power service's fixed answers. */
    private void checkWakeLockCounting() {
        android.os.PowerManager pm =
                (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
        android.os.PowerManager.WakeLock lock =
                pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "test:count");
        lock.acquire();
        lock.acquire();
        lock.release();
        boolean once = lock.isHeld();
        lock.release();
        boolean twice = lock.isHeld();
        boolean underLocked = false;
        try {
            lock.release();
        } catch (RuntimeException e) {
            underLocked = true;
        }
        lock.setReferenceCounted(false);
        lock.acquire();
        lock.acquire();
        lock.release();
        Log.d("Awake", "counted held=" + once + "," + twice + " underLocked=" + underLocked
                + " uncounted=" + lock.isHeld() + " interactive=" + pm.isInteractive()
                + " levels=" + pm.isWakeLockLevelSupported(
                        android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK)
                + pm.isWakeLockLevelSupported(
                        android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK));
    }

    /**
     * Key 1: a partial wake lock (keeps nothing awake). 2: a screen wake lock. 3: it is
     * released. 4: the status view keeps the screen on. 5: it turns invisible. 6: it is
     * visible again without keep-screen-on, and the window gets FLAG_KEEP_SCREEN_ON. 7: the
     * flag is cleared and a full wake lock is taken with a 2.5 s timeout.
     */
    private void awakeStep(int step) {
        android.os.PowerManager pm =
                (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
        switch (step) {
            case 1:
                pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "test:partial")
                        .acquire();
                break;
            case 2:
                screenLock = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                        | android.os.PowerManager.ON_AFTER_RELEASE, "test:screen");
                screenLock.acquire();
                break;
            case 3:
                screenLock.release();
                break;
            case 4:
                status.setKeepScreenOn(true);
                break;
            case 5:
                status.setVisibility(View.INVISIBLE);
                break;
            case 6:
                status.setKeepScreenOn(false);
                status.setVisibility(View.VISIBLE);
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                break;
            case 7:
                pm.newWakeLock(android.os.PowerManager.FULL_WAKE_LOCK, "test:timeout")
                        .acquire(2500);
                getWindow().clearFlags(
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                break;
            default:
                return;
        }
        Log.d("Awake", "step " + step);
    }

    /** "alpha", "beta gamma" in two 60 px lines from the window's top-left, selectable. */
    private void showSelectable() {
        TextView text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, 60);
        text.setIncludeFontPadding(false);
        text.setText("alpha\nbeta gamma");
        boolean before = text.isTextSelectable();
        text.setTextIsSelectable(true);
        Log.d("Select", "selectable " + before + "," + text.isTextSelectable() + " focusable="
                + text.isFocusable() + "," + text.isFocusableInTouchMode() + " editable="
                + (text.getText() instanceof Editable));
        final ClipboardManager cm =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.addPrimaryClipChangedListener(new ClipboardManager.OnPrimaryClipChangedListener() {
            @Override
            public void onPrimaryClipChanged() {
                ClipData clip = cm.getPrimaryClip();
                Log.d("Select", "changed " + (clip == null ? "(none)"
                        : String.valueOf(clip.getItemAt(0).coerceToText(MainActivity.this))
                                .replace('\n', '|')));
            }
        });
        setContentView(text);
        final TextView view = text;
        final boolean[] touchModeChange = new boolean[1];
        text.getViewTreeObserver().addOnTouchModeChangeListener(
                new android.view.ViewTreeObserver.OnTouchModeChangeListener() {
                    @Override
                    public void onTouchModeChanged(boolean isInTouchMode) {
                        touchModeChange[0] = !isInTouchMode;
                    }
                });
        text.post(new Runnable() {
            @Override
            public void run() {
                boolean before = view.isInTouchMode();
                boolean took = view.requestFocusFromTouch();
                Log.d("Select", "fromTouch touchMode=" + before + "," + view.isInTouchMode()
                        + " took=" + took + " focused=" + view.isFocused() + " listener="
                        + touchModeChange[0] + " focusables="
                        + view.getRootView().getFocusables(View.FOCUS_FORWARD).size()
                        + " explicit=" + view.hasExplicitFocusable());
            }
        });
    }

    /**
     * Three 60 px TextViews, each 80 px tall, from the window's top-left: a ClickableSpan on
     * "here" plus a Linkify'd URL, an autoLink="web" URL alone, and selectable text with an
     * HTML link.
     */
    private void showLinks() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final TextView first = new TextView(this);
        first.setTextSize(TypedValue.COMPLEX_UNIT_PX, 60);
        first.setIncludeFontPadding(false);
        final SpannableString s = new SpannableString("here and https://example.com/page");
        s.setSpan(new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                CharSequence t = ((TextView) widget).getText();
                Log.d("Links", "clicked here sel=" + Selection.getSelectionStart(t) + "-"
                        + Selection.getSelectionEnd(t));
            }
        }, 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        boolean linked = Linkify.addLinks(s, Linkify.WEB_URLS);
        URLSpan[] urls = s.getSpans(0, s.length(), URLSpan.class);
        Log.d("Links", "linkify " + linked + " " + urls.length + " "
                + (urls.length > 0 ? urls[0].getURL() + " at " + s.getSpanStart(urls[0]) : ""));
        first.setText(s);
        first.setMovementMethod(LinkMovementMethod.getInstance());
        root.addView(first, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 80));
        TextView second = new TextView(this);
        second.setTextSize(TypedValue.COMPLEX_UNIT_PX, 60);
        second.setIncludeFontPadding(false);
        second.setAutoLinkMask(Linkify.WEB_URLS);
        second.setText("https://droiduin.test/auto");
        Log.d("Links", "autolink " + second.getUrls().length + " "
                + (second.getMovementMethod() instanceof LinkMovementMethod));
        root.addView(second, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 80));
        // Selectable text with an HTML link, as apps' about boxes do: the link still opens.
        TextView third = new TextView(this);
        third.setTextSize(TypedValue.COMPLEX_UNIT_PX, 60);
        third.setIncludeFontPadding(false);
        third.setTextIsSelectable(true);
        third.setMovementMethod(LinkMovementMethod.getInstance());
        third.setText(android.text.Html.fromHtml(
                "<a href=\"https://droiduin.test/selectable\">site</a> text"));
        root.addView(third, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 80));
        setContentView(root);
    }

    private OnBackInvokedCallback low;
    private OnBackAnimationCallback high;

    /**
     * Back goes to the high-priority callback first, which then unregisters; then to the
     * default-priority one, which also unregisters; then Back reaches the Activity's default,
     * which finishes it.
     */
    private void registerBackCallbacks() {
        final OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        low = new OnBackInvokedCallback() {
            @Override
            public void onBackInvoked() {
                Log.d("Back", "invoked low");
                d.unregisterOnBackInvokedCallback(low);
            }
        };
        high = new OnBackAnimationCallback() {
            @Override
            public void onBackStarted(android.window.BackEvent e) {
                Log.d("Back", "started high edge=" + e.getSwipeEdge());
            }

            @Override
            public void onBackInvoked() {
                Log.d("Back", "invoked high");
                d.unregisterOnBackInvokedCallback(high);
            }
        };
        d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, high);
        // Registered last but lower priority: high still goes first.
        d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, low);
        View content = findViewById(R.id.button);
        content.post(new Runnable() {
            @Override
            public void run() {
                View button = findViewById(R.id.button);
                Log.d("Back", "view dispatcher same="
                        + (button.findOnBackInvokedDispatcher() == d) + " group="
                        + (((android.view.ViewGroup) button.getParent())
                                .findOnBackInvokedDispatcherForChild(button, button) == d));
            }
        });
    }

    /** Opted in to back callbacks: a press a callback took reaches the views canceled. */
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && System.getProperty("interactive.back") != null) {
            Log.d("Back", "keyUp canceled=" + event.isCanceled());
        }
        return super.onKeyUp(keyCode, event);
    }

    /** Never called by Back here: the Activity opted in to back callbacks. */
    @Override
    public void onBackPressed() {
        Log.d("Back", "onBackPressed");
        super.onBackPressed();
    }

    @Override
    public void finish() {
        Log.d("Back", "finish");
        super.finish();
    }

    private void addClipboardCheck() {
        final ClipboardManager cm =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.addPrimaryClipChangedListener(new ClipboardManager.OnPrimaryClipChangedListener() {
            @Override
            public void onPrimaryClipChanged() {
                ClipData clip = cm.getPrimaryClip();
                Log.d("Clip", "changed " + (clip == null ? "(none)"
                        : clip.getItemAt(0).coerceToText(MainActivity.this)));
            }
        });
        EditText edit = new EditText(this);
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                Log.d("Clip", "text " + s);
            }
        });
        ((LinearLayout) status.getParent()).addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        edit.requestFocus();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (System.getProperty("interactive.close") != null) {
            getSharedPreferences("close", MODE_PRIVATE).edit().putString("destroyed", "main")
                    .apply();
            Log.d("Close", "main destroyed");
        }
        if (System.getProperty("interactive.overlay") != null) {
            OverlayService.activityDestroyed();
        }
        if (System.getProperty("interactive.kill") != null) {
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (System.getProperty("interactive.keys") != null) {
            KeyFocus.activityKey(this, event);
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (System.getProperty("interactive.awake") != null && event.getRepeatCount() == 0
                && keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_7) {
            awakeStep(keyCode - KeyEvent.KEYCODE_0);
            return true;
        }
        if (System.getProperty("interactive.window") != null && keyCode == KeyEvent.KEYCODE_R) {
            int next = getRequestedOrientation()
                    == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            Log.d("Size", "request orientation " + next);
            setRequestedOrientation(next);
            return true;
        }
        Log.d("Input", "key " + KeyEvent.keyCodeToString(keyCode) + " repeat="
                + event.getRepeatCount() + " char=" + event.getUnicodeChar());
        int c = event.getUnicodeChar();
        if (keyCode == KeyEvent.KEYCODE_DEL && typed.length() > 0) {
            typed.setLength(typed.length() - 1);
        } else if (c >= 32) {
            typed.append((char) c);
        } else {
            return super.onKeyDown(keyCode, event);
        }
        status.setText("Typed: " + typed);
        return true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d("Life", "stop");
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Log.d("Life", "restart");
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Log.d("Life", "trim " + level);
    }
}
