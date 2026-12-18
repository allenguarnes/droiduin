package android.webkit;

import android.content.pm.PackageInfo;

/**
 * The platform's hidden WebView loader, for the Chromium code that calls it directly:
 * Monochrome-style browsers (Brave, older Chrome) preload their native library through
 * {@code WebViewLibraryPreloader}, which asks this class to load it into the address space
 * the zygote reserved for WebView, sharing RELRO. There is no zygote reservation here
 * (WebViews run in the CEF helper, see {@link WebViewHost}), so the load is refused with
 * {@link #LIBLOAD_ADDRESS_SPACE_NOT_RESERVED}, as on a device whose reservation failed;
 * Chromium records the code and loads the library itself.
 *
 * <p>Spec reference: AOSP {@code frameworks/base/core/java/android/webkit/WebViewFactory.java}
 * @ android-15.0.0_r36 (the {@code LIBLOAD_*} codes and the two calls apps make).
 */
public final class WebViewFactory {
    public static final int LIBLOAD_SUCCESS = 0;
    public static final int LIBLOAD_WRONG_PACKAGE_NAME = 1;
    public static final int LIBLOAD_ADDRESS_SPACE_NOT_RESERVED = 2;
    public static final int LIBLOAD_FAILED_WAITING_FOR_RELRO = 3;
    public static final int LIBLOAD_FAILED_LISTING_WEBVIEW_PACKAGES = 4;
    public static final int LIBLOAD_FAILED_TO_OPEN_RELRO_FILE = 5;
    public static final int LIBLOAD_FAILED_TO_LOAD_LIBRARY = 6;
    public static final int LIBLOAD_FAILED_JNI_CALL = 7;
    public static final int LIBLOAD_FAILED_TO_FIND_NAMESPACE = 8;

    private WebViewFactory() {}

    /** Loads nothing: no address space is reserved for WebView (see the class comment). */
    public static int loadWebViewNativeLibraryFromPackage(String packageName,
            ClassLoader clazzLoader) {
        return LIBLOAD_ADDRESS_SPACE_NOT_RESERVED;
    }

    /** The WebView provider package the process loaded: none, the provider is CEF's helper. */
    public static PackageInfo getLoadedPackageInfo() {
        return null;
    }
}
