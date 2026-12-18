package android.view;

/**
 * The display a window shows on. A Droiduin window is its own display: size and density
 * (metrics, real metrics, sizes) follow the window's metrics (live), and rotation is 0. Modes
 * and the refresh rate are the Wayland output's ({@link droiduin.display.Output}): the
 * output the window is on, 60 Hz without one. No cutout, no HDR (empty capabilities, SDR
 * ratio 1), no product information; rounded corners and shapes are not implemented.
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

    Display() {
        this(new android.util.DisplayMetrics());
    }

    private Display(android.util.DisplayMetrics metrics) {
        mMetrics = metrics;
    }

    /** The display of a window whose metrics are {@code metrics} (kept, not copied). */
    @droiduin.Internal
    public static Display forWindow(android.util.DisplayMetrics metrics) {
        return new Display(metrics);
    }

    /** Mode {@code i} (0-based) of the output's {@code modes}; headless, the window's size. */
    private Mode mode(int[] modes, int i) {
        int at = 1 + i * 3;
        int width = modes[at];
        int height = modes[at + 1];
        if (width <= 0 || height <= 0) {
            width = mMetrics.widthPixels;
            height = mMetrics.heightPixels;
        }
        return new Mode(i + 1, width, height, droiduin.display.Output.hz(modes[at + 2]));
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
    /** Null, as for a display whose EDID gives no product information (AOSP). */
    public android.hardware.display.DeviceProductInfo getDeviceProductInfo() {
        return null;
    }
    public int getDisplayId() {
        return DEFAULT_DISPLAY;
    }
    public int getFlags() {
        return 0;
    }
    /**
     * AOSP's hidden {@code getType()} (unsupported, but reachable by apps: Google's device
     * check calls it through JNI): a built-in display ({@code TYPE_INTERNAL}).
     */
    @droiduin.Internal
    public int getType() {
        return 1;
    }
    public android.view.Display.HdrCapabilities getHdrCapabilities() {
        return new HdrCapabilities();
    }
    public float getHdrSdrRatio() {
        return 1f;
    }
    @Deprecated public int getHeight() {
        return mMetrics.heightPixels;
    }
    public float getHighestHdrSdrRatio() {
        return 1f;
    }
    @Deprecated public void getMetrics(android.util.DisplayMetrics p0) {
        p0.setTo(mMetrics);
    }
    public android.view.Display.Mode getMode() {
        int[] modes = droiduin.display.Output.modes();
        return mode(modes, modes[0]);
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
        return (long) (1_000_000_000L / getRefreshRate());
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
        int[] modes = droiduin.display.Output.modes();
        return droiduin.display.Output.hz(modes[1 + modes[0] * 3 + 2]);
    }
    public int getRotation() {
        return Surface.ROTATION_0;
    }
    public android.view.RoundedCorner getRoundedCorner(int p0) {
        return null;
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
        // AOSP's frame rate category rates: HIGH is the display's own rate, NORMAL at most
        // 60 Hz (DisplayModeDirector's defaults on a display with no vendor config).
        final float rate = getRefreshRate();
        if (p0 == FRAME_RATE_CATEGORY_HIGH) {
            return rate;
        } else if (p0 == FRAME_RATE_CATEGORY_NORMAL) {
            return Math.min(rate, 60f);
        }
        throw new IllegalArgumentException("Invalid FrameRateCategory provided");
    }
    public android.view.Display.Mode[] getSupportedModes() {
        int[] modes = droiduin.display.Output.modes();
        Mode[] all = new Mode[(modes.length - 1) / 3];
        for (int i = 0; i < all.length; i++) {
            all[i] = mode(modes, i);
        }
        return all;
    }
    public float[] getSupportedRefreshRates() {
        // The rates of the modes at the current resolution.
        Mode current = getMode();
        float[] rates = new float[0];
        for (Mode m : getSupportedModes()) {
            if (m.getPhysicalWidth() == current.getPhysicalWidth()
                    && m.getPhysicalHeight() == current.getPhysicalHeight()) {
                rates = java.util.Arrays.copyOf(rates, rates.length + 1);
                rates[rates.length - 1] = m.getRefreshRate();
            }
        }
        return rates;
    }
    @Deprecated public int getWidth() {
        return mMetrics.widthPixels;
    }
    public boolean hasArrSupport() {
        return false;
    }
    public boolean isHdr() {
        return false;
    }
    public boolean isHdrSdrRatioAvailable() {
        return false;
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
            return 0;
        }
        public float getDesiredMaxAverageLuminance() {
            return INVALID_LUMINANCE;
        }
        public float getDesiredMaxLuminance() {
            return INVALID_LUMINANCE;
        }
        public float getDesiredMinLuminance() {
            return INVALID_LUMINANCE;
        }
        @Deprecated public int[] getSupportedHdrTypes() {
            return new int[0];
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.Display.HdrCapabilities#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static final class Mode implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.Display.Mode> CREATOR = null;
        private final int mId;
        private final int mWidth;
        private final int mHeight;
        private final float mRefreshRate;

        Mode() {
            this(1, 0, 0, 0);
        }

        Mode(int id, int width, int height, float refreshRate) {
            mId = id;
            mWidth = width;
            mHeight = height;
            mRefreshRate = refreshRate;
        }
        public int describeContents() {
            return 0;
        }
        public float[] getAlternativeRefreshRates() {
            return new float[0];
        }
        public int getModeId() {
            return mId;
        }
        public int getPhysicalHeight() {
            return mHeight;
        }
        public int getPhysicalWidth() {
            return mWidth;
        }
        public float getRefreshRate() {
            return mRefreshRate;
        }
        public int[] getSupportedHdrTypes() {
            return new int[0];
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.Display.Mode#writeToParcel(android.os.Parcel,int)");
        }
    }
}
