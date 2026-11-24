package android.view.textclassifier;

/** Where text classification requests come from: package, widget type and version. */
public final class TextClassificationContext implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.textclassifier.TextClassificationContext> CREATOR = null;

    private final String mPackageName;
    private final String mWidgetType;
    private final String mWidgetVersion;

    TextClassificationContext() {
        this("", TextClassifier.WIDGET_TYPE_UNKNOWN, null);
    }

    private TextClassificationContext(String packageName, String widgetType, String widgetVersion) {
        mPackageName = java.util.Objects.requireNonNull(packageName);
        mWidgetType = java.util.Objects.requireNonNull(widgetType);
        mWidgetVersion = widgetVersion;
    }

    public int describeContents() {
        return 0;
    }
    public String getPackageName() {
        return mPackageName;
    }
    public String getWidgetType() {
        return mWidgetType;
    }
    public String getWidgetVersion() {
        return mWidgetVersion;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.textclassifier.TextClassificationContext#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "TextClassificationContext{"
                + "packageName=%s, widgetType=%s, widgetVersion=%s}",
                mPackageName, mWidgetType, mWidgetVersion);
    }

    public static final class Builder {
        private final String mPackageName;
        private final String mWidgetType;
        private String mWidgetVersion;

        public Builder(String p0, String p1) {
            mPackageName = java.util.Objects.requireNonNull(p0);
            mWidgetType = java.util.Objects.requireNonNull(p1);
        }
        public android.view.textclassifier.TextClassificationContext build() {
            return new TextClassificationContext(mPackageName, mWidgetType, mWidgetVersion);
        }
        public android.view.textclassifier.TextClassificationContext.Builder setWidgetVersion(String p0) {
            mWidgetVersion = p0;
            return this;
        }
    }
}
