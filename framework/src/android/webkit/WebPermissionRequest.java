package android.webkit;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A page's request to use the camera, the microphone or the protected media identifier, as
 * Android's WebView hands it to {@link WebChromeClient#onPermissionRequest} (its
 * {@code PermissionRequestAdapter} over {@code AwPermissionRequest}): granting is all or
 * nothing ({@link #grant} with fewer than the requested resources denies), the answer is
 * given once on the UI thread, and the request is gone once answered or withdrawn
 * ({@link WebChromeClient#onPermissionRequestCanceled}).
 *
 * <p>Chromium on Android captures through the app, so a page the app grants still gets no
 * camera or microphone unless the app holds {@code CAMERA} or {@code RECORD_AUDIO}: such a
 * grant is answered as a denial (logged).
 */
final class WebPermissionRequest extends PermissionRequest {
    private static final String TAG = "WebView";

    private final WebView mView;
    private final int mId;
    private final Uri mOrigin;
    private final int mResources;
    private boolean mProcessed;

    WebPermissionRequest(WebView view, int id, String origin, int resources) {
        mView = view;
        mId = id;
        mOrigin = Uri.parse(origin);
        mResources = resources;
    }

    int id() {
        return mId;
    }

    @Override
    public Uri getOrigin() {
        return mOrigin;
    }

    @Override
    public String[] getResources() {
        List<String> out = new ArrayList<>();
        if ((mResources & WebViewHost.RESOURCE_VIDEO_CAPTURE) != 0) {
            out.add(RESOURCE_VIDEO_CAPTURE);
        }
        if ((mResources & WebViewHost.RESOURCE_AUDIO_CAPTURE) != 0) {
            out.add(RESOURCE_AUDIO_CAPTURE);
        }
        if ((mResources & WebViewHost.RESOURCE_PROTECTED_MEDIA_ID) != 0) {
            out.add(RESOURCE_PROTECTED_MEDIA_ID);
        }
        return out.toArray(new String[0]);
    }

    @Override
    public void grant(String[] resources) {
        validate();
        List<String> granted = resources != null ? Arrays.asList(resources) : List.of();
        answer(granted.containsAll(Arrays.asList(getResources())));
    }

    @Override
    public void deny() {
        validate();
        answer(false);
    }

    private void validate() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException(
                    "Either grant() or deny() should be called on UI thread");
        }
        if (mProcessed) {
            throw new IllegalStateException("Either grant() or deny() has been already called.");
        }
    }

    private void answer(boolean granted) {
        mProcessed = true;
        mView.permissionAnswered(this);
        if (granted) {
            String missing = missingPermission();
            if (missing != null) {
                Log.w(TAG, "The app granted " + mOrigin + " " + String.join(", ", getResources())
                        + " without holding " + missing + ": denied");
                granted = false;
            }
        }
        WebViewHost.nPermissionReply(mId, granted);
    }

    /** The runtime permission the capture needs and the app lacks, or null. */
    private String missingPermission() {
        Context context = mView.getContext();
        if ((mResources & WebViewHost.RESOURCE_VIDEO_CAPTURE) != 0
                && context.checkSelfPermission(android.Manifest.permission.CAMERA)
                        != PackageManager.PERMISSION_GRANTED) {
            return android.Manifest.permission.CAMERA;
        }
        if ((mResources & WebViewHost.RESOURCE_AUDIO_CAPTURE) != 0
                && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
            return android.Manifest.permission.RECORD_AUDIO;
        }
        return null;
    }
}
