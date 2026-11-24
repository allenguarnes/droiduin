package android.app;

/**
 * {@code Context.SEARCH_SERVICE}. A desktop app has no system search dialog or global search
 * provider ({@link #getGlobalSearchActivity} is null). {@link #getSearchableInfo} reads an
 * activity's searchable meta-data, so apps' SearchViews get their hints, input types and
 * suggestion providers. The search dialog ({@link #startSearch},
 * {@link #triggerSearch}) is not implemented.
 */
public class SearchManager implements android.content.DialogInterface.OnCancelListener, android.content.DialogInterface.OnDismissListener {
    private static final String MD_LABEL_DEFAULT_SEARCHABLE = "android.app.default_searchable";
    public static final String ACTION_KEY = "action_key";
    public static final String ACTION_MSG = "action_msg";
    public static final String APP_DATA = "app_data";
    public static final String CURSOR_EXTRA_KEY_IN_PROGRESS = "in_progress";
    public static final String EXTRA_DATA_KEY = "intent_extra_data_key";
    public static final String EXTRA_NEW_SEARCH = "new_search";
    public static final String EXTRA_SELECT_QUERY = "select_query";
    public static final String EXTRA_WEB_SEARCH_PENDINGINTENT = "web_search_pendingintent";
    public static final int FLAG_QUERY_REFINEMENT = 1;
    public static final String INTENT_ACTION_GLOBAL_SEARCH = "android.search.action.GLOBAL_SEARCH";
    public static final String INTENT_ACTION_SEARCHABLES_CHANGED = "android.search.action.SEARCHABLES_CHANGED";
    public static final String INTENT_ACTION_SEARCH_SETTINGS = "android.search.action.SEARCH_SETTINGS";
    public static final String INTENT_ACTION_SEARCH_SETTINGS_CHANGED = "android.search.action.SETTINGS_CHANGED";
    public static final String INTENT_ACTION_WEB_SEARCH_SETTINGS = "android.search.action.WEB_SEARCH_SETTINGS";
    public static final String INTENT_GLOBAL_SEARCH_ACTIVITY_CHANGED = "android.search.action.GLOBAL_SEARCH_ACTIVITY_CHANGED";
    public static final char MENU_KEY = 115;
    public static final int MENU_KEYCODE = 47;
    public static final String QUERY = "query";
    public static final String SHORTCUT_MIME_TYPE = "vnd.android.cursor.item/vnd.android.search.suggest";
    public static final String SUGGEST_COLUMN_AUDIO_CHANNEL_CONFIG = "suggest_audio_channel_config";
    public static final String SUGGEST_COLUMN_CONTENT_TYPE = "suggest_content_type";
    public static final String SUGGEST_COLUMN_DURATION = "suggest_duration";
    public static final String SUGGEST_COLUMN_FLAGS = "suggest_flags";
    public static final String SUGGEST_COLUMN_FORMAT = "suggest_format";
    public static final String SUGGEST_COLUMN_ICON_1 = "suggest_icon_1";
    public static final String SUGGEST_COLUMN_ICON_2 = "suggest_icon_2";
    public static final String SUGGEST_COLUMN_INTENT_ACTION = "suggest_intent_action";
    public static final String SUGGEST_COLUMN_INTENT_DATA = "suggest_intent_data";
    public static final String SUGGEST_COLUMN_INTENT_DATA_ID = "suggest_intent_data_id";
    public static final String SUGGEST_COLUMN_INTENT_EXTRA_DATA = "suggest_intent_extra_data";
    public static final String SUGGEST_COLUMN_IS_LIVE = "suggest_is_live";
    public static final String SUGGEST_COLUMN_LAST_ACCESS_HINT = "suggest_last_access_hint";
    public static final String SUGGEST_COLUMN_PRODUCTION_YEAR = "suggest_production_year";
    public static final String SUGGEST_COLUMN_PURCHASE_PRICE = "suggest_purchase_price";
    public static final String SUGGEST_COLUMN_QUERY = "suggest_intent_query";
    public static final String SUGGEST_COLUMN_RATING_SCORE = "suggest_rating_score";
    public static final String SUGGEST_COLUMN_RATING_STYLE = "suggest_rating_style";
    public static final String SUGGEST_COLUMN_RENTAL_PRICE = "suggest_rental_price";
    public static final String SUGGEST_COLUMN_RESULT_CARD_IMAGE = "suggest_result_card_image";
    public static final String SUGGEST_COLUMN_SHORTCUT_ID = "suggest_shortcut_id";
    public static final String SUGGEST_COLUMN_SPINNER_WHILE_REFRESHING = "suggest_spinner_while_refreshing";
    public static final String SUGGEST_COLUMN_TEXT_1 = "suggest_text_1";
    public static final String SUGGEST_COLUMN_TEXT_2 = "suggest_text_2";
    public static final String SUGGEST_COLUMN_TEXT_2_URL = "suggest_text_2_url";
    public static final String SUGGEST_COLUMN_VIDEO_HEIGHT = "suggest_video_height";
    public static final String SUGGEST_COLUMN_VIDEO_WIDTH = "suggest_video_width";
    public static final String SUGGEST_MIME_TYPE = "vnd.android.cursor.dir/vnd.android.search.suggest";
    public static final String SUGGEST_NEVER_MAKE_SHORTCUT = "_-1";
    public static final String SUGGEST_PARAMETER_LIMIT = "limit";
    public static final String SUGGEST_URI_PATH_QUERY = "search_suggest_query";
    public static final String SUGGEST_URI_PATH_SHORTCUT = "search_suggest_shortcut";
    public static final String USER_QUERY = "user_query";
    private static final SearchManager INSTANCE = new SearchManager();

    SearchManager() {
    }

    /** The process-wide instance behind {@code Context.SEARCH_SERVICE}. */
    @droiduin.Internal
    public static SearchManager get() {
        return INSTANCE;
    }
    public android.content.ComponentName getGlobalSearchActivity() {
        return null;
    }
    /**
     * As AOSP's Searchables: the activity's own {@code android.app.searchable} meta-data, else
     * that of the activity its (or its application's) {@code android.app.default_searchable}
     * names; null for {@code "*"} (global search) or without either. Unlike AOSP, the
     * searchable activity need not also declare an {@code ACTION_SEARCH} filter.
     */
    public android.app.SearchableInfo getSearchableInfo(android.content.ComponentName p0) {
        if (p0 == null) {
            return null;
        }
        android.content.Context context = ActivityThread.currentApplication();
        if (context == null) {
            return null;
        }
        android.content.pm.PackageManager pm = context.getPackageManager();
        android.content.pm.ActivityInfo ai;
        try {
            ai = pm.getActivityInfo(p0, android.content.pm.PackageManager.GET_META_DATA);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return null;
        }
        SearchableInfo own = SearchableInfo.getActivityMetaData(context, ai, 0);
        if (own != null) {
            return own;
        }
        String ref = ai.metaData != null ? ai.metaData.getString(MD_LABEL_DEFAULT_SEARCHABLE)
                : null;
        if (ref == null && ai.applicationInfo != null && ai.applicationInfo.metaData != null) {
            ref = ai.applicationInfo.metaData.getString(MD_LABEL_DEFAULT_SEARCHABLE);
        }
        if (ref == null || ref.equals("*")) {
            return null;
        }
        String pkg = p0.getPackageName();
        android.content.ComponentName target = new android.content.ComponentName(pkg,
                ref.charAt(0) == '.' ? pkg + ref : ref);
        try {
            return SearchableInfo.getActivityMetaData(context,
                    pm.getActivityInfo(target, android.content.pm.PackageManager.GET_META_DATA), 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return null;
        }
    }
    public java.util.List<android.app.SearchableInfo> getSearchablesInGlobalSearch() {
        return new java.util.ArrayList<>();
    }
    @Deprecated public void onCancel(android.content.DialogInterface p0) {
        // Only the search dialog calls this.
    }
    @Deprecated public void onDismiss(android.content.DialogInterface p0) {
        // Only the search dialog calls this.
    }
    public void setOnCancelListener(android.app.SearchManager.OnCancelListener p0) {
        // Listeners of the search dialog, which never shows.
    }
    public void setOnDismissListener(android.app.SearchManager.OnDismissListener p0) {
        // Listeners of the search dialog, which never shows.
    }
    public void startSearch(String p0, boolean p1, android.content.ComponentName p2, android.os.Bundle p3, boolean p4) {
        throw new droiduin.NotImplemented("android.app.SearchManager#startSearch(java.lang.String,boolean,android.content.ComponentName,android.os.Bundle,boolean)");
    }
    public void stopSearch() {
        // No search dialog to close.
    }
    public void triggerSearch(String p0, android.content.ComponentName p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.app.SearchManager#triggerSearch(java.lang.String,android.content.ComponentName,android.os.Bundle)");
    }
    public static interface OnCancelListener {
        public void onCancel();
    }
    public static interface OnDismissListener {
        public void onDismiss();
    }
}
