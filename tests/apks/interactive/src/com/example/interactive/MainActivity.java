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
 * {@code Links}).
 */
public class MainActivity extends Activity {
    private TextView status;
    private int clicks;
    private final StringBuilder typed = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = (TextView) findViewById(R.id.status);
        findViewById(R.id.button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clicks++;
                status.setText("Clicked " + clicks + (clicks == 1 ? " time" : " times"));
                Log.d("Input", "click " + clicks);
            }
        });
        if (System.getProperty("interactive.clipboard") != null) {
            addClipboardCheck();
        }
        if (System.getProperty("interactive.links") != null) {
            showLinks();
        }
    }

    /**
     * Two 60 px TextViews, each 80 px tall, from the window's top-left: a ClickableSpan on
     * "here" plus a Linkify'd URL, and an autoLink="web" URL alone.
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
        setContentView(root);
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
    public boolean onKeyDown(int keyCode, KeyEvent event) {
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
}
