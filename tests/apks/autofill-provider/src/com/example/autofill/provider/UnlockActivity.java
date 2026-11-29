package com.example.autofill.provider;

import android.app.Activity;
import android.app.assist.AssistStructure;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.autofill.Dataset;
import android.service.autofill.Field;
import android.service.autofill.FillResponse;
import android.service.autofill.Presentations;
import android.service.autofill.SaveInfo;
import android.util.Log;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillManager;
import android.widget.TextView;

/**
 * The vault's unlock screen: shows for a moment, then answers as if the user unlocked it,
 * with bob's dataset or (for a whole locked response) a response with carol's.
 */
public class UnlockActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView text = new TextView(this);
        text.setText("Unlocking the fixture vault...");
        setContentView(text);
        Intent intent = getIntent();
        AssistStructure structure = intent.getParcelableExtra(
                AutofillManager.EXTRA_ASSIST_STRUCTURE);
        Bundle state = intent.getBundleExtra(AutofillManager.EXTRA_CLIENT_STATE);
        boolean whole = intent.getBooleanExtra("whole", false);
        Log.d(FixtureService.TAG, "unlock " + (whole ? "response" : "dataset") + " for "
                + (structure != null ? structure.getActivityComponent().getPackageName() : null)
                + " state " + (state != null ? state.getString("seen") : null));
        AutofillId[] fields = FixtureService.fields(structure);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Intent result = new Intent();
            if (whole) {
                result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT,
                        new FillResponse.Builder()
                                .addDataset(dataset(fields, "carol", "carol-pass"))
                                .setSaveInfo(new SaveInfo.Builder(
                                        SaveInfo.SAVE_DATA_TYPE_PASSWORD, fields).build())
                                .build());
            } else {
                result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT,
                        dataset(fields, "bob", "bob-pass"));
            }
            setResult(RESULT_OK, result);
            finish();
        }, 500);
    }

    private Dataset dataset(AutofillId[] fields, String user, String password) {
        android.widget.RemoteViews rv = new android.widget.RemoteViews(getPackageName(),
                R.layout.item);
        rv.setTextViewText(R.id.text, user);
        return new Dataset.Builder(new Presentations.Builder().setMenuPresentation(rv).build())
                .setId(user)
                .setField(fields[0], new Field.Builder()
                        .setValue(android.view.autofill.AutofillValue.forText(user)).build())
                .setField(fields[1], new Field.Builder()
                        .setValue(android.view.autofill.AutofillValue.forText(password)).build())
                .build();
    }
}
