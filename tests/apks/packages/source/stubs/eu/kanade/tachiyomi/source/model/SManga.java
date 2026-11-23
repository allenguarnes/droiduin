package eu.kanade.tachiyomi.source.model;

/** Compile-time stand-in for Mihon's interface (the app provides the real one). */
public interface SManga {
    Companion Companion = new Companion();

    void setUrl(String url);

    void setTitle(String title);

    void setThumbnail_url(String url);

    void setAuthor(String author);

    void setDescription(String description);

    void setInitialized(boolean initialized);

    final class Companion {
        public SManga create() {
            return null;
        }
    }
}
