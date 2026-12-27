package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.BitmapFactory;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import java.io.File;
import static org.junit.Assert.*;

public class PixivSourceTest {
    private JSONObject sample() throws Exception {
        return new JSONObject().put("id","123").put("title","花").put("illustType",1)
                .put("restrict",0).put("xRestrict",0).put("pageCount",2)
                .put("url","https://i.pximg.net/img-master/a.jpg");
    }

    @Test public void rejectsMaskedOrUnsupportedWorks() throws Exception {
        assertNotNull(PixivSource.parse(sample(),false));
        for(String key:new String[]{"xRestrict","restrict","visibilityScope","illustType"})
            assertNull(PixivSource.parse(sample().put(key,2),false));
        assertNull(PixivSource.parse(sample().put("isMasked",true),false));
        assertNull(PixivSource.parse(sample().put("isUnlisted",true),false));
        assertNull(PixivSource.parse(sample().put("isLoginOnly",true),false));
        assertNull(PixivSource.parse(sample().put("xRestrict",JSONObject.NULL),false));
        assertNull(PixivSource.parse(sample().put("tags",new JSONArray().put("R-18")),false));
        assertNull(PixivSource.parse(sample().put("url","https://i.pximg.net.example.org/img.jpg"),false));
        assertNull(PixivSource.parse(sample().put("url","http://i.pximg.net/test"),false));
        assertEquals("123",PixivSource.publicId("https://www.pixiv.net/en/artworks/123",false));
        assertEquals("",PixivSource.publicId("https://example.com/users/123",true));
        assertEquals("",PixivSource.publicId("https://www.pixiv.net:444/users/123",true));
        assertEquals("123",PixivSource.publicId("https://www.pixiv.net/users/123?lang=zh",true));
    }

    @Test public void orderedPagesAndMetadata() throws Exception {
        JSONObject data=sample().put("tags",new JSONObject().put("tags",new JSONArray()
                .put(new JSONObject().put("tag","猫")))).put("description","<b>测试</b>");
        ComicSource.Manga work=PixivSource.parse(data,false);
        assertEquals("猫",work.tags.get(0));
        assertEquals("测试",work.description);
        assertEquals(2,work.metadataCopy().pageCount);
        JSONArray pages=new JSONArray();
        for(int i=0;i<2;i++)pages.put(new JSONObject().put("urls",new JSONObject().put("regular","https://i.pximg.net/"+i+".jpg")));
        assertTrue(PixivSource.pageLinks(pages,2).get(1).endsWith("/1.jpg"));
        try{PixivSource.pageLinks(pages,3);fail();}catch(java.io.IOException expected){}
        pages.getJSONObject(0).getJSONObject("urls").put("regular","https://www.pixiv.net/0.jpg");
        try{PixivSource.pageLinks(pages,2);fail();}catch(java.io.IOException expected){}
    }

    private PixivSource network(){
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        return new PixivSource();
    }
    @Test public void publicChartsAndTitleSearch() throws Exception {
        PixivSource source=network();
        assertFalse("daily chart",source.browse("",1,false,false,"daily").items.isEmpty());
        assertFalse("illustration chart",source.browse("",1,true,false,"daily").items.isEmpty());
        assertFalse("title",source.browse("猫",1,true,true,"daily").items.isEmpty());
    }
    @Test public void publicSearchAndReader() throws Exception {
        PixivSource source=network();
        PixivSource.Results first=source.browse("猫",1,false,false,"daily");
        assertFalse(first.items.isEmpty());
        assertTrue(first.more);
        assertFalse(source.browse("猫",2,false,false,"daily").items.isEmpty());
        ComicSource.Manga work=first.items.stream().filter(m->m.pageCount>1).findFirst().get();
        ComicSource.Manga detail=source.detail(work.id);
        assertEquals(work.pageCount,source.directory(work.id).get(0).pageCount);
        assertFalse(detail.tags.isEmpty());
        assertFalse(source.artist(detail.creatorId).items.isEmpty());
        java.util.List<String> pages=source.pages(work.id);
        assertEquals(detail.pageCount,pages.size());
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        for(String url:new String[]{work.coverUrl,pages.get(0),pages.get(1)}){
            File file=File.createTempFile("pixiv-test",".img",app.getCacheDir());
            try{
                source.image(url,file);
                BitmapFactory.Options size=new BitmapFactory.Options();
                size.inJustDecodeBounds=true;
                BitmapFactory.decodeFile(file.getPath(),size);
                assertTrue(size.outWidth>0 && size.outHeight>0);
            } finally {file.delete();}
        }
    }
}
