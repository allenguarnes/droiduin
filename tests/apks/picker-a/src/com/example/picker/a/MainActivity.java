package com.example.picker.a;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Asks for a picture for tests/framework/picker.sh: starts an {@code ACTION_PICK} of the
 * {@code type} extra for a result, explicitly for the {@code component} extra
 * ({@code <package>/<class>}) when given, else implicitly; then logs what came back and reads
 * it.
 */
public class MainActivity extends Activity {
    private static final String TAG = "PickerA";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            return;
        }
        Intent pick = new Intent(Intent.ACTION_PICK);
        String data = getIntent().getStringExtra("data");
        if (data != null) {
            pick.setDataAndType(Uri.parse(data), getIntent().getStringExtra("type"));
        } else {
            pick.setType(getIntent().getStringExtra("type"));
        }
        String component = getIntent().getStringExtra("component");
        if (component != null) {
            pick.setComponent(ComponentName.unflattenFromString(component));
        }
        try {
            startActivityForResult(pick, 1);
        } catch (Exception e) {
            Log.d(TAG, "start failed: " + e);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Uri uri = data == null ? null : data.getData();
        String read = "none";
        if (uri != null) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                }
                read = out.size() + " bytes " + new String(out.toByteArray(), 0,
                        Math.min(out.size(), 16), "ISO-8859-1").replaceAll("[^ -~]", ".");
            } catch (Exception e) {
                read = "failed: " + e;
            }
        }
        Log.d(TAG, "result code=" + resultCode + " scheme=" + (uri == null ? null : uri.getScheme())
                + " type=" + (uri == null ? null : getContentResolver().getType(uri))
                + " read=" + read);
        finish();
    }
}
