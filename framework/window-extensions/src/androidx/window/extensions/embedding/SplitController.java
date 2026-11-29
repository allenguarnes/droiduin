package androidx.window.extensions.embedding;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.Application;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.window.common.EmptyLifecycleCallbacksAdapter;
import androidx.window.extensions.core.util.function.Consumer;
import androidx.window.extensions.core.util.function.Function;
import androidx.window.extensions.layout.WindowLayoutComponentImpl;

import droiduin.app.TaskLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Activity Embedding on Droiduin: the app's split rules decide where its activities go in the
 * task window, as AOSP's {@code SplitController} decides it, and {@link TaskLayout} places
 * them (this is its organizer, in the role of AOSP's TaskFragment organizer: there are no
 * TaskFragments, only each activity's bounds in the one task window).
 *
 * <p>Activities live in containers (AOSP's {@code TaskFragmentContainer}: a stack of
 * activities with common bounds) and splits pair two containers (AOSP's
 * {@code SplitContainer}). Starting an activity, as AOSP's {@code resolveStartActivityIntent}
 * does: one an {@link ActivityRule} always expands fills the window; one a
 * {@link SplitPairRule} pairs with the activity starting it goes into a new container beside
 * that activity's (which it creates for an activity in none), and the two split the window
 * when the rule's parent metrics hold ({@code minWidthDp} and the others, or the app's split
 * attributes calculator) — side by side, at the rule's ratio and layout direction, or by the
 * hinge of the Foldable preview — else both fill it (an expanded split); any other goes into
 * the starting activity's container, taking its bounds. An activity a
 * {@link SplitPlaceholderRule} matches gets its placeholder beside it while it is the task's
 * top and the split would show, and loses it (unless sticky) when the window gets too narrow
 * for the split. Every split is laid out again when the window is resized (the fold and the
 * calculator count too), so splits collapse and come back with the window's width.
 *
 * <p>When the last activity of a split's container leaves the task, the other side finishes
 * with it as the rule says ({@code finishPrimaryWithSecondary},
 * {@code finishSecondaryWithPrimary}, {@code finishPrimaryWithPlaceholder}; a placeholder
 * always goes with its primary), else it fills the window again.
 *
 * <p>Not done here: pinning, overlays, the divider, animations, saving the embedding state,
 * {@code clearTop} of a pair rule, and activities' minimum dimensions.
 */
public class SplitController implements ActivityEmbeddingComponent, TaskLayout.Organizer {
    static final String TAG = "SplitController";

    /** AOSP {@code TaskFragmentContainer}: activities sharing bounds, bottom first. */
    private static final class Container {
        final IBinder mToken = new Binder();
        final ArrayList<IBinder> mActivities = new ArrayList<>();
        /** Null: it fills the task window. */
        Rect mBounds;
        boolean mPlaceholder;
    }

    /** AOSP {@code SplitContainer}: two containers side by side, as {@link #mRule} says. */
    private static final class Split {
        final IBinder mToken = new Binder();
        final Container mPrimary;
        final Container mSecondary;
        final SplitRule mRule;
        /** {@link #updateSplitAttributes}'s, which replace the rule's defaults. */
        SplitAttributes mDefaultAttributes;
        SplitAttributes mAttributes;

        Split(Container primary, Container secondary, SplitRule rule) {
            mPrimary = primary;
            mSecondary = secondary;
            mRule = rule;
            mDefaultAttributes = rule.getDefaultSplitAttributes();
        }
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Application mApplication;
    private final SplitPresenter mPresenter;
    private final ArrayList<EmbeddingRule> mRules = new ArrayList<>();
    private final ArrayList<Container> mContainers = new ArrayList<>();
    private final ArrayList<Split> mSplits = new ArrayList<>();
    /** The placeholder being started: from this primary, for this rule. */
    private IBinder mPlaceholderFor;
    private SplitPlaceholderRule mPlaceholderRule;
    private Function<SplitAttributesCalculatorParams, SplitAttributes> mCalculator;
    private Consumer<List<SplitInfo>> mSplitInfoCallback;
    private List<SplitInfo> mLastSplitInfo;
    private final Map<Consumer<List<ActivityStack>>, Executor> mStackCallbacks = new HashMap<>();
    private Consumer<EmbeddedActivityWindowInfo> mWindowInfoCallback;
    private Executor mWindowInfoExecutor;
    private final Map<Activity, EmbeddedActivityWindowInfo> mLastWindowInfo =
            new java.util.WeakHashMap<>();
    private boolean mUpdatePosted;
    private final Runnable mUpdate = new Runnable() {
        @Override
        public void run() {
            mUpdatePosted = false;
            launchPlaceholderIfNeeded();
            reportChanges();
        }
    };

    public SplitController(Application application,
            WindowLayoutComponentImpl windowLayoutComponent) {
        mApplication = application;
        mPresenter = new SplitPresenter(windowLayoutComponent);
        application.registerActivityLifecycleCallbacks(new EmptyLifecycleCallbacksAdapter() {
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                postUpdate();
            }

            @Override
            public void onActivityResumed(Activity activity) {
                postUpdate();
            }
        });
        TaskLayout.addListener(this::postUpdate);
        TaskLayout.setOrganizer(this);
    }

    // ---- ActivityEmbeddingComponent ----

    @Override
    public void setEmbeddingRules(Set<EmbeddingRule> splitRules) {
        mRules.clear();
        mRules.addAll(splitRules);
        Log.i(TAG, "Embedding rules: " + splitRules.size());
        postUpdate();
    }

    @Override
    @Deprecated
    public void setSplitInfoCallback(java.util.function.Consumer<List<SplitInfo>> consumer) {
        final Consumer<List<SplitInfo>> callback = consumer::accept;
        setSplitInfoCallback(callback);
    }

    @Override
    public void setSplitInfoCallback(Consumer<List<SplitInfo>> consumer) {
        mSplitInfoCallback = consumer;
        mLastSplitInfo = null;
        postUpdate();
    }

    @Override
    public void clearSplitInfoCallback() {
        mSplitInfoCallback = null;
    }

    @Override
    public boolean isActivityEmbedded(Activity activity) {
        return TaskLayout.isEmbedded(activity);
    }

    @Override
    public boolean pinTopActivityStack(int taskId, SplitPinRule splitPinRule) {
        return false;
    }

    @Override
    public void unpinTopActivityStack(int taskId) {
    }

    @Override
    public void setSplitAttributesCalculator(
            Function<SplitAttributesCalculatorParams, SplitAttributes> calculator) {
        mCalculator = calculator;
        relayout();
    }

    @Override
    public void clearSplitAttributesCalculator() {
        mCalculator = null;
        relayout();
    }

    @Override
    @Deprecated
    public ActivityOptions setLaunchingActivityStack(ActivityOptions options, IBinder token) {
        return options;
    }

    @Override
    @Deprecated
    public void finishActivityStacks(Set<IBinder> activityStackTokens) {
        for (Container c : new ArrayList<>(mContainers)) {
            if (activityStackTokens.contains(c.mToken)) {
                finishAll(c);
            }
        }
    }

    @Override
    public void invalidateTopVisibleSplitAttributes() {
        relayout();
    }

    @Override
    @Deprecated
    public void updateSplitAttributes(IBinder splitInfoToken, SplitAttributes splitAttributes) {
        for (Split s : mSplits) {
            if (s.mToken == splitInfoToken) {
                s.mDefaultAttributes = Objects.requireNonNull(splitAttributes);
            }
        }
        relayout();
    }

    @Override
    public void registerActivityStackCallback(Executor executor,
            Consumer<List<ActivityStack>> callback) {
        mStackCallbacks.put(callback, executor);
        final List<ActivityStack> stacks = activityStacks();
        executor.execute(() -> callback.accept(stacks));
    }

    @Override
    public void unregisterActivityStackCallback(Consumer<List<ActivityStack>> callback) {
        mStackCallbacks.remove(callback);
    }

    @Override
    public void setEmbeddedActivityWindowInfoCallback(Executor executor,
            Consumer<EmbeddedActivityWindowInfo> callback) {
        mWindowInfoExecutor = executor;
        mWindowInfoCallback = callback;
        mLastWindowInfo.clear();
    }

    @Override
    public void clearEmbeddedActivityWindowInfoCallback() {
        mWindowInfoCallback = null;
        mWindowInfoExecutor = null;
    }

    @Override
    public EmbeddedActivityWindowInfo getEmbeddedActivityWindowInfo(Activity activity) {
        if (TaskLayout.getToken(activity) == null) {
            return null;
        }
        return new EmbeddedActivityWindowInfo(activity, TaskLayout.isEmbedded(activity),
                TaskLayout.getTaskBounds(), TaskLayout.getBounds(activity));
    }

    // ---- TaskLayout.Organizer ----

    @Override
    public Rect onStartActivity(Activity caller, Intent intent, ActivityInfo info,
            IBinder token) {
        final IBinder placeholderFor = mPlaceholderFor;
        final SplitPlaceholderRule placeholderRule = mPlaceholderRule;
        mPlaceholderFor = null;
        mPlaceholderRule = null;
        postUpdate();
        final ActivityRule expand = activityRule(intent);
        if (expand != null && expand.shouldAlwaysExpand()) {
            return null;
        }
        final IBinder callerToken = caller != null ? TaskLayout.getToken(caller) : null;
        if (callerToken == null) {
            return null;
        }
        final Container callerContainer = containerOf(callerToken);
        SplitRule rule = null;
        if (placeholderFor == callerToken && placeholderRule != null
                && placeholderRule.getPlaceholderIntent().filterEquals(intent)) {
            rule = placeholderRule;
        } else {
            rule = pairRule(caller, intent);
        }
        if (rule == null) {
            // Into the starting activity's container, as AOSP does by default.
            if (callerContainer == null) {
                return null;
            }
            callerContainer.mActivities.add(token);
            return callerContainer.mBounds;
        }
        Container primary = callerContainer;
        if (primary == null) {
            primary = new Container();
            primary.mActivities.add(callerToken);
            mContainers.add(primary);
        }
        final Container secondary = new Container();
        secondary.mActivities.add(token);
        secondary.mPlaceholder = rule instanceof SplitPlaceholderRule;
        mContainers.add(secondary);
        final Split split = new Split(primary, secondary, rule);
        mSplits.add(split);
        Log.i(TAG, "Split " + caller.getComponentName().getShortClassName() + " | "
                + (intent.getComponent() != null ? intent.getComponent().getShortClassName()
                        : intent) + (secondary.mPlaceholder ? " (placeholder)" : ""));
        layout(split, taskProperties());
        return secondary.mBounds;
    }

    @Override
    public void onActivityRemoved(IBinder token) {
        final Container c = containerOf(token);
        if (c == null) {
            return;
        }
        c.mActivities.remove(token);
        if (!c.mActivities.isEmpty()) {
            return;
        }
        mContainers.remove(c);
        for (Split s : new ArrayList<>(mSplits)) {
            if (s.mPrimary != c && s.mSecondary != c) {
                continue;
            }
            mSplits.remove(s);
            final boolean shown = s.mAttributes != null
                    && SplitPresenter.shouldShowSplit(s.mAttributes);
            final Container other = s.mPrimary == c ? s.mSecondary : s.mPrimary;
            final int finish;
            if (s.mRule instanceof SplitPlaceholderRule placeholder) {
                finish = s.mPrimary == c ? SplitRule.FINISH_ALWAYS
                        : placeholder.getFinishPrimaryWithPlaceholder();
            } else {
                final SplitPairRule pair = (SplitPairRule) s.mRule;
                finish = s.mPrimary == c ? pair.getFinishSecondaryWithPrimary()
                        : pair.getFinishPrimaryWithSecondary();
            }
            if (finish == SplitRule.FINISH_ALWAYS
                    || (finish == SplitRule.FINISH_ADJACENT && shown)) {
                finishAll(other);
            } else if (!inSplit(other)) {
                setBounds(other, null);
            }
        }
        postUpdate();
    }

    @Override
    public void onTaskResized() {
        relayoutNow();
    }

    // ---- layout ----

    /** The task window as the presenter sees it. */
    private SplitPresenter.TaskProperties taskProperties() {
        final android.content.res.Resources res = mApplication.getResources();
        return new SplitPresenter.TaskProperties(TaskLayout.getTaskBounds(),
                res.getConfiguration(), res.getDisplayMetrics().density);
    }

    /** Lays out {@code split} in the task: side by side, or both filling it. */
    private void layout(Split split, SplitPresenter.TaskProperties task) {
        split.mAttributes = mPresenter.computeSplitAttributes(task, split.mRule,
                split.mDefaultAttributes, mCalculator);
        if (SplitPresenter.shouldShowSplit(split.mAttributes)) {
            setBounds(split.mPrimary, mPresenter.getBoundsForPosition(
                    SplitPresenter.POSITION_START, task, split.mAttributes));
            setBounds(split.mSecondary, mPresenter.getBoundsForPosition(
                    SplitPresenter.POSITION_END, task, split.mAttributes));
        } else {
            setBounds(split.mPrimary, null);
            setBounds(split.mSecondary, null);
        }
    }

    /** Lays every split out again; a placeholder too narrow to show goes, unless sticky. */
    private void relayoutNow() {
        final SplitPresenter.TaskProperties task = taskProperties();
        for (Split s : new ArrayList<>(mSplits)) {
            if (!mSplits.contains(s)) {
                continue;
            }
            layout(s, task);
            if (s.mSecondary.mPlaceholder && !SplitPresenter.shouldShowSplit(s.mAttributes)
                    && !((SplitPlaceholderRule) s.mRule).isSticky()) {
                Log.i(TAG, "Placeholder dismissed: the split no longer fits");
                mSplits.remove(s);
                setBounds(s.mPrimary, inSplit(s.mPrimary) ? s.mPrimary.mBounds : null);
                finishAll(s.mSecondary);
            }
        }
        postUpdate();
    }

    private void relayout() {
        mMain.post(this::relayoutNow);
    }

    /** Gives {@code c} and its activities {@code bounds} (null fills). */
    private void setBounds(Container c, Rect bounds) {
        c.mBounds = bounds == null || bounds.isEmpty() ? null : bounds;
        for (IBinder token : c.mActivities) {
            final Activity a = TaskLayout.getActivity(token);
            if (a != null) {
                TaskLayout.setBounds(a, c.mBounds);
            }
        }
    }

    /**
     * AOSP {@code launchPlaceholderIfNecessary}: the task's top activity, in no split, gets
     * the placeholder a rule gives it when the split would show.
     */
    private void launchPlaceholderIfNeeded() {
        final List<Activity> activities = TaskLayout.getActivities();
        if (activities.isEmpty() || mPlaceholderFor != null) {
            return;
        }
        final Activity top = activities.get(activities.size() - 1);
        final IBinder token = TaskLayout.getToken(top);
        if (token == null || top.isFinishing() || inSplit(containerOf(token))) {
            return;
        }
        for (EmbeddingRule r : mRules) {
            if (r instanceof SplitPlaceholderRule rule && rule.matchesActivity(top)) {
                final SplitAttributes attributes = mPresenter.computeSplitAttributes(
                        taskProperties(), rule, rule.getDefaultSplitAttributes(), mCalculator);
                if (!SplitPresenter.shouldShowSplit(attributes)) {
                    return;
                }
                mPlaceholderFor = token;
                mPlaceholderRule = rule;
                Log.i(TAG, "Placeholder for " + top.getComponentName().getShortClassName());
                top.startActivity(rule.getPlaceholderIntent());
                return;
            }
        }
    }

    private void finishAll(Container c) {
        for (IBinder token : new ArrayList<>(c.mActivities)) {
            final Activity a = TaskLayout.getActivity(token);
            if (a != null && !a.isFinishing()) {
                a.finish();
            }
        }
    }

    // ---- lookups ----

    private Container containerOf(IBinder token) {
        for (Container c : mContainers) {
            if (c.mActivities.contains(token)) {
                return c;
            }
        }
        return null;
    }

    private boolean inSplit(Container c) {
        if (c == null) {
            return false;
        }
        for (Split s : mSplits) {
            if (s.mPrimary == c || s.mSecondary == c) {
                return true;
            }
        }
        return false;
    }

    private ActivityRule activityRule(Intent intent) {
        for (EmbeddingRule r : mRules) {
            if (r instanceof ActivityRule rule && rule.matchesIntent(intent)) {
                return rule;
            }
        }
        return null;
    }

    private SplitPairRule pairRule(Activity primary, Intent intent) {
        for (EmbeddingRule r : mRules) {
            if (r instanceof SplitPairRule rule && rule.matchesActivityIntentPair(primary, intent)) {
                return rule;
            }
        }
        return null;
    }

    // ---- reports ----

    private void postUpdate() {
        if (!mUpdatePosted) {
            mUpdatePosted = true;
            mMain.post(mUpdate);
        }
    }

    private ActivityStack stackOf(Container c) {
        final ArrayList<Activity> activities = new ArrayList<>();
        for (IBinder token : c.mActivities) {
            final Activity a = TaskLayout.getActivity(token);
            if (a != null) {
                activities.add(a);
            }
        }
        return new ActivityStack(activities, activities.isEmpty(),
                ActivityStack.Token.createFromBinder(c.mToken), null);
    }

    private List<ActivityStack> activityStacks() {
        final ArrayList<ActivityStack> stacks = new ArrayList<>();
        for (Container c : mContainers) {
            stacks.add(stackOf(c));
        }
        return stacks;
    }

    /** Tells the callbacks what changed: splits, stacks, embedded activities' windows. */
    private void reportChanges() {
        if (mSplitInfoCallback != null) {
            final ArrayList<SplitInfo> infos = new ArrayList<>();
            for (Split s : mSplits) {
                if (s.mAttributes != null) {
                    infos.add(new SplitInfo(stackOf(s.mPrimary), stackOf(s.mSecondary),
                            s.mAttributes, SplitInfo.Token.createFromBinder(s.mToken)));
                }
            }
            if (!infos.equals(mLastSplitInfo)) {
                mLastSplitInfo = infos;
                mSplitInfoCallback.accept(infos);
            }
        }
        if (!mStackCallbacks.isEmpty()) {
            final List<ActivityStack> stacks = activityStacks();
            for (Map.Entry<Consumer<List<ActivityStack>>, Executor> e
                    : new ArrayList<>(mStackCallbacks.entrySet())) {
                e.getValue().execute(() -> e.getKey().accept(stacks));
            }
        }
        final Consumer<EmbeddedActivityWindowInfo> windowInfo = mWindowInfoCallback;
        final Executor executor = mWindowInfoExecutor;
        if (windowInfo != null && executor != null) {
            for (Activity a : TaskLayout.getActivities()) {
                final EmbeddedActivityWindowInfo info = getEmbeddedActivityWindowInfo(a);
                if (info != null && !info.equals(mLastWindowInfo.get(a))) {
                    mLastWindowInfo.put(a, info);
                    executor.execute(() -> windowInfo.accept(info));
                }
            }
        }
    }
}
