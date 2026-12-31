package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import androidx.recyclerview.widget.RecyclerView;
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

    @Test public void shortPagesAcceptTapsAndTrackBothEnds() {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            Bitmap bitmap=Bitmap.createBitmap(320,180,Bitmap.Config.ARGB_8888);
            for (int count : new int[]{1,2,5}) {
                int[] reported={-1};
                boolean[] loaded={false};
                ComicStrip strip=new ComicStrip(context,page->reported[0]=page);
                try {
                    strip.setAdapter(new RecyclerView.Adapter<ComicStrip.Row>() {
                        @Override public int getItemCount() {return count;}
                        @Override public ComicStrip.Row onCreateViewHolder(ViewGroup parent,int type) {
                            return new ComicStrip.Row(new FrameLayout(context));
                        }
                        @Override public void onBindViewHolder(ComicStrip.Row row,int index) {
                            row.setHeight(180);
                            if (index!=0 || loaded[0]) row.image.setImageBitmap(bitmap);
                        }
                    });
                    layoutStrip(strip);
                    assertFalse(strip.ready());
                    assertEquals(-1,reported[0]);
                    ComicStrip.Row first=(ComicStrip.Row)strip.findViewHolderForAdapterPosition(0);
                    loaded[0]=true;
                    first.image.setImageBitmap(bitmap);
                    first.setHeight(180);
                    layoutStrip(strip);
                    assertTrue(strip.ready());
                    assertEquals(0,reported[0]);
                    if (count==2) {
                        strip.go(1);
                        layoutStrip(strip);
                        assertEquals(1,reported[0]);
                    } else if (count==5) {
                        strip.scrollBy(0,120);
                        assertEquals(2,reported[0]);
                        strip.scrollBy(0,900);
                        assertEquals(4,reported[0]);
                        assertTrue(strip.lastPageReady(count));
                        strip.scrollBy(0,-900);
                        assertEquals(0,reported[0]);
                    }
                } finally { strip.release(); }
            }
            bitmap.recycle();
        });
    }

    private static void layoutStrip(ComicStrip strip) {
        strip.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640,View.MeasureSpec.EXACTLY));
        strip.layout(0,0,320,640);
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

    @Test public void spreadRetainsPixelsAfterTemporaryPagesAreReleased() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File left = File.createTempFile("left-", ".png", context.getCacheDir());
        File right = File.createTempFile("right-", ".png", context.getCacheDir());
        try {
            for (File file : new File[]{left, right}) {
                Bitmap b = Bitmap.createBitmap(30, 60, Bitmap.Config.ARGB_8888);
                b.eraseColor(android.graphics.Color.WHITE);
                android.graphics.Paint paint = new android.graphics.Paint();
                paint.setColor(file == left ? android.graphics.Color.RED : android.graphics.Color.BLUE);
                new android.graphics.Canvas(b).drawRect(2, 3, 28, 57, paint);
                try (java.io.FileOutputStream output = new java.io.FileOutputStream(file)) {
                    assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, output));
                } finally {
                    b.recycle();
                }
            }
            Bitmap pages = ComicPages.decodeSpread(left, right, true, 4, android.graphics.Color.BLACK);
            assertEquals(56, pages.getWidth());
            assertEquals(54, pages.getHeight());
            assertEquals(android.graphics.Color.RED, pages.getPixel(0, 0));
            assertEquals(android.graphics.Color.BLACK, pages.getPixel(27, 10));
            assertEquals(android.graphics.Color.BLUE, pages.getPixel(55, 53));
            pages.recycle();
        } finally {
            left.delete();
            right.delete();
        }
    }

    @Test public void importsLocalPagesInNaturalOrder() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(bytes)){
            for(int n:new int[]{10,2,1}){
                zip.putNextEntry(new java.util.zip.ZipEntry("volume/"+n+".png"));
                Bitmap.createBitmap(n,60,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,zip);
                zip.closeEntry();
            }
        }
        File test=new File(context.getCacheDir(),"comic-"+java.util.UUID.randomUUID());
        assertTrue(test.mkdir());
        try {
            ArchiveSource.importZip(new java.io.ByteArrayInputStream(bytes.toByteArray()),test,"fixture");
            assertEquals(1,ComicPages.decode(new File(test,"p0"),1024,false).getWidth());
            assertEquals(2,ComicPages.decode(new File(test,"p1"),1024,false).getWidth());
            assertEquals(10,ComicPages.decode(new File(test,"p2"),1024,false).getWidth());
        } finally {
            for(File f:test.listFiles()) f.delete();
            test.delete();
        }
    }

    @Test public void refreshPreservesPageAndRejectsMissingEdition() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        com.wjnocal.novelreader.data.AppDatabase db=androidx.room.Room.inMemoryDatabaseBuilder(
                context,com.wjnocal.novelreader.data.AppDatabase.class).build();
        try {
            ComicSource.Manga manga=new ComicSource.Manga();
            manga.id="test-work"; manga.title="独立测试"; manga.description=""; manga.author="fixture";
            ComicSource.Chapter first=new ComicSource.Chapter(),second=new ComicSource.Chapter();
            first.id="earlier";second.id="current"; first.number="1";second.number="2";
            long id=db.runInTransaction(()->MangaShelf.saveInTransaction(context,db,manga,
                    java.util.Collections.singletonList(second)));
            db.bookDao().updateReadingProgress(id,0,0,8,0,1234);
            assertTrue(MangaShelf.refresh(context,db,db.mangaRemoteBookDao().findByBookId(id),java.util.Arrays.asList(first,second)));
            assertFalse(MangaShelf.refresh(context,db,db.mangaRemoteBookDao().findByBookId(id),java.util.Collections.singletonList(first)));
            assertFalse(MangaShelf.refresh(context,db,db.mangaRemoteBookDao().findByBookId(id),java.util.Collections.emptyList()));
            assertEquals(8,db.bookDao().getById(id).currentPageIndex);
            assertEquals(1,db.bookDao().getById(id).currentChapterIndex);
            assertEquals(2,db.mangaRemoteChapterDao().getForBook(id).size());
        } finally { db.close(); }
    }

    @Test public void localizedCrossSourceFixture() throws Exception {
        org.json.JSONObject info=new org.json.JSONObject().put("type",1).put("id",307237)
                .put("name","メダリスト").put("name_cn","金牌得主").put("date","2020-09-23");
        List<ComicSource.Manga> rows=ComicSources.subjects(new org.json.JSONArray().put(info));
        org.json.JSONObject a=new org.json.JSONObject().put("title",new org.json.JSONObject().put("en","Medalist"))
                .put("year",2020).put("originalLanguage","ja")
                .put("altTitles",new org.json.JSONArray().put(new org.json.JSONObject().put("ja","メダリスト"))
                    .put(new org.json.JSONObject().put("zh","舞冰的祈愿")));
        ComicSource.Manga dex=MangaDexSource.parseManga(new org.json.JSONObject().put("id","work").put("attributes",a));
        assertEquals("舞冰的祈愿",dex.title);
        assertEquals("金牌得主",ComicMetadata.match(dex,rows).title);
    }

    @Test public void tiledLongPageRetainsBothEndsAndHonorsPixelLimit() throws Exception {
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File sample=File.createTempFile("long-comic",".png",c.getCacheDir());
        try {
            Bitmap b=Bitmap.createBitmap(128,14500,Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(b);
            canvas.drawColor(android.graphics.Color.BLUE);
            android.graphics.Paint paint=new android.graphics.Paint();
            paint.setColor(android.graphics.Color.RED);
            canvas.drawRect(0,7300,128,14500,paint);
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(sample)){
                assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,out));
            }
            b.recycle();
            Bitmap decoded=ComicPages.decode(sample,1000000,false);
            assertTrue(decoded.getHeight()<=8192);
            assertTrue(decoded.getWidth()*decoded.getHeight()<=1000000);
            assertEquals(android.graphics.Color.BLUE,decoded.getPixel(2,5));
            assertEquals(android.graphics.Color.RED,decoded.getPixel(2,decoded.getHeight()-5));
            decoded.recycle();
        } finally { sample.delete(); }
    }

    @Test public void opdsShelfKeepsOnlyOpaqueIdsAndResolvesPageTemplates() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String url="https://library.example/opds/"+java.util.UUID.randomUUID();
        KavitaSource source=new KavitaSource(context,url);
        okhttp3.HttpUrl root=okhttp3.HttpUrl.get(url);
        String feed="<feed xmlns:pse='http://vaemendis.net/opds-pse/ns'><entry><title>Fixture</title>"
                +"<link rel='http://vaemendis.net/opds-pse/stream' href='"+url+"/reader?page={pageNumber}&amp;width={maxWidth}' pse:count='3'/></entry></feed>";
        KavitaSource.Entry item=KavitaSource.parse(root,root,feed).get(0);
        String key=source.remember(item);
        String record="opds."+source.id+"."+key;
        try {
            assertFalse(ChapterCatalog.prefs(context).getString(record,"").contains(url));
            assertTrue(key.matches("[0-9a-f]{64}"));
            KavitaSource restored=new KavitaSource(context,url);
            assertEquals("Fixture",restored.detail(key).title);
            assertNull(restored.detail(key).webUrl);
            assertEquals(key,restored.directory(key).get(0).id);
            assertEquals(url+"/reader?page=0&width=1920",restored.pages(key).get(0));
            assertEquals(url+"/reader?page=2&width=1920",restored.pages(key).get(2));
        } finally {ChapterCatalog.prefs(context).edit().remove(record).apply();}
    }

    @BeforeClass public static void bringNetworkTestToForeground() throws Exception {
        Bundle args=InstrumentationRegistry.getArguments();
        if(!args.containsKey("demoUser") && !args.containsKey("publicMetadata"))return;
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (context.getPackageName().endsWith(".preview")) {
            com.wjnocal.novelreader.ReadingWindowTest.foreground();
        } else {
            context.startActivity(new android.content.Intent(context,com.wjnocal.novelreader.MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    @Test(timeout=48000) public void publicComicMetadata() throws Exception {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().containsKey("publicMetadata"));
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        List<ComicSource.Manga> works=new ComicSources(context).search(ComicSources.BGM,"MEDALIST",0,"");
        assertFalse(works.isEmpty());
        List<ComicSource.Manga> dex=MangaDexSource.search("MEDALIST",0);
        assertFalse(dex.isEmpty());
        assertNotNull(ComicMetadata.match(dex.get(0),works));
    }

    @Test(timeout=60000) public void komgaPublicDemo() throws Exception {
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
