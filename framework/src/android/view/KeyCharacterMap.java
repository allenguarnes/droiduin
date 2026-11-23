package android.view;

/**
 * The character map of a keyboard. Droiduin has one: a full (PC-style) keyboard whose
 * characters come from the built-in US QWERTY map {@link KeyEvent} uses when the display
 * bridge supplies none; the host layout's text reaches apps through
 * {@link KeyEvent#getUnicodeChar()}. Modifiers behave as on a full keyboard (chorded only).
 */
public class KeyCharacterMap implements android.os.Parcelable {
    @Deprecated public static final int ALPHA = 3;
    public static final int BUILT_IN_KEYBOARD = 0;
    public static final int COMBINING_ACCENT = -2147483648;
    public static final int COMBINING_ACCENT_MASK = 2147483647;
    public static final int FULL = 4;
    public static final char HEX_INPUT = 61184;
    public static final int MODIFIER_BEHAVIOR_CHORDED = 0;
    public static final int MODIFIER_BEHAVIOR_CHORDED_OR_TOGGLED = 1;
    @Deprecated public static final int NUMERIC = 1;
    public static final char PICKER_DIALOG_INPUT = 61185;
    @Deprecated public static final int PREDICTIVE = 2;
    public static final int SPECIAL_FUNCTION = 5;
    public static final int VIRTUAL_KEYBOARD = -1;

    public static final android.os.Parcelable.Creator<android.view.KeyCharacterMap> CREATOR =
            new android.os.Parcelable.Creator<KeyCharacterMap>() {
                @Override
                public KeyCharacterMap createFromParcel(android.os.Parcel in) {
                    in.readInt();
                    return FULL_MAP;
                }

                @Override
                public KeyCharacterMap[] newArray(int size) {
                    return new KeyCharacterMap[size];
                }
            };

    private static final KeyCharacterMap FULL_MAP = new KeyCharacterMap();

    /** Accent (combining character) of each dead key character, as AOSP's sAccentToCombining. */
    private static final int[][] ACCENTS = {
        {'`', 0x0300}, {'´', 0x0301}, {'^', 0x0302}, {'~', 0x0303}, {'¯', 0x0304},
        {'˘', 0x0306}, {'˙', 0x0307}, {'¨', 0x0308}, {'˚', 0x030A}, {'˝', 0x030B},
        {'ˇ', 0x030C}, {'¸', 0x0327}, {'˛', 0x0328},
    };

    KeyCharacterMap() {
    }

    public int describeContents() {
        return 0;
    }

    /** Every key code Droiduin maps can be produced by the host keyboard. */
    public static boolean deviceHasKey(int p0) {
        return p0 > KeyEvent.KEYCODE_UNKNOWN && p0 <= KeyEvent.getMaxKeyCode();
    }

    public static boolean[] deviceHasKeys(int[] p0) {
        boolean[] has = new boolean[p0.length];
        for (int i = 0; i < p0.length; i++) {
            has[i] = deviceHasKey(p0[i]);
        }
        return has;
    }

    public int get(int p0, int p1) {
        return KeyEvent.usChar(p0, KeyEvent.normalizeMetaState(p1));
    }

    /**
     * Combines {@code accent} (a spacing or combining accent) with {@code c} into one
     * precomposed character, or 0 if there is none (Unicode NFC composition).
     */
    public static int getDeadChar(int p0, int p1) {
        int combining = p0;
        for (int[] a : ACCENTS) {
            if (a[0] == p0) {
                combining = a[1];
                break;
            }
        }
        if (p1 == ' ' || p1 == combining) {
            return p0;
        }
        String composed = java.text.Normalizer.normalize(
                new StringBuilder().appendCodePoint(p1).appendCodePoint(combining),
                java.text.Normalizer.Form.NFC);
        return composed.codePointCount(0, composed.length()) == 1 ? composed.codePointAt(0) : 0;
    }

    public char getDisplayLabel(int p0) {
        return (char) Character.toUpperCase(KeyEvent.usChar(p0, 0));
    }

    /**
     * Key events that type {@code chars} on this keyboard: down and up of each character's
     * key, inside a left-shift press when it needs shift (AOSP). Null if a character has no
     * key in the map.
     */
    public android.view.KeyEvent[] getEvents(char[] p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("chars must not be null.");
        }
        final java.util.ArrayList<KeyEvent> events = new java.util.ArrayList<>();
        final long now = android.os.SystemClock.uptimeMillis();
        for (char c : p0) {
            int code = keyFor(c, 0);
            int meta = 0;
            if (code == KeyEvent.KEYCODE_UNKNOWN) {
                code = keyFor(c, KeyEvent.META_SHIFT_ON);
                if (code == KeyEvent.KEYCODE_UNKNOWN) {
                    return null;
                }
                meta = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
                events.add(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                        KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta, VIRTUAL_KEYBOARD, 0));
            }
            events.add(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta,
                    VIRTUAL_KEYBOARD, 0));
            events.add(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta,
                    VIRTUAL_KEYBOARD, 0));
            if (meta != 0) {
                events.add(new KeyEvent(now, now, KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0, VIRTUAL_KEYBOARD, 0));
            }
        }
        return events.toArray(new KeyEvent[0]);
    }

    /** The first key that types {@code c} with {@code meta}, else {@code KEYCODE_UNKNOWN}. */
    private static int keyFor(char c, int meta) {
        for (int code = 1; code <= KeyEvent.getMaxKeyCode(); code++) {
            if (KeyEvent.usChar(code, meta) == c) {
                return code;
            }
        }
        return KeyEvent.KEYCODE_UNKNOWN;
    }

    @Deprecated public boolean getKeyData(int p0, android.view.KeyCharacterMap.KeyData p1) {
        p1.displayLabel = getDisplayLabel(p0);
        p1.number = getNumber(p0);
        p1.meta[0] = (char) get(p0, 0);
        p1.meta[1] = (char) get(p0, KeyEvent.META_SHIFT_ON);
        p1.meta[2] = (char) get(p0, KeyEvent.META_ALT_ON);
        p1.meta[3] = (char) get(p0, KeyEvent.META_ALT_ON | KeyEvent.META_SHIFT_ON);
        return p1.displayLabel != 0;
    }

    public int getKeyboardType() {
        return FULL;
    }

    public char getMatch(int p0, char[] p1) {
        return getMatch(p0, p1, 0);
    }

    /** AOSP: the first of {@code chars} the key produces with any meta state. */
    public char getMatch(int p0, char[] p1, int p2) {
        int[] metas = {p2, p2 | KeyEvent.META_SHIFT_ON, 0, KeyEvent.META_SHIFT_ON};
        for (int meta : metas) {
            int c = get(p0, meta);
            for (char ch : p1) {
                if (c != 0 && ch == c) {
                    return ch;
                }
            }
        }
        return 0;
    }

    public int getModifierBehavior() {
        return MODIFIER_BEHAVIOR_CHORDED;
    }

    public char getNumber(int p0) {
        int c = KeyEvent.usChar(p0, 0);
        return c >= '0' && c <= '9' ? (char) c : 0;
    }

    public boolean isPrintingKey(int p0) {
        int type = Character.getType(get(p0, 0));
        return type != Character.SPACE_SEPARATOR && type != Character.LINE_SEPARATOR
                && type != Character.PARAGRAPH_SEPARATOR && type != Character.CONTROL
                && type != Character.FORMAT && type != Character.UNASSIGNED;
    }

    /** The keyboard of every device: the full keyboard. */
    public static android.view.KeyCharacterMap load(int p0) {
        return FULL_MAP;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(FULL);
    }

    @Deprecated public static class KeyData {
        @Deprecated public static final int META_LENGTH = 4;
        @Deprecated public char displayLabel;
        @Deprecated public char[] meta = new char[META_LENGTH];
        @Deprecated public char number;

        public KeyData() {
        }
    }

    public static class UnavailableException extends android.util.AndroidRuntimeException {
        public UnavailableException(String p0) {
            super(p0);
        }
    }
}
