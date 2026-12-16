/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/services/autofill/java/com/android/server/autofill/ui/FillUi.java @ android-15.0.0_r36
package droiduin.autofill;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.SystemClock;
import android.service.autofill.Dataset;
import android.service.autofill.FillResponse;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.View.MeasureSpec;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RemoteViews;

import droiduin.display.SubWindow;
import droiduin.view.PrivateRes;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The dataset picker, AOSP's {@code FillUi}: the datasets of a response that fill the focused
 * field, each its presentation (the service's {@code RemoteViews}), with the response's header
 * and footer, in framework-res's {@code autofill_dataset_picker_header_footer} under its
 * {@code Theme.DeviceDefault[.Light].Autofill} (its list's rows in a plain scrolling column:
 * each presentation is one fixed view, which a ListView would recycle), filtered by what the
 * user types in the field
 * as AOSP filters (a dataset's own pattern, else its value's prefix, ignoring case; a dataset
 * that asked not to be filtered goes once the user types). An authentication response shows
 * its own presentation alone.
 *
 * <p>Android shows it as a system window anchored under the field. It is system UI the app
 * must not reach, so here it is a window of the autofill service's process, never the app's
 * (the app can neither read nor click it), an overlay toplevel ({@code SubWindow.OVERLAY}),
 * a non-modal child of the app's window (xdg-foreign) where the compositor can tie windows of
 * different processes: Wayland lets a client place only its own windows, so the compositor
 * places this one over the app's window, not under the field. It is laid out at the
 * display's density, and made again when the compositor's scale turns out another. As Droiduin's own dialogs, it takes no click for {@link #ARM_DELAY_MS}
 * after it shows, so a click meant for the app can't pick a dataset.
 */
final class FillWindow {
    private static final String TAG = "FillUi";
    /** How long after showing the picker takes no clicks. */
    static final long ARM_DELAY_MS = 400;

    /** What the user does with the picker. */
    interface Callback {
        void onDatasetPicked(Dataset dataset);

        void onResponsePicked(FillResponse response);

        /** Dismissed (Escape, or closed) without a pick. */
        void onDismissed();
    }

    private final Context mContext;
    private final Callback mCallback;
    private final CharSequence mTitle;
    private final FillResponse mResponse;
    private final AutofillId mFocusedId;
    /** The field's width, dp: the least the picker takes. */
    private final float mAnchorWidthDp;
    /** The app's window's xdg-foreign handle, which the picker is a child of; or null. */
    private final String mParent;
    /** The window's view: the picker, and Escape and touches outside dismissing it. */
    private final FrameLayout mRoot;
    private final int mVisibleDatasetsMaxCount;
    /** The picker's views ({@link #build}): made again at a new density. */
    private ViewGroup mDecor;
    /** The datasets, in place of the layout's ListView: each item one row, in a scroll view. */
    private LinearLayout mList;
    private List<ViewItem> mItems;
    /** The items the filter shows. */
    private final ArrayList<ViewItem> mShownItems = new ArrayList<>();
    private View mHeader;
    private View mFooter;
    private String mFilterText;
    private int mContentWidth;
    private int mContentHeight;
    private boolean mShown;
    private long mShownAt;

    /**
     * The picker of {@code response} for field {@code focusedId}; {@code title} names the
     * window ("Autofill with <service>"). {@code anchorWidthDp}: the field's width, the least
     * the picker takes (it is not anchored to it). {@code parent}: the app's window's
     * xdg-foreign handle, or null.
     */
    FillWindow(Context serviceContext, FillResponse response, AutofillId focusedId,
            String filterText, CharSequence title, float anchorWidthDp, String parent,
            Callback callback) {
        mCallback = callback;
        mResponse = response;
        mFocusedId = focusedId;
        mAnchorWidthDp = anchorWidthDp;
        mParent = parent;
        mTitle = title;
        // A service shows the picker without a window of its own: inflate at the display's
        // density, not the process's default.
        SubWindow.prepareOverlayDisplay(serviceContext.getResources());
        boolean night = (serviceContext.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int theme = PrivateRes.id(serviceContext.getResources(), "style",
                night ? "Theme.DeviceDefault.Autofill" : "Theme.DeviceDefault.Light.Autofill");
        mContext = new ContextThemeWrapper(serviceContext, theme != 0 ? theme
                : android.R.style.Theme_DeviceDefault_Light);
        Resources res = mContext.getResources();
        int maxCount = PrivateRes.id(res, "integer", "autofill_max_visible_datasets");
        mVisibleDatasetsMaxCount = maxCount != 0 ? res.getInteger(maxCount) : 3;
        mFilterText = filterText != null ? filterText.toLowerCase() : null;
        mRoot = new FrameLayout(mContext) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                int code = event.getKeyCode();
                if (code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        mCallback.onDismissed();
                    }
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    mCallback.onDismissed();
                    return true;
                }
                return super.onTouchEvent(event);
            }

            @Override
            protected void onConfigurationChanged(Configuration config) {
                // The display's density was not the one guessed (a fractional scale): the
                // presentations, inflated at the old one, are made again at the new one.
                post(FillWindow.this::rebuild);
            }
        };
        build();
    }

    /** Inflates the picker and applies the service's presentations at the current density. */
    private void build() {
        Resources res = mContext.getResources();
        mRoot.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(mContext);
        mDecor = (ViewGroup) inflater.inflate(PrivateRes.id(res, "layout",
                "autofill_dataset_picker_header_footer"), null);
        ListView listView = mDecor.findViewById(PrivateRes.id(res, "id",
                "autofill_dataset_list"));
        mList = new LinearLayout(mContext);
        mList.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView scroll = new android.widget.ScrollView(mContext);
        scroll.addView(mList);
        ViewGroup listParent = (ViewGroup) listView.getParent();
        int at = listParent.indexOfChild(listView);
        ViewGroup.LayoutParams listLp = listView.getLayoutParams();
        listParent.removeViewAt(at);
        listParent.addView(scroll, at, listLp);
        ArrayList<ViewItem> items = new ArrayList<>();
        FillResponse response = mResponse;
        if (response.getAuthentication() != null) {
            mHeader = null;
            mFooter = null;
            View content = apply(response.getPresentation());
            if (content != null) {
                items.add(new ViewItem(null, null, false, null, content));
            }
        } else {
            mHeader = apply(response.getHeader());
            if (mHeader != null) {
                LinearLayout container = mDecor.findViewById(PrivateRes.id(res, "id",
                        "autofill_dataset_header"));
                container.addView(mHeader);
                container.setVisibility(View.VISIBLE);
            }
            mFooter = apply(response.getFooter());
            if (mFooter != null) {
                LinearLayout container = mDecor.findViewById(PrivateRes.id(res, "id",
                        "autofill_dataset_footer"));
                container.addView(mFooter);
                container.setVisibility(View.VISIBLE);
            }
            for (Dataset dataset : response.getDatasets()) {
                int index = dataset.getFieldIds().indexOf(mFocusedId);
                if (index < 0) {
                    continue;
                }
                RemoteViews presentation = dataset.getFieldPresentation(index);
                if (presentation == null) {
                    Log.w(TAG, "not displaying UI on field " + mFocusedId + " because "
                            + "service didn't provide a presentation for it on " + dataset);
                    continue;
                }
                View view = apply(presentation);
                if (view == null) {
                    continue;
                }
                Pattern filterPattern = null;
                String valueText = null;
                boolean filterable = true;
                if (!dataset.hasFilter(index)) {
                    AutofillValue value = dataset.getFieldValues().get(index);
                    if (value != null && value.isText()) {
                        valueText = value.getTextValue().toString().toLowerCase();
                    }
                } else {
                    filterPattern = dataset.getFilter(index);
                    filterable = filterPattern != null;
                }
                items.add(new ViewItem(dataset, filterPattern, filterable, valueText, view));
            }
        }
        mItems = items;
        for (ViewItem vi : items) {
            FrameLayout row = new Row(mContext);
            row.addView(vi.view);
            row.setOnClickListener(v -> {
                if (SystemClock.uptimeMillis() - mShownAt < ARM_DELAY_MS) {
                    Log.i(TAG, "Ignoring a pick right after the picker showed");
                    return;
                }
                // After the click's dispatch: the pick closes this window.
                v.post(() -> {
                    if (vi.dataset != null) {
                        mCallback.onDatasetPicked(vi.dataset);
                    } else {
                        mCallback.onResponsePicked(response);
                    }
                });
            });
            vi.row = row;
            mList.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        filter();
        mContentWidth = Math.round(mAnchorWidthDp * res.getDisplayMetrics().density);
        mRoot.addView(mDecor);
    }

    /** The picker at the display's new density, resized to fit. */
    private void rebuild() {
        if (!mShown) {
            return;
        }
        build();
        updateContentSize();
        WindowManagerGlobal.getInstance().updateViewLayout(mRoot, params());
        Log.i(TAG, "Showing " + mShownItems.size() + " datasets in " + mContentWidth + "x"
                + mContentHeight + " px at density "
                + mContext.getResources().getDisplayMetrics().density);
    }

    /** The service's presentation applied in its process, or null if it fails. */
    private View apply(RemoteViews presentation) {
        if (presentation == null) {
            return null;
        }
        try {
            return presentation.apply(mContext, null);
        } catch (RuntimeException e) {
            Log.e(TAG, "Error inflating remote views", e);
            return null;
        }
    }

    /** Whether any dataset shows (after the filter). */
    boolean hasItems() {
        return !mShownItems.isEmpty();
    }

    /** The text in the field changed: the datasets that still match show. */
    void setFilterText(String filterText) {
        mFilterText = filterText != null ? filterText.toLowerCase() : null;
        filter();
        if (mShown) {
            updateContentSize();
            WindowManagerGlobal.getInstance().updateViewLayout(mRoot, params());
        }
    }

    void show() {
        if (mShown) {
            return;
        }
        updateContentSize();
        mShown = true;
        mShownAt = SystemClock.uptimeMillis();
        WindowManagerGlobal.getInstance().addView(mRoot, params(), null);
        if (mParent != null) {
            // Not modal: the user keeps typing in the app's field to filter the datasets.
            WindowManagerGlobal.getInstance().setForeignParent(mRoot, mParent, false);
        }
        Log.i(TAG, "Showing " + mShownItems.size() + " datasets in " + mContentWidth + "x"
                + mContentHeight + " px at density "
                + mContext.getResources().getDisplayMetrics().density);
    }

    void hide() {
        if (!mShown) {
            return;
        }
        mShown = false;
        WindowManagerGlobal.getInstance().removeView(mRoot, true);
    }

    /**
     * A dataset's row: clickable, but neither pressed nor hovered state reaches the service's
     * presentation, so nothing in the picker animates (an overlay closed while a ripple
     * animates in it stays on screen) and the row has no ripple of its own.
     */
    private static final class Row extends FrameLayout {
        Row(Context context) {
            super(context);
        }

        @Override
        protected void dispatchSetPressed(boolean pressed) {
        }

        @Override
        protected boolean dispatchHoverEvent(MotionEvent event) {
            return onHoverEvent(event);
        }
    }

    private WindowManager.LayoutParams params() {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(mContentWidth,
                mContentHeight, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT);
        lp.setTitle(mTitle);
        return lp;
    }

    /** AOSP {@code updateContentSize}: as wide as the widest item, as tall as the first few. */
    private void updateContentSize() {
        Point max = maxSize();
        int widthSpec = MeasureSpec.makeMeasureSpec(max.x, MeasureSpec.AT_MOST);
        int heightSpec = MeasureSpec.makeMeasureSpec(max.y, MeasureSpec.AT_MOST);
        int width = Math.min(mContentWidth, max.x);
        int height = 0;
        if (mHeader != null) {
            mHeader.measure(widthSpec, heightSpec);
            width = Math.max(width, Math.min(mHeader.getMeasuredWidth(), max.x));
            height += Math.min(mHeader.getMeasuredHeight(), max.y);
        }
        for (int i = 0; i < mShownItems.size(); i++) {
            View view = mShownItems.get(i).row;
            view.measure(widthSpec, heightSpec);
            width = Math.max(width, Math.min(view.getMeasuredWidth(), max.x));
            if (i < mVisibleDatasetsMaxCount) {
                height += Math.min(view.getMeasuredHeight(), max.y);
            }
        }
        if (mFooter != null) {
            mFooter.measure(widthSpec, heightSpec);
            width = Math.max(width, Math.min(mFooter.getMeasuredWidth(), max.x));
            height += Math.min(mFooter.getMeasuredHeight(), max.y);
        }
        mContentWidth = width;
        mContentHeight = Math.min(height, max.y);
    }

    /** AOSP {@code resolveMaxWindowSize}: the theme's fractions of the display. */
    private Point maxSize() {
        android.util.DisplayMetrics dm = mContext.getResources().getDisplayMetrics();
        Point p = new Point(dm.widthPixels, dm.heightPixels);
        TypedValue v = new TypedValue();
        int w = PrivateRes.id(mContext.getResources(), "attr", "autofillDatasetPickerMaxWidth");
        if (w != 0 && mContext.getTheme().resolveAttribute(w, v, true)) {
            p.x = (int) v.getFraction(p.x, p.x);
        }
        int h = PrivateRes.id(mContext.getResources(), "attr", "autofillDatasetPickerMaxHeight");
        if (h != 0 && mContext.getTheme().resolveAttribute(h, v, true)) {
            p.y = (int) v.getFraction(p.y, p.y);
        }
        return p;
    }

    /** One dataset (or the authentication) as the list shows it. */
    private static final class ViewItem {
        final String value;
        final Dataset dataset;
        final View view;
        final Pattern filter;
        final boolean filterable;
        /** The clickable row holding {@link #view}. */
        FrameLayout row;

        ViewItem(Dataset dataset, Pattern filter, boolean filterable, String value, View view) {
            this.dataset = dataset;
            this.value = value;
            this.view = view;
            this.filter = filter;
            this.filterable = filterable;
        }

        /** AOSP {@code ViewItem.matches}. */
        boolean matches(CharSequence filterText) {
            if (TextUtils.isEmpty(filterText)) {
                return true;
            }
            if (!filterable) {
                return false;
            }
            String constraint = filterText.toString().toLowerCase();
            if (filter != null) {
                return filter.matcher(constraint).matches();
            }
            if (value == null) {
                return dataset == null || dataset.getAuthentication() == null;
            }
            return value.toLowerCase().startsWith(constraint);
        }
    }

    /** The items matching the filter show; the others are gone. */
    private void filter() {
        mShownItems.clear();
        for (ViewItem item : mItems) {
            boolean match = item.matches(mFilterText);
            item.row.setVisibility(match ? View.VISIBLE : View.GONE);
            if (match) {
                mShownItems.add(item);
            }
        }
    }
}
