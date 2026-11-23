package org.droiduin.test.source;

import eu.kanade.tachiyomi.source.CatalogueSource;
import eu.kanade.tachiyomi.source.model.FilterList;
import eu.kanade.tachiyomi.source.model.MangasPage;
import android.util.Log;
import java.util.ArrayList;
import kotlin.coroutines.Continuation;

/**
 * A catalogue with no manga: its browse lists answer an empty page at once (a suspend
 * function may return its result directly), logged for the test.
 */
public class TestSource implements CatalogueSource {
    @Override
    public long getId() {
        return 0x44726f6964756e00L;
    }

    @Override
    public String getName() {
        return "Droiduin Test";
    }

    @Override
    public String getLang() {
        return "en";
    }

    @Override
    public boolean getSupportsLatest() {
        return false;
    }

    @Override
    public Object getPopularManga(int page, Continuation<? super MangasPage> c) {
        Log.d("DroiduinTestSource", "popular page " + page);
        return new MangasPage(new ArrayList<>(), false);
    }

    @Override
    public Object getSearchManga(int page, String query, FilterList filters,
            Continuation<? super MangasPage> c) {
        return new MangasPage(new ArrayList<>(), false);
    }

    @Override
    public Object getLatestUpdates(int page, Continuation<? super MangasPage> c) {
        return new MangasPage(new ArrayList<>(), false);
    }
}
