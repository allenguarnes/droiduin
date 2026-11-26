package android.graphics.fonts;

/**
 * The fonts the system font families and their fallbacks are made of, as AOSP lists them from
 * {@code fonts.xml}: the bundled Roboto and Droid Sans Mono, plus the host fonts Droiduin
 * resolves Android's other families and script fallbacks to (the native side picks them; not
 * every host font). Built once, on first use.
 */
public final class SystemFonts {
    private static java.util.Set<Font> sFonts;

    SystemFonts() {
    }

    public static synchronized java.util.Set<android.graphics.fonts.Font> getAvailableFonts() {
        if (sFonts == null) {
            int[] ids = nFonts();
            String[] locales = nLocales();
            java.util.Set<Font> set = new java.util.LinkedHashSet<>();
            for (int i = 0; ids != null && i < ids.length; i++) {
                Font f = Font.ofFace(ids[i]);
                if (f != null) {
                    set.add(locales[i] == null ? f : f.withLocales(locales[i]));
                }
            }
            sFonts = java.util.Collections.unmodifiableSet(set);
        }
        return sFonts;
    }

    private static native int[] nFonts();
    private static native String[] nLocales();
}
