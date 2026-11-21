package android.util;

/** Base class for runtime exceptions thrown by the Android framework. */
public class AndroidRuntimeException extends RuntimeException {
    public AndroidRuntimeException() {
        super();
    }

    public AndroidRuntimeException(String name) {
        super(name);
    }

    public AndroidRuntimeException(String name, Throwable cause) {
        super(name, cause);
    }

    public AndroidRuntimeException(Exception cause) {
        super(cause);
    }
}
