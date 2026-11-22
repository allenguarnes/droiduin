package android.system;

/** A {@code struct timespec}: seconds and nanoseconds (0 to 999,999,999). */
public final class StructTimespec implements java.lang.Comparable<android.system.StructTimespec> {
    public final long tv_nsec;
    public final long tv_sec;

    public StructTimespec(long p0, long p1) {
        if (p1 < 0 || p1 > 999_999_999) {
            throw new IllegalArgumentException("tv_nsec value " + p1
                    + " is not in [0, 999999999]");
        }
        tv_sec = p0;
        tv_nsec = p1;
    }
    public int compareTo(android.system.StructTimespec p0) {
        int c = Long.compare(tv_sec, p0.tv_sec);
        return c != 0 ? c : Long.compare(tv_nsec, p0.tv_nsec);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof StructTimespec t && t.tv_sec == tv_sec && t.tv_nsec == tv_nsec;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(tv_sec) * 31 + Long.hashCode(tv_nsec);
    }

    @Override
    public String toString() {
        return "StructTimespec{tv_sec=" + tv_sec + ", tv_nsec=" + tv_nsec + "}";
    }
}
