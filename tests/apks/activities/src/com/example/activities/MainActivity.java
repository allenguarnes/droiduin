package com.example.activities;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;

/**
 * The script, one step per resume: start Second for a result; start Third implicitly; after
 * Third's CLEAR_TOP comes back here, check resolution and a missing activity, then start
 * Second to go Back from; finally press Back here, which ends the app.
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
