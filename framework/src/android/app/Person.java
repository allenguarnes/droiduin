package android.app;

/** A person in a notification (a message sender, a conversation participant): plain data. */
public final class Person implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.Person> CREATOR = null;
    Person() {
    }
    private CharSequence mName;
    private android.graphics.drawable.Icon mIcon;
    private String mUri;
    private String mKey;
    private boolean mBot;
    private boolean mImportant;
    public int describeContents() {
        return 0;
    }
    public android.graphics.drawable.Icon getIcon() {
        return mIcon;
    }
    public String getKey() {
        return mKey;
    }
    public CharSequence getName() {
        return mName;
    }
    public String getUri() {
        return mUri;
    }
    public boolean isBot() {
        return mBot;
    }
    public boolean isImportant() {
        return mImportant;
    }
    public android.app.Person.Builder toBuilder() {
        return new Builder().setName(mName).setIcon(mIcon).setUri(mUri).setKey(mKey).setBot(mBot)
                .setImportant(mImportant);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.Person#writeToParcel(android.os.Parcel,int)");
    }
    public static class Builder {
        private final Person mPerson = new Person();
        public Builder() {
        }
        public android.app.Person build() {
            Person p = new Person();
            p.mName = mPerson.mName;
            p.mIcon = mPerson.mIcon;
            p.mUri = mPerson.mUri;
            p.mKey = mPerson.mKey;
            p.mBot = mPerson.mBot;
            p.mImportant = mPerson.mImportant;
            return p;
        }
        public android.app.Person.Builder setBot(boolean p0) {
            mPerson.mBot = p0;
            return this;
        }
        public android.app.Person.Builder setIcon(android.graphics.drawable.Icon p0) {
            mPerson.mIcon = p0;
            return this;
        }
        public android.app.Person.Builder setImportant(boolean p0) {
            mPerson.mImportant = p0;
            return this;
        }
        public android.app.Person.Builder setKey(String p0) {
            mPerson.mKey = p0;
            return this;
        }
        public android.app.Person.Builder setName(CharSequence p0) {
            mPerson.mName = p0;
            return this;
        }
        public android.app.Person.Builder setUri(String p0) {
            mPerson.mUri = p0;
            return this;
        }
    }
}
