package android.widget;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Outline;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.SizeF;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Map;

/**
 * A view hierarchy described by a layout and a list of actions on its views, applied in the
 * app's own process (custom notification layouts, app widget providers; no widget host).
 *
 * <p>Reflection actions ({@link #setInt} and friends) call the named public method on the
 * view; unlike AOSP, the method need not be annotated {@code @RemotableViewMethod}, and the
 * layout's classes are not filtered by {@link RemoteView}. Resource and theme-attribute
 * variants resolve against the context the views are applied in. Collections fill list and
 * grid views here: fixed items, or a {@link RemoteViewsService} bound in this process; item
 * clicks send the collection's pending intent template with the item's fill-in intent. Not
 * parcelable, no {@code DrawInstructions}.
 */
public class RemoteViews implements LayoutInflater.Filter, Parcelable {
    public static final Parcelable.Creator<RemoteViews> CREATOR = null;
    public static final String EXTRA_CHECKED = "android.widget.extra.CHECKED";
    public static final String EXTRA_SHARED_ELEMENT_BOUNDS = "android.widget.extra.SHARED_ELEMENT_BOUNDS";
    public static final int MARGIN_BOTTOM = 3;
    public static final int MARGIN_END = 5;
    public static final int MARGIN_LEFT = 0;
    public static final int MARGIN_RIGHT = 2;
    public static final int MARGIN_START = 4;
    public static final int MARGIN_TOP = 1;

    /** One action on the view with {@link #viewId} (the root when it has that id). */
    private record Action(int viewId, Op op) {
    }

    private interface Op {
        void apply(Context context, View target) throws Exception;

        /** With the applied hierarchy's root, for actions that find another view. */
        default void apply(Context context, View root, View target) throws Exception {
            apply(context, target);
        }
    }

    /** Pending intent templates of collection views ({@link #setPendingIntentTemplate}). */
    private static final java.util.WeakHashMap<View, PendingIntent> sTemplates =
            new java.util.WeakHashMap<>();
    /** Fill-in intents of collection item views ({@link #setOnClickFillInIntent}). */
    private static final java.util.WeakHashMap<View, Intent> sFillIns =
            new java.util.WeakHashMap<>();

    private final String mPackage;
    private final int mLayoutId;
    private final int mViewId;
    private final ArrayList<Action> mActions;
    /** Orientation variants (landscape, portrait), or null. */
    private final RemoteViews mLandscape;
    private final RemoteViews mPortrait;
    private int mLightBackgroundLayoutId;

    public RemoteViews(String packageName, int layoutId) {
        this(packageName, layoutId, View.NO_ID);
    }

    public RemoteViews(String packageName, int layoutId, int viewId) {
        mPackage = packageName;
        mLayoutId = layoutId;
        mViewId = viewId;
        mActions = new ArrayList<>();
        mLandscape = null;
        mPortrait = null;
    }

    public RemoteViews(RemoteViews landscape, RemoteViews portrait) {
        if (landscape == null || portrait == null) {
            throw new IllegalArgumentException("Both RemoteViews must be non-null");
        }
        if (!landscape.mPackage.equals(portrait.mPackage)) {
            throw new IllegalArgumentException("Both RemoteViews must share the same package");
        }
        mPackage = portrait.mPackage;
        mLayoutId = portrait.mLayoutId;
        mViewId = portrait.mViewId;
        mActions = new ArrayList<>();
        mLandscape = landscape;
        mPortrait = portrait;
    }

    /** Sized variants: the largest one is used (no widget host to pick by size). */
    public RemoteViews(Map<SizeF, RemoteViews> remoteViews) {
        this(largest(remoteViews));
    }

    private static RemoteViews largest(Map<SizeF, RemoteViews> remoteViews) {
        if (remoteViews.isEmpty()) {
            throw new IllegalArgumentException("The set of RemoteViews cannot be empty");
        }
        Map.Entry<SizeF, RemoteViews> best = null;
        for (Map.Entry<SizeF, RemoteViews> e : remoteViews.entrySet()) {
            SizeF s = e.getKey();
            if (best == null || s.getWidth() * s.getHeight()
                    > best.getKey().getWidth() * best.getKey().getHeight()) {
                best = e;
            }
        }
        return best.getValue();
    }

    public RemoteViews(RemoteViews src) {
        mPackage = src.mPackage;
        mLayoutId = src.mLayoutId;
        mViewId = src.mViewId;
        mActions = new ArrayList<>(src.mActions);
        mLandscape = src.mLandscape == null ? null : new RemoteViews(src.mLandscape);
        mPortrait = src.mPortrait == null ? null : new RemoteViews(src.mPortrait);
        mLightBackgroundLayoutId = src.mLightBackgroundLayoutId;
    }

    public RemoteViews(Parcel parcel) {
        throw new droiduin.NotImplemented("android.widget.RemoteViews#<init>(android.os.Parcel)");
    }

    public RemoteViews(DrawInstructions drawInstructions) {
        throw new droiduin.NotImplemented("android.widget.RemoteViews#<init>(android.widget.RemoteViews.DrawInstructions)");
    }

    @Override
    public RemoteViews clone() {
        return new RemoteViews(this);
    }

    public String getPackage() {
        return mPackage;
    }

    public int getLayoutId() {
        return mLayoutId;
    }

    public int getViewId() {
        return mViewId;
    }

    @Override
    public boolean onLoadClass(Class clazz) {
        return true;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    // Applying.

    /** The variant for {@code context}'s orientation. */
    private RemoteViews variant(Context context) {
        if (mPortrait == null) return this;
        return context.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE ? mLandscape : mPortrait;
    }

    public View apply(Context context, ViewGroup parent) {
        RemoteViews rv = variant(context);
        View result = LayoutInflater.from(context).inflate(rv.mLayoutId, parent, false);
        if (rv.mViewId != View.NO_ID) result.setId(rv.mViewId);
        rv.performApply(context, result);
        return result;
    }

    public void reapply(Context context, View v) {
        variant(context).performApply(context, v);
    }

    private void performApply(Context context, View root) {
        for (Action a : mActions) {
            View target = root.findViewById(a.viewId());
            if (target == null) continue;
            try {
                a.op().apply(context, root, target);
            } catch (ActionException e) {
                throw e;
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new ActionException(e.getCause() instanceof Exception c ? c : e);
            } catch (Exception e) {
                throw new ActionException(e);
            }
        }
    }

    private void add(int viewId, Op op) {
        mActions.add(new Action(viewId, op));
    }

    // Reflection actions.

    private void reflect(int viewId, String methodName, Class<?> type, Object value) {
        add(viewId, (context, target) -> invoke(target, methodName, type, value));
    }

    private static void invoke(View target, String methodName, Class<?> type, Object value)
            throws Exception {
        Method m;
        try {
            m = target.getClass().getMethod(methodName, type);
        } catch (NoSuchMethodException e) {
            throw new ActionException("view: " + target.getClass().getName()
                    + " doesn't have method: " + methodName + "(" + type.getName() + ")");
        }
        m.invoke(target, value);
    }

    public void setBoolean(int viewId, String methodName, boolean value) {
        reflect(viewId, methodName, boolean.class, value);
    }

    public void setByte(int viewId, String methodName, byte value) {
        reflect(viewId, methodName, byte.class, value);
    }

    public void setShort(int viewId, String methodName, short value) {
        reflect(viewId, methodName, short.class, value);
    }

    public void setInt(int viewId, String methodName, int value) {
        reflect(viewId, methodName, int.class, value);
    }

    public void setLong(int viewId, String methodName, long value) {
        reflect(viewId, methodName, long.class, value);
    }

    public void setFloat(int viewId, String methodName, float value) {
        reflect(viewId, methodName, float.class, value);
    }

    public void setDouble(int viewId, String methodName, double value) {
        reflect(viewId, methodName, double.class, value);
    }

    public void setChar(int viewId, String methodName, char value) {
        reflect(viewId, methodName, char.class, value);
    }

    public void setString(int viewId, String methodName, String value) {
        reflect(viewId, methodName, String.class, value);
    }

    public void setCharSequence(int viewId, String methodName, CharSequence value) {
        reflect(viewId, methodName, CharSequence.class, value);
    }

    public void setCharSequence(int viewId, String methodName, int stringResource) {
        add(viewId, (context, target) -> invoke(target, methodName, CharSequence.class,
                stringResource == 0 ? null : context.getResources().getText(stringResource)));
    }

    public void setCharSequenceAttr(int viewId, String methodName, int stringAttribute) {
        add(viewId, (context, target) -> {
            TypedValue v = attribute(context, stringAttribute);
            invoke(target, methodName, CharSequence.class, v == null ? null : v.coerceToString());
        });
    }

    public void setUri(int viewId, String methodName, Uri value) {
        reflect(viewId, methodName, Uri.class, value);
    }

    public void setBitmap(int viewId, String methodName, Bitmap value) {
        reflect(viewId, methodName, Bitmap.class, value);
    }

    public void setBundle(int viewId, String methodName, Bundle value) {
        reflect(viewId, methodName, Bundle.class, value);
    }

    public void setIntent(int viewId, String methodName, Intent value) {
        reflect(viewId, methodName, Intent.class, value);
    }

    public void setIcon(int viewId, String methodName, Icon value) {
        reflect(viewId, methodName, Icon.class, value);
    }

    public void setIcon(int viewId, String methodName, Icon notNight, Icon night) {
        add(viewId, (context, target) ->
                invoke(target, methodName, Icon.class, night(context) ? night : notNight));
    }

    public void setBlendMode(int viewId, String methodName, BlendMode value) {
        reflect(viewId, methodName, BlendMode.class, value);
    }

    public void setColor(int viewId, String methodName, int colorResource) {
        add(viewId, (context, target) ->
                invoke(target, methodName, int.class, context.getColor(colorResource)));
    }

    public void setColorAttr(int viewId, String methodName, int colorAttribute) {
        add(viewId, (context, target) -> {
            TypedValue v = attribute(context, colorAttribute);
            int color = v == null ? 0 : v.resourceId != 0
                    ? context.getColor(v.resourceId) : v.data;
            invoke(target, methodName, int.class, color);
        });
    }

    public void setColorInt(int viewId, String methodName, int notNight, int night) {
        add(viewId, (context, target) ->
                invoke(target, methodName, int.class, night(context) ? night : notNight));
    }

    public void setColorStateList(int viewId, String methodName, ColorStateList value) {
        reflect(viewId, methodName, ColorStateList.class, value);
    }

    public void setColorStateList(int viewId, String methodName, ColorStateList notNight,
            ColorStateList night) {
        add(viewId, (context, target) -> invoke(target, methodName, ColorStateList.class,
                night(context) ? night : notNight));
    }

    public void setColorStateList(int viewId, String methodName, int colorResource) {
        add(viewId, (context, target) -> invoke(target, methodName, ColorStateList.class,
                colorResource == 0 ? null : context.getColorStateList(colorResource)));
    }

    public void setColorStateListAttr(int viewId, String methodName, int colorAttribute) {
        add(viewId, (context, target) -> {
            TypedValue v = attribute(context, colorAttribute);
            ColorStateList list = v == null ? null : v.resourceId != 0
                    ? context.getColorStateList(v.resourceId) : ColorStateList.valueOf(v.data);
            invoke(target, methodName, ColorStateList.class, list);
        });
    }

    public void setIntDimen(int viewId, String methodName, int dimenResource) {
        add(viewId, (context, target) -> invoke(target, methodName, int.class,
                dimenResource == 0 ? 0
                        : context.getResources().getDimensionPixelSize(dimenResource)));
    }

    public void setIntDimen(int viewId, String methodName, float value, int unit) {
        add(viewId, (context, target) -> invoke(target, methodName, int.class,
                Math.round(dimension(context, value, unit))));
    }

    public void setIntDimenAttr(int viewId, String methodName, int dimenAttr) {
        add(viewId, (context, target) -> {
            TypedValue v = attribute(context, dimenAttr);
            invoke(target, methodName, int.class, v == null ? 0
                    : TypedValue.complexToDimensionPixelSize(v.data,
                            context.getResources().getDisplayMetrics()));
        });
    }

    public void setFloatDimen(int viewId, String methodName, int dimenResource) {
        add(viewId, (context, target) -> invoke(target, methodName, float.class,
                dimenResource == 0 ? 0f : context.getResources().getDimension(dimenResource)));
    }

    public void setFloatDimen(int viewId, String methodName, float value, int unit) {
        add(viewId, (context, target) ->
                invoke(target, methodName, float.class, dimension(context, value, unit)));
    }

    public void setFloatDimenAttr(int viewId, String methodName, int dimenAttr) {
        add(viewId, (context, target) -> {
            TypedValue v = attribute(context, dimenAttr);
            invoke(target, methodName, float.class, v == null ? 0f
                    : TypedValue.complexToDimension(v.data,
                            context.getResources().getDisplayMetrics()));
        });
    }

    private static boolean night(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private static TypedValue attribute(Context context, int attr) {
        TypedValue v = new TypedValue();
        return context.getTheme().resolveAttribute(attr, v, true) ? v : null;
    }

    private static float dimension(Context context, float value, int unit) {
        return TypedValue.applyDimension(unit, value, context.getResources().getDisplayMetrics());
    }

    // View actions.

    public void setTextViewText(int viewId, CharSequence text) {
        setCharSequence(viewId, "setText", text);
    }

    public void setTextColor(int viewId, int color) {
        setInt(viewId, "setTextColor", color);
    }

    public void setTextViewTextSize(int viewId, int units, float size) {
        add(viewId, (context, target) -> ((TextView) target).setTextSize(units, size));
    }

    public void setTextViewCompoundDrawables(int viewId, int left, int top, int right,
            int bottom) {
        add(viewId, (context, target) -> ((TextView) target)
                .setCompoundDrawablesWithIntrinsicBounds(left, top, right, bottom));
    }

    public void setTextViewCompoundDrawablesRelative(int viewId, int start, int top, int end,
            int bottom) {
        add(viewId, (context, target) -> ((TextView) target)
                .setCompoundDrawablesRelativeWithIntrinsicBounds(start, top, end, bottom));
    }

    public void setImageViewResource(int viewId, int srcId) {
        setInt(viewId, "setImageResource", srcId);
    }

    public void setImageViewBitmap(int viewId, Bitmap bitmap) {
        setBitmap(viewId, "setImageBitmap", bitmap);
    }

    public void setImageViewIcon(int viewId, Icon icon) {
        setIcon(viewId, "setImageIcon", icon);
    }

    public void setImageViewUri(int viewId, Uri uri) {
        setUri(viewId, "setImageURI", uri);
    }

    public void setViewVisibility(int viewId, int visibility) {
        add(viewId, (context, target) -> target.setVisibility(visibility));
    }

    public void setViewPadding(int viewId, int left, int top, int right, int bottom) {
        add(viewId, (context, target) -> target.setPadding(left, top, right, bottom));
    }

    public void setContentDescription(int viewId, CharSequence contentDescription) {
        add(viewId, (context, target) -> target.setContentDescription(contentDescription));
    }

    public void setLabelFor(int viewId, int labeledId) {
        add(viewId, (context, target) -> target.setLabelFor(labeledId));
    }

    public void setAccessibilityTraversalBefore(int viewId, int nextId) {
        add(viewId, (context, target) -> target.setAccessibilityTraversalBefore(nextId));
    }

    public void setAccessibilityTraversalAfter(int viewId, int nextId) {
        add(viewId, (context, target) -> target.setAccessibilityTraversalAfter(nextId));
    }

    public void setProgressBar(int viewId, int max, int progress, boolean indeterminate) {
        add(viewId, (context, target) -> {
            ProgressBar bar = (ProgressBar) target;
            bar.setIndeterminate(indeterminate);
            if (!indeterminate) {
                bar.setMax(max);
                bar.setProgress(progress);
            }
        });
    }

    public void setChronometer(int viewId, long base, String format, boolean started) {
        setLong(viewId, "setBase", base);
        setString(viewId, "setFormat", format);
        add(viewId, (context, target) -> invoke0(target, started ? "start" : "stop"));
    }

    public void setChronometerCountDown(int viewId, boolean isCountDown) {
        setBoolean(viewId, "setCountDown", isCountDown);
    }

    private static void invoke0(View target, String methodName) throws Exception {
        target.getClass().getMethod(methodName).invoke(target);
    }

    public void setCompoundButtonChecked(int viewId, boolean checked) {
        add(viewId, (context, target) -> ((CompoundButton) target).setChecked(checked));
    }

    public void setRadioGroupChecked(int viewId, int checkedId) {
        add(viewId, (context, target) -> ((RadioGroup) target).check(checkedId));
    }

    public void setDisplayedChild(int viewId, int childIndex) {
        add(viewId, (context, target) -> ((ViewAnimator) target).setDisplayedChild(childIndex));
    }

    public void showNext(int viewId) {
        add(viewId, (context, target) -> ((ViewAnimator) target).showNext());
    }

    public void showPrevious(int viewId) {
        add(viewId, (context, target) -> ((ViewAnimator) target).showPrevious());
    }

    public void addView(int viewId, RemoteViews nestedView) {
        add(viewId, (context, target) -> {
            ViewGroup group = (ViewGroup) target;
            group.addView(nestedView.apply(context, group));
        });
    }

    public void addStableView(int viewId, RemoteViews view, int stableId) {
        addView(viewId, view);
    }

    public void removeAllViews(int viewId) {
        add(viewId, (context, target) -> ((ViewGroup) target).removeAllViews());
    }

    public void setLightBackgroundLayoutId(int layoutId) {
        mLightBackgroundLayoutId = layoutId;
    }

    // Clicks.

    public void setOnClickPendingIntent(int viewId, PendingIntent pendingIntent) {
        setOnClickResponse(viewId, RemoteResponse.fromPendingIntent(pendingIntent));
    }

    public void setOnClickResponse(int viewId, RemoteResponse response) {
        add(viewId, (context, target) -> {
            if (response.mFillIntent != null) {
                sFillIns.put(target, response.mFillIntent);
                target.setOnClickListener(v -> sendFillIn(v, new Intent(response.mFillIntent)));
                return;
            }
            target.setOnClickListener(response.mPendingIntent == null ? null
                    : v -> response.send(v, null));
        });
    }

    public void setOnCheckedChangeResponse(int viewId, RemoteResponse response) {
        add(viewId, (context, target) -> {
            if (response.mFillIntent != null) {
                sFillIns.put(target, response.mFillIntent);
                ((CompoundButton) target).setOnCheckedChangeListener((button, checked) ->
                        sendFillIn(button, new Intent(response.mFillIntent)
                                .putExtra(EXTRA_CHECKED, checked)));
                return;
            }
            ((CompoundButton) target).setOnCheckedChangeListener(response.mPendingIntent == null
                    ? null : (button, checked) -> response.send(button,
                            new Intent().putExtra(EXTRA_CHECKED, checked)));
        });
    }

    public void setOnClickFillInIntent(int viewId, Intent fillInIntent) {
        setOnClickResponse(viewId, RemoteResponse.fromFillInIntent(fillInIntent));
    }

    /**
     * As AOSP: on an AdapterView, item clicks send {@code pendingIntentTemplate} filled in with
     * the intent of the item's first child that has one; item views with their own fill-in
     * click response send it too.
     */
    public void setPendingIntentTemplate(int viewId, PendingIntent pendingIntentTemplate) {
        add(viewId, (context, target) -> {
            if (!(target instanceof AdapterView<?> av)) {
                android.util.Log.e("RemoteViews", "Cannot setPendingIntentTemplate on a view "
                        + "which is not an AdapterView (id: " + viewId + ")");
                return;
            }
            sTemplates.put(av, pendingIntentTemplate);
            av.setOnItemClickListener((parent, view, position, id) -> {
                if (!(view instanceof ViewGroup vg)) {
                    return;
                }
                for (int i = 0; i < vg.getChildCount(); i++) {
                    Intent fillIn = sFillIns.get(vg.getChildAt(i));
                    if (fillIn != null) {
                        RemoteResponse.fromPendingIntent(pendingIntentTemplate)
                                .send(view, new Intent(fillIn));
                        return;
                    }
                }
            });
        });
    }

    /** Sends the template of the collection holding {@code view} with {@code fillIn}. */
    private static void sendFillIn(View view, Intent fillIn) {
        android.view.ViewParent parent = view.getParent();
        while (parent != null && !(parent instanceof AdapterView<?>)) {
            parent = parent.getParent();
        }
        PendingIntent template = parent != null ? sTemplates.get((View) parent) : null;
        if (template == null) {
            android.util.Log.e("RemoteViews", "Fill-in intent outside a collection with a "
                    + "pending intent template: " + fillIn);
            return;
        }
        RemoteResponse.fromPendingIntent(template).send(view, fillIn);
    }

    // Collections.

    /** As AOSP: shows the view {@code emptyViewId} while the collection is empty. */
    public void setEmptyView(int viewId, int emptyViewId) {
        add(viewId, new Op() {
            @Override
            public void apply(Context context, View target) {
            }

            @Override
            public void apply(Context context, View root, View target) {
                if (target instanceof AdapterView<?> av) {
                    View empty = root.findViewById(emptyViewId);
                    if (empty != null) {
                        av.setEmptyView(empty);
                    }
                }
            }
        });
    }

    /** Items from the {@link RemoteViewsService} that {@code intent} names, bound here. */
    public void setRemoteAdapter(int viewId, Intent intent) {
        add(viewId, (context, target) -> {
            if (target instanceof AbsListView list) {
                list.setRemoteViewsAdapter(intent);
            } else {
                android.util.Log.e("RemoteViews", "Cannot setRemoteAdapter on a view which is "
                        + "not an AbsListView (id: " + viewId + ")");
            }
        });
    }

    @Deprecated
    public void setRemoteAdapter(int viewId, int unused, Intent intent) {
        setRemoteAdapter(viewId, intent);
    }

    /** Fixed items, applied in this process. */
    public void setRemoteAdapter(int viewId, RemoteCollectionItems items) {
        add(viewId, (context, target) -> {
            if (target instanceof AbsListView list) {
                list.setAdapter(new RemoteViewsAdapter.Items(context, items));
            } else {
                android.util.Log.e("RemoteViews", "Cannot setRemoteAdapter on a view which is "
                        + "not an AbsListView (id: " + viewId + ")");
            }
        });
    }

    /** As AOSP: a smooth scroll to the item at {@code position}. */
    public void setScrollPosition(int viewId, int position) {
        add(viewId, (context, target) -> {
            if (target instanceof AbsListView list) {
                list.smoothScrollToPosition(position);
            }
        });
    }

    /** As AOSP: a smooth scroll by {@code offset} items. */
    public void setRelativeScrollPosition(int viewId, int offset) {
        add(viewId, (context, target) -> {
            if (target instanceof AbsListView list) {
                list.smoothScrollToPosition(list.getFirstVisiblePosition() + offset);
            }
        });
    }

    // Layout parameters.

    private void layoutParams(int viewId, java.util.function.BiConsumer<Context,
            ViewGroup.LayoutParams> change) {
        add(viewId, (context, target) -> {
            ViewGroup.LayoutParams lp = target.getLayoutParams();
            if (lp == null) return;
            change.accept(context, lp);
            target.setLayoutParams(lp);
        });
    }

    public void setViewLayoutWidth(int viewId, float width, int units) {
        layoutParams(viewId, (context, lp) -> lp.width = size(context, width, units));
    }

    public void setViewLayoutWidthDimen(int viewId, int widthDimen) {
        layoutParams(viewId, (context, lp) -> lp.width = dimen(context, widthDimen));
    }

    public void setViewLayoutWidthAttr(int viewId, int widthAttr) {
        layoutParams(viewId, (context, lp) -> lp.width = dimenAttr(context, widthAttr));
    }

    public void setViewLayoutHeight(int viewId, float height, int units) {
        layoutParams(viewId, (context, lp) -> lp.height = size(context, height, units));
    }

    public void setViewLayoutHeightDimen(int viewId, int heightDimen) {
        layoutParams(viewId, (context, lp) -> lp.height = dimen(context, heightDimen));
    }

    public void setViewLayoutHeightAttr(int viewId, int heightAttr) {
        layoutParams(viewId, (context, lp) -> lp.height = dimenAttr(context, heightAttr));
    }

    public void setViewLayoutMargin(int viewId, int type, float value, int units) {
        layoutParams(viewId, (context, lp) -> margin(lp, type,
                Math.round(dimension(context, value, units))));
    }

    public void setViewLayoutMarginDimen(int viewId, int type, int dimen) {
        layoutParams(viewId, (context, lp) -> margin(lp, type, dimen(context, dimen)));
    }

    public void setViewLayoutMarginAttr(int viewId, int type, int attr) {
        layoutParams(viewId, (context, lp) -> margin(lp, type, dimenAttr(context, attr)));
    }

    /** Layout sizes keep MATCH_PARENT and WRAP_CONTENT (negative) as they are. */
    private static int size(Context context, float value, int units) {
        return value < 0 ? (int) value : Math.round(dimension(context, value, units));
    }

    private static int dimen(Context context, int dimen) {
        return dimen == 0 ? 0 : context.getResources().getDimensionPixelSize(dimen);
    }

    private static int dimenAttr(Context context, int attr) {
        TypedValue v = attribute(context, attr);
        if (v == null) return 0;
        if (v.type == TypedValue.TYPE_INT_DEC) return v.data;
        return TypedValue.complexToDimensionPixelSize(v.data,
                context.getResources().getDisplayMetrics());
    }

    private static void margin(ViewGroup.LayoutParams lp, int type, int px) {
        if (!(lp instanceof ViewGroup.MarginLayoutParams m)) return;
        switch (type) {
            case MARGIN_LEFT -> m.leftMargin = px;
            case MARGIN_TOP -> m.topMargin = px;
            case MARGIN_RIGHT -> m.rightMargin = px;
            case MARGIN_BOTTOM -> m.bottomMargin = px;
            case MARGIN_START -> m.setMarginStart(px);
            case MARGIN_END -> m.setMarginEnd(px);
            default -> throw new IllegalArgumentException("Unknown margin type: " + type);
        }
    }

    public void setViewOutlinePreferredRadius(int viewId, float radius, int units) {
        add(viewId, (context, target) -> outline(target, dimension(context, radius, units)));
    }

    public void setViewOutlinePreferredRadiusDimen(int viewId, int dimenResource) {
        add(viewId, (context, target) -> outline(target,
                context.getResources().getDimension(dimenResource)));
    }

    public void setViewOutlinePreferredRadiusAttr(int viewId, int attrId) {
        add(viewId, (context, target) -> outline(target, dimenAttr(context, attrId)));
    }

    private static void outline(View target, float radius) {
        target.setOutlineProvider(new RemoteViewOutlineProvider(radius));
        target.setClipToOutline(true);
    }

    // Not implemented: parceling, stylus handwriting.

    public void writeToParcel(Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.widget.RemoteViews#writeToParcel(android.os.Parcel,int)");
    }
    public void setOnStylusHandwritingPendingIntent(int p0, PendingIntent p1) {
        throw new droiduin.NotImplemented("android.widget.RemoteViews#setOnStylusHandwritingPendingIntent(int,android.app.PendingIntent)");
    }

    public static class ActionException extends java.lang.RuntimeException {
        public ActionException(Exception ex) {
            super(ex);
        }

        public ActionException(String message) {
            super(message);
        }
    }

    public static final class DrawInstructions {
        DrawInstructions() {
        }
        public static long getSupportedVersion() {
            throw new droiduin.NotImplemented("android.widget.RemoteViews.DrawInstructions#getSupportedVersion()");
        }
        public static final class Builder {
            public Builder(java.util.List<byte[]> p0) {
                throw new droiduin.NotImplemented("android.widget.RemoteViews.DrawInstructions.Builder#<init>(java.util.List)");
            }
            public android.widget.RemoteViews.DrawInstructions build() {
                throw new droiduin.NotImplemented("android.widget.RemoteViews.DrawInstructions.Builder#build()");
            }
        }
    }

    /** Fixed collection items (AOSP's, without parceling: RemoteViews are not parcelable). */
    public static final class RemoteCollectionItems implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.widget.RemoteViews.RemoteCollectionItems> CREATOR = null;
        private final long[] mIds;
        private final RemoteViews[] mViews;
        private final boolean mHasStableIds;
        private final int mViewTypeCount;

        RemoteCollectionItems() {
            this(new long[0], new RemoteViews[0], false, 1);
        }

        private RemoteCollectionItems(long[] ids, RemoteViews[] views, boolean hasStableIds,
                int viewTypeCount) {
            mIds = ids;
            mViews = views;
            mHasStableIds = hasStableIds;
            mViewTypeCount = viewTypeCount;
            if (ids.length != views.length) {
                throw new IllegalArgumentException(
                        "RemoteCollectionItems has different number of ids and views");
            }
            if (viewTypeCount < 1) {
                throw new IllegalArgumentException("View type count must be >= 1");
            }
            int layouts = (int) java.util.Arrays.stream(views).mapToInt(RemoteViews::getLayoutId)
                    .distinct().count();
            if (layouts > viewTypeCount) {
                throw new IllegalArgumentException("View type count is set to " + viewTypeCount
                        + ", but the collection contains " + layouts + " different layout ids");
            }
        }

        public int describeContents() {
            return 0;
        }
        public int getItemCount() {
            return mIds.length;
        }
        public long getItemId(int p0) {
            return mIds[p0];
        }
        public android.widget.RemoteViews getItemView(int p0) {
            return mViews[p0];
        }
        public int getViewTypeCount() {
            return mViewTypeCount;
        }
        public boolean hasStableIds() {
            return mHasStableIds;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.widget.RemoteViews.RemoteCollectionItems#writeToParcel(android.os.Parcel,int)");
        }
        public static final class Builder {
            private final java.util.ArrayList<Long> mIds = new java.util.ArrayList<>();
            private final java.util.ArrayList<RemoteViews> mViews = new java.util.ArrayList<>();
            private boolean mHasStableIds;
            private int mViewTypeCount;

            public Builder() {
            }
            public android.widget.RemoteViews.RemoteCollectionItems.Builder addItem(long p0, android.widget.RemoteViews p1) {
                if (p1 == null) {
                    throw new NullPointerException();
                }
                mIds.add(p0);
                mViews.add(p1);
                return this;
            }
            /** As AOSP: without a view type count, the number of distinct layouts. */
            public android.widget.RemoteViews.RemoteCollectionItems build() {
                int count = mViewTypeCount;
                if (count < 1) {
                    count = Math.max(1, (int) mViews.stream().mapToInt(RemoteViews::getLayoutId)
                            .distinct().count());
                }
                long[] ids = new long[mIds.size()];
                for (int i = 0; i < ids.length; i++) {
                    ids[i] = mIds.get(i);
                }
                return new RemoteCollectionItems(ids, mViews.toArray(new RemoteViews[0]),
                        mHasStableIds, count);
            }
            public android.widget.RemoteViews.RemoteCollectionItems.Builder setHasStableIds(boolean p0) {
                mHasStableIds = p0;
                return this;
            }
            public android.widget.RemoteViews.RemoteCollectionItems.Builder setViewTypeCount(int p0) {
                mViewTypeCount = p0;
                return this;
            }
        }
    }

    /** What a click sends: a pending intent (fill-in intents need collections). */
    public static class RemoteResponse {
        private PendingIntent mPendingIntent;
        private Intent mFillIntent;

        public RemoteResponse() {
        }

        public static RemoteResponse fromPendingIntent(PendingIntent pendingIntent) {
            RemoteResponse r = new RemoteResponse();
            r.mPendingIntent = pendingIntent;
            return r;
        }

        public static RemoteResponse fromFillInIntent(Intent fillIntent) {
            RemoteResponse r = new RemoteResponse();
            r.mFillIntent = fillIntent;
            return r;
        }

        /** Shared-element transitions: none without a widget host. */
        public RemoteResponse addSharedElement(int viewId, String sharedElementName) {
            return this;
        }

        /** Sends the intent with the view's on-screen bounds, as AOSP's click handler does. */
        void send(View view, Intent extras) {
            Intent fillIn = extras != null ? extras : new Intent();
            int[] pos = new int[2];
            view.getLocationOnScreen(pos);
            fillIn.setSourceBounds(new android.graphics.Rect(pos[0], pos[1],
                    pos[0] + view.getWidth(), pos[1] + view.getHeight()));
            try {
                mPendingIntent.send(view.getContext(), 0, fillIn);
            } catch (PendingIntent.CanceledException e) {
                android.util.Log.e("RemoteViews", "Cannot send pending intent: ", e);
            }
        }
    }

    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
    @java.lang.annotation.Target({java.lang.annotation.ElementType.TYPE})
    public static @interface RemoteView {
    }

    public static final class RemoteViewOutlineProvider extends ViewOutlineProvider {
        private final float mRadius;

        public RemoteViewOutlineProvider(float radius) {
            mRadius = radius;
        }

        public float getRadius() {
            return mRadius;
        }

        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mRadius);
        }
    }
}
