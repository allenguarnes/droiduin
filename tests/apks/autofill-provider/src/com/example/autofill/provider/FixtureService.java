package com.example.autofill.provider;

import android.app.PendingIntent;
import android.app.assist.AssistStructure;
import android.content.Intent;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.Dataset;
import android.service.autofill.Field;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.Presentations;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.service.autofill.SaveRequest;
import android.util.Log;
import android.view.View;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;

import java.util.List;

/**
 * Answers every fill request with fixed datasets for the username and password fields it
 * finds by their autofill hints: alice (filled at once) and bob (behind {@link
 * UnlockActivity}); an activity named LockedActivity gets a response locked as a whole
 * instead. Saves are logged.
 */
public class FixtureService extends AutofillService {
    static final String TAG = "AfProvider";

    @Override
    public void onConnected() {
        Log.d(TAG, "connected");
    }

    @Override
    public void onDisconnected() {
        Log.d(TAG, "disconnected");
    }

    @Override
    public void onFillRequest(FillRequest request, CancellationSignal cancel,
            FillCallback callback) {
        List<FillContext> contexts = request.getFillContexts();
        AssistStructure structure = contexts.get(contexts.size() - 1).getStructure();
        AutofillId[] fields = fields(structure);
        String activity = structure.getActivityComponent().flattenToShortString();
        Bundle state = request.getClientState();
        Log.d(TAG, "fill request from " + activity + " username " + (fields[0] != null)
                + " password " + (fields[1] != null) + " contexts " + contexts.size()
                + " state " + (state != null ? state.getString("seen") : null)
                + " typed password visible " + typedPasswordVisible(structure, fields[1]));
        if (fields[0] == null || fields[1] == null) {
            callback.onSuccess(null);
            return;
        }
        Bundle newState = new Bundle();
        newState.putString("seen", "yes");
        FillResponse.Builder response = new FillResponse.Builder()
                .setClientState(newState)
                .setSaveInfo(new SaveInfo.Builder(
                        SaveInfo.SAVE_DATA_TYPE_USERNAME | SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                        fields).build());
        if (activity.endsWith("LockedActivity")) {
            Intent unlock = new Intent(this, UnlockActivity.class).putExtra("whole", true);
            PendingIntent pi = PendingIntent.getActivity(this, 1, unlock,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
            response.setAuthentication(fields, pi.getIntentSender(),
                    new Presentations.Builder().setMenuPresentation(item("Unlock vault"))
                            .build());
        } else {
            response.addDataset(dataset(fields, "alice", "alice-pass"));
            Intent unlock = new Intent(this, UnlockActivity.class).putExtra("whole", false);
            PendingIntent pi = PendingIntent.getActivity(this, 2, unlock,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_CANCEL_CURRENT);
            Field empty = new Field.Builder().setPresentations(
                    new Presentations.Builder().setMenuPresentation(item("bob (locked)"))
                            .build()).build();
            response.addDataset(new Dataset.Builder()
                    .setField(fields[0], empty)
                    .setField(fields[1], empty)
                    .setId("bob")
                    .setAuthentication(pi.getIntentSender())
                    .build());
        }
        callback.onSuccess(response.build());
    }

    /** The username and password fields, by autofill hint. */
    static AutofillId[] fields(AssistStructure structure) {
        AutofillId[] out = new AutofillId[2];
        for (int i = 0; i < structure.getWindowNodeCount(); i++) {
            find(structure.getWindowNodeAt(i).getRootViewNode(), out);
        }
        return out;
    }

    private static void find(AssistStructure.ViewNode node, AutofillId[] out) {
        String[] hints = node.getAutofillHints();
        if (hints != null) {
            for (String h : hints) {
                if (View.AUTOFILL_HINT_USERNAME.equals(h)) {
                    out[0] = node.getAutofillId();
                } else if (View.AUTOFILL_HINT_PASSWORD.equals(h)) {
                    out[1] = node.getAutofillId();
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            find(node.getChildAt(i), out);
        }
    }

    /** Whether the fill request shows the password the user typed (it must not). */
    private static boolean typedPasswordVisible(AssistStructure s, AutofillId password) {
        AssistStructure.ViewNode n = password != null ? node(s, password) : null;
        return n != null && n.getAutofillValue() != null
                && n.getAutofillValue().getTextValue().length() > 0;
    }

    static AssistStructure.ViewNode node(AssistStructure s, AutofillId id) {
        for (int i = 0; i < s.getWindowNodeCount(); i++) {
            AssistStructure.ViewNode n = node(s.getWindowNodeAt(i).getRootViewNode(), id);
            if (n != null) {
                return n;
            }
        }
        return null;
    }

    private static AssistStructure.ViewNode node(AssistStructure.ViewNode n, AutofillId id) {
        if (id.equals(n.getAutofillId())) {
            return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AssistStructure.ViewNode found = node(n.getChildAt(i), id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    RemoteViews item(String text) {
        RemoteViews rv = new RemoteViews(getPackageName(), R.layout.item);
        rv.setTextViewText(R.id.text, text);
        return rv;
    }

    Dataset dataset(AutofillId[] fields, String user, String password) {
        Presentations p = new Presentations.Builder().setMenuPresentation(item(user)).build();
        return new Dataset.Builder(p)
                .setId(user)
                .setField(fields[0], new Field.Builder()
                        .setValue(AutofillValue.forText(user)).build())
                .setField(fields[1], new Field.Builder()
                        .setValue(AutofillValue.forText(password)).build())
                .build();
    }

    @Override
    public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        List<FillContext> contexts = request.getFillContexts();
        AssistStructure structure = contexts.get(contexts.size() - 1).getStructure();
        AutofillId[] fields = fields(structure);
        Log.d(TAG, "save from " + structure.getActivityComponent().getPackageName()
                + " username " + value(structure, fields[0])
                + " password " + value(structure, fields[1])
                + " state " + (request.getClientState() != null
                        ? request.getClientState().getString("seen") : null)
                + " datasets " + request.getDatasetIds());
        callback.onSuccess();
    }

    private static String value(AssistStructure s, AutofillId id) {
        AssistStructure.ViewNode n = id != null ? node(s, id) : null;
        return n != null && n.getAutofillValue() != null
                ? n.getAutofillValue().getTextValue().toString() : null;
    }
}
