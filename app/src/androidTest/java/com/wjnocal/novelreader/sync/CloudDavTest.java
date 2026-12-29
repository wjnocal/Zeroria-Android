package com.wjnocal.novelreader.sync;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;

/** Every request is answered inside the interceptor. Never use configured accounts or a live DAV. */
public final class CloudDavTest {
    private static final String ROOT = "/dav%20space/a+b/NovelReaderSync/";
    private static final String DIR = ROOT + "v2/events/";
    private static final String A = "aaaaaaaa-1234-4321-b123-000000000001";
    private static final String B = "bbbbbbbb-1234-4321-b123-000000000002";
    private static final String FILE = A + ".json";
    private static final String OTHER = B + ".json";
    private final Map<String, byte[]> objects = new HashMap<>();
    private final Set<String> folders = new HashSet<>();
    private final SyncCancellationToken token = new SyncCancellationToken();
    private CloudDav dav;
    private File cache;
    private String xml;
    private int reads, writes, lists;
    private byte[] competing;
    private boolean discard;

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static JSONObject event(String id) throws Exception {
        return new JSONObject().put("id", id).put("title", "测试 + % 😊")
                .put("at", 1_777_777_777_123L).put("nested", new JSONArray().put(true).put(JSONObject.NULL));
    }

    private static String listing(String... hrefs) {
        StringBuilder result = new StringBuilder("<d:multistatus xmlns:d=\"DAV:\">");
        for (String href : hrefs) {
            result.append("<d:response><d:href>").append(href).append("</d:href>")
                    .append("<d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status>")
                    .append("</d:propstat></d:response>");
        }
        return result.append("</d:multistatus>").toString();
    }

    @Before public void setUp() {
        cache = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(),
                "dav-event-test-" + UUID.randomUUID());
        SyncPreferences.Config config = new SyncPreferences.Config();
        config.url = "https://dav.invalid/dav%20space/a+b/";
        OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            assertEquals("dav.invalid", request.url().host());
            String path = request.url().encodedPath();
            assertTrue(path.startsWith(ROOT));
            assertNull(request.url().query());
            int status;
            byte[] body = new byte[0];
            switch (request.method()) {
                case "MKCOL":
                    assertTrue(path.endsWith("/"));
                    status = folders.add(path) ? 201 : 405;
                    break;
                case "HEAD":
                    status = folders.contains(path) ? 200 : 404;
                    break;
                case "PROPFIND":
                    assertEquals(DIR, path);
                    assertEquals("1", request.header("Depth"));
                    lists++;
                    body = bytes(xml);
                    status = 207;
                    break;
                case "GET":
                    assertTrue(path.equals(DIR + FILE) || path.equals(DIR + OTHER));
                    reads++;
                    status = objects.containsKey(path) ? 200 : 404;
                    if (status == 200) body = objects.get(path);
                    break;
                case "PUT":
                    assertEquals(DIR + FILE, path);
                    assertEquals("*", request.header("If-None-Match"));
                    assertNull(request.header("If-Match"));
                    writes++;
                    if (competing != null) objects.put(path, competing);
                    if (objects.containsKey(path)) {
                        status = 412;
                    } else {
                        Buffer buffer = new Buffer();
                        request.body().writeTo(buffer);
                        if (!discard) objects.put(path, buffer.readByteArray());
                        status = 201;
                    }
                    break;
                default: throw new AssertionError(request.method());
            }
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .message("test").code(status)
                    .body(ResponseBody.create(body, MediaType.get("application/octet-stream"))).build();
        }).build();
        dav = new CloudDav(new WebDavClient(config, token, transport), token);
    }

    @After public void cleanUp() {
        if (cache != null) BookArchive.deleteRecursively(cache);
    }

    @Test public void directoriesAreIdempotentAndAppendNeverReplaces() throws Exception {
        dav.ensure();
        dav.ensure();
        assertEquals(7, folders.size());
        for (String suffix : new String[]{"", "v2/", "v2/events/", "objects/", "history/", "tmp/", "avatars/"}) {
            assertTrue(folders.contains(ROOT + suffix));
        }
        JSONObject item = event(A);
        dav.append(item);
        assertEquals(2, reads);
        dav.append(item);
        assertThrows(IOException.class, () -> dav.append(event(A).put("title", "不同")));
        assertThrows(IOException.class, () -> dav.append(event("../" + A)));
        assertThrows(IOException.class, () -> dav.append(event(A.toUpperCase(java.util.Locale.ROOT))));
        assertEquals(1, writes);
        assertArrayEquals(bytes(item.toString()), objects.get(DIR + FILE));
    }

    @Test public void refusesToPublishRecordsThatCannotBeReplayed() throws Exception {
        JSONObject deep = event(A);
        JSONObject root = deep;
        for (int i = 0; i < 68; i++) {
            JSONObject child = new JSONObject();
            root.put("nested", child);
            root = child;
        }
        assertThrows(IOException.class, () -> dav.append(deep));
        assertEquals(0, writes);
        dav.append(event(A));
        assertEquals(1, writes);
    }

    @Test public void readBackHandlesConcurrentCreationAndLostWrite() throws Exception {
        JSONObject value = event(A);
        competing = bytes(value.toString());
        dav.append(value);
        assertEquals(2, reads);
        objects.clear();
        competing = bytes(event(A).put("title", "另一台设备").toString());
        assertThrows(IOException.class, () -> dav.append(value));
        assertArrayEquals(competing, objects.get(DIR + FILE));
        objects.clear();
        competing = null;
        discard = true;
        assertThrows(IOException.class, () -> dav.append(value));
        assertEquals(3, writes);
    }

    @Test public void onlyListedChildrenAreReadAndVerifiedCacheIsIncremental() throws Exception {
        objects.put(DIR + FILE, bytes(event(A).toString()));
        xml = listing(DIR, "https://dav.invalid" + DIR + "%61" + FILE.substring(1),
                DIR + FILE, DIR + "file.tmp", DIR + "notes.json",
                "https://elsewhere.invalid" + DIR + OTHER, "//elsewhere.invalid" + DIR + OTHER,
                DIR + "child/" + OTHER, DIR + "%2e%2e/" + OTHER, DIR + "%2F" + OTHER,
                DIR + OTHER + "?download", "/" + OTHER);
        List<JSONObject> found = dav.read(cache);
        assertEquals(1, found.size());
        assertEquals(A, found.get(0).getString("id"));
        assertEquals("测试 + % 😊", found.get(0).getString("title"));
        assertEquals(1_777_777_777_123L, found.get(0).getLong("at"));
        assertTrue(found.get(0).getJSONArray("nested").isNull(1));
        assertEquals(1, reads);
        objects.put(DIR + OTHER, bytes(event(B).toString()));
        xml = listing(OTHER, DIR + FILE, OTHER);
        assertEquals(2, dav.read(cache).size());
        assertEquals(2, reads);
        assertEquals(2, lists);
        assertEquals(2, cache.list().length);
        xml = listing(DIR, OTHER);
        assertThrows(IOException.class, () -> dav.read(cache));
        assertEquals(2, reads);
    }

    @Test public void missingCorruptAndMismatchedEventsAreNotCached() throws Exception {
        xml = listing(DIR + FILE);
        assertThrows(IOException.class, () -> dav.read(cache));
        for (String text : new String[]{"{", event(B).toString(), event(A) + " trailing",
                "{\"id\":\"" + A + "\",\"id\":\"" + A + "\"}"}) {
            objects.put(DIR + FILE, bytes(text));
            assertThrows(IOException.class, () -> dav.read(cache));
            assertEquals(0, cache.list().length);
        }
        objects.put(DIR + FILE, bytes(event(A).toString()));
        assertEquals(1, dav.read(cache).size());
        File cached = cache.listFiles()[0];
        try (FileOutputStream out = new FileOutputStream(cached, true)) { out.write(' '); }
        assertThrows(IOException.class, () -> dav.read(cache));
    }

    @Test public void rejectsDtdInvalidDirectoryAndCancelledRequests() throws Exception {
        xml = "<!DOCTYPE multistatus [<!ENTITY bad 'ignored'>]>" + listing(DIR);
        assertThrows(Exception.class, () -> dav.read(cache));
        xml = "<html>login</html>";
        assertThrows(IOException.class, () -> dav.read(cache));
        xml = "<d:multistatus xmlns:d=\"DAV:\"><d:response/></d:multistatus>";
        assertThrows(IOException.class, () -> dav.read(cache));
        token.cancel();
        assertThrows(InterruptedException.class, () -> dav.read(cache));
        assertThrows(InterruptedException.class, () -> dav.append(event(A)));
        assertThrows(InterruptedException.class, dav::ensure);
        assertEquals(3, lists);
        assertEquals(0, reads);
        assertEquals(0, writes);
    }
}
