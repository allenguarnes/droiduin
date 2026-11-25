package droiduin.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Android libcore's {@code sun.misc.BASE64Decoder}, which the translator renames app
 * references to (see {@link BASE64Encoder}). Same public methods. Line breaks and other
 * characters outside the Base64 alphabet are skipped, and padding is optional; malformed
 * input (a lone trailing character, data after padding) fails with an {@link IOException},
 * as libcore's {@code CEFormatException} is one.
 */
public class BASE64Decoder {
    public BASE64Decoder() {}

    public void decodeBuffer(InputStream in, OutputStream out) throws IOException {
        out.write(decodeBuffer(in));
    }

    public byte[] decodeBuffer(String text) throws IOException {
        return decode(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    public byte[] decodeBuffer(InputStream in) throws IOException {
        return decode(in.readAllBytes());
    }

    public ByteBuffer decodeBufferToByteBuffer(String text) throws IOException {
        return ByteBuffer.wrap(decodeBuffer(text));
    }

    public ByteBuffer decodeBufferToByteBuffer(InputStream in) throws IOException {
        return ByteBuffer.wrap(decodeBuffer(in));
    }

    private static byte[] decode(byte[] text) throws IOException {
        try {
            return Base64.getMimeDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            throw new IOException("BASE64Decoder: " + e.getMessage(), e);
        }
    }
}
