package android.media.audiofx;

/**
 * One effect of one audio session, shared by every {@link AudioEffect} attached to it, as
 * AudioFlinger shares an effect module between its handles: the newest handle with the highest
 * priority has control (it alone may enable the effect or set parameters), the others are told
 * of control, enable and parameter changes, and the effect goes away with its last handle.
 *
 * <p>Subclasses speak Android's parameter protocol for their effect (byte arrays in native
 * order, as the AOSP effect libraries read them) and push the resulting settings to the
 * native engine ({@link NativeEffects}), which the session's streams apply as they render.
 */
abstract class EffectEngine {
    private static final String NXP_BUNDLE = "0002a5d5c51b";
    /** What {@link AudioEffect#queryEffects} lists: AOSP's type and implementation UUIDs. */
    static final AudioEffect.Descriptor[] DESCRIPTORS = {
        descriptor(AudioEffect.EFFECT_TYPE_EQUALIZER, "ce772f20-847d-11df-bb17-" + NXP_BUNDLE,
                AudioEffect.EFFECT_INSERT, "Equalizer"),
        descriptor(AudioEffect.EFFECT_TYPE_BASS_BOOST, "8631f300-72e2-11df-b57e-" + NXP_BUNDLE,
                AudioEffect.EFFECT_INSERT, "Dynamic Bass Boost"),
        descriptor(AudioEffect.EFFECT_TYPE_VIRTUALIZER, "1d4033c0-8557-11df-9f2d-" + NXP_BUNDLE,
                AudioEffect.EFFECT_INSERT, "Virtualizer"),
        descriptor(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER,
                "fa415329-2034-4bea-b5dc-5b381c8d1e2c", AudioEffect.EFFECT_INSERT,
                "Loudness Enhancer"),
        descriptor(AudioEffect.EFFECT_TYPE_ENV_REVERB, "4a387fc0-8ab3-11df-8bad-" + NXP_BUNDLE,
                AudioEffect.EFFECT_AUXILIARY, "Auxiliary Environmental Reverb"),
        descriptor(AudioEffect.EFFECT_TYPE_ENV_REVERB, "c7a511a0-a3bb-11df-860e-" + NXP_BUNDLE,
                AudioEffect.EFFECT_INSERT, "Insert Environmental Reverb"),
        descriptor(AudioEffect.EFFECT_TYPE_PRESET_REVERB, "f29a1400-a3bb-11df-8ddc-" + NXP_BUNDLE,
                AudioEffect.EFFECT_AUXILIARY, "Auxiliary Preset Reverb"),
        descriptor(AudioEffect.EFFECT_TYPE_PRESET_REVERB, "172cdf00-a3bc-11df-a72f-" + NXP_BUNDLE,
                AudioEffect.EFFECT_INSERT, "Insert Preset Reverb"),
        descriptor(Visualizer.EFFECT_TYPE, "d069d9e0-8329-11df-9168-" + NXP_BUNDLE,
                AudioEffect.EFFECT_INSERT, "Visualizer"),
    };

    private static AudioEffect.Descriptor descriptor(java.util.UUID type, String uuid,
            String connectMode, String name) {
        return new AudioEffect.Descriptor(type.toString(), uuid, connectMode, name, "Droiduin");
    }

    /** Live engines by session and implementation UUID. */
    private static final java.util.Map<String, EffectEngine> ENGINES = new java.util.HashMap<>();
    private static int sNextId = 1;

    final int mSession;
    final int mId;
    final AudioEffect.Descriptor mDescriptor;
    private final int mKind;
    private final long mHandle;
    /** Attached handles, the controlling one first. */
    private final java.util.ArrayList<AudioEffect> mHandles = new java.util.ArrayList<>();
    private final java.util.ArrayList<Integer> mPriorities = new java.util.ArrayList<>();
    private boolean mEnabled;

    EffectEngine(int session, AudioEffect.Descriptor descriptor, int kind) {
        mSession = session;
        mDescriptor = descriptor;
        mKind = kind;
        mId = sNextId++;
        mHandle = NativeEffects.nSession(session);
    }

    /**
     * Attaches {@code effect} to the session's effect of {@code type} or implementation
     * {@code uuid} (one of them {@link AudioEffect#EFFECT_TYPE_NULL}); null when no such effect
     * exists.
     */
    static EffectEngine attach(java.util.UUID type, java.util.UUID uuid, int priority,
            int session, AudioEffect effect) {
        AudioEffect.Descriptor d = find(type, uuid, session);
        if (d == null) {
            return null;
        }
        synchronized (ENGINES) {
            String key = session + "/" + d.uuid;
            EffectEngine engine = ENGINES.get(key);
            if (engine == null) {
                engine = create(session, d);
                ENGINES.put(key, engine);
            }
            engine.add(effect, priority);
            return engine;
        }
    }

    /**
     * The descriptor for {@code uuid}, else for {@code type}: the auxiliary variant on the
     * output mix (session 0) and the insert variant elsewhere, as AudioFlinger picks.
     */
    private static AudioEffect.Descriptor find(java.util.UUID type, java.util.UUID uuid,
            int session) {
        AudioEffect.Descriptor match = null;
        for (AudioEffect.Descriptor d : DESCRIPTORS) {
            if (d.type.equals(Visualizer.EFFECT_TYPE)) {
                continue; // Only through the Visualizer class.
            }
            if (!uuid.equals(AudioEffect.EFFECT_TYPE_NULL)) {
                if (d.uuid.equals(uuid)
                        && (type.equals(AudioEffect.EFFECT_TYPE_NULL) || d.type.equals(type))) {
                    return d;
                }
            } else if (d.type.equals(type)) {
                boolean aux = AudioEffect.EFFECT_AUXILIARY.equals(d.connectMode);
                if (match == null || aux == (session == 0)) {
                    match = d;
                }
            }
        }
        return match;
    }

    private static EffectEngine create(int session, AudioEffect.Descriptor d) {
        if (d.type.equals(AudioEffect.EFFECT_TYPE_EQUALIZER)) {
            return new EqualizerEngine(session, d);
        } else if (d.type.equals(AudioEffect.EFFECT_TYPE_BASS_BOOST)) {
            return new StrengthEngine(session, d, NativeEffects.BASS_BOOST);
        } else if (d.type.equals(AudioEffect.EFFECT_TYPE_VIRTUALIZER)) {
            return new StrengthEngine(session, d, NativeEffects.VIRTUALIZER);
        } else if (d.type.equals(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER)) {
            return new LoudnessEngine(session, d);
        }
        return new ReverbEngine(session, d,
                d.type.equals(AudioEffect.EFFECT_TYPE_PRESET_REVERB));
    }

    /** Whether {@code id} is a live auxiliary effect (for attachAuxEffect). */
    static boolean isAuxiliary(int id) {
        synchronized (ENGINES) {
            for (EffectEngine e : ENGINES.values()) {
                if (e.mId == id) {
                    return AudioEffect.EFFECT_AUXILIARY.equals(e.mDescriptor.connectMode);
                }
            }
        }
        return false;
    }

    private void add(AudioEffect effect, int priority) {
        synchronized (this) {
            // A handle goes before those of lower or equal priority: the newest of the highest
            // priority controls the effect.
            int at = 0;
            while (at < mPriorities.size() && mPriorities.get(at) > priority) {
                at++;
            }
            AudioEffect lost = at == 0 && !mHandles.isEmpty() ? mHandles.get(0) : null;
            mHandles.add(at, effect);
            mPriorities.add(at, priority);
            if (lost != null) {
                lost.postEvent(AudioEffect.NATIVE_EVENT_CONTROL_STATUS, 0, null);
            }
        }
    }

    /** Detaches a released handle; the effect ends with its last one. */
    void detach(AudioEffect effect) {
        synchronized (ENGINES) {
            synchronized (this) {
                int at = mHandles.indexOf(effect);
                if (at < 0) {
                    return;
                }
                mHandles.remove(at);
                mPriorities.remove(at);
                if (at == 0 && !mHandles.isEmpty()) {
                    mHandles.get(0).postEvent(AudioEffect.NATIVE_EVENT_CONTROL_STATUS, 1, null);
                }
                if (!mHandles.isEmpty()) {
                    return;
                }
                if (mEnabled) {
                    NativeEffects.nSetEnabled(mHandle, mKind, false);
                }
                NativeEffects.nFree(mHandle);
            }
            ENGINES.remove(mSession + "/" + mDescriptor.uuid);
        }
    }

    synchronized boolean hasControl(AudioEffect effect) {
        return !mHandles.isEmpty() && mHandles.get(0) == effect;
    }

    synchronized boolean isEnabled() {
        return mEnabled;
    }

    synchronized int setEnabled(AudioEffect effect, boolean enabled) {
        if (!hasControl(effect)) {
            return AudioEffect.ERROR_INVALID_OPERATION;
        }
        if (mEnabled != enabled) {
            mEnabled = enabled;
            NativeEffects.nSetEnabled(mHandle, mKind, enabled);
            for (AudioEffect other : mHandles) {
                if (other != effect) {
                    other.postEvent(AudioEffect.NATIVE_EVENT_ENABLED_STATUS, enabled ? 1 : 0,
                            null);
                }
            }
        }
        return AudioEffect.SUCCESS;
    }

    synchronized int setParameter(AudioEffect effect, byte[] param, byte[] value) {
        if (!hasControl(effect)) {
            return AudioEffect.ERROR_INVALID_OPERATION;
        }
        int status = set(wrap(param), wrap(value));
        if (status == AudioEffect.SUCCESS && mHandles.size() > 1) {
            // effect_param_t: status, psize, vsize, param padded to 4 bytes, value.
            int vOffset = 12 + ((param.length + 3) & ~3);
            java.nio.ByteBuffer event = wrap(new byte[vOffset + value.length]);
            event.putInt(status).putInt(param.length).putInt(value.length).put(param);
            event.position(vOffset);
            event.put(value);
            for (AudioEffect other : mHandles) {
                if (other != effect) {
                    other.postEvent(AudioEffect.NATIVE_EVENT_PARAMETER_CHANGED, vOffset,
                            event.array().clone());
                }
            }
        }
        return status;
    }

    /** Fills {@code value}; the byte count written, or an error status. */
    synchronized int getParameter(byte[] param, byte[] value) {
        return get(wrap(param), wrap(value));
    }

    static java.nio.ByteBuffer wrap(byte[] data) {
        return java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.nativeOrder());
    }

    /** Sends this effect's parameters to the native engine. */
    final void configure(int... params) {
        NativeEffects.nConfigure(mHandle, mKind, params);
    }

    /** Applies a parameter; a status ({@link AudioEffect#ERROR_BAD_VALUE} for -EINVAL). */
    abstract int set(java.nio.ByteBuffer param, java.nio.ByteBuffer value);

    /** Reads a parameter into {@code value}; the byte count, or an error status. */
    abstract int get(java.nio.ByteBuffer param, java.nio.ByteBuffer value);
}
