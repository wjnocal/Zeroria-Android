package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class MappedChapterOrderTest {
    private static RuleComicSource replay(JSONObject rule, String response) throws Exception {
        return new RuleComicSource("user-order", ComicRule.parse(rule.toString().getBytes(StandardCharsets.UTF_8)),
                (url, hosts, max) -> response.getBytes(StandardCharsets.UTF_8));
    }

    @Test public void newestFirstHtmlProvidesTheNextEpisodeInReadingOrder() throws Exception {
        JSONObject rule = new JSONObject(ComicRule.template()).put("adapter", "htmlV1");
        rule.getJSONObject("search").put("items", "a").put("fields",
                new JSONObject().put("id", "@href").put("title", ""));
        rule.getJSONObject("details").put("fields", new JSONObject().put("title", "h1"));
        rule.getJSONObject("chapters").put("items", "div > a").put("fields",
                new JSONObject().put("id", "@href").put("title", ""));
        rule.getJSONObject("pages").put("items", "img").put("fields", new JSONObject().put("url", "@src"));
        StringBuilder html = new StringBuilder("<div>");
        for (int i = 50; i >= 1; --i) {
            html.append("<a href='/chapter/").append(100 - i).append("/'>第").append(i).append("话</a>");
        }
        List<ComicSource.Chapter> chapters = replay(rule, html.append("</div>").toString()).directory("book");
        assertEquals(50, chapters.size());
        assertEquals("book:99", chapters.get(0).id);
        assertEquals("第2话", chapters.get(1).title);
        assertEquals("book:50", chapters.get(49).id);
    }

    @Test public void explicitNumbersAreComparedNumerically() throws Exception {
        JSONObject rule = new JSONObject(ComicRule.template());
        rule.getJSONObject("chapters").getJSONObject("fields").put("number", "/sequence");
        JSONArray items = new JSONArray();
        for (String n : Arrays.asList("10", "2.5", "2", "01")) {
            items.put(new JSONObject().put("id", n).put("title", "章节").put("sequence", n));
        }
        List<ComicSource.Chapter> chapters = replay(rule,
                new JSONObject().put("chapters", items).toString()).directory("book");
        assertEquals("01", chapters.get(0).number);
        assertEquals("2.5", chapters.get(2).number);
        assertEquals("10", chapters.get(3).number);
    }

    @Test public void ambiguousSequencesAndSpecialsStayInSourceOrder() {
        for (List<String> titles : Arrays.asList(Arrays.asList("第1话", "第2话"),
                Arrays.asList("第3话", "番外", "第1话"), Arrays.asList("第3话", "第1话", "第2话"),
                Arrays.asList("第2卷", "第1话"), Arrays.asList("第2话", "第1话", "第1.0话"))) {
            List<String> copy = new ArrayList<>(titles);
            assertFalse(MappedChapterOrder.normalize(copy, s -> "", s -> "", s -> s));
            assertEquals(titles, copy);
        }
        List<String> volumes = Arrays.asList("2", "1");
        assertFalse(MappedChapterOrder.normalize(volumes, s -> s, s -> s, s -> ""));
        assertEquals(Arrays.asList("2", "1"), volumes);
    }

    @Test public void oldShelfResumesByIdentityWithoutChangingDatabasePositions() throws Exception {
        RuleComicSource source = replay(new JSONObject(ComicRule.template()), "");
        BookEntity book = new BookEntity();
        book.currentChapterIndex = 2;
        book.currentPageIndex = 6;
        List<MangaRemoteChapter> rows = new ArrayList<>();
        for (int i = 3; i >= 1; --i) {
            MangaRemoteChapter row = new MangaRemoteChapter();
            row.chapterIndex = rows.size();
            row.remoteId = "book:" + i;
            row.title = "第 " + i + " 話";
            rows.add(row);
        }
        List<MangaRemoteChapter> shelf = new ArrayList<>(rows);
        assertFalse(MangaShelf.normalizeStored(null, shelf));
        assertFalse(MangaShelf.normalizeStored(ComicRule.builtin("peppercarrot"), shelf));
        assertTrue(MangaShelf.normalizeStored(source.rule, shelf));
        assertEquals("第 3 話", shelf.get(shelf.size() - 1).displayLabel());
        int requested = MangaShelf.readerStart(book, rows, 0, source);
        assertEquals("book:3", rows.get(requested).remoteId);
        assertEquals("book:1", rows.get(book.currentChapterIndex).remoteId);
        assertEquals("book:2", rows.get(book.currentChapterIndex + 1).remoteId);
        assertEquals(6, book.currentPageIndex);
        assertEquals(2, rows.get(0).chapterIndex);
        assertEquals(-1, MangaShelf.readerStart(book, rows, -1, source));
        assertEquals(0, book.currentChapterIndex);
    }
}
