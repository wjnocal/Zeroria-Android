package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import static org.junit.Assert.*;

/** Both Komga transports terminate in this interceptor. No device account or external server is used. */
@RunWith(AndroidJUnit4.class)
public final class KomgaOfflineTest {
    private final Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final long book=-4737;
    private final String chapter="fixture-"+UUID.randomUUID();
    private final String key=UUID.randomUUID().toString();
    private int status=206,checks,requests;
    private String edition="A",changeAfterLastPage="";
    private boolean revokeOnLastPage,omitRevision,failSecond;
    private final OkHttpClient client=new OkHttpClient.Builder()
            .addInterceptor(chain->handle(chain.request())).build();
    private final KomgaSource source=new KomgaSource("https://fixture.invalid/library","",key,client,client);

    private Response handle(Request request) throws IOException {
        assertEquals("fixture.invalid",request.url().host());
        assertEquals("GET",request.method());
        assertEquals(key,request.header("X-API-Key"));
        String path=request.url().encodedPath();
        String base="/library/api/v1/books/"+chapter;
        int code=200;
        String type;
        byte[] bytes;
        if (path.equals(base+"/file")) {
            assertEquals("bytes=0-0",request.header("Range"));
            checks++;
            code=status;
            type=code==200?"text/html":"application/octet-stream";
            bytes=new byte[]{1};
        } else if (path.equals(base)) {
            type="application/json";
            String version=omitRevision?"":"\"fileHash\":\""+edition+"\",";
            bytes=("{"+version+"\"sizeBytes\":512,\"media\":{\"pagesCount\":2}}").getBytes(StandardCharsets.UTF_8);
        } else {
            int index=path.equals(base+"/pages/1")?0:1;
            assertEquals(base+"/pages/"+(index+1),path);
            requests++;
            if (index==1 && failSecond) throw new IOException("fixture disconnected");
            int[] colors="A".equals(edition)?new int[]{Color.RED,Color.BLUE}:
                    "B".equals(edition)?new int[]{Color.BLUE,Color.RED}:new int[]{Color.GREEN,Color.WHITE};
            Bitmap image=Bitmap.createBitmap(40,60,Bitmap.Config.ARGB_8888);
            image.eraseColor(colors[index]);
            ByteArrayOutputStream body=new ByteArrayOutputStream();
            assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,body));
            image.recycle();
            type="image/png";
            bytes=body.toByteArray();
            if(index==1) {
                if(revokeOnLastPage) status=403;
                if(!changeAfterLastPage.isEmpty()) edition=changeAfterLastPage;
            }
        }
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("in-memory Komga").code(code).header("Content-Type",type)
                .body(ResponseBody.create(bytes,MediaType.get(type))).build();
    }

    private void transfer() throws Exception {
        ComicOffline.enqueue(context,book,chapter);
        ComicOffline.download(context,source,source.id,book,chapter);
    }

    private List<String> saved() {
        return ComicOffline.saved(context,source.id,chapter);
    }

    private void verify(List<String> links,int... colors) throws Exception {
        assertNotNull(links);
        assertEquals(colors.length,links.size());
        for(int i=0;i<colors.length;i++) {
            File file=ComicImages.page(context,source,source.id,chapter,i,links.get(i));
            Bitmap page=ComicImages.decode(file,10_000);
            assertEquals(colors[i],page.getPixel(0,0));
            page.recycle();
        }
    }

    @After public void cleanup() {
        ComicOffline.remove(context,book,source.id,chapter);
    }

    @Test public void deniedRangeRequestOrLoginPageNeverStartsImageTransfer() {
        for(int denied:new int[]{401,403,200}) {
            status=denied;
            IOException failure=assertThrows(IOException.class,this::transfer);
            assertEquals(denied==403?"下载未授权":"请重新登录",ComicOffline.failureMessage(failure));
            assertNull(saved());
            assertEquals(0,requests);
        }
        assertEquals(3,checks);
    }

    @Test public void recheckDownloadPermissionBeforeReplacingSavedEdition() throws Exception {
        transfer();
        List<String> old=saved();
        verify(old,Color.RED,Color.BLUE);
        edition="B";
        revokeOnLastPage=true;
        assertThrows(IOException.class,this::transfer);
        assertEquals(4,checks);
        assertEquals(4,requests);
        verify(saved(),Color.RED,Color.BLUE);
        assertThrows(IOException.class,this::transfer);
        assertEquals(4,requests);
        status=206;
        revokeOnLastPage=false;
        transfer();
        assertEquals(7,checks);
        assertEquals(4,requests);
        verify(saved(),Color.BLUE,Color.RED);
        verify(old,Color.RED,Color.BLUE);
    }

    @Test public void updatingFileDuringTransferInvalidatesEveryOrdinalCheckpoint() throws Exception {
        transfer();
        edition="B";
        changeAfterLastPage="C";
        IOException changed=assertThrows(IOException.class,this::transfer);
        assertEquals("书库内容已更新",changed.getMessage());
        verify(saved(),Color.RED,Color.BLUE);
        changeAfterLastPage="";
        transfer();
        assertEquals(6,requests);
        verify(saved(),Color.GREEN,Color.WHITE);
    }

    @Test public void absentRevisionForcesFreshPagesAfterInterruption() throws Exception {
        omitRevision=true;
        failSecond=true;
        assertThrows(IOException.class,this::transfer);
        assertNull(saved());
        failSecond=false;
        edition="B";
        transfer();
        assertEquals(4,requests);
        verify(saved(),Color.BLUE,Color.RED);
    }
}
