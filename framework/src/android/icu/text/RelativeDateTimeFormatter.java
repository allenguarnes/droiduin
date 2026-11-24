package android.icu.text;

/**
 * Relative dates and times ("in 3 hours", "yesterday", "next Tuesday") with ICU's rules over
 * the CLDR fields of {@link RelativeTimePatterns}. Narrow style reads the short fields. Plural
 * categories come from {@link droiduin.res.PluralRules} (integers; a fractional quantity takes
 * "other"). Numeric weekdays ("in 2 Sundays") have no data and format as an empty string, as
 * ICU does without data. Capitalization applies for the beginning of a sentence only.
 */
public final class RelativeDateTimeFormatter {
    private final android.icu.util.ULocale mLocale;
    private final NumberFormat mNumberFormat;
    private final Style mStyle;
    private final DisplayContext mCapitalization;
    private final String[] mFields;

    private RelativeDateTimeFormatter(android.icu.util.ULocale locale, NumberFormat numberFormat,
            Style style, DisplayContext capitalization) {
        mLocale = locale;
        mNumberFormat = numberFormat != null ? (NumberFormat) numberFormat.clone()
                : NumberFormat.getInstance(locale);
        mStyle = style;
        mCapitalization = capitalization;
        mFields = RelativeTimePatterns.forLocale(locale.toLocale());
    }

    public static android.icu.text.RelativeDateTimeFormatter getInstance() {
        return getInstance(android.icu.util.ULocale.getDefault());
    }

    public static android.icu.text.RelativeDateTimeFormatter getInstance(android.icu.util.ULocale locale) {
        return getInstance(locale, null);
    }

    public static android.icu.text.RelativeDateTimeFormatter getInstance(java.util.Locale locale) {
        return getInstance(android.icu.util.ULocale.forLocale(locale));
    }

    public static android.icu.text.RelativeDateTimeFormatter getInstance(android.icu.util.ULocale locale, android.icu.text.NumberFormat nf) {
        return getInstance(locale, nf, Style.LONG, DisplayContext.CAPITALIZATION_NONE);
    }

    public static android.icu.text.RelativeDateTimeFormatter getInstance(android.icu.util.ULocale locale, android.icu.text.NumberFormat nf, android.icu.text.RelativeDateTimeFormatter.Style style, android.icu.text.DisplayContext capitalizationContext) {
        if (capitalizationContext.type() != DisplayContext.Type.CAPITALIZATION) {
            throw new IllegalArgumentException("capitalizationContext is not a capitalization context.");
        }
        return new RelativeDateTimeFormatter(locale, nf, style, capitalizationContext);
    }

    public static android.icu.text.RelativeDateTimeFormatter getInstance(java.util.Locale locale, android.icu.text.NumberFormat nf) {
        return getInstance(android.icu.util.ULocale.forLocale(locale), nf);
    }

    public String format(double quantity, android.icu.text.RelativeDateTimeFormatter.Direction direction, android.icu.text.RelativeDateTimeFormatter.RelativeUnit unit) {
        if (direction != Direction.LAST && direction != Direction.NEXT) {
            throw new IllegalArgumentException("direction must be NEXT or LAST");
        }
        String number;
        synchronized (mNumberFormat) {
            number = mNumberFormat.format(quantity);
        }
        int base = direction == Direction.NEXT ? 6 : 12;
        int plural = plural(quantity);
        String pattern = field(unitIndex(unit), base + plural);
        if (pattern == null) {
            pattern = field(unitIndex(unit), base + 5);
        }
        if (pattern == null) {
            return "";
        }
        return adjustForContext(apply(pattern, number));
    }

    public String format(android.icu.text.RelativeDateTimeFormatter.Direction direction, android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit unit) {
        if (unit == AbsoluteUnit.NOW && direction != Direction.PLAIN) {
            throw new IllegalArgumentException("NOW can only accept direction PLAIN.");
        }
        String result;
        int weekday = weekday(unit);
        if (direction == Direction.PLAIN && weekday >= 0) {
            java.time.format.TextStyle text = switch (mStyle) {
                case LONG -> java.time.format.TextStyle.FULL_STANDALONE;
                case SHORT -> java.time.format.TextStyle.SHORT_STANDALONE;
                case NARROW -> java.time.format.TextStyle.NARROW_STANDALONE;
            };
            // ICU's Sunday-first order onto java.time's Monday-first one.
            result = java.time.DayOfWeek.of(weekday == 0 ? 7 : weekday)
                    .getDisplayName(text, mLocale.toLocale());
        } else if (unit == AbsoluteUnit.NOW) {
            result = field(7, 2);
        } else {
            int unitIndex = absoluteIndex(unit);
            result = switch (direction) {
                case LAST_2 -> field(unitIndex, 0);
                case LAST -> field(unitIndex, 1);
                case THIS -> field(unitIndex, 2);
                case NEXT -> field(unitIndex, 3);
                case NEXT_2 -> field(unitIndex, 4);
                case PLAIN -> field(unitIndex, 5);
            };
        }
        return result != null ? adjustForContext(result) : null;
    }

    public String format(double offset, android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit unit) {
        // ICU: offsets of -2..2 (1% epsilon) use the unit's relative words when it has them.
        boolean useNumeric = true;
        Direction direction = Direction.THIS;
        if (offset > -2.1 && offset < 2.1) {
            double x100 = offset * 100.0;
            int i = x100 < 0 ? (int) (x100 - 0.5) : (int) (x100 + 0.5);
            switch (i) {
                case -200 -> { direction = Direction.LAST_2; useNumeric = false; }
                case -100 -> { direction = Direction.LAST; useNumeric = false; }
                case 0 -> useNumeric = false;
                case 100 -> { direction = Direction.NEXT; useNumeric = false; }
                case 200 -> { direction = Direction.NEXT_2; useNumeric = false; }
                default -> { }
            }
        }
        AbsoluteUnit absolute = switch (unit) {
            case YEAR -> AbsoluteUnit.YEAR;
            case QUARTER -> AbsoluteUnit.QUARTER;
            case MONTH -> AbsoluteUnit.MONTH;
            case WEEK -> AbsoluteUnit.WEEK;
            case DAY -> AbsoluteUnit.DAY;
            case HOUR -> AbsoluteUnit.HOUR;
            case MINUTE -> AbsoluteUnit.MINUTE;
            case SECOND -> AbsoluteUnit.NOW;
            case SUNDAY -> AbsoluteUnit.SUNDAY;
            case MONDAY -> AbsoluteUnit.MONDAY;
            case TUESDAY -> AbsoluteUnit.TUESDAY;
            case WEDNESDAY -> AbsoluteUnit.WEDNESDAY;
            case THURSDAY -> AbsoluteUnit.THURSDAY;
            case FRIDAY -> AbsoluteUnit.FRIDAY;
            case SATURDAY -> AbsoluteUnit.SATURDAY;
        };
        if (unit == RelativeDateTimeUnit.SECOND) {
            if (direction == Direction.THIS) {
                direction = Direction.PLAIN;
            } else {
                useNumeric = true;
            }
        }
        if (!useNumeric) {
            String result = format(direction, absolute);
            if (result != null && !result.isEmpty()) {
                return result;
            }
        }
        return formatNumeric(offset, unit);
    }

    public String formatNumeric(double offset, android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit unit) {
        RelativeUnit relative = switch (unit) {
            case YEAR -> RelativeUnit.YEARS;
            case MONTH -> RelativeUnit.MONTHS;
            case WEEK -> RelativeUnit.WEEKS;
            case DAY -> RelativeUnit.DAYS;
            case HOUR -> RelativeUnit.HOURS;
            case MINUTE -> RelativeUnit.MINUTES;
            case SECOND -> RelativeUnit.SECONDS;
            default -> null;
        };
        Direction direction = Direction.NEXT;
        if (Double.compare(offset, 0.0) < 0) { // -0.0 too
            direction = Direction.LAST;
            offset = -offset;
        }
        if (relative == null) {
            if (unit != RelativeDateTimeUnit.QUARTER) {
                return ""; // numeric weekdays: no data
            }
            String number;
            synchronized (mNumberFormat) {
                number = mNumberFormat.format(offset);
            }
            int base = direction == Direction.NEXT ? 6 : 12;
            String pattern = field(1, base + plural(offset));
            if (pattern == null) {
                pattern = field(1, base + 5);
            }
            return pattern == null ? "" : adjustForContext(apply(pattern, number));
        }
        return format(offset, direction, relative);
    }

    public android.icu.text.RelativeDateTimeFormatter.FormattedRelativeDateTime formatNumericToValue(double offset, android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit unit) {
        return new FormattedRelativeDateTime(formatNumeric(offset, unit));
    }

    public android.icu.text.RelativeDateTimeFormatter.FormattedRelativeDateTime formatToValue(double quantity, android.icu.text.RelativeDateTimeFormatter.Direction direction, android.icu.text.RelativeDateTimeFormatter.RelativeUnit unit) {
        return new FormattedRelativeDateTime(format(quantity, direction, unit));
    }

    public android.icu.text.RelativeDateTimeFormatter.FormattedRelativeDateTime formatToValue(android.icu.text.RelativeDateTimeFormatter.Direction direction, android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit unit) {
        String s = format(direction, unit);
        return s == null ? null : new FormattedRelativeDateTime(s);
    }

    public android.icu.text.RelativeDateTimeFormatter.FormattedRelativeDateTime formatToValue(double offset, android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit unit) {
        return new FormattedRelativeDateTime(format(offset, unit));
    }

    /** The locale's glue of a relative date and a time ("{0}, {1}" in English). */
    public String combineDateAndTime(String relativeDateString, String timeString) {
        String glue = mFields != null ? mFields[RelativeTimePatterns.GLUE] : null;
        if (glue == null) {
            glue = "{0}, {1}";
        }
        // One pass, so a "{1}" inside the date is not replaced again.
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < glue.length(); i++) {
            if (glue.startsWith("{0}", i)) {
                out.append(relativeDateString);
                i += 2;
            } else if (glue.startsWith("{1}", i)) {
                out.append(timeString);
                i += 2;
            } else {
                out.append(glue.charAt(i));
            }
        }
        return out.toString();
    }

    public android.icu.text.DisplayContext getCapitalizationContext() {
        return mCapitalization;
    }

    public android.icu.text.RelativeDateTimeFormatter.Style getFormatStyle() {
        return mStyle;
    }

    public android.icu.text.NumberFormat getNumberFormat() {
        synchronized (mNumberFormat) {
            return (NumberFormat) mNumberFormat.clone();
        }
    }

    /** The field {@code slot} of unit {@code unit}, falling back from short to long style. */
    private String field(int unit, int slot) {
        if (mFields == null) {
            return null;
        }
        int perStyle = RelativeTimePatterns.UNITS * RelativeTimePatterns.SLOTS;
        int key = unit * RelativeTimePatterns.SLOTS + slot;
        if (mStyle != Style.LONG && mFields[perStyle + key] != null) {
            return mFields[perStyle + key];
        }
        return mFields[key];
    }

    /** The plural slot (zero, one, two, few, many, other) of {@code quantity}. */
    private int plural(double quantity) {
        if (quantity != Math.rint(quantity) || Math.abs(quantity) > Integer.MAX_VALUE) {
            return 5;
        }
        return switch (droiduin.res.PluralRules.select(mLocale.toLocale(), (int) quantity)) {
            case droiduin.res.PluralRules.ZERO -> 0;
            case droiduin.res.PluralRules.ONE -> 1;
            case droiduin.res.PluralRules.TWO -> 2;
            case droiduin.res.PluralRules.FEW -> 3;
            case droiduin.res.PluralRules.MANY -> 4;
            default -> 5;
        };
    }

    /** {@code pattern} with {@code {0}} replaced, quotes resolved as ICU's SimpleFormatter. */
    private static String apply(String pattern, String number) {
        StringBuilder out = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '\'') {
                    out.append('\'');
                    i++;
                } else if (quoted || (i + 1 < pattern.length()
                        && "{}".indexOf(pattern.charAt(i + 1)) >= 0)) {
                    quoted = !quoted;
                } else {
                    out.append(c);
                }
            } else if (!quoted && pattern.startsWith("{0}", i)) {
                out.append(number);
                i += 2;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private String adjustForContext(String s) {
        if (mCapitalization != DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE
                || s.isEmpty() || !Character.isLowerCase(s.codePointAt(0))) {
            return s;
        }
        int first = Character.charCount(s.codePointAt(0));
        return s.substring(0, first).toUpperCase(mLocale.toLocale()) + s.substring(first);
    }

    /** {@link RelativeTimePatterns}' unit index of a relative unit. */
    private static int unitIndex(RelativeUnit unit) {
        return switch (unit) {
            case YEARS -> 0;
            case MONTHS -> 2;
            case WEEKS -> 3;
            case DAYS -> 4;
            case HOURS -> 5;
            case MINUTES -> 6;
            case SECONDS -> 7;
        };
    }

    /** {@link RelativeTimePatterns}' unit index of an absolute unit. */
    private static int absoluteIndex(AbsoluteUnit unit) {
        return switch (unit) {
            case YEAR -> 0;
            case QUARTER -> 1;
            case MONTH -> 2;
            case WEEK -> 3;
            case DAY -> 4;
            case HOUR -> 5;
            case MINUTE -> 6;
            case NOW -> 7;
            default -> 8 + weekday(unit);
        };
    }

    /** 0 for Sunday .. 6 for Saturday; -1 for other units. */
    private static int weekday(AbsoluteUnit unit) {
        return switch (unit) {
            case SUNDAY -> 0;
            case MONDAY -> 1;
            case TUESDAY -> 2;
            case WEDNESDAY -> 3;
            case THURSDAY -> 4;
            case FRIDAY -> 5;
            case SATURDAY -> 6;
            default -> -1;
        };
    }

    public enum AbsoluteUnit {
        SUNDAY, MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, DAY, WEEK, MONTH, YEAR,
        NOW, QUARTER, HOUR, MINUTE;
    }

    public enum Direction {
        LAST_2, LAST, THIS, NEXT, NEXT_2, PLAIN;
    }

    /** A formatted relative date; it reports no field positions. */
    public static class FormattedRelativeDateTime implements android.icu.text.FormattedValue {
        private final String mText;

        FormattedRelativeDateTime(String text) {
            mText = text;
        }

        public <A extends java.lang.Appendable> A appendTo(A appendable) {
            try {
                appendable.append(mText);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            return appendable;
        }

        public char charAt(int index) {
            return mText.charAt(index);
        }

        public int length() {
            return mText.length();
        }

        public boolean nextPosition(android.icu.text.ConstrainedFieldPosition cfpos) {
            return false;
        }

        public CharSequence subSequence(int start, int end) {
            return mText.subSequence(start, end);
        }

        public java.text.AttributedCharacterIterator toCharacterIterator() {
            return new java.text.AttributedString(mText).getIterator();
        }

        public String toString() {
            return mText;
        }
    }

    public enum RelativeDateTimeUnit {
        YEAR, QUARTER, MONTH, WEEK, DAY, HOUR, MINUTE, SECOND, SUNDAY, MONDAY, TUESDAY,
        WEDNESDAY, THURSDAY, FRIDAY, SATURDAY;
    }

    public enum RelativeUnit {
        SECONDS, MINUTES, HOURS, DAYS, WEEKS, MONTHS, YEARS;
    }

    public enum Style {
        LONG, SHORT, NARROW;
    }
}
