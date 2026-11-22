package android.location;

/**
 * Fixed properties of one of the providers {@link LocationManager} offers. The criteria match
 * follows AOSP's {@code LocationProvider.propertiesMeetCriteria}.
 */
public class LocationProvider {
    public static final int AVAILABLE = 2;
    public static final int OUT_OF_SERVICE = 0;
    public static final int TEMPORARILY_UNAVAILABLE = 1;

    private final String mName;
    /** {@link Criteria#ACCURACY_FINE} or {@link Criteria#ACCURACY_COARSE}. */
    private final int mAccuracy;
    /** {@link Criteria#POWER_LOW} ... {@link Criteria#POWER_HIGH}. */
    private final int mPower;
    private final boolean mSatellite;

    LocationProvider(String name, int accuracy, int power, boolean satellite) {
        mName = name;
        mAccuracy = accuracy;
        mPower = power;
        mSatellite = satellite;
    }

    public String getName() {
        return mName;
    }

    public boolean meetsCriteria(Criteria criteria) {
        if (LocationManager.PASSIVE_PROVIDER.equals(mName)) return false;
        if (criteria.getAccuracy() != Criteria.NO_REQUIREMENT && criteria.getAccuracy() < mAccuracy) {
            return false;
        }
        if (criteria.getPowerRequirement() != Criteria.NO_REQUIREMENT
                && criteria.getPowerRequirement() < mPower) {
            return false;
        }
        if (criteria.isAltitudeRequired() && !supportsAltitude()) return false;
        if (criteria.isSpeedRequired() && !supportsSpeed()) return false;
        if (criteria.isBearingRequired() && !supportsBearing()) return false;
        return criteria.isCostAllowed() || !hasMonetaryCost();
    }

    public boolean requiresNetwork() {
        return !mSatellite && !LocationManager.PASSIVE_PROVIDER.equals(mName);
    }

    public boolean requiresSatellite() {
        return mSatellite;
    }

    public boolean requiresCell() {
        return false;
    }

    public boolean hasMonetaryCost() {
        return false;
    }

    /** Altitude, speed and heading come only when GeoClue's sources (GPS) report them. */
    public boolean supportsAltitude() {
        return mSatellite;
    }

    public boolean supportsSpeed() {
        return mSatellite;
    }

    public boolean supportsBearing() {
        return mSatellite;
    }

    public int getPowerRequirement() {
        return mPower;
    }

    public int getAccuracy() {
        return mAccuracy;
    }
}
