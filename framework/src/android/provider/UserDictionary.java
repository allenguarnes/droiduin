package android.provider;

/**
 * User dictionary contract. The {@code user_dictionary} authority is answered by an empty,
 * read-only provider ({@code droiduin.app.SystemProviders}); added words are dropped.
 */
public class UserDictionary {
    public static final String AUTHORITY = "user_dictionary";
    public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://user_dictionary");
    public UserDictionary() {
        throw new droiduin.NotImplemented("android.provider.UserDictionary#<init>()");
    }
    public static class Words implements android.provider.BaseColumns {
        public static final String APP_ID = "appid";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/vnd.google.userword";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/vnd.google.userword";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://user_dictionary/words");
        public static final String DEFAULT_SORT_ORDER = "frequency DESC";
        public static final String FREQUENCY = "frequency";
        public static final String LOCALE = "locale";
        @Deprecated public static final int LOCALE_TYPE_ALL = 0;
        @Deprecated public static final int LOCALE_TYPE_CURRENT = 1;
        public static final String SHORTCUT = "shortcut";
        public static final String WORD = "word";
        public static final String _ID = "_id";
        public Words() {
            throw new droiduin.NotImplemented("android.provider.UserDictionary.Words#<init>()");
        }
        @Deprecated public static void addWord(android.content.Context p0, String p1, int p2, int p3) {
            // The user dictionary is empty and read-only: the word is dropped.
        }
        public static void addWord(android.content.Context p0, String p1, int p2, String p3, java.util.Locale p4) {
            // The user dictionary is empty and read-only: the word is dropped.
        }
    }
}
