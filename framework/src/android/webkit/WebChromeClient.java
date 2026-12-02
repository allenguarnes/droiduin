/*
 * Copyright (C) 2008 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/webkit/WebChromeClient.java @ android-15.0.0_r36

package android.webkit;

/** Callbacks about a WebView's browser chrome; every default is Android's. */
public class WebChromeClient {
    public WebChromeClient() {
    }
    public android.graphics.Bitmap getDefaultVideoPoster() {
        return null;
    }
    public android.view.View getVideoLoadingProgressView() {
        return null;
    }
    public void getVisitedHistory(android.webkit.ValueCallback<java.lang.String[]> p0) {
    }
    public void onCloseWindow(android.webkit.WebView p0) {
    }
    @Deprecated public void onConsoleMessage(String p0, int p1, String p2) {
    }
    public boolean onConsoleMessage(android.webkit.ConsoleMessage p0) {
        onConsoleMessage(p0.message(), p0.lineNumber(), p0.sourceId());
        return false;
    }
    public boolean onCreateWindow(android.webkit.WebView p0, boolean p1, boolean p2, android.os.Message p3) {
        return false;
    }
    @Deprecated public void onExceededDatabaseQuota(String p0, String p1, long p2, long p3, long p4, android.webkit.WebStorage.QuotaUpdater p5) {
        p5.updateQuota(p2);
    }
    public void onGeolocationPermissionsHidePrompt() {
    }
    public void onGeolocationPermissionsShowPrompt(String p0, android.webkit.GeolocationPermissions.Callback p1) {
    }
    public void onHideCustomView() {
    }
    public boolean onJsAlert(android.webkit.WebView p0, String p1, String p2, android.webkit.JsResult p3) {
        return false;
    }
    public boolean onJsBeforeUnload(android.webkit.WebView p0, String p1, String p2, android.webkit.JsResult p3) {
        return false;
    }
    public boolean onJsConfirm(android.webkit.WebView p0, String p1, String p2, android.webkit.JsResult p3) {
        return false;
    }
    public boolean onJsPrompt(android.webkit.WebView p0, String p1, String p2, String p3, android.webkit.JsPromptResult p4) {
        return false;
    }
    @Deprecated public boolean onJsTimeout() {
        return true;
    }
    public void onPermissionRequest(android.webkit.PermissionRequest p0) {
        p0.deny();
    }
    public void onPermissionRequestCanceled(android.webkit.PermissionRequest p0) {
    }
    public void onProgressChanged(android.webkit.WebView p0, int p1) {
    }
    public void onReceivedIcon(android.webkit.WebView p0, android.graphics.Bitmap p1) {
    }
    public void onReceivedTitle(android.webkit.WebView p0, String p1) {
    }
    public void onReceivedTouchIconUrl(android.webkit.WebView p0, String p1, boolean p2) {
    }
    public void onRequestFocus(android.webkit.WebView p0) {
    }
    public void onShowCustomView(android.view.View p0, android.webkit.WebChromeClient.CustomViewCallback p1) {
    }
    @Deprecated public void onShowCustomView(android.view.View p0, int p1, android.webkit.WebChromeClient.CustomViewCallback p2) {
    }
    public boolean onShowFileChooser(android.webkit.WebView p0, android.webkit.ValueCallback<android.net.Uri[]> p1, android.webkit.WebChromeClient.FileChooserParams p2) {
        return false;
    }
    public static interface CustomViewCallback {
        public void onCustomViewHidden();
    }
    public abstract static class FileChooserParams {
        public static final int MODE_OPEN = 0;
        public static final int MODE_OPEN_FOLDER = 2;
        public static final int MODE_OPEN_MULTIPLE = 1;
        public static final int MODE_SAVE = 3;
        public static final int PERMISSION_MODE_READ = 0;
        public static final int PERMISSION_MODE_READ_WRITE = 1;
        public FileChooserParams() {
        }
        public abstract android.content.Intent createIntent();
        public abstract String[] getAcceptTypes();
        public abstract String getFilenameHint();
        public abstract int getMode();
        public int getPermissionMode() {
            throw new droiduin.NotImplemented("android.webkit.WebChromeClient.FileChooserParams#getPermissionMode()");
        }
        public abstract CharSequence getTitle();
        public abstract boolean isCaptureEnabled();
        /**
         * The URIs a file chooser activity returned: null when cancelled, else the result's
         * data URI (none without one), as Chromium's WebView parses it.
         */
        public static android.net.Uri[] parseResult(int p0, android.content.Intent p1) {
            if (p0 == android.app.Activity.RESULT_CANCELED) {
                return null;
            }
            android.net.Uri result = p1 == null || p0 != android.app.Activity.RESULT_OK ? null
                    : p1.getData();
            return result != null ? new android.net.Uri[] {result} : null;
        }
    }
}
