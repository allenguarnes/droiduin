/*
 * Copyright (C) 2010 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/app/DialogFragment.java @ android-15.0.0_r36

package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;

/**
 * A fragment that shows a {@link Dialog}: added without a container, its view (if any) becomes
 * the dialog's content, the dialog shows while the fragment is started and is dismissed with
 * its view. There is no back stack or saved state here, so {@link #show(FragmentTransaction,
 * String)} returns the commit's id and dismissing always removes the fragment.
 */
@Deprecated
public class DialogFragment extends Fragment
        implements DialogInterface.OnCancelListener, DialogInterface.OnDismissListener {
    @Deprecated public static final int STYLE_NORMAL = 0;
    @Deprecated public static final int STYLE_NO_TITLE = 1;
    @Deprecated public static final int STYLE_NO_FRAME = 2;
    @Deprecated public static final int STYLE_NO_INPUT = 3;

    private int mStyle = STYLE_NORMAL;
    private int mTheme = 0;
    private boolean mCancelable = true;
    private boolean mShowsDialog = true;
    private int mBackStackId = -1;
    private Dialog mDialog;
    private boolean mViewDestroyed;
    private boolean mDismissed;
    private boolean mShownByMe;

    @Deprecated
    public DialogFragment() {
    }

    @Deprecated
    public void setStyle(int style, int theme) {
        mStyle = style;
        if (mStyle == STYLE_NO_FRAME || mStyle == STYLE_NO_INPUT) {
            mTheme = android.content.res.Resources.getSystem().getIdentifier(
                    "Theme.DeviceDefault.Dialog.NoFrame", "style", "android");
        }
        if (theme != 0) {
            mTheme = theme;
        }
    }

    @Deprecated
    public void show(FragmentManager manager, String tag) {
        mDismissed = false;
        mShownByMe = true;
        FragmentTransaction ft = manager.beginTransaction();
        ft.add(this, tag);
        ft.commit();
    }

    @Deprecated
    public int show(FragmentTransaction transaction, String tag) {
        mDismissed = false;
        mShownByMe = true;
        transaction.add(this, tag);
        mViewDestroyed = false;
        mBackStackId = transaction.commit();
        return mBackStackId;
    }

    @Deprecated
    public void dismiss() {
        dismissInternal();
    }

    @Deprecated
    public void dismissAllowingStateLoss() {
        dismissInternal();
    }

    private void dismissInternal() {
        if (mDismissed) {
            return;
        }
        mDismissed = true;
        mShownByMe = false;
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
        mViewDestroyed = true;
        FragmentManager fm = getFragmentManager();
        if (fm != null) {
            fm.beginTransaction().remove(this).commitAllowingStateLoss();
        }
    }

    @Deprecated
    public Dialog getDialog() {
        return mDialog;
    }

    @Deprecated
    public int getTheme() {
        return mTheme;
    }

    @Deprecated
    public void setCancelable(boolean cancelable) {
        mCancelable = cancelable;
        if (mDialog != null) mDialog.setCancelable(cancelable);
    }

    @Deprecated
    public boolean isCancelable() {
        return mCancelable;
    }

    @Deprecated
    public void setShowsDialog(boolean showsDialog) {
        mShowsDialog = showsDialog;
    }

    @Deprecated
    public boolean getShowsDialog() {
        return mShowsDialog;
    }

    @Override
    @Deprecated
    public void onAttach(Context context) {
        super.onAttach(context);
        if (!mShownByMe) {
            mDismissed = false;
        }
    }

    @Override
    @Deprecated
    public void onDetach() {
        super.onDetach();
        if (!mShownByMe && !mDismissed) {
            mDismissed = true;
        }
    }

    @Override
    @Deprecated
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mShowsDialog = getId() == 0;
    }

    @Override
    @Deprecated
    public LayoutInflater onGetLayoutInflater(Bundle savedInstanceState) {
        if (!mShowsDialog) {
            return super.onGetLayoutInflater(savedInstanceState);
        }
        mDialog = onCreateDialog(savedInstanceState);
        switch (mStyle) {
            case STYLE_NO_INPUT:
                mDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
                // fall through
            case STYLE_NO_FRAME:
            case STYLE_NO_TITLE:
                mDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        }
        Context context = mDialog != null ? mDialog.getContext() : getActivity();
        return (LayoutInflater) context.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
    }

    @Deprecated
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        return new Dialog(getActivity(), getTheme());
    }

    @Deprecated
    public void onCancel(DialogInterface dialog) {
    }

    @Deprecated
    public void onDismiss(DialogInterface dialog) {
        if (!mViewDestroyed) {
            // The user dismissed the dialog: take the fragment down with it.
            dismissInternal();
        }
    }

    @Override
    @Deprecated
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        if (!mShowsDialog) {
            return;
        }
        View view = getView();
        if (view != null) {
            if (view.getParent() != null) {
                throw new IllegalStateException(
                        "DialogFragment can not be attached to a container view");
            }
            mDialog.setContentView(view);
        }
        Activity activity = getActivity();
        if (activity != null) {
            mDialog.setOwnerActivity(activity);
        }
        mDialog.setCancelable(mCancelable);
        if (!mDialog.takeCancelAndDismissListeners("DialogFragment", this, this)) {
            throw new IllegalStateException(
                    "You can not set Dialog's OnCancelListener or OnDismissListener");
        }
    }

    @Override
    @Deprecated
    public void onStart() {
        super.onStart();
        if (mDialog != null) {
            mViewDestroyed = false;
            mDialog.show();
        }
    }

    @Override
    @Deprecated
    public void onStop() {
        super.onStop();
        if (mDialog != null) {
            mDialog.hide();
        }
    }

    @Override
    @Deprecated
    public void onDestroyView() {
        super.onDestroyView();
        if (mDialog != null) {
            // The fragment's view is going: dismiss the dialog without onDismiss taking the
            // fragment down again.
            mViewDestroyed = true;
            mDialog.dismiss();
            mDialog = null;
        }
    }
}
