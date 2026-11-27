package droiduin.display;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The desktop keyboard's layouts (the xkb groups of the seat's keymap, Rust
 * {@code display/keyboard_layout.rs}) and the active one, which
 * {@link droiduin.app.HostInputMethod} reports as its subtypes. Without a display (or before
 * the compositor sent a keymap) there are none. Any thread.
 */
public final class KeyboardLayouts {
    /**
     * One layout.
     *
     * @param name xkb layout and variant ({@code us}, {@code fr(azerty)}); empty when unknown
     * @param description its description ({@code English (US)})
     * @param languageTag its BCP-47 language tag ({@code en-US}); empty when unknown
     * @param ascii it types ASCII letters
     */
    public record Layout(String name, String description, String languageTag, boolean ascii) {}

    /** The layouts and the index of the active one. */
    public record Snapshot(List<Layout> layouts, int active) {}

    /** ISO 639-2/T codes to ISO 639-1, from the JDK's table. */
    private static Map<String, String> sIso3;

    private KeyboardLayouts() {}

    /** The layouts now; none without a display. */
    public static Snapshot read() {
        String[] raw;
        try {
            raw = Bridge.keyboardLayouts();
        } catch (UnsatisfiedLinkError e) {
            raw = null;
        }
        List<Layout> out = new ArrayList<>();
        if (raw == null || raw.length < 1) {
            return new Snapshot(out, 0);
        }
        for (int i = 1; i + 4 < raw.length; i += 5) {
            out.add(new Layout(raw[i], raw[i + 1], languageTag(raw[i + 2], raw[i + 3]),
                    !raw[i + 4].isEmpty()));
        }
        return new Snapshot(out, Integer.parseInt(raw[0]));
    }

    /**
     * The BCP-47 tag of ISO 639 {@code language} (two or three letters; the two-letter code
     * when there is one) and ISO 3166 {@code country} (may be empty); empty without a
     * language.
     */
    static String languageTag(String language, String country) {
        if (language.isEmpty()) {
            return "";
        }
        if (language.length() == 3) {
            language = iso3().getOrDefault(language, language);
        }
        return country.isEmpty() ? language : language + "-" + country;
    }

    private static synchronized Map<String, String> iso3() {
        if (sIso3 == null) {
            Map<String, String> map = new HashMap<>();
            for (String two : Locale.getISOLanguages()) {
                map.put(Locale.of(two).getISO3Language(), two);
            }
            sIso3 = map;
        }
        return sIso3;
    }
}
