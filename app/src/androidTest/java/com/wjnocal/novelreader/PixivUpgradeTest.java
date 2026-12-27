package com.wjnocal.novelreader;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.online.*;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import org.junit.*;
import static org.junit.Assert.*;

public class PixivUpgradeTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    @Before public void isolated(){
        Assume.assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
    }
    @Test public void ChineseAndHistory(){
        PixivLibrary library=new PixivLibrary(app);
        assertTrue(library.suggestions("猫咪").contains("ねこ"));
        assertEquals("日文",PixivLibrary.language("手のひら"));
        assertEquals("韩文",PixivLibrary.language("고양이"));
        Manga work=new Manga();
        work.title="Cat";work.zhTitle="猫";work.zhCaption="内容";
        assertEquals("猫",PixivText.localized(work).title);
        assertEquals("Cat",work.title);
        library.remember("test","a",2);library.remember("test","b",2);
        library.remember("test","a",2);
        assertEquals(java.util.Arrays.asList("a","b"),library.list("test"));
    }
    @Test public void liveDiscovery()throws Exception{
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        PixivSource api=new PixivSource();
        assertFalse(api.discover(1,false,"recommended").suggestions.isEmpty());
        assertFalse(api.discover(1,true,"latest").items.isEmpty());
        assertFalse(api.browse("猫",1,false,false,"daily").suggestions.isEmpty());
    }

    @Test public void artistAndSeries()throws Exception{
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        PixivSource api=new PixivSource();
        PixivSource.Results artist=api.profile("30612000",1,0);
        assertFalse(artist.artistName.isEmpty());
        assertFalse(artist.items.isEmpty());
        assertFalse(api.profile("30612000",2,1).items.isEmpty());
        Manga part=api.detail("153775732");
        assertFalse(part.next.isEmpty());
        assertFalse(api.series(part.seriesId,1).items.isEmpty());
        assertFalse(api.related("153657118").items.isEmpty());
        PixivLibrary lib=new PixivLibrary(app);
        if(!lib.follows().contains("30612000"))lib.follow("30612000",artist.artistName,1);
        assertTrue(lib.follows().contains("30612000"));
        lib.follow("30612000",artist.artistName,0);
        assertFalse(lib.follows().contains("30612000"));
    }

    @Test public void pageQualities()throws Exception{
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        PixivSource api=new PixivSource();
        java.util.List<String> small=api.pages("153775732",1),full=api.pages("153775732",2);
        assertEquals(small.size(),full.size());
        assertNotEquals(small.get(0),full.get(0));
    }

    @Test public void syncRoundTrip()throws Exception{
        com.wjnocal.novelreader.data.AppDatabase db=androidx.room.Room.inMemoryDatabaseBuilder(app,
                com.wjnocal.novelreader.data.AppDatabase.class).build();
        try{
            com.wjnocal.novelreader.data.BookEntity book=new com.wjnocal.novelreader.data.BookEntity();
            book.title="test";book.syncId="round-trip";book.fileType="remote-manga";
            book.syncUpdatedAt=100;book.currentPageIndex=5;book.category="漫画收藏";
            org.json.JSONObject json=new org.json.JSONObject().put("source","pixiv").put("id","123")
                    .put("chapters",new org.json.JSONArray().put(new org.json.JSONObject().put("id","123")
                            .put("title","插画 · 8 页").put("pages",8)));
            com.wjnocal.novelreader.sync.PublicComicSync.restore(app,db,book,json);
            long saved=db.bookDao().getBySyncId("round-trip").id;
            assertEquals(5,db.bookDao().getById(saved).currentPageIndex);
            assertEquals("漫画收藏",db.bookDao().getById(saved).category);
            assertEquals("123",db.mangaRemoteBookDao().findByBookId(saved).remoteId);
            assertEquals(8,db.mangaRemoteChapterDao().getForBook(saved).get(0).pageCount);
            org.json.JSONObject again=com.wjnocal.novelreader.sync.PublicComicSync.catalog(app,db,saved);
            assertFalse(again.has("coverPath"));
            book.syncUpdatedAt=99;book.currentPageIndex=0;
            com.wjnocal.novelreader.sync.PublicComicSync.restore(app,db,book,again);
            assertEquals(5,db.bookDao().getById(saved).currentPageIndex);
            assertEquals(1,db.bookDao().getAll().size());
            try{
                com.wjnocal.novelreader.sync.PublicComicSync.restore(app,db,book,again.put("id","../bad"));
                fail();
            }catch(org.json.JSONException expected){}
        }finally{db.close();}
    }

    @Test public void extraSource()throws Exception{
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        ComicSource api=new ComicSources(app).reader(ComicSources.XKCD);
        assertTrue(api.find("不是期号",0,"").isEmpty());
        assertFalse(api.find("",0,"").isEmpty());
        Manga item=api.detail("353");
        assertEquals("353",api.directory("353").get(0).id);
        assertTrue(api.pages("353").get(0).startsWith("https://imgs.xkcd.com/comics/"));
        assertNotNull(ComicImages.thumbnail(app,new ComicSources(app),item));
        long other=ComicImages.manage(app,ComicSources.PIX,false);
        assertTrue(ComicImages.manage(app,ComicSources.XKCD,false)>0);
        assertEquals(0,ComicImages.manage(app,ComicSources.XKCD,true));
        assertEquals(other,ComicImages.manage(app,ComicSources.PIX,false));
    }

    @Test public void chartViewsAndFollowUpdates()throws Exception{
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        PixivSource api=new PixivSource();
        assertTrue(api.browse("",1,false,false,"daily").items.stream().anyMatch(m->m.views>0));
        PixivLibrary lib=new PixivLibrary(app);
        String user="132294887";
        if(lib.follows().contains(user))lib.follow(user,"",0);
        lib.follow(user,"test",1);
        try{
            assertTrue(lib.checkFollowing()>0);
            assertTrue(lib.p.getBoolean("unseen."+user,false));
            assertTrue(lib.p.getLong("latest."+user,0)>1);
        }finally{lib.follow(user,"test",0);}
    }
}
