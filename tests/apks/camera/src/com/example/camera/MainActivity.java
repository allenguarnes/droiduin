package com.example.camera;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Exercises the camera APIs on a background thread (callbacks on a HandlerThread) and logs one
 * {@code D/Camera} line per check, timings as {@code D/CameraPerf}. {@code -Dcamera.expect=}
 * says what the frames should show: {@code source} (a real camera: colors), {@code placeholder}
 * (the stand-in: gray with a lighter shape) or {@code denied} (no access). Finishes when done.
 * {@code -Dcamera.only=perf} runs only the performance matrix, {@code -Dcamera.only=hidden}
 * (live, in a compositor) only {@link #hiddenPreview}, {@code -Dcamera.only=selfie} (live) only
 * {@link #selfiePreview}.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Camera";
    private static final String TAG_PERF = "CameraPerf";
    private static final int GL_TEXTURE_EXTERNAL_OES = 0x8D65;

    private HandlerThread mThread;
    private Handler mHandler;
    private String mExpect;
    /** Camera 0's orientation (degrees). */
    private int mOrientation;
    /** Counted down by any key: the selfie preview stays up until the test's checks are done. */
    private final CountDownLatch mKey = new CountDownLatch(1);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mThread = new HandlerThread("CameraCallbacks");
        mThread.start();
        mHandler = new Handler(mThread.getLooper());
        mExpect = System.getProperty("camera.expect", "placeholder");
        new Thread(() -> {
            try {
                run();
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "CameraTest").start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        mKey.countDown();
        return super.dispatchKeyEvent(event);
    }

    private void log(String s) {
        Log.d(TAG, s);
    }

    private static void log(String tag, String s) {
        Log.d(tag, s);
    }

    private void run() throws Exception {
        PackageManager pm = getPackageManager();
        CameraManager manager = getSystemService(CameraManager.class);
        String[] ids = manager.getCameraIdList();
        log("features any=" + pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                + " front=" + pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
                + " back=" + pm.hasSystemFeature(PackageManager.FEATURE_CAMERA)
                + " autofocus=" + pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_AUTOFOCUS)
                + " listed=" + listed(pm)
                + " ids=" + Arrays.toString(ids));
        if (ids.length == 0) {
            log("camera1 count=" + Camera.getNumberOfCameras());
            return;
        }
        characteristics(manager, ids[0]);
        if ("denied".equals(mExpect)) {
            denied(manager);
            return;
        }
        if ("hidden".equals(System.getProperty("camera.only"))) {
            hiddenPreview(manager);
            return;
        }
        if ("perf".equals(System.getProperty("camera.only"))) {
            perfMatrix(manager);
            return;
        }
        if ("selfie".equals(System.getProperty("camera.only"))) {
            selfiePreview(manager);
            return;
        }
        camera2Yuv(manager);
        camera2Jpeg(manager);
        camera2Gl(manager);
        camera1();
        camera1Gl();
        camera1Portrait();
        eviction(manager);
        // The frame rate tests/framework/camera.sh checks: a CameraX-like preview + analysis.
        if ("source".equals(mExpect)) {
            log(TAG_PERF, cameraX(manager, 1280, 720, true, false));
        }
        if ("1".equals(System.getProperty("camera.perf"))) {
            perfMatrix(manager);
        }
    }

    /** The camera features getSystemAvailableFeatures lists (hasSystemFeature must agree). */
    private static String listed(PackageManager pm) {
        List<String> names = new ArrayList<>();
        for (android.content.pm.FeatureInfo f : pm.getSystemAvailableFeatures()) {
            if (f.name != null && f.name.startsWith("android.hardware.camera")) {
                names.add(f.name.substring("android.hardware.camera".length()));
            }
        }
        Collections.sort(names);
        return names.toString();
    }

    /** Whether {@code Camera.open()} finds a back camera: yes, none, or refused (no access). */
    private static String openBack() {
        try {
            Camera back = Camera.open();
            if (back == null) {
                return "none";
            }
            back.release();
            return "yes";
        } catch (RuntimeException e) {
            return "refused";
        }
    }

    private void characteristics(CameraManager manager, String id) throws Exception {
        CameraCharacteristics c = manager.getCameraCharacteristics(id);
        StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] yuv = map.getOutputSizes(ImageFormat.YUV_420_888);
        Size[] texture = map.getOutputSizes(SurfaceTexture.class);
        log("characteristics facing=" + c.get(CameraCharacteristics.LENS_FACING)
                + " orientation=" + c.get(CameraCharacteristics.SENSOR_ORIENTATION)
                + " level=" + c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                + " af=" + Arrays.toString(c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES))
                + " minFocus=" + c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                + " flash=" + c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
                + " yuv=" + Arrays.asList(yuv).contains(new Size(320, 240))
                + " sameSizes=" + Arrays.equals(yuv, texture)
                + " jpeg=" + map.isOutputSupportedFor(ImageFormat.JPEG)
                + " nv21=" + map.isOutputSupportedFor(ImageFormat.NV21)
                + " fps=" + Arrays.toString(c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))
                + " key=" + CameraCharacteristics.LENS_FACING.getName()
                + " keys>20=" + (c.getKeys().size() > 20));
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(0, info);
        mOrientation = info.orientation;
        log("camera1 count=" + Camera.getNumberOfCameras() + " facing=" + info.facing
                + " orientation=" + info.orientation + " openBack=" + openBack());
        // Camcorder profiles exist exactly when the system FFmpeg has H.264 and AAC encoders.
        android.media.MediaCodecList list =
                new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
        boolean encoders = list.findEncoderForFormat(android.media.MediaFormat.createVideoFormat(
                android.media.MediaFormat.MIMETYPE_VIDEO_AVC, 320, 240)) != null
                && list.findEncoderForFormat(android.media.MediaFormat.createAudioFormat(
                        android.media.MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 1)) != null;
        boolean qvga = android.media.CamcorderProfile.hasProfile(0,
                android.media.CamcorderProfile.QUALITY_QVGA);
        boolean qvgaOk = !qvga;
        if (qvga) {
            android.media.CamcorderProfile p = android.media.CamcorderProfile.get(0,
                    android.media.CamcorderProfile.QUALITY_QVGA);
            android.media.EncoderProfiles all = android.media.CamcorderProfile.getAll("0",
                    android.media.CamcorderProfile.QUALITY_HIGH);
            qvgaOk = p.videoFrameWidth == 320 && p.videoFrameHeight == 240
                    && p.videoCodec == android.media.MediaRecorder.VideoEncoder.H264
                    && p.fileFormat == android.media.MediaRecorder.OutputFormat.MPEG_4
                    && p.videoFrameRate > 0 && p.audioCodec
                            == android.media.MediaRecorder.AudioEncoder.AAC
                    && all.getVideoProfiles().size() == 1
                    && all.getAudioProfiles().get(0).getSampleRate() == 48000;
        }
        log("camcorder matchesEncoders=" + (qvga == encoders) + " qvga=" + qvgaOk
                + " back=" + android.media.CamcorderProfile.hasProfile(
                        android.media.CamcorderProfile.QUALITY_HIGH)
                + " highSpeed=" + android.media.CamcorderProfile.hasProfile(0,
                        android.media.CamcorderProfile.QUALITY_HIGH_SPEED_HIGH));
    }

    private void denied(CameraManager manager) {
        String camera2;
        try {
            manager.openCamera("0", new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    camera.close();
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                }
            }, mHandler);
            camera2 = "opened";
        } catch (SecurityException e) {
            camera2 = "SecurityException";
        } catch (CameraAccessException e) {
            camera2 = "CameraAccessException";
        }
        String camera1;
        try {
            Camera.open(0).release();
            camera1 = "opened";
        } catch (RuntimeException e) {
            camera1 = e.getClass().getSimpleName();
        }
        log("denied check=" + checkSelfPermission(android.Manifest.permission.CAMERA)
                + " camera2=" + camera2 + " camera1=" + camera1);
    }

    /** Opens camera 0, waiting for onOpened. */
    private CameraDevice open(CameraManager manager, List<String> events) throws Exception {
        return open(manager, "0", events);
    }

    private CameraDevice open(CameraManager manager, String id, List<String> events)
            throws Exception {
        CountDownLatch opened = new CountDownLatch(1);
        AtomicReference<CameraDevice> device = new AtomicReference<>();
        manager.openCamera(id, new CameraDevice.StateCallback() {
            @Override
            public void onOpened(CameraDevice camera) {
                device.set(camera);
                events.add("opened");
                opened.countDown();
            }

            @Override
            public void onClosed(CameraDevice camera) {
                events.add("closed");
            }

            @Override
            public void onDisconnected(CameraDevice camera) {
                events.add("disconnected");
                opened.countDown();
            }

            @Override
            public void onError(CameraDevice camera, int error) {
                events.add("error" + error);
                opened.countDown();
            }
        }, mHandler);
        opened.await(20, TimeUnit.SECONDS);
        return device.get();
    }

    /** A session over {@code outputs}, waiting for onConfigured. */
    private CameraCaptureSession session(CameraDevice device, List<Surface> outputs,
            List<String> events, boolean configuration) throws Exception {
        CountDownLatch configured = new CountDownLatch(1);
        AtomicReference<CameraCaptureSession> session = new AtomicReference<>();
        CameraCaptureSession.StateCallback cb = new CameraCaptureSession.StateCallback() {
            @Override
            public void onConfigured(CameraCaptureSession s) {
                session.set(s);
                events.add("configured");
                configured.countDown();
            }

            @Override
            public void onConfigureFailed(CameraCaptureSession s) {
                events.add("failed");
                configured.countDown();
            }

            @Override
            public void onActive(CameraCaptureSession s) {
                events.add("active");
            }

            @Override
            public void onClosed(CameraCaptureSession s) {
                events.add("sessionClosed");
            }
        };
        if (configuration) {
            List<OutputConfiguration> configs = new ArrayList<>();
            for (Surface s : outputs) {
                configs.add(new OutputConfiguration(s));
            }
            device.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    configs, mHandler::post, cb));
        } else {
            device.createCaptureSession(outputs, cb, mHandler);
        }
        configured.await(10, TimeUnit.SECONDS);
        return session.get();
    }

    /** Preview frames into a YUV ImageReader: planes, timestamps, results, content. */
    private void camera2Yuv(CameraManager manager) throws Exception {
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CameraDevice device = open(manager, events);
        ImageReader reader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 3);
        CountDownLatch frames = new CountDownLatch(5);
        AtomicReference<String> planes = new AtomicReference<>();
        AtomicReference<String> content = new AtomicReference<>();
        List<Long> imageTimes = Collections.synchronizedList(new ArrayList<>());
        reader.setOnImageAvailableListener(r -> {
            Image image = r.acquireLatestImage();
            if (image == null) {
                return;
            }
            imageTimes.add(image.getTimestamp());
            if (planes.get() == null) {
                Image.Plane[] p = image.getPlanes();
                planes.set(image.getWidth() + "x" + image.getHeight() + " format="
                        + image.getFormat() + " planes=" + p.length
                        + " y=" + p[0].getRowStride() + "/" + p[0].getPixelStride()
                        + " u=" + p[1].getRowStride() + "/" + p[1].getPixelStride()
                        + " v=" + p[2].getRowStride() + "/" + p[2].getPixelStride()
                        + " ylen=" + p[0].getBuffer().remaining()
                        + " vulen=" + p[2].getBuffer().remaining());
                content.set(describe(image));
            }
            image.close();
            frames.countDown();
        }, mHandler);
        CameraCaptureSession session = session(device, Collections.singletonList(reader.getSurface()),
                events, false);
        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(reader.getSurface());
        AtomicInteger started = new AtomicInteger();
        AtomicInteger completed = new AtomicInteger();
        AtomicLong lastFrame = new AtomicLong(-1);
        AtomicReference<String> sequence = new AtomicReference<>();
        List<Long> resultTimes = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger afFirst = new AtomicInteger(-1);
        AtomicInteger afLast = new AtomicInteger(-1);
        CountDownLatch stopped = new CountDownLatch(1);
        int seq = session.setRepeatingRequest(b.build(), new CameraCaptureSession.CaptureCallback() {
            @Override
            public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long ts, long frame) {
                started.incrementAndGet();
            }

            @Override
            public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                completed.incrementAndGet();
                resultTimes.add(result.get(CaptureResult.SENSOR_TIMESTAMP));
                lastFrame.set(result.getFrameNumber());
                afFirst.compareAndSet(-1, result.get(CaptureResult.CONTROL_AF_STATE));
                afLast.set(result.get(CaptureResult.CONTROL_AF_STATE));
            }

            @Override
            public void onCaptureSequenceCompleted(CameraCaptureSession s, int id, long frame) {
                sequence.set(id + ":" + (frame == lastFrame.get()));
                stopped.countDown();
            }
        }, mHandler);
        boolean got = frames.await(15, TimeUnit.SECONDS);
        // AF: a trigger locks the focus (at once: the lens focuses by itself), cancel unlocks.
        int trigger = afCapture(session, b, CaptureRequest.CONTROL_AF_TRIGGER_START, resultTimes);
        Thread.sleep(300);
        int after = afLast.get();
        int cancel = afCapture(session, b, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL, resultTimes);
        session.stopRepeating();
        stopped.await(5, TimeUnit.SECONDS);
        boolean increasing = true;
        synchronized (imageTimes) {
            for (int i = 1; i < imageTimes.size(); i++) {
                increasing &= imageTimes.get(i) > imageTimes.get(i - 1);
            }
        }
        boolean matched = !imageTimes.isEmpty() && resultTimes.containsAll(imageTimes);
        log("yuv frames=" + got + " " + planes.get() + " increasing=" + increasing
                + " results=" + (started.get() >= 5 && completed.get() >= 5) + " matched=" + matched
                + " sequence=" + seq + "/" + sequence.get());
        log("yuv content " + content.get());
        log("af mode=" + b.get(CaptureRequest.CONTROL_AF_MODE) + " first=" + afFirst.get()
                + " trigger=" + trigger + " after=" + after + " cancel=" + cancel);
        session.close();
        device.close();
        reader.close();
        Thread.sleep(200);
        log("yuv events=" + events);
    }

    /** One capture of {@code b} with AF trigger {@code trigger}: its result's AF state. */
    private int afCapture(CameraCaptureSession session, CaptureRequest.Builder b, int trigger,
            List<Long> resultTimes) throws Exception {
        b.set(CaptureRequest.CONTROL_AF_TRIGGER, trigger);
        AtomicInteger state = new AtomicInteger(-1);
        CountDownLatch done = new CountDownLatch(1);
        session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
            @Override
            public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                resultTimes.add(result.get(CaptureResult.SENSOR_TIMESTAMP));
                state.set(result.get(CaptureResult.CONTROL_AF_STATE));
                done.countDown();
            }
        }, mHandler);
        done.await(5, TimeUnit.SECONDS);
        b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
        return state.get();
    }

    /** What an NV21-layout image shows, per {@code camera.expect}. */
    private String describe(Image image) {
        Image.Plane[] p = image.getPlanes();
        ByteBuffer y = p[0].getBuffer();
        ByteBuffer v = p[2].getBuffer();
        int w = image.getWidth();
        int h = image.getHeight();
        int corner = y.get(2 * w + 2) & 0xff;
        int center = y.get((h / 2) * w + w / 2) & 0xff;
        int minChroma = 255;
        int maxChroma = 0;
        for (int i = 0; i < v.remaining(); i++) {
            int c = v.get(i) & 0xff;
            minChroma = Math.min(minChroma, c);
            maxChroma = Math.max(maxChroma, c);
        }
        if ("placeholder".equals(mExpect)) {
            return "corner=" + corner + " center=" + center + " gray="
                    + (minChroma == 128 && maxChroma == 128);
        }
        // The test source: 75% color bars (white, yellow, cyan, green, magenta, red, blue)
        // across the top, in BT.601 Y/U/V. A camera turned 90 degrees (a portrait window)
        // sees a portrait center crop of it, in the sensor's layout: turned a quarter
        // counterclockwise, so the bars run down the frame, the rightmost on top.
        int[][] bars = {{180, 128, 128}, {162, 44, 142}, {131, 156, 44}, {112, 72, 58},
                {84, 184, 198}, {65, 100, 212}, {35, 212, 114}};
        boolean turned = mOrientation == 90;
        double crop = turned ? (double) h * h / w : w;
        boolean match = true;
        int checked = 0;
        ByteBuffer u = p[1].getBuffer();
        for (int i = 0; i < bars.length; i++) {
            double fx = ((2 * i + 1) * w / 14.0 - (w - crop) / 2) / crop;
            if (fx < 0.1 || fx > 0.9) {
                continue;
            }
            checked++;
            int col = turned ? w / 4 : (int) (fx * w);
            int row = turned ? (int) ((1 - fx) * h) : h / 4;
            int c = (row / 2) * w + (col / 2) * 2;
            match &= near(y.get(row * w + col) & 0xff, bars[i][0])
                    && near(u.get(c) & 0xff, bars[i][1]) && near(v.get(c) & 0xff, bars[i][2]);
        }
        return "bars=" + (match && checked >= 3) + " colors=" + (maxChroma - minChroma > 64);
    }

    /** A YUV preview plus a JPEG still from capture(). */
    private void camera2Jpeg(CameraManager manager) throws Exception {
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CameraDevice device = open(manager, events);
        ImageReader preview = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 2);
        preview.setOnImageAvailableListener(r -> {
            Image i = r.acquireLatestImage();
            if (i != null) {
                i.close();
            }
        }, mHandler);
        ImageReader still = ImageReader.newInstance(640, 480, ImageFormat.JPEG, 1);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> jpeg = new AtomicReference<>();
        still.setOnImageAvailableListener(r -> {
            Image i = r.acquireNextImage();
            ByteBuffer b = i.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[b.remaining()];
            b.get(bytes);
            Bitmap bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            jpeg.set("format=" + i.getFormat() + " planes=" + i.getPlanes().length
                    + " soi=" + ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8)
                    + " decoded=" + (bm != null ? bm.getWidth() + "x" + bm.getHeight() : "null"));
            i.close();
            done.countDown();
        }, mHandler);
        CameraCaptureSession session = session(device,
                Arrays.asList(preview.getSurface(), still.getSurface()), events, true);
        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(preview.getSurface());
        session.setRepeatingRequest(b.build(), null, null);
        Thread.sleep(300);
        CaptureRequest.Builder s = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
        s.addTarget(still.getSurface());
        s.set(CaptureRequest.JPEG_QUALITY, (byte) 90);
        String foreign;
        try {
            CaptureRequest.Builder bad = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            bad.addTarget(ImageReader.newInstance(8, 8, ImageFormat.YUV_420_888, 1).getSurface());
            session.capture(bad.build(), null, null);
            foreign = "accepted";
        } catch (IllegalArgumentException e) {
            foreign = "IllegalArgumentException";
        }
        session.capture(s.build(), null, null);
        boolean got = done.await(10, TimeUnit.SECONDS);
        session.abortCaptures();
        session.close();
        device.close();
        preview.close();
        still.close();
        log("jpeg got=" + got + " " + jpeg.get() + " foreignTarget=" + foreign);
    }

    /** Preview into a SurfaceTexture bound to a GL external texture, sampled by a shader. */
    private void camera2Gl(CameraManager manager) throws Exception {
        HandlerThread glThread = new HandlerThread("GL");
        glThread.start();
        Handler gl = new Handler(glThread.getLooper());
        GlTarget t = glTarget(gl);
        if (t == null) {
            glThread.quitSafely();
            return;
        }
        CountDownLatch frames = new CountDownLatch(3);
        AtomicReference<String> result = new AtomicReference<>();
        sampleFrames(t, gl, frames, result);
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CameraDevice device = open(manager, events);
        CameraCaptureSession session = session(device, Collections.singletonList(t.surface),
                events, false);
        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        b.addTarget(t.surface);
        session.setRepeatingRequest(b.build(), null, null);
        boolean got = frames.await(10, TimeUnit.SECONDS);
        session.close();
        device.close();
        log("gl frames=" + got + " " + result.get());
        release(t, gl);
        glThread.quitSafely();
    }

    /**
     * The old API previewing into a SurfaceTexture on a GL external texture, as Telegram's
     * camera views do: the back camera, photo parameters, no preview callback; frames arrive
     * only through onFrameAvailable and updateTexImage.
     */
    private void camera1Gl() throws Exception {
        HandlerThread glThread = new HandlerThread("GL1");
        glThread.start();
        Handler gl = new Handler(glThread.getLooper());
        GlTarget t = glTarget(gl);
        if (t == null) {
            glThread.quitSafely();
            return;
        }
        Camera camera = Camera.open(0);
        Camera.Parameters p = camera.getParameters();
        p.setPreviewSize(320, 240);
        p.setPictureSize(640, 480);
        p.setPictureFormat(ImageFormat.JPEG);
        p.setJpegQuality(100);
        p.setJpegThumbnailQuality(100);
        List<String> flash = p.getSupportedFlashModes();
        if (flash != null && flash.contains(Camera.Parameters.FLASH_MODE_OFF)) {
            p.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
        }
        List<String> scenes = p.getSupportedSceneModes();
        if (scenes != null && scenes.contains(Camera.Parameters.SCENE_MODE_AUTO)) {
            p.setSceneMode(Camera.Parameters.SCENE_MODE_AUTO);
        }
        List<String> focus = p.getSupportedFocusModes();
        if (focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
            p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
        }
        p.setRotation(0);
        p.setRecordingHint(false);
        p.setZoom(Math.min(0, p.getMaxZoom()));
        camera.setParameters(p);
        camera.setDisplayOrientation(0);
        camera.setErrorCallback((error, cam) -> log("camera1 gl error=" + error));
        CountDownLatch frames = new CountDownLatch(3);
        AtomicReference<String> result = new AtomicReference<>();
        sampleFrames(t, gl, frames, result);
        camera.setPreviewTexture(t.texture);
        camera.startPreview();
        boolean got = frames.await(10, TimeUnit.SECONDS);
        camera.stopPreview();
        camera.release();
        log("camera1 gl frames=" + got + " " + result.get());
        release(t, gl);
        glThread.quitSafely();
    }

    /**
     * Camera 0 as Telegram's camera view draws it: the display orientation from the camera's
     * orientation (Android's formula, natural rotation), the preview into a GL external
     * texture drawn with its transform matrix into a window surface on a portrait TextureView
     * buffer (3:4, the preview's aspect turned), which then grows, as the view does when the
     * camera opens. A correct pipeline shows the source's center crop upright (the middle
     * bars cyan, green, magenta at a quarter, half and three quarters across) at the grown
     * size. Then a picture with the JPEG rotation set to the camera's orientation is upright
     * (portrait).
     */
    private void camera1Portrait() throws Exception {
        if (!"source".equals(mExpect)) {
            return;
        }
        HandlerThread glThread = new HandlerThread("GLPortrait");
        glThread.start();
        Handler gl = new Handler(glThread.getLooper());
        PortraitView v = new PortraitView();
        CountDownLatch ready = new CountDownLatch(1);
        gl.post(() -> {
            v.init();
            ready.countDown();
        });
        ready.await(5, TimeUnit.SECONDS);
        if (v.error != null) {
            log("camera1 portrait skipped: " + v.error);
            glThread.quitSafely();
            return;
        }
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(0, info);
        int display = (info.orientation + 360) % 360;
        Camera camera = Camera.open(0);
        Camera.Parameters p = camera.getParameters();
        p.setPreviewSize(320, 240);
        p.setPictureSize(640, 480);
        p.setRotation(info.orientation);
        camera.setParameters(p);
        camera.setDisplayOrientation(display);
        CountDownLatch shown = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        v.camera.setOnFrameAvailableListener(st -> {
            String r = v.draw(st);
            if (r != null && result.compareAndSet(null, r)) {
                shown.countDown();
            }
        }, gl);
        camera.setPreviewTexture(v.camera);
        camera.startPreview();
        boolean got = shown.await(10, TimeUnit.SECONDS);
        CountDownLatch picture = new CountDownLatch(1);
        AtomicReference<String> jpeg = new AtomicReference<>();
        camera.takePicture(null, null, (data, cam) -> {
            Bitmap bm = data != null ? BitmapFactory.decodeByteArray(data, 0, data.length) : null;
            jpeg.set(bm != null ? bm.getWidth() + "x" + bm.getHeight() : "null");
            picture.countDown();
        });
        picture.await(10, TimeUnit.SECONDS);
        camera.stopPreview();
        camera.release();
        CountDownLatch released = new CountDownLatch(1);
        gl.post(() -> {
            v.release();
            released.countDown();
        });
        released.await(5, TimeUnit.SECONDS);
        glThread.quitSafely();
        log("camera1 portrait display=" + display + " shown=" + got + " " + result.get()
                + " jpeg=" + jpeg.get());
    }

    /** A camera texture drawn into a window surface on a TextureView-like SurfaceTexture. */
    private static final class PortraitView {
        String error;
        EGLDisplay display;
        EGLContext context;
        EGLSurface window;
        int program;
        SurfaceTexture camera;
        SurfaceTexture view;
        Surface viewSurface;
        int frames;

        void init() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] version = new int[2];
            EGLConfig[] configs = new EGLConfig[1];
            int[] n = new int[1];
            int[] attrs = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE};
            if (!EGL14.eglInitialize(display, version, 0, version, 1)
                    || !EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0)
                    || n[0] == 0) {
                error = "egl";
                return;
            }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            // The TextureView's buffer while the view is still small.
            view = new SurfaceTexture(false);
            view.setDefaultBufferSize(30, 40);
            viewSurface = new Surface(view);
            window = EGL14.eglCreateWindowSurface(display, configs[0], viewSurface,
                    new int[] {EGL14.EGL_NONE}, 0);
            if (window == null || window == EGL14.EGL_NO_SURFACE
                    || !EGL14.eglMakeCurrent(display, window, window, context)) {
                error = "window surface";
                return;
            }
            int[] tex = new int[1];
            GLES20.glGenTextures(1, tex, 0);
            GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex[0]);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
            program = GLES20.glCreateProgram();
            String[] src = {"attribute vec2 p; uniform mat4 m; varying vec2 t;"
                    + "void main() { t = (m * vec4((p + 1.0) * 0.5, 0.0, 1.0)).xy;"
                    + " gl_Position = vec4(p, 0.0, 1.0); }",
                    "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float; varying vec2 t; uniform samplerExternalOES s;"
                    + "void main() { gl_FragColor = texture2D(s, t); }"};
            for (int i = 0; i < 2; i++) {
                int sh = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER
                        : GLES20.GL_FRAGMENT_SHADER);
                GLES20.glShaderSource(sh, src[i]);
                GLES20.glCompileShader(sh);
                GLES20.glAttachShader(program, sh);
            }
            GLES20.glBindAttribLocation(program, 0, "p");
            GLES20.glLinkProgram(program);
            camera = new SurfaceTexture(tex[0]);
        }

        /**
         * Draws the newest camera frame at the window surface's size and swaps; once the
         * surface has grown, what the top quarter shows. The view grows after the first frame.
         */
        String draw(SurfaceTexture st) {
            st.updateTexImage();
            float[] m = new float[16];
            st.getTransformMatrix(m);
            int[] w = new int[1];
            int[] h = new int[1];
            EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, w, 0);
            EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, h, 0);
            GLES20.glViewport(0, 0, w[0], h[0]);
            GLES20.glUseProgram(program);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, m, 0);
            ByteBuffer quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder());
            quad.asFloatBuffer().put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1});
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            String seen = null;
            if (w[0] == 120 && frames > 1) {
                // GL rows are bottom up: the picture's top quarter is at 3/4 of the height.
                ByteBuffer px = ByteBuffer.allocateDirect(w[0] * 4).order(ByteOrder.nativeOrder());
                GLES20.glReadPixels(0, h[0] * 3 / 4, w[0], 1, GLES20.GL_RGBA,
                        GLES20.GL_UNSIGNED_BYTE, px);
                StringBuilder bars = new StringBuilder();
                for (int q = 1; q <= 3; q++) {
                    int at = q * w[0] / 4 * 4;
                    bars.append(q > 1 ? "," : "").append(color(px.get(at) & 0xff,
                            px.get(at + 1) & 0xff, px.get(at + 2) & 0xff));
                }
                seen = "size=" + w[0] + "x" + h[0] + " bars=" + bars;
            }
            EGL14.eglSwapBuffers(display, window);
            if (frames++ == 0) {
                view.setDefaultBufferSize(120, 160);
            }
            return seen;
        }

        /** A 75% bar's name by its channels. */
        private static String color(int r, int g, int b) {
            String[] names = {"black", "blue", "green", "cyan", "red", "magenta", "yellow",
                    "white"};
            return names[(r > 95 ? 4 : 0) + (g > 95 ? 2 : 0) + (b > 95 ? 1 : 0)];
        }

        void release() {
            camera.release();
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, window);
            viewSurface.release();
            view.release();
            EGL14.eglDestroyContext(display, context);
        }
    }

    /** A {@link GlTarget} made on {@code gl}'s thread; null (logged) when GL is unavailable. */
    private GlTarget glTarget(Handler gl) throws InterruptedException {
        return glTarget(gl, 320, 240);
    }

    private GlTarget glTarget(Handler gl, int w, int h) throws InterruptedException {
        AtomicReference<GlTarget> target = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(1);
        gl.post(() -> {
            target.set(new GlTarget(w, h));
            ready.countDown();
        });
        ready.await(5, TimeUnit.SECONDS);
        GlTarget t = target.get();
        if (t == null || t.error != null) {
            log("gl skipped: " + (t == null ? "no context" : t.error));
            return null;
        }
        return t;
    }

    /** Latches each frame into the texture on {@code gl}; samples the last one counted. */
    private static void sampleFrames(GlTarget t, Handler gl, CountDownLatch frames,
            AtomicReference<String> result) {
        t.texture.setOnFrameAvailableListener(st -> {
            st.updateTexImage();
            if (frames.getCount() == 1) {
                result.set(t.sample(st));
            }
            frames.countDown();
        }, gl);
    }

    private static void release(GlTarget t, Handler gl) throws InterruptedException {
        CountDownLatch released = new CountDownLatch(1);
        gl.post(() -> {
            t.release();
            released.countDown();
        });
        released.await(5, TimeUnit.SECONDS);
    }

    /** A headless GL context with an external texture, a SurfaceTexture on it, and an FBO. */
    private final class GlTarget {
        final int width;
        final int height;
        String error;
        EGLDisplay display;
        EGLContext context;
        EGLSurface pbuffer;
        int oes;
        int program;
        SurfaceTexture texture;
        Surface surface;

        GlTarget(int w, int h) {
            width = w;
            height = h;
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] version = new int[2];
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                error = "eglInitialize";
                return;
            }
            int[] attrs = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1];
            int[] n = new int[1];
            if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0) {
                error = "eglChooseConfig";
                return;
            }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            pbuffer = EGL14.eglCreatePbufferSurface(display, configs[0],
                    new int[] {EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE}, 0);
            if (!EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
                error = "eglMakeCurrent";
                return;
            }
            int[] tex = new int[1];
            GLES20.glGenTextures(1, tex, 0);
            oes = tex[0];
            GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, oes);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
            program = program(
                    "attribute vec2 p; uniform mat4 m; varying vec2 t;"
                    + "void main() { t = (m * vec4((p + 1.0) * 0.5, 0.0, 1.0)).xy;"
                    + " gl_Position = vec4(p, 0.0, 1.0); }",
                    "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float; varying vec2 t; uniform samplerExternalOES s;"
                    + "void main() { gl_FragColor = texture2D(s, t); }");
            texture = new SurfaceTexture(oes);
            texture.setDefaultBufferSize(w, h);
            surface = new Surface(texture);
        }

        private int program(String vs, String fs) {
            int p = GLES20.glCreateProgram();
            for (int i = 0; i < 2; i++) {
                int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER);
                GLES20.glShaderSource(s, i == 0 ? vs : fs);
                GLES20.glCompileShader(s);
                int[] ok = new int[1];
                GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
                if (ok[0] == 0) {
                    error = "shader: " + GLES20.glGetShaderInfoLog(s);
                }
                GLES20.glAttachShader(p, s);
            }
            GLES20.glBindAttribLocation(p, 0, "p");
            GLES20.glLinkProgram(p);
            return p;
        }

        /** Draws the texture full screen and reads pixels back. */
        String sample(SurfaceTexture st) {
            float[] m = new float[16];
            st.getTransformMatrix(m);
            GLES20.glViewport(0, 0, width, height);
            GLES20.glUseProgram(program);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, m, 0);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "s"), 0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, oes);
            ByteBuffer quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder());
            quad.asFloatBuffer().put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1});
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            ByteBuffer px = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
            int err = GLES20.glGetError();
            // GL rows are bottom up: the image's top-left corner is at (2, height - 3).
            int corner = px.get(((height - 3) * width + 2) * 4) & 0xff;
            int center = px.get(((height / 2) * width + width / 2) * 4) & 0xff;
            String flip = "flip=" + (m[5] == -1f && m[13] == 1f);
            String ts = "timestamp=" + (st.getTimestamp() > 0);
            if ("placeholder".equals(mExpect)) {
                return ts + " " + flip + " err=" + err + " corner=" + near(corner, 48)
                        + " center=" + near(center, 95);
            }
            int lo = 255;
            int hi = 0;
            for (int i = 0; i < width * height; i += 97) {
                int g = px.get(i * 4 + 1) & 0xff;
                lo = Math.min(lo, g);
                hi = Math.max(hi, g);
            }
            return ts + " " + flip + " err=" + err + " varied=" + (hi - lo > 64);
        }

        void release() {
            surface.release();
            texture.release();
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, pbuffer);
            EGL14.eglDestroyContext(display, context);
        }
    }

    private static boolean near(int value, int want) {
        return Math.abs(value - want) <= 6;
    }

    /** The old API: parameters, NV21 preview callbacks in our buffers, a JPEG picture. */
    private void camera1() throws Exception {
        Camera camera = Camera.open(0);
        Camera.Parameters p = camera.getParameters();
        boolean has320 = false;
        for (Camera.Size s : p.getSupportedPreviewSizes()) {
            has320 |= s.width == 320 && s.height == 240;
        }
        List<int[]> ranges = p.getSupportedPreviewFpsRange();
        int[] top = ranges.get(ranges.size() - 1);
        p.setPreviewSize(320, 240);
        p.setPreviewFpsRange(top[0], top[1]);
        p.setPictureSize(640, 480);
        camera.setParameters(p);
        String rejected;
        try {
            Camera.Parameters bad = camera.getParameters();
            bad.setPreviewSize(123, 45);
            camera.setParameters(bad);
            rejected = "accepted";
        } catch (RuntimeException e) {
            rejected = "RuntimeException";
        }
        SurfaceTexture preview = new SurfaceTexture(false);
        camera.setPreviewTexture(preview);
        int bytes = 320 * 240 * ImageFormat.getBitsPerPixel(ImageFormat.NV21) / 8;
        camera.addCallbackBuffer(new byte[bytes]);
        camera.addCallbackBuffer(new byte[bytes]);
        CountDownLatch frames = new CountDownLatch(4);
        AtomicReference<String> first = new AtomicReference<>();
        camera.setPreviewCallbackWithBuffer((data, cam) -> {
            if (first.get() == null) {
                int corner = data[2 * 320 + 2] & 0xff;
                first.set("len=" + data.length + " " + ("placeholder".equals(mExpect)
                        ? "corner=" + corner + " vu=" + (data[320 * 240] & 0xff)
                        : "nonzero=" + (corner != 0 || (data[320 * 240] & 0xff) != 0)));
            }
            frames.countDown();
            cam.addCallbackBuffer(data);
        });
        camera.startPreview();
        boolean got = frames.await(10, TimeUnit.SECONDS);
        boolean focused = autoFocus(camera);
        CountDownLatch picture = new CountDownLatch(1);
        AtomicReference<String> jpeg = new AtomicReference<>();
        AtomicInteger shutter = new AtomicInteger();
        camera.takePicture(shutter::incrementAndGet, null, (data, cam) -> {
            Bitmap bm = data != null ? BitmapFactory.decodeByteArray(data, 0, data.length) : null;
            jpeg.set(bm != null ? bm.getWidth() + "x" + bm.getHeight() : "null");
            picture.countDown();
        });
        boolean took = picture.await(10, TimeUnit.SECONDS);
        camera.stopPreview();
        camera.release();
        preview.release();
        log("camera1 has320=" + has320 + " fps=" + top[0] + "-" + top[1] + " format="
                + p.getPreviewFormat() + " focus=" + p.getFocusMode() + " focusModes="
                + p.getSupportedFocusModes() + " autoFocus=" + focused + " badSize=" + rejected
                + " frames=" + got + " " + first.get());
        log("camera1 picture=" + took + " jpeg=" + jpeg.get() + " shutter=" + shutter.get());
    }

    /** Whether {@code Camera.autoFocus} reports success. */
    private static boolean autoFocus(Camera camera) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Boolean> success = new AtomicReference<>(false);
        camera.autoFocus((ok, cam) -> {
            success.set(ok);
            done.countDown();
        });
        return done.await(5, TimeUnit.SECONDS) && success.get();
    }

    /**
     * One webcam behind cameras 0 and 1: the newest open wins, as the camera service evicts
     * an older client. Camera 1 opened while camera 0 streams disconnects camera 0 and then
     * streams the same webcam itself; the old Camera API opening it disconnects camera 1, and
     * camera 0 opened again evicts that one.
     */
    private void eviction(CameraManager manager) throws Exception {
        List<String> first = Collections.synchronizedList(new ArrayList<>());
        List<String> second = Collections.synchronizedList(new ArrayList<>());
        List<String> third = Collections.synchronizedList(new ArrayList<>());
        List<ImageReader> readers = new ArrayList<>();
        CameraDevice back = open(manager, "0", first);
        boolean backFrames = frames(back, readers);
        // Camera 0 still streams.
        CameraDevice front = open(manager, "1", second);
        boolean frontFrames = front != null && frames(front, readers);
        AtomicInteger error = new AtomicInteger();
        CountDownLatch evicted = new CountDownLatch(1);
        Camera old = Camera.open(0);
        old.setErrorCallback((e, cam) -> {
            error.set(e);
            evicted.countDown();
        });
        Thread.sleep(200);
        CameraDevice again = open(manager, "0", third);
        boolean errored = evicted.await(5, TimeUnit.SECONDS);
        old.release();
        if (again != null) {
            again.close();
        }
        // Closing an evicted device does nothing (it was disconnected).
        back.close();
        if (front != null) {
            front.close();
        }
        for (ImageReader r : readers) {
            r.close();
        }
        Thread.sleep(200);
        log("evict first=" + first + " frames=" + backFrames + " second=" + second + " frames="
                + frontFrames + " camera1=" + (errored ? error.get() : "none") + " third="
                + third);
    }

    /**
     * Whether a repeating 320x240 YUV preview of {@code device} gets 3 frames; it goes on
     * into a reader added to {@code readers}.
     */
    private boolean frames(CameraDevice device, List<ImageReader> readers) throws Exception {
        ImageReader reader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 3);
        CountDownLatch frames = new CountDownLatch(3);
        reader.setOnImageAvailableListener(r -> {
            Image image = r.acquireLatestImage();
            if (image != null) {
                image.close();
                frames.countDown();
            }
        }, mHandler);
        List<String> ignored = Collections.synchronizedList(new ArrayList<>());
        CameraCaptureSession session = session(device,
                Collections.singletonList(reader.getSurface()), ignored, false);
        boolean got = false;
        if (session != null) {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(reader.getSurface());
            session.setRepeatingRequest(b.build(), null, mHandler);
            got = frames.await(10, TimeUnit.SECONDS);
        }
        readers.add(reader);
        return got;
    }

    /**
     * {@link #cameraX} at 720p and 1080p (the sizes camera 0 lists) with preview only, preview
     * + analysis, and preview + analysis + stills.
     */
    private void perfMatrix(CameraManager manager) throws Exception {
        StreamConfigurationMap map = manager.getCameraCharacteristics("0")
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        List<Size> sizes = Arrays.asList(map.getOutputSizes(ImageFormat.YUV_420_888));
        for (Size size : new Size[] {new Size(1280, 720), new Size(1920, 1080)}) {
            if (!sizes.contains(size)) {
                log(TAG_PERF, size + " not listed");
                continue;
            }
            log(TAG_PERF, cameraX(manager, size.getWidth(), size.getHeight(), false, false));
            log(TAG_PERF, cameraX(manager, size.getWidth(), size.getHeight(), true, false));
            log(TAG_PERF, cameraX(manager, size.getWidth(), size.getHeight(), true, true));
        }
    }

    /**
     * A CameraX-like session on camera 0 for about three seconds, as {@code w} x {@code h}:
     * a preview into a SurfaceTexture latched on a GL thread (TextureView/PreviewView), with
     * {@code analysis} an ImageAnalysis-like YUV ImageReader of the same size (4 images,
     * latest only, the Y plane read), with {@code still} a JPEG ImageReader (2 images) that a
     * capture() targets twice a second (ImageCapture). The repeating request targets preview
     * and analysis. Reports each output's rate, the still latency (capture() to image) and
     * the process CPU per preview frame.
     */
    private String cameraX(CameraManager manager, int w, int h, boolean analysis,
            boolean still) throws Exception {
        String name = w + "x" + h + " " + (analysis ? still ? "preview+analysis+still"
                : "preview+analysis" : "preview");
        HandlerThread glThread = new HandlerThread("GL");
        glThread.start();
        Handler gl = new Handler(glThread.getLooper());
        GlTarget t = glTarget(gl, w, h);
        SurfaceTexture texture;
        Surface preview;
        if (t != null) {
            texture = t.texture;
            preview = t.surface;
        } else {
            texture = new SurfaceTexture(false);
            texture.setDefaultBufferSize(w, h);
            preview = new Surface(texture);
        }
        AtomicInteger previewFrames = new AtomicInteger();
        texture.setOnFrameAvailableListener(st -> {
            st.updateTexImage();
            previewFrames.incrementAndGet();
        }, gl);
        List<Surface> outputs = new ArrayList<>();
        outputs.add(preview);
        AtomicInteger analyzed = new AtomicInteger();
        ImageReader yuv = null;
        HandlerThread analyzer = new HandlerThread("Analyzer");
        if (analysis) {
            analyzer.start();
            yuv = ImageReader.newInstance(w, h, ImageFormat.YUV_420_888, 4);
            yuv.setOnImageAvailableListener(r -> {
                Image i = r.acquireLatestImage();
                if (i == null) {
                    return;
                }
                ByteBuffer y = i.getPlanes()[0].getBuffer();
                int sum = 0;
                for (int k = 0; k < y.remaining(); k += 4096) {
                    sum += y.get(k);
                }
                if (sum != Integer.MIN_VALUE) {
                    analyzed.incrementAndGet();
                }
                i.close();
            }, new Handler(analyzer.getLooper()));
            outputs.add(yuv.getSurface());
        }
        ImageReader jpeg = null;
        AtomicInteger stills = new AtomicInteger();
        AtomicLong stillNanos = new AtomicLong();
        AtomicLong asked = new AtomicLong();
        if (still) {
            jpeg = ImageReader.newInstance(w, h, ImageFormat.JPEG, 2);
            jpeg.setOnImageAvailableListener(r -> {
                Image i = r.acquireNextImage();
                if (i == null) {
                    return;
                }
                stillNanos.addAndGet(System.nanoTime() - asked.get());
                stills.incrementAndGet();
                i.close();
            }, mHandler);
            outputs.add(jpeg.getSurface());
        }
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CameraDevice device = open(manager, events);
        CameraCaptureSession session = session(device, outputs, events, true);
        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(preview);
        if (yuv != null) {
            b.addTarget(yuv.getSurface());
        }
        b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new android.util.Range<>(30, 30));
        session.setRepeatingRequest(b.build(), null, null);
        Thread.sleep(700);
        long cpu0 = cpuNanos();
        long t0 = System.nanoTime();
        int p0 = previewFrames.get();
        int a0 = analyzed.get();
        int issued = 0;
        for (int k = 0; k < 6; k++) {
            // One still at a time, as ImageCapture takes them.
            if (jpeg != null && stills.get() == issued) {
                issued++;
                CaptureRequest.Builder c =
                        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                c.addTarget(jpeg.getSurface());
                asked.set(System.nanoTime());
                session.capture(c.build(), null, null);
            }
            Thread.sleep(500);
        }
        long wall = System.nanoTime() - t0;
        int shown = previewFrames.get() - p0;
        int seen = analyzed.get() - a0;
        long cpu = cpuNanos() - cpu0;
        session.close();
        device.close();
        if (yuv != null) {
            yuv.close();
        }
        if (jpeg != null) {
            jpeg.close();
        }
        if (t != null) {
            release(t, gl);
        } else {
            preview.release();
            texture.release();
        }
        glThread.quitSafely();
        analyzer.quitSafely();
        StringBuilder out = new StringBuilder(name);
        out.append(String.format(" preview=%.1ffps", shown * 1e9 / wall));
        if (analysis) {
            out.append(String.format(" analysis=%.1ffps", seen * 1e9 / wall));
        }
        if (still) {
            out.append(String.format(" stills=%d still=%.1fms", stills.get(),
                    stillNanos.get() / 1e6 / Math.max(1, stills.get())));
        }
        out.append(String.format(" cpu/frame=%.2fms", cpu / 1e6 / Math.max(1, shown)));
        return out.toString();
    }

    /**
     * A 1280x720 preview into a SurfaceView next to a YUV analysis reader of the same size,
     * the view shown, then scrolled out of view: its surface stays alive, but the compositor
     * no longer shows it nor sends it frame callbacks. The analysis must keep (70% of) its
     * rate: a preview nobody sees never holds the camera back.
     */
    private void hiddenPreview(CameraManager manager) throws Exception {
        AtomicReference<FrameLayout> root = new AtomicReference<>();
        AtomicReference<SurfaceView> view = new AtomicReference<>();
        runOnUiThread(() -> {
            FrameLayout r = new FrameLayout(this);
            SurfaceView v = new SurfaceView(this);
            r.addView(v, new FrameLayout.LayoutParams(320, 180));
            setContentView(r);
            view.set(v);
            root.set(r);
        });
        long t0 = SystemClock.uptimeMillis();
        while ((view.get() == null || !view.get().getHolder().getSurface().isValid())
                && SystemClock.uptimeMillis() - t0 < 5000) {
            SystemClock.sleep(20);
        }
        Surface preview = view.get().getHolder().getSurface();
        HandlerThread analyzer = new HandlerThread("Analyzer");
        analyzer.start();
        ImageReader yuv = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 4);
        AtomicInteger analyzed = new AtomicInteger();
        yuv.setOnImageAvailableListener(r -> {
            Image i = r.acquireLatestImage();
            if (i != null) {
                analyzed.incrementAndGet();
                i.close();
            }
        }, new Handler(analyzer.getLooper()));
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CameraDevice device = open(manager, events);
        CameraCaptureSession session = session(device, Arrays.asList(preview, yuv.getSurface()),
                events, true);
        CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(preview);
        b.addTarget(yuv.getSurface());
        b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new android.util.Range<>(30, 30));
        session.setRepeatingRequest(b.build(), null, null);
        Thread.sleep(700);
        double shown = rate(analyzed);
        runOnUiThread(() -> root.get().scrollTo(0, 10_000));
        Thread.sleep(500); // the next frame places the surface out of view
        double hidden = rate(analyzed);
        boolean valid = preview.isValid();
        session.close();
        device.close();
        yuv.close();
        analyzer.quitSafely();
        log(TAG_PERF, String.format("hidden preview: analysis shown=%.1ffps hidden=%.1ffps",
                shown, hidden));
        log("hidden valid=" + valid + " fullRate=" + (hidden >= shown * 0.7));
    }

    /**
     * A 640x480 preview shown center-cropped in two 600x600 px boxes on black, as selfie
     * screens do (tests/framework/camera.sh checks the pixels). Camera 0 is turned 90 degrees,
     * so a SurfaceView shows the frames upright: portrait content in the 640x480 buffer, which
     * apps stretch back to portrait. Box A at (100,200) as CameraX's PreviewView (PERFORMANCE
     * mode) does it: a SurfaceView sized to the camera resolution in pixels, then scaled and
     * moved (pivot 0,0) to the upright 480x640 picture filling the box (600x800, 100 px cut at
     * the top and bottom). Box B at (100,900) as Persona's Camera2PreviewView: a SurfaceView
     * laid out larger than its parent (600x800 at y -100). Both previews fill their whole box.
     * Logs {@code selfie shown} once frames flow, and keeps the preview up until a key comes
     * (the test presses one after its pixel checks, however long they took) or 60 seconds pass.
     */
    private void selfiePreview(CameraManager manager) throws Exception {
        final int w = 640, h = 480, box = 600;
        // The upright picture is h x w; it fills the box.
        final float scale = Math.max((float) box / h, (float) box / w);
        AtomicReference<SurfaceView> scaled = new AtomicReference<>();
        AtomicReference<SurfaceView> cropped = new AtomicReference<>();
        runOnUiThread(() -> {
            FrameLayout root = new FrameLayout(this);
            root.setBackgroundColor(Color.BLACK);
            FrameLayout a = new FrameLayout(this);
            SurfaceView sa = new SurfaceView(this);
            sa.getHolder().setFixedSize(w, h);
            a.addView(sa, new FrameLayout.LayoutParams(w, h));
            sa.setPivotX(0);
            sa.setPivotY(0);
            sa.setScaleX(h * scale / w);
            sa.setScaleY(w * scale / h);
            sa.setTranslationX((box - h * scale) / 2);
            sa.setTranslationY((box - w * scale) / 2);
            FrameLayout.LayoutParams la = new FrameLayout.LayoutParams(box, box);
            la.leftMargin = 100;
            la.topMargin = 200;
            root.addView(a, la);
            final SurfaceView sb = new SurfaceView(this);
            sb.getHolder().setFixedSize(w, h);
            ViewGroup b = new ViewGroup(this) {
                @Override
                protected void onLayout(boolean changed, int l, int t, int r, int bottom) {
                    int cw = (int) Math.ceil(h * scale), ch = (int) Math.ceil(w * scale);
                    int dx = -(cw - (r - l)) / 2, dy = -(ch - (bottom - t)) / 2;
                    sb.layout(dx, dy, dx + cw, dy + ch);
                }
            };
            b.addView(sb);
            FrameLayout.LayoutParams lb = new FrameLayout.LayoutParams(box, box);
            lb.leftMargin = 100;
            lb.topMargin = 900;
            root.addView(b, lb);
            setContentView(root);
            scaled.set(sa);
            cropped.set(sb);
        });
        long t0 = SystemClock.uptimeMillis();
        while ((scaled.get() == null || !scaled.get().getHolder().getSurface().isValid()
                || !cropped.get().getHolder().getSurface().isValid())
                && SystemClock.uptimeMillis() - t0 < 5000) {
            SystemClock.sleep(20);
        }
        List<Surface> outputs = Arrays.asList(scaled.get().getHolder().getSurface(),
                cropped.get().getHolder().getSurface());
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CameraDevice device = open(manager, events);
        CameraCaptureSession session = session(device, outputs, events, true);
        CaptureRequest.Builder req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        for (Surface s : outputs) {
            req.addTarget(s);
        }
        session.setRepeatingRequest(req.build(), null, null);
        Thread.sleep(500);
        log("selfie shown");
        if (!mKey.await(60, TimeUnit.SECONDS)) {
            log("selfie no key");
        }
        session.close();
        device.close();
    }

    /** How fast {@code counter} counts over two seconds, per second. */
    private static double rate(AtomicInteger counter) throws InterruptedException {
        long t0 = System.nanoTime();
        int c0 = counter.get();
        Thread.sleep(2000);
        return (counter.get() - c0) * 1e9 / (System.nanoTime() - t0);
    }

    /** This process's CPU time (user + system), from /proc. */
    private static long cpuNanos() {
        try {
            String stat = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("/proc/self/stat")));
            String[] f = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
            return (Long.parseLong(f[11]) + Long.parseLong(f[12])) * 10_000_000L;
        } catch (Exception e) {
            return 0;
        }
    }
}
