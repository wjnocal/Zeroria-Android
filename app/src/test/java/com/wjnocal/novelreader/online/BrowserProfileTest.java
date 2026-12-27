package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import static org.junit.Assert.*;

public class BrowserProfileTest {
    private static JSONObject vectors() throws Exception {
        // Exact fixture shared with Zeroria-Sources/tests/browser-profile.json.
        return new JSONObject(Files.readString(Paths.get("src/test/resources/browser-profile.json")));
    }

    @Test public void crossPlatformProfileVectors() throws Exception {
        JSONObject vectors = vectors();
        JSONArray cases = vectors.getJSONArray("cases");
        assertEquals(19, cases.length());
        for (int i = 0; i < cases.length(); i++) {
            JSONObject test = cases.getJSONObject(i);
            JSONObject rule = new JSONObject(vectors.getJSONObject("baseRule").toString());
            JSONObject fields = test.getJSONObject("fields");
            for (Iterator<String> keys = fields.keys(); keys.hasNext();) {
                String key = keys.next();
                rule.put(key, fields.get(key));
            }
            String id = rule.getString("id");
            int api = test.getInt("api");
            String expected = test.getString("expect");
            if ("reject".equals(expected)) {
                assertThrows(test.toString(), IOException.class,
                        () -> SourceRuleValidator.validate(rule, id, api));
            } else {
                SourceRuleValidator.validate(rule, id, api);
                OnlineBookSource source = OnlineSourceRepository.parseSource(rule);
                assertEquals(test.toString(), expected, source.browserProfile);
                assertEquals(test.toString(), "desktop".equals(expected), source.desktopBrowser());
            }
        }
    }

    private static OnlineBookSource site(MockWebServer server, boolean desktop) throws Exception {
        JSONObject rule = vectors().getJSONObject("baseRule");
        if (desktop) rule.put("browserProfile", "desktop");
        SourceRuleValidator.validate(rule, "sample", desktop ? 2 : 1);
        OnlineBookSource source = OnlineSourceRepository.parseSource(rule);
        // Only the transport fixture points at loopback. Production rule checks stay intact.
        source.baseUrl = server.url("/").toString();
        source.downloadedRule = true;
        source.crawl.maxRetries = 0;
        source.crawl.minIntervalMillis = source.crawl.maxIntervalMillis = 0;
        return source;
    }

    private static MockResponse html(String content) {
        return new MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(content);
    }

    private static RecordedRequest request(MockWebServer server, String path, boolean desktop)
            throws InterruptedException {
        RecordedRequest request = server.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(path, request.getPath());
        String agent = request.getHeader("User-Agent");
        assertNotNull(agent);
        if (desktop) assertEquals(OnlineBookSource.DESKTOP_AGENT, agent);
        else assertTrue(agent.contains("Mobile"));
        return request;
    }

    @Test public void profileAppliesToAllRequestsAndDoesNotLeakToOtherSources() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            OnlineHttpClient http = new OnlineHttpClient();
            for (boolean desktop : new boolean[]{true, false}) {
                OnlineBookSource source = site(server, desktop);
                source.id = desktop ? "desktop_sample" : "mobile_sample";
                source.search.cookies = "fixture=search";
                for (int i = 0; i < 5; i++) server.enqueue(html("<title>ok</title>"));
                http.search(source.baseUrl + "search", source, new FormBody.Builder().add("q", "sample").build(), null);
                assertEquals("fixture=search", request(server, "/search", desktop).getHeader("Cookie"));
                http.preview(source.baseUrl + "book", source, null);
                assertNull(request(server, "/book", desktop).getHeader("Cookie"));
                for (String path : new String[]{"toc", "chapter?page=2"}) {
                    http.get(source.baseUrl + path, source, null);
                    assertNull(request(server, "/" + path, desktop).getHeader("Cookie"));
                }
                source.baseUrl += "book?q=private#position";
                assertEquals(200, OnlineHttpClient.homepage(source, new OnlineDownloadCancelToken()));
                RecordedRequest home = request(server, "/", desktop);
                assertEquals("GET", home.getMethod());
                assertNull(home.getHeader("Cookie"));
                assertNull(home.getHeader("Authorization"));
                assertNull(home.getHeader("Referer"));
            }
        }
    }

    @Test public void verificationIsNotAnOutageAndDoesNotRetryOrFollowCaptcha() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            OnlineBookSource source = site(server, true);
            source.crawl.maxRetries = 2;
            OnlineHttpClient http = new OnlineHttpClient();
            server.enqueue(new MockResponse().setResponseCode(307).setHeader("Location", "/WAF/VERIFY/CAPTCHA"));
            server.enqueue(html("challenge").setResponseCode(403).setHeader("cf-mitigated", "challenge"));
            server.enqueue(html("<title>Just a moment...</title><script>window._cf_chl_opt={}</script>"));
            server.enqueue(html("<title>Cloudflare</title><article>正常正文</article>"));
            assertThrows(SourceAvailability.Verification.class, () -> OnlineHttpClient.homepage(source, null));
            assertEquals(1, server.getRequestCount());
            SourceAvailability.Verification blocked = assertThrows(SourceAvailability.Verification.class,
                    () -> http.search(source.baseUrl + "search", source, null, null));
            assertEquals(SourceAvailability.Check.VERIFICATION, SourceAvailability.failure(blocked));
            assertThrows(SourceAvailability.Verification.class, () -> http.get(source.baseUrl + "book", source, null));
            assertEquals("正常正文", http.get(source.baseUrl + "chapter", source, null).select("article").text());
            assertEquals(4, server.getRequestCount());
        }
    }

    @Test public void httpErrorsKeepTheirOwnCodesWithoutChallengeMarkers() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start();
            OnlineBookSource source = site(server, false);
            OnlineHttpClient http = new OnlineHttpClient();
            for (int status : new int[]{401, 403, 429}) {
                server.enqueue(html("denied").setResponseCode(status));
                server.enqueue(html("denied").setResponseCode(status).setHeader("Retry-After", "0"));
                assertEquals(status, OnlineHttpClient.homepage(source, null));
                OnlineHttpClient.HttpFailure error = assertThrows(OnlineHttpClient.HttpFailure.class,
                        () -> http.search(source.baseUrl + "search", source, null, null));
                assertEquals(status, error.status);
                assertEquals(status == 429 ? SourceAvailability.Check.RATE_LIMITED : SourceAvailability.Check.RESTRICTED,
                        SourceAvailability.failure(error));
            }
            assertEquals(6, server.getRequestCount());
        }
    }
}
