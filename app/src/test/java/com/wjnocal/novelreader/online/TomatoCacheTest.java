package com.wjnocal.novelreader.online;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class TomatoCacheTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void restoresKnownInlineGlyphsAndKnownPua() throws Exception {
        TomatoCache.Result stats = new TomatoCache.Result();
        String html = "<h1 class=\"chapterTitle\">第一回</h1>"
                + "<p>妆个<img src=\"https://p3-novel.byteimg.com/origin/novel-pic/17545bf43c11185ce69ebb516db74816~tplv-noop.image\"/>虎，"
                + "金<img src=\"https://p3-novel.byteimg.com/origin/novel-pic/aad03521991526745dcdb15505655a0c.png\"/>山，"
                + "<img src=\"https://p3-novel.byteimg.com/origin/novel-pic/f56414e4440d025413aafad8cfd9db90\"/>呀。</p>"
                + "<p>滴\ue82f与菩提萨\ue485</p>";
        String text = TomatoCache.text(html, "第一回", stats);
        assertEquals("妆个𡤫虎，金兜山，〔矢及〕呀。\n\n滴㳠与菩提萨埵", text);
        assertEquals(0, stats.images);
    }

    @Test public void countsUnknownImagesAndRejectsUnknownPua() throws Exception {
        TomatoCache.Result stats = new TomatoCache.Result();
        String html = "<p>前文<img src=\"https://example.com/pic.jpg\" alt=\"插画\"/>后文<img src=\"https://example.com/2.jpg\"/></p>";
        assertEquals("前文〔插画〕后文〔插图〕", TomatoCache.text(html, "第二回", stats));
        assertEquals(2, stats.images);

        assertThrows(IOException.class, () -> TomatoCache.text("<p>未知\ue999字</p>", "第三回", new TomatoCache.Result()));
    }

    @Test public void readsDirCacheAndJournalIntoOrderedChapterFiles() throws Exception {
        File stage = tmp.newFolder("stage");
        File dirCache = new File(stage, "tomato-novel-downloader/dir_cache");
        assertTrue(dirCache.mkdirs());
        String bookId = "7294567301045554191";
        Files.writeString(new File(dirCache, bookId + ".json").toPath(),
                "{\"data\":{\"allItemIds\":[\"7294567301045554192\"],"
                        + "\"chapterListWithVolume\":[[{\"itemId\":\"7294567301045554192\",\"title\":\"第一回\",\"realChapterOrder\":1}]]}}",
                StandardCharsets.UTF_8);
        File bookDir = new File(stage, bookId);
        assertTrue(bookDir.mkdirs());
        Files.writeString(new File(bookDir, "downloaded_chapters.jsonl").toPath(),
                "{\"id\":\"7294567301045554192\",\"title\":\"第一回\",\"content\":\"<p>立在<img src=\\\"https://x/novel-pic/b2c1bee281970ae0c4e7c3bb52d09831\\\"/><img src=\\\"https://x/novel-pic/9e5ac554fd5329acdcc4c1afb1c409b7\\\"/>之上</p>\"}\n",
                StandardCharsets.UTF_8);
        File dest = tmp.newFolder("chapters");
        TomatoCache.Result result = TomatoCache.read(stage, bookId, 1, 0, dest, new OnlineDownloadCancelToken());
        assertEquals(1, result.toc.size());
        assertEquals("第一回\n\n立在𦩅𦪀之上", Files.readString(result.files.get(0).toPath(), StandardCharsets.UTF_8));
    }
}
