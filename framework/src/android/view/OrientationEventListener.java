package android.view;

/**
 * Device orientation from the accelerometer. The host has no sensors, so
 * {@link #canDetectOrientation} is false and {@link #enable} never leads to
 * {@link #onOrientationChanged}: as AOSP on a device without an accelerometer.
 */
public abstract class OrientationEventListener {
    public static final int ORIENTATION_UNKNOWN = -1;

    private final android.hardware.Sensor mSensor;

    public OrientationEventListener(android.content.Context p0) {
        this(p0, android.hardware.SensorManager.SENSOR_DELAY_NORMAL);
    }
    public OrientationEventListener(android.content.Context p0, int p1) {
        android.hardware.SensorManager sensors =
                p0.getSystemService(android.hardware.SensorManager.class);
        mSensor = sensors != null
                ? sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) : null;
    }
    public boolean canDetectOrientation() {
        return mSensor != null;
    }
    public void disable() {
    }
    public void enable() {
        if (mSensor == null) {
            android.util.Log.w("OrientationEventListener",
                    "Cannot detect sensors. Not enabled");
        }
    }
    public abstract void onOrientationChanged(int p0);
}
