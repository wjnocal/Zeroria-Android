package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class OfflineIntegrityTest {
    private final Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final long book=-4728;
    private final String chapter="offline-test-"+UUID.randomUUID();
    private final String sourceId="komga-"+UUID.randomUUID();
    private final Fixtures source=new Fixtures();

    private final class Fixtures implements ComicSource {
        List<String> links=Arrays.asList("red","blue","green");
        int requests;
        String fail="",wrong="";
        Runnable whileLoading;

        @Override public Manga detail(String id){throw new AssertionError();}
        @Override public List<Chapter> directory(String id){throw new AssertionError();}
        @Override public List<Manga> find(String s,int page,String feed){throw new AssertionError();}
        @Override public List<String> pages(String id){return links;}
        @Override public File image(String link,File target) throws Exception {
            requests++;
            if (link.equals(fail)) throw new IOException("fixture interruption");
            try (FileOutputStream out=new FileOutputStream(target)) {
                if (link.equals(wrong)) out.write("<html>login</html>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                else {
                    Bitmap bitmap=Bitmap.createBitmap(1200,24,Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(link.equals("green")?Color.GREEN:Color.parseColor(link));
                    bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
                    bitmap.recycle();
                }
            }
            if (whileLoading!=null) whileLoading.run();
            return target;
        }
    }

    private void download() throws Exception {
        ComicOffline.download(context,source,sourceId,book,chapter);
    }

    private void interrupt() throws Exception {
        try { download();fail("should have stopped before publication"); }
        catch (IOException expected) { /* inspect on-disk state after interruption below */ }
    }

    private List<String> saved() {
        return ComicOffline.saved(context,sourceId,chapter);
    }

    private void color(List<String> urls,int page,int expected) throws Exception {
        File file=ComicOffline.page(context,sourceId,chapter,page,urls.get(page));
        Bitmap bitmap=ComicImages.decode(file,100_000);
        assertEquals(24,bitmap.getHeight());
        assertEquals(expected,bitmap.getPixel(0,0));
        bitmap.recycle();
    }

    @After public void clean() {
        ComicOffline.remove(context,book,sourceId,chapter);
    }

    @Test public void interruptedReorderNeverMixesOldPagesAndPinsOpenReader() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        download();
        List<String> original=saved();
        assertNotNull(original);
        color(original,0,Color.RED);
        source.links=Arrays.asList("blue","red","green");
        source.fail="red";
        ComicOffline.enqueue(context,book,chapter);
        interrupt();
        assertEquals(original,saved());
        color(original,0,Color.RED);
        source.fail="";
        download();
        assertEquals(7,source.requests);
        color(saved(),0,Color.BLUE);
        color(saved(),1,Color.RED);
        color(original,0,Color.RED);
        source.links=Collections.singletonList("green");
        ComicOffline.enqueue(context,book,chapter);
        download();
        assertEquals(1,saved().size());
        color(original,0,Color.RED);
        assertEquals("已下载",ComicOffline.status(context,book,chapter));
    }

    @Test public void missingAndCorruptFilesRefetchOnlyDamagedBlobs() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        download();
        File broken=ComicOffline.page(context,sourceId,chapter,1);
        assertTrue(broken.delete());
        assertNull(saved());
        ComicOffline.enqueue(context,book,chapter);
        download();
        assertEquals(4,source.requests);
        color(saved(),1,Color.BLUE);
        try (RandomAccessFile damaged=new RandomAccessFile(broken,"rw")) {
            damaged.seek(0);
            damaged.write(0);
        }
        try {ComicOffline.page(context,sourceId,chapter,1,saved().get(1));fail();}
        catch (IOException expected) { assertEquals("离线页损坏",expected.getMessage()); }
        ComicOffline.enqueue(context,book,chapter);
        download();
        assertEquals(5,source.requests);
        ComicImages.manage(context,sourceId,true);
        color(saved(),1,Color.BLUE);
    }

    @Test public void rejectLoginHtmlAndKeepPreviousIndex() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        download();
        List<String> local=saved();
        source.links=Arrays.asList("red","blue","login");
        source.wrong="login";
        ComicOffline.enqueue(context,book,chapter);
        interrupt();
        assertEquals(local,saved());
        color(saved(),2,Color.GREEN);
    }

    @Test public void samePositionInDifferentEditionCannotReusePartial() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        source.fail="blue";
        interrupt();
        assertNull(saved());
        source.links=Arrays.asList("blue","red","green");
        source.fail="";
        download();
        assertEquals(5,source.requests);
        color(saved(),0,Color.BLUE);
        color(saved(),1,Color.RED);
    }

    @Test public void cancelPauseAndImmediateResumeInvalidateOldResult() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        source.whileLoading=()->{
            ComicOffline.pause(context,book,chapter);
            assertEquals("已暂停",ComicOffline.status(context,book,chapter));
            ComicOffline.enqueue(context,book,chapter);
        };
        interrupt();
        assertNull(saved());
        assertEquals("等待下载",ComicOffline.status(context,book,chapter));
        source.whileLoading=this::clean;
        interrupt();
        assertNull(saved());
        assertEquals(0L,ComicOffline.size(context,sourceId,chapter));
        assertEquals("",ComicOffline.status(context,book,chapter));
    }

    @Test public void cancelDropsOnlyUnpublishedBlobs() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        source.fail="blue";
        interrupt();
        assertTrue(ComicOffline.size(context,sourceId,chapter)>0);
        ComicOffline.cancel(context,book,sourceId,chapter);
        assertNull(saved());
        assertEquals("",ComicOffline.status(context,book,chapter));
        assertEquals(0L,ComicOffline.size(context,sourceId,chapter));

        source.fail="";
        ComicOffline.enqueue(context,book,chapter);
        download();
        List<String> old=saved();
        long bytes=ComicOffline.size(context,sourceId,chapter);
        source.links=Arrays.asList("white","red","green");
        source.fail="red";
        ComicOffline.enqueue(context,book,chapter);
        interrupt();
        assertTrue(ComicOffline.size(context,sourceId,chapter)>bytes);
        ComicOffline.cancel(context,book,sourceId,chapter);
        assertEquals(bytes,ComicOffline.size(context,sourceId,chapter));
        assertEquals("已下载",ComicOffline.status(context,book,chapter));
        assertEquals(old,saved());
        color(old,0,Color.RED);
    }

    @Test public void legacyEditionStillReadableAfterFailedFirstMigration() throws Exception {
        File dir=ComicOffline.folder(context,sourceId,chapter);
        assertTrue(dir.mkdirs());
        source.image("red",new File(dir,"p0"));
        try (DataOutputStream index=new DataOutputStream(new FileOutputStream(new File(dir,"complete")))) {
            index.writeInt(1);
        }
        color(saved(),0,Color.RED);
        ComicOffline.enqueue(context,book,chapter);
        source.fail="green";
        interrupt();
        assertEquals(Collections.singletonList("offline:0"),saved());
        color(saved(),0,Color.RED);
    }
}
