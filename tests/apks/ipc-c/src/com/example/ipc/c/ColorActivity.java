package com.example.ipc.c;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

/**
 * Fills its window with #c03060 and stays (tests/framework/ipc.sh's late display: started in a
 * process that runs headless, from a caller in a cage, it shows in the cage).
 */
public class ColorActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        View v = new View(this);
        v.setBackgroundColor(0xffc03060);
        setContentView(v);
        Log.d(EchoService.TAG, "color created");
    }
}
