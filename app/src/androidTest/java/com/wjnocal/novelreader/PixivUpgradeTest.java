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
}
