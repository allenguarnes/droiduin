/*
 * Copyright (C) 2006 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/appwidget/AppWidgetProviderInfo.java @ android-15.0.0_r36

package android.appwidget;

/**
 * A widget provider's description. No widgets are hosted (see {@link AppWidgetManager}), so
 * the framework never makes these; apps may. Parceling and drawable loading are not done.
 */
public class AppWidgetProviderInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.appwidget.AppWidgetProviderInfo> CREATOR = null;
    public static final int RESIZE_BOTH = 3;
    public static final int RESIZE_HORIZONTAL = 1;
    public static final int RESIZE_NONE = 0;
    public static final int RESIZE_VERTICAL = 2;
    public static final int WIDGET_CATEGORY_HOME_SCREEN = 1;
    public static final int WIDGET_CATEGORY_KEYGUARD = 2;
    public static final int WIDGET_CATEGORY_NOT_KEYGUARD = 8;
    public static final int WIDGET_CATEGORY_SEARCHBOX = 4;
    public static final int WIDGET_FEATURE_CONFIGURATION_OPTIONAL = 4;
    public static final int WIDGET_FEATURE_HIDE_FROM_PICKER = 2;
    public static final int WIDGET_FEATURE_RECONFIGURABLE = 1;
    public int autoAdvanceViewId;
    public android.content.ComponentName configure;
    public int descriptionRes;
    public int generatedPreviewCategories;
    public int icon;
    public int initialKeyguardLayout;
    public int initialLayout;
    @Deprecated public String label;
    public int maxResizeHeight;
    public int maxResizeWidth;
    public int minHeight;
    public int minResizeHeight;
    public int minResizeWidth;
    public int minWidth;
    public int previewImage;
    public int previewLayout;
    public android.content.ComponentName provider;
    public int resizeMode;
    public int targetCellHeight;
    public int targetCellWidth;
    public int updatePeriodMillis;
    public int widgetCategory;
    public int widgetFeatures;
    /** AOSP's hidden receiver entry of the provider; null for an app-made info. */
    android.content.pm.ActivityInfo providerInfo;
    public AppWidgetProviderInfo() {
    }
    public AppWidgetProviderInfo(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetProviderInfo#<init>(android.os.Parcel)");
    }
    /** AOSP: a field copy; the component names are copied, the receiver entry shared. */
    @SuppressWarnings("deprecation")
    public android.appwidget.AppWidgetProviderInfo clone() {
        AppWidgetProviderInfo that = new AppWidgetProviderInfo();
        that.provider = this.provider == null ? null : this.provider.clone();
        that.minWidth = this.minWidth;
        that.minHeight = this.minHeight;
        that.minResizeWidth = this.minResizeWidth;
        that.minResizeHeight = this.minResizeHeight;
        that.maxResizeWidth = this.maxResizeWidth;
        that.maxResizeHeight = this.maxResizeHeight;
        that.targetCellWidth = this.targetCellWidth;
        that.targetCellHeight = this.targetCellHeight;
        that.updatePeriodMillis = this.updatePeriodMillis;
        that.initialLayout = this.initialLayout;
        that.initialKeyguardLayout = this.initialKeyguardLayout;
        that.configure = this.configure == null ? null : this.configure.clone();
        that.label = this.label;
        that.icon = this.icon;
        that.previewImage = this.previewImage;
        that.previewLayout = this.previewLayout;
        that.autoAdvanceViewId = this.autoAdvanceViewId;
        that.resizeMode = this.resizeMode;
        that.widgetCategory = this.widgetCategory;
        that.providerInfo = this.providerInfo;
        that.widgetFeatures = this.widgetFeatures;
        that.descriptionRes = this.descriptionRes;
        that.generatedPreviewCategories = this.generatedPreviewCategories;
        return that;
    }
    public int describeContents() {
        return 0;
    }
    public android.content.pm.ActivityInfo getActivityInfo() {
        return providerInfo;
    }
    /** The one user. */
    public final android.os.UserHandle getProfile() {
        return android.os.Process.myUserHandle();
    }
    public final CharSequence loadDescription(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetProviderInfo#loadDescription(android.content.Context)");
    }
    public final android.graphics.drawable.Drawable loadIcon(android.content.Context p0, int p1) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetProviderInfo#loadIcon(android.content.Context,int)");
    }
    public final String loadLabel(android.content.pm.PackageManager packageManager) {
        CharSequence label = providerInfo.loadLabel(packageManager);
        return label != null ? label.toString().trim() : null;
    }
    public final android.graphics.drawable.Drawable loadPreviewImage(android.content.Context p0, int p1) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetProviderInfo#loadPreviewImage(android.content.Context,int)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetProviderInfo#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public String toString() {
        return "AppWidgetProviderInfo(" + getProfile() + '/' + provider + ')';
    }
}
