package com.wjnocal.novelreader.online;

import org.junit.Test;
import org.json.JSONObject;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MangaDexSourceTest {
    @Test public void buildsCoverUrlFromMangaDexFileName() {
        assertEquals("https://uploads.mangadex.org/covers/abc/cover.jpg",
                MangaDexSource.coverUrl("abc", "cover.jpg"));
        assertEquals("", MangaDexSource.coverUrl("abc", ""));
    }

    @Test public void buildsPageUrlsFromAtHomePageSet() {
        MangaDexSource.PageSet pages = new MangaDexSource.PageSet();
        pages.baseUrl = "https://node.mangadex.network";
        pages.hash = "hash";
        pages.files.add("1.jpg");
        pages.files.add("2.jpg");
        assertEquals(2, pages.urls().size());
        assertTrue(pages.urls().get(0).endsWith("/data/hash/1.jpg"));
    }

    @Test public void acceptsNullChapterFieldsAndMissingScanlationGroup() throws Exception {
        JSONObject attributes = new JSONObject().put("title", JSONObject.NULL)
                .put("volume", JSONObject.NULL).put("chapter", "0");
        JSONObject item = new JSONObject().put("id", "chapter-id").put("attributes", attributes);
        MangaDexSource.Chapter chapter = MangaDexSource.parseChapter(item, "zh");
        assertEquals("第 0 话", chapter.title);
        assertEquals("", chapter.volume);
        assertEquals("", chapter.group);
        attributes.put("chapter", JSONObject.NULL);
        assertEquals("", MangaDexSource.parseChapter(item, "zh").number);
    }
}
