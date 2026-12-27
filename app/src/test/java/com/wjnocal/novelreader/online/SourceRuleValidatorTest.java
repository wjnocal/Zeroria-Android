package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

import static org.junit.Assert.*;

public class SourceRuleValidatorTest {
    private static JSONArray bundled() throws Exception {
        return new JSONArray(Files.readString(Paths.get("src/main/assets/online_sources.json")));
    }

    private static JSONObject rule(String id) throws Exception {
        JSONArray array = bundled();
        for (int i = 0; i < array.length(); i++) {
            JSONObject rule = array.getJSONObject(i);
            if (id.equals(rule.getString("id"))) return rule;
        }
        throw new AssertionError(id);
    }

    private static void reject(JSONObject rule) {
        assertThrows(IOException.class, () -> SourceRuleValidator.validate(rule, rule.optString("id")));
    }

    private static void reject(String section, String key, Object value) throws Exception {
        JSONObject rule = rule("d8zw");
        rule.getJSONObject(section).put(key, value);
        reject(rule);
    }

    @Test public void registeredSearchProvidersDoNotChangeTheReadingOrigin() throws Exception {
        for (String id : new String[]{"tianxibook", "xiaoshuohu"}) {
            OnlineBookSource source = OnlineSourceRepository.parseSource(rule(id));
            assertEquals("https://www.sososhu.com/", SourceRuleValidator.requestOrigin(source, true));
            assertEquals(source.baseUrl, SourceRuleValidator.requestOrigin(source, false));
            source.search.url += "&other=1";
            assertEquals(source.baseUrl, SourceRuleValidator.requestOrigin(source, true));
        }
        OnlineBookSource ordinary = OnlineSourceRepository.parseSource(rule("d8zw"));
        ordinary.search.url = rule("tianxibook").getJSONObject("search").getString("url");
        assertEquals(ordinary.baseUrl, SourceRuleValidator.requestOrigin(ordinary, true));
    }

    @Test public void installedRuleFollowsOnlyItsOwnOrigin() throws Exception {
        try (MockWebServer host = new MockWebServer(); MockWebServer outside = new MockWebServer()) {
            host.start();
            outside.start();
            OnlineBookSource source = OnlineSourceRepository.parseSource(rule("d8zw"));
            source.downloadedRule = true;
            source.baseUrl = host.url("/").toString();
            source.crawl.maxRetries = 0;
            source.crawl.minIntervalMillis = source.crawl.maxIntervalMillis = 0;
            host.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "/two"));
            host.enqueue(new MockResponse().setBody("<title>ok</title>"));
            host.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", outside.url("/")));
            outside.enqueue(new MockResponse().setBody("offsite"));
            OnlineHttpClient http = new OnlineHttpClient();
            assertEquals("ok", http.get(source.baseUrl,source,null).title());
            assertThrows(IOException.class, () -> http.get(source.baseUrl,source,null));
            assertThrows(IOException.class, () -> http.get(outside.url("/").toString(),source,null));
            assertEquals(0, outside.getRequestCount());
            assertEquals(3, host.getRequestCount());
        }
    }

    @Test public void currentRuleSetAndOrdinaryNewSourceAreCompatible() throws Exception {
        JSONArray array = bundled();
        assertEquals(32, array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject rule = array.getJSONObject(i);
            SourceRuleValidator.validate(rule, rule.getString("id"));
        }
        JSONObject added = new JSONObject().put("id", "new_source_42").put("name", "新增书源")
                .put("baseUrl", "https://www.example.org/")
                .put("search", new JSONObject().put("url", "https://example.org/search?q=%s")
                        .put("bookName", "h2 > a").put("result", ".card"))
                .put("toc", new JSONObject().put("item", "#chapters a"))
                .put("chapter", new JSONObject().put("content", "article"));
        SourceRuleValidator.validate(added, "new_source_42");
    }

    @Test public void exactNamesTypesAndBounds() throws Exception {
        assertThrows(IOException.class, () -> SourceRuleValidator.validate(rule("d8zw"), "other"));
        reject(rule("d8zw").put("unknown", true));
        reject(rule("d8zw").put("id", "../d8zw"));
        reject(rule("d8zw").put("name", " "));
        reject(rule("d8zw").put("name", "站点\u202e测试"));
        reject(rule("d8zw").put("enabled", "true"));
        reject(rule("d8zw").put("book", new JSONArray()));
        reject(rule("d8zw").put("chapter", JSONObject.NULL));
        reject("chapter", "content", new JSONArray());
        reject("chapter", "timeoutMillis", 120001);
        reject("search", "timeoutMillis", -1);
        reject("search", "result", " ");
        reject("crawl", "concurrency", 0);
        reject("crawl", "concurrency", 6);
        reject("crawl", "concurrency", 2.5);
        reject("crawl", "maxRetries", 6);
        reject("crawl", "maxRetries", "2");
        reject("crawl", "minIntervalMillis", 1201);
        reject("crawl", "maxIntervalMillis", Long.MAX_VALUE);
    }

    @Test public void networkTargetsAndCredentialsStayConstrained() throws Exception {
        for (String base : new String[]{"file:///tmp/", "https://127.0.0.1/", "https://[::1]/",
                "https://localhost/", "https://printer.local/", "https://www.foo.lan/",
                "https://user:password@site.com/", "https://x.example.org:8080/",
                "https://site.com/path/", "https://site.com/?q=1", "https://site.com/#foo",
                "http://unlisted.org/", "https://fanqienovel.com/"}) {
            JSONObject r = rule("ttkan").put("baseUrl", base).put("book", new JSONObject());
            reject(r);
        }
        reject(rule("xbiqugu").put("id", "another"));
        reject("search", "url", "https://www.d8zw.com.evil.org/?q=%s");
        reject("search", "url", "https://www.d8zw.com@outside.org/?q=%s");
        reject("search", "url", "https://www.d8zw.com:443/?q=%s");
        reject("search", "url", "https://www.d8zw.com/?q=static");
        reject("search", "url", "https://site.com/?q=%s");
        reject("search", "url", "javascript:alert('%s')");
        reject("search", "method", "delete");
        reject("search", "cookies", "session=123");
        reject("search", "data", new JSONObject().put("key", 1));
        reject("book", "url", "https://unknown.org/book/([0-9]+)");
        reject("toc", "url", "https://www.d8zw.com/%s/%n");
        reject("toc", "url", "https://evil.org/%s/");
        reject("toc", "baseUri", "http://www.d8zw.com/book/%s/");
        JSONObject sea = rule("shuhaige");
        sea.getJSONObject("search").put("cookies", "waf_sc=''; HMACCOUNT=''; session=123");
        reject(sea);
    }

    @Test public void malformedSelectorsAndUnsupportedOperationsAreRejected() throws Exception {
        reject("toc", "item", "a[");
        reject("chapter", "filterTxt", "(");
        reject("chapter", "title", "//div[");
        reject("chapter", "nextPageInJs", "alert(document.cookie)");
        reject("chapter", "content", "#main@java:writelnBase64@java:writelnBase64");
        reject("chapter", "content", "@java:writelnBase64");
        reject("chapter", "content", "div@java:java.lang.System.exit(0)");
        reject("chapter", "content", "main@js:doSomething()");
        reject("book", "url", "https://www.d8zw.com/(");
        reject("search", "url", "@js:quanben5-search");
        reject("search", "result", "//*[1]");
        reject("search", "bookName", "a@js:r=1");
    }

    @Test public void hotUpdateCannotReuseAnEarlierSearchWithTheSameId() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            OnlineBookSource source = new OnlineBookSource();
            source.id = "sample";
            source.baseUrl = server.url("/").toString();
            source.search.url = server.url("/search?q=%s").toString();
            source.search.result = ".old";
            source.search.bookName = "a";
            source.crawl.minIntervalMillis = source.crawl.maxIntervalMillis = 0;
            source.crawl.maxRetries = 0;
            server.enqueue(new MockResponse().setBody("<div class=old><a href='/1'>原书名</a></div>"));
            server.enqueue(new MockResponse().setBody("<div class=new><a href='/2'>新书名</a></div>"));
            OnlineBookClient client = new OnlineBookClient(new OnlineHttpClient());
            List<OnlineBookSource> sources = Collections.singletonList(source);
            String query = UUID.randomUUID().toString();
            assertEquals("原书名", client.searchSources(query, sources, null, null).get(0).bookName);
            source.search.result = ".new";
            source.ruleVersion = 2;
            assertEquals("新书名", client.searchSources(query, sources, null, null).get(0).bookName);
            assertEquals("新书名", client.searchSources(query, sources, null, null).get(0).bookName);
            assertEquals(2, server.getRequestCount());
        }
    }
}
