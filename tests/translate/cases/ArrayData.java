import java.util.Arrays;

// Constant array literals, which d8 turns into `fill-array-data`: the translator stores
// big ones as string constants decoded at run time instead of one store per element. Every
// element type, the byte values modified UTF-8 encodes specially (0, 0x80 and up), float
// and double specials, a long[] whose 36 KB of data spans more than one string, and
// short arrays (FEW, BOOLS), which stay unrolled.
// Generated: `L` cycles through the constants A-H, 4500 elements.
public class ArrayData {
    static final long A = Long.MIN_VALUE, B = -1L, C = 0x0123456789ABCDEFL, D = 255L, E = 128L,
            F = -128L, G = Long.MAX_VALUE, H = 0L;

    static final byte[] BYTES = {0, 1, -1, 127, -128, 64, -64, 2, 0, 0, -2, 100, -100, 63, 64, -63, -64, 5, 0, -1, 0, 1, -1, 127, -128, 64, -64, 2, 0, 0, -2, 100, -100, 63, 64, -63, -64, 5, 0, -1};
    static final char[] CHARS = {'\u0000', 'a', '\u0080', '\u07ff', '\u0800', '\uffff', '\ud800', '\udc00', 'z', '\u00ff', '\u0100', '0', '\u7f7f', '\u8080', '\u0001', '\u0000', 'q', '\u0000', 'a', '\u0080', '\u07ff', '\u0800', '\uffff', '\ud800', '\udc00', 'z', '\u00ff', '\u0100', '0', '\u7f7f', '\u8080', '\u0001', '\u0000', 'q'};
    static final short[] SHORTS = {0, 1, -1, 32767, -32768, 255, 256, -256, 128, -129, 1000, -1000, 12345, -12345, 7, 0, 2, 0, 1, -1, 32767, -32768, 255, 256, -256, 128, -129, 1000, -1000, 12345, -12345, 7, 0, 2};
    static final int[] INTS = {0, 1, -1, 2147483647, -2147483648, 255, 256, 65535, 65536, -65536, 305419896, -305419896, 2139062143, -2139062144, 3, 9, 27, 81, 0, 1, -1, 2147483647, -2147483648, 255, 256, 65535, 65536, -65536, 305419896, -305419896, 2139062143, -2139062144, 3, 9, 27, 81};
    static final float[] FLOATS = {0f, -0f, 1f, -1.5f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, Float.MAX_VALUE, 3.14159f, 1e-30f, 1e30f, 0.1f, 2f, 4f, 8f, 16f, 0f, -0f, 1f, -1.5f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, Float.MAX_VALUE, 3.14159f, 1e-30f, 1e30f, 0.1f, 2f, 4f, 8f, 16f};
    static final double[] DOUBLES = {0d, -0d, 1d, -1.5d, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE, Double.MAX_VALUE, Math.PI, 1e-300, 1e300, 0.1, 2, 4, 8, 16, 0d, -0d, 1d, -1.5d, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE, Double.MAX_VALUE, Math.PI, 1e-300, 1e300, 0.1, 2, 4, 8, 16};
    static final boolean[] BOOLS = {true, false, true, true, false, false, true, false, true, false, true, true, true, false, false, false, true, true, false, true, true, false, false, true, false, true, false, true, true, true, false, false, false, true};
    static final int[] FEW = {1, 2, 3};
    static final long[] L = {
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
        F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E,
        C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B,
        H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G,
        E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D,
        B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A,
        G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C, A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F,
        D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H, F, C, H, E, B, G, D, A, G, D, A, F, C, H, E, B, H, E, B, G, D, A, F, C,
        A, F, C, H, E, B, G, D, B, G, D, A, F, C, H, E, C, H, E, B, G, D, A, F, D, A, F, C, H, E, B, G, E, B, G, D, A, F, C, H,
    };

    static int[] local(int k) {
        int[] a = {9, 8, 7, 6, 5, 4, 3, 2, 1, 0, -1, -2, -3, -4, -5, -6, -7, -8,
                -9, -10, -11, -12, -13, -14, -15, -16, -17, -18, 1 << 20, -1 << 20, 1 << 30, 7, 77, 777};
        a[0] += k;
        return a;
    }

    public static void main(String[] args) {
        System.out.println(Arrays.toString(BYTES));
        StringBuilder b = new StringBuilder();
        for (char c : CHARS) {
            b.append((int) c).append(' ');
        }
        System.out.println(b);
        System.out.println(Arrays.toString(SHORTS));
        System.out.println(Arrays.toString(INTS));
        System.out.println(Arrays.toString(FLOATS));
        b.setLength(0);
        for (float f : FLOATS) {
            b.append(Integer.toHexString(Float.floatToRawIntBits(f))).append(' ');
        }
        System.out.println(b);
        System.out.println(Arrays.toString(DOUBLES));
        b.setLength(0);
        for (double d : DOUBLES) {
            b.append(Long.toHexString(Double.doubleToRawLongBits(d))).append(' ');
        }
        System.out.println(b);
        System.out.println(Arrays.toString(BOOLS) + Arrays.toString(FEW));
        System.out.println(L.length + " " + Arrays.hashCode(L) + " " + L[0] + " " + L[4095] + " " + L[4096] + " " + L[4499]);
        System.out.println(Arrays.toString(local(3)) + Arrays.toString(local(4)));
    }
}
