package android.text;

/**
 * The standard paragraph direction heuristics. First-strong heuristics skip isolates
 * (LRI/RLI/FSI ... PDI) as UAX #9 P2 does; LOCALE follows the default locale's script.
 */
public class TextDirectionHeuristics {
    public static final TextDirectionHeuristic LTR = new Heuristic(Heuristic.FIXED, false);
    public static final TextDirectionHeuristic RTL = new Heuristic(Heuristic.FIXED, true);
    public static final TextDirectionHeuristic FIRSTSTRONG_LTR =
            new Heuristic(Heuristic.FIRST_STRONG, false);
    public static final TextDirectionHeuristic FIRSTSTRONG_RTL =
            new Heuristic(Heuristic.FIRST_STRONG, true);
    public static final TextDirectionHeuristic ANYRTL_LTR = new Heuristic(Heuristic.ANY_RTL, false);
    public static final TextDirectionHeuristic LOCALE = new Heuristic(Heuristic.LOCALE, false);

    public TextDirectionHeuristics() {}

    /**
     * The ICU paragraph level for {@code dir} on {@code text[start, end)}: 0 LTR, 1 RTL, or
     * 0xFE/0xFF to resolve from the first strong character (what {@code Layout.nBidi} takes).
     */
    static int icuLevel(TextDirectionHeuristic dir, char[] text, int start, int end) {
        if (dir instanceof Heuristic h && h.mKind == Heuristic.FIRST_STRONG) {
            return h.mDefaultRtl ? 0xFF : 0xFE;
        }
        return dir.isRtl(text, start, end - start) ? 1 : 0;
    }

    private static final class Heuristic implements TextDirectionHeuristic {
        static final int FIXED = 0;
        static final int FIRST_STRONG = 1;
        static final int ANY_RTL = 2;
        static final int LOCALE = 3;

        final int mKind;
        final boolean mDefaultRtl;

        Heuristic(int kind, boolean defaultRtl) {
            mKind = kind;
            mDefaultRtl = defaultRtl;
        }

        @Override
        public boolean isRtl(char[] array, int start, int count) {
            return isRtl(java.nio.CharBuffer.wrap(array), start, count);
        }

        @Override
        public boolean isRtl(CharSequence cs, int start, int count) {
            if (cs == null || start < 0 || count < 0 || cs.length() - count < start) {
                throw new IllegalArgumentException();
            }
            switch (mKind) {
                case FIXED:
                    return mDefaultRtl;
                case LOCALE:
                    return isRtlLocale(java.util.Locale.getDefault());
                default:
                    break;
            }
            boolean sawLtr = false;
            int isolates = 0;
            for (int i = start, end = start + count; i < end; ) {
                int cp = Character.codePointAt(cs, i);
                i += Character.charCount(cp);
                byte d = Character.getDirectionality(cp);
                if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT_ISOLATE
                        || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE
                        || d == Character.DIRECTIONALITY_FIRST_STRONG_ISOLATE) {
                    isolates++;
                    continue;
                }
                if (d == Character.DIRECTIONALITY_POP_DIRECTIONAL_ISOLATE) {
                    isolates = Math.max(0, isolates - 1);
                    continue;
                }
                if (isolates > 0) {
                    continue;
                }
                boolean rtl = d == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                        || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC;
                boolean ltr = d == Character.DIRECTIONALITY_LEFT_TO_RIGHT;
                if (rtl) {
                    return true;
                }
                if (ltr) {
                    if (mKind == FIRST_STRONG) {
                        return false;
                    }
                    sawLtr = true;
                }
            }
            return !sawLtr && mDefaultRtl;
        }

        private static boolean isRtlLocale(java.util.Locale locale) {
            switch (locale.getLanguage()) {
                case "ar": case "fa": case "he": case "iw": case "ps": case "ur": case "yi":
                case "ji": case "ckb": case "dv": case "sd": case "ug":
                    return true;
                default:
                    return false;
            }
        }
    }
}
