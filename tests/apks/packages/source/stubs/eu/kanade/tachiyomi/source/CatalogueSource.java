package eu.kanade.tachiyomi.source;

import eu.kanade.tachiyomi.source.model.FilterList;
import eu.kanade.tachiyomi.source.model.MangasPage;
import kotlin.coroutines.Continuation;

/** Compile-time stand-in for Mihon's interface (the app provides the real one). */
public interface CatalogueSource extends Source {
    boolean getSupportsLatest();

    Object getPopularManga(int page, Continuation<? super MangasPage> c);

    Object getSearchManga(int page, String query, FilterList filters,
            Continuation<? super MangasPage> c);

    Object getLatestUpdates(int page, Continuation<? super MangasPage> c);
}
