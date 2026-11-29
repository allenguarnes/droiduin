package com.example.autofill.provider;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.autofill.AutofillManager;

/** Asks to be the autofill service (as password managers do on first run), then exits. */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AutofillManager afm = getSystemService(AutofillManager.class);
        Log.d(FixtureService.TAG, "supported " + afm.isAutofillSupported() + " enabled "
                + afm.hasEnabledAutofillServices());
        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                .setData(Uri.parse("package:" + getPackageName()));
        startActivityForResult(intent, 7);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        AutofillManager afm = getSystemService(AutofillManager.class);
        Log.d(FixtureService.TAG, "set service result " + resultCode + " enabled "
                + afm.hasEnabledAutofillServices() + " component "
                + afm.getAutofillServiceComponentName());
        finish();
    }
}
