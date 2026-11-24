package android.os;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Battery state from the host's system battery in {@code /sys/class/power_supply} (a
 * supply of type Battery whose scope is not Device, so a mouse's battery doesn't count). A
 * machine without one reports a full battery that is not charging. Properties sysfs doesn't
 * give read as unsupported ({@code Integer.MIN_VALUE}, {@code Long.MIN_VALUE}, null).
 */
public class BatteryManager {
    public static final String ACTION_CHARGING = "android.os.action.CHARGING";
    public static final String ACTION_DISCHARGING = "android.os.action.DISCHARGING";
    public static final int BATTERY_CAPACITY_LEVEL_CRITICAL = 1;
    public static final int BATTERY_CAPACITY_LEVEL_FULL = 5;
    public static final int BATTERY_CAPACITY_LEVEL_HIGH = 4;
    public static final int BATTERY_CAPACITY_LEVEL_LOW = 2;
    public static final int BATTERY_CAPACITY_LEVEL_NORMAL = 3;
    public static final int BATTERY_CAPACITY_LEVEL_UNKNOWN = 0;
    public static final int BATTERY_CAPACITY_LEVEL_UNSUPPORTED = -1;
    public static final int BATTERY_HEALTH_COLD = 7;
    public static final int BATTERY_HEALTH_DEAD = 4;
    public static final int BATTERY_HEALTH_GOOD = 2;
    public static final int BATTERY_HEALTH_OVERHEAT = 3;
    public static final int BATTERY_HEALTH_OVER_VOLTAGE = 5;
    public static final int BATTERY_HEALTH_UNKNOWN = 1;
    public static final int BATTERY_HEALTH_UNSPECIFIED_FAILURE = 6;
    public static final int BATTERY_PLUGGED_AC = 1;
    public static final int BATTERY_PLUGGED_DOCK = 8;
    public static final int BATTERY_PLUGGED_USB = 2;
    public static final int BATTERY_PLUGGED_WIRELESS = 4;
    public static final int BATTERY_PROPERTY_CAPACITY = 4;
    public static final int BATTERY_PROPERTY_CHARGE_COUNTER = 1;
    public static final int BATTERY_PROPERTY_CURRENT_AVERAGE = 3;
    public static final int BATTERY_PROPERTY_CURRENT_NOW = 2;
    public static final int BATTERY_PROPERTY_ENERGY_COUNTER = 5;
    public static final int BATTERY_PROPERTY_STATE_OF_HEALTH = 10;
    public static final int BATTERY_PROPERTY_STATUS = 6;
    public static final int BATTERY_STATUS_CHARGING = 2;
    public static final int BATTERY_STATUS_DISCHARGING = 3;
    public static final int BATTERY_STATUS_FULL = 5;
    public static final int BATTERY_STATUS_NOT_CHARGING = 4;
    public static final int BATTERY_STATUS_UNKNOWN = 1;
    public static final String EXTRA_BATTERY_LOW = "battery_low";
    public static final String EXTRA_CAPACITY_LEVEL = "android.os.extra.CAPACITY_LEVEL";
    public static final String EXTRA_CHARGING_STATUS = "android.os.extra.CHARGING_STATUS";
    public static final String EXTRA_CYCLE_COUNT = "android.os.extra.CYCLE_COUNT";
    public static final String EXTRA_HEALTH = "health";
    public static final String EXTRA_ICON_SMALL = "icon-small";
    public static final String EXTRA_LEVEL = "level";
    public static final String EXTRA_PLUGGED = "plugged";
    public static final String EXTRA_PRESENT = "present";
    public static final String EXTRA_SCALE = "scale";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_TECHNOLOGY = "technology";
    public static final String EXTRA_TEMPERATURE = "temperature";
    public static final String EXTRA_VOLTAGE = "voltage";

    private static final Path POWER_SUPPLY = Path.of("/sys/class/power_supply");
    private static final BatteryManager INSTANCE = new BatteryManager();

    BatteryManager() {
    }

    /** The process's battery service. */
    @droiduin.Internal
    public static BatteryManager get() {
        return INSTANCE;
    }

    /**
     * The sticky {@link android.content.Intent#ACTION_BATTERY_CHANGED} intent, read now: as
     * Android's BatteryService sends it (runtime receivers only), with the extras sysfs gives.
     * Without a system battery: full, on AC power.
     */
    @droiduin.Internal
    public static android.content.Intent changedIntent() {
        final Path battery = systemBattery();
        final int level = get().getIntProperty(BATTERY_PROPERTY_CAPACITY);
        final int status = status(battery);
        int plugged = 0;
        try (var supplies = Files.list(POWER_SUPPLY)) {
            for (Path p : (Iterable<Path>) supplies::iterator) {
                if (read(p.resolve("online")).equals("1")) {
                    plugged |= read(p.resolve("type")).equals("Mains") ? BATTERY_PLUGGED_AC
                            : read(p.resolve("type")).startsWith("USB") ? BATTERY_PLUGGED_USB : 0;
                }
            }
        } catch (IOException | UncheckedIOException e) {
            // None plugged.
        }
        if (battery == null) {
            plugged = BATTERY_PLUGGED_AC;
        }
        final long microvolts = battery == null ? Long.MIN_VALUE
                : readLong(battery.resolve("voltage_now"));
        final long temp = battery == null ? Long.MIN_VALUE : readLong(battery.resolve("temp"));
        final android.content.Intent intent =
                new android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED);
        intent.addFlags(android.content.Intent.FLAG_RECEIVER_REGISTERED_ONLY
                | android.content.Intent.FLAG_RECEIVER_REPLACE_PENDING);
        intent.putExtra(EXTRA_STATUS, status);
        intent.putExtra(EXTRA_HEALTH, battery == null || read(battery.resolve("health"))
                .equals("Good") ? BATTERY_HEALTH_GOOD : BATTERY_HEALTH_UNKNOWN);
        intent.putExtra(EXTRA_PRESENT, battery != null);
        intent.putExtra(EXTRA_LEVEL, level);
        // config_lowBatteryWarningLevel: 20.
        intent.putExtra(EXTRA_BATTERY_LOW, plugged == 0 && level >= 0 && level <= 20);
        intent.putExtra(EXTRA_SCALE, 100);
        intent.putExtra(EXTRA_ICON_SMALL, 0);
        intent.putExtra(EXTRA_PLUGGED, plugged);
        intent.putExtra(EXTRA_VOLTAGE, microvolts == Long.MIN_VALUE ? 0 : (int) (microvolts / 1000));
        intent.putExtra(EXTRA_TEMPERATURE, temp == Long.MIN_VALUE ? 0 : (int) temp);
        intent.putExtra(EXTRA_TECHNOLOGY, battery == null ? "" : read(battery.resolve("technology")));
        return intent;
    }

    /** -1: no estimate. */
    public long computeChargeTimeRemaining() {
        return -1;
    }

    public int getIntProperty(int id) {
        final Path battery = systemBattery();
        switch (id) {
            case BATTERY_PROPERTY_CAPACITY:
                if (battery == null) {
                    return 100;
                }
                final long capacity = readLong(battery.resolve("capacity"));
                return capacity == Long.MIN_VALUE ? Integer.MIN_VALUE : (int) capacity;
            case BATTERY_PROPERTY_STATUS:
                return status(battery);
            default:
                return Integer.MIN_VALUE;
        }
    }

    /** Charge in µAh and energy in nWh, when the battery reports them. */
    public long getLongProperty(int id) {
        final Path battery = systemBattery();
        if (battery == null) {
            return Long.MIN_VALUE;
        }
        switch (id) {
            case BATTERY_PROPERTY_CHARGE_COUNTER:
                return readLong(battery.resolve("charge_now"));
            case BATTERY_PROPERTY_ENERGY_COUNTER: {
                final long microWattHours = readLong(battery.resolve("energy_now"));
                return microWattHours == Long.MIN_VALUE ? Long.MIN_VALUE
                        : microWattHours * 1000;
            }
            default:
                return Long.MIN_VALUE;
        }
    }

    public String getStringProperty(int id) {
        return null;
    }

    public boolean isCharging() {
        return status(systemBattery()) == BATTERY_STATUS_CHARGING;
    }

    private static int status(Path battery) {
        if (battery == null) {
            return BATTERY_STATUS_FULL;
        }
        switch (read(battery.resolve("status"))) {
            case "Charging":
                return BATTERY_STATUS_CHARGING;
            case "Discharging":
                return BATTERY_STATUS_DISCHARGING;
            case "Not charging":
                return BATTERY_STATUS_NOT_CHARGING;
            case "Full":
                return BATTERY_STATUS_FULL;
            default:
                return BATTERY_STATUS_UNKNOWN;
        }
    }

    /** The first system battery, or null. */
    private static Path systemBattery() {
        try (var supplies = Files.list(POWER_SUPPLY)) {
            return supplies.sorted()
                    .filter(p -> read(p.resolve("type")).equals("Battery")
                            && !read(p.resolve("scope")).equals("Device"))
                    .findFirst().orElse(null);
        } catch (IOException | UncheckedIOException e) {
            return null;
        }
    }

    /** A sysfs attribute, trimmed; empty if unreadable. */
    private static String read(Path file) {
        try {
            return Files.readString(file).trim();
        } catch (IOException | UncheckedIOException e) {
            return "";
        }
    }

    private static long readLong(Path file) {
        try {
            return Long.parseLong(read(file));
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }
}
