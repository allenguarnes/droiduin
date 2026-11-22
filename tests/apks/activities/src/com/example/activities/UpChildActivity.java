package com.example.activities;

/** Up phase: Back from the synthetic stack reaches UpParent; Up recreates UpParent. */
public class UpChildActivity extends LoggingActivity {
    @Override
    int color() {
        return 0xff40a0a0;
    }

    @Override
    protected void onResume() {
        super.onResume();
        later(new Runnable() {
            @Override
            public void run() {
                if (sUpStep == 1) {
                    sUpStep = 2;
                    log("parent " + getParentActivityIntent().getComponent().getShortClassName()
                            + " recreate=" + shouldUpRecreateTask(getParentActivityIntent()));
                    pressBack();
                } else if (sUpStep == 3) {
                    sUpStep = 4;
                    log("navigateUp " + onNavigateUp());
                }
            }
        });
    }
}
