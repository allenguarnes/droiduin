package org.chromium.support_lib_boundary;

import java.lang.reflect.InvocationHandler;

/** As androidx.webkit's copy of Chromium's boundary interface (the members the test uses). */
public interface WebViewProviderBoundaryInterface {
    void addWebMessageListener(String jsObjectName, String[] allowedOriginRules,
            /* WebMessageListener */ InvocationHandler listener);

    void removeWebMessageListener(String jsObjectName);
}
