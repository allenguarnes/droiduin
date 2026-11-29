/*
 * Copyright (C) 2008 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/hardware/Camera.java @ android-15.0.0_r36
// (Size, Area and Parameters; the rest is Droiduin's)
package android.hardware;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.hardware.camera2.impl.Cameras;
import android.hardware.camera2.impl.CaptureEngine;
import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * The old camera API over the same cameras as Camera2 ({@link Cameras}): camera 0 faces the
 * back, camera 1 the front, others count as back-facing. A thin layer over
 * {@link CaptureEngine}: the preview goes to the SurfaceTexture or SurfaceHolder given, turned
 * by {@link #setDisplayOrientation} (mirrored for the front camera), as Android's buffer
 * transform shows it; preview callbacks get NV21 frames in the sensor's layout (in the app's
 * buffers with {@link #setPreviewCallbackWithBuffer}), and {@link #takePicture} encodes the
 * next frame as a JPEG at the picture size, turned by {@link Parameters#setRotation}.
 * Callbacks run on the Looper of the thread that opened the camera (else the main one).
 * Autofocus when the camera has it (it focuses by itself, so {@link #autoFocus} succeeds at once),
 * else fixed focus; no flash, zoom or face detection.
 */
@Deprecated
public class Camera {
    @Deprecated public static final String ACTION_NEW_PICTURE = "android.hardware.action.NEW_PICTURE";
    @Deprecated public static final String ACTION_NEW_VIDEO = "android.hardware.action.NEW_VIDEO";
    @Deprecated public static final int CAMERA_ERROR_EVICTED = 2;
    @Deprecated public static final int CAMERA_ERROR_SERVER_DIED = 100;
    @Deprecated public static final int CAMERA_ERROR_UNKNOWN = 1;

    private static final String TAG = "Camera";

    private final Object mLock = new Object();
    private final Cameras.Info mInfo;
    private final CaptureEngine mEngine;
    private final android.os.Handler mHandler;
    private final Parameters mParameters;
    private final CaptureEngine.Sink mSink = new CaptureEngine.Sink() {
        @Override
        public void onFrame(CaptureEngine engine, long timestampNs) {
            frame(engine);
        }

        @Override
        public void onDisconnected(CaptureEngine engine) {
            evicted();
        }
    };
    private android.view.Surface mPreviewSurface;
    /** The SurfaceTexture preview's own Surface (released with the camera). */
    private android.view.Surface mTextureSurface;
    private android.graphics.SurfaceTexture mTexture;
    private PreviewCallback mPreviewCallback;
    private boolean mOneShot;
    private boolean mWithBuffer;
    private final java.util.ArrayDeque<byte[]> mBuffers = new java.util.ArrayDeque<>();
    private ErrorCallback mErrorCallback;
    private boolean mPreviewing;
    private boolean mReleased;
    /** {@link #setDisplayOrientation} degrees. */
    private int mDisplayOrientation;
    /** A picture to take from the next frame. */
    private ShutterCallback mShutter;
    private PictureCallback mRaw;
    private PictureCallback mPostview;
    private PictureCallback mJpeg;
    private boolean mPictureDue;

    private Camera(Cameras.Info info, CaptureEngine engine) {
        mInfo = info;
        mEngine = engine;
        android.os.Looper looper = android.os.Looper.myLooper();
        mHandler = new android.os.Handler(looper != null ? looper
                : android.os.Looper.getMainLooper());
        mParameters = new Parameters();
        defaults(mParameters);
    }

    /** The camera went away, or another open of its webcam took it over. */
    private void evicted() {
        ErrorCallback cb;
        synchronized (mLock) {
            cb = mErrorCallback;
        }
        if (cb != null) {
            mHandler.post(() -> cb.onError(CAMERA_ERROR_EVICTED, Camera.this));
        }
    }

    private static String sizes(android.util.Size[] sizes) {
        StringBuilder sb = new StringBuilder();
        for (android.util.Size s : sizes) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(s.getWidth()).append('x').append(s.getHeight());
        }
        return sb.toString();
    }

    /** The parameters a webcam's HAL would report. */
    private void defaults(Parameters p) {
        android.util.Size[] all = mInfo.sizes;
        android.util.Size preview = all[0];
        for (android.util.Size s : all) {
            if (s.getWidth() == 640 && s.getHeight() == 480) {
                preview = s;
            }
        }
        int[] fps = mInfo.allFps();
        StringBuilder rates = new StringBuilder();
        StringBuilder ranges = new StringBuilder();
        for (int f : fps) {
            rates.append(rates.length() > 0 ? "," : "").append(f);
            ranges.append(ranges.length() > 0 ? "," : "").append('(').append(f * 1000)
                    .append(',').append(f * 1000).append(')');
        }
        int top = fps[fps.length - 1];
        if (fps.length > 1) {
            ranges.append(",(").append(fps[0] * 1000).append(',').append(top * 1000).append(')');
        }
        String list = sizes(all);
        p.set("preview-size", preview.getWidth() + "x" + preview.getHeight());
        p.set("preview-size-values", list);
        p.set("preview-format", "yuv420sp");
        p.set("preview-format-values", "yuv420sp");
        p.set("preview-frame-rate", top);
        p.set("preview-frame-rate-values", rates.toString());
        p.set("preview-fps-range", fps[0] * 1000 + "," + top * 1000);
        p.set("preview-fps-range-values", ranges.toString());
        p.set("picture-size", all[0].getWidth() + "x" + all[0].getHeight());
        p.set("picture-size-values", list);
        p.set("picture-format", "jpeg");
        p.set("picture-format-values", "jpeg");
        p.set("jpeg-quality", 95);
        p.set("jpeg-thumbnail-width", 0);
        p.set("jpeg-thumbnail-height", 0);
        p.set("jpeg-thumbnail-quality", 90);
        p.set("jpeg-thumbnail-size-values", "0x0");
        p.set("video-size-values", list);
        p.set("preferred-preview-size-for-video", preview.getWidth() + "x" + preview.getHeight());
        if (mInfo.autofocus) {
            p.set("focus-mode", "auto");
            p.set("focus-mode-values", "auto,continuous-video,continuous-picture");
            p.set("focus-distances", "0.1,1.2,Infinity");
        } else {
            p.set("focus-mode", "fixed");
            p.set("focus-mode-values", "fixed");
            p.set("focus-distances", "Infinity,Infinity,Infinity");
        }
        p.set("focal-length", "3.6");
        p.set("horizontal-view-angle", "67.4");
        p.set("vertical-view-angle", "53.1");
        p.set("whitebalance", "auto");
        p.set("whitebalance-values", "auto");
        p.set("effect", "none");
        p.set("effect-values", "none");
        p.set("antibanding", "auto");
        p.set("antibanding-values", "auto");
        p.set("scene-mode", "auto");
        p.set("scene-mode-values", "auto");
        p.set("exposure-compensation", 0);
        p.set("max-exposure-compensation", 0);
        p.set("min-exposure-compensation", 0);
        p.set("exposure-compensation-step", "0");
        p.set("auto-exposure-lock-supported", "false");
        p.set("auto-whitebalance-lock-supported", "false");
        p.set("zoom-supported", "false");
        p.set("smooth-zoom-supported", "false");
        p.set("video-stabilization-supported", "false");
        p.set("video-snapshot-supported", "false");
        p.set("max-num-detected-faces-hw", 0);
        p.set("max-num-detected-faces-sw", 0);
        p.set("max-num-focus-areas", 0);
        p.set("max-num-metering-areas", 0);
    }

    @Deprecated
    public static int getNumberOfCameras() {
        return Cameras.list().length;
    }

    /** Front cameras face the front; back and external ones count as back. */
    @Deprecated
    public static void getCameraInfo(int cameraId, CameraInfo cameraInfo) {
        Cameras.Info[] list = Cameras.list();
        if (cameraId < 0 || cameraId >= list.length) {
            throw new RuntimeException("Unknown camera ID");
        }
        cameraInfo.facing = list[cameraId].front() ? CameraInfo.CAMERA_FACING_FRONT
                : CameraInfo.CAMERA_FACING_BACK;
        cameraInfo.orientation = list[cameraId].orientation();
        cameraInfo.canDisableShutterSound = true;
    }

    /**
     * Opens camera {@code cameraId} (the desktop may ask the user first). Fails with Android's
     * RuntimeException without the CAMERA permission or when the camera can't be reached. Takes
     * the webcam over from an earlier open of it (either camera id, either API), which gets
     * {@link #CAMERA_ERROR_EVICTED} or {@code onDisconnected}.
     */
    @Deprecated
    public static Camera open(int cameraId) {
        Cameras.Info[] list = Cameras.list();
        if (cameraId < 0 || cameraId >= list.length) {
            throw new RuntimeException("Unknown camera ID");
        }
        String answer = Cameras.openAnswer();
        if (answer == null) {
            throw new RuntimeException("Fail to connect to camera service");
        }
        boolean real = droiduin.app.Permissions.ALLOW.equals(answer);
        Cameras.Info info = Cameras.list()[cameraId];
        try {
            CaptureEngine engine = CaptureEngine.open(info, real);
            Camera c = new Camera(info, engine);
            engine.setEvictionListener(c::evicted);
            if (real) {
                droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.CAMERA);
            }
            return c;
        } catch (java.io.IOException e) {
            android.util.Log.w(TAG, "Could not open camera " + cameraId + ": " + e.getMessage());
            throw new RuntimeException("Fail to connect to camera service");
        }
    }

    /** The first back-facing camera (camera 0 when the PC has a webcam); null when there is none. */
    @Deprecated
    public static Camera open() {
        Cameras.Info[] list = Cameras.list();
        for (Cameras.Info info : list) {
            if (!info.front()) {
                return open(info.index);
            }
        }
        return null;
    }

    private void checkOpen() {
        if (mReleased) {
            throw new RuntimeException("Camera is being used after Camera.release() was called");
        }
    }

    @Deprecated
    public final void addCallbackBuffer(byte[] callbackBuffer) {
        synchronized (mLock) {
            if (callbackBuffer != null) {
                mBuffers.add(callbackBuffer);
            }
        }
    }

    /** The lens focuses by itself (or is fixed): in focus right away. */
    @Deprecated
    public final void autoFocus(AutoFocusCallback cb) {
        checkOpen();
        if (cb != null) {
            mHandler.post(() -> cb.onAutoFocus(true, this));
        }
    }

    @Deprecated
    public final void cancelAutoFocus() {
    }

    @Deprecated
    public final boolean enableShutterSound(boolean enabled) {
        return true;
    }

    protected void finalize() {
        release();
    }

    /** A copy of the current parameters. */
    @Deprecated
    public Parameters getParameters() {
        checkOpen();
        Parameters p = new Parameters();
        synchronized (mLock) {
            p.copyFrom(mParameters);
        }
        return p;
    }

    /** Takes {@code params}; RuntimeException for a preview size or format the camera lacks. */
    @Deprecated
    public void setParameters(Parameters params) {
        checkOpen();
        Size preview = params.getPreviewSize();
        boolean known = false;
        for (android.util.Size s : mInfo.sizes) {
            known |= preview != null && s.getWidth() == preview.width
                    && s.getHeight() == preview.height;
        }
        if (!known || params.getPreviewFormat() != android.graphics.ImageFormat.NV21) {
            throw new RuntimeException("setParameters failed");
        }
        boolean restart;
        synchronized (mLock) {
            mParameters.copyFrom(params);
            restart = mPreviewing;
        }
        if (restart) {
            configure();
        }
    }

    @Deprecated
    public final void lock() {
    }

    @Deprecated
    public final void reconnect() throws java.io.IOException {
        checkOpen();
    }

    @Deprecated
    public final void unlock() {
    }

    @Deprecated
    public final void release() {
        synchronized (mLock) {
            if (mReleased) {
                return;
            }
            mReleased = true;
            mPreviewing = false;
        }
        mEngine.close();
        if (mTextureSurface != null) {
            mTextureSurface.release();
        }
    }

    @Deprecated
    public void setAutoFocusMoveCallback(AutoFocusMoveCallback cb) {
    }

    /** Turns the preview {@code degrees} clockwise (0, 90, 180 or 270), as AOSP's does. */
    @Deprecated
    public final void setDisplayOrientation(int degrees) {
        if (degrees % 90 != 0 || degrees < 0 || degrees >= 360) {
            throw new RuntimeException("set display orientation failed");
        }
        synchronized (mLock) {
            mDisplayOrientation = degrees;
        }
    }

    @Deprecated
    public final void setErrorCallback(ErrorCallback cb) {
        synchronized (mLock) {
            mErrorCallback = cb;
        }
    }

    @Deprecated
    public final void setFaceDetectionListener(FaceDetectionListener listener) {
    }

    @Deprecated
    public final void setOneShotPreviewCallback(PreviewCallback cb) {
        setCallback(cb, true, false);
    }

    @Deprecated
    public final void setPreviewCallback(PreviewCallback cb) {
        setCallback(cb, false, false);
    }

    @Deprecated
    public final void setPreviewCallbackWithBuffer(PreviewCallback cb) {
        setCallback(cb, false, true);
    }

    private void setCallback(PreviewCallback cb, boolean oneShot, boolean withBuffer) {
        synchronized (mLock) {
            mPreviewCallback = cb;
            mOneShot = oneShot;
            mWithBuffer = withBuffer;
            if (!withBuffer) {
                mBuffers.clear();
            }
        }
    }

    @Deprecated
    public final void setPreviewDisplay(android.view.SurfaceHolder holder) throws java.io.IOException {
        checkOpen();
        synchronized (mLock) {
            mPreviewSurface = holder != null ? holder.getSurface() : null;
        }
    }

    @Deprecated
    public final void setPreviewTexture(android.graphics.SurfaceTexture surfaceTexture) throws java.io.IOException {
        checkOpen();
        android.view.Surface old;
        synchronized (mLock) {
            old = mTextureSurface;
            mTextureSurface = surfaceTexture != null ? new android.view.Surface(surfaceTexture)
                    : null;
            mTexture = surfaceTexture;
            mPreviewSurface = mTextureSurface;
        }
        if (old != null) {
            old.release();
        }
    }

    @Deprecated
    public final void setZoomChangeListener(OnZoomChangeListener listener) {
    }

    /** No face detection: AOSP's answer for a camera that detects none. */
    @Deprecated
    public final void startFaceDetection() {
        throw new IllegalArgumentException("Face detection is not supported");
    }

    @Deprecated
    public final void stopFaceDetection() {
    }

    @Deprecated
    public final void startPreview() {
        checkOpen();
        synchronized (mLock) {
            mPreviewing = true;
        }
        configure();
        mEngine.setSink(mSink);
    }

    /** Streams at the preview size, which a SurfaceTexture preview's buffers take too. */
    private void configure() {
        Size size;
        int[] range = new int[2];
        android.graphics.SurfaceTexture texture;
        synchronized (mLock) {
            size = mParameters.getPreviewSize();
            mParameters.getPreviewFpsRange(range);
            texture = mTexture;
        }
        if (texture != null) {
            texture.setDefaultBufferSize(size.width, size.height);
        }
        mEngine.configure(size.width, size.height, Math.max(1, range[1] / 1000));
    }

    @Deprecated
    public final void stopPreview() {
        synchronized (mLock) {
            mPreviewing = false;
            mPictureDue = false;
        }
        mEngine.removeSink(mSink);
    }

    @Deprecated
    public final void startSmoothZoom(int value) {
        throw new RuntimeException("Smooth zoom is not supported");
    }

    @Deprecated
    public final void stopSmoothZoom() {
        throw new RuntimeException("Smooth zoom is not supported");
    }

    @Deprecated
    public final void takePicture(ShutterCallback shutter, PictureCallback raw,
            PictureCallback jpeg) {
        takePicture(shutter, raw, null, jpeg);
    }

    /** The next preview frame as a JPEG; the preview stops then, as on Android. */
    @Deprecated
    public final void takePicture(ShutterCallback shutter, PictureCallback raw,
            PictureCallback postview, PictureCallback jpeg) {
        checkOpen();
        synchronized (mLock) {
            if (!mPreviewing) {
                throw new RuntimeException("takePicture failed");
            }
            mShutter = shutter;
            mRaw = raw;
            mPostview = postview;
            mJpeg = jpeg;
            mPictureDue = true;
        }
    }

    /** Capture thread: one frame to the preview, the callback and a due picture. */
    private void frame(CaptureEngine engine) {
        android.view.Surface surface;
        PreviewCallback cb;
        byte[] buffer = null;
        boolean picture;
        int w;
        int h;
        int quality;
        int rotation;
        int jpegRotation;
        Size pictureSize;
        synchronized (mLock) {
            surface = mPreviewSurface;
            cb = mPreviewCallback;
            Size size = mParameters.getPreviewSize();
            w = size.width;
            h = size.height;
            int bytes = w * h * 3 / 2;
            if (cb != null) {
                if (mWithBuffer) {
                    byte[] b = mBuffers.peek();
                    if (b != null && b.length >= bytes) {
                        buffer = mBuffers.poll();
                    } else {
                        cb = null; // dropped: no buffer (a too small one stays queued)
                    }
                } else {
                    buffer = new byte[bytes];
                }
                if (mOneShot) {
                    mPreviewCallback = null;
                }
            }
            picture = mPictureDue;
            mPictureDue = false;
            quality = mParameters.getJpegQuality();
            // The preview turns by the display orientation; a front camera's is mirrored
            // first, which turns the sensor's orientation the other way.
            int o = engine.orientation();
            rotation = mInfo.front() ? mDisplayOrientation + o : mDisplayOrientation - o;
            String r = mParameters.get("rotation");
            jpegRotation = r != null ? Integer.parseInt(r) : 0;
            pictureSize = mParameters.getPictureSize();
            if (picture) {
                mPreviewing = false;
            }
        }
        if (surface != null && surface.isValid()) {
            engine.toSurface(surface, w, h, rotation, mInfo.front());
        }
        if (cb != null && engine.toNv21(buffer, w, h)) {
            PreviewCallback callback = cb;
            byte[] data = buffer;
            mHandler.post(() -> callback.onPreviewFrame(data, this));
        }
        if (picture) {
            byte[] jpeg = engine.jpeg(pictureSize.width, pictureSize.height, quality,
                    jpegRotation);
            ShutterCallback shutter;
            PictureCallback raw;
            PictureCallback postview;
            PictureCallback jpegCb;
            synchronized (mLock) {
                shutter = mShutter;
                raw = mRaw;
                postview = mPostview;
                jpegCb = mJpeg;
                mShutter = null;
                mRaw = null;
                mPostview = null;
                mJpeg = null;
            }
            engine.removeSink(mSink);
            mHandler.post(() -> {
                if (shutter != null) {
                    shutter.onShutter();
                }
                if (raw != null) {
                    raw.onPictureTaken(null, this);
                }
                if (postview != null) {
                    postview.onPictureTaken(null, this);
                }
                if (jpegCb != null) {
                    jpegCb.onPictureTaken(jpeg, this);
                }
            });
        }
    }

    @Deprecated
    public static interface AutoFocusCallback {
        @Deprecated public void onAutoFocus(boolean success, Camera camera);
    }

    @Deprecated
    public static interface AutoFocusMoveCallback {
        @Deprecated public void onAutoFocusMoving(boolean start, Camera camera);
    }

    @Deprecated
    public static class CameraInfo {
        @Deprecated public static final int CAMERA_FACING_BACK = 0;
        @Deprecated public static final int CAMERA_FACING_FRONT = 1;
        @Deprecated public boolean canDisableShutterSound;
        @Deprecated public int facing;
        @Deprecated public int orientation;

        @Deprecated
        public CameraInfo() {
        }
    }

    @Deprecated
    public static interface ErrorCallback {
        @Deprecated public void onError(int error, Camera camera);
    }

    @Deprecated
    public static class Face {
        @Deprecated public int id = -1;
        @Deprecated public android.graphics.Point leftEye;
        @Deprecated public android.graphics.Point mouth;
        @Deprecated public android.graphics.Rect rect;
        @Deprecated public android.graphics.Point rightEye;
        @Deprecated public int score;

        @Deprecated
        public Face() {
        }
    }

    @Deprecated
    public static interface FaceDetectionListener {
        @Deprecated public void onFaceDetection(Face[] faces, Camera camera);
    }

    @Deprecated
    public static interface OnZoomChangeListener {
        @Deprecated public void onZoomChange(int zoomValue, boolean stopped, Camera camera);
    }

    @Deprecated
    public static interface PictureCallback {
        @Deprecated public void onPictureTaken(byte[] data, Camera camera);
    }

    @Deprecated
    public static interface PreviewCallback {
        @Deprecated public void onPreviewFrame(byte[] data, Camera camera);
    }

    @Deprecated
    public static interface ShutterCallback {
        @Deprecated public void onShutter();
    }

    public class Size {
        public Size(int w, int h) {
            width = w;
            height = h;
        }
        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Size)) {
                return false;
            }
            Size s = (Size) obj;
            return width == s.width && height == s.height;
        }
        @Override
        public int hashCode() {
            return width * 32713 + height;
        }
        
        public int width;
        
        public int height;
    };

    @Deprecated
    public static class Area {
        public Area(Rect rect, int weight) {
            this.rect = rect;
            this.weight = weight;
        }
        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Area)) {
                return false;
            }
            Area a = (Area) obj;
            if (rect == null) {
                if (a.rect != null) return false;
            } else {
                if (!rect.equals(a.rect)) return false;
            }
            return weight == a.weight;
        }

        public Rect rect;

        public int weight;
    }

    @Deprecated
    public class Parameters {
        // Parameter keys to communicate with the camera driver.
        private static final String KEY_PREVIEW_SIZE = "preview-size";
        private static final String KEY_PREVIEW_FORMAT = "preview-format";
        private static final String KEY_PREVIEW_FRAME_RATE = "preview-frame-rate";
        private static final String KEY_PREVIEW_FPS_RANGE = "preview-fps-range";
        private static final String KEY_PICTURE_SIZE = "picture-size";
        private static final String KEY_PICTURE_FORMAT = "picture-format";
        private static final String KEY_JPEG_THUMBNAIL_SIZE = "jpeg-thumbnail-size";
        private static final String KEY_JPEG_THUMBNAIL_WIDTH = "jpeg-thumbnail-width";
        private static final String KEY_JPEG_THUMBNAIL_HEIGHT = "jpeg-thumbnail-height";
        private static final String KEY_JPEG_THUMBNAIL_QUALITY = "jpeg-thumbnail-quality";
        private static final String KEY_JPEG_QUALITY = "jpeg-quality";
        private static final String KEY_ROTATION = "rotation";
        private static final String KEY_GPS_LATITUDE = "gps-latitude";
        private static final String KEY_GPS_LONGITUDE = "gps-longitude";
        private static final String KEY_GPS_ALTITUDE = "gps-altitude";
        private static final String KEY_GPS_TIMESTAMP = "gps-timestamp";
        private static final String KEY_GPS_PROCESSING_METHOD = "gps-processing-method";
        private static final String KEY_WHITE_BALANCE = "whitebalance";
        private static final String KEY_EFFECT = "effect";
        private static final String KEY_ANTIBANDING = "antibanding";
        private static final String KEY_SCENE_MODE = "scene-mode";
        private static final String KEY_FLASH_MODE = "flash-mode";
        private static final String KEY_FOCUS_MODE = "focus-mode";
        private static final String KEY_FOCUS_AREAS = "focus-areas";
        private static final String KEY_MAX_NUM_FOCUS_AREAS = "max-num-focus-areas";
        private static final String KEY_FOCAL_LENGTH = "focal-length";
        private static final String KEY_HORIZONTAL_VIEW_ANGLE = "horizontal-view-angle";
        private static final String KEY_VERTICAL_VIEW_ANGLE = "vertical-view-angle";
        private static final String KEY_EXPOSURE_COMPENSATION = "exposure-compensation";
        private static final String KEY_MAX_EXPOSURE_COMPENSATION = "max-exposure-compensation";
        private static final String KEY_MIN_EXPOSURE_COMPENSATION = "min-exposure-compensation";
        private static final String KEY_EXPOSURE_COMPENSATION_STEP = "exposure-compensation-step";
        private static final String KEY_AUTO_EXPOSURE_LOCK = "auto-exposure-lock";
        private static final String KEY_AUTO_EXPOSURE_LOCK_SUPPORTED =
                "auto-exposure-lock-supported";
        private static final String KEY_AUTO_WHITEBALANCE_LOCK = "auto-whitebalance-lock";
        private static final String KEY_AUTO_WHITEBALANCE_LOCK_SUPPORTED =
                "auto-whitebalance-lock-supported";
        private static final String KEY_METERING_AREAS = "metering-areas";
        private static final String KEY_MAX_NUM_METERING_AREAS = "max-num-metering-areas";
        private static final String KEY_ZOOM = "zoom";
        private static final String KEY_MAX_ZOOM = "max-zoom";
        private static final String KEY_ZOOM_RATIOS = "zoom-ratios";
        private static final String KEY_ZOOM_SUPPORTED = "zoom-supported";
        private static final String KEY_SMOOTH_ZOOM_SUPPORTED = "smooth-zoom-supported";
        private static final String KEY_FOCUS_DISTANCES = "focus-distances";
        private static final String KEY_VIDEO_SIZE = "video-size";
        private static final String KEY_PREFERRED_PREVIEW_SIZE_FOR_VIDEO =
                                            "preferred-preview-size-for-video";
        private static final String KEY_MAX_NUM_DETECTED_FACES_HW = "max-num-detected-faces-hw";
        private static final String KEY_MAX_NUM_DETECTED_FACES_SW = "max-num-detected-faces-sw";
        private static final String KEY_RECORDING_HINT = "recording-hint";
        private static final String KEY_VIDEO_SNAPSHOT_SUPPORTED = "video-snapshot-supported";
        private static final String KEY_VIDEO_STABILIZATION = "video-stabilization";
        private static final String KEY_VIDEO_STABILIZATION_SUPPORTED =
                "video-stabilization-supported";

        // Parameter key suffix for supported values.
        private static final String SUPPORTED_VALUES_SUFFIX = "-values";

        private static final String TRUE = "true";
        private static final String FALSE = "false";

        // Values for white balance settings.
        public static final String WHITE_BALANCE_AUTO = "auto";
        public static final String WHITE_BALANCE_INCANDESCENT = "incandescent";
        public static final String WHITE_BALANCE_FLUORESCENT = "fluorescent";
        public static final String WHITE_BALANCE_WARM_FLUORESCENT = "warm-fluorescent";
        public static final String WHITE_BALANCE_DAYLIGHT = "daylight";
        public static final String WHITE_BALANCE_CLOUDY_DAYLIGHT = "cloudy-daylight";
        public static final String WHITE_BALANCE_TWILIGHT = "twilight";
        public static final String WHITE_BALANCE_SHADE = "shade";

        // Values for color effect settings.
        public static final String EFFECT_NONE = "none";
        public static final String EFFECT_MONO = "mono";
        public static final String EFFECT_NEGATIVE = "negative";
        public static final String EFFECT_SOLARIZE = "solarize";
        public static final String EFFECT_SEPIA = "sepia";
        public static final String EFFECT_POSTERIZE = "posterize";
        public static final String EFFECT_WHITEBOARD = "whiteboard";
        public static final String EFFECT_BLACKBOARD = "blackboard";
        public static final String EFFECT_AQUA = "aqua";

        // Values for antibanding settings.
        public static final String ANTIBANDING_AUTO = "auto";
        public static final String ANTIBANDING_50HZ = "50hz";
        public static final String ANTIBANDING_60HZ = "60hz";
        public static final String ANTIBANDING_OFF = "off";

        // Values for flash mode settings.
        public static final String FLASH_MODE_OFF = "off";

        public static final String FLASH_MODE_AUTO = "auto";

        public static final String FLASH_MODE_ON = "on";

        public static final String FLASH_MODE_RED_EYE = "red-eye";

        public static final String FLASH_MODE_TORCH = "torch";

        public static final String SCENE_MODE_AUTO = "auto";

        public static final String SCENE_MODE_ACTION = "action";

        public static final String SCENE_MODE_PORTRAIT = "portrait";

        public static final String SCENE_MODE_LANDSCAPE = "landscape";

        public static final String SCENE_MODE_NIGHT = "night";

        public static final String SCENE_MODE_NIGHT_PORTRAIT = "night-portrait";

        public static final String SCENE_MODE_THEATRE = "theatre";

        public static final String SCENE_MODE_BEACH = "beach";

        public static final String SCENE_MODE_SNOW = "snow";

        public static final String SCENE_MODE_SUNSET = "sunset";

        public static final String SCENE_MODE_STEADYPHOTO = "steadyphoto";

        public static final String SCENE_MODE_FIREWORKS = "fireworks";

        public static final String SCENE_MODE_SPORTS = "sports";

        public static final String SCENE_MODE_PARTY = "party";

        public static final String SCENE_MODE_CANDLELIGHT = "candlelight";

        public static final String SCENE_MODE_BARCODE = "barcode";

        public static final String SCENE_MODE_HDR = "hdr";

        public static final String FOCUS_MODE_AUTO = "auto";

        public static final String FOCUS_MODE_INFINITY = "infinity";

        public static final String FOCUS_MODE_MACRO = "macro";

        public static final String FOCUS_MODE_FIXED = "fixed";

        public static final String FOCUS_MODE_EDOF = "edof";

        public static final String FOCUS_MODE_CONTINUOUS_VIDEO = "continuous-video";

        public static final String FOCUS_MODE_CONTINUOUS_PICTURE = "continuous-picture";

        // Indices for focus distance array.
        public static final int FOCUS_DISTANCE_NEAR_INDEX = 0;

        public static final int FOCUS_DISTANCE_OPTIMAL_INDEX = 1;

        public static final int FOCUS_DISTANCE_FAR_INDEX = 2;

        public static final int PREVIEW_FPS_MIN_INDEX = 0;

        public static final int PREVIEW_FPS_MAX_INDEX = 1;

        // Formats for setPreviewFormat and setPictureFormat.
        private static final String PIXEL_FORMAT_YUV422SP = "yuv422sp";
        private static final String PIXEL_FORMAT_YUV420SP = "yuv420sp";
        private static final String PIXEL_FORMAT_YUV422I = "yuv422i-yuyv";
        private static final String PIXEL_FORMAT_YUV420P = "yuv420p";
        private static final String PIXEL_FORMAT_RGB565 = "rgb565";
        private static final String PIXEL_FORMAT_JPEG = "jpeg";
        private static final String PIXEL_FORMAT_BAYER_RGGB = "bayer-rggb";

        private final LinkedHashMap<String, String> mMap;

        private Parameters() {
            mMap = new LinkedHashMap<String, String>(64);
        }

        void copyFrom(Parameters other) {
            if (other == null) {
                throw new NullPointerException("other must not be null");
            }

            mMap.putAll(other.mMap);
        }

        private Camera getOuter() {
            return Camera.this;
        }


        boolean same(Parameters other) {
            if (this == other) {
                return true;
            }
            return other != null && Parameters.this.mMap.equals(other.mMap);
        }


        public String flatten() {
            StringBuilder flattened = new StringBuilder(128);
            for (String k : mMap.keySet()) {
                flattened.append(k);
                flattened.append("=");
                flattened.append(mMap.get(k));
                flattened.append(";");
            }
            // chop off the extra semicolon at the end
            flattened.deleteCharAt(flattened.length()-1);
            return flattened.toString();
        }

        public void unflatten(String flattened) {
            mMap.clear();

            String[] splitter = splitOn(flattened, ';');
            for (String kv : splitter) {
                int pos = kv.indexOf('=');
                if (pos == -1) {
                    continue;
                }
                String k = kv.substring(0, pos);
                String v = kv.substring(pos + 1);
                mMap.put(k, v);
            }
        }

        public void remove(String key) {
            mMap.remove(key);
        }

        public void set(String key, String value) {
            if (key.indexOf('=') != -1 || key.indexOf(';') != -1 || key.indexOf(0) != -1) {
                Log.e(TAG, "Key \"" + key + "\" contains invalid character (= or ; or \\0)");
                return;
            }
            if (value.indexOf('=') != -1 || value.indexOf(';') != -1 || value.indexOf(0) != -1) {
                Log.e(TAG, "Value \"" + value + "\" contains invalid character (= or ; or \\0)");
                return;
            }

            put(key, value);
        }

        public void set(String key, int value) {
            put(key, Integer.toString(value));
        }

        private void put(String key, String value) {
            mMap.remove(key);
            mMap.put(key, value);
        }

        private void set(String key, List<Area> areas) {
            if (areas == null) {
                set(key, "(0,0,0,0,0)");
            } else {
                StringBuilder buffer = new StringBuilder();
                for (int i = 0; i < areas.size(); i++) {
                    Area area = areas.get(i);
                    Rect rect = area.rect;
                    buffer.append('(');
                    buffer.append(rect.left);
                    buffer.append(',');
                    buffer.append(rect.top);
                    buffer.append(',');
                    buffer.append(rect.right);
                    buffer.append(',');
                    buffer.append(rect.bottom);
                    buffer.append(',');
                    buffer.append(area.weight);
                    buffer.append(')');
                    if (i != areas.size() - 1) buffer.append(',');
                }
                set(key, buffer.toString());
            }
        }

        public String get(String key) {
            return mMap.get(key);
        }

        public int getInt(String key) {
            return Integer.parseInt(mMap.get(key));
        }

        public void setPreviewSize(int width, int height) {
            String v = Integer.toString(width) + "x" + Integer.toString(height);
            set(KEY_PREVIEW_SIZE, v);
        }

        public Size getPreviewSize() {
            String pair = get(KEY_PREVIEW_SIZE);
            return strToSize(pair);
        }

        public List<Size> getSupportedPreviewSizes() {
            String str = get(KEY_PREVIEW_SIZE + SUPPORTED_VALUES_SUFFIX);
            return splitSize(str);
        }

        public List<Size> getSupportedVideoSizes() {
            String str = get(KEY_VIDEO_SIZE + SUPPORTED_VALUES_SUFFIX);
            return splitSize(str);
        }

        public Size getPreferredPreviewSizeForVideo() {
            String pair = get(KEY_PREFERRED_PREVIEW_SIZE_FOR_VIDEO);
            return strToSize(pair);
        }

        public void setJpegThumbnailSize(int width, int height) {
            set(KEY_JPEG_THUMBNAIL_WIDTH, width);
            set(KEY_JPEG_THUMBNAIL_HEIGHT, height);
        }

        public Size getJpegThumbnailSize() {
            return new Size(getInt(KEY_JPEG_THUMBNAIL_WIDTH),
                            getInt(KEY_JPEG_THUMBNAIL_HEIGHT));
        }

        public List<Size> getSupportedJpegThumbnailSizes() {
            String str = get(KEY_JPEG_THUMBNAIL_SIZE + SUPPORTED_VALUES_SUFFIX);
            return splitSize(str);
        }

        public void setJpegThumbnailQuality(int quality) {
            set(KEY_JPEG_THUMBNAIL_QUALITY, quality);
        }

        public int getJpegThumbnailQuality() {
            return getInt(KEY_JPEG_THUMBNAIL_QUALITY);
        }

        public void setJpegQuality(int quality) {
            set(KEY_JPEG_QUALITY, quality);
        }

        public int getJpegQuality() {
            return getInt(KEY_JPEG_QUALITY);
        }

        @Deprecated
        public void setPreviewFrameRate(int fps) {
            set(KEY_PREVIEW_FRAME_RATE, fps);
        }

        @Deprecated
        public int getPreviewFrameRate() {
            return getInt(KEY_PREVIEW_FRAME_RATE);
        }

        @Deprecated
        public List<Integer> getSupportedPreviewFrameRates() {
            String str = get(KEY_PREVIEW_FRAME_RATE + SUPPORTED_VALUES_SUFFIX);
            return splitInt(str);
        }

        public void setPreviewFpsRange(int min, int max) {
            set(KEY_PREVIEW_FPS_RANGE, "" + min + "," + max);
        }

        public void getPreviewFpsRange(int[] range) {
            if (range == null || range.length != 2) {
                throw new IllegalArgumentException(
                        "range must be an array with two elements.");
            }
            splitInt(get(KEY_PREVIEW_FPS_RANGE), range);
        }

        public List<int[]> getSupportedPreviewFpsRange() {
            String str = get(KEY_PREVIEW_FPS_RANGE + SUPPORTED_VALUES_SUFFIX);
            return splitRange(str);
        }

        public void setPreviewFormat(int pixel_format) {
            String s = cameraFormatForPixelFormat(pixel_format);
            if (s == null) {
                throw new IllegalArgumentException(
                        "Invalid pixel_format=" + pixel_format);
            }

            set(KEY_PREVIEW_FORMAT, s);
        }

        public int getPreviewFormat() {
            return pixelFormatForCameraFormat(get(KEY_PREVIEW_FORMAT));
        }

        public List<Integer> getSupportedPreviewFormats() {
            String str = get(KEY_PREVIEW_FORMAT + SUPPORTED_VALUES_SUFFIX);
            ArrayList<Integer> formats = new ArrayList<Integer>();
            for (String s : split(str)) {
                int f = pixelFormatForCameraFormat(s);
                if (f == ImageFormat.UNKNOWN) continue;
                formats.add(f);
            }
            return formats;
        }

        public void setPictureSize(int width, int height) {
            String v = Integer.toString(width) + "x" + Integer.toString(height);
            set(KEY_PICTURE_SIZE, v);
        }

        public Size getPictureSize() {
            String pair = get(KEY_PICTURE_SIZE);
            return strToSize(pair);
        }

        public List<Size> getSupportedPictureSizes() {
            String str = get(KEY_PICTURE_SIZE + SUPPORTED_VALUES_SUFFIX);
            return splitSize(str);
        }

        public void setPictureFormat(int pixel_format) {
            String s = cameraFormatForPixelFormat(pixel_format);
            if (s == null) {
                throw new IllegalArgumentException(
                        "Invalid pixel_format=" + pixel_format);
            }

            set(KEY_PICTURE_FORMAT, s);
        }

        public int getPictureFormat() {
            return pixelFormatForCameraFormat(get(KEY_PICTURE_FORMAT));
        }

        public List<Integer> getSupportedPictureFormats() {
            String str = get(KEY_PICTURE_FORMAT + SUPPORTED_VALUES_SUFFIX);
            ArrayList<Integer> formats = new ArrayList<Integer>();
            for (String s : split(str)) {
                int f = pixelFormatForCameraFormat(s);
                if (f == ImageFormat.UNKNOWN) continue;
                formats.add(f);
            }
            return formats;
        }

        private String cameraFormatForPixelFormat(int pixel_format) {
            switch(pixel_format) {
            case ImageFormat.NV16:      return PIXEL_FORMAT_YUV422SP;
            case ImageFormat.NV21:      return PIXEL_FORMAT_YUV420SP;
            case ImageFormat.YUY2:      return PIXEL_FORMAT_YUV422I;
            case ImageFormat.YV12:      return PIXEL_FORMAT_YUV420P;
            case ImageFormat.RGB_565:   return PIXEL_FORMAT_RGB565;
            case ImageFormat.JPEG:      return PIXEL_FORMAT_JPEG;
            default:                    return null;
            }
        }

        private int pixelFormatForCameraFormat(String format) {
            if (format == null)
                return ImageFormat.UNKNOWN;

            if (format.equals(PIXEL_FORMAT_YUV422SP))
                return ImageFormat.NV16;

            if (format.equals(PIXEL_FORMAT_YUV420SP))
                return ImageFormat.NV21;

            if (format.equals(PIXEL_FORMAT_YUV422I))
                return ImageFormat.YUY2;

            if (format.equals(PIXEL_FORMAT_YUV420P))
                return ImageFormat.YV12;

            if (format.equals(PIXEL_FORMAT_RGB565))
                return ImageFormat.RGB_565;

            if (format.equals(PIXEL_FORMAT_JPEG))
                return ImageFormat.JPEG;

            return ImageFormat.UNKNOWN;
        }

        public void setRotation(int rotation) {
            if (rotation == 0 || rotation == 90 || rotation == 180
                    || rotation == 270) {
                set(KEY_ROTATION, Integer.toString(rotation));
            } else {
                throw new IllegalArgumentException(
                        "Invalid rotation=" + rotation);
            }
        }

        public void setGpsLatitude(double latitude) {
            set(KEY_GPS_LATITUDE, Double.toString(latitude));
        }

        public void setGpsLongitude(double longitude) {
            set(KEY_GPS_LONGITUDE, Double.toString(longitude));
        }

        public void setGpsAltitude(double altitude) {
            set(KEY_GPS_ALTITUDE, Double.toString(altitude));
        }

        public void setGpsTimestamp(long timestamp) {
            set(KEY_GPS_TIMESTAMP, Long.toString(timestamp));
        }

        public void setGpsProcessingMethod(String processing_method) {
            set(KEY_GPS_PROCESSING_METHOD, processing_method);
        }

        public void removeGpsData() {
            remove(KEY_GPS_LATITUDE);
            remove(KEY_GPS_LONGITUDE);
            remove(KEY_GPS_ALTITUDE);
            remove(KEY_GPS_TIMESTAMP);
            remove(KEY_GPS_PROCESSING_METHOD);
        }

        public String getWhiteBalance() {
            return get(KEY_WHITE_BALANCE);
        }

        public void setWhiteBalance(String value) {
            String oldValue = get(KEY_WHITE_BALANCE);
            if (same(value, oldValue)) return;
            set(KEY_WHITE_BALANCE, value);
            set(KEY_AUTO_WHITEBALANCE_LOCK, FALSE);
        }

        public List<String> getSupportedWhiteBalance() {
            String str = get(KEY_WHITE_BALANCE + SUPPORTED_VALUES_SUFFIX);
            return split(str);
        }

        public String getColorEffect() {
            return get(KEY_EFFECT);
        }

        public void setColorEffect(String value) {
            set(KEY_EFFECT, value);
        }

        public List<String> getSupportedColorEffects() {
            String str = get(KEY_EFFECT + SUPPORTED_VALUES_SUFFIX);
            return split(str);
        }


        public String getAntibanding() {
            return get(KEY_ANTIBANDING);
        }

        public void setAntibanding(String antibanding) {
            set(KEY_ANTIBANDING, antibanding);
        }

        public List<String> getSupportedAntibanding() {
            String str = get(KEY_ANTIBANDING + SUPPORTED_VALUES_SUFFIX);
            return split(str);
        }

        public String getSceneMode() {
            return get(KEY_SCENE_MODE);
        }

        public void setSceneMode(String value) {
            set(KEY_SCENE_MODE, value);
        }

        public List<String> getSupportedSceneModes() {
            String str = get(KEY_SCENE_MODE + SUPPORTED_VALUES_SUFFIX);
            return split(str);
        }

        public String getFlashMode() {
            return get(KEY_FLASH_MODE);
        }

        public void setFlashMode(String value) {
            set(KEY_FLASH_MODE, value);
        }

        public List<String> getSupportedFlashModes() {
            String str = get(KEY_FLASH_MODE + SUPPORTED_VALUES_SUFFIX);
            return split(str);
        }

        public String getFocusMode() {
            return get(KEY_FOCUS_MODE);
        }

        public void setFocusMode(String value) {
            set(KEY_FOCUS_MODE, value);
        }

        public List<String> getSupportedFocusModes() {
            String str = get(KEY_FOCUS_MODE + SUPPORTED_VALUES_SUFFIX);
            return split(str);
        }

        public float getFocalLength() {
            return Float.parseFloat(get(KEY_FOCAL_LENGTH));
        }

        public float getHorizontalViewAngle() {
            return Float.parseFloat(get(KEY_HORIZONTAL_VIEW_ANGLE));
        }

        public float getVerticalViewAngle() {
            return Float.parseFloat(get(KEY_VERTICAL_VIEW_ANGLE));
        }

        public int getExposureCompensation() {
            return getInt(KEY_EXPOSURE_COMPENSATION, 0);
        }

        public void setExposureCompensation(int value) {
            set(KEY_EXPOSURE_COMPENSATION, value);
        }

        public int getMaxExposureCompensation() {
            return getInt(KEY_MAX_EXPOSURE_COMPENSATION, 0);
        }

        public int getMinExposureCompensation() {
            return getInt(KEY_MIN_EXPOSURE_COMPENSATION, 0);
        }

        public float getExposureCompensationStep() {
            return getFloat(KEY_EXPOSURE_COMPENSATION_STEP, 0);
        }

        public void setAutoExposureLock(boolean toggle) {
            set(KEY_AUTO_EXPOSURE_LOCK, toggle ? TRUE : FALSE);
        }

        public boolean getAutoExposureLock() {
            String str = get(KEY_AUTO_EXPOSURE_LOCK);
            return TRUE.equals(str);
        }

        public boolean isAutoExposureLockSupported() {
            String str = get(KEY_AUTO_EXPOSURE_LOCK_SUPPORTED);
            return TRUE.equals(str);
        }

        public void setAutoWhiteBalanceLock(boolean toggle) {
            set(KEY_AUTO_WHITEBALANCE_LOCK, toggle ? TRUE : FALSE);
        }

        public boolean getAutoWhiteBalanceLock() {
            String str = get(KEY_AUTO_WHITEBALANCE_LOCK);
            return TRUE.equals(str);
        }

        public boolean isAutoWhiteBalanceLockSupported() {
            String str = get(KEY_AUTO_WHITEBALANCE_LOCK_SUPPORTED);
            return TRUE.equals(str);
        }

        public int getZoom() {
            return getInt(KEY_ZOOM, 0);
        }

        public void setZoom(int value) {
            set(KEY_ZOOM, value);
        }

        public boolean isZoomSupported() {
            String str = get(KEY_ZOOM_SUPPORTED);
            return TRUE.equals(str);
        }

        public int getMaxZoom() {
            return getInt(KEY_MAX_ZOOM, 0);
        }

        public List<Integer> getZoomRatios() {
            return splitInt(get(KEY_ZOOM_RATIOS));
        }

        public boolean isSmoothZoomSupported() {
            String str = get(KEY_SMOOTH_ZOOM_SUPPORTED);
            return TRUE.equals(str);
        }

        public void getFocusDistances(float[] output) {
            if (output == null || output.length != 3) {
                throw new IllegalArgumentException(
                        "output must be a float array with three elements.");
            }
            splitFloat(get(KEY_FOCUS_DISTANCES), output);
        }

        public int getMaxNumFocusAreas() {
            return getInt(KEY_MAX_NUM_FOCUS_AREAS, 0);
        }

        public List<Area> getFocusAreas() {
            return splitArea(get(KEY_FOCUS_AREAS));
        }

        public void setFocusAreas(List<Area> focusAreas) {
            set(KEY_FOCUS_AREAS, focusAreas);
        }

        public int getMaxNumMeteringAreas() {
            return getInt(KEY_MAX_NUM_METERING_AREAS, 0);
        }

        public List<Area> getMeteringAreas() {
            return splitArea(get(KEY_METERING_AREAS));
        }

        public void setMeteringAreas(List<Area> meteringAreas) {
            set(KEY_METERING_AREAS, meteringAreas);
        }

        public int getMaxNumDetectedFaces() {
            return getInt(KEY_MAX_NUM_DETECTED_FACES_HW, 0);
        }

        public void setRecordingHint(boolean hint) {
            set(KEY_RECORDING_HINT, hint ? TRUE : FALSE);
        }

        public boolean isVideoSnapshotSupported() {
            String str = get(KEY_VIDEO_SNAPSHOT_SUPPORTED);
            return TRUE.equals(str);
        }

        public void setVideoStabilization(boolean toggle) {
            set(KEY_VIDEO_STABILIZATION, toggle ? TRUE : FALSE);
        }

        public boolean getVideoStabilization() {
            String str = get(KEY_VIDEO_STABILIZATION);
            return TRUE.equals(str);
        }

        public boolean isVideoStabilizationSupported() {
            String str = get(KEY_VIDEO_STABILIZATION_SUPPORTED);
            return TRUE.equals(str);
        }

        // Splits a comma delimited string to an ArrayList of String.
        // Return null if the passing string is null or the size is 0.
        private ArrayList<String> split(String str) {
            if (str == null) return null;

            String[] splitter = splitOn(str, ',');
            ArrayList<String> substrings = new ArrayList<String>();
            for (String s : splitter) {
                substrings.add(s);
            }
            return substrings;
        }

        // Splits a comma delimited string to an ArrayList of Integer.
        // Return null if the passing string is null or the size is 0.
        private ArrayList<Integer> splitInt(String str) {
            if (str == null) return null;

            String[] splitter = splitOn(str, ',');
            ArrayList<Integer> substrings = new ArrayList<Integer>();
            for (String s : splitter) {
                substrings.add(Integer.parseInt(s));
            }
            if (substrings.size() == 0) return null;
            return substrings;
        }

        private void splitInt(String str, int[] output) {
            if (str == null) return;

            String[] splitter = splitOn(str, ',');
            int index = 0;
            for (String s : splitter) {
                output[index++] = Integer.parseInt(s);
            }
        }

        // Splits a comma delimited string to an ArrayList of Float.
        private void splitFloat(String str, float[] output) {
            if (str == null) return;

            String[] splitter = splitOn(str, ',');
            int index = 0;
            for (String s : splitter) {
                output[index++] = Float.parseFloat(s);
            }
        }

        // Returns the value of a float parameter.
        private float getFloat(String key, float defaultValue) {
            try {
                return Float.parseFloat(mMap.get(key));
            } catch (NumberFormatException ex) {
                return defaultValue;
            }
        }

        // Returns the value of a integer parameter.
        private int getInt(String key, int defaultValue) {
            try {
                return Integer.parseInt(mMap.get(key));
            } catch (NumberFormatException ex) {
                return defaultValue;
            }
        }

        // Splits a comma delimited string to an ArrayList of Size.
        // Return null if the passing string is null or the size is 0.
        private ArrayList<Size> splitSize(String str) {
            if (str == null) return null;

            String[] splitter = splitOn(str, ',');
            ArrayList<Size> sizeList = new ArrayList<Size>();
            for (String s : splitter) {
                Size size = strToSize(s);
                if (size != null) sizeList.add(size);
            }
            if (sizeList.size() == 0) return null;
            return sizeList;
        }

        // Parses a string (ex: "480x320") to Size object.
        // Return null if the passing string is null.
        private Size strToSize(String str) {
            if (str == null) return null;

            int pos = str.indexOf('x');
            if (pos != -1) {
                String width = str.substring(0, pos);
                String height = str.substring(pos + 1);
                return new Size(Integer.parseInt(width),
                                Integer.parseInt(height));
            }
            Log.e(TAG, "Invalid size parameter string=" + str);
            return null;
        }

        // Splits a comma delimited string to an ArrayList of int array.
        // Example string: "(10000,26623),(10000,30000)". Return null if the
        // passing string is null or the size is 0.
        private ArrayList<int[]> splitRange(String str) {
            if (str == null || str.charAt(0) != '('
                    || str.charAt(str.length() - 1) != ')') {
                Log.e(TAG, "Invalid range list string=" + str);
                return null;
            }

            ArrayList<int[]> rangeList = new ArrayList<int[]>();
            int endIndex, fromIndex = 1;
            do {
                int[] range = new int[2];
                endIndex = str.indexOf("),(", fromIndex);
                if (endIndex == -1) endIndex = str.length() - 1;
                splitInt(str.substring(fromIndex, endIndex), range);
                rangeList.add(range);
                fromIndex = endIndex + 3;
            } while (endIndex != str.length() - 1);

            if (rangeList.size() == 0) return null;
            return rangeList;
        }

        // Splits a comma delimited string to an ArrayList of Area objects.
        // Example string: "(-10,-10,0,0,300),(0,0,10,10,700)". Return null if
        // the passing string is null or the size is 0 or (0,0,0,0,0).
        private ArrayList<Area> splitArea(String str) {
            if (str == null || str.charAt(0) != '('
                    || str.charAt(str.length() - 1) != ')') {
                Log.e(TAG, "Invalid area string=" + str);
                return null;
            }

            ArrayList<Area> result = new ArrayList<Area>();
            int endIndex, fromIndex = 1;
            int[] array = new int[5];
            do {
                endIndex = str.indexOf("),(", fromIndex);
                if (endIndex == -1) endIndex = str.length() - 1;
                splitInt(str.substring(fromIndex, endIndex), array);
                Rect rect = new Rect(array[0], array[1], array[2], array[3]);
                result.add(new Area(rect, array[4]));
                fromIndex = endIndex + 3;
            } while (endIndex != str.length() - 1);

            if (result.size() == 0) return null;

            if (result.size() == 1) {
                Area area = result.get(0);
                Rect rect = area.rect;
                if (rect.left == 0 && rect.top == 0 && rect.right == 0
                        && rect.bottom == 0 && area.weight == 0) {
                    return null;
                }
            }

            return result;
        }

        /** {@code str} split at {@code c}, without a trailing empty piece (as AOSP's splitter). */
        private String[] splitOn(String str, char c) {
            ArrayList<String> out = new ArrayList<>();
            int start = 0;
            while (start < str.length()) {
                int end = str.indexOf(c, start);
                if (end < 0) {
                    end = str.length();
                }
                out.add(str.substring(start, end));
                start = end + 1;
            }
            return out.toArray(new String[0]);
        }

        private boolean same(String s1, String s2) {
            if (s1 == null && s2 == null) return true;
            if (s1 != null && s1.equals(s2)) return true;
            return false;
        }
    };
}

