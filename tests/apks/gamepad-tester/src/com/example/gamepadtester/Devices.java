package com.example.gamepadtester;

import android.view.InputDevice;
import android.view.MotionEvent;

/** Describes game controllers as text: identity, sources, motion ranges, vibrator. */
final class Devices {
    private static final int[] SOURCES = {
        InputDevice.SOURCE_GAMEPAD, InputDevice.SOURCE_JOYSTICK, InputDevice.SOURCE_DPAD,
        InputDevice.SOURCE_KEYBOARD, InputDevice.SOURCE_MOUSE, InputDevice.SOURCE_TOUCHSCREEN,
        InputDevice.SOURCE_TOUCHPAD, InputDevice.SOURCE_SENSOR, InputDevice.SOURCE_ROTARY_ENCODER,
    };
    private static final String[] SOURCE_NAMES = {
        "GAMEPAD", "JOYSTICK", "DPAD", "KEYBOARD", "MOUSE", "TOUCHSCREEN", "TOUCHPAD", "SENSOR",
        "ROTARY_ENCODER",
    };

    private Devices() {
    }

    /** Whether {@code d} is a game controller (a gamepad or a joystick). */
    static boolean isController(InputDevice d) {
        return d != null && (d.supportsSource(InputDevice.SOURCE_GAMEPAD)
                || d.supportsSource(InputDevice.SOURCE_JOYSTICK));
    }

    /** "#id name", for the device picker and notes. */
    static String title(InputDevice d) {
        return "#" + d.getId() + " " + d.getName();
    }

    /** Whether a vibrator of {@code d} can rumble. */
    static boolean hasVibrator(InputDevice d) {
        return d.getVibratorManager().getDefaultVibrator().hasVibrator();
    }

    static String sources(int sources) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SOURCES.length; i++) {
            if ((sources & SOURCES[i]) == SOURCES[i]) {
                sb.append(sb.length() == 0 ? "" : "|").append(SOURCE_NAMES[i]);
            }
        }
        return sb.append(" (0x").append(Integer.toHexString(sources)).append(')').toString();
    }

    /** Several lines on {@code d}. */
    static String describe(InputDevice d) {
        StringBuilder sb = new StringBuilder();
        sb.append(title(d)).append('\n')
                .append("  vendor:product ").append(String.format("%04x:%04x", d.getVendorId(), d.getProductId()))
                .append("  controller ").append(d.getControllerNumber())
                .append("  external ").append(d.isExternal()).append('\n')
                .append("  descriptor ").append(shortDescriptor(d.getDescriptor())).append('\n')
                .append("  sources ").append(sources(d.getSources())).append('\n')
                .append("  vibrators ").append(d.getVibratorManager().getVibratorIds().length)
                .append(", hasVibrator ").append(hasVibrator(d)).append('\n');
        for (InputDevice.MotionRange r : d.getMotionRanges()) {
            sb.append(String.format("  %-16s %7.3f..%-7.3f flat %.4f fuzz %.4f res %.1f%n",
                    MotionEvent.axisToString(r.getAxis()), r.getMin(), r.getMax(), r.getFlat(),
                    r.getFuzz(), r.getResolution()));
        }
        return sb.toString();
    }

    private static String shortDescriptor(String descriptor) {
        return descriptor == null || descriptor.length() <= 12 ? String.valueOf(descriptor)
                : descriptor.substring(0, 12) + "…";
    }
}
