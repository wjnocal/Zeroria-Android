package com.wjnocal.novelreader.sync;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import okhttp3.*;
import okio.Buffer;
import static org.junit.Assert.*;

public class ComicDavTest {
    @Test public void stagedUploadAndRestoreWithoutLiveAccount() throws Exception{
        Map<String,byte[]> server=new HashMap<>();
        OkHttpClient transport=new OkHttpClient.Builder().addInterceptor(chain->{
            Request req=chain.request();
            String key=req.url().encodedPath();
            int code=200;
            byte[] body=new byte[0];
            switch(req.method()){
                case "PROPFIND":code=207;break;
                case "PUT":
                    Buffer buffer=new Buffer();
                    req.body().writeTo(buffer);
                    server.put(key,buffer.readByteArray());
                    code=201;break;
                case "MOVE":
                    String dest=HttpUrl.get(req.header("Destination")).encodedPath();
                    server.put(dest,server.remove(key));code=201;break;
                case "GET":body=server.get(key);break;
                default:throw new AssertionError(req.method());
            }
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("test").code(code)
                    .body(ResponseBody.create(body,MediaType.get("application/json"))).build();
        }).build();
        SyncPreferences.Config cfg=new SyncPreferences.Config();
        cfg.url="https://dav.invalid/";
        WebDavClient dav=new WebDavClient(cfg,null,transport);
        dav.testConnection();
        String path="NovelReaderSync/manifest.json";
        byte[] payload="{\"books\":[{\"publicComic\":{\"source\":\"pixiv\",\"id\":\"123\"},\"currentPageIndex\":3}]}".getBytes(StandardCharsets.UTF_8);
        dav.putAtomic(path,payload,null);
        assertEquals(1,server.size());
        assertArrayEquals(payload,dav.getBytes(path));
    }
}
