package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * A TextView showing the current time (AOSP {@code TextClock}): {@code format24Hour} when
 * {@link android.text.format.DateFormat#is24HourFormat} says so, else {@code format12Hour},
 * each falling back to the other and then to the defaults, as AOSP. While attached it ticks on
 * the main looper at the next whole minute, or second when the format shows seconds. Time zone
 * changes from the host are not watched; {@link #setTimeZone} and {@link #refreshTime} are.
 */
public class TextClock extends TextView {
    @Deprecated public static final CharSequence DEFAULT_FORMAT_12_HOUR = "h:mm a";
    @Deprecated public static final CharSequence DEFAULT_FORMAT_24_HOUR = "H:mm";

    /** Sorted: format12Hour, format24Hour, timeZone. */
    private static final int[] ATTRS = {
        android.R.attr.format12Hour, android.R.attr.format24Hour, android.R.attr.timeZone,
    };

    private CharSequence mFormat12;
    private CharSequence mFormat24;
    private CharSequence mFormat;
    private boolean mHasSeconds;
    private String mTimeZone;
    private Calendar mTime;
    private boolean mAttached;

    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            onTimeChanged();
            scheduleTick();
        }
    };

    public TextClock(Context context) {
        this(context, null);
    }

    public TextClock(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TextClock(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public TextClock(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        final TypedArray a = context.obtainStyledAttributes(attrs, ATTRS, defStyleAttr,
                defStyleRes);
        try {
            mFormat12 = a.getText(0);
            mFormat24 = a.getText(1);
            mTimeZone = a.getString(2);
        } finally {
            a.recycle();
        }
        createTime(mTimeZone);
        chooseFormat();
    }

    private void createTime(String timeZone) {
        mTime = Calendar.getInstance(timeZone != null ? TimeZone.getTimeZone(timeZone)
                : TimeZone.getDefault());
    }

    public CharSequence getFormat12Hour() {
        return mFormat12;
    }

    public void setFormat12Hour(CharSequence format) {
        mFormat12 = format;
        chooseFormat();
        onTimeChanged();
    }

    public CharSequence getFormat24Hour() {
        return mFormat24;
    }

    public void setFormat24Hour(CharSequence format) {
        mFormat24 = format;
        chooseFormat();
        onTimeChanged();
    }

    public boolean is24HourModeEnabled() {
        return android.text.format.DateFormat.is24HourFormat(getContext());
    }

    public String getTimeZone() {
        return mTimeZone;
    }

    public void setTimeZone(String timeZone) {
        mTimeZone = timeZone;
        createTime(timeZone);
        onTimeChanged();
    }

    public void refreshTime() {
        onTimeChanged();
    }

    /** The format for the current 12/24-hour mode, falling back as AOSP's {@code abc}. */
    private void chooseFormat() {
        final CharSequence format = is24HourModeEnabled()
                ? first(mFormat24, mFormat12, DEFAULT_FORMAT_24_HOUR)
                : first(mFormat12, mFormat24, DEFAULT_FORMAT_12_HOUR);
        mFormat = format;
        mHasSeconds = hasSeconds(format);
        if (mAttached) {
            removeCallbacks(mTicker);
            scheduleTick();
        }
    }

    private static CharSequence first(CharSequence a, CharSequence b, CharSequence c) {
        return a != null ? a : b != null ? b : c;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mAttached) {
            mAttached = true;
            // AOSP re-reads the zone and mode on attach.
            createTime(mTimeZone);
            chooseFormat();
            onTimeChanged();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mAttached) {
            mAttached = false;
            removeCallbacks(mTicker);
        }
    }

    /** Posts the next tick at the next whole second or minute. */
    private void scheduleTick() {
        final long now = System.currentTimeMillis();
        final long unit = mHasSeconds ? 1000 : 60_000;
        postDelayed(mTicker, unit - now % unit);
    }

    private void onTimeChanged() {
        mTime.setTimeInMillis(System.currentTimeMillis());
        setText(format(mFormat, mTime));
    }

    // ponytail: own Android-pattern formatting because DateFormat.format is not implemented
    // yet; move to android.text.format.DateFormat.format once it is.

    /** Whether {@code format} has an unquoted {@code s} (AOSP {@code DateFormat.hasSeconds}). */
    private static boolean hasSeconds(CharSequence format) {
        boolean quoted = false;
        for (int i = 0; i < format.length(); i++) {
            final char c = format.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == 's' && !quoted) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code time} in Android's {@code DateFormat} pattern syntax through
     * {@link java.text.SimpleDateFormat}: the letters agree except Android's {@code k} (hour
     * 0-23, like {@code H}) and {@code A} (like {@code a}).
     */
    private CharSequence format(CharSequence format, Calendar time) {
        final StringBuilder pattern = new StringBuilder(format.length());
        boolean quoted = false;
        for (int i = 0; i < format.length(); i++) {
            char c = format.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && c == 'k') {
                c = 'H';
            } else if (!quoted && c == 'A') {
                c = 'a';
            }
            pattern.append(c);
        }
        final java.util.Locale locale = getResources().getConfiguration().getLocales().get(0);
        final java.text.SimpleDateFormat f;
        try {
            f = new java.text.SimpleDateFormat(pattern.toString(), locale);
        } catch (IllegalArgumentException e) {
            return format;
        }
        f.setTimeZone(time.getTimeZone());
        return f.format(time.getTime());
    }
}
