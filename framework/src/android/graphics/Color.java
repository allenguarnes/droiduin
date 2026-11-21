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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/Color.java @ android-15.0.0_r36
// (int helpers, parseColor, color names). The HSV conversion is Droiduin's own.

package android.graphics;

import java.util.HashMap;
import java.util.Locale;

public class Color {
    public static final int BLACK       = 0xFF000000;
    public static final int DKGRAY      = 0xFF444444;
    public static final int GRAY        = 0xFF888888;
    public static final int LTGRAY      = 0xFFCCCCCC;
    public static final int WHITE       = 0xFFFFFFFF;
    public static final int RED         = 0xFFFF0000;
    public static final int GREEN       = 0xFF00FF00;
    public static final int BLUE        = 0xFF0000FF;
    public static final int YELLOW      = 0xFFFFFF00;
    public static final int CYAN        = 0xFF00FFFF;
    public static final int MAGENTA     = 0xFFFF00FF;
    public static final int TRANSPARENT = 0;

    public static int alpha(int color) {
        return color >>> 24;
    }

    /**
     * Return the red component of a color int. This is the same as saying
     * (color >> 16) & 0xFF
     */
    public static int red(int color) {
        return (color >> 16) & 0xFF;
    }

    /**
     * Return the green component of a color int. This is the same as saying
     * (color >> 8) & 0xFF
     */
    public static int green(int color) {
        return (color >> 8) & 0xFF;
    }

    /**
     * Return the blue component of a color int. This is the same as saying
     * color & 0xFF
     */
    public static int blue(int color) {
        return color & 0xFF;
    }

    /**
     * Return a color-int from red, green, blue components.
     * The alpha component is implicitly 255 (fully opaque).
     * These component values should be \([0..255]\), but there is no
     * range check performed, so if they are out of range, the
     * returned color is undefined.
     *
     * @param red  Red component \([0..255]\) of the color
     * @param green Green component \([0..255]\) of the color
     * @param blue  Blue component \([0..255]\) of the color
     */
    public static int rgb(
            int red,
            int green,
            int blue) {
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    /**
     * Return a color-int from red, green, blue float components
     * in the range \([0..1]\). The alpha component is implicitly
     * 1.0 (fully opaque). If the components are out of range, the
     * returned color is undefined.
     *
     * @param red Red component \([0..1]\) of the color
     * @param green Green component \([0..1]\) of the color
     * @param blue Blue component \([0..1]\) of the color
     */
    public static int rgb(float red, float green, float blue) {
        return 0xff000000 |
               ((int) (red   * 255.0f + 0.5f) << 16) |
               ((int) (green * 255.0f + 0.5f) <<  8) |
                (int) (blue  * 255.0f + 0.5f);
    }

    /**
     * Return a color-int from alpha, red, green, blue components.
     * These component values should be \([0..255]\), but there is no
     * range check performed, so if they are out of range, the
     * returned color is undefined.
     * @param alpha Alpha component \([0..255]\) of the color
     * @param red Red component \([0..255]\) of the color
     * @param green Green component \([0..255]\) of the color
     * @param blue Blue component \([0..255]\) of the color
     */
    public static int argb(
            int alpha,
            int red,
            int green,
            int blue) {
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    /**
     * Return a color-int from alpha, red, green, blue float components
     * in the range \([0..1]\). If the components are out of range, the
     * returned color is undefined.
     *
     * @param alpha Alpha component \([0..1]\) of the color
     * @param red Red component \([0..1]\) of the color
     * @param green Green component \([0..1]\) of the color
     * @param blue Blue component \([0..1]\) of the color
     */
    public static int argb(float alpha, float red, float green, float blue) {
        return ((int) (alpha * 255.0f + 0.5f) << 24) |
               ((int) (red   * 255.0f + 0.5f) << 16) |
               ((int) (green * 255.0f + 0.5f) <<  8) |
                (int) (blue  * 255.0f + 0.5f);
    }
    public static int parseColor(String colorString) {
        if (colorString.charAt(0) == '#') {
            // Use a long to avoid rollovers on #ffXXXXXX
            long color = Long.parseLong(colorString.substring(1), 16);
            if (colorString.length() == 7) {
                // Set the alpha value
                color |= 0x00000000ff000000;
            } else if (colorString.length() != 9) {
                throw new IllegalArgumentException("Unknown color");
            }
            return (int)color;
        } else {
            Integer color = sColorNameMap.get(colorString.toLowerCase(Locale.ROOT));
            if (color != null) {
                return color;
            }
        }
        throw new IllegalArgumentException("Unknown color");
    }

    public static void RGBToHSV(int red, int green, int blue, float[] hsv) {
        if (hsv.length < 3) {
            throw new RuntimeException("3 components required for hsv");
        }
        int max = Math.max(red, Math.max(green, blue));
        int min = Math.min(red, Math.min(green, blue));
        int delta = max - min;
        float v = max / 255f;
        if (delta == 0) {
            hsv[0] = 0;
            hsv[1] = 0;
            hsv[2] = v;
            return;
        }
        float s = delta / (float) max;
        float h;
        if (red == max) {
            h = (green - blue) / (float) delta;
        } else if (green == max) {
            h = 2 + (blue - red) / (float) delta;
        } else {
            h = 4 + (red - green) / (float) delta;
        }
        h *= 60;
        if (h < 0) {
            h += 360;
        }
        hsv[0] = h;
        hsv[1] = s;
        hsv[2] = v;
    }

    public static void colorToHSV(int color, float[] hsv) {
        RGBToHSV((color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF, hsv);
    }

    public static int HSVToColor(float[] hsv) {
        return HSVToColor(0xFF, hsv);
    }

    public static int HSVToColor(int alpha, float[] hsv) {
        if (hsv.length < 3) {
            throw new RuntimeException("3 components required for hsv");
        }
        float s = Math.min(Math.max(hsv[1], 0), 1);
        float v = Math.min(Math.max(hsv[2], 0), 1);
        int vi = Math.round(v * 255);
        if (s <= 0) {
            return argb(alpha, vi, vi, vi);
        }
        float hx = hsv[0] < 0 || hsv[0] >= 360 ? 0 : hsv[0] / 60;
        int w = (int) Math.floor(hx);
        float f = hx - w;
        int p = Math.round((1 - s) * v * 255);
        int q = Math.round((1 - s * f) * v * 255);
        int t = Math.round((1 - s * (1 - f)) * v * 255);
        switch (w) {
            case 0: return argb(alpha, vi, t, p);
            case 1: return argb(alpha, q, vi, p);
            case 2: return argb(alpha, p, vi, t);
            case 3: return argb(alpha, p, q, vi);
            case 4: return argb(alpha, t, p, vi);
            default: return argb(alpha, vi, p, q);
        }
    }

    private static final HashMap<String, Integer> sColorNameMap;
    static {
        sColorNameMap = new HashMap<>();
        sColorNameMap.put("black", BLACK);
        sColorNameMap.put("darkgray", DKGRAY);
        sColorNameMap.put("gray", GRAY);
        sColorNameMap.put("lightgray", LTGRAY);
        sColorNameMap.put("white", WHITE);
        sColorNameMap.put("red", RED);
        sColorNameMap.put("green", GREEN);
        sColorNameMap.put("blue", BLUE);
        sColorNameMap.put("yellow", YELLOW);
        sColorNameMap.put("cyan", CYAN);
        sColorNameMap.put("magenta", MAGENTA);
        sColorNameMap.put("aqua", 0xFF00FFFF);
        sColorNameMap.put("fuchsia", 0xFFFF00FF);
        sColorNameMap.put("darkgrey", DKGRAY);
        sColorNameMap.put("grey", GRAY);
        sColorNameMap.put("lightgrey", LTGRAY);
        sColorNameMap.put("lime", 0xFF00FF00);
        sColorNameMap.put("maroon", 0xFF800000);
        sColorNameMap.put("navy", 0xFF000080);
        sColorNameMap.put("olive", 0xFF808000);
        sColorNameMap.put("purple", 0xFF800080);
        sColorNameMap.put("silver", 0xFFC0C0C0);
        sColorNameMap.put("teal", 0xFF008080);

    }

    // Not implemented yet.
    public Color() {
        throw new droiduin.NotImplemented("android.graphics.Color#<init>()");
    }
    public float alpha() {
        throw new droiduin.NotImplemented("android.graphics.Color#alpha()");
    }
    public static float alpha(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#alpha(long)");
    }
    public float blue() {
        throw new droiduin.NotImplemented("android.graphics.Color#blue()");
    }
    public static float blue(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#blue(long)");
    }
    public static android.graphics.ColorSpace colorSpace(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#colorSpace(long)");
    }
    public android.graphics.Color convert(android.graphics.ColorSpace p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#convert(android.graphics.ColorSpace)");
    }
    public static long convert(int p0, android.graphics.ColorSpace p1) {
        throw new droiduin.NotImplemented("android.graphics.Color#convert(int,android.graphics.ColorSpace)");
    }
    public static long convert(long p0, android.graphics.ColorSpace p1) {
        throw new droiduin.NotImplemented("android.graphics.Color#convert(long,android.graphics.ColorSpace)");
    }
    public static long convert(float p0, float p1, float p2, float p3, android.graphics.ColorSpace p4, android.graphics.ColorSpace p5) {
        throw new droiduin.NotImplemented("android.graphics.Color#convert(float,float,float,float,android.graphics.ColorSpace,android.graphics.ColorSpace)");
    }
    public static long convert(long p0, android.graphics.ColorSpace.Connector p1) {
        throw new droiduin.NotImplemented("android.graphics.Color#convert(long,android.graphics.ColorSpace.Connector)");
    }
    public static long convert(float p0, float p1, float p2, float p3, android.graphics.ColorSpace.Connector p4) {
        throw new droiduin.NotImplemented("android.graphics.Color#convert(float,float,float,float,android.graphics.ColorSpace.Connector)");
    }
    public android.graphics.ColorSpace getColorSpace() {
        throw new droiduin.NotImplemented("android.graphics.Color#getColorSpace()");
    }
    public float getComponent(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#getComponent(int)");
    }
    public int getComponentCount() {
        throw new droiduin.NotImplemented("android.graphics.Color#getComponentCount()");
    }
    public float[] getComponents() {
        throw new droiduin.NotImplemented("android.graphics.Color#getComponents()");
    }
    public float[] getComponents(float[] p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#getComponents(float[])");
    }
    public android.graphics.ColorSpace.Model getModel() {
        throw new droiduin.NotImplemented("android.graphics.Color#getModel()");
    }
    public float green() {
        throw new droiduin.NotImplemented("android.graphics.Color#green()");
    }
    public static float green(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#green(long)");
    }
    public static boolean isInColorSpace(long p0, android.graphics.ColorSpace p1) {
        throw new droiduin.NotImplemented("android.graphics.Color#isInColorSpace(long,android.graphics.ColorSpace)");
    }
    public boolean isSrgb() {
        throw new droiduin.NotImplemented("android.graphics.Color#isSrgb()");
    }
    public static boolean isSrgb(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#isSrgb(long)");
    }
    public boolean isWideGamut() {
        throw new droiduin.NotImplemented("android.graphics.Color#isWideGamut()");
    }
    public static boolean isWideGamut(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#isWideGamut(long)");
    }
    public float luminance() {
        throw new droiduin.NotImplemented("android.graphics.Color#luminance()");
    }
    public static float luminance(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#luminance(long)");
    }
    public static float luminance(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#luminance(int)");
    }
    public long pack() {
        throw new droiduin.NotImplemented("android.graphics.Color#pack()");
    }
    public static long pack(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#pack(int)");
    }
    public static long pack(float p0, float p1, float p2) {
        throw new droiduin.NotImplemented("android.graphics.Color#pack(float,float,float)");
    }
    public static long pack(float p0, float p1, float p2, float p3) {
        throw new droiduin.NotImplemented("android.graphics.Color#pack(float,float,float,float)");
    }
    public static long pack(float p0, float p1, float p2, float p3, android.graphics.ColorSpace p4) {
        throw new droiduin.NotImplemented("android.graphics.Color#pack(float,float,float,float,android.graphics.ColorSpace)");
    }
    public float red() {
        throw new droiduin.NotImplemented("android.graphics.Color#red()");
    }
    public static float red(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#red(long)");
    }
    public int toArgb() {
        throw new droiduin.NotImplemented("android.graphics.Color#toArgb()");
    }
    public static int toArgb(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#toArgb(long)");
    }
    public static android.graphics.Color valueOf(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#valueOf(int)");
    }
    public static android.graphics.Color valueOf(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Color#valueOf(long)");
    }
    public static android.graphics.Color valueOf(float p0, float p1, float p2) {
        throw new droiduin.NotImplemented("android.graphics.Color#valueOf(float,float,float)");
    }
    public static android.graphics.Color valueOf(float p0, float p1, float p2, float p3) {
        throw new droiduin.NotImplemented("android.graphics.Color#valueOf(float,float,float,float)");
    }
    public static android.graphics.Color valueOf(float p0, float p1, float p2, float p3, android.graphics.ColorSpace p4) {
        throw new droiduin.NotImplemented("android.graphics.Color#valueOf(float,float,float,float,android.graphics.ColorSpace)");
    }
    public static android.graphics.Color valueOf(float[] p0, android.graphics.ColorSpace p1) {
        throw new droiduin.NotImplemented("android.graphics.Color#valueOf(float[],android.graphics.ColorSpace)");
    }
}
