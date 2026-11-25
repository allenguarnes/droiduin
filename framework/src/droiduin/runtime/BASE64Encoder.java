package droiduin.runtime;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * Android libcore's {@code sun.misc.BASE64Encoder}, which the translator renames app
 * references to (the JDK's {@code jdk.unsupported} module owns {@code sun.misc}). Same public
 * methods and output: lines of 57 bytes (76 characters) end in {@code \n};
 * {@code encode} leaves a last, shorter line unterminated, {@code encodeBuffer} ends it too.
 * Byte buffers are read from their position to their limit, which they are left at.
 */
public class BASE64Encoder {
    /** Input bytes per output line. */
    private static final int LINE_BYTES = 57;

    public BASE64Encoder() {}

    public void encode(InputStream in, OutputStream out) throws IOException {
        encode(in, out, false);
    }

    public void encode(byte[] data, OutputStream out) throws IOException {
        encode(new ByteArrayInputStream(data), out, false);
    }

    public String encode(byte[] data) {
        return text(data, false);
    }

    public void encode(ByteBuffer data, OutputStream out) throws IOException {
        encode(bytes(data), out);
    }

    public String encode(ByteBuffer data) {
        return encode(bytes(data));
    }

    public void encodeBuffer(InputStream in, OutputStream out) throws IOException {
        encode(in, out, true);
    }

    public void encodeBuffer(byte[] data, OutputStream out) throws IOException {
        encode(new ByteArrayInputStream(data), out, true);
    }

    public String encodeBuffer(byte[] data) {
        return text(data, true);
    }

    public void encodeBuffer(ByteBuffer data, OutputStream out) throws IOException {
        encodeBuffer(bytes(data), out);
    }

    public String encodeBuffer(ByteBuffer data) {
        return encodeBuffer(bytes(data));
    }

    /** Line by line; {@code endLast} ends a last line shorter than a full one too. */
    private static void encode(InputStream in, OutputStream out, boolean endLast)
            throws IOException {
        Base64.Encoder encoder = Base64.getEncoder();
        byte[] line = new byte[LINE_BYTES];
        while (true) {
            int n = in.readNBytes(line, 0, LINE_BYTES);
            if (n == 0) {
                return;
            }
            out.write(encoder.encode(n == LINE_BYTES ? line : Arrays.copyOf(line, n)));
            if (n < LINE_BYTES) {
                if (endLast) {
                    out.write('\n');
                }
                return;
            }
            out.write('\n');
        }
    }

    private static String text(byte[] data, boolean endLast) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            encode(new ByteArrayInputStream(data), out, endLast);
        } catch (IOException e) {
            throw new Error("ByteArrayOutputStream failed", e);
        }
        return out.toString(StandardCharsets.ISO_8859_1);
    }

    private static byte[] bytes(ByteBuffer data) {
        byte[] b = new byte[data.remaining()];
        data.get(b);
        return b;
    }
}
