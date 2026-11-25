package com.example.tts;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

/**
 * Audio returned to the app, with the helper's test engine: a 440 Hz tone of exactly 0.25 s
 * (4000 frames at 16 kHz) per word, its range at the word's first frame. Checks that speech
 * plays through the app's audio output (on the null sink, which plays in real time, three
 * words take at least their 0.75 s), that a QUEUE_FLUSH silences the long utterance at once,
 * that synthesizeToFile writes a WAV of the expected length, and that setPitch(1.5) raises
 * the tone to 660 Hz without changing its length.
 */
final class AudioFlow {
    static final String ENGINE = "droiduin.speech.fake";

    private final Context mContext;
    private TextToSpeech mTts;
    private final Map<String, Long> mStarted = new ConcurrentHashMap<>();
    private final Map<String, Long> mDone = new ConcurrentHashMap<>();
    private final Map<String, Integer> mBytes = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> mStarts = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> mEnds = new ConcurrentHashMap<>();

    AudioFlow(Context context) {
        mContext = context;
    }

    private static void log(String s) {
        MainActivity.log(s);
    }

    private CountDownLatch latch(Map<String, CountDownLatch> map, String id) {
        return map.computeIfAbsent(id, k -> new CountDownLatch(1));
    }

    void run() {
        CountDownLatch init = new CountDownLatch(1);
        int[] status = {-99};
        mTts = new TextToSpeech(mContext, s -> {
            status[0] = s;
            init.countDown();
        }, ENGINE);
        MainActivity.await(init);
        List<String> voices = new ArrayList<>();
        for (Voice v : mTts.getVoices()) {
            voices.add(v.getName() + "/" + v.getLocale().toLanguageTag());
        }
        log("audio init=" + status[0] + " voices=" + voices);
        mTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                mStarted.put(id, System.nanoTime());
                log("start " + id);
                latch(mStarts, id).countDown();
            }

            @Override
            public void onBeginSynthesis(String id, int rate, int format, int channels) {
                if (!"long".equals(id)) {
                    log("begin " + id + " " + rate + " " + format + " " + channels);
                }
            }

            @Override
            public void onAudioAvailable(String id, byte[] audio) {
                mBytes.merge(id, audio.length, Integer::sum);
            }

            @Override
            public void onRangeStart(String id, int start, int end, int frame) {
                if (!"long".equals(id)) {
                    log("range " + id + " " + start + "-" + end + " at " + frame);
                }
            }

            @Override
            public void onDone(String id) {
                mDone.put(id, System.nanoTime());
                log("done " + id);
                latch(mEnds, id).countDown();
            }

            @Override
            public void onStop(String id, boolean interrupted) {
                log("stop " + id + " interrupted=" + interrupted);
                latch(mEnds, id).countDown();
            }

            @Override
            @Deprecated
            public void onError(String id) {
                log("error " + id);
                latch(mEnds, id).countDown();
            }
        });

        // Three words through the app's audio output, heard in real time.
        mTts.speak("One two three.", TextToSpeech.QUEUE_ADD, null, "a1");
        MainActivity.await(latch(mEnds, "a1"));
        long playedMs = (mDone.get("a1") - mStarted.get("a1")) / 1_000_000;
        log("a1 bytes=" + mBytes.get("a1") + " played=" + (playedMs >= 600));

        // A flush silences a 5 s utterance at once.
        mTts.speak("one two three four five six seven eight nine ten eleven twelve thirteen "
                + "fourteen fifteen sixteen seventeen eighteen nineteen twenty",
                TextToSpeech.QUEUE_ADD, null, "long");
        MainActivity.await(latch(mStarts, "long"));
        sleep(300);
        long flushed = System.nanoTime();
        mTts.speak("After.", TextToSpeech.QUEUE_FLUSH, null, "after");
        MainActivity.await(latch(mEnds, "after"));
        log("flush quick=" + ((mDone.get("after") - flushed) / 1_000_000 < 2000));

        // To a file: four words, one second.
        File file = new File(mContext.getCacheDir(), "four.wav");
        int queued = mTts.synthesizeToFile("One two three four.", null, file, "file");
        MainActivity.await(latch(mEnds, "file"));
        log("file queued=" + queued);
        short[] four = wav("file", file);

        // Pitch 1.5: the tone at 660 Hz, the length unchanged.
        mTts.setPitch(1.5f);
        File high = new File(mContext.getCacheDir(), "high.wav");
        mTts.synthesizeToFile("One.", null, high, "high");
        MainActivity.await(latch(mEnds, "high"));
        mTts.setPitch(1f);
        short[] pitched = wav("high", high);
        if (four != null && pitched != null) {
            log("tone file=" + near(hz(four), 440) + " high=" + near(hz(pitched), 660));
        }
        mTts.shutdown();
    }

    /** Checks a 16 kHz mono 16-bit WAV, logs its length; its samples. */
    private static short[] wav(String id, File file) {
        try {
            ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(file.toPath()))
                    .order(ByteOrder.LITTLE_ENDIAN);
            boolean riff = b.getInt(0) == 0x46464952 && b.getInt(8) == 0x45564157
                    && b.getInt(36) == 0x61746164 && b.getInt(4) == b.capacity() - 8
                    && b.getInt(40) == b.capacity() - 44;
            int rate = b.getInt(24);
            int channels = b.getShort(22);
            int bits = b.getShort(34);
            int frames = b.getInt(40) / 2;
            log(id + " wav=" + riff + " rate=" + rate + " channels=" + channels + " bits="
                    + bits + " seconds=" + String.format(java.util.Locale.ROOT, "%.3f",
                            frames / (double) rate));
            short[] samples = new short[frames];
            b.position(44);
            b.asShortBuffer().get(samples);
            return samples;
        } catch (IOException e) {
            log(id + " unreadable: " + e);
            return null;
        }
    }

    /** The first word's tone frequency, from its upward zero crossings away from its edges. */
    private static double hz(short[] s) {
        int from = 400;
        int to = Math.min(s.length, 2800);
        int first = -1;
        int last = -1;
        int crossings = 0;
        for (int i = from + 1; i < to; i++) {
            if (s[i - 1] < 0 && s[i] >= 0) {
                if (first < 0) {
                    first = i;
                } else {
                    crossings++;
                }
                last = i;
            }
        }
        return crossings == 0 ? 0 : crossings * 16000.0 / (last - first);
    }

    private static boolean near(double hz, double want) {
        return Math.abs(hz - want) < want * 0.03;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
