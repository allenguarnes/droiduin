import android.graphics.HardwareRenderer;
import android.net.http.HttpResponseCache;
import android.service.voice.VoiceInteractionService;

import java.io.File;
import java.net.ResponseCache;
import java.net.URI;
import java.util.Map;

/**
 * Queries apps make at start-up that must answer, not throw: the installed HTTP response
 * cache (MSAL in Edge), whether an app is the active voice assistant (Claude), and a
 * HardwareRenderer frame with no surface yet (Claude's warm-up).
 */
public class StartupQueriesTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        check(HttpResponseCache.getInstalled() == null, "no cache installed at start");
        HttpResponseCache cache = HttpResponseCache.install(new File("target/unittest/http"), 1 << 20);
        check(HttpResponseCache.getInstalled() == cache, "install makes it the installed one");
        check(ResponseCache.getDefault() == cache, "install sets the default ResponseCache");
        check(HttpResponseCache.install(new File("target/unittest/http"), 1 << 20) == cache,
                "same size installs nothing new");
        check(cache.get(URI.create("https://example.com/"), "GET", Map.of()) == null, "always misses");
        check(cache.getRequestCount() == 1 && cache.getNetworkCount() == 1
                && cache.getHitCount() == 0 && cache.size() == 0 && cache.maxSize() == 1 << 20,
                "counts");
        cache.close();
        check(HttpResponseCache.getInstalled() == null && ResponseCache.getDefault() == null,
                "close uninstalls");

        check(!VoiceInteractionService.isActiveService(null,
                new android.content.ComponentName("com.example", "com.example.Voice")),
                "no app is the active assistant");

        HardwareRenderer renderer = new HardwareRenderer();
        renderer.setOpaque(false);
        check(!renderer.isOpaque(), "opacity");
        check(renderer.createRenderRequest().syncAndDraw()
                == HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND, "no surface yet");
        renderer.stop();
        check(renderer.createRenderRequest().syncAndDraw()
                == HardwareRenderer.SYNC_CONTEXT_IS_STOPPED, "stopped");
        renderer.destroy();
        System.out.println("ok: startup queries");
    }
}
