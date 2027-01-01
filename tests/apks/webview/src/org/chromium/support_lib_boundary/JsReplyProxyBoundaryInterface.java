package org.chromium.support_lib_boundary;

import java.util.concurrent.Callable;

/** As androidx.webkit's copy of Chromium's boundary interface (the members the test uses). */
public interface JsReplyProxyBoundaryInterface {
    void postMessage(String message);

    Object getOrCreatePeer(Callable<Object> creator);
}
