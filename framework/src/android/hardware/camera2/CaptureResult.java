/*
 * Copyright (C) 2012 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/hardware/camera2/CaptureResult.java @ android-15.0.0_r36
// (the keys and their names; the rest is Droiduin's)
package android.hardware.camera2;

/**
 * What one capture did: the request's settings, as a fixed-function camera applies them,
 * plus the frame's own values (timestamp, frame duration, the 3A states of a camera without
 * focus control).
 */
public class CaptureResult extends CameraMetadata<CaptureResult.Key<?>> {
    public static final Key<Boolean> BLACK_LEVEL_LOCK =
            new Key<>("android.blackLevel.lock");
    public static final Key<Integer> COLOR_CORRECTION_ABERRATION_MODE =
            new Key<>("android.colorCorrection.aberrationMode");
    public static final Key<Integer> COLOR_CORRECTION_COLOR_TEMPERATURE =
            new Key<>("android.colorCorrection.colorTemperature");
    public static final Key<Integer> COLOR_CORRECTION_COLOR_TINT =
            new Key<>("android.colorCorrection.colorTint");
    public static final Key<android.hardware.camera2.params.RggbChannelVector> COLOR_CORRECTION_GAINS =
            new Key<>("android.colorCorrection.gains");
    public static final Key<Integer> COLOR_CORRECTION_MODE =
            new Key<>("android.colorCorrection.mode");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> COLOR_CORRECTION_TRANSFORM =
            new Key<>("android.colorCorrection.transform");
    public static final Key<Integer> CONTROL_AE_ANTIBANDING_MODE =
            new Key<>("android.control.aeAntibandingMode");
    public static final Key<Integer> CONTROL_AE_EXPOSURE_COMPENSATION =
            new Key<>("android.control.aeExposureCompensation");
    public static final Key<Boolean> CONTROL_AE_LOCK =
            new Key<>("android.control.aeLock");
    public static final Key<Integer> CONTROL_AE_MODE =
            new Key<>("android.control.aeMode");
    public static final Key<Integer> CONTROL_AE_PRECAPTURE_TRIGGER =
            new Key<>("android.control.aePrecaptureTrigger");
    public static final Key<Integer> CONTROL_AE_PRIORITY_MODE =
            new Key<>("android.control.aePriorityMode");
    public static final Key<android.hardware.camera2.params.MeteringRectangle[]> CONTROL_AE_REGIONS =
            new Key<>("android.control.aeRegions");
    public static final Key<Integer> CONTROL_AE_STATE =
            new Key<>("android.control.aeState");
    public static final Key<android.util.Range<Integer>> CONTROL_AE_TARGET_FPS_RANGE =
            new Key<>("android.control.aeTargetFpsRange");
    public static final Key<Integer> CONTROL_AF_MODE =
            new Key<>("android.control.afMode");
    public static final Key<android.hardware.camera2.params.MeteringRectangle[]> CONTROL_AF_REGIONS =
            new Key<>("android.control.afRegions");
    public static final Key<Integer> CONTROL_AF_SCENE_CHANGE =
            new Key<>("android.control.afSceneChange");
    public static final Key<Integer> CONTROL_AF_STATE =
            new Key<>("android.control.afState");
    public static final Key<Integer> CONTROL_AF_TRIGGER =
            new Key<>("android.control.afTrigger");
    public static final Key<Integer> CONTROL_AUTOFRAMING =
            new Key<>("android.control.autoframing");
    public static final Key<Integer> CONTROL_AUTOFRAMING_STATE =
            new Key<>("android.control.autoframingState");
    public static final Key<Boolean> CONTROL_AWB_LOCK =
            new Key<>("android.control.awbLock");
    public static final Key<Integer> CONTROL_AWB_MODE =
            new Key<>("android.control.awbMode");
    public static final Key<android.hardware.camera2.params.MeteringRectangle[]> CONTROL_AWB_REGIONS =
            new Key<>("android.control.awbRegions");
    public static final Key<Integer> CONTROL_AWB_STATE =
            new Key<>("android.control.awbState");
    public static final Key<Integer> CONTROL_CAPTURE_INTENT =
            new Key<>("android.control.captureIntent");
    public static final Key<Integer> CONTROL_EFFECT_MODE =
            new Key<>("android.control.effectMode");
    public static final Key<Boolean> CONTROL_ENABLE_ZSL =
            new Key<>("android.control.enableZsl");
    public static final Key<Integer> CONTROL_EXTENDED_SCENE_MODE =
            new Key<>("android.control.extendedSceneMode");
    public static final Key<Integer> CONTROL_LOW_LIGHT_BOOST_STATE =
            new Key<>("android.control.lowLightBoostState");
    public static final Key<Integer> CONTROL_MODE =
            new Key<>("android.control.mode");
    public static final Key<Integer> CONTROL_POST_RAW_SENSITIVITY_BOOST =
            new Key<>("android.control.postRawSensitivityBoost");
    public static final Key<Integer> CONTROL_SCENE_MODE =
            new Key<>("android.control.sceneMode");
    public static final Key<Integer> CONTROL_SETTINGS_OVERRIDE =
            new Key<>("android.control.settingsOverride");
    public static final Key<Integer> CONTROL_VIDEO_STABILIZATION_MODE =
            new Key<>("android.control.videoStabilizationMode");
    public static final Key<Integer> CONTROL_ZOOM_METHOD =
            new Key<>("android.control.zoomMethod");
    public static final Key<Float> CONTROL_ZOOM_RATIO =
            new Key<>("android.control.zoomRatio");
    public static final Key<Integer> DISTORTION_CORRECTION_MODE =
            new Key<>("android.distortionCorrection.mode");
    public static final Key<Integer> EDGE_MODE =
            new Key<>("android.edge.mode");
    public static final Key<Integer> EXTENSION_CURRENT_TYPE =
            new Key<>("android.extension.currentType");
    public static final Key<Integer> EXTENSION_NIGHT_MODE_INDICATOR =
            new Key<>("android.extension.nightModeIndicator");
    public static final Key<Integer> EXTENSION_STRENGTH =
            new Key<>("android.extension.strength");
    public static final Key<Integer> FLASH_MODE =
            new Key<>("android.flash.mode");
    public static final Key<Integer> FLASH_STATE =
            new Key<>("android.flash.state");
    public static final Key<Integer> FLASH_STRENGTH_LEVEL =
            new Key<>("android.flash.strengthLevel");
    public static final Key<Integer> HOT_PIXEL_MODE =
            new Key<>("android.hotPixel.mode");
    public static final Key<android.location.Location> JPEG_GPS_LOCATION =
            new Key<>("android.jpeg.gpsLocation");
    public static final Key<Integer> JPEG_ORIENTATION =
            new Key<>("android.jpeg.orientation");
    public static final Key<Byte> JPEG_QUALITY =
            new Key<>("android.jpeg.quality");
    public static final Key<Byte> JPEG_THUMBNAIL_QUALITY =
            new Key<>("android.jpeg.thumbnailQuality");
    public static final Key<android.util.Size> JPEG_THUMBNAIL_SIZE =
            new Key<>("android.jpeg.thumbnailSize");
    public static final Key<Float> LENS_APERTURE =
            new Key<>("android.lens.aperture");
    public static final Key<float[]> LENS_DISTORTION =
            new Key<>("android.lens.distortion");
    public static final Key<Float> LENS_FILTER_DENSITY =
            new Key<>("android.lens.filterDensity");
    public static final Key<Float> LENS_FOCAL_LENGTH =
            new Key<>("android.lens.focalLength");
    public static final Key<Float> LENS_FOCUS_DISTANCE =
            new Key<>("android.lens.focusDistance");
    public static final Key<android.util.Pair<Float, Float>> LENS_FOCUS_RANGE =
            new Key<>("android.lens.focusRange");
    public static final Key<float[]> LENS_INTRINSIC_CALIBRATION =
            new Key<>("android.lens.intrinsicCalibration");
    public static final Key<Integer> LENS_OPTICAL_STABILIZATION_MODE =
            new Key<>("android.lens.opticalStabilizationMode");
    @Deprecated
    public static final Key<float[]> LENS_RADIAL_DISTORTION =
            new Key<>("android.lens.radialDistortion");
    public static final Key<float[]> LENS_POSE_ROTATION =
            new Key<>("android.lens.poseRotation");
    public static final Key<float[]> LENS_POSE_TRANSLATION =
            new Key<>("android.lens.poseTranslation");
    public static final Key<Integer> LENS_STATE =
            new Key<>("android.lens.state");
    public static final Key<String> LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID =
            new Key<>("android.logicalMultiCamera.activePhysicalId");
    public static final Key<android.graphics.Rect> LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_SENSOR_CROP_REGION =
            new Key<>("android.logicalMultiCamera.activePhysicalSensorCropRegion");
    public static final Key<Integer> NOISE_REDUCTION_MODE =
            new Key<>("android.noiseReduction.mode");
    public static final Key<Float> REPROCESS_EFFECTIVE_EXPOSURE_FACTOR =
            new Key<>("android.reprocess.effectiveExposureFactor");
    public static final Key<Byte> REQUEST_PIPELINE_DEPTH =
            new Key<>("android.request.pipelineDepth");
    public static final Key<android.graphics.Rect> SCALER_CROP_REGION =
            new Key<>("android.scaler.cropRegion");
    public static final Key<android.graphics.Rect> SCALER_RAW_CROP_REGION =
            new Key<>("android.scaler.rawCropRegion");
    public static final Key<Integer> SCALER_ROTATE_AND_CROP =
            new Key<>("android.scaler.rotateAndCrop");
    public static final Key<float[]> SENSOR_DYNAMIC_BLACK_LEVEL =
            new Key<>("android.sensor.dynamicBlackLevel");
    public static final Key<Integer> SENSOR_DYNAMIC_WHITE_LEVEL =
            new Key<>("android.sensor.dynamicWhiteLevel");
    public static final Key<Long> SENSOR_EXPOSURE_TIME =
            new Key<>("android.sensor.exposureTime");
    public static final Key<Long> SENSOR_FRAME_DURATION =
            new Key<>("android.sensor.frameDuration");
    public static final Key<Float> SENSOR_GREEN_SPLIT =
            new Key<>("android.sensor.greenSplit");
    public static final Key<android.util.Rational[]> SENSOR_NEUTRAL_COLOR_POINT =
            new Key<>("android.sensor.neutralColorPoint");
    public static final Key<android.util.Pair<Double, Double>[]> SENSOR_NOISE_PROFILE =
            new Key<>("android.sensor.noiseProfile");
    public static final Key<Integer> SENSOR_PIXEL_MODE =
            new Key<>("android.sensor.pixelMode");
    public static final Key<Boolean> SENSOR_RAW_BINNING_FACTOR_USED =
            new Key<>("android.sensor.rawBinningFactorUsed");
    public static final Key<Long> SENSOR_ROLLING_SHUTTER_SKEW =
            new Key<>("android.sensor.rollingShutterSkew");
    public static final Key<Integer> SENSOR_SENSITIVITY =
            new Key<>("android.sensor.sensitivity");
    public static final Key<int[]> SENSOR_TEST_PATTERN_DATA =
            new Key<>("android.sensor.testPatternData");
    public static final Key<Integer> SENSOR_TEST_PATTERN_MODE =
            new Key<>("android.sensor.testPatternMode");
    public static final Key<Long> SENSOR_TIMESTAMP =
            new Key<>("android.sensor.timestamp");
    public static final Key<Integer> SHADING_MODE =
            new Key<>("android.shading.mode");
    public static final Key<android.hardware.camera2.params.Face[]> STATISTICS_FACES =
            new Key<>("android.statistics.faces");
    public static final Key<Integer> STATISTICS_FACE_DETECT_MODE =
            new Key<>("android.statistics.faceDetectMode");
    public static final Key<android.graphics.Point[]> STATISTICS_HOT_PIXEL_MAP =
            new Key<>("android.statistics.hotPixelMap");
    public static final Key<Boolean> STATISTICS_HOT_PIXEL_MAP_MODE =
            new Key<>("android.statistics.hotPixelMapMode");
    public static final Key<android.hardware.camera2.params.LensIntrinsicsSample[]> STATISTICS_LENS_INTRINSICS_SAMPLES =
            new Key<>("android.statistics.lensIntrinsicsSamples");
    public static final Key<android.hardware.camera2.params.LensShadingMap> STATISTICS_LENS_SHADING_CORRECTION_MAP =
            new Key<>("android.statistics.lensShadingCorrectionMap");
    public static final Key<Integer> STATISTICS_LENS_SHADING_MAP_MODE =
            new Key<>("android.statistics.lensShadingMapMode");
    public static final Key<Integer> STATISTICS_OIS_DATA_MODE =
            new Key<>("android.statistics.oisDataMode");
    public static final Key<android.hardware.camera2.params.OisSample[]> STATISTICS_OIS_SAMPLES =
            new Key<>("android.statistics.oisSamples");
    public static final Key<Integer> STATISTICS_SCENE_FLICKER =
            new Key<>("android.statistics.sceneFlicker");
    public static final Key<android.hardware.camera2.params.TonemapCurve> TONEMAP_CURVE =
            new Key<>("android.tonemap.curve");
    public static final Key<Float> TONEMAP_GAMMA =
            new Key<>("android.tonemap.gamma");
    public static final Key<Integer> TONEMAP_MODE =
            new Key<>("android.tonemap.mode");
    public static final Key<Integer> TONEMAP_PRESET_CURVE =
            new Key<>("android.tonemap.presetCurve");


    /** The frame's own keys, then any request key echoed. */
    private static final Key<?>[] FRAME_KEYS = {SENSOR_TIMESTAMP, SENSOR_FRAME_DURATION,
            SENSOR_EXPOSURE_TIME, CONTROL_AE_STATE, CONTROL_AF_STATE, CONTROL_AWB_STATE,
            LENS_STATE, FLASH_STATE, REQUEST_PIPELINE_DEPTH, SCALER_CROP_REGION};

    /** What {@link CameraCharacteristics#getAvailableCaptureResultKeys} lists. */
    static final java.util.List<Key<?>> REPORTED;
    static {
        java.util.ArrayList<Key<?>> keys = new java.util.ArrayList<>(
                java.util.Arrays.asList(FRAME_KEYS));
        for (CaptureRequest.Key<?> k : CaptureRequest.HONORED) {
            keys.add(new Key<>(k.getName()));
        }
        REPORTED = java.util.Collections.unmodifiableList(keys);
    }

    private final String mCameraId;
    private final CaptureRequest mRequest;
    private final int mSequenceId;
    private final long mFrameNumber;
    private final long mTimestamp;
    private final long mFrameDuration;
    private final android.graphics.Rect mCrop;
    private final int mAfState;

    CaptureResult(String cameraId, CaptureRequest request, int sequenceId, long frameNumber,
            long timestamp, long frameDuration, android.graphics.Rect crop, int afState) {
        mAfState = afState;
        mCameraId = cameraId;
        mRequest = request;
        mSequenceId = sequenceId;
        mFrameNumber = frameNumber;
        mTimestamp = timestamp;
        mFrameDuration = frameDuration;
        mCrop = crop;
    }

    @SuppressWarnings("unchecked")
    public <T> T get(CaptureResult.Key<T> key) {
        Object v;
        switch (key.getName()) {
            case "android.sensor.timestamp":
                v = mTimestamp;
                break;
            case "android.sensor.frameDuration":
            case "android.sensor.exposureTime":
                v = mFrameDuration;
                break;
            case "android.control.aeState":
            case "android.control.awbState":
                v = CONTROL_AE_STATE_CONVERGED;
                break;
            case "android.control.afState":
                v = mAfState;
                break;
            case "android.lens.state":
                v = LENS_STATE_STATIONARY;
                break;
            case "android.flash.state":
                v = FLASH_STATE_UNAVAILABLE;
                break;
            case "android.request.pipelineDepth":
                v = (byte) 1;
                break;
            case "android.scaler.cropRegion":
                v = new android.graphics.Rect(mCrop);
                break;
            default:
                v = mRequest.mValues.get(new CaptureRequest.Key<>(key.getName()));
        }
        return (T) v;
    }

    @Override
    java.util.List<Key<?>> keys() {
        java.util.ArrayList<Key<?>> keys = new java.util.ArrayList<>(
                java.util.Arrays.asList(FRAME_KEYS));
        for (CaptureRequest.Key<?> k : mRequest.mValues.keySet()) {
            Key<?> r = new Key<>(k.getName());
            if (!keys.contains(r)) {
                keys.add(r);
            }
        }
        return keys;
    }

    public String getCameraId() {
        return mCameraId;
    }

    public long getFrameNumber() {
        return mFrameNumber;
    }

    public CaptureRequest getRequest() {
        return mRequest;
    }

    public int getSequenceId() {
        return mSequenceId;
    }

    /** A key: equal to any key of the same name. */
    public static final class Key<T> {
        private final String mName;

        public Key(String name, Class<T> type) {
            this(java.util.Objects.requireNonNull(name, "name"));
            java.util.Objects.requireNonNull(type, "type");
        }

        Key(String name) {
            mName = name;
        }

        public String getName() {
            return mName;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && ((Key<?>) o).mName.equals(mName);
        }

        @Override
        public int hashCode() {
            return mName.hashCode();
        }

        @Override
        public String toString() {
            return "CaptureResult.Key(" + mName + ")";
        }
    }
}
