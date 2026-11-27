// AAudio (libaaudio.so) for the ndk test app: an output stream fed by a data callback, an
// output fed by blocking writes, and an input read with blocking reads (silence under "Allow
// privately"; the open fails without the permission). Played on the null sink in tests.
// No NDK headers: the declarations from <aaudio/AAudio.h> used here are spelled out.

typedef unsigned long size_t;
typedef struct AAudioStreamStruct AAudioStream;
typedef struct AAudioStreamBuilderStruct AAudioStreamBuilder;
typedef int (*AAudioStream_dataCallback)(AAudioStream *, void *, void *, int);
struct timespec { long tv_sec, tv_nsec; };

int clock_gettime(int clock, struct timespec *ts);
int nanosleep(const struct timespec *req, struct timespec *rem);
int snprintf(char *, size_t, const char *, ...);
int __android_log_print(int prio, const char *tag, const char *fmt, ...);

int AAudio_createStreamBuilder(AAudioStreamBuilder **builder);
void AAudioStreamBuilder_setDirection(AAudioStreamBuilder *b, int direction);
void AAudioStreamBuilder_setSampleRate(AAudioStreamBuilder *b, int rate);
void AAudioStreamBuilder_setChannelCount(AAudioStreamBuilder *b, int count);
void AAudioStreamBuilder_setFormat(AAudioStreamBuilder *b, int format);
void AAudioStreamBuilder_setPerformanceMode(AAudioStreamBuilder *b, int mode);
void AAudioStreamBuilder_setSharingMode(AAudioStreamBuilder *b, int mode);
void AAudioStreamBuilder_setUsage(AAudioStreamBuilder *b, int usage);
void AAudioStreamBuilder_setInputPreset(AAudioStreamBuilder *b, int preset);
void AAudioStreamBuilder_setSessionId(AAudioStreamBuilder *b, int session);
void AAudioStreamBuilder_setDataCallback(AAudioStreamBuilder *b, AAudioStream_dataCallback cb, void *user);
int AAudioStreamBuilder_openStream(AAudioStreamBuilder *b, AAudioStream **stream);
int AAudioStreamBuilder_delete(AAudioStreamBuilder *b);
int AAudioStream_requestStart(AAudioStream *s);
int AAudioStream_requestPause(AAudioStream *s);
int AAudioStream_requestFlush(AAudioStream *s);
int AAudioStream_requestStop(AAudioStream *s);
int AAudioStream_close(AAudioStream *s);
int AAudioStream_getState(AAudioStream *s);
int AAudioStream_waitForStateChange(AAudioStream *s, int state, int *next, long timeout_ns);
int AAudioStream_write(AAudioStream *s, const void *buf, int frames, long timeout_ns);
int AAudioStream_read(AAudioStream *s, void *buf, int frames, long timeout_ns);
int AAudioStream_getFramesPerBurst(AAudioStream *s);
int AAudioStream_getBufferSizeInFrames(AAudioStream *s);
int AAudioStream_getXRunCount(AAudioStream *s);
int AAudioStream_getSharingMode(AAudioStream *s);
int AAudioStream_getFormat(AAudioStream *s);
int AAudioStream_getSessionId(AAudioStream *s);
long AAudioStream_getFramesWritten(AAudioStream *s);
long AAudioStream_getFramesRead(AAudioStream *s);
int AAudioStream_getTimestamp(AAudioStream *s, int clock, long *frames, long *nanos);
const char *AAudio_convertResultToText(int result);

typedef const struct JNINativeInterface *JNIEnv;
struct JNINativeInterface { void *slot[300]; };
static void *new_string(JNIEnv *env, const char *s) {
    return ((void *(*)(JNIEnv *, const char *))(*env)->slot[167])(env, s);
}

enum {
    OUTPUT = 0, INPUT = 1, I16 = 1, FLOAT = 2, SHARED = 1, EXCLUSIVE = 0, NONE = 10,
    LOW_LATENCY = 12, USAGE_GAME = 14, PRESET_VOICE_COMMUNICATION = 7, ALLOCATE = 0,
    STARTING = 3, STARTED = 4, PAUSED = 6, FLUSHED = 8, STOPPING = 9, STOPPED = 10,
    MONOTONIC = 1, SECOND = 1000000000L,
};

static long now_ns(void) {
    struct timespec ts;
    clock_gettime(MONOTONIC, &ts);
    return ts.tv_sec * SECOND + ts.tv_nsec;
}

static void sleep_ms(long ms) {
    struct timespec ts = {ms / 1000, ms % 1000 * 1000000};
    nanosleep(&ts, 0);
}

static AAudioStreamBuilder *builder(int direction, int rate, int channels, int format, int mode) {
    AAudioStreamBuilder *b = 0;
    AAudio_createStreamBuilder(&b);
    AAudioStreamBuilder_setDirection(b, direction);
    AAudioStreamBuilder_setSampleRate(b, rate);
    AAudioStreamBuilder_setChannelCount(b, channels);
    AAudioStreamBuilder_setFormat(b, format);
    AAudioStreamBuilder_setPerformanceMode(b, mode);
    return b;
}

// ---- data callback output: 0.5 s of stereo float at 48 kHz, low latency ----

#define CB_FRAMES 24000
#define MAX_CALLS 1024
static long cb_total, cb_calls, cb_bad_size, cb_stop_result = 1;
static long cb_at[MAX_CALLS];
// Wake latency: from the backend's read (the timestamp's time) to the first callback after it.
static long cb_last_stamp, cb_wakes, cb_wake_sum, cb_wake_max;

static int render(AAudioStream *s, void *user, void *data, int frames) {
    (void)user;
    long now = now_ns();
    if (cb_calls < MAX_CALLS) cb_at[cb_calls] = now;
    cb_calls++;
    long pos, at;
    if (AAudioStream_getTimestamp(s, MONOTONIC, &pos, &at) == 0 && at != cb_last_stamp) {
        if (cb_last_stamp != 0) {
            long d = now - at;
            cb_wake_sum += d;
            if (d > cb_wake_max) cb_wake_max = d;
            cb_wakes++;
        }
        cb_last_stamp = at;
    }
    if (frames != AAudioStream_getFramesPerBurst(s)) cb_bad_size++;
    float *out = data;
    for (int i = 0; i < frames * 2; i++) out[i] = 0.0f;
    cb_total += frames;
    if (cb_total >= CB_FRAMES) {
        // Stopping from the callback is refused; the result stops the stream.
        cb_stop_result = AAudioStream_requestStop(s);
        return 1;  // AAUDIO_CALLBACK_RESULT_STOP
    }
    return 0;
}

static const char *callback_output(char *out, size_t n) {
    AAudioStreamBuilder *b = builder(OUTPUT, 48000, 2, FLOAT, LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, EXCLUSIVE);
    AAudioStreamBuilder_setUsage(b, USAGE_GAME);
    AAudioStreamBuilder_setDataCallback(b, render, 0);
    AAudioStream *s = 0;
    int r = AAudioStreamBuilder_openStream(b, &s);
    AAudioStreamBuilder_delete(b);
    if (r != 0) {
        snprintf(out, n, "open %d %s", r, AAudio_convertResultToText(r));
        return out;
    }
    int open_state = AAudioStream_getState(s), sharing = AAudioStream_getSharingMode(s);
    long t0 = now_ns();
    r = AAudioStream_requestStart(s);
    int started = 0, stopping = 0, stopped = 0;
    AAudioStream_waitForStateChange(s, STARTING, &started, SECOND);
    sleep_ms(200);
    long p1 = -1, t1 = 0, p2 = -1, t2 = 0;
    AAudioStream_getTimestamp(s, MONOTONIC, &p1, &t1);
    // Output latency, as Oboe computes it: frames written but not yet presented.
    long written = AAudioStream_getFramesWritten(s), now = now_ns();
    long latency_us = ((written - p1) * SECOND / 48000 - (now - t1)) / 1000;
    sleep_ms(100);
    AAudioStream_getTimestamp(s, MONOTONIC, &p2, &t2);
    AAudioStream_waitForStateChange(s, STARTED, &stopping, 2 * SECOND);
    AAudioStream_waitForStateChange(s, STOPPING, &stopped, 2 * SECOND);
    long took_ms = (now_ns() - t0) / 1000000;
    long frames_written = AAudioStream_getFramesWritten(s), frames_read = AAudioStream_getFramesRead(s);
    int burst = AAudioStream_getFramesPerBurst(s), size = AAudioStream_getBufferSizeInFrames(s);
    int xruns = AAudioStream_getXRunCount(s);
    AAudioStream_close(s);

    long calls = cb_calls < MAX_CALLS ? cb_calls : MAX_CALLS, min = SECOND, max = 0;
    for (long i = 1; i < calls; i++) {
        long d = cb_at[i] - cb_at[i - 1];
        if (d < min) min = d;
        if (d > max) max = d;
    }
    __android_log_print(4, "NdkNative",
                        "aaudio timing %ld callbacks of %d frames in %ld ms: interval min %ld us mean %ld us max %ld us; "
                        "wake after read mean %ld us max %ld us (%ld wakes); output latency %ld us; buffer %d; xruns %d",
                        cb_calls, burst, took_ms, min / 1000,
                        calls > 1 ? (cb_at[calls - 1] - cb_at[0]) / (calls - 1) / 1000 : 0, max / 1000,
                        cb_wakes ? cb_wake_sum / cb_wakes / 1000 : 0, cb_wake_max / 1000, cb_wakes, latency_us, size,
                        xruns);
    snprintf(out, n,
             "callback start %d states %d %d %d %d, shared %d, frames %ld read %ld, fixed blocks %d, "
             "timestamps %s, stop in callback %s, %s",
             r, open_state, started, stopping, stopped, sharing == SHARED, frames_written, frames_read,
             cb_bad_size == 0, p2 > p1 && p1 > 0 && t2 > t1 ? "advance" : "stuck",
             AAudio_convertResultToText(cb_stop_result), took_ms >= 400 ? "real time" : "too fast");
    return out;
}

// ---- blocking writes: mono 16-bit 44.1 kHz ----

static short silence[4410];

static const char *write_output(char *out, size_t n) {
    AAudioStreamBuilder *b = builder(OUTPUT, 44100, 1, I16, NONE);
    AAudioStream *s = 0;
    int r = AAudioStreamBuilder_openStream(b, &s);
    AAudioStreamBuilder_delete(b);
    if (r != 0) {
        snprintf(out, n, "open %d", r);
        return out;
    }
    // Priming before start fills the buffer without blocking.
    int primed = AAudioStream_write(s, silence, 4410, 0);
    int size = AAudioStream_getBufferSizeInFrames(s);
    long t0 = now_ns();
    AAudioStream_requestStart(s);
    int wrote = 0;
    for (int i = 0; i < 30; i++) {
        int w = AAudioStream_write(s, silence, 441, SECOND);
        if (w < 0) break;
        wrote += w;
    }
    long took_ms = (now_ns() - t0) / 1000000;
    int paused = AAudioStream_requestPause(s) == 0 ? AAudioStream_getState(s) : -1;
    int flushed = AAudioStream_requestFlush(s) == 0 ? AAudioStream_getState(s) : -1;
    long written = AAudioStream_getFramesWritten(s), read = AAudioStream_getFramesRead(s);
    int stopped = AAudioStream_requestStop(s) == 0 ? AAudioStream_getState(s) : -1;
    AAudioStream_close(s);
    snprintf(out, n, "write primed %d of buffer %d, wrote %d, states %d %d %d, written %ld %s, %s", primed, size,
             wrote, paused, flushed, stopped, written, read == written ? "all read" : "unread",
             took_ms >= 250 ? "real time" : "too fast");
    return out;
}

// ---- blocking reads: mono 16-bit 16 kHz, voice communication ----

static const char *input(char *out, size_t n) {
    AAudioStreamBuilder *b = builder(INPUT, 16000, 1, I16, NONE);
    AAudioStreamBuilder_setInputPreset(b, PRESET_VOICE_COMMUNICATION);
    AAudioStreamBuilder_setSessionId(b, ALLOCATE);
    AAudioStream *s = 0;
    int r = AAudioStreamBuilder_openStream(b, &s);
    AAudioStreamBuilder_delete(b);
    if (r != 0) {
        snprintf(out, n, "open %d", r);
        return out;
    }
    static short buf[160];
    int nonzero = 0, got = 0, session = AAudioStream_getSessionId(s) > 0;
    int pause = AAudioStream_requestPause(s);
    long t0 = now_ns();
    AAudioStream_requestStart(s);
    for (int i = 0; i < 20; i++) {
        for (int k = 0; k < 160; k++) buf[k] = 0x5555;
        int g = AAudioStream_read(s, buf, 160, SECOND);
        if (g < 0) break;
        got += g;
        for (int k = 0; k < g; k++) nonzero |= buf[k] != 0;
    }
    long took_ms = (now_ns() - t0) / 1000000;
    long pos = 0, at = 0;
    int stamp = AAudioStream_getTimestamp(s, MONOTONIC, &pos, &at);
    AAudioStream_requestStop(s);
    int stopped = AAudioStream_getState(s);
    long read = AAudioStream_getFramesRead(s);
    AAudioStream_close(s);
    snprintf(out, n, "record read %d frames %ld, %s, session %d, pause %s, timestamp %d %s, state %d, %s", got, read,
             nonzero ? "sound" : "silence", session, AAudio_convertResultToText(pause), stamp,
             pos >= 3200 ? ">= read" : "short", stopped, took_ms >= 180 ? "real time" : "too fast");
    return out;
}

void *Java_com_example_ndk_MainActivity_aaudio(JNIEnv *env, void *cls) {
    (void)cls;
    static char a[256], b[192], all[480];
    callback_output(a, sizeof a);
    write_output(b, sizeof b);
    snprintf(all, sizeof all, "%s; %s", a, b);
    return new_string(env, all);
}

void *Java_com_example_ndk_MainActivity_aaudioRecord(JNIEnv *env, void *cls) {
    (void)cls;
    static char out[192];
    return new_string(env, input(out, sizeof out));
}
