package android.text.method;

/**
 * Shows every character of a password as a dot (U+2022). The result is a live view of the
 * source: its length, spans (selection, composing text) and later edits are the source's.
 * Android can briefly show the last typed character ({@code Settings.System.TEXT_SHOW_PASSWORD});
 * that setting is off here, so the watcher and focus callbacks have nothing to do.
 */
public class PasswordTransformationMethod implements android.text.TextWatcher, android.text.method.TransformationMethod {
    private static final char DOT = '•';
    private static PasswordTransformationMethod sInstance;

    public PasswordTransformationMethod() {
    }
    public void afterTextChanged(android.text.Editable p0) {
    }
    public void beforeTextChanged(CharSequence p0, int p1, int p2, int p3) {
    }
    public static synchronized android.text.method.PasswordTransformationMethod getInstance() {
        if (sInstance == null) {
            sInstance = new PasswordTransformationMethod();
        }
        return sInstance;
    }
    public CharSequence getTransformation(CharSequence p0, android.view.View p1) {
        return new Dots(p0);
    }
    public void onFocusChanged(android.view.View p0, CharSequence p1, boolean p2, int p3, android.graphics.Rect p4) {
    }
    public void onTextChanged(CharSequence p0, int p1, int p2, int p3) {
    }

    /** The source with each character a dot; spans pass through to the source. */
    private static final class Dots implements CharSequence, android.text.GetChars,
            android.text.Spanned {
        private final CharSequence mSource;

        Dots(CharSequence source) {
            mSource = source;
        }

        @Override
        public int length() {
            return mSource.length();
        }

        @Override
        public char charAt(int index) {
            mSource.charAt(index); // the source's bounds check
            return DOT;
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            char[] buf = new char[end - start];
            getChars(start, end, buf, 0);
            return new String(buf);
        }

        @Override
        public String toString() {
            return subSequence(0, length()).toString();
        }

        @Override
        public void getChars(int start, int end, char[] dest, int destoff) {
            if (start < 0 || end > length() || start > end) {
                throw new IndexOutOfBoundsException(start + ", " + end + " of " + length());
            }
            java.util.Arrays.fill(dest, destoff, destoff + end - start, DOT);
        }

        @Override
        public <T> T[] getSpans(int start, int end, Class<T> type) {
            if (mSource instanceof android.text.Spanned s) {
                return s.getSpans(start, end, type);
            }
            @SuppressWarnings("unchecked")
            T[] none = (T[]) java.lang.reflect.Array.newInstance(type, 0);
            return none;
        }

        @Override
        public int getSpanStart(Object tag) {
            return mSource instanceof android.text.Spanned s ? s.getSpanStart(tag) : -1;
        }

        @Override
        public int getSpanEnd(Object tag) {
            return mSource instanceof android.text.Spanned s ? s.getSpanEnd(tag) : -1;
        }

        @Override
        public int getSpanFlags(Object tag) {
            return mSource instanceof android.text.Spanned s ? s.getSpanFlags(tag) : 0;
        }

        @Override
        public int nextSpanTransition(int start, int limit, Class type) {
            return mSource instanceof android.text.Spanned s
                    ? s.nextSpanTransition(start, limit, type) : limit;
        }
    }
}
