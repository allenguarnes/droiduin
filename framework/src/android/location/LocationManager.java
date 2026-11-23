package android.location;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import droiduin.location.HostLocation;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Location providers backed by the desktop's location service (GeoClue2, see
 * {@link HostLocation}), or by the stand-in place the user set in the hub when the app's
 * location permission is "Allow privately" ({@link droiduin.app.Permissions}).
 *
 * <p>The stand-in acts as an exact source that is always there: every provider is enabled
 * (gps for fine apps only), the last location is the place, and a request gets it as its one
 * fix. Fine apps get the place itself (10 m accuracy); coarse-only apps get it snapped to a
 * 0.02° grid (about 2 km) with 2 km accuracy, like Android's coarse fudging.
 *
 * <p>The four AOSP providers always exist. With GeoClue, {@code network}, {@code fused} and
 * {@code passive} are enabled for apps that hold a location permission, and {@code gps} when
 * GeoClue can be exact and the app holds {@code ACCESS_FINE_LOCATION}. Fine apps ask GeoClue
 * for its exact level, coarse-only apps for city level. Without GeoClue no provider is
 * enabled and there is no last known location. No GNSS: status callbacks register and never
 * fire.
 */
public class LocationManager {
    public static final String ACTION_GNSS_CAPABILITIES_CHANGED = "android.location.action.GNSS_CAPABILITIES_CHANGED";
    public static final String EXTRA_GNSS_CAPABILITIES = "android.location.extra.GNSS_CAPABILITIES";
    public static final String EXTRA_LOCATION_ENABLED = "android.location.extra.LOCATION_ENABLED";
    public static final String EXTRA_PROVIDER_ENABLED = "android.location.extra.PROVIDER_ENABLED";
    public static final String EXTRA_PROVIDER_NAME = "android.location.extra.PROVIDER_NAME";
    public static final String FUSED_PROVIDER = "fused";
    public static final String GPS_PROVIDER = "gps";
    public static final String KEY_FLUSH_COMPLETE = "flushComplete";
    public static final String KEY_LOCATIONS = "locations";
    public static final String KEY_LOCATION_CHANGED = "location";
    public static final String KEY_PROVIDER_ENABLED = "providerEnabled";
    public static final String KEY_PROXIMITY_ENTERING = "entering";
    public static final String KEY_STATUS_CHANGED = "status";
    public static final String MODE_CHANGED_ACTION = "android.location.MODE_CHANGED";
    public static final String NETWORK_PROVIDER = "network";
    public static final String PASSIVE_PROVIDER = "passive";
    public static final String PROVIDERS_CHANGED_ACTION = "android.location.PROVIDERS_CHANGED";

    /** AOSP's {@code MAX_CURRENT_LOCATION_AGE_MS} and current-location timeout. */
    private static final long MAX_CURRENT_LOCATION_AGE_MS = 30_000;
    private static final long GET_CURRENT_LOCATION_TIMEOUT_MS = 30_000;

    private static final List<LocationProvider> PROVIDERS = List.of(
            new LocationProvider(PASSIVE_PROVIDER, Criteria.ACCURACY_COARSE, Criteria.POWER_LOW, false),
            new LocationProvider(NETWORK_PROVIDER, Criteria.ACCURACY_COARSE, Criteria.POWER_LOW, false),
            new LocationProvider(FUSED_PROVIDER, Criteria.ACCURACY_FINE, Criteria.POWER_LOW, false),
            new LocationProvider(GPS_PROVIDER, Criteria.ACCURACY_FINE, Criteria.POWER_HIGH, true));

    /** Every app's registrations, so any manager instance removes them. */
    private static final ArrayList<Registration> sRegistrations = new ArrayList<>();

    private final Context mContext;

    LocationManager(Context context) {
        mContext = context;
    }

    @droiduin.Internal
    public static LocationManager create(Context context) {
        return new LocationManager(context);
    }

    // Permissions and providers.

    private boolean granted(String permission) {
        return mContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean fine() {
        return granted(Manifest.permission.ACCESS_FINE_LOCATION);
    }

    /** The GeoClue level the app's permissions allow; 0 without a location permission. */
    private int permittedLevel() {
        if (fine()) return HostLocation.LEVEL_EXACT;
        return granted(Manifest.permission.ACCESS_COARSE_LOCATION) ? HostLocation.LEVEL_CITY : 0;
    }

    private void checkPermission() {
        if (permittedLevel() == 0) {
            throw new SecurityException("uid " + android.os.Process.myUid()
                    + " does not have " + Manifest.permission.ACCESS_COARSE_LOCATION + " or "
                    + Manifest.permission.ACCESS_FINE_LOCATION + ".");
        }
    }

    /** Whether the app gets the stand-in place instead of its real location. */
    private boolean standIn() {
        return droiduin.app.Permissions.isPrivate(mContext, droiduin.app.Permissions.LOCATION);
    }

    /**
     * GeoClue's level (the stand-in counts as exact), or -1 without it; GeoClue is never
     * asked without a permission.
     */
    private int availableLevel() {
        if (permittedLevel() == 0) return -1;
        return standIn() ? HostLocation.LEVEL_EXACT : HostLocation.availableLevel();
    }

    /** The stand-in place as a fresh fix, at the app's accuracy. */
    private Location standInFix() {
        double[] place = droiduin.app.Permissions.standInPlace();
        Location fix = new Location(FUSED_PROVIDER);
        if (fine()) {
            fix.setLatitude(place[0]);
            fix.setLongitude(place[1]);
            fix.setAccuracy(10f);
        } else {
            fix.setLatitude(Math.round(place[0] * 50) / 50.0);
            fix.setLongitude(Math.round(place[1] * 50) / 50.0);
            fix.setAccuracy(2000f);
        }
        fix.setTime(System.currentTimeMillis());
        fix.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        return fix;
    }

    /** The last location: the stand-in, or GeoClue's last fix. */
    private Location last() {
        if (standIn()) return standInFix();
        Location last = HostLocation.last();
        if (last != null) droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.LOCATION);
        return last;
    }

    private static void checkProvider(String provider) {
        if (provider == null) throw new IllegalArgumentException("invalid null provider");
    }

    private boolean enabled(String provider) {
        int available = availableLevel();
        if (available <= 0) return false;
        return switch (provider) {
            case GPS_PROVIDER -> available >= HostLocation.LEVEL_EXACT && fine();
            case NETWORK_PROVIDER, FUSED_PROVIDER, PASSIVE_PROVIDER -> true;
            default -> false;
        };
    }

    public List<String> getAllProviders() {
        return getProviders(false);
    }

    public List<String> getProviders(boolean enabledOnly) {
        return getProviders(null, enabledOnly);
    }

    public List<String> getProviders(Criteria criteria, boolean enabledOnly) {
        ArrayList<String> names = new ArrayList<>();
        for (LocationProvider p : PROVIDERS) {
            if (enabledOnly && !enabled(p.getName())) continue;
            if (criteria != null && !p.meetsCriteria(criteria)) continue;
            names.add(p.getName());
        }
        return names;
    }

    public String getBestProvider(Criteria criteria, boolean enabledOnly) {
        List<String> names = getProviders(criteria, enabledOnly);
        if (names.isEmpty()) names = getProviders(null, enabledOnly);
        if (names.isEmpty()) return null;
        for (String preferred : new String[] {FUSED_PROVIDER, GPS_PROVIDER, NETWORK_PROVIDER}) {
            if (names.contains(preferred)) return preferred;
        }
        return names.get(0);
    }

    public LocationProvider getProvider(String name) {
        checkProvider(name);
        for (LocationProvider p : PROVIDERS) {
            if (p.getName().equals(name)) return p;
        }
        return null;
    }

    public boolean hasProvider(String provider) {
        checkProvider(provider);
        return getProvider(provider) != null;
    }

    public boolean isProviderEnabled(String provider) {
        checkProvider(provider);
        return enabled(provider);
    }

    public boolean isLocationEnabled() {
        return availableLevel() > 0;
    }

    public Location getLastKnownLocation(String provider) {
        checkProvider(provider);
        checkPermission();
        if (!enabled(provider)) return null;
        Location last = last();
        if (last != null) last.setProvider(provider);
        return last;
    }

    // Current location.

    public void getCurrentLocation(String provider, CancellationSignal cancellationSignal,
            Executor executor, Consumer<Location> consumer) {
        getCurrentLocation(provider,
                new LocationRequest.Builder(0).setQuality(provider.equals(GPS_PROVIDER)
                        ? LocationRequest.QUALITY_HIGH_ACCURACY
                        : LocationRequest.QUALITY_BALANCED_POWER_ACCURACY).build(),
                cancellationSignal, executor, consumer);
    }

    public void getCurrentLocation(String provider, LocationRequest request,
            CancellationSignal cancellationSignal, Executor executor,
            Consumer<Location> consumer) {
        checkProvider(provider);
        checkPermission();
        if (cancellationSignal != null && cancellationSignal.isCanceled()) return;
        Location last = enabled(provider) ? last() : null;
        if (!enabled(provider) || (last != null
                && SystemClock.elapsedRealtime() - last.getElapsedRealtimeMillis()
                        < MAX_CURRENT_LOCATION_AGE_MS)) {
            if (last != null) last.setProvider(provider);
            executor.execute(() -> consumer.accept(last));
            return;
        }
        long timeout = Math.min(request.getDurationMillis(), GET_CURRENT_LOCATION_TIMEOUT_MS);
        LocationRequest once = new LocationRequest.Builder(0).setQuality(request.getQuality())
                .setMaxUpdates(1).setDurationMillis(timeout).build();
        Registration r = new Registration(this, provider, once, executor, null, null, consumer);
        register(r);
        if (cancellationSignal != null) cancellationSignal.setOnCancelListener(() -> unregister(r));
    }

    // Updates.

    private static LocationRequest legacyRequest(String provider, long minTimeMs,
            float minDistanceM, boolean single) {
        LocationRequest.Builder b;
        if (PASSIVE_PROVIDER.equals(provider)) {
            b = new LocationRequest.Builder(LocationRequest.PASSIVE_INTERVAL);
        } else {
            b = new LocationRequest.Builder(minTimeMs).setMinUpdateIntervalMillis(minTimeMs)
                    .setQuality(GPS_PROVIDER.equals(provider)
                            ? LocationRequest.QUALITY_HIGH_ACCURACY
                            : LocationRequest.QUALITY_BALANCED_POWER_ACCURACY);
        }
        b.setMinUpdateDistanceMeters(minDistanceM);
        if (single) b.setMaxUpdates(1).setDurationMillis(GET_CURRENT_LOCATION_TIMEOUT_MS);
        return b.build();
    }

    private static LocationRequest legacyRequest(Criteria criteria, long minTimeMs,
            float minDistanceM, boolean single) {
        LocationRequest.Builder b = new LocationRequest.Builder(minTimeMs)
                .setMinUpdateIntervalMillis(minTimeMs)
                .setMinUpdateDistanceMeters(minDistanceM)
                .setQuality(criteria.getAccuracy() == Criteria.ACCURACY_FINE
                        || criteria.getPowerRequirement() == Criteria.POWER_HIGH
                                ? LocationRequest.QUALITY_HIGH_ACCURACY
                                : LocationRequest.QUALITY_BALANCED_POWER_ACCURACY);
        if (single) b.setMaxUpdates(1).setDurationMillis(GET_CURRENT_LOCATION_TIMEOUT_MS);
        return b.build();
    }

    /** AOSP's executor for a looper: the calling thread's when null. */
    private static Executor looperExecutor(Looper looper) {
        Handler handler = looper == null ? new Handler() : new Handler(looper);
        return handler::post;
    }

    public void requestLocationUpdates(String provider, long minTimeMs, float minDistanceM,
            LocationListener listener) {
        requestLocationUpdates(provider, minTimeMs, minDistanceM, listener, null);
    }

    public void requestLocationUpdates(String provider, long minTimeMs, float minDistanceM,
            LocationListener listener, Looper looper) {
        requestLocationUpdates(provider, legacyRequest(provider, minTimeMs, minDistanceM, false),
                looperExecutor(looper), listener);
    }

    public void requestLocationUpdates(String provider, long minTimeMs, float minDistanceM,
            Executor executor, LocationListener listener) {
        requestLocationUpdates(provider, legacyRequest(provider, minTimeMs, minDistanceM, false),
                executor, listener);
    }

    public void requestLocationUpdates(long minTimeMs, float minDistanceM, Criteria criteria,
            LocationListener listener, Looper looper) {
        requestLocationUpdates(FUSED_PROVIDER,
                legacyRequest(criteria, minTimeMs, minDistanceM, false), looperExecutor(looper),
                listener);
    }

    public void requestLocationUpdates(long minTimeMs, float minDistanceM, Criteria criteria,
            Executor executor, LocationListener listener) {
        requestLocationUpdates(FUSED_PROVIDER,
                legacyRequest(criteria, minTimeMs, minDistanceM, false), executor, listener);
    }

    public void requestLocationUpdates(String provider, long minTimeMs, float minDistanceM,
            PendingIntent pendingIntent) {
        requestLocationUpdates(provider, legacyRequest(provider, minTimeMs, minDistanceM, false),
                pendingIntent);
    }

    public void requestLocationUpdates(long minTimeMs, float minDistanceM, Criteria criteria,
            PendingIntent pendingIntent) {
        requestLocationUpdates(FUSED_PROVIDER,
                legacyRequest(criteria, minTimeMs, minDistanceM, false), pendingIntent);
    }

    public void requestLocationUpdates(String provider, LocationRequest request,
            Executor executor, LocationListener listener) {
        checkProvider(provider);
        if (request == null || executor == null || listener == null) {
            throw new IllegalArgumentException("invalid null request, executor or listener");
        }
        register(new Registration(this, provider, request, executor, listener, null, null));
    }

    public void requestLocationUpdates(String provider, LocationRequest request,
            PendingIntent pendingIntent) {
        checkProvider(provider);
        if (request == null || pendingIntent == null) {
            throw new IllegalArgumentException("invalid null request or pending intent");
        }
        register(new Registration(this, provider, request, null, null, pendingIntent, null));
    }

    public void requestSingleUpdate(String provider, LocationListener listener, Looper looper) {
        requestLocationUpdates(provider, legacyRequest(provider, 0, 0, true),
                looperExecutor(looper), listener);
    }

    public void requestSingleUpdate(Criteria criteria, LocationListener listener, Looper looper) {
        requestLocationUpdates(FUSED_PROVIDER, legacyRequest(criteria, 0, 0, true),
                looperExecutor(looper), listener);
    }

    public void requestSingleUpdate(String provider, PendingIntent pendingIntent) {
        requestLocationUpdates(provider, legacyRequest(provider, 0, 0, true), pendingIntent);
    }

    public void requestSingleUpdate(Criteria criteria, PendingIntent pendingIntent) {
        requestLocationUpdates(FUSED_PROVIDER, legacyRequest(criteria, 0, 0, true),
                pendingIntent);
    }

    public void removeUpdates(LocationListener listener) {
        if (listener == null) throw new IllegalArgumentException("invalid null listener");
        for (Registration r : registrations()) {
            if (r.listener == listener) unregister(r);
        }
    }

    public void removeUpdates(PendingIntent pendingIntent) {
        if (pendingIntent == null) throw new IllegalArgumentException("invalid null pending intent");
        for (Registration r : registrations()) {
            if (pendingIntent.equals(r.pendingIntent)) unregister(r);
        }
    }

    public void requestFlush(String provider, LocationListener listener, int requestCode) {
        for (Registration r : registrations()) {
            if (r.listener == listener && r.provider.equals(provider)) {
                r.executor.execute(() -> listener.onFlushComplete(requestCode));
                return;
            }
        }
        throw new IllegalArgumentException("unregistered listener cannot be flushed");
    }

    public void requestFlush(String provider, PendingIntent pendingIntent, int requestCode) {
        for (Registration r : registrations()) {
            if (pendingIntent.equals(r.pendingIntent) && r.provider.equals(provider)) {
                r.send(new Intent().putExtra(KEY_FLUSH_COMPLETE, requestCode));
                return;
            }
        }
        throw new IllegalArgumentException("unregistered pending intent cannot be flushed");
    }

    public boolean sendExtraCommand(String provider, String command, Bundle extras) {
        checkProvider(provider);
        return false;
    }

    private static Registration[] registrations() {
        synchronized (sRegistrations) {
            return sRegistrations.toArray(new Registration[0]);
        }
    }

    /**
     * Adds a registration, replacing the same listener's or intent's earlier one as AOSP
     * does. Only registrations of enabled providers reach GeoClue.
     */
    private void register(Registration r) {
        checkPermission();
        for (Registration old : registrations()) {
            if ((r.listener != null && old.listener == r.listener)
                    || (r.pendingIntent != null && r.pendingIntent.equals(old.pendingIntent))) {
                unregister(old);
            }
        }
        synchronized (sRegistrations) {
            sRegistrations.add(r);
        }
        if (enabled(r.provider) && standIn()) {
            r.accept(standInFix());
        } else if (enabled(r.provider)) {
            boolean passive = PASSIVE_PROVIDER.equals(r.provider)
                    || r.request.getIntervalMillis() == LocationRequest.PASSIVE_INTERVAL;
            HostLocation.add(r, mContext.getPackageName(), permittedLevel(), passive);
            r.armTimeout();
        }
    }

    private static void unregister(Registration r) {
        synchronized (sRegistrations) {
            if (!sRegistrations.remove(r)) return;
        }
        r.cancelTimeout();
        HostLocation.remove(r, r.manager.mContext.getPackageName());
    }

    /** One request: a listener on an executor, a pending intent, or a current-location wait. */
    private static final class Registration implements Consumer<Location> {
        final LocationManager manager;
        final String provider;
        final LocationRequest request;
        final Executor executor;
        final LocationListener listener;
        final PendingIntent pendingIntent;
        /** For getCurrentLocation: gets the first fix, or null on timeout. */
        final Consumer<Location> current;
        private int mRemaining;
        private Location mLastDelivered;
        private Handler mTimeoutHandler;
        private final Runnable mTimeout = this::expire;

        Registration(LocationManager manager, String provider, LocationRequest request,
                Executor executor, LocationListener listener, PendingIntent pendingIntent,
                Consumer<Location> current) {
            this.manager = manager;
            this.provider = provider;
            this.request = request;
            this.executor = executor;
            this.listener = listener;
            this.pendingIntent = pendingIntent;
            this.current = current;
            mRemaining = request.getMaxUpdates();
        }

        void armTimeout() {
            if (request.getDurationMillis() == Long.MAX_VALUE) return;
            mTimeoutHandler = new Handler(Looper.getMainLooper());
            mTimeoutHandler.postDelayed(mTimeout, request.getDurationMillis());
        }

        void cancelTimeout() {
            if (mTimeoutHandler != null) mTimeoutHandler.removeCallbacks(mTimeout);
        }

        private void expire() {
            unregister(this);
            if (current != null) executor.execute(() -> current.accept(null));
        }

        /** A fix from the GeoClue thread (or the stand-in place). */
        @Override
        public void accept(Location fix) {
            fix.setProvider(provider);
            if (!manager.standIn()) {
                droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.LOCATION);
            }
            boolean last;
            synchronized (this) {
                if (mRemaining <= 0) return;
                if (mLastDelivered != null) {
                    long sinceMs = (fix.getElapsedRealtimeNanos()
                            - mLastDelivered.getElapsedRealtimeNanos()) / 1_000_000;
                    if (sinceMs < request.getMinUpdateIntervalMillis()) return;
                    if (fix.distanceTo(mLastDelivered) < request.getMinUpdateDistanceMeters()) {
                        return;
                    }
                }
                mLastDelivered = fix;
                last = --mRemaining == 0;
            }
            if (last) unregister(this);
            if (current != null) {
                executor.execute(() -> current.accept(fix));
            } else if (listener != null) {
                executor.execute(() -> listener.onLocationChanged(fix));
            } else {
                send(new Intent().putExtra(KEY_LOCATION_CHANGED, fix));
            }
        }

        void send(Intent extras) {
            try {
                pendingIntent.send(manager.mContext, 0, extras);
            } catch (PendingIntent.CanceledException e) {
                unregister(this);
            }
        }
    }

    // GNSS: none. Callbacks register and never fire.

    public boolean registerGnssStatusCallback(GnssStatus.Callback callback) {
        return true;
    }

    public boolean registerGnssStatusCallback(GnssStatus.Callback callback, Handler handler) {
        return true;
    }

    public boolean registerGnssStatusCallback(Executor executor, GnssStatus.Callback callback) {
        return true;
    }

    public void unregisterGnssStatusCallback(GnssStatus.Callback callback) {
    }

    public boolean addNmeaListener(OnNmeaMessageListener listener) {
        return true;
    }

    public boolean addNmeaListener(OnNmeaMessageListener listener, Handler handler) {
        return true;
    }

    public boolean addNmeaListener(Executor executor, OnNmeaMessageListener listener) {
        return true;
    }

    public void removeNmeaListener(OnNmeaMessageListener listener) {
    }

    public String getGnssHardwareModelName() {
        return null;
    }

    public int getGnssYearOfHardware() {
        return 0;
    }

    // Not implemented.

    public boolean addGpsStatusListener(GpsStatus.Listener p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#addGpsStatusListener(android.location.GpsStatus.Listener)");
    }
    public boolean addNmeaListener(GpsStatus.NmeaListener p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#addNmeaListener(android.location.GpsStatus.NmeaListener)");
    }
    public void addProximityAlert(double p0, double p1, float p2, long p3, PendingIntent p4) {
        throw new droiduin.NotImplemented("android.location.LocationManager#addProximityAlert(double,double,float,long,android.app.PendingIntent)");
    }
    public void addTestProvider(String p0, boolean p1, boolean p2, boolean p3, boolean p4, boolean p5, boolean p6, boolean p7, int p8, int p9) {
        throw new droiduin.NotImplemented("android.location.LocationManager#addTestProvider(java.lang.String,boolean,boolean,boolean,boolean,boolean,boolean,boolean,int,int)");
    }
    public void addTestProvider(String p0, android.location.provider.ProviderProperties p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#addTestProvider(java.lang.String,android.location.provider.ProviderProperties)");
    }
    public void addTestProvider(String p0, android.location.provider.ProviderProperties p1, java.util.Set<java.lang.String> p2) {
        throw new droiduin.NotImplemented("android.location.LocationManager#addTestProvider(java.lang.String,android.location.provider.ProviderProperties,java.util.Set)");
    }
    public void clearTestProviderEnabled(String p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#clearTestProviderEnabled(java.lang.String)");
    }
    public void clearTestProviderLocation(String p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#clearTestProviderLocation(java.lang.String)");
    }
    public void clearTestProviderStatus(String p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#clearTestProviderStatus(java.lang.String)");
    }
    public java.util.List<android.location.GnssAntennaInfo> getGnssAntennaInfos() {
        throw new droiduin.NotImplemented("android.location.LocationManager#getGnssAntennaInfos()");
    }
    public android.location.GnssCapabilities getGnssCapabilities() {
        throw new droiduin.NotImplemented("android.location.LocationManager#getGnssCapabilities()");
    }
    public android.location.GpsStatus getGpsStatus(android.location.GpsStatus p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#getGpsStatus(android.location.GpsStatus)");
    }
    public android.location.provider.ProviderProperties getProviderProperties(String p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#getProviderProperties(java.lang.String)");
    }
    public boolean registerAntennaInfoListener(Executor p0, android.location.GnssAntennaInfo.Listener p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerAntennaInfoListener(java.util.concurrent.Executor,android.location.GnssAntennaInfo.Listener)");
    }
    public boolean registerGnssMeasurementsCallback(android.location.GnssMeasurementsEvent.Callback p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssMeasurementsCallback(android.location.GnssMeasurementsEvent.Callback)");
    }
    public boolean registerGnssMeasurementsCallback(android.location.GnssMeasurementsEvent.Callback p0, Handler p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssMeasurementsCallback(android.location.GnssMeasurementsEvent.Callback,android.os.Handler)");
    }
    public boolean registerGnssMeasurementsCallback(Executor p0, android.location.GnssMeasurementsEvent.Callback p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssMeasurementsCallback(java.util.concurrent.Executor,android.location.GnssMeasurementsEvent.Callback)");
    }
    public boolean registerGnssMeasurementsCallback(android.location.GnssMeasurementRequest p0, Executor p1, android.location.GnssMeasurementsEvent.Callback p2) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssMeasurementsCallback(android.location.GnssMeasurementRequest,java.util.concurrent.Executor,android.location.GnssMeasurementsEvent.Callback)");
    }
    public boolean registerGnssNavigationMessageCallback(android.location.GnssNavigationMessage.Callback p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssNavigationMessageCallback(android.location.GnssNavigationMessage.Callback)");
    }
    public boolean registerGnssNavigationMessageCallback(android.location.GnssNavigationMessage.Callback p0, Handler p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssNavigationMessageCallback(android.location.GnssNavigationMessage.Callback,android.os.Handler)");
    }
    public boolean registerGnssNavigationMessageCallback(Executor p0, android.location.GnssNavigationMessage.Callback p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#registerGnssNavigationMessageCallback(java.util.concurrent.Executor,android.location.GnssNavigationMessage.Callback)");
    }
    public void removeGpsStatusListener(GpsStatus.Listener p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#removeGpsStatusListener(android.location.GpsStatus.Listener)");
    }
    public void removeNmeaListener(GpsStatus.NmeaListener p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#removeNmeaListener(android.location.GpsStatus.NmeaListener)");
    }
    public void removeProximityAlert(PendingIntent p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#removeProximityAlert(android.app.PendingIntent)");
    }
    public void removeTestProvider(String p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#removeTestProvider(java.lang.String)");
    }
    public void setTestProviderEnabled(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#setTestProviderEnabled(java.lang.String,boolean)");
    }
    public void setTestProviderLocation(String p0, Location p1) {
        throw new droiduin.NotImplemented("android.location.LocationManager#setTestProviderLocation(java.lang.String,android.location.Location)");
    }
    public void setTestProviderStatus(String p0, int p1, Bundle p2, long p3) {
        throw new droiduin.NotImplemented("android.location.LocationManager#setTestProviderStatus(java.lang.String,int,android.os.Bundle,long)");
    }
    public void unregisterAntennaInfoListener(android.location.GnssAntennaInfo.Listener p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#unregisterAntennaInfoListener(android.location.GnssAntennaInfo.Listener)");
    }
    public void unregisterGnssMeasurementsCallback(android.location.GnssMeasurementsEvent.Callback p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#unregisterGnssMeasurementsCallback(android.location.GnssMeasurementsEvent.Callback)");
    }
    public void unregisterGnssNavigationMessageCallback(android.location.GnssNavigationMessage.Callback p0) {
        throw new droiduin.NotImplemented("android.location.LocationManager#unregisterGnssNavigationMessageCallback(android.location.GnssNavigationMessage.Callback)");
    }
}
