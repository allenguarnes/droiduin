package org.chromium.support_lib_glue;

import android.net.Uri;
import android.webkit.WebMessageListeners;
import android.webkit.WebView;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;

/**
 * {@code WebViewProviderBoundaryInterface} of one WebView: {@code WEB_MESSAGE_LISTENER}, over
 * {@link WebMessageListeners}. What it hands the library are again handlers for the library's own
 * boundary interfaces (see {@link SupportLibReflectionUtil}).
 */
final class WebViewProvider implements InvocationHandler {
    /** {@code WebMessagePayloadBoundaryInterface.WebMessagePayloadType.TYPE_STRING}. */
    private static final int TYPE_STRING = 0;

    private final WebView mWebView;

    WebViewProvider(WebView webView) {
        mWebView = webView;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) {
        switch (method.getName()) {
            case "addWebMessageListener":
                mWebView.webMessageListeners().add((String) args[0], (String[]) args[1],
                        listener((InvocationHandler) args[2]));
                return null;
            case "removeWebMessageListener":
                mWebView.webMessageListeners().remove((String) args[0]);
                return null;
            default:
                throw SupportLibReflectionUtil.unsupported(method.getName());
        }
    }

    /** {@code handler}, a {@code WebMessageListenerBoundaryInterface}, as a listener. */
    private static WebMessageListeners.Listener listener(InvocationHandler handler) {
        Method onPostMessage = onPostMessage(handler);
        return (view, data, origin, mainFrame, reply) -> {
            try {
                handler.invoke(null, onPostMessage, new Object[] {
                        view, message(data), origin, mainFrame, replyProxy(reply)});
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new RuntimeException(e);
            }
        };
    }

    /** {@code WebMessageBoundaryInterface}: a string without ports. */
    private static InvocationHandler message(String data) {
        InvocationHandler payload = (proxy, method, args) -> {
            switch (method.getName()) {
                case "getType":
                    return TYPE_STRING;
                case "getAsString":
                    return data;
                default:
                    throw SupportLibReflectionUtil.unsupported(method.getName());
            }
        };
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "getData":
                    return data;
                case "getMessagePayload":
                    return payload;
                case "getPorts":
                    return new InvocationHandler[0];
                default:
                    throw SupportLibReflectionUtil.unsupported(method.getName());
            }
        };
    }

    /** {@code JsReplyProxyBoundaryInterface}. */
    private static InvocationHandler replyProxy(WebMessageListeners.Reply reply) {
        // The library's object for this proxy, which it wants kept (IsomorphicObject).
        Object[] peer = new Object[1];
        return (proxy, method, args) -> {
            switch (method.getName()) {
                case "getOrCreatePeer":
                    synchronized (peer) {
                        if (peer[0] == null) {
                            peer[0] = ((Callable<?>) args[0]).call();
                        }
                        return peer[0];
                    }
                case "postMessage":
                    reply.postMessage((String) args[0]);
                    return null;
                default:
                    throw SupportLibReflectionUtil.unsupported(method.getName());
            }
        };
    }

    /**
     * The {@code onPostMessage} to invoke {@code handler} with. The library's handlers look the
     * method up again by its class's name in the app, so it must be the app's own: that of its
     * boundary interface, or, where R8 removed or renamed that, of the object the handler
     * passes calls on to.
     */
    private static Method onPostMessage(InvocationHandler handler) {
        try {
            return Class.forName(
                    "org.chromium.support_lib_boundary.WebMessageListenerBoundaryInterface",
                    false, handler.getClass().getClassLoader())
                    .getMethod("onPostMessage", WebView.class, InvocationHandler.class, Uri.class,
                            boolean.class, InvocationHandler.class);
        } catch (ReflectiveOperationException e) {
            // Below.
        }
        for (Field field : handler.getClass().getDeclaredFields()) {
            try {
                field.setAccessible(true);
                Object delegate = field.get(handler);
                if (delegate == null) {
                    continue;
                }
                for (Method method : delegate.getClass().getMethods()) {
                    if (method.getName().equals("onPostMessage")
                            && method.getParameterCount() == 5) {
                        return method;
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Not this field.
            }
        }
        throw new IllegalArgumentException("No onPostMessage in " + handler.getClass().getName());
    }
}
