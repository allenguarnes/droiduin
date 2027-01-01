package com.example.webview;

import android.net.Uri;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import org.chromium.support_lib_boundary.JsReplyProxyBoundaryInterface;
import org.chromium.support_lib_boundary.WebMessageBoundaryInterface;
import org.chromium.support_lib_boundary.WebMessageListenerBoundaryInterface;
import org.chromium.support_lib_boundary.WebSettingsBoundaryInterface;
import org.chromium.support_lib_boundary.WebViewProviderBoundaryInterface;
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

    private static WebViewProviderFactoryBoundaryInterface factory()
            throws ReflectiveOperationException {
        Class<?> glue = Class.forName("org.chromium.support_lib_glue.SupportLibReflectionUtil",
                false, WebView.getWebViewClassLoader());
        return cast(WebViewProviderFactoryBoundaryInterface.class, (InvocationHandler)
                glue.getDeclaredMethod("createWebViewProviderFactory").invoke(null));
    }

    static boolean supports(String feature) throws ReflectiveOperationException {
        return Arrays.asList(factory().getSupportedFeatures()).contains(feature);
    }

    /** What WebSettingsCompat.setAlgorithmicDarkeningAllowed does, as one log line. */
    static String darkening(WebSettings settings) throws ReflectiveOperationException {
        WebViewProviderFactoryBoundaryInterface factory = factory();
        boolean listed = supports("ALGORITHMIC_DARKENING");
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

    /** {@code WebViewCompat.WebMessageListener}. */
    interface MessageListener {
        void onPostMessage(String data, Uri origin, boolean mainFrame,
                JsReplyProxyBoundaryInterface reply);
    }

    /** What WebViewCompat.addWebMessageListener does. */
    static void addWebMessageListener(WebView view, String name, String[] rules,
            MessageListener listener) throws ReflectiveOperationException {
        WebMessageListenerBoundaryInterface delegate = (v, message, origin, mainFrame, proxy) -> {
            WebMessageBoundaryInterface m = cast(WebMessageBoundaryInterface.class, message);
            JsReplyProxyBoundaryInterface reply = cast(JsReplyProxyBoundaryInterface.class, proxy);
            Object peer = reply.getOrCreatePeer(Object::new);
            if (v != view || m.getPorts().length != 0 || peer != reply.getOrCreatePeer(Object::new)) {
                throw new AssertionError("bad web message");
            }
            listener.onPostMessage(m.getData(), origin, mainFrame, reply);
        };
        // BoundaryInterfaceReflectionUtil.createInvocationHandlerFor: the method the WebView
        // passes is looked up again, by its class's name, in the app.
        provider(view).addWebMessageListener(name, rules, (proxy, method, args) ->
                Class.forName(method.getDeclaringClass().getName(), true,
                        delegate.getClass().getClassLoader())
                        .getDeclaredMethod(method.getName(), method.getParameterTypes())
                        .invoke(delegate, args));
    }

    static void removeWebMessageListener(WebView view, String name)
            throws ReflectiveOperationException {
        provider(view).removeWebMessageListener(name);
    }

    private static WebViewProviderBoundaryInterface provider(WebView view)
            throws ReflectiveOperationException {
        return cast(WebViewProviderBoundaryInterface.class, factory().createWebView(view));
    }
}
