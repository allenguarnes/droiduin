package com.example.activities;

import android.content.Intent;

/** "result": answers and finishes; "clear": goes back to Main with CLEAR_TOP; "back": Back. */
public class SecondActivity extends LoggingActivity {
    @Override
    int color() {
        return 0xffc03030;
    }

    @Override
    protected void onResume() {
        super.onResume();
        later(new Runnable() {
            @Override
            public void run() {
                String q = getIntent().getStringExtra("q");
                if ("result".equals(q)) {
                    setResult(RESULT_OK, new Intent().putExtra("a", "answer"));
                    finish();
                } else if ("clear".equals(q)) {
                    startActivity(new Intent(SecondActivity.this, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra("q", "cleared"));
                } else if ("back".equals(q)) {
                    pressBack();
                }
            }
        });
    }
}
