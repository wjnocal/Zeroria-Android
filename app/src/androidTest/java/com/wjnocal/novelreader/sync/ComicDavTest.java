package com.wjnocal.novelreader.sync;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import okhttp3.*;
import okio.Buffer;
import static org.junit.Assert.*;

public class ComicDavTest {
    private static final String COMICS = "NovelReaderSync/comics.json";
    private static final byte[] OLD = "{\"revision\":1}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW = "{\"revision\":2}".getBytes(StandardCharsets.UTF_8);

    /** All requests terminate in the interceptor, including failed and conflicting writes. */
    private static final class ManifestServer {
        byte[] stored;
        int reads, writes;
        int putStatus = 204;
        boolean discard;
        String match, noneMatch;

        WebDavClient client() {
            OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request request = chain.request();
                assertEquals("/" + COMICS, request.url().encodedPath());
                int status;
                byte[] body = new byte[0];
                if ("GET".equals(request.method())) {
                    reads++;
                    status = stored == null ? 404 : 200;
                    if (stored != null) body = stored;
                } else {
                    assertEquals("PUT", request.method());
                    writes++;
                    match = request.header("If-Match");
                    noneMatch = request.header("If-None-Match");
                    status = putStatus;
                    if (("*".equals(noneMatch) && stored != null)
                            || (match != null && !"\"v1\"".equals(match))) status = 412;
                    if (status == 204 && !discard) {
                        Buffer buffer = new Buffer();
                        request.body().writeTo(buffer);
                        stored = buffer.readByteArray();
                    }
                }
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .message("test").code(status)
                        .body(ResponseBody.create(body, MediaType.get("application/json"))).build();
            }).build();
            SyncPreferences.Config config = new SyncPreferences.Config();
            config.url = "https://dav.invalid/";
            return new WebDavClient(config, null, transport);
        }
    }

    private static void expectConflict(WebDavClient client, String tag, byte[] previous) throws Exception {
        try {
            client.putManifest(COMICS, NEW, tag, previous);
            fail("A competing or unconfirmed write must not count as success");
        } catch (WebDavClient.ConcurrentSyncException expected) {
            // The repository will fetch and merge both manifests again.
        }
    }

    @Test public void manifestCreationAndUpdatesUseDestinationPreconditions() throws Exception {
        ManifestServer server = new ManifestServer();
        WebDavClient dav = server.client();
        dav.putManifest(COMICS, OLD, null, null);
        assertEquals("*", server.noneMatch);
        assertNull(server.match);
        assertEquals(1, server.reads);
        expectConflict(dav, null, null);
        expectConflict(dav, "\"stale\"", OLD);
        assertArrayEquals(OLD, server.stored);
        dav.putManifest(COMICS, NEW, "\"v1\"", OLD);
        assertEquals("\"v1\"", server.match);
        assertNull(server.noneMatch);
        assertArrayEquals(NEW, server.stored);
        assertEquals(2, server.reads);
    }

    @Test public void weakOrAbsentTagChecksThePreviousBytesAndVerifiesTheWrite() throws Exception {
        for (String tag : new String[]{null, "W/\"v1\""}) {
            ManifestServer server = new ManifestServer();
            WebDavClient dav = server.client();
            server.stored = NEW;
            expectConflict(dav, tag, OLD);
            assertEquals(0, server.writes);
            server.stored = OLD;
            server.discard = true;
            expectConflict(dav, tag, OLD);
            assertArrayEquals(OLD, server.stored);
            server.discard = false;
            dav.putManifest(COMICS, NEW, tag, OLD);
            assertNull(server.match);
            assertArrayEquals(NEW, server.stored);
            assertEquals(5, server.reads);
        }
    }

    @Test public void failedManifestPutDoesNotProceedToVerification() throws Exception {
        ManifestServer server = new ManifestServer();
        server.putStatus = 503;
        try {
            server.client().putManifest(COMICS, NEW, null, null);
            fail("Rejected manifest");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("503"));
            assertEquals(0, server.reads);
            assertNull(server.stored);
        }
    }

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
