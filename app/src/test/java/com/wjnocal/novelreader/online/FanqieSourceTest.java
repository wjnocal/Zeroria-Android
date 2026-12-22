package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.online.OnlineBookClient.OnlineBookInfo;
import com.wjnocal.novelreader.online.OnlineBookClient.OnlineChapterRef;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

public class FanqieSourceTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static OnlineBookSource source() throws Exception {
        JSONArray rules = new JSONArray(Files.readString(new File("src/main/assets/online_sources.json").toPath()));
        for (int i = 0; i < rules.length(); i++) {
            OnlineBookSource source = OnlineSourceRepository.parseSource(rules.getJSONObject(i));
            if (FanqieSource.is(source)) return source;
        }
        throw new AssertionError("Missing bundled rule");
    }

    @Test public void publicDomainLive() throws Exception {
        Assume.assumeTrue("1".equals(System.getenv("NR_FANQIE_DOWNLOAD_LIVE")));
        OnlineBookSource source = source();
        OnlineHttpClient http = new OnlineHttpClient();
        OnlineBookClient client = new OnlineBookClient(http);
        OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        List<OnlineBookResult> hits = FanqieSource.search(http, source, "三字经", token);
        assertTrue(hits.stream().anyMatch(r -> r.bookName.contains("三字经")));
        System.out.println("Search results: " + hits.size());
        for (String id : new String[]{"7481254683625917464", "7096330419775212580", "7294567301045554191"}) {
            String url = FanqieSource.canonical(id);
            Document detail = client.previewDetail(source, url, token);
            FanqieSource.Catalog catalog = FanqieSource.catalog(http, source, url, detail, token);
            List<OnlineChapterRef> toc = catalog.chapters;
            OnlineBookInfo info = new OnlineBookInfo();
            info.title = client.detailTitle(source, detail);
            info.author = client.detailAuthor(source, detail);
            assertFalse(info.title.isEmpty());
            assertFalse(info.author.isEmpty());
            System.out.printf("%s: %d public, %d locked, %d front%n",
                    info.title, toc.size(), catalog.locked, catalog.frontMatter);
            File dir = tmp.newFolder(id);
            OnlineChapterCache cache = new OnlineChapterCache(tmp.newFolder());
            List<File> files = client.downloadChapterContents(source, toc, dir, cache, null, token);
            verifyExports(client, source, url, info, toc, files);
            if (id.equals("7481254683625917464")) {
                String text = Files.readString(files.get(0).toPath());
                assertTrue(text.contains("人之初，性本善"));
                assertTrue(text.contains("戒之哉"));
            }
        }
    }

    private void verifyExports(OnlineBookClient client, OnlineBookSource source, String url, OnlineBookInfo info,
                               List<OnlineChapterRef> toc, List<File> files) throws Exception {
        File txt = tmp.newFile(), epub = tmp.newFile();
        client.writeTxt(txt, info, source, url, toc, files, null);
        client.writeEpub(epub, info, toc, files, null);
        String exported = Files.readString(txt.toPath());
        assertTrue(exported.contains("url=" + url));
        int cursor = 0;
        try (ZipFile zip = new ZipFile(epub)) {
            assertEquals(toc.size(), zip.stream().filter(e -> e.getName().startsWith("OEBPS/chapters/")).count());
            for (int i = 0; i < toc.size(); i++) {
                String chapter = Files.readString(files.get(i).toPath());
                assertTrue(chapter.startsWith(toc.get(i).title + "\n\n"));
                int at = exported.indexOf(chapter, cursor);
                assertTrue(at >= cursor);
                cursor = at + chapter.length();
                String body = chapter.substring(toc.get(i).title.length()).replaceAll("\\s", "");
                assertFalse(body.isEmpty());
                assertFalse(body.matches(".*[\ue000-\uf8ff\ufffd].*"));
                String xhtml = new String(zip.getInputStream(zip.getEntry("OEBPS/chapters/chapter" + i +
                        ".xhtml")).readAllBytes(), StandardCharsets.UTF_8);
                assertEquals(body, Jsoup.parse(xhtml).select("p").text().replaceAll("\\s", ""));
            }
        }
        System.out.printf("Verified TXT %d bytes, EPUB %d bytes, %d chapters%n",txt.length(),epub.length(),toc.size());
    }

    private static final String BOOK = "7481254683625917464";
    private static final String FIRST = "7481254716454734873";

    private JSONObject entry(int index) throws Exception {
        return new JSONObject().put("itemId", Long.toString(Long.parseLong(FIRST) + index))
                .put("title", "章节" + index).put("needPay", 0).put("isChapterLock", false);
    }

    private JSONObject directory(JSONObject... entries) throws Exception {
        JSONArray ids = new JSONArray();
        JSONArray volume = new JSONArray();
        for (JSONObject item : entries) {
            ids.put(item.getString("itemId"));
            volume.put(item);
        }
        return new JSONObject().put("allItemIds", ids).put("chapterListWithVolume", new JSONArray().put(volume));
    }

    private static String script(JSONObject item) throws Exception {
        return "<script>window.__INITIAL_STATE__=" + new JSONObject().put("reader",
                new JSONObject().put("chapterData", item)) + ";</script>";
    }

    @Test public void linksCatalogAndAccess() throws Exception {
        assertEquals(FanqieSource.PAGE + BOOK,
                FanqieSource.canonical("https://www.fanqienovel.com/page/" + BOOK + "?share=1"));
        assertNull(FanqieSource.fromLink("https://fanqienovel.com.evil.org/page/" + BOOK));
        assertNull(FanqieSource.fromLink("https://fanqienovel.com/reader/" + FIRST));
        assertNull(FanqieSource.fromLink("https://fanqienovel.com/page/" + BOOK + "/other"));
        JSONObject dir = directory(entry(0).put("title","封面"), entry(1),
                entry(2).put("needPay",1), entry(3).put("isChapterLock",true), entry(4));
        FanqieSource.Catalog catalog = FanqieSource.parseCatalog(BOOK, dir);
        assertEquals(1, catalog.frontMatter);
        assertEquals(2, catalog.locked);
        assertEquals(2, catalog.chapters.size());
        assertEquals("章节4",catalog.chapters.get(1).title);
        dir.getJSONArray("allItemIds").put("1234567890123456789");
        assertThrows(IOException.class, () -> FanqieSource.parseCatalog(BOOK, dir));
        assertThrows(IOException.class, () -> FanqieSource.parseCatalog(BOOK, directory(entry(0),entry(0))));
        assertThrows(IOException.class, () -> FanqieSource.parseCatalog(BOOK,
                directory(entry(0),entry(2).put("realChapterOrder","3"))));
        assertThrows(IOException.class, () -> FanqieSource.parseCatalog(BOOK, directory(entry(0).put("needPay",1))));
    }

    @Test public void decodeAndRejectBadBodies() throws Exception {
        OnlineChapterRef ref = FanqieSource.parseCatalog(BOOK,directory(entry(0))).chapters.get(0);
        JSONObject chapter = entry(0).put("bookId",BOOK).put("content","<p>\ue4c2\ue53c初，性本善。</p><p>滴\ue82f</p>");
        assertEquals("章节0\n\n人之初，性本善。\n\n滴㳠", FanqieSource.chapter(Jsoup.parse(script(chapter)),ref));
        for (String key : new String[]{"isPreview","isTrial","isChapterLock","needPay","bookId","itemId","chapterWordNumber"}) {
            JSONObject broken = new JSONObject(chapter.toString()).put(key,key.startsWith("is") ? true : 1000);
            assertThrows(IOException.class, () -> FanqieSource.chapter(Jsoup.parse(script(broken)),ref));
        }
        for (String value : new String[]{"<img src=x>", "", "\ufffd", "\uf000"}) {
            chapter.put("content", value);
            assertThrows(IOException.class, () -> FanqieSource.chapter(Jsoup.parse(script(chapter)),ref));
        }
    }

    @Test public void cancelledDownloadResumesAndReusesValidatedFiles() throws Exception {
        OnlineBookSource source = source();
        source.crawl.concurrency = 1;
        source.crawl.minIntervalMillis = source.crawl.maxIntervalMillis = 0;
        List<OnlineChapterRef> toc = FanqieSource.parseCatalog(BOOK,directory(entry(0),entry(1),entry(2))).chapters;
        AtomicInteger fetched = new AtomicInteger();
        okhttp3.OkHttpClient transport = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            int index = fetched.getAndIncrement();
            assertEquals(toc.get(index).url,chain.request().url().toString());
            try {
                String page = script(entry(index).put("bookId",BOOK).put("content","<p>正文" + index + "</p>"));
                return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("ok").body(okhttp3.ResponseBody.create(page,okhttp3.MediaType.get("text/html"))).build();
            } catch (Exception bad) { throw new IOException(bad); }
        }).build();
        OnlineBookClient client = new OnlineBookClient(new OnlineHttpClient(transport));
        File dir = tmp.newFolder();
        OnlineChapterCache cache = new OnlineChapterCache(tmp.newFolder());
        OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        List<Integer> published = new ArrayList<>();
        OnlineChapterPublisher publisher = new OnlineChapterPublisher(3,0,(from,to) -> {
            published.add(to);
            token.cancel();
        });
        assertThrows(CancellationException.class, () -> client.downloadChapterContents(
                source,toc,dir,cache,null,token,0,publisher::completed));
        assertEquals(List.of(1),published);
        assertEquals(1,fetched.get());
        OnlineDownloadCancelToken resumed = new OnlineDownloadCancelToken();
        List<File> files = client.downloadChapterContents(source,toc,dir,cache,null,resumed,1,null);
        assertEquals(3,fetched.get());
        assertEquals("章节2\n\n正文2",Files.readString(files.get(2).toPath()));
        client.downloadChapterContents(source,toc,dir,cache,null,resumed);
        assertEquals(3,fetched.get());
    }
}
