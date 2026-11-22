package android.view;

/**
 * The display a window shows on. A Droiduin window is its own display: size and density
 * follow the window's metrics (live), rotation is 0, and the refresh rate is nominal
 * (60 Hz) since Wayland reports the output's rate only per surface frame. Modes, HDR,
 * cutouts and rounded corners are not implemented.
 */
public final class Display {
    public static final int DEFAULT_DISPLAY = 0;
    public static final int FLAG_PRESENTATION = 8;
    public static final int FLAG_PRIVATE = 4;
    public static final int FLAG_ROUND = 16;
    public static final int FLAG_SECURE = 2;
    public static final int FLAG_SUPPORTS_PROTECTED_BUFFERS = 1;
    public static final int FRAME_RATE_CATEGORY_HIGH = 1;
    public static final int FRAME_RATE_CATEGORY_NORMAL = 0;
    public static final int INVALID_DISPLAY = -1;
    public static final int STATE_DOZE = 3;
    public static final int STATE_DOZE_SUSPEND = 4;
    public static final int STATE_OFF = 1;
    public static final int STATE_ON = 2;
    public static final int STATE_ON_SUSPEND = 6;
    public static final int STATE_UNKNOWN = 0;
    public static final int STATE_VR = 5;
    private final android.util.DisplayMetrics mMetrics;
    private final float mRefreshRate;

    Display() {
        this(new android.util.DisplayMetrics(), 60f);
    }

    private Display(android.util.DisplayMetrics metrics, float refreshRate) {
        mMetrics = metrics;
        mRefreshRate = refreshRate;
    }

    /** The display of a window whose metrics are {@code metrics} (kept, not copied). */
    @droiduin.Internal
    public static Display forWindow(android.util.DisplayMetrics metrics) {
        return new Display(metrics, 60f);
    }
    public long getAppVsyncOffsetNanos() {
        return 0;
    }
    public void getCurrentSizeRange(android.graphics.Point p0, android.graphics.Point p1) {
        int min = Math.min(mMetrics.widthPixels, mMetrics.heightPixels);
        int max = Math.max(mMetrics.widthPixels, mMetrics.heightPixels);
        p0.set(min, min);
        p1.set(max, max);
    }
    public android.view.DisplayCutout getCutout() {
        return null;
    }
    public android.hardware.display.DeviceProductInfo getDeviceProductInfo() {
        throw new droiduin.NotImplemented("android.view.Display#getDeviceProductInfo()");
    }
    public int getDisplayId() {
        return DEFAULT_DISPLAY;
    }
    public int getFlags() {
        return 0;
    }
    public android.view.Display.HdrCapabilities getHdrCapabilities() {
        throw new droiduin.NotImplemented("android.view.Display#getHdrCapabilities()");
    }
    public float getHdrSdrRatio() {
        throw new droiduin.NotImplemented("android.view.Display#getHdrSdrRatio()");
    }
    @Deprecated public int getHeight() {
        return mMetrics.heightPixels;
    }
    public float getHighestHdrSdrRatio() {
        throw new droiduin.NotImplemented("android.view.Display#getHighestHdrSdrRatio()");
    }
    @Deprecated public void getMetrics(android.util.DisplayMetrics p0) {
        p0.setTo(mMetrics);
    }
    public android.view.Display.Mode getMode() {
        throw new droiduin.NotImplemented("android.view.Display#getMode()");
    }
    public String getName() {
        return "Droiduin";
    }
    @Deprecated public int getOrientation() {
        return getRotation();
    }
    public android.hardware.OverlayProperties getOverlaySupport() {
        throw new droiduin.NotImplemented("android.view.Display#getOverlaySupport()");
    }
    @Deprecated public int getPixelFormat() {
        return android.graphics.PixelFormat.RGBA_8888;
    }
    public android.graphics.ColorSpace getPreferredWideGamutColorSpace() {
        throw new droiduin.NotImplemented("android.view.Display#getPreferredWideGamutColorSpace()");
    }
    public long getPresentationDeadlineNanos() {
        return (long) (1_000_000_000L / mRefreshRate);
    }
    @Deprecated public void getRealMetrics(android.util.DisplayMetrics p0) {
        p0.setTo(mMetrics);
    }
    @Deprecated public void getRealSize(android.graphics.Point p0) {
        p0.set(mMetrics.widthPixels, mMetrics.heightPixels);
    }
    @Deprecated public void getRectSize(android.graphics.Rect p0) {
        p0.set(0, 0, mMetrics.widthPixels, mMetrics.heightPixels);
    }
    public float getRefreshRate() {
        return mRefreshRate;
    }
    public int getRotation() {
        return Surface.ROTATION_0;
    }
    public android.view.RoundedCorner getRoundedCorner(int p0) {
        throw new droiduin.NotImplemented("android.view.Display#getRoundedCorner(int)");
    }
    public android.view.DisplayShape getShape() {
        throw new droiduin.NotImplemented("android.view.Display#getShape()");
    }
    @Deprecated public void getSize(android.graphics.Point p0) {
        p0.set(mMetrics.widthPixels, mMetrics.heightPixels);
    }
    public int getState() {
        return STATE_ON;
    }
    public float getSuggestedFrameRate(int p0) {
        throw new droiduin.NotImplemented("android.view.Display#getSuggestedFrameRate(int)");
    }
    public android.view.Display.Mode[] getSupportedModes() {
        throw new droiduin.NotImplemented("android.view.Display#getSupportedModes()");
    }
    public float[] getSupportedRefreshRates() {
        return new float[] {mRefreshRate};
    }
    @Deprecated public int getWidth() {
        return mMetrics.widthPixels;
    }
    public boolean hasArrSupport() {
        throw new droiduin.NotImplemented("android.view.Display#hasArrSupport()");
    }
    public boolean isHdr() {
        return false;
    }
    public boolean isHdrSdrRatioAvailable() {
        throw new droiduin.NotImplemented("android.view.Display#isHdrSdrRatioAvailable()");
    }
    public boolean isMinimalPostProcessingSupported() {
        return false;
    }
    public boolean isValid() {
        return true;
    }
    public boolean isWideColorGamut() {
        return false;
    }
    public void registerHdrSdrRatioChangedListener(java.util.concurrent.Executor p0, java.util.function.Consumer<android.view.Display> p1) {
        throw new droiduin.NotImplemented("android.view.Display#registerHdrSdrRatioChangedListener(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void unregisterHdrSdrRatioChangedListener(java.util.function.Consumer<android.view.Display> p0) {
        throw new droiduin.NotImplemented("android.view.Display#unregisterHdrSdrRatioChangedListener(java.util.function.Consumer)");
    }
    public static final class HdrCapabilities implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.Display.HdrCapabilities> CREATOR = null;
        public static final int HDR_TYPE_DOLBY_VISION = 1;
        public static final int HDR_TYPE_HDR10 = 2;
        public static final int HDR_TYPE_HDR10_PLUS = 4;
        public static final int HDR_TYPE_HLG = 3;
        public static final int HDR_TYPE_INVALID = -1;
        public static final float INVALID_LUMINANCE = -1.0f;
        HdrCapabilities() {
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#describeContents()");
        }
        public float getDesiredMaxAverageLuminance() {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#getDesiredMaxAverageLuminance()");
        }
        public float getDesiredMaxLuminance() {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#getDesiredMaxLuminance()");
        }
        public float getDesiredMinLuminance() {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#getDesiredMinLuminance()");
        }
        @Deprecated public int[] getSupportedHdrTypes() {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#getSupportedHdrTypes()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static final class Mode implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.Display.Mode> CREATOR = null;
        Mode() {
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#describeContents()");
        }
        public float[] getAlternativeRefreshRates() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#getAlternativeRefreshRates()");
        }
        public int getModeId() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#getModeId()");
        }
        public int getPhysicalHeight() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#getPhysicalHeight()");
        }
        public int getPhysicalWidth() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#getPhysicalWidth()");
        }
        public float getRefreshRate() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#getRefreshRate()");
        }
        public int[] getSupportedHdrTypes() {
            throw new droiduin.NotImplemented("android.view.Display.Mode#getSupportedHdrTypes()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.Display.Mode#writeToParcel(android.os.Parcel,int)");
        }
    }
}
