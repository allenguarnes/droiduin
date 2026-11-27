package android.view.inputmethod;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Parcel;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.util.ArrayList;
import java.util.List;

/**
 * An input method's service and what its {@code android.view.im} meta-data declares: its
 * settings activity, whether it is the default, and its subtypes. The system's input method
 * (the desktop's, {@link droiduin.app.HostInputMethod}) is made with
 * {@link #InputMethodInfo(ResolveInfo, String, List)}; {@link #InputMethodInfo(Context,
 * ResolveInfo)} reads an app's {@code <input-method>} XML as AOSP does. There is no stylus
 * handwriting: no input method supports it.
 */
public final class InputMethodInfo implements android.os.Parcelable {
    public static final String ACTION_IME_LANGUAGE_SETTINGS = "android.view.inputmethod.action.IME_LANGUAGE_SETTINGS";
    public static final String ACTION_STYLUS_HANDWRITING_SETTINGS = "android.view.inputmethod.action.STYLUS_HANDWRITING_SETTINGS";
    /** The meta-data naming an input method's XML (AOSP {@code InputMethod.SERVICE_META_DATA}). */
    private static final String SERVICE_META_DATA = "android.view.im";
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    public static final android.os.Parcelable.Creator<android.view.inputmethod.InputMethodInfo> CREATOR =
            new android.os.Parcelable.Creator<InputMethodInfo>() {
                @Override
                public InputMethodInfo createFromParcel(Parcel source) {
                    return new InputMethodInfo(source);
                }

                @Override
                public InputMethodInfo[] newArray(int size) {
                    return new InputMethodInfo[size];
                }
            };

    private final String mId;
    private final ResolveInfo mService;
    private final String mSettingsActivityName;
    private final String mLanguageSettingsActivityName;
    private final int mIsDefaultResId;
    private final boolean mSupportsSwitchingToNextInputMethod;
    private final boolean mSuppressesSpellChecker;
    private final boolean mShowInInputMethodPicker;
    private final int mConfigChanges;
    private final List<InputMethodSubtype> mSubtypes;

    /**
     * The input method of {@code service}, as its {@code android.view.im} meta-data declares
     * it (AOSP).
     */
    public InputMethodInfo(android.content.Context p0, android.content.pm.ResolveInfo p1) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        ServiceInfo si = p1.serviceInfo;
        mService = p1;
        mId = new ComponentName(si.packageName, si.name).flattenToShortString();
        PackageManager pm = p0.getPackageManager();
        String settings = null;
        String languageSettings = null;
        int isDefaultResId = 0;
        boolean switching = false;
        boolean suppressesSpellChecker = false;
        boolean showInPicker = true;
        int configChanges = 0;
        List<InputMethodSubtype> subtypes = new ArrayList<>();
        try (android.content.res.XmlResourceParser parser =
                si.loadXmlMetaData(pm, SERVICE_META_DATA)) {
            if (parser == null) {
                throw new XmlPullParserException("No " + SERVICE_META_DATA + " meta-data");
            }
            int type;
            while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
                    && type != XmlPullParser.START_TAG) {
                // the root element
            }
            if (!"input-method".equals(parser.getName())) {
                throw new XmlPullParserException(
                        "Meta-data does not start with input-method tag");
            }
            settings = parser.getAttributeValue(ANDROID_NS, "settingsActivity");
            languageSettings = parser.getAttributeValue(ANDROID_NS, "languageSettingsActivity");
            isDefaultResId = parser.getAttributeResourceValue(ANDROID_NS, "isDefault", 0);
            switching = parser.getAttributeBooleanValue(ANDROID_NS,
                    "supportsSwitchingToNextInputMethod", false);
            suppressesSpellChecker = parser.getAttributeBooleanValue(ANDROID_NS,
                    "suppressesSpellChecker", false);
            showInPicker = parser.getAttributeBooleanValue(ANDROID_NS,
                    "showInInputMethodPicker", true);
            configChanges = parser.getAttributeIntValue(ANDROID_NS, "configChanges", 0);
            int depth = parser.getDepth();
            while (((type = parser.next()) != XmlPullParser.END_TAG
                    || parser.getDepth() > depth) && type != XmlPullParser.END_DOCUMENT) {
                if (type == XmlPullParser.START_TAG && "subtype".equals(parser.getName())) {
                    subtypes.add(subtype(parser));
                }
            }
        }
        mSettingsActivityName = settings;
        mLanguageSettingsActivityName = languageSettings;
        mIsDefaultResId = isDefaultResId;
        mSupportsSwitchingToNextInputMethod = switching;
        mSuppressesSpellChecker = suppressesSpellChecker;
        mShowInInputMethodPicker = showInPicker;
        mConfigChanges = configChanges;
        mSubtypes = subtypes;
    }

    /** An input method of no subtypes (AOSP: for tests). */
    public InputMethodInfo(String p0, String p1, CharSequence p2, String p3) {
        this(service(p0, p1, p2), p3, new ArrayList<>());
    }

    /**
     * An input method made by the system: {@code service} (its ServiceInfo set), its
     * {@code settingsActivity} (or null) and its subtypes.
     */
    @droiduin.Internal
    public InputMethodInfo(ResolveInfo service, String settingsActivity,
            List<InputMethodSubtype> subtypes) {
        mService = service;
        mId = new ComponentName(service.serviceInfo.packageName, service.serviceInfo.name)
                .flattenToShortString();
        mSettingsActivityName = settingsActivity;
        mLanguageSettingsActivityName = null;
        mIsDefaultResId = 0;
        mSupportsSwitchingToNextInputMethod = false;
        mSuppressesSpellChecker = false;
        mShowInInputMethodPicker = true;
        mConfigChanges = 0;
        mSubtypes = new ArrayList<>(subtypes);
    }

    private InputMethodInfo(Parcel source) {
        String packageName = source.readString();
        String className = source.readString();
        CharSequence label = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(source);
        mService = service(packageName, className, label);
        mId = source.readString();
        mSettingsActivityName = source.readString();
        mLanguageSettingsActivityName = source.readString();
        mIsDefaultResId = source.readInt();
        mSupportsSwitchingToNextInputMethod = source.readInt() != 0;
        mSuppressesSpellChecker = source.readInt() != 0;
        mShowInInputMethodPicker = source.readInt() != 0;
        mConfigChanges = source.readInt();
        mSubtypes = source.createTypedArrayList(InputMethodSubtype.CREATOR);
    }

    /** A ResolveInfo of service {@code className} of {@code packageName}, labelled. */
    private static ResolveInfo service(String packageName, String className,
            CharSequence label) {
        ServiceInfo si = new ServiceInfo();
        si.packageName = packageName;
        si.name = className;
        si.nonLocalizedLabel = label;
        si.exported = true;
        si.enabled = true;
        si.applicationInfo = new ApplicationInfo();
        si.applicationInfo.packageName = packageName;
        si.applicationInfo.enabled = true;
        ResolveInfo ri = new ResolveInfo();
        ri.serviceInfo = si;
        ri.nonLocalizedLabel = label;
        return ri;
    }

    /** A {@code <subtype>} element (AOSP {@code InputMethodInfo}'s parser). */
    private static InputMethodSubtype subtype(XmlPullParser parser) {
        android.util.AttributeSet a = (android.util.AttributeSet) parser;
        return new InputMethodSubtype.InputMethodSubtypeBuilder()
                .setSubtypeNameResId(a.getAttributeResourceValue(ANDROID_NS, "label", 0))
                .setSubtypeIconResId(a.getAttributeResourceValue(ANDROID_NS, "icon", 0))
                .setLanguageTag(a.getAttributeValue(ANDROID_NS, "languageTag"))
                .setSubtypeLocale(a.getAttributeValue(ANDROID_NS, "imeSubtypeLocale"))
                .setSubtypeMode(a.getAttributeValue(ANDROID_NS, "imeSubtypeMode"))
                .setSubtypeExtraValue(a.getAttributeValue(ANDROID_NS, "imeSubtypeExtraValue"))
                .setIsAuxiliary(a.getAttributeBooleanValue(ANDROID_NS, "isAuxiliary", false))
                .setOverridesImplicitlyEnabledSubtype(a.getAttributeBooleanValue(ANDROID_NS,
                        "overridesImplicitlyEnabledSubtype", false))
                .setSubtypeId(a.getAttributeIntValue(ANDROID_NS, "subtypeId", 0))
                .setIsAsciiCapable(a.getAttributeBooleanValue(ANDROID_NS, "isAsciiCapable",
                        false))
                .build();
    }

    /**
     * The intent opening the language settings activity, or null when the input method
     * declares none.
     */
    public android.content.Intent createImeLanguageSettingsActivityIntent() {
        String name = mLanguageSettingsActivityName != null ? mLanguageSettingsActivityName
                : mSettingsActivityName;
        if (name == null || name.isEmpty()) {
            return null;
        }
        return new Intent(ACTION_IME_LANGUAGE_SETTINGS)
                .setComponent(new ComponentName(getPackageName(), name));
    }

    /** Null: no input method supports stylus handwriting. */
    public android.content.Intent createStylusHandwritingSettingsActivityIntent() {
        return null;
    }

    public int describeContents() {
        return 0;
    }

    public void dump(android.util.Printer p0, String p1) {
        p0.println(p1 + "mId=" + mId + " mSettingsActivityName=" + mSettingsActivityName
                + " mIsDefaultResId=0x" + Integer.toHexString(mIsDefaultResId)
                + " mSupportsSwitchingToNextInputMethod=" + mSupportsSwitchingToNextInputMethod);
        p0.println(p1 + "Service:");
        p0.println(p1 + "  " + mService);
    }

    public android.content.ComponentName getComponent() {
        return new ComponentName(mService.serviceInfo.packageName, mService.serviceInfo.name);
    }

    public int getConfigChanges() {
        return mConfigChanges;
    }

    public String getId() {
        return mId;
    }

    public int getIsDefaultResourceId() {
        return mIsDefaultResId;
    }

    public String getPackageName() {
        return mService.serviceInfo.packageName;
    }

    public android.content.pm.ServiceInfo getServiceInfo() {
        return mService.serviceInfo;
    }

    public String getServiceName() {
        return mService.serviceInfo.name;
    }

    public String getSettingsActivity() {
        return mSettingsActivityName;
    }

    public android.view.inputmethod.InputMethodSubtype getSubtypeAt(int p0) {
        return mSubtypes.get(p0);
    }

    public int getSubtypeCount() {
        return mSubtypes.size();
    }

    public android.graphics.drawable.Drawable loadIcon(android.content.pm.PackageManager p0) {
        return mService.loadIcon(p0);
    }

    public CharSequence loadLabel(android.content.pm.PackageManager p0) {
        return mService.loadLabel(p0);
    }

    public boolean shouldShowInInputMethodPicker() {
        return mShowInInputMethodPicker;
    }

    public boolean supportsConnectionlessStylusHandwriting() {
        return false;
    }

    public boolean supportsStylusHandwriting() {
        return false;
    }

    public boolean suppressesSpellChecker() {
        return mSuppressesSpellChecker;
    }

    /** Whether it offers switching to the next input method (hidden in AOSP). */
    @droiduin.Internal
    public boolean supportsSwitchingToNextInputMethod() {
        return mSupportsSwitchingToNextInputMethod;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mService.serviceInfo.packageName);
        p0.writeString(mService.serviceInfo.name);
        android.text.TextUtils.writeToParcel(mService.nonLocalizedLabel != null
                ? mService.nonLocalizedLabel : mService.serviceInfo.nonLocalizedLabel, p0, p1);
        p0.writeString(mId);
        p0.writeString(mSettingsActivityName);
        p0.writeString(mLanguageSettingsActivityName);
        p0.writeInt(mIsDefaultResId);
        p0.writeInt(mSupportsSwitchingToNextInputMethod ? 1 : 0);
        p0.writeInt(mSuppressesSpellChecker ? 1 : 0);
        p0.writeInt(mShowInInputMethodPicker ? 1 : 0);
        p0.writeInt(mConfigChanges);
        p0.writeTypedList(mSubtypes);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof InputMethodInfo other && mId.equals(other.mId);
    }

    @Override
    public int hashCode() {
        return mId.hashCode();
    }

    @Override
    public String toString() {
        return "InputMethodInfo{" + mId + ", settings: " + mSettingsActivityName + "}";
    }
}
