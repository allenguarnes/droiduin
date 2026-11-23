package eu.kanade.tachiyomi.source.online;

import eu.kanade.tachiyomi.source.CatalogueSource;

/**
 * Compile-time stand-in for Mihon's class (the app provides the real one). Mihon's reader
 * loads pages only from sources of this class.
 */
public abstract class HttpSource implements CatalogueSource {
    public abstract String getBaseUrl();
}
