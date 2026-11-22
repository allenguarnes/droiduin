package android.webkit;

/** A load error: one of {@code WebViewClient.ERROR_*} and its description. */
public abstract class WebResourceError {
    WebResourceError() {}

    public abstract CharSequence getDescription();

    public abstract int getErrorCode();
}
