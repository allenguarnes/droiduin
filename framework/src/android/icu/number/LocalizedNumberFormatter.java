package android.icu.number;

import android.icu.util.MeasureUnit;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * A number formatter with a locale, over the JDK's CLDR number data
 * ({@link java.text.DecimalFormat}, {@link java.text.CompactNumberFormat}): precision
 * (fraction or significant digits, rounding mode, ICU's defaults), grouping on or off, sign
 * display (accounting styles as their plain ones), compact and scientific notation, and
 * units. Unit names are not localized: short symbols for common units (°C, km, kg, %...),
 * otherwise the CLDR identifier, and English plurals for full names. Usage preferences cover
 * temperature (Fahrenheit in the US and its CLDR peers, the {@code mu} locale keyword);
 * other usages keep the input unit.
 */
public class LocalizedNumberFormatter extends android.icu.number.NumberFormatterSettings<android.icu.number.LocalizedNumberFormatter> {
    /** Regions whose CLDR temperature preference is Fahrenheit. */
    private static final java.util.Set<String> FAHRENHEIT_REGIONS =
            java.util.Set.of("US", "BS", "BZ", "KY", "PR", "PW");
    /** Short unit symbols by identifier; {@code {0}} is the number. */
    private static final java.util.Map<String, String> SHORT = java.util.Map.ofEntries(
            java.util.Map.entry("celsius", "{0}°C"), java.util.Map.entry("fahrenheit", "{0}°F"),
            java.util.Map.entry("kelvin", "{0} K"), java.util.Map.entry("percent", "{0}%"),
            java.util.Map.entry("permille", "{0}‰"), java.util.Map.entry("meter", "{0} m"),
            java.util.Map.entry("kilometer", "{0} km"),
            java.util.Map.entry("centimeter", "{0} cm"),
            java.util.Map.entry("millimeter", "{0} mm"), java.util.Map.entry("mile", "{0} mi"),
            java.util.Map.entry("foot", "{0} ft"), java.util.Map.entry("inch", "{0} in"),
            java.util.Map.entry("yard", "{0} yd"), java.util.Map.entry("kilogram", "{0} kg"),
            java.util.Map.entry("gram", "{0} g"), java.util.Map.entry("pound", "{0} lb"),
            java.util.Map.entry("ounce", "{0} oz"), java.util.Map.entry("liter", "{0} L"),
            java.util.Map.entry("milliliter", "{0} mL"), java.util.Map.entry("byte", "{0} byte"),
            java.util.Map.entry("kilobyte", "{0} kB"), java.util.Map.entry("megabyte", "{0} MB"),
            java.util.Map.entry("gigabyte", "{0} GB"), java.util.Map.entry("terabyte", "{0} TB"),
            java.util.Map.entry("second", "{0} sec"), java.util.Map.entry("minute", "{0} min"),
            java.util.Map.entry("hour", "{0} hr"), java.util.Map.entry("millisecond", "{0} ms"),
            java.util.Map.entry("kilometer-per-hour", "{0} km/h"),
            java.util.Map.entry("mile-per-hour", "{0} mph"),
            java.util.Map.entry("meter-per-second", "{0} m/s"),
            java.util.Map.entry("hectopascal", "{0} hPa"), java.util.Map.entry("watt", "{0} W"),
            java.util.Map.entry("kilowatt", "{0} kW"), java.util.Map.entry("hertz", "{0} Hz"));

    /** CLDR's per-unit symbols where they differ from the standalone ones ("km/h"). */
    private static final java.util.Map<String, String> PER_SHORT = java.util.Map.of(
            "hour", "h", "second", "s", "day", "d");

    LocalizedNumberFormatter() {
    }

    LocalizedNumberFormatter(Macros macros) {
        super(macros);
    }

    @Override
    LocalizedNumberFormatter create(Macros macros) {
        return new LocalizedNumberFormatter(macros);
    }

    public android.icu.number.FormattedNumber format(long input) {
        return format(BigDecimal.valueOf(input), mMacros.unit);
    }

    public android.icu.number.FormattedNumber format(double input) {
        if (Double.isNaN(input) || Double.isInfinite(input)) {
            java.text.DecimalFormatSymbols symbols = java.text.DecimalFormatSymbols.getInstance(
                    locale());
            String text = Double.isNaN(input) ? symbols.getNaN()
                    : (input < 0 ? symbols.getMinusSign() : "") + symbols.getInfinity();
            return new FormattedNumber(text, BigDecimal.ZERO, mMacros.unit);
        }
        return format(new BigDecimal(Double.toString(input)), mMacros.unit);
    }

    public android.icu.number.FormattedNumber format(Number input) {
        if (input instanceof Double || input instanceof Float) {
            return format(input.doubleValue());
        }
        if (input instanceof BigDecimal d) {
            return format(d, mMacros.unit);
        }
        if (input instanceof java.math.BigInteger i) {
            return format(new BigDecimal(i), mMacros.unit);
        }
        return format(input.longValue());
    }

    public android.icu.number.FormattedNumber format(android.icu.util.Measure input) {
        Number n = input.getNumber();
        BigDecimal value = n instanceof BigDecimal d ? d : new BigDecimal(n.toString());
        return format(value, input.getUnit());
    }

    public java.text.Format toFormat() {
        throw new droiduin.NotImplemented("android.icu.number.LocalizedNumberFormatter#toFormat()");
    }

    public android.icu.number.UnlocalizedNumberFormatter withoutLocale() {
        Macros m = mMacros.copy();
        m.locale = null;
        return new UnlocalizedNumberFormatter(m);
    }

    private java.util.Locale locale() {
        return mMacros.locale != null ? mMacros.locale
                : java.util.Locale.getDefault(java.util.Locale.Category.FORMAT);
    }

    private FormattedNumber format(BigDecimal value, MeasureUnit unit) {
        final Macros m = mMacros;
        final java.util.Locale locale = locale();
        MeasureUnit out = unit;
        if (m.usage != null && unit != null && "temperature".equals(unit.getType())) {
            out = preferredTemperature(locale, unit);
            value = convertTemperature(value, unit.getSubtype(), out.getSubtype());
        }
        final RoundingMode mode = m.roundingMode != null ? m.roundingMode : RoundingMode.HALF_EVEN;
        final String number;
        final BigDecimal rounded;
        if (m.notation instanceof CompactNotation c) {
            rounded = m.precision != null ? m.precision.round(value, mode) : value;
            number = compact(rounded, c, locale, mode);
        } else {
            Precision p = m.precision != null ? m.precision : Precision.maxFraction(6);
            if (m.notation instanceof ScientificNotation) {
                rounded = value;
                number = scientific(value, (ScientificNotation) m.notation, p, locale, mode);
            } else {
                rounded = p.round(value, mode);
                number = plain(rounded, p, locale);
            }
        }
        String text = signed(number, rounded, locale);
        if (unit != null && m.unitWidth != NumberFormatter.UnitWidth.HIDDEN) {
            text = withUnit(text, rounded, out, m.perUnit);
        }
        return new FormattedNumber(text, rounded, out);
    }

    private String plain(BigDecimal rounded, Precision p, java.util.Locale locale) {
        java.text.DecimalFormat f = (java.text.DecimalFormat) java.text.NumberFormat
                .getNumberInstance(locale);
        f.setGroupingUsed(mMacros.grouping != NumberFormatter.GroupingStrategy.OFF);
        f.setMaximumFractionDigits(Integer.MAX_VALUE);
        int min = p.minFractionDigits(rounded);
        if (p.mHideIfWhole && rounded.stripTrailingZeros().scale() <= 0) {
            min = 0;
        }
        f.setMinimumFractionDigits(min);
        return f.format(rounded.abs());
    }

    /** ICU's compact rounding ({@link android.icu.text.CompactDecimalFormat}) by default. */
    private String compact(BigDecimal value, CompactNotation c, java.util.Locale locale,
            RoundingMode mode) {
        if (mMacros.precision == null) {
            return android.icu.text.CompactDecimalFormat.getInstance(locale,
                    c.mStyle == java.text.NumberFormat.Style.LONG
                            ? android.icu.text.CompactDecimalFormat.CompactStyle.LONG
                            : android.icu.text.CompactDecimalFormat.CompactStyle.SHORT)
                    .format(value.abs());
        }
        java.text.NumberFormat f = java.text.NumberFormat.getCompactNumberInstance(locale,
                c.mStyle);
        f.setRoundingMode(mode);
        f.setGroupingUsed(mMacros.grouping != NumberFormatter.GroupingStrategy.OFF);
        return f.format(value.abs());
    }

    private static String scientific(BigDecimal value, ScientificNotation s, Precision p,
            java.util.Locale locale, RoundingMode mode) {
        java.text.DecimalFormat f = new java.text.DecimalFormat(
                s.mEngineeringInterval == 3 ? "##0.######E0" : "0.######E0",
                java.text.DecimalFormatSymbols.getInstance(locale));
        f.setRoundingMode(mode);
        if (p instanceof Precision.Fraction fr && fr.mMax >= 0) {
            f.setMaximumFractionDigits(fr.mMax);
            f.setMinimumFractionDigits(fr.mMin);
        }
        return f.format(value.abs());
    }

    private String signed(String number, BigDecimal rounded, java.util.Locale locale) {
        java.text.DecimalFormatSymbols symbols = java.text.DecimalFormatSymbols.getInstance(
                locale);
        NumberFormatter.SignDisplay sign = mMacros.sign != null ? mMacros.sign
                : NumberFormatter.SignDisplay.AUTO;
        int signum = rounded.signum();
        switch (sign) {
            case NEVER:
                return number;
            case ALWAYS:
            case ACCOUNTING_ALWAYS:
                return (signum < 0 ? symbols.getMinusSign() : '+') + number;
            case EXCEPT_ZERO:
            case ACCOUNTING_EXCEPT_ZERO:
                return signum == 0 ? number : (signum < 0 ? symbols.getMinusSign() : '+') + number;
            default:
                return signum < 0 ? symbols.getMinusSign() + number : number;
        }
    }

    private String withUnit(String number, BigDecimal value, MeasureUnit unit, MeasureUnit per) {
        String id = unit.getIdentifier();
        if (per != null) {
            // CLDR: "{0} per <unit>" for full names, "/<per-unit symbol>" otherwise.
            if (mMacros.unitWidth == NumberFormatter.UnitWidth.FULL_NAME) {
                return withUnit(number, value, unit, null) + " per "
                        + per.getIdentifier().replace('-', ' ');
            }
            String a = SHORT.getOrDefault(id, "{0} " + id).replace("{0}", "").trim();
            String b = PER_SHORT.getOrDefault(per.getIdentifier(),
                    SHORT.getOrDefault(per.getIdentifier(), "{0} " + per.getIdentifier())
                            .replace("{0}", "").trim());
            return number + " " + a + "/" + b;
        }
        if (mMacros.unitWidth == NumberFormatter.UnitWidth.FULL_NAME) {
            boolean one = value.abs().compareTo(BigDecimal.ONE) == 0;
            if ("celsius".equals(id) || "fahrenheit".equals(id)) {
                return number + (one ? " degree " : " degrees ")
                        + (id.equals("celsius") ? "Celsius" : "Fahrenheit");
            }
            String name = id.replace('-', ' ');
            return number + " " + (one ? name : plural(name));
        }
        return SHORT.getOrDefault(id, "{0} " + id).replace("{0}", number);
    }

    /** English plural of a unit name ("foot" to "feet", "inch" to "inches"). */
    private static String plural(String name) {
        int space = name.indexOf(" per ");
        if (space >= 0) {
            return plural(name.substring(0, space)) + name.substring(space);
        }
        if (name.endsWith("foot")) {
            return name.substring(0, name.length() - 4) + "feet";
        }
        if (name.endsWith("hertz")) {
            return name;
        }
        return name.endsWith("ch") || name.endsWith("s") ? name + "es" : name + "s";
    }

    /** The CLDR temperature preference for {@code locale} ({@code mu} keyword first). */
    private static MeasureUnit preferredTemperature(java.util.Locale locale, MeasureUnit unit) {
        String mu = locale.getUnicodeLocaleType("mu");
        if (mu != null) {
            switch (mu) {
                case "celsius":
                    return MeasureUnit.CELSIUS;
                case "fahrenhe":
                    return MeasureUnit.FAHRENHEIT;
                case "kelvin":
                    return MeasureUnit.KELVIN;
                default:
                    break;
            }
        }
        String region = locale.getUnicodeLocaleType("rg");
        region = region != null && region.length() >= 2
                ? region.substring(0, 2).toUpperCase(java.util.Locale.ROOT) : locale.getCountry();
        return FAHRENHEIT_REGIONS.contains(region) ? MeasureUnit.FAHRENHEIT : MeasureUnit.CELSIUS;
    }

    private static BigDecimal convertTemperature(BigDecimal value, String from, String to) {
        if (from.equals(to)) {
            return value;
        }
        double v = value.doubleValue();
        double kelvin = switch (from) {
            case "celsius" -> v + 273.15;
            case "fahrenheit" -> (v - 32) * 5 / 9 + 273.15;
            default -> v;
        };
        double out = switch (to) {
            case "celsius" -> kelvin - 273.15;
            case "fahrenheit" -> (kelvin - 273.15) * 9 / 5 + 32;
            default -> kelvin;
        };
        return new BigDecimal(Double.toString(out));
    }
}
