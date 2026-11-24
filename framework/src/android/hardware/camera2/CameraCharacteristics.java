/*
 * Copyright (C) 2013 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/hardware/camera2/CameraCharacteristics.java @ android-15.0.0_r36
// (the keys and their names; the rest is Droiduin's)
package android.hardware.camera2;

/**
 * What a camera is and can do: a fixed set of values per camera ({@link CameraManager} fills
 * them in from what the PC's camera offers).
 */
public final class CameraCharacteristics extends CameraMetadata<CameraCharacteristics.Key<?>> {
    public static final Key<int[]> AUTOMOTIVE_LENS_FACING =
            new Key<>("android.automotive.lens.facing");
    public static final Key<Integer> AUTOMOTIVE_LOCATION =
            new Key<>("android.automotive.location");
    public static final Key<int[]> COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES =
            new Key<>("android.colorCorrection.availableAberrationModes");
    public static final Key<int[]> COLOR_CORRECTION_AVAILABLE_MODES =
            new Key<>("android.colorCorrection.availableModes");
    public static final Key<android.util.Range<Integer>> COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE =
            new Key<>("android.colorCorrection.colorTemperatureRange");
    public static final Key<int[]> CONTROL_AE_AVAILABLE_ANTIBANDING_MODES =
            new Key<>("android.control.aeAvailableAntibandingModes");
    public static final Key<int[]> CONTROL_AE_AVAILABLE_MODES =
            new Key<>("android.control.aeAvailableModes");
    public static final Key<int[]> CONTROL_AE_AVAILABLE_PRIORITY_MODES =
            new Key<>("android.control.aeAvailablePriorityModes");
    public static final Key<android.util.Range<Integer>[]> CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES =
            new Key<>("android.control.aeAvailableTargetFpsRanges");
    public static final Key<android.util.Range<Integer>> CONTROL_AE_COMPENSATION_RANGE =
            new Key<>("android.control.aeCompensationRange");
    public static final Key<android.util.Rational> CONTROL_AE_COMPENSATION_STEP =
            new Key<>("android.control.aeCompensationStep");
    public static final Key<Boolean> CONTROL_AE_LOCK_AVAILABLE =
            new Key<>("android.control.aeLockAvailable");
    public static final Key<int[]> CONTROL_AF_AVAILABLE_MODES =
            new Key<>("android.control.afAvailableModes");
    public static final Key<Boolean> CONTROL_AUTOFRAMING_AVAILABLE =
            new Key<>("android.control.autoframingAvailable");
    public static final Key<int[]> CONTROL_AVAILABLE_EFFECTS =
            new Key<>("android.control.availableEffects");
    public static final Key<android.hardware.camera2.params.Capability[]> CONTROL_AVAILABLE_EXTENDED_SCENE_MODE_CAPABILITIES =
            new Key<>("android.control.availableExtendedSceneModeCapabilities");
    public static final Key<int[]> CONTROL_AVAILABLE_MODES =
            new Key<>("android.control.availableModes");
    public static final Key<int[]> CONTROL_AVAILABLE_SCENE_MODES =
            new Key<>("android.control.availableSceneModes");
    public static final Key<int[]> CONTROL_AVAILABLE_SETTINGS_OVERRIDES =
            new Key<>("android.control.availableSettingsOverrides");
    public static final Key<int[]> CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES =
            new Key<>("android.control.availableVideoStabilizationModes");
    public static final Key<int[]> CONTROL_AWB_AVAILABLE_MODES =
            new Key<>("android.control.awbAvailableModes");
    public static final Key<Boolean> CONTROL_AWB_LOCK_AVAILABLE =
            new Key<>("android.control.awbLockAvailable");
    public static final Key<android.util.Range<Float>> CONTROL_LOW_LIGHT_BOOST_INFO_LUMINANCE_RANGE =
            new Key<>("android.control.lowLightBoostInfoLuminanceRange");
    public static final Key<Integer> CONTROL_MAX_REGIONS_AE =
            new Key<>("android.control.maxRegionsAe");
    public static final Key<Integer> CONTROL_MAX_REGIONS_AF =
            new Key<>("android.control.maxRegionsAf");
    public static final Key<Integer> CONTROL_MAX_REGIONS_AWB =
            new Key<>("android.control.maxRegionsAwb");
    public static final Key<android.util.Range<Integer>> CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE =
            new Key<>("android.control.postRawSensitivityBoostRange");
    public static final Key<android.util.Range<Float>> CONTROL_ZOOM_RATIO_RANGE =
            new Key<>("android.control.zoomRatioRange");
    public static final Key<Boolean> DEPTH_DEPTH_IS_EXCLUSIVE =
            new Key<>("android.depth.depthIsExclusive");
    public static final Key<int[]> DISTORTION_CORRECTION_AVAILABLE_MODES =
            new Key<>("android.distortionCorrection.availableModes");
    public static final Key<int[]> EDGE_AVAILABLE_EDGE_MODES =
            new Key<>("android.edge.availableEdgeModes");
    public static final Key<Boolean> FLASH_INFO_AVAILABLE =
            new Key<>("android.flash.info.available");
    public static final Key<Integer> FLASH_INFO_STRENGTH_DEFAULT_LEVEL =
            new Key<>("android.flash.info.strengthDefaultLevel");
    public static final Key<Integer> FLASH_INFO_STRENGTH_MAXIMUM_LEVEL =
            new Key<>("android.flash.info.strengthMaximumLevel");
    public static final Key<Integer> FLASH_SINGLE_STRENGTH_DEFAULT_LEVEL =
            new Key<>("android.flash.singleStrengthDefaultLevel");
    public static final Key<Integer> FLASH_SINGLE_STRENGTH_MAX_LEVEL =
            new Key<>("android.flash.singleStrengthMaxLevel");
    public static final Key<Integer> FLASH_TORCH_STRENGTH_DEFAULT_LEVEL =
            new Key<>("android.flash.torchStrengthDefaultLevel");
    public static final Key<Integer> FLASH_TORCH_STRENGTH_MAX_LEVEL =
            new Key<>("android.flash.torchStrengthMaxLevel");
    public static final Key<int[]> HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES =
            new Key<>("android.hotPixel.availableHotPixelModes");
    public static final Key<android.hardware.camera2.params.DeviceStateSensorOrientationMap> INFO_DEVICE_STATE_SENSOR_ORIENTATION_MAP =
            new Key<>("android.info.deviceStateSensorOrientationMap");
    public static final Key<Integer> INFO_SESSION_CONFIGURATION_QUERY_VERSION =
            new Key<>("android.info.sessionConfigurationQueryVersion");
    public static final Key<Integer> INFO_SUPPORTED_HARDWARE_LEVEL =
            new Key<>("android.info.supportedHardwareLevel");
    public static final Key<String> INFO_VERSION =
            new Key<>("android.info.version");
    public static final Key<android.util.Size[]> JPEG_AVAILABLE_THUMBNAIL_SIZES =
            new Key<>("android.jpeg.availableThumbnailSizes");
    public static final Key<float[]> LENS_DISTORTION =
            new Key<>("android.lens.distortion");
    public static final Key<float[]> LENS_DISTORTION_MAXIMUM_RESOLUTION =
            new Key<>("android.lens.distortionMaximumResolution");
    public static final Key<Integer> LENS_FACING =
            new Key<>("android.lens.facing");
    public static final Key<float[]> LENS_INFO_AVAILABLE_APERTURES =
            new Key<>("android.lens.info.availableApertures");
    public static final Key<float[]> LENS_INFO_AVAILABLE_FILTER_DENSITIES =
            new Key<>("android.lens.info.availableFilterDensities");
    public static final Key<float[]> LENS_INFO_AVAILABLE_FOCAL_LENGTHS =
            new Key<>("android.lens.info.availableFocalLengths");
    public static final Key<int[]> LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION =
            new Key<>("android.lens.info.availableOpticalStabilization");
    public static final Key<Integer> LENS_INFO_FOCUS_DISTANCE_CALIBRATION =
            new Key<>("android.lens.info.focusDistanceCalibration");
    public static final Key<Float> LENS_INFO_HYPERFOCAL_DISTANCE =
            new Key<>("android.lens.info.hyperfocalDistance");
    public static final Key<Float> LENS_INFO_MINIMUM_FOCUS_DISTANCE =
            new Key<>("android.lens.info.minimumFocusDistance");
    public static final Key<float[]> LENS_INTRINSIC_CALIBRATION =
            new Key<>("android.lens.intrinsicCalibration");
    public static final Key<float[]> LENS_INTRINSIC_CALIBRATION_MAXIMUM_RESOLUTION =
            new Key<>("android.lens.intrinsicCalibrationMaximumResolution");
    public static final Key<Integer> LENS_POSE_REFERENCE =
            new Key<>("android.lens.poseReference");
    @Deprecated
    public static final Key<float[]> LENS_RADIAL_DISTORTION =
            new Key<>("android.lens.radialDistortion");
    public static final Key<float[]> LENS_POSE_ROTATION =
            new Key<>("android.lens.poseRotation");
    public static final Key<float[]> LENS_POSE_TRANSLATION =
            new Key<>("android.lens.poseTranslation");
    public static final Key<Integer> LOGICAL_MULTI_CAMERA_SENSOR_SYNC_TYPE =
            new Key<>("android.logicalMultiCamera.sensorSyncType");
    public static final Key<int[]> NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES =
            new Key<>("android.noiseReduction.availableNoiseReductionModes");
    public static final Key<Integer> REPROCESS_MAX_CAPTURE_STALL =
            new Key<>("android.reprocess.maxCaptureStall");
    public static final Key<int[]> REQUEST_AVAILABLE_CAPABILITIES =
            new Key<>("android.request.availableCapabilities");
    public static final Key<android.hardware.camera2.params.ColorSpaceProfiles> REQUEST_AVAILABLE_COLOR_SPACE_PROFILES =
            new Key<>("android.request.availableColorSpaceProfiles");
    public static final Key<android.hardware.camera2.params.DynamicRangeProfiles> REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES =
            new Key<>("android.request.availableDynamicRangeProfiles");
    public static final Key<Integer> REQUEST_MAX_NUM_INPUT_STREAMS =
            new Key<>("android.request.maxNumInputStreams");
    public static final Key<Integer> REQUEST_MAX_NUM_OUTPUT_PROC =
            new Key<>("android.request.maxNumOutputProc");
    public static final Key<Integer> REQUEST_MAX_NUM_OUTPUT_PROC_STALLING =
            new Key<>("android.request.maxNumOutputProcStalling");
    public static final Key<Integer> REQUEST_MAX_NUM_OUTPUT_RAW =
            new Key<>("android.request.maxNumOutputRaw");
    public static final Key<Integer> REQUEST_PARTIAL_RESULT_COUNT =
            new Key<>("android.request.partialResultCount");
    public static final Key<Byte> REQUEST_PIPELINE_MAX_DEPTH =
            new Key<>("android.request.pipelineMaxDepth");
    public static final Key<Long> REQUEST_RECOMMENDED_TEN_BIT_DYNAMIC_RANGE_PROFILE =
            new Key<>("android.request.recommendedTenBitDynamicRangeProfile");
    public static final Key<Float> SCALER_AVAILABLE_MAX_DIGITAL_ZOOM =
            new Key<>("android.scaler.availableMaxDigitalZoom");
    public static final Key<int[]> SCALER_AVAILABLE_ROTATE_AND_CROP_MODES =
            new Key<>("android.scaler.availableRotateAndCropModes");
    public static final Key<long[]> SCALER_AVAILABLE_STREAM_USE_CASES =
            new Key<>("android.scaler.availableStreamUseCases");
    public static final Key<Integer> SCALER_CROPPING_TYPE =
            new Key<>("android.scaler.croppingType");
    public static final Key<android.util.Size> SCALER_DEFAULT_SECURE_IMAGE_SIZE =
            new Key<>("android.scaler.defaultSecureImageSize");
    public static final Key<android.hardware.camera2.params.MandatoryStreamCombination[]> SCALER_MANDATORY_CONCURRENT_STREAM_COMBINATIONS =
            new Key<>("android.scaler.mandatoryConcurrentStreamCombinations");
    public static final Key<android.hardware.camera2.params.MandatoryStreamCombination[]> SCALER_MANDATORY_MAXIMUM_RESOLUTION_STREAM_COMBINATIONS =
            new Key<>("android.scaler.mandatoryMaximumResolutionStreamCombinations");
    public static final Key<android.hardware.camera2.params.MandatoryStreamCombination[]> SCALER_MANDATORY_PREVIEW_STABILIZATION_OUTPUT_STREAM_COMBINATIONS =
            new Key<>("android.scaler.mandatoryPreviewStabilizationOutputStreamCombinations");
    public static final Key<android.hardware.camera2.params.MandatoryStreamCombination[]> SCALER_MANDATORY_STREAM_COMBINATIONS =
            new Key<>("android.scaler.mandatoryStreamCombinations");
    public static final Key<android.hardware.camera2.params.MandatoryStreamCombination[]> SCALER_MANDATORY_TEN_BIT_OUTPUT_STREAM_COMBINATIONS =
            new Key<>("android.scaler.mandatoryTenBitOutputStreamCombinations");
    public static final Key<android.hardware.camera2.params.MandatoryStreamCombination[]> SCALER_MANDATORY_USE_CASE_STREAM_COMBINATIONS =
            new Key<>("android.scaler.mandatoryUseCaseStreamCombinations");
    public static final Key<android.hardware.camera2.params.MultiResolutionStreamConfigurationMap> SCALER_MULTI_RESOLUTION_STREAM_CONFIGURATION_MAP =
            new Key<>("android.scaler.multiResolutionStreamConfigurationMap");
    public static final Key<android.hardware.camera2.params.StreamConfigurationMap> SCALER_STREAM_CONFIGURATION_MAP =
            new Key<>("android.scaler.streamConfigurationMap");
    public static final Key<android.hardware.camera2.params.StreamConfigurationMap> SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION =
            new Key<>("android.scaler.streamConfigurationMapMaximumResolution");
    public static final Key<int[]> SENSOR_AVAILABLE_TEST_PATTERN_MODES =
            new Key<>("android.sensor.availableTestPatternModes");
    public static final Key<android.hardware.camera2.params.BlackLevelPattern> SENSOR_BLACK_LEVEL_PATTERN =
            new Key<>("android.sensor.blackLevelPattern");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> SENSOR_CALIBRATION_TRANSFORM1 =
            new Key<>("android.sensor.calibrationTransform1");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> SENSOR_CALIBRATION_TRANSFORM2 =
            new Key<>("android.sensor.calibrationTransform2");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> SENSOR_COLOR_TRANSFORM1 =
            new Key<>("android.sensor.colorTransform1");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> SENSOR_COLOR_TRANSFORM2 =
            new Key<>("android.sensor.colorTransform2");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> SENSOR_FORWARD_MATRIX1 =
            new Key<>("android.sensor.forwardMatrix1");
    public static final Key<android.hardware.camera2.params.ColorSpaceTransform> SENSOR_FORWARD_MATRIX2 =
            new Key<>("android.sensor.forwardMatrix2");
    public static final Key<android.graphics.Rect> SENSOR_INFO_ACTIVE_ARRAY_SIZE =
            new Key<>("android.sensor.info.activeArraySize");
    public static final Key<android.graphics.Rect> SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION =
            new Key<>("android.sensor.info.activeArraySizeMaximumResolution");
    public static final Key<android.util.Size> SENSOR_INFO_BINNING_FACTOR =
            new Key<>("android.sensor.info.binningFactor");
    public static final Key<Integer> SENSOR_INFO_COLOR_FILTER_ARRANGEMENT =
            new Key<>("android.sensor.info.colorFilterArrangement");
    public static final Key<android.util.Range<Long>> SENSOR_INFO_EXPOSURE_TIME_RANGE =
            new Key<>("android.sensor.info.exposureTimeRange");
    public static final Key<Boolean> SENSOR_INFO_LENS_SHADING_APPLIED =
            new Key<>("android.sensor.info.lensShadingApplied");
    public static final Key<Long> SENSOR_INFO_MAX_FRAME_DURATION =
            new Key<>("android.sensor.info.maxFrameDuration");
    public static final Key<android.util.SizeF> SENSOR_INFO_PHYSICAL_SIZE =
            new Key<>("android.sensor.info.physicalSize");
    public static final Key<android.util.Size> SENSOR_INFO_PIXEL_ARRAY_SIZE =
            new Key<>("android.sensor.info.pixelArraySize");
    public static final Key<android.util.Size> SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION =
            new Key<>("android.sensor.info.pixelArraySizeMaximumResolution");
    public static final Key<android.graphics.Rect> SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE =
            new Key<>("android.sensor.info.preCorrectionActiveArraySize");
    public static final Key<android.graphics.Rect> SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION =
            new Key<>("android.sensor.info.preCorrectionActiveArraySizeMaximumResolution");
    public static final Key<android.util.Range<Integer>> SENSOR_INFO_SENSITIVITY_RANGE =
            new Key<>("android.sensor.info.sensitivityRange");
    public static final Key<Integer> SENSOR_INFO_TIMESTAMP_SOURCE =
            new Key<>("android.sensor.info.timestampSource");
    public static final Key<Integer> SENSOR_INFO_WHITE_LEVEL =
            new Key<>("android.sensor.info.whiteLevel");
    public static final Key<Integer> SENSOR_MAX_ANALOG_SENSITIVITY =
            new Key<>("android.sensor.maxAnalogSensitivity");
    public static final Key<android.graphics.Rect[]> SENSOR_OPTICAL_BLACK_REGIONS =
            new Key<>("android.sensor.opticalBlackRegions");
    public static final Key<Integer> SENSOR_ORIENTATION =
            new Key<>("android.sensor.orientation");
    public static final Key<Integer> SENSOR_READOUT_TIMESTAMP =
            new Key<>("android.sensor.readoutTimestamp");
    public static final Key<Integer> SENSOR_REFERENCE_ILLUMINANT1 =
            new Key<>("android.sensor.referenceIlluminant1");
    public static final Key<Byte> SENSOR_REFERENCE_ILLUMINANT2 =
            new Key<>("android.sensor.referenceIlluminant2");
    public static final Key<int[]> SHADING_AVAILABLE_MODES =
            new Key<>("android.shading.availableModes");
    public static final Key<int[]> STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES =
            new Key<>("android.statistics.info.availableFaceDetectModes");
    public static final Key<boolean[]> STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES =
            new Key<>("android.statistics.info.availableHotPixelMapModes");
    public static final Key<int[]> STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES =
            new Key<>("android.statistics.info.availableLensShadingMapModes");
    public static final Key<int[]> STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES =
            new Key<>("android.statistics.info.availableOisDataModes");
    public static final Key<Integer> STATISTICS_INFO_MAX_FACE_COUNT =
            new Key<>("android.statistics.info.maxFaceCount");
    public static final Key<Integer> SYNC_MAX_LATENCY =
            new Key<>("android.sync.maxLatency");
    public static final Key<int[]> TONEMAP_AVAILABLE_TONE_MAP_MODES =
            new Key<>("android.tonemap.availableToneMapModes");
    public static final Key<Integer> TONEMAP_MAX_CURVE_POINTS =
            new Key<>("android.tonemap.maxCurvePoints");


    private final java.util.LinkedHashMap<Key<?>, Object> mValues = new java.util.LinkedHashMap<>();

    CameraCharacteristics() {
    }

    /** Sets a value (while {@link CameraManager} builds it). */
    <T> void set(Key<T> key, T value) {
        mValues.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(CameraCharacteristics.Key<T> key) {
        return (T) mValues.get(key);
    }

    @Override
    java.util.List<Key<?>> keys() {
        return new java.util.ArrayList<>(mValues.keySet());
    }

    /** The request keys the camera honors (others are accepted and ignored). */
    public java.util.List<CaptureRequest.Key<?>> getAvailableCaptureRequestKeys() {
        return CaptureRequest.HONORED;
    }

    public java.util.List<CaptureResult.Key<?>> getAvailableCaptureResultKeys() {
        return CaptureResult.REPORTED;
    }

    /** None: no logical multi-cameras. */
    public java.util.List<CaptureRequest.Key<?>> getAvailablePhysicalCameraRequestKeys() {
        return null;
    }

    public java.util.List<CameraCharacteristics.Key<?>> getAvailableSessionCharacteristicsKeys() {
        return java.util.Collections.emptyList();
    }

    public java.util.List<CaptureRequest.Key<?>> getAvailableSessionKeys() {
        return null;
    }

    /** None: every value is readable without the camera permission. */
    public java.util.List<CameraCharacteristics.Key<?>> getKeysNeedingPermission() {
        return java.util.Collections.emptyList();
    }

    public java.util.Set<String> getPhysicalCameraIds() {
        return java.util.Collections.emptySet();
    }

    /** None (it is optional). */
    public android.hardware.camera2.params.RecommendedStreamConfigurationMap getRecommendedStreamConfigurationMap(int usecase) {
        return null;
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
            return "CameraCharacteristics.Key(" + mName + ")";
        }
    }
}
