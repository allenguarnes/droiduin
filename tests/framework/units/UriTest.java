import android.net.Uri;
import android.os.Parcel;

/** android.net.Uri parsing, building, encoding and parceling. */
public class UriTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        Uri u = Uri.parse("https://user@example.com:8080/a/b%20c?q=1&r=x+y&q=2#frag");
        check("https".equals(u.getScheme()), "scheme");
        check("user@example.com:8080".equals(u.getAuthority()), "authority");
        check("example.com".equals(u.getHost()) && u.getPort() == 8080, "host/port");
        check("user".equals(u.getUserInfo()), "user info");
        check("/a/b c".equals(u.getPath()) && "/a/b%20c".equals(u.getEncodedPath()), "path");
        check(u.getPathSegments().size() == 2 && "b c".equals(u.getLastPathSegment()), "segments");
        check("1".equals(u.getQueryParameter("q")), "query param");
        check("x y".equals(u.getQueryParameter("r")), "plus decodes to space");
        check(u.getQueryParameters("q").size() == 2, "repeated param");
        check("frag".equals(u.getFragment()), "fragment");
        check(u.isHierarchical() && u.isAbsolute(), "hierarchical");

        Uri m = Uri.parse("mailto:a@b.c");
        check(m.isOpaque() && "a@b.c".equals(m.getSchemeSpecificPart()), "opaque");

        Uri b = new Uri.Builder().scheme("content").authority("com.example")
                .appendPath("items").appendPath("a b").appendQueryParameter("k", "v&w").build();
        check("content://com.example/items/a%20b?k=v%26w".equals(b.toString()), b.toString());
        check(Uri.withAppendedPath(b, "x").getPath().equals("/items/a b/x"), "appended path");
        check("%E2%82%AC".equals(Uri.encode("€")) && "€".equals(Uri.decode("%E2%82%AC")),
                "utf-8 encode/decode");
        check(Uri.fromFile(new java.io.File("/tmp/x y")).toString().equals("file:///tmp/x%20y"),
                "file uri");

        Parcel p = Parcel.obtain();
        Uri.writeToParcel(p, u);
        p.writeParcelable(b, 0);
        p.setDataPosition(0);
        check(u.equals(Uri.CREATOR.createFromParcel(p)), "parcel");
        check(b.equals(p.readParcelable(Uri.class.getClassLoader(), Uri.class)), "parcelable");
        p.recycle();
        System.out.println("ok: UriTest");
    }
}
