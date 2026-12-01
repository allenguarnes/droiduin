package android.icu.text;

import android.icu.lang.UProperty;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/**
 * Unicode properties as code point sets (inversion lists) for {@link UnicodeSet} patterns
 * ({@code \p{..}}, {@code [:..:]}) and {@link UnicodeSet#applyIntPropertyValue}, over the host
 * JDK's character data ({@link Character}, {@link Character.UnicodeScript},
 * {@link Character.UnicodeBlock}). Supported: General_Category (single values and groups),
 * Script, Block, and the binary properties the JDK can answer exactly (emoji properties,
 * Alphabetic, White_Space, case, ideographs, identifiers, hex digits, POSIX classes...) or
 * that are short fixed lists (Default_Ignorable_Code_Point, Join_Control...). Other
 * properties are rejected as ICU rejects unknown names. Each set is computed once by scanning
 * every code point and cached.
 */
final class UnicodeProperties {
    private UnicodeProperties() {}

    private static final ConcurrentHashMap<String, int[]> CACHE = new ConcurrentHashMap<>();

    /** Inversion list of all code points whose Java general category is in {@code javaMask}. */
    static int[] generalCategoryMask(long javaMask) {
        return CACHE.computeIfAbsent("gc:" + javaMask,
                k -> build(c -> ((javaMask >> Character.getType(c)) & 1) != 0));
    }

    /**
     * Resolves {@code \p{name}} or {@code \p{name=value}} (value null for the first form) to an
     * inversion list; throws IllegalArgumentException for names it doesn't know.
     */
    static int[] lookup(String name, String value) {
        String n = loose(name);
        if (value == null) {
            if (n.equals("any")) return new int[] {0, UnicodeSet.MAX_VALUE + 1};
            if (n.equals("ascii")) return new int[] {0, 0x80};
            if (n.equals("assigned")) return complementOf(generalCategoryMask(1L));
            Long gc = GC.get(n);
            if (gc != null) return generalCategoryMask(gc);
            Character.UnicodeScript sc = script(n);
            if (sc != null) return script(sc);
            int[] binary = binary(n);
            if (binary != null) return binary;
            throw new IllegalArgumentException("Unsupported property: " + name);
        }
        String v = loose(value);
        switch (n) {
            case "gc", "generalcategory" -> {
                Long gc = GC.get(v);
                if (gc != null) return generalCategoryMask(gc);
            }
            case "sc", "script" -> {
                Character.UnicodeScript sc = script(v);
                if (sc != null) return script(sc);
            }
            case "blk", "block" -> {
                Character.UnicodeBlock blk = block(value);
                if (blk != null) {
                    return CACHE.computeIfAbsent("blk:" + blk,
                            k -> build(c -> Character.UnicodeBlock.of(c) == blk));
                }
            }
            default -> {
                int[] binary = binary(n);
                if (binary != null) {
                    switch (v) {
                        case "y", "yes", "t", "true" -> { return binary; }
                        case "n", "no", "f", "false" -> { return complementOf(binary); }
                        default -> { }
                    }
                }
            }
        }
        throw new IllegalArgumentException("Unsupported property: " + name + "=" + value);
    }

    /** The set for UProperty {@code prop} = {@code value}, or null if unsupported. */
    static int[] lookup(int prop, int value) {
        if (prop == UProperty.GENERAL_CATEGORY_MASK) {
            long mask = 0;
            for (int icu = 0; icu < 30; icu++) {
                if ((value & (1 << icu)) != 0) mask |= 1L << javaCategory(icu);
            }
            return generalCategoryMask(mask);
        }
        if (prop == UProperty.GENERAL_CATEGORY) {
            return value >= 0 && value < 30 ? generalCategoryMask(1L << javaCategory(value)) : new int[0];
        }
        String name = BINARY_BY_ID.get(prop);
        if (name != null) {
            int[] set = binary(name);
            return value != 0 ? set : complementOf(set);
        }
        return null;
    }

    /** ICU's UCharacterCategory value to Java's Character.getType value (17 is unused in Java). */
    static int javaCategory(int icu) {
        return icu >= 17 ? icu + 1 : icu;
    }

    private static int[] script(Character.UnicodeScript sc) {
        return CACHE.computeIfAbsent("sc:" + sc, k -> build(c -> Character.UnicodeScript.of(c) == sc));
    }

    private static Character.UnicodeScript script(String loose) {
        for (Character.UnicodeScript s : Character.UnicodeScript.values()) {
            if (loose(s.name()).equals(loose)) return s;
        }
        try {
            return Character.UnicodeScript.forName(loose);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Character.UnicodeBlock block(String value) {
        for (String v : new String[] {value, value.replace('_', ' '), value.replace(' ', '_'),
                value.replace("_", "").replace(" ", "")}) {
            try {
                return Character.UnicodeBlock.forName(v);
            } catch (IllegalArgumentException e) {
                // try the next spelling
            }
        }
        return null;
    }

    private static int[] binary(String loose) {
        IntPredicate p = BINARY.get(loose);
        return p == null ? null : CACHE.computeIfAbsent("bin:" + loose, k -> build(p));
    }

    /** Lowercase without spaces, underscores and hyphens: ICU's loose property matching. */
    static String loose(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != ' ' && c != '_' && c != '-' && c != '\t') sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    private static int[] build(IntPredicate p) {
        int[] list = new int[64];
        int len = 0;
        boolean in = false;
        for (int c = 0; c <= UnicodeSet.MAX_VALUE; c++) {
            if (p.test(c) != in) {
                if (len == list.length) list = java.util.Arrays.copyOf(list, len * 2);
                list[len++] = c;
                in = !in;
            }
        }
        if (in) {
            if (len == list.length) list = java.util.Arrays.copyOf(list, len + 1);
            list[len++] = UnicodeSet.MAX_VALUE + 1;
        }
        return java.util.Arrays.copyOf(list, len);
    }

    private static int[] complementOf(int[] list) {
        int[] all = {0, UnicodeSet.MAX_VALUE + 1};
        return UnicodeSet.combine(all, all.length, list, list.length, UnicodeSet.OP_SUBTRACT);
    }

    // ---- General_Category: names -> masks over Java's Character.getType values ----

    private static final java.util.HashMap<String, Long> GC = new java.util.HashMap<>();

    private static void gc(long mask, String... names) {
        for (String n : names) GC.put(loose(n), mask);
    }

    private static long bits(int... javaTypes) {
        long m = 0;
        for (int t : javaTypes) m |= 1L << t;
        return m;
    }

    static {
        gc(bits(Character.UNASSIGNED), "Cn", "Unassigned");
        gc(bits(Character.UPPERCASE_LETTER), "Lu", "Uppercase_Letter");
        gc(bits(Character.LOWERCASE_LETTER), "Ll", "Lowercase_Letter");
        gc(bits(Character.TITLECASE_LETTER), "Lt", "Titlecase_Letter");
        gc(bits(Character.MODIFIER_LETTER), "Lm", "Modifier_Letter");
        gc(bits(Character.OTHER_LETTER), "Lo", "Other_Letter");
        gc(bits(Character.NON_SPACING_MARK), "Mn", "Nonspacing_Mark");
        gc(bits(Character.ENCLOSING_MARK), "Me", "Enclosing_Mark");
        gc(bits(Character.COMBINING_SPACING_MARK), "Mc", "Spacing_Mark");
        gc(bits(Character.DECIMAL_DIGIT_NUMBER), "Nd", "Decimal_Number", "digit");
        gc(bits(Character.LETTER_NUMBER), "Nl", "Letter_Number");
        gc(bits(Character.OTHER_NUMBER), "No", "Other_Number");
        gc(bits(Character.SPACE_SEPARATOR), "Zs", "Space_Separator");
        gc(bits(Character.LINE_SEPARATOR), "Zl", "Line_Separator");
        gc(bits(Character.PARAGRAPH_SEPARATOR), "Zp", "Paragraph_Separator");
        gc(bits(Character.CONTROL), "Cc", "Control", "cntrl");
        gc(bits(Character.FORMAT), "Cf", "Format");
        gc(bits(Character.PRIVATE_USE), "Co", "Private_Use");
        gc(bits(Character.SURROGATE), "Cs", "Surrogate");
        gc(bits(Character.DASH_PUNCTUATION), "Pd", "Dash_Punctuation");
        gc(bits(Character.START_PUNCTUATION), "Ps", "Open_Punctuation");
        gc(bits(Character.END_PUNCTUATION), "Pe", "Close_Punctuation");
        gc(bits(Character.CONNECTOR_PUNCTUATION), "Pc", "Connector_Punctuation");
        gc(bits(Character.OTHER_PUNCTUATION), "Po", "Other_Punctuation");
        gc(bits(Character.MATH_SYMBOL), "Sm", "Math_Symbol");
        gc(bits(Character.CURRENCY_SYMBOL), "Sc", "Currency_Symbol");
        gc(bits(Character.MODIFIER_SYMBOL), "Sk", "Modifier_Symbol");
        gc(bits(Character.OTHER_SYMBOL), "So", "Other_Symbol");
        gc(bits(Character.INITIAL_QUOTE_PUNCTUATION), "Pi", "Initial_Punctuation");
        gc(bits(Character.FINAL_QUOTE_PUNCTUATION), "Pf", "Final_Punctuation");
        gc(bits(Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                Character.MODIFIER_LETTER, Character.OTHER_LETTER), "L", "Letter");
        gc(bits(Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER),
                "LC", "Cased_Letter");
        gc(bits(Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
                Character.COMBINING_SPACING_MARK), "M", "Mark", "Combining_Mark");
        gc(bits(Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER),
                "N", "Number");
        gc(bits(Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                Character.END_PUNCTUATION, Character.CONNECTOR_PUNCTUATION,
                Character.OTHER_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                Character.FINAL_QUOTE_PUNCTUATION), "P", "Punctuation", "punct");
        gc(bits(Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL,
                Character.OTHER_SYMBOL), "S", "Symbol");
        gc(bits(Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR,
                Character.PARAGRAPH_SEPARATOR), "Z", "Separator");
        gc(bits(Character.UNASSIGNED, Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE,
                Character.SURROGATE), "C", "Other");
    }

    // ---- binary properties ----

    private static final java.util.HashMap<String, IntPredicate> BINARY = new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, String> BINARY_BY_ID = new java.util.HashMap<>();

    private static void binary(int id, IntPredicate p, String... names) {
        for (String n : names) BINARY.put(loose(n), p);
        BINARY_BY_ID.put(id, loose(names[0]));
    }

    static boolean isWhiteSpace(int c) {
        return (c >= 0x9 && c <= 0xD) || c == 0x20 || c == 0x85 || c == 0xA0 || c == 0x1680
                || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F
                || c == 0x205F || c == 0x3000;
    }

    static boolean isPatternWhiteSpace(int c) {
        return (c >= 0x9 && c <= 0xD) || c == 0x20 || c == 0x85 || c == 0x200E || c == 0x200F
                || c == 0x2028 || c == 0x2029;
    }

    /** Default_Ignorable_Code_Point (Unicode 15.1 DerivedCoreProperties.txt, as ICU 74). */
    private static boolean isDefaultIgnorable(int c) {
        return c == 0xAD || c == 0x34F || c == 0x61C || c == 0x115F || c == 0x1160
                || c == 0x17B4 || c == 0x17B5 || (c >= 0x180B && c <= 0x180F)
                || (c >= 0x200B && c <= 0x200F) || (c >= 0x202A && c <= 0x202E)
                || (c >= 0x2060 && c <= 0x206F) || c == 0x3164 || (c >= 0xFE00 && c <= 0xFE0F)
                || c == 0xFEFF || c == 0xFFA0 || (c >= 0xFFF0 && c <= 0xFFF8)
                || (c >= 0x1BCA0 && c <= 0x1BCA3) || (c >= 0x1D173 && c <= 0x1D17A)
                || (c >= 0xE0000 && c <= 0xE0FFF);
    }

    private static boolean isAsciiHex(int c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f');
    }

    private static boolean isGraph(int c) {
        int t = Character.getType(c);
        return !isWhiteSpace(c) && t != Character.CONTROL && t != Character.SURROGATE
                && t != Character.UNASSIGNED;
    }

    static {
        binary(UProperty.ALPHABETIC, Character::isAlphabetic, "Alphabetic", "Alpha");
        binary(UProperty.ASCII_HEX_DIGIT, UnicodeProperties::isAsciiHex, "ASCII_Hex_Digit", "AHex");
        binary(UProperty.HEX_DIGIT, c -> isAsciiHex(c) || (c >= 0xFF10 && c <= 0xFF19)
                || (c >= 0xFF21 && c <= 0xFF26) || (c >= 0xFF41 && c <= 0xFF46),
                "Hex_Digit", "Hex", "xdigit");
        binary(UProperty.BIDI_MIRRORED, Character::isMirrored, "Bidi_Mirrored", "Bidi_M");
        binary(UProperty.EMOJI, Character::isEmoji, "Emoji");
        binary(UProperty.EMOJI_PRESENTATION, Character::isEmojiPresentation,
                "Emoji_Presentation", "EPres");
        binary(UProperty.EMOJI_MODIFIER, Character::isEmojiModifier, "Emoji_Modifier", "EMod");
        binary(UProperty.EMOJI_MODIFIER_BASE, Character::isEmojiModifierBase,
                "Emoji_Modifier_Base", "EBase");
        binary(UProperty.EMOJI_COMPONENT, Character::isEmojiComponent, "Emoji_Component", "EComp");
        binary(UProperty.EXTENDED_PICTOGRAPHIC, Character::isExtendedPictographic,
                "Extended_Pictographic", "ExtPict");
        binary(UProperty.IDEOGRAPHIC, Character::isIdeographic, "Ideographic", "Ideo");
        binary(UProperty.ID_START, Character::isUnicodeIdentifierStart, "ID_Start", "IDS");
        binary(UProperty.ID_CONTINUE,
                c -> Character.isUnicodeIdentifierPart(c) && !Character.isIdentifierIgnorable(c),
                "ID_Continue", "IDC");
        binary(UProperty.LOWERCASE, Character::isLowerCase, "Lowercase", "Lower");
        binary(UProperty.UPPERCASE, Character::isUpperCase, "Uppercase", "Upper");
        binary(UProperty.CASED, c -> Character.isLowerCase(c) || Character.isUpperCase(c)
                || Character.isTitleCase(c), "Cased");
        binary(UProperty.WHITE_SPACE, UnicodeProperties::isWhiteSpace, "White_Space", "WSpace",
                "space");
        binary(UProperty.PATTERN_WHITE_SPACE, UnicodeProperties::isPatternWhiteSpace,
                "Pattern_White_Space", "Pat_WS");
        binary(UProperty.DEFAULT_IGNORABLE_CODE_POINT, UnicodeProperties::isDefaultIgnorable,
                "Default_Ignorable_Code_Point", "DI");
        binary(UProperty.JOIN_CONTROL, c -> c == 0x200C || c == 0x200D, "Join_Control", "Join_C");
        binary(UProperty.NONCHARACTER_CODE_POINT,
                c -> (c >= 0xFDD0 && c <= 0xFDEF) || (c & 0xFFFE) == 0xFFFE,
                "Noncharacter_Code_Point", "NChar");
        binary(UProperty.REGIONAL_INDICATOR, c -> c >= 0x1F1E6 && c <= 0x1F1FF,
                "Regional_Indicator", "RI");
        binary(UProperty.VARIATION_SELECTOR, c -> (c >= 0x180B && c <= 0x180D) || c == 0x180F
                || (c >= 0xFE00 && c <= 0xFE0F) || (c >= 0xE0100 && c <= 0xE01EF),
                "Variation_Selector", "VS");
        binary(UProperty.POSIX_ALNUM, c -> Character.isAlphabetic(c)
                || Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER, "alnum");
        binary(UProperty.POSIX_BLANK, c -> c == '\t'
                || Character.getType(c) == Character.SPACE_SEPARATOR, "blank");
        binary(UProperty.POSIX_GRAPH, UnicodeProperties::isGraph, "graph");
        binary(UProperty.POSIX_PRINT, c -> (isGraph(c)
                || Character.getType(c) == Character.SPACE_SEPARATOR)
                && Character.getType(c) != Character.CONTROL, "print");
        binary(UProperty.POSIX_XDIGIT, c -> isAsciiHex(c)
                || Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER, "xdigit");
        // "xdigit" maps to POSIX_XDIGIT, as in ICU; Hex_Digit keeps its own names.
        BINARY.put("hex", BINARY.get("hexdigit"));
    }
}
