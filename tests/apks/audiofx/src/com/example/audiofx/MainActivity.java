package com.example.audiofx;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.BassBoost;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.EnvironmentalReverb;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.NoiseSuppressor;
import android.media.audiofx.PresetReverb;
import android.media.audiofx.Virtualizer;
import android.media.audiofx.Visualizer;
import android.os.Bundle;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Exercises android.media.audiofx on a background thread (listeners arrive on the main Looper)
 * and logs one {@code D/AudioFx} line per check. A tone plays through an AudioTrack on the null
 * sink; a Visualizer on the track's session measures what the effects made of it. Run with
 * {@code -J-Daudiofx.mic=private|deny} for the RECORD_AUDIO variants. Finishes when done.
 */
public class MainActivity extends Activity {
    private static final String TAG = "AudioFx";
    private static final int RATE = 48000;
    /** Bin 20 of a 1024-point capture at 48 kHz, inside the equalizer's 910 Hz band. */
    private static final double MID = 937.5;
    /** Bin 1: under the bass boost's shelf. */
    private static final double LOW = 46.875;
    private static final double HIGH = 3000;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new Thread(() -> {
            try {
                run();
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "AudioFxTest").start();
    }

    /** A sine on a streaming float track, written by its own thread until stopped. */
    private static final class Tone implements Runnable {
        final AudioTrack track;
        volatile double freq = MID;
        volatile float amp = 0.1f;
        volatile boolean running = true;
        private final Thread thread = new Thread(this, "Tone");
        private double phase;

        Tone() {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(RATE / 20 * 8)
                    .build();
            track.play();
            thread.start();
        }

        @Override
        public void run() {
            float[] buf = new float[480 * 2];
            while (running) {
                double step = 2 * Math.PI * freq / RATE;
                float a = amp;
                for (int i = 0; i < 480; i++) {
                    float v = (float) Math.sin(phase) * a;
                    phase += step;
                    buf[2 * i] = v;
                    buf[2 * i + 1] = v;
                }
                phase %= 2 * Math.PI;
                track.write(buf, 0, buf.length, AudioTrack.WRITE_BLOCKING);
            }
        }

        void stop() throws InterruptedException {
            running = false;
            thread.join();
            track.release();
        }
    }

    private void run() throws Exception {
        String mic = System.getProperty("audiofx.mic", "allow");
        if ("deny".equals(mic)) {
            String v;
            try {
                new Visualizer(0);
                v = "created";
            } catch (RuntimeException e) {
                v = e.getClass().getSimpleName();
            }
            Log.d(TAG, "deny visualizer=" + v);
            return;
        }
        Tone tone = new Tone();
        int session = tone.track.getAudioSessionId();
        Visualizer vis = new Visualizer(session);
        vis.setCaptureSize(1024);
        vis.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
        vis.setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS);
        vis.setEnabled(true);
        try {
            if ("private".equals(mic)) {
                privateCapture(vis);
                return;
            }
            query();
            equalizer(tone, vis, session);
            control(session);
            bassBoost(tone, vis, session);
            virtualizer(session);
            loudness(tone, vis, session);
            reverb(tone, vis, session);
            capture(tone, vis);
            Equalizer global = new Equalizer(0, 0);
            Log.d(TAG, "global id>0=" + (global.getId() > 0) + " control=" + global.hasControl());
            global.release();
        } finally {
            vis.release();
            tone.stop();
        }
    }

    /**
     * RMS of the session's output in mB (a 0.1 sine: -2301), once the tone settled after a
     * change.
     */
    private static int rms(Visualizer vis) throws InterruptedException {
        Thread.sleep(400);
        Visualizer.MeasurementPeakRms m = new Visualizer.MeasurementPeakRms();
        vis.getMeasurementPeakRms(m);
        return m.mRms;
    }

    /** The loudest FFT bin of a 1024-sample capture. */
    private static int loudestBin(byte[] fft) {
        int best = 1;
        double max = -1;
        for (int k = 1; k < fft.length / 2; k++) {
            double m = Math.hypot(fft[2 * k], fft[2 * k + 1]);
            if (m > max) {
                max = m;
                best = k;
            }
        }
        return best;
    }

    private static boolean near(int value, int want, int tolerance) {
        return Math.abs(value - want) <= tolerance;
    }

    private void privateCapture(Visualizer vis) throws InterruptedException {
        Thread.sleep(300);
        byte[] wave = new byte[1024];
        byte[] fft = new byte[1024];
        vis.getWaveForm(wave);
        vis.getFft(fft);
        boolean silent = true;
        for (int i = 0; i < 1024; i++) {
            silent &= wave[i] == (byte) 0x80 && fft[i] == 0;
        }
        Visualizer.MeasurementPeakRms m = new Visualizer.MeasurementPeakRms();
        vis.getMeasurementPeakRms(m);
        Log.d(TAG, "private silent=" + silent + " peak=" + m.mPeak + " rms=" + m.mRms);
    }

    private void query() {
        AudioEffect.Descriptor[] all = AudioEffect.queryEffects();
        StringBuilder sb = new StringBuilder();
        for (AudioEffect.Descriptor d : all) {
            sb.append(sb.length() == 0 ? "" : ",").append(d.name).append('/')
                    .append(d.connectMode.charAt(0));
        }
        String eqImpl = "";
        for (AudioEffect.Descriptor d : all) {
            if (d.type.equals(AudioEffect.EFFECT_TYPE_EQUALIZER)) {
                eqImpl = d.uuid.toString();
            }
        }
        Log.d(TAG, "query " + all.length + " " + sb + " eq=" + eqImpl);
        String dp;
        try {
            new DynamicsProcessing(0);
            dp = "created";
        } catch (IllegalArgumentException e) {
            dp = "IAE";
        }
        Log.d(TAG, "capture-side aec=" + AcousticEchoCanceler.isAvailable() + ","
                + AcousticEchoCanceler.create(1) + " agc=" + AutomaticGainControl.isAvailable()
                + " ns=" + NoiseSuppressor.isAvailable() + " dp=" + dp);
    }

    private void equalizer(Tone tone, Visualizer vis, int session) throws Exception {
        Equalizer eq = new Equalizer(0, session);
        short bands = eq.getNumberOfBands();
        StringBuilder centers = new StringBuilder();
        for (short b = 0; b < bands; b++) {
            centers.append(b == 0 ? "" : ",").append(eq.getCenterFreq(b));
        }
        StringBuilder names = new StringBuilder();
        for (short p = 0; p < eq.getNumberOfPresets(); p++) {
            names.append(p == 0 ? "" : ",").append(eq.getPresetName(p));
        }
        short[] range = eq.getBandLevelRange();
        int[] freqs = eq.getBandFreqRange((short) 2);
        Log.d(TAG, "eq bands=" + bands + " range=" + range[0] + "," + range[1]
                + " centers=" + centers + " band(1kHz)=" + eq.getBand(1000000)
                + " freqs2=" + freqs[0] + "-" + freqs[1] + " presets=" + names);
        Log.d(TAG, "eq start " + eq.getProperties() + " enabled=" + eq.getEnabled()
                + " control=" + eq.hasControl());
        eq.usePreset((short) 9);
        Log.d(TAG, "eq rock " + eq.getProperties());
        Equalizer.Settings custom = new Equalizer.Settings(
                "Equalizer;curPreset=-1;numBands=5;band1Level=0;band2Level=0;band3Level=0;"
                        + "band4Level=0;band5Level=0");
        eq.setProperties(custom);
        int flat = rms(vis);
        eq.setBandLevel((short) 2, (short) 1249); // Rounded to whole dB: 1200.
        int disabled = rms(vis);
        eq.setEnabled(true);
        int boosted = rms(vis);
        eq.setBandLevel((short) 2, (short) -1200);
        int cut = rms(vis);
        byte[] fft = new byte[1024];
        eq.setBandLevel((short) 2, (short) 0);
        Thread.sleep(300);
        vis.getFft(fft);
        Log.d(TAG, "eq sine rms=" + near(flat, -2301, 30) + " level=" + eq.getBandLevel((short) 2)
                + " disabledSame=" + near(disabled, flat, 20)
                + " boost+1200=" + near(boosted - flat, 1200, 100)
                + " cut-1200=" + near(cut - flat, -1200, 100) + " fftBin=" + loudestBin(fft));
        eq.release();
        int released = rms(vis);
        Log.d(TAG, "eq released flat=" + near(released, flat, 20));
    }

    /** Two handles on one effect: control, enable and parameter events. */
    private void control(int session) throws Exception {
        Equalizer first = new Equalizer(0, session);
        CountDownLatch lost = new CountDownLatch(1);
        CountDownLatch regained = new CountDownLatch(1);
        CountDownLatch enabled = new CountDownLatch(1);
        CountDownLatch param = new CountDownLatch(1);
        AtomicInteger seen = new AtomicInteger();
        first.setControlStatusListener((effect, granted) -> {
            (granted ? regained : lost).countDown();
        });
        first.setEnableStatusListener((effect, on) -> {
            if (on) {
                enabled.countDown();
            }
        });
        first.setParameterListener((effect, status, p1, p2, value) -> {
            if (p1 == Equalizer.PARAM_BAND_LEVEL && p2 == 1) {
                seen.set(value);
                param.countDown();
            }
        });
        Equalizer second = new Equalizer(0, session);
        boolean lostIt = lost.await(2, TimeUnit.SECONDS);
        String denied;
        try {
            first.setBandLevel((short) 1, (short) 300);
            denied = "set";
        } catch (UnsupportedOperationException e) {
            denied = "UOE";
        }
        second.setBandLevel((short) 1, (short) 500);
        boolean heard = param.await(2, TimeUnit.SECONDS);
        int setEnabled = first.setEnabled(true);
        second.setEnabled(true);
        boolean enabledHeard = enabled.await(2, TimeUnit.SECONDS);
        boolean shared = first.getEnabled() && first.getId() == second.getId();
        second.release();
        boolean regainedIt = regained.await(2, TimeUnit.SECONDS);
        Log.d(TAG, "control first=" + first.hasControl() + " lost=" + lostIt + " denied=" + denied
                + "," + setEnabled + " param=" + heard + ":" + seen.get() + " enabled="
                + enabledHeard + " shared=" + shared + " regained=" + regainedIt + ","
                + first.hasControl());
        first.release();
        String after;
        try {
            first.getEnabled();
            after = "ok";
        } catch (IllegalStateException e) {
            after = "ISE";
        }
        Log.d(TAG, "control released=" + after);
    }

    private void bassBoost(Tone tone, Visualizer vis, int session) throws Exception {
        BassBoost bass = new BassBoost(0, session);
        tone.freq = LOW;
        int low = rms(vis);
        tone.freq = HIGH;
        int high = rms(vis);
        bass.setStrength((short) 1000);
        bass.setEnabled(true);
        int highBoosted = rms(vis);
        tone.freq = LOW;
        int lowBoosted = rms(vis);
        Log.d(TAG, "bass supported=" + bass.getStrengthSupported() + " strength="
                + bass.getRoundedStrength() + " props=" + bass.getProperties()
                + " lowUp>800=" + (lowBoosted - low > 800)
                + " highSame=" + near(highBoosted, high, 100));
        bass.release();
        tone.freq = MID;
    }

    private void virtualizer(int session) {
        Virtualizer v = new Virtualizer(0, session);
        v.setStrength((short) 750);
        v.setEnabled(true);
        int[] angles = new int[6];
        boolean got = v.getSpeakerAngles(AudioFormat.CHANNEL_OUT_STEREO,
                Virtualizer.VIRTUALIZATION_MODE_BINAURAL, angles);
        Log.d(TAG, "virtualizer strength=" + v.getRoundedStrength() + " supported="
                + v.getStrengthSupported() + " binaural="
                + v.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO,
                        Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
                + " transaural=" + v.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO,
                        Virtualizer.VIRTUALIZATION_MODE_TRANSAURAL)
                + " mode=" + v.getVirtualizationMode() + " angles=" + got + ":" + angles[0] + ","
                + angles[1] + "," + angles[3] + "," + angles[4]);
        v.release();
    }

    private void loudness(Tone tone, Visualizer vis, int session) throws Exception {
        LoudnessEnhancer le = new LoudnessEnhancer(session);
        int before = rms(vis);
        le.setTargetGain(600);
        le.setEnabled(true);
        int louder = rms(vis);
        tone.amp = 0.9f;
        Thread.sleep(400);
        Visualizer.MeasurementPeakRms m = new Visualizer.MeasurementPeakRms();
        vis.getMeasurementPeakRms(m);
        Log.d(TAG, "loudness gain=" + le.getTargetGain() + " up600=" + near(louder - before, 600, 60)
                + " limited=" + (m.mPeak <= 0 && m.mPeak > -100));
        le.release();
        tone.amp = 0.1f;
    }

    private void reverb(Tone tone, Visualizer vis, int session) throws Exception {
        PresetReverb preset = new PresetReverb(0, session);
        preset.setPreset(PresetReverb.PRESET_LARGEHALL);
        tone.amp = 0;
        int dry = rms(vis);
        tone.amp = 0.1f;
        Thread.sleep(500);
        preset.setEnabled(true);
        Thread.sleep(500);
        tone.amp = 0;
        int tail = rms(vis);
        Log.d(TAG, "preset reverb preset=" + preset.getPreset() + " props=" + preset.getProperties()
                + " dry=" + dry + " tail=" + (tail > -8000));
        preset.release();
        tone.amp = 0.1f;
        EnvironmentalReverb env = new EnvironmentalReverb(0, session);
        env.setProperties(new EnvironmentalReverb.Settings(
                "EnvironmentalReverb;roomLevel=-1000;roomHFLevel=-200;decayTime=2500;"
                        + "decayHFRatio=800;reflectionsLevel=-900;reflectionsDelay=20;"
                        + "reverbLevel=-300;reverbDelay=40;diffusion=900;density=800"));
        env.setDecayTime(3000);
        Log.d(TAG, "env reverb " + env.getProperties() + " level=" + env.getRoomLevel());
        env.release();
    }

    private void capture(Tone tone, Visualizer vis) throws Exception {
        AtomicInteger waves = new AtomicInteger();
        AtomicInteger ffts = new AtomicInteger();
        AtomicInteger rate = new AtomicInteger();
        AtomicInteger bin = new AtomicInteger();
        vis.setEnabled(false);
        int bad = vis.setCaptureSize(1000);
        vis.setCaptureSize(512);
        vis.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
        vis.setEnabled(true);
        vis.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
            @Override
            public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {
                waves.incrementAndGet();
                rate.set(samplingRate);
            }

            @Override
            public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                ffts.incrementAndGet();
                bin.set(loudestBin(fft));
            }
        }, Visualizer.getMaxCaptureRate(), true, true);
        Thread.sleep(1000);
        vis.setDataCaptureListener(null, 0, false, false);
        // A capture already being delivered on the listener's thread may still finish.
        Thread.sleep(100);
        int afterStop = waves.get();
        Thread.sleep(200);
        byte[] wave = new byte[512];
        vis.getWaveForm(wave);
        int swing = 0;
        for (byte b : wave) {
            swing = Math.max(swing, Math.abs((b & 0xff) - 128));
        }
        int[] range = Visualizer.getCaptureSizeRange();
        Log.d(TAG, "visualizer range=" + range[0] + "-" + range[1] + " maxRate="
                + Visualizer.getMaxCaptureRate() + " badSize=" + bad + " size="
                + vis.getCaptureSize() + " waves>=10=" + (waves.get() >= 10) + " ffts>=10="
                + (ffts.get() >= 10) + " rate=" + rate.get() + " bin=" + bin.get()
                + " stopped=" + (waves.get() == afterStop) + " normalizedSwing=" + swing);
    }
}
