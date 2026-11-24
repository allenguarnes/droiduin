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
// Derived from AOSP frameworks/base/core/java/android/hardware/camera2/CaptureRequest.java @ android-15.0.0_r36
// (the keys and their names; the rest is Droiduin's)
package android.hardware.camera2;

/**
 * The settings of one capture and the Surfaces it fills. Settings the camera can't honor
 * (focus, exposure, ...) are kept and reported back in results, as a fixed-function camera's
 * would be.
 */
public final class CaptureRequest extends CameraMetadata<CaptureRequest.Key<?>> implements android.os.Parcelable {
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
    public static final Key<android.util.Range<Integer>> CONTROL_AE_TARGET_FPS_RANGE =
            new Key<>("android.control.aeTargetFpsRange");
    public static final Key<Integer> CONTROL_AF_MODE =
            new Key<>("android.control.afMode");
    public static final Key<android.hardware.camera2.params.MeteringRectangle[]> CONTROL_AF_REGIONS =
            new Key<>("android.control.afRegions");
    public static final Key<Integer> CONTROL_AF_TRIGGER =
            new Key<>("android.control.afTrigger");
    public static final Key<Integer> CONTROL_AUTOFRAMING =
            new Key<>("android.control.autoframing");
    public static final Key<Boolean> CONTROL_AWB_LOCK =
            new Key<>("android.control.awbLock");
    public static final Key<Integer> CONTROL_AWB_MODE =
            new Key<>("android.control.awbMode");
    public static final Key<android.hardware.camera2.params.MeteringRectangle[]> CONTROL_AWB_REGIONS =
            new Key<>("android.control.awbRegions");
    public static final Key<Integer> CONTROL_CAPTURE_INTENT =
            new Key<>("android.control.captureIntent");
    public static final Key<Integer> CONTROL_EFFECT_MODE =
            new Key<>("android.control.effectMode");
    public static final Key<Boolean> CONTROL_ENABLE_ZSL =
            new Key<>("android.control.enableZsl");
    public static final Key<Integer> CONTROL_EXTENDED_SCENE_MODE =
            new Key<>("android.control.extendedSceneMode");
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
    public static final Key<Integer> EXTENSION_STRENGTH =
            new Key<>("android.extension.strength");
    public static final Key<Integer> FLASH_MODE =
            new Key<>("android.flash.mode");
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
    public static final Key<Float> LENS_FILTER_DENSITY =
            new Key<>("android.lens.filterDensity");
    public static final Key<Float> LENS_FOCAL_LENGTH =
            new Key<>("android.lens.focalLength");
    public static final Key<Float> LENS_FOCUS_DISTANCE =
            new Key<>("android.lens.focusDistance");
    public static final Key<Integer> LENS_OPTICAL_STABILIZATION_MODE =
            new Key<>("android.lens.opticalStabilizationMode");
    public static final Key<Integer> NOISE_REDUCTION_MODE =
            new Key<>("android.noiseReduction.mode");
    public static final Key<Float> REPROCESS_EFFECTIVE_EXPOSURE_FACTOR =
            new Key<>("android.reprocess.effectiveExposureFactor");
    public static final Key<android.graphics.Rect> SCALER_CROP_REGION =
            new Key<>("android.scaler.cropRegion");
    public static final Key<Integer> SCALER_ROTATE_AND_CROP =
            new Key<>("android.scaler.rotateAndCrop");
    public static final Key<Long> SENSOR_EXPOSURE_TIME =
            new Key<>("android.sensor.exposureTime");
    public static final Key<Long> SENSOR_FRAME_DURATION =
            new Key<>("android.sensor.frameDuration");
    public static final Key<Integer> SENSOR_PIXEL_MODE =
            new Key<>("android.sensor.pixelMode");
    public static final Key<Integer> SENSOR_SENSITIVITY =
            new Key<>("android.sensor.sensitivity");
    public static final Key<int[]> SENSOR_TEST_PATTERN_DATA =
            new Key<>("android.sensor.testPatternData");
    public static final Key<Integer> SENSOR_TEST_PATTERN_MODE =
            new Key<>("android.sensor.testPatternMode");
    public static final Key<Integer> SHADING_MODE =
            new Key<>("android.shading.mode");
    public static final Key<Integer> STATISTICS_FACE_DETECT_MODE =
            new Key<>("android.statistics.faceDetectMode");
    public static final Key<Boolean> STATISTICS_HOT_PIXEL_MAP_MODE =
            new Key<>("android.statistics.hotPixelMapMode");
    public static final Key<Integer> STATISTICS_LENS_SHADING_MAP_MODE =
            new Key<>("android.statistics.lensShadingMapMode");
    public static final Key<Integer> STATISTICS_OIS_DATA_MODE =
            new Key<>("android.statistics.oisDataMode");
    public static final Key<android.hardware.camera2.params.TonemapCurve> TONEMAP_CURVE =
            new Key<>("android.tonemap.curve");
    public static final Key<Float> TONEMAP_GAMMA =
            new Key<>("android.tonemap.gamma");
    public static final Key<Integer> TONEMAP_MODE =
            new Key<>("android.tonemap.mode");
    public static final Key<Integer> TONEMAP_PRESET_CURVE =
            new Key<>("android.tonemap.presetCurve");

    public static final android.os.Parcelable.Creator<CaptureRequest> CREATOR = null;

    /** What {@link CameraCharacteristics#getAvailableCaptureRequestKeys} lists. */
    static final java.util.List<Key<?>> HONORED = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList(CONTROL_MODE, CONTROL_AE_MODE, CONTROL_AF_MODE,
                    CONTROL_AWB_MODE, CONTROL_CAPTURE_INTENT, CONTROL_AE_TARGET_FPS_RANGE,
                    CONTROL_AE_LOCK, CONTROL_AWB_LOCK, CONTROL_AF_TRIGGER,
                    CONTROL_AE_PRECAPTURE_TRIGGER, CONTROL_VIDEO_STABILIZATION_MODE,
                    CONTROL_ZOOM_RATIO, SCALER_CROP_REGION, FLASH_MODE, JPEG_QUALITY,
                    JPEG_ORIENTATION, STATISTICS_FACE_DETECT_MODE, NOISE_REDUCTION_MODE,
                    EDGE_MODE));

    final java.util.HashMap<Key<?>, Object> mValues;
    final java.util.LinkedHashSet<android.view.Surface> mTargets;
    private final Object mTag;

    CaptureRequest(java.util.HashMap<Key<?>, Object> values,
            java.util.LinkedHashSet<android.view.Surface> targets, Object tag) {
        mValues = values;
        mTargets = targets;
        mTag = tag;
    }

    public int describeContents() {
        return 0;
    }

    protected void finalize() {
    }

    @SuppressWarnings("unchecked")
    public <T> T get(CaptureRequest.Key<T> key) {
        return (T) mValues.get(key);
    }

    @Override
    java.util.List<Key<?>> keys() {
        return new java.util.ArrayList<>(mValues.keySet());
    }

    public Object getTag() {
        return mTag;
    }

    public boolean isReprocess() {
        return false;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof CaptureRequest && ((CaptureRequest) o).mValues.equals(mValues)
                && ((CaptureRequest) o).mTargets.equals(mTargets);
    }

    @Override
    public int hashCode() {
        return mValues.hashCode() * 31 + mTargets.hashCode();
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.CaptureRequest#writeToParcel(android.os.Parcel,int)");
    }

    /** Builds requests: {@link CameraDevice#createCaptureRequest} starts one from a template. */
    public static final class Builder {
        private final java.util.HashMap<Key<?>, Object> mValues;
        private final java.util.LinkedHashSet<android.view.Surface> mTargets =
                new java.util.LinkedHashSet<>();
        private Object mTag;

        Builder(java.util.HashMap<Key<?>, Object> values) {
            mValues = values;
        }

        public void addTarget(android.view.Surface outputTarget) {
            mTargets.add(java.util.Objects.requireNonNull(outputTarget, "outputTarget"));
        }

        public CaptureRequest build() {
            return new CaptureRequest(new java.util.HashMap<>(mValues),
                    new java.util.LinkedHashSet<>(mTargets), mTag);
        }

        @SuppressWarnings("unchecked")
        public <T> T get(CaptureRequest.Key<T> key) {
            return (T) mValues.get(key);
        }

        /** No physical cameras: the logical camera's value. */
        public <T> T getPhysicalCameraKey(CaptureRequest.Key<T> key, String physicalCameraId) {
            throw new IllegalArgumentException("No physical camera " + physicalCameraId);
        }

        public void removeTarget(android.view.Surface outputTarget) {
            mTargets.remove(outputTarget);
        }

        public <T> void set(CaptureRequest.Key<T> key, T value) {
            if (value == null) {
                mValues.remove(key);
            } else {
                mValues.put(key, value);
            }
        }

        public <T> Builder setPhysicalCameraKey(CaptureRequest.Key<T> key, T value,
                String physicalCameraId) {
            throw new IllegalArgumentException("No physical camera " + physicalCameraId);
        }

        public void setTag(Object tag) {
            mTag = tag;
        }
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
            return "CaptureRequest.Key(" + mName + ")";
        }
    }
}
