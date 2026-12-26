package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.sync.LocalSecrets;
import java.io.File;
import java.util.List;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ComicDeviceTest {
    @Test public void encryptedPreferencesRoundTrip() {
        String sample = "temporary comic reader test";
        String encoded = LocalSecrets.encrypt(sample);
        assertFalse(encoded.contains(sample));
        assertEquals(sample, LocalSecrets.decrypt(encoded));
    }

    @Test public void continuousModeRecyclesRowsAfterImageResize() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            ComicStrip strip=new ComicStrip(context, page->{});
            // Exercise the actual holder before and after a late image size change.
            ComicStrip.Row row=new ComicStrip.Row(new android.widget.FrameLayout(context));
            strip.setAdapter(new androidx.recyclerview.widget.RecyclerView.Adapter<ComicStrip.Row>() {
                @Override public int getItemCount() {return 1;}
                @Override public ComicStrip.Row onCreateViewHolder(android.view.ViewGroup parent,int type) {return row;}
                @Override public void onBindViewHolder(ComicStrip.Row holder,int index) {holder.setHeight(400);}
            });
            int w=android.view.View.MeasureSpec.makeMeasureSpec(320,android.view.View.MeasureSpec.EXACTLY);
            int h=android.view.View.MeasureSpec.makeMeasureSpec(640,android.view.View.MeasureSpec.EXACTLY);
            strip.measure(w,h);
            strip.layout(0,0,320,640);
            assertSame(row,strip.getChildViewHolder(row.itemView));
            row.setHeight(800);
            strip.measure(w,h);
            strip.layout(0,0,320,640);
            assertSame(row,strip.getChildViewHolder(row.itemView));
            assertEquals(800,row.itemView.getHeight());
            strip.release();
        });
    }

    @Test public void offlineResumeAndCacheIsolation() throws Exception {
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String chapter=java.util.UUID.randomUUID().toString();
        final int[] writes={0};
        ComicSource fake=new ComicSource(){
            public Manga detail(String id){throw new AssertionError();}
            public List<Chapter> directory(String id){throw new AssertionError();}
            public List<Manga> find(String s,int page,String feed){throw new AssertionError();}
            public List<String> pages(String id){return java.util.Arrays.asList("first","second");}
            public File image(String url,File target) throws Exception {
                if (++writes[0]==2) throw new java.io.IOException("test interruption");
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(target)){
                    Bitmap.createBitmap(20,60,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,out);
                }
                return target;
            }
        };
        try {
            ComicOffline.enqueue(c,-1,chapter);
            try {ComicOffline.download(c,fake,"fixture",-1,chapter);fail();}
            catch(java.io.IOException expected){ assertNull(ComicOffline.saved(c,"fixture",chapter)); }
            ComicOffline.download(c,fake,"fixture",-1,chapter);
            assertEquals(3,writes[0]);
            assertEquals(2,ComicOffline.saved(c,"fixture",chapter).size());
            assertTrue(ComicOffline.page(c,"fixture",chapter,1).getCanonicalPath().startsWith(c.getNoBackupFilesDir().getCanonicalPath()+"/"));
            Bitmap a=ComicPages.decode(ComicOffline.page(c,"fixture",chapter,0),10000,false);
            assertEquals(44,ComicPages.combine(a,a,4,0).getWidth());
        } finally { ComicOffline.remove(c,-1,"fixture",chapter); }
    }

    @Test public void komgaPublicDemo() throws Exception {
        Bundle args=InstrumentationRegistry.getArguments();
        Assume.assumeTrue(args.containsKey("demoUser") && args.containsKey("demoPassword"));
        KomgaSource api=new KomgaSource("https://demo.komga.org",args.getString("demoUser"),args.getString("demoPassword"));
        List<ComicSource.Manga> series=api.find("Super Duck",0,"");
        assertFalse(series.isEmpty());
        ComicSource.Manga item=api.detail(series.get(0).id);
        assertEquals("Super Duck",item.title);
        List<ComicSource.Chapter> chapters=api.directory(item.id);
        assertFalse(chapters.isEmpty());
        List<String> pages=api.pages(chapters.get(0).id);
        assertTrue(pages.size()>1);
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File image=File.createTempFile("komga-test",".jpg",c.getCacheDir());
        try {
            Bitmap bitmap=ComicImages.decode(api.image(pages.get(0),image),2000000);
            assertTrue(bitmap.getWidth()>1);
            bitmap.recycle();
        } finally {image.delete();}
    }
}
