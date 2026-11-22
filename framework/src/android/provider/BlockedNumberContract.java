package android.provider;

/**
 * Blocked numbers contract. The {@code com.android.blockednumber} authority is answered by an
 * empty, read-only provider ({@code droiduin.app.SystemProviders}); nothing is blocked and the
 * app can never block numbers (it is not the default dialer).
 */
public class BlockedNumberContract {
    public static final String AUTHORITY = "com.android.blockednumber";
    public static final android.net.Uri AUTHORITY_URI = android.net.Uri.parse("content://com.android.blockednumber");
    BlockedNumberContract() {
    }
    public static boolean canCurrentUserBlockNumbers(android.content.Context p0) {
        return false;
    }
    public static boolean isBlocked(android.content.Context p0, String p1) {
        return false;
    }
    public static int unblock(android.content.Context p0, String p1) {
        return 0;
    }
    public static class BlockedNumbers {
        public static final String COLUMN_E164_NUMBER = "e164_number";
        public static final String COLUMN_ID = "_id";
        public static final String COLUMN_ORIGINAL_NUMBER = "original_number";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/blocked_number";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/blocked_number";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.blockednumber/blocked");
        BlockedNumbers() {
        }
    }
}
