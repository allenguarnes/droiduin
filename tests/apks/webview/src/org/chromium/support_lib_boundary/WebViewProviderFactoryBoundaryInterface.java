package org.chromium.support_lib_boundary;

import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;

/** The app's copy of the boundary interface, as androidx.webkit ships it (the part used). */
public interface WebViewProviderFactoryBoundaryInterface {
    String[] getSupportedFeatures();
    InvocationHandler getWebkitToCompatConverter();
    InvocationHandler getStatics();

    InvocationHandler createWebView(WebView webview);
}
