package android.hardware.usb;

/**
 * USB, as AOSP's USB service answers with no USB device or accessory connected (an emulator's
 * case): Droiduin gives apps no USB access and reports neither {@code FEATURE_USB_HOST} nor
 * {@code FEATURE_USB_ACCESSORY}. The device list is empty, there is no accessory, nothing has
 * permission or opens, and a permission request is answered at once as denied
 * ({@link #EXTRA_PERMISSION_GRANTED} false).
 */
public class UsbManager {
    private static final String TAG = "UsbManager";

    public static final String ACTION_USB_ACCESSORY_ATTACHED = "android.hardware.usb.action.USB_ACCESSORY_ATTACHED";
    public static final String ACTION_USB_ACCESSORY_DETACHED = "android.hardware.usb.action.USB_ACCESSORY_DETACHED";
    public static final String ACTION_USB_DEVICE_ATTACHED = "android.hardware.usb.action.USB_DEVICE_ATTACHED";
    public static final String ACTION_USB_DEVICE_DETACHED = "android.hardware.usb.action.USB_DEVICE_DETACHED";
    public static final String EXTRA_ACCESSORY = "accessory";
    public static final String EXTRA_DEVICE = "device";
    public static final String EXTRA_PERMISSION_GRANTED = "permission";

    private final android.content.Context mContext;

    UsbManager(android.content.Context context) {
        mContext = context;
    }

    /** The manager behind {@code Context.USB_SERVICE} for {@code context}. */
    @droiduin.Internal
    public static UsbManager create(android.content.Context context) {
        return new UsbManager(context);
    }

    /** Null: no accessory is connected. */
    public UsbAccessory[] getAccessoryList() {
        return null;
    }

    public java.util.HashMap<String, UsbDevice> getDeviceList() {
        return new java.util.HashMap<>();
    }

    public boolean hasPermission(UsbDevice device) {
        return false;
    }

    public boolean hasPermission(UsbAccessory accessory) {
        return false;
    }

    public android.os.ParcelFileDescriptor openAccessory(UsbAccessory accessory) {
        android.util.Log.e(TAG, "no accessory is connected: " + accessory);
        return null;
    }

    public java.io.InputStream openAccessoryInputStream(UsbAccessory p0) {
        throw new droiduin.NotImplemented("android.hardware.usb.UsbManager#openAccessoryInputStream(android.hardware.usb.UsbAccessory)");
    }

    public java.io.OutputStream openAccessoryOutputStream(UsbAccessory p0) {
        throw new droiduin.NotImplemented("android.hardware.usb.UsbManager#openAccessoryOutputStream(android.hardware.usb.UsbAccessory)");
    }

    public UsbDeviceConnection openDevice(UsbDevice device) {
        android.util.Log.e(TAG, "exception in UsbManager.openDevice: no such device " + device);
        return null;
    }

    public void requestPermission(UsbDevice device, android.app.PendingIntent pi) {
        deny(pi, new android.content.Intent().putExtra(EXTRA_DEVICE, device));
    }

    public void requestPermission(UsbAccessory accessory, android.app.PendingIntent pi) {
        deny(pi, new android.content.Intent().putExtra(EXTRA_ACCESSORY, accessory));
    }

    private void deny(android.app.PendingIntent pi, android.content.Intent result) {
        result.putExtra(EXTRA_PERMISSION_GRANTED, false);
        try {
            pi.send(mContext, 0, result);
        } catch (android.app.PendingIntent.CanceledException e) {
            android.util.Log.w(TAG, "requestPermission PendingIntent was cancelled");
        }
    }
}
