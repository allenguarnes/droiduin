package com.example.procs;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;

/**
 * Stage 0: starts WorkerService, tries to kill a process that isn't the app's, then restarts
 * the app through PhoenixActivity. Stage 1 (the restarted main process): crashes. Stage 2 (a
 * desktop launch while only the crash screen runs): marks the run done and finishes.
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int stage = readStage();
        ProcsApp.log("main onCreate stage=" + stage + " counter=" + ProcsApp.sCounter++
                + " pid=" + Process.myPid() + " from=" + getIntent().getStringExtra("from"));
        if (stage == 0) {
            writeStage(1);
            startService(new Intent(this, WorkerService.class));
            int victim = getIntent().getIntExtra("victim", -1);
            if (victim > 0) {
                Process.killProcess(victim);
            }
            ArrayList<Intent> restart = new ArrayList<>();
            restart.add(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            startActivity(new Intent(this, PhoenixActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putParcelableArrayListExtra("restart", restart)
                    .putExtra("pid", Process.myPid()));
        } else if (stage == 1) {
            writeStage(2);
            new Handler().post(new Runnable() {
                @Override
                public void run() {
                    throw new IllegalStateException("stage 1 crash");
                }
            });
        } else {
            writeStage(3);
            finish();
        }
    }

    private File stageFile() {
        return new File(getFilesDir(), "stage");
    }

    private int readStage() {
        try {
            return Integer.parseInt(new String(Files.readAllBytes(stageFile().toPath())).trim());
        } catch (IOException | NumberFormatException e) {
            return 0;
        }
    }

    private void writeStage(int stage) {
        try (FileOutputStream out = new FileOutputStream(stageFile())) {
            out.write(Integer.toString(stage).getBytes());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
