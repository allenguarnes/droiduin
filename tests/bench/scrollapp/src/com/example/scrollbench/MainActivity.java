package com.example.scrollbench;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Long View-based lists for the scroll benchmark, built in code. {@code -Dscrollbench.mode}:
 * {@code scrollview} (default) puts 400 rows in a ScrollView, so most of them are laid out
 * off screen; {@code listview} shows the same rows from a recycling ListView of 2,000 items.
 * Each row: a round colored badge with a letter, a title and a two-line subtitle.
 */
public class MainActivity extends Activity {
    private static final int[] COLORS = {
        0xFF5C6BC0, 0xFF26A69A, 0xFFEF5350, 0xFFFFA726, 0xFF8D6E63, 0xFF42A5F5, 0xFFAB47BC,
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if ("listview".equals(System.getProperty("scrollbench.mode"))) {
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
