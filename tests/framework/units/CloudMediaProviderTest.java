import android.content.ContextWrapper;
import android.content.pm.ProviderInfo;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Point;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.CloudMediaProvider;
import android.provider.CloudMediaProviderContract;

import java.util.ArrayList;
import java.util.List;

/**
 * CloudMediaProvider (Google Photos' photo picker provider) attaches under its authority and
 * routes the picker's queries, calls and media opens to the app's callbacks, as AOSP does; the
 * ContentProvider operations it doesn't support are refused.
 */
public class CloudMediaProviderTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static final List<String> calls = new ArrayList<>();

    static class Provider extends CloudMediaProvider {
        @Override
        public boolean onCreate() {
            calls.add("create");
            return true;
        }

        @Override
        public Bundle onGetMediaCollectionInfo(Bundle extras) {
            Bundle b = new Bundle();
            b.putString(CloudMediaProviderContract.MediaCollectionInfo.MEDIA_COLLECTION_ID, "c1");
            return b;
        }

        @Override
        public Cursor onQueryMedia(Bundle extras) {
            calls.add("media " + extras.getString("k"));
            return new MatrixCursor(new String[] {CloudMediaProviderContract.MediaColumns.ID});
        }

        @Override
        public Cursor onQueryDeletedMedia(Bundle extras) {
            calls.add("deleted");
            return null;
        }

        @Override
        public Cursor onQueryMediaSets(String category, Bundle extras, CancellationSignal s) {
            calls.add("sets " + category + " " + extras.containsKey("media_category_id"));
            return null;
        }

        @Override
        public AssetFileDescriptor onOpenPreview(String id, Point size, Bundle extras,
                CancellationSignal signal) {
            calls.add("preview " + id + " " + size.x + "x" + size.y);
            return null;
        }

        @Override
        public ParcelFileDescriptor onOpenMedia(String id, Bundle extras,
                CancellationSignal signal) {
            calls.add("open " + id);
            return null;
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

    public static void main(String[] args) throws Exception {
        Provider p = new Provider();
        ProviderInfo info = new ProviderInfo();
        info.authority = "com.example.cloud";
        info.readPermission = CloudMediaProviderContract.MANAGE_CLOUD_MEDIA_PROVIDERS_PERMISSION;
        info.exported = true;
        p.attachInfo(new ContextWrapper(null), info);
        check(calls.equals(List.of("create")), "attach: " + calls);

        Uri base = Uri.parse("content://com.example.cloud");
        Bundle args0 = new Bundle();
        args0.putString("k", "v");
        p.query(base.buildUpon().appendPath("media").build(), null, args0, null);
        p.query(base.buildUpon().appendPath("deleted_media").build(), null, (Bundle) null, null);
        Bundle sets = new Bundle();
        sets.putString("media_category_id", "cat");
        p.query(base.buildUpon().appendPath("media_set").build(), null, sets, null);
        p.openFile(base.buildUpon().appendPath("media").appendPath("m7").build(), "r");
        check(calls.equals(List.of("create", "media v", "deleted", "sets cat false", "open m7")),
                "routed: " + calls);
        check(thrown(() -> p.onQueryAlbums(new Bundle()))
                .equals("UnsupportedOperationException"), "albums default");
        check(thrown(() -> p.query(base.buildUpon().appendPath("nope").build(), null,
                (Bundle) null, null)).equals("UnsupportedOperationException"), "unknown uri");

        Bundle info2 = p.call("android:getMediaCollectionInfo", null, null);
        check("c1".equals(info2.getString(
                CloudMediaProviderContract.MediaCollectionInfo.MEDIA_COLLECTION_ID)), "collection");
        Bundle caps = p.call("android:getCapabilities", null, null);
        CloudMediaProviderContract.Capabilities c = caps.getParcelable(
                "android.provider.extra.PROVIDER_CAPABILITIES",
                CloudMediaProviderContract.Capabilities.class);
        check(c != null && !c.isSearchEnabled() && !c.isMediaCategoriesEnabled(), "caps");
        check(p.call("app:own", null, null) == null, "non-platform call");
        check(thrown(() -> p.call("android:createSurfaceController", null, null))
                .equals("UnsupportedOperationException"), "no picker surfaces");
        check(thrown(() -> p.insert(base, null)).equals("UnsupportedOperationException"),
                "insert");
        check(thrown(() -> p.getType(base)).equals("UnsupportedOperationException"), "type");

        CloudMediaProviderContract.Capabilities built =
                new CloudMediaProviderContract.Capabilities.Builder().setSearchEnabled(true)
                        .build();
        android.os.Parcel parcel = android.os.Parcel.obtain();
        built.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        check(CloudMediaProviderContract.Capabilities.CREATOR.createFromParcel(parcel)
                .isSearchEnabled(), "capabilities parcel");
        System.out.println("ok CloudMediaProviderTest");
    }
}
