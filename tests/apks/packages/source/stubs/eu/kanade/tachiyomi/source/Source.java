package eu.kanade.tachiyomi.source;

/** Compile-time stand-in for Mihon's interface (the app provides the real one). */
public interface Source {
    long getId();

    String getName();

    String getLang();
}
