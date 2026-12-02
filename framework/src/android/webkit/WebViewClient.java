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
// Derived from AOSP frameworks/base/core/java/android/webkit/WebViewClient.java @ android-15.0.0_r36

package android.webkit;

/** Callbacks about a WebView's content; every default is Android's. */
public class WebViewClient {
    public static final int ERROR_AUTHENTICATION = -4;
    public static final int ERROR_BAD_URL = -12;
    public static final int ERROR_CONNECT = -6;
    public static final int ERROR_FAILED_SSL_HANDSHAKE = -11;
    public static final int ERROR_FILE = -13;
    public static final int ERROR_FILE_NOT_FOUND = -14;
    public static final int ERROR_HOST_LOOKUP = -2;
    public static final int ERROR_IO = -7;
    public static final int ERROR_PROXY_AUTHENTICATION = -5;
    public static final int ERROR_REDIRECT_LOOP = -9;
    public static final int ERROR_TIMEOUT = -8;
    public static final int ERROR_TOO_MANY_REQUESTS = -15;
    public static final int ERROR_UNKNOWN = -1;
    public static final int ERROR_UNSAFE_RESOURCE = -16;
    public static final int ERROR_UNSUPPORTED_AUTH_SCHEME = -3;
    public static final int ERROR_UNSUPPORTED_SCHEME = -10;
    public static final int SAFE_BROWSING_THREAT_BILLING = 4;
    public static final int SAFE_BROWSING_THREAT_MALWARE = 1;
    public static final int SAFE_BROWSING_THREAT_PHISHING = 2;
    public static final int SAFE_BROWSING_THREAT_UNKNOWN = 0;
    public static final int SAFE_BROWSING_THREAT_UNWANTED_SOFTWARE = 3;
    public WebViewClient() {
    }
    public void doUpdateVisitedHistory(android.webkit.WebView p0, String p1, boolean p2) {
    }
    public void onFormResubmission(android.webkit.WebView p0, android.os.Message p1, android.os.Message p2) {
        p1.sendToTarget();
    }
    public void onLoadResource(android.webkit.WebView p0, String p1) {
    }
    public void onPageCommitVisible(android.webkit.WebView p0, String p1) {
    }
    public void onPageFinished(android.webkit.WebView p0, String p1) {
    }
    public void onPageStarted(android.webkit.WebView p0, String p1, android.graphics.Bitmap p2) {
    }
    public void onReceivedClientCertRequest(android.webkit.WebView p0, android.webkit.ClientCertRequest p1) {
        p1.cancel();
    }
    @Deprecated public void onReceivedError(android.webkit.WebView p0, int p1, String p2, String p3) {
    }
    public void onReceivedError(android.webkit.WebView p0, android.webkit.WebResourceRequest p1, android.webkit.WebResourceError p2) {
        if (p1.isForMainFrame()) {
            onReceivedError(p0, p2.getErrorCode(), p2.getDescription().toString(), p1.getUrl().toString());
        }
    }
    public void onReceivedHttpAuthRequest(android.webkit.WebView p0, android.webkit.HttpAuthHandler p1, String p2, String p3) {
        p1.cancel();
    }
    public void onReceivedHttpError(android.webkit.WebView p0, android.webkit.WebResourceRequest p1, android.webkit.WebResourceResponse p2) {
    }
    public void onReceivedLoginRequest(android.webkit.WebView p0, String p1, String p2, String p3) {
    }
    public void onReceivedSslError(android.webkit.WebView p0, android.webkit.SslErrorHandler p1, android.net.http.SslError p2) {
        p1.cancel();
    }
    public boolean onRenderProcessGone(android.webkit.WebView p0, android.webkit.RenderProcessGoneDetail p1) {
        return false;
    }
    public void onSafeBrowsingHit(android.webkit.WebView p0, android.webkit.WebResourceRequest p1, int p2, android.webkit.SafeBrowsingResponse p3) {
        p3.showInterstitial(true);
    }
    public void onScaleChanged(android.webkit.WebView p0, float p1, float p2) {
    }
    @Deprecated public void onTooManyRedirects(android.webkit.WebView p0, android.os.Message p1, android.os.Message p2) {
        p1.sendToTarget();
    }
    public void onUnhandledKeyEvent(android.webkit.WebView p0, android.view.KeyEvent p1) {
    }
    @Deprecated public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView p0, String p1) {
        return null;
    }
    public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView p0, android.webkit.WebResourceRequest p1) {
        return shouldInterceptRequest(p0, p1.getUrl().toString());
    }
    public boolean shouldOverrideKeyEvent(android.webkit.WebView p0, android.view.KeyEvent p1) {
        return false;
    }
    @Deprecated public boolean shouldOverrideUrlLoading(android.webkit.WebView p0, String p1) {
        return false;
    }
    public boolean shouldOverrideUrlLoading(android.webkit.WebView p0, android.webkit.WebResourceRequest p1) {
        return shouldOverrideUrlLoading(p0, p1.getUrl().toString());
    }
}
