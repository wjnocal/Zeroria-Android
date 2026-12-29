package com.wjnocal.novelreader.sync;

import com.wjnocal.novelreader.data.MangaRemoteChapter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import static org.junit.Assert.*;

public final class PublicComicCompatibilityTest {
    private static final String TITLE="0b43dbe3-ddff-441c-aead-daab5c648250";
    private static final String CHAPTER="136beacc-ef15-40ed-828b-021df74cbe6c";

    private static JSONObject catalog(String source,String id,Object... chapters) throws JSONException {
        JSONArray rows=new JSONArray();
        for(Object chapter:chapters) rows.put(new JSONObject().put("id",chapter).put("pages",4));
        return new JSONObject().put("source",source).put("id",id).put("chapters",rows);
    }

    @Test public void onlyEstablishedSourcesHavePortableIdentifiersAndLinks() throws Exception {
        assertTrue(PublicComicSync.valid("mangadex",TITLE));
        assertTrue(PublicComicSync.valid("pixiv","12"));
        assertTrue(PublicComicSync.valid("xkcd","12"));
        assertEquals("https://xkcd.com/12/",PublicComicSync.sourceUrl("xkcd","12"));
        assertTrue(PublicComicSync.sourceUrl("mangadex",TITLE).endsWith("/title/"+TITLE));
        for(String source:Arrays.asList(null,"","XKCD","komga-abc","peppercarrot","ndl","user-demo","future")) {
            assertFalse(PublicComicSync.valid(source,"12"));
            assertFalse(PublicComicSync.valid(source,TITLE));
            assertThrows(IllegalArgumentException.class,()->PublicComicSync.sourceUrl(source,"12"));
        }
        for(String id:Arrays.asList(null,"","0","-1","01","a12","12/3","../12","1?key=x","1234567890123456")) {
            assertFalse(PublicComicSync.valid("pixiv",id));
            assertFalse(PublicComicSync.valid("xkcd",id));
            assertThrows(IllegalArgumentException.class,()->PublicComicSync.sourceUrl("xkcd",id));
        }
        JSONObject opaque=new JSONObject().put("publicComic",new JSONObject().put("source","future").put("v3",true));
        assertTrue(PublicComicSync.unknown(opaque));
        assertTrue(PublicComicSync.unknownRecord(new JSONObject().put("content",opaque)));
        assertFalse(PublicComicSync.unknown(new JSONObject().put("publicComic",catalog("xkcd","12","12"))));
        assertFalse(PublicComicSync.unknown(new JSONObject().put("archivePages",3)));
    }

    @Test public void remoteAndLocalCatalogsObeyTheSameOrderingAndOwnershipRules() throws Exception {
        List<MangaRemoteChapter> rows=PublicComicSync.chapters(catalog("mangadex",TITLE,CHAPTER,TITLE));
        assertTrue(PublicComicSync.validChapters("mangadex",TITLE,rows));
        rows.get(1).chapterIndex=0;
        assertFalse(PublicComicSync.validChapters("mangadex",TITLE,rows));
        rows.get(1).chapterIndex=1;
        rows.get(1).remoteId=CHAPTER.toUpperCase(Locale.ROOT);
        assertFalse(PublicComicSync.validChapters("mangadex",TITLE,rows));
        assertThrows(JSONException.class,()->PublicComicSync.chapters(
                catalog("mangadex",TITLE,CHAPTER,CHAPTER.toUpperCase(Locale.ROOT))));
        for(String source:Arrays.asList("pixiv","xkcd")) {
            List<MangaRemoteChapter> single=PublicComicSync.chapters(catalog(source,"12","12"));
            assertTrue(PublicComicSync.validChapters(source,"12",single));
            assertFalse(PublicComicSync.validChapters(source,"13",single));
            assertThrows(JSONException.class,()->PublicComicSync.chapters(catalog(source,"12","13")));
            assertThrows(JSONException.class,()->PublicComicSync.chapters(catalog(source,"12","12","12")));
            assertThrows(JSONException.class,()->PublicComicSync.chapters(catalog(source,"12",12)));
            assertThrows(JSONException.class,()->PublicComicSync.chapters(catalog(source,"12")));
        }
    }
}
