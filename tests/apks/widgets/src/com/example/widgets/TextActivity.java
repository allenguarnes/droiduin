package com.example.widgets;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.widget.TextView;

/** Text appearances, sizes, families, spacing, wrapping, ellipsizing, emoji, scripts, spans. */
public class TextActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.text);
        SpannableStringBuilder s = new SpannableStringBuilder();
        append(s, "Spans: ", null);
        append(s, "bold", new StyleSpan(Typeface.BOLD));
        s.append(' ');
        append(s, "red", new ForegroundColorSpan(Color.RED));
        s.append(' ');
        append(s, "big", new AbsoluteSizeSpan(24, true));
        s.append(' ');
        append(s, "under", new UnderlineSpan());
        s.append(' ');
        append(s, "marked", new BackgroundColorSpan(0xffffeb3b));
        ((TextView) findViewById(R.id.spans)).setText(s);
    }

    private static void append(SpannableStringBuilder s, String text, Object span) {
        int start = s.length();
        s.append(text);
        if (span != null) {
            s.setSpan(span, start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}
