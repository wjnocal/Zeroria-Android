package com.wjnocal.novelreader.online;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

public class XbiqugeChapterGuardTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String NOTICE = "章节正在手打中，稍后请刷 新页面。";
    private static final String PANEL = "<div class=info_dv1><h2 class=chapter-title>样章</h2>"
            + "<div class=read_btn>目录</div><p>" + NOTICE + "</p></div>";

    private static OnlineBookSource source() {
        OnlineBookSource s = new OnlineBookSource();
        s.id = "xbiqugecc";
        s.baseUrl = "https://xbiquge.cc/";
        s.chapter.title = "h2.chapter-title";
        s.chapter.content = "div.info_dv1@java:writelnBase64";
        s.crawl.minIntervalMillis = s.crawl.maxIntervalMillis = 0;
        s.crawl.maxRetries = 2;
        return s;
    }

    private static OnlineBookClient client(AtomicInteger requests, String response) {
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(ResponseBody.create(response, MediaType.get("text/html; charset=utf-8"))).build();
        }).build();
        return new OnlineBookClient(new OnlineHttpClient(transport));
    }

    private static OnlineBookClient.OnlineChapterRef ref() {
        OnlineBookClient.OnlineChapterRef ref = new OnlineBookClient.OnlineChapterRef();
        ref.title = "样章";
        ref.url = "https://xbiquge.cc/book/1/2.html";
        return ref;
    }

    @Test public void placeholderIsNeverRetriedPublishedOrCached() throws Exception {
        OnlineBookSource s = source();
        OnlineBookClient.OnlineChapterRef chapter = ref();
        AtomicInteger requests = new AtomicInteger();
        OnlineBookClient client = client(requests, PANEL);
        OnlineChapterCache cache = new OnlineChapterCache(temporary.newFolder());
        File dir = temporary.newFolder();
        XbiqugeChapterGuard.Pending error = assertThrows(XbiqugeChapterGuard.Pending.class,
                () -> client.downloadChapterContents(s, Collections.singletonList(chapter), dir, cache, null, null,
                        0, index -> fail("placeholder published")));
        assertEquals(XbiqugeChapterGuard.MESSAGE, error.getMessage());
        assertEquals(SourceAvailability.Check.UNKNOWN, SourceAvailability.failure(error));
        assertEquals(1, requests.get());
        assertNull(cache.read(OnlineChapterCache.key(s, chapter.url, chapter.title)));
        assertFalse(new File(dir, "0000.txt").exists());
    }

    @Test public void staleNoticeIsReplacedOnlyWhenRealContentArrives() throws Exception {
        OnlineBookSource s = source();
        OnlineBookClient.OnlineChapterRef chapter = ref();
        OnlineChapterCache cache = new OnlineChapterCache(temporary.newFolder());
        String key = OnlineChapterCache.key(s, chapter.url, chapter.title);
        cache.write(key, "样章\n\n" + NOTICE);
        String encoded = Base64.getEncoder().encodeToString("<p>他按下刷新页面的按钮。</p>".getBytes(StandardCharsets.UTF_8));
        String page = PANEL.replace("</p>", "</p><script>document.writeln('" + encoded + "');</script>");
        AtomicInteger requests = new AtomicInteger();
        OnlineBookClient client = client(requests, page);
        File file = client.downloadChapterContents(s, Collections.singletonList(chapter), temporary.newFolder(),
                cache, null, null).get(0);
        assertEquals(1, requests.get());
        assertEquals("样章\n\n他按下刷新页面的按钮。", Files.readString(file.toPath()));
        assertEquals(Files.readString(file.toPath()), cache.read(key));
    }

    @Test public void webReaderUsesNoticeInTheChapterPanelOnlyForThisSource() throws Exception {
        OnlineBookSource s = source();
        JSONObject result = new JSONObject().put("chapterPanel", NOTICE).put("content", "站点导航与推荐");
        assertEquals(XbiqugeChapterGuard.MESSAGE, OnlinePageExtractor.chapterNotice(s, result));
        assertTrue(OnlinePageExtractor.buildScript(s).contains("result.chapterPanel"));
        assertTrue(OnlinePageExtractor.chapterNotice(s, new JSONObject().put("content", "他点了刷新页面。")).isEmpty());
        assertTrue(XbiqugeChapterGuard.pending(s, "正在手打中，请稍等片刻"));
        s.id = "other";
        assertTrue(OnlinePageExtractor.chapterNotice(s, result).isEmpty());
        assertFalse(OnlinePageExtractor.buildScript(s).contains("result.chapterPanel"));
        assertFalse(XbiqugeChapterGuard.pending(null, NOTICE));
    }
}
