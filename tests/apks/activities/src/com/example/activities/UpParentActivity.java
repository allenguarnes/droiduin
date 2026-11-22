package com.example.activities;

import android.content.Intent;

/** Up phase: the manifest parent of UpChild (its own parent is Main). */
public class UpParentActivity extends LoggingActivity {
    @Override
    int color() {
        return 0xff8040a0;
    }

    @Override
    protected void onResume() {
        super.onResume();
        later(new Runnable() {
            @Override
            public void run() {
                if (sUpStep == 2) {
                    sUpStep = 3;
                    startActivity(new Intent(UpParentActivity.this, UpChildActivity.class)
                            .putExtra("q", "up"));
                } else if (sUpStep == 4) {
                    sUpStep = 5;
                    // Not in the task: only this Activity finishes.
                    log("navigateUpTo missing="
                            + navigateUpTo(new Intent(UpParentActivity.this, ThirdActivity.class)));
                }
            }
        });
    }
}
