package android.content;

/**
 * Clipped data: a description and one or more items (text, HTML, an Intent or a Uri).
 * Coercing a content Uri to text reads nothing (no content providers); it yields the Uri.
 */
public class ClipData implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.ClipData> CREATOR =
            new android.os.Parcelable.Creator<ClipData>() {
                @Override
                public ClipData createFromParcel(android.os.Parcel in) {
                    ClipDescription d = ClipDescription.CREATOR.createFromParcel(in);
                    int n = in.readInt();
                    ClipData clip = null;
                    for (int i = 0; i < n; i++) {
                        CharSequence text =
                                android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
                        String html = in.readString();
                        Intent intent = in.readTypedObject(Intent.CREATOR);
                        android.net.Uri uri = in.readTypedObject(android.net.Uri.CREATOR);
                        Item item = new Item(text, html, intent, uri);
                        if (clip == null) {
                            clip = new ClipData(d, item);
                        } else {
                            clip.addItem(item);
                        }
                    }
                    return clip;
                }

                @Override
                public ClipData[] newArray(int size) {
                    return new ClipData[size];
                }
            };
    private static final String[] MIMETYPES_TEXT_PLAIN = {ClipDescription.MIMETYPE_TEXT_PLAIN};
    private static final String[] MIMETYPES_TEXT_HTML = {ClipDescription.MIMETYPE_TEXT_HTML};
    private static final String[] MIMETYPES_TEXT_URILIST = {ClipDescription.MIMETYPE_TEXT_URILIST};
    private static final String[] MIMETYPES_TEXT_INTENT = {ClipDescription.MIMETYPE_TEXT_INTENT};

    private final ClipDescription mClipDescription;
    private final java.util.ArrayList<Item> mItems = new java.util.ArrayList<>(1);

    public ClipData(CharSequence p0, String[] p1, android.content.ClipData.Item p2) {
        this(new ClipDescription(p0, p1), p2);
    }
    public ClipData(android.content.ClipDescription p0, android.content.ClipData.Item p1) {
        if (p1 == null) {
            throw new NullPointerException("item is null");
        }
        mClipDescription = p0;
        mItems.add(p1);
    }
    public ClipData(android.content.ClipData p0) {
        mClipDescription = p0.mClipDescription;
        mItems.addAll(p0.mItems);
    }
    public void addItem(android.content.ClipData.Item p0) {
        if (p0 == null) {
            throw new NullPointerException("item is null");
        }
        mItems.add(p0);
    }
    public void addItem(android.content.ContentResolver p0, android.content.ClipData.Item p1) {
        addItem(p1);
    }
    public int describeContents() {
        return 0;
    }
    public android.content.ClipDescription getDescription() {
        return mClipDescription;
    }
    public android.content.ClipData.Item getItemAt(int p0) {
        return mItems.get(p0);
    }
    public int getItemCount() {
        return mItems.size();
    }
    public static android.content.ClipData newHtmlText(CharSequence p0, CharSequence p1, String p2) {
        return new ClipData(p0, MIMETYPES_TEXT_HTML, new Item(p1, p2));
    }
    public static android.content.ClipData newIntent(CharSequence p0, android.content.Intent p1) {
        return new ClipData(p0, MIMETYPES_TEXT_INTENT, new Item(p1));
    }
    public static android.content.ClipData newPlainText(CharSequence p0, CharSequence p1) {
        return new ClipData(p0, MIMETYPES_TEXT_PLAIN, new Item(p1));
    }
    public static android.content.ClipData newRawUri(CharSequence p0, android.net.Uri p1) {
        return new ClipData(p0, MIMETYPES_TEXT_URILIST, new Item(p1));
    }
    public static android.content.ClipData newUri(android.content.ContentResolver p0, CharSequence p1, android.net.Uri p2) {
        return newRawUri(p1, p2);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        mClipDescription.writeToParcel(p0, p1);
        p0.writeInt(mItems.size());
        for (Item item : mItems) {
            android.text.TextUtils.writeToParcel(item.mText, p0, p1);
            p0.writeString(item.mHtmlText);
            p0.writeTypedObject(item.mIntent, p1);
            p0.writeTypedObject(item.mUri, p1);
        }
    }

    @Override
    public String toString() {
        return "ClipData { " + mClipDescription.getMimeTypeCount() + " types, " + mItems.size()
                + " items }";
    }

    /** One item of a clip. */
    public static class Item {
        final CharSequence mText;
        final String mHtmlText;
        final Intent mIntent;
        final android.net.Uri mUri;
        private IntentSender mIntentSender;

        public Item(CharSequence p0) {
            this(p0, null, null, null);
        }
        public Item(CharSequence p0, String p1) {
            this(p0, p1, null, null);
        }
        public Item(android.content.Intent p0) {
            this(null, null, p0, null);
        }
        public Item(android.net.Uri p0) {
            this(null, null, null, p0);
        }
        public Item(CharSequence p0, android.content.Intent p1, android.net.Uri p2) {
            this(p0, null, p1, p2);
        }
        public Item(CharSequence p0, String p1, android.content.Intent p2, android.net.Uri p3) {
            if (p1 != null && p0 == null) {
                throw new IllegalArgumentException(
                        "Plain text must be supplied if HTML text is supplied");
            }
            mText = p0;
            mHtmlText = p1;
            mIntent = p2;
            mUri = p3;
        }
        public String coerceToHtmlText(android.content.Context p0) {
            if (mHtmlText != null) {
                return mHtmlText;
            }
            CharSequence text = coerceToText(p0);
            return text != null ? android.text.TextUtils.htmlEncode(text.toString()) : null;
        }
        public CharSequence coerceToStyledText(android.content.Context p0) {
            return coerceToText(p0);
        }
        public CharSequence coerceToText(android.content.Context p0) {
            if (mText != null) {
                return mText;
            }
            if (mUri != null) {
                return mUri.toString();
            }
            if (mIntent != null) {
                return mIntent.toUri(Intent.URI_INTENT_SCHEME);
            }
            return "";
        }
        public String getHtmlText() {
            return mHtmlText;
        }
        public android.content.Intent getIntent() {
            return mIntent;
        }
        public android.content.IntentSender getIntentSender() {
            return mIntentSender;
        }
        public CharSequence getText() {
            return mText;
        }
        public android.view.textclassifier.TextLinks getTextLinks() {
            return null;
        }
        public android.net.Uri getUri() {
            return mUri;
        }

        @Override
        public String toString() {
            return "ClipData.Item { " + (mText != null ? "T:" + mText : mUri != null ? "U:" + mUri
                    : mIntent != null ? "I:" + mIntent : "NULL") + " }";
        }

        /** Builds an Item. */
        public static final class Builder {
            private CharSequence mText;
            private String mHtmlText;
            private Intent mIntent;
            private IntentSender mIntentSender;
            private android.net.Uri mUri;

            public Builder() {
            }
            public android.content.ClipData.Item build() {
                Item item = new Item(mText, mHtmlText, mIntent, mUri);
                item.mIntentSender = mIntentSender;
                return item;
            }
            public android.content.ClipData.Item.Builder setHtmlText(String p0) {
                mHtmlText = p0;
                return this;
            }
            public android.content.ClipData.Item.Builder setIntent(android.content.Intent p0) {
                mIntent = p0;
                return this;
            }
            public android.content.ClipData.Item.Builder setIntentSender(android.content.IntentSender p0) {
                mIntentSender = p0;
                return this;
            }
            public android.content.ClipData.Item.Builder setText(CharSequence p0) {
                mText = p0;
                return this;
            }
            public android.content.ClipData.Item.Builder setUri(android.net.Uri p0) {
                mUri = p0;
                return this;
            }
        }
    }
}
