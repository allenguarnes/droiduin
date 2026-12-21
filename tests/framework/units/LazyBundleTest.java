import android.os.BadParcelableException;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * A Bundle read from a Parcel stays parcelled until first used, as on Android: the app sets
 * its class loader after {@code createFromParcel} (Google Play services' auth client reading
 * a TokenData so). Its bytes are a copy, so the source Parcel may be recycled and reused;
 * nested Bundles read with the outer one's loader; one still parcelled is written back as is;
 * binders in it stay the same objects.
 */
public class LazyBundleTest {
    static final class Token implements Parcelable {
        final int n;
        final String s;

        Token(int n, String s) {
            this.n = n;
            this.s = s;
        }

        @Override
        public int describeContents() {
            return 0;
        }

        @Override
        public void writeToParcel(Parcel out, int flags) {
            out.writeInt(n);
            out.writeString(s);
        }

        public static final Creator<Token> CREATOR = new Creator<Token>() {
            @Override
            public Token createFromParcel(Parcel in) {
                return new Token(in.readInt(), in.readString());
            }

            @Override
            public Token[] newArray(int size) {
                return new Token[size];
            }
        };
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static Bundle sample() {
        Bundle b = new Bundle();
        b.putString("s", "x");
        b.putParcelable("token", new Token(5, "t"));
        Bundle inner = new Bundle();
        inner.putParcelable("deep", new Token(6, "d"));
        inner.putInt("n", 3);
        b.putBundle("inner", inner);
        return b;
    }

    /** {@code b} written to a fresh Parcel, rewound. */
    static Parcel parcelled(Bundle b) {
        Parcel p = Parcel.obtain();
        p.writeInt(11);
        p.writeBundle(b);
        p.writeInt(22);
        p.setDataPosition(0);
        p.readInt();
        return p;
    }

    static void checkSample(Bundle b, String what) {
        check("x".equals(b.getString("s")), what + ": string");
        Token t = b.getParcelable("token", Token.class);
        check(t != null && t.n == 5 && "t".equals(t.s), what + ": parcelable");
        Bundle inner = b.getBundle("inner");
        check(inner != null && inner.getInt("n") == 3, what + ": nested bundle");
        Token d = inner.getParcelable("deep", Token.class);
        check(d != null && d.n == 6 && "d".equals(d.s), what + ": nested parcelable");
    }

    public static void main(String[] args) {
        ClassLoader app = Token.class.getClassLoader();
        Thread t = Thread.currentThread();
        ClassLoader context = t.getContextClassLoader();
        try {
            // A reader whose default loader can't see the app's classes, as Chrome's split.
            t.setContextClassLoader(ClassLoader.getPlatformClassLoader());
            Parcel p = parcelled(sample());
            Bundle b = Bundle.CREATOR.createFromParcel(p);
            check(p.readInt() == 22, "the read moves past the whole body");
            check(b.toString().startsWith("Bundle[mParcelledData.dataSize="), "still parcelled");
            // Recycle and reuse the source: the bundle keeps its own bytes.
            p.recycle();
            Parcel reuse = Parcel.obtain();
            for (int i = 0; i < 64; i++) {
                reuse.writeInt(0x7fffffff);
            }
            try {
                b.getString("s");
                throw new AssertionError("unparcelled without the app's loader");
            } catch (BadParcelableException expected) {
                // As Chrome crashed: ClassNotFoundException when unmarshalling.
            }
            b.setClassLoader(app);
            checkSample(b, "after setClassLoader");
            reuse.recycle();

            // Written back while still parcelled: the same bytes, read again elsewhere.
            p = parcelled(sample());
            Bundle lazy = Bundle.CREATOR.createFromParcel(p);
            p.recycle();
            Parcel out = Parcel.obtain();
            out.writeBundle(lazy);
            check(lazy.toString().startsWith("Bundle[mParcelledData"),
                    "writing doesn't unparcel");
            Bundle copy = new Bundle(lazy);
            out.setDataPosition(0);
            Bundle again = out.readBundle(app);
            out.recycle();
            checkSample(again, "rewritten");
            copy.setClassLoader(app);
            checkSample(copy, "copy of a parcelled bundle");
            lazy.setClassLoader(app);
            checkSample(lazy, "original after write");

            // readFromParcel is lazy too; clear() drops unread values without reading them.
            p = parcelled(sample());
            Bundle into = new Bundle();
            into.readFromParcel(p);
            p.recycle();
            into.clear();
            check(into.isEmpty(), "clear of a parcelled bundle");

            // Binders inside a lazily read bundle stay the same objects, also rewritten.
            IBinder binder = new Binder();
            Bundle withBinder = new Bundle();
            withBinder.putBinder("b", binder);
            withBinder.putParcelable("token", new Token(1, "one"));
            p = Parcel.obtain();
            p.writeBundle(withBinder);
            p.setDataPosition(0);
            Bundle lazyBinder = p.readBundle();
            p.recycle();
            lazyBinder.setClassLoader(app);
            Parcel q = Parcel.obtain();
            q.writeBundle(lazyBinder); // refers to objects: unparcelled and written anew
            q.setDataPosition(0);
            Bundle backBinder = q.readBundle(app);
            q.recycle();
            check(backBinder.getBinder("b") == binder, "binder through a rewrite");
            check(lazyBinder.getBinder("b") == binder, "binder in a lazy bundle");
            check(backBinder.getParcelable("token", Token.class).n == 1, "value beside a binder");

            // An empty bundle, AOSP's length-0 form included.
            p = Parcel.obtain();
            p.writeBundle(new Bundle());
            p.writeInt(0);
            p.setDataPosition(0);
            check(p.readBundle().isEmpty() && p.readBundle().isEmpty(), "empty bundles");
            p.recycle();
        } finally {
            t.setContextClassLoader(context);
        }
        System.out.println("LazyBundleTest ok");
    }
}
