package android.icu.text;

import java.text.FieldPosition;
import java.text.ParsePosition;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Date;
import java.util.Locale;

/**
 * An ICU pattern that {@link java.text.SimpleDateFormat} rejects (time zone ids {@code V},
 * {@code O}, quarters, day periods: CLDR letters), formatted and parsed with
 * {@link DateTimeFormatter}, which uses the same letters. The time zone is the format's.
 */
final class JavaTimeDateFormat extends java.text.SimpleDateFormat {
    private final String mPattern;
    private final DateTimeFormatter mFormatter;

    /** A format for {@code pattern}; throws IllegalArgumentException if java.time rejects it too. */
    JavaTimeDateFormat(String pattern, Locale locale) {
        super("", locale);
        mPattern = pattern;
        mFormatter = DateTimeFormatter.ofPattern(toJavaTime(pattern), locale);
    }

    /** ICU's zone id letters: java.time has only {@code VV} (the id) for any count of V. */
    static String toJavaTime(String pattern) {
        StringBuilder out = new StringBuilder(pattern.length());
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            }
            if (!quoted && c == 'V') {
                int j = i;
                while (j < pattern.length() && pattern.charAt(j) == 'V') {
                    j++;
                }
                out.append("VV");
                i = j - 1;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    private ZoneId zone() {
        return getTimeZone().toZoneId();
    }

    @Override
    public StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition pos) {
        mFormatter.formatTo(ZonedDateTime.ofInstant(date.toInstant(), zone()), toAppendTo);
        return toAppendTo;
    }

    @Override
    public Date parse(String text, ParsePosition pos) {
        int start = pos.getIndex();
        try {
            TemporalAccessor t = mFormatter.withZone(zone()).parse(text, pos);
            Instant instant;
            if (t.isSupported(java.time.temporal.ChronoField.INSTANT_SECONDS)) {
                instant = Instant.from(t);
            } else if (t.isSupported(java.time.temporal.ChronoField.HOUR_OF_DAY)) {
                instant = LocalDateTime.from(t).atZone(zone()).toInstant();
            } else {
                instant = LocalDate.from(t).atStartOfDay(zone()).toInstant();
            }
            return Date.from(instant);
        } catch (RuntimeException e) {
            pos.setIndex(start);
            if (pos.getErrorIndex() < 0) {
                pos.setErrorIndex(start);
            }
            return null;
        }
    }

    @Override
    public String toPattern() {
        return mPattern;
    }

    @Override
    public String toLocalizedPattern() {
        return mPattern;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof JavaTimeDateFormat f && f.mPattern.equals(mPattern) && super.equals(o);
    }

    @Override
    public int hashCode() {
        return mPattern.hashCode();
    }
}
