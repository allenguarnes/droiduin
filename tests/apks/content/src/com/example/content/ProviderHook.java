package com.example.content;

import android.content.AttributionSource;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Hooks the app's own provider as provider-hooking libraries do: a {@link Proxy} over the
 * hidden {@code android.content.IContentProvider} that ContentResolver's hidden
 * {@code acquireProvider} returns (the provider's {@code getIContentProvider()}), forwarding
 * each call and noting its name. Everything hidden is reached by reflection.
 */
final class ProviderHook implements InvocationHandler {
    private static final String AUTHORITY = "com.example.content.types";

    private final Object mTarget;
    private final StringBuilder mSeen = new StringBuilder();

    private ProviderHook(Object target) {
        mTarget = target;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (method.getDeclaringClass() != Object.class) {
            mSeen.append(mSeen.length() == 0 ? "" : ",").append(method.getName());
        }
        try {
            return method.invoke(mTarget, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** The log line: what each call through the hook answered. */
    static String run(Context context) {
        try {
            Class<?> icp = Class.forName("android.content.IContentProvider");
            Class<?> signal = Class.forName("android.os.ICancellationSignal");
            ContentResolver resolver = context.getContentResolver();
            Object transport = ContentResolver.class.getMethod("acquireProvider", String.class)
                    .invoke(resolver, AUTHORITY);
            Object provider = ContentProvider.class
                    .getMethod("coerceToLocalContentProvider", icp).invoke(null, transport);
            boolean same = provider instanceof MainActivity.Types && ContentProvider.class
                    .getMethod("getIContentProvider").invoke(provider) == transport;
            ProviderHook hook = new ProviderHook(transport);
            Object hooked = Proxy.newProxyInstance(ProviderHook.class.getClassLoader(),
                    new Class<?>[] {icp}, hook);
            AttributionSource source = context.getAttributionSource();
            Uri uri = Uri.parse("content://" + AUTHORITY + "/items/9");

            Object cancel = icp.getMethod("createCancellationSignal").invoke(hooked);
            Cursor c = (Cursor) icp.getMethod("query", AttributionSource.class, Uri.class,
                    String[].class, Bundle.class, signal)
                    .invoke(hooked, source, uri, null, null, cancel);
            String queried = c != null && c.moveToFirst() ? c.getString(0) : null;
            if (c != null) {
                c.close();
            }
            Bundle called = (Bundle) icp.getMethod("call", AttributionSource.class,
                    String.class, String.class, String.class, Bundle.class)
                    .invoke(hooked, source, AUTHORITY, "ping", "x", null);
            ContentValues values = new ContentValues();
            values.put("v", "new");
            // The deprecated form, a default method of the interface.
            Uri inserted = (Uri) icp.getMethod("insert", String.class, Uri.class,
                    ContentValues.class).invoke(hooked, context.getPackageName(), uri, values);
            boolean released = (Boolean) ContentResolver.class
                    .getMethod("releaseProvider", icp).invoke(resolver, hooked);
            boolean releasedOwn = (Boolean) ContentResolver.class
                    .getMethod("releaseProvider", icp).invoke(resolver, transport);
            return "icp same=" + same + " query=" + queried
                    + " call=" + (called != null ? called.getString("answer") : null)
                    + " insert=" + inserted + " hooked=" + hook.mSeen
                    + " released=" + released + "," + releasedOwn;
        } catch (Throwable t) {
            return "icp failed " + t;
        }
    }
}
