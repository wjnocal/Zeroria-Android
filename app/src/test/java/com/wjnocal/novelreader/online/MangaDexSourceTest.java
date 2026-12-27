package com.wjnocal.novelreader.online;

import org.junit.Test;
import org.json.JSONArray;
import org.json.JSONObject;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MangaDexSourceTest {
    private static ComicSource.Manga parse(JSONObject attributes) throws Exception {
        return MangaDexSource.parseManga(new JSONObject().put("id", "test").put("attributes", attributes));
    }

    @Test public void prefersChineseAliasesAndSelectsSummaryIndependently() throws Exception {
        JSONObject attributes = new JSONObject()
                .put("title", new JSONObject().put("ja-ro", "Example"))
                .put("altTitles", new JSONArray()
                        .put(new JSONObject().put("zh-hk", "繁體別名"))
                        .put(new JSONObject().put("zh", " 简体别名 "))
                        .put(new JSONObject().put("zh", "第二个别名")))
                .put("description", new JSONObject().put("en", "Summary").put("zh-hk", "繁體\n  簡介"));
        ComicSource.Manga manga = parse(attributes);
        assertEquals("简体别名", manga.title);
        assertEquals("繁體 簡介", manga.description);
    }

    @Test public void prefersMainTitleOnTieAndSkipsBlankOrNullTranslations() throws Exception {
        JSONObject attributes = new JSONObject()
                .put("title", new JSONObject().put("zh-TW", "繁體標題").put("zh", JSONObject.NULL))
                .put("altTitles", new JSONArray().put(JSONObject.NULL)
                        .put(new JSONObject().put("zh-cn", "  ").put("zh-hk", "繁體別名")))
                .put("description", new JSONObject().put("en", "Summary").put("zh-hant", "繁體簡介")
                        .put("zh-Hans", "简体简介"));
        ComicSource.Manga manga = parse(attributes);
        assertEquals("繁體標題", manga.title);
        assertEquals("简体简介", manga.description);
    }

    @Test public void preservesOriginalWithoutChineseAndHandlesMissingMetadata() throws Exception {
        JSONObject attributes = new JSONObject()
                .put("title", new JSONObject().put("ja-ro", "Original"))
                .put("altTitles", new JSONArray().put(new JSONObject().put("en", "Alias").put("zh-ro", "Pinyin")))
                .put("description", new JSONObject().put("zh", " ").put("en", "Summary"));
        ComicSource.Manga manga = parse(attributes);
        assertEquals("Original", manga.title);
        assertEquals("Summary", manga.description);
        assertEquals("未命名漫画", parse(new JSONObject()).title);
        assertEquals("", parse(new JSONObject()).description);
    }

    @Test public void acceptsTraditionalAliasWhenMainTitleIsEnglish() throws Exception {
        JSONObject attributes = new JSONObject()
                .put("title", new JSONObject().put("en", "Example"))
                .put("altTitles", new JSONArray().put(new JSONObject().put("zh-hk", "繁體別名")));
        assertEquals("繁體別名", parse(attributes).title);
    }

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
