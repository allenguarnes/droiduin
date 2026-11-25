package com.example.scrollbench;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Long View-based lists for the scroll benchmark, built in code. {@code -Dscrollbench.mode}:
 * {@code scrollview} (default) puts 400 rows in a ScrollView, so most of them are laid out
 * off screen; {@code listview} shows the same rows from a recycling ListView of 2,000 items.
 * Each row: a round colored badge with a letter, a title and a two-line subtitle.
 * {@code layers} is the layer benchmark: {@link #PAGES} full-window pages of 25 rows each
 * (every row with a {@link Sparkline} too),
 * stacked, sliding and fading in a loop like a pager swipe or a fragment transition (alpha and
 * translationX only, their content never changes). {@code -Dscrollbench.layer} gives the pages
 * a layer: {@code hardware} (default), {@code software} or {@code none}.
 */
public class MainActivity extends Activity {
    private static final int[] COLORS = {
        0xFF5C6BC0, 0xFF26A69A, 0xFFEF5350, 0xFFFFA726, 0xFF8D6E63, 0xFF42A5F5, 0xFFAB47BC,
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        String mode = System.getProperty("scrollbench.mode");
        if ("layers".equals(mode)) {
            setContentView(layers());
        } else if ("listview".equals(mode)) {
            ListView list = new ListView(this);
            list.setAdapter(new BaseAdapter() {
                @Override
                public int getCount() {
                    return 2000;
                }

                @Override
                public Object getItem(int position) {
                    return position;
                }

                @Override
                public long getItemId(int position) {
                    return position;
                }

                @Override
                public View getView(int position, View convert, ViewGroup parent) {
                    Row row = convert instanceof Row ? (Row) convert : new Row(MainActivity.this);
                    row.bind(position);
                    return row;
                }
            });
            setContentView(list);
        } else {
            ScrollView scroll = new ScrollView(this);
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < 400; i++) {
                Row row = new Row(this);
                row.bind(i);
                column.addView(row);
            }
            scroll.addView(column);
            setContentView(scroll);
        }
    }

    static final int PAGES = 4;

    /** The {@code layers} benchmark's pages, animating from the first frame on. */
    private View layers() {
        String type = System.getProperty("scrollbench.layer", "hardware");
        int layer = "none".equals(type) ? View.LAYER_TYPE_NONE
                : "software".equals(type) ? View.LAYER_TYPE_SOFTWARE : View.LAYER_TYPE_HARDWARE;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        final View[] pages = new View[PAGES];
        for (int p = 0; p < PAGES; p++) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setBackgroundColor(0xFFF1F3F4);
            for (int i = 0; i < 25; i++) {
                Row row = new Row(this);
                row.bind(p * 25 + i);
                row.addView(new Sparkline(this, p * 25 + i), new LinearLayout.LayoutParams(
                        (int) (90 * getResources().getDisplayMetrics().density),
                        ViewGroup.LayoutParams.MATCH_PARENT));
                page.addView(row);
            }
            page.setLayerType(layer, null);
            root.addView(page, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            pages[p] = page;
        }
        ValueAnimator anim = ValueAnimator.ofFloat(0f, PAGES);
        anim.setDuration(1500L * PAGES);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                int w = pages[0].getWidth();
                for (int p = 0; p < PAGES; p++) {
                    // Each page slides in from the right and fades, one after another.
                    float x = p - t;
                    if (x < -PAGES / 2f) {
                        x += PAGES;
                    }
                    pages[p].setTranslationX(x * w * 0.5f);
                    pages[p].setAlpha(Math.max(0f, 1f - Math.abs(x) * 0.6f));
                }
            }
        });
        anim.start();
        return root;
    }

    /** A stroked 120-point polyline over a filled band: a chart cell, costly to draw. */
    static final class Sparkline extends View {
        private final Path mPath = new Path();
        private final Paint mLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBand = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int mSeed;

        Sparkline(Context context, int seed) {
            super(context);
            mSeed = seed;
            mLine.setStyle(Paint.Style.STROKE);
            mLine.setStrokeWidth(2f);
            mLine.setColor(COLORS[seed % COLORS.length]);
            mBand.setColor(0x2200897B);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            canvas.drawRect(0, h * 0.25f, w, h * 0.75f, mBand);
            mPath.rewind();
            for (int i = 0; i < 120; i++) {
                float x = w * i / 119f;
                float y = h * (0.5f + 0.4f * (float) Math.sin((i + mSeed * 7) * 0.31)
                        * (float) Math.cos(i * 0.07));
                if (i == 0) {
                    mPath.moveTo(x, y);
                } else {
                    mPath.lineTo(x, y);
                }
            }
            canvas.drawPath(mPath, mLine);
        }
    }

    /** One list row. */
    static final class Row extends LinearLayout {
        private final TextView mBadge;
        private final TextView mTitle;
        private final TextView mSubtitle;
        private final GradientDrawable mCircle = new GradientDrawable();

        Row(Context context) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            int pad = (int) (12 * d);
            setPadding(pad, pad, pad, pad);
            mCircle.setShape(GradientDrawable.OVAL);
            mBadge = new TextView(context);
            mBadge.setBackground(mCircle);
            mBadge.setGravity(Gravity.CENTER);
            mBadge.setTextColor(Color.WHITE);
            mBadge.setTextSize(18);
            int size = (int) (40 * d);
            addView(mBadge, new LayoutParams(size, size));
            LinearLayout text = new LinearLayout(context);
            text.setOrientation(VERTICAL);
            LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = pad;
            addView(text, lp);
            mTitle = new TextView(context);
            mTitle.setTextSize(16);
            mTitle.setTextColor(0xFF202124);
            text.addView(mTitle);
            mSubtitle = new TextView(context);
            mSubtitle.setTextSize(13);
            mSubtitle.setTextColor(0xFF5F6368);
            mSubtitle.setMaxLines(2);
            text.addView(mSubtitle);
        }

        void bind(int position) {
            mCircle.setColor(COLORS[position % COLORS.length]);
            mBadge.setText(String.valueOf((char) ('A' + position % 26)));
            mTitle.setText("Item " + position + ": a row with a badge and two lines of text");
            mSubtitle.setText("Subtitle " + position + " wraps to a second line when the window"
                    + " is narrow, like a message preview or a file's details.");
        }
    }
}
