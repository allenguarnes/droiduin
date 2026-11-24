package android.webkit;

/**
 * Records WebView traces. Chromium's tracing is not wired to the {@code droiduin-webview}
 * helper, so nothing is ever tracing: {@link #start} throws and {@link #stop} returns false,
 * its answer when no trace runs.
 */
public abstract class TracingController {
    @Deprecated public TracingController() {
    }
    public static android.webkit.TracingController getInstance() {
        return Holder.INSTANCE;
    }
    public abstract boolean isTracing();
    public abstract void start(android.webkit.TracingConfig p0);
    public abstract boolean stop(java.io.OutputStream p0, java.util.concurrent.Executor p1);

    private static final class Holder {
        @SuppressWarnings("deprecation")
        static final TracingController INSTANCE = new TracingController() {
            @Override
            public boolean isTracing() {
                return false;
            }

            @Override
            public void start(TracingConfig config) {
                if (config == null) {
                    throw new IllegalArgumentException("tracingConfig cannot be null");
                }
                throw new droiduin.NotImplemented(
                        "android.webkit.TracingController#start(android.webkit.TracingConfig)");
            }

            @Override
            public boolean stop(java.io.OutputStream out, java.util.concurrent.Executor executor) {
                return false;
            }
        };
    }
}
