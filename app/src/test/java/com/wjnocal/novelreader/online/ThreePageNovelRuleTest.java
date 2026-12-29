package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Protocol;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

/** Synthetic page layouts to exercise the bundled selectors without network access. */
public final class ThreePageNovelRuleTest {
    private static OnlineBookSource bundled(String id) throws Exception {
        JSONArray rules = new JSONArray(Files.readString(Paths.get("src/main/assets/online_sources.json")));
        for (int i = 0; i < rules.length(); i++) {
            JSONObject rule = rules.getJSONObject(i);
            if (id.equals(rule.getString("id"))) return OnlineSourceRepository.parseSource(rule);
        }
        throw new AssertionError(id);
    }

    private static String html(String body, String marker, String links) {
        return "<h1>测试节</h1><article class=font_max>" + body + "<br>" + marker
                + "<script>不应出现</script></article><nav>" + links + "</nav>";
    }

    @Test public void eighthKeepsThreePages() throws Exception {
        verify("d8zw", "下一页");
    }

    @Test public void xbiqugeInfoKeepsThreePages() throws Exception {
        verify("xbiqugeinfo", "继续阅读");
    }

    @Test public void fsshuSupportsCurrentAndLegacyBookLinksAndChapterPagination() throws Exception {
        OnlineBookSource source = bundled("fsshu");
        java.util.regex.Pattern detail = java.util.regex.Pattern.compile(source.book.url);
        for (String id : new String[]{"125_125427", "125/125427"}) {
            java.util.regex.Matcher match = detail.matcher(source.baseUrl + "biquge/" + id + "/");
            assertTrue(match.matches());
            assertEquals(id, match.group(1));
            assertEquals(source.baseUrl + "biquge/" + id + "/index_1.html",
                    String.format(java.util.Locale.ROOT, source.toc.url, match.group(1)));
        }
        assertFalse(detail.matcher(source.baseUrl + "biquge/125_125427/c1223433.html").matches());
        verify("fsshu", "下一页");
    }

    @Test public void missingOrWrongPageNeverReturnsPartialText() throws Exception {
        for (String marker : new String[]{"第(1/3)页", "第 (2/3) 页", "第（1/51）页"}) {
            OnlineBookSource s = bundled("d8zw");
            s.crawl.maxRetries = 0;
            OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain ->
                    new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                            .code(200).message("OK").body(ResponseBody.create(
                                    html("不完整的内容", marker, "<a href='/next.html'>下一章</a>"),
                                    MediaType.get("text/html; charset=utf-8"))).build()).build();
            OnlineBookClient.OnlineChapterRef ref = new OnlineBookClient.OnlineChapterRef();
            ref.url = s.baseUrl + "7/71/99.html";
            ref.title = "目录标题";
            assertThrows(IllegalStateException.class, () -> new OnlineBookClient(new OnlineHttpClient(transport))
                    .downloadChapterContent(s, ref, null));
        }
    }

    private static void verify(String id, String next) throws Exception {
        OnlineBookSource s = bundled(id);
        s.crawl.minIntervalMillis = s.crawl.maxIntervalMillis = s.crawl.maxRetries = 0;
        List<String> requests = new ArrayList<>();
        String base = "/7/71/99";
        String first = base + ".html";
        String second = base + "_2.html";
        String third = base + "_3.html";
        String exit = "<a id=next1 href='/7/71/100.html'>下一章</a>";
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            assertEquals(s.baseUrl, request.url().resolve("/").toString());
            String path = request.url().encodedPath();
            requests.add(path);
            String response;
            if (path.equals(first)) {
                response = html("第一页正文", "第(1/3)页", "<a id=next1 href='" + second + "'>下一章</a>"
                        + "<a href='" + second + "'>下一页</a>");
            } else if (path.equals(second)) {
                response = html("第二页正文", "第 (2/3) 页", "<a href='" + first + "'>上一页</a>"
                        + "<a href='" + third + "'>" + next + "</a>");
            } else if (path.equals(third)) {
                response = html("第三页正文", "第（3/3）页", exit);
            } else throw new AssertionError("unexpected request " + path);
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(ResponseBody.create(response, MediaType.get("text/html; charset=utf-8"))).build();
        }).build();
        OnlineBookClient.OnlineChapterRef ref = new OnlineBookClient.OnlineChapterRef();
        ref.title = "目录标题";
        ref.url = s.baseUrl + first.substring(1);
        String content = new OnlineBookClient(new OnlineHttpClient(transport)).downloadChapterContent(s, ref, null);
        assertEquals(Arrays.asList(first, second, third), requests);
        assertEquals("测试节\n\n第一页正文\n\n第二页正文\n\n第三页正文", content);
    }
}
