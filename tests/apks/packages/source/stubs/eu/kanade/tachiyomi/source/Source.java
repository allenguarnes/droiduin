package eu.kanade.tachiyomi.source;

import eu.kanade.tachiyomi.source.model.Page;
import eu.kanade.tachiyomi.source.model.SChapter;
import eu.kanade.tachiyomi.source.model.SManga;
import eu.kanade.tachiyomi.source.model.SMangaUpdate;
import java.util.List;
import kotlin.coroutines.Continuation;

/** Compile-time stand-in for Mihon's interface (the app provides the real one). */
public interface Source {
    long getId();

    String getName();

    String getLang();

    Object getMangaUpdate(SManga manga, List<? extends SChapter> chapters, boolean fetchDetails,
            boolean fetchChapters, Continuation<? super SMangaUpdate> c);

    Object getPageList(SChapter chapter, Continuation<? super List<? extends Page>> c);
}
