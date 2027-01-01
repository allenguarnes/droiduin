import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.BoringLayout;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.BulletSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.LineHeightSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TabStopSpan;
import android.text.style.UnderlineSpan;
import android.graphics.drawable.ColorDrawable;
import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Text end to end: shaping (kerning, bidi), the bundled Roboto, decorations, android.text
 * layouts and spans, checked through measurement, layout queries and pixel probes of rendered
 * PNGs; prints timings. Args: output directory.
 */
public class TextTest {
    static int failures;

    // Roboto-Regular.ttf (2048 units/em) advances at the default instance (wght 400).
    static final float ROBOTO_H = 1461, ROBOTO_O = 1168;

    public static void main(String[] args) throws Exception {
        roboto();
        android();
        androidLineWidths();
        androidBoundsForWidth();
        androidLineBreaking();
        androidFakeBold(new File(args[0], "fakebold.png"));
        shaping();
        layouts();
        dynamicLayout();
        reverse();
        fallbackSpacing();
        ellipsize();
        precomputed();
        segments();
        fontVariations(new File(args[0], "variations.png"));
        systemFonts();
        emoji(new File(args[0], "emoji.png"));
        render(new File(args[0], "text.png"));
        spans(new File(args[0], "spans.png"));
        bench();
        spanBench();
        if (failures > 0) {
            System.out.println("text: " + failures + " FAILED");
            System.exit(1);
        }
        System.out.println("text: all checks passed");
    }

    static void roboto() {
        // As on Android: text lays out at the size truncated to whole pixels (20) with each
        // advance rounded; linear text keeps the exact size (1 px per 100 units).
        Paint p = new Paint();
        p.setTextSize(20.48f);
        check("Roboto H advance " + p.measureText("H"),
                p.measureText("H") == Math.round(ROBOTO_H * 20 / 2048));
        check("Roboto o advance " + p.measureText("o"),
                p.measureText("o") == Math.round(ROBOTO_O * 20 / 2048));
        Paint linear = new Paint(p);
        linear.setLinearText(true);
        float[] lw = new float[1];
        linear.getTextWidths("H", lw);
        check("Roboto linear H advance " + lw[0], Math.abs(lw[0] - ROBOTO_H / 100) < 0.02f);
        p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        check("sans-serif is the default", p.measureText("Ho") == new Paint() {{
            setTextSize(20.48f);
        }}.measureText("Ho"));
        Paint bold = new Paint(p);
        bold.setTypeface(Typeface.DEFAULT_BOLD);
        Paint condensed = new Paint(p);
        condensed.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
        Paint medium = new Paint(p);
        medium.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        String s = "Hamburgefonstiv";
        // Large enough that whole-pixel advances keep the weights apart.
        for (Paint q : new Paint[] {p, bold, condensed, medium}) {
            q.setTextSize(48);
        }
        float regular = p.measureText(s);
        check("bold wider", bold.measureText(s) > regular);
        check("medium between", medium.measureText(s) > regular
                && medium.measureText(s) < bold.measureText(s));
        check("condensed narrower", condensed.measureText(s) < regular);
        Paint mono = new Paint(p);
        mono.setTypeface(Typeface.MONOSPACE);
        check("monospace widths equal", mono.measureText("iiii") == mono.measureText("WWWW"));
    }

    /**
     * Values an Android 15 (API 35) emulator measures for the same paints: 12 sp at 420 dpi
     * (31.5 px), 16 sp at 192 dpi (19.2 px), 12 and 14 sp at 192 dpi with letter spacing.
     */
    static void android() {
        String s = "Settings and privacy";
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(31.5f);
        Rect r = new Rect();
        p.getTextBounds(s, 0, s.length(), r);
        check("android: measureText " + p.measureText(s) + ", bounds " + r.toShortString(),
                p.measureText(s) == 278 && r.equals(new Rect(1, -24, 278, 7)));
        float[] w = new float[12];
        p.getTextWidths("Hello, World", w);
        check("android: widths, kerned W " + w[7], w[0] == 22 && w[1] == 16 && w[6] == 8
                && Math.abs(w[7] - 27.531f) < 0.002f && w[11] == 17);
        Paint.FontMetricsInt fm = p.getFontMetricsInt();
        check("android: font metrics int", fm.top == -34 && fm.ascent == -29
                && fm.descent == 8 && fm.bottom == 9);
        Paint bold = new Paint(p);
        bold.setTypeface(Typeface.DEFAULT_BOLD);
        check("android: bold " + bold.measureText(s), bold.measureText(s) == 283);
        Paint serif = new Paint(p);
        serif.setTypeface(Typeface.SERIF);
        check("android: serif " + serif.measureText(s), serif.measureText(s) == 301);
        Paint fake = new Paint(p);
        fake.setFakeBoldText(true);
        fake.getTextBounds(s, 0, s.length(), r);
        check("android: fake bold " + fake.measureText(s) + ", bounds " + r.toShortString(),
                fake.measureText(s) == 278 && r.equals(new Rect(1, -25, 279, 7)));
        Paint spaced = new Paint(p);
        spaced.setLetterSpacing(0.05f);
        check("android: letter spaced " + spaced.measureText(s), spaced.measureText(s) == 308);
        Paint ja = new Paint(p);
        ja.setTextLocale(java.util.Locale.JAPAN);
        String han = "\u4e2d\u6587\u6f22\u5b57\u65e5\u672c\u8a9e";
        check("android: Han " + ja.measureText(han), ja.measureText(han) == 217);
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setTextSize(19.2f);
        check("android: 19.2 px " + small.measureText(s), small.measureText(s) == 172);
        // minikin's summing order decides where the ceiling lands.
        small.setLetterSpacing(0.05f);
        small.setTextSize(14.4f);
        float a = small.measureText("iiiii lllll");
        small.setTextSize(16.8f);
        float b = small.measureText("iiiii lllll");
        check("android: spaced ceilings " + a + ", " + b, a == 41 && b == 52);
    }

    /**
     * Layout line widths an Android 15 emulator reports at 31.5 px: getLineWidth keeps trailing
     * spaces, getLineMax drops them except on the last line, and each line drops the letter
     * spacing outside its edges.
     */
    static void androidLineWidths() {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(31.5f);
        StaticLayout one = layout("Hello world   ", p, 1000);
        check("android: last line keeps trailing spaces " + one.getLineWidth(0) + ", "
                + one.getLineMax(0), one.getLineWidth(0) == 181 && one.getLineMax(0) == 181);
        StaticLayout two = layout("Hello world   foo bar baz", p, 260);
        check("android: getLineWidth with trailing spaces " + two.getLineWidth(0) + ", max "
                + two.getLineMax(0), two.getLineCount() == 2 && two.getLineEnd(0) == 18
                && two.getLineWidth(0) == 236 && two.getLineMax(0) == 228
                && two.getLineWidth(1) == 102);
        TextPaint spaced = new TextPaint(p);
        spaced.setLetterSpacing(0.1f);
        StaticLayout s = layout("Hello world foo bar baz qux", spaced, 300);
        check("android: letter-spaced lines " + s.getLineMax(0) + ", last " + s.getLineMax(1)
                + " (" + s.getLineWidth(0) + ")", s.getLineCount() == 2
                && Math.abs(s.getLineMax(0) - 255.4f) < 0.01f && s.getLineMax(1) == 191
                && Math.abs(s.getLineWidth(0) - 266.5f) < 0.01f);
        StaticLayout hello = layout("Hello", spaced, 1000);
        check("android: letter-spaced last line " + hello.getLineWidth(0) + ", desired "
                + Layout.getDesiredWidth("Hello", spaced),
                Math.abs(hello.getLineWidth(0) - 84.4f) < 0.01f
                && Math.abs(Layout.getDesiredWidth("Hello", spaced) - 84.4f) < 0.01f);
        // Negative letter spacing must not be subtracted twice at the line edges.
        TextPaint tight = new TextPaint(p);
        tight.setTextSize(48);
        tight.setLetterSpacing(-1.5f / 48f);
        int want = (int) Math.ceil(Layout.getDesiredWidth("6.71", tight));
        StaticLayout neg = layout("6.71", tight, want);
        check("negative letter-spaced fits desired width " + want + " lines=" + neg.getLineCount(),
                neg.getLineCount() == 1);
    }

    /**
     * useBoundsForWidth (on for targetSdk 35): widths cover glyphs overhanging their advances,
     * as an Android 15 emulator reports for 48 px serif and Roboto italics.
     */
    static void androidBoundsForWidth() {
        TextPaint it = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        it.setTextSize(48);
        it.setTypeface(Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        StaticLayout adv = layout("f", it, 1000);
        StaticLayout bounds = StaticLayout.Builder.obtain("f", 0, 1, it, 1000)
                .setUseBoundsForWidth(true).build();
        android.graphics.RectF box = bounds.computeDrawingBoundingBox();
        check("android: bounds for width, italic f " + adv.getLineWidth(0) + " -> "
                + bounds.getLineWidth(0) + ", box " + box.toShortString(),
                adv.getLineWidth(0) == 15 && bounds.getLineWidth(0) == 31
                && bounds.getLineMax(0) == 31
                && box.equals(new android.graphics.RectF(-7, 14, 24, 63)));
        BoringLayout.Metrics m = BoringLayout.isBoring("f", it,
                TextDirectionHeuristics.FIRSTSTRONG_LTR, false, null);
        check("android: boring drawing box " + m.width + " "
                + m.getDrawingBoundingBox().toShortString(), m.width == 15
                && m.getDrawingBoundingBox().equals(new android.graphics.RectF(-7, -37, 24, 12)));
        StaticLayout wrap = StaticLayout.Builder.obtain("half of jiff wolf fjord", 0, 23, it, 300)
                .setUseBoundsForWidth(true).build();
        check("android: bounds for width, wrapped " + wrap.getLineMax(0) + ", "
                + wrap.getLineWidth(0) + ", " + wrap.getLineMax(1), wrap.getLineCount() == 2
                && wrap.getLineMax(0) == 222 && wrap.getLineWidth(0) == 225
                && wrap.getLineMax(1) == 216);
        float desired = Layout.getDesiredWidthWithLimit("jff", 0, 3, it,
                TextDirectionHeuristics.FIRSTSTRONG_LTR, Float.MAX_VALUE, true);
        TextPaint roboto = new TextPaint(it);
        roboto.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.ITALIC));
        StaticLayout r = StaticLayout.Builder.obtain("f", 0, 1, roboto, 1000)
                .setUseBoundsForWidth(true).build();
        check("android: bounds for width, desired jff " + desired + ", Roboto italic f "
                + r.getLineWidth(0), desired == 60 && r.getLineWidth(0) == 20);
    }

    /**
     * Fake bold as Android's FreeType embolden draws it (size / 34 wider, rightwards and up):
     * the "l" stem's left edge, its ink across a row, and the ink box of "lHo", as an Android
     * 15 emulator draws them.
     */
    static void androidFakeBold(File out) throws Exception {
        // size, left ink column and coverage sum of the stem row, ink box (l, t, r, b).
        float[][] android = {
            {31.5f, 12, 3.639f, 12, 12, 57, 37},
            {48, 13, 5.588f, 13, 19, 82, 57},
        };
        for (float[] a : android) {
            float size = a[0];
            int w = (int) (size * 4) + 20, h = (int) (size * 1.6f) + 10;
            DisplayList dl = new DisplayList();
            Canvas c = dl.beginRecording(w, h);
            c.drawColor(Color.WHITE);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextSize(size);
            p.setColor(Color.BLACK);
            p.setFakeBoldText(true);
            int base = (int) (size * 1.2f);
            c.drawText("lHo", 10, base, p);
            dl.endRecording();
            Debug.renderPng(dl, w, h, out.getPath());
            BufferedImage img = ImageIO.read(out);
            int y = base - (int) (size * 0.25f);
            int x0 = 0;
            while ((img.getRGB(x0, y) & 0xFF) == 0xFF) {
                x0++;
            }
            float stem = 0;
            for (int x = x0; (img.getRGB(x, y) & 0xFF) != 0xFF; x++) {
                stem += (255 - (img.getRGB(x, y) & 0xFF)) / 255f;
            }
            int l = w, t = h, r = -1, b = -1;
            for (int yy = 0; yy < h; yy++) {
                for (int xx = 0; xx < w; xx++) {
                    if ((img.getRGB(xx, yy) & 0xFF) != 0xFF) {
                        l = Math.min(l, xx);
                        r = Math.max(r, xx);
                        t = Math.min(t, yy);
                        b = Math.max(b, yy);
                    }
                }
            }
            check("android: fake bold " + size + " px stem at " + x0 + ", " + stem + " px, ink "
                    + l + "," + t + "," + r + "," + b, x0 == a[1]
                    && Math.abs(stem - a[2]) < 0.15f
                    && l == a[3] && t == a[4] && r == a[5] && b == a[6]);
        }
    }

    static void shaping() {
        Paint p = new Paint();
        p.setTextSize(40);
        float av = p.measureText("AV"), a = p.measureText("A"), v = p.measureText("V");
        check("kerning: AV " + av + " < A+V " + (a + v), av < a + v - 0.5f);
        float[] w = new float[2];
        p.getTextWidths("AV", w);
        // measureText rounds the advance up to whole pixels (AOSP).
        float avRun = p.getRunAdvance("AV", 0, 2, 0, 2, false, 2);
        check("widths sum to the kerned advance",
                Math.abs(w[0] + w[1] - avRun) < 0.01f && av == (float) Math.ceil(avRun));

        // Font feature settings: turning kerning off restores A+V.
        Paint nokern = new Paint(p);
        nokern.setFontFeatureSettings("\"kern\" 0");
        check("kern off: " + nokern.measureText("AV"),
                Math.abs(nokern.measureText("AV") - (a + v)) < 0.01f);
        check("feature settings round-trip",
                "\"kern\" 0".equals(nokern.getFontFeatureSettings()));

        // Letter spacing: 0.1 em per cluster; measureText measures a whole line, without the
        // half spacing outside the first and last letter (minikin's line edges).
        Paint spaced = new Paint(p);
        spaced.setLetterSpacing(0.1f);
        check("letter spacing " + spaced.measureText("AV"),
                spaced.measureText("AV") == (float) Math.ceil(avRun + 4)
                        && Math.abs(spaced.getRunAdvance("AV", 0, 2, 0, 2, false, 2)
                                - (avRun + 2 * 4)) < 0.01f);

        // Bidi: a Hebrew run's first logical char is on the right.
        String he = "\u05E9\u05D5\u05D5\u05D5"; // shin, vav x3
        float total = p.getRunAdvance(he, 0, 4, 0, 4, true, 4);
        float afterFirst = p.getRunAdvance(he, 0, 4, 0, 4, true, 1);
        check("rtl run advance", total > 0 && afterFirst > 0 && afterFirst < total);
        check("offset for advance", p.getOffsetForAdvance(he, 0, 4, 0, 4, true, 0) == 0
                && p.getOffsetForAdvance(he, 0, 4, 0, 4, true, total) == 4);

        check("underline metrics", p.getUnderlinePosition() > 0
                && p.getUnderlineThickness() > 0 && p.getStrikeThruPosition() < 0);
        TextPaint tp = new TextPaint(p);
        tp.underlineColor = Color.RED;
        tp.underlineThickness = 7;
        check("TextPaint custom underline thickness", tp.getUnderlineThickness() == 7);
    }

    static TextPaint textPaint() {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(30);
        return p;
    }

    /**
     * Fallback line spacing: the text metrics of a run cover every font it is drawn with
     * (fallback fonts from the host's fontconfig, so a CJK char may or may not be taller here);
     * lines and boring layouts use them only with fallback line spacing on.
     */
    static void fallbackSpacing() {
        TextPaint p = textPaint();
        Paint.FontMetricsInt fm = p.getFontMetricsInt();
        Paint.FontMetricsInt latin = new Paint.FontMetricsInt();
        p.getFontMetricsInt("Hello", 0, 5, 0, 5, false, latin);
        check("latin extent is the primary font's", latin.ascent == fm.ascent
                && latin.descent == fm.descent && latin.top == fm.top);
        String mixed = "Hi \u6f22\u5b57 x";
        Paint.FontMetricsInt e = new Paint.FontMetricsInt();
        p.getFontMetricsInt(mixed, 0, mixed.length(), 0, mixed.length(), false, e);
        check("mixed extent covers the primary font", e.ascent <= fm.ascent
                && e.descent >= fm.descent && e.top <= e.ascent && e.bottom >= e.descent);
        System.out.println("  fallback extent " + e.ascent + "," + e.descent + " primary "
                + fm.ascent + "," + fm.descent);
        for (CharSequence text : new CharSequence[] {mixed, spanned(mixed)}) {
            StaticLayout on = StaticLayout.Builder.obtain(text, 0, text.length(), p, 1000)
                    .setUseLineSpacingFromFallbacks(true).setIncludePad(false).build();
            StaticLayout off = StaticLayout.Builder.obtain(text, 0, text.length(), p, 1000)
                    .setUseLineSpacingFromFallbacks(false).setIncludePad(false).build();
            check("fallback line uses the extent (" + text.getClass().getSimpleName() + ")",
                    on.getLineAscent(0) == e.ascent && on.getLineDescent(0) == e.descent);
            check("primary line without fallback spacing", off.getLineAscent(0) == fm.ascent
                    && off.getLineDescent(0) == fm.descent);
        }
        android.text.BoringLayout.Metrics boring = android.text.BoringLayout.isBoring(mixed, p,
                android.text.TextDirectionHeuristics.LTR, true, null);
        check("boring metrics with fallback spacing", boring != null
                && boring.ascent == e.ascent && boring.descent == e.descent);
    }

    /**
     * Font variation settings: Roboto's weight axis widens measured and drawn text, the paint's
     * typeface becomes the varied one (which Compose reads back), and settings stack over it;
     * axes the typeface lacks are refused, malformed settings throw; clearing keeps the varied
     * typeface, as on Android 15 (measured on the emulator), until another is set.
     */
    static void fontVariations(File out) throws Exception {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(40);
        String s = "Weight";
        float regular = p.measureText(s);
        check("wght accepted", p.setFontVariationSettings("'wght' 900"));
        float heavy = p.measureText(s);
        check("wght 900 wider: " + regular + " -> " + heavy, heavy > regular + 2);
        Typeface varied = p.getTypeface();
        check("varied typeface", varied != null && varied != Typeface.DEFAULT
                && varied.getWeight() == 400);
        Paint reader = new Paint(Paint.ANTI_ALIAS_FLAG);
        reader.setTextSize(40);
        reader.setTypeface(varied);
        check("varied typeface measures heavy", reader.measureText(s) == heavy);
        reader.setFontVariationSettings("'wdth' 75");
        Paint both = new Paint(Paint.ANTI_ALIAS_FLAG);
        both.setTextSize(40);
        both.setFontVariationSettings("'wght' 900, 'wdth' 75");
        check("settings stack: " + reader.measureText(s) + " == " + both.measureText(s),
                reader.measureText(s) == both.measureText(s) && reader.measureText(s) < heavy);
        check("copy keeps variation", new Paint(p).measureText(s) == heavy);
        check("unknown axis refused", !p.setFontVariationSettings("'zzzz' 1")
                && "'wght' 900".equals(p.getFontVariationSettings()));
        Paint mono = new Paint();
        mono.setTypeface(Typeface.MONOSPACE);
        check("static font refuses axes", !mono.setFontVariationSettings("'wght' 900"));
        boolean threw = false;
        try {
            p.setFontVariationSettings("wght 900");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("malformed settings throw", threw);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(300, 120);
        c.drawColor(Color.WHITE);
        p.setColor(Color.BLACK);
        c.drawText(s, 10, 50, p);
        p.setFontVariationSettings(null);
        check("cleared keeps the axes", p.measureText(s) == heavy
                && p.getFontVariationSettings() == null);
        p.setTypeface(Typeface.DEFAULT);
        check("default again", p.measureText(s) == regular);
        c.drawText(s, 10, 110, p);
        dl.endRecording();
        Debug.renderPng(dl, 300, 120, out.getPath());
        BufferedImage img = ImageIO.read(out);
        int heavyInk = ink(img, 0, 60), regularInk = ink(img, 60, 120);
        check("heavy draws more ink: " + heavyInk + " > " + regularInk,
                heavyInk > regularInk * 13 / 10);
    }

    /**
     * Emoji presentation as on Android: emoji (Emoji_Presentation, a VS16 selector, ZWJ,
     * modifier, keycap and flag sequences, and emoji the primary font lacks) draw from the
     * color emoji font, each sequence as one glyph; VS15 asks for a text glyph. Pixel checks
     * run only when the host has a color emoji font ({@code droiduin.test.colorEmoji}).
     */
    static void emoji(File out) throws Exception {
        String[][] rows = {
            // text, expected: "c" color, "t" text (no color), "-" either, then the number of
            // clusters.
            {"\u2764", "c", "1"}, {"\ud83d\ude4c", "c", "1"}, {"\ud83d\udd25", "c", "1"},
            {"\ud83d\udc4f", "c", "1"}, {"\ud83d\ude22", "c", "1"}, {"\ud83d\ude0d", "c", "1"},
            {"\ud83d\ude2e", "c", "1"}, {"\ud83d\ude02", "c", "1"},
            {"\u2764\ufe0f", "c", "1"}, {"\u263a", "c", "1"}, {"\u263a\ufe0f", "c", "1"},
            {"\u263a\ufe0e", "t", "1"},
            // Family (Noto draws it in gray: no color check), rainbow flag.
            {"\ud83d\udc68\u200d\ud83d\udc69\u200d\ud83d\udc67", "-", "1"},
            {"\ud83c\udff3\ufe0f\u200d\ud83c\udf08", "c", "1"},
            {"\ud83d\udc4d\ud83c\udffd", "c", "1"}, {"\ud83c\uddf5\ud83c\udded", "c", "1"},
            {"1\ufe0f\u20e3", "c", "1"}, {"a\u2764\ufe0fb", "c", "3"},
        };
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(40);
        p.setColor(Color.BLACK);
        int cell = 100;
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(cell * rows.length, cell);
        c.drawColor(Color.WHITE);
        float em = p.measureText("\ud83d\ude02");
        for (int i = 0; i < rows.length; i++) {
            String s = rows[i][0];
            c.save();
            c.clipRect(i * cell, 0, (i + 1) * cell, cell);
            c.drawText(s, i * cell + 5, 45, p);
            c.restore();
            int glyphs = glyphCount(p, s);
            check("emoji " + i + " shapes as " + rows[i][2] + " cluster(s): " + glyphs,
                    glyphs == Integer.parseInt(rows[i][2]));
        }
        dl.endRecording();
        Debug.renderPng(dl, cell * rows.length, cell, out.getPath());
        if (!Boolean.getBoolean("droiduin.test.colorEmoji")) {
            System.out.println("skip: no color emoji font, pixel checks skipped");
            return;
        }
        BufferedImage img = ImageIO.read(out);
        for (int i = 0; i < rows.length; i++) {
            if (rows[i][1].equals("-")) {
                continue;
            }
            int colored = colored(img, i * cell, (i + 1) * cell);
            boolean color = colored > 40;
            check("emoji " + i + " " + (rows[i][1].equals("c") ? "color" : "text") + " ("
                    + colored + " colored px)", color == rows[i][1].equals("c"));
        }
        check("emoji width " + em, em > 30 && em < 70);
    }

    /** Clusters in {@code s} with a non-zero advance, as Paint reports them. */
    static int glyphCount(Paint p, String s) {
        float[] adv = new float[s.length()];
        p.getTextRunAdvances(s.toCharArray(), 0, s.length(), 0, s.length(), false, adv, 0);
        int n = 0;
        for (float a : adv) {
            if (a > 0) {
                n++;
            }
        }
        return n;
    }

    /** Saturated pixels in columns {@code [left, right)}. */
    static int colored(BufferedImage img, int left, int right) {
        int n = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = left; x < right; x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xff, g = (rgb >> 8) & 0xff, b = rgb & 0xff;
                if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 60) {
                    n++;
                }
            }
        }
        return n;
    }

    /** Dark pixels in rows {@code [top, bottom)}. */
    static int ink(BufferedImage img, int top, int bottom) {
        int n = 0;
        for (int y = top; y < bottom; y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) & 0xff) < 128) {
                    n++;
                }
            }
        }
        return n;
    }

    /** {@code text} with a span that does not affect metrics. */
    static CharSequence spanned(String text) {
        android.text.SpannableString s = new android.text.SpannableString(text);
        s.setSpan(new android.text.style.ForegroundColorSpan(0xffff0000), 0, 2, 0);
        return s;
    }

    /** DynamicLayout lays its Spannable out again after edits and UpdateLayout span changes. */
    /**
     * SystemFonts.getAvailableFonts: the bundled Roboto at every fonts.xml style, every file
     * readable, and a font built back from one of them.
     */
    static void systemFonts() throws Exception {
        long t0 = System.nanoTime();
        java.util.Set<android.graphics.fonts.Font> fonts =
                android.graphics.fonts.SystemFonts.getAvailableFonts();
        long t1 = System.nanoTime();
        System.out.printf("system fonts: %d in %.1f ms%n", fonts.size(), (t1 - t0) / 1e6);
        int roboto = 0;
        boolean readable = true;
        for (android.graphics.fonts.Font f : fonts) {
            File file = f.getFile();
            readable &= file != null && file.canRead();
            if (file != null && file.getName().equals("Roboto-Regular.ttf")) {
                roboto++;
            }
        }
        check("system fonts: 36 Roboto styles (" + roboto + ")", roboto == 36);
        check("system fonts: every file readable", readable);
        check("system fonts: cached", android.graphics.fonts.SystemFonts.getAvailableFonts() == fonts);
        android.graphics.fonts.Font last = null;
        for (android.graphics.fonts.Font f : fonts) {
            last = f;
        }
        android.graphics.fonts.Font built = new android.graphics.fonts.Font.Builder(last.getFile())
                .setTtcIndex(last.getTtcIndex()).build();
        check("system fonts: Font.Builder(file) builds " + last, built.getFile().equals(last.getFile()));
        // The other sources read natively: a descriptor range and a stream give the same face.
        byte[] bytes;
        try {
            bytes = java.nio.file.Files.readAllBytes(last.getFile().toPath());
            try (android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(
                    last.getFile(), android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                android.graphics.fonts.Font range = new android.graphics.fonts.Font.Builder(pfd, 0,
                        bytes.length).setTtcIndex(last.getTtcIndex()).build();
                android.graphics.Typeface streamed = android.graphics.Typeface.fromFont(
                        new java.io.ByteArrayInputStream(bytes), 0, -1, last.getTtcIndex(), null,
                        -1, -1);
                check("system fonts: Font.Builder(pfd range) and a stream build " + last,
                        range.getStyle().equals(built.getStyle())
                        && streamed.getWeight() == built.getStyle().getWeight());
            }
            boolean threw = false;
            try (android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(
                    last.getFile(), android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                new android.graphics.fonts.Font.Builder(pfd, 0, bytes.length + 1).build();
            } catch (java.io.IOException e) {
                threw = true;
            }
            check("system fonts: Font.Builder past the file's end throws", threw);
        } catch (java.io.IOException e) {
            check("system fonts: font sources " + e, false);
        }
    }

    static void dynamicLayout() {
        TextPaint p = textPaint();
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("aaa");
        int w = (int) Math.ceil(p.measureText("aaa bbb")) + 1;
        android.text.DynamicLayout l = android.text.DynamicLayout.Builder.obtain(sb, p, w)
                .setIncludePad(false).build();
        check("dynamic: 1 line", l.getLineCount() == 1 && l.getLineEnd(0) == 3);
        sb.append(" bbb ccc");
        check("dynamic: reflows after append " + l.getLineCount(), l.getLineCount() == 2
                && l.getLineStart(1) == 8 && l.getText() == sb);
        StaticLayout s = StaticLayout.Builder.obtain(sb, 0, sb.length(), p, w)
                .setIncludePad(false).build();
        check("dynamic: matches static", l.getHeight() == s.getHeight()
                && l.getLineWidth(0) == s.getLineWidth(0));
        sb.delete(3, sb.length());
        check("dynamic: reflows after delete", l.getLineCount() == 1 && l.getLineEnd(0) == 3);
        int h = l.getHeight();
        sb.setSpan(new RelativeSizeSpan(2f), 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        check("dynamic: reflows for a metric span", l.getHeight() > h);
    }

    /** TextUtils.getReverse mirrors and reverses; AndroidCharacter mirrors from Unicode data. */
    @SuppressWarnings("deprecation")
    static void reverse() {
        CharSequence r = TextUtils.getReverse("x(a<b]", 1, 6);
        check("getReverse " + r, r.length() == 5 && r.toString().equals("[b>a)")
                && r.charAt(0) == '[');
        check("getMirror", android.text.AndroidCharacter.getMirror('\u2264') == '\u2265'
                && android.text.AndroidCharacter.getMirror('a') == 'a'
                && android.text.AndroidCharacter.getMirror('\u00BB') == '\u00AB');
        byte[] dirs = new byte[3];
        android.text.AndroidCharacter.getDirectionalities("a\u05D0".toCharArray(), dirs, 2);
        check("getDirectionalities", dirs[0] == Character.DIRECTIONALITY_LEFT_TO_RIGHT
                && dirs[1] == Character.DIRECTIONALITY_RIGHT_TO_LEFT);
    }

    static void layouts() {
        TextPaint p = textPaint();
        Paint.FontMetricsInt fm = p.getFontMetricsInt();

        // Greedy breaking at a known width: "aaa bbb " | "ccc".
        String t = "aaa bbb ccc";
        int w = (int) Math.ceil(p.measureText("aaa bbb")) + 1;
        StaticLayout l = StaticLayout.Builder.obtain(t, 0, t.length(), p, w).build();
        check("2 lines: " + l.getLineCount(), l.getLineCount() == 2);
        check("break after bbb", l.getLineStart(1) == 8 && l.getLineEnd(1) == 11);
        check("line max excludes the trailing space, line width keeps it",
                Math.abs(l.getLineMax(0) - p.measureText("aaa bbb")) < 0.01f
                && Math.abs(l.getLineWidth(0) - p.measureText("aaa bbb ")) < 0.01f);
        check("line for offset/vertical", l.getLineForOffset(9) == 1
                && l.getLineForVertical(l.getLineTop(1) + 1) == 1
                && l.getLineForVertical(-5) == 0);
        int pad = fm.top - fm.ascent;
        check("includePad top padding", l.getTopPadding() == pad
                && l.getLineTop(1) == fm.descent - fm.top
                && l.getHeight() == (fm.descent - fm.top) + (fm.bottom - fm.ascent));
        check("baseline", l.getLineBaseline(0) == -fm.top);
        check("primary horizontal", l.getPrimaryHorizontal(0) == 0
                && Math.abs(l.getPrimaryHorizontal(4) - p.measureText("aaa ")) < 0.01f);
        check("offset for horizontal", l.getOffsetForHorizontal(0, 1) == 0
                && l.getOffsetForHorizontal(0, p.measureText("aaa ") + 1) == 4
                && l.getOffsetForHorizontal(1, 10000) == 11);
        // Selection and cursor paths: one line's run, then a selection across the break
        // (first line to the layout's width, second line from 0); an empty range is empty.
        android.graphics.Path sel = new android.graphics.Path();
        android.graphics.RectF b = new android.graphics.RectF();
        l.getSelectionPath(5, 7, sel);
        sel.computeBounds(b, true);
        check("selection path one line " + b, Math.abs(b.left - p.measureText("aaa b")) < 0.01f
                && Math.abs(b.right - p.measureText("aaa bbb")) < 0.01f && b.top == 0
                && b.bottom == l.getLineBottom(0));
        l.getSelectionPath(9, 5, sel);
        sel.computeBounds(b, true);
        check("selection path two lines " + b, Math.abs(b.left) < 0.01f && b.right == w
                && b.top == 0 && b.bottom == l.getLineBottom(1));
        l.getSelectionPath(4, 4, sel);
        check("selection path empty", sel.isEmpty());
        l.getCursorPath(4, sel, "");
        sel.computeBounds(b, true);
        check("cursor path " + b, Math.abs(b.left - (p.measureText("aaa ") - 0.5f)) < 0.01f
                && b.width() == 0 && b.top == 0 && b.bottom == l.getLineBottom(0));

        // Spacing: multiplier 2 doubles every line but the last; no padding.
        StaticLayout sp = StaticLayout.Builder.obtain(t, 0, t.length(), p, w)
                .setLineSpacing(0, 2f).setIncludePad(false).build();
        int lh = fm.descent - fm.ascent;
        check("spacing mult: " + sp.getLineTop(1) + " vs " + 2 * lh, sp.getLineTop(1) == 2 * lh
                && sp.getHeight() == 3 * lh);

        // Paragraphs and the empty line after a final line feed.
        String paras = "one\ntwo\n";
        StaticLayout pl = StaticLayout.Builder.obtain(paras, 0, paras.length(), p, 1000).build();
        check("paragraph lines: " + pl.getLineCount(), pl.getLineCount() == 3
                && pl.getLineStart(1) == 4 && pl.getLineStart(2) == 8);

        // A word wider than the line breaks between characters.
        String longWord = "abcdefghijklmnopqrstuvwxyz";
        StaticLayout lw = StaticLayout.Builder.obtain(longWord, 0, 26, p, 100).build();
        check("desperate breaks: " + lw.getLineCount(), lw.getLineCount() > 2
                && lw.getLineWidth(0) <= 100);

        // High quality balances where greedy leaves a short last line.
        String hq = "aa bb cc dd ee ff gg hh ii jj kk";
        int hw = (int) p.measureText("aa bb cc dd ee ff");
        StaticLayout greedy = StaticLayout.Builder.obtain(hq, 0, hq.length(), p, hw).build();
        StaticLayout good = StaticLayout.Builder.obtain(hq, 0, hq.length(), p, hw)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
        check("high quality same line count", greedy.getLineCount() == good.getLineCount());
        check("high quality evens lines", Math.abs(good.getLineWidth(0) - good.getLineWidth(1))
                <= Math.abs(greedy.getLineWidth(0) - greedy.getLineWidth(1)));

        // Ellipsize END on one line.
        String longText = "The quick brown fox jumps over the lazy dog";
        int ew = (int) p.measureText("The quick brown");
        StaticLayout end = StaticLayout.Builder.obtain(longText, 0, longText.length(), p, ew)
                .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END).build();
        int es = end.getEllipsisStart(0), ec = end.getEllipsisCount(0);
        check("END ellipsis: lines " + end.getLineCount() + " start " + es + " count " + ec,
                end.getLineCount() == 1 && ec > 0 && es + ec == longText.length());
        check("ellipsis char", end.getText().charAt(es) == '\u2026'
                && end.getText().charAt(es + 1) == '\uFEFF');
        check("END fits", end.getLineWidth(0) <= ew + 0.01f);

        StaticLayout start = StaticLayout.Builder.obtain(longText, 0, longText.length(), p, ew)
                .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.START).build();
        check("START ellipsis", start.getEllipsisStart(0) == 0 && start.getEllipsisCount(0) > 0);
        StaticLayout mid = StaticLayout.Builder.obtain(longText, 0, longText.length(), p, ew)
                .setMaxLines(1).setEllipsize(TextUtils.TruncateAt.MIDDLE).build();
        int ms = mid.getEllipsisStart(0), mc = mid.getEllipsisCount(0);
        check("MIDDLE ellipsis " + ms + "+" + mc, ms > 0 && mc > 0
                && ms + mc < longText.length());

        // maxLines 2 with END: the second line ellipsizes the rest.
        StaticLayout two = StaticLayout.Builder.obtain(longText, 0, longText.length(), p, ew)
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
        check("maxLines 2: " + two.getLineCount(), two.getLineCount() == 2
                && two.getEllipsisCount(0) == 0 && two.getEllipsisCount(1) > 0
                && two.getLineEnd(1) == longText.length());

        // maxLines without ellipsizing: every line is generated (AOSP generate(); "Read more"
        // checks getLineCount() > maxLines), and only the last line goes without line spacing
        // and gets the bottom padding.
        String four = "1\n2\n3\n4";
        StaticLayout capped = StaticLayout.Builder.obtain(four, 0, four.length(), p, 400)
                .setMaxLines(2).setLineSpacing(10, 1).build();
        StaticLayout uncapped = StaticLayout.Builder.obtain(four, 0, four.length(), p, 400)
                .setLineSpacing(10, 1).build();
        check("maxLines without ellipsis: " + capped.getLineCount() + " lines, height "
                + capped.getHeight() + " vs " + uncapped.getHeight(),
                capped.getLineCount() == 4 && capped.getHeight() == uncapped.getHeight()
                && capped.getLineBottom(1) - capped.getLineBottom(1, false) == 10
                && capped.getLineBottom(3) == capped.getLineBottom(3, false));

        // Minikin's desperate-break score: high quality breaks inside a word as few times as it
        // can, so a short word stays alone before a word almost two lines long rather than
        // starting it (which would need a second break inside the word).
        float mw = p.measureText("m");
        int dw = 200;
        StringBuilder twoLineWord = new StringBuilder("ab ");
        for (int i = 0; i < (int) (1.9f * dw / mw); i++) {
            twoLineWord.append('m');
        }
        StaticLayout desperate = StaticLayout.Builder.obtain(twoLineWord, 0, twoLineWord.length(), p,
                dw).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
        check("fewest desperate breaks: " + desperate.getLineCount() + " lines, first ends at "
                + desperate.getLineEnd(0), desperate.getLineEnd(0) == 3
                && desperate.getLineCount() == 3);

        // Alignment.
        StaticLayout center = StaticLayout.Builder.obtain("ab", 0, 2, p, 400)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        float ab = p.measureText("ab");
        check("center", Math.abs(center.getLineLeft(0) - (float) Math.floor((400 - ab) / 2)) < 1);
        StaticLayout opp = StaticLayout.Builder.obtain("ab", 0, 2, p, 400)
                .setAlignment(Layout.Alignment.ALIGN_OPPOSITE).build();
        check("opposite", Math.abs(opp.getLineRight(0) - 400) < 0.01f);

        // RTL paragraph: normal alignment is right; first char is rightmost.
        String he = "\u05E9\u05DC\u05D5\u05DD \u05E2\u05D5\u05DC\u05DD";
        StaticLayout rtl = StaticLayout.Builder.obtain(he, 0, he.length(), p, 400).build();
        check("rtl paragraph", rtl.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT
                && Math.abs(rtl.getLineRight(0) - 400) < 0.01f && rtl.isRtlCharAt(0));
        check("rtl primary horizontal: " + rtl.getPrimaryHorizontal(0) + " > "
                + rtl.getPrimaryHorizontal(1),
                rtl.getPrimaryHorizontal(0) > rtl.getPrimaryHorizontal(1));
        StaticLayout ltr = StaticLayout.Builder.obtain(he, 0, he.length(), p, 400)
                .setTextDirection(TextDirectionHeuristics.LTR).build();
        check("forced LTR paragraph", ltr.getParagraphDirection(0) == Layout.DIR_LEFT_TO_RIGHT
                && ltr.getLineLeft(0) == 0);

        // Mixed: Latin then Hebrew in an LTR paragraph keeps the Latin on the left.
        String mixed = "abc " + he;
        StaticLayout mx = StaticLayout.Builder.obtain(mixed, 0, mixed.length(), p, 1000).build();
        check("mixed runs", mx.getPrimaryHorizontal(0) == 0 && !mx.isRtlCharAt(0)
                && mx.isRtlCharAt(5) && mx.getPrimaryHorizontal(4) > mx.getPrimaryHorizontal(5));

        // BoringLayout.
        BoringLayout.Metrics m = BoringLayout.isBoring("Hello", p);
        check("boring", m != null && m.width == (int) Math.ceil(p.measureText("Hello")));
        check("not boring", BoringLayout.isBoring("a\nb", p) == null
                && BoringLayout.isBoring(he, p) == null);
        BoringLayout bl = BoringLayout.make("Hello", p, 200, Layout.Alignment.ALIGN_NORMAL, 1, 0,
                m, true);
        check("boring layout", bl.getLineCount() == 1 && bl.getHeight() == fm.bottom - fm.top
                && bl.getLineBaseline(0) == -fm.top && bl.getLineMax(0) == m.width);
        BoringLayout be = BoringLayout.make(longText, p, ew, Layout.Alignment.ALIGN_NORMAL, 1, 0,
                BoringLayout.isBoring(longText, p), true, TextUtils.TruncateAt.END, ew);
        check("boring ellipsis", be.getEllipsisCount(0) > 0 && be.getLineMax(0) <= ew + 0.5f);
        check("desired width", Layout.getDesiredWidth("ab\nabcd", p) == p.measureText("abcd"));
    }

    static void render(File out) throws Exception {
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(400, 300);
        c.drawColor(Color.WHITE);
        TextPaint p = textPaint();
        p.setColor(Color.BLACK);

        // Bidi: vav + three yods. Only vav (logically first) reaches down to the baseline, so
        // ink near the baseline shows which end it was drawn at.
        String he = "\u05D5\u05D9\u05D9\u05D9";
        c.drawText(he, 20, 50, p);
        float hw = p.measureText(he);
        // The same run forced left-to-right puts vav on the left.
        c.drawTextRun(he, 0, 4, 0, 4, 220, 50, false, p);

        // Underline and strike-through.
        Paint u = new Paint(p);
        u.setUnderlineText(true);
        c.drawText("ii", 20, 120, u);
        Paint st = new Paint(p);
        st.setStrikeThruText(true);
        c.drawText("..", 220, 120, st);

        // An ellipsized, right-aligned layout.
        String longText = "The quick brown fox jumps over the lazy dog";
        StaticLayout l = StaticLayout.Builder.obtain(longText, 0, longText.length(), p, 300)
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(Layout.Alignment.ALIGN_OPPOSITE).build();
        c.save();
        c.translate(50, 160);
        l.draw(c);
        c.restore();
        dl.endRecording();
        Debug.renderPng(dl, 400, 300, out.getPath());

        BufferedImage img = ImageIO.read(out);
        int third = (int) (hw / 3);
        int rightInk = ink(img, 20 + (int) hw - third, 42, 20 + (int) hw, 51);
        int leftInk = ink(img, 20, 42, 20 + third, 51);
        check("rtl: logical first glyph on the right (" + rightInk + " vs " + leftInk + ")",
                rightInk > 3 * leftInk + 3);
        int fRight = ink(img, 220 + (int) hw - third, 42, 220 + (int) hw, 51);
        int fLeft = ink(img, 220, 42, 220 + third, 51);
        check("forced ltr run: first glyph on the left (" + fLeft + " vs " + fRight + ")",
                fLeft > 3 * fRight + 3);

        // The underline row sits between the two i's, where glyphs leave no ink.
        float uy = 120 + p.getUnderlinePosition() + p.getUnderlineThickness() / 2;
        float gap = 20 + p.measureText("i") - 0.5f;
        check("underline pixels", dark(img, (int) gap, (int) uy)
                && !dark(img, (int) gap, 120 - 10));
        float sy = 120 + p.getStrikeThruPosition() + p.getStrikeThruThickness() / 2;
        check("strike-through pixels", dark(img, 220 + (int) (p.measureText(".") / 2) + 1,
                (int) sy));
        // The layout's ink stays within its 300 px box at x 50..350, right-aligned.
        check("layout ink right-aligned", ink(img, 330, 160, 350, 160 + l.getHeight()) > 0
                && ink(img, 352, 160, 400, 160 + l.getHeight()) == 0);
    }

    static SpannableString spanned(String text, Object span, String target) {
        SpannableString s = new SpannableString(text);
        int i = text.indexOf(target);
        s.setSpan(span, i, i + target.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    static StaticLayout layout(CharSequence text, TextPaint p, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), p, width).build();
    }

    /** Draws {@code l} with its top-left at (x, y). */
    static void draw(Canvas c, Layout l, int x, int y) {
        c.save();
        c.translate(x, y);
        l.draw(c);
        c.restore();
    }

    /** Spans: measured through StaticLayout/BoringLayout, then drawn and probed. */
    static void spans(File out) throws Exception {
        TextPaint p = textPaint();
        p.setColor(Color.BLACK);
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(600, 520);
        c.drawColor(Color.WHITE);

        StaticLayout fg = layout(spanned("plain RED plain", new ForegroundColorSpan(Color.RED),
                "RED"), p, 580);
        draw(c, fg, 10, 0);
        StaticLayout bg = layout(spanned("bg here", new BackgroundColorSpan(0xFF00FF00), "bg"),
                p, 580);
        draw(c, bg, 10, 50);
        StaticLayout plainW = layout("abcdef", p, 580);
        StaticLayout boldW = layout(spanned("abcdef", new StyleSpan(Typeface.BOLD), "abcdef"),
                p, 580);
        StaticLayout big = layout(spanned("a big b", new RelativeSizeSpan(2f), "big"), p, 580);
        draw(c, big, 300, 0);
        StaticLayout under = layout(spanned("under it", new UnderlineSpan(), "under"), p, 580);
        draw(c, under, 10, 100);
        ColorDrawable blue = new ColorDrawable(0xFF0000FF);
        blue.setBounds(0, 0, 30, 30);
        StaticLayout image = layout(spanned("a i b", new ImageSpan(blue), "i"), p, 580);
        draw(c, image, 10, 150);
        BulletSpan bulletSpan = new BulletSpan(20, Color.RED);
        StaticLayout bullet = layout(spanned("bullet", bulletSpan, "bullet"), p, 580);
        draw(c, bullet, 10, 200);
        StaticLayout tab = layout(spanned("a\tb", new TabStopSpan.Standard(200), "a\tb"), p,
                580);
        draw(c, tab, 10, 250);
        StaticLayout defTab = layout("aa\tb", p, 580);
        SpannableString tallText = spanned("tall", new LineHeightSpan.Standard(100), "tall");
        // Font padding would widen a first or last line back to top/bottom, as in AOSP.
        StaticLayout tall = StaticLayout.Builder.obtain(tallText, 0, 4, p, 580)
                .setIncludePad(false).build();
        StaticLayout lineBg = layout(spanned("line bg", new LineBackgroundSpan.Standard(
                0xFFFF00FF), "line bg"), p, 300);
        draw(c, lineBg, 10, 300);
        StaticLayout sup = layout(spanned("xx", new SuperscriptSpan(), "x"), p, 580);
        draw(c, sup, 10, 350);
        StaticLayout plainLine = layout("a b", p, 580);
        // Wrapping: a size span widens the paragraph enough to need more lines.
        String words = "word word word word word word";
        StaticLayout wrapPlain = layout(words, p, 300);
        StaticLayout wrapBig = layout(spanned(words, new RelativeSizeSpan(1.5f), words), p,
                300);
        TextPaint boldPaint = new TextPaint(p);
        boldPaint.setTypeface(Typeface.DEFAULT_BOLD);
        SpannableString boringText = spanned("plain RED plain", new RelativeSizeSpan(1.5f),
                "RED");
        BoringLayout.Metrics bm = BoringLayout.isBoring(boringText, p);
        BoringLayout boring = BoringLayout.make(boringText, p, 580,
                Layout.Alignment.ALIGN_NORMAL, 1f, 0f, bm, true);
        draw(c, boring, 10, 420);
        dl.endRecording();
        Debug.renderPng(dl, 600, 520, out.getPath());
        BufferedImage img = ImageIO.read(out);

        int r0 = (int) fg.getPrimaryHorizontal(6) + 10, r1 = (int) fg.getPrimaryHorizontal(9) + 10;
        check("ForegroundColorSpan word is red", count(img, r0, 0, r1, fg.getHeight(),
                rgb -> red(rgb) > 180 && green(rgb) < 90 && blue(rgb) < 90) > 20
                && count(img, 10, 0, r0 - 4, fg.getHeight(),
                        rgb -> red(rgb) > 180 && green(rgb) < 90) == 0);
        int b1 = (int) bg.getPrimaryHorizontal(2) + 10;
        check("BackgroundColorSpan fills the word box", (img.getRGB(11, 51) & 0xFFFFFF)
                == 0x00FF00 && (img.getRGB(b1 + 6, 51) & 0xFFFFFF) == 0xFFFFFF);
        float boldExpected = boldPaint.measureText("abcdef");
        check("bold StyleSpan measures as bold, wider (" + boldW.getLineWidth(0) + " vs "
                + plainW.getLineWidth(0) + ")", boldW.getLineWidth(0) > plainW.getLineWidth(0)
                && Math.abs(boldW.getLineWidth(0) - boldExpected) < 0.01f);
        check("size span wraps sooner (" + wrapBig.getLineCount() + " vs "
                + wrapPlain.getLineCount() + " lines)",
                wrapBig.getLineCount() > wrapPlain.getLineCount()
                && wrapBig.getLineWidth(0) <= 300);
        check("RelativeSizeSpan(2) line height (" + big.getHeight() + " vs "
                + plainLine.getHeight() + ")", big.getHeight() > plainLine.getHeight() * 3 / 2
                && big.getLineWidth(0) > plainLine.getLineWidth(0) * 2);
        int uy = under.getLineBaseline(0) + 100 + (int) (p.getUnderlinePosition()
                + p.getUnderlineThickness() / 2);
        int ux1 = (int) under.getPrimaryHorizontal(5) + 10;
        int uDark = count(img, 10, uy, ux1, uy + 1, rgb -> (rgb & 0xFF) < 128);
        int noUnder = count(img, ux1 + (int) p.measureText(" ") + 2, uy,
                (int) under.getLineWidth(0) + 10, uy + 1, rgb -> (rgb & 0xFF) < 128);
        check("UnderlineSpan pixels under the span only (" + uDark + "/" + (ux1 - 10) + ", "
                + noUnder + ")", uDark > (ux1 - 10) * 8 / 10 && noUnder < 3);
        int ix = (int) image.getPrimaryHorizontal(2) + 10;
        int ib = image.getLineBaseline(0) + 150;
        check("ImageSpan draws its drawable inline at " + ix, (img.getRGB(ix + 15, ib - 15)
                & 0xFFFFFF) == 0x0000FF && image.getPrimaryHorizontal(3)
                - image.getPrimaryHorizontal(2) == 30 && image.getLineAscent(0) <= -30);
        int margin = bulletSpan.getLeadingMargin(true);
        check("BulletSpan margin (" + bullet.getLineLeft(0) + " = " + margin + ") and bullet",
                bullet.getLineLeft(0) == margin && bullet.getPrimaryHorizontal(0) == margin
                && count(img, 10, 200, 10 + margin, 200 + bullet.getHeight(),
                        rgb -> red(rgb) > 180 && green(rgb) < 90) > 5);
        check("TabStopSpan at 200 (" + tab.getPrimaryHorizontal(2) + ")",
                tab.getPrimaryHorizontal(2) == 200 && ink(img, 208, 250, 240, 290) > 0
                && ink(img, 10 + (int) p.measureText("a") + 4, 250, 205, 290) == 0);
        float aa = p.measureText("aa");
        float stop = ((int) ((aa + 20) / 20)) * 20;
        check("default tab stops every 20 px (" + defTab.getPrimaryHorizontal(3) + ")",
                defTab.getPrimaryHorizontal(3) == stop && defTab.getLineWidth(0) > stop);
        check("LineHeightSpan.Standard(100) line height " + tall.getHeight(),
                tall.getLineBottom(0) - tall.getLineTop(0) == 100);
        check("LineBackgroundSpan fills the line", (img.getRGB(305, 302) & 0xFFFFFF)
                == 0xFF00FF);
        int supInk = firstInkRow(img, 10, 350, 10 + (int) sup.getPrimaryHorizontal(1), 400);
        int baseInk = firstInkRow(img, 10 + (int) sup.getPrimaryHorizontal(1) + 1, 350,
                10 + (int) sup.getLineWidth(0), 400);
        check("SuperscriptSpan shifts up (" + supInk + " < " + baseInk + ")",
                supInk >= 0 && supInk < baseInk - 3);
        check("spanned BoringLayout measures spans (" + bm.width + ", ascent " + bm.ascent
                + " vs " + p.getFontMetricsInt().ascent + ")",
                bm.width == (int) Math.ceil(layout(boringText, p, 580).getLineWidth(0))
                && bm.ascent < p.getFontMetricsInt().ascent);
    }

    interface Pixel {
        boolean test(int rgb);
    }

    static int count(BufferedImage img, int x0, int y0, int x1, int y1, Pixel f) {
        int n = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                n += f.test(img.getRGB(x, y)) ? 1 : 0;
            }
        }
        return n;
    }

    static int firstInkRow(BufferedImage img, int x0, int y0, int x1, int y1) {
        for (int y = y0; y < y1; y++) {
            if (ink(img, x0, y, x1, y + 1) > 0) {
                return y;
            }
        }
        return -1;
    }

    static int red(int rgb) {
        return (rgb >> 16) & 0xFF;
    }

    static int green(int rgb) {
        return (rgb >> 8) & 0xFF;
    }

    static int blue(int rgb) {
        return rgb & 0xFF;
    }

    static boolean dark(BufferedImage img, int x, int y) {
        return (img.getRGB(x, y) & 0xFF) < 128;
    }

    static int ink(BufferedImage img, int x0, int y0, int x1, int y1) {
        int n = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                n += 255 - (img.getRGB(x, y) & 0xFF);
            }
        }
        return n / 255;
    }

    static void bench() {
        Paint p = new Paint();
        p.setTextSize(42);
        // Cold: every string is new (shaping + cache insert), 12 chars each.
        int n = 2000;
        String[] cold = new String[n];
        for (int i = 0; i < n; i++) {
            cold[i] = String.format("Hello, w%04d", i);
        }
        float sink = 0;
        for (int i = 0; i < 200; i++) {
            sink += p.measureText(String.format("Warmup %05d", i)); // JIT warm-up
        }
        long t = System.nanoTime();
        for (String s : cold) {
            sink += p.measureText(s);
        }
        double coldNs = (System.nanoTime() - t) / (double) n;
        for (int i = 0; i < 100_000; i++) {
            sink += p.measureText("Hello, world");
        }
        t = System.nanoTime();
        for (int i = 0; i < 1_000_000; i++) {
            sink += p.measureText("Hello, world");
        }
        double warmNs = (System.nanoTime() - t) / 1e6;
        System.out.printf("measureText(12 chars): cold %.0f ns, cached %.0f ns (%s)%n", coldNs,
                warmNs, sink > 0 ? "ok" : "?");
        // Cold with emoji: font fallback to the emoji font and a ZWJ sequence, 12 units.
        for (int i = 0; i < n; i++) {
            cold[i] = String.format("Hi%04d \ud83d\ude02\ud83d\udc4d\ud83c\udffd", i);
        }
        t = System.nanoTime();
        for (String s : cold) {
            sink += p.measureText(s);
        }
        System.out.printf("measureText(emoji, 13 units): cold %.0f ns%n",
                (System.nanoTime() - t) / (double) n);

        // StaticLayout: 3 paragraphs at 400 dp (density 2.625: 1050 px, 16 sp = 42 px).
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(42);
        String para = "Droiduin runs Android apps as native Linux processes. Text is shaped "
                + "with HarfBuzz through Skia, broken into lines with ICU, and cached so that "
                + "measuring and drawing the same string again costs almost nothing. ";
        String three = para + "\n" + para.replace("Droiduin", "It") + "\n"
                + para.replace("Text", "Each line");
        for (int i = 0; i < 1000; i++) {
            StaticLayout.Builder.obtain(three + i, 0, three.length(), tp, 1050)
                    .setBreakStrategy(i % 2 == 0 ? Layout.BREAK_STRATEGY_SIMPLE
                            : Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
        }
        // Simple, high quality, then high quality with fallback line spacing (TextView's).
        for (int variant = 0; variant < 3; variant++) {
            int strategy = Math.min(variant, 1);
            boolean fallback = variant == 2;
            int iters = 100;
            String[] texts = new String[iters];
            for (int i = 0; i < iters; i++) {
                // Every paragraph new, so nothing is cached from earlier builds.
                String tag = variant + "x" + i + " ";
                texts[i] = tag + para + "\n" + tag + para + "\n" + tag + para;
            }
            long tl = System.nanoTime();
            StaticLayout last = null;
            for (String s : texts) {
                last = StaticLayout.Builder.obtain(s, 0, s.length(), tp, 1050)
                        .setBreakStrategy(strategy).setUseLineSpacingFromFallbacks(fallback)
                        .build();
            }
            double coldUs = (System.nanoTime() - tl) / 1e3 / iters;
            tl = System.nanoTime();
            for (String s : texts) {
                StaticLayout.Builder.obtain(s, 0, s.length(), tp, 1050)
                        .setBreakStrategy(strategy).setUseLineSpacingFromFallbacks(fallback)
                        .build();
            }
            double warmUs = (System.nanoTime() - tl) / 1e3 / iters;
            System.out.printf("StaticLayout 3 paragraphs (%d chars, %d lines) at 1050 px, %s: "
                    + "cold %.1f us, shaping cached %.1f us%n", texts[0].length(),
                    last.getLineCount(), variant == 0 ? "simple" : variant == 1 ? "high quality"
                    : "high quality, fallback spacing", coldUs, warmUs);
        }

        // drawText record and replay (recordPicture: the main-thread per-frame cost).
        DisplayList dl = new DisplayList();
        Paint dp = new Paint();
        dp.setTextSize(42);
        int frames = 2000, ops = 50;
        String[] lines = new String[ops];
        for (int i = 0; i < ops; i++) {
            lines[i] = "List item number " + i;
        }
        long tr = 0;
        for (int f = 0; f < frames; f++) {
            Canvas c = dl.beginRecording(1080, 2400);
            long t0 = System.nanoTime();
            for (int i = 0; i < ops; i++) {
                c.drawText(lines[i], 20, 40 + i * 46, dp);
            }
            if (f >= frames / 2) {
                tr += System.nanoTime() - t0;
            }
            dl.endRecording();
        }
        System.out.printf("drawText record: %.1f ns/op (%d bytes/op)%n",
                tr / (double) (frames / 2) / ops, dl.size() / ops);
        long tp0 = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            long pic = dl.recordPicture();
            if (f >= 100) {
                tp0 += System.nanoTime() - t0;
            }
            DisplayList.freePicture(pic);
        }
        System.out.printf("drawText replay (recordPicture, cached shaping): %.0f ns/op%n",
                tp0 / 500.0 / ops);
        System.out.printf("drawText raster replay 1080x2400: %.0f ns/op%n",
                Debug.rasterReplayNanos(dl, 1080, 2400, 50) / (double) ops);
        // The same lines in fake bold (drawn stroked, glyph by glyph placed).
        dp.setFakeBoldText(true);
        Canvas bc = dl.beginRecording(1080, 2400);
        for (int i = 0; i < ops; i++) {
            bc.drawText(lines[i], 20, 40 + i * 46, dp);
        }
        dl.endRecording();
        tp0 = 0;
        for (int f = 0; f < 600; f++) {
            long t0 = System.nanoTime();
            long pic = dl.recordPicture();
            if (f >= 100) {
                tp0 += System.nanoTime() - t0;
            }
            DisplayList.freePicture(pic);
        }
        System.out.printf("fake bold drawText replay (recordPicture): %.0f ns/op%n",
                tp0 / 500.0 / ops);
        System.out.printf("fake bold drawText raster replay 1080x2400: %.0f ns/op%n",
                Debug.rasterReplayNanos(dl, 1080, 2400, 50) / (double) ops);
    }

    /**
     * Per-frame cost of drawing a TextView-sized layout (what TextView.onDraw records): plain
     * text, and the same text with five spans. Allocation from the thread's allocated bytes.
     */
    static void spanBench() {
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(42);
        String text = "Droiduin draws this line of text with spans in the layout";
        SpannableString styled = new SpannableString(text);
        styled.setSpan(new ForegroundColorSpan(Color.RED), 0, 8, 0);
        styled.setSpan(new StyleSpan(Typeface.BOLD), 9, 14, 0);
        styled.setSpan(new UnderlineSpan(), 15, 19, 0);
        styled.setSpan(new BackgroundColorSpan(Color.YELLOW), 20, 24, 0);
        styled.setSpan(new RelativeSizeSpan(1.25f), 33, 38, 0);
        Layout plain = layout(text, tp, 1050);
        Layout spanned = layout(styled, tp, 1050);
        BoringLayout.Metrics bm = BoringLayout.isBoring(text, tp);
        Layout boring = BoringLayout.make(text, tp, 2000, Layout.Alignment.ALIGN_NORMAL, 1f, 0f,
                bm, true);
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean)
                java.lang.management.ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().getId();
        DisplayList dl = new DisplayList();
        String[] names = {"plain StaticLayout", "plain BoringLayout", "5 spans StaticLayout"};
        Layout[] layouts = {plain, boring, spanned};
        for (int k = 0; k < layouts.length; k++) {
            Layout l = layouts[k];
            int frames = 20000;
            long t = 0, bytes = 0;
            for (int f = 0; f < frames; f++) {
                Canvas c = dl.beginRecording(1080, 200);
                long b0 = mx.getThreadAllocatedBytes(tid);
                long t0 = System.nanoTime();
                l.draw(c);
                long t1 = System.nanoTime();
                long b1 = mx.getThreadAllocatedBytes(tid);
                if (f >= frames / 2) {
                    t += t1 - t0;
                    bytes += b1 - b0;
                }
                dl.endRecording();
            }
            System.out.printf("Layout.draw record, %s: %.2f us/frame, %d B/frame, %d B list%n",
                    names[k], t / 1e3 / (frames / 2), bytes / (frames / 2), dl.size());
        }
    }

    /** TextUtils.ellipsize (each truncation side, preserved length, callback) and commaEllipsize. */
    static void ellipsize() {
        android.text.TextPaint p = new android.text.TextPaint();
        p.setTextSize(20);
        String s = "abcdefghijklmnopqrstuvwxyz";
        float avail = p.measureText("abcdefghij");
        check("ellipsize fits unchanged", android.text.TextUtils.ellipsize(s, p,
                p.measureText(s), android.text.TextUtils.TruncateAt.END) == s);
        String end = android.text.TextUtils.ellipsize(s, p, avail,
                android.text.TextUtils.TruncateAt.END).toString();
        check("ellipsize end " + end, end.startsWith("abcdefg") && end.endsWith("\u2026")
                && p.measureText(end) <= avail);
        String start = android.text.TextUtils.ellipsize(s, p, avail,
                android.text.TextUtils.TruncateAt.START).toString();
        check("ellipsize start " + start, start.startsWith("\u2026") && start.endsWith("xyz")
                && p.measureText(start) <= avail);
        String middle = android.text.TextUtils.ellipsize(s, p, avail,
                android.text.TextUtils.TruncateAt.MIDDLE).toString();
        check("ellipsize middle " + middle, middle.startsWith("abc") && middle.endsWith("xyz")
                && middle.contains("\u2026") && p.measureText(middle) <= avail);
        int[] range = new int[2];
        CharSequence kept = android.text.TextUtils.ellipsize(
                new android.text.SpannableString(s), p, avail,
                android.text.TextUtils.TruncateAt.END, true, (a, b) -> {
                    range[0] = a;
                    range[1] = b;
                });
        check("ellipsize preserveLength " + range[0] + "-" + range[1], kept.length() == s.length()
                && kept instanceof android.text.Spanned && range[1] == s.length()
                && kept.charAt(range[0]) == '\u2026' && kept.charAt(s.length() - 1) == '\uFEFF');
        check("ellipsize nothing fits", android.text.TextUtils.ellipsize(s, p, 1,
                android.text.TextUtils.TruncateAt.END).length() == 0);
        String list = "Andy, Bob, Charles, David";
        CharSequence comma = android.text.TextUtils.commaEllipsize(list, p,
                p.measureText("Andy, Bob, 2 more"), "1 more", "%d more");
        check("commaEllipsize " + comma, "Andy, Bob, 2 more".contentEquals(comma));
    }

    /** PrecomputedText: params, paragraphs, measurement within a paragraph, span rules. */
    static void precomputed() {
        TextPaint p = new TextPaint();
        p.setTextSize(20);
        android.text.PrecomputedText.Params params = new android.text.PrecomputedText.Params
                .Builder(p).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setTextDirection(TextDirectionHeuristics.LTR).build();
        android.text.PrecomputedText.Params defaults =
                new android.text.PrecomputedText.Params.Builder(p).build();
        check("precomputed params", params.getTextPaint() == p
                && params.getBreakStrategy() == Layout.BREAK_STRATEGY_SIMPLE
                && params.getHyphenationFrequency() == Layout.HYPHENATION_FREQUENCY_NONE
                && params.getTextDirection() == TextDirectionHeuristics.LTR
                && defaults.getBreakStrategy() == Layout.BREAK_STRATEGY_HIGH_QUALITY
                && defaults.getHyphenationFrequency() == Layout.HYPHENATION_FREQUENCY_NORMAL
                && defaults.getTextDirection() == TextDirectionHeuristics.FIRSTSTRONG_LTR
                && !params.equals(defaults)
                && params.equals(new android.text.PrecomputedText.Params.Builder(params).build()));
        android.text.PrecomputedText pt = android.text.PrecomputedText.create("ab\ncd\nef", params);
        check("precomputed paragraphs " + pt.getParagraphCount(), pt.getParagraphCount() == 3
                && pt.getParagraphStart(1) == 3 && pt.getParagraphEnd(1) == 6
                && pt.getParagraphEnd(2) == 8 && pt.toString().equals("ab\ncd\nef")
                && android.text.PrecomputedText.create(pt, params) == pt);
        check("precomputed width", Math.abs(pt.getWidth(3, 5) - p.measureText("cd")) < 0.01f
                && pt.getWidth(4, 4) == 0);
        boolean across = false;
        try {
            pt.getWidth(1, 4);
        } catch (IllegalArgumentException e) {
            across = true;
        }
        boolean metric = false;
        try {
            pt.setSpan(new RelativeSizeSpan(2), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } catch (IllegalArgumentException e) {
            metric = true;
        }
        pt.setSpan(new UnderlineSpan(), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        android.graphics.Rect bounds = new android.graphics.Rect();
        pt.getBounds(0, 2, bounds);
        check("precomputed spans and bounds", across && metric
                && pt.getSpans(0, 8, UnderlineSpan.class).length == 1 && bounds.width() > 0);
    }

    /** GraphemeClusterSegmentFinder boundaries and Layout.getRangeForRect over them. */
    static void segments() {
        TextPaint p = new TextPaint();
        p.setTextSize(20);
        // a, e + combining acute, flag (two regional indicators), b
        String s = "ae\u0301\uD83C\uDDFA\uD83C\uDDF8b";
        android.text.SegmentFinder f = new android.text.GraphemeClusterSegmentFinder(s, p);
        check("grapheme boundaries", f.nextEndBoundary(0) == 1 && f.nextEndBoundary(1) == 3
                && f.nextEndBoundary(3) == 7 && f.nextEndBoundary(7) == 8
                && f.nextEndBoundary(8) == android.text.SegmentFinder.DONE
                && f.previousStartBoundary(7) == 3 && f.previousStartBoundary(0)
                        == android.text.SegmentFinder.DONE
                && f.nextStartBoundary(7) == android.text.SegmentFinder.DONE
                && f.previousEndBoundary(1) == android.text.SegmentFinder.DONE);
        String text = "abcdef";
        StaticLayout l = StaticLayout.Builder.obtain(text, 0, text.length(), p, 1000).build();
        float x2 = l.getPrimaryHorizontal(2), x4 = l.getPrimaryHorizontal(4);
        android.text.SegmentFinder chars = new android.text.GraphemeClusterSegmentFinder(text, p);
        int[] range = l.getRangeForRect(new android.graphics.RectF(x2 + 1, 0, x4 - 1,
                l.getHeight()), chars, Layout.INCLUSION_STRATEGY_ANY_OVERLAP);
        int[] all = l.getRangeForRect(new android.graphics.RectF(x2 - 1, 0, x4 + 1,
                l.getHeight()), chars, Layout.INCLUSION_STRATEGY_CONTAINS_ALL);
        int[] none = l.getRangeForRect(new android.graphics.RectF(0, l.getHeight() + 5, 100,
                l.getHeight() + 10), chars, Layout.INCLUSION_STRATEGY_ANY_OVERLAP);
        check("getRangeForRect " + java.util.Arrays.toString(range) + " "
                + java.util.Arrays.toString(all), range != null && range[0] == 2 && range[1] == 4
                && all != null && all[0] == 2 && all[1] == 4 && none == null);
    }

    /** The line starts after the first, and the end, of {@code l}. */
    static String breaks(Layout l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.getLineCount(); i++) {
            b.append(i == 0 ? "" : " ").append(l.getLineEnd(i));
        }
        return b.toString();
    }

    /**
     * Line breaks as the API 35 emulator breaks them (its StaticLayout at 42 px, en-US): URLs
     * and e-mail addresses by the Chicago Manual of Style, no breaks after hyphens without
     * hyphenation, hyphenated German with the inserted hyphen in the line width, overhangs
     * with useBoundsForWidth.
     */
    static void androidLineBreaking() {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(42);
        p.setTextLocale(java.util.Locale.US);
        String url = "Changelog: https://github.com/dessalines/rank-my-favs/blob/main/RELEASES.md";
        StaticLayout u = StaticLayout.Builder.obtain(url, 0, url.length(), p, 420).build();
        check("breaking: URL by the Chicago Manual (" + breaks(u) + ")",
                breaks(u).equals("11 29 48 63 75"));
        String mail = "Write to firstname.lastname@subdomain.example.org or call support@ex.com now.";
        StaticLayout m = StaticLayout.Builder.obtain(mail, 0, mail.length(), p, 350)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
        check("breaking: e-mail, high quality (" + breaks(m) + ")",
                breaks(m).equals("18 31 45 58 73 77"));
        String hyph = "A well-known state-of-the-art self-explanatory co-operative approach works.";
        StaticLayout h = StaticLayout.Builder.obtain(hyph, 0, hyph.length(), p, 260).build();
        check("breaking: no break after hyphens without hyphenation (" + breaks(h) + ")",
                breaks(h).equals("13 27 30 43 47 60 69 75"));
        StaticLayout hn = StaticLayout.Builder.obtain(hyph, 0, hyph.length(), p, 260)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL).build();
        check("breaking: after hyphens with hyphenation (" + breaks(hn) + ")",
                breaks(hn).equals("13 26 30 35 47 60 69 75"));
        String de = "Die Donaudampfschifffahrtsgesellschaft veröffentlichte "
                + "Informationsveranstaltungen über Rechtsschutzversicherungsgesellschaften und "
                + "Kraftfahrzeughaftpflichtversicherung.";
        TextPaint dp = new TextPaint(p);
        dp.setTextLocale(java.util.Locale.GERMANY);
        StaticLayout d = StaticLayout.Builder.obtain(de, 0, de.length(), dp, 320)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL).build();
        check("breaking: German hyphenation (" + breaks(d) + ")",
                breaks(d).equals("9 20 32 44 60 72 88 100 115 132 145 161 169"));
        check("breaking: the hyphen counts in the line width (" + d.getLineWidth(1) + ")",
                d.getLineWidth(1) == 242);
        TextPaint it = new TextPaint(p);
        it.setTypeface(Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        it.setTextSize(60);
        String ital = "fluffy jiff ffff wolf fjord half of jiff";
        StaticLayout b = StaticLayout.Builder.obtain(ital, 0, ital.length(), it, 260)
                .setUseBoundsForWidth(true).build();
        check("breaking: overhangs with useBoundsForWidth (" + breaks(b) + ")",
                breaks(b).equals("12 22 28 36 40"));
        // A line ending in Arabic fits its desired width with useBoundsForWidth: its bounds
        // are measured with the Arabic run right to left, not as wider unjoined glyphs.
        String scripts = "Ελληνικά Кириллица 中文 日本語 한국어 العربية";
        TextPaint sp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        sp.setTextSize(28);
        int fit = (int) Math.ceil(Layout.getDesiredWidthWithLimit(scripts, 0, scripts.length(),
                sp, TextDirectionHeuristics.FIRSTSTRONG_LTR, Float.MAX_VALUE, true));
        StaticLayout sl = StaticLayout.Builder.obtain(scripts, 0, scripts.length(), sp, fit)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .setUseBoundsForWidth(true).build();
        check("breaking: a line ending in Arabic fits its desired width " + fit + " ("
                + breaks(sl) + ")", sl.getLineCount() == 1);
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok: " : "FAIL: ") + what);
        if (!ok) {
            failures++;
        }
    }
}
