package org.droiduin.test.source;

import android.util.Log;
import eu.kanade.tachiyomi.source.model.FilterList;
import eu.kanade.tachiyomi.source.model.MangasPage;
import eu.kanade.tachiyomi.source.model.Page;
import eu.kanade.tachiyomi.source.model.SChapter;
import eu.kanade.tachiyomi.source.model.SManga;
import eu.kanade.tachiyomi.source.model.SMangaUpdate;
import eu.kanade.tachiyomi.source.online.HttpSource;
import java.util.ArrayList;
import java.util.List;
import kotlin.coroutines.Continuation;

/**
 * A catalogue whose answers come at once (a suspend function may return its result
 * directly), logged for the test; an HttpSource, as Mihon's reader loads pages only from
 * those. Popular lists one manga per cover in {@code droiduin.test.covers} (a
 * comma-separated list of image URLs, set by the test), and no manga without it; the other
 * lists are empty. Every manga has details and one chapter, whose pages are the images in
 * {@code droiduin.test.pages} (comma-separated URLs), fetched by Mihon's HttpSource code.
 */
public class TestSource extends HttpSource {
    private static final String TAG = "DroiduinTestSource";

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
    public String getBaseUrl() {
        return "http://127.0.0.1";
    }

    @Override
    public boolean getSupportsLatest() {
        return false;
    }

    @Override
    public Object getPopularManga(int page, Continuation<? super MangasPage> c) {
        Log.d(TAG, "popular page " + page);
        ArrayList<SManga> mangas = new ArrayList<>();
        for (String cover : list("droiduin.test.covers")) {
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

    @Override
    public Object getMangaUpdate(SManga manga, List<? extends SChapter> chapters,
            boolean fetchDetails, boolean fetchChapters, Continuation<? super SMangaUpdate> c) {
        Log.d(TAG, "manga update details=" + fetchDetails + " chapters=" + fetchChapters);
        if (fetchDetails) {
            manga.setAuthor("Droiduin");
            manga.setDescription("A test manga.");
            manga.setInitialized(true);
        }
        if (!fetchChapters) {
            return new SMangaUpdate(manga, chapters);
        }
        SChapter chapter = SChapter.Companion.create();
        chapter.setUrl("/chapter/1");
        chapter.setName("Chapter 1");
        chapter.setChapter_number(1f);
        chapter.setDate_upload(1700000000000L);
        ArrayList<SChapter> list = new ArrayList<>();
        list.add(chapter);
        return new SMangaUpdate(manga, list);
    }

    @Override
    public Object getPageList(SChapter chapter, Continuation<? super List<? extends Page>> c) {
        ArrayList<Page> pages = new ArrayList<>();
        for (String url : list("droiduin.test.pages")) {
            pages.add(new Page(pages.size(), "", url, null));
        }
        Log.d(TAG, "page list " + pages.size());
        return pages;
    }

    private static String[] list(String property) {
        String value = System.getProperty(property, "");
        return value.isEmpty() ? new String[0] : value.split(",");
    }
}
