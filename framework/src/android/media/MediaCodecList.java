package android.media;

/**
 * The decoders of the system FFmpeg ({@code natives/codec.rs}), one per type, named
 * {@code c2.droiduin.<type>.decoder}. Without FFmpeg the list is empty, as on a device lacking
 * those codecs. There are no encoders.
 */
public final class MediaCodecList {
    public static final int ALL_CODECS = 1;
    public static final int REGULAR_CODECS = 0;

    private static MediaCodecInfo[] sDecoders;

    /** Every decoder, listed once per process. */
    static synchronized MediaCodecInfo[] decoders() {
        if (sDecoders == null) {
            String[] c = NativeCodec.nCodecs();
            MediaCodecInfo[] out = new MediaCodecInfo[c.length / 2];
            for (int i = 0; i < out.length; i++) {
                out[i] = new MediaCodecInfo("c2.droiduin." + c[2 * i] + ".decoder", c[2 * i + 1]);
            }
            sDecoders = out;
        }
        return sDecoders;
    }

    /** The decoder named {@code name}, or null. */
    static MediaCodecInfo byName(String name) {
        for (MediaCodecInfo info : decoders()) {
            if (info.getName().equals(name)) {
                return info;
            }
        }
        return null;
    }

    /** The decoder for {@code mime}, or null. */
    static MediaCodecInfo forType(String mime) {
        for (MediaCodecInfo info : decoders()) {
            if (info.getSupportedTypes()[0].equalsIgnoreCase(mime)) {
                return info;
            }
        }
        return null;
    }

    public MediaCodecList(int kind) {
    }
    public String findDecoderForFormat(android.media.MediaFormat format) {
        MediaCodecInfo info = forType(format.getString(MediaFormat.KEY_MIME));
        if (info == null) {
            return null;
        }
        return info.getCapabilitiesForType(info.getSupportedTypes()[0]).isFormatSupported(format)
                ? info.getName() : null;
    }
    public String findEncoderForFormat(android.media.MediaFormat format) {
        return null;
    }
    @Deprecated public static int getCodecCount() {
        return decoders().length;
    }
    @Deprecated public static android.media.MediaCodecInfo getCodecInfoAt(int index) {
        MediaCodecInfo[] all = decoders();
        if (index < 0 || index >= all.length) {
            throw new IllegalArgumentException();
        }
        return all[index];
    }
    public android.media.MediaCodecInfo[] getCodecInfos() {
        return decoders().clone();
    }
}
