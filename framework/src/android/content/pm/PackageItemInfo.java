/*
 * Copyright (C) 2007 The Android Open Source Project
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

package android.content.pm;

/**
 * Base of package component descriptions. Labels and icons load through the PackageManager
 * as AOSP's do: a component falls back to its application's label and icon.
 */
public class PackageItemInfo {
    public int banner;
    public int icon;
    public boolean isArchived;
    public int labelRes;
    public int logo;
    public android.os.Bundle metaData;
    public String name;
    public CharSequence nonLocalizedLabel;
    public String packageName;
    public PackageItemInfo() {
    }
    public PackageItemInfo(android.content.pm.PackageItemInfo p0) {
        name = p0.name;
        nonLocalizedLabel = p0.nonLocalizedLabel;
        labelRes = p0.labelRes;
        icon = p0.icon;
        banner = p0.banner;
        logo = p0.logo;
        metaData = p0.metaData;
        packageName = p0.packageName;
        isArchived = p0.isArchived;
    }
    protected PackageItemInfo(android.os.Parcel p0) {
        readItem(p0);
    }

    /** Reads what {@link #writeToParcel} wrote (AOSP's field order). */
    void readItem(android.os.Parcel in) {
        name = in.readString();
        packageName = in.readString();
        labelRes = in.readInt();
        nonLocalizedLabel = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
        icon = in.readInt();
        logo = in.readInt();
        metaData = in.readBundle();
        banner = in.readInt();
        isArchived = in.readInt() != 0;
    }
    protected void dumpBack(android.util.Printer pw, String prefix) {
        // no back here
    }
    // Derived from AOSP frameworks/base/core/java/android/content/pm/PackageItemInfo.java @ android-15.0.0_r36
    protected void dumpFront(android.util.Printer pw, String prefix) {
        if (name != null) {
            pw.println(prefix + "name=" + name);
        }
        pw.println(prefix + "packageName=" + packageName);
        if (labelRes != 0 || nonLocalizedLabel != null || icon != 0 || banner != 0) {
            pw.println(prefix + "labelRes=0x" + Integer.toHexString(labelRes)
                    + " nonLocalizedLabel=" + nonLocalizedLabel
                    + " icon=0x" + Integer.toHexString(icon)
                    + " banner=0x" + Integer.toHexString(banner));
        }
    }
    public android.graphics.drawable.Drawable loadBanner(android.content.pm.PackageManager p0) {
        return drawable(p0, this instanceof ComponentInfo c ? c.getBannerResource() : banner);
    }
    /** No work profiles, so no badge: the unbadged icon. */
    public android.graphics.drawable.Drawable loadIcon(android.content.pm.PackageManager p0) {
        return loadUnbadgedIcon(p0);
    }
    /**
     * AOSP {@code loadUnsafeLabel} (with ComponentInfo's application fallback): the label,
     * else the application's, else the name, else the package name.
     */
    public CharSequence loadLabel(android.content.pm.PackageManager p0) {
        if (nonLocalizedLabel != null) {
            return nonLocalizedLabel;
        }
        final ApplicationInfo app = this instanceof ComponentInfo c ? c.applicationInfo : null;
        if (labelRes != 0) {
            final CharSequence label = p0.getText(packageName, labelRes, owner());
            if (label != null) {
                return app != null ? label : label.toString().trim();
            }
        }
        if (app != null) {
            if (app.nonLocalizedLabel != null) {
                return app.nonLocalizedLabel;
            }
            if (app.labelRes != 0) {
                final CharSequence label = p0.getText(packageName, app.labelRes, app);
                if (label != null) {
                    return label;
                }
            }
        }
        return name != null ? name : packageName;
    }
    public android.graphics.drawable.Drawable loadLogo(android.content.pm.PackageManager p0) {
        return drawable(p0, this instanceof ComponentInfo c ? c.getLogoResource() : logo);
    }
    public android.graphics.drawable.Drawable loadUnbadgedIcon(android.content.pm.PackageManager p0) {
        final android.graphics.drawable.Drawable d =
                drawable(p0, this instanceof ComponentInfo c ? c.getIconResource() : icon);
        return d != null ? d : p0.getDefaultActivityIcon();
    }

    /** The drawable {@code resid} of this package; null for 0 or a missing one. */
    private android.graphics.drawable.Drawable drawable(PackageManager pm, int resid) {
        return resid != 0 ? pm.getDrawable(packageName, resid, owner()) : null;
    }

    /** The application this item belongs to (AOSP {@code getApplicationInfo}), or null. */
    private ApplicationInfo owner() {
        return this instanceof ComponentInfo c ? c.applicationInfo
                : this instanceof ApplicationInfo a ? a : null;
    }
    public android.content.res.XmlResourceParser loadXmlMetaData(android.content.pm.PackageManager p0, String p1) {
        // AOSP: the XML resource a <meta-data android:resource> names.
        if (metaData == null) {
            return null;
        }
        int resid = metaData.getInt(p1);
        return resid != 0 ? p0.getXml(packageName, resid, null) : null;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(name);
        p0.writeString(packageName);
        p0.writeInt(labelRes);
        android.text.TextUtils.writeToParcel(nonLocalizedLabel, p0, p1);
        p0.writeInt(icon);
        p0.writeInt(logo);
        p0.writeBundle(metaData);
        p0.writeInt(banner);
        p0.writeInt(isArchived ? 1 : 0);
    }
    public static class DisplayNameComparator implements java.util.Comparator<android.content.pm.PackageItemInfo> {
        public DisplayNameComparator(android.content.pm.PackageManager p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo.DisplayNameComparator#<init>(android.content.pm.PackageManager)");
        }
        public final int compare(android.content.pm.PackageItemInfo p0, android.content.pm.PackageItemInfo p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo.DisplayNameComparator#compare(android.content.pm.PackageItemInfo,android.content.pm.PackageItemInfo)");
        }
    }
}
