import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PersistableBundle;
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;

/**
 * Parcel wire layout, typed values, Parcelables through CREATOR, and Bundle round trips (Icons
 * among them).
 */
public class ParcelTest {
    static final class Point implements Parcelable {
        final int x;
        final String label;

        Point(int x, String label) {
            this.x = x;
            this.label = label;
        }

        @Override
        public int describeContents() {
            return 0;
        }

        @Override
        public void writeToParcel(Parcel out, int flags) {
            out.writeInt(x);
            out.writeString(label);
        }

        public static final Creator<Point> CREATOR = new Creator<Point>() {
            @Override
            public Point createFromParcel(Parcel in) {
                return new Point(in.readInt(), in.readString());
            }

            @Override
            public Point[] newArray(int size) {
                return new Point[size];
            }
        };
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        Parcel p = Parcel.obtain();
        p.writeInt(7);
        p.writeString("hé");
        p.writeLong(-3L);
        p.writeByte((byte) 5);
        p.writeString(null);
        p.writeIntArray(new int[] {1, 2, 3});
        p.writeDouble(1.5);
        // int, string (length + 3 UTF-16 units incl. NUL padded to 8), long, byte as int,
        // null string (-1), int[] (length + 3 ints), double
        check(p.dataPosition() == 4 + 12 + 8 + 4 + 4 + 16 + 8, "aligned layout: " + p.dataPosition());
        p.setDataPosition(0);
        check(p.readInt() == 7, "int");
        check("hé".equals(p.readString()), "string");
        check(p.readLong() == -3L, "long");
        check(p.readByte() == 5, "byte");
        check(p.readString() == null, "null string");
        check(Arrays.equals(p.createIntArray(), new int[] {1, 2, 3}), "int[]");
        check(p.readDouble() == 1.5, "double");
        check(p.dataAvail() == 0, "consumed");
        check(p.readInt() == 0, "read past end is 0");

        byte[] image = p.marshall();
        Parcel q = Parcel.obtain();
        q.unmarshall(image, 0, image.length);
        q.setDataPosition(0);
        check(q.readInt() == 7 && "hé".equals(q.readString()), "marshall/unmarshall");
        q.recycle();
        p.recycle();

        // Values and Parcelables.
        p = Parcel.obtain();
        ArrayList<Object> list = new ArrayList<>(Arrays.asList(1, "two", 3L, true));
        HashMap<String, Object> map = new HashMap<>();
        map.put("k", new float[] {0.5f});
        SparseArray<Object> sparse = new SparseArray<>();
        sparse.put(4, "four");
        p.writeValue(list);
        p.writeValue(map);
        p.writeValue(new Point(9, "nine"));
        p.writeValue(sparse);
        p.writeParcelable(null, 0);
        p.writeTypedObject(new Point(1, "one"), 0);
        p.writeTypedList(Arrays.asList(new Point(2, "a"), null));
        p.setDataPosition(0);
        ClassLoader cl = ParcelTest.class.getClassLoader();
        check(list.equals(p.readValue(cl)), "list value");
        HashMap<?, ?> m = (HashMap<?, ?>) p.readValue(cl);
        check(Arrays.equals((float[]) m.get("k"), new float[] {0.5f}), "map value");
        Point pt = (Point) p.readValue(cl);
        check(pt.x == 9 && pt.label.equals("nine"), "parcelable value");
        check("four".equals(((SparseArray<?>) p.readValue(cl)).get(4)), "sparse value");
        check(p.readParcelable(cl, Point.class) == null, "null parcelable");
        check(p.readTypedObject(Point.CREATOR).label.equals("one"), "typed object");
        ArrayList<Point> typed = p.createTypedArrayList(Point.CREATOR);
        check(typed.size() == 2 && typed.get(0).x == 2 && typed.get(1) == null, "typed list");
        p.recycle();

        // ChangedPackages (AOSP's layout: sequence number, package names).
        p = Parcel.obtain();
        new android.content.pm.ChangedPackages(5, Arrays.asList("a", "b")).writeToParcel(p, 0);
        p.setDataPosition(0);
        android.content.pm.ChangedPackages changed =
                android.content.pm.ChangedPackages.CREATOR.createFromParcel(p);
        check(changed.getSequenceNumber() == 5
                && changed.getPackageNames().equals(Arrays.asList("a", "b")), "changed packages");
        p.recycle();

        // Bundles, nested, through Parcel and as a Parcelable.
        Bundle b = new Bundle();
        b.putInt("i", 42);
        b.putString("s", "str");
        b.putParcelable("p", new Point(3, "three"));
        Bundle inner = new Bundle();
        inner.putBooleanArray("z", new boolean[] {true, false});
        b.putBundle("inner", inner);
        b.putCharSequence("cs", "chars");
        p = Parcel.obtain();
        p.writeBundle(b);
        p.writeBundle(null);
        p.setDataPosition(0);
        Bundle r = p.readBundle(cl);
        check(r.getInt("i") == 42 && "str".equals(r.getString("s")), "bundle primitives");
        check(r.<Point>getParcelable("p", Point.class).x == 3, "bundle parcelable");
        check(r.getBundle("inner").getBooleanArray("z")[0], "nested bundle");
        check("chars".equals(r.getCharSequence("cs").toString()), "bundle charsequence");
        check(p.readBundle() == null, "null bundle");
        check(r.keySet().equals(b.keySet()), "bundle keys");
        p.recycle();

        // A Parcelable[] read back is an array of the asked class (GmsCore's Account[]).
        b = new Bundle();
        b.putParcelableArray("a", new Parcelable[] {new Point(5, "five"), null});
        Point[] points = b.getParcelableArray("a", Point.class);
        check(points.length == 2 && points[0].x == 5 && points[1] == null, "typed array");
        check(b.getParcelableArray("a", Bundle.class) == null, "mistyped array");

        PersistableBundle pb = new PersistableBundle();
        pb.putLong("l", 5L);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try {
            pb.writeToStream(out);
            PersistableBundle back = PersistableBundle.readFromStream(
                    new java.io.ByteArrayInputStream(out.toByteArray()));
            check(back.getLong("l") == 5L, "persistable stream");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }

        // IntentFilter through a parcel (Google's Wearable API sends listener filters so).
        android.content.IntentFilter f = new android.content.IntentFilter("a.b.ACTION");
        f.addAction("a.b.OTHER");
        f.addCategory("c.d.CAT");
        f.addDataScheme("wear");
        f.addDataAuthority("*.example.com", "8080");
        f.addDataPath("/x/", android.os.PatternMatcher.PATTERN_PREFIX);
        try {
            f.addDataType("text/*");
        } catch (android.content.IntentFilter.MalformedMimeTypeException e) {
            throw new AssertionError(e);
        }
        f.setPriority(7);
        Parcel fp = Parcel.obtain();
        f.writeToParcel(fp, 0);
        fp.setDataPosition(0);
        android.content.IntentFilter g = android.content.IntentFilter.CREATOR.createFromParcel(fp);
        check(fp.dataAvail() == 0, "filter parcel read whole");
        fp.recycle();
        android.content.Intent hit = new android.content.Intent("a.b.OTHER")
                .addCategory("c.d.CAT")
                .setDataAndType(android.net.Uri.parse("wear://w.example.com:8080/x/y"), "text/plain");
        check(g.countActions() == 2 && g.getPriority() == 7 && g.countCategories() == 1
                && g.getDataAuthority(0).getHost().equals("*.example.com")
                && g.getDataAuthority(0).getPort() == 8080
                && g.getDataPath(0).getPath().equals("/x/") && g.hasDataType("text/plain"),
                "filter parcel fields");
        check(g.match(null, hit, false, "t") >= 0
                && g.match(null, hit.setAction("a.b.NONE"), false, "t") < 0,
                "filter parcel matching");
        // Icons in a Bundle (Lazada's login page puts one in its saved state): resource with a
        // tint and mode, bytes from an offset, and a URI, each read back whole.
        android.graphics.drawable.Icon res = android.graphics.drawable.Icon
                .createWithResource("com.example", 0x7f080001).setTint(0xff336699)
                .setTintBlendMode(android.graphics.BlendMode.MULTIPLY);
        android.graphics.drawable.Icon data = android.graphics.drawable.Icon
                .createWithData(new byte[] {9, 1, 2, 3, 9}, 1, 3);
        android.graphics.drawable.Icon uri = android.graphics.drawable.Icon
                .createWithContentUri("content://example/icon");
        Bundle icons = new Bundle();
        icons.putParcelable("res", res);
        icons.putParcelable("data", data);
        icons.putParcelable("uri", uri);
        Parcel ip = Parcel.obtain();
        ip.writeBundle(icons);
        ip.setDataPosition(0);
        Bundle iconsBack = ip.readBundle(ParcelTest.class.getClassLoader());
        check(ip.dataAvail() == 0, "icon parcel read whole");
        ip.recycle();
        android.graphics.drawable.Icon res2 = iconsBack.getParcelable("res");
        android.graphics.drawable.Icon data2 = iconsBack.getParcelable("data");
        android.graphics.drawable.Icon uri2 = iconsBack.getParcelable("uri");
        check(res2.toString().equals(res.toString()) && res2.getResId() == 0x7f080001
                && res2.getResPackage().equals("com.example"), "resource icon: " + res2);
        check(data2.getType() == android.graphics.drawable.Icon.TYPE_DATA
                && data2.toString().equals("Icon(typ=DATA len=3)"), "data icon: " + data2);
        check(uri2.getUri().toString().equals("content://example/icon"), "uri icon: " + uri2);

        // LinkProperties and LinkAddress (addresses, DNS, proxy, DHCP server) through a Parcel.
        try {
            Parcel laParcel = Parcel.obtain();
            laParcel.writeByteArray(new byte[] {10, 0, 2, 15});
            laParcel.writeInt(24);
            laParcel.setDataPosition(0);
            android.net.LinkAddress la = android.net.LinkAddress.CREATOR.createFromParcel(laParcel);
            laParcel.recycle();
            android.net.LinkProperties lp = new android.net.LinkProperties();
            lp.setInterfaceName("wlan0");
            lp.setLinkAddresses(Arrays.asList(la));
            lp.setDnsServers(Arrays.asList(
                    java.net.InetAddress.getByAddress(new byte[] {1, 1, 1, 1}),
                    java.net.InetAddress.getByAddress(new byte[] {8, 8, 8, 8})));
            lp.setDomains("home.arpa");
            lp.setMtu(1500);
            lp.setHttpProxy(android.net.ProxyInfo.buildDirectProxy("proxy.local", 8080));
            lp.setDhcpServerAddress((java.net.Inet4Address)
                    java.net.InetAddress.getByAddress(new byte[] {(byte) 192, (byte) 168, 1, 1}));
            Parcel lpParcel = Parcel.obtain();
            lpParcel.writeParcelable(lp, 0);
            lpParcel.setDataPosition(0);
            android.net.LinkProperties lpBack = lpParcel.readParcelable(cl);
            check(lpParcel.dataAvail() == 0, "link properties parcel read whole");
            lpParcel.recycle();
            check(lp.equals(lpBack)
                    && lp.getDhcpServerAddress().equals(lpBack.getDhcpServerAddress()),
                    "link properties round-trip");
        } catch (java.net.UnknownHostException e) {
            throw new AssertionError(e);
        }
        System.out.println("ok: ParcelTest");
    }
}
