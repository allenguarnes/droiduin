import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.BoringLayout;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Text end to end: shaping (kerning, bidi), the bundled Roboto, decorations, and android.text
 * layouts, checked through measurement, layout queries and pixel probes of a rendered PNG;
 * prints timings. Args: output directory.
 */
public class TextTest {
    static int failures;

    // Roboto-Regular.ttf (2048 units/em) advances at the default instance (wght 400).
    static final float ROBOTO_H = 1461, ROBOTO_O = 1168;

    public static void main(String[] args) throws Exception {
        roboto();
        shaping();
        layouts();
        render(new File(args[0], "text.png"));
        bench();
        if (failures > 0) {
            System.out.println("text: " + failures + " FAILED");
            System.exit(1);
        }
        System.out.println("text: all checks passed");
    }

    static void roboto() {
        Paint p = new Paint();
        p.setTextSize(20.48f); // 1 px per 100 units
        check("Roboto H advance " + p.measureText("H"),
                Math.abs(p.measureText("H") - ROBOTO_H / 100) < 0.02f);
        check("Roboto o advance " + p.measureText("o"),
                Math.abs(p.measureText("o") - ROBOTO_O / 100) < 0.02f);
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
        float regular = p.measureText(s);
        check("bold wider", bold.measureText(s) > regular);
        check("medium between", medium.measureText(s) > regular
                && medium.measureText(s) < bold.measureText(s));
        check("condensed narrower", condensed.measureText(s) < regular);
        Paint mono = new Paint(p);
        mono.setTypeface(Typeface.MONOSPACE);
        check("monospace widths equal", mono.measureText("iiii") == mono.measureText("WWWW"));
    }

    static void shaping() {
        Paint p = new Paint();
        p.setTextSize(40);
        float av = p.measureText("AV"), a = p.measureText("A"), v = p.measureText("V");
        check("kerning: AV " + av + " < A+V " + (a + v), av < a + v - 0.5f);
        float[] w = new float[2];
        p.getTextWidths("AV", w);
        check("widths sum to the kerned advance", Math.abs(w[0] + w[1] - av) < 0.01f);

        // Font feature settings: turning kerning off restores A+V.
        Paint nokern = new Paint(p);
        nokern.setFontFeatureSettings("\"kern\" 0");
        check("kern off: " + nokern.measureText("AV"),
                Math.abs(nokern.measureText("AV") - (a + v)) < 0.01f);
        check("feature settings round-trip",
                "\"kern\" 0".equals(nokern.getFontFeatureSettings()));

        // Letter spacing: 0.1 em per cluster.
        Paint spaced = new Paint(p);
        spaced.setLetterSpacing(0.1f);
        check("letter spacing", Math.abs(spaced.measureText("AV") - (av + 2 * 4)) < 0.6f);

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

    static void layouts() {
        TextPaint p = textPaint();
        Paint.FontMetricsInt fm = p.getFontMetricsInt();

        // Greedy breaking at a known width: "aaa bbb " | "ccc".
        String t = "aaa bbb ccc";
        int w = (int) Math.ceil(p.measureText("aaa bbb")) + 1;
        StaticLayout l = StaticLayout.Builder.obtain(t, 0, t.length(), p, w).build();
        check("2 lines: " + l.getLineCount(), l.getLineCount() == 2);
        check("break after bbb", l.getLineStart(1) == 8 && l.getLineEnd(1) == 11);
        check("line width excludes trailing space",
                Math.abs(l.getLineWidth(0) - p.measureText("aaa bbb")) < 0.01f);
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
        for (int strategy = 0; strategy < 2; strategy++) {
            int iters = 100;
            String[] texts = new String[iters];
            for (int i = 0; i < iters; i++) {
                // Every paragraph new, so nothing is cached from earlier builds.
                String tag = strategy + "x" + i + " ";
                texts[i] = tag + para + "\n" + tag + para + "\n" + tag + para;
            }
            long tl = System.nanoTime();
            StaticLayout last = null;
            for (String s : texts) {
                last = StaticLayout.Builder.obtain(s, 0, s.length(), tp, 1050)
                        .setBreakStrategy(strategy).build();
            }
            double coldUs = (System.nanoTime() - tl) / 1e3 / iters;
            tl = System.nanoTime();
            for (String s : texts) {
                StaticLayout.Builder.obtain(s, 0, s.length(), tp, 1050)
                        .setBreakStrategy(strategy).build();
            }
            double warmUs = (System.nanoTime() - tl) / 1e3 / iters;
            System.out.printf("StaticLayout 3 paragraphs (%d chars, %d lines) at 1050 px, %s: "
                    + "cold %.1f us, shaping cached %.1f us%n", texts[0].length(),
                    last.getLineCount(), strategy == 0 ? "simple" : "high quality", coldUs, warmUs);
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
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok: " : "FAIL: ") + what);
        if (!ok) {
            failures++;
        }
    }
}
