/*
 * Copyright (C) 2006 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/text/TextUtils.java @ android-15.0.0_r36

package android.text;

import android.text.style.ReplacementSpan;
import android.view.View;

import java.util.Iterator;
import java.util.Locale;

import libcore.util.EmptyArray;

/**
 * Text helpers: the pure string and span utilities and ellipsizing from AOSP. Caps modes,
 * parceling and presentation helpers stay {@link droiduin.NotImplemented}.
 */
public class TextUtils {
    // Parcelable span type ids (AOSP TextUtils, hidden there).
    @droiduin.Internal public static final int ALIGNMENT_SPAN = 1;
    @droiduin.Internal public static final int FOREGROUND_COLOR_SPAN = 2;
    @droiduin.Internal public static final int RELATIVE_SIZE_SPAN = 3;
    @droiduin.Internal public static final int SCALE_X_SPAN = 4;
    @droiduin.Internal public static final int STRIKETHROUGH_SPAN = 5;
    @droiduin.Internal public static final int UNDERLINE_SPAN = 6;
    @droiduin.Internal public static final int STYLE_SPAN = 7;
    @droiduin.Internal public static final int BULLET_SPAN = 8;
    @droiduin.Internal public static final int QUOTE_SPAN = 9;
    @droiduin.Internal public static final int LEADING_MARGIN_SPAN = 10;
    @droiduin.Internal public static final int URL_SPAN = 11;
    @droiduin.Internal public static final int BACKGROUND_COLOR_SPAN = 12;
    @droiduin.Internal public static final int TYPEFACE_SPAN = 13;
    @droiduin.Internal public static final int SUPERSCRIPT_SPAN = 14;
    @droiduin.Internal public static final int SUBSCRIPT_SPAN = 15;
    @droiduin.Internal public static final int ABSOLUTE_SIZE_SPAN = 16;
    @droiduin.Internal public static final int TEXT_APPEARANCE_SPAN = 17;
    @droiduin.Internal public static final int ANNOTATION = 18;
    @droiduin.Internal public static final int LOCALE_SPAN = 23;
    @droiduin.Internal public static final int TTS_SPAN = 24;
    @droiduin.Internal public static final int LINE_BACKGROUND_SPAN = 27;
    @droiduin.Internal public static final int LINE_HEIGHT_SPAN = 28;

    public static final int CAP_MODE_CHARACTERS = 4096;
    public static final int CAP_MODE_SENTENCES = 16384;
    public static final int CAP_MODE_WORDS = 8192;
    public static final android.os.Parcelable.Creator<java.lang.CharSequence> CHAR_SEQUENCE_CREATOR =
            new android.os.Parcelable.Creator<CharSequence>() {
                @Override
                public CharSequence createFromParcel(android.os.Parcel p) {
                    int kind = p.readInt();
                    String string = p.readString();
                    if (string == null || kind == 1) {
                        return string;
                    }
                    throw new IllegalStateException("spanned CharSequence in parcel");
                }

                @Override
                public CharSequence[] newArray(int size) {
                    return new CharSequence[size];
                }
            };
    public static final int SAFE_STRING_FLAG_FIRST_LINE = 4;
    public static final int SAFE_STRING_FLAG_SINGLE_LINE = 2;
    public static final int SAFE_STRING_FLAG_TRIM = 1;
    TextUtils() {
    }
    @Deprecated public static CharSequence commaEllipsize(CharSequence text, TextPaint p,
            float avail, String oneMore, String more) {
        final int len = text.length();
        final float[] widths = new float[len];
        p.getTextWidths(text, 0, len, widths);
        if (sum(widths, 0, len) <= avail) {
            return text;
        }
        int commaCount = 0;
        for (int i = 0; i < len; i++) {
            if (text.charAt(i) == ',') {
                commaCount++;
            }
        }
        int remaining = commaCount + 1;
        int ok = 0;
        String okFormat = "";
        int w = 0;
        for (int i = 0; i < len; i++) {
            w += widths[i];
            if (text.charAt(i) == ',') {
                String format;
                // XXX should not insert spaces, should be part of string
                // XXX should use plural rules and not assume English plurals
                if (--remaining == 1) {
                    format = " " + oneMore;
                } else {
                    format = " " + String.format(more, remaining);
                }
                if (w + p.measureText(format) <= avail) {
                    ok = i + 1;
                    okFormat = format;
                }
            }
        }
        SpannableStringBuilder out = new SpannableStringBuilder(okFormat);
        out.insert(0, text, 0, ok);
        return out;
    }
    public static CharSequence concat(java.lang.CharSequence... p0) {
        if (p0.length == 0) {
            return "";
        }

        if (p0.length == 1) {
            return p0[0];
        }

        boolean spanned = false;
        for (CharSequence piece : p0) {
            if (piece instanceof Spanned) {
                spanned = true;
                break;
            }
        }

        if (spanned) {
            final SpannableStringBuilder ssb = new SpannableStringBuilder();
            for (CharSequence piece : p0) {
                // If a piece is null, we append the string "null" for compatibility with the
                // behavior of StringBuilder and the behavior of the concat() method in earlier
                // versions of Android.
                ssb.append(piece == null ? "null" : piece);
            }
            return new SpannedString(ssb);
        } else {
            final StringBuilder sb = new StringBuilder();
            for (CharSequence piece : p0) {
                sb.append(piece);
            }
            return sb.toString();
        }
    }
    public static void copySpansFrom(android.text.Spanned p0, int p1, int p2, Class p3, android.text.Spannable p4, int p5) {
        if (p3 == null) {
            p3 = Object.class;
        }

        Object[] spans = p0.getSpans(p1, p2, p3);

        for (int i = 0; i < spans.length; i++) {
            int st = p0.getSpanStart(spans[i]);
            int en = p0.getSpanEnd(spans[i]);
            int fl = p0.getSpanFlags(spans[i]);

            if (st < p1)
                st = p1;
            if (en > p2)
                en = p2;

            p4.setSpan(spans[i], st - p1 + p5, en - p1 + p5,
                         fl);
        }
    }
    public static void dumpSpans(CharSequence p0, android.util.Printer p1, String p2) {
        throw new droiduin.NotImplemented("android.text.TextUtils#dumpSpans(java.lang.CharSequence,android.util.Printer,java.lang.String)");
    }
    public static CharSequence ellipsize(CharSequence text, TextPaint p, float avail,
            TruncateAt where) {
        return ellipsize(text, p, avail, where, false, null);
    }

    /**
     * AOSP's algorithm over the paint's per-character advances. AOSP measures through
     * MeasuredParagraph, which also applies metric-affecting spans; here the paint alone sets
     * the widths (ponytail: spans ignored; measure styled runs if an app's spans change size).
     */
    public static CharSequence ellipsize(CharSequence text, TextPaint paint, float avail,
            TruncateAt where, boolean preserveLength, EllipsizeCallback callback) {
        final String ellipsis = "\u2026";
        final int len = text.length();
        final float[] widths = new float[len];
        paint.getTextWidths(text, 0, len, widths);
        if (sum(widths, 0, len) <= avail) {
            if (callback != null) {
                callback.ellipsized(0, 0);
            }
            return text;
        }
        final char[] buf = new char[len];
        getChars(text, 0, len, buf, 0);

        // XXX assumes ellipsis string does not require shaping and
        // is unaffected by style
        avail -= paint.measureText(ellipsis);
        int left = 0;
        int right = len;
        if (avail < 0) {
            // it all goes
        } else if (where == TruncateAt.START) {
            right = len - breakText(buf, widths, len, false, avail);
        } else if (where == TruncateAt.END) {
            left = breakText(buf, widths, len, true, avail);
        } else {
            right = len - breakText(buf, widths, len, false, avail / 2);
            avail -= sum(widths, right, len);
            left = breakText(buf, widths, right, true, avail);
        }
        if (callback != null) {
            callback.ellipsized(left, right);
        }

        final Spanned sp = text instanceof Spanned ? (Spanned) text : null;
        final int removed = right - left;
        final int remaining = len - removed;
        if (preserveLength) {
            if (remaining > 0 && removed >= ellipsis.length()) {
                ellipsis.getChars(0, ellipsis.length(), buf, left);
                left += ellipsis.length();
            } // else skip the ellipsis
            for (int i = left; i < right; i++) {
                buf[i] = '\uFEFF'; // ZERO WIDTH NO-BREAK SPACE
            }
            String s = new String(buf, 0, len);
            if (sp == null) {
                return s;
            }
            SpannableString ss = new SpannableString(s);
            copySpansFrom(sp, 0, len, Object.class, ss, 0);
            return ss;
        }
        if (remaining == 0) {
            return "";
        }
        if (sp == null) {
            StringBuilder sb = new StringBuilder(remaining + ellipsis.length());
            sb.append(buf, 0, left);
            sb.append(ellipsis);
            sb.append(buf, right, len - right);
            return sb.toString();
        }
        SpannableStringBuilder ssb = new SpannableStringBuilder();
        ssb.append(text, 0, left);
        ssb.append(ellipsis);
        ssb.append(text, right, len);
        return ssb;
    }

    /** AOSP MeasuredParagraph.breakText: how many characters from either end fit. */
    private static int breakText(char[] buf, float[] w, int limit, boolean forwards,
            float width) {
        if (forwards) {
            int i = 0;
            while (i < limit) {
                width -= w[i];
                if (width < 0.0f) break;
                i++;
            }
            while (i > 0 && buf[i - 1] == ' ') i--;
            return i;
        }
        int i = limit - 1;
        while (i >= 0) {
            width -= w[i];
            if (width < 0.0f) break;
            i--;
        }
        while (i < limit - 1 && (buf[i + 1] == ' ' || w[i + 1] == 0.0f)) {
            i++;
        }
        return limit - i - 1;
    }

    private static float sum(float[] w, int start, int end) {
        float total = 0;
        for (int i = start; i < end; i++) {
            total += w[i];
        }
        return total;
    }
    public static boolean equals(CharSequence p0, CharSequence p1) {
        if (p0 == p1) return true;
        int length;
        if (p0 != null && p1 != null && (length = p0.length()) == p1.length()) {
            if (p0 instanceof String && p1 instanceof String) {
                return p0.equals(p1);
            } else {
                for (int i = 0; i < length; i++) {
                    if (p0.charAt(i) != p1.charAt(i)) return false;
                }
                return true;
            }
        }
        return false;
    }
    public static CharSequence expandTemplate(CharSequence p0, java.lang.CharSequence... p1) {
        if (p1.length > 9) {
            throw new IllegalArgumentException("max of 9 values are supported");
        }
        SpannableStringBuilder ssb = new SpannableStringBuilder(p0);
        try {
            int i = 0;
            while (i < ssb.length()) {
                if (ssb.charAt(i) == '^') {
                    char next = ssb.charAt(i + 1);
                    if (next == '^') {
                        ssb.delete(i + 1, i + 2);
                        ++i;
                        continue;
                    } else if (Character.isDigit(next)) {
                        int which = Character.getNumericValue(next) - 1;
                        if (which < 0) {
                            throw new IllegalArgumentException(
                                    "template requests value ^" + (which + 1));
                        }
                        if (which >= p1.length) {
                            throw new IllegalArgumentException("template requests value ^"
                                    + (which + 1) + "; only " + p1.length + " provided");
                        }
                        ssb.replace(i, i + 2, p1[which]);
                        i += p1[which].length();
                        continue;
                    }
                }
                ++i;
            }
        } catch (IndexOutOfBoundsException ignore) {
            // ^ is the last character in the string.
        }
        return ssb;
    }
    public static int getCapsMode(CharSequence cs, int off, int reqModes) {
        if (off < 0) {
            return 0;
        }

        int i;
        char c;
        int mode = 0;

        if ((reqModes&CAP_MODE_CHARACTERS) != 0) {
            mode |= CAP_MODE_CHARACTERS;
        }
        if ((reqModes&(CAP_MODE_WORDS|CAP_MODE_SENTENCES)) == 0) {
            return mode;
        }

        // Back over allowed opening punctuation.

        for (i = off; i > 0; i--) {
            c = cs.charAt(i - 1);

            if (c != '"' && c != '\'' &&
                Character.getType(c) != Character.START_PUNCTUATION) {
                break;
            }
        }

        // Start of paragraph, with optional whitespace.

        int j = i;
        while (j > 0 && ((c = cs.charAt(j - 1)) == ' ' || c == '\t')) {
            j--;
        }
        if (j == 0 || cs.charAt(j - 1) == '\n') {
            return mode | CAP_MODE_WORDS;
        }

        // Or start of word if we are that style.

        if ((reqModes&CAP_MODE_SENTENCES) == 0) {
            if (i != j) mode |= CAP_MODE_WORDS;
            return mode;
        }

        // There must be a space if not the start of paragraph.

        if (i == j) {
            return mode;
        }

        // Back over allowed closing punctuation.

        for (; j > 0; j--) {
            c = cs.charAt(j - 1);

            if (c != '"' && c != '\'' &&
                Character.getType(c) != Character.END_PUNCTUATION) {
                break;
            }
        }

        if (j > 0) {
            c = cs.charAt(j - 1);

            if (c == '.' || c == '?' || c == '!') {
                // Do not capitalize if the word ends with a period but
                // also contains a period, in which case it is an abbreviation.

                if (c == '.') {
                    for (int k = j - 2; k >= 0; k--) {
                        c = cs.charAt(k);

                        if (c == '.') {
                            return mode;
                        }

                        if (!Character.isLetter(c)) {
                            break;
                        }
                    }
                }

                return mode | CAP_MODE_SENTENCES;
            }
        }

        return mode;
    }
    public static void getChars(CharSequence p0, int p1, int p2, char[] p3, int p4) {
        Class<? extends CharSequence> c = p0.getClass();

        if (c == String.class)
            ((String) p0).getChars(p1, p2, p3, p4);
        else if (c == StringBuffer.class)
            ((StringBuffer) p0).getChars(p1, p2, p3, p4);
        else if (c == StringBuilder.class)
            ((StringBuilder) p0).getChars(p1, p2, p3, p4);
        else if (p0 instanceof GetChars)
            ((GetChars) p0).getChars(p1, p2, p3, p4);
        else {
            for (int i = p1; i < p2; i++)
                p3[p4++] = p0.charAt(i);
        }
    }
    public static int getLayoutDirectionFromLocale(java.util.Locale p0) {
        // Droiduin: no ICU likely-script data; right-to-left scripts and languages by code.
        if (p0 == null || p0.equals(Locale.ROOT)) {
            return View.LAYOUT_DIRECTION_LTR;
        }
        String script = p0.getScript();
        if (script.equals("Arab") || script.equals("Hebr") || script.equals("Thaa")
                || script.equals("Syrc") || script.equals("Nkoo")) {
            return View.LAYOUT_DIRECTION_RTL;
        }
        return switch (p0.getLanguage()) {
            case "ar", "fa", "he", "iw", "ur", "yi", "ps", "sd", "ug", "dv", "ckb" ->
                    View.LAYOUT_DIRECTION_RTL;
            default -> View.LAYOUT_DIRECTION_LTR;
        };
    }
    public static int getOffsetAfter(CharSequence p0, int p1) {
        int len = p0.length();

        if (p1 == len)
            return len;
        if (p1 == len - 1)
            return len;

        char c = p0.charAt(p1);

        if (c >= '\uD800' && c <= '\uDBFF') {
            char c1 = p0.charAt(p1 + 1);

            if (c1 >= '\uDC00' && c1 <= '\uDFFF')
                p1 += 2;
            else
                p1 += 1;
        } else {
            p1 += 1;
        }

        if (p0 instanceof Spanned) {
            ReplacementSpan[] spans = ((Spanned) p0).getSpans(p1, p1,
                                                       ReplacementSpan.class);

            for (int i = 0; i < spans.length; i++) {
                int start = ((Spanned) p0).getSpanStart(spans[i]);
                int end = ((Spanned) p0).getSpanEnd(spans[i]);

                if (start < p1 && end > p1)
                    p1 = end;
            }
        }

        return p1;
    }
    public static int getOffsetBefore(CharSequence p0, int p1) {
        if (p1 == 0)
            return 0;
        if (p1 == 1)
            return 0;

        char c = p0.charAt(p1 - 1);

        if (c >= '\uDC00' && c <= '\uDFFF') {
            char c1 = p0.charAt(p1 - 2);

            if (c1 >= '\uD800' && c1 <= '\uDBFF')
                p1 -= 2;
            else
                p1 -= 1;
        } else {
            p1 -= 1;
        }

        if (p0 instanceof Spanned) {
            ReplacementSpan[] spans = ((Spanned) p0).getSpans(p1, p1,
                                                       ReplacementSpan.class);

            for (int i = 0; i < spans.length; i++) {
                int start = ((Spanned) p0).getSpanStart(spans[i]);
                int end = ((Spanned) p0).getSpanEnd(spans[i]);

                if (start < p1 && end > p1)
                    p1 = start;
            }
        }

        return p1;
    }
    @Deprecated public static CharSequence getReverse(CharSequence source, int start, int end) {
        return new Reverser(source, start, end);
    }

    /** {@code source[start, end)} backwards, each char replaced by its bidi mirror. */
    private static class Reverser implements CharSequence, GetChars {
        private final CharSequence mSource;
        private final int mStart;
        private final int mEnd;

        Reverser(CharSequence source, int start, int end) {
            mSource = source;
            mStart = start;
            mEnd = end;
        }

        public int length() {
            return mEnd - mStart;
        }

        public CharSequence subSequence(int start, int end) {
            char[] buf = new char[end - start];
            getChars(start, end, buf, 0);
            return new String(buf);
        }

        @Override
        public String toString() {
            return subSequence(0, length()).toString();
        }

        @SuppressWarnings("deprecation")
        public char charAt(int off) {
            return AndroidCharacter.getMirror(mSource.charAt(mEnd - 1 - off));
        }

        // As AOSP: mirrors and reverses source[mStart + start, mStart + end) (which matches
        // charAt only for the whole sequence); mirrors at destoff where AOSP mirrors at 0.
        @SuppressWarnings("deprecation")
        public void getChars(int start, int end, char[] dest, int destoff) {
            TextUtils.getChars(mSource, start + mStart, end + mStart, dest, destoff);
            AndroidCharacter.mirror(dest, destoff, end - start);
            int len = end - start;
            int n = len / 2;
            for (int i = 0; i < n; i++) {
                char tmp = dest[destoff + i];
                dest[destoff + i] = dest[destoff + len - i - 1];
                dest[destoff + len - i - 1] = tmp;
            }
        }
    }
    public static int getTrimmedLength(CharSequence p0) {
        int len = p0.length();

        int start = 0;
        while (start < len && p0.charAt(start) <= ' ') {
            start++;
        }

        int end = len;
        while (end > start && p0.charAt(end - 1) <= ' ') {
            end--;
        }

        return end - start;
    }
    public static String htmlEncode(String p0) {
        StringBuilder sb = new StringBuilder();
        char c;
        for (int i = 0; i < p0.length(); i++) {
            c = p0.charAt(i);
            switch (c) {
            case '<':
                sb.append("&lt;"); //$NON-NLS-1$
                break;
            case '>':
                sb.append("&gt;"); //$NON-NLS-1$
                break;
            case '&':
                sb.append("&amp;"); //$NON-NLS-1$
                break;
            case '\'':
                //http://www.w3.org/TR/xhtml1
                // The named character reference &apos; (the apostrophe, U+0027) was introduced in
                // XML 1.0 but does not appear in HTML. Authors should therefore use &#39; instead
                // of &apos; to work as expected in HTML 4 user agents.
                sb.append("&#39;"); //$NON-NLS-1$
                break;
            case '"':
                sb.append("&quot;"); //$NON-NLS-1$
                break;
            default:
                sb.append(c);
            }
        }
        return sb.toString();
    }
    public static int indexOf(CharSequence p0, char p1) {
        return indexOf(p0, p1, 0);
    }
    public static int indexOf(CharSequence p0, char p1, int p2) {
        Class<? extends CharSequence> c = p0.getClass();

        if (c == String.class)
            return ((String) p0).indexOf(p1, p2);

        return indexOf(p0, p1, p2, p0.length());
    }
    public static int indexOf(CharSequence p0, char p1, int p2, int p3) {
        Class<? extends CharSequence> c = p0.getClass();

        if (p0 instanceof GetChars || c == StringBuffer.class ||
            c == StringBuilder.class || c == String.class) {
            final int INDEX_INCREMENT = 500;
            char[] temp = obtain(INDEX_INCREMENT);

            while (p2 < p3) {
                int segend = p2 + INDEX_INCREMENT;
                if (segend > p3)
                    segend = p3;

                getChars(p0, p2, segend, temp, 0);

                int count = segend - p2;
                for (int i = 0; i < count; i++) {
                    if (temp[i] == p1) {
                        recycle(temp);
                        return i + p2;
                    }
                }

                p2 = segend;
            }

            recycle(temp);
            return -1;
        }

        for (int i = p2; i < p3; i++)
            if (p0.charAt(i) == p1)
                return i;

        return -1;
    }
    public static int indexOf(CharSequence p0, CharSequence p1) {
        return indexOf(p0, p1, 0, p0.length());
    }
    public static int indexOf(CharSequence p0, CharSequence p1, int p2) {
        return indexOf(p0, p1, p2, p0.length());
    }
    public static int indexOf(CharSequence p0, CharSequence p1, int p2, int p3) {
        int nlen = p1.length();
        if (nlen == 0)
            return p2;

        char c = p1.charAt(0);

        for (;;) {
            p2 = indexOf(p0, c, p2);
            if (p2 > p3 - nlen) {
                break;
            }

            if (p2 < 0) {
                return -1;
            }

            if (regionMatches(p0, p2, p1, 0, nlen)) {
                return p2;
            }

            p2++;
        }
        return -1;
    }
    public static boolean isDigitsOnly(CharSequence p0) {
        final int len = p0.length();
        for (int cp, i = 0; i < len; i += Character.charCount(cp)) {
            cp = Character.codePointAt(p0, i);
            if (!Character.isDigit(cp)) {
                return false;
            }
        }
        return true;
    }
    public static boolean isEmpty(CharSequence p0) {
        return p0 == null || p0.length() == 0;
    }
    public static boolean isGraphic(CharSequence p0) {
        final int len = p0.length();
        for (int cp, i=0; i<len; i+=Character.charCount(cp)) {
            cp = Character.codePointAt(p0, i);
            int gc = Character.getType(cp);
            if (gc != Character.CONTROL
                    && gc != Character.FORMAT
                    && gc != Character.SURROGATE
                    && gc != Character.UNASSIGNED
                    && gc != Character.LINE_SEPARATOR
                    && gc != Character.PARAGRAPH_SEPARATOR
                    && gc != Character.SPACE_SEPARATOR) {
                return true;
            }
        }
        return false;
    }
    @Deprecated public static boolean isGraphic(char p0) {
        int gc = Character.getType(p0);
        return     gc != Character.CONTROL
                && gc != Character.FORMAT
                && gc != Character.SURROGATE
                && gc != Character.UNASSIGNED
                && gc != Character.LINE_SEPARATOR
                && gc != Character.PARAGRAPH_SEPARATOR
                && gc != Character.SPACE_SEPARATOR;
    }
    public static String join(CharSequence p0, Object[] p1) {
        final int length = p1.length;
        if (length == 0) {
            return "";
        }
        final StringBuilder sb = new StringBuilder();
        sb.append(p1[0]);
        for (int i = 1; i < length; i++) {
            sb.append(p0);
            sb.append(p1[i]);
        }
        return sb.toString();
    }
    public static String join(CharSequence p0, Iterable p1) {
        final Iterator<?> it = p1.iterator();
        if (!it.hasNext()) {
            return "";
        }
        final StringBuilder sb = new StringBuilder();
        sb.append(it.next());
        while (it.hasNext()) {
            sb.append(p0);
            sb.append(it.next());
        }
        return sb.toString();
    }
    public static int lastIndexOf(CharSequence p0, char p1) {
        return lastIndexOf(p0, p1, p0.length() - 1);
    }
    public static int lastIndexOf(CharSequence p0, char p1, int p2) {
        Class<? extends CharSequence> c = p0.getClass();

        if (c == String.class)
            return ((String) p0).lastIndexOf(p1, p2);

        return lastIndexOf(p0, p1, 0, p2);
    }
    public static int lastIndexOf(CharSequence p0, char p1, int p2, int p3) {
        if (p3 < 0)
            return -1;
        if (p3 >= p0.length())
            p3 = p0.length() - 1;

        int end = p3 + 1;

        Class<? extends CharSequence> c = p0.getClass();

        if (p0 instanceof GetChars || c == StringBuffer.class ||
            c == StringBuilder.class || c == String.class) {
            final int INDEX_INCREMENT = 500;
            char[] temp = obtain(INDEX_INCREMENT);

            while (p2 < end) {
                int segstart = end - INDEX_INCREMENT;
                if (segstart < p2)
                    segstart = p2;

                getChars(p0, segstart, end, temp, 0);

                int count = end - segstart;
                for (int i = count - 1; i >= 0; i--) {
                    if (temp[i] == p1) {
                        recycle(temp);
                        return i + segstart;
                    }
                }

                end = segstart;
            }

            recycle(temp);
            return -1;
        }

        for (int i = end - 1; i >= p2; i--)
            if (p0.charAt(i) == p1)
                return i;

        return -1;
    }
    public static CharSequence listEllipsize(android.content.Context p0, java.util.List<java.lang.CharSequence> p1, String p2, android.text.TextPaint p3, float p4, int p5) {
        throw new droiduin.NotImplemented("android.text.TextUtils#listEllipsize(android.content.Context,java.util.List,java.lang.String,android.text.TextPaint,float,int)");
    }
    public static CharSequence makeSafeForPresentation(String p0, int p1, float p2, int p3) {
        throw new droiduin.NotImplemented("android.text.TextUtils#makeSafeForPresentation(java.lang.String,int,float,int)");
    }
    public static boolean regionMatches(CharSequence p0, int p1, CharSequence p2, int p3, int p4) {
        int tempLen = 2 * p4;
        if (tempLen < p4) {
            // Integer overflow; p4 is unreasonably large
            throw new IndexOutOfBoundsException();
        }
        char[] temp = obtain(tempLen);

        getChars(p0, p1, p1 + p4, temp, 0);
        getChars(p2, p3, p3 + p4, temp, p4);

        boolean match = true;
        for (int i = 0; i < p4; i++) {
            if (temp[i] != temp[i + p4]) {
                match = false;
                break;
            }
        }

        recycle(temp);
        return match;
    }
    /**
     * AOSP: each source's first occurrence in the template, marked first and then replaced by
     * its destination, so a destination is never searched for a later source.
     */
    public static CharSequence replace(CharSequence p0, String[] p1, CharSequence[] p2) {
        SpannableStringBuilder tb = new SpannableStringBuilder(p0);
        for (int i = 0; i < p1.length; i++) {
            int where = indexOf(tb, p1[i]);
            if (where >= 0) {
                tb.setSpan(p1[i], where, where + p1[i].length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        for (int i = 0; i < p1.length; i++) {
            int start = tb.getSpanStart(p1[i]);
            int end = tb.getSpanEnd(p1[i]);
            if (start >= 0) {
                tb.replace(start, end, p2[i]);
            }
        }
        return tb;
    }
    public static String[] split(String p0, String p1) {
        if (p0.length() == 0) {
            return EmptyArray.STRING;
        } else {
            return p0.split(p1, -1);
        }
    }
    public static String[] split(String p0, java.util.regex.Pattern p1) {
        if (p0.length() == 0) {
            return EmptyArray.STRING;
        } else {
            return p1.split(p0, -1);
        }
    }
    public static CharSequence stringOrSpannedString(CharSequence p0) {
        if (p0 == null)
            return null;
        if (p0 instanceof SpannedString)
            return p0;
        if (p0 instanceof Spanned)
            return new SpannedString(p0);

        return p0.toString();
    }
    public static String substring(CharSequence p0, int p1, int p2) {
        if (p0 instanceof String)
            return ((String) p0).substring(p1, p2);
        if (p0 instanceof StringBuilder)
            return ((StringBuilder) p0).substring(p1, p2);
        if (p0 instanceof StringBuffer)
            return ((StringBuffer) p0).substring(p1, p2);

        char[] temp = obtain(p2 - p1);
        getChars(p0, p1, p2, temp, 0);
        String ret = new String(temp, 0, p2 - p1);
        recycle(temp);

        return ret;
    }
    /**
     * Flattens a CharSequence into a Parcel. ponytail: always the plain-string form (kind 1),
     * spans are dropped; write ParcelableSpans (kind 0) when an app needs styled text to
     * survive saved state.
     */
    public static void writeToParcel(CharSequence p0, android.os.Parcel p1, int p2) {
        p1.writeInt(1);
        p1.writeString(p0 != null ? p0.toString() : null);
    }
    private static final Object sLock = new Object();
    private static char[] sTemp = null;

    /* package */ static char[] obtain(int len) {
        char[] buf;
        synchronized (sLock) {
            buf = sTemp;
            sTemp = null;
        }
        if (buf == null || buf.length < len) {
            buf = new char[len];
        }
        return buf;
    }

    /* package */ static void recycle(char[] temp) {
        if (temp.length > 1000) {
            return;
        }
        synchronized (sLock) {
            sTemp = temp;
        }
    }

    public static interface EllipsizeCallback {
        public void ellipsized(int p0, int p1);
    }
    /** As AOSP's: splits on one delimiter; an empty trailing piece is dropped. */
    public static class SimpleStringSplitter implements java.util.Iterator<java.lang.String>, android.text.TextUtils.StringSplitter {
        private final char mDelimiter;
        private String mString;
        private int mPosition;
        private int mLength;

        public SimpleStringSplitter(char p0) {
            mDelimiter = p0;
        }
        public boolean hasNext() {
            return mPosition < mLength;
        }
        public java.util.Iterator<java.lang.String> iterator() {
            return this;
        }
        public String next() {
            int end = mString.indexOf(mDelimiter, mPosition);
            if (end == -1) {
                end = mLength;
            }
            String next = mString.substring(mPosition, end);
            mPosition = end + 1; // past the delimiter
            return next;
        }
        public void remove() {
            throw new UnsupportedOperationException();
        }
        public void setString(String p0) {
            mString = p0;
            mPosition = 0;
            mLength = p0.length();
        }
    }
    public static interface StringSplitter extends java.lang.Iterable<java.lang.String> {
        public void setString(String p0);
    }
    public enum TruncateAt {
        END, MARQUEE, MIDDLE, START;
    }
}
