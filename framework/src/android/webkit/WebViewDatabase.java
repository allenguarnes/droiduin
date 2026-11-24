package android.webkit;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * What WebViews remember for the app. As in Chromium's WebView, only HTTP authentication
 * credentials are stored (in the app's preferences, by host and realm); form data and
 * passwords are no longer saved, so those methods do nothing and report nothing stored.
 */
public abstract class WebViewDatabase {
    @Deprecated public WebViewDatabase() {
    }
    @Deprecated public abstract void clearFormData();
    public abstract void clearHttpAuthUsernamePassword();
    @Deprecated public abstract void clearUsernamePassword();
    public abstract String[] getHttpAuthUsernamePassword(String p0, String p1);
    public static android.webkit.WebViewDatabase getInstance(android.content.Context p0) {
        synchronized (WebViewDatabase.class) {
            if (sInstance == null) {
                Context app = p0.getApplicationContext();
                sInstance = new Store((app != null ? app : p0).getSharedPreferences(
                        "WebViewHttpAuth", Context.MODE_PRIVATE));
            }
            return sInstance;
        }
    }
    @Deprecated public abstract boolean hasFormData();
    public abstract boolean hasHttpAuthUsernamePassword();
    @Deprecated public abstract boolean hasUsernamePassword();
    public abstract void setHttpAuthUsernamePassword(String p0, String p1, String p2, String p3);

    private static WebViewDatabase sInstance;

    @SuppressWarnings("deprecation")
    private static final class Store extends WebViewDatabase {
        private final SharedPreferences mPrefs;

        Store(SharedPreferences prefs) {
            mPrefs = prefs;
        }

        private static String key(String host, String realm) {
            return host + "\n" + realm;
        }

        @Override
        public void clearFormData() {
        }

        @Override
        public void clearHttpAuthUsernamePassword() {
            mPrefs.edit().clear().apply();
        }

        @Override
        public void clearUsernamePassword() {
        }

        @Override
        public String[] getHttpAuthUsernamePassword(String host, String realm) {
            if (host == null || realm == null) {
                return null;
            }
            String key = key(host, realm);
            String user = mPrefs.getString("user\n" + key, null);
            return user != null ? new String[] {user, mPrefs.getString("password\n" + key, "")}
                    : null;
        }

        @Override
        public boolean hasFormData() {
            return false;
        }

        @Override
        public boolean hasHttpAuthUsernamePassword() {
            return !mPrefs.getAll().isEmpty();
        }

        @Override
        public boolean hasUsernamePassword() {
            return false;
        }

        @Override
        public void setHttpAuthUsernamePassword(String host, String realm, String username,
                String password) {
            if (host == null || realm == null) {
                return;
            }
            String key = key(host, realm);
            mPrefs.edit().putString("user\n" + key, username)
                    .putString("password\n" + key, password).apply();
        }
    }
}
