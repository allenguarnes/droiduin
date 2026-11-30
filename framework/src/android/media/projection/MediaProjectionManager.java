/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/media/java/android/media/projection/MediaProjectionManager.java
// @ android-15.0.0_r36

package android.media.projection;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;

/**
 * Manages the retrieval of certain types of {@link MediaProjection} tokens.
 *
 * <p>The consent intent names AOSP's SystemUI permission activity
 * ({@code config_mediaProjectionPermissionDialogComponent}). Screen capture is unsupported: the
 * activity task answers that consent as declined ({@code RESULT_CANCELED}), so no projection
 * token is handed out and {@link #getMediaProjection} has none to return.
 */
public final class MediaProjectionManager {
    private static final String EXTRA_MEDIA_PROJECTION_CONFIG =
            "android.media.projection.extra.EXTRA_MEDIA_PROJECTION_CONFIG";

    /** AOSP's config_mediaProjectionPermissionDialogComponent. */
    private static final ComponentName PERMISSION_DIALOG = new ComponentName("com.android.systemui",
            "com.android.systemui.mediaprojection.permission.MediaProjectionPermissionActivity");

    private static final MediaProjectionManager INSTANCE = new MediaProjectionManager();

    private MediaProjectionManager() {
    }

    @droiduin.Internal
    public static MediaProjectionManager get() {
        return INSTANCE;
    }

    /** Whether {@code intent} is {@link #createScreenCaptureIntent}'s consent. */
    @droiduin.Internal
    public static boolean isConsent(Intent intent) {
        return PERMISSION_DIALOG.equals(intent.getComponent());
    }

    /**
     * Returns an {@link Intent} that <b>must</b> be passed to
     * {@link Activity#startActivityForResult(Intent, int)} (or similar) in order to start screen
     * capture. The activity will prompt the user whether to allow screen capture.  The result of
     * this activity (received by overriding {@link Activity#onActivityResult(int, int, Intent)
     * onActivityResult(int, int, Intent)}) should be passed to
     * {@link #getMediaProjection(int, Intent)}.
     */
    public Intent createScreenCaptureIntent() {
        Intent i = new Intent();
        i.setComponent(PERMISSION_DIALOG);
        return i;
    }

    /**
     * Returns an {@link Intent} that <b>must</b> be passed to
     * {@link Activity#startActivityForResult(Intent, int)} (or similar) in order to start screen
     * capture. Customizes the activity and resulting {@link MediaProjection} session based up
     * the provided {@code config}.
     *
     * @param config Customization for the {@link MediaProjection} that this {@link Intent} requests
     *               the user's consent for.
     * @return An {@link Intent} requesting the user's consent, specialized based upon the given
     * configuration.
     */
    public Intent createScreenCaptureIntent(MediaProjectionConfig config) {
        Intent i = createScreenCaptureIntent();
        i.putExtra(EXTRA_MEDIA_PROJECTION_CONFIG, config);
        return i;
    }

    /**
     * Retrieves the {@link MediaProjection} obtained from a successful screen
     * capture request. The result code and data from the request are provided by overriding
     * {@link Activity#onActivityResult(int, int, Intent) onActivityResult(int, int, Intent)},
     * which is called after starting an activity using {@link #createScreenCaptureIntent()}.
     *
     * @return The media projection obtained from a successful screen capture request, or null if
     * the result of the screen capture request is not {@link Activity#RESULT_OK RESULT_OK}.
     */
    public MediaProjection getMediaProjection(int resultCode, Intent resultData) {
        // AOSP also needs the token its consent activity puts in the result; none does here.
        return null;
    }
}
