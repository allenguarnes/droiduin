package android.os;

/**
 * The device's vibrators: none on the host ({@link #get}); vibrations are dropped. Game
 * controllers that rumble have their own ({@code android.hardware.input.InputDeviceVibratorManager}).
 * Combined vibrations are dropped everywhere.
 */
public abstract class VibratorManager {
    private static final VibratorManager NONE = new VibratorManager() {
        @Override
        public void cancel() {
        }

        @Override
        public Vibrator getDefaultVibrator() {
            return Vibrator.NONE;
        }

        @Override
        public Vibrator getVibrator(int id) {
            return Vibrator.NONE;
        }

        @Override
        public int[] getVibratorIds() {
            return new int[0];
        }
    };

    @droiduin.Internal
    public VibratorManager() {
    }

    /** The {@code vibrator_manager} service. */
    @droiduin.Internal
    public static VibratorManager get() {
        return NONE;
    }

    /** The {@code vibrator} service. */
    @droiduin.Internal
    public static Vibrator defaultVibrator() {
        return Vibrator.NONE;
    }

    public abstract void cancel();
    public abstract android.os.Vibrator getDefaultVibrator();
    public abstract android.os.Vibrator getVibrator(int p0);
    public abstract int[] getVibratorIds();
    public final void vibrate(android.os.CombinedVibration p0) {
    }
    public final void vibrate(android.os.CombinedVibration p0, android.os.VibrationAttributes p1) {
    }
}
