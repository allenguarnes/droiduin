package com.example.views;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Shader;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CalendarView;
import android.widget.DatePicker;
import android.widget.NumberPicker;
import android.widget.TimePicker;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;

import java.util.Calendar;

/**
 * Pickers without input: DatePicker in calendar and spinner mode (init, update, min/max date
 * clamping, first day of week, the date-changed callback), TimePicker in clock and spinner
 * mode (hour, minute, 24-hour mode, the time-changed callback), NumberPicker (value clamping,
 * wrapping, displayed values), CalendarView, and a ComposeShader pixel probe. Each picker is
 * also measured, laid out and drawn. One log line each.
 */
final class PickersCheck {
    private PickersCheck() {
    }

    static void run(MainActivity a) {
        View spinners = LayoutInflater.from(a).inflate(R.layout.pickers, null);
        datePicker(a, new DatePicker(a), "calendar");
        datePicker(a, (DatePicker) spinners.findViewById(R.id.date_spinner), "spinner");
        timePicker(a, new TimePicker(a), "clock");
        timePicker(a, (TimePicker) spinners.findViewById(R.id.time_spinner), "spinner");
        numberPicker(a);
        calendarView(a);
        composeShader(a);
    }

    private static void datePicker(MainActivity a, DatePicker p, String mode) {
        final StringBuilder events = new StringBuilder();
        p.init(2024, Calendar.FEBRUARY, 29, new DatePicker.OnDateChangedListener() {
            @Override
            public void onDateChanged(DatePicker view, int y, int m, int d) {
                events.append(' ').append(y).append('-').append(m + 1).append('-').append(d);
            }
        });
        StringBuilder sb = new StringBuilder("datePicker ").append(mode)
                .append(" init=").append(date(p));
        p.updateDate(2025, Calendar.MARCH, 3);
        sb.append(" updated=").append(date(p));
        Calendar min = Calendar.getInstance();
        min.clear();
        min.set(2025, Calendar.MARCH, 10);
        Calendar max = Calendar.getInstance();
        max.clear();
        max.set(2025, Calendar.APRIL, 20);
        p.setMinDate(min.getTimeInMillis());
        sb.append(" min=").append(date(p));
        p.updateDate(2025, Calendar.MAY, 5);
        p.setMaxDate(max.getTimeInMillis());
        sb.append(" max=").append(date(p));
        p.setFirstDayOfWeek(Calendar.MONDAY);
        sb.append(" firstDay=").append(p.getFirstDayOfWeek());
        sb.append(" events=").append(events.toString().trim().replace(' ', ','));
        sb.append(" drawn=").append(draw(a, p, "datepicker-" + mode));
        Log.d(MainActivity.TAG, sb.toString());
    }

    private static String date(DatePicker p) {
        return p.getYear() + "-" + (p.getMonth() + 1) + "-" + p.getDayOfMonth();
    }

    private static void timePicker(MainActivity a, TimePicker p, String mode) {
        final StringBuilder events = new StringBuilder();
        p.setIs24HourView(false);
        p.setHour(9);
        p.setMinute(5);
        p.setOnTimeChangedListener(new TimePicker.OnTimeChangedListener() {
            @Override
            public void onTimeChanged(TimePicker view, int hour, int minute) {
                events.append(',').append(hour).append(':').append(minute);
            }
        });
        StringBuilder sb = new StringBuilder("timePicker ").append(mode)
                .append(" time=").append(p.getHour()).append(':').append(p.getMinute())
                .append(" 24h=").append(p.is24HourView());
        p.setHour(21);
        p.setMinute(45);
        p.setHour(30);
        p.setIs24HourView(true);
        sb.append(" after=").append(p.getHour()).append(':').append(p.getMinute())
                .append(" 24h=").append(p.is24HourView())
                .append(" events=").append(events.length() > 0 ? events.substring(1) : "")
                .append(" drawn=").append(draw(a, p, "timepicker-" + mode));
        Log.d(MainActivity.TAG, sb.toString());
    }

    private static void numberPicker(MainActivity a) {
        NumberPicker p = new NumberPicker(a);
        final StringBuilder events = new StringBuilder();
        p.setOnValueChangedListener(new NumberPicker.OnValueChangeListener() {
            @Override
            public void onValueChange(NumberPicker picker, int oldVal, int newVal) {
                events.append(',').append(oldVal).append('>').append(newVal);
            }
        });
        p.setMinValue(1);
        p.setMaxValue(12);
        p.setValue(5);
        StringBuilder sb = new StringBuilder("numberPicker value=").append(p.getValue());
        p.setValue(40);
        sb.append(" clamped=").append(p.getValue());
        p.setValue(0);
        sb.append(',').append(p.getValue());
        sb.append(" wrap=").append(p.getWrapSelectorWheel());
        p.setWrapSelectorWheel(false);
        sb.append(',').append(p.getWrapSelectorWheel());
        p.setMaxValue(2);
        sb.append(" shortWrap=").append(p.getWrapSelectorWheel());
        p.setMaxValue(12);
        p.setWrapSelectorWheel(true);
        p.setDisplayedValues(new String[] {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul",
                "Aug", "Sep", "Oct", "Nov", "Dec"});
        p.setValue(3);
        sb.append(" displayed=").append(p.getDisplayedValues()[p.getValue() - 1])
                .append(" events=").append(events)
                .append(" drawn=").append(draw(a, p, "numberpicker"));
        Log.d(MainActivity.TAG, sb.toString());
    }

    private static void calendarView(MainActivity a) {
        CalendarView v = new CalendarView(a);
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2024, Calendar.JULY, 14);
        v.setDate(c.getTimeInMillis());
        c.setTimeInMillis(v.getDate());
        v.setFirstDayOfWeek(Calendar.SUNDAY);
        Log.d(MainActivity.TAG, "calendarView date=" + c.get(Calendar.YEAR) + "-"
                + (c.get(Calendar.MONTH) + 1) + "-" + c.get(Calendar.DAY_OF_MONTH)
                + " firstDay=" + v.getFirstDayOfWeek() + " drawn=" + draw(a, v, "calendarview"));
    }

    /**
     * Attaches {@code v} to the window for a moment (pickers' pagers fill only when attached),
     * measures it at most 360x480 dp, lays it out and draws it to a PNG; whether it has a size.
     */
    private static String draw(MainActivity a, View v, String name) {
        ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
        if (v.getParent() != null) {
            ((ViewGroup) v.getParent()).removeView(v);
        }
        content.addView(v);
        try {
            return drawAttached(a, v, name);
        } finally {
            content.removeView(v);
        }
    }

    private static String drawAttached(MainActivity a, View v, String name) {
        int w = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST);
        int h = View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.AT_MOST);
        v.measure(w, h);
        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(v.getWidth(), v.getHeight());
        c.drawColor(0xffffffff);
        v.draw(c);
        dl.endRecording();
        Debug.renderPng(dl, v.getWidth(), v.getHeight(), a.getCacheDir() + "/" + name + ".png");
        return v.getWidth() > 0 && v.getHeight() > 0 ? "true" : "empty";
    }

    /**
     * ComposeShader: a left-to-right red to blue gradient (dst) under a top-to-bottom
     * transparent to opaque green one (src), with SRC_OVER; magenta times cyan (MODULATE, as
     * a BlendMode); the gradients with a DST transfer mode (as an Xfermode) leave the red.
     */
    private static void composeShader(MainActivity a) {
        Shader dst = new LinearGradient(0, 0, 64, 0, 0xffff0000, 0xff0000ff,
                Shader.TileMode.CLAMP);
        Shader src = new LinearGradient(0, 0, 0, 64, 0x0000ff00, 0xff00ff00,
                Shader.TileMode.CLAMP);
        Paint over = new Paint();
        over.setShader(new ComposeShader(dst, src, PorterDuff.Mode.SRC_OVER));
        Paint multiply = new Paint();
        multiply.setShader(new ComposeShader(
                new LinearGradient(0, 0, 64, 0, 0xffff00ff, 0xffff00ff, Shader.TileMode.CLAMP),
                new LinearGradient(0, 0, 64, 0, 0xff00ffff, 0xff00ffff, Shader.TileMode.CLAMP),
                android.graphics.BlendMode.MODULATE));
        Paint dstOnly = new Paint();
        dstOnly.setShader(new ComposeShader(dst, src,
                new android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST)));
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(192, 64);
        c.drawColor(0xffffffff);
        c.drawRect(0, 0, 64, 64, over);
        c.translate(64, 0);
        c.drawRect(0, 0, 64, 64, multiply);
        c.translate(64, 0);
        c.drawRect(0, 0, 64, 64, dstOnly);
        dl.endRecording();
        String out = a.getCacheDir() + "/compose.png";
        Debug.renderPng(dl, 192, 64, out);
        Bitmap png = BitmapFactory.decodeFile(out);
        Log.d(MainActivity.TAG, "composeShader topLeft=" + hex(png.getPixel(0, 0))
                + " topRight=" + hex(png.getPixel(63, 0)) + " middle=" + hex(png.getPixel(32, 32))
                + " bottom=" + hex(png.getPixel(10, 63)) + " multiply=" + hex(png.getPixel(96, 32))
                + " dst=" + hex(png.getPixel(128, 63)));
    }

    private static String hex(int argb) {
        return Integer.toHexString(argb);
    }
}
