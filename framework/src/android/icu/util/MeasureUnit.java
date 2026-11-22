package android.icu.util;

/**
 * ICU measurement units: the built-in units by CLDR type and identifier, looked up by
 * {@link #forIdentifier} and listed by {@link #getAvailable}. Compound units (products,
 * prefixes, dimensionality) are not implemented: built-in "-per-" units report
 * {@link Complexity#COMPOUND}.
 */
public class MeasureUnit implements java.io.Serializable {
    /** The built-in units by identifier, in declaration order (before the constants). */
    private static final java.util.LinkedHashMap<String, MeasureUnit> BUILT_IN =
            new java.util.LinkedHashMap<>();
    public static final android.icu.util.MeasureUnit ACRE = new MeasureUnit("area", "acre");
    public static final android.icu.util.MeasureUnit ACRE_FOOT = new MeasureUnit("volume", "acre-foot");
    public static final android.icu.util.MeasureUnit AMPERE = new MeasureUnit("electric", "ampere");
    public static final android.icu.util.MeasureUnit ARC_MINUTE = new MeasureUnit("angle", "arc-minute");
    public static final android.icu.util.MeasureUnit ARC_SECOND = new MeasureUnit("angle", "arc-second");
    public static final android.icu.util.MeasureUnit ASTRONOMICAL_UNIT = new MeasureUnit("length", "astronomical-unit");
    public static final android.icu.util.MeasureUnit ATMOSPHERE = new MeasureUnit("pressure", "atmosphere");
    public static final android.icu.util.MeasureUnit BEAUFORT = new MeasureUnit("speed", "beaufort");
    public static final android.icu.util.MeasureUnit BIT = new MeasureUnit("digital", "bit");
    public static final android.icu.util.MeasureUnit BUSHEL = new MeasureUnit("volume", "bushel");
    public static final android.icu.util.MeasureUnit BYTE = new MeasureUnit("digital", "byte");
    public static final android.icu.util.MeasureUnit CALORIE = new MeasureUnit("energy", "calorie");
    public static final android.icu.util.MeasureUnit CANDELA = new MeasureUnit("light", "candela");
    public static final android.icu.util.MeasureUnit CARAT = new MeasureUnit("mass", "carat");
    public static final android.icu.util.MeasureUnit CELSIUS = new MeasureUnit("temperature", "celsius");
    public static final android.icu.util.MeasureUnit CENTILITER = new MeasureUnit("volume", "centiliter");
    public static final android.icu.util.MeasureUnit CENTIMETER = new MeasureUnit("length", "centimeter");
    public static final android.icu.util.MeasureUnit CENTURY = new MeasureUnit("duration", "century");
    public static final android.icu.util.MeasureUnit CUBIC_CENTIMETER = new MeasureUnit("volume", "cubic-centimeter");
    public static final android.icu.util.MeasureUnit CUBIC_FOOT = new MeasureUnit("volume", "cubic-foot");
    public static final android.icu.util.MeasureUnit CUBIC_INCH = new MeasureUnit("volume", "cubic-inch");
    public static final android.icu.util.MeasureUnit CUBIC_KILOMETER = new MeasureUnit("volume", "cubic-kilometer");
    public static final android.icu.util.MeasureUnit CUBIC_METER = new MeasureUnit("volume", "cubic-meter");
    public static final android.icu.util.MeasureUnit CUBIC_MILE = new MeasureUnit("volume", "cubic-mile");
    public static final android.icu.util.MeasureUnit CUBIC_YARD = new MeasureUnit("volume", "cubic-yard");
    public static final android.icu.util.MeasureUnit CUP = new MeasureUnit("volume", "cup");
    public static final android.icu.util.MeasureUnit CUP_METRIC = new MeasureUnit("volume", "cup-metric");
    public static final android.icu.util.TimeUnit DAY = new TimeUnit("duration", "day");
    public static final android.icu.util.MeasureUnit DECADE = new MeasureUnit("duration", "decade");
    public static final android.icu.util.MeasureUnit DECILITER = new MeasureUnit("volume", "deciliter");
    public static final android.icu.util.MeasureUnit DECIMETER = new MeasureUnit("length", "decimeter");
    public static final android.icu.util.MeasureUnit DEGREE = new MeasureUnit("angle", "degree");
    public static final android.icu.util.MeasureUnit DOT = new MeasureUnit("graphics", "dot");
    public static final android.icu.util.MeasureUnit DOT_PER_CENTIMETER = new MeasureUnit("graphics", "dot-per-centimeter");
    public static final android.icu.util.MeasureUnit DOT_PER_INCH = new MeasureUnit("graphics", "dot-per-inch");
    public static final android.icu.util.MeasureUnit EM = new MeasureUnit("graphics", "em");
    public static final android.icu.util.MeasureUnit FAHRENHEIT = new MeasureUnit("temperature", "fahrenheit");
    public static final android.icu.util.MeasureUnit FATHOM = new MeasureUnit("length", "fathom");
    public static final android.icu.util.MeasureUnit FLUID_OUNCE = new MeasureUnit("volume", "fluid-ounce");
    public static final android.icu.util.MeasureUnit FOODCALORIE = new MeasureUnit("energy", "foodcalorie");
    public static final android.icu.util.MeasureUnit FOOT = new MeasureUnit("length", "foot");
    public static final android.icu.util.MeasureUnit FURLONG = new MeasureUnit("length", "furlong");
    public static final android.icu.util.MeasureUnit GALLON = new MeasureUnit("volume", "gallon");
    public static final android.icu.util.MeasureUnit GALLON_IMPERIAL = new MeasureUnit("volume", "gallon-imperial");
    public static final android.icu.util.MeasureUnit GASOLINE_ENERGY_DENSITY = new MeasureUnit("pressure", "gasoline-energy-density");
    public static final android.icu.util.MeasureUnit GENERIC_TEMPERATURE = new MeasureUnit("temperature", "generic");
    public static final android.icu.util.MeasureUnit GIGABIT = new MeasureUnit("digital", "gigabit");
    public static final android.icu.util.MeasureUnit GIGABYTE = new MeasureUnit("digital", "gigabyte");
    public static final android.icu.util.MeasureUnit GIGAHERTZ = new MeasureUnit("frequency", "gigahertz");
    public static final android.icu.util.MeasureUnit GIGAWATT = new MeasureUnit("power", "gigawatt");
    public static final android.icu.util.MeasureUnit GRAM = new MeasureUnit("mass", "gram");
    public static final android.icu.util.MeasureUnit G_FORCE = new MeasureUnit("acceleration", "g-force");
    public static final android.icu.util.MeasureUnit HECTARE = new MeasureUnit("area", "hectare");
    public static final android.icu.util.MeasureUnit HECTOLITER = new MeasureUnit("volume", "hectoliter");
    public static final android.icu.util.MeasureUnit HECTOPASCAL = new MeasureUnit("pressure", "hectopascal");
    public static final android.icu.util.MeasureUnit HERTZ = new MeasureUnit("frequency", "hertz");
    public static final android.icu.util.MeasureUnit HORSEPOWER = new MeasureUnit("power", "horsepower");
    public static final android.icu.util.TimeUnit HOUR = new TimeUnit("duration", "hour");
    public static final android.icu.util.MeasureUnit INCH = new MeasureUnit("length", "inch");
    public static final android.icu.util.MeasureUnit INCH_HG = new MeasureUnit("pressure", "inch-ofhg");
    public static final android.icu.util.MeasureUnit ITEM = new MeasureUnit("concentr", "item");
    public static final android.icu.util.MeasureUnit JOULE = new MeasureUnit("energy", "joule");
    public static final android.icu.util.MeasureUnit KARAT = new MeasureUnit("concentr", "karat");
    public static final android.icu.util.MeasureUnit KELVIN = new MeasureUnit("temperature", "kelvin");
    public static final android.icu.util.MeasureUnit KILOBIT = new MeasureUnit("digital", "kilobit");
    public static final android.icu.util.MeasureUnit KILOBYTE = new MeasureUnit("digital", "kilobyte");
    public static final android.icu.util.MeasureUnit KILOCALORIE = new MeasureUnit("energy", "kilocalorie");
    public static final android.icu.util.MeasureUnit KILOGRAM = new MeasureUnit("mass", "kilogram");
    public static final android.icu.util.MeasureUnit KILOHERTZ = new MeasureUnit("frequency", "kilohertz");
    public static final android.icu.util.MeasureUnit KILOJOULE = new MeasureUnit("energy", "kilojoule");
    public static final android.icu.util.MeasureUnit KILOMETER = new MeasureUnit("length", "kilometer");
    public static final android.icu.util.MeasureUnit KILOMETER_PER_HOUR = new MeasureUnit("speed", "kilometer-per-hour");
    public static final android.icu.util.MeasureUnit KILOWATT = new MeasureUnit("power", "kilowatt");
    public static final android.icu.util.MeasureUnit KILOWATT_HOUR = new MeasureUnit("energy", "kilowatt-hour");
    public static final android.icu.util.MeasureUnit KILOWATT_HOUR_PER_100_KILOMETER = new MeasureUnit("force", "kilowatt-hour-per-100-kilometer");
    public static final android.icu.util.MeasureUnit KNOT = new MeasureUnit("speed", "knot");
    public static final android.icu.util.MeasureUnit LIGHT_YEAR = new MeasureUnit("length", "light-year");
    public static final android.icu.util.MeasureUnit LITER = new MeasureUnit("volume", "liter");
    public static final android.icu.util.MeasureUnit LITER_PER_100KILOMETERS = new MeasureUnit("consumption", "liter-per-100-kilometer");
    public static final android.icu.util.MeasureUnit LITER_PER_KILOMETER = new MeasureUnit("consumption", "liter-per-kilometer");
    public static final android.icu.util.MeasureUnit LUMEN = new MeasureUnit("light", "lumen");
    public static final android.icu.util.MeasureUnit LUX = new MeasureUnit("light", "lux");
    public static final android.icu.util.MeasureUnit MEGABIT = new MeasureUnit("digital", "megabit");
    public static final android.icu.util.MeasureUnit MEGABYTE = new MeasureUnit("digital", "megabyte");
    public static final android.icu.util.MeasureUnit MEGAHERTZ = new MeasureUnit("frequency", "megahertz");
    public static final android.icu.util.MeasureUnit MEGALITER = new MeasureUnit("volume", "megaliter");
    public static final android.icu.util.MeasureUnit MEGAPIXEL = new MeasureUnit("graphics", "megapixel");
    public static final android.icu.util.MeasureUnit MEGAWATT = new MeasureUnit("power", "megawatt");
    public static final android.icu.util.MeasureUnit METER = new MeasureUnit("length", "meter");
    public static final android.icu.util.MeasureUnit METER_PER_SECOND = new MeasureUnit("speed", "meter-per-second");
    public static final android.icu.util.MeasureUnit METER_PER_SECOND_SQUARED = new MeasureUnit("acceleration", "meter-per-square-second");
    public static final android.icu.util.MeasureUnit METRIC_TON = new MeasureUnit("mass", "tonne");
    public static final android.icu.util.MeasureUnit MICROGRAM = new MeasureUnit("mass", "microgram");
    public static final android.icu.util.MeasureUnit MICROMETER = new MeasureUnit("length", "micrometer");
    public static final android.icu.util.MeasureUnit MICROSECOND = new MeasureUnit("duration", "microsecond");
    public static final android.icu.util.MeasureUnit MILE = new MeasureUnit("length", "mile");
    public static final android.icu.util.MeasureUnit MILE_PER_GALLON = new MeasureUnit("consumption", "mile-per-gallon");
    public static final android.icu.util.MeasureUnit MILE_PER_GALLON_IMPERIAL = new MeasureUnit("consumption", "mile-per-gallon-imperial");
    public static final android.icu.util.MeasureUnit MILE_PER_HOUR = new MeasureUnit("speed", "mile-per-hour");
    public static final android.icu.util.MeasureUnit MILE_SCANDINAVIAN = new MeasureUnit("length", "mile-scandinavian");
    public static final android.icu.util.MeasureUnit MILLIAMPERE = new MeasureUnit("electric", "milliampere");
    public static final android.icu.util.MeasureUnit MILLIBAR = new MeasureUnit("pressure", "millibar");
    public static final android.icu.util.MeasureUnit MILLIGRAM = new MeasureUnit("mass", "milligram");
    public static final android.icu.util.MeasureUnit MILLIGRAM_OFGLUCOSE_PER_DECILITER = new MeasureUnit("concentr", "milligram-ofglucose-per-deciliter");
    public static final android.icu.util.MeasureUnit MILLIGRAM_PER_DECILITER = new MeasureUnit("concentr", "milligram-per-deciliter");
    public static final android.icu.util.MeasureUnit MILLILITER = new MeasureUnit("volume", "milliliter");
    public static final android.icu.util.MeasureUnit MILLIMETER = new MeasureUnit("length", "millimeter");
    public static final android.icu.util.MeasureUnit MILLIMETER_OF_MERCURY = new MeasureUnit("pressure", "millimeter-ofhg");
    public static final android.icu.util.MeasureUnit MILLIMOLE_PER_LITER = new MeasureUnit("concentr", "millimole-per-liter");
    public static final android.icu.util.MeasureUnit MILLISECOND = new MeasureUnit("duration", "millisecond");
    public static final android.icu.util.MeasureUnit MILLIWATT = new MeasureUnit("power", "milliwatt");
    public static final android.icu.util.TimeUnit MINUTE = new TimeUnit("duration", "minute");
    public static final android.icu.util.TimeUnit MONTH = new TimeUnit("duration", "month");
    public static final android.icu.util.MeasureUnit NANOMETER = new MeasureUnit("length", "nanometer");
    public static final android.icu.util.MeasureUnit NANOSECOND = new MeasureUnit("duration", "nanosecond");
    public static final android.icu.util.MeasureUnit NAUTICAL_MILE = new MeasureUnit("length", "nautical-mile");
    public static final android.icu.util.MeasureUnit OHM = new MeasureUnit("electric", "ohm");
    public static final android.icu.util.MeasureUnit OUNCE = new MeasureUnit("mass", "ounce");
    public static final android.icu.util.MeasureUnit OUNCE_TROY = new MeasureUnit("mass", "ounce-troy");
    public static final android.icu.util.MeasureUnit PARSEC = new MeasureUnit("length", "parsec");
    public static final android.icu.util.MeasureUnit PART_PER_MILLION = new MeasureUnit("concentr", "permillion");
    public static final android.icu.util.MeasureUnit PERCENT = new MeasureUnit("concentr", "percent");
    public static final android.icu.util.MeasureUnit PERMILLE = new MeasureUnit("concentr", "permille");
    public static final android.icu.util.MeasureUnit PETABYTE = new MeasureUnit("digital", "petabyte");
    public static final android.icu.util.MeasureUnit PICOMETER = new MeasureUnit("length", "picometer");
    public static final android.icu.util.MeasureUnit PINT = new MeasureUnit("volume", "pint");
    public static final android.icu.util.MeasureUnit PINT_METRIC = new MeasureUnit("volume", "pint-metric");
    public static final android.icu.util.MeasureUnit PIXEL = new MeasureUnit("graphics", "pixel");
    public static final android.icu.util.MeasureUnit PIXEL_PER_CENTIMETER = new MeasureUnit("graphics", "pixel-per-centimeter");
    public static final android.icu.util.MeasureUnit PIXEL_PER_INCH = new MeasureUnit("graphics", "pixel-per-inch");
    public static final android.icu.util.MeasureUnit POINT = new MeasureUnit("length", "point");
    public static final android.icu.util.MeasureUnit POUND = new MeasureUnit("mass", "pound");
    public static final android.icu.util.MeasureUnit POUND_PER_SQUARE_INCH = new MeasureUnit("pressure", "pound-force-per-square-inch");
    public static final android.icu.util.MeasureUnit QUART = new MeasureUnit("volume", "quart");
    public static final android.icu.util.MeasureUnit QUARTER = new MeasureUnit("duration", "quarter");
    public static final android.icu.util.MeasureUnit RADIAN = new MeasureUnit("angle", "radian");
    public static final android.icu.util.MeasureUnit REVOLUTION_ANGLE = new MeasureUnit("angle", "revolution");
    public static final android.icu.util.TimeUnit SECOND = new TimeUnit("duration", "second");
    public static final android.icu.util.MeasureUnit SQUARE_CENTIMETER = new MeasureUnit("area", "square-centimeter");
    public static final android.icu.util.MeasureUnit SQUARE_FOOT = new MeasureUnit("area", "square-foot");
    public static final android.icu.util.MeasureUnit SQUARE_INCH = new MeasureUnit("area", "square-inch");
    public static final android.icu.util.MeasureUnit SQUARE_KILOMETER = new MeasureUnit("area", "square-kilometer");
    public static final android.icu.util.MeasureUnit SQUARE_METER = new MeasureUnit("area", "square-meter");
    public static final android.icu.util.MeasureUnit SQUARE_MILE = new MeasureUnit("area", "square-mile");
    public static final android.icu.util.MeasureUnit SQUARE_YARD = new MeasureUnit("area", "square-yard");
    public static final android.icu.util.MeasureUnit STONE = new MeasureUnit("mass", "stone");
    public static final android.icu.util.MeasureUnit TABLESPOON = new MeasureUnit("volume", "tablespoon");
    public static final android.icu.util.MeasureUnit TEASPOON = new MeasureUnit("volume", "teaspoon");
    public static final android.icu.util.MeasureUnit TERABIT = new MeasureUnit("digital", "terabit");
    public static final android.icu.util.MeasureUnit TERABYTE = new MeasureUnit("digital", "terabyte");
    public static final android.icu.util.MeasureUnit TON = new MeasureUnit("mass", "ton");
    public static final android.icu.util.MeasureUnit TONNE = new MeasureUnit("mass", "tonne");
    public static final android.icu.util.MeasureUnit VOLT = new MeasureUnit("electric", "volt");
    public static final android.icu.util.MeasureUnit WATT = new MeasureUnit("power", "watt");
    public static final android.icu.util.TimeUnit WEEK = new TimeUnit("duration", "week");
    public static final android.icu.util.MeasureUnit YARD = new MeasureUnit("length", "yard");
    public static final android.icu.util.TimeUnit YEAR = new TimeUnit("duration", "year");
    MeasureUnit() {
        mType = null;
        mSubtype = null;
    }

    /** A built-in unit, registered for {@link #forIdentifier} and {@link #getAvailable}. */
    MeasureUnit(String type, String subtype) {
        mType = type;
        mSubtype = subtype;
        BUILT_IN.put(subtype, this);
    }
    public static android.icu.util.MeasureUnit forIdentifier(String identifier) {
        if (identifier == null || identifier.isEmpty()) {
            return BASE;
        }
        MeasureUnit unit = BUILT_IN.get(identifier);
        if (unit == null) {
            throw new IllegalArgumentException("Unknown or unsupported unit: " + identifier);
        }
        return unit;
    }
    public static java.util.Set<android.icu.util.MeasureUnit> getAvailable(String type) {
        java.util.LinkedHashSet<MeasureUnit> out = new java.util.LinkedHashSet<>();
        for (MeasureUnit unit : BUILT_IN.values()) {
            if (unit.mType.equals(type)) {
                out.add(unit);
            }
        }
        return java.util.Collections.unmodifiableSet(out);
    }
    public static java.util.Set<android.icu.util.MeasureUnit> getAvailable() {
        return java.util.Collections.unmodifiableSet(
                new java.util.LinkedHashSet<>(BUILT_IN.values()));
    }
    public static java.util.Set<java.lang.String> getAvailableTypes() {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        for (MeasureUnit unit : BUILT_IN.values()) {
            out.add(unit.mType);
        }
        return java.util.Collections.unmodifiableSet(out);
    }
    public android.icu.util.MeasureUnit.Complexity getComplexity() {
        return mSubtype != null && mSubtype.contains("-per-") ? Complexity.COMPOUND
                : Complexity.SINGLE;
    }
    public int getDimensionality() {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#getDimensionality()");
    }
    public String getIdentifier() {
        return mSubtype != null ? mSubtype : "";
    }
    public android.icu.util.MeasureUnit.MeasurePrefix getPrefix() {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#getPrefix()");
    }
    public String getSubtype() {
        return mSubtype;
    }
    public String getType() {
        return mType;
    }
    public android.icu.util.MeasureUnit product(android.icu.util.MeasureUnit p0) {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#product(android.icu.util.MeasureUnit)");
    }
    public android.icu.util.MeasureUnit reciprocal() {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#reciprocal()");
    }
    public java.util.List<android.icu.util.MeasureUnit> splitToSingleUnits() {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#splitToSingleUnits()");
    }
    public android.icu.util.MeasureUnit withDimensionality(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#withDimensionality(int)");
    }
    public android.icu.util.MeasureUnit withPrefix(android.icu.util.MeasureUnit.MeasurePrefix p0) {
        throw new droiduin.NotImplemented("android.icu.util.MeasureUnit#withPrefix(android.icu.util.MeasureUnit.MeasurePrefix)");
    }
    public enum Complexity {
        COMPOUND, MIXED, SINGLE;
    }
    public enum MeasurePrefix {
        ATTO, CENTI, DECI, DEKA, EXA, EXBI, FEMTO, GIBI, GIGA, HECTO, KIBI, KILO, MEBI, MEGA, MICRO, MILLI, NANO, ONE, PEBI, PETA, PICO, TEBI, TERA, YOBI, YOCTO, YOTTA, ZEBI, ZEPTO, ZETTA;
        public int getBase() {
            throw new droiduin.NotImplemented("android.icu.util.MeasureUnit.MeasurePrefix#getBase()");
        }
        public int getPower() {
            throw new droiduin.NotImplemented("android.icu.util.MeasureUnit.MeasurePrefix#getPower()");
        }
    }

    /** The dimensionless base unit (ICU's {@code NoUnit.BASE}): identifier "". */
    private static final MeasureUnit BASE = new MeasureUnit();
    private final String mType;
    private final String mSubtype;

    @Override
    public boolean equals(Object rhs) {
        return rhs instanceof MeasureUnit u && java.util.Objects.equals(mType, u.mType)
                && java.util.Objects.equals(mSubtype, u.mSubtype);
    }

    @Override
    public int hashCode() {
        return 31 * java.util.Objects.hashCode(mType) + java.util.Objects.hashCode(mSubtype);
    }

    @Override
    public String toString() {
        return mType == null ? "" : mType + "-" + mSubtype;
    }
}
