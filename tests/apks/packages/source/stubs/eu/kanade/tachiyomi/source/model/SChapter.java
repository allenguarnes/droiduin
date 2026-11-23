package eu.kanade.tachiyomi.source.model;

/** Compile-time stand-in for Mihon's interface (the app provides the real one). */
public interface SChapter {
    Companion Companion = new Companion();

    void setUrl(String url);

    void setName(String name);

    void setChapter_number(float number);

    void setDate_upload(long millis);

    final class Companion {
        public SChapter create() {
            return null;
        }
    }
}
