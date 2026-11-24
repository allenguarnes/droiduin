package com.example.procs;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;

import java.util.ArrayList;

/** ProcessPhoenix's restart, in :phoenix: kill the main process, start it again, exit. */
public class PhoenixActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ProcsApp.log("phoenix onCreate counter=" + ProcsApp.sCounter++ + " pid="
                + Process.myPid());
        Process.killProcess(getIntent().getIntExtra("pid", -1));
        ArrayList<Intent> intents = getIntent().getParcelableArrayListExtra("restart");
        startActivities(intents.toArray(new Intent[0]));
        finish();
        Runtime.getRuntime().exit(0);
    }
}
