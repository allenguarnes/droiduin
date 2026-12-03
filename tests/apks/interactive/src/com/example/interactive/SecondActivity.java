package com.example.interactive;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

/**
 * The second Activity of {@code interactive.close} (tag {@code Close}): a window-filling
 * orange (#ff8800) Button that, with {@code interactive.close=hang}, blocks the main thread for 30 s
 * when clicked; with {@code interactive.close=freeze} it does the same and, 1.5 s after the
 * click, stops the whole process (SIGSTOP through the supervisor), as a crash reporter
 * suspends every thread; with {@code interactive.close=stuck}, its onDestroy blocks the main
 * thread for 30 s (a close the app does not finish); with {@code interactive.close=back}, a
 * click moves the task to the back from a thread of its own, as Unity games quit; another
 * value does nothing on click.
 * Logs its creation and destruction.
 */
public class SecondActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(0xffff8800);
        Button button = new Button(this);
        button.setText("Second");
        button.setBackgroundColor(0xffff8800);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String mode = System.getProperty("interactive.close");
                if ("back".equals(mode)) {
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            Log.d("Close", "moved back " + moveTaskToBack(true));
                        }
                    }).start();
                }
                if ("freeze".equals(mode)) {
                    Log.d("Close", "freezing");
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            android.os.SystemClock.sleep(1_500);
                            android.os.Process.sendSignal(android.os.Process.myPid(), 19);
                        }
                    }).start();
                }
                if ("hang".equals(mode) || "freeze".equals(mode)) {
                    Log.d("Close", "hanging");
                    android.os.SystemClock.sleep(30_000);
                    Log.d("Close", "unhung");
                }
            }
        });
        root.addView(button, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        Log.d("Close", "second created");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if ("stuck".equals(System.getProperty("interactive.close"))) {
            Log.d("Close", "stuck in onDestroy");
            android.os.SystemClock.sleep(30_000);
        }
        Log.d("Close", "second destroyed");
    }
}
