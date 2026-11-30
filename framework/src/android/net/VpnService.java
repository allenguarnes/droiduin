/*
 * Copyright (C) 2011 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/net/VpnService.java @ android-15.0.0_r36

package android.net;

import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * An app's VPN, scoped to Droiduin's apps as Android scopes it to the device's (natives in
 * {@code crates/droiduin/src/natives/vpn.rs}; the design in
 * {@code crates/droiduin/src/sandbox/net/vpn}).
 *
 * <p>{@link #prepare} asks whether the user consented (stored with the app's permissions;
 * the hub can take it back); without consent it returns the intent of Android's confirmation
 * dialog, which {@code startActivityForResult} turns into Droiduin's dialog outside the app
 * ({@code droiduin.app.ActivityTask}). {@link Builder#establish} has the system make the
 * tunnel ({@code tun0}, raw IP packets, non-blocking unless {@link Builder#setBlocking}) in a
 * network namespace of the VPN's own, through which the apps it covers then connect; the
 * VPN app's own sockets never go into its tunnel, so {@link #protect} only checks its
 * argument. When another app's VPN takes over or the user takes the consent back, the
 * tunnel's descriptor fails and {@link #onRevoke} runs on the main thread.
 */
public class VpnService extends Service {
    static {
        droiduin.Native.bind(VpnService.class);
    }

    private static final String TAG = "VpnService";

    public static final String SERVICE_INTERFACE = "android.net.VpnService";
    public static final String SERVICE_META_DATA_SUPPORTS_ALWAYS_ON =
            "android.net.VpnService.SUPPORTS_ALWAYS_ON";

    /** {@code VpnConfig.getIntentForConfirmation}'s component. */
    static final ComponentName CONFIRM_DIALOG = new ComponentName("com.android.vpndialogs",
            "com.android.vpndialogs.ConfirmDialog");

    public VpnService() {}

    /**
     * Null if the app may run its VPN (the user consented before; it becomes the VPN app, so
     * another app's VPN is revoked), else the intent to ask the user with.
     */
    public static Intent prepare(Context context) {
        if (nPrepare()) {
            return null;
        }
        return new Intent().setComponent(CONFIRM_DIALOG);
    }

    /** Whether {@code intent} is {@link #prepare}'s confirmation. */
    @droiduin.Internal
    public static boolean isConfirmation(Intent intent) {
        return CONFIRM_DIALOG.equals(intent.getComponent());
    }

    /** Asks the user (blocking until they answer); whether they agreed. */
    @droiduin.Internal
    public static boolean confirm() {
        return nConfirm();
    }

    public boolean protect(int socket) {
        return nIsSocket(socket);
    }

    public boolean protect(Socket socket) {
        return protectObject(ParcelFileDescriptor.fromSocket(socket));
    }

    public boolean protect(DatagramSocket socket) {
        return protectObject(ParcelFileDescriptor.fromDatagramSocket(socket));
    }

    private boolean protectObject(ParcelFileDescriptor fd) {
        if (fd == null) {
            return false;
        }
        try (fd) {
            return protect(fd.getFd());
        } catch (java.io.IOException e) {
            return false;
        }
    }

    public boolean setUnderlyingNetworks(Network[] networks) {
        return true;
    }

    public final boolean isAlwaysOn() {
        return false;
    }

    public final boolean isLockdownEnabled() {
        return false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (intent != null && SERVICE_INTERFACE.equals(intent.getAction())) {
            return new Callback();
        }
        return null;
    }

    public void onRevoke() {
        stopSelf();
    }

    /** The system's revocation, as AOSP's binder for {@link #SERVICE_INTERFACE}. */
    private class Callback extends Binder {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == IBinder.LAST_CALL_TRANSACTION) {
                onRevoke();
                return true;
            }
            return false;
        }
    }

    /** Calls {@link #onRevoke} on the main thread when the VPN just established is revoked. */
    private void watchRevocation() {
        Thread thread = new Thread(() -> {
            String how = nWait();
            Log.i(TAG, "VPN " + how);
            if ("revoked".equals(how)) {
                new Handler(Looper.getMainLooper()).post(this::onRevoke);
            }
        }, "VpnRevocation");
        thread.setDaemon(true);
        thread.start();
    }

    private static void check(InetAddress address, int prefixLength) {
        if (address.isLoopbackAddress()) {
            throw new IllegalArgumentException("Bad address");
        }
        if (address instanceof Inet4Address) {
            if (prefixLength < 0 || prefixLength > 32) {
                throw new IllegalArgumentException("Bad prefixLength");
            }
        } else if (address instanceof Inet6Address) {
            if (prefixLength < 0 || prefixLength > 128) {
                throw new IllegalArgumentException("Bad prefixLength");
            }
        } else {
            throw new IllegalArgumentException("Unsupported family");
        }
    }

    private static void checkNonPrefixBytes(InetAddress address, int prefixLength) {
        IpPrefix prefix = new IpPrefix(address, prefixLength);
        if (!prefix.getAddress().equals(address)) {
            throw new IllegalArgumentException("Bad address");
        }
    }

    /** The VPN's configuration, sent to the system as {@code key value} fields. */
    public class Builder {
        private String mSession;
        private int mMtu;
        private final List<String> mAddresses = new ArrayList<>();
        /** Each route's prefix, and whether it is included. */
        private final List<IpPrefix> mRoutes = new ArrayList<>();
        private final List<Boolean> mIncluded = new ArrayList<>();
        private final List<String> mDnsServers = new ArrayList<>();
        private final List<String> mSearchDomains = new ArrayList<>();
        private List<String> mAllowed;
        private List<String> mDisallowed;
        private boolean mAllowIPv4;
        private boolean mAllowIPv6;
        private boolean mBlocking;
        private boolean mMetered = true;
        private boolean mBypass;

        public Builder() {}

        public Builder setSession(String session) {
            mSession = session;
            return this;
        }

        public Builder setConfigureIntent(PendingIntent intent) {
            return this;
        }

        public Builder setMtu(int mtu) {
            if (mtu <= 0) {
                throw new IllegalArgumentException("Bad mtu");
            }
            mMtu = mtu;
            return this;
        }

        public Builder setHttpProxy(ProxyInfo proxyInfo) {
            return this;
        }

        public Builder addAddress(InetAddress address, int prefixLength) {
            check(address, prefixLength);
            if (address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("Bad address");
            }
            mAddresses.add(address.getHostAddress() + "/" + prefixLength);
            return this;
        }

        public Builder addAddress(String address, int prefixLength) {
            return addAddress(numeric(address), prefixLength);
        }

        private Builder addRoute(IpPrefix prefix, boolean include) {
            check(prefix.getAddress(), prefix.getPrefixLength());
            int index = mRoutes.indexOf(prefix);
            if (index == -1) {
                mRoutes.add(prefix);
                mIncluded.add(include);
            } else {
                mIncluded.set(index, include);
            }
            return this;
        }

        public Builder addRoute(InetAddress address, int prefixLength) {
            checkNonPrefixBytes(address, prefixLength);
            return addRoute(new IpPrefix(address, prefixLength), true);
        }

        public Builder addRoute(IpPrefix prefix) {
            return addRoute(prefix, true);
        }

        public Builder addRoute(String address, int prefixLength) {
            return addRoute(numeric(address), prefixLength);
        }

        public Builder excludeRoute(IpPrefix prefix) {
            return addRoute(prefix, false);
        }

        public Builder addDnsServer(InetAddress address) {
            if (address.isLoopbackAddress() || address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("Bad address");
            }
            mDnsServers.add(address.getHostAddress());
            return this;
        }

        public Builder addDnsServer(String address) {
            return addDnsServer(numeric(address));
        }

        public Builder addSearchDomain(String domain) {
            mSearchDomains.add(domain);
            return this;
        }

        public Builder allowFamily(int family) {
            if (family == android.system.OsConstants.AF_INET) {
                mAllowIPv4 = true;
            } else if (family == android.system.OsConstants.AF_INET6) {
                mAllowIPv6 = true;
            } else {
                throw new IllegalArgumentException(family + " is neither "
                        + android.system.OsConstants.AF_INET + " nor "
                        + android.system.OsConstants.AF_INET6);
            }
            return this;
        }

        /** As AOSP's: any installed app, whether this app sees it or not. */
        private void verifyApp(String packageName) throws PackageManager.NameNotFoundException {
            if (!nInstalled(packageName)) {
                throw new PackageManager.NameNotFoundException(packageName);
            }
        }

        public Builder addAllowedApplication(String packageName)
                throws PackageManager.NameNotFoundException {
            if (mDisallowed != null) {
                throw new UnsupportedOperationException("addDisallowedApplication already called");
            }
            verifyApp(packageName);
            if (mAllowed == null) {
                mAllowed = new ArrayList<>();
            }
            mAllowed.add(packageName);
            return this;
        }

        public Builder addDisallowedApplication(String packageName)
                throws PackageManager.NameNotFoundException {
            if (mAllowed != null) {
                throw new UnsupportedOperationException("addAllowedApplication already called");
            }
            verifyApp(packageName);
            if (mDisallowed == null) {
                mDisallowed = new ArrayList<>();
            }
            mDisallowed.add(packageName);
            return this;
        }

        public Builder allowBypass() {
            mBypass = true;
            return this;
        }

        public Builder setBlocking(boolean blocking) {
            mBlocking = blocking;
            return this;
        }

        public Builder setUnderlyingNetworks(Network[] networks) {
            return this;
        }

        public Builder setMetered(boolean isMetered) {
            mMetered = isMetered;
            return this;
        }

        /**
         * The tunnel, or null when the app isn't prepared (the user's consent is missing or
         * was taken back). As AOSP's, the service must require {@code BIND_VPN_SERVICE} and at
         * least one address must be given.
         */
        public ParcelFileDescriptor establish() {
            String service = VpnService.this.getClass().getName();
            ServiceInfo info;
            try {
                info = getPackageManager().getServiceInfo(
                        new ComponentName(VpnService.this, VpnService.this.getClass()), 0);
            } catch (PackageManager.NameNotFoundException e) {
                throw new SecurityException("Cannot find " + service);
            }
            if (!android.Manifest.permission.BIND_VPN_SERVICE.equals(info.permission)) {
                throw new SecurityException(service + " does not require "
                        + android.Manifest.permission.BIND_VPN_SERVICE);
            }
            if (mAddresses.isEmpty()) {
                throw new IllegalArgumentException("At least one address must be specified");
            }
            ArrayList<String> fields = new ArrayList<>();
            if (mSession != null) {
                fields.add("session " + mSession.replace('\0', ' '));
            }
            if (mMtu > 0) {
                fields.add("mtu " + mMtu);
            }
            for (String a : mAddresses) {
                fields.add("address " + a);
            }
            for (int i = 0; i < mRoutes.size(); i++) {
                fields.add((mIncluded.get(i) ? "route " : "exclude ") + mRoutes.get(i));
            }
            for (String d : mDnsServers) {
                fields.add("dns " + d);
            }
            for (String s : mSearchDomains) {
                fields.add("search " + s);
            }
            if (mAllowed != null) {
                for (String p : mAllowed) {
                    fields.add("allowed " + p);
                }
            }
            if (mDisallowed != null) {
                for (String p : mDisallowed) {
                    fields.add("disallowed " + p);
                }
            }
            if (mAllowIPv4) {
                fields.add("family 4");
            }
            if (mAllowIPv6) {
                fields.add("family 6");
            }
            if (mBlocking) {
                fields.add("blocking");
            }
            if (mMetered) {
                fields.add("metered");
            }
            if (mBypass) {
                fields.add("bypass");
            }
            int fd = nEstablish(fields.toArray(new String[0]));
            if (fd < 0) {
                Log.w(TAG, "Not prepared: no VPN for " + getPackageName());
                return null;
            }
            Log.i(TAG, "VPN established for " + getPackageName());
            watchRevocation();
            return ParcelFileDescriptor.adoptFd(fd);
        }
    }

    /** {@code InetAddress.parseNumericAddress}: a literal address, never a lookup. */
    private static InetAddress numeric(String address) {
        boolean literal = address != null && !address.isEmpty() && (address.indexOf(':') >= 0
                || address.chars().allMatch(c -> c == '.' || (c >= '0' && c <= '9')));
        if (literal) {
            try {
                return InetAddress.getByName(address);
            } catch (java.net.UnknownHostException e) {
                // Malformed.
            }
        }
        throw new IllegalArgumentException("Not a numeric address: " + address);
    }

    private static native boolean nPrepare();
    private static native boolean nConfirm();
    private static native boolean nInstalled(String packageName);
    private static native int nEstablish(String[] fields);
    private static native String nWait();
    private static native boolean nIsSocket(int fd);
}
