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

/**
 * Stage 0: starts WorkerService (which restarts the app through PhoenixActivity) and tries to
 * kill a process that isn't the app's. Stage 1 (the restarted main process): crashes. Stage 2 (a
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
