package droiduin.view;

import android.content.res.Resources;

import java.util.Arrays;
import java.util.HashMap;

/**
 * Ids of private framework resources ({@code com.android.internal.R} in AOSP), looked up by
 * name in framework-res once and cached: their ids are assigned when framework-res is
 * built, so framework code cannot compile them in. {@code getIdentifier} finds private
 * attributes (framework-res's {@code ^attr-private} type) under {@code attr}, as on Android.
 */
public final class PrivateRes {
    private static final HashMap<String, Integer> sIds = new HashMap<>();

    private PrivateRes() {}

    /** The id of framework resource {@code type/name}; 0 if there is none. */
    public static int id(Resources res, String type, String name) {
        final String key = type + '/' + name;
        synchronized (sIds) {
            Integer id = sIds.get(key);
            if (id == null) {
                id = res.getIdentifier(name, type, "android");
                sIds.put(key, id);
            }
            return id;
        }
    }

    /** The id of framework resource {@code type/name}, from the system resources. */
    public static int id(String type, String name) {
        return id(Resources.getSystem(), type, name);
    }

    /**
     * A styleable of framework attributes, public or private: their ids sorted ascending,
     * as {@code obtainStyledAttributes} expects, and the index of each name.
     */
    public static final class Styleable {
        public final int[] ids;
        private final String[] mNames;

        private Styleable(int[] ids, String[] names) {
            this.ids = ids;
            mNames = names;
        }

        /** The name of the attribute at {@code TypedArray} index {@code index}. */
        public String name(int index) {
            return mNames[index];
        }

        /** The {@code TypedArray} index of attribute {@code name}. */
        public int index(String name) {
            for (int i = 0; i < mNames.length; i++) {
                if (mNames[i].equals(name)) {
                    return i;
                }
            }
            throw new IllegalArgumentException("not in this styleable: " + name);
        }
    }

    /** The styleable of framework attributes {@code names}. Missing ones are dropped. */
    public static Styleable styleable(Resources res, String... names) {
        final long[] packed = new long[names.length];
        int n = 0;
        for (int i = 0; i < names.length; i++) {
            final int id = id(res, "attr", names[i]);
            if (id != 0) {
                packed[n++] = ((long) id << 32) | i;
            }
        }
        Arrays.sort(packed, 0, n);
        final int[] ids = new int[n];
        final String[] sorted = new String[n];
        for (int i = 0; i < n; i++) {
            ids[i] = (int) (packed[i] >>> 32);
            sorted[i] = names[(int) packed[i]];
        }
        return new Styleable(ids, sorted);
    }
}
