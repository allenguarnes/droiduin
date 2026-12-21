package com.example.views;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * TextView as Android lays it out and styles it: a framework Button's text appearance (the
 * theme's all caps and medium weight; textStyle and textAllCaps from an appearance style; a
 * direct attribute winning over it), maxLines without ellipsizing (every line is still laid
 * out, the height is the first lines'), a hint taller than the text, a hint taken
 * away after layout, and the themed cursor
 * drawable placed on the line and drawn in the accent color ({@link #cursor}, run once the
 * window has focus). One log line each.
 */
final class TextViewCheck {
    private static final String TAG = "Views";

    private TextViewCheck() {
    }

    static void run(MainActivity a) {
        appearance(a);
        maxLines(a);
        tallHint(a);
        clearedHint(a);
    }

    private static String style(TextView t) {
        Typeface tf = t.getTypeface();
        return "weight=" + (tf == null ? 400 : tf.getWeight()) + " bold="
                + (tf != null && tf.isBold() || t.getPaint().isFakeBoldText()) + " caps="
                + t.isAllCaps();
    }

    private static void appearance(MainActivity a) {
        Button themed = new Button(a);
        themed.setText("ok");
        ViewGroup group = (ViewGroup) a.getLayoutInflater().inflate(R.layout.appearance, null);
        Log.d(TAG, "textAppearance button " + style(themed) + " shown="
                + themed.getTransformationMethod().getTransformation(themed.getText(), themed)
                + " boldCaps " + style((TextView) group.findViewById(R.id.appearance_bold_caps))
                + " direct " + style((TextView) group.findViewById(R.id.appearance_direct)));
    }

    private static int measureHeight(TextView t, int width) {
        t.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return t.getMeasuredHeight();
    }

    private static TextView text(MainActivity a, CharSequence s) {
        TextView t = new TextView(a);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        t.setText(s);
        return t;
    }

    /** "Read more": the line count past maxLines, and the height of the shown lines only. */
    private static void maxLines(MainActivity a) {
        TextView all = text(a, "1\n2\n3\n4");
        all.setLineSpacing(10, 1);
        TextView two = text(a, "1\n2\n3\n4");
        two.setLineSpacing(10, 1);
        two.setMaxLines(2);
        TextView twoAlone = text(a, "1\n2");
        twoAlone.setLineSpacing(10, 1);
        int allHeight = measureHeight(all, 200);
        int twoHeight = measureHeight(two, 200);
        // As if the text ended at the second line: its bottom padding, no spacing below it.
        Log.d(TAG, "textMaxLines lines=" + two.getLineCount() + "," + all.getLineCount()
                + " height=" + (twoHeight == measureHeight(twoAlone, 200)) + ","
                + (twoHeight < allHeight) + " maxLines=" + two.getMaxLines() + " maxHeight="
                + two.getMaxHeight());
    }

    private static void tallHint(MainActivity a) {
        String hint = "a hint of many words that wraps";
        TextView withHint = text(a, "a");
        withHint.setHint(hint);
        int h = measureHeight(withHint, 100);
        int textOnly = measureHeight(text(a, "a"), 100);
        int hintOnly = measureHeight(text(a, hint), 100);
        Log.d(TAG, "textHint taller=" + (hintOnly > textOnly) + " height="
                + (h == hintOnly) + " lines=" + withHint.getLineCount());
    }

    /** A laid out, horizontally scrolling field (a URL bar) whose hint is taken away. */
    private static void clearedHint(MainActivity a) {
        TextView t = text(a, "a");
        t.setHorizontallyScrolling(true);
        t.setHint("a hint wider than the field it is in");
        t.setLayoutParams(new FrameLayout.LayoutParams(100, 50));
        measureHeight(t, 100);
        t.layout(0, 0, 100, 50);
        t.setHint(null);
        boolean cleared = t.getHint() == null;
        t.setText("ab");
        Log.d(TAG, "textHint cleared=" + cleared + " text=" + t.getLayout().getText());
    }

    /**
     * The theme's textCursorDrawable (an inset 2dp bar tinted colorControlActivated) spans the
     * line, its inset padding around it, and is drawn in the accent color. Needs window focus
     * (the cursor blinks only then), so it runs late.
     */
    static void cursor(MainActivity a) {
        FrameLayout root = (FrameLayout) a.getWindow().getDecorView()
                .findViewById(android.R.id.content);
        EditText edit = new EditText(a);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        edit.setText("ab");
        edit.setBackground(null);
        edit.setPadding(10, 10, 10, 10);
        root.addView(edit, new FrameLayout.LayoutParams(200, ViewGroup.LayoutParams.WRAP_CONTENT));
        edit.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        edit.layout(0, 0, edit.getMeasuredWidth(), edit.getMeasuredHeight());
        edit.requestFocus();
        edit.setSelection(2); // shows the cursor now (blink restart), after the text
        Bitmap b = Bitmap.createBitmap(edit.getWidth(), edit.getHeight(),
                Bitmap.Config.ARGB_8888);
        edit.draw(new Canvas(b));
        Drawable d = edit.getTextCursorDrawable();
        android.graphics.Rect pad = new android.graphics.Rect();
        d.getPadding(pad);
        android.text.Layout layout = edit.getLayout();
        // AOSP clampHorizontalPosition: half a pixel to the left, truncated.
        int x = (int) Math.max(0.5f, layout.getPrimaryHorizontal(2) - 0.5f);
        android.graphics.Rect r = d.getBounds();
        android.content.res.TypedArray ta = a.getTheme().obtainStyledAttributes(
                new int[] {android.R.attr.colorControlActivated});
        int accentColor = ta.getColor(0, 0);
        ta.recycle();
        int px = b.getPixel(10 + r.left + pad.left + 2, 10 + (r.top + r.bottom) / 2);
        Log.d(TAG, "textCursor width=" + (r.width() == d.getIntrinsicWidth()) + " line="
                + (r.top + pad.top == layout.getLineTop(0)) + ","
                + (r.bottom - pad.bottom == layout.getLineBottom(0)) + " at="
                + (r.left + pad.left == x) + " accent=" + (px == accentColor ? "true"
                        : Integer.toHexString(px) + "!=" + Integer.toHexString(accentColor)));
        root.removeView(edit);
    }
}
