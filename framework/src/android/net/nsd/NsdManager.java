/*
 * Copyright (C) 2012 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP packages/modules/Connectivity/framework-t/src/android/net/nsd/NsdManager.java @ android-15.0.0_r36
// (argument checks, listener bookkeeping and the callbacks NsdService answers with).
package android.net.nsd;

import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Network service discovery (mDNS/DNS-SD), as on a phone with no network it can use: there is
 * no mDNS backend yet, so discovery starts and finds nothing, registrations and resolutions
 * stay pending (Android's advertiser reports a registration only after probing on a network),
 * and stopping or unregistering is acknowledged as AOSP's {@code NsdService} does. The argument
 * checks and listener rules are AOSP's: a listener serves one request at a time
 * ({@code IllegalArgumentException} "listener already in use"), and stopping a listener that
 * is not registered throws. Callbacks run on the executor given (by default on this manager's
 * own thread, as AOSP's {@code ServiceHandler} calls them).
 */
public final class NsdManager {
    public static final String ACTION_NSD_STATE_CHANGED = "android.net.nsd.STATE_CHANGED";
    public static final String EXTRA_NSD_STATE = "nsd_state";
    public static final int FAILURE_ALREADY_ACTIVE = 3;
    public static final int FAILURE_BAD_PARAMETERS = 6;
    public static final int FAILURE_INTERNAL_ERROR = 0;
    public static final int FAILURE_MAX_LIMIT = 4;
    public static final int FAILURE_OPERATION_NOT_RUNNING = 5;
    public static final int NSD_STATE_DISABLED = 1;
    public static final int NSD_STATE_ENABLED = 2;
    public static final int PROTOCOL_DNS_SD = 1;

    private static final int DNSSEC_PROTOCOL = 3;
    private static volatile NsdManager sInstance;

    /** A pending request: its listener's executor and what it asked for. */
    private record Request(Executor executor, String serviceType, NsdServiceInfo serviceInfo) {
    }

    /** Listeners of pending requests, by identity (AOSP's listener map); guarded by itself. */
    private final IdentityHashMap<Object, Request> mListeners = new IdentityHashMap<>();
    private final android.os.Handler mHandler;

    NsdManager() {
        android.os.HandlerThread t = new android.os.HandlerThread("NsdManager");
        t.setDaemon(true);
        t.start();
        mHandler = new android.os.Handler(t.getLooper());
    }

    /** The process's manager ({@code Context.NSD_SERVICE}). */
    @droiduin.Internal
    public static NsdManager getInstance() {
        NsdManager m = sInstance;
        if (m == null) {
            synchronized (NsdManager.class) {
                m = sInstance;
                if (m == null) {
                    m = sInstance = new NsdManager();
                }
            }
        }
        return m;
    }

    public void discoverServices(String p0, int p1, NsdManager.DiscoveryListener p2) {
        discoverServices(p0, p1, (android.net.Network) null, Runnable::run, p2);
    }

    public void discoverServices(String p0, int p1, android.net.Network p2, Executor p3,
            NsdManager.DiscoveryListener p4) {
        if (android.text.TextUtils.isEmpty(p0)) {
            throw new IllegalArgumentException("Service type cannot be empty");
        }
        checkProtocol(p1);
        startDiscovery(p0, p3, p4);
    }

    public void discoverServices(DiscoveryRequest p0, Executor p1,
            NsdManager.DiscoveryListener p2) {
        throw new droiduin.NotImplemented("android.net.nsd.NsdManager#discoverServices(android.net.nsd.DiscoveryRequest,java.util.concurrent.Executor,android.net.nsd.NsdManager.DiscoveryListener)");
    }

    public void discoverServices(String p0, int p1, android.net.NetworkRequest p2, Executor p3,
            NsdManager.DiscoveryListener p4) {
        if (android.text.TextUtils.isEmpty(p0)) {
            throw new IllegalArgumentException("Service type cannot be empty");
        }
        Objects.requireNonNull(p2, "NetworkRequest cannot be null");
        checkProtocol(p1);
        startDiscovery(p0, p3, p4);
    }

    private void startDiscovery(String serviceType, Executor executor,
            DiscoveryListener listener) {
        put(listener, new Request(executor, serviceType, null));
        post(executor, () -> listener.onDiscoveryStarted(serviceType));
    }

    public void registerService(NsdServiceInfo p0, int p1, NsdManager.RegistrationListener p2) {
        registerService(p0, p1, Runnable::run, p2);
    }

    public void registerService(NsdServiceInfo p0, int p1, Executor p2,
            NsdManager.RegistrationListener p3) {
        checkServiceInfoForRegistration(p0);
        checkProtocol(p1);
        // Pending: no network to probe and announce on.
        put(p3, new Request(p2, null, p0));
    }

    public void registerServiceInfoCallback(NsdServiceInfo p0, Executor p1,
            NsdManager.ServiceInfoCallback p2) {
        checkServiceInfoForResolution(p0);
        put(p2, new Request(p1, null, p0));
    }

    @Deprecated
    public void resolveService(NsdServiceInfo p0, NsdManager.ResolveListener p1) {
        resolveService(p0, Runnable::run, p1);
    }

    @Deprecated
    public void resolveService(NsdServiceInfo p0, Executor p1, NsdManager.ResolveListener p2) {
        checkServiceInfoForResolution(p0);
        // Pending: nothing answers.
        put(p2, new Request(p1, null, p0));
    }

    public void stopServiceDiscovery(NsdManager.DiscoveryListener p0) {
        Request r = remove(p0);
        post(r.executor(), () -> p0.onDiscoveryStopped(r.serviceType()));
    }

    public void stopServiceResolution(NsdManager.ResolveListener p0) {
        Request r = remove(p0);
        post(r.executor(), () -> p0.onResolutionStopped(r.serviceInfo()));
    }

    public void unregisterService(NsdManager.RegistrationListener p0) {
        Request r = remove(p0);
        post(r.executor(), () -> p0.onServiceUnregistered(r.serviceInfo()));
    }

    public void unregisterServiceInfoCallback(NsdManager.ServiceInfoCallback p0) {
        Request r = remove(p0);
        post(r.executor(), p0::onServiceInfoCallbackUnregistered);
    }

    /** AOSP putListener: the listener must not serve another request. */
    private void put(Object listener, Request request) {
        Objects.requireNonNull(listener, "listener cannot be null");
        Objects.requireNonNull(request.executor(), "executor cannot be null");
        synchronized (mListeners) {
            if (mListeners.containsKey(listener)) {
                throw new IllegalArgumentException("listener already in use");
            }
            mListeners.put(listener, request);
        }
    }

    /** AOSP getListenerKey, then the service's success reply removing the listener. */
    private Request remove(Object listener) {
        Objects.requireNonNull(listener, "listener cannot be null");
        synchronized (mListeners) {
            Request r = mListeners.remove(listener);
            if (r == null) {
                throw new IllegalArgumentException("listener not registered");
            }
            return r;
        }
    }

    /** A callback, from this manager's thread, as AOSP's ServiceHandler runs them. */
    private void post(Executor executor, Runnable callback) {
        mHandler.post(() -> executor.execute(callback));
    }

    private static void checkProtocol(int protocolType) {
        if (protocolType != PROTOCOL_DNS_SD) {
            throw new IllegalArgumentException("Unsupported protocol");
        }
    }

    private static void checkServiceInfoForResolution(NsdServiceInfo serviceInfo) {
        Objects.requireNonNull(serviceInfo, "NsdServiceInfo cannot be null");
        if (android.text.TextUtils.isEmpty(serviceInfo.getServiceName())) {
            throw new IllegalArgumentException("Service name cannot be empty");
        }
        if (android.text.TextUtils.isEmpty(serviceInfo.getServiceType())) {
            throw new IllegalArgumentException("Service type cannot be empty");
        }
    }

    /** AOSP checkServiceInfoForRegistration, with its service, host and key checks. */
    private static void checkServiceInfoForRegistration(NsdServiceInfo serviceInfo) {
        Objects.requireNonNull(serviceInfo, "NsdServiceInfo cannot be null");
        boolean hasName = !android.text.TextUtils.isEmpty(serviceInfo.getServiceName());
        boolean hasType = !android.text.TextUtils.isEmpty(serviceInfo.getServiceType());
        int port = serviceInfo.getPort();
        boolean noService = !hasName && !hasType && port == 0;
        if (!noService) {
            if (!hasName || !hasType) {
                throw new IllegalArgumentException(
                        "The service name or the service type is missing");
            }
            if (port < 0) {
                throw new IllegalArgumentException("Invalid port");
            }
        }
        boolean customHost = !android.text.TextUtils.isEmpty(serviceInfo.getHostname());
        boolean noAddress = serviceInfo.getHostAddresses().isEmpty();
        byte[] key = serviceInfo.getPublicKey();
        if (key != null) {
            if (key.length < 4) {
                throw new IllegalArgumentException(
                        "The public key should be at least 4 bytes long");
            }
            if (key[2] != DNSSEC_PROTOCOL) {
                throw new IllegalArgumentException("The public key's protocol (" + key[2]
                        + ") is invalid. It should be DNSSEC_PROTOCOL (3)");
            }
        }
        if (noService && !customHost) {
            throw new IllegalArgumentException("Nothing to register");
        }
        if (key == null) {
            if (!noService && port == 0) {
                throw new IllegalArgumentException("The port is missing");
            }
            if (noService && customHost && noAddress) {
                throw new IllegalArgumentException(
                        "The host addresses must be specified unless there is a service");
            }
        }
    }

    public static interface DiscoveryListener {
        public void onDiscoveryStarted(String p0);
        public void onDiscoveryStopped(String p0);
        public void onServiceFound(NsdServiceInfo p0);
        public void onServiceLost(NsdServiceInfo p0);
        public void onStartDiscoveryFailed(String p0, int p1);
        public void onStopDiscoveryFailed(String p0, int p1);
    }

    public static interface RegistrationListener {
        public void onRegistrationFailed(NsdServiceInfo p0, int p1);
        public void onServiceRegistered(NsdServiceInfo p0);
        public void onServiceUnregistered(NsdServiceInfo p0);
        public void onUnregistrationFailed(NsdServiceInfo p0, int p1);
    }

    public static interface ResolveListener {
        public default void onResolutionStopped(NsdServiceInfo p0) {
        }
        public void onResolveFailed(NsdServiceInfo p0, int p1);
        public void onServiceResolved(NsdServiceInfo p0);
        public default void onStopResolutionFailed(NsdServiceInfo p0, int p1) {
        }
    }

    public static interface ServiceInfoCallback {
        public void onServiceInfoCallbackRegistrationFailed(int p0);
        public void onServiceInfoCallbackUnregistered();
        public void onServiceLost();
        public void onServiceUpdated(NsdServiceInfo p0);
    }
}
