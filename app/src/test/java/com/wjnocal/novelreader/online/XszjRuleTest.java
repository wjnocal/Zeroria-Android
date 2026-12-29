package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

/** Synthetic HTML only. No site, book, network or clock dependencies. */
public final class XszjRuleTest {
    private static OnlineBookSource bundled() throws Exception {
        JSONArray rules = new JSONArray(Files.readString(Paths.get("src/main/assets/online_sources.json")));
        for (int i = 0; i < rules.length(); i++) {
            JSONObject rule = rules.getJSONObject(i);
            if ("xszj".equals(rule.getString("id"))) return OnlineSourceRepository.parseSource(rule);
        }
        throw new AssertionError("missing xszj");
    }

    private static String toc(int index) {
        return "<main id=main><nav><ol><li><a href='/b/9'>导航</a></li></ol></nav><section>"
                + "<nav><select><option value='/b/1/cs/1'>一</option><option value='/b/1/cs/2'>二</option></select></nav>"
                + "<ol><li><a href='/b/1/c/" + index + "'>章节" + index + "</a></li></ol>"
                + "</section></main>";
    }

    private static String chapter(String body, String next, String label) {
        return "<article class=reader><header><h1>测试章</h1></header><div id=booktxt><p>"
                + body + "</p><script>广告脚本</script></div><nav><a href='/b/1/cs/1'>目录</a>"
                + "<a class=btn-primary href='" + next + "'>" + label + "</a></nav></article>";
    }

    @Test public void followsTheDirectoryAndOnlyTheCurrentChapterPages() throws Exception {
        OnlineBookSource source = bundled();
        source.crawl.minIntervalMillis = source.crawl.maxIntervalMillis = source.crawl.maxRetries = 0;
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            assertEquals("xszj.org", request.url().host());
            calls.incrementAndGet();
            String html;
            switch (request.url().toString().substring(source.baseUrl.length())) {
                case "b/1/cs/1": html = toc(1); break;
                case "b/1/cs/2": html = toc(2); break;
                case "b/1/c/1": html = chapter("第一页内容", "/b/1/c/1?page=2", "下一页"); break;
                case "b/1/c/1?page=2": html = chapter("第二页内容", "/b/1/c/1?page=3", "下一页"); break;
                case "b/1/c/1?page=3": html = chapter("第三页内容", "/b/1/c/2", "下一章"); break;
                default: throw new AssertionError(request.url());
            }
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                    .message("OK").body(ResponseBody.create(html, MediaType.get("text/html; charset=utf-8"))).build();
        }).build();
        OnlineBookClient client = new OnlineBookClient(new OnlineHttpClient(http));
        List<OnlineBookClient.OnlineChapterRef> entries = client.parseToc(source, source.baseUrl + "b/1", null, null);
        assertEquals(2, entries.size());
        assertEquals("章节1", entries.get(0).title);
        assertEquals("章节2", entries.get(1).title);
        assertEquals("测试章\n\n第一页内容\n\n第二页内容\n\n第三页内容",
                client.downloadChapterContent(source, entries.get(0), null));
        assertEquals(5, calls.get());
    }
}
