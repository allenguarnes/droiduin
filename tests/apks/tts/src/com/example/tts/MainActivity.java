package com.example.tts;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Text-to-speech as an e-book reader uses it: sentences queued with QUEUE_ADD and utterance
 * ids, progress callbacks (start, word ranges, done) in order, a flush mid-sentence (the
 * interrupted sentence and a queued one report onStop), silence, synthesizeToFile on an
 * engine that plays itself (ERROR), the deprecated HashMap API, ACTION_CHECK_TTS_DATA (then
 * ACTION_INSTALL_TTS_DATA and the TTS settings, which open the hub's Components and Speech
 * pages), and
 * the engines as PackageManager lists their services, and the user's defaults as apps read
 * them ({@code Settings.Secure.TTS_DEFAULT_*}, {@code getDefaultVoice}).
 *
 * <p>With the helper's test engine offered ({@code droiduin.speech.fake}, a tone per word) it
 * checks audio returned to the app instead ({@link AudioFlow}): playback through the app's
 * audio output, flush, synthesizeToFile's WAV, ranges and pitch. With Natural voices
 * installed ({@code droiduin.speech.kokoro}) it speaks through them ({@link NaturalFlow}).
 * Logs D/Tts lines for tests/framework/tts.sh.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Tts";
    private static final int CHECK = 7;

    private TextToSpeech mTts;
    private final List<String> mStops = new ArrayList<>();
    private final CountDownLatch mThreeDone = new CountDownLatch(1);
    private final CountDownLatch mLongStarted = new CountDownLatch(1);
    private final CountDownLatch mAfterDone = new CountDownLatch(1);
    private final CountDownLatch mSilenceDone = new CountDownLatch(1);

    /**
     * Held while a call and the line reporting its result are logged, and by every log line,
     * so progress callbacks (on the speech connection's thread, in no order relative to the
     * call returning: UtteranceProgressListener runs them on a background thread) log after
     * that line.
     */
    static final Object ORDER = new Object();

    static void log(String s) {
        synchronized (ORDER) {
            Log.d(TAG, s);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mTts = new TextToSpeech(this, status -> {
            log("init=" + status + " main=" + (Looper.myLooper() == Looper.getMainLooper()));
            if (status == TextToSpeech.SUCCESS) {
                new Thread(this::run, "test").start();
            } else {
                finish();
            }
        });
    }

    private void run() {
        StringBuilder engines = new StringBuilder();
        for (TextToSpeech.EngineInfo e : mTts.getEngines()) {
            engines.append(e.name).append(':').append(e.label).append(' ');
        }
        log("engines=" + engines.toString().trim() + " default=" + mTts.getDefaultEngine());
        // The user's defaults, as Settings.Secure reports them and the default voice.
        android.content.ContentResolver cr = getContentResolver();
        Voice defaultVoice = mTts.getDefaultVoice();
        log("defaults rate=" + Settings.Secure.getInt(cr, Settings.Secure.TTS_DEFAULT_RATE, -1)
                + " pitch=" + Settings.Secure.getInt(cr, Settings.Secure.TTS_DEFAULT_PITCH, -1)
                + " synth=" + Settings.Secure.getString(cr, Settings.Secure.TTS_DEFAULT_SYNTH)
                + " voice=" + (defaultVoice != null ? defaultVoice.getName() : null));
        List<String> services = new ArrayList<>();
        for (android.content.pm.ResolveInfo ri : getPackageManager().queryIntentServices(
                new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)) {
            services.add(ri.serviceInfo.packageName + "/" + ri.serviceInfo.name + ":"
                    + ri.loadLabel(getPackageManager()));
        }
        log("services=" + services);
        for (TextToSpeech.EngineInfo e : mTts.getEngines()) {
            if (e.name.equals(AudioFlow.ENGINE)) {
                new AudioFlow(this).run();
                finishFlow();
                return;
            }
            if (e.name.equals(NaturalFlow.ENGINE)) {
                new NaturalFlow(this).run();
                finishFlow();
                return;
            }
        }
        List<String> voices = new ArrayList<>();
        for (Voice v : mTts.getVoices()) {
            voices.add(v.getName() + "/" + v.getLocale().toLanguageTag());
        }
        Collections.sort(voices);
        log("voices=" + voices + " languages=" + mTts.getAvailableLanguages().size());
        log("available us=" + mTts.isLanguageAvailable(Locale.US) + " uk="
                + mTts.isLanguageAvailable(Locale.UK) + " fr="
                + mTts.isLanguageAvailable(Locale.FRENCH) + " set uk="
                + mTts.setLanguage(Locale.UK) + " voice=" + mTts.getVoice().getName()
                + " rate=" + mTts.setSpeechRate(2.0f));
        mTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                if ("after".equals(id)) {
                    // The flush's stops, in any order, all before the next start.
                    synchronized (mStops) {
                        Collections.sort(mStops);
                        log("stops " + mStops);
                    }
                }
                log("start " + id);
                if ("long".equals(id)) {
                    mLongStarted.countDown();
                }
            }

            @Override
            public void onRangeStart(String id, int start, int end, int frame) {
                // The long one's may race its flush.
                if (!"long".equals(id)) {
                    log("range " + id + " " + start + "-" + end);
                }
            }

            @Override
            public void onDone(String id) {
                log("done " + id);
                if ("u3".equals(id)) {
                    mThreeDone.countDown();
                } else if ("after".equals(id)) {
                    mAfterDone.countDown();
                } else if ("pause".equals(id)) {
                    mSilenceDone.countDown();
                }
            }

            @Override
            public void onStop(String id, boolean interrupted) {
                synchronized (mStops) {
                    mStops.add(id + " interrupted=" + interrupted);
                }
            }

            @Override
            @Deprecated
            public void onError(String id) {
                log("error " + id);
            }

            @Override
            public void onError(String id, int code) {
                log("error " + id + " " + code);
            }
        });

        // Three sentences queued, as a reader does; the second quieter, the third through
        // the deprecated HashMap API.
        Bundle quiet = new Bundle();
        quiet.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.5f);
        HashMap<String, String> old = new HashMap<>();
        old.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "u3");
        synchronized (ORDER) {
            log("speak " + mTts.speak("One.", TextToSpeech.QUEUE_ADD, null, "u1") + " "
                    + mTts.speak("Two words.", TextToSpeech.QUEUE_ADD, quiet, "u2") + " "
                    + mTts.speak("Three.", TextToSpeech.QUEUE_ADD, old) + " speaking="
                    + mTts.isSpeaking());
        }
        await(mThreeDone);

        // A flush mid-sentence: the long one is interrupted, the queued one never starts.
        mTts.speak("A long one.", TextToSpeech.QUEUE_ADD, null, "long");
        mTts.speak("Queued.", TextToSpeech.QUEUE_ADD, null, "queued");
        await(mLongStarted);
        mTts.speak("After.", TextToSpeech.QUEUE_FLUSH, null, "after");
        await(mAfterDone);

        synchronized (ORDER) {
            log("silence " + mTts.playSilentUtterance(100, TextToSpeech.QUEUE_ADD, "pause"));
        }
        await(mSilenceDone);
        log("file " + mTts.synthesizeToFile("Nope.", null,
                new File(getCacheDir(), "nope.wav"), "file") + " speaking="
                + mTts.isSpeaking());

        new Handler(Looper.getMainLooper()).post(() -> {
            Intent check = new Intent(TextToSpeech.Engine.ACTION_CHECK_TTS_DATA);
            log("check resolves=" + (getPackageManager().resolveActivity(check, 0) != null));
            startActivityForResult(check, CHECK);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != CHECK) {
            return;
        }
        log("check result=" + resultCode + " available="
                + data.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES)
                + " unavailable="
                + data.getStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES));
        // Voice data and the system's TTS settings: the hub's Components (at Natural voices)
        // and Speech pages (headless here, so only logged).
        startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA));
        startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
        mTts.shutdown();
        log("after shutdown speak=" + mTts.speak("x", TextToSpeech.QUEUE_ADD, null, "x"));
        log("done");
        finish();
    }

    private void finishFlow() {
        mTts.shutdown();
        log("done");
        runOnUiThread(this::finish);
    }

    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                log("timed out");
            }
        } catch (InterruptedException e) {
            log("interrupted");
        }
    }
}
