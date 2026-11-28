// Fidelity comparison for tests/fidelity: one app's snapshot on the reference emulator against
// the same snapshot on Droiduin, and the corpus index. Run by run.sh with the JDK's
// source-file launcher:
//
//   java Compare.java snapshot <dir> <name> <title>   compare <dir>/<name>.{android,droiduin}.*
//   java Compare.java index <report-dir>              index.html and gaps.tsv over all reports
//   java Compare.java find <a11y.xml> id|text <value> "x y": the center of the topmost
//                                                      window's first node with that resource
//                                                      id (entry name) or text/description
//
// A snapshot is, per side, a screenshot (.png), the view hierarchy in `dumpsys activity top`
// format (.views.txt; Droiduin's UiDump writes the same) and the accessibility nodes in
// `uiautomator dump` format (.a11y.xml). It writes <name>.json (the numbers), <name>.html
// (the page) and <name>.diff.png.
//
// Views are matched as trees from the window's root and from ids unique on both sides,
// children in order by (class, id), then id, then class. Bounds are absolute layout bounds
// (the sum of the ancestors' left and top, without scrolling or translation, the same on both
// sides). The layout score counts views whose own size and offset in the parent match (so one
// offset high up does not fail everything below); accessibility nodes likewise against their
// parent node. A difference is a "cause" when
// it is not explained by a matched child (sizes) or an earlier sibling or the parent (offsets):
// the views that measured differently, which the index aggregates by class into gaps.tsv.
//
// The pixel side compares the screenshots after a small blur (so text anti-aliasing noise
// does not count): SSIM on luminance (8x8 windows) and the share of pixels whose blurred
// color differs by more than COLOR_TOL.

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

public class Compare {
    /** Bounds differences up to this many px are rounding, not differences. */
    static final int TOL = 1;
    static final int COLOR_TOL = 24;

    public static void main(String[] args) throws Exception {
        if (args.length == 4 && args[0].equals("snapshot")) {
            snapshot(Path.of(args[1]), args[2], args[3]);
        } else if (args.length == 2 && args[0].equals("index")) {
            index(Path.of(args[1]));
        } else if (args.length == 4 && args[0].equals("find")) {
            find(Path.of(args[1]), args[2], args[3]);
        } else {
            System.err.println("usage: Compare snapshot <dir> <name> <title> | index <dir>");
            System.exit(2);
        }
    }

    // ---- view trees ----------------------------------------------------------------------

    static final class V {
        final String cls;
        final String id;
        final char vis;
        final int l, t, r, b;
        int al, at;
        V parent;
        final List<V> kids = new ArrayList<>();
        V match;
        String path;

        V(String cls, String id, char vis, int l, int t, int r, int b) {
            this.cls = cls;
            this.id = id;
            this.vis = vis;
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
        }

        int w() { return r - l; }
        int h() { return b - t; }
        String simple() { return cls.substring(cls.lastIndexOf('.') + 1); }
        boolean shown() {
            for (V v = this; v != null; v = v.parent) {
                if (v.vis != 'V') return false;
            }
            return true;
        }
        String label() {
            return simple() + (id != null ? " " + id : "");
        }
    }

    static final Pattern VIEW = Pattern.compile(
            "^(\\s*)([\\w.$]+)\\{\\w+ ([VIG])\\S* \\S+ (-?\\d+),(-?\\d+)-(-?\\d+),(-?\\d+)"
                    + "(?: #\\w+(?: (\\S+?))?)?(?:[ }].*)?$");

    /**
     * The top activity's tree: Droiduin's file has one per window, bottom to top (the topmost
     * activity window, {@code type=1}, is the one Android dumps; files without types: the
     * first); Android's one per activity on the display (the last visible one is on top).
     */
    static V parseViews(Path file) throws IOException {
        if (!Files.exists(file)) return null;
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.startsWith("Window ") && (start < 0 || l.endsWith(" type=1"))) start = i;
        }
        boolean windows = start >= 0;
        V root = null;
        V shown = null;
        ArrayList<V> stack = new ArrayList<>();
        ArrayList<Integer> indents = new ArrayList<>();
        for (String line : lines.subList(windows ? start + 1 : 0, lines.size())) {
            if (line.startsWith("Window ")) break;
            Matcher m = VIEW.matcher(line);
            if (!m.matches()) continue;
            int indent = m.group(1).length();
            V v = new V(m.group(2), m.group(8), m.group(3).charAt(0), Integer.parseInt(m.group(4)),
                    Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)),
                    Integer.parseInt(m.group(7)));
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                stack.remove(stack.size() - 1);
            }
            if (stack.isEmpty()) {
                if (root != null && windows) break;
                root = v;
                v.path = "0";
                if (v.vis == 'V') shown = v;
            } else {
                V p = stack.get(stack.size() - 1);
                v.parent = p;
                v.path = p.path + "." + p.kids.size();
                p.kids.add(v);
                v.al = p.al + v.l;
                v.at = p.at + v.t;
            }
            stack.add(v);
            indents.add(indent);
        }
        return shown != null ? shown : root;
    }

    static String key(V v, int level) {
        return switch (level) {
            case 0 -> v.cls + "#" + v.id;
            case 1 -> v.id == null ? null : "#" + v.id;
            default -> v.simple();
        };
    }

    /**
     * The roots, then views with an id that is unique on both sides (anchors: the decor
     * differs, e.g. Android's DecorView has a LinearLayout around android:id/content), then
     * every matched view's children ({@link #matchTrees}).
     */
    static void matchViews(V a, V d) {
        HashMap<String, List<V>> ai = new HashMap<>(), di = new HashMap<>();
        ids(a, ai);
        ids(d, di);
        List<V[]> anchors = new ArrayList<>();
        anchors.add(new V[] {a, d});
        for (var e : ai.entrySet()) {
            List<V> dl = di.get(e.getKey());
            if (e.getValue().size() == 1 && dl != null && dl.size() == 1) {
                anchors.add(new V[] {e.getValue().get(0), dl.get(0)});
            }
        }
        // Shallow anchors first, so a deeper one is only used when its subtree was not reached.
        anchors.sort(Comparator.comparing((V[] x) -> x[0].path.length()));
        for (V[] x : anchors) {
            if (x[0].match == null && x[1].match == null) matchTrees(x[0], x[1]);
        }
    }

    static void ids(V v, HashMap<String, List<V>> out) {
        if (v.id != null) out.computeIfAbsent(v.id, k -> new ArrayList<>()).add(v);
        for (V k : v.kids) ids(k, out);
    }

    static void matchTrees(V a, V d) {
        a.match = d;
        d.match = a;
        // Pass 0: class and id; pass 1: id; pass 2: simple class name; each in order.
        for (int level = 0; level < 3; level++) {
            int j = 0;
            for (V ac : a.kids) {
                if (ac.match != null) continue;
                String k = key(ac, level);
                if (k == null) continue;
                for (int i = j; i < d.kids.size(); i++) {
                    V dc = d.kids.get(i);
                    if (dc.match == null && k.equals(key(dc, level))) {
                        ac.match = dc;
                        dc.match = ac;
                        j = i + 1;
                        break;
                    }
                }
            }
        }
        for (V ac : a.kids) {
            if (ac.match != null) matchTrees(ac, ac.match);
        }
    }

    record Diff(V a, V d, int dx, int dy, int dw, int dh, String cause) {
        /** The view's own size or its offset in its parent differs (not only its position). */
        boolean own() {
            return cause.equals("hidden") || Math.abs(dw) > TOL || Math.abs(dh) > TOL
                    || Math.abs(d.l - a.l) > TOL || Math.abs(d.t - a.t) > TOL;
        }
    }

    static void diffs(V a, List<Diff> out, List<V> missing) {
        for (V c : a.kids) {
            if (!c.shown()) continue;
            if (c.match == null) {
                if (c.w() <= 0 || c.h() <= 0) {
                    continue;
                } else if (!hasMatch(c)) {
                    missing.add(c);
                } else {
                    diffs(c, out, missing);
                }
                continue;
            }
            V d = c.match;
            int dx = d.al - c.al, dy = d.at - c.at, dw = d.w() - c.w(), dh = d.h() - c.h();
            boolean dShown = d.shown();
            if (!dShown) {
                out.add(new Diff(c, d, dx, dy, dw, dh, "hidden"));
            } else if (Math.abs(dx) > TOL || Math.abs(dy) > TOL || Math.abs(dw) > TOL
                    || Math.abs(dh) > TOL) {
                out.add(new Diff(c, d, dx, dy, dw, dh, cause(c, d, dw, dh)));
            }
            diffs(c, out, missing);
        }
    }

    /** Which of the node's own differences no matched child, earlier sibling or parent explains. */
    static String cause(V a, V d, int dw, int dh) {
        StringBuilder s = new StringBuilder();
        boolean kidW = false, kidH = false;
        for (V k : a.kids) {
            if (k.match == null || !k.shown()) continue;
            kidW |= Math.abs(k.match.w() - k.w()) > TOL;
            kidH |= Math.abs(k.match.h() - k.h()) > TOL;
        }
        if (Math.abs(dw) > TOL && !kidW) s.append("w");
        if (Math.abs(dh) > TOL && !kidH) s.append("h");
        V p = a.parent;
        if (p != null && p.match != null) {
            boolean sibW = false, sibH = false;
            for (V k : p.kids) {
                if (k == a) break;
                if (k.match == null || !k.shown()) continue;
                sibW |= Math.abs(k.match.w() - k.w()) > TOL;
                sibH |= Math.abs(k.match.h() - k.h()) > TOL;
            }
            boolean parentW = Math.abs(p.match.w() - p.w()) > TOL;
            boolean parentH = Math.abs(p.match.h() - p.h()) > TOL;
            if (Math.abs(a.match.l - a.l) > TOL && !sibW && !parentW) s.append("x");
            if (Math.abs(a.match.t - a.t) > TOL && !sibH && !parentH) s.append("y");
        }
        return s.toString();
    }

    static void extras(V d, List<V> out) {
        for (V c : d.kids) {
            if (!c.shown()) continue;
            if (c.match == null && !hasMatch(c)) {
                if (c.w() > 0 && c.h() > 0) out.add(c);
            } else {
                extras(c, out);
            }
        }
    }

    /** Whether the view or a descendant is matched (an anchor below an unmatched wrapper). */
    static boolean hasMatch(V v) {
        if (v.match != null) return true;
        for (V k : v.kids) if (hasMatch(k)) return true;
        return false;
    }

    static int countShown(V v) {
        int n = v.shown() ? 1 : 0;
        for (V k : v.kids) n += countShown(k);
        return n;
    }

    // ---- accessibility nodes ---------------------------------------------------------------

    record N(String cls, String id, String text, String desc, int l, int t, int r, int b,
            String path) {
        String label() {
            String s = cls.substring(cls.lastIndexOf('.') + 1);
            if (!id.isEmpty()) s += " " + id.substring(id.indexOf(':') + 1);
            String x = !text.isEmpty() ? text : desc;
            if (!x.isEmpty()) s += " \"" + (x.length() > 30 ? x.substring(0, 30) + "…" : x) + '"';
            return s;
        }
    }

    static final Pattern BOUNDS = Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");

    /** The nodes of the last {@code roots} top-level nodes, flattened in tree order. */
    static List<N> parseNodes(Path file, int roots) throws Exception {
        List<N> out = new ArrayList<>();
        if (!Files.exists(file)) return out;
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
        Element h = doc.getDocumentElement();
        List<Element> tops = new ArrayList<>();
        for (Node c = h.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element e) tops.add(e);
        }
        int from = roots < 0 ? 0 : Math.max(0, tops.size() - roots);
        for (int i = from; i < tops.size(); i++) flatten(tops.get(i), String.valueOf(i - from), out);
        return out;
    }

    static int topCount(Path file) throws Exception {
        if (!Files.exists(file)) return 0;
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
        int n = 0;
        for (Node c = doc.getDocumentElement().getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element) n++;
        }
        return n;
    }

    static void flatten(Element e, String path, List<N> out) {
        Matcher m = BOUNDS.matcher(e.getAttribute("bounds"));
        if (m.matches()) {
            out.add(new N(e.getAttribute("class"), e.getAttribute("resource-id"),
                    e.getAttribute("text"), e.getAttribute("content-desc"),
                    Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), path));
        }
        int k = 0;
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element ce) flatten(ce, path + "." + k++, out);
        }
    }

    record NDiff(N a, N d, int dl, int dt, int dr, int db) {}

    /** Matches nodes by (id, text, desc), then text or desc, then id, then class in order. */
    static List<NDiff> matchNodes(List<N> as, List<N> ds, List<N> missing, List<N> extra) {
        N[] m = new N[as.size()];
        boolean[] used = new boolean[ds.size()];
        for (int level = 0; level < 4; level++) {
            int j = 0;
            for (int i = 0; i < as.size(); i++) {
                if (m[i] != null) continue;
                String k = nkey(as.get(i), level);
                if (k == null) continue;
                for (int x = j; x < ds.size(); x++) {
                    if (!used[x] && k.equals(nkey(ds.get(x), level))) {
                        m[i] = ds.get(x);
                        used[x] = true;
                        j = x + 1;
                        break;
                    }
                }
            }
        }
        List<NDiff> out = new ArrayList<>();
        for (int i = 0; i < as.size(); i++) {
            N a = as.get(i), d = m[i];
            if (d == null) {
                missing.add(a);
            } else {
                out.add(new NDiff(a, d, d.l - a.l, d.t - a.t, d.r - a.r, d.b - a.b));
            }
        }
        for (int x = 0; x < ds.size(); x++) if (!used[x]) extra.add(ds.get(x));
        return out;
    }

    static String parentPath(String path) {
        int i = path.lastIndexOf('.');
        return i < 0 ? "" : path.substring(0, i);
    }

    static String nkey(N n, int level) {
        String text = !n.text.isEmpty() ? n.text : n.desc;
        return switch (level) {
            case 0 -> n.id.isEmpty() && text.isEmpty() ? null : n.cls + "|" + n.id + "|" + text;
            case 1 -> text.isEmpty() ? null : "t|" + text;
            case 2 -> n.id.isEmpty() ? null : "i|" + n.id;
            default -> n.cls;
        };
    }

    static void find(Path xml, String by, String value) throws Exception {
        int tops = topCount(xml);
        // Topmost window first (the last top-level node), as a tap would land.
        for (int k = 1; k <= tops; k++) {
            List<N> nodes = parseNodes(xml, k);
            List<N> top = new ArrayList<>();
            for (N n : nodes) if (n.path.startsWith("0")) top.add(n);
            for (N n : top) {
                boolean hit = by.equals("id")
                        ? n.id.endsWith(":id/" + value) || n.id.equals(value)
                        : value.equals(n.text) || value.equals(n.desc);
                if (hit && n.r > n.l && n.b > n.t) {
                    System.out.println((n.l + n.r) / 2 + " " + (n.t + n.b) / 2);
                    return;
                }
            }
        }
        System.err.println("no node with " + by + " " + value + " in " + xml);
        System.exit(1);
    }

    // ---- pixels ------------------------------------------------------------------------------

    record Pixels(double ssim, double mismatch, int w, int h) {}

    static Pixels pixels(Path a, Path d, Path diffOut) throws IOException {
        BufferedImage ia = ImageIO.read(a.toFile()), id = ImageIO.read(d.toFile());
        int w = Math.min(ia.getWidth(), id.getWidth()), h = Math.min(ia.getHeight(), id.getHeight());
        float[][] ca = blur(rgb(ia, w, h), w, h), cd = blur(rgb(id, w, h), w, h);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        long bad = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float diff = Math.max(Math.abs(ca[0][i] - cd[0][i]),
                        Math.max(Math.abs(ca[1][i] - cd[1][i]), Math.abs(ca[2][i] - cd[2][i])));
                int g = (int) (0.299 * ca[0][i] + 0.587 * ca[1][i] + 0.114 * ca[2][i]);
                g = 160 + g * 95 / 255;
                if (diff > COLOR_TOL) {
                    bad++;
                    out.setRGB(x, y, 0xff0000 | (Math.max(0, 255 - (int) diff * 2) << 8));
                } else {
                    out.setRGB(x, y, g << 16 | g << 8 | g);
                }
            }
        }
        ImageIO.write(out, "png", diffOut.toFile());
        return new Pixels(ssim(luma(ca), luma(cd), w, h), 100.0 * bad / ((long) w * h), w, h);
    }

    static float[][] rgb(BufferedImage img, int w, int h) {
        float[][] c = new float[3][w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = img.getRGB(x, y);
                c[0][y * w + x] = p >> 16 & 0xff;
                c[1][y * w + x] = p >> 8 & 0xff;
                c[2][y * w + x] = p & 0xff;
            }
        }
        return c;
    }

    /** Two 3x3 box passes per channel: about a Gaussian of sigma 1.15. */
    static float[][] blur(float[][] c, int w, int h) {
        for (int ch = 0; ch < 3; ch++) {
            for (int pass = 0; pass < 2; pass++) c[ch] = box(c[ch], w, h);
        }
        return c;
    }

    static float[] box(float[] s, int w, int h) {
        float[] o = new float[s.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float sum = 0;
                int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        sum += s[yy * w + xx];
                        n++;
                    }
                }
                o[y * w + x] = sum / n;
            }
        }
        return o;
    }

    static float[] luma(float[][] c) {
        float[] l = new float[c[0].length];
        for (int i = 0; i < l.length; i++) l[i] = 0.299f * c[0][i] + 0.587f * c[1][i] + 0.114f * c[2][i];
        return l;
    }

    static double ssim(float[] a, float[] b, int w, int h) {
        final double c1 = 6.5025, c2 = 58.5225; // (0.01*255)^2, (0.03*255)^2
        double total = 0;
        int n = 0;
        for (int y = 0; y + 8 <= h; y += 4) {
            for (int x = 0; x + 8 <= w; x += 4) {
                double ma = 0, mb = 0;
                for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) {
                    ma += a[(y + j) * w + x + i];
                    mb += b[(y + j) * w + x + i];
                }
                ma /= 64;
                mb /= 64;
                double va = 0, vb = 0, cov = 0;
                for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) {
                    double da = a[(y + j) * w + x + i] - ma, db = b[(y + j) * w + x + i] - mb;
                    va += da * da;
                    vb += db * db;
                    cov += da * db;
                }
                va /= 63;
                vb /= 63;
                cov /= 63;
                total += (2 * ma * mb + c1) * (2 * cov + c2) / ((ma * ma + mb * mb + c1) * (va + vb + c2));
                n++;
            }
        }
        return n == 0 ? 0 : total / n;
    }

    // ---- one snapshot ------------------------------------------------------------------------

    static void snapshot(Path dir, String name, String title) throws Exception {
        Path aPng = dir.resolve(name + ".android.png"), dPng = dir.resolve(name + ".droiduin.png");
        V av = parseViews(dir.resolve(name + ".android.views.txt"));
        V dv = parseViews(dir.resolve(name + ".droiduin.views.txt"));
        List<Diff> diffs = new ArrayList<>();
        List<V> missing = new ArrayList<>(), extra = new ArrayList<>();
        int shown = 0, good = 0;
        if (av != null && dv != null) {
            matchViews(av, dv);
            diffs(av, diffs, missing);
            extras(dv, extra);
            shown = countShown(av) - 1;
            int lost = 0, own = 0;
            for (V v : missing) lost += countShown(v);
            for (Diff x : diffs) if (x.own()) own++;
            good = Math.max(0, shown - own - lost);
        }
        Path aXml = dir.resolve(name + ".android.a11y.xml");
        int roots = Math.max(1, topCount(aXml));
        List<N> an = parseNodes(aXml, -1), dn = parseNodes(dir.resolve(name + ".droiduin.a11y.xml"), roots);
        List<N> nMissing = new ArrayList<>(), nExtra = new ArrayList<>();
        List<NDiff> nd = matchNodes(an, dn, nMissing, nExtra);
        // A node is good when its size and its offset in its parent node match.
        HashMap<String, N> aByPath = new HashMap<>(), dByPath = new HashMap<>();
        for (N n : an) aByPath.put(n.path, n);
        for (N n : dn) dByPath.put(n.path, n);
        int nGood = 0;
        for (NDiff x : nd) {
            N ap = aByPath.get(parentPath(x.a.path)), dp = dByPath.get(parentPath(x.d.path));
            int rx = ap == null || dp == null ? 0 : (x.d.l - dp.l) - (x.a.l - ap.l);
            int ry = ap == null || dp == null ? 0 : (x.d.t - dp.t) - (x.a.t - ap.t);
            if (Math.abs(x.dr - x.dl) <= TOL && Math.abs(x.db - x.dt) <= TOL && Math.abs(rx) <= TOL
                    && Math.abs(ry) <= TOL) nGood++;
        }
        Pixels px = Files.exists(aPng) && Files.exists(dPng)
                ? pixels(aPng, dPng, dir.resolve(name + ".diff.png")) : null;

        double layout = shown > 0 ? 100.0 * good / shown : Double.NaN;
        double nodes = an.isEmpty() ? Double.NaN : 100.0 * nGood / an.size();
        double visual = px == null ? Double.NaN : 100 * Math.max(0, px.ssim);
        double score = mean(layout, nodes, visual);

        // JSON: the numbers and the cause diffs, for the index.
        StringBuilder j = new StringBuilder(4096);
        j.append("{\"title\":").append(js(title)).append(",\"name\":").append(js(name))
                .append(",\"score\":").append(num(score)).append(",\"layout\":").append(num(layout))
                .append(",\"nodes\":").append(num(nodes)).append(",\"visual\":").append(num(visual))
                .append(",\"mismatch\":").append(num(px == null ? Double.NaN : px.mismatch))
                .append(",\"views\":").append(shown).append(",\"viewDiffs\":").append(diffs.size())
                .append(",\"viewsMissing\":").append(missing.size())
                .append(",\"viewsExtra\":").append(extra.size())
                .append(",\"a11yNodes\":").append(an.size())
                .append(",\"a11yMissing\":").append(nMissing.size())
                .append(",\"causes\":[");
        boolean first = true;
        for (Diff x : diffs) {
            if (x.cause.isEmpty()) continue;
            if (!first) j.append(',');
            first = false;
            j.append("{\"cls\":").append(js(x.a.cls)).append(",\"id\":").append(js(x.a.id == null ? "" : x.a.id))
                    .append(",\"cause\":").append(js(x.cause)).append(",\"dx\":").append(x.d.l - x.a.l)
                    .append(",\"dy\":").append(x.d.t - x.a.t).append(",\"dw\":").append(x.dw)
                    .append(",\"dh\":").append(x.dh).append(",\"w\":").append(x.a.w())
                    .append(",\"h\":").append(x.a.h()).append(",\"parent\":")
                    .append(js(x.a.parent == null ? "" : x.a.parent.simple())).append('}');
        }
        // Accessibility nodes (Compose semantics too) the same way, as class "a11y:<class>".
        HashMap<String, NDiff> byPath = new HashMap<>();
        HashMap<String, List<NDiff>> kids = new HashMap<>();
        for (NDiff x : nd) {
            byPath.put(x.a.path, x);
            kids.computeIfAbsent(parentPath(x.a.path), k -> new ArrayList<>()).add(x);
        }
        for (NDiff x : nd) {
            int dw = x.dr - x.dl, dh = x.db - x.dt;
            boolean kidW = false, kidH = false;
            for (NDiff k : kids.getOrDefault(x.a.path, List.of())) {
                kidW |= Math.abs(k.dr - k.dl) > TOL;
                kidH |= Math.abs(k.db - k.dt) > TOL;
            }
            StringBuilder c = new StringBuilder();
            if (Math.abs(dw) > TOL && !kidW) c.append('w');
            if (Math.abs(dh) > TOL && !kidH) c.append('h');
            NDiff p = byPath.get(parentPath(x.a.path));
            int rx = 0, ry = 0;
            if (p != null) {
                rx = x.dl - p.dl;
                ry = x.dt - p.dt;
                boolean sibW = false, sibH = false;
                for (NDiff k : kids.getOrDefault(p.a.path, List.of())) {
                    if (k == x) break;
                    sibW |= Math.abs(k.dr - k.dl) > TOL;
                    sibH |= Math.abs(k.db - k.dt) > TOL;
                }
                if (Math.abs(rx) > TOL && !sibW && Math.abs(p.dr - p.dl) <= TOL) c.append('x');
                if (Math.abs(ry) > TOL && !sibH && Math.abs(p.db - p.dt) <= TOL) c.append('y');
            }
            if (c.length() == 0) continue;
            if (!first) j.append(',');
            first = false;
            j.append("{\"cls\":").append(js("a11y:" + x.a.cls)).append(",\"id\":").append(js(x.a.id))
                    .append(",\"cause\":").append(js(c.toString())).append(",\"dx\":").append(rx)
                    .append(",\"dy\":").append(ry).append(",\"dw\":").append(dw)
                    .append(",\"dh\":").append(dh).append(",\"w\":").append(x.a.r - x.a.l)
                    .append(",\"h\":").append(x.a.b - x.a.t).append(",\"parent\":")
                    .append(js(p == null ? "" : p.a.cls.substring(p.a.cls.lastIndexOf('.') + 1))).append('}');
        }
        j.append("]}");
        Files.writeString(dir.resolve(name + ".json"), j);

        // HTML page.
        StringBuilder h = new StringBuilder(32768);
        h.append("<!doctype html><meta charset=utf-8><title>").append(esc(title)).append("</title>")
                .append(STYLE).append("<h1>").append(esc(title)).append("</h1><p><a href=../../index.html>index</a></p>")
                .append("<p class=scores>score <b>").append(fmt(score)).append("</b> · layout ").append(fmt(layout))
                .append(" (").append(good).append('/').append(shown).append(" views with their own size and offset in the parent within ").append(TOL)
                .append(" px) · a11y nodes ").append(fmt(nodes)).append(" (").append(nGood).append('/')
                .append(an.size()).append(") · SSIM ").append(fmt(visual)).append(" · pixels differing ")
                .append(fmt(px == null ? Double.NaN : px.mismatch)).append("%</p>")
                .append("<div class=shots><figure><img src=\"").append(name).append(".android.png\"><figcaption>Android</figcaption></figure>")
                .append("<figure><img src=\"").append(name).append(".droiduin.png\"><figcaption>Droiduin</figcaption></figure>")
                .append("<figure><img src=\"").append(name).append(".diff.png\"><figcaption>difference (red)</figcaption></figure></div>");
        diffs.sort(Comparator.comparing((Diff x) -> x.cause.isEmpty()).thenComparing(
                x -> -(Math.abs(x.dw) + Math.abs(x.dh) + Math.abs(x.d.l - x.a.l) + Math.abs(x.d.t - x.a.t))));
        h.append("<h2>View differences (").append(diffs.size()).append(")</h2>")
                .append("<p>Cause: <code>w</code>/<code>h</code> the view's own size differs (no matched child differs that way); ")
                .append("<code>x</code>/<code>y</code> its offset in the parent differs (no earlier sibling or the parent explains it).</p>")
                .append("<table><tr><th>view<th>path<th>Android bounds<th>Droiduin bounds<th>dx<th>dy<th>dw<th>dh<th>cause</tr>");
        for (Diff x : diffs) {
            h.append("<tr").append(x.cause.isEmpty() ? "" : " class=cause").append("><td>").append(esc(x.a.label()))
                    .append("<td>").append(x.a.path).append("<td>").append(rect(x.a)).append("<td>").append(rect(x.d))
                    .append("<td>").append(x.dx).append("<td>").append(x.dy).append("<td>").append(x.dw)
                    .append("<td>").append(x.dh).append("<td>").append(x.cause).append("</tr>");
        }
        h.append("</table><h2>Views only on Android (").append(missing.size()).append(")</h2><ul>");
        for (V v : missing) h.append("<li>").append(esc(v.label())).append(' ').append(rect(v)).append(" at ").append(v.path);
        h.append("</ul><h2>Views only on Droiduin (").append(extra.size()).append(")</h2><ul>");
        for (V v : extra) h.append("<li>").append(esc(v.label())).append(' ').append(rect(v)).append(" at ").append(v.path);
        h.append("</ul><h2>Accessibility node differences</h2><table><tr><th>node<th>Android<th>Droiduin<th>dl<th>dt<th>dr<th>db</tr>");
        for (NDiff x : nd) {
            if (Math.abs(x.dl) <= TOL && Math.abs(x.dt) <= TOL && Math.abs(x.dr) <= TOL && Math.abs(x.db) <= TOL) continue;
            h.append("<tr><td>").append(esc(x.a.label())).append("<td>").append(nrect(x.a)).append("<td>")
                    .append(nrect(x.d)).append("<td>").append(x.dl).append("<td>").append(x.dt).append("<td>")
                    .append(x.dr).append("<td>").append(x.db).append("</tr>");
        }
        h.append("</table><h2>Nodes only on Android (").append(nMissing.size()).append(")</h2><ul>");
        for (N n : nMissing) h.append("<li>").append(esc(n.label())).append(' ').append(nrect(n));
        h.append("</ul><h2>Nodes only on Droiduin (").append(nExtra.size()).append(")</h2><ul>");
        for (N n : nExtra) h.append("<li>").append(esc(n.label())).append(' ').append(nrect(n));
        h.append("</ul>");
        Files.writeString(dir.resolve(name + ".html"), h);
        System.out.printf(Locale.ROOT, "%s: score %s, layout %s (%d/%d), nodes %s, ssim %s, mismatch %s%%%n",
                title, fmt(score), fmt(layout), good, shown, fmt(nodes), fmt(visual),
                fmt(px == null ? Double.NaN : px.mismatch));
    }

    // ---- index ---------------------------------------------------------------------------------

    static final Pattern NUM = Pattern.compile("\"(\\w+)\":(-?[\\d.]+|null|\"(?:[^\"\\\\]|\\\\.)*\")");

    static void index(Path dir) throws Exception {
        List<Map<String, String>> reports = new ArrayList<>();
        // gap key -> [count, apps]
        TreeMap<String, Object[]> gaps = new TreeMap<>();
        List<Path> files;
        try (var s = Files.walk(dir)) {
            files = s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        Pattern cause = Pattern.compile("\\{\"cls\":(\"[^\"]*\"),\"id\":(\"[^\"]*\"),\"cause\":\"(\\w*)\",\"dx\":(-?\\d+),\"dy\":(-?\\d+),\"dw\":(-?\\d+),\"dh\":(-?\\d+),\"w\":(-?\\d+),\"h\":(-?\\d+),\"parent\":(\"[^\"]*\")\\}");
        for (Path f : files) {
            String text = Files.readString(f);
            int c = text.indexOf(",\"causes\":");
            Map<String, String> r = new LinkedHashMap<>();
            Matcher m = NUM.matcher(c < 0 ? text : text.substring(0, c));
            while (m.find()) r.put(m.group(1), unjs(m.group(2)));
            r.put("href", dir.relativize(f).toString().replaceAll("\\.json$", ".html"));
            reports.add(r);
            if (c < 0) continue;
            Matcher g = cause.matcher(text.substring(c));
            String app = r.get("title");
            while (g.find()) {
                String cls = unjs(g.group(1));
                for (char k : g.group(3).toCharArray()) {
                    int delta = switch (k) {
                        case 'w' -> Integer.parseInt(g.group(6));
                        case 'h' -> Integer.parseInt(g.group(7));
                        case 'x' -> Integer.parseInt(g.group(4));
                        default -> Integer.parseInt(g.group(5));
                    };
                    String gk = cls + "\t" + k;
                    Object[] e = gaps.computeIfAbsent(gk, x -> new Object[] {0, new TreeMap<String, Integer>(), new TreeMap<Integer, Integer>()});
                    e[0] = (Integer) e[0] + 1;
                    @SuppressWarnings("unchecked") TreeMap<String, Integer> apps = (TreeMap<String, Integer>) e[1];
                    apps.merge(app.replaceAll(" .*", ""), 1, Integer::sum);
                    @SuppressWarnings("unchecked") TreeMap<Integer, Integer> deltas = (TreeMap<Integer, Integer>) e[2];
                    deltas.merge(delta, 1, Integer::sum);
                }
            }
        }
        // gaps.tsv: class, kind, nodes, apps, the most common deltas, app list; most apps first.
        List<Map.Entry<String, Object[]>> rows = new ArrayList<>(gaps.entrySet());
        rows.sort(Comparator.comparing((Map.Entry<String, Object[]> e) -> -((Map<?, ?>) e.getValue()[1]).size())
                .thenComparing(e -> -(Integer) e.getValue()[0]));
        StringBuilder tsv = new StringBuilder("class\tkind\tnodes\tapps\tdeltas\tapp list\n");
        StringBuilder gh = new StringBuilder("<table><tr><th>class<th>kind<th>nodes<th>apps<th>common deltas (px: count)<th>apps</tr>");
        for (var e : rows) {
            @SuppressWarnings("unchecked") TreeMap<String, Integer> apps = (TreeMap<String, Integer>) e.getValue()[1];
            @SuppressWarnings("unchecked") TreeMap<Integer, Integer> deltas = (TreeMap<Integer, Integer>) e.getValue()[2];
            List<Map.Entry<Integer, Integer>> ds = new ArrayList<>(deltas.entrySet());
            ds.sort(Comparator.comparing((Map.Entry<Integer, Integer> x) -> -x.getValue()));
            StringBuilder dtext = new StringBuilder();
            for (int i = 0; i < Math.min(6, ds.size()); i++) {
                if (i > 0) dtext.append(' ');
                dtext.append(ds.get(i).getKey() > 0 ? "+" : "").append(ds.get(i).getKey()).append(':').append(ds.get(i).getValue());
            }
            String[] k = e.getKey().split("\t");
            tsv.append(k[0]).append('\t').append(k[1]).append('\t').append(e.getValue()[0]).append('\t')
                    .append(apps.size()).append('\t').append(dtext).append('\t').append(String.join(",", apps.keySet())).append('\n');
            gh.append("<tr><td>").append(esc(k[0])).append("<td>").append(k[1]).append("<td>").append(e.getValue()[0])
                    .append("<td>").append(apps.size()).append("<td>").append(dtext).append("<td>")
                    .append(esc(String.join(", ", apps.keySet()))).append("</tr>");
        }
        gh.append("</table>");
        Files.writeString(dir.resolve("gaps.tsv"), tsv);
        StringBuilder h = new StringBuilder(STYLE);
        h.insert(0, "<!doctype html><meta charset=utf-8><title>Fidelity</title>");
        h.append("<h1>Fidelity against the reference emulator</h1><p>Score: the mean of layout (views whose size and offset in the parent are within ")
                .append(TOL).append(" px), accessibility nodes within ").append(TOL)
                .append(" px, and SSIM of the blurred screenshots. Gaps: view differences no child, earlier sibling or parent explains, by class (a11y: accessibility nodes the same way, which covers Compose).</p>")
                .append("<table><tr><th>snapshot<th>score<th>layout<th>a11y nodes<th>SSIM<th>pixels differing %<th>views<th>view diffs<th>missing<th>extra</tr>");
        reports.sort(Comparator.comparing(r -> r.getOrDefault("title", "")));
        for (var r : reports) {
            h.append("<tr><td><a href=\"").append(esc(r.get("href"))).append("\">").append(esc(r.get("title")))
                    .append("</a><td>").append(r.get("score")).append("<td>").append(r.get("layout"))
                    .append("<td>").append(r.get("nodes")).append("<td>").append(r.get("visual"))
                    .append("<td>").append(r.get("mismatch")).append("<td>").append(r.get("views"))
                    .append("<td>").append(r.get("viewDiffs")).append("<td>").append(r.get("viewsMissing"))
                    .append("<td>").append(r.get("viewsExtra")).append("</tr>");
        }
        h.append("</table><h2>Gaps by class</h2>").append(gh);
        Files.writeString(dir.resolve("index.html"), h);
        System.out.println(dir.resolve("index.html"));
    }

    // ---- formatting ------------------------------------------------------------------------------

    static final String STYLE = "<style>body{font:14px sans-serif;margin:16px;color:#222}"
            + "table{border-collapse:collapse}td,th{border:1px solid #ccc;padding:2px 6px;text-align:left}"
            + "tr.cause{background:#fff2cc}.shots{display:flex;gap:12px;flex-wrap:wrap}"
            + "img{max-width:360px;border:1px solid #888}figure{margin:0}.scores{font-size:16px}</style>";

    static double mean(double... xs) {
        double s = 0;
        int n = 0;
        for (double x : xs) if (!Double.isNaN(x)) { s += x; n++; }
        return n == 0 ? Double.NaN : s / n;
    }

    static String fmt(double x) { return Double.isNaN(x) ? "-" : String.format(Locale.ROOT, "%.1f", x); }
    static String num(double x) { return Double.isNaN(x) ? "null" : String.format(Locale.ROOT, "%.2f", x); }
    static String rect(V v) { return "[" + v.al + "," + v.at + "][" + (v.al + v.w()) + "," + (v.at + v.h()) + "]"; }
    static String nrect(N n) { return "[" + n.l + "," + n.t + "][" + n.r + "," + n.b + "]"; }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static String js(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < ' ') b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    static String unjs(String s) {
        if (!s.startsWith("\"")) return s;
        return s.substring(1, s.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
    }
}
