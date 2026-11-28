import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.util.DisplayMetrics;
import android.os.LocaleList;
import android.util.TypedValue;
import android.view.View;

import droiduin.res.AppResources;

import org.xmlpull.v1.XmlPullParser;

import java.util.Arrays;
import java.util.Locale;

/**
 * Resources end to end: framework-res + hello.apk through the Java
 * Resources/Theme/TypedArray/XmlResourceParser stack and the Rust natives.
 * Args: framework-res.apk, hello.apk, then expected values from aapt2 dump:
 * the app's string/hello, framework color/holo_blue_light (#aarrggbb), and framework
 * string/cancel in values-in, values-iw and values-fr.
 */
public class ResTest {
    static final String ANDROID = "http://schemas.android.com/apk/res/android";
    static int failures;

    static void check(String what, Object got, Object want) {
        if (!String.valueOf(got).equals(String.valueOf(want))) {
            System.out.println("FAIL " + what + ": got " + got + ", want " + want);
            failures++;
        }
    }

    /** {@code text}'s spans by start: class, range and what they carry. */
    static String spans(CharSequence text) {
        if (!(text instanceof android.text.Spanned sp)) {
            return "not spanned: " + text.getClass().getName();
        }
        Object[] all = sp.getSpans(0, sp.length(), Object.class);
        Arrays.sort(all, (a, b) -> sp.getSpanStart(a) - sp.getSpanStart(b));
        StringBuilder out = new StringBuilder();
        for (Object o : all) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(o.getClass().getSimpleName()).append(' ').append(sp.getSpanStart(o))
                    .append('-').append(sp.getSpanEnd(o));
            if (o instanceof android.text.Annotation a) {
                out.append(' ').append(a.getKey()).append('=').append(a.getValue());
            } else if (o instanceof android.text.style.StyleSpan s) {
                out.append(' ').append(s.getStyle());
            } else if (o instanceof android.text.style.URLSpan u) {
                out.append(' ').append(u.getURL());
            } else if (o instanceof android.text.style.ForegroundColorSpan f) {
                out.append(' ').append(Integer.toHexString(f.getForegroundColor()));
            }
        }
        return out.toString();
    }

    static String hex(int v) {
        return "0x" + Integer.toHexString(v);
    }

    public static void main(String[] args) throws Exception {
        DisplayMetrics dm = new DisplayMetrics();
        dm.setToDefaults();
        dm.densityDpi = 320;
        dm.density = 2f;
        dm.scaledDensity = 2f;
        dm.widthPixels = 1280;
        dm.heightPixels = 800;
        dm.xdpi = dm.ydpi = 320;

        long t0 = System.nanoTime();
        Resources res = AppResources.load(args[1], args[0], dm);
        long loadUs = (System.nanoTime() - t0) / 1000;

        // App values and names.
        int hello = res.getIdentifier("hello", "string", "com.example.hello");
        check("getIdentifier(hello)", hex(hello), "0x7f020001");
        check("getIdentifier(full)", res.getIdentifier("com.example.hello:string/hello", null, null), hello);
        check("getIdentifier(@type/entry)", res.getIdentifier("@string/hello", null, "com.example.hello"), hello);
        check("getIdentifier(missing)", res.getIdentifier("nope", "string", "com.example.hello"), 0);
        // Droiduin's device overlay: a window has no status or navigation bar, so the heights
        // apps read by name (Instagram offsets its header by the status bar's) are zero.
        for (String bar : new String[] {"status_bar_height", "navigation_bar_height"}) {
            int id = res.getIdentifier(bar, "dimen", "android");
            check("getIdentifier(" + bar + ") found", id != 0, true);
            check(bar, res.getDimensionPixelSize(id), 0);
        }
        check("getString", res.getString(hello), args[2]);
        check("getText", res.getText(hello), args[2]);
        check("getText(plain) is a String", res.getText(hello) instanceof String, true);
        // A styled string comes back spanned, as AOSP's StringBlock.applyStyles makes it.
        int styled = res.getIdentifier("styled", "string", "com.example.hello");
        check("getString(styled)", res.getString(styled), "Tap here or bold u link red");
        check("getText(styled) spans", spans(res.getText(styled)),
                "Annotation 4-8 style=link, StyleSpan 12-16 1, UnderlineSpan 17-18,"
                + " URLSpan 19-23 https://example.com, ForegroundColorSpan 24-27 ffff0000");
        check("getResourceName", res.getResourceName(hello), "com.example.hello:string/hello");
        check("getResourcePackageName", res.getResourcePackageName(hello), "com.example.hello");
        check("getResourceTypeName", res.getResourceTypeName(hello), "string");
        check("getResourceEntryName", res.getResourceEntryName(hello), "hello");
        TypedValue tv = new TypedValue();
        res.getValue(hello, tv, true);
        check("getValue type", tv.type, TypedValue.TYPE_STRING);
        check("getValue cookie", tv.assetCookie, 2);
        check("getValue resourceId", hex(tv.resourceId), hex(hello));
        try {
            res.getString(0x7f02_0099);
            check("missing string throws", "no exception", "NotFoundException");
        } catch (Resources.NotFoundException expected) {
        }

        // Framework values (densityDpi 320, 640x400dp: normal, sw400dp).
        check("getColor(holo_blue_light)", hex(res.getColor(android.R.color.holo_blue_light, null)), args[3]);
        check("getDimensionPixelSize(app_icon_size 48dp)", res.getDimensionPixelSize(android.R.dimen.app_icon_size), 96);
        check("getDimension(thumbnail_height 192dp)", res.getDimension(android.R.dimen.thumbnail_height), 384.0f);
        check("getFraction(dialog_min_width_major 65%)", res.getFraction(android.R.dimen.dialog_min_width_major, 100, 100), 65.0f);
        check("getInteger(config_shortAnimTime)", res.getInteger(android.R.integer.config_shortAnimTime), 200);
        check("getBoolean(config_isHomeActivity...)", res.getIdentifier("android:bool/config_showMenuShortcutsWhenKeyboardPresent", null, null) != 0, true);
        check("getResourceName(framework)", res.getResourceName(android.R.color.holo_blue_light), "android:color/holo_blue_light");

        // Layout parsing.
        int layout = res.getIdentifier("com.example.hello:layout/activity_main", null, null);
        XmlResourceParser p = res.getLayout(layout);
        check("next START_DOCUMENT", p.next(), XmlPullParser.START_DOCUMENT);
        check("next START_TAG", p.next(), XmlPullParser.START_TAG);
        check("root name", p.getName(), "FrameLayout");
        check("root depth", p.getDepth(), 1);
        check("root attr count", p.getAttributeCount(), 2);
        check("layout_width", p.getAttributeIntValue(ANDROID, "layout_width", 0), -1);
        check("attr name", p.getAttributeName(0), "layout_width");
        check("attr ns", p.getAttributeNamespace(0), ANDROID);
        check("attr name resource", hex(p.getAttributeNameResource(0)), "0x10100f4");
        check("source res id", Resources.getAttributeSetSourceResId(p), layout);
        while (p.next() != XmlPullParser.START_TAG) {
        }
        check("child name", p.getName(), "TextView");
        check("child depth", p.getDepth(), 2);
        check("child attr count", p.getAttributeCount(), 5);
        check("textSize value", p.getAttributeValue(ANDROID, "textSize"), "24.0sp");
        check("textSize no-namespace", p.getAttributeValue(null, "textSize"), null);
        check("text resource", hex(p.getAttributeResourceValue(ANDROID, "text", 0)), hex(hello));
        check("layout_gravity", hex(p.getAttributeIntValue(ANDROID, "layout_gravity", 0)), "0x11");
        check("text value", p.getAttributeValue(ANDROID, "text"), "@" + hello);
        check("id attribute", p.getIdAttribute(), null);
        check("class attribute", p.getClassAttribute(), null);
        check("style attribute", p.getStyleAttribute(), 0);
        check("position", p.getPositionDescription(), "Binary XML file line #6");

        // obtainAttributes: XML only, references resolved.
        int[] plain = { android.R.attr.textSize, android.R.attr.text };
        TypedArray a = res.obtainAttributes(p, plain);
        check("obtainAttributes textSize px", a.getDimensionPixelSize(0, -1), 48);
        check("obtainAttributes text", a.getText(1), args[2]);
        check("obtainAttributes index count", a.getIndexCount(), 2);
        a.recycle();

        // Themes: Theme.Material.Light, TextView attrs via textViewStyle.
        Resources.Theme theme = res.newTheme();
        theme.applyStyle(android.R.style.Theme_Material_Light, true);
        int[] textView = {
            android.R.attr.textAppearance, android.R.attr.textSize,
            android.R.attr.textColor, android.R.attr.text,
        };
        a = theme.obtainStyledAttributes(p, textView, android.R.attr.textViewStyle, 0);
        check("textSize (XML 24sp)", a.getDimensionPixelSize(1, -1), 48);
        check("textSize source", hex(a.getSourceResourceId(1, 0)), hex(layout));
        check("text (XML @string)", a.getString(3), args[2]);
        check("textColor undefined", a.hasValue(2), false);
        int appearance = a.getResourceId(0, 0);
        check("textAppearance (?attr/textAppearanceSmall)", hex(appearance), hex(android.R.style.TextAppearance_Material_Small));
        check("textAppearance source", hex(a.getSourceResourceId(0, 0)), hex(android.R.style.Widget_TextView));
        check("index count", a.getIndexCount(), 3);
        a.recycle();

        int[] appearanceAttrs = { android.R.attr.textSize, android.R.attr.textColor };
        a = theme.obtainStyledAttributes(appearance, appearanceAttrs);
        check("appearance textSize (14sp)", a.getDimensionPixelSize(0, -1), 28);
        check("appearance textColor (?textColorTertiary, CSL)", hex(a.getColor(1, 0)), "0x8a000000");
        ColorStateList csl = a.getColorStateList(1);
        check("csl disabled (alpha 0.26)", hex(csl.getColorForState(new int[0], 0)), "0x24000000");
        check("csl enabled", hex(csl.getColorForState(new int[] { android.R.attr.state_enabled }, 0)), "0x8a000000");
        check("csl stateful", csl.isStateful(), true);
        a.recycle();

        check("resolveAttribute(colorAccent)", theme.resolveAttribute(android.R.attr.colorAccent, tv, true), true);
        check("colorAccent", hex(tv.data), "0xff008577");
        check("colorAccent type", tv.type, TypedValue.TYPE_INT_COLOR_ARGB8);
        check("resolveAttribute(unresolved)", theme.resolveAttribute(android.R.attr.colorAccent, tv, false), true);
        check("colorAccent ref", tv.type, TypedValue.TYPE_REFERENCE);
        check("resolveAttribute(missing)", theme.resolveAttribute(0x7f010099, tv, true), false);
        check("getExplicitStyle", theme.getExplicitStyle(p), 0);

        Resources.Theme copy = res.newTheme();
        copy.setTo(theme);
        check("setTo", copy.resolveAttribute(android.R.attr.colorAccent, tv, true) && tv.data == 0xff008577, true);

        // Density override: the variant for the asked density, at its own pixel size (AOSP
        // pretends it is the display's), here xxhdpi 96 px and mdpi 32 px at 320 dpi.
        check("getDrawable(ic_menu_add) xhdpi", res.getDrawable(android.R.drawable.ic_menu_add, null).getIntrinsicWidth(), 64);
        check("getDrawableForDensity(480) xxhdpi", res.getDrawableForDensity(android.R.drawable.ic_menu_add, 480, null).getIntrinsicWidth(), 96);
        check("getDrawableForDensity(160) mdpi", res.getDrawableForDensity(android.R.drawable.ic_menu_add, 160, null).getIntrinsicWidth(), 32);

        // Locales: Java's id/he are Android's legacy in/iw resource languages; of several
        // locales, the first one with resources (English counting) heads the configuration.
        Configuration lc = new Configuration(res.getConfiguration());
        lc.setLocale(Locale.forLanguageTag("id-ID"));
        res.updateConfiguration(lc, null);
        check("values-in for id-ID", res.getString(android.R.string.cancel), args[4]);
        lc.setLocale(Locale.forLanguageTag("he"));
        res.updateConfiguration(lc, null);
        check("values-iw for he", res.getString(android.R.string.cancel), args[5]);
        check("he is right-to-left", res.getConfiguration().getLayoutDirection(), View.LAYOUT_DIRECTION_RTL);
        lc.setLocales(LocaleList.forLanguageTags("tlh,fr-FR,en-US"));
        res.updateConfiguration(lc, null);
        check("first supported of tlh,fr-FR,en-US", res.getString(android.R.string.cancel), args[6]);
        check("picked locale heads the list", res.getConfiguration().getLocales().toLanguageTags(), "fr-FR,tlh,en-US");
        check("fr is left-to-right", res.getConfiguration().getLayoutDirection(), View.LAYOUT_DIRECTION_LTR);

        // Timing: AOSP TextView's styleable (framework attrs only), sorted.
        String[] names = TEXT_VIEW_ATTRS.split(" ");
        int[] attrs = new int[names.length];
        int n = 0;
        for (String name : names) {
            int id = res.getIdentifier(name, "attr", "android");
            if (id != 0) attrs[n++] = id;
        }
        attrs = Arrays.copyOf(attrs, n);
        Arrays.sort(attrs);
        for (int i = 0; i < 20000; i++) {
            theme.obtainStyledAttributes(p, attrs, android.R.attr.textViewStyle, 0).recycle();
        }
        int iters = 100000;
        long t1 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            theme.obtainStyledAttributes(p, attrs, android.R.attr.textViewStyle, 0).recycle();
        }
        double us = (System.nanoTime() - t1) / 1000.0 / iters;

        p.close();
        if (failures > 0) {
            System.out.println(failures + " failure(s)");
            System.exit(1);
        }
        System.out.printf("ok: resources (load %d us, obtainStyledAttributes %d attrs %.2f us)%n",
                loadUs, n, us);
    }

    static final String TEXT_VIEW_ATTRS = "bufferType text hint textColor textColorHighlight "
            + "searchResultHighlightColor focusedSearchResultHighlightColor textColorHint "
            + "textAppearance textSize textScaleX typeface textStyle textFontWeight fontFamily "
            + "textLocale textColorLink cursorVisible maxLines maxHeight lines height minLines "
            + "minHeight maxEms maxWidth ems width minEms minWidth gravity scrollHorizontally "
            + "password singleLine enabled selectAllOnFocus includeFontPadding maxLength "
            + "shadowColor shadowDx shadowDy shadowRadius autoLink linksClickable numeric digits "
            + "phoneNumber inputMethod capitalize autoText editable freezesText ellipsize "
            + "drawableTop drawableBottom drawableLeft drawableRight drawableStart drawableEnd "
            + "drawablePadding drawableTint drawableTintMode lineSpacingExtra "
            + "lineSpacingMultiplier lineHeight firstBaselineToTopHeight "
            + "lastBaselineToBottomHeight marqueeRepeatLimit inputType allowUndo imeOptions "
            + "privateImeOptions imeActionLabel imeActionId editorExtras textSelectHandleLeft "
            + "textSelectHandleRight textSelectHandle textEditPasteWindowLayout "
            + "textEditNoPasteWindowLayout textEditSidePasteWindowLayout "
            + "textEditSideNoPasteWindowLayout textEditSuggestionItemLayout "
            + "textEditSuggestionContainerLayout textEditSuggestionHighlightStyle "
            + "textCursorDrawable textIsSelectable textAllCaps elegantTextHeight "
            + "fallbackLineSpacing letterSpacing fontFeatureSettings fontVariationSettings "
            + "breakStrategy hyphenationFrequency lineBreakStyle lineBreakWordStyle "
            + "autoSizeTextType autoSizeStepGranularity autoSizePresetSizes autoSizeMinTextSize "
            + "autoSizeMaxTextSize justificationMode useBoundsForWidth "
            + "shiftDrawingOffsetForStartOverhang useLocalePreferredLineHeightForMinimum";
}
