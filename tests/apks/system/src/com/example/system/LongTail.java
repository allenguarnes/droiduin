package com.example.system;

import android.app.Notification;
import android.content.Context;
import android.location.GnssMeasurementsEvent;
import android.location.LocationManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Scan-ranked members apps call that need the runtime: reliable descriptor pairs and socket
 * descriptors, GNSS answers without a receiver, standard notification views, vsync callbacks,
 * speech recognition without a recognition service (ERROR_CLIENT), frame commit callbacks,
 * health snapshots of the own uid, MemoryFile.
 */
final class LongTail {
    private LongTail() {
    }

    static void log(Context context) throws Exception {
        descriptors(context);
        gnss(context);
        notificationViews(context);
        vsync();
        speech(context);
        frameCommit(context);
        health(context);
        memoryFile();
    }

    private static void health(Context context) {
        android.os.health.SystemHealthManager m =
                context.getSystemService(android.os.health.SystemHealthManager.class);
        android.os.health.HealthStats s = m.takeMyUidSnapshot();
        int user = android.os.health.UidHealthStats.MEASUREMENT_USER_CPU_TIME_MS;
        String other;
        try {
            m.takeUidSnapshot(android.os.Process.myUid() + 1);
            other = "none";
        } catch (SecurityException e) {
            other = "Security";
        }
        String missing;
        try {
            s.getTimer(android.os.health.UidHealthStats.TIMER_GPS_SENSOR);
            missing = "none";
        } catch (IndexOutOfBoundsException e) {
            missing = "IndexOutOfBounds";
        }
        Log.d(MainActivity.TAG, "longTail health type=" + s.getDataType() + " cpu="
                + (s.hasMeasurement(user) && s.getMeasurement(user) > 0) + " measurements="
                + s.getMeasurementKeyCount() + " timers=" + s.getTimerKeyCount() + " gps="
                + missing + " other=" + other);
    }

    private static void memoryFile() throws IOException {
        android.os.MemoryFile f = new android.os.MemoryFile("tail", 16);
        f.writeBytes("hello".getBytes(), 0, 3, 5);
        byte[] back = new byte[5];
        f.readBytes(back, 3, 0, 5);
        java.io.InputStream in = f.getInputStream();
        in.skip(3);
        int h = in.read();
        int length = f.length();
        f.close();
        String closed;
        try {
            f.readBytes(back, 0, 0, 1);
            closed = "none";
        } catch (IOException e) {
            closed = "IOException";
        }
        Log.d(MainActivity.TAG, "longTail memoryFile length=" + length + " back="
                + new String(back) + " stream=" + (char) h + " purging=" + f.isPurgingAllowed()
                + " closed=" + closed);
    }

    private static void speech(Context context) {
        android.speech.SpeechRecognizer r =
                android.speech.SpeechRecognizer.createSpeechRecognizer(context);
        r.setRecognitionListener(new android.speech.RecognitionListener() {
            @Override public void onReadyForSpeech(android.os.Bundle b) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onResults(android.os.Bundle b) {}
            @Override public void onPartialResults(android.os.Bundle b) {}
            @Override public void onEvent(int t, android.os.Bundle b) {}

            @Override
            public void onError(int error) {
                Log.d(MainActivity.TAG, "longTail speech available="
                        + android.speech.SpeechRecognizer.isRecognitionAvailable(context)
                        + " error=" + error);
                r.destroy();
            }
        });
        r.startListening(new android.content.Intent(
                android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH));
    }

    /** A frame commit callback runs once, after the next frame; an unregistered one never. */
    private static void frameCommit(Context context) {
        android.view.ViewTreeObserver o =
                ((android.app.Activity) context).getWindow().getDecorView().getViewTreeObserver();
        Runnable removed = () -> Log.d(MainActivity.TAG, "longTail frameCommit removed ran");
        o.registerFrameCommitCallback(removed);
        boolean unregistered = o.unregisterFrameCommitCallback(removed);
        o.registerFrameCommitCallback(() -> Log.d(MainActivity.TAG,
                "longTail frameCommit ran unregistered=" + unregistered));
    }

    private static String error(ParcelFileDescriptor pfd) {
        try {
            pfd.checkError();
            return "ok";
        } catch (IOException e) {
            return e.getClass().getSimpleName() + ":" + e.getMessage();
        }
    }

    private static void descriptors(Context context) throws Exception {
        // A reliable pipe: the writer's error reaches the reader after the data.
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createReliablePipe();
        FileOutputStream out = new FileOutputStream(pipe[1].getFileDescriptor());
        out.write("hi".getBytes());
        String before = error(pipe[0]);
        pipe[1].closeWithError("boom");
        FileInputStream in = new FileInputStream(pipe[0].getFileDescriptor());
        byte[] buf = new byte[8];
        int n = in.read(buf);
        String read = new String(buf, 0, n);
        String after = error(pipe[0]);
        pipe[0].close();

        ParcelFileDescriptor[] pair = ParcelFileDescriptor.createReliableSocketPair();
        pair[1].close();
        String closed = error(pair[0]);
        ParcelFileDescriptor[] detached = ParcelFileDescriptor.createReliableSocketPair();
        int fd = detached[1].detachFd();
        String detach = error(detached[0]);
        ParcelFileDescriptor.adoptFd(fd).close();
        ParcelFileDescriptor[] dead = ParcelFileDescriptor.createReliablePipe();
        boolean detects = dead[0].canDetectErrors()
                && !ParcelFileDescriptor.createPipe()[0].canDetectErrors();

        // Descriptors of JDK sockets.
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
        ParcelFileDescriptor sock = ParcelFileDescriptor.fromSocket(client);
        boolean socketFd = sock != null && sock.getFd() >= 0;
        DatagramSocket udp = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        ParcelFileDescriptor dgram = ParcelFileDescriptor.fromDatagramSocket(udp);
        boolean dgramFd = dgram != null && dgram.getFileDescriptor().valid();
        ParcelFileDescriptor unconnected = ParcelFileDescriptor.fromSocket(new Socket());
        sock.close();
        dgram.close();
        client.close();
        server.close();
        udp.close();

        // A close listener hears its own descriptor's close.
        HandlerThread thread = new HandlerThread("pfd-listener");
        thread.start();
        CountDownLatch heard = new CountDownLatch(1);
        final String[] got = {"none"};
        File file = new File(context.getFilesDir(), "listened");
        ParcelFileDescriptor listened = ParcelFileDescriptor.open(file,
                ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_WRITE_ONLY,
                new Handler(thread.getLooper()), e -> {
                    got[0] = e == null ? "ok" : e.getMessage();
                    heard.countDown();
                });
        listened.close();
        heard.await(5, TimeUnit.SECONDS);
        thread.quit();
        Log.d(MainActivity.TAG, "longTail pfd before=" + before + " read=" + read + " after="
                + after + " closed=" + closed + " detached=" + detach + " detects=" + detects
                + " socket=" + socketFd + " datagram=" + dgramFd + " unconnected="
                + (unconnected == null ? "null" : "fd") + " listener=" + got[0]);
    }

    private static void gnss(Context context) {
        LocationManager lm = context.getSystemService(LocationManager.class);
        String status;
        try {
            lm.getGpsStatus(null);
            status = "returned";
        } catch (UnsupportedOperationException e) {
            status = "Unsupported";
        }
        GnssMeasurementsEvent.Callback callback = new GnssMeasurementsEvent.Callback() {
        };
        boolean measurements = lm.registerGnssMeasurementsCallback(context.getMainExecutor(),
                callback);
        lm.unregisterGnssMeasurementsCallback(callback);
        callback.onStatusChanged(0);
        Log.d(MainActivity.TAG, "longTail gnss gpsStatus=" + status + " measurements="
                + measurements + " nmea=" + lm.addNmeaListener((android.location.GpsStatus
                .NmeaListener) (t, m) -> { }));
    }

    private static void notificationViews(Context context) {
        Notification.Builder b = new Notification.Builder(context, "c")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Title").setContentText("Short")
                .setStyle(new Notification.BigTextStyle().bigText("Long text")
                        .setBigContentTitle("Big title"));
        View small = b.createContentView().apply(context, null);
        View big = b.createBigContentView().apply(context, null);
        View headsUp = b.createHeadsUpContentView().apply(context, null);
        Log.d(MainActivity.TAG, "longTail notification small=" + texts(small) + " big="
                + texts(big) + " headsUp=" + texts(headsUp));
    }

    /** The texts of the view's title and text views. */
    private static String texts(View root) {
        TextView title = root.findViewById(android.R.id.title);
        TextView text = root.findViewById(root.getResources().getIdentifier("text", "id",
                "android"));
        return title.getText() + "/" + text.getText();
    }

    private static void vsync() {
        Choreographer c = Choreographer.getInstance();
        Choreographer.VsyncCallback removed = data -> Log.d(MainActivity.TAG,
                "longTail vsync removed callback ran");
        c.postVsyncCallback(removed);
        c.removeVsyncCallback(removed);
        c.postVsyncCallback(data -> {
            Choreographer.FrameTimeline t = data.getPreferredFrameTimeline();
            Log.d(MainActivity.TAG, "longTail vsync timelines=" + data.getFrameTimelines().length
                    + " later=" + (t.getExpectedPresentationTimeNanos() > data.getFrameTimeNanos())
                    + " deadline=" + (t.getDeadlineNanos() >= data.getFrameTimeNanos())
                    + " id=" + (t.getVsyncId() > 0));
        });
    }
}
