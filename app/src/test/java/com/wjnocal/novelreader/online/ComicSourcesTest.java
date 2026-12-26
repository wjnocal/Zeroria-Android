package com.wjnocal.novelreader.online;

import java.io.File;
import java.io.IOException;
import java.util.List;
import okhttp3.mockwebserver.*;
import okhttp3.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ComicSourcesTest {
    @Test public void editionChoiceDoesNotDependOnResponseOrder() {
        java.util.List<String> order=java.util.Arrays.asList("komga","mangadex","bangumi");
        ComicSource.Manga dex=new ComicSource.Manga(), bgm=new ComicSource.Manga(), library=new ComicSource.Manga();
        bgm.source="bangumi"; library.source="komga-example";
        org.junit.Assert.assertSame(dex,ComicSources.combine(order,bgm,dex));
        org.junit.Assert.assertSame(library,ComicSources.combine(order,dex,library));
        org.junit.Assert.assertEquals(2,library.editions.size());
        org.junit.Assert.assertTrue(dex.editions.isEmpty());
        org.junit.Assert.assertSame(library,ComicSources.combine(order,library,bgm));
        org.junit.Assert.assertEquals(2,library.editions.size());
    }

    @Test public void serverOriginSeparatesLibraries() throws Exception {
        KomgaSource a = new KomgaSource("https://example.org/lib/", "a", "old");
        assertEquals(a.id, new KomgaSource("https://example.org/lib","a","new").id);
        assertNotEquals(a.id,new KomgaSource("https://example.org/lib","b","old").id);
        assertNotEquals(a.id,new KomgaSource("https://example.org/other","a","old").id);
        for (String bad:new String[]{"http://example.org","https://user:key@example.org","https://example.org/?key=1"}) {
            try { KomgaSource.normalize(bad); fail(); } catch (IllegalArgumentException expected) { }
        }
        try { a.image("https://other.example/api/v1/books/1", new File("unused")); fail(); }
        catch (IOException expected) { assertEquals("服务器地址不匹配",expected.getMessage()); }
        ComicSource.Manga m=a.parse(new JSONObject().put("name","Example").put("id","12").put("booksCount",5));
        assertEquals("Example",m.title);
        assertEquals(a.id,m.source);
        assertEquals("https://example.org/lib/api/v1/series/12/thumbnail",m.coverUrl);
    }

    @Test public void bangumiKeepsOnlySafeBooks() throws Exception {
        JSONArray data=new JSONArray();
        data.put(new JSONObject().put("id",1).put("type",1).put("name","Original").put("name_cn","中文"));
        data.put(new JSONObject().put("id",2).put("type",1).put("nsfw",true));
        data.put(new JSONObject().put("id",3).put("type",2));
        List<ComicSource.Manga> rows=ComicSources.subjects(data);
        assertEquals(1,rows.size());
        assertEquals("中文",rows.get(0).title);
        assertEquals("https://bgm.tv/subject/1",rows.get(0).webUrl);
    }

    @Test public void artRequiresExplicitSafeFlagAndSiteOrigin() throws Exception {
        JSONObject item=new JSONObject().put("deviationid","a")
                .put("url","https://www.deviantart.com/artist/art/title-1");
        JSONArray data=new JSONArray().put(item);
        assertTrue(ComicSources.artResults(data).isEmpty());
        item.put("is_mature",true);
        assertTrue(ComicSources.artResults(data).isEmpty());
        item.put("is_mature",false);
        assertEquals(1,ComicSources.artResults(data).size());
        item.put("url","https://different.example/");
        assertTrue(ComicSources.artResults(data).isEmpty());
    }

    @Test public void failedDownloadsDoNotPoisonCache() throws Exception {
        try (MockWebServer server=new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(503));
            server.enqueue(new MockResponse().setBody("data"));
            File file=File.createTempFile("comic","tmp");
            try {
                OkHttpClient client=new OkHttpClient();
                Request req=new Request.Builder().url(server.url("/page")).build();
                try { ComicImages.fetch(client,req,file); fail(); } catch (IOException expected) { }
                assertEquals(0,file.length());
                assertEquals(4,ComicImages.fetch(client,req,file).length());
                assertEquals(4,ComicImages.fetch(client,req,file).length());
                assertEquals(2,server.getRequestCount());
            } finally {file.delete();}
        }
    }
}
