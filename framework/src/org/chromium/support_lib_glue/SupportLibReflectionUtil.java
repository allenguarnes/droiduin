package org.chromium.support_lib_glue;

import android.net.Uri;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;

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
                    return webViewProvider((WebView) args[0]);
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

    /** {@code WebViewProviderBoundaryInterface} backed by {@code addJavascriptInterface}. */
    private static InvocationHandler webViewProvider(WebView webView) {
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "addWebMessageListener":
                    addWebMessageListener(
                            webView,
                            (String) args[0],
                            (String[]) args[1],
                            (InvocationHandler) args[2]);
                    return null;
                case "removeWebMessageListener":
                    webView.removeJavascriptInterface((String) args[0]);
                    return null;
                default:
                    throw unsupported(method.getName());
            }
        };
    }

    private static void addWebMessageListener(
            WebView webView,
            String jsObjectName,
            String[] allowedOriginRules,
            InvocationHandler listenerHandler) {
        Set<String> rules =
                allowedOriginRules == null
                        ? new HashSet<>()
                        : new HashSet<>(Arrays.asList(allowedOriginRules));
        Method onPostMessage = resolveOnPostMessage(listenerHandler);

        Object[] replyPeer = new Object[1];
        InvocationHandler replyProxyHandler = (p, m, a) -> {
            switch (m.getName()) {
                case "getOrCreatePeer":
                    if (replyPeer[0] == null) {
                        replyPeer[0] = ((Callable<?>) a[0]).call();
                    }
                    return replyPeer[0];
                case "postMessage":
                case "postMessageWithPayload":
                    return null;
                default:
                    throw unsupported(m.getName());
            }
        };

        webView.addJavascriptInterface(
                new Object() {
                    @JavascriptInterface
                    public void postMessage(String data) {
                        webView.post(() -> {
                            Uri origin = toOrigin(webView.getUrl());
                            if (origin == null || !isOriginAllowed(origin, rules)) {
                                return;
                            }
                            InvocationHandler messageHandler =
                                    (p, m, a) -> {
                                        switch (m.getName()) {
                                            case "getData":
                                                return data;
                                            case "getMessagePayload":
                                                return (InvocationHandler) (pp, mm, aa) -> {
                                                    switch (mm.getName()) {
                                                        case "getType":
                                                            return 0; // TYPE_STRING
                                                        case "getAsString":
                                                            return data;
                                                        default:
                                                            throw unsupported(mm.getName());
                                                    }
                                                };
                                            case "getPorts":
                                                return new InvocationHandler[0];
                                            default:
                                                throw unsupported(m.getName());
                                        }
                                    };
                            try {
                                listenerHandler.invoke(
                                        null,
                                        onPostMessage,
                                        new Object[] {
                                            webView, messageHandler, origin, true, replyProxyHandler
                                        });
                            } catch (RuntimeException | Error e) {
                                throw e;
                            } catch (Throwable t) {
                                throw new RuntimeException(t);
                            }
                        });
                    }
                },
                jsObjectName);
    }

    private static final Method ON_POST_MESSAGE;

    static {
        try {
            ON_POST_MESSAGE =
                    WebMessageBridge.class.getMethod(
                            "onPostMessage",
                            WebView.class,
                            InvocationHandler.class,
                            Uri.class,
                            boolean.class,
                            InvocationHandler.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    private static Method resolveOnPostMessage(InvocationHandler handler) {
        if (handler != null) {
            for (Field f : handler.getClass().getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object delegate = f.get(handler);
                    if (delegate == null) continue;
                    for (Method m : delegate.getClass().getMethods()) {
                        if ("onPostMessage".equals(m.getName()) && m.getParameterCount() == 5) {
                            return m;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return ON_POST_MESSAGE;
    }

    public interface WebMessageBridge {
        void onPostMessage(
                WebView view,
                InvocationHandler message,
                Uri sourceOrigin,
                boolean isMainFrame,
                InvocationHandler replyProxy);
    }

    private static Uri toOrigin(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return null;
        Uri u = Uri.parse(rawUrl);
        String scheme = u.getScheme();
        String authority = u.getEncodedAuthority();
        if (scheme == null || authority == null) return null;
        return Uri.parse(scheme + "://" + authority);
    }

    private static boolean isOriginAllowed(Uri origin, Set<String> rules) {
        return rules.contains("*") || rules.contains(origin.toString());
    }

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

    private static UnsupportedOperationException unsupported(String method) {
        return new UnsupportedOperationException(
                "androidx.webkit: " + method + " is not supported by this WebView");
    }
}
