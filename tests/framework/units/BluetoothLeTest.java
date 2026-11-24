import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanSettings;
import android.os.Parcel;
import android.os.ParcelUuid;

import java.util.UUID;

/**
 * Bluetooth LE value classes apps build whether or not an adapter is on: GATT services,
 * characteristics and descriptors with their typed values, scan settings and filters,
 * advertise data and settings, and their parcels.
 */
public class BluetoothLeTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static <T> T roundTrip(android.os.Parcelable v, android.os.Parcelable.Creator<T> creator) {
        Parcel p = Parcel.obtain();
        v.writeToParcel(p, 0);
        p.setDataPosition(0);
        T back = creator.createFromParcel(p);
        p.recycle();
        return back;
    }

    public static void main(String[] args) {
        UUID heart = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb");
        UUID rate = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb");
        UUID config = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
        BluetoothGattService service = new BluetoothGattService(heart,
                BluetoothGattService.SERVICE_TYPE_PRIMARY);
        BluetoothGattCharacteristic c = new BluetoothGattCharacteristic(rate,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY | BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ);
        BluetoothGattDescriptor d = new BluetoothGattDescriptor(config,
                BluetoothGattDescriptor.PERMISSION_WRITE);
        check(c.addDescriptor(d) && service.addCharacteristic(c), "add");
        c.setValue(0x1234, BluetoothGattCharacteristic.FORMAT_UINT16, 1);
        check(c.getValue().length == 3
                && c.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT16, 1) == 0x1234
                && c.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT8, 1) == 0x34
                && c.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT32, 0) == null,
                "typed values");
        c.setValue("hi");
        check("hi".equals(c.getStringValue(0)) && service.getCharacteristic(rate) == c
                && c.getService() == service && c.getDescriptor(config) == d
                && d.getCharacteristic() == c && service.getUuid().equals(heart), "lookups");
        BluetoothGattService back = roundTrip(service, BluetoothGattService.CREATOR);
        check(back.getUuid().equals(heart) && back.getCharacteristics().size() == 1
                && back.getCharacteristic(rate).getProperties() == c.getProperties()
                && back.getCharacteristic(rate).getDescriptor(config) != null, "service parcel");

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(100).build();
        check(settings.getScanMode() == ScanSettings.SCAN_MODE_LOW_LATENCY
                && settings.getReportDelayMillis() == 100
                && roundTrip(settings, ScanSettings.CREATOR).getReportDelayMillis() == 100,
                "settings");
        String badMode;
        try {
            new ScanSettings.Builder().setScanMode(42);
            badMode = "none";
        } catch (IllegalArgumentException e) {
            badMode = "IllegalArgument";
        }
        check(badMode.equals("IllegalArgument"), "bad scan mode");

        ParcelUuid pHeart = new ParcelUuid(heart);
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(pHeart)
                .setDeviceName("strap").build();
        check(filter.getServiceUuid().equals(pHeart)
                && roundTrip(filter, ScanFilter.CREATOR).equals(filter), "filter");

        AdvertiseData data = new AdvertiseData.Builder().addServiceUuid(pHeart)
                .addManufacturerData(0x004c, new byte[] {1, 2}).setIncludeTxPowerLevel(true)
                .build();
        check(roundTrip(data, AdvertiseData.CREATOR).equals(data)
                && data.getManufacturerSpecificData().get(0x004c)[1] == 2, "advertise data");
        AdvertiseSettings adv = new AdvertiseSettings.Builder().setConnectable(false)
                .setTimeout(1000).build();
        check(!adv.isConnectable() && adv.getTimeout() == 1000
                && roundTrip(adv, AdvertiseSettings.CREATOR).getTimeout() == 1000, "advertise");
        System.out.println("ok BluetoothLeTest");
    }
}
