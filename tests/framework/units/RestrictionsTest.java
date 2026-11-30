import android.content.ContextWrapper;
import android.content.RestrictionEntry;
import android.content.RestrictionsManager;
import android.os.Bundle;
import android.os.Parcel;
import android.os.PersistableBundle;

import java.util.List;

/**
 * Application restrictions on a device no admin manages, as AOSP answers them: none set, no
 * provider (requests refused), and entries converted to a bundle and parcelled whole.
 */
public class RestrictionsTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static String thrown(Runnable r) {
        try {
            r.run();
            return "none";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        RestrictionsManager rm = RestrictionsManager.create(new ContextWrapper(null) {
            @Override
            public String getPackageName() {
                return "com.example";
            }
        });
        check(rm.getApplicationRestrictions().isEmpty(), "no restrictions");
        check(rm.getApplicationRestrictionsPerAdmin().isEmpty(), "no admins");
        check(!rm.hasRestrictionsProvider(), "no provider");
        check(thrown(() -> rm.requestPermission("t", "id", new PersistableBundle()))
                .equals("IllegalStateException"), "request without provider");
        check(thrown(() -> rm.requestPermission(null, "id", new PersistableBundle()))
                .equals("NullPointerException"), "request type checked first");
        check(thrown(rm::createLocalApprovalIntent).equals("IllegalStateException"),
                "local approval without provider");

        RestrictionEntry child = new RestrictionEntry("n", 7);
        RestrictionEntry string = new RestrictionEntry(RestrictionEntry.TYPE_STRING, "s");
        string.setSelectedString("v");
        RestrictionEntry[] children = {child};
        List<RestrictionEntry> entries = List.of(new RestrictionEntry("on", true),
                string, RestrictionEntry.createBundleEntry("b", children),
                RestrictionEntry.createBundleArrayEntry("a",
                        new RestrictionEntry[] {RestrictionEntry.createBundleEntry("x", children)}));
        Bundle b = RestrictionsManager.convertRestrictionsToBundle(entries);
        check(b.getBoolean("on") && "v".equals(b.getString("s"))
                && b.getBundle("b").getInt("n") == 7
                && ((Bundle) b.getParcelableArray("a")[0]).getInt("n") == 7, "bundle " + b);

        Parcel p = Parcel.obtain();
        entries.get(3).writeToParcel(p, 0);
        p.setDataPosition(0);
        RestrictionEntry back = RestrictionEntry.CREATOR.createFromParcel(p);
        check(back.equals(entries.get(3)) && back.getRestrictions()[0].getRestrictions()[0]
                .getIntValue() == 7, "parcel " + back);
        System.out.println("ok restrictions");
    }
}
