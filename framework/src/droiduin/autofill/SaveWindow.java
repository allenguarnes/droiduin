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
// Derived from AOSP frameworks/base/services/autofill/java/com/android/server/autofill/ui/SaveUi.java @ android-15.0.0_r36
package droiduin.autofill;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.service.autofill.SaveInfo;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import droiduin.display.SubWindow;
import droiduin.view.PrivateRes;

import java.util.ArrayList;

/**
 * The save prompt, AOSP's {@code SaveUi}: the service's icon, "Save <types> to <service>?"
 * (framework-res's strings for the save info's data types), the save info's description, and
 * its negative and positive buttons ("No thanks", "Not now" or "Never"; "Save" or
 * "Continue"), laid out as framework-res's {@code autofill_save} sheet (whose own layout
 * classes live in system_server, so the same views are built here). As the picker
 * ({@link FillWindow}) it is a window of the service's process the app can't reach, placed
 * by the compositor (a modal child of the app's window where it can tie them), and takes no click for {@link FillWindow#ARM_DELAY_MS} after it shows.
 */
final class SaveWindow {
    private static final String TAG = "SaveUi";
    /** How long a button's pressed ripple takes to end. */
    private static final long RIPPLE_END_MS = 400;

    interface Callback {
        void onSave();

        /** The negative button, Escape, or closed. */
        void onCancel();
    }

    /** The window's view: the sheet ({@link #build}), and Escape answering no. */
    private final FrameLayout mRoot;
    private final Callback mCallback;
    private final Context mContext;
    private final SaveInfo mInfo;
    private final Drawable mServiceIcon;
    private final CharSequence mTitleText;
    private final CharSequence mTitle;
    /** The app's window's xdg-foreign handle, which the prompt is a modal child of; or null. */
    private final String mParent;
    private boolean mShown;
    private long mShownAt;
    private boolean mAnswered;

    SaveWindow(Context serviceContext, CharSequence serviceLabel, Drawable serviceIcon,
            SaveInfo info, String parent, Callback callback) {
        mCallback = callback;
        mInfo = info;
        mServiceIcon = serviceIcon;
        mParent = parent;
        // As the picker: laid out at the display's density, not the process's default.
        SubWindow.prepareOverlayDisplay(serviceContext.getResources());
        boolean night = (serviceContext.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int theme = PrivateRes.id(serviceContext.getResources(), "style",
                night ? "Theme.DeviceDefault.Autofill.Save"
                        : "Theme.DeviceDefault.Light.Autofill.Save");
        mContext = new ContextThemeWrapper(serviceContext, theme != 0 ? theme
                : android.R.style.Theme_DeviceDefault_Light_Dialog);
        mTitleText = titleText(mContext.getResources(), info.getType(), serviceLabel.toString());
        mTitle = mTitleText.toString();
        mRoot = new FrameLayout(mContext) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                int code = event.getKeyCode();
                if (code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        answer(false);
                    }
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }

            @Override
            protected void onConfigurationChanged(Configuration config) {
                // A density other than the one guessed (a fractional scale): built again.
                post(SaveWindow.this::rebuild);
            }
        };
        build();
    }

    /** Builds the sheet at the current density. */
    private void build() {
        Context context = mContext;
        SaveInfo info = mInfo;
        Resources res = context.getResources();
        int margin = dimen(res, "autofill_save_outer_margin", 24);
        mRoot.removeAllViews();
        LinearLayout root = new LinearLayout(context);
        mRoot.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setOrientation(LinearLayout.VERTICAL);
        int sheet = PrivateRes.id(res, "drawable", "autofill_bottomsheet_background");
        if (sheet != 0) {
            root.setBackground(res.getDrawable(sheet, context.getTheme()));
        }
        TypedValue surface = new TypedValue();
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        int colorSurface = PrivateRes.id(res, "attr", "colorSurface");
        if (colorSurface != 0
                && context.getTheme().resolveAttribute(colorSurface, surface, true)) {
            content.setBackgroundColor(surface.data);
        }
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentLp.topMargin = margin;
        root.addView(content, contentLp);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.setMarginStart(margin);
        bodyLp.setMarginEnd(margin);
        content.addView(body, bodyLp);

        if (mServiceIcon != null) {
            ImageView icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageDrawable(mServiceIcon);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dimen(res, "autofill_save_icon_max_height", 56));
            iconLp.gravity = Gravity.CENTER;
            body.addView(icon, iconLp);
        }

        TextView title = new TextView(context);
        int titleStyle = PrivateRes.id(res, "style", "AutofillSaveUiTitle");
        if (titleStyle != 0) {
            title.setTextAppearance(titleStyle);
        }
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(res, 24));
        title.setText(mTitleText);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(res, 16);
        body.addView(title, titleLp);

        CharSequence description = info.getDescription();
        if (description != null && description.length() > 0) {
            TextView subtitle = new TextView(context);
            subtitle.setText(description);
            subtitle.setPadding(0, 0, 0, dp(res, 16));
            body.addView(subtitle, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(res, 8);
        barLp.bottomMargin = dp(res, 8);
        barLp.setMarginStart(margin);
        barLp.setMarginEnd(margin);
        content.addView(bar, barLp);

        Button no = new Button(context, null, android.R.attr.borderlessButtonStyle);
        no.setText(string(res, switch (info.getNegativeActionStyle()) {
            case SaveInfo.NEGATIVE_BUTTON_STYLE_REJECT -> "autofill_save_notnow";
            case SaveInfo.NEGATIVE_BUTTON_STYLE_NEVER -> "autofill_save_never";
            default -> "autofill_save_no";
        }));
        // Once the button's ripple has ended: an overlay closed while a ripple animates in it
        // stays on screen.
        no.setOnClickListener(v -> v.postDelayed(() -> answer(false), RIPPLE_END_MS));
        bar.addView(no, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(res, 40)));
        View space = new View(context);
        bar.addView(space, new LinearLayout.LayoutParams(0, 0, 1f));
        Button yes = new Button(context);
        yes.setText(string(res, info.getPositiveActionStyle()
                == SaveInfo.POSITIVE_BUTTON_STYLE_CONTINUE ? "autofill_continue_yes"
                : "autofill_save_yes"));
        yes.setOnClickListener(v -> v.postDelayed(() -> answer(true), RIPPLE_END_MS));
        bar.addView(yes, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(res, 40)));
    }

    /**
     * AOSP SaveUi's title: the save info's data types (none or more than 3: none named), the
     * service's label in bold as framework-res's string marks it.
     */
    private static CharSequence titleText(Resources res, int type, String label) {
        ArrayList<String> types = new ArrayList<>(3);
        addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_PASSWORD, "autofill_save_type_password");
        addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_ADDRESS, "autofill_save_type_address");
        // AOSP: a credit card's subtypes name it once.
        if ((type & SaveInfo.SAVE_DATA_TYPE_DEBIT_CARD) != 0) {
            addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_DEBIT_CARD,
                    "autofill_save_type_debit_card");
        } else if ((type & SaveInfo.SAVE_DATA_TYPE_PAYMENT_CARD) != 0) {
            addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_PAYMENT_CARD,
                    "autofill_save_type_payment_card");
        } else if ((type & SaveInfo.SAVE_DATA_TYPE_CREDIT_CARD) != 0) {
            addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_CREDIT_CARD,
                    "autofill_save_type_credit_card");
        } else {
            addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_GENERIC_CARD,
                    "autofill_save_type_generic_card");
        }
        addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_USERNAME, "autofill_save_type_username");
        addType(res, types, type, SaveInfo.SAVE_DATA_TYPE_EMAIL_ADDRESS,
                "autofill_save_type_email_address");
        String text = switch (types.size()) {
            case 1 -> format(res, "autofill_save_title_with_type", types.get(0), label);
            case 2 -> format(res, "autofill_save_title_with_2types", types.get(0), types.get(1),
                    label);
            case 3 -> format(res, "autofill_save_title_with_3types", types.get(0), types.get(1),
                    types.get(2), label);
            default -> format(res, "autofill_save_title", label);
        };
        android.text.SpannableString out = new android.text.SpannableString(text);
        int at = text.lastIndexOf(label);
        if (at >= 0) {
            out.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at,
                    at + label.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    private static void addType(Resources res, ArrayList<String> out, int type, int flag,
            String name) {
        if ((type & flag) != 0) {
            out.add(string(res, name));
        }
    }

    private static String format(Resources res, String name, Object... args) {
        int id = PrivateRes.id(res, "string", name);
        return id != 0 ? res.getString(id, args) : name;
    }

    private static String string(Resources res, String name) {
        int id = PrivateRes.id(res, "string", name);
        return id != 0 ? res.getString(id) : name;
    }

    private static int dimen(Resources res, String name, int fallbackDp) {
        int id = PrivateRes.id(res, "dimen", name);
        return id != 0 ? res.getDimensionPixelSize(id) : dp(res, fallbackDp);
    }

    private static int dp(Resources res, int dp) {
        return Math.round(dp * res.getDisplayMetrics().density);
    }

    private void answer(boolean save) {
        if (mAnswered) {
            return;
        }
        if (SystemClock.uptimeMillis() - mShownAt < FillWindow.ARM_DELAY_MS) {
            Log.i(TAG, "Ignoring an answer right after the save prompt showed");
            return;
        }
        mAnswered = true;
        hide();
        Log.i(TAG, save ? "Saving" : "Not saving");
        if (save) {
            mCallback.onSave();
        } else {
            mCallback.onCancel();
        }
    }

    void show() {
        if (mShown) {
            return;
        }
        mShown = true;
        mShownAt = SystemClock.uptimeMillis();
        WindowManager.LayoutParams lp = params();
        WindowManagerGlobal.getInstance().addView(mRoot, lp, null);
        if (mParent != null) {
            // Modal, as Droiduin's other prompts over an app's window.
            WindowManagerGlobal.getInstance().setForeignParent(mRoot, mParent, true);
        }
        Log.i(TAG, "Showing the save prompt in " + lp.width + "x" + lp.height + " px: " + mTitle);
    }

    /** The sheet at the display's new density, resized to fit. */
    private void rebuild() {
        if (!mShown) {
            return;
        }
        build();
        WindowManager.LayoutParams lp = params();
        WindowManagerGlobal.getInstance().updateViewLayout(mRoot, lp);
        Log.i(TAG, "Showing the save prompt in " + lp.width + "x" + lp.height + " px: " + mTitle);
    }

    /** The window's attributes: an overlay window opens at its measured size. */
    private WindowManager.LayoutParams params() {
        Resources res = mRoot.getResources();
        int width = Math.min(dimen(res, "autofill_dialog_max_width", 640), dp(res, 400));
        mRoot.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(res.getDisplayMetrics().heightPixels,
                        View.MeasureSpec.AT_MOST));
        // Measured again in the window, which opens once its root measures.
        mRoot.requestLayout();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width,
                mRoot.getMeasuredHeight(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0,
                PixelFormat.TRANSLUCENT);
        lp.setTitle(mTitle);
        return lp;
    }

    void hide() {
        if (mShown) {
            mShown = false;
            WindowManagerGlobal.getInstance().removeView(mRoot, true);
        }
    }

    /** The window was closed without an answer (the session went). */
    boolean answered() {
        return mAnswered;
    }
}
