package android.hardware.camera2.params;

/** A capture session's outputs, type and callback (regular sessions only). */
public final class SessionConfiguration implements android.os.Parcelable {
    private final int mType;
    private final java.util.List<OutputConfiguration> mOutputs;
    private java.util.concurrent.Executor mExecutor;
    private android.hardware.camera2.CameraCaptureSession.StateCallback mCallback;
    private android.hardware.camera2.CaptureRequest mParameters;
    private InputConfiguration mInput;
    private android.graphics.ColorSpace mColorSpace;
    public static final android.os.Parcelable.Creator<android.hardware.camera2.params.SessionConfiguration> CREATOR = null;
    public static final int SESSION_HIGH_SPEED = 1;
    public static final int SESSION_REGULAR = 0;
    public SessionConfiguration(int p0, java.util.List<android.hardware.camera2.params.OutputConfiguration> p1, java.util.concurrent.Executor p2, android.hardware.camera2.CameraCaptureSession.StateCallback p3) {
        mType = p0;
        mOutputs = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(p1));
        mExecutor = p2;
        mCallback = p3;
    }
    public SessionConfiguration(int p0, java.util.List<android.hardware.camera2.params.OutputConfiguration> p1) {
        this(p0, p1, null, null);
    }
    public void clearColorSpace() {
        mColorSpace = null;
    }
    public int describeContents() {
        return 0;
    }
    public android.graphics.ColorSpace getColorSpace() {
        return mColorSpace;
    }
    public java.util.concurrent.Executor getExecutor() {
        return mExecutor;
    }
    public android.hardware.camera2.params.InputConfiguration getInputConfiguration() {
        return mInput;
    }
    public java.util.List<android.hardware.camera2.params.OutputConfiguration> getOutputConfigurations() {
        return mOutputs;
    }
    public android.hardware.camera2.CaptureRequest getSessionParameters() {
        return mParameters;
    }
    public int getSessionType() {
        return mType;
    }
    public android.hardware.camera2.CameraCaptureSession.StateCallback getStateCallback() {
        return mCallback;
    }
    public void setColorSpace(android.graphics.ColorSpace.Named p0) {
        mColorSpace = android.graphics.ColorSpace.get(p0);
    }
    public void setInputConfiguration(android.hardware.camera2.params.InputConfiguration p0) {
        mInput = p0;
    }
    public void setSessionParameters(android.hardware.camera2.CaptureRequest p0) {
        mParameters = p0;
    }
    public void setStateCallback(java.util.concurrent.Executor p0, android.hardware.camera2.CameraCaptureSession.StateCallback p1) {
        mExecutor = p0;
        mCallback = p1;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.SessionConfiguration#writeToParcel(android.os.Parcel,int)");
    }
}
