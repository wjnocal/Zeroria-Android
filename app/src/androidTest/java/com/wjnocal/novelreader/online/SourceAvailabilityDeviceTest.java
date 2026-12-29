package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.ConnectException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Real search and retry paths. Only the QA application may run these synthetic sources. */
@RunWith(AndroidJUnit4.class)
public final class SourceAvailabilityDeviceTest {
    private static final String QA = "com.wjnocal.novelreader.davqa.guidecheck.preview";
    private final Map<String, Site> sites = new ConcurrentHashMap<>();
    private final Set<String> preferences = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private Context qa, app;
    private OnlineBookClient client;

    private static final class Site {
        final OnlineBookSource source = new OnlineBookSource();
        final AtomicInteger attempts = new AtomicInteger();
        volatile int status = 200;
        volatile boolean empty, challenge;
        volatile OnlineDownloadCancelToken cancelOnRequest;

        Site(String id, int version) {
            source.id = id;
            source.ruleVersion = version;
            source.name = "测试书源 " + id;
            source.baseUrl = "https://" + id + ".invalid/";
            source.search.url = source.baseUrl + "search?q=%s";
            source.search.result = ".book";
            source.search.bookName = "a";
            source.crawl.minIntervalMillis = 0;
            source.crawl.maxIntervalMillis = 0;
            source.crawl.maxRetries = 0;
        }

        Response respond(Request request) throws IOException {
            attempts.incrementAndGet();
            assertEquals("/search", request.url().encodedPath());
            if (cancelOnRequest != null) {
                cancelOnRequest.cancel();
                throw new IOException("Canceled by the test");
            }
            if (status == -1) throw new IOException("unexpected end of stream", new java.io.EOFException());
            if (status == 0) throw new ConnectException("Synthetic connection failure");
            String html = empty ? "<p>没有匹配的作品</p>" : "<div class=book><a href='/book'>测试小说</a></div>";
            if (challenge) html = "<html><title>Just a moment...</title><body>Checking</body></html>";
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(status).message("fixture").header("Retry-After", "0")
                    .body(ResponseBody.create(html, MediaType.get("text/html; charset=utf-8"))).build();
        }
    }

    @Before public void setUp() {
        qa = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(QA.equals(qa.getPackageName()));
        String prefix = "availability-test-" + UUID.randomUUID() + "-";
        app = new ContextWrapper(qa) {
            @Override public Context getApplicationContext() { return this; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                preferences.add(prefix + name);
                return qa.getSharedPreferences(prefix + name, Context.MODE_PRIVATE);
            }
        };
        OkHttpClient transport = new OkHttpClient.Builder()
                .dns(host -> { throw new AssertionError("No DNS in this test"); })
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    Site site = sites.get(request.url().host());
                    if (site == null) throw new AssertionError("Unexpected test source");
                    return site.respond(request);
                }).build();
        client = new OnlineBookClient(app, new OnlineHttpClient(transport));
    }

    @After public void tearDown() {
        if (app != null) for (String name : preferences) qa.deleteSharedPreferences(name);
    }

    private Site site() {
        Site site = new Site("qa" + UUID.randomUUID().toString().replace("-", ""), 1);
        sites.put(site.source.id + ".invalid", site);
        return site;
    }

    private SourceAvailability.Status status(Site site) {
        return SourceAvailability.status(app, site.source);
    }

    private List<OnlineBookResult> search(Site site, String keyword) throws Exception {
        return client.searchSources(keyword, Collections.singletonList(site.source), null, null);
    }

    private void failSearch(Site site, String keyword) {
        site.status = 0;
        assertThrows(IOException.class, () -> search(site, keyword));
    }

    @Test public void prematureHttpCloseCountsButLocalTruncationDoesNot() throws Exception {
        Site site = site();
        site.source.crawl.maxRetries = 0;
        site.status = -1;
        for (int i = 0; i < 3; i++) {
            String query = "断开" + i;
            assertThrows(IOException.class, () -> search(site, query));
            assertEquals(i + 1, status(site).failures);
        }
        assertTrue(status(site).unavailable());
        assertEquals(SourceAvailability.Check.UNKNOWN, SourceAvailability.failure(new java.io.EOFException()));
        site.status = 200;
        search(site, "恢复");
        assertTrue(status(site).available());
    }

    @Test public void retryExhaustionCountsOneFailureAndOnlyThirdOperationMarksUnavailable() throws Exception {
        Site site = site();
        assertEquals(0, status(site).failures);
        assertFalse(status(site).unavailable());
        site.source.crawl.maxRetries = 2;
        failSearch(site, "第一次");
        assertEquals(3, site.attempts.get());
        assertEquals(1, status(site).failures);
        assertFalse(status(site).unavailable());
        assertTrue(status(site).lastChecked > 0);
        site.source.crawl.maxRetries = 0;
        failSearch(site, "第二次");
        assertEquals(2, status(site).failures);
        assertFalse(status(site).unavailable());
        failSearch(site, "第三次");
        assertEquals(5, site.attempts.get());
        assertEquals(3, status(site).failures);
        assertTrue(status(site).unavailable());
        assertFalse(status(site).available());
    }

    @Test public void dailyRecheckIsVersionScopedAndRetiresOnRealResponse() throws Exception {
        Site site = site();
        long nextDay = System.currentTimeMillis() + SourceAvailability.RECHECK_INTERVAL * 2;
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, nextDay));
        failSearch(site, "第一");
        failSearch(site, "第二");
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, nextDay));
        failSearch(site, "第三");
        long checked = status(site).lastChecked;
        long due = checked + SourceAvailability.RECHECK_INTERVAL;
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, due - 1));
        // Display state expires before the recheck is due. The separate pending flag survives.
        assertEquals(0, status(site).at(due).lastChecked);
        OnlineBookSource changed = new Site(site.source.id, 2).source;
        assertFalse(SourceAvailability.reserveRecheck(app, changed, due));
        site.source.enabled = false;
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, due));
        site.source.enabled = true;
        assertTrue(SourceAvailability.reserveRecheck(app, site.source, due));
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, due + 1));
        site.status = 200;
        assertEquals(1, search(site, "恢复").size());
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, due + SourceAvailability.RECHECK_INTERVAL));
        for (int i = 1; i <= 3; i++) failSearch(site, "故障" + i);
        site.status = 403;
        assertThrows(IOException.class, () -> search(site, "拒绝访问"));
        assertFalse(SourceAvailability.reserveRecheck(app, site.source, nextDay));
    }

    @Test public void challengeDenialAndThrottlingReportDifferentSearchReasons() throws Exception {
        Site site = site();
        Site healthy = site();
        List<OnlineBookSource> sources = Arrays.asList(site.source, healthy.source);
        java.util.List<SourceAvailability.Check> issues = new java.util.ArrayList<>();
        OnlineSearchProgress listener = new OnlineSearchProgress() {
            @Override public void onUnavailable(OnlineBookSource source) { fail("Restriction counted as outage"); }
            @Override public void onRestricted(OnlineBookSource source, SourceAvailability.Check problem) {
                assertSame(site.source, source);
                issues.add(problem);
            }
            @Override public void onSourceComplete(List<OnlineBookResult> results, int completed, int total) {}
        };
        for (int code : new int[]{200, 403, 429}) {
            site.challenge = code == 200;
            site.status = code;
            assertEquals(1, client.searchSources("同一个词", sources, listener, null).size());
            assertEquals(0, status(site).failures);
            assertFalse(status(site).available());
            assertFalse(status(site).unavailable());
            assertEquals(issues.get(issues.size() - 1), status(site).result);
        }
        assertEquals(Arrays.asList(SourceAvailability.Check.VERIFICATION, SourceAvailability.Check.RESTRICTED,
                SourceAvailability.Check.RATE_LIMITED), issues);
        site.status = 200;
        assertEquals(2, client.searchSources("同一个词", sources, listener, null).size());
        assertEquals(3, issues.size());
        assertTrue(status(site).available());
    }

    @Test public void cachedResultsDoNotRecoverButFreshEmptySuccessDoes() throws Exception {
        Site site = site();
        assertEquals(1, search(site, "可缓存").size());
        assertTrue(status(site).available());
        for (int i = 0; i < 3; i++) failSearch(site, "连接失败" + i);
        SourceAvailability.Status failed = status(site);
        assertTrue(failed.unavailable());
        int calls = site.attempts.get();
        assertEquals(1, search(site, "可缓存").size());
        assertEquals(calls, site.attempts.get());
        assertTrue(status(site).unavailable());
        assertEquals(failed.lastChecked, status(site).lastChecked);
        site.status = 200;
        site.empty = true;
        assertTrue(search(site, "无匹配结果").isEmpty());
        assertEquals(calls + 1, site.attempts.get());
        assertEquals(0, status(site).failures);
        assertTrue(status(site).available());
        assertFalse(status(site).unavailable());
    }

    @Test public void httpRejectionsAndCancellationDoNotCountAsConnectionFailures() throws Exception {
        Site site = site();
        for (int code : new int[]{401, 403, 404, 429}) {
            site.status = code;
            IOException error = assertThrows(IOException.class, () -> search(site, "状态" + code));
            assertEquals("HTTP " + code, 0, status(site).failures);
            if (code != 404) {
                assertTrue(error.getMessage().contains(code == 429 ? "限流" : "拒绝访问"));
                assertFalse(error.getMessage().contains(".invalid"));
            }
        }
        failSearch(site, "连接失败");
        SourceAvailability.Status before = status(site);
        assertEquals(1, before.failures);
        OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        site.cancelOnRequest = token;
        assertThrows(CancellationException.class, () -> client.searchSources("取消请求",
                Collections.singletonList(site.source), null, token));
        assertTrue(token.isCancelled());
        assertEquals(before.failures, status(site).failures);
        assertEquals(before.lastChecked, status(site).lastChecked);
        assertThrows(CancellationException.class, () -> client.searchSource(site.source, "已取消", token));
        assertEquals(6, site.attempts.get());
        assertEquals(1, status(site).failures);
    }

    @Test public void partialFailureRemainsRetryableWithoutPenalizingHealthySource() throws Exception {
        Site healthy = site(), failing = site();
        failing.status = 0;
        List<OnlineBookSource> sources = Arrays.asList(healthy.source, failing.source);
        AtomicInteger alerts = new AtomicInteger();
        OnlineSearchProgress listener = new OnlineSearchProgress() {
            @Override public void onUnavailable(OnlineBookSource source) {
                assertSame(failing.source, source);
                alerts.incrementAndGet();
            }
            @Override public void onSourceComplete(List<OnlineBookResult> results, int completed, int total) {}
        };
        for (int i = 1; i <= 3; i++) {
            List<OnlineBookResult> found = client.searchSources("多源", sources, listener, null);
            assertEquals(i == 3 ? 1 : 0, alerts.get());
            assertEquals(1, found.size());
            assertEquals(healthy.source.id, found.get(0).sourceId);
            assertTrue(status(healthy).available());
            assertEquals(0, status(healthy).failures);
            assertEquals(i, status(failing).failures);
        }
        assertTrue(status(failing).unavailable());
        failing.status = 200;
        assertEquals(2, client.searchSources("多源", sources, listener, null).size());
        assertEquals(1, alerts.get());
        assertEquals(4, failing.attempts.get());
        assertEquals(0, status(failing).failures);
        assertTrue(status(failing).available());
    }

    @Test public void newRuleDoesNotInheritOldFailuresOrCachedResults() throws Exception {
        Site previous = site();
        assertEquals(1, search(previous, "相同关键词").size());
        for (int i = 0; i < 3; i++) failSearch(previous, "旧规则" + i);
        assertTrue(status(previous).unavailable());
        Site next = new Site(previous.source.id, previous.source.ruleVersion + 1);
        sites.put(next.source.id + ".invalid", next);
        assertEquals(0, status(next).failures);
        assertFalse(status(next).unavailable());
        next.empty = true;
        assertTrue(search(next, "相同关键词").isEmpty());
        assertEquals(1, next.attempts.get());
        assertTrue(status(next).available());
    }
}
