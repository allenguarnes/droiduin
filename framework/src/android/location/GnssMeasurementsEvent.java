package android.location;

/**
 * A batch of raw GNSS measurements. There is no GNSS receiver, so no event is ever made or
 * delivered; a {@link Callback} registers and is never called (its methods are no-ops).
 */
public final class GnssMeasurementsEvent implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.location.GnssMeasurementsEvent> CREATOR = null;
    GnssMeasurementsEvent() {
    }
    public int describeContents() {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#describeContents()");
    }
    public android.location.GnssClock getClock() {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#getClock()");
    }
    public java.util.Collection<android.location.GnssAutomaticGainControl> getGnssAutomaticGainControls() {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#getGnssAutomaticGainControls()");
    }
    public java.util.Collection<android.location.GnssMeasurement> getMeasurements() {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#getMeasurements()");
    }
    public boolean hasIsFullTracking() {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#hasIsFullTracking()");
    }
    public boolean isFullTracking() {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#isFullTracking()");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent#writeToParcel(android.os.Parcel,int)");
    }
    public static final class Builder {
        public Builder() {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#<init>()");
        }
        public Builder(android.location.GnssMeasurementsEvent p0) {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#<init>(android.location.GnssMeasurementsEvent)");
        }
        public android.location.GnssMeasurementsEvent build() {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#build()");
        }
        public android.location.GnssMeasurementsEvent.Builder clearIsFullTracking() {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#clearIsFullTracking()");
        }
        public android.location.GnssMeasurementsEvent.Builder setClock(android.location.GnssClock p0) {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#setClock(android.location.GnssClock)");
        }
        public android.location.GnssMeasurementsEvent.Builder setGnssAutomaticGainControls(java.util.Collection<android.location.GnssAutomaticGainControl> p0) {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#setGnssAutomaticGainControls(java.util.Collection)");
        }
        public android.location.GnssMeasurementsEvent.Builder setIsFullTracking(boolean p0) {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#setIsFullTracking(boolean)");
        }
        public android.location.GnssMeasurementsEvent.Builder setMeasurements(java.util.Collection<android.location.GnssMeasurement> p0) {
            throw new droiduin.NotImplemented("android.location.GnssMeasurementsEvent.Builder#setMeasurements(java.util.Collection)");
        }
    }
    public abstract static class Callback {
        @Deprecated public static final int STATUS_LOCATION_DISABLED = 2;
        @Deprecated public static final int STATUS_NOT_ALLOWED = 3;
        @Deprecated public static final int STATUS_NOT_SUPPORTED = 0;
        @Deprecated public static final int STATUS_READY = 1;
        public Callback() {
        }
        public void onGnssMeasurementsReceived(android.location.GnssMeasurementsEvent p0) {
        }
        @Deprecated public void onStatusChanged(int p0) {
        }
    }
}
