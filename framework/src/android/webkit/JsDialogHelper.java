/*
 * Copyright (C) 2013 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/webkit/JsDialogHelper.java @ android-15.0.0_r36

package android.webkit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.util.Log;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.MalformedURLException;
import java.net.URL;

/**
 * Hands a page's JavaScript dialog to the {@link WebChromeClient}, and shows the default
 * dialog when the client does not handle it. The texts are AOSP's (English); the prompt's
 * layout is built here instead of inflated from the system's {@code js_prompt}.
 */
final class JsDialogHelper {
    private static final String TAG = "JsDialogHelper";

    // Dialog types
    static final int ALERT = 1;
    static final int CONFIRM = 2;
    static final int PROMPT = 3;
    static final int UNLOAD = 4;

    private final String mDefaultValue;
    private final JsPromptResult mResult;
    private final String mMessage;
    private final int mType;
    private final String mUrl;

    JsDialogHelper(JsPromptResult result, int type, String defaultValue, String message,
            String url) {
        mResult = result;
        mDefaultValue = defaultValue;
        mMessage = message;
        mType = type;
        mUrl = url;
    }

    boolean invokeCallback(WebChromeClient client, WebView webView) {
        switch (mType) {
            case ALERT:
                return client.onJsAlert(webView, mUrl, mMessage, mResult);
            case CONFIRM:
                return client.onJsConfirm(webView, mUrl, mMessage, mResult);
            case UNLOAD:
                return client.onJsBeforeUnload(webView, mUrl, mMessage, mResult);
            case PROMPT:
                return client.onJsPrompt(webView, mUrl, mMessage, mDefaultValue, mResult);
            default:
                throw new IllegalArgumentException("Unexpected type: " + mType);
        }
    }

    void showDialog(Context context) {
        if (!canShowAlertDialog(context)) {
            Log.w(TAG, "Cannot create a dialog, the WebView context is not an Activity");
            mResult.cancel();
            return;
        }

        String title, displayMessage;
        String positiveText, negativeText;
        if (mType == UNLOAD) {
            title = "Confirm Navigation";
            displayMessage = mMessage
                    + "\n\nAre you sure you want to navigate away from this page?";
            positiveText = "Leave this Page";
            negativeText = "Stay on this Page";
        } else {
            title = getJsDialogTitle();
            displayMessage = mMessage;
            positiveText = context.getString(android.R.string.ok);
            negativeText = context.getString(android.R.string.cancel);
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);
        builder.setOnCancelListener(new CancelListener());
        if (mType != PROMPT) {
            builder.setMessage(displayMessage);
            builder.setPositiveButton(positiveText, new PositiveListener(null));
        } else {
            LinearLayout view = new LinearLayout(context);
            view.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(16 * context.getResources().getDisplayMetrics().density);
            view.setPadding(pad, pad / 2, pad, 0);
            TextView message = new TextView(context);
            message.setText(mMessage);
            EditText edit = new EditText(context);
            edit.setSingleLine(true);
            edit.setText(mDefaultValue);
            view.addView(message);
            view.addView(edit);
            builder.setPositiveButton(positiveText, new PositiveListener(edit));
            builder.setView(view);
        }
        if (mType != ALERT) {
            builder.setNegativeButton(negativeText, new CancelListener());
        }
        builder.show();
    }

    private class CancelListener implements DialogInterface.OnCancelListener,
            DialogInterface.OnClickListener {
        @Override
        public void onCancel(DialogInterface dialog) {
            mResult.cancel();
        }
        @Override
        public void onClick(DialogInterface dialog, int which) {
            mResult.cancel();
        }
    }

    private class PositiveListener implements DialogInterface.OnClickListener {
        private final EditText mEdit;

        PositiveListener(EditText edit) {
            mEdit = edit;
        }

        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (mEdit == null) {
                mResult.confirm();
            } else {
                mResult.confirm(mEdit.getText().toString());
            }
        }
    }

    private String getJsDialogTitle() {
        String title = mUrl;
        if (URLUtil.isDataUrl(mUrl)) {
            // For data: urls, we just display 'JavaScript' similar to Chrome.
            title = "JavaScript";
        } else {
            try {
                URL alertUrl = new URL(mUrl);
                // For example: "The page at 'http://www.mit.edu' says:"
                title = "The page at \"" + alertUrl.getProtocol() + "://" + alertUrl.getHost()
                        + "\" says:";
            } catch (MalformedURLException ex) {
                // do nothing. just use the url as the title
            }
        }
        return title;
    }

    private static boolean canShowAlertDialog(Context context) {
        // We can only display the alert dialog if mContext is
        // an Activity context.
        return context instanceof Activity;
    }
}
