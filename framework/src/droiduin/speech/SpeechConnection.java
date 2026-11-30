package droiduin.speech;

import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One connection to the prefix's speech helper ({@code droiduin-speech}, one process shared
 * by every app; a sandboxed app gets its connection through the host process). Each
 * {@code TextToSpeech} has its own, so a flush or stop touches only its utterances. The
 * protocol and the queueing rules are the helper's ({@code speech::protocol}); the natives
 * are {@code natives/speech.rs}.
 *
 * <p>Events arrive on the connection's reader thread through {@link Listener#onEvent}, with
 * the kinds below; {@link #CLOSED} once the helper is gone.
 */
public final class SpeechConnection {
    static {
        droiduin.Native.bind(SpeechConnection.class);
    }

    /** The connection ended. */
    public static final int CLOSED = 0;
    /** The utterance began (sound for an engine that plays itself, synthesis otherwise). */
    public static final int STARTED = 3;
    /** Audio follows: {@code a} sample rate, {@code b} channels, 16-bit PCM. */
    public static final int FORMAT = 4;
    /** Audio samples in {@code audio}. */
    public static final int AUDIO = 5;
    /** UTF-16 range {@code a..b} of the text is heard from frame {@code c}. */
    public static final int RANGE = 6;
    public static final int DONE = 7;
    /** Stopped or flushed; {@code a} is 1 when it had started. */
    public static final int STOPPED = 8;
    /** Failed with {@code TextToSpeech.ERROR_*} code {@code a}. */
    public static final int FAILED = 9;

    /** Android engine names are this prefix and the helper's engine id. */
    public static final String ENGINE_PREFIX = "droiduin.speech.";

    public interface Listener {
        void onEvent(int kind, int id, int a, int b, int c, short[] audio);
    }

    /** One engine of the helper. */
    public static final class Engine {
        /** The Android engine name ({@link #ENGINE_PREFIX} and the helper's id). */
        public final String name;
        final String id;
        public final String label;
        /** It returns audio for the app to play; else it plays itself. */
        public final boolean returnsAudio;
        public final boolean wordRanges;

        Engine(String line) {
            String[] f = line.split("\t", -1);
            id = f[0];
            name = ENGINE_PREFIX + id;
            label = f[1];
            returnsAudio = f[2].equals("1");
            wordRanges = f[3].equals("1");
        }
    }

    private final Listener mListener;
    /**
     * Calls share it, {@link #close} takes it alone: a listing waiting for its reply never
     * blocks a call from the reader thread (a listener speaking from {@code onDone}).
     */
    private final java.util.concurrent.locks.ReentrantReadWriteLock mLock =
            new java.util.concurrent.locks.ReentrantReadWriteLock();
    private volatile long mHandle;

    private SpeechConnection(Listener listener) {
        mListener = listener;
    }

    /** A connection to the helper (started if needed), or null when it can't be reached. */
    public static SpeechConnection open(Listener listener) {
        SpeechConnection c = new SpeechConnection(listener);
        long handle = nOpen(c);
        if (handle == 0) {
            return null;
        }
        c.mHandle = handle;
        return c;
    }

    /** The engines, the default one first; null when the helper didn't answer. */
    public List<Engine> engines() {
        String[] lines;
        mLock.readLock().lock();
        try {
            lines = mHandle != 0 ? nEngines(mHandle) : null;
        } finally {
            mLock.readLock().unlock();
        }
        if (lines == null) {
            return null;
        }
        List<Engine> engines = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            Engine e = new Engine(lines[i]);
            if (e.id.equals(lines[0])) {
                engines.add(0, e);
            } else {
                engines.add(e);
            }
        }
        return engines;
    }

    /** {@code engine}'s voices; null when the helper didn't answer. */
    public List<Voice> voices(Engine engine) {
        String[] lines;
        mLock.readLock().lock();
        try {
            lines = mHandle != 0 ? nVoices(mHandle, engine.id) : null;
        } finally {
            mLock.readLock().unlock();
        }
        if (lines == null) {
            return null;
        }
        List<Voice> voices = new ArrayList<>(lines.length);
        for (String line : lines) {
            String[] f = line.split("\t", -1);
            Set<String> features = new HashSet<>();
            if (!f[6].isEmpty()) {
                features.addAll(Arrays.asList(f[6].split(",")));
            }
            if (f[5].equals("0")) {
                features.add(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
            }
            voices.add(new Voice(f[0], Locale.forLanguageTag(f[1]), Integer.parseInt(f[2]),
                    Integer.parseInt(f[3]), f[4].equals("1"), features));
        }
        return voices;
    }

    /** The user's voice for {@code engine} (the hub's Speech page); null when none. */
    public static String defaultVoice(Engine engine) {
        return nDefaultVoice(engine.id);
    }

    /** Queues utterance {@code id}; false when the helper is gone. */
    public boolean speak(int id, Engine engine, boolean flush, String text,
            String voice, String language, float rate, float pitch, float volume) {
        mLock.readLock().lock();
        try {
            return mHandle != 0 && nSpeak(mHandle, id, engine.id, flush, text, voice,
                    language, rate, pitch, volume);
        } finally {
            mLock.readLock().unlock();
        }
    }

    /** Queues a hold {@code id}, which the app fills and then {@link #release}s. */
    public boolean hold(int id, Engine engine, boolean flush) {
        mLock.readLock().lock();
        try {
            return mHandle != 0 && nHold(mHandle, id, engine.id, flush);
        } finally {
            mLock.readLock().unlock();
        }
    }

    public void release(int id) {
        mLock.readLock().lock();
        try {
            if (mHandle != 0) {
                nRelease(mHandle, id);
            }
        } finally {
            mLock.readLock().unlock();
        }
    }

    /** Stops this connection's utterances. */
    public void stop() {
        mLock.readLock().lock();
        try {
            if (mHandle != 0) {
                nStop(mHandle);
            }
        } finally {
            mLock.readLock().unlock();
        }
    }

    public void close() {
        mLock.writeLock().lock();
        try {
            if (mHandle != 0) {
                nClose(mHandle);
                mHandle = 0;
            }
        } finally {
            mLock.writeLock().unlock();
        }
    }

    /** From the reader thread. */
    private void onEvent(int kind, int id, int a, int b, int c, short[] audio) {
        mListener.onEvent(kind, id, a, b, c, audio);
    }

    private static native long nOpen(SpeechConnection connection);
    private static native String[] nEngines(long handle);
    private static native String[] nVoices(long handle, String engine);
    private static native boolean nSpeak(long handle, int id, String engine, boolean flush,
            String text, String voice, String language, float rate, float pitch, float volume);
    private static native boolean nHold(long handle, int id, String engine, boolean flush);
    private static native void nRelease(long handle, int id);
    private static native void nStop(long handle);
    private static native void nClose(long handle);
    private static native String nDefaultVoice(String engine);
}
