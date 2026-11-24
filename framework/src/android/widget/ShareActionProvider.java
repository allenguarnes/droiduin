/*
 * Copyright (C) 2011 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/widget/ShareActionProvider.java @ android-15.0.0_r36
package android.widget;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.view.ActionProvider;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MenuItem.OnMenuItemClickListener;
import android.view.SubMenu;
import android.view.View;

import java.util.List;

/**
 * A share action: its menu item opens a sub-menu of the activities that handle the share
 * intent (the first four, then "See all"), and choosing one starts it with the intent. Unlike
 * AOSP there is no inline chooser button ({@link #onCreateActionView} is null, so the item
 * shows its own title and icon) and no history: targets are not ranked by past choices, and
 * the history file name is only kept.
 */
public class ShareActionProvider extends ActionProvider {
    public interface OnShareTargetSelectedListener {
        public boolean onShareTargetSelected(ShareActionProvider source, Intent intent);
    }

    private static final int DEFAULT_INITIAL_ACTIVITY_COUNT = 4;

    public static final String DEFAULT_SHARE_HISTORY_FILE_NAME = "share_history.xml";

    private final int mMaxShownActivityCount = DEFAULT_INITIAL_ACTIVITY_COUNT;
    private final OnMenuItemClickListener mOnMenuItemClickListener = this::onTargetClick;
    private final Context mContext;
    // ponytail: kept only; ranking targets by this history would need ActivityChooserModel.
    private String mShareHistoryFileName = DEFAULT_SHARE_HISTORY_FILE_NAME;
    private OnShareTargetSelectedListener mOnShareTargetSelectedListener;
    private Intent mShareIntent;
    /** The targets the sub-menu was last filled with, by item id. */
    private List<ResolveInfo> mTargets = List.of();

    public ShareActionProvider(Context context) {
        super(context);
        mContext = context;
    }

    public void setOnShareTargetSelectedListener(OnShareTargetSelectedListener listener) {
        mOnShareTargetSelectedListener = listener;
    }

    @Override
    public View onCreateActionView() {
        return null;
    }

    @Override
    public boolean hasSubMenu() {
        return true;
    }

    @Override
    public void onPrepareSubMenu(SubMenu subMenu) {
        // Clear since the order of items may change.
        subMenu.clear();
        PackageManager packageManager = mContext.getPackageManager();
        mTargets = mShareIntent == null ? List.of()
                : packageManager.queryIntentActivities(mShareIntent, 0);
        final int expandedActivityCount = mTargets.size();
        final int collapsedActivityCount = Math.min(expandedActivityCount, mMaxShownActivityCount);
        for (int i = 0; i < collapsedActivityCount; i++) {
            ResolveInfo activity = mTargets.get(i);
            subMenu.add(0, i, i, activity.loadLabel(packageManager))
                .setIcon(activity.loadIcon(packageManager))
                .setOnMenuItemClickListener(mOnMenuItemClickListener);
        }
        if (collapsedActivityCount < expandedActivityCount) {
            // Add a sub-menu for showing all activities as a list item.
            SubMenu expandedSubMenu = subMenu.addSubMenu(Menu.NONE, collapsedActivityCount,
                    collapsedActivityCount, mContext.getString(droiduin.view.PrivateRes.id(
                            "string", "activity_chooser_view_see_all")));
            for (int i = 0; i < expandedActivityCount; i++) {
                ResolveInfo activity = mTargets.get(i);
                expandedSubMenu.add(0, i, i, activity.loadLabel(packageManager))
                    .setIcon(activity.loadIcon(packageManager))
                    .setOnMenuItemClickListener(mOnMenuItemClickListener);
            }
        }
    }

    public void setShareHistoryFileName(String shareHistoryFile) {
        mShareHistoryFileName = shareHistoryFile;
    }

    public void setShareIntent(Intent shareIntent) {
        if (shareIntent != null) {
            final String action = shareIntent.getAction();
            if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                        | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            }
        }
        mShareIntent = shareIntent;
    }

    /** As AOSP's ActivityChooserModel.chooseActivity, then the start. */
    private boolean onTargetClick(MenuItem item) {
        final int index = item.getItemId();
        if (mShareIntent == null || index < 0 || index >= mTargets.size()) {
            return true;
        }
        ResolveInfo target = mTargets.get(index);
        Intent launchIntent = new Intent(mShareIntent);
        launchIntent.setComponent(new ComponentName(target.activityInfo.packageName,
                target.activityInfo.name));
        if (mOnShareTargetSelectedListener != null) {
            // The policy AOSP installs: tell the listener, then launch anyway.
            mOnShareTargetSelectedListener.onShareTargetSelected(this, new Intent(launchIntent));
        }
        mContext.startActivity(launchIntent);
        return true;
    }
}
