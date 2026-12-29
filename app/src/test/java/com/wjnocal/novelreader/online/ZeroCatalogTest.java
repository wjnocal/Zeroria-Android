package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

/** Exercise the bundled 零点小说 rule with local detail and catalog responses only. */
public final class ZeroCatalogTest {
    private static final String ERROR = "<div class='error'>网络错误，请刷新页面</div>";
    private static final String PATH = "/txt_1/42/";
    private final List<String> requests = new ArrayList<>();
    private OnlineBookSource source;
    private OnlineBookClient client;
    private String bookUrl, catalogUrl;
    private String detail = detail(link(PATH + "99.html", "最近一章"));
    private String catalog = ERROR;
    private int catalogStatus = 200;

    @Before public void setup() throws Exception {
        JSONArray rules = new JSONArray(Files.readString(Paths.get("src/main/assets/online_sources.json")));
        for (int i = 0; i < rules.length(); i++) {
            JSONObject rule = rules.getJSONObject(i);
            if ("zeroxs".equals(rule.getString("id"))) {
                source = OnlineSourceRepository.parseSource(rule);
                break;
            }
        }
        assertNotNull(source);
        source.crawl.minIntervalMillis = source.crawl.maxIntervalMillis = source.crawl.maxRetries = 0;
        bookUrl = source.baseUrl + "txt_1/42.html";
        catalogUrl = source.baseUrl + "la_1/42.html";
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            String url = chain.request().url().toString();
            requests.add(url);
            boolean isDetail = bookUrl.equals(url);
            if (!isDetail && !catalogUrl.equals(url)) throw new AssertionError("Unexpected URL " + url);
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(isDetail ? 200 : catalogStatus).message("Fixture")
                    .body(ResponseBody.create(isDetail ? detail : catalog, MediaType.get("text/html; charset=utf-8")))
                    .build();
        }).build();
        client = new OnlineBookClient(new OnlineHttpClient(transport));
    }

    private static String link(String href, String title) {
        return "<li><a href='" + href + "'>" + title + "</a></li>";
    }

    private static String detail(String items) {
        return "<title>测试小说</title><div class='catalog panel'><ul>" + items + "</ul></div>";
    }

    private OnlineBookClient.Preview preview() throws Exception {
        return client.previewBook(source, null, bookUrl, null);
    }

    private List<OnlineBookClient.OnlineChapterRef> downloadCatalog() throws Exception {
        return client.parseToc(source, bookUrl, Jsoup.parse(detail, bookUrl), null);
    }

    @Test public void completeCatalogWinsOverRecentLinksAndDownloadsAllChapters() throws Exception {
        StringBuilder items = new StringBuilder();
        for (int i = 1; i <= 8; i++) items.append(link(PATH + i + ".html", "第" + i + "章"));
        catalog = "<div class='catalog'><div><ul>" + items + "</ul></div></div>";
        OnlineBookClient.Preview p = preview();
        assertFalse(p.recentOnly);
        assertEquals("测试小说", p.title);
        assertEquals(8, p.total);
        assertEquals(6, p.chapters.size());
        assertEquals("第1章", p.chapters.get(0));
        assertEquals("第6章", p.chapters.get(5));
        List<OnlineBookClient.OnlineChapterRef> all = downloadCatalog();
        assertEquals(8, all.size());
        assertEquals(source.baseUrl + "txt_1/42/8.html", all.get(7).url);
        assertEquals(Arrays.asList(bookUrl, catalogUrl, catalogUrl), requests);
    }

    @Test public void siteErrorOnlyPreviewsDistinctSameBookSameOriginLinks() throws Exception {
        String absolute = source.baseUrl + "txt_1/42/";
        detail = detail(link(PATH + "10.html", "第十章")
                + link(absolute + "10.html", "重复")
                + link("/txt_1/420/11.html", "其他书")
                + link("https://other.invalid" + PATH + "12.html", "其他站")
                + link(source.baseUrl.replace("https:", "http:") + "txt_1/42/13.html", "协议变更")
                + link(PATH + "14.html?ref=other", "附带查询")
                + link(PATH + "15_2.html", "章节分页")
                + link(PATH + "16.html", "  ")
                + link(absolute + "9.html", "第九章"))
                + "<ul>" + link(PATH + "17.html", "推荐位") + "</ul>";
        OnlineBookClient.Preview p = preview();
        assertTrue(p.recentOnly);
        assertEquals(2, p.total);
        assertEquals(Arrays.asList("第十章", "第九章"), p.chapters);
        assertEquals(Arrays.asList(absolute + "10.html", absolute + "9.html"), p.chapterUrls);
        assertEquals(Arrays.asList(bookUrl, catalogUrl), requests);
    }

    @Test public void recentPreviewKeepsUpToThirtyInPageOrder() throws Exception {
        StringBuilder items = new StringBuilder();
        for (int i = 35; i > 0; i--) items.append(link(PATH + i + ".html", "第" + i + "章"));
        detail = detail(items.toString());
        OnlineBookClient.Preview p = preview();
        assertTrue(p.recentOnly);
        assertEquals(30, p.total);
        assertEquals(30, p.chapterUrls.size());
        assertEquals("第35章", p.chapters.get(0));
        assertEquals("第6章", p.chapters.get(29));
    }

    @Test public void noUsableRecentChapterPreservesCatalogError() {
        detail = detail(link("/txt_1/43/1.html", "其他书"));
        IOException error = assertThrows(IOException.class, this::preview);
        assertTrue(error.getMessage().contains("完整目录"));
    }

    @Test public void downloadRefusesRecentChaptersEvenWhenPreviewWorks() throws Exception {
        assertTrue(preview().recentOnly);
        IOException error = assertThrows(IOException.class, this::downloadCatalog);
        assertTrue(error.getMessage().contains("完整目录"));
        assertEquals(Arrays.asList(bookUrl, catalogUrl, catalogUrl), requests);
    }

    @Test public void otherFailuresAreNotTreatedAsRecentOnly() {
        catalog = "<div class='error'>作品已下架</div>";
        assertThrows(IllegalStateException.class, this::preview);
        catalog = ERROR;
        catalogStatus = 403;
        assertEquals(403, assertThrows(OnlineHttpClient.HttpFailure.class, this::preview).status);
    }
}
