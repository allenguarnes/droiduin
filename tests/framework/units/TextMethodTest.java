import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.UnderlineSpan;
import android.text.method.DateKeyListener;
import android.text.method.DateTimeKeyListener;
import android.text.method.DialerKeyListener;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.SingleLineTransformationMethod;
import android.text.method.TimeKeyListener;

import java.util.Locale;

/** Transformation methods, the phone/date/time key listeners and TextUtils templates. */
public class TextMethodTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static void transformations() {
        SingleLineTransformationMethod single = SingleLineTransformationMethod.getInstance();
        check(single.getTransformation("a\nb\rc", null).toString().equals("a b﻿c"),
                "single line replaces line breaks");
        SpannableString spanned = new SpannableString("x\ny");
        UnderlineSpan span = new UnderlineSpan();
        spanned.setSpan(span, 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        CharSequence out = new SingleLineTransformationMethod().getTransformation(spanned, null);
        check(out.toString().equals("x y") && out instanceof Spanned
                && ((Spanned) out).getSpanEnd(span) == 3, "spans survive the transformation");
        check(HideReturnsTransformationMethod.getInstance().getTransformation("a\rb", null)
                .toString().equals("a﻿b"), "hide returns");
    }

    static void listeners() {
        DialerKeyListener dialer = DialerKeyListener.getInstance();
        check(dialer.getInputType() == InputType.TYPE_CLASS_PHONE, "dialer input type");
        check(DateKeyListener.getInstance(Locale.US).getInputType()
                == (InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE),
                "date input type");
        check(TimeKeyListener.getInstance(Locale.US).getInputType()
                == (InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME),
                "time input type");
        check(DateTimeKeyListener.getInstance(Locale.US).getInputType()
                == (InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_NORMAL),
                "date-time input type");
    }

    static void templates() {
        CharSequence t = android.text.TextUtils.expandTemplate("^1 owes ^2 ^^ ^", "Ada", "3");
        check(t.toString().equals("Ada owes 3 ^ ^"), "template " + t);
        String missing;
        try {
            android.text.TextUtils.expandTemplate("^3", "a");
            missing = "none";
        } catch (IllegalArgumentException e) {
            missing = e.getMessage();
        }
        check(missing.equals("template requests value ^3; only 1 provided"), missing);
    }

    public static void main(String[] args) {
        transformations();
        listeners();
        templates();
        System.out.println("ok TextMethodTest");
    }
}
