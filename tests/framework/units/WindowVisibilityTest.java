import android.view.View;
import android.view.ViewTreeObserver;
import android.webkit.WebViewFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Calls browsers and Compose apps make at start-up: window visibility listeners on the tree
 * observer (Claude's Compose UI), and the hidden WebView library preload Monochrome-style
 * browsers (Brave) make, which must refuse without throwing.
 */
public class WindowVisibilityTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        Constructor<ViewTreeObserver> make = ViewTreeObserver.class.getDeclaredConstructor();
        make.setAccessible(true);
        ViewTreeObserver observer = make.newInstance();
        Method dispatch = ViewTreeObserver.class.getDeclaredMethod(
                "dispatchOnWindowVisibilityChange", int.class);
        dispatch.setAccessible(true);
        int[] seen = {-1, 0};
        ViewTreeObserver.OnWindowVisibilityChangeListener listener = v -> {
            seen[0] = v;
            seen[1]++;
        };
        observer.addOnWindowVisibilityChangeListener(listener);
        dispatch.invoke(observer, View.GONE);
        check(seen[0] == View.GONE && seen[1] == 1, "listener told the visibility");
        observer.removeOnWindowVisibilityChangeListener(listener);
        dispatch.invoke(observer, View.VISIBLE);
        check(seen[1] == 1, "removed listener not told");

        check(WebViewFactory.loadWebViewNativeLibraryFromPackage("com.brave.browser",
                WindowVisibilityTest.class.getClassLoader())
                == WebViewFactory.LIBLOAD_ADDRESS_SPACE_NOT_RESERVED, "preload refused");
        check(WebViewFactory.getLoadedPackageInfo() == null, "no provider package");
        System.out.println("ok: window visibility and WebView preload");
    }
}
