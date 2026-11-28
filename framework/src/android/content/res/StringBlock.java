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
// Derived from AOSP frameworks/base/core/java/android/content/res/StringBlock.java @ android-15.0.0_r36

package android.content.res;

import android.app.ActivityThread;
import android.app.Application;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.Annotation;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannedString;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.BulletSpan;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.LineHeightSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TextAppearanceSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.text.style.UnderlineSpan;
import java.util.function.IntFunction;

/**
 * AOSP's styled string resources: {@link #applyStyles} turns a pool string and its style spans
 * ({@code <b>}, {@code <u>}, {@code <font color=…>}, {@code <a href=…>},
 * {@code <annotation key=…>} and the rest aapt2 compiles into {@code ResStringPool_span}s)
 * into a {@link SpannedString}, as AOSP's {@code StringBlock.getSequence}. The pool itself
 * is {@link AssetManager}'s ({@code getPooledStringForCookie}). Not ported yet: the
 * {@code nobreak}, {@code nohyphen} and {@code lineBreakConfig} tags (LineBreakConfigSpan),
 * which are left unstyled.
 */
final class StringBlock {
    private StringBlock() {}

    /**
     * {@code str} with {@code style}'s spans: flat {@code <tag, first, last>} triples, the tag
     * a pool string index ({@code tagOf} returns its text), the range inclusive. Null when a
     * tag can't be read.
     */
    static CharSequence applyStyles(String str, int[] style, IntFunction<String> tagOf) {
        if (style.length == 0)
            return str;

        SpannableString buffer = new SpannableString(str);
        int i=0;
        while (i < style.length) {
            String tag = tagOf.apply(style[i]);
            if (tag == null) {
                return null;
            }

            if (tag.equals("b")) {
                Application application = ActivityThread.currentApplication();
                int fontWeightAdjustment = application != null
                        ? application.getResources().getConfiguration().fontWeightAdjustment
                        : Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED;
                buffer.setSpan(new StyleSpan(Typeface.BOLD, fontWeightAdjustment),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("i")) {
                buffer.setSpan(new StyleSpan(Typeface.ITALIC),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("u")) {
                buffer.setSpan(new UnderlineSpan(),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("tt")) {
                buffer.setSpan(new TypefaceSpan("monospace"),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("big")) {
                buffer.setSpan(new RelativeSizeSpan(1.25f),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("small")) {
                buffer.setSpan(new RelativeSizeSpan(0.8f),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("sub")) {
                buffer.setSpan(new SubscriptSpan(),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("sup")) {
                buffer.setSpan(new SuperscriptSpan(),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("strike")) {
                buffer.setSpan(new StrikethroughSpan(),
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (tag.equals("li")) {
                addParagraphSpan(buffer, new BulletSpan(10),
                                style[i+1], style[i+2]+1);
            } else if (tag.equals("marquee")) {
                buffer.setSpan(TextUtils.TruncateAt.MARQUEE,
                               style[i+1], style[i+2]+1,
                               Spannable.SPAN_INCLUSIVE_INCLUSIVE);
            } else if (tag.startsWith("font;")) {
                String sub;

                sub = subtag(tag, ";height=");
                if (sub != null) {
                    int size = Integer.parseInt(sub);
                    addParagraphSpan(buffer, new Height(size),
                                   style[i+1], style[i+2]+1);
                }

                sub = subtag(tag, ";size=");
                if (sub != null) {
                    int size = Integer.parseInt(sub);
                    buffer.setSpan(new AbsoluteSizeSpan(size, true),
                                   style[i+1], style[i+2]+1,
                                   Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }

                sub = subtag(tag, ";fgcolor=");
                if (sub != null) {
                    buffer.setSpan(getColor(sub, true),
                                   style[i+1], style[i+2]+1,
                                   Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }

                sub = subtag(tag, ";color=");
                if (sub != null) {
                    buffer.setSpan(getColor(sub, true),
                            style[i+1], style[i+2]+1,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }

                sub = subtag(tag, ";bgcolor=");
                if (sub != null) {
                    buffer.setSpan(getColor(sub, false),
                                   style[i+1], style[i+2]+1,
                                   Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }

                sub = subtag(tag, ";face=");
                if (sub != null) {
                    buffer.setSpan(new TypefaceSpan(sub),
                            style[i+1], style[i+2]+1,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (tag.startsWith("a;")) {
                String sub;

                sub = subtag(tag, ";href=");
                if (sub != null) {
                    buffer.setSpan(new URLSpan(sub),
                                   style[i+1], style[i+2]+1,
                                   Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (tag.startsWith("annotation;")) {
                int len = tag.length();
                int next;

                for (int t = tag.indexOf(';'); t < len; t = next) {
                    int eq = tag.indexOf('=', t);
                    if (eq < 0) {
                        break;
                    }

                    next = tag.indexOf(';', eq);
                    if (next < 0) {
                        next = len;
                    }

                    String key = tag.substring(t + 1, eq);
                    String value = tag.substring(eq + 1, next);

                    buffer.setSpan(new Annotation(key, value),
                                   style[i+1], style[i+2]+1,
                                   Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }

            i += 3;
        }
        return new SpannedString(buffer);
    }

    /**
     * Returns a span for the specified color string representation.
     * If the specified string does not represent a color (null, empty, etc.)
     * the color black is returned instead.
     *
     * @param color The color as a string. Can be a resource reference,
     *              hexadecimal, octal or a name
     * @param foreground True if the color will be used as the foreground color,
     *                   false otherwise
     *
     * @return A CharacterStyle
     *
     * @see Color#parseColor(String)
     */
    private static CharacterStyle getColor(String color, boolean foreground) {
        int c = 0xff000000;

        if (!TextUtils.isEmpty(color)) {
            if (color.startsWith("@")) {
                Resources res = Resources.getSystem();
                String name = color.substring(1);
                int colorRes = res.getIdentifier(name, "color", "android");
                if (colorRes != 0) {
                    ColorStateList colors = res.getColorStateList(colorRes, null);
                    if (foreground) {
                        return new TextAppearanceSpan(null, 0, 0, colors, null);
                    } else {
                        c = colors.getDefaultColor();
                    }
                }
            } else {
                try {
                    c = Color.parseColor(color);
                } catch (IllegalArgumentException e) {
                    c = Color.BLACK;
                }
            }
        }

        if (foreground) {
            return new ForegroundColorSpan(c);
        } else {
            return new BackgroundColorSpan(c);
        }
    }

    /**
     * If a translator has messed up the edges of paragraph-level markup,
     * fix it to actually cover the entire paragraph that it is attached to
     * instead of just whatever range they put it on.
     */
    private static void addParagraphSpan(Spannable buffer, Object what,
                                         int start, int end) {
        int len = buffer.length();

        if (start != 0 && start != len && buffer.charAt(start - 1) != '\n') {
            for (start--; start > 0; start--) {
                if (buffer.charAt(start - 1) == '\n') {
                    break;
                }
            }
        }

        if (end != 0 && end != len && buffer.charAt(end - 1) != '\n') {
            for (end++; end < len; end++) {
                if (buffer.charAt(end - 1) == '\n') {
                    break;
                }
            }
        }

        buffer.setSpan(what, start, end, Spannable.SPAN_PARAGRAPH);
    }

    private static String subtag(String full, String attribute) {
        int start = full.indexOf(attribute);
        if (start < 0) {
            return null;
        }

        start += attribute.length();
        int end = full.indexOf(';', start);

        if (end < 0) {
            return full.substring(start);
        } else {
            return full.substring(start, end);
        }
    }

    /**
     * Forces the text line to be the specified height, shrinking/stretching
     * the ascent if possible, or the descent if shrinking the ascent further
     * will make the text unreadable.
     */
    private static class Height implements LineHeightSpan.WithDensity {
        private int mSize;
        private static float sProportion = 0;

        public Height(int size) {
            mSize = size;
        }

        public void chooseHeight(CharSequence text, int start, int end,
                                 int spanstartv, int v,
                                 Paint.FontMetricsInt fm) {
            // Should not get called, at least not by StaticLayout.
            chooseHeight(text, start, end, spanstartv, v, fm, null);
        }

        public void chooseHeight(CharSequence text, int start, int end,
                                 int spanstartv, int v,
                                 Paint.FontMetricsInt fm, TextPaint paint) {
            int size = mSize;
            if (paint != null) {
                size *= paint.density;
            }

            if (fm.bottom - fm.top < size) {
                fm.top = fm.bottom - size;
                fm.ascent = fm.ascent - size;
            } else {
                if (sProportion == 0) {
                    /*
                     * Calculate what fraction of the nominal ascent
                     * the height of a capital letter actually is,
                     * so that we won't reduce the ascent to less than
                     * that unless we absolutely have to.
                     */

                    Paint p = new Paint();
                    p.setTextSize(100);
                    Rect r = new Rect();
                    p.getTextBounds("ABCDEFG", 0, 7, r);

                    sProportion = (r.top) / p.ascent();
                }

                int need = (int) Math.ceil(-fm.top * sProportion);

                if (size - fm.descent >= need) {
                    /*
                     * It is safe to shrink the ascent this much.
                     */

                    fm.top = fm.bottom - size;
                    fm.ascent = fm.descent - size;
                } else if (size >= need) {
                    /*
                     * We can't show all the descent, but we can at least
                     * show all the ascent.
                     */

                    fm.top = fm.ascent = -need;
                    fm.bottom = fm.descent = fm.top + size;
                } else {
                    /*
                     * Show as much of the ascent as we can, and no descent.
                     */

                    fm.top = fm.ascent = -size;
                    fm.bottom = fm.descent = 0;
                }
            }
        }
    }
}
