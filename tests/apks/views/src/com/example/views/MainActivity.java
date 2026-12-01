package com.example.views;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.OverScroller;
import android.widget.Scroller;
import android.widget.TextView;
import android.widget.ViewSwitcher;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;

/**
 * Inflates a layout of fixed-size views, then, after the first layout: switches a ViewSwitcher's
 * children, checks Scroller (scroll, fling, clamping) and compound drawable tint (pixel
 * probes of a TextView drawn into a recording canvas), taps the button with synthetic touch events through the decor view, clicks it
 * again from the keyboard (Tab, Enter), presses Back (which finishes the Activity), and times
 * inflating and laying out a 50-view layout.
 */
public class MainActivity extends Activity {
    static final String TAG = "Views";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long start = System.nanoTime();
        setContentView(R.layout.activity_main);
        Log.d(TAG, "setContentView " + (System.nanoTime() - start) / 1000 + " us");

        final Button button = (Button) findViewById(R.id.button);
        Log.d(TAG, "button clickable=" + button.isClickable() + " text=" + button.getText());
        button.setOnClickListener(new View.OnClickListener() {
            private int mClicks;

            @Override
            public void onClick(View v) {
                Log.d(TAG, "clicked " + getResources().getResourceEntryName(v.getId()));
                if (++mClicks == 1) {
                    useKeyboard();
                } else {
                    TextViewCheck.cursor(MainActivity.this);
                    pressBack();
                }
            }
        });
        // Runs once the window is attached, after its first traversal.
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                switchViews();
                scrollers();
                insetsAnimation();
                compoundTint();
                icons();
                html();
                progressBars();
                scaleGestures();
                pointerIcons();
                autoSize();
                viewStubs();
                transientState();
                hiddenMembers();
                textAppearanceSpans();
                textMembers();
                textLayoutMembers();
                textStateMembers();
                bringIntoView();
                searchView();
                dialogDim();
                windowBackground();
                PickersCheck.run(MainActivity.this);
                RemoteViewsCheck.run(MainActivity.this);
                ViewMembersCheck.run(MainActivity.this);
                TextViewCheck.run(MainActivity.this);
                DrawPathCheck.run(MainActivity.this);
                hoverExit(button);
                tap(findViewById(R.id.w1)); // not clickable: no click
                tap(button);
            }
        });
    }

    /**
     * ScaleGestureDetector: a synthetic two-finger pinch out (span 400 to 800 px, past the 27 mm minimum) scales by 2
     * in total around the fingers' midpoint; a double tap held and dragged down quick-scales up.
     */
    private void scaleGestures() {
        final StringBuilder seen = new StringBuilder();
        final float[] total = {1f};
        android.view.ScaleGestureDetector d = new android.view.ScaleGestureDetector(this,
                new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(android.view.ScaleGestureDetector g) {
                        seen.append("begin@").append((int) g.getFocusX()).append(',')
                                .append((int) g.getFocusY()).append(' ');
                        total[0] = 1f;
                        return true;
                    }

                    @Override
                    public boolean onScale(android.view.ScaleGestureDetector g) {
                        total[0] *= g.getScaleFactor();
                        return true;
                    }

                    @Override
                    public void onScaleEnd(android.view.ScaleGestureDetector g) {
                        seen.append("end ");
                    }
                });
        long t = SystemClock.uptimeMillis();
        pinch(d, t, MotionEvent.ACTION_DOWN, 1, 200);
        pinch(d, t + 10, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, 200);
        for (int i = 1; i <= 10; i++) {
            pinch(d, t + 10 + i * 20, MotionEvent.ACTION_MOVE, 2, 200 + i * 20);
        }
        pinch(d, t + 250, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, 400);
        pinch(d, t + 260, MotionEvent.ACTION_UP, 1, 400);
        String pinch = seen + "scale=" + Math.round(total[0] * 100) / 100f;
        seen.setLength(0);
        // Quick scale: tap, then down again and drag 200 px down within the double-tap timeout.
        t += 1000;
        long[][] steps = {{0, MotionEvent.ACTION_DOWN, 300}, {50, MotionEvent.ACTION_UP, 300},
                {150, MotionEvent.ACTION_DOWN, 300}, {200, MotionEvent.ACTION_MOVE, 400},
                {250, MotionEvent.ACTION_MOVE, 500}, {300, MotionEvent.ACTION_UP, 500}};
        long down = t;
        for (long[] step : steps) {
            if (step[1] == MotionEvent.ACTION_DOWN) {
                down = t + step[0];
            }
            MotionEvent e = MotionEvent.obtain(down, t + step[0], (int) step[1], 200, step[2], 0);
            d.onTouchEvent(e);
            e.recycle();
        }
        Log.d(TAG, "scale pinch " + pinch + " quick=" + d.isQuickScaleEnabled() + " " + seen
                + "up=" + (total[0] > 1));
    }

    /**
     * PointerIcon: system icons are shared per type, custom ones (bitmap or XML) keep their
     * hot spot; the window's views resolve the icon under a hover point topmost child first.
     */
    /**
     * TextView auto-size: XML configuration and getters, the largest step whose text fits a
     * fixed box (the next step does not), setTextSize ignored while auto-sizing, presets,
     * clearing; then paint flags.
     */
    private void autoSize() {
        StringBuilder sb = new StringBuilder("autosize");
        android.widget.TextView xml = (android.widget.TextView) getLayoutInflater()
                .inflate(R.layout.autosize, null);
        sb.append(" xml=").append(xml.getAutoSizeTextType()).append(',')
                .append(xml.getAutoSizeMinTextSize()).append(',')
                .append(xml.getAutoSizeMaxTextSize()).append(',')
                .append(xml.getAutoSizeStepGranularity()).append(',')
                .append(xml.getAutoSizeTextAvailableSizes().length);
        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText("The quick brown fox jumps over the lazy dog");
        tv.setAutoSizeTextTypeUniformWithConfiguration(4, 200, 1,
                android.util.TypedValue.COMPLEX_UNIT_PX);
        tv.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY));
        tv.layout(0, 0, 300, 120);
        int size = (int) tv.getTextSize();
        sb.append(" box size=").append(size).append(" fits=").append(fits(tv, size, 300, 120))
                .append(" next=").append(fits(tv, size + 1, 300, 120));
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 7);
        sb.append(" ignored=").append(tv.getTextSize() == size);
        tv.setText("Hi");
        tv.requestLayout();
        tv.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY));
        tv.layout(0, 0, 300, 120);
        sb.append(" short=").append(tv.getTextSize() > size);
        tv.setAutoSizeTextTypeUniformWithPresetSizes(new int[] {30, 10, 20, 10, -1},
                android.util.TypedValue.COMPLEX_UNIT_PX);
        sb.append(" presets=").append(java.util.Arrays.toString(tv.getAutoSizeTextAvailableSizes()))
                .append(" step=").append(tv.getAutoSizeStepGranularity());
        tv.layout(0, 0, 300, 120);
        sb.append(" picked=").append((int) tv.getTextSize());
        tv.setAutoSizeTextTypeWithDefaults(android.widget.TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 7);
        sb.append(" none=").append(tv.getAutoSizeTextType()).append(',')
                .append(tv.getAutoSizeMinTextSize()).append(',').append((int) tv.getTextSize());
        try {
            tv.setAutoSizeTextTypeUniformWithConfiguration(10, 5, 1,
                    android.util.TypedValue.COMPLEX_UNIT_PX);
            sb.append(" bad=ok");
        } catch (IllegalArgumentException e) {
            sb.append(" bad=IllegalArgument");
        }
        int flags = tv.getPaintFlags();
        tv.setPaintFlags(flags | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        sb.append(" flags aa=").append((flags & android.graphics.Paint.ANTI_ALIAS_FLAG) != 0)
                .append(" strike=").append((tv.getPaintFlags()
                        & android.graphics.Paint.STRIKE_THRU_TEXT_FLAG) != 0)
                .append(" paint=").append(tv.getPaint().isStrikeThruText());
        Log.d(TAG, sb.toString());
    }

    /**
     * ViewStub: hidden until made visible, then replaced in its parent by its layout (inflated
     * id, the stub's layout params, the listener); afterwards visibility goes to the inflated
     * view. A second stub is configured from code; one without a layout or parent throws.
     */
    private void viewStubs() {
        StringBuilder sb = new StringBuilder("stub");
        android.view.ViewGroup frame = (android.view.ViewGroup) getLayoutInflater()
                .inflate(R.layout.stub, null);
        android.view.ViewStub stub = (android.view.ViewStub) frame.findViewById(R.id.stub);
        sb.append(" visibility=").append(stub.getVisibility())
                .append(" ids=").append(stub.getInflatedId() == R.id.stub_root)
                .append(',').append(stub.getLayoutResource() == R.layout.stub_content)
                .append(" inflater=").append(stub.getLayoutInflater() != null);
        final View[] seen = new View[1];
        stub.setOnInflateListener(new android.view.ViewStub.OnInflateListener() {
            @Override
            public void onInflate(android.view.ViewStub s, View inflated) {
                seen[0] = inflated;
            }
        });
        stub.setVisibility(View.VISIBLE);
        View first = frame.getChildAt(0);
        sb.append(" shown=").append(first == seen[0]).append(',')
                .append(first.getId() == R.id.stub_root).append(',')
                .append(((TextView) first).getText()).append(',')
                .append(first.getLayoutParams().width).append('x')
                .append(first.getLayoutParams().height).append(" parent=")
                .append(stub.getParent()).append(" children=").append(frame.getChildCount());
        stub.setVisibility(View.GONE);
        sb.append(" hidden=").append(first.getVisibility());

        android.view.ViewStub stub2 = (android.view.ViewStub) frame.findViewById(R.id.stub2);
        try {
            stub2.inflate();
        } catch (IllegalArgumentException e) {
            sb.append(" nolayout=IllegalArgument");
        }
        stub2.setLayoutResource(R.layout.stub_content);
        stub2.setInflatedId(R.id.stub_two);
        View second = stub2.inflate();
        sb.append(" code=").append(frame.indexOfChild(second)).append(',')
                .append(second.getId() == R.id.stub_two);
        try {
            new android.view.ViewStub(this, R.layout.stub_content).inflate();
        } catch (IllegalStateException e) {
            sb.append(" detached=IllegalState");
        }
        Log.d(TAG, sb.toString());
    }

    /**
     * Transient state as AOSP's ViewGroup counts it: a group has it while a child does, passed
     * up through the tree and dropped on removal; and every add asks the child, after it is in
     * the group, so a lazy placeholder that answers by replacing itself with its real view
     * (TikTok's precompiled layouts do) is gone before anyone finds it by id.
     */
    private void transientState() {
        StringBuilder sb = new StringBuilder("transient");
        android.widget.FrameLayout outer = new android.widget.FrameLayout(this);
        android.widget.FrameLayout inner = new android.widget.FrameLayout(this);
        outer.addView(inner);
        View child = new View(this);
        inner.addView(child);
        child.setHasTransientState(true);
        sb.append(" set=").append(inner.hasTransientState()).append(',')
                .append(outer.hasTransientState());
        child.setHasTransientState(true);
        child.setHasTransientState(false);
        sb.append(" nested=").append(outer.hasTransientState());
        inner.removeView(child);
        sb.append(" removed=").append(inner.hasTransientState()).append(',')
                .append(outer.hasTransientState());
        inner.addView(child);
        sb.append(" readded=").append(outer.hasTransientState());
        child.setHasTransientState(false);
        sb.append(" cleared=").append(outer.hasTransientState());

        final int id = 0x7f0a1234;
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(new View(this));
        View placeholder = new View(this) {
            private boolean replaced;

            @Override
            public boolean hasTransientState() {
                android.view.ViewParent parent = getParent();
                if (!replaced && parent instanceof android.view.ViewGroup) {
                    replaced = true;
                    android.view.ViewGroup group = (android.view.ViewGroup) parent;
                    int index = group.indexOfChild(this);
                    group.removeViewInLayout(this);
                    android.widget.FrameLayout real =
                            new android.widget.FrameLayout(getContext());
                    real.setId(id);
                    group.addView(real, index);
                }
                return super.hasTransientState();
            }
        };
        placeholder.setId(id);
        root.addView(placeholder);
        View found = root.findViewById(id);
        sb.append(" placeholder=").append(found instanceof android.view.ViewGroup).append(',')
                .append(root.indexOfChild(found)).append(',').append(root.getChildCount())
                .append(',').append(placeholder.getParent());
        Log.d(TAG, sb.toString());
    }

    /**
     * Hidden AOSP members apps reflect on (TikTok): Choreographer's mHandler and
     * mDisplayEventReceiver, and its frame message in the main queue made of them; View's
     * getViewRootImpl (the window's root while attached, else null); the accessibility
     * controller class, member and ViewRootImpl field native libraries look up.
     */
    private void hiddenMembers() {
        StringBuilder sb = new StringBuilder("hidden");
        try {
            android.view.Choreographer c = android.view.Choreographer.getInstance();
            java.lang.reflect.Field fh = c.getClass().getDeclaredField("mHandler");
            java.lang.reflect.Field fr = c.getClass().getDeclaredField("mDisplayEventReceiver");
            fh.setAccessible(true);
            fr.setAccessible(true);
            Object handler = fh.get(c);
            Object receiver = fr.get(c);
            sb.append(" choreographer=")
                    .append(((android.os.Handler) handler).getLooper() == getMainLooper())
                    .append(',').append(receiver instanceof Runnable).append(',')
                    .append(Class.forName("android.view.DisplayEventReceiver").isInstance(receiver));
            // A frame callback asks for a frame; the frame message is AOSP's vsync message.
            c.postFrameCallback(new android.view.Choreographer.FrameCallback() {
                @Override
                public void doFrame(long frameTimeNanos) {
                }
            });
            java.lang.reflect.Field fm = android.os.MessageQueue.class.getDeclaredField("mMessages");
            java.lang.reflect.Field fn = android.os.Message.class.getDeclaredField("next");
            fm.setAccessible(true);
            fn.setAccessible(true);
            boolean found = false;
            synchronized (getMainLooper().getQueue()) {
                for (Object m = fm.get(getMainLooper().getQueue()); m != null; m = fn.get(m)) {
                    android.os.Message msg = (android.os.Message) m;
                    found |= msg.getTarget() == handler && msg.getCallback() == receiver;
                }
            }
            sb.append(" vsyncMessage=").append(found);

            java.lang.reflect.Method root = View.class.getMethod("getViewRootImpl");
            View decor = getWindow().getDecorView();
            Object attached = root.invoke(decor);
            sb.append(" viewRoot=").append(attached != null)
                    .append(',').append(attached == decor.getRootSurfaceControl())
                    .append(',').append(root.invoke(new View(this)));

            Class<?> aic = Class.forName("android.view.AccessibilityInteractionController");
            sb.append(" a11y=")
                    .append(aic.getDeclaredMethod("performAccessibilityActionUiThread",
                            android.os.Message.class) != null)
                    .append(',').append(Class.forName("android.view.ViewRootImpl")
                            .getDeclaredField("mAccessibilityInteractionController").getType() == aic);
        } catch (Exception e) {
            sb.append(" error=").append(e);
        }
        Log.d(TAG, sb.toString());
    }

    /**
     * TextView's stored members (marquee repeat limit, cursor drawable from the theme, set,
     * cleared; the IME action label and id in the EditorInfo) and OrientationEventListener
     * without sensors.
     */
    /** androidx.webkit's probe: the WebView loader finds the support library glue. */
    private static String webViewGlue() {
        ClassLoader loader = android.webkit.WebView.getWebViewClassLoader();
        try {
            Class.forName("org.chromium.support_lib_glue.SupportLibReflectionUtil", false, loader);
            return "glue";
        } catch (ClassNotFoundException e) {
            return (loader != null) + ",noGlue";
        }
    }

    private void textMembers() {
        android.widget.EditText edit = new android.widget.EditText(this);
        int limit = edit.getMarqueeRepeatLimit();
        edit.setMarqueeRepeatLimit(-1);
        boolean themed = edit.getTextCursorDrawable() != null;
        android.graphics.drawable.ColorDrawable cursor =
                new android.graphics.drawable.ColorDrawable(0xff00ff00);
        edit.setTextCursorDrawable(cursor);
        boolean set = edit.getTextCursorDrawable() == cursor;
        edit.setTextCursorDrawable(0);
        android.view.OrientationEventListener orientation =
                new android.view.OrientationEventListener(this) {
                    @Override
                    public void onOrientationChanged(int degrees) {
                        Log.d(TAG, "orientation " + degrees);
                    }
                };
        orientation.enable();
        orientation.disable();
        // An empty EditText lays out its hint, but a position past the hint is offset 0 of the
        // (empty) text, not an offset into the hint.
        android.widget.EditText hinted = new android.widget.EditText(this);
        hinted.setHint("Search");
        int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        hinted.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), any);
        hinted.layout(0, 0, 400, hinted.getMeasuredHeight());
        int hintOffset = hinted.getOffsetForPosition(390, hinted.getMeasuredHeight() / 2f);
        // Line height becomes spacing extra: the second line starts one line height down.
        android.widget.TextView lines = new android.widget.TextView(this);
        lines.setIncludeFontPadding(false);
        lines.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20);
        lines.setText("a\nb");
        lines.setLineHeight(40);
        int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        lines.measure(unspecified, unspecified);
        lines.layout(0, 0, lines.getMeasuredWidth(), lines.getMeasuredHeight());
        int top = lines.getLayout().getLineTop(1);
        int px = lines.getLineHeight();
        lines.setLineHeight(android.util.TypedValue.COMPLEX_UNIT_DIP, 30);
        int dip = lines.getLineHeight();
        // Letter spacing in ems reaches the paint: 0.5 em at 20 px adds 10 px per letter,
        // less the half spacing outside the first and last (measureText measures a line).
        float plain = lines.getPaint().measureText("abc");
        lines.setLetterSpacing(0.5f);
        long spaced = Math.round(lines.getPaint().measureText("abc") - plain);
        lines.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        lines.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);
        Log.d(TAG, "textMembers lineHeight=" + px + "," + top + "," + dip + " letterSpacing="
                + lines.getLetterSpacing() + ",+" + spaced + " break="
                + lines.getBreakStrategy() + " hyphenation=" + lines.getHyphenationFrequency());
        // A custom IME action (Tasks.org) is stored and reported in the EditorInfo.
        edit.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        edit.setImeActionLabel("Add", 42);
        android.view.inputmethod.EditorInfo info = new android.view.inputmethod.EditorInfo();
        edit.onCreateInputConnection(info);
        Log.d(TAG, "textMembers imeAction=" + edit.getImeActionLabel() + ","
                + edit.getImeActionId() + " editorInfo=" + info.actionLabel + "," + info.actionId
                + "," + (info.imeOptions & android.view.inputmethod.EditorInfo.IME_MASK_ACTION));
        Log.d(TAG, "textMembers marquee=" + limit + "," + edit.getMarqueeRepeatLimit()
                + " cursor=" + themed + "," + set + "," + edit.getTextCursorDrawable()
                + " orientation=" + orientation.canDetectOrientation()
                + " hintOffset=" + hintOffset);
        // AndroidX NestedScrollView asks for one on every mouse-wheel scroll.
        android.view.ScrollFeedbackProvider feedback =
                android.view.ScrollFeedbackProvider.createProvider(edit);
        feedback.onScrollProgress(0, android.view.InputDevice.SOURCE_MOUSE,
                MotionEvent.AXIS_SCROLL, 10);
        feedback.onScrollLimit(0, android.view.InputDevice.SOURCE_MOUSE, MotionEvent.AXIS_SCROLL,
                true);
        feedback.onSnapToItem(0, android.view.InputDevice.SOURCE_MOUSE, MotionEvent.AXIS_SCROLL);
        Log.d(TAG, "textMembers scrollFeedback=" + (feedback != null));
        // Compose reads and sets these while laying out scrolling lists; a desktop only stores them.
        edit.setSystemGestureExclusionRects(java.util.Collections.singletonList(
                new android.graphics.Rect(1, 2, 3, 4)));
        edit.setPreferKeepClear(true);
        Log.d(TAG, "textMembers exclusion=" + edit.getSystemGestureExclusionRects()
                + " keepClear=" + edit.isPreferKeepClear() + "," + edit.getPreferKeepClearRects()
                + " webviewLoader=" + webViewGlue());
    }

    /** A 20 px TextView without font padding, measured unbounded. */
    private TextView plainText(String text) {
        TextView tv = new TextView(this);
        tv.setIncludeFontPadding(false);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20);
        tv.setText(text);
        return tv;
    }

    private static int measuredWidth(TextView tv) {
        int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        tv.measure(any, any);
        tv.layout(0, 0, tv.getMeasuredWidth(), tv.getMeasuredHeight());
        return tv.getMeasuredWidth();
    }

    /**
     * TextView members that change the layout: ems bounds (in line heights, the minimum winning,
     * pixel bounds switching the mode back), text scale X, first and last baseline heights
     * (as padding), justification, text locales, the size unit and text metrics params.
     */
    private void textLayoutMembers() {
        TextView ems = plainText("abcdefghijklmnopqrstuvwxyz abcdefghijklmnopqrstuvwxyz");
        int lh = ems.getLineHeight();
        ems.setMaxEms(5);
        int max = measuredWidth(ems);
        ems.setText("a");
        ems.setMinEms(3);
        int min = measuredWidth(ems);
        ems.setEms(4);
        int both = measuredWidth(ems);
        String modes = ems.getMinEms() + "," + ems.getMaxEms() + "," + ems.getMinWidth() + ","
                + ems.getMaxWidth();
        ems.setMaxWidth(30);
        Log.d(TAG, "textLayout ems max=" + (max == 5 * lh) + " min=" + (min == 3 * lh)
                + " both=" + (both == 4 * lh) + " modes=" + modes + " pixels=" + ems.getMinEms()
                + "," + ems.getMaxEms() + "," + ems.getMaxWidth() + " minWins="
                + (measuredWidth(ems) == 4 * lh));

        TextView scale = plainText("abcdef");
        int plain = measuredWidth(scale);
        scale.setTextScaleX(2f);
        int wide = measuredWidth(scale);
        Log.d(TAG, "textLayout scaleX=" + scale.getTextScaleX() + " width x"
                + Math.round(wide * 10f / plain) / 10f);

        TextView base = plainText("a\nb");
        base.setFirstBaselineToTopHeight(50);
        base.setLastBaselineToBottomHeight(30);
        measuredWidth(base);
        android.text.Layout layout = base.getLayout();
        int last = base.getHeight() - base.getPaddingTop()
                - layout.getLineBaseline(layout.getLineCount() - 1);
        String bad;
        try {
            base.setFirstBaselineToTopHeight(-1);
            bad = "none";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        Log.d(TAG, "textLayout baselines first=" + base.getBaseline() + ","
                + base.getFirstBaselineToTopHeight() + " last=" + last + ","
                + base.getLastBaselineToBottomHeight() + " negative=" + bad);

        TextView misc = plainText("some words to justify across lines");
        misc.setJustificationMode(android.text.Layout.JUSTIFICATION_MODE_INTER_WORD);
        misc.setElegantTextHeight(true);
        misc.setTextLocales(android.os.LocaleList.forLanguageTags("ja-JP,en-US"));
        measuredWidth(misc);
        int unitPx = misc.getTextSizeUnit();
        // As on Android, a new size drops the layout until the next measure.
        int layoutJustify = misc.getLayout().getJustificationMode();
        misc.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        Log.d(TAG, "textLayout justify=" + misc.getJustificationMode() + ","
                + layoutJustify + " elegant="
                + misc.isElegantTextHeight() + " locale=" + misc.getTextLocale().toLanguageTag()
                + "," + misc.getTextLocales().size() + "," + misc.getPaint().getTextLocale()
                .toLanguageTag() + " unit=" + unitPx + "," + misc.getTextSizeUnit());

        TextView from = plainText("abc");
        from.setTextScaleX(1.5f);
        from.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        from.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_FULL);
        android.text.PrecomputedText.Params params = from.getTextMetricsParams();
        TextView to = new TextView(this);
        to.setTextMetricsParams(params);
        Log.d(TAG, "textLayout params size=" + params.getTextPaint().getTextSize() + " scaleX="
                + params.getTextPaint().getTextScaleX() + " break=" + params.getBreakStrategy()
                + " hyphenation=" + params.getHyphenationFrequency() + " lineBreak="
                + params.getLineBreakConfig().getLineBreakStyle() + " copy="
                + (params.getTextPaint() != from.getPaint()) + " applied=" + to.getTextSize()
                + "," + to.getTextScaleX() + "," + to.getBreakStrategy() + ","
                + to.getHyphenationFrequency() + " equal="
                + params.equals(to.getTextMetricsParams()));
    }

    /**
     * TextView members kept for the app: IME private options and extras (in the EditorInfo),
     * action mode callbacks, select handles, the classifier, highlights and search results,
     * suggestions, setTextKeepState, select-all on focus and the onTextChanged and
     * onSelectionChanged hooks.
     */
    /** Input filters (android:maxLength's among them) cut any new text, editable or not. */
    private String filtered() {
        android.text.InputFilter[] three = {new android.text.InputFilter.LengthFilter(3)};
        TextView plain = new TextView(this);
        plain.setFilters(three);
        plain.setText("abcdef");
        android.widget.EditText edit = new android.widget.EditText(this);
        edit.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(0)});
        edit.setText("abcdef");
        return plain.getText() + "," + edit.getText().length();
    }

    private void textStateMembers() {
        final StringBuilder hooks = new StringBuilder();
        android.widget.EditText edit = new android.widget.EditText(this) {
            @Override
            protected void onTextChanged(CharSequence text, int start, int before, int after) {
                hooks.append("text:").append(text).append(' ');
            }

            @Override
            protected void onSelectionChanged(int selStart, int selEnd) {
                hooks.append("sel:").append(selStart).append('-').append(selEnd).append(' ');
            }
        };
        edit.setText("hello");
        edit.setSelection(2, 4);
        edit.getText().append("!");
        edit.setTextKeepState("hey");
        String kept = edit.getSelectionStart() + "-" + edit.getSelectionEnd();
        edit.setPrivateImeOptions("com.example.views.noMic");
        boolean noExtras = new TextView(this).getInputExtras(false) == null;
        edit.getInputExtras(true).putInt("limit", 7);
        android.view.inputmethod.EditorInfo info = new android.view.inputmethod.EditorInfo();
        edit.onCreateInputConnection(info);
        Log.d(TAG, "textState hooks=" + hooks.toString().trim() + " kept=" + kept + " ime="
                + edit.getPrivateImeOptions() + "," + info.privateImeOptions + " extras="
                + noExtras + "," + info.extras.getInt("limit") + " suggestions="
                + edit.isSuggestionsEnabled() + "," + new TextView(this).isSuggestionsEnabled()
                + " imeTarget=" + edit.isInputMethodTarget() + " filtered=" + filtered());

        android.view.ActionMode.Callback callback = new android.view.ActionMode.Callback() {
            public boolean onCreateActionMode(android.view.ActionMode m, android.view.Menu menu) {
                return false;
            }

            public boolean onPrepareActionMode(android.view.ActionMode m, android.view.Menu menu) {
                return false;
            }

            public boolean onActionItemClicked(android.view.ActionMode m,
                    android.view.MenuItem item) {
                return false;
            }

            public void onDestroyActionMode(android.view.ActionMode m) {
            }
        };
        TextView tv = plainText("find the word, the word");
        boolean noCallbacks = tv.getCustomSelectionActionModeCallback() == null;
        tv.setCustomSelectionActionModeCallback(callback);
        tv.setCustomInsertionActionModeCallback(callback);
        boolean themedHandle = tv.getTextSelectHandle() != null;
        android.graphics.drawable.ColorDrawable handle =
                new android.graphics.drawable.ColorDrawable(0xff00ff00);
        tv.setTextSelectHandleLeft(handle);
        android.graphics.Paint paint = new android.graphics.Paint();
        tv.setHighlights(new android.text.Highlights.Builder().addRange(paint, 0, 4)
                .addRanges(paint, 5, 8, 9, 13).build());
        int defaultIndex = tv.getFocusedSearchResultIndex();
        tv.setSearchResultHighlights(5, 8, 15, 18);
        tv.setFocusedSearchResultIndex(1);
        tv.setSearchResultHighlightColor(0xff112233);
        String badIndex;
        try {
            tv.setFocusedSearchResultIndex(2);
            badIndex = "none";
        } catch (IllegalArgumentException e) {
            badIndex = "IllegalArgument";
        }
        tv.setSelectAllOnFocus(true);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(true);
        Log.d(TAG, "textState callbacks=" + noCallbacks + ","
                + (tv.getCustomSelectionActionModeCallback() == callback) + ","
                + (tv.getCustomInsertionActionModeCallback() == callback) + " handles="
                + themedHandle + "," + (tv.getTextSelectHandleLeft() == handle)
                + " classifier=" + (tv.getTextClassifier()
                        == android.view.textclassifier.TextClassifier.NO_OP)
                + " highlights=" + tv.getHighlights().getSize() + ","
                + java.util.Arrays.toString(tv.getHighlights().getRanges(1)) + " search="
                + defaultIndex + "," + java.util.Arrays.toString(tv.getSearchResultHighlights())
                + "," + tv.getFocusedSearchResultIndex() + ","
                + Integer.toHexString(tv.getSearchResultHighlightColor()) + ","
                + Integer.toHexString(tv.getFocusedSearchResultHighlightColor()) + " badIndex="
                + badIndex + " touchFocus=" + tv.didTouchFocusSelect());
    }

    /**
     * TextAppearanceSpan from an app style and a framework one (theme color resolved), applied
     * to a paint, explicit values, and a parcel round trip.
     */
    private void textAppearanceSpans() {
        StringBuilder sb = new StringBuilder("appearance");
        android.text.style.TextAppearanceSpan span =
                new android.text.style.TextAppearanceSpan(this, R.style.SpanAppearance);
        android.text.TextPaint paint = new android.text.TextPaint();
        span.updateDrawState(paint);
        sb.append(" family=").append(span.getFamily()).append(" style=")
                .append(span.getTextStyle()).append(" size=").append(span.getTextSize())
                .append(" color=").append(Integer.toHexString(span.getTextColor()
                        .getDefaultColor()))
                .append(" locales=").append(span.getTextLocales())
                .append(" paint size=").append(paint.getTextSize())
                .append(" color=").append(Integer.toHexString(paint.getColor()))
                .append(" link=").append(Integer.toHexString(paint.linkColor))
                .append(" fakeBold=").append(paint.isFakeBoldText())
                .append(" spacing=").append(paint.getLetterSpacing())
                .append(" features=").append(paint.getFontFeatureSettings())
                .append(" shadow=").append(paint.getShadowLayerRadius()).append(',')
                .append(paint.getShadowLayerDx()).append(',').append(paint.getShadowLayerDy())
                .append(',').append(Integer.toHexString(paint.getShadowLayerColor()));
        android.text.style.TextAppearanceSpan large = new android.text.style.TextAppearanceSpan(
                this, android.R.style.TextAppearance_Large);
        sb.append(" large size=").append(large.getTextSize()).append(" color=")
                .append(large.getTextColor() != null);
        android.text.style.TextAppearanceSpan plain = new android.text.style.TextAppearanceSpan(
                "serif", android.graphics.Typeface.ITALIC, 30,
                android.content.res.ColorStateList.valueOf(0xff445566), null);
        android.os.Parcel parcel = android.os.Parcel.obtain();
        span.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        android.text.style.TextAppearanceSpan back =
                new android.text.style.TextAppearanceSpan(parcel);
        parcel.recycle();
        sb.append(" plain=").append(plain.getFamily()).append(',').append(plain.getTextStyle())
                .append(',').append(plain.getTextSize()).append(" parcel=")
                .append(back.getTextSize()).append(',').append(back.getFamily()).append(',')
                .append(Integer.toHexString(back.getTextColor().getDefaultColor())).append(',')
                .append(back.getTextLocales()).append(',').append(back.getLetterSpacing())
                .append(" type=").append(span.getSpanTypeId());
        Log.d(TAG, sb.toString());
    }

    /**
     * TextView scrolling: a single line scrolls sideways to show its end and back to its
     * start; a fixed-height multi-line view scrolls down to its last line; horizontal
     * scrolling follows setSingleLine and setHorizontallyScrolling.
     */
    private void bringIntoView() {
        StringBuilder sb = new StringBuilder("scroll");
        TextView single = new TextView(this);
        single.setSingleLine(true);
        single.setText("The quick brown fox jumps over the lazy dog, twice over");
        single.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
        single.layout(0, 0, 100, 60);
        boolean end = single.bringPointIntoView(single.length());
        int endX = single.getScrollX();
        boolean start = single.bringPointIntoView(0);
        sb.append(" single end=").append(end).append(',').append(endX > 0)
                .append(" start=").append(start).append(',').append(single.getScrollX())
                .append(" again=").append(single.bringPointIntoView(0))
                .append(" scrollable=").append(single.isHorizontallyScrollable());
        TextView multi = new TextView(this);
        multi.setText("one\ntwo\nthree\nfour\nfive\nsix\nseven\neight");
        multi.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
        multi.layout(0, 0, 300, 60);
        multi.bringPointIntoView(multi.length());
        int lastBottom = multi.getLayout().getLineBottom(multi.getLineCount() - 1);
        sb.append(" multi y=").append(multi.getScrollY() == lastBottom - 60)
                .append(" scrollable=").append(multi.isHorizontallyScrollable());
        multi.setHorizontallyScrolling(true);
        sb.append(',').append(multi.isHorizontallyScrollable())
                .append(" padding=").append(multi.getExtendedPaddingTop()).append(',')
                .append(multi.getExtendedPaddingBottom());
        Log.d(TAG, sb.toString());
    }

    /** Whether the TextView's text at {@code px} wraps within {@code w} x {@code h}. */
    private static boolean fits(android.widget.TextView tv, int px, int w, int h) {
        android.text.TextPaint p = new android.text.TextPaint(tv.getPaint());
        p.setTextSize(px);
        CharSequence t = tv.getText();
        return android.text.StaticLayout.Builder.obtain(t, 0, t.length(), p, w).build()
                .getHeight() <= h;
    }

    private void pointerIcons() {
        PointerIcon hand = PointerIcon.getSystemIcon(this, PointerIcon.TYPE_HAND);
        findViewById(R.id.button).setPointerIcon(hand);
        findViewById(R.id.root).setPointerIcon(
                PointerIcon.getSystemIcon(this, PointerIcon.TYPE_CROSSHAIR));
        android.graphics.Bitmap bits = android.graphics.Bitmap.createBitmap(4, 4,
                android.graphics.Bitmap.Config.ARGB_8888);
        PointerIcon custom = PointerIcon.create(bits, 1, 2);
        String outside;
        try {
            PointerIcon.create(bits, 4, 0);
            outside = "created";
        } catch (IllegalArgumentException e) {
            outside = "IllegalArgument";
        }
        PointerIcon loaded = PointerIcon.load(getResources(), R.drawable.cursor);
        View decor = getWindow().getDecorView();
        Log.d(TAG, "pointer shared=" + (hand == PointerIcon.getSystemIcon(this, PointerIcon.TYPE_HAND))
                + " equal=" + custom.equals(PointerIcon.create(bits, 1, 2)) + "/"
                + custom.equals(PointerIcon.create(bits, 1, 1)) + " hash="
                + (custom.hashCode() == PointerIcon.create(bits, 1, 2).hashCode())
                + " outside=" + outside + " loaded=" + loaded
                + " button=" + (resolve(decor, 420, 574) == hand) + " w1="
                + resolve(decor, 135, 70) + " get=" + (findViewById(R.id.button).getPointerIcon() == hand));
    }

    private static PointerIcon resolve(View decor, float x, float y) {
        MotionEvent e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, x, y, 0);
        PointerIcon icon = decor.onResolvePointerIcon(e, 0);
        e.recycle();
        return icon;
    }

    /** One pinch event: {@code count} fingers on a horizontal line at y 500, each {@code half} px off x 400. */
    private static void pinch(android.view.ScaleGestureDetector d, long time, int action, int count,
            float half) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = i;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = i == 0 ? 400 - half : 400 + half;
            coords[i].y = 500;
            coords[i].pressure = 1;
            coords[i].size = 1;
        }
        MotionEvent e = MotionEvent.obtain(time, time, action, count, props, coords, 0, 0, 1, 1,
                0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        d.onTouchEvent(e);
        e.recycle();
    }

    /** Scroller: a scroll's bounds, abort, fling distance (as OverScroller's) and clamping. */
    private void scrollers() {
        Scroller s = new Scroller(this);
        s.startScroll(10, 20, 100, -20, 400);
        Log.d(TAG, "scroller start finished=" + s.isFinished() + " final=" + s.getFinalX() + ","
                + s.getFinalY() + " duration=" + s.getDuration());
        s.setFinalX(200);
        s.abortAnimation();
        Log.d(TAG, "scroller abort finished=" + s.isFinished() + " curr=" + s.getCurrX() + ","
                + s.getCurrY() + " more=" + s.computeScrollOffset());
        s.startScroll(0, 0, 30, 0, 0);
        boolean more = s.computeScrollOffset();
        Log.d(TAG, "scroller 0 ms more=" + more + " curr=" + s.getCurrX() + " finished="
                + s.isFinished());
        Scroller f = new Scroller(this);
        f.fling(0, 0, 4000, 0, 0, 100_000, 0, 0);
        OverScroller o = new OverScroller(this);
        o.fling(0, 0, 4000, 0, 0, 100_000, 0, 0);
        f.computeScrollOffset();
        Log.d(TAG, "scroller fling final=" + f.getFinalX() + " overscroller="
                + o.getFinalX() + " duration=" + f.getDuration() + " velocity>0="
                + (f.getCurrVelocity() > 0));
        f.fling(50, 0, -4000, 0, 0, 100, 0, 0);
        Log.d(TAG, "scroller fling clamped final=" + f.getFinalX());
    }

    /** Compound drawable tint from code and from XML, drawn and probed. */
    private void compoundTint() {
        TextView code = new TextView(this);
        GradientDrawable square = new GradientDrawable();
        square.setSize(20, 20);
        square.setColor(0xffffffff);
        code.setCompoundDrawablesWithIntrinsicBounds(square, null, null, null);
        code.setCompoundDrawableTintList(ColorStateList.valueOf(0xff0000ff));
        code.setCompoundDrawableTintMode(PorterDuff.Mode.SRC_IN);
        TextView xml = (TextView) LayoutInflater.from(this).inflate(R.layout.tinted, null);
        Log.d(TAG, "tint code=" + Integer.toHexString(
                code.getCompoundDrawableTintList().getDefaultColor()) + " mode="
                + code.getCompoundDrawableTintMode() + "; xml="
                + Integer.toHexString(xml.getCompoundDrawableTintList().getDefaultColor())
                + " mode=" + xml.getCompoundDrawableTintMode() + " padding="
                + xml.getCompoundDrawablePadding());
        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(100, 40);
        c.drawColor(0xffffffff);
        for (TextView tv : new TextView[] {code, xml}) {
            tv.measure(spec, spec);
            tv.layout(0, 0, tv.getMeasuredWidth(), tv.getMeasuredHeight());
            tv.draw(c);
            c.translate(50, 0);
        }
        dl.endRecording();
        String out = getCacheDir() + "/tint.png";
        Debug.renderPng(dl, 100, 40, out);
        Bitmap png = BitmapFactory.decodeFile(out);
        Log.d(TAG, "probe tint code = " + Integer.toHexString(png.getPixel(
                code.getPaddingLeft() + 10, code.getHeight() / 2)) + " xml = "
                + Integer.toHexString(png.getPixel(50 + xml.getPaddingLeft() + 10,
                xml.getHeight() / 2)));
    }

    /** Renders {@code d} at 20x20 onto white and returns the center pixel as hex. */
    private String probe(Drawable d) {
        if (d == null) {
            return "null";
        }
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(20, 20);
        c.drawColor(0xffffffff);
        d.setBounds(0, 0, 20, 20);
        d.draw(c);
        dl.endRecording();
        String out = getCacheDir() + "/probe.png";
        Debug.renderPng(dl, 20, 20, out);
        return Integer.toHexString(BitmapFactory.decodeFile(out).getPixel(10, 10));
    }

    /** Icon: each source type loads into a drawable, with its tint. */
    private void icons() {
        Icon res = Icon.createWithResource(this, R.drawable.square).setTint(0xffff0000);
        Bitmap bits = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        bits.eraseColor(0xff00ff00);
        Icon bitmap = Icon.createWithBitmap(bits);
        DisplayList dl = new DisplayList();
        dl.beginRecording(4, 4).drawColor(0xff0000ff);
        dl.endRecording();
        String path = getCacheDir() + "/blue.png";
        Debug.renderPng(dl, 4, 4, path);
        byte[] data;
        try {
            data = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path));
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        Icon bytes = Icon.createWithData(data, 0, data.length);
        Icon file = Icon.createWithFilePath(path).setTintMode(PorterDuff.Mode.MULTIPLY)
                .setTint(0xff808080);
        Icon other = Icon.createWithResource("com.example.missing", R.drawable.square);
        String state;
        try {
            bitmap.getResId();
            state = "allowed";
        } catch (IllegalStateException e) {
            state = "IllegalState";
        }
        Log.d(TAG, "icon types=" + res.getType() + "," + bitmap.getType() + ","
                + bytes.getType() + "," + file.getType() + " res=" + res.getResPackage() + ":"
                + (res.getResId() == R.drawable.square) + " getResId=" + state
                + " probes res=" + probe(res.loadDrawable(this)) + " bitmap="
                + probe(bitmap.loadDrawable(this)) + " data=" + probe(bytes.loadDrawable(this))
                + " file=" + probe(file.loadDrawable(this)) + " adaptive="
                + (Icon.createWithAdaptiveBitmap(bits).loadDrawable(this)
                        instanceof android.graphics.drawable.AdaptiveIconDrawable)
                + " other=" + other.loadDrawable(this));
    }

    /** Lays {@code v} out at w x h px, draws it onto white and returns the PNG's pixels. */
    Bitmap render(View v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(w, h);
        c.drawColor(0xffffffff);
        v.draw(c);
        dl.endRecording();
        String out = getCacheDir() + "/render.png";
        Debug.renderPng(dl, w, h, out);
        return BitmapFactory.decodeFile(out);
    }

    private static String px(Bitmap b, int x, int y) {
        return Integer.toHexString(b.getPixel(x, y));
    }

    /**
     * ProgressBar (horizontal determinate with tints, pixel probes; themed indeterminate),
     * SeekBar (keys, synthetic drag, listener) and RatingBar.
     */
    private void progressBars() {
        android.widget.ProgressBar h = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        h.setMax(200);
        h.setProgress(100);
        h.setSecondaryProgress(150);
        h.setProgressTintList(ColorStateList.valueOf(0xffff0000));
        h.setSecondaryProgressTintList(ColorStateList.valueOf(0xff00ff00));
        h.setProgressBackgroundTintList(ColorStateList.valueOf(0xff0000ff));
        Bitmap b = render(h, 200, 20);
        Log.d(TAG, "progress horizontal indeterminate=" + h.isIndeterminate() + " max="
                + h.getMax() + " progress=" + h.getProgress() + " secondary="
                + h.getSecondaryProgress() + " probes " + px(b, 50, 10) + " " + px(b, 125, 10)
                + " " + px(b, 180, 10));
        h.setMin(50);
        h.incrementProgressBy(500);
        h.setSecondaryProgress(-3);
        b = render(h, 200, 20);
        Log.d(TAG, "progress clamped min=" + h.getMin() + " progress=" + h.getProgress()
                + " secondary=" + h.getSecondaryProgress() + " probe " + px(b, 195, 10));

        android.widget.ProgressBar spinner = new android.widget.ProgressBar(this);
        Drawable d = spinner.getIndeterminateDrawable();
        android.view.ViewGroup root = (android.view.ViewGroup) findViewById(R.id.root);
        root.addView(spinner); // attached: the animation starts on the next draw
        render(spinner, 48, 48);
        boolean running = ((android.graphics.drawable.Animatable) d).isRunning();
        root.removeView(spinner);
        Log.d(TAG, "progress spinner indeterminate=" + spinner.isIndeterminate() + " drawable="
                + d.getClass().getSimpleName() + " current="
                + d.getCurrent().getClass().getSimpleName() + " running=" + running
                + " afterDetach=" + ((android.graphics.drawable.Animatable) d).isRunning());

        final StringBuilder events = new StringBuilder();
        android.widget.SeekBar seek = new android.widget.SeekBar(this);
        seek.setMax(10);
        seek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar bar, int progress,
                    boolean fromUser) {
                events.append(progress).append(fromUser ? "u " : "c ");
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar bar) {
                events.append("start ");
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar bar) {
                events.append("stop ");
            }
        });
        seek.setProgress(2);
        render(seek, 220, 40);
        seek.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT,
                new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
        seek.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT,
                new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT));
        seek.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT,
                new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT));
        int keys = seek.getProgress();
        int left = seek.getPaddingLeft();
        int track = 220 - left - seek.getPaddingRight();
        long now = SystemClock.uptimeMillis();
        float[] xs = {left + track * 0.1f, left + track * 0.5f, left + track * 0.8f};
        int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
        for (int i = 0; i < 3; i++) {
            MotionEvent e = MotionEvent.obtain(now, now + i * 20, actions[i], xs[i], 20, 0);
            seek.dispatchTouchEvent(e);
            e.recycle();
        }
        b = render(seek, 220, 40);
        Log.d(TAG, "seekbar keys=" + keys + " drag=" + seek.getProgress() + " events="
                + events.toString().trim() + " thumb=" + (seek.getThumb() != null)
                + " offset=" + seek.getThumbOffset());

        android.widget.RatingBar rating = new android.widget.RatingBar(this);
        rating.setNumStars(5);
        rating.setStepSize(0.5f);
        rating.setRating(3.5f);
        rating.setProgressTintList(ColorStateList.valueOf(0xffff0000));
        rating.setProgressBackgroundTintList(ColorStateList.valueOf(0xff0000ff));
        int sw = rating.getProgressDrawable().getIntrinsicWidth();
        b = render(rating, 5 * sw, rating.getProgressDrawable().getIntrinsicHeight());
        Log.d(TAG, "ratingbar probes star1=" + px(b, sw / 2, b.getHeight() / 2) + " star5="
                + px(b, 4 * sw + sw / 2, b.getHeight() / 2));
        Log.d(TAG, "ratingbar stars=" + rating.getNumStars() + " rating=" + rating.getRating()
                + " progress=" + rating.getProgress() + "/" + rating.getMax() + " indicator="
                + rating.isIndicator());
    }

    /** Html.fromHtml spans (one log line per input), a TagHandler, toHtml and escapeHtml. */
    private void html() {
        String[] inputs = {
            "<b>bold</b> <i>it</i> <u>u</u> <s>s</s> <sup>2</sup><sub>i</sub> <tt>m</tt>",
            "<p>One &amp; <big>two</big></p><p>three &lt;4&gt; &#169;&copy;&nbsp;x</p>",
            "<font color=\"#ff0000\" face=\"serif\">red</font> <a href=\"https://x.org\">l</a>"
                    + " <span style=\"color:#00ff00; background-color:blue\">g</span>",
            "<h1>Head</h1><ul><li>a<li>b</ul><blockquote>q</blockquote>tail<br>end",
            "<div style=\"text-align:center\">c</div><small>s</small> <img src=\"pic\"> x",
            "unclosed <b>bold <i>both</b> after &bogus; 1 < 2",
        };
        for (String in : inputs) {
            Log.d(TAG, "html " + describe(android.text.Html.fromHtml(in,
                    android.text.Html.FROM_HTML_MODE_LEGACY)));
        }
        Log.d(TAG, "html compact " + describe(android.text.Html.fromHtml(
                "<p>a</p><p>b</p><ul><li>c</li></ul>", android.text.Html.FROM_HTML_MODE_COMPACT)));
        final StringBuilder tags = new StringBuilder();
        android.text.Spanned custom = android.text.Html.fromHtml("x<custom>y</custom>z",
                android.text.Html.FROM_HTML_MODE_LEGACY, new android.text.Html.ImageGetter() {
                    @Override
                    public Drawable getDrawable(String source) {
                        return null;
                    }
                }, new android.text.Html.TagHandler() {
                    @Override
                    public void handleTag(boolean opening, String tag,
                            android.text.Editable output, org.xml.sax.XMLReader reader) {
                        tags.append(opening ? "+" : "-").append(tag).append('@')
                                .append(output.length()).append(' ');
                        if (!opening && tag.equals("custom")) {
                            output.setSpan(new android.text.style.UnderlineSpan(), 1, 2, 0);
                        }
                    }
                });
        Log.d(TAG, "html tags " + tags.toString().trim() + " -> " + describe(custom));
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(
                "plain bold <&> link");
        b.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 6, 10, 0);
        b.setSpan(new android.text.style.URLSpan("https://x.org"), 15, 19, 0);
        b.setSpan(new android.text.style.ForegroundColorSpan(0xff112233), 0, 5, 0);
        Log.d(TAG, "html toHtml " + android.text.Html.toHtml(b,
                android.text.Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE).trim()
                + " escape=" + android.text.Html.escapeHtml("a<b>&\"c\" \u00e9  d"));
    }

    /** Text (newlines as |) and each span as Name[start,end]. */
    private static String describe(android.text.Spanned s) {
        StringBuilder b = new StringBuilder(s.toString().replace('\n', '|'));
        for (Object span : s.getSpans(0, s.length(), Object.class)) {
            b.append(' ').append(span.getClass().getSimpleName());
            if (span instanceof android.text.style.StyleSpan) {
                b.append(((android.text.style.StyleSpan) span).getStyle());
            } else if (span instanceof android.text.style.ForegroundColorSpan) {
                b.append(Integer.toHexString(
                        ((android.text.style.ForegroundColorSpan) span).getForegroundColor()));
            } else if (span instanceof android.text.style.BackgroundColorSpan) {
                b.append(Integer.toHexString(
                        ((android.text.style.BackgroundColorSpan) span).getBackgroundColor()));
            } else if (span instanceof android.text.style.RelativeSizeSpan) {
                b.append(((android.text.style.RelativeSizeSpan) span).getSizeChange());
            } else if (span instanceof android.text.style.TypefaceSpan) {
                b.append(((android.text.style.TypefaceSpan) span).getFamily());
            } else if (span instanceof android.text.style.URLSpan) {
                b.append(((android.text.style.URLSpan) span).getURL());
            } else if (span instanceof android.text.style.AlignmentSpan) {
                b.append(((android.text.style.AlignmentSpan) span).getAlignment());
            } else if (span instanceof android.text.style.ImageSpan) {
                b.append(((android.text.style.ImageSpan) span).getSource());
            }
            b.append('[').append(s.getSpanStart(span)).append(',').append(s.getSpanEnd(span))
                    .append(']');
        }
        return b.toString();
    }

    /** ViewSwitcher: the inflated one shows its next child; a factory-made one gets two. */
    private void switchViews() {
        ViewSwitcher switcher = (ViewSwitcher) findViewById(R.id.switcher);
        logSwitcher(switcher);
        switcher.showNext();
        logSwitcher(switcher);
        switcher.showNext(); // wraps around
        logSwitcher(switcher);

        ViewSwitcher made = new ViewSwitcher(this);
        made.setFactory(new ViewSwitcher.ViewFactory() {
            @Override
            public View makeView() {
                return new View(MainActivity.this);
            }
        });
        Log.d(TAG, "factory children=" + made.getChildCount()
                + " next=" + made.indexOfChild(made.getNextView()));
    }

    private static void logSwitcher(ViewSwitcher switcher) {
        Log.d(TAG, "switcher displayed=" + switcher.getDisplayedChild()
                + " visibility=" + switcher.getChildAt(0).getVisibility()
                + "," + switcher.getChildAt(1).getVisibility());
    }

    /** DOWN then UP at the center of {@code target}, in window coordinates. */
    /**
     * SearchView (detached): iconified by default, the search button expands it, query text
     * changes and submits (setQuery, the editor's search action) reach OnQueryTextListener,
     * the close button on an empty query calls OnCloseListener and iconifies it again;
     * setSearchableInfo(null) is accepted.
     */
    private void searchView() {
        final StringBuilder ev = new StringBuilder();
        android.widget.SearchView sv = new android.widget.SearchView(this);
        sv.setSearchableInfo(null);
        sv.setQueryHint("Find");
        sv.setSubmitButtonEnabled(true);
        sv.setOnQueryTextListener(new android.widget.SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                ev.append("submit:").append(query).append(' ');
                return false;
            }

            @Override
            public boolean onQueryTextChange(String text) {
                ev.append("change:").append(text).append(' ');
                return false;
            }
        });
        sv.setOnCloseListener(() -> {
            ev.append("close ");
            return false;
        });
        sv.setOnSearchClickListener(v -> ev.append("open "));
        boolean iconified = sv.isIconified();
        android.content.res.Resources res = getResources();
        View searchButton = sv.findViewById(res.getIdentifier("search_button", "id", "android"));
        View close = sv.findViewById(res.getIdentifier("search_close_btn", "id", "android"));
        android.widget.EditText text = (android.widget.EditText) sv.findViewById(
                res.getIdentifier("search_src_text", "id", "android"));
        searchButton.performClick();
        boolean expanded = !sv.isIconified() && searchButton.getVisibility() == View.GONE;
        sv.setQuery("abc", false);
        sv.setQuery("abcd", true);
        text.setText("typed");
        text.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        CharSequence query = sv.getQuery();
        sv.setQuery("", false);
        close.performClick();
        Log.d(TAG, "searchView iconified=" + iconified + " expanded=" + expanded
                + " hint=" + sv.getQueryHint() + " textHint=" + (text.getHint() != null)
                + " query=" + query + " events=" + ev + "after=" + sv.isIconified()
                + " searchButton=" + (searchButton.getVisibility() == View.VISIBLE));
    }

    /**
     * Dialog dim: a dialog's theme sets FLAG_DIM_BEHIND and its dim amount, and the Activity
     * window below draws a black scrim of that amount over its frame (a pixel probe of the
     * window root's content) until the dialog goes; setDimAmount changes it, and a dialog
     * without the flag dims nothing. The dialogs are not focusable, so window focus stays. A
 * transparent window background drops the dialog theme's inset padding from the decor.
     */
    private void dialogDim() {
        StringBuilder sb = new StringBuilder("dim");
        sb.append(" before=").append(probeWindow());
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.setContentView(new View(this), new android.view.ViewGroup.LayoutParams(40, 40));
        dialog.show();
        android.view.WindowManager.LayoutParams attrs = dialog.getWindow().getAttributes();
        sb.append(" flag=").append((attrs.flags
                & android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0)
                .append(" amount=").append(attrs.dimAmount)
                .append(" dimmed=").append(probeWindow());
        dialog.getWindow().setDimAmount(0.25f);
        sb.append(" quarter=").append(probeWindow());
        dialog.dismiss();
        sb.append(" after=").append(probeWindow());
        android.app.Dialog plain = new android.app.Dialog(this);
        plain.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        plain.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        plain.setContentView(new View(this), new android.view.ViewGroup.LayoutParams(40, 40));
        plain.show();
        sb.append(" cleared=").append(probeWindow());
        // The decor's padding is the window background's: the dialog theme's inset, none
        // with a transparent one (as Compose dialogs set).
        View decor = plain.getWindow().getDecorView();
        sb.append(" inset=").append(decor.getPaddingLeft()).append(',').append(decor.getPaddingBottom());
        plain.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        sb.append('/').append(decor.getPaddingLeft()).append(',').append(decor.getPaddingBottom());
        plain.dismiss();
        Log.d(TAG, sb.toString());
    }

    /**
     * A non-floating window on a theme whose windowBackground is a layer-list (a color and a
     * centered bitmap, as launch themes have) draws it with no content yet: the color at a
     * corner, the bitmap in the middle.
     */
    private void windowBackground() {
        android.app.Dialog splash = new android.app.Dialog(this, R.style.Splash);
        View decor = splash.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 64, 64);
        DisplayList dl = new DisplayList();
        decor.draw(dl.beginRecording(64, 64));
        dl.endRecording();
        String out = getCacheDir() + "/splash.png";
        Debug.renderPng(dl, 64, 64, out);
        Bitmap b = BitmapFactory.decodeFile(out);
        Log.d(TAG, "windowBackground " + decor.getBackground().getClass().getSimpleName()
                + " corner=" + Integer.toHexString(b.getPixel(2, 2))
                + " center=" + Integer.toHexString(b.getPixel(32, 32)));
    }

    /**
     * Mouse hover through the window root's pointer entry point (as the display bridge sends
     * it): entering the Button hovers it, moving onto a plain view or a window leave (HOVER_EXIT
     * at the last position) un-hovers it, and a press exits the hover first.
     */
    private void hoverExit(View button) {
        StringBuilder sb = new StringBuilder("hover");
        int[] at = new int[2];
        button.getLocationInWindow(at);
        float bx = at[0] + button.getWidth() / 2f, by = at[1] + button.getHeight() / 2f;
        View w1 = findViewById(R.id.w1);
        w1.getLocationInWindow(at);
        float wx = at[0] + w1.getWidth() / 2f, wy = at[1] + w1.getHeight() / 2f;
        hover(MotionEvent.ACTION_HOVER_ENTER, bx, by);
        sb.append(" enter=").append(button.isHovered());
        hover(MotionEvent.ACTION_HOVER_MOVE, wx, wy);
        sb.append(" moved=").append(button.isHovered());
        hover(MotionEvent.ACTION_HOVER_MOVE, bx, by);
        sb.append(" back=").append(button.isHovered());
        hover(MotionEvent.ACTION_HOVER_EXIT, bx, by);
        sb.append(" leave=").append(button.isHovered());
        Log.d(TAG, sb.toString());
    }

    private void hover(int action, float x, float y) {
        Object root = getWindow().getDecorView().getParent();
        long now = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(now, now, action, x, y, 0);
        ev.setSource(android.view.InputDevice.SOURCE_MOUSE);
        try {
            root.getClass().getMethod("dispatchGenericMotion", MotionEvent.class).invoke(root, ev);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        } finally {
            ev.recycle();
        }
    }

    /** The Activity window's frame (view tree and scrim) at 4,4, as hex. */
    private String probeWindow() {
        Object root = getWindow().getDecorView().getParent();
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(8, 8);
        try {
            root.getClass().getMethod("drawContent", Canvas.class).invoke(root, c);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        dl.endRecording();
        String out = getCacheDir() + "/window.png";
        Debug.renderPng(dl, 8, 8, out);
        return Integer.toHexString(BitmapFactory.decodeFile(out).getPixel(4, 4));
    }

    private void tap(View target) {
        int[] location = new int[2];
        target.getLocationInWindow(location);
        float x = location[0] + target.getWidth() / 2f;
        float y = location[1] + target.getHeight() / 2f;
        View decor = getWindow().getDecorView();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        boolean handledDown = decor.dispatchTouchEvent(down);
        boolean pressed = target.isPressed();
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
        boolean handledUp = decor.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        Log.d(TAG, "tap " + getResources().getResourceEntryName(target.getId()) + " at "
                + (int) x + "," + (int) y + " handled=" + handledDown + "," + handledUp
                + " pressed=" + pressed);
    }

    /**
     * Tab (leaves touch mode, focuses the only focusable view) then Enter (clicks it),
     * through the window root's key entry point that the display bridge uses.
     */
    private void useKeyboard() {
        sendKey(KeyEvent.KEYCODE_TAB);
        View focused = getCurrentFocus();
        Log.d(TAG, "after tab: focused="
                + (focused != null ? getResources().getResourceEntryName(focused.getId()) : null)
                + " inTouchMode=" + focused.isInTouchMode());
        sendKey(KeyEvent.KEYCODE_ENTER);
    }

    private void sendKey(int keyCode) {
        Object root = getWindow().getDecorView().getParent();
        try {
            java.lang.reflect.Method dispatchKey =
                    root.getClass().getMethod("dispatchKey", KeyEvent.class);
            long now = SystemClock.uptimeMillis();
            dispatchKey.invoke(root, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            dispatchKey.invoke(root, new KeyEvent(now, now + 50, KeyEvent.ACTION_UP, keyCode, 0));
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private void pressBack() {
        timeLayout();
        View decor = getWindow().getDecorView();
        long now = SystemClock.uptimeMillis();
        decor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_BACK, 0));
        decor.dispatchKeyEvent(new KeyEvent(now, now + 50, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_BACK, 0));
    }

    /** Inflate + measure + layout of a 50-view layout: cold, then warm averages. */
    private void timeLayout() {
        LayoutInflater inflater = getLayoutInflater();
        int w = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY);
        int h = View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY);
        for (int round = 0; round < 2; round++) {
            int runs = round == 0 ? 1 : 200;
            long inflate = 0;
            long layout = 0;
            long relayout = 0;
            for (int i = 0; i < runs; i++) {
                FrameLayout parent = new FrameLayout(this);
                long t0 = System.nanoTime();
                View root = inflater.inflate(R.layout.perf, parent, false);
                long t1 = System.nanoTime();
                root.measure(w, h);
                root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
                long t2 = System.nanoTime();
                root.requestLayout();
                root.measure(w, h);
                root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
                long t3 = System.nanoTime();
                inflate += t1 - t0;
                layout += t2 - t1;
                relayout += t3 - t2;
            }
            Log.i(TAG, (round == 0 ? "cold" : "warm") + " 50 views: inflate "
                    + inflate / runs / 1000 + " us, first measure+layout "
                    + layout / runs / 1000 + " us, relayout " + relayout / runs / 1000 + " us");
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Log.d(TAG, "onBackPressed");
        super.onBackPressed();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        Log.d(TAG, "onWindowFocusChanged " + hasFocus);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "onDestroy");
    }

    /**
     * Insets animation callbacks: a parent's CONTINUE_ON_SUBTREE callback lets prepare, start,
     * progress and end reach a child's callback; a STOP callback keeps them from its subtree.
     */
    private void insetsAnimation() {
        final StringBuilder seen = new StringBuilder();
        android.widget.FrameLayout parent = new android.widget.FrameLayout(this);
        android.widget.FrameLayout stopper = new android.widget.FrameLayout(this);
        View child = new View(this);
        View hidden = new View(this);
        parent.addView(child);
        parent.addView(stopper);
        stopper.addView(hidden);
        parent.setWindowInsetsAnimationCallback(recorder(seen, "p",
                WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE));
        WindowInsetsAnimation.Callback childCallback = recorder(seen, "c",
                WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP);
        child.setWindowInsetsAnimationCallback(childCallback);
        stopper.setWindowInsetsAnimationCallback(recorder(seen, "s",
                WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP));
        hidden.setWindowInsetsAnimationCallback(recorder(seen, "h",
                WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP));
        WindowInsetsAnimation a = new WindowInsetsAnimation(WindowInsets.Type.ime(),
                new android.view.animation.LinearInterpolator(), 200);
        WindowInsetsAnimation.Bounds bounds = new WindowInsetsAnimation.Bounds(
                android.graphics.Insets.NONE, android.graphics.Insets.of(0, 0, 0, 300));
        parent.dispatchWindowInsetsAnimationPrepare(a);
        WindowInsetsAnimation.Bounds started = parent.dispatchWindowInsetsAnimationStart(a, bounds);
        a.setFraction(0.5f);
        parent.dispatchWindowInsetsAnimationProgress(new WindowInsets.Builder().build(),
                java.util.Collections.singletonList(a));
        parent.dispatchWindowInsetsAnimationEnd(a);
        Log.d(TAG, "insets animation " + seen + " upper=" + started.getUpperBound().bottom
                + " inset=" + bounds.inset(android.graphics.Insets.of(0, 0, 0, 100))
                        .getUpperBound().bottom + " fraction=" + a.getInterpolatedFraction()
                + " mode=" + childCallback.getDispatchMode());
    }

    private static WindowInsetsAnimation.Callback recorder(StringBuilder seen, String name,
            int mode) {
        return new WindowInsetsAnimation.Callback(mode) {
            @Override
            public void onPrepare(WindowInsetsAnimation animation) {
                seen.append(name).append("P ");
            }

            @Override
            public WindowInsetsAnimation.Bounds onStart(WindowInsetsAnimation animation,
                    WindowInsetsAnimation.Bounds bounds) {
                seen.append(name).append("S ");
                return bounds;
            }

            @Override
            public WindowInsets onProgress(WindowInsets insets,
                    java.util.List<WindowInsetsAnimation> running) {
                seen.append(name).append("G ");
                return insets;
            }

            @Override
            public void onEnd(WindowInsetsAnimation animation) {
                seen.append(name).append("E ");
            }
        };
    }

}
