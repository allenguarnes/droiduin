package com.example.pushclient;

import android.app.IntentService;
import android.content.Intent;
import android.util.Log;

/** Where the app handles a message, as a FirebaseMessagingService. */
public class PushService extends IntentService {
    public PushService() {
        super("PushService");
    }

    @Override
    protected void onHandleIntent(Intent intent) {
        Log.d("PushClient", "handled " + intent.getStringExtra("text"));
    }
}
