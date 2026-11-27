package com.example.applinks;

import android.app.Activity;
import android.content.pm.verify.domain.DomainVerificationManager;
import android.content.pm.verify.domain.DomainVerificationUserState;
import android.os.Bundle;
import android.util.Log;

import java.util.Map;
import java.util.TreeMap;

/**
 * Logs the link it was opened with and the app's own domain verification
 * state (each host's DOMAIN_STATE_*, and whether link handling is allowed), then finishes.
 */
public class LinkActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String states;
        try {
            DomainVerificationUserState s = getSystemService(DomainVerificationManager.class)
                    .getDomainVerificationUserState(getPackageName());
            Map<String, Integer> sorted = new TreeMap<>(s.getHostToStateMap());
            states = sorted + " allowed=" + s.isLinkHandlingAllowed();
        } catch (Exception e) {
            states = e.toString();
        }
        Log.i("AppLinks", "opened " + getIntent().getData() + " states " + states);
        finish();
    }
}
