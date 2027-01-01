package org.chromium.support_lib_glue;

import android.webkit.WebSettings;
import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;

/**
 * The WebView side of the AndroidX WebKit support library (androidx.webkit). The library loads
 * this class by name from {@link android.webkit.WebView#getWebViewClassLoader}, calls
 * {@link #createWebViewProviderFactory} by reflection and wraps the handler it gets, and the
 * handlers that one returns, in proxies of its own copies of Chromium's
 * {@code org.chromium.support_lib_boundary} interfaces. So the two sides share no types: a
 * handler is called with the library's {@code Method} and answers by the method's name.
 *
 * <p>It exists because the library answers {@code WebViewFeature.isFeatureSupported} from the
 * API level for features the platform has, and then still makes the call through here: without
 * this class {@code WebSettingsCompat.setAlgorithmicDarkeningAllowed} throws on API 33 and
 * later although the feature check said yes.
 *
 * <p>Only what {@link #FEATURES} lists is implemented; the library checks that list before each
 * call, and anything else throws {@code UnsupportedOperationException}.
 */
public final class SupportLibReflectionUtil {
    /** Feature names of Chromium's {@code org.chromium.support_lib_boundary.util.Features}. */
    private static final String[] FEATURES = {"ALGORITHMIC_DARKENING", "WEB_MESSAGE_LISTENER"};

    private SupportLibReflectionUtil() {}

    /** A handler for {@code WebViewProviderFactoryBoundaryInterface}. */
    public static InvocationHandler createWebViewProviderFactory() {
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "getSupportedFeatures":
                    return FEATURES.clone();
                case "getWebkitToCompatConverter":
                    return CONVERTER;
                case "createWebView":
                    return new WebViewProvider((WebView) args[0]);
                default:
                    throw unsupported(method.getName());
            }
        };
    }

    /** {@code WebkitToCompatConverterBoundaryInterface}. */
    private static final InvocationHandler CONVERTER = (proxy, method, args) -> {
        if (method.getName().equals("convertSettings")) {
            return settings((WebSettings) args[0]);
        }
        throw unsupported(method.getName());
    };

    /** {@code WebSettingsBoundaryInterface} over the platform API of {@code settings}. */
    private static InvocationHandler settings(WebSettings settings) {
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "setAlgorithmicDarkeningAllowed":
                    settings.setAlgorithmicDarkeningAllowed((Boolean) args[0]);
                    return null;
                case "isAlgorithmicDarkeningAllowed":
                    return settings.isAlgorithmicDarkeningAllowed();
                default:
                    throw unsupported(method.getName());
            }
        };
    }

    static UnsupportedOperationException unsupported(String method) {
        return new UnsupportedOperationException(
                "androidx.webkit: " + method + " is not supported by this WebView");
    }
}
