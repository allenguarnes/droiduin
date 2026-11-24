package droiduin.media;

import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.os.Bundle;
import android.service.media.MediaBrowserService;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The binder a MediaBrowserService returns to MediaBrowser: services run in the app's own
 * process here, so the browser calls the service directly instead of over AOSP's
 * IMediaBrowserService. Calls arrive on the service's main thread.
 */
public abstract class BrowserLink extends android.os.Binder {
    /** The service's root for {@code hints}, or null to refuse the connection. */
    public abstract MediaBrowserService.BrowserRoot connect(String packageName, Bundle hints);

    public abstract MediaSession.Token sessionToken();

    /** Loads {@code parentId}'s children; {@code done} gets null on error. */
    public abstract void loadChildren(String parentId, Bundle options,
            Consumer<List<MediaBrowser.MediaItem>> done);

    /** Loads one item; {@code done} gets null when the service has none. */
    public abstract void loadItem(String mediaId, Consumer<MediaBrowser.MediaItem> done);

    /** Calls {@code listener} with (parentId, options) when the service notifies a change. */
    public abstract void addChildrenChangedListener(BiConsumer<String, Bundle> listener);

    public abstract void removeChildrenChangedListener(BiConsumer<String, Bundle> listener);
}
