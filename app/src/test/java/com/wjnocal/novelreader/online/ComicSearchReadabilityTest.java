package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.data.MangaRemoteChapter;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class ComicSearchReadabilityTest {
    @Test public void dexUsesRawRowCountAndReportedTotalForPagination() throws Exception {
        JSONObject root = new JSONObject().put("offset",10).put("total",17).put("limit",20)
                .put("data",new JSONArray().put(JSONObject.NULL).put(new JSONObject())
                        .put(new JSONObject().put("id","id").put("attributes",new JSONObject())));
        ComicSource.SearchPage result = MangaDexSource.parseSearchPage(root,10);
        assertEquals(1,result.items.size());
        assertEquals("13",result.next);
        root.put("offset",14);
        assertEquals("",MangaDexSource.parseSearchPage(root,14).next);
        root.remove("total");
        assertEquals("",MangaDexSource.parseSearchPage(root,14).next);
        root.put("limit",3);
        assertEquals("17",MangaDexSource.parseSearchPage(root,14).next);
        root.remove("limit");
        assertEquals("",MangaDexSource.parseSearchPage(root,14).next);
    }

    @Test(expected=IOException.class) public void dexRejectsRepeatedOffset() throws Exception {
        MangaDexSource.parseSearchPage(new JSONObject().put("offset",0).put("data",new JSONArray()),20);
    }

    @Test(expected=IOException.class) public void dexRejectsPrematureEmptyPage() throws Exception {
        MangaDexSource.parseSearchPage(new JSONObject().put("total",6).put("data",new JSONArray()),1);
    }

    @Test public void translatedMetadataDoesNotProveReadableChineseChapters() {
        ComicSource.Chapter en = new ComicSource.Chapter();
        en.language = "en";
        ComicSource.Chapter zh = new ComicSource.Chapter();
        zh.language = "zh_Hant";
        zh.unavailable = true;
        assertTrue(ChapterCatalog.readable(Arrays.asList(zh,en)));
        assertFalse(ChapterCatalog.hasChinese(Arrays.asList(zh,en)));
        zh.unavailable = false;
        assertTrue(ChapterCatalog.hasChinese(Arrays.asList(zh,en)));
        assertTrue(ChapterCatalog.chinese("ZH-hans"));
        assertTrue(ChapterCatalog.chinese("zh-tw"));
        assertFalse(ChapterCatalog.chinese("zh-ro"));
        assertFalse(ChapterCatalog.chinese(null));
    }

    @Test public void verifiedImagesAreIsolatedByWorkAndSourceAndInvalidatedOnUpdate() {
        ChapterCatalog.verifiedImage("user-a","m1");
        ChapterCatalog.verifiedImage("user-b","m1");
        assertTrue(ChapterCatalog.hasVerifiedImage("user-a","m1"));
        assertFalse(ChapterCatalog.hasVerifiedImage("user-a","m2"));
        ChapterCatalog.clearProof("user-a");
        assertFalse(ChapterCatalog.hasVerifiedImage("user-a","m1"));
        assertTrue(ChapterCatalog.hasVerifiedImage("user-b","m1"));
        ChapterCatalog.clearProof("user-b");
    }

    @Test public void shelfRejectsReplacingAnExistingReadableTranslationWithAnUnavailableOne() {
        MangaRemoteChapter old = new MangaRemoteChapter();
        old.remoteId = "episode";
        ComicSource.Chapter fresh = new ComicSource.Chapter();
        fresh.id = old.remoteId;
        assertFalse(MangaShelf.losesChapters(Collections.singletonList(old),Collections.singletonList(fresh)));
        fresh.unavailable = true;
        assertTrue(MangaShelf.losesChapters(Collections.singletonList(old),Collections.singletonList(fresh)));
        fresh.unavailable = false;
        fresh.id = "unrelated";
        assertTrue(MangaShelf.losesChapters(Collections.singletonList(old),Collections.singletonList(fresh)));
        old.unavailable = true;
        assertFalse(MangaShelf.losesChapters(Collections.singletonList(old),Collections.singletonList(fresh)));
    }

    @Test public void reasonsAreSanitizedAndTransientNetworkFailuresDoNotDisableSources() {
        assertEquals("访问受限",ComicHealth.reason(new IOException("HTTP 403 /?token=private")));
        assertEquals("连接超时",ComicHealth.reason(new SocketTimeoutException("private")));
        assertEquals("域名指向非公网地址",ComicHealth.reason(new ComicPublicHttp.RestrictedAddress()));
        assertEquals("域名解析失败",ComicHealth.reason(new UnknownHostException("private")));
        assertEquals("需要重新登录",ComicHealth.reason(new IOException("HTTP 401 private")));
        assertFalse(ComicHealth.reason(new IOException("private")).contains("private"));
        for (int status : new int[]{401,403,404,408,429,504}) {
            assertFalse(ComicHealth.counts(ComicHealth.reason(new IOException("HTTP "+status))));
        }
        assertTrue(ComicHealth.counts(ComicHealth.reason(new IOException("HTTP 503"))));
        assertTrue(ComicHealth.counts(ComicHealth.reason(new IOException("字段缺失"))));
    }
}
