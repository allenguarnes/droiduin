package com.example.picker.b;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/**
 * A gallery's picker for tests/framework/picker.sh: answers at once with a picture its
 * provider ({@link Files}, not exported) serves, readable by the caller through the result's
 * grant.
 */
public class PickActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d("PickerB", "pick for " + getCallingPackage() + " type=" + getIntent().getType());
        Intent result = new Intent()
                .setData(Uri.parse("content://com.example.picker.b.files/picked.png"))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        setResult(RESULT_OK, result);
        finish();
    }
}
