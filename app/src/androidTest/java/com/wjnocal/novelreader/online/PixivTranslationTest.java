package com.wjnocal.novelreader.online;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import okhttp3.*;
import org.junit.*;
import static org.junit.Assert.*;

public class PixivTranslationTest {
    @Test public void serviceUsedOnlyOnDemandAndCached()throws Exception{
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        String base="https://translator.invalid/"+java.util.UUID.randomUUID();
        int[] hits={0};
        OkHttpClient http=new OkHttpClient.Builder().addInterceptor(chain->{
            Request req=chain.request();
            assertEquals(base+"/translate",req.url().toString());
            assertEquals("POST",req.method());
            assertEquals("zh",((FormBody)req.body()).value(2));
            String text=new String[]{"作品","简介","猫 | 四格"}[hits[0]++];
            return new Response.Builder().code(200).message("test").protocol(Protocol.HTTP_1_1).request(req)
                    .body(ResponseBody.create("{\"translatedText\":\""+text+"\"}",MediaType.get("application/json"))).build();
        }).build();
        ComicSource.Manga m=new ComicSource.Manga();
        m.title="Work";m.description="Description";m.tags.add("cat");m.tags.add("four panels");
        assertNull(PixivText.translate(app,m,false,base,http));
        assertEquals(0,hits[0]);
        ComicSource.Manga translated=PixivText.translate(app,m,true,base,http);
        assertEquals("四格",translated.tagNames.get("four panels"));
        assertEquals("作品",translated.title);
        assertEquals("简介",PixivText.translate(app,m,false,base,http).description);
        assertEquals(3,hits[0]);
        assertEquals("Work",m.title);
    }
}
