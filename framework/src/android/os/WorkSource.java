package android.os;

/**
 * The apps (uid, optional package name) that work such as a wake lock or a location request is
 * done for. Entries are kept sorted by uid then name, without duplicates; there is no battery
 * accounting to report them to, so a work source is only data apps hand to other APIs. The
 * hidden members Google Play services reaches by reflection ({@code add(int, String)},
 * {@code size()}, {@code getUid(int)}, {@code getPackageName(int)}, {@code isEmpty()}) are here
 * too. Attribution chains are not kept. Parcels as a count, then each uid and name.
 */
public class WorkSource implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.WorkSource> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public WorkSource createFromParcel(Parcel in) {
                    WorkSource ws = new WorkSource();
                    int n = in.readInt();
                    for (int i = 0; i < n; i++) {
                        int uid = in.readInt();
                        ws.insert(uid, in.readString());
                    }
                    return ws;
                }
                @Override
                public WorkSource[] newArray(int size) {
                    return new WorkSource[size];
                }
            };

    private record Entry(int uid, String name) implements Comparable<Entry> {
        @Override
        public int compareTo(Entry o) {
            int c = Integer.compare(uid, o.uid);
            if (c != 0 || java.util.Objects.equals(name, o.name)) return c;
            if (name == null) return -1;
            return o.name == null ? 1 : name.compareTo(o.name);
        }
    }

    private final java.util.ArrayList<Entry> mEntries = new java.util.ArrayList<>();

    public WorkSource() {
    }
    public WorkSource(android.os.WorkSource p0) {
        if (p0 != null) mEntries.addAll(p0.mEntries);
    }

    /** A source for one uid. Hidden on Android. */
    @droiduin.Internal
    public WorkSource(int uid) {
        insert(uid, null);
    }

    /** A source for one uid and package. Hidden on Android. */
    @droiduin.Internal
    public WorkSource(int uid, String packageName) {
        insert(uid, packageName);
    }

    private boolean insert(int uid, String name) {
        Entry e = new Entry(uid, name);
        int i = java.util.Collections.binarySearch(mEntries, e);
        if (i >= 0) return false;
        mEntries.add(-i - 1, e);
        return true;
    }

    public boolean add(android.os.WorkSource p0) {
        boolean changed = false;
        for (Entry e : p0.mEntries) changed |= insert(e.uid, e.name);
        return changed;
    }

    /** Adds a uid; true when it was new. Hidden on Android. */
    @droiduin.Internal
    public boolean add(int uid) {
        return insert(uid, null);
    }

    /** Adds a uid and package; true when the pair was new. Hidden on Android. */
    @droiduin.Internal
    public boolean add(int uid, String packageName) {
        return insert(uid, packageName);
    }

    /** The number of entries. Hidden on Android. */
    @droiduin.Internal
    public int size() {
        return mEntries.size();
    }

    /** The uid of entry {@code index}. Hidden on Android. */
    @droiduin.Internal
    public int getUid(int index) {
        return mEntries.get(index).uid;
    }

    /** The package of entry {@code index}, null when none was given. Hidden on Android. */
    @droiduin.Internal
    public String getPackageName(int index) {
        return mEntries.get(index).name;
    }

    /** Same as {@link #getPackageName(int)}. Hidden on Android. */
    @droiduin.Internal
    public String getName(int index) {
        return getPackageName(index);
    }

    /** True with no entries. Hidden on Android. */
    @droiduin.Internal
    public boolean isEmpty() {
        return mEntries.isEmpty();
    }

    public void clear() {
        mEntries.clear();
    }
    public int describeContents() {
        return 0;
    }
    /** True when {@code p0} holds different entries. */
    public boolean diff(android.os.WorkSource p0) {
        return !mEntries.equals(p0.mEntries);
    }
    public boolean remove(android.os.WorkSource p0) {
        return mEntries.removeAll(p0.mEntries);
    }
    public void set(android.os.WorkSource p0) {
        mEntries.clear();
        if (p0 != null) mEntries.addAll(p0.mEntries);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mEntries.size());
        for (Entry e : mEntries) {
            p0.writeInt(e.uid);
            p0.writeString(e.name);
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof WorkSource ws && mEntries.equals(ws.mEntries);
    }

    @Override
    public int hashCode() {
        return mEntries.hashCode();
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("WorkSource{");
        for (int i = 0; i < mEntries.size(); i++) {
            Entry e = mEntries.get(i);
            if (i > 0) b.append(", ");
            b.append(e.uid);
            if (e.name != null) b.append(' ').append(e.name);
        }
        return b.append('}').toString();
    }
}
