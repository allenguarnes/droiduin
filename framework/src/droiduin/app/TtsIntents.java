package droiduin.app;

import android.app.Activity;
import android.content.Intent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import droiduin.speech.SpeechConnection;

import java.util.ArrayList;
import java.util.List;
import java.util.MissingResourceException;

/**
 * The text-to-speech activities an engine and the system settings provide on Android, for
 * Droiduin's speech engines ({@link SpeechConnection}):
 * <ul>
 * <li>{@code ACTION_CHECK_TTS_DATA}: answers {@code CHECK_VOICE_DATA_PASS} with the engine's
 * installed voices in {@code EXTRA_AVAILABLE_VOICES} (as {@code eng-USA}, ISO 639-2 and 3166
 * alpha-3) and the rest in {@code EXTRA_UNAVAILABLE_VOICES}, or {@code CHECK_VOICE_DATA_FAIL}
 * with no engine; the intent's package picks the engine, else the default one;</li>
 * <li>{@code ACTION_GET_SAMPLE_TEXT}: an English sample sentence;</li>
 * <li>{@code ACTION_INSTALL_TTS_DATA}: the hub's Components page, where voices are
 * installed;</li>
 * <li>{@code com.android.settings.TTS_SETTINGS} (the system's text-to-speech settings): the
 * hub's Preferences.</li>
 * </ul>
 */
final class TtsIntents {
    /** The system settings' text-to-speech page (not public API, but widely used). */
    private static final String TTS_SETTINGS = "com.android.settings.TTS_SETTINGS";
    private static final String SAMPLE = "This is an example of speech synthesis.";

    private TtsIntents() {}

    /** Whether {@code intent} is one of these. */
    static boolean handles(Intent intent) {
        if (intent.getComponent() != null) {
            return false;
        }
        String pkg = intent.getPackage();
        if (pkg != null && !pkg.startsWith(SpeechConnection.ENGINE_PREFIX)) {
            return false;
        }
        String action = intent.getAction();
        return TextToSpeech.Engine.ACTION_CHECK_TTS_DATA.equals(action)
                || TextToSpeech.Engine.ACTION_GET_SAMPLE_TEXT.equals(action)
                || TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA.equals(action)
                || TTS_SETTINGS.equals(action);
    }

    /** Runs {@code intent}; {@code caller} gets the result. */
    static void start(final Intent intent, final Activity caller, final int requestCode) {
        String action = intent.getAction();
        if (TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA.equals(action)) {
            HostIntents.openHub("components", action);
            ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
            return;
        }
        if (TTS_SETTINGS.equals(action)) {
            HostIntents.openHub("preferences", action);
            ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
            return;
        }
        if (TextToSpeech.Engine.ACTION_GET_SAMPLE_TEXT.equals(action)) {
            Intent data = new Intent().putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, SAMPLE);
            ActivityTask.postResult(caller, requestCode, TextToSpeech.LANG_AVAILABLE, data);
            return;
        }
        // Listing may start the helper: off the caller's thread.
        Thread t = new Thread(() -> check(intent, caller, requestCode), "CheckTtsData");
        t.setDaemon(true);
        t.start();
    }

    private static void check(Intent intent, Activity caller, int requestCode) {
        ArrayList<String> available = new ArrayList<>();
        ArrayList<String> unavailable = new ArrayList<>();
        int result = TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL;
        SpeechConnection c = SpeechConnection.open((kind, id, a, b, cc, audio) -> {});
        if (c != null) {
            List<SpeechConnection.Engine> engines = c.engines();
            SpeechConnection.Engine engine = null;
            if (engines != null && !engines.isEmpty()) {
                engine = engines.get(0);
                for (SpeechConnection.Engine e : engines) {
                    if (e.name.equals(intent.getPackage())) {
                        engine = e;
                    }
                }
            }
            List<Voice> voices = engine != null ? c.voices(engine) : null;
            c.close();
            if (voices != null) {
                result = TextToSpeech.Engine.CHECK_VOICE_DATA_PASS;
                for (Voice v : voices) {
                    String tag = iso3(v.getLocale());
                    List<String> list = v.getFeatures().contains(
                            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) ? unavailable
                            : available;
                    if (tag != null && !list.contains(tag)) {
                        list.add(tag);
                    }
                }
            }
        }
        Intent data = new Intent();
        data.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, available);
        data.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, unavailable);
        ActivityTask.postResult(caller, requestCode, result, data);
    }

    /** {@code eng-USA} (ISO 639-2, then 3166 alpha-3 when there is a country), as engines say. */
    private static String iso3(java.util.Locale locale) {
        try {
            String language = locale.getISO3Language();
            String country = locale.getISO3Country();
            if (language.isEmpty()) {
                return null;
            }
            return country.isEmpty() ? language : language + "-" + country;
        } catch (MissingResourceException e) {
            return null;
        }
    }
}
