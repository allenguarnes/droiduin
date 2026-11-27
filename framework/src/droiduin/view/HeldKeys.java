package droiduin.view;

import android.view.KeyEvent;

import java.util.ArrayList;

/**
 * The keys a window has seen go down and not up: AOSP {@code InputState}'s key mementos, the
 * input dispatcher's per-window key state. When the window loses focus with keys held
 * ({@link #cancel}), each gets a release with {@code FLAG_CANCELED}: its press's down time,
 * flags and meta state, repeat count 0, the time of the cancel, as AOSP cancels a window's
 * keys when "focus left window". A release with no press here is still delivered, as AOSP lets
 * an inconsistent release through (the window under a popup closed by a press gets the
 * press's release; views ignore releases they don't track).
 */
final class HeldKeys {
    private final ArrayList<KeyEvent> mDown = new ArrayList<>(2);

    /** Notes {@code event}, a key event the window is about to get. */
    void track(KeyEvent event) {
        final int i = indexOf(event);
        switch (event.getAction()) {
            case KeyEvent.ACTION_DOWN -> {
                if (i >= 0) {
                    mDown.remove(i);
                }
                mDown.add(event);
            }
            case KeyEvent.ACTION_UP -> {
                if (i >= 0) {
                    mDown.remove(i);
                }
            }
            default -> { }
        }
    }

    /** The canceled releases of the held keys, which are forgotten; null when none is. */
    KeyEvent[] cancel(long now) {
        if (mDown.isEmpty()) {
            return null;
        }
        final KeyEvent[] ups = new KeyEvent[mDown.size()];
        for (int i = 0; i < ups.length; i++) {
            final KeyEvent d = mDown.get(i);
            ups[i] = new KeyEvent(d.getDownTime(), now, KeyEvent.ACTION_UP, d.getKeyCode(), 0,
                    d.getMetaState(), d.getDeviceId(), d.getScanCode(),
                    (d.getFlags() & ~KeyEvent.FLAG_LONG_PRESS) | KeyEvent.FLAG_CANCELED,
                    d.getSource());
        }
        mDown.clear();
        return ups;
    }

    void clear() {
        mDown.clear();
    }

    /** AOSP {@code findKeyMemento}: same device, source, key code and scan code. */
    private int indexOf(KeyEvent e) {
        for (int i = 0; i < mDown.size(); i++) {
            final KeyEvent d = mDown.get(i);
            if (d.getDeviceId() == e.getDeviceId() && d.getSource() == e.getSource()
                    && d.getKeyCode() == e.getKeyCode() && d.getScanCode() == e.getScanCode()) {
                return i;
            }
        }
        return -1;
    }
}
