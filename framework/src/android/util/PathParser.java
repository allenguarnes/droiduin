/*
 * Copyright (C) 2015 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/util/PathParser.java,
// libs/hwui/PathParser.cpp and libs/hwui/utils/VectorDrawableUtils.cpp @ android-15.0.0_r36

package android.util;

import android.graphics.Path;

import droiduin.Internal;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SVG path data ({@code android:pathData}, the "d" attribute) to {@link Path}. All commands
 * {@code MmLlHhVvCcSsQqTtAaZz} are supported with hwui's tokenizing and validation rules; arcs
 * are converted to cubic Béziers. Parsed paths are cached per string (vector drawables repeat
 * the same icons), so a string is parsed once per process. {@link PathData} keeps the commands
 * unresolved, so compatible paths can be interpolated (animated {@code pathData} morphing) and
 * resolved into a reused path without allocating.
 *
 * <p>Not public API in Android ({@code @hide}).
 */
@Internal
public class PathParser {
    /** Cached parsed paths; access-ordered, so the eldest entry is the least recently used. */
    private static final int CACHE_SIZE = 512;
    private static final Map<String, Path> sCache = new LinkedHashMap<String, Path>(64, 0.75f,
            true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Path> eldest) {
            return size() > CACHE_SIZE;
        }
    };

    private PathParser() {}

    /**
     * A new path for {@code pathString}.
     *
     * @throws IllegalArgumentException if the string is null, empty or malformed
     */
    @Internal
    public static Path createPathFromPathData(String pathString) {
        return new Path(sharedPath(pathString));
    }

    /**
     * The cached path for {@code pathString}, shared by every caller: never mutate it (copy it
     * with {@code new Path(path)} first).
     *
     * @throws IllegalArgumentException if the string is null, empty or malformed
     */
    @Internal
    public static Path sharedPath(String pathString) {
        if (pathString == null) {
            throw new IllegalArgumentException("Path string can not be null.");
        }
        synchronized (sCache) {
            Path p = sCache.get(pathString);
            if (p != null) {
                return p;
            }
        }
        Path p = parse(pathString);
        synchronized (sCache) {
            sCache.put(pathString, p);
        }
        return p;
    }

    // ---- tokenizer (hwui PathParser.cpp) ----

    private static Path parse(String s) {
        final Path p = new Path();
        resolve(tokenize(s, new PathData()), p);
        return p;
    }

    /** Splits {@code s} into commands and their floats, into {@code out} (cleared first). */
    private static PathData tokenize(String s, PathData out) {
        out.mVerbCount = 0;
        out.mPointCount = 0;
        final int len = s.length();
        int start = 0;
        while (start < len && Character.isWhitespace(s.charAt(start))) {
            start++;
        }
        if (start == len) {
            throw new IllegalArgumentException("Path string cannot be empty.");
        }
        while (start < len) {
            int end = nextStart(s, start + 1);
            final char verb = s.charAt(start);
            final int first = out.mPointCount;
            // Floats after the command letter, up to the next command.
            int p = start + 1;
            while (p < end) {
                char c = s.charAt(p);
                if (c == ' ' || c == ',' || Character.isWhitespace(c)) {
                    p++;
                    continue;
                }
                int numEnd = numberEnd(s, p, end);
                if (numEnd == p) {
                    throw new IllegalArgumentException("Float format error when parsing: "
                            + s.substring(p, end) + " Failure occurred at position " + start
                            + " of path: " + s);
                }
                final float value;
                try {
                    value = parseFloat(s, p, numEnd);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Float format error when parsing: "
                            + s.substring(p, numEnd) + " Failure occurred at position " + start
                            + " of path: " + s);
                }
                out.addPoint(value);
                p = numEnd;
            }
            validate(verb, out.mPointCount - first, s, start);
            out.addVerb(verb, out.mPointCount - first);
            start = end;
        }
        if (out.mVerbCount == 0) {
            throw new IllegalArgumentException("No verbs found in the string for pathData: " + s);
        }
        return out;
    }

    /** Powers of ten a float holds exactly. */
    private static final float[] POW10 = {
        1f, 1e1f, 1e2f, 1e3f, 1e4f, 1e5f, 1e6f, 1e7f, 1e8f, 1e9f, 1e10f,
    };

    /**
     * {@code Float.parseFloat(s.substring(from, to))}. Plain decimals whose digits fit a
     * float's mantissa (nearly every number of a vector drawable's path) are computed here
     * without a substring or the JDK's decimal parser: the digits as an integer up to 2^24 and
     * a power of ten up to 10^10 are both exact floats, so their one division rounds exactly
     * as parsing the decimal does.
     */
    static float parseFloat(String s, int from, int to) {
        int i = from;
        boolean negative = false;
        if (i < to) {
            char c = s.charAt(i);
            if (c == '-' || c == '+') {
                negative = c == '-';
                i++;
            }
        }
        int mantissa = 0;
        int digits = 0;
        int fraction = -1;
        for (; i < to; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                mantissa = mantissa * 10 + (c - '0');
                if (mantissa > 1 << 24) {
                    return Float.parseFloat(s.substring(from, to));
                }
                digits++;
                if (fraction >= 0) {
                    fraction++;
                }
            } else if (c == '.' && fraction < 0) {
                fraction = 0;
            } else {
                return Float.parseFloat(s.substring(from, to));
            }
        }
        if (digits == 0 || fraction >= POW10.length) {
            return Float.parseFloat(s.substring(from, to));
        }
        float value = fraction > 0 ? mantissa / POW10[fraction] : mantissa;
        return negative ? -value : value;
    }

    /** Resolvers, reused so per-frame morphing does not allocate. */
    private static final ThreadLocal<Resolver> sResolver = ThreadLocal.withInitial(Resolver::new);

    /** Appends the commands of {@code data} to {@code out}. */
    private static void resolve(PathData data, Path out) {
        final Resolver r = sResolver.get();
        r.reset(out);
        char previous = 'm';
        int off = 0;
        for (int i = 0; i < data.mVerbCount; i++) {
            final char verb = data.mVerbs[i];
            final int n = data.mVerbSizes[i];
            r.addCommand(previous, verb, data.mPoints, off, n);
            off += n;
            previous = verb;
        }
        r.path = null;
    }

    // ---- path data for morphing (AOSP PathParser.PathData, hwui PathParser) ----

    /**
     * Path data as commands and their floats, unresolved, so two compatible paths can be
     * interpolated (AnimatedVectorDrawable {@code pathData} morphing).
     */
    @Internal
    public static class PathData {
        char[] mVerbs = new char[8];
        int[] mVerbSizes = new int[8];
        float[] mPoints = new float[32];
        int mVerbCount;
        int mPointCount;

        @Internal
        public PathData() {}

        @Internal
        public PathData(PathData data) {
            setPathData(data);
        }

        /** @throws IllegalArgumentException if the string is null, empty or malformed */
        @Internal
        public PathData(String pathString) {
            if (pathString == null) {
                throw new IllegalArgumentException("Path string can not be null.");
            }
            tokenize(pathString, this);
        }

        /** Copies {@code source}, reusing this data's arrays when they are large enough. */
        @Internal
        public void setPathData(PathData source) {
            if (mVerbs.length < source.mVerbCount) {
                mVerbs = new char[source.mVerbCount];
                mVerbSizes = new int[source.mVerbCount];
            }
            if (mPoints.length < source.mPointCount) {
                mPoints = new float[source.mPointCount];
            }
            System.arraycopy(source.mVerbs, 0, mVerbs, 0, source.mVerbCount);
            System.arraycopy(source.mVerbSizes, 0, mVerbSizes, 0, source.mVerbCount);
            System.arraycopy(source.mPoints, 0, mPoints, 0, source.mPointCount);
            mVerbCount = source.mVerbCount;
            mPointCount = source.mPointCount;
        }

        void addPoint(float v) {
            if (mPointCount == mPoints.length) {
                mPoints = java.util.Arrays.copyOf(mPoints, mPointCount * 2);
            }
            mPoints[mPointCount++] = v;
        }

        void addVerb(char verb, int size) {
            if (mVerbCount == mVerbs.length) {
                mVerbs = java.util.Arrays.copyOf(mVerbs, mVerbCount * 2);
                mVerbSizes = java.util.Arrays.copyOf(mVerbSizes, mVerbCount * 2);
            }
            mVerbs[mVerbCount] = verb;
            mVerbSizes[mVerbCount++] = size;
        }
    }

    /** Whether {@code a} and {@code b} have the same commands with the same float counts. */
    @Internal
    public static boolean canMorph(PathData a, PathData b) {
        if (a == null || b == null || a.mVerbCount != b.mVerbCount) {
            return false;
        }
        for (int i = 0; i < a.mVerbCount; i++) {
            if (a.mVerbs[i] != b.mVerbs[i] || a.mVerbSizes[i] != b.mVerbSizes[i]) {
                return false;
            }
        }
        return true;
    }

    /** Whether {@code a} and {@code b} are the same commands with the same floats. */
    @Internal
    public static boolean equalPathData(PathData a, PathData b) {
        return canMorph(a, b) && a.mPointCount == b.mPointCount
                && java.util.Arrays.equals(a.mPoints, 0, a.mPointCount, b.mPoints, 0,
                        b.mPointCount);
    }

    /**
     * Writes into {@code out} the floats of {@code from} and {@code to} interpolated at
     * {@code fraction}; false (and {@code out} unchanged) when they cannot morph.
     */
    @Internal
    public static boolean interpolatePathData(PathData out, PathData from, PathData to,
            float fraction) {
        if (!canMorph(from, to)) {
            return false;
        }
        if (out.mVerbCount != from.mVerbCount || out.mPointCount != from.mPointCount
                || !canMorph(out, from)) {
            out.setPathData(from);
        }
        final float[] a = from.mPoints;
        final float[] b = to.mPoints;
        final float[] o = out.mPoints;
        for (int i = 0, n = from.mPointCount; i < n; i++) {
            o[i] = a[i] * (1 - fraction) + b[i] * fraction;
        }
        return true;
    }

    /** Resets {@code outPath} to the path of {@code data}. */
    @Internal
    public static void createPathFromPathData(Path outPath, PathData data) {
        outPath.rewind();
        resolve(data, outPath);
    }

    /** Index of the next command letter at or after {@code from} ('e'/'E' are exponents). */
    private static int nextStart(String s, int from) {
        final int len = s.length();
        for (int i = from; i < len; i++) {
            char c = s.charAt(i);
            if (((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) && c != 'e' && c != 'E') {
                return i;
            }
        }
        return len;
    }

    /**
     * End of the number starting at {@code p}: an optional sign, digits with at most one dot,
     * and an optional exponent. As hwui, a sign or a second dot starts the next number.
     */
    private static int numberEnd(String s, int p, int end) {
        int i = p;
        if (i < end && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
            i++;
        }
        boolean dot = false;
        boolean digits = false;
        while (i < end) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                digits = true;
            } else if (c == '.' && !dot) {
                dot = true;
            } else {
                break;
            }
            i++;
        }
        if (!digits) {
            return p;
        }
        if (i < end && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int e = i + 1;
            if (e < end && (s.charAt(e) == '-' || s.charAt(e) == '+')) {
                e++;
            }
            int d = e;
            while (d < end && s.charAt(d) >= '0' && s.charAt(d) <= '9') {
                d++;
            }
            if (d > e) {
                i = d;
            }
        }
        return i;
    }

    private static void validate(char verb, int points, String s, int at) {
        final int expected;
        switch (verb) {
            case 'z': case 'Z':
                expected = 0;
                break;
            case 'm': case 'l': case 't': case 'M': case 'L': case 'T':
                expected = 2;
                break;
            case 'h': case 'v': case 'H': case 'V':
                expected = 1;
                break;
            case 'c': case 'C':
                expected = 6;
                break;
            case 's': case 'q': case 'S': case 'Q':
                expected = 4;
                break;
            case 'a': case 'A':
                expected = 7;
                break;
            default:
                throw new IllegalArgumentException(verb + " is not a valid verb. "
                        + "Failure occurred at position " + at + " of path: " + s);
        }
        if (expected == 0 ? points == 0 : points % expected == 0) {
            return;
        }
        throw new IllegalArgumentException(verb + " needs to be followed by "
                + (expected > 0 ? "a multiple of " : "") + expected + " floats. However, "
                + points + " float(s) are found. Failure occurred at position " + at
                + " of path: " + s);
    }

    // ---- commands to path (VectorDrawableUtils.cpp PathResolver) ----

    private static final class Resolver {
        Path path;
        float currentX, currentY, ctrlPointX, ctrlPointY, segmentStartX, segmentStartY;

        void reset(Path out) {
            path = out;
            currentX = currentY = ctrlPointX = ctrlPointY = segmentStartX = segmentStartY = 0;
        }

        void addCommand(char previousCmd, char cmd, float[] p, int off, int n) {
            final Path out = path;
            int incr = 2;
            switch (cmd) {
                case 'z': case 'Z':
                    out.close();
                    // The pen moves back to the contour start, for the next relative command.
                    currentX = segmentStartX;
                    currentY = segmentStartY;
                    ctrlPointX = segmentStartX;
                    ctrlPointY = segmentStartY;
                    out.moveTo(currentX, currentY);
                    return;
                case 'h': case 'H': case 'v': case 'V':
                    incr = 1;
                    break;
                case 'c': case 'C':
                    incr = 6;
                    break;
                case 's': case 'S': case 'q': case 'Q':
                    incr = 4;
                    break;
                case 'a': case 'A':
                    incr = 7;
                    break;
                default:
                    break;
            }
            for (int k = off, end = off + n; k < end; k += incr) {
                float rx, ry;
                switch (cmd) {
                    case 'm':
                        currentX += p[k];
                        currentY += p[k + 1];
                        if (k > off) {
                            // Pairs after the first are implicit lineto commands.
                            out.rLineTo(p[k], p[k + 1]);
                        } else {
                            out.rMoveTo(p[k], p[k + 1]);
                            segmentStartX = currentX;
                            segmentStartY = currentY;
                        }
                        break;
                    case 'M':
                        currentX = p[k];
                        currentY = p[k + 1];
                        if (k > off) {
                            out.lineTo(p[k], p[k + 1]);
                        } else {
                            out.moveTo(p[k], p[k + 1]);
                            segmentStartX = currentX;
                            segmentStartY = currentY;
                        }
                        break;
                    case 'l':
                        out.rLineTo(p[k], p[k + 1]);
                        currentX += p[k];
                        currentY += p[k + 1];
                        break;
                    case 'L':
                        out.lineTo(p[k], p[k + 1]);
                        currentX = p[k];
                        currentY = p[k + 1];
                        break;
                    case 'h':
                        out.rLineTo(p[k], 0);
                        currentX += p[k];
                        break;
                    case 'H':
                        out.lineTo(p[k], currentY);
                        currentX = p[k];
                        break;
                    case 'v':
                        out.rLineTo(0, p[k]);
                        currentY += p[k];
                        break;
                    case 'V':
                        out.lineTo(currentX, p[k]);
                        currentY = p[k];
                        break;
                    case 'c':
                        out.rCubicTo(p[k], p[k + 1], p[k + 2], p[k + 3], p[k + 4], p[k + 5]);
                        ctrlPointX = currentX + p[k + 2];
                        ctrlPointY = currentY + p[k + 3];
                        currentX += p[k + 4];
                        currentY += p[k + 5];
                        break;
                    case 'C':
                        out.cubicTo(p[k], p[k + 1], p[k + 2], p[k + 3], p[k + 4], p[k + 5]);
                        currentX = p[k + 4];
                        currentY = p[k + 5];
                        ctrlPointX = p[k + 2];
                        ctrlPointY = p[k + 3];
                        break;
                    case 's':
                        rx = 0;
                        ry = 0;
                        if (isCubic(previousCmd)) {
                            rx = currentX - ctrlPointX;
                            ry = currentY - ctrlPointY;
                        }
                        out.rCubicTo(rx, ry, p[k], p[k + 1], p[k + 2], p[k + 3]);
                        ctrlPointX = currentX + p[k];
                        ctrlPointY = currentY + p[k + 1];
                        currentX += p[k + 2];
                        currentY += p[k + 3];
                        break;
                    case 'S':
                        rx = currentX;
                        ry = currentY;
                        if (isCubic(previousCmd)) {
                            rx = 2 * currentX - ctrlPointX;
                            ry = 2 * currentY - ctrlPointY;
                        }
                        out.cubicTo(rx, ry, p[k], p[k + 1], p[k + 2], p[k + 3]);
                        ctrlPointX = p[k];
                        ctrlPointY = p[k + 1];
                        currentX = p[k + 2];
                        currentY = p[k + 3];
                        break;
                    case 'q':
                        out.rQuadTo(p[k], p[k + 1], p[k + 2], p[k + 3]);
                        ctrlPointX = currentX + p[k];
                        ctrlPointY = currentY + p[k + 1];
                        currentX += p[k + 2];
                        currentY += p[k + 3];
                        break;
                    case 'Q':
                        out.quadTo(p[k], p[k + 1], p[k + 2], p[k + 3]);
                        ctrlPointX = p[k];
                        ctrlPointY = p[k + 1];
                        currentX = p[k + 2];
                        currentY = p[k + 3];
                        break;
                    case 't':
                        rx = 0;
                        ry = 0;
                        if (isQuad(previousCmd)) {
                            rx = currentX - ctrlPointX;
                            ry = currentY - ctrlPointY;
                        }
                        out.rQuadTo(rx, ry, p[k], p[k + 1]);
                        ctrlPointX = currentX + rx;
                        ctrlPointY = currentY + ry;
                        currentX += p[k];
                        currentY += p[k + 1];
                        break;
                    case 'T':
                        rx = currentX;
                        ry = currentY;
                        if (isQuad(previousCmd)) {
                            rx = 2 * currentX - ctrlPointX;
                            ry = 2 * currentY - ctrlPointY;
                        }
                        out.quadTo(rx, ry, p[k], p[k + 1]);
                        ctrlPointX = rx;
                        ctrlPointY = ry;
                        currentX = p[k];
                        currentY = p[k + 1];
                        break;
                    case 'a':
                        arc(out, currentX, currentY, p[k + 5] + currentX, p[k + 6] + currentY,
                                p[k], p[k + 1], p[k + 2], p[k + 3] != 0, p[k + 4] != 0);
                        currentX += p[k + 5];
                        currentY += p[k + 6];
                        ctrlPointX = currentX;
                        ctrlPointY = currentY;
                        break;
                    case 'A':
                        arc(out, currentX, currentY, p[k + 5], p[k + 6], p[k], p[k + 1],
                                p[k + 2], p[k + 3] != 0, p[k + 4] != 0);
                        currentX = p[k + 5];
                        currentY = p[k + 6];
                        ctrlPointX = currentX;
                        ctrlPointY = currentY;
                        break;
                    default:
                        throw new IllegalArgumentException("Unsupported command: " + cmd);
                }
                previousCmd = cmd;
            }
        }

        private static boolean isCubic(char c) {
            return c == 'c' || c == 's' || c == 'C' || c == 'S';
        }

        private static boolean isQuad(char c) {
            return c == 'q' || c == 't' || c == 'Q' || c == 'T';
        }
    }

    // ---- arcs (SVG 1.1 F.6 endpoint to center parameterization, then cubic segments) ----

    /**
     * Appends the elliptical arc from (x0, y0) to (x1, y1) with radii (a, b) rotated by
     * {@code theta} degrees. A zero radius is a straight line and equal end points draw nothing,
     * as in the SVG spec and Skia; radii too small to reach are scaled up.
     */
    private static void arc(Path p, float x0, float y0, float x1, float y1, float a, float b,
            float theta, boolean largeArc, boolean sweep) {
        if (x0 == x1 && y0 == y1) {
            return;
        }
        if (a == 0 || b == 0) {
            p.lineTo(x1, y1);
            return;
        }
        arc(p, x0, y0, x1, y1, Math.abs((double) a), Math.abs((double) b), theta, largeArc,
                sweep);
    }

    private static void arc(Path p, float x0, float y0, float x1, float y1, double a, double b,
            float theta, boolean largeArc, boolean sweep) {
        final double thetaD = Math.toRadians(theta);
        final double cosTheta = Math.cos(thetaD);
        final double sinTheta = Math.sin(thetaD);
        // Points in the frame where the ellipse is a unit circle.
        final double x0p = (x0 * cosTheta + y0 * sinTheta) / a;
        final double y0p = (-x0 * sinTheta + y0 * cosTheta) / b;
        final double x1p = (x1 * cosTheta + y1 * sinTheta) / a;
        final double y1p = (-x1 * sinTheta + y1 * cosTheta) / b;
        final double dx = x0p - x1p;
        final double dy = y0p - y1p;
        final double xm = (x0p + x1p) / 2;
        final double ym = (y0p + y1p) / 2;
        final double dsq = dx * dx + dy * dy;
        if (dsq == 0.0) {
            return;
        }
        final double disc = 1.0 / dsq - 1.0 / 4.0;
        if (disc < 0.0) {
            // The radii are too small: scale them so the end points sit on a diameter.
            final double adjust = Math.sqrt(dsq) / 1.99999;
            arc(p, x0, y0, x1, y1, a * adjust, b * adjust, theta, largeArc, sweep);
            return;
        }
        final double s = Math.sqrt(disc);
        final double sdx = s * dx;
        final double sdy = s * dy;
        double cx;
        double cy;
        if (largeArc == sweep) {
            cx = xm - sdy;
            cy = ym + sdx;
        } else {
            cx = xm + sdy;
            cy = ym - sdx;
        }
        final double eta0 = Math.atan2(y0p - cy, x0p - cx);
        final double eta1 = Math.atan2(y1p - cy, x1p - cx);
        double sweepAngle = eta1 - eta0;
        if (sweep != (sweepAngle >= 0)) {
            sweepAngle += sweepAngle > 0 ? -2 * Math.PI : 2 * Math.PI;
        }
        cx *= a;
        cy *= b;
        final double tcx = cx;
        cx = cx * cosTheta - cy * sinTheta;
        cy = tcx * sinTheta + cy * cosTheta;
        arcToBezier(p, cx, cy, a, b, x0, y0, thetaD, eta0, sweepAngle);
    }

    /**
     * Cubic Béziers for an elliptical arc of center (cx, cy), radii (a, b) and rotation
     * {@code theta} from angle {@code start} over {@code sweep} radians, starting at
     * (e1x, e1y), at most a quarter turn each (L. Maisonobe, "Drawing an elliptical arc using
     * polylines, quadratic or cubic Bézier curves").
     */
    private static void arcToBezier(Path p, double cx, double cy, double a, double b,
            double e1x, double e1y, double theta, double start, double sweep) {
        final int segments = (int) Math.ceil(Math.abs(sweep * 4 / Math.PI));
        double eta1 = start;
        final double cosTheta = Math.cos(theta);
        final double sinTheta = Math.sin(theta);
        final double cosEta1 = Math.cos(eta1);
        final double sinEta1 = Math.sin(eta1);
        double ep1x = (-a * cosTheta * sinEta1) - (b * sinTheta * cosEta1);
        double ep1y = (-a * sinTheta * sinEta1) + (b * cosTheta * cosEta1);
        final double perSegment = sweep / segments;
        for (int i = 0; i < segments; i++) {
            final double eta2 = eta1 + perSegment;
            final double sinEta2 = Math.sin(eta2);
            final double cosEta2 = Math.cos(eta2);
            final double e2x = cx + (a * cosTheta * cosEta2) - (b * sinTheta * sinEta2);
            final double e2y = cy + (a * sinTheta * cosEta2) + (b * cosTheta * sinEta2);
            final double ep2x = -a * cosTheta * sinEta2 - b * sinTheta * cosEta2;
            final double ep2y = -a * sinTheta * sinEta2 + b * cosTheta * cosEta2;
            final double tanDiff2 = Math.tan((eta2 - eta1) / 2);
            final double alpha = Math.sin(eta2 - eta1)
                    * (Math.sqrt(4 + (3 * tanDiff2 * tanDiff2)) - 1) / 3;
            p.cubicTo((float) (e1x + alpha * ep1x), (float) (e1y + alpha * ep1y),
                    (float) (e2x - alpha * ep2x), (float) (e2y - alpha * ep2y),
                    (float) e2x, (float) e2y);
            eta1 = eta2;
            e1x = e2x;
            e1y = e2y;
            ep1x = ep2x;
            ep1y = ep2y;
        }
    }
}
