package droiduin.app;

import android.content.ContentProvider;
import android.content.Context;
import android.content.pm.ProviderInfo;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The app's content providers of this process ({@link Processes}). As AOSP
 * {@code ActivityThread.handleBindApplication} does, the bootstrap creates every enabled
 * {@code <provider>} of the manifest after {@code Application.attachBaseContext} and before
 * {@code Application.onCreate}, highest {@code initOrder} first, and attaches it to the
 * Application ({@link ContentProvider#attachInfo}, which calls {@code onCreate}). This is
 * what runs {@code androidx.startup.InitializationProvider} and the like. Then
 * {@link android.content.ContentResolver} finds a provider by authority here, falling back to
 * the built-in system providers, then other apps' (through droiduin-system,
 * {@link RemoteProviders}).
 */
public final class Providers {
    private static final String TAG = "Providers";

    /** Created providers by authority. */
    private static final ConcurrentHashMap<String, ContentProvider> sByAuthority =
            new ConcurrentHashMap<>();

    private Providers() {}

    /** Creates and attaches the app's enabled providers. A failing provider is fatal. */
    static void install(Context app, ApplicationPackageManager pm) {
        ArrayList<ProviderInfo> infos = new ArrayList<>();
        for (ManifestInfo.ComponentEntry e : pm.providers()) {
            ProviderInfo info = (ProviderInfo) e.info;
            if (info.isEnabled() && info.name != null && info.authority != null
                    && Processes.isLocal(info)) {
                infos.add(info);
            }
        }
        // Stable: equal initOrder keeps manifest order.
        infos.sort((a, b) -> Integer.compare(b.initOrder, a.initOrder));
        for (ProviderInfo info : infos) {
            long start = System.nanoTime();
            ContentProvider provider;
            try {
                provider = (ContentProvider) app.getClassLoader().loadClass(info.name)
                        .getDeclaredConstructor().newInstance();
                provider.attachInfo(app, new ProviderInfo(info));
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new RuntimeException("Unable to get provider " + info.name + ": " + e, e);
            }
            for (String authority : info.authority.split(";")) {
                sByAuthority.put(authority, provider);
            }
            if (android.util.Log.DIAGNOSTICS) {
                android.util.Log.d(TAG, new StringBuilder("Installed ").append(info.name)
                        .append(" in ").append((System.nanoTime() - start) / 1000).append(" us")
                        .toString());
            }
        }
    }

    /**
     * The provider for {@code authority}: the app's own, else Android's built-in one
     * ({@link SystemProviders}), else another app's ({@link RemoteProviders}), else null.
     */
    public static ContentProvider get(String authority) {
        if (authority == null) {
            return null;
        }
        ContentProvider provider = sByAuthority.get(authority);
        if (provider == null) {
            provider = SystemProviders.get(authority);
        }
        return provider != null ? provider : RemoteProviders.get(authority);
    }

    /** This process's own provider for {@code authority}, or null. */
    static ContentProvider own(String authority) {
        return authority != null ? sByAuthority.get(authority) : null;
    }
}
