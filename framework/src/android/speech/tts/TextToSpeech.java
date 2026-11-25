package android.speech.tts;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import droiduin.speech.PcmOutput;
import droiduin.speech.SpeechConnection;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Speech synthesis through Droiduin's speech helper ({@code droiduin-speech}, shared by every
 * app; {@link SpeechConnection}), whose engines each appear as an Android engine
 * ({@code droiduin.speech.<id>}: "Droiduin System voices" is the desktop's speech-dispatcher).
 * The default engine is the user's ({@code droiduin.tts_engine}), else the first available.
 *
 * <p>As on Android: the init listener hears {@link #SUCCESS} on the main thread once
 * connected, or {@link #ERROR} before the constructor returns when there is no engine (and
 * then nothing is available and speaking fails). Utterances queue per engine in the helper
 * ({@link #QUEUE_ADD}); {@link #QUEUE_FLUSH} and {@link #stop} drop this instance's
 * pending ones, each reported through {@link UtteranceProgressListener#onStop}. Progress
 * callbacks come on a background thread, never the caller's.
 *
 * <p>An engine that plays itself (speech-dispatcher) reports when its sound starts and ends;
 * it can't {@link #synthesizeToFile}, which fails with {@link #ERROR}. Audio an engine returns
 * plays in this process ({@link PcmOutput}), with {@link Engine#KEY_PARAM_VOLUME},
 * {@link Engine#KEY_PARAM_PAN} and the audio attributes or stream applied; {@code onStart},
 * {@code onRangeStart} and {@code onDone} then follow the playback.
 *
 * <p>Silence ({@link #playSilentUtterance}), earcons and sounds registered for a text
 * ({@link #addSpeech}) are held places in the engine's queue that this instance fills itself
 * (files and resources through {@link MediaPlayer}).
 */
public class TextToSpeech {
    public static final String ACTION_TTS_QUEUE_PROCESSING_COMPLETED = "android.speech.tts.TTS_QUEUE_PROCESSING_COMPLETED";
    public static final int ERROR = -1;
    public static final int ERROR_INVALID_REQUEST = -8;
    public static final int ERROR_NETWORK = -6;
    public static final int ERROR_NETWORK_TIMEOUT = -7;
    public static final int ERROR_NOT_INSTALLED_YET = -9;
    public static final int ERROR_OUTPUT = -5;
    public static final int ERROR_SERVICE = -4;
    public static final int ERROR_SYNTHESIS = -3;
    public static final int LANG_AVAILABLE = 0;
    public static final int LANG_COUNTRY_AVAILABLE = 1;
    public static final int LANG_COUNTRY_VAR_AVAILABLE = 2;
    public static final int LANG_MISSING_DATA = -1;
    public static final int LANG_NOT_SUPPORTED = -2;
    public static final int QUEUE_ADD = 1;
    public static final int QUEUE_FLUSH = 0;
    public static final int STOPPED = -2;
    public static final int SUCCESS = 0;

    private static final String TAG = "TextToSpeech";

    /** What an utterance is. */
    private static final int SPEAK = 0;
    private static final int TO_FILE = 1;
    private static final int SILENCE = 2;
    private static final int SOUND = 3;

    /** A registered sound: a file, a URI or a package's raw resource. */
    private static final class Sound {
        final String path;
        final Uri uri;
        final String packageName;
        final int resId;

        Sound(String path, Uri uri, String packageName, int resId) {
            this.path = path;
            this.uri = uri;
            this.packageName = packageName;
            this.resId = resId;
        }
    }

    /** One queued utterance; {@code started}/{@code ended} under {@link #mLock}. */
    private static final class Utterance {
        final int id;
        final String utteranceId;
        final int kind;
        long silenceMs;
        Sound sound;
        FileChannel file;
        float volume = 1f;
        float pan;
        AudioAttributes attributes;
        boolean started;
        boolean ended;
        volatile boolean cancelled;
        /** Audio utterances: ranges waiting for their frame to be played, and the format. */
        final List<int[]> ranges = new ArrayList<>();
        int channels = 1;
        long frames;
        long fileBytes;

        Utterance(int id, String utteranceId, int kind) {
            this.id = id;
            this.utteranceId = utteranceId;
            this.kind = kind;
        }

        boolean isHold() {
            return kind == SILENCE || kind == SOUND;
        }
    }

    private final Context mContext;
    private final OnInitListener mInitListener;
    private final Object mLock = new Object();
    private SpeechConnection mConnection;
    /** The helper's engines, the default first; empty without a connection. */
    private List<SpeechConnection.Engine> mEngines = new ArrayList<>();
    private SpeechConnection.Engine mEngine;
    /** The current engine's voices, listed on first use. */
    private List<Voice> mVoices;
    private boolean mShutdown;
    private volatile UtteranceProgressListener mProgress;
    /**
     * What {@link #setSpeechRate} and {@link #setPitch} set; 0 until then, which the helper
     * reads as the user's defaults (the hub's Speech page), as Android's engine services fill
     * in {@code Settings.Secure.TTS_DEFAULT_RATE}/{@code _PITCH} for an app that sets none.
     */
    private float mRate;
    private float mPitch;
    /** The chosen voice ({@link #setVoice}, {@link #setLanguage}); null for the default. */
    private Voice mVoice;
    private AudioAttributes mAttributes;
    private final Map<String, Sound> mSpeech = new HashMap<>();
    private final Map<String, Sound> mEarcons = new HashMap<>();
    private int mNextId = 1;
    /** Pending utterances by id, in queue order. */
    private final Map<Integer, Utterance> mPending = new LinkedHashMap<>();
    /** For engines that return audio: the playback thread and its output. */
    private ExecutorService mPlayer;
    private final PcmOutput mOutput = new PcmOutput();

    public TextToSpeech(android.content.Context p0, android.speech.tts.TextToSpeech.OnInitListener p1) {
        this(p0, p1, null);
    }

    public TextToSpeech(android.content.Context p0, android.speech.tts.TextToSpeech.OnInitListener p1, String p2) {
        mContext = p0;
        mInitListener = p1;
        SpeechConnection connection = SpeechConnection.open(this::onEvent);
        List<SpeechConnection.Engine> engines = connection != null ? connection.engines() : null;
        if (engines == null || engines.isEmpty()) {
            if (connection != null) {
                connection.close();
            }
            // As AOSP when no engine can be bound: ERROR before the constructor returns.
            Log.i(TAG, "No text-to-speech engine available");
            if (p1 != null) {
                p1.onInit(ERROR);
            }
            return;
        }
        synchronized (mLock) {
            mConnection = connection;
            mEngines = engines;
            mEngine = engine(p2);
        }
        Log.i(TAG, "Connected to TTS engine " + mEngine.name);
        postInit(SUCCESS);
    }

    /** The engine named {@code name} when there is one, else the default. */
    private SpeechConnection.Engine engine(String name) {
        for (SpeechConnection.Engine e : mEngines) {
            if (e.name.equals(name)) {
                return e;
            }
        }
        return mEngines.get(0);
    }

    /** onInit on the main thread, as AOSP's connection task delivers it. */
    private void postInit(final int status) {
        if (mInitListener == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> mInitListener.onInit(status));
    }

    // ---- Registered sounds ----

    public int addEarcon(String p0, String p1, int p2) {
        synchronized (mLock) {
            mEarcons.put(p0, new Sound(null, null, p1, p2));
        }
        return SUCCESS;
    }
    @Deprecated public int addEarcon(String p0, String p1) {
        synchronized (mLock) {
            mEarcons.put(p0, new Sound(p1, null, null, 0));
        }
        return SUCCESS;
    }
    public int addEarcon(String p0, java.io.File p1) {
        synchronized (mLock) {
            mEarcons.put(p0, new Sound(p1.getPath(), null, null, 0));
        }
        return SUCCESS;
    }
    public int addEarcon(String p0, android.net.Uri p1) {
        synchronized (mLock) {
            mEarcons.put(p0, new Sound(null, p1, null, 0));
        }
        return SUCCESS;
    }
    public int addSpeech(String p0, String p1, int p2) {
        return addSpeech((CharSequence) p0, new Sound(null, null, p1, p2));
    }
    public int addSpeech(CharSequence p0, String p1, int p2) {
        return addSpeech(p0, new Sound(null, null, p1, p2));
    }
    public int addSpeech(String p0, String p1) {
        return addSpeech(p0, new Sound(p1, null, null, 0));
    }
    public int addSpeech(CharSequence p0, java.io.File p1) {
        return addSpeech(p0, new Sound(p1.getPath(), null, null, 0));
    }
    public int addSpeech(CharSequence p0, android.net.Uri p1) {
        return addSpeech(p0, new Sound(null, p1, null, 0));
    }
    private int addSpeech(CharSequence text, Sound sound) {
        synchronized (mLock) {
            mSpeech.put(text.toString(), sound);
        }
        return SUCCESS;
    }

    // ---- Engines, languages and voices ----

    @Deprecated public boolean areDefaultsEnforced() {
        return false;
    }
    public java.util.List<android.speech.tts.TextToSpeech.EngineInfo> getEngines() {
        List<EngineInfo> infos = new ArrayList<>();
        synchronized (mLock) {
            for (SpeechConnection.Engine e : mEngines) {
                EngineInfo info = new EngineInfo();
                info.name = e.name;
                info.label = e.label;
                infos.add(info);
            }
        }
        return infos;
    }
    /**
     * As AOSP's {@code TtsEngines}: {@code Settings.Secure.TTS_DEFAULT_SYNTH} (the user's engine,
     * read now) when the helper has it, else the helper's first.
     */
    public String getDefaultEngine() {
        String chosen = android.provider.Settings.Secure.getString(
                mContext != null ? mContext.getContentResolver() : null,
                android.provider.Settings.Secure.TTS_DEFAULT_SYNTH);
        synchronized (mLock) {
            for (SpeechConnection.Engine e : mEngines) {
                if (e.name.equals(chosen)) {
                    return e.name;
                }
            }
            return mEngines.isEmpty() ? null : mEngines.get(0).name;
        }
    }
    @Deprecated public int setEngineByPackageName(String p0) {
        synchronized (mLock) {
            if (mConnection == null) {
                return ERROR;
            }
            mEngine = engine(p0);
            mVoices = null;
            mVoice = null;
        }
        // AOSP binds the engine again, and the init listener hears of it.
        postInit(SUCCESS);
        return SUCCESS;
    }

    /** The current engine's voices; null without a connection. */
    private List<Voice> voices() {
        SpeechConnection connection;
        SpeechConnection.Engine engine;
        synchronized (mLock) {
            if (mVoices != null || mConnection == null) {
                return mVoices;
            }
            connection = mConnection;
            engine = mEngine;
        }
        List<Voice> voices = connection.voices(engine);
        synchronized (mLock) {
            if (mVoices == null && engine == mEngine && voices != null) {
                mVoices = voices;
            }
            return voices;
        }
    }

    /** How well {@code voice} serves {@code loc}: a {@code LANG_*} value. */
    private static int match(Voice voice, Locale loc) {
        Locale v = voice.getLocale();
        if (!iso3Language(v).equals(iso3Language(loc)) || iso3Language(loc).isEmpty()) {
            return LANG_NOT_SUPPORTED;
        }
        int level = LANG_AVAILABLE;
        if (!loc.getCountry().isEmpty() && loc.getCountry().equals(v.getCountry())) {
            level = LANG_COUNTRY_AVAILABLE;
            if (!loc.getVariant().isEmpty() && loc.getVariant().equals(v.getVariant())) {
                level = LANG_COUNTRY_VAR_AVAILABLE;
            }
        }
        if (voice.getFeatures().contains(Engine.KEY_FEATURE_NOT_INSTALLED)) {
            return LANG_MISSING_DATA;
        }
        return level;
    }

    private static String iso3Language(Locale loc) {
        try {
            return loc.getISO3Language();
        } catch (MissingResourceException e) {
            return loc.getLanguage();
        }
    }

    /** The voice serving {@code loc} best (the first of equals), or null. */
    private Voice bestVoice(Locale loc) {
        List<Voice> voices = voices();
        if (voices == null || loc == null) {
            return null;
        }
        Voice best = null;
        int bestLevel = LANG_MISSING_DATA;
        for (Voice v : voices) {
            int level = match(v, loc);
            if (level > bestLevel) {
                best = v;
                bestLevel = level;
            }
        }
        return best;
    }

    public java.util.Set<java.util.Locale> getAvailableLanguages() {
        List<Voice> voices = voices();
        if (voices == null) {
            return null;
        }
        Set<Locale> locales = new HashSet<>();
        for (Voice v : voices) {
            if (!v.getFeatures().contains(Engine.KEY_FEATURE_NOT_INSTALLED)) {
                locales.add(v.getLocale());
            }
        }
        return locales;
    }
    @Deprecated public java.util.Locale getDefaultLanguage() {
        synchronized (mLock) {
            return mConnection != null ? Locale.getDefault() : null;
        }
    }
    /**
     * The current engine's voice for the default language: the user's voice for the engine
     * (the hub's Speech page) when it speaks that language, as the helper picks it for an
     * utterance with no voice, else the voice serving the language best.
     */
    public android.speech.tts.Voice getDefaultVoice() {
        SpeechConnection.Engine engine;
        synchronized (mLock) {
            engine = mEngine;
        }
        Locale loc = Locale.getDefault();
        List<Voice> voices = voices();
        String chosen = engine != null ? SpeechConnection.defaultVoice(engine) : null;
        if (voices != null && chosen != null) {
            for (Voice v : voices) {
                if (v.getName().equals(chosen)
                        && iso3Language(v.getLocale()).equals(iso3Language(loc))) {
                    return v;
                }
            }
        }
        return bestVoice(loc);
    }
    @Deprecated public java.util.Set<java.lang.String> getFeatures(java.util.Locale p0) {
        Voice v = bestVoice(p0);
        return v != null && match(v, p0) >= LANG_AVAILABLE ? new HashSet<>(v.getFeatures())
                : null;
    }
    @Deprecated public java.util.Locale getLanguage() {
        Voice v = getVoice();
        return v != null ? v.getLocale() : null;
    }
    public static int getMaxSpeechInputLength() {
        return 4000;
    }
    public android.speech.tts.Voice getVoice() {
        synchronized (mLock) {
            if (mVoice != null) {
                return mVoice;
            }
        }
        // AOSP's parameters name the default voice from the start.
        return getDefaultVoice();
    }
    public java.util.Set<android.speech.tts.Voice> getVoices() {
        List<Voice> voices = voices();
        return voices != null ? new HashSet<>(voices) : null;
    }
    public int isLanguageAvailable(java.util.Locale p0) {
        Voice v = bestVoice(p0);
        return v != null ? match(v, p0) : LANG_NOT_SUPPORTED;
    }
    public int setLanguage(java.util.Locale p0) {
        Voice v = bestVoice(p0);
        int level = v != null ? match(v, p0) : LANG_NOT_SUPPORTED;
        if (level >= LANG_AVAILABLE) {
            synchronized (mLock) {
                mVoice = v;
            }
        }
        return level;
    }
    public int setVoice(android.speech.tts.Voice p0) {
        List<Voice> voices = voices();
        if (p0 == null || voices == null) {
            return ERROR;
        }
        for (Voice v : voices) {
            if (v.getName().equals(p0.getName())) {
                synchronized (mLock) {
                    mVoice = v;
                }
                return SUCCESS;
            }
        }
        return ERROR;
    }

    // ---- Parameters and listeners ----

    public int setAudioAttributes(android.media.AudioAttributes p0) {
        if (p0 == null) {
            return ERROR;
        }
        synchronized (mLock) {
            mAttributes = p0;
        }
        return SUCCESS;
    }
    @Deprecated public int setOnUtteranceCompletedListener(final android.speech.tts.TextToSpeech.OnUtteranceCompletedListener p0) {
        // As AOSP's UtteranceProgressListener.from: every end completes the utterance.
        mProgress = p0 == null ? null : new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) {
                p0.onUtteranceCompleted(id);
            }
            @Override public void onError(String id) {
                p0.onUtteranceCompleted(id);
            }
            @Override public void onStop(String id, boolean interrupted) {
                p0.onUtteranceCompleted(id);
            }
        };
        return SUCCESS;
    }
    public int setOnUtteranceProgressListener(android.speech.tts.UtteranceProgressListener p0) {
        mProgress = p0;
        return SUCCESS;
    }
    public int setPitch(float p0) {
        if (p0 > 0) {
            synchronized (mLock) {
                mPitch = p0;
            }
            return SUCCESS;
        }
        return ERROR;
    }
    public int setSpeechRate(float p0) {
        if (p0 > 0) {
            synchronized (mLock) {
                mRate = p0;
            }
            return SUCCESS;
        }
        return ERROR;
    }

    // ---- Speaking ----

    public int speak(CharSequence p0, int p1, android.os.Bundle p2, String p3) {
        if (p0 == null || p0.length() > getMaxSpeechInputLength()) {
            return ERROR;
        }
        Sound sound;
        synchronized (mLock) {
            sound = mSpeech.get(p0.toString());
        }
        if (sound != null) {
            Utterance u = new Utterance(0, p3, SOUND);
            u.sound = sound;
            return queue(u, p0, p1, p2);
        }
        return queue(new Utterance(0, p3, SPEAK), p0, p1, p2);
    }
    @Deprecated public int speak(String p0, int p1, java.util.HashMap<java.lang.String, java.lang.String> p2) {
        return speak(p0, p1, bundle(p2), p2 == null ? null : p2.get(Engine.KEY_PARAM_UTTERANCE_ID));
    }
    public int playEarcon(String p0, int p1, android.os.Bundle p2, String p3) {
        Sound sound;
        synchronized (mLock) {
            sound = p0 != null ? mEarcons.get(p0) : null;
        }
        if (sound == null) {
            return ERROR;
        }
        Utterance u = new Utterance(0, p3, SOUND);
        u.sound = sound;
        return queue(u, null, p1, p2);
    }
    @Deprecated public int playEarcon(String p0, int p1, java.util.HashMap<java.lang.String, java.lang.String> p2) {
        return playEarcon(p0, p1, bundle(p2), p2 == null ? null : p2.get(Engine.KEY_PARAM_UTTERANCE_ID));
    }
    @Deprecated public int playSilence(long p0, int p1, java.util.HashMap<java.lang.String, java.lang.String> p2) {
        return playSilentUtterance(p0, p1, p2 == null ? null : p2.get(Engine.KEY_PARAM_UTTERANCE_ID));
    }
    public int playSilentUtterance(long p0, int p1, String p2) {
        Utterance u = new Utterance(0, p2, SILENCE);
        u.silenceMs = Math.max(0, p0);
        return queue(u, null, p1, null);
    }
    public int synthesizeToFile(CharSequence p0, android.os.Bundle p1, android.os.ParcelFileDescriptor p2, String p3) {
        if (p2 == null) {
            return ERROR;
        }
        synchronized (mLock) {
            if (mEngine == null || !mEngine.returnsAudio) {
                return ERROR;
            }
        }
        try {
            // A copy of the descriptor, closed when written: the app keeps its own.
            return toFile(p0, p1,
                    new ParcelFileDescriptor.AutoCloseOutputStream(p2.dup()).getChannel(), p3);
        } catch (IOException e) {
            Log.w(TAG, "Cannot write to " + p2 + ": " + e);
            return ERROR;
        }
    }
    public int synthesizeToFile(CharSequence p0, android.os.Bundle p1, java.io.File p2, String p3) {
        if (p2 == null) {
            return ERROR;
        }
        synchronized (mLock) {
            if (mEngine == null || !mEngine.returnsAudio) {
                return ERROR;
            }
        }
        try {
            return toFile(p0, p1, new FileOutputStream(p2).getChannel(), p3);
        } catch (IOException e) {
            Log.w(TAG, "Cannot write " + p2 + ": " + e);
            return ERROR;
        }
    }
    @Deprecated public int synthesizeToFile(String p0, java.util.HashMap<java.lang.String, java.lang.String> p1, String p2) {
        return synthesizeToFile(p0, bundle(p1), new File(p2),
                p1 == null ? null : p1.get(Engine.KEY_PARAM_UTTERANCE_ID));
    }
    private int toFile(CharSequence text, Bundle params, FileChannel file, String utteranceId) {
        synchronized (mLock) {
            // An engine that plays itself has no audio to write.
            if (mEngine == null || !mEngine.returnsAudio) {
                closeQuietly(file);
                return ERROR;
            }
        }
        if (text == null || text.length() > getMaxSpeechInputLength()) {
            closeQuietly(file);
            return ERROR;
        }
        Utterance u = new Utterance(0, utteranceId, TO_FILE);
        u.file = file;
        return queue(u, text, QUEUE_ADD, params);
    }

    /** Queues {@code u} (its id given here) with {@code text} for SPEAK/TO_FILE. */
    private int queue(Utterance proto, CharSequence text, int queueMode, Bundle params) {
        SpeechConnection connection;
        SpeechConnection.Engine engine;
        Utterance u;
        float rate;
        float pitch;
        String voice;
        String language;
        boolean flush = queueMode == QUEUE_FLUSH;
        synchronized (mLock) {
            if (mConnection == null) {
                return ERROR;
            }
            connection = mConnection;
            engine = mEngine;
            u = new Utterance(mNextId++, proto.utteranceId, proto.kind);
            u.silenceMs = proto.silenceMs;
            u.sound = proto.sound;
            u.file = proto.file;
            u.volume = clamp(floatParam(params, Engine.KEY_PARAM_VOLUME, 1f), 0f, 1f);
            u.pan = clamp(floatParam(params, Engine.KEY_PARAM_PAN, 0f), -1f, 1f);
            u.attributes = attributes(params);
            rate = mRate;
            pitch = mPitch;
            Voice v = mVoice;
            voice = v != null ? v.getName() : "";
            language = (v != null ? v.getLocale() : Locale.getDefault()).toLanguageTag();
        }
        if (flush && engine.returnsAudio) {
            // Audio already handed to this process plays here: stop it here.
            stopLocally();
        }
        synchronized (mLock) {
            mPending.put(u.id, u);
        }
        boolean sent = u.isHold() ? connection.hold(u.id, engine, flush)
                : connection.speak(u.id, engine, flush, text.toString(), voice, language, rate,
                        pitch, u.volume);
        if (!sent) {
            synchronized (mLock) {
                mPending.remove(u.id);
            }
            return ERROR;
        }
        return SUCCESS;
    }

    private AudioAttributes attributes(Bundle params) {
        if (params != null && params.containsKey(Engine.KEY_PARAM_STREAM)) {
            int stream = (int) floatParam(params, Engine.KEY_PARAM_STREAM, Engine.DEFAULT_STREAM);
            return new AudioAttributes.Builder().setLegacyStreamType(stream).build();
        }
        if (mAttributes != null) {
            return mAttributes;
        }
        return new AudioAttributes.Builder().setLegacyStreamType(Engine.DEFAULT_STREAM).build();
    }

    /** A number parameter, given as a number or (the HashMap APIs) as a string. */
    private static float floatParam(Bundle params, String key, float otherwise) {
        Object value = params != null ? params.get(key) : null;
        if (value instanceof Number) {
            return ((Number) value).floatValue();
        }
        if (value instanceof String) {
            try {
                return Float.parseFloat((String) value);
            } catch (NumberFormatException e) {
                return otherwise;
            }
        }
        return otherwise;
    }

    private static float clamp(float v, float min, float max) {
        return Float.isNaN(v) ? max : Math.max(min, Math.min(max, v));
    }

    private static Bundle bundle(HashMap<String, String> params) {
        if (params == null) {
            return null;
        }
        Bundle b = new Bundle();
        for (Map.Entry<String, String> e : params.entrySet()) {
            b.putString(e.getKey(), e.getValue());
        }
        return b;
    }

    public boolean isSpeaking() {
        synchronized (mLock) {
            return !mPending.isEmpty();
        }
    }

    public int stop() {
        SpeechConnection connection;
        boolean audio;
        synchronized (mLock) {
            connection = mConnection;
            audio = mEngine != null && mEngine.returnsAudio;
        }
        if (connection == null) {
            return ERROR;
        }
        if (audio) {
            stopLocally();
        }
        connection.stop();
        return SUCCESS;
    }

    /**
     * Ends every pending utterance here, silencing what plays in this process: for engines
     * that return audio, whose last audio may still play after the helper is done with it.
     */
    private void stopLocally() {
        List<Utterance> stopped = new ArrayList<>();
        synchronized (mLock) {
            for (Utterance u : mPending.values()) {
                u.cancelled = true;
                u.ended = true;
                stopped.add(u);
            }
            mPending.clear();
        }
        mOutput.cut();
        for (Utterance u : stopped) {
            closeQuietly(u.file);
            UtteranceProgressListener l = mProgress;
            if (l != null) {
                l.onStop(u.utteranceId, u.started);
            }
        }
    }

    public void shutdown() {
        SpeechConnection connection;
        ExecutorService player;
        synchronized (mLock) {
            if (mShutdown) {
                return;
            }
            mShutdown = true;
            connection = mConnection;
            mConnection = null;
            player = mPlayer;
            mPending.clear();
        }
        mOutput.cut();
        if (connection != null) {
            connection.close();
        }
        if (player != null) {
            player.execute(mOutput::release);
            player.shutdown();
        }
    }

    // ---- Events ----

    /** From the connection's reader thread. */
    private void onEvent(int kind, int id, int a, int b, int c, short[] audio) {
        if (kind == SpeechConnection.CLOSED) {
            connectionLost();
            return;
        }
        Utterance u;
        boolean returnsAudio;
        synchronized (mLock) {
            u = mPending.get(id);
            if (u == null) {
                return;
            }
            returnsAudio = mEngine.returnsAudio;
            if (returnsAudio && mPlayer == null) {
                mPlayer = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "TextToSpeech playback");
                    t.setDaemon(true);
                    return t;
                });
            }
        }
        if (returnsAudio) {
            // In order on the playback thread, so callbacks follow what is heard.
            final Utterance target = u;
            mPlayer.execute(() -> handle(target, kind, a, b, c, audio, true));
        } else {
            handle(u, kind, a, b, c, audio, false);
        }
    }

    private void handle(Utterance u, int kind, int a, int b, int c, short[] audio,
            boolean playback) {
        if (u.cancelled && kind != SpeechConnection.STOPPED) {
            return;
        }
        UtteranceProgressListener l = mProgress;
        switch (kind) {
            case SpeechConnection.STARTED -> {
                if (playback && u.isHold()) {
                    mOutput.drain();
                }
                synchronized (mLock) {
                    u.started = true;
                }
                if (l != null) {
                    l.onStart(u.utteranceId);
                }
                if (u.isHold()) {
                    if (playback) {
                        fillHold(u);
                    } else {
                        Thread t = new Thread(() -> fillHold(u), "TextToSpeech hold");
                        t.setDaemon(true);
                        t.start();
                    }
                }
            }
            case SpeechConnection.FORMAT -> {
                u.channels = Math.max(1, b);
                if (l != null) {
                    l.onBeginSynthesis(u.utteranceId, a, AudioFormat.ENCODING_PCM_16BIT, b);
                }
                if (u.kind == TO_FILE) {
                    writeWavHeader(u, a, b);
                } else if (playback) {
                    mOutput.format(a, u.channels, u.attributes);
                    mOutput.volume(u.volume, u.pan);
                }
            }
            case SpeechConnection.AUDIO -> {
                byte[] bytes = littleEndian(audio);
                if (l != null) {
                    l.onAudioAvailable(u.utteranceId, bytes);
                }
                if (u.kind == TO_FILE) {
                    writeFile(u, bytes);
                } else if (playback) {
                    u.frames = mOutput.write(audio);
                    ranges(u, l, false);
                }
            }
            case SpeechConnection.RANGE -> {
                if (playback && u.kind == SPEAK) {
                    u.ranges.add(new int[] {a, b, c});
                    ranges(u, l, false);
                } else if (l != null) {
                    l.onRangeStart(u.utteranceId, a, b, c);
                }
            }
            case SpeechConnection.DONE -> {
                if (playback && u.kind == SPEAK) {
                    mOutput.drain();
                    ranges(u, l, true);
                }
                if (u.kind == TO_FILE) {
                    finishWav(u);
                }
                if (end(u) && l != null) {
                    l.onDone(u.utteranceId);
                }
            }
            case SpeechConnection.STOPPED -> {
                u.cancelled = true;
                closeQuietly(u.file);
                if (end(u) && l != null) {
                    l.onStop(u.utteranceId, a != 0);
                }
            }
            case SpeechConnection.FAILED -> {
                closeQuietly(u.file);
                if (end(u) && l != null) {
                    l.onError(u.utteranceId, a);
                }
            }
            default -> {
            }
        }
    }

    /** Marks {@code u} ended; false when it already was (a local stop got there first). */
    private boolean end(Utterance u) {
        synchronized (mLock) {
            if (u.ended) {
                return false;
            }
            u.ended = true;
            mPending.remove(u.id);
            return true;
        }
    }

    /** Fires the ranges whose frame has been written ({@code all}: every one left). */
    private static void ranges(Utterance u, UtteranceProgressListener l, boolean all) {
        while (!u.ranges.isEmpty() && (all || u.ranges.get(0)[2] <= u.frames)) {
            int[] r = u.ranges.remove(0);
            if (l != null) {
                l.onRangeStart(u.utteranceId, r[0], r[1], r[2]);
            }
        }
    }

    /** Fills a hold (silence or a sound), then releases it. */
    private void fillHold(Utterance u) {
        if (u.kind == SILENCE) {
            long end = System.nanoTime() + u.silenceMs * 1_000_000L;
            while (!u.cancelled && System.nanoTime() < end) {
                sleep(Math.min(20, Math.max(1, (end - System.nanoTime()) / 1_000_000L)));
            }
        } else {
            playSound(u);
        }
        SpeechConnection connection;
        synchronized (mLock) {
            connection = mConnection;
        }
        if (connection != null && !u.cancelled) {
            connection.release(u.id);
        }
    }

    private void playSound(Utterance u) {
        MediaPlayer player = new MediaPlayer();
        try {
            Sound s = u.sound;
            if (s.path != null) {
                player.setDataSource(s.path);
            } else if (s.uri != null) {
                player.setDataSource(mContext, s.uri);
            } else {
                Context owner = s.packageName == null
                        || s.packageName.equals(mContext.getPackageName())
                        ? mContext : mContext.createPackageContext(s.packageName, 0);
                player.setDataSource(owner.getResources().openRawResourceFd(s.resId));
            }
            player.setAudioAttributes(u.attributes);
            player.prepare();
            player.setVolume(u.volume, u.volume);
            player.start();
            while (!u.cancelled && player.isPlaying()) {
                sleep(20);
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot play a registered sound: " + e);
        } finally {
            player.release();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The helper went away: pending utterances fail; the next one reconnects. */
    private void connectionLost() {
        List<Utterance> lost;
        synchronized (mLock) {
            if (mConnection == null) {
                return;
            }
            Log.w(TAG, "Lost the speech helper");
            mConnection = null;
            lost = new ArrayList<>(mPending.values());
        }
        for (Utterance u : lost) {
            if (end(u)) {
                UtteranceProgressListener l = mProgress;
                if (l != null) {
                    l.onError(u.utteranceId, ERROR_SERVICE);
                }
            }
        }
        reconnect();
    }

    /** Opens a new connection for later utterances, keeping the engine when it is still there. */
    private void reconnect() {
        SpeechConnection connection = SpeechConnection.open(this::onEvent);
        List<SpeechConnection.Engine> engines = connection != null ? connection.engines() : null;
        synchronized (mLock) {
            if (mShutdown || engines == null || engines.isEmpty()) {
                if (connection != null) {
                    connection.close();
                }
                return;
            }
            String name = mEngine != null ? mEngine.name : null;
            mConnection = connection;
            mEngines = engines;
            mEngine = engine(name);
            mVoices = null;
        }
    }

    // ---- Files ----

    private static byte[] littleEndian(short[] samples) {
        ByteBuffer buf = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        buf.asShortBuffer().put(samples);
        return buf.array();
    }

    /** A 16-bit PCM WAV header, its sizes filled by {@link #finishWav}. */
    private static void writeWavHeader(Utterance u, int rate, int channels) {
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put(new byte[] {'R', 'I', 'F', 'F'}).putInt(36).put(new byte[] {'W', 'A', 'V', 'E'});
        h.put(new byte[] {'f', 'm', 't', ' '}).putInt(16).putShort((short) 1)
                .putShort((short) channels).putInt(rate).putInt(rate * channels * 2)
                .putShort((short) (channels * 2)).putShort((short) 16);
        h.put(new byte[] {'d', 'a', 't', 'a'}).putInt(0);
        h.flip();
        try {
            while (h.hasRemaining()) {
                u.file.write(h);
            }
        } catch (IOException e) {
            Log.w(TAG, "Cannot write synthesized audio: " + e);
        }
    }

    private static void writeFile(Utterance u, byte[] bytes) {
        try {
            ByteBuffer b = ByteBuffer.wrap(bytes);
            while (b.hasRemaining()) {
                u.file.write(b);
            }
            u.fileBytes += bytes.length;
        } catch (IOException e) {
            Log.w(TAG, "Cannot write synthesized audio: " + e);
        }
    }

    private static void finishWav(Utterance u) {
        try {
            ByteBuffer size = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            size.putInt(0, (int) (36 + u.fileBytes));
            u.file.write(size, 4);
            size.putInt(0, (int) u.fileBytes);
            size.position(0);
            u.file.write(size, 40);
        } catch (IOException e) {
            Log.w(TAG, "Cannot finish synthesized audio: " + e);
        }
        closeQuietly(u.file);
    }

    private static void closeQuietly(FileChannel file) {
        if (file != null) {
            try {
                file.close();
            } catch (IOException e) {
                // Nothing more to write.
            }
        }
    }

    public class Engine {
        public static final String ACTION_CHECK_TTS_DATA = "android.speech.tts.engine.CHECK_TTS_DATA";
        public static final String ACTION_GET_SAMPLE_TEXT = "android.speech.tts.engine.GET_SAMPLE_TEXT";
        public static final String ACTION_INSTALL_TTS_DATA = "android.speech.tts.engine.INSTALL_TTS_DATA";
        public static final String ACTION_TTS_DATA_INSTALLED = "android.speech.tts.engine.TTS_DATA_INSTALLED";
        @Deprecated public static final int CHECK_VOICE_DATA_BAD_DATA = -1;
        public static final int CHECK_VOICE_DATA_FAIL = 0;
        @Deprecated public static final int CHECK_VOICE_DATA_MISSING_DATA = -2;
        @Deprecated public static final int CHECK_VOICE_DATA_MISSING_VOLUME = -3;
        public static final int CHECK_VOICE_DATA_PASS = 1;
        public static final int DEFAULT_STREAM = 3;
        public static final String EXTRA_AVAILABLE_VOICES = "availableVoices";
        @Deprecated public static final String EXTRA_CHECK_VOICE_DATA_FOR = "checkVoiceDataFor";
        public static final String EXTRA_SAMPLE_TEXT = "sampleText";
        @Deprecated public static final String EXTRA_TTS_DATA_INSTALLED = "dataInstalled";
        public static final String EXTRA_UNAVAILABLE_VOICES = "unavailableVoices";
        @Deprecated public static final String EXTRA_VOICE_DATA_FILES = "dataFiles";
        @Deprecated public static final String EXTRA_VOICE_DATA_FILES_INFO = "dataFilesInfo";
        @Deprecated public static final String EXTRA_VOICE_DATA_ROOT_DIRECTORY = "dataRoot";
        public static final String INTENT_ACTION_TTS_SERVICE = "android.intent.action.TTS_SERVICE";
        @Deprecated public static final String KEY_FEATURE_EMBEDDED_SYNTHESIS = "embeddedTts";
        public static final String KEY_FEATURE_NETWORK_RETRIES_COUNT = "networkRetriesCount";
        @Deprecated public static final String KEY_FEATURE_NETWORK_SYNTHESIS = "networkTts";
        public static final String KEY_FEATURE_NETWORK_TIMEOUT_MS = "networkTimeoutMs";
        public static final String KEY_FEATURE_NOT_INSTALLED = "notInstalled";
        public static final String KEY_PARAM_PAN = "pan";
        public static final String KEY_PARAM_SESSION_ID = "sessionId";
        public static final String KEY_PARAM_STREAM = "streamType";
        public static final String KEY_PARAM_UTTERANCE_ID = "utteranceId";
        public static final String KEY_PARAM_VOLUME = "volume";
        public static final String SERVICE_META_DATA = "android.speech.tts";
        public Engine() {
        }
    }
    public static class EngineInfo {
        public int icon;
        public String label;
        public String name;
        public EngineInfo() {
        }
    }
    public static interface OnInitListener {
        public void onInit(int p0);
    }
    @Deprecated public static interface OnUtteranceCompletedListener {
        @Deprecated public void onUtteranceCompleted(String p0);
    }
}
