package org.chromium.support_lib_boundary;

import android.net.Uri;
import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;

/** As androidx.webkit's copy of Chromium's boundary interface (the members the test uses). */
public interface WebMessageListenerBoundaryInterface {
    void onPostMessage(WebView view, /* WebMessage */ InvocationHandler message, Uri sourceOrigin,
            boolean isMainFrame, /* JsReplyProxy */ InvocationHandler replyProxy);
}
