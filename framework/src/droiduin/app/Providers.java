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
 * what runs {@code androidx.startup.InitializationProvider} and the like. A provider used
 * before its turn (another provider's {@code onCreate} queries it) is created then, as AOSP
 * {@code ActivityThread.acquireProvider} installs a same-process provider on demand, as it
 * does one enabled after the start ({@code setComponentEnabledSetting}, by the app or before
 * its start: Meta's apps enable their providers so). Then
 * {@link android.content.ContentResolver} finds a provider by authority here, falling back to
 * the app's private calendar, contacts or call log ({@link PrivateStores}), the built-in system
 * providers, then other apps' (through droiduin-system,
 * {@link RemoteProviders}), whose changes observers here hear and whose observers hear this
 * app's exported providers' changes ({@link RemoteObservers}).
 */
public final class Providers {
    private static final String TAG = "Providers";

    /** Created providers by authority. */
    private static final ConcurrentHashMap<String, ContentProvider> sByAuthority =
            new ConcurrentHashMap<>();
    /** Whether each created provider is exported, by authority. */
    private static final ConcurrentHashMap<String, Boolean> sExported = new ConcurrentHashMap<>();

    /** Providers of this process not created yet, by authority (during {@link #install}). */
    private static final ConcurrentHashMap<String, ProviderInfo> sPending =
            new ConcurrentHashMap<>();

    /** Counted down once {@link #install} has run, whether or not a provider failed. */
    private static final java.util.concurrent.CountDownLatch sInstalled =
            new java.util.concurrent.CountDownLatch(1);
    /** AOSP {@code ContentResolver.CONTENT_PROVIDER_PUBLISH_TIMEOUT_MILLIS}. */
    private static final long PUBLISH_TIMEOUT_MS = 10_000;

    private static Context sApp;
    /** The app and its package manager, for providers enabled later ({@link #late}). */
    private static Context sLateApp;
    private static ApplicationPackageManager sPm;

    /** The package of the other app whose call this thread's provider serves, if any. */
    private static final ThreadLocal<String> sRemoteCaller = new ThreadLocal<>();

    /** Adds the created providers, each once, to {@code out} ({@link MemoryTrim}). */
    static void collectCallbacks(java.util.List<android.content.ComponentCallbacks2> out) {
        java.util.Set<ContentProvider> seen =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (ContentProvider provider : sByAuthority.values()) {
            if (seen.add(provider)) {
                out.add(provider);
            }
        }
    }

    private Providers() {}

    /**
     * Creates and attaches the app's enabled providers. A failing provider is fatal, as on
     * Android ({@link #create}).
     */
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
        sApp = app;
        for (ProviderInfo info : infos) {
            for (String authority : info.authority.split(";")) {
                sPending.put(authority, info);
            }
        }
        boolean done = false;
        try {
            for (ProviderInfo info : infos) {
                create(info);
            }
            done = true;
        } finally {
            sApp = null;
            if (done) {
                sLateApp = app;
                sPm = pm;
            } else {
                // A provider failed: the rest are never created, as AOSP's install stops.
                sPending.clear();
            }
            sInstalled.countDown();
        }
    }

    /**
     * Waits (not on the main thread, which installs) until {@link #install} has run: an
     * attached process takes the broker's requests from before it (AOSP's activity manager
     * waits for {@code publishContentProviders}), for up to AOSP's
     * {@code CONTENT_PROVIDER_PUBLISH_TIMEOUT_MILLIS}.
     */
    private static void awaitInstalled() {
        if (sInstalled.getCount() == 0 || android.os.Looper.myLooper()
                == android.os.Looper.getMainLooper()) {
            return;
        }
        try {
            if (!sInstalled.await(PUBLISH_TIMEOUT_MS,
                    java.util.concurrent.TimeUnit.MILLISECONDS)) {
                android.util.Log.w(TAG, "Providers not installed after "
                        + PUBLISH_TIMEOUT_MS + " ms");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * This process's provider for {@code authority} that wasn't enabled at the start and is
     * now, created now; null when there is none.
     */
    private static ContentProvider late(String authority) {
        ApplicationPackageManager pm = sPm;
        if (pm == null) {
            return null;
        }
        for (ManifestInfo.ComponentEntry e : pm.providers()) {
            ProviderInfo info = (ProviderInfo) e.info;
            if (info.isEnabled() && info.name != null && info.authority != null
                    && Processes.isLocal(info)
                    && java.util.Arrays.asList(info.authority.split(";")).contains(authority)) {
                synchronized (Providers.class) {
                    ContentProvider made = sByAuthority.get(authority);
                    if (made != null) {
                        return made;
                    }
                    for (String a : info.authority.split(";")) {
                        sPending.put(a, info);
                    }
                    sApp = sLateApp;
                    try {
                        create(info);
                    } finally {
                        sApp = null;
                    }
                }
                return sByAuthority.get(authority);
            }
        }
        return null;
    }

    /** Creates and attaches {@code info}'s provider unless it already was. */
    private static synchronized void create(ProviderInfo info) {
        String[] authorities = info.authority.split(";");
        // Removed first: a provider its own onCreate reaches (directly or through another)
        // isn't created twice.
        if (sPending.remove(authorities[0]) != info) {
            return;
        }
        for (String authority : authorities) {
            sPending.remove(authority);
        }
        long start = System.nanoTime();
        ContentProvider provider;
        try {
            provider = AppFactory.provider(sApp.getClassLoader(), info.name);
            provider.attachInfo(sApp, new ProviderInfo(info));
        } catch (Exception e) {
            // AOSP ActivityThread.installProvider: an exception becomes this RuntimeException,
            // which ends the process through the main thread's uncaught handler unless the app
            // catches it; an Error (a class that fails to load) goes there unwrapped.
            throw new RuntimeException("Unable to get provider " + info.name + ": " + e, e);
        }
        for (String authority : authorities) {
            sByAuthority.put(authority, provider);
            sExported.put(authority, info.exported);
        }
        if (android.util.Log.DIAGNOSTICS) {
            android.util.Log.d(TAG, new StringBuilder("Installed ").append(info.name)
                    .append(" in ").append((System.nanoTime() - start) / 1000).append(" us")
                    .toString());
        }
    }

    /** This process's provider for {@code authority}, created now if it's still pending. */
    private static ContentProvider local(String authority) {
        ContentProvider provider = sByAuthority.get(authority);
        if (provider == null && !sPending.isEmpty()) {
            ProviderInfo pending = sPending.get(authority);
            if (pending != null) {
                create(pending);
                provider = sByAuthority.get(authority);
            }
        }
        return provider;
    }

    /**
     * The provider for {@code authority}: the app's own, else the app's private store
     * ({@link PrivateStores}), else Android's built-in one ({@link SystemProviders}), else
     * another app's ({@link RemoteProviders}), else null.
     */
    public static ContentProvider get(String authority) {
        if (authority == null) {
            return null;
        }
        ContentProvider provider = inProcess(authority);
        return provider != null ? provider : RemoteProviders.get(authority);
    }

    /** The provider for {@code authority} this process answers itself, or null. */
    private static ContentProvider inProcess(String authority) {
        ContentProvider provider = local(authority);
        if (provider == null) {
            provider = PrivateStores.get(authority);
        }
        return provider != null ? provider : SystemProviders.get(authority);
    }

    /**
     * {@link #get}, holding another app's provider until {@link #release} (a
     * {@link android.content.ContentProviderClient}'s: see {@link RemoteProviders}).
     */
    public static ContentProvider acquire(String authority) {
        if (authority == null) {
            return null;
        }
        ContentProvider provider = inProcess(authority);
        return provider != null ? provider : RemoteProviders.acquire(authority);
    }

    /** Ends the hold {@link #acquire} gave on {@code provider}. */
    public static void release(ContentProvider provider) {
        RemoteProviders.release(provider);
    }

    /** Whether {@code authority} is one of this process's own providers. */
    static boolean isOwn(String authority) {
        return sByAuthority.containsKey(authority) || sPending.containsKey(authority);
    }

    /**
     * Whether other processes may use the provider of {@code authority}, so their observers
     * hear its changes ({@link RemoteObservers}): another process's (another app's, or the
     * app's own elsewhere), or this process's when it is exported or the app has other
     * processes; not the built-in providers, settings and the app's private stores, which
     * each process answers itself.
     */
    static boolean isShared(String authority) {
        if (authority.equals("settings") || SystemProviders.get(authority) != null
                || PrivateStores.serves(authority)) {
            return false;
        }
        Boolean exported = sExported.get(authority);
        if (exported == null && !isOwn(authority)) {
            return true;
        }
        return Boolean.TRUE.equals(exported) || Processes.count() > 1;
    }

    /** {@code ContentResolver.notifyChange}: other processes' observers hear it too. */
    public static void notifyOthers(android.net.Uri uri, int flags) {
        RemoteObservers.notifyChange(uri, flags);
    }

    /**
     * {@code ContentResolver.registerContentObserver}: {@code observer} also hears changes
     * other processes notify.
     */
    public static void observeOthers(android.net.Uri uri, boolean descendants,
            android.database.ContentObserver observer) {
        RemoteObservers.register(uri, descendants, observer);
    }

    /** {@code ContentResolver.unregisterContentObserver}. */
    public static void stopObservingOthers(android.database.ContentObserver observer) {
        RemoteObservers.unregister(observer);
    }

    /**
     * The calling package of the provider call this thread serves: the other app's for a call
     * from another app ({@link RemoteProviders}), else the app's own (its own resolver calls
     * reach its providers directly), as {@code ContentProvider.getCallingPackage}.
     */
    public static String callingPackage(Context provider) {
        String remote = sRemoteCaller.get();
        if (remote != null) {
            return remote;
        }
        return provider != null ? provider.getPackageName() : null;
    }

    /**
     * Marks this thread as serving a call from {@code callerPackage} (another app; null for
     * the app itself) until {@link #endCall} with the returned value.
     */
    static String beginCall(String callerPackage) {
        String old = sRemoteCaller.get();
        sRemoteCaller.set(callerPackage);
        return old;
    }

    static void endCall(String old) {
        sRemoteCaller.set(old);
    }

    /**
     * This process's own provider for {@code authority}, or null: the broker asks for it (once
     * the start has installed the providers), so one enabled after the start is created now
     * ({@link #late}).
     */
    static ContentProvider own(String authority) {
        if (authority == null) {
            return null;
        }
        awaitInstalled();
        ContentProvider provider = local(authority);
        return provider != null ? provider : late(authority);
    }
}
