package com.example.tts;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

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
import java.util.concurrent.TimeUnit;

/**
 * Real synthesis with Natural voices (Kokoro), when installed: three sentences queued, each
 * with onStart, then word ranges in order inside its text, then onDone; and synthesizeToFile
 * writing audible 24 kHz audio. The model loads at the first sentence, so waits are long.
 */
final class NaturalFlow {
    static final String ENGINE = "droiduin.speech.kokoro";
    private static final String[] TEXTS = {
        "Hello there, this is the first sentence.",
        "Here is a second one.",
        "And the third sentence ends it.",
    };

    private final Context mContext;
    /** Per utterance: its ranges' starts and ends, or null before onStart. */
    private final Map<String, List<int[]>> mRanges = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> mEnds = new ConcurrentHashMap<>();

    NaturalFlow(Context context) {
        mContext = context;
    }

    private static void log(String s) {
        MainActivity.log(s);
    }

    private CountDownLatch end(String id) {
        return mEnds.computeIfAbsent(id, k -> new CountDownLatch(1));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(120, TimeUnit.SECONDS)) {
                log("timed out");
            }
        } catch (InterruptedException e) {
            log("interrupted");
        }
    }

    void run() {
        CountDownLatch init = new CountDownLatch(1);
        int[] status = {-99};
        TextToSpeech tts = new TextToSpeech(mContext, s -> {
            status[0] = s;
            init.countDown();
        }, ENGINE);
        await(init);
        log("natural init=" + status[0] + " voices=" + tts.getVoices().size());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                mRanges.put(id, new ArrayList<>());
                log("natural start " + id);
            }

            @Override
            public void onRangeStart(String id, int start, int end, int frame) {
                List<int[]> r = mRanges.get(id);
                if (r == null) {
                    log("natural range before start " + id);
                } else {
                    r.add(new int[] {start, end});
                }
            }

            @Override
            public void onDone(String id) {
                log("natural done " + id + rangesOk(id));
                end(id).countDown();
            }

            @Override
            @Deprecated
            public void onError(String id) {
                log("natural error " + id);
                end(id).countDown();
            }
        });
        for (int i = 0; i < TEXTS.length; i++) {
            tts.speak(TEXTS[i], TextToSpeech.QUEUE_ADD, null, "n" + (i + 1));
        }
        await(end("n3"));

        File file = new File(mContext.getCacheDir(), "natural.wav");
        tts.synthesizeToFile(TEXTS[1], null, file, "file");
        await(end("file"));
        try {
            ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(file.toPath()))
                    .order(ByteOrder.LITTLE_ENDIAN);
            int rate = b.getInt(24);
            int frames = b.getInt(40) / 2;
            int loud = 0;
            for (int i = 44; i + 1 < b.capacity(); i += 2) {
                loud = Math.max(loud, Math.abs(b.getShort(i)));
            }
            log("natural file rate=" + rate + " channels=" + b.getShort(22) + " long="
                    + (frames > rate / 2) + " loud=" + (loud > 3000));
        } catch (IOException e) {
            log("natural file unreadable: " + e);
        }
        tts.shutdown();
    }

    /** " ranges=ok" when the utterance had ranges, increasing, inside its text. */
    private String rangesOk(String id) {
        String text = id.equals("file") ? TEXTS[1] : TEXTS[id.charAt(1) - '1'];
        List<int[]> ranges = mRanges.get(id);
        if (ranges == null || ranges.isEmpty()) {
            return " ranges=none";
        }
        int last = -1;
        for (int[] r : ranges) {
            if (r[0] <= last || r[0] >= r[1] || r[1] > text.length()) {
                return " ranges=bad";
            }
            last = r[0];
        }
        return " ranges=ok";
    }
}
