package droiduin.view;

import android.content.Context;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;

/**
 * An Activity's window (AOSP {@code PhoneWindow}): a {@link DecorView} whose background is
 * the theme's {@code windowBackground} color and whose only child is the content
 * {@code FrameLayout} ({@code android.R.id.content}). Phase 1 has no action bar, title or
 * system bar decorations; drawable window backgrounds are not loaded yet. Members without a
 * body here throw {@link droiduin.NotImplemented}.
 */
public final class PhoneWindow extends Window {
    private static final String VIEWS_TAG = "android:views";
    private static final String FOCUSED_ID_TAG = "android:focusedViewId";
    private final LayoutInflater mLayoutInflater;
    private DecorView mDecor;
    private ViewGroup mContentParent;
    private int mVolumeControlStream = -1;
    private final BackDispatcher mBackDispatcher = new BackDispatcher();

    public PhoneWindow(Context context) {
        super(context);
        mLayoutInflater = LayoutInflater.from(context);
        if (context instanceof LayoutInflater.Factory2 activity) {
            mLayoutInflater.setPrivateFactory(activity);
        }
    }

    private void installDecor() {
        if (mDecor != null) {
            return;
        }
        final Context context = getContext();
        DecorView decor = new DecorView(context, this);
        TypedValue background = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.windowBackground, background,
                true)) {
            if (background.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && background.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                decor.setBackgroundColor(background.data);
            } else if (background.type != TypedValue.TYPE_NULL) {
                ViewRoot.logUnsupportedOnce("drawable window backgrounds", background.string);
            }
        }
        FrameLayout content = new FrameLayout(context);
        content.setId(android.R.id.content);
        decor.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        mContentParent = content;
        mDecor = decor;
    }

    private void contentChanged() {
        final Callback cb = getCallback();
        if (cb != null) {
            cb.onContentChanged();
        }
    }

    @Override
    public void setContentView(int layoutResID) {
        installDecor();
        mContentParent.removeAllViews();
        mLayoutInflater.inflate(layoutResID, mContentParent);
        contentChanged();
    }

    @Override
    public void setContentView(View view) {
        setContentView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        installDecor();
        mContentParent.removeAllViews();
        mContentParent.addView(view, params);
        contentChanged();
    }

    @Override
    public void addContentView(View view, ViewGroup.LayoutParams params) {
        installDecor();
        mContentParent.addView(view, params);
        contentChanged();
    }

    @Override
    public View getDecorView() {
        installDecor();
        return mDecor;
    }

    @Override
    public View peekDecorView() {
        return mDecor;
    }

    @Override
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() {
        return mBackDispatcher;
    }

    @Override
    public LayoutInflater getLayoutInflater() {
        return mLayoutInflater;
    }

    @Override
    public View getCurrentFocus() {
        return mDecor != null ? mDecor.findFocus() : null;
    }

    @Override
    public boolean superDispatchTouchEvent(MotionEvent event) {
        return mDecor != null && mDecor.superDispatchTouchEvent(event);
    }

    @Override
    public boolean superDispatchKeyEvent(KeyEvent event) {
        return mDecor != null && mDecor.superDispatchKeyEvent(event);
    }

    @Override
    public boolean superDispatchKeyShortcutEvent(KeyEvent event) {
        return false;
    }

    @Override
    public boolean superDispatchGenericMotionEvent(MotionEvent event) {
        return mDecor != null && mDecor.superDispatchGenericMotionEvent(event);
    }

    @Override
    public boolean superDispatchTrackballEvent(MotionEvent event) {
        return false;
    }

    @Override
    public boolean isFloating() {
        return false;
    }

    @Override
    public void setTitle(CharSequence title) {
        // No title bar.
    }

    @Override
    @Deprecated
    public void setTitleColor(int textColor) {
    }

    @Override
    public void takeKeyEvents(boolean get) {
    }

    @Override
    public int getVolumeControlStream() {
        return mVolumeControlStream;
    }

    @Override
    public void setVolumeControlStream(int streamType) {
        mVolumeControlStream = streamType;
    }

    @Override
    protected void onActive() {
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
    }

    @Override
    public void setBackgroundDrawable(android.graphics.drawable.Drawable drawable) {
        installDecor();
        mDecor.setBackground(drawable);
    }

    @Override
    public void closeAllPanels() {
    }

    @Override
    public void invalidatePanelMenu(int featureId) {
    }
    @Override
    public void closePanel(int p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#closePanel(int)");
    }

    @Override
    @Deprecated
    public int getNavigationBarColor() {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#getNavigationBarColor()");
    }

    @Override
    @Deprecated
    public int getStatusBarColor() {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#getStatusBarColor()");
    }

    @Override
    public boolean isShortcutKey(int p0, android.view.KeyEvent p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#isShortcutKey(int,android.view.KeyEvent)");
    }

    @Override
    public void openPanel(int p0, android.view.KeyEvent p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#openPanel(int,android.view.KeyEvent)");
    }

    @Override
    public boolean performContextMenuIdentifierAction(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#performContextMenuIdentifierAction(int,int)");
    }

    @Override
    public boolean performPanelIdentifierAction(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#performPanelIdentifierAction(int,int,int)");
    }

    @Override
    public boolean performPanelShortcut(int p0, int p1, android.view.KeyEvent p2, int p3) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#performPanelShortcut(int,int,android.view.KeyEvent,int)");
    }

    @Override
    public void restoreHierarchyState(android.os.Bundle p0) {
        if (mContentParent == null) {
            return;
        }
        android.util.SparseArray<android.os.Parcelable> states =
                p0.getSparseParcelableArray(VIEWS_TAG);
        if (states != null) {
            mContentParent.restoreHierarchyState(states);
        }
        int focusedId = p0.getInt(FOCUSED_ID_TAG, View.NO_ID);
        if (focusedId != View.NO_ID) {
            View focus = mContentParent.findViewById(focusedId);
            if (focus != null) {
                focus.requestFocus();
            }
        }
    }

    /** AOSP PhoneWindow: the content views' states and the focused view (no panels). */
    @Override
    public android.os.Bundle saveHierarchyState() {
        android.os.Bundle outState = new android.os.Bundle();
        if (mContentParent == null) {
            return outState;
        }
        android.util.SparseArray<android.os.Parcelable> states = new android.util.SparseArray<>();
        mContentParent.saveHierarchyState(states);
        outState.putSparseParcelableArray(VIEWS_TAG, states);
        View focused = mContentParent.findFocus();
        if (focused != null && focused.getId() != View.NO_ID) {
            outState.putInt(FOCUSED_ID_TAG, focused.getId());
        }
        return outState;
    }

    @Override
    public void setChildDrawable(int p0, android.graphics.drawable.Drawable p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setChildDrawable(int,android.graphics.drawable.Drawable)");
    }

    @Override
    public void setChildInt(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setChildInt(int,int)");
    }

    @Override
    public void setDecorCaptionShade(int p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setDecorCaptionShade(int)");
    }

    @Override
    public void setFeatureDrawable(int p0, android.graphics.drawable.Drawable p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawable(int,android.graphics.drawable.Drawable)");
    }

    @Override
    public void setFeatureDrawableAlpha(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawableAlpha(int,int)");
    }

    @Override
    public void setFeatureDrawableResource(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawableResource(int,int)");
    }

    @Override
    public void setFeatureDrawableUri(int p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawableUri(int,android.net.Uri)");
    }

    @Override
    public void setFeatureInt(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureInt(int,int)");
    }

    @Override
    @Deprecated
    public void setNavigationBarColor(int p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setNavigationBarColor(int)");
    }

    @Override
    public void setResizingCaptionDrawable(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setResizingCaptionDrawable(android.graphics.drawable.Drawable)");
    }

    @Override
    @Deprecated
    public void setStatusBarColor(int p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setStatusBarColor(int)");
    }

    @Override
    public void takeInputQueue(android.view.InputQueue.Callback p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#takeInputQueue(android.view.InputQueue.Callback)");
    }

    @Override
    public void takeSurface(android.view.SurfaceHolder.Callback2 p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#takeSurface(android.view.SurfaceHolder.Callback2)");
    }

    @Override
    public void togglePanel(int p0, android.view.KeyEvent p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#togglePanel(int,android.view.KeyEvent)");
    }
}
