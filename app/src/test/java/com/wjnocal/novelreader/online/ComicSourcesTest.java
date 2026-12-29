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

    private static JSONObject bangumiRows(int offset,int count) throws Exception {
        JSONArray data=new JSONArray();
        for (int i=0;i<count;i++) data.put(new JSONObject().put("id",offset+i+1)
                .put("type",1).put("name","Book "+(offset+i+1)));
        return new JSONObject().put("data",data).put("limit",10).put("offset",offset).put("total",15);
    }

    @Test public void bangumiFollowsServerOffsetAcrossTenAndFiveRows() throws Exception {
        ComicSource.SearchPage first=ComicSources.bangumiPage(bangumiRows(0,10),ComicSources.bangumiOffset(0,""));
        assertEquals(10,first.items.size());
        assertEquals("10",first.next);
        int offset=ComicSources.bangumiOffset(1,first.next);
        assertEquals(10,offset);
        ComicSource.SearchPage last=ComicSources.bangumiPage(bangumiRows(10,5),offset);
        assertEquals(5,last.items.size());
        assertEquals("11",last.items.get(0).id);
        assertEquals("15",last.items.get(4).id);
        assertEquals("",last.next);
    }

    @Test public void bangumiAdvancesByRawRowsBeforeFilteringAndStopsWithoutPageMetadata() throws Exception {
        JSONObject result=bangumiRows(0,10);
        result.getJSONArray("data").getJSONObject(0).put("nsfw",true);
        result.getJSONArray("data").getJSONObject(1).put("type",2);
        result.remove("total");
        ComicSource.SearchPage filtered=ComicSources.bangumiPage(result,0);
        assertEquals(8,filtered.items.size());
        assertEquals("10",filtered.next);
        result.remove("limit");
        assertEquals("",ComicSources.bangumiPage(result,0).next);
    }

    @Test public void bangumiRejectsBrokenOffsetsWithoutSkippingBooks() {
        assertThrows(IOException.class,()->ComicSources.bangumiPage(bangumiRows(0,10),10));
        assertThrows(IOException.class,()->ComicSources.bangumiPage(bangumiRows(10,0),10));
        assertThrows(IOException.class,()->ComicSources.bangumiOffset(1,"-1"));
        assertThrows(IOException.class,()->ComicSources.bangumiOffset(1,"next"));
    }

    @Test public void sourceOrderDropsRetiredSourcesAndPreservesUserPriorities() {
        assertEquals(java.util.Arrays.asList("bangumi","pixiv","komga","mangadex"),
                ComicSources.sourceOrder("retired,xkcd,bangumi,ndl,pixiv,komga,pixiv,peppercarrot,mangadex"));
        assertEquals(java.util.Arrays.asList("mangadex","pixiv","komga","bangumi"),
                ComicSources.sourceOrder(""));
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
