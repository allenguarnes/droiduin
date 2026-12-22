import android.net.http.HttpEngine;

/** {@link HttpEngine#getVersionString()} returns a parseable 0-major version without throwing. */
public class HttpEngineTest {
    public static void main(String[] args) {
        String v = HttpEngine.getVersionString();
        if (!"0.0.0.0".equals(v)) {
            throw new AssertionError("expected 0.0.0.0, got " + v);
        }
    }
}
