package sun.misc;

/** Compile-time stand-in for Android libcore's class; not packaged (build.sh). */
public class BASE64Encoder {
    public String encode(byte[] data) {
        throw new UnsupportedOperationException();
    }

    public String encodeBuffer(byte[] data) {
        throw new UnsupportedOperationException();
    }
}
