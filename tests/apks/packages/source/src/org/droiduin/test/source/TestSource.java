package org.droiduin.test.source;

import eu.kanade.tachiyomi.source.CatalogueSource;
import eu.kanade.tachiyomi.source.model.FilterList;
import eu.kanade.tachiyomi.source.model.MangasPage;
import eu.kanade.tachiyomi.source.model.SManga;
import android.util.Log;
import java.util.ArrayList;
import kotlin.coroutines.Continuation;

/**
 * A catalogue whose browse lists answer at once (a suspend function may return its result
 * directly), logged for the test. Popular lists one manga per cover in
 * {@code droiduin.test.covers} (a comma-separated list of image URLs, set by the test), and
 * no manga without it; the other lists are empty.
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
        ArrayList<SManga> mangas = new ArrayList<>();
        String covers = System.getProperty("droiduin.test.covers", "");
        for (String cover : covers.isEmpty() ? new String[0] : covers.split(",")) {
            SManga manga = SManga.Companion.create();
            manga.setUrl("/manga/" + mangas.size());
            manga.setTitle("Cover " + cover.substring(cover.lastIndexOf('.') + 1));
            manga.setThumbnail_url(cover);
            mangas.add(manga);
        }
        return new MangasPage(mangas, false);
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
