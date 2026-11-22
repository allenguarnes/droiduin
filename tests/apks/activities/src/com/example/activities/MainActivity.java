package com.example.activities;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;

/**
 * The script, one step per resume: start Second for a result; start Third implicitly; after
 * Third's CLEAR_TOP comes back here, check resolution and a missing activity, then start
 * Second to go Back from; finally press Back here, which ends the app. In the misc phase,
 * Main starts Misc, then finishes and starts Second (a trampoline); Second then finishes.
 */
public class MainActivity extends LoggingActivity {
    @Override
    int color() {
        return 0xff3060c0;
    }

    @Override
    protected void onResume() {
        super.onResume();
        final int step = mResumes;
        later(new Runnable() {
            @Override
            public void run() {
                next(step);
            }
        });
    }

    private void next(int step) {
        if (UP) {
            up();
            return;
        }
        if (MISC) {
            if (step == 1) {
                startActivity(new Intent(this, MiscActivity.class));
            } else {
                // A trampoline finishing first: the stack empties while Second's start waits.
                finish();
                startActivity(new Intent(this, SecondActivity.class).putExtra("q", "trampoline"));
            }
            return;
        }
        switch (step) {
            case 1:
                startActivityForResult(new Intent(this, SecondActivity.class)
                        .putExtra("q", "result"), 7);
                break;
            case 2:
                startActivity(new Intent("com.example.activities.THIRD").putExtra("q", "implicit"));
                break;
            case 3:
                resolve("https://example.org/third/1");
                resolve("https://example.org/other");
                resolve("content://nothing/here");
                try {
                    startActivity(new Intent("com.example.activities.NOPE"));
                } catch (ActivityNotFoundException e) {
                    log("not found: " + e.getMessage());
                }
                startActivity(new Intent(this, SecondActivity.class).putExtra("q", "back"));
                break;
            case 4:
                pressBack();
                break;
            default:
                break;
        }
    }

    /** Up phase: a synthetic stack Main, UpParent, UpChild; last, Back ends the app. */
    private void up() {
        if (sUpStep == 0) {
            sUpStep = 1;
            android.app.TaskStackBuilder b = android.app.TaskStackBuilder.create(this)
                    .addNextIntentWithParentStack(new Intent(this, UpChildActivity.class)
                            .putExtra("q", "stack"));
            StringBuilder sb = new StringBuilder("stack ").append(b.getIntentCount());
            for (Intent i : b.getIntents()) {
                sb.append(' ').append(i.getComponent().getShortClassName());
            }
            sb.append(" main=").append(Intent.ACTION_MAIN.equals(b.editIntentAt(0).getAction()))
                    .append(" flags=").append(Integer.toHexString(b.getIntents()[0].getFlags()))
                    .append(" pending=").append(b.getPendingIntent(0,
                            android.app.PendingIntent.FLAG_IMMUTABLE) != null)
                    .append(" mainParent=").append(getParentActivityIntent());
            log(sb.toString());
            b.startActivities();
        } else if (sUpStep == 5) {
            sUpStep = 6;
            pressBack();
        }
    }

    private void resolve(String uri) {
        android.content.ComponentName c = new Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                .resolveActivity(getPackageManager());
        log("resolve " + uri + " -> " + (c != null ? c.flattenToShortString() : null));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        log("onActivityResult " + requestCode + " " + resultCode + " "
                + (data != null ? data.getStringExtra("a") : null));
    }
}
