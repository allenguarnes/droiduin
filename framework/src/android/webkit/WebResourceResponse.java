package android.webkit;

import java.io.InputStream;
import java.util.Map;

/** A response an app supplies for a request (from {@code shouldInterceptRequest}). */
public class WebResourceResponse {
    private String mMimeType;
    private String mEncoding;
    /** Unset (0 and null) unless given, as in AOSP: the WebView then picks 200 or 404. */
    private int mStatusCode;
    private String mReasonPhrase;
    private Map<String, String> mResponseHeaders;
    private InputStream mInputStream;

    public WebResourceResponse(String mimeType, String encoding, InputStream data) {
        mMimeType = mimeType;
        mEncoding = encoding;
        mInputStream = data;
    }

    public WebResourceResponse(String mimeType, String encoding, int statusCode,
            String reasonPhrase, Map<String, String> responseHeaders, InputStream data) {
        this(mimeType, encoding, data);
        setStatusCodeAndReasonPhrase(statusCode, reasonPhrase);
        mResponseHeaders = responseHeaders;
    }

    public InputStream getData() {
        return mInputStream;
    }

    public String getEncoding() {
        return mEncoding;
    }

    public String getMimeType() {
        return mMimeType;
    }

    public String getReasonPhrase() {
        return mReasonPhrase;
    }

    public Map<String, String> getResponseHeaders() {
        return mResponseHeaders;
    }

    public int getStatusCode() {
        return mStatusCode;
    }

    public void setData(InputStream data) {
        mInputStream = data;
    }

    public void setEncoding(String encoding) {
        mEncoding = encoding;
    }

    public void setMimeType(String mimeType) {
        mMimeType = mimeType;
    }

    public void setResponseHeaders(Map<String, String> headers) {
        mResponseHeaders = headers;
    }

    public void setStatusCodeAndReasonPhrase(int statusCode, String reasonPhrase) {
        if (statusCode < 100 || statusCode > 599 || (statusCode > 299 && statusCode < 400)) {
            throw new IllegalArgumentException("statusCode can't be in the [300, 399] range.");
        }
        if (reasonPhrase == null || reasonPhrase.trim().isEmpty()) {
            throw new IllegalArgumentException("reasonPhrase can't be empty.");
        }
        mStatusCode = statusCode;
        mReasonPhrase = reasonPhrase;
    }
}
