package android.media.audiofx;

/**
 * LoudnessEnhancer: one parameter, the target gain in millibels (0 at first, as AOSP's
 * effect). The native engine applies the gain under a peak limiter.
 */
final class LoudnessEngine extends EffectEngine {
    private int mTargetGain;

    LoudnessEngine(int session, AudioEffect.Descriptor descriptor) {
        super(session, descriptor, NativeEffects.LOUDNESS);
        configure(0);
    }

    @Override
    int set(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() < 4 || p.getInt(0) != LoudnessEnhancer.PARAM_TARGET_GAIN_MB
                || v.remaining() < 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        mTargetGain = v.getInt(0);
        configure(mTargetGain);
        return AudioEffect.SUCCESS;
    }

    @Override
    int get(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() < 4 || p.getInt(0) != LoudnessEnhancer.PARAM_TARGET_GAIN_MB
                || v.remaining() < 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        v.putInt(0, mTargetGain);
        return 4;
    }
}
