package droiduin.runtime;

import java.text.DateFormatSymbols;
import java.text.FieldPosition;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * {@code java.text.SimpleDateFormat} with the pattern letters of Android's libcore, which the
 * translator creates where an app creates a {@code java.text.SimpleDateFormat} (its
 * {@code new} and constructor call name this class; every other use still names the JDK's).
 * Android's {@code SimpleDateFormat} (libcore {@code ojluni/src/main/java/java/text}) adds to
 * the JDK's letters:
 * <ul>
 *   <li>{@code c}, the standalone day of week: the short name for 1 to 3 letters, the full
 *       name for 4 and the narrow one for 5 (desugared {@code java.time} formats
 *       {@code DayOfWeek} display names with it);
 *   <li>{@code b} and {@code B}, CLDR's day periods, which it formats as nothing;
 *   <li>a 5-letter {@code E}, {@code M} or {@code L}: the narrow ("tiny") name, where the JDK
 *       gives the full one.
 * </ul>
 * The JDK half of the work is a pattern with those letters replaced ({@code c} by {@code E},
 * {@code b}/{@code B} left out), which parsing uses. Formatting a pattern that has any of
 * them puts each such field's text into that pattern as a quoted literal for the date being
 * formatted. Names come from the calendar's CLDR display names in the format's locale.
 * {@link #toPattern()} gives the pattern as the app wrote it.
 */
public class SimpleDateFormat extends java.text.SimpleDateFormat
        implements StandIns.StandIn {
    private static final long serialVersionUID = 1L;

    /** The pattern as the app gave it. */
    private String pattern;
    /** Whether the pattern has a field the JDK formats differently (see the class docs). */
    private boolean custom;
    private final Locale locale;

    public SimpleDateFormat() {
        super();
        locale = Locale.getDefault(Locale.Category.FORMAT);
        pattern = super.toPattern();
    }

    public SimpleDateFormat(String pattern) {
        this(pattern, Locale.getDefault(Locale.Category.FORMAT));
    }

    public SimpleDateFormat(String pattern, Locale locale) {
        super(jdkPattern(pattern), locale);
        this.locale = locale;
        setPattern(pattern);
    }

    public SimpleDateFormat(String pattern, DateFormatSymbols symbols) {
        super(jdkPattern(pattern), symbols);
        locale = Locale.getDefault(Locale.Category.FORMAT);
        setPattern(pattern);
    }

    @Override
    public void applyPattern(String pattern) {
        super.applyPattern(jdkPattern(pattern));
        setPattern(pattern);
    }

    @Override
    public void applyLocalizedPattern(String pattern) {
        super.applyLocalizedPattern(pattern);
        this.pattern = super.toPattern();
        custom = false;
    }

    @Override
    public String toPattern() {
        return pattern;
    }

    @Override
    public StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition pos) {
        if (!custom) {
            return super.format(date, toAppendTo, pos);
        }
        String jdk = super.toPattern();
        calendar.setTime(date);
        super.applyPattern(expand());
        try {
            return super.format(date, toAppendTo, pos);
        } finally {
            super.applyPattern(jdk);
        }
    }

    private void setPattern(String pattern) {
        this.pattern = pattern;
        custom = false;
        Scanner s = new Scanner(pattern);
        while (s.next()) {
            if (s.letter != 0 && isCustom(s.letter, s.count)) {
                custom = true;
                return;
            }
        }
    }

    private static boolean isCustom(char letter, int count) {
        switch (letter) {
            case 'c':
            case 'b':
            case 'B':
                return true;
            case 'E':
            case 'M':
            case 'L':
                return count == 5;
            default:
                return false;
        }
    }

    /** {@code pattern} in the JDK's letters, for parsing (see the class docs). */
    static String jdkPattern(String pattern) {
        if (pattern == null) {
            throw new NullPointerException();
        }
        if (pattern.indexOf('c') < 0 && pattern.indexOf('b') < 0 && pattern.indexOf('B') < 0) {
            return pattern;
        }
        Pattern out = new Pattern(pattern.length());
        Scanner s = new Scanner(pattern);
        while (s.next()) {
            if (s.letter == 0) {
                out.literal(s.text);
            } else if (s.letter == 'c') {
                out.field('E', s.count);
            } else if (s.letter != 'b' && s.letter != 'B') {
                out.field(s.letter, s.count);
            }
        }
        return out.toString();
    }

    /** The pattern with every custom field replaced by its text for {@link #calendar}. */
    private String expand() {
        Pattern out = new Pattern(pattern.length() + 16);
        Scanner s = new Scanner(pattern);
        while (s.next()) {
            if (s.letter == 0) {
                out.literal(s.text);
            } else if (!isCustom(s.letter, s.count)) {
                out.field(s.letter, s.count);
            } else {
                String text = text(s.letter, s.count);
                if (text != null) {
                    out.literal(text);
                } else {
                    out.field(s.letter == 'c' ? 'E' : s.letter, Math.min(s.count, 4));
                }
            }
        }
        return out.toString();
    }

    /** The text of custom field {@code letter} x {@code count}, or null if unknown. */
    private String text(char letter, int count) {
        switch (letter) {
            case 'b':
            case 'B':
                return "";
            case 'c': {
                int style = count == 4 ? Calendar.LONG_STANDALONE
                        : count == 5 ? Calendar.NARROW_STANDALONE : Calendar.SHORT_STANDALONE;
                return calendar.getDisplayName(Calendar.DAY_OF_WEEK, style, locale);
            }
            case 'E':
                return calendar.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.NARROW_FORMAT, locale);
            case 'M':
                return calendar.getDisplayName(Calendar.MONTH, Calendar.NARROW_FORMAT, locale);
            case 'L':
                return calendar.getDisplayName(Calendar.MONTH, Calendar.NARROW_STANDALONE, locale);
            default:
                return null;
        }
    }

    /**
     * Splits a pattern into literal text and runs of one pattern letter, as libcore's
     * {@code compile} does: text in single quotes and every non-letter is literal, and
     * {@code ''} is a quote character inside quotes or out.
     */
    private static final class Scanner {
        private final String p;
        private int i;
        /** The run's letter, or 0 for literal text. */
        char letter;
        int count;
        final StringBuilder text = new StringBuilder();

        Scanner(String p) {
            this.p = p;
        }

        boolean next() {
            int n = p.length();
            if (i >= n) {
                return false;
            }
            char ch = p.charAt(i);
            if (isLetter(ch)) {
                int start = i;
                while (i < n && p.charAt(i) == ch) {
                    i++;
                }
                letter = ch;
                count = i - start;
                return true;
            }
            letter = 0;
            text.setLength(0);
            boolean quoted = false;
            while (i < n) {
                ch = p.charAt(i);
                if (ch == '\'') {
                    if (i + 1 < n && p.charAt(i + 1) == '\'') {
                        text.append('\'');
                        i += 2;
                        continue;
                    }
                    quoted = !quoted;
                    i++;
                    continue;
                }
                if (!quoted && isLetter(ch)) {
                    break;
                }
                text.append(ch);
                i++;
            }
            return true;
        }

        private static boolean isLetter(char ch) {
            return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
        }
    }

    /** Builds a pattern, merging adjacent literal text into one quoted run. */
    private static final class Pattern {
        private final StringBuilder out;
        private final StringBuilder literal = new StringBuilder();

        Pattern(int capacity) {
            out = new StringBuilder(capacity);
        }

        void literal(CharSequence text) {
            literal.append(text);
        }

        void field(char letter, int count) {
            flush();
            for (int k = 0; k < count; k++) {
                out.append(letter);
            }
        }

        private void flush() {
            if (literal.length() == 0) {
                return;
            }
            out.append('\'');
            for (int k = 0; k < literal.length(); k++) {
                char ch = literal.charAt(k);
                out.append(ch);
                if (ch == '\'') {
                    out.append('\'');
                }
            }
            out.append('\'');
            literal.setLength(0);
        }

        @Override
        public String toString() {
            flush();
            return out.toString();
        }
    }
}
