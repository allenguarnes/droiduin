package android.app.slice;

import android.app.PendingIntent;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;

/**
 * A provider of slices, as AOSP's: its content-provider methods answer nothing (slices
 * reach hosts through {@code call}, not queries) and the slice callbacks default to no
 * slice. Droiduin has no slice hosts (launcher search, Assistant), so nothing binds or pins
 * a slice; apps (Google Keep) still declare and create one at start.
 */
@Deprecated
public abstract class SliceProvider extends ContentProvider {
    @Deprecated public static final String SLICE_TYPE = "vnd.android.slice";

    /** {@code autoGrantPermissions}: what AOSP grants hosts; with no hosts, unused. */
    @Deprecated
    public SliceProvider(String... autoGrantPermissions) {}

    @Deprecated
    public SliceProvider() {}

    @Deprecated
    public Slice onBindSlice(Uri sliceUri, Set<SliceSpec> supportedSpecs) {
        return null;
    }

    @Deprecated
    public void onSlicePinned(Uri sliceUri) {}

    @Deprecated
    public void onSliceUnpinned(Uri sliceUri) {}

    @Deprecated
    public Collection<Uri> onGetSliceDescendants(Uri uri) {
        return Collections.emptyList();
    }

    @Deprecated
    public Uri onMapIntentToUri(Intent intent) {
        throw new UnsupportedOperationException(
                "This provider has not implemented intent to uri mapping");
    }

    /** AOSP asks the user through its slice-permission activity; no host asks here. */
    @Deprecated
    public PendingIntent onCreatePermissionRequest(Uri sliceUri) {
        return null;
    }

    @Deprecated
    public final int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) {
        return 0;
    }

    @Deprecated
    public final int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Deprecated
    public final Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Deprecated
    public final Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder, CancellationSignal cancellationSignal) {
        return null;
    }

    @Deprecated
    public final Cursor query(Uri uri, String[] projection, Bundle queryArgs,
            CancellationSignal cancellationSignal) {
        return null;
    }

    @Deprecated
    public final Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Deprecated
    public final String getType(Uri uri) {
        return SLICE_TYPE;
    }
}
