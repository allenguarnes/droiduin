package com.example.webview;

import android.webkit.WebSettings;
import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import org.chromium.support_lib_boundary.WebSettingsBoundaryInterface;
import org.chromium.support_lib_boundary.WebViewProviderFactoryBoundaryInterface;
import org.chromium.support_lib_boundary.WebkitToCompatConverterBoundaryInterface;

/**
 * Reaches the WebView's support-library glue the way androidx.webkit does
 * (WebViewGlueCommunicator and BoundaryInterfaceReflectionUtil): the glue class by name from the
 * WebView class loader, and each handler behind a proxy of the app's own boundary interface.
 */
final class SupportLib {
    private SupportLib() {}

    private static <T> T cast(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(SupportLib.class.getClassLoader(),
                new Class<?>[] {type}, handler));
    }

    /** What WebSettingsCompat.setAlgorithmicDarkeningAllowed does, as one log line. */
    static String darkening(WebSettings settings) throws ReflectiveOperationException {
        Class<?> glue = Class.forName("org.chromium.support_lib_glue.SupportLibReflectionUtil",
                false, WebView.getWebViewClassLoader());
        WebViewProviderFactoryBoundaryInterface factory = cast(
                WebViewProviderFactoryBoundaryInterface.class, (InvocationHandler)
                        glue.getDeclaredMethod("createWebViewProviderFactory").invoke(null));
        boolean listed = Arrays.asList(factory.getSupportedFeatures())
                .contains("ALGORITHMIC_DARKENING");
        WebSettingsBoundaryInterface s = cast(WebSettingsBoundaryInterface.class,
                cast(WebkitToCompatConverterBoundaryInterface.class,
                        factory.getWebkitToCompatConverter()).convertSettings(settings));
        boolean before = s.isAlgorithmicDarkeningAllowed();
        s.setAlgorithmicDarkeningAllowed(true);
        String other;
        try {
            factory.getStatics();
            other = "answered";
        } catch (UnsupportedOperationException e) {
            other = "unsupported";
        }
        return "listed=" + listed + " " + before + " -> " + s.isAlgorithmicDarkeningAllowed()
                + "/" + settings.isAlgorithmicDarkeningAllowed() + " other=" + other;
    }
}
