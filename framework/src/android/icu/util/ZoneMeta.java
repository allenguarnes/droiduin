package android.icu.util;

/**
 * Lookups in ICU's system time zone table ({@link SystemZones}) as ICU4J's
 * {@code android.icu.impl.ZoneMeta} makes them: regions, CLDR canonical and IANA IDs,
 * equivalent (Olson link) IDs, filtered ID sets, and custom {@code GMT[+-]hh[:mm[:ss]]} IDs.
 */
final class ZoneMeta {
    private ZoneMeta() {
    }

    /** The table, parsed on first use. */
    private static final class Table {
        static final String[] IDS;
        static final String[] REGIONS;
        static final String[] CANONICAL;
        /** The index of the Olson zone each ID links to (its own for a zone). */
        static final int[] TARGETS;
        static final java.util.Map<String, String> IANA = new java.util.HashMap<>();

        static {
            String[] lines = SystemZones.ZONES.split("\n");
            int n = lines.length;
            IDS = new String[n];
            REGIONS = new String[n];
            CANONICAL = new String[n];
            String[] targetIds = new String[n];
            for (int i = 0; i < n; i++) {
                String[] f = lines[i].split(" ");
                IDS[i] = f[0];
                REGIONS[i] = f[1];
                CANONICAL[i] = f[2].equals("=") ? f[0] : f[2];
                targetIds[i] = f[3].equals("=") ? f[0] : f[3];
            }
            TARGETS = new int[n];
            for (int i = 0; i < n; i++) {
                TARGETS[i] = java.util.Arrays.binarySearch(IDS, targetIds[i]);
            }
            for (String line : SystemZones.IANA.split("\n")) {
                int space = line.indexOf(' ');
                IANA.put(line.substring(0, space), line.substring(space + 1));
            }
        }
    }

    /** The table index of a system zone ID (including Etc/Unknown), or -1. */
    private static int index(String id) {
        int i = java.util.Arrays.binarySearch(Table.IDS, id);
        return i < 0 ? -1 : i;
    }

    /** The zone's region ({@code 001} for none), or null for an unknown ID. */
    static String region(String id) {
        int i = index(id);
        return i < 0 ? null : Table.REGIONS[i];
    }

    /** The zone's CLDR canonical ID, or null for an unknown ID. */
    static String canonicalCldrId(String id) {
        int i = index(id);
        return i < 0 ? null : Table.CANONICAL[i];
    }

    /** The IANA ID of the zone's CLDR canonical ID, or null for an unknown ID. */
    static String ianaId(String id) {
        String canonical = canonicalCldrId(id);
        return canonical == null ? null : Table.IANA.getOrDefault(canonical, canonical);
    }

    /** The IDs that link to the same Olson zone as {@code id} (itself among them), sorted. */
    private static int[] equivalents(String id) {
        int i = index(id);
        if (i < 0) {
            return new int[0];
        }
        int target = Table.TARGETS[i];
        int count = 0;
        for (int t : Table.TARGETS) {
            if (t == target) {
                count++;
            }
        }
        int[] out = new int[count];
        count = 0;
        for (int j = 0; j < Table.TARGETS.length; j++) {
            if (Table.TARGETS[j] == target) {
                out[count++] = j;
            }
        }
        return out;
    }

    static int countEquivalentIds(String id) {
        return equivalents(id).length;
    }

    static String equivalentId(String id, int index) {
        int[] ids = equivalents(id);
        return index >= 0 && index < ids.length ? Table.IDS[ids[index]] : "";
    }

    /** The system zone IDs (not Etc/Unknown) of {@code type}, region and raw offset. */
    static java.util.Set<String> availableIds(TimeZone.SystemTimeZoneType type, String region,
            Integer rawOffset) {
        if (type == null) {
            // ICU's switch on the enum.
            throw new NullPointerException();
        }
        if (region != null) {
            region = region.toUpperCase(java.util.Locale.ENGLISH);
        }
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (int i = 0; i < Table.IDS.length; i++) {
            String id = Table.IDS[i];
            if (id.equals(TimeZone.UNKNOWN_ZONE_ID)
                    || type != TimeZone.SystemTimeZoneType.ANY && !id.equals(Table.CANONICAL[i])
                    || type == TimeZone.SystemTimeZoneType.CANONICAL_LOCATION
                            && Table.REGIONS[i].equals("001")
                    || region != null && !region.equals(Table.REGIONS[i])
                    || rawOffset != null
                            && rawOffset != java.util.TimeZone.getTimeZone(id).getRawOffset()) {
                continue;
            }
            out.add(id);
        }
        return java.util.Collections.unmodifiableSet(out);
    }

    /** The normalized form ({@code GMT+hh:mm[:ss]}, or {@code GMT}) of a custom ID, or null. */
    static String customId(String id) {
        if (id == null || id.length() <= 3 || !id.substring(0, 3).equalsIgnoreCase("GMT")) {
            return null;
        }
        boolean negative = id.charAt(3) == '-';
        if (!negative && id.charAt(3) != '+') {
            return null;
        }
        int[] pos = {4};
        int start = pos[0];
        int hour = parseNumber(id, pos);
        int min = 0;
        int sec = 0;
        if (pos[0] == id.length()) {
            // H, HH, Hmm, HHmm, Hmmss or HHmmss.
            switch (pos[0] - start) {
                case 1, 2 -> { }
                case 3, 4 -> {
                    min = hour % 100;
                    hour /= 100;
                }
                case 5, 6 -> {
                    sec = hour % 100;
                    min = hour / 100 % 100;
                    hour /= 10000;
                }
                default -> {
                    return null;
                }
            }
        } else {
            // H:mm, HH:mm, H:mm:ss or HH:mm:ss.
            if (pos[0] - start < 1 || pos[0] - start > 2 || id.charAt(pos[0]) != ':') {
                return null;
            }
            pos[0]++;
            if (pos[0] == id.length()) {
                return null;
            }
            start = pos[0];
            min = parseNumber(id, pos);
            if (pos[0] - start != 2) {
                return null;
            }
            if (pos[0] < id.length()) {
                if (id.charAt(pos[0]) != ':') {
                    return null;
                }
                pos[0]++;
                start = pos[0];
                sec = parseNumber(id, pos);
                if (pos[0] - start != 2 || pos[0] < id.length()) {
                    return null;
                }
            }
        }
        if (hour > 23 || min > 59 || sec > 59) {
            return null;
        }
        StringBuilder out = new StringBuilder("GMT");
        if (hour != 0 || min != 0) {
            out.append(negative ? '-' : '+');
            twoDigits(out, hour).append(':');
            twoDigits(out, min);
            if (sec != 0) {
                twoDigits(out.append(':'), sec);
            }
        }
        return out.toString();
    }

    private static StringBuilder twoDigits(StringBuilder out, int value) {
        return out.append(value < 10 ? "0" : "").append(value);
    }

    /** ICU's {@code Utility.parseNumber} in base 10: the digits at {@code pos[0]}, or -1. */
    private static int parseNumber(String text, int[] pos) {
        int n = 0;
        int p = pos[0];
        while (p < text.length()) {
            int ch = text.codePointAt(p);
            int d = Character.digit(ch, 10);
            if (d < 0) {
                break;
            }
            n = 10 * n + d;
            if (n < 0) {
                return -1;
            }
            p += Character.charCount(ch);
        }
        if (p == pos[0]) {
            return -1;
        }
        pos[0] = p;
        return n;
    }
}
