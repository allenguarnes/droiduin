package com.example.activities;

import android.content.Intent;

/** singleTop: restarts itself (onNewIntent), then starts Second, which clears back to Main. */
public class ThirdActivity extends LoggingActivity {
    @Override
    int color() {
        return 0xff30a040;
    }

    @Override
    protected void onResume() {
        super.onResume();
        final int step = mResumes;
        later(new Runnable() {
            @Override
            public void run() {
                if (step == 1) {
                    startActivity(new Intent(ThirdActivity.this, ThirdActivity.class)
                            .putExtra("q", "again"));
                } else if (step == 2) {
                    startActivity(new Intent(ThirdActivity.this, SecondActivity.class)
                            .putExtra("q", "clear"));
                }
            }
        });
    }
}
