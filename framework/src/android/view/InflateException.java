package android.view;

/** Thrown when an inflater cannot build a view hierarchy from XML. */
public class InflateException extends java.lang.RuntimeException {
    public InflateException() {
        super();
    }

    public InflateException(String message, Throwable throwable) {
        super(message, throwable);
    }

    public InflateException(String message) {
        super(message);
    }

    public InflateException(Throwable throwable) {
        super(throwable);
    }
}
