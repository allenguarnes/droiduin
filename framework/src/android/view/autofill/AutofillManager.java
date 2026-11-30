package android.view.autofill;

import android.app.Activity;
import android.app.assist.AssistStructure;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Rect;
import android.util.Log;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;

import droiduin.autofill.ClientSession;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * The {@code autofill} service, the app's side of Android's autofill: views report focus,
 * value, visibility and click changes here ({@code View}, {@code TextView}, Compose's
 * {@code AndroidComposeView} for its virtual views), and while the user has chosen an autofill
 * service (Settings.Secure {@code autofill_service}, set in Droiduin Hub or by the service
 * asking with {@code Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE}) a field the user enters
 * starts a session with it ({@link ClientSession}), as AOSP's {@code AutofillManager}: the
 * activity's structure goes to the service, its datasets show in Droiduin's picker in the
 * service's process, and the one the user picks is filled in here. Committing (the activity
 * finishing, {@link #commit}, the save trigger clicked, or every tracked field gone when the
 * service asked for that) sends the tracked fields' values so the service can offer to save
 * them.
 *
 * <p>One manager serves the process (AOSP has one per activity), with one session at a time,
 * of the activity whose field was entered last. The service's own app is never autofilled,
 * and views outside an activity (the service's own picker) take no part.
 */
public final class AutofillManager {
    private static final String TAG = "AutofillManager";
    public static final String EXTRA_ASSIST_STRUCTURE = "android.view.autofill.extra.ASSIST_STRUCTURE";
    public static final String EXTRA_AUTHENTICATION_RESULT = "android.view.autofill.extra.AUTHENTICATION_RESULT";
    public static final String EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET = "android.view.autofill.extra.AUTHENTICATION_RESULT_EPHEMERAL_DATASET";
    public static final String EXTRA_CLIENT_STATE = "android.view.autofill.extra.CLIENT_STATE";
    public static final String EXTRA_INLINE_SUGGESTIONS_REQUEST = "android.view.autofill.extra.INLINE_SUGGESTIONS_REQUEST";
    /** AOSP {@code FillRequest.FLAG_MANUAL_REQUEST}. */
    private static final int FLAG_MANUAL_REQUEST = 0x1;
    /** {@code Settings.Secure.AUTOFILL_SERVICE}. */
    private static final String SETTING = "autofill_service";
    private static final AutofillManager INSTANCE = new AutofillManager();

    /** The active session (main thread). */
    private ClientSession mSession;
    /** The activity of {@link #mSession}. */
    private java.lang.ref.WeakReference<Activity> mActivity;
    /**
     * The ids entered in the activity's last session, which ended: entering them again starts
     * no session unless the user asks (AOSP {@code shouldIgnoreViewEnteredLocked}).
     */
    private final HashSet<AutofillId> mEnteredIds = new HashSet<>();
    private java.lang.ref.WeakReference<Activity> mEnteredIn;
    /** The values autofill put in fields, to see the user change them. */
    private final HashMap<AutofillId, AutofillValue> mFilledValues = new HashMap<>();
    /** The last values of virtual fields ({@link #notifyValueChanged(View, int, AutofillValue)}). */
    private final HashMap<AutofillId, AutofillValue> mVirtualValues = new HashMap<>();
    /** Tracked virtual fields reported invisible. */
    private final HashSet<AutofillId> mInvisibleVirtual = new HashSet<>();
    private final ArrayList<AutofillCallback> mCallbacks = new ArrayList<>();

    AutofillManager() {
    }

    /** The process-wide instance behind {@code Context.AUTOFILL_SERVICE}. */
    @droiduin.Internal
    public static AutofillManager get() {
        return INSTANCE;
    }

    /** The activity {@code context} belongs to, or null (a service's, the application's). */
    @droiduin.Internal
    public static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper w) {
            if (context instanceof Activity a) {
                return a;
            }
            context = w.getBaseContext();
        }
        return null;
    }

    /** The service the user chose, or null. */
    private static ComponentName service() {
        String s = droiduin.settings.SystemSettings.get(droiduin.settings.SystemSettings.SECURE,
                SETTING);
        return s == null || s.isEmpty() ? null : ComponentName.unflattenFromString(s);
    }

    private static String ownPackage() {
        android.app.Application app = droiduin.app.Services.application();
        return app != null ? app.getPackageName() : null;
    }

    public void cancel() {
        if (mSession != null) {
            Log.i(TAG, "Session " + mSession.id + " cancelled");
            mSession.finish(false, List.of(), List.of());
            ended(mSession);
        }
    }

    public void commit() {
        ClientSession s = mSession;
        if (s == null) {
            return;
        }
        ArrayList<AutofillId> ids = new ArrayList<>();
        ArrayList<AutofillValue> values = new ArrayList<>();
        Activity a = mActivity != null ? mActivity.get() : null;
        for (AutofillId id : s.tracked) {
            AutofillValue v;
            if (id.isVirtual()) {
                v = mVirtualValues.get(id);
            } else {
                View view = a != null ? findView(a, id) : null;
                v = view != null ? view.getAutofillValue() : null;
            }
            if (v != null) {
                ids.add(id);
                values.add(v);
            }
        }
        Log.i(TAG, "Session " + s.id + " committed with " + ids.size() + " values");
        s.finish(true, ids, values);
        ended(s);
    }

    /**
     * The service may disable itself: the setting is cleared when this app is the chosen
     * service, as AOSP's system does.
     */
    public void disableAutofillServices() {
        if (hasEnabledAutofillServices()) {
            droiduin.app.AutofillServices.disable();
        }
    }
    public android.content.ComponentName getAutofillServiceComponentName() {
        return service();
    }
    public java.util.List<java.lang.String> getAvailableFieldClassificationAlgorithms() {
        return java.util.Collections.emptyList();
    }
    public String getDefaultFieldClassificationAlgorithm() {
        return null;
    }
    public android.view.autofill.AutofillId getNextAutofillId() {
        return null;
    }
    public android.service.autofill.UserData getUserData() {
        return null;
    }
    public String getUserDataId() {
        return null;
    }

    /** Whether this app's own autofill service is the one the user chose. */
    public boolean hasEnabledAutofillServices() {
        ComponentName s = service();
        return s != null && s.getPackageName().equals(ownPackage());
    }
    public boolean isAutofillSupported() {
        return true;
    }

    /**
     * Whether the user chose an autofill service, the app's own included: AOSP's system
     * service enables every client while a service is set, and password managers check this
     * with {@link #hasEnabledAutofillServices} to show their own as on. (The service's own app
     * gets no fill sessions here: {@link #entered}.)
     */
    public boolean isEnabled() {
        return service() != null;
    }
    public boolean isFieldClassificationEnabled() {
        return false;
    }

    // ---- views ----

    public void notifyValueChanged(android.view.View p0) {
        ClientSession s = mSession;
        if (s == null) {
            return;
        }
        AutofillId id = p0.getAutofillId();
        AutofillValue value = p0.getAutofillValue();
        // AOSP: a value the user changed is no longer the autofilled one.
        AutofillValue filled = mFilledValues.get(id);
        if (filled != null && !filled.equals(value)) {
            mFilledValues.remove(id);
            if (p0.isAutofilled()) {
                p0.setAutofilled(false, false);
            }
        }
        s.valueChanged(id, value);
    }
    public void notifyValueChanged(android.view.View p0, int p1, android.view.autofill.AutofillValue p2) {
        AutofillId id = AutofillId.create(p0, p1);
        mVirtualValues.put(id, p2);
        if (mSession != null) {
            mSession.valueChanged(id, p2);
        }
    }
    public void notifyViewClicked(android.view.View p0) {
        clicked(p0.getAutofillId());
    }
    public void notifyViewClicked(android.view.View p0, int p1) {
        clicked(AutofillId.create(p0, p1));
    }

    private void clicked(AutofillId id) {
        ClientSession s = mSession;
        if (s != null && id.equals(s.saveTriggerId)) {
            Log.i(TAG, "Save trigger " + id + " clicked");
            commit();
        }
    }

    public void notifyViewEntered(android.view.View p0) {
        entered(p0, p0.getAutofillId(), screenBounds(p0), 0);
    }
    public void notifyViewEntered(android.view.View p0, int p1, android.graphics.Rect p2) {
        entered(p0, AutofillId.create(p0, p1), p2, 0);
    }
    public void notifyViewExited(android.view.View p0) {
        exited(p0.getAutofillId());
    }
    public void notifyViewExited(android.view.View p0, int p1) {
        exited(AutofillId.create(p0, p1));
    }

    private void exited(AutofillId id) {
        if (mSession != null) {
            mSession.exited(id);
        }
    }

    public void notifyViewVisibilityChanged(android.view.View p0, boolean p1) {
        visibilityChanged(p0, null, p1);
    }
    public void notifyViewVisibilityChanged(android.view.View p0, int p1, boolean p2) {
        visibilityChanged(p0, AutofillId.create(p0, p1), p2);
    }

    /**
     * AOSP {@code TrackedViews}: with {@code SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE}, the
     * session commits once none of its tracked fields shows any more.
     */
    private void visibilityChanged(View view, AutofillId virtual, boolean visible) {
        ClientSession s = mSession;
        if (s == null || !s.saveOnAllViewsInvisible || s.tracked.isEmpty()) {
            return;
        }
        if (virtual != null) {
            if (visible) {
                mInvisibleVirtual.remove(virtual);
            } else {
                mInvisibleVirtual.add(virtual);
            }
        }
        if (visible) {
            return;
        }
        Activity a = mActivity != null ? mActivity.get() : null;
        for (AutofillId id : s.tracked) {
            if (id.isVirtual() ? !mInvisibleVirtual.contains(id)
                    : a != null && isShown(findView(a, id))) {
                return;
            }
        }
        Log.i(TAG, "Session " + s.id + ": every tracked field is gone");
        commit();
    }

    private static boolean isShown(View v) {
        return v != null && v.isAttachedToWindow() && v.isShown();
    }

    @Deprecated public void notifyVirtualViewsReady(android.view.View p0, android.util.SparseArray<android.view.autofill.VirtualViewFillInfo> p1) {
    }
    public void registerCallback(android.view.autofill.AutofillManager.AutofillCallback p0) {
        if (p0 != null && !mCallbacks.contains(p0)) {
            mCallbacks.add(p0);
        }
    }
    public void requestAutofill(android.view.View p0) {
        entered(p0, p0.getAutofillId(), screenBounds(p0), FLAG_MANUAL_REQUEST);
    }
    public void requestAutofill(android.view.View p0, int p1, android.graphics.Rect p2) {
        entered(p0, AutofillId.create(p0, p1), p2, FLAG_MANUAL_REQUEST);
    }
    public void setUserData(android.service.autofill.UserData p0) {
    }
    @Deprecated public boolean showAutofillDialog(android.view.View p0) {
        return false;
    }
    @Deprecated public boolean showAutofillDialog(android.view.View p0, int p1) {
        return false;
    }
    public void unregisterCallback(android.view.autofill.AutofillManager.AutofillCallback p0) {
        mCallbacks.remove(p0);
    }

    /**
     * The activity is finishing (AOSP {@code onActivityFinishing}): its session commits, or
     * cancels when the service asked for no save on finish.
     */
    @droiduin.Internal
    public void onActivityFinishing(Activity activity) {
        if (mSession == null || mActivity == null || mActivity.get() != activity) {
            return;
        }
        if (mSession.saveOnFinish) {
            commit();
        } else {
            cancel();
        }
    }

    // ---- the session ----

    /**
     * The user entered field {@code id} of {@code view} (or asked to autofill it: {@code
     * flags} {@link #FLAG_MANUAL_REQUEST}): a session starts, or the running one hears of it.
     */
    private void entered(View view, AutofillId id, Rect bounds, int flags) {
        ComponentName service = service();
        Activity activity = activityOf(view.getContext());
        if (service == null || activity == null
                || service.getPackageName().equals(ownPackage())) {
            return;
        }
        boolean manual = (flags & FLAG_MANUAL_REQUEST) != 0;
        ClientSession s = mSession;
        if (s != null && (mActivity.get() != activity || s.ended())) {
            // AOSP keeps a session per activity; this one manager has one at a time.
            cancel();
            s = null;
        }
        if (s != null) {
            if (manual) {
                s.request(id, bounds, flags, structure(activity));
            } else {
                s.entered(id, bounds);
            }
            mEnteredIds.add(id);
            return;
        }
        Activity enteredIn = mEnteredIn != null ? mEnteredIn.get() : null;
        if (enteredIn != activity) {
            mEnteredIds.clear();
            mVirtualValues.clear();
            mEnteredIn = new java.lang.ref.WeakReference<>(activity);
        } else if (!manual && mEnteredIds.contains(id)) {
            return;
        }
        mEnteredIds.add(id);
        mFilledValues.clear();
        mInvisibleVirtual.clear();
        s = ClientSession.start(activity, service, mListener, id, bounds, flags,
                structure(activity));
        if (s != null) {
            mSession = s;
            mActivity = new java.lang.ref.WeakReference<>(activity);
        }
    }

    private void ended(ClientSession s) {
        if (mSession == s) {
            mSession = null;
        }
    }

    private final ClientSession.Listener mListener = new ClientSession.Listener() {
        @Override
        public void onAutofill(ClientSession s, List<AutofillId> ids, List<AutofillValue> values) {
            if (s != mSession) {
                return;
            }
            Activity a = mActivity.get();
            if (a != null) {
                autofill(a, ids, values);
            }
        }

        @Override
        public void onPicker(ClientSession s, AutofillId id, boolean shown) {
            event(id, shown ? AutofillCallback.EVENT_INPUT_SHOWN
                    : AutofillCallback.EVENT_INPUT_HIDDEN);
        }

        @Override
        public void onNeedsRequest(ClientSession s, AutofillId id) {
            Activity a = mActivity != null ? mActivity.get() : null;
            if (s != mSession || a == null) {
                return;
            }
            View v = findView(a, id);
            s.request(id, v != null && !id.isVirtual() ? screenBounds(v) : null, 0,
                    structure(a));
        }

        @Override
        public void onFinished(ClientSession s) {
            if (s.pickerShownFor != null) {
                event(s.pickerShownFor, AutofillCallback.EVENT_INPUT_HIDDEN);
            }
            ended(s);
        }
    };

    /** Tells the registered callbacks of {@code event} for field {@code id}. */
    private void event(AutofillId id, int event) {
        if (mCallbacks.isEmpty()) {
            return;
        }
        Activity a = mActivity != null ? mActivity.get() : null;
        View v = a != null ? findView(a, id) : null;
        if (v == null) {
            return;
        }
        for (AutofillCallback c : new ArrayList<>(mCallbacks)) {
            if (id.isVirtual()) {
                c.onAutofillEvent(v, id.getAutofillVirtualId(), event);
            } else {
                c.onAutofillEvent(v, event);
            }
        }
    }

    /** Fills the dataset the user picked: each view, a host view's virtual fields at once. */
    private void autofill(Activity activity, List<AutofillId> ids, List<AutofillValue> values) {
        HashMap<View, SparseArray<AutofillValue>> virtual = new HashMap<>();
        int filled = 0;
        for (int i = 0; i < ids.size(); i++) {
            AutofillId id = ids.get(i);
            AutofillValue value = values.get(i);
            View v = findView(activity, id);
            if (v == null || value == null) {
                continue;
            }
            if (id.isVirtual()) {
                virtual.computeIfAbsent(v, k -> new SparseArray<>())
                        .put(id.getAutofillVirtualId(), value);
                mVirtualValues.put(id, value);
                filled++;
                continue;
            }
            v.autofill(value);
            // AOSP: highlighted while it keeps the value autofill gave it.
            if (Objects.equals(value, v.getAutofillValue())) {
                mFilledValues.put(id, value);
                v.setAutofilled(true, false);
            }
            filled++;
        }
        for (java.util.Map.Entry<View, SparseArray<AutofillValue>> e : virtual.entrySet()) {
            e.getKey().autofill(e.getValue());
        }
        Log.i(TAG, "Autofilled " + filled + " of " + ids.size() + " fields");
    }

    /** The autofill structure of {@code activity}'s windows. */
    private static AssistStructure structure(Activity activity) {
        ArrayList<View> roots = new ArrayList<>();
        for (View root : WindowManagerGlobal.getInstance().getWindowViews()) {
            if (activityOf(root.getContext()) == activity && root.isAttachedToWindow()) {
                roots.add(root);
            }
        }
        if (roots.isEmpty() && activity.getWindow() != null) {
            roots.add(activity.getWindow().getDecorView());
        }
        Rect[] frames = new Rect[roots.size()];
        CharSequence[] titles = new CharSequence[roots.size()];
        for (int i = 0; i < roots.size(); i++) {
            View root = roots.get(i);
            frames[i] = screenBounds(root);
            // AOSP Window.adjustLayoutParamsForSubWindow: an activity's windows without a title
            // of their own are titled with its component (password managers read the app's
            // package from it).
            ViewGroup.LayoutParams lp = root.getLayoutParams();
            CharSequence title = lp instanceof WindowManager.LayoutParams w ? w.getTitle() : null;
            boolean decor = activity.getWindow() != null
                    && root == activity.getWindow().peekDecorView();
            titles[i] = !decor && title != null && title.length() > 0 ? title
                    : activity.getComponentName().flattenToString();
        }
        return AssistStructure.forAutofill(activity.getComponentName(),
                roots.toArray(new View[0]), frames, titles, 0);
    }

    private static Rect screenBounds(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    /** The view of {@code id} (a virtual field's host) among {@code activity}'s windows. */
    private static View findView(Activity activity, AutofillId id) {
        for (View root : WindowManagerGlobal.getInstance().getWindowViews()) {
            if (activityOf(root.getContext()) != activity) {
                continue;
            }
            View v = find(root, id.getViewId());
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static View find(View v, int viewId) {
        if (v.getAutofillId().getViewId() == viewId) {
            return v;
        }
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = find(g.getChildAt(i), viewId);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    public abstract static class AutofillCallback {
        public static final int EVENT_INPUT_HIDDEN = 2;
        public static final int EVENT_INPUT_SHOWN = 1;
        public static final int EVENT_INPUT_UNAVAILABLE = 3;
        public AutofillCallback() {
        }
        public void onAutofillEvent(android.view.View p0, int p1) {
        }
        public void onAutofillEvent(android.view.View p0, int p1, int p2) {
        }
    }
}
