package android.media;

/**
 * The codecs of the system FFmpeg: one decoder per type ({@code natives/codec.rs}), named
 * {@code c2.droiduin.<type>.decoder}, and the encoders that open on this machine
 * ({@code natives/encoder.rs}): per type a hardware one (NVENC, Vulkan Video, VA-API or QSV,
 * the first that encodes here), {@code c2.droiduin.<type>.<accel>.encoder}, and a software one,
 * {@code c2.droiduin.<type>.encoder}. Hardware encoders come first in the list, as vendor codecs
 * do on Android. The encoders are looked up the first time the list is needed, from the
 * prefix's cache, probed only when the machine's FFmpeg, GPU drivers or Vulkan setup changed
 * ({@code ffmpeg/encoder_cache.rs}). Without FFmpeg the list is empty, as on a device lacking
 * those codecs.
 */
public final class MediaCodecList {
    public static final int ALL_CODECS = 1;
    public static final int REGULAR_CODECS = 0;

    private static MediaCodecInfo[] sDecoders;
    private static MediaCodecInfo[] sAll;

    /** Every decoder, listed once per process (no encoder probe). */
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

    /** Every codec: the hardware encoders, the decoders, then the software encoders. */
    static synchronized MediaCodecInfo[] all() {
        if (sAll == null) {
            MediaCodecInfo[] dec = decoders();
            String[] e = NativeEncoder.nEncoders();
            int fields = NativeEncoder.ENCODER_FIELDS;
            int n = e.length / fields;
            java.util.List<MediaCodecInfo> hardware = new java.util.ArrayList<>();
            java.util.List<MediaCodecInfo> software = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                int at = fields * i;
                String accel = e[at + 3];
                boolean hw = !"sw".equals(accel);
                String name = "c2.droiduin." + e[at] + (hw ? "." + accel : "") + ".encoder";
                MediaCodecInfo info = new MediaCodecInfo(name, e[at + 1], e[at + 2], hw,
                        Integer.parseInt(e[at + 4]), Integer.parseInt(e[at + 5]),
                        Integer.parseInt(e[at + 6]), Integer.parseInt(e[at + 7]));
                (hw ? hardware : software).add(info);
            }
            MediaCodecInfo[] out = new MediaCodecInfo[dec.length + n];
            int k = 0;
            for (MediaCodecInfo info : hardware) {
                out[k++] = info;
            }
            for (MediaCodecInfo info : dec) {
                out[k++] = info;
            }
            for (MediaCodecInfo info : software) {
                out[k++] = info;
            }
            sAll = out;
        }
        return sAll;
    }

    /** The codec named {@code name}, or null. */
    static MediaCodecInfo byName(String name) {
        for (MediaCodecInfo info : decoders()) {
            if (info.getName().equals(name)) {
                return info;
            }
        }
        if (name.endsWith(".encoder")) {
            for (MediaCodecInfo info : all()) {
                if (info.getName().equals(name)) {
                    return info;
                }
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

    /** The first (hardware first) encoder for {@code mime}, or null. */
    static MediaCodecInfo encoderForType(String mime) {
        for (MediaCodecInfo info : all()) {
            if (info.isEncoder() && info.getSupportedTypes()[0].equalsIgnoreCase(mime)) {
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
        String mime = format.getString(MediaFormat.KEY_MIME);
        if (mime == null) {
            return null;
        }
        for (MediaCodecInfo info : all()) {
            if (info.isEncoder() && info.getSupportedTypes()[0].equalsIgnoreCase(mime)
                    && info.getCapabilitiesForType(mime).isFormatSupported(format)) {
                return info.getName();
            }
        }
        return null;
    }
    @Deprecated public static int getCodecCount() {
        return all().length;
    }
    @Deprecated public static android.media.MediaCodecInfo getCodecInfoAt(int index) {
        MediaCodecInfo[] all = all();
        if (index < 0 || index >= all.length) {
            throw new IllegalArgumentException();
        }
        return all[index];
    }
    public android.media.MediaCodecInfo[] getCodecInfos() {
        return all().clone();
    }
}
