import android.graphics.Matrix;
import android.os.Parcel;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;

/**
 * MotionEvent history, transforms, axis names and InputEvent parcel round trips; InputDevice,
 * PointerIcon and MotionPredictor on a device without vibrators, sensors or prediction.
 */
public class InputEventTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static boolean near(float a, float b) {
        return Math.abs(a - b) < 1e-4f;
    }

    static MotionEvent twoPointers() {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = i + 3;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = 10 * (i + 1);
            coords[i].y = 100 * (i + 1);
            coords[i].pressure = 0.5f;
        }
        return MotionEvent.obtain(100, 110, MotionEvent.ACTION_MOVE, 2, props, coords, 0, 0, 1, 1,
                7, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    static void history() {
        MotionEvent ev = twoPointers();
        check(ev.getHistorySize() == 0, "no history at first");
        MotionEvent.PointerCoords[] next = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            next[i] = new MotionEvent.PointerCoords();
            next[i].x = 11 * (i + 1);
            next[i].y = 101 * (i + 1);
        }
        ev.addBatch(120, next, 0);
        ev.addBatch(130, 50, 60, 1, 1, 0);
        check(ev.getHistorySize() == 2, "two historical samples");
        check(ev.getHistoricalEventTime(0) == 110 && ev.getHistoricalEventTime(1) == 120,
                "historical times");
        check(ev.getEventTime() == 130, "current sample time");
        check(ev.getHistoricalX(0) == 10 && ev.getHistoricalY(1, 0) == 200, "first sample");
        check(ev.getHistoricalX(1, 1) == 22 && ev.getHistoricalY(1) == 101, "second sample");
        check(ev.getX() == 50 && ev.getY() == 60, "current sample");
        check(ev.getHistoricalPressure(0) == 0.5f, "historical pressure");
        ev.offsetLocation(5, -5);
        check(ev.getHistoricalX(0) == 15 && ev.getHistoricalY(0) == 95, "history is offset");
        MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
        ev.getHistoricalPointerCoords(1, 0, pc);
        check(pc.x == 25 && pc.y == 195, "historical pointer coords");
        boolean threw = false;
        try {
            ev.getHistoricalX(2);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "history position past the end throws");
        MotionEvent copy = MotionEvent.obtainNoHistory(ev);
        check(copy.getHistorySize() == 0 && copy.getX() == 55, "obtainNoHistory keeps current");
        check(MotionEvent.obtain(ev).getHistorySize() == 2, "obtain copies history");
    }

    static void transform() {
        MotionEvent ev = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10, 20, 0);
        ev.offsetLocation(1, 2);
        Matrix m = new Matrix();
        m.setScale(2, 3);
        ev.transform(m);
        check(ev.getX() == 22 && ev.getY() == 66, "scale applies after offset: " + ev);
        check(ev.getRawX() == 10 && ev.getRawY() == 20, "raw coordinates keep stored values");
        ev.setLocation(4, 6);
        check(near(ev.getX(), 4) && near(ev.getY(), 6), "setLocation after transform");

        MotionEvent rot = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10, 0, 0);
        Matrix r = new Matrix();
        r.setRotate(90);
        rot.transform(r);
        check(near(rot.getX(), 0) && near(rot.getY(), 10), "rotation moves the point");
        rot.addBatch(5, 0, 20, 1, 1, 0);
        check(near(rot.getHistoricalX(0), 0) && near(rot.getX(), 0) && near(rot.getY(), 20),
                "addBatch takes transformed coordinates");

        MotionEvent stick = MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 0.5f, 0.25f, 0);
        stick.setSource(InputDevice.SOURCE_JOYSTICK);
        stick.offsetLocation(100, 100);
        check(stick.getX() == 0.5f, "joystick axes ignore the transform");
    }

    static void axisNames() {
        check(MotionEvent.axisToString(MotionEvent.AXIS_X).equals("AXIS_X"), "AXIS_X name");
        check(MotionEvent.axisToString(MotionEvent.AXIS_RELATIVE_Y).equals("AXIS_RELATIVE_Y"),
                "AXIS_RELATIVE_Y name");
        check(MotionEvent.axisToString(30).equals("30"), "unnamed axis is numeric");
        check(MotionEvent.axisFromString("AXIS_GENERIC_3") == MotionEvent.AXIS_GENERIC_3,
                "axis from name");
        check(MotionEvent.axisFromString("42") == 42, "axis from number");
        check(MotionEvent.axisFromString("AXIS_NOPE") == -1, "unknown axis name");
    }

    static void parcel() {
        MotionEvent ev = twoPointers();
        ev.addBatch(120, 1, 2, 1, 1, KeyEvent.META_SHIFT_ON);
        ev.offsetLocation(3, 4);
        Parcel p = Parcel.obtain();
        ev.writeToParcel(p, 0);
        p.setDataPosition(0);
        MotionEvent back = (MotionEvent) InputEvent.CREATOR.createFromParcel(p);
        check(back.getPointerCount() == 2 && back.getPointerId(1) == 4, "pointers: " + back);
        check(back.getHistorySize() == 1 && back.getHistoricalX(1, 0) == 23, "history");
        check(back.getX() == 4 && back.getY() == 6, "current sample: " + back);
        check(back.getRawX() == 1, "raw coordinates");
        check(back.getDeviceId() == 7 && back.getSource() == InputDevice.SOURCE_TOUCHSCREEN
                && back.getDownTime() == 100 && back.getEventTime() == 120
                && back.getMetaState() == KeyEvent.META_SHIFT_ON
                && back.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER, "header fields");
        p.setDataPosition(0);
        check(MotionEvent.CREATOR.createFromParcel(p).getHistorySize() == 1, "MotionEvent.CREATOR");

        Parcel k = Parcel.obtain();
        new KeyEvent(5, 6, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A, 0).writeToParcel(k, 0);
        k.setDataPosition(0);
        KeyEvent key = (KeyEvent) InputEvent.CREATOR.createFromParcel(k);
        check(key.getKeyCode() == KeyEvent.KEYCODE_A && key.getAction() == KeyEvent.ACTION_UP,
                "KeyEvent through InputEvent.CREATOR");
    }

    static void devices() {
        InputDevice seat = InputDevice.getDevice(0);
        check(!seat.getVibrator().hasVibrator(), "no vibrator");
        check(seat.getVibratorManager().getVibratorIds().length == 0, "no vibrator ids");
        check(seat.getSensorManager().getSensorList(android.hardware.Sensor.TYPE_ALL).isEmpty(),
                "no device sensors");
        Parcel p = Parcel.obtain();
        seat.writeToParcel(p, 0);
        p.setDataPosition(0);
        InputDevice back = InputDevice.CREATOR.createFromParcel(p);
        check(back.getId() == 0 && back.getName().equals(seat.getName())
                && back.getSources() == seat.getSources()
                && back.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHSCREEN)
                        .getMax() == Short.MAX_VALUE, "InputDevice round trip");

        Parcel q = Parcel.obtain();
        android.view.PointerIcon hand = android.view.PointerIcon.getSystemIcon(
                new android.content.ContextWrapper(null), android.view.PointerIcon.TYPE_HAND);
        hand.writeToParcel(q, 0);
        q.setDataPosition(0);
        check(android.view.PointerIcon.CREATOR.createFromParcel(q) == hand,
                "system pointer icon round trip");

        android.view.MotionPredictor predictor = new android.view.MotionPredictor(null);
        predictor.record(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1, 1, 0));
        check(predictor.predict(16_000_000L) == null
                && !predictor.isPredictionAvailable(0, InputDevice.SOURCE_STYLUS),
                "no motion prediction");
    }

    public static void main(String[] args) {
        history();
        devices();
        transform();
        axisNames();
        parcel();
        System.out.println("ok InputEventTest");
    }
}
