package droiduin.autofill;

import android.app.Activity;
import android.app.assist.AssistStructure;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.service.autofill.Dataset;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.service.autofill.SaveRequest;
import android.util.Log;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillManager;
import android.view.autofill.AutofillValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;

/**
 * One app's autofill session in the service's process, AOSP's
 * {@code com.android.server.autofill.Session}: fill requests (a new one, AOSP's partition, for
 * a field no response mentions), their responses, the dataset picker for the field the user
 * is in ({@link FillWindow}), the authentication the service asks for (its own activity,
 * started here for its result with the structure and client state, AOSP's
 * {@code EXTRA_AUTHENTICATION_RESULT} replacing the response or dataset), filling the picked
 * dataset into the app ({@link Wire#AUTOFILL}), and on commit the save check and prompt
 * ({@link SaveWindow}) and the save request with the values the user entered.
 *
 * <p>The service gets {@link #FILL_TIMEOUT_MS} to answer a request and {@link #SAVE_TIMEOUT_MS}
 * a save, as AOSP's {@code RemoteFillService}; a later answer is ignored. Main thread only.
 */
final class HostSession {
    private static final String TAG = "AutofillSession";
    static final long FILL_TIMEOUT_MS = 5_000;
    static final long SAVE_TIMEOUT_MS = 5_000;
    /** AOSP {@code AutofillManagerService.DEFAULT_MAX_PARTITIONS_SIZE}. */
    private static final int MAX_PARTITIONS = 10;

    private final AutofillHost mHost;
    private final IBinder mClient;
    private final String mPackage;
    private final ArrayList<FillContext> mContexts = new ArrayList<>();
    private final ArrayList<FillResponse> mResponses = new ArrayList<>();
    private Bundle mClientState;
    private final ArrayList<String> mSelectedDatasetIds = new ArrayList<>();
    /** The values autofill put in fields, by field. */
    private final HashMap<AutofillId, AutofillValue> mFilled = new HashMap<>();
    private int mNextRequestId = 1;
    /** The request the service has yet to answer (0: none), and how to cancel it. */
    private int mPendingRequest;
    private CancellationSignal mPendingCancel;
    private Runnable mPendingTimeout;
    private AutofillId mCurrent;
    /** The current field's width, dp: the least the picker takes. */
    private float mCurrentWidthDp;
    /** The app's window's xdg-foreign handle, the parent of the picker and save prompt. */
    private String mParent;
    private FillWindow mPicker;
    private AutofillId mPickerFor;
    private SaveWindow mSave;
    /** The service is held bound for this session ({@link AutofillHost#hold}). */
    private boolean mHeld;
    private boolean mDestroyed;

    HostSession(AutofillHost host, IBinder client, String callerPackage) {
        mHost = host;
        mClient = client;
        mPackage = callerPackage;
    }

    // ---- requests ----

    /** A fill request for {@code focused} with the app's {@code structure}. */
    void request(AutofillId focused, Wire.Anchor anchor, int flags, AssistStructure structure) {
        if (mDestroyed) {
            return;
        }
        if (mResponses.size() >= MAX_PARTITIONS) {
            Log.w(TAG, "Too many requests in one session: not asking again");
            return;
        }
        // The app may name any activity: its package is the one droiduin-system says it is.
        ComponentName activity = structure.getActivityComponent();
        if (activity == null || !mPackage.equals(activity.getPackageName())) {
            structure.setActivityComponent(new ComponentName(mPackage,
                    activity != null ? activity.getClassName() : mPackage));
        }
        mCurrent = focused;
        anchor(anchor);
        cancelPending();
        final int requestId = mNextRequestId++;
        mContexts.add(new FillContext(requestId, structure, focused));
        FillRequest request = new FillRequest(requestId, new ArrayList<>(mContexts),
                mClientState, flags);
        mPendingRequest = requestId;
        mPendingCancel = new CancellationSignal();
        mPendingTimeout = () -> {
            Log.w(TAG, "Fill request " + requestId + " timed out");
            onFillReply(requestId, "timed out");
        };
        mHost.main.postDelayed(mPendingTimeout, FILL_TIMEOUT_MS);
        mHost.connect();
        Log.i(TAG, "Fill request " + requestId + " for " + mPackage + " on " + focused);
        try {
            mHost.service.onFillRequest(request, mPendingCancel, new FillCallback(
                    reply -> mHost.main.post(() -> onFillReply(requestId, reply))));
        } catch (RuntimeException e) {
            Log.e(TAG, "onFillRequest failed", e);
            onFillReply(requestId, e.toString());
        }
    }

    private void cancelPending() {
        if (mPendingRequest != 0) {
            mHost.main.removeCallbacks(mPendingTimeout);
            mPendingCancel.cancel();
            mPendingRequest = 0;
        }
    }

    /** The service's answer to request {@code requestId}: a response, null, or a failure. */
    private void onFillReply(int requestId, Object reply) {
        if (mDestroyed || requestId != mPendingRequest) {
            return;
        }
        mHost.main.removeCallbacks(mPendingTimeout);
        if (reply instanceof CharSequence failure) {
            mPendingCancel.cancel();
        }
        mPendingRequest = 0;
        FillResponse response = reply instanceof FillResponse r && r.getDisableDuration() == 0
                ? r : null;
        if (response == null) {
            Log.i(TAG, "Fill request " + requestId + ": no response"
                    + (reply instanceof CharSequence f ? " (" + f + ")" : ""));
            // AOSP: a session without any response has nothing to fill or save.
            if (mResponses.isEmpty()) {
                destroy(true);
            }
            return;
        }
        Log.i(TAG, "Fill request " + requestId + ": " + response.getDatasets().size()
                + " datasets" + (response.getAuthentication() != null ? ", authentication" : "")
                + (response.getSaveInfo() != null ? ", save info" : ""));
        mResponses.add(response);
        if (response.getClientState() != null) {
            mClientState = response.getClientState();
        }
        track(response);
        if (mCurrent != null) {
            show(mCurrent);
        }
    }

    /** Tells the app what to send at commit and when to commit ({@link Wire#TRACK}). */
    private void track(FillResponse response) {
        SaveInfo info = response.getSaveInfo();
        if (info == null) {
            return;
        }
        ArrayList<AutofillId> ids = new ArrayList<>();
        if (info.getRequiredIds() != null) {
            ids.addAll(Arrays.asList(info.getRequiredIds()));
        }
        if (info.getOptionalIds() != null) {
            ids.addAll(Arrays.asList(info.getOptionalIds()));
        }
        int flags = info.getFlags();
        call(Wire.TRACK, p -> {
            Wire.writeIds(p, ids);
            p.writeBoolean((flags & SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE) != 0);
            p.writeTypedObject(info.getTriggerId(), 0);
            p.writeBoolean((flags & SaveInfo.FLAG_DONT_SAVE_ON_FINISH) == 0);
        });
    }

    // ---- the app's field ----

    void entered(AutofillId field, Wire.Anchor anchor) {
        if (mDestroyed) {
            return;
        }
        mCurrent = field;
        anchor(anchor);
        if (responseFor(field) != null) {
            show(field);
        } else {
            hidePicker();
            if (mPendingRequest == 0 && shouldStartNewPartition(field)) {
                call(Wire.NEEDS_REQUEST, p -> field.writeToParcel(p, 0));
            }
        }
    }

    /** The current field's anchor; the app's window handle stays until a new one comes. */
    private void anchor(Wire.Anchor anchor) {
        mCurrentWidthDp = anchor.widthDp();
        if (anchor.parent() != null) {
            mParent = anchor.parent();
        }
    }

    void exited(AutofillId field) {
        if (field.equals(mPickerFor)) {
            hidePicker();
        }
        if (field.equals(mCurrent)) {
            mCurrent = null;
        }
    }

    /** What the user types in the field whose picker shows: its filter. */
    void valueChanged(AutofillId field, AutofillValue value) {
        if (mPicker == null || !field.equals(mPickerFor)) {
            return;
        }
        // AOSP: a value autofill put there filters nothing.
        if (value != null && value.equals(mFilled.get(field))) {
            return;
        }
        mPicker.setFilterText(value != null && value.isText()
                ? value.getTextValue().toString() : null);
        if (!mPicker.hasItems()) {
            hidePicker();
        }
    }

    /** AOSP {@code shouldStartNewPartitionLocked}: no response mentions the field. */
    private boolean shouldStartNewPartition(AutofillId id) {
        for (FillResponse r : mResponses) {
            if (contains(r.getIgnoredIds(), id) || contains(r.getAuthenticationIds(), id)) {
                return false;
            }
            SaveInfo info = r.getSaveInfo();
            if (info != null && (contains(info.getRequiredIds(), id)
                    || contains(info.getOptionalIds(), id))) {
                return false;
            }
            for (Dataset d : r.getDatasets()) {
                if (d.getFieldIds().contains(id)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean contains(AutofillId[] ids, AutofillId id) {
        return ids != null && Arrays.asList(ids).contains(id);
    }

    /** The latest response that fills {@code id} (its datasets or its authentication). */
    private FillResponse responseFor(AutofillId id) {
        for (int i = mResponses.size() - 1; i >= 0; i--) {
            FillResponse r = mResponses.get(i);
            if (r.getAuthentication() != null) {
                if (contains(r.getAuthenticationIds(), id)) {
                    return r;
                }
                continue;
            }
            for (Dataset d : r.getDatasets()) {
                if (d.getFieldIds().contains(id)) {
                    return r;
                }
            }
        }
        return null;
    }

    // ---- the picker ----

    private void show(AutofillId field) {
        FillResponse response = responseFor(field);
        if (response == null) {
            hidePicker();
            return;
        }
        hidePicker();
        CharSequence label = serviceLabel();
        FillWindow picker = new FillWindow(mHost.service, response, field, null,
                windowTitle(label), mCurrentWidthDp, mParent, new FillWindow.Callback() {
                    @Override
                    public void onDatasetPicked(Dataset dataset) {
                        picked(response, dataset);
                    }

                    @Override
                    public void onResponsePicked(FillResponse r) {
                        authenticate(r, null);
                    }

                    @Override
                    public void onDismissed() {
                        hidePicker();
                    }
                });
        if (!picker.hasItems()) {
            return;
        }
        mPicker = picker;
        mPickerFor = field;
        picker.show();
        call(Wire.UI_SHOWN, p -> field.writeToParcel(p, 0));
    }

    private void hidePicker() {
        if (mPicker == null) {
            return;
        }
        mPicker.hide();
        mPicker = null;
        AutofillId field = mPickerFor;
        mPickerFor = null;
        if (!mDestroyed) {
            call(Wire.UI_HIDDEN, p -> field.writeToParcel(p, 0));
        }
    }

    private void picked(FillResponse response, Dataset dataset) {
        if (dataset.getAuthentication() != null) {
            authenticate(response, dataset);
        } else {
            fill(dataset);
        }
    }

    /** Fills {@code dataset}'s fields into the app ({@link Wire#AUTOFILL}). */
    private void fill(Dataset dataset) {
        hidePicker();
        ArrayList<AutofillId> ids = new ArrayList<>();
        ArrayList<AutofillValue> values = new ArrayList<>();
        List<AutofillId> fieldIds = dataset.getFieldIds();
        for (int i = 0; i < fieldIds.size(); i++) {
            AutofillId id = fieldIds.get(i);
            AutofillValue v = dataset.getFieldValues().get(i);
            if (id != null && v != null) {
                ids.add(id);
                values.add(v);
                mFilled.put(id, v);
            }
        }
        if (dataset.getId() != null) {
            mSelectedDatasetIds.add(dataset.getId());
        }
        Log.i(TAG, "Filling " + ids.size() + " fields of " + mPackage);
        call(Wire.AUTOFILL, p -> {
            Wire.writeIds(p, ids);
            Wire.writeValues(p, values);
        });
    }

    /**
     * The service's authentication for {@code response} (all of it, {@code dataset} null) or
     * one dataset: its activity, started here with the structure and client state, answers
     * with a response or dataset that replaces it (AOSP
     * {@code Session.setAuthenticationResultLocked}).
     */
    private void authenticate(FillResponse response, Dataset dataset) {
        hidePicker();
        IntentSender sender = dataset != null ? dataset.getAuthentication()
                : response.getAuthentication();
        Intent fillIn = new Intent();
        fillIn.putExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE,
                mContexts.get(mContexts.size() - 1).getStructure());
        fillIn.putExtra(AutofillManager.EXTRA_CLIENT_STATE, mClientState);
        Log.i(TAG, "Authenticating " + (dataset != null ? "a dataset" : "the response"));
        boolean started = sender.startForCallback(fillIn,
                (code, data) -> onAuthenticated(response, dataset, code, data));
        if (!started) {
            Log.w(TAG, "The authentication can't report its result here; started without");
            try {
                sender.sendIntent(mHost.service, 0, fillIn, null, null);
            } catch (IntentSender.SendIntentException e) {
                Log.w(TAG, "Authentication not started: " + e);
            }
        }
    }

    private void onAuthenticated(FillResponse response, Dataset dataset, int code, Intent data) {
        if (mDestroyed) {
            return;
        }
        if (code != Activity.RESULT_OK || data == null) {
            Log.i(TAG, "Authentication cancelled");
            return;
        }
        Bundle newState = data.getBundleExtra(AutofillManager.EXTRA_CLIENT_STATE);
        if (newState != null) {
            mClientState = newState;
        }
        Parcelable result = data.getParcelableExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT);
        boolean ephemeral = data.getBooleanExtra(
                AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET, false);
        int at = mResponses.indexOf(response);
        if (result instanceof FillResponse replacement && at >= 0) {
            Log.i(TAG, "Authenticated: a new response");
            mResponses.set(at, replacement);
            if (replacement.getClientState() != null) {
                mClientState = replacement.getClientState();
            }
            track(replacement);
            if (mCurrent != null) {
                show(mCurrent);
            }
        } else if (result instanceof Dataset authenticated && dataset != null) {
            Log.i(TAG, "Authenticated: a dataset");
            List<Dataset> datasets = response.getDatasets();
            int i = datasets.indexOf(dataset);
            if (!ephemeral && i >= 0) {
                datasets.set(i, authenticated);
            }
            fill(authenticated);
        } else {
            Log.w(TAG, "Authentication result " + result + " is not usable here");
        }
    }

    // ---- commit and save ----

    /** The app committed ({@code values} of the tracked fields) or cancelled. */
    void finish(boolean commit, List<AutofillId> ids, List<AutofillValue> values) {
        hidePicker();
        if (!commit || mDestroyed) {
            destroy(false);
            return;
        }
        HashMap<AutofillId, AutofillValue> current = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            current.put(ids.get(i), values.get(i));
        }
        SaveInfo info = null;
        for (FillResponse r : mResponses) {
            if (r.getSaveInfo() != null) {
                info = r.getSaveInfo();
            }
        }
        if (info == null || !shouldSave(info, current)) {
            Log.i(TAG, "Nothing to save");
            destroy(false);
            return;
        }
        final SaveInfo saveInfo = info;
        CharSequence label = serviceLabel();
        android.graphics.drawable.Drawable icon = null;
        try {
            icon = mHost.service.getPackageManager().getApplicationIcon(
                    mHost.service.getPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            // no icon
        }
        // The app may be gone (its activity finished): the session stays until the user answers.
        mHost.hold();
        mHeld = true;
        mSave = new SaveWindow(mHost.service, label, icon, info, mParent,
                new SaveWindow.Callback() {
            @Override
            public void onSave() {
                save(current);
            }

            @Override
            public void onCancel() {
                IntentSender listener = saveInfo.getNegativeActionListener();
                if (listener != null) {
                    try {
                        listener.sendIntent(mHost.service, 0, null, null, null);
                    } catch (IntentSender.SendIntentException e) {
                        Log.w(TAG, "Negative action not sent: " + e);
                    }
                }
                destroy(false);
            }
        });
        mSave.show();
    }

    /**
     * AOSP {@code Session.showSaveLocked}: every required field has a value, at least one
     * saved field changed from what autofill put there (or, not autofilled, from its first
     * value), and the values are not those of a dataset the service offered.
     */
    private boolean shouldSave(SaveInfo info, HashMap<AutofillId, AutofillValue> current) {
        AutofillId[] required = info.getRequiredIds();
        if (required != null) {
            for (AutofillId id : required) {
                AutofillValue v = current.get(id);
                if (v == null || (v.isText() && v.getTextValue().length() == 0)) {
                    Log.i(TAG, "Not saving: required field " + id + " is empty");
                    return false;
                }
            }
        }
        ArrayList<AutofillId> saved = new ArrayList<>();
        if (required != null) {
            saved.addAll(Arrays.asList(required));
        }
        if (info.getOptionalIds() != null) {
            saved.addAll(Arrays.asList(info.getOptionalIds()));
        }
        boolean changed = false;
        for (AutofillId id : saved) {
            AutofillValue v = current.get(id);
            if (v == null || v.equals(mFilled.get(id))) {
                continue;
            }
            if (mFilled.get(id) == null) {
                AutofillValue initial = initialValue(id);
                if (initial != null && initial.equals(v)) {
                    continue;
                }
            }
            changed = true;
        }
        if (!changed) {
            Log.i(TAG, "Not saving: nothing changed");
            return false;
        }
        for (FillResponse r : mResponses) {
            for (Dataset d : r.getDatasets()) {
                boolean same = true;
                for (AutofillId id : saved) {
                    int i = d.getFieldIds().indexOf(id);
                    AutofillValue v = current.get(id);
                    if (i < 0 ? v != null : v == null || !v.equals(d.getFieldValues().get(i))) {
                        same = false;
                        break;
                    }
                }
                if (same) {
                    Log.i(TAG, "Not saving: the values are an offered dataset's");
                    return false;
                }
            }
        }
        return true;
    }

    /** The field's value when the app first sent it (sensitive ones were left out). */
    private AutofillValue initialValue(AutofillId id) {
        for (FillContext c : mContexts) {
            AssistStructure.ViewNode n = c.getStructure().findNode(id);
            if (n != null) {
                return n.getAutofillValue();
            }
        }
        return null;
    }

    /** The user chose Save: the service's save request, with the values entered. */
    private void save(HashMap<AutofillId, AutofillValue> current) {
        for (FillContext c : mContexts) {
            for (AssistStructure.ViewNode n : c.getStructure().autofillNodes()) {
                AutofillValue v = current.get(n.getAutofillId());
                if (v != null) {
                    n.updateAutofillValue(v);
                }
            }
        }
        SaveRequest request = new SaveRequest(new ArrayList<>(mContexts), mClientState,
                mSelectedDatasetIds.isEmpty() ? null : new ArrayList<>(mSelectedDatasetIds));
        final boolean[] answered = new boolean[1];
        Runnable timeout = () -> {
            if (!answered[0]) {
                answered[0] = true;
                Log.w(TAG, "Save request timed out");
                destroy(false);
            }
        };
        mHost.main.postDelayed(timeout, SAVE_TIMEOUT_MS);
        mHost.connect();
        Consumer<Object> reply = r -> mHost.main.post(() -> {
            if (answered[0]) {
                return;
            }
            answered[0] = true;
            mHost.main.removeCallbacks(timeout);
            if (r instanceof IntentSender sender) {
                try {
                    Intent fillIn = new Intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    sender.sendIntent(mHost.service, 0, fillIn, null, null);
                } catch (IntentSender.SendIntentException e) {
                    Log.w(TAG, "Save activity not started: " + e);
                }
            } else if (r instanceof CharSequence failure) {
                Log.w(TAG, "Save failed: " + failure);
            }
            Log.i(TAG, "Saved: " + (r instanceof CharSequence ? "no" : "yes"));
            destroy(false);
        });
        Log.i(TAG, "Save request for " + mPackage);
        try {
            mHost.service.onSaveRequest(request, new SaveCallback(reply));
        } catch (RuntimeException e) {
            Log.e(TAG, "onSaveRequest failed", e);
            reply.accept(e.toString());
        }
    }

    // ---- the session ----

    /** Ends the session; {@code tell}: the app hears of it ({@link Wire#FINISHED}). */
    void destroy(boolean tell) {
        if (mDestroyed) {
            return;
        }
        hidePicker();
        mDestroyed = true;
        cancelPending();
        if (mSave != null) {
            mSave.hide();
        }
        mHost.remove(this);
        if (tell) {
            call(Wire.FINISHED, p -> {});
        }
        if (mHeld) {
            mHeld = false;
            mHost.release();
        }
    }

    private CharSequence serviceLabel() {
        return mHost.service.getApplicationInfo().loadLabel(mHost.service.getPackageManager());
    }

    /** framework-res's "Autofill with <service>". */
    private CharSequence windowTitle(CharSequence label) {
        int id = droiduin.view.PrivateRes.id(mHost.service.getResources(), "string",
                "autofill_window_title");
        return id != 0 ? mHost.service.getResources().getString(id, label) : label;
    }

    private void call(int code, Consumer<Parcel> writer) {
        Parcel p = Parcel.obtain();
        try {
            writer.accept(p);
            mClient.transact(code, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.w(TAG, "The app went: " + e);
            destroy(false);
        } finally {
            p.recycle();
        }
    }
}
