package droiduin.location;

import android.location.Location;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.function.Consumer;

/**
 * The machine's location service (GeoClue2 on the system bus, through the natives; the
 * {@code system} crate's {@code location_source} decides whether there is one) for the whole
 * process:
 * {@link android.location.LocationManager} registers a sink per active request.
 *
 * <p>The GeoClue client runs only while at least one active sink is registered, at the
 * highest accuracy level any of them asked for; passive sinks only see fixes others caused.
 * Fixes come on the natives' GeoClue thread. GeoClue's agent asks the user for consent.
 *
 * <p>Headless runs never touch the system bus: only {@code DROIDUIN_GEOCLUE_BUS} enables
 * them, and {@code DROIDUIN_HOST=none} without it means no GeoClue.
 */
public final class HostLocation {
    static {
        droiduin.Native.bind(HostLocation.class);
    }

    /** GeoClue accuracy levels ({@code GClueAccuracyLevel}). */
    public static final int LEVEL_CITY = 4;
    public static final int LEVEL_EXACT = 8;

    private static final boolean ENABLED = System.getenv("DROIDUIN_GEOCLUE_BUS") != null
            || (!Boolean.getBoolean("droiduin.headless")
                    && !"none".equals(System.getenv("DROIDUIN_HOST")));
    private static final int UNPROBED = -2;

    private static int sAvailable = UNPROBED;
    private static final ArrayList<Sink> sSinks = new ArrayList<>();
    /** Level the client was last started at; 0 while stopped. */
    private static int sStartedLevel;
    private static Location sLast;

    private record Sink(Consumer<Location> consumer, int level, boolean passive) {
    }

    private HostLocation() {
    }

    /**
     * The location service's accuracy level (0 none ... 8 exact), or -1 without one.
     * Probed once per process; call only for apps allowed the real location (the sandbox
     * hides GeoClue from others).
     */
    public static synchronized int availableLevel() {
        if (!ENABLED) return -1;
        if (sAvailable == UNPROBED) sAvailable = nAvailableLevel();
        return sAvailable;
    }

    /**
     * Tells the user, once per process, that app {@code packageName} ({@code label}) is allowed
     * the real location but there is no location service, and what to do instead: a
     * notification of Droiduin's own with the app's icon. Call only when
     * {@link #availableLevel} is -1.
     */
    public static void tellNoSource(String packageName, String label) {
        nTellNoSource(packageName, label);
    }

    /** The last fix, or null; a fresh object the caller may change. */
    public static synchronized Location last() {
        return sLast == null ? null : new Location(sLast);
    }

    /**
     * Adds a sink for every fix. An active one starts the client for {@code packageName}, at
     * the highest level of all active sinks.
     */
    public static synchronized void add(Consumer<Location> consumer, String packageName,
            int level, boolean passive) {
        sSinks.add(new Sink(consumer, level, passive));
        if (!passive) update(packageName);
    }

    public static synchronized void remove(Consumer<Location> consumer, String packageName) {
        if (sSinks.removeIf(s -> s.consumer() == consumer)) update(packageName);
    }

    /** Starts the client, restarts it at a new level, or stops it. */
    private static void update(String packageName) {
        int level = 0;
        for (Sink s : sSinks) {
            if (!s.passive()) level = Math.max(level, s.level());
        }
        if (level == sStartedLevel) return;
        sStartedLevel = level;
        if (level == 0) {
            nStop();
        } else {
            nStart(packageName, level);
        }
    }

    /** From the natives' GeoClue thread; NaN marks unknown values, -1 an unknown time. */
    static void onFix(double latitude, double longitude, double accuracy, double altitude,
            double speed, double heading, long timeMs) {
        Location fix = new Location("fused");
        fix.setLatitude(latitude);
        fix.setLongitude(longitude);
        fix.setAccuracy((float) accuracy);
        if (!Double.isNaN(altitude)) fix.setAltitude(altitude);
        if (!Double.isNaN(speed)) fix.setSpeed((float) speed);
        if (!Double.isNaN(heading)) fix.setBearing((float) heading);
        fix.setTime(timeMs > 0 ? timeMs : System.currentTimeMillis());
        fix.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        Object[] sinks;
        synchronized (HostLocation.class) {
            sLast = fix;
            sinks = sSinks.toArray();
        }
        for (Object s : sinks) {
            ((Sink) s).consumer().accept(new Location(fix));
        }
    }

    private static native int nAvailableLevel();

    private static native void nTellNoSource(String packageName, String label);

    private static native void nStart(String packageName, int level);

    private static native void nStop();
}
