package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;

/** Two independent Room stores + the real DAV client. No request leaves the interceptor. */
public final class CloudSessionTest {
    private static final String ROOT = "/" + SyncRepository.ROOT;
    private static final String EVENTS = ROOT + "v2/events/";
    private static final String OBJECTS = ROOT + "objects/";
    private static final String V1 = ROOT + "manifest.json";
    private final Server server = new Server();
    private Device a, b;

    private static final class Server {
        final Map<String, byte[]> files = new HashMap<>();
        final Set<String> folders = new HashSet<>();
        final Set<String> downloadedObjects = new HashSet<>();
        int listings, objectReads, eventWrites;
        boolean offline, loseNextEventResponse;
        Runnable afterWrite, onList;

        final OkHttpClient transport = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            assertEquals("cloud-test.invalid", request.url().host());
            if (offline) throw new IOException("Test server is offline");
            String path = request.url().encodedPath();
            assertTrue(path.equals("/") || path.startsWith(ROOT));
            byte[] body = new byte[0];
            int code;
            switch (request.method()) {
                case "MKCOL":
                    code = folders.add(path) ? 201 : 405;
                    break;
                case "HEAD":
                    code = folders.contains(path) || files.containsKey(path) ? 200 : 404;
                    break;
                case "PROPFIND":
                    StringBuilder xml = new StringBuilder("<D:multistatus xmlns:D=\"DAV:\">");
                    href(xml, path);
                    if ("1".equals(request.header("Depth"))) {
                        assertEquals(EVENTS, path);
                        listings++;
                        if (onList != null) onList.run();
                        for (String file : files.keySet()) {
                            if (file.startsWith(EVENTS)) href(xml, file);
                        }
                    } else assertEquals("0", request.header("Depth"));
                    body = xml.append("</D:multistatus>").toString().getBytes(StandardCharsets.UTF_8);
                    code = 207;
                    break;
                case "GET":
                    if (path.startsWith(OBJECTS)) {
                        objectReads++;
                        downloadedObjects.add(path);
                    }
                    if (files.containsKey(path)) {
                        code = 200;
                        body = files.get(path);
                    } else code = 404;
                    break;
                case "PUT":
                    assertTrue("Unexpected write " + path, path.startsWith(EVENTS) || path.startsWith(OBJECTS));
                    if (path.startsWith(EVENTS)) {
                        assertEquals("*", request.header("If-None-Match"));
                        eventWrites++;
                    }
                    if (files.containsKey(path) && "*".equals(request.header("If-None-Match"))) {
                        code = 412;
                    } else {
                        Buffer data = new Buffer();
                        request.body().writeTo(data);
                        files.put(path, data.readByteArray());
                        if (path.startsWith(EVENTS) && afterWrite != null) {
                            Runnable callback = afterWrite;
                            afterWrite = null;
                            callback.run();
                        }
                        if (path.startsWith(EVENTS) && loseNextEventResponse) {
                            loseNextEventResponse = false;
                            throw new IOException("Test connection lost after accepting the event");
                        }
                        code = 201;
                    }
                    break;
                case "MOVE":
                    assertTrue(path.startsWith(OBJECTS));
                    HttpUrl to = HttpUrl.parse(request.header("Destination"));
                    assertNotNull(to);
                    assertEquals(request.url().host(), to.host());
                    assertTrue(to.encodedPath().startsWith(OBJECTS));
                    assertTrue(files.containsKey(path));
                    files.put(to.encodedPath(), files.remove(path));
                    code = 201;
                    break;
                case "DELETE":
                    assertTrue(path.startsWith(OBJECTS) && path.contains(".cache-"));
                    files.remove(path);
                    code = 204;
                    break;
                default: throw new AssertionError(request.method());
            }
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(code).message("memory").body(ResponseBody.create(body,
                            MediaType.get(code == 207 ? "application/xml" : "application/octet-stream"))).build();
        }).build();

        private static void href(StringBuilder xml, String path) {
            xml.append("<D:response><D:href>").append(path)
                    .append("</D:href><D:propstat><D:prop/><D:status>HTTP/1.1 200 OK</D:status>")
                    .append("</D:propstat></D:response>");
        }

        int objects() {
            int n = 0;
            for (String path : files.keySet()) if (path.startsWith(OBJECTS) && path.endsWith(".zip")) n++;
            return n;
        }
    }

    private static final class Device extends ContextWrapper {
        final String tag = "session-test-" + UUID.randomUUID();
        final File root;
        final Set<String> prefs = new HashSet<>();
        final AppDatabase db;
        final SyncRepository repo;
        final WebDavClient client;
        final SyncCancellationToken token = new SyncCancellationToken();
        boolean wifi = true;

        Device(Server server) {
            super(InstrumentationRegistry.getInstrumentation().getTargetContext());
            root = new File(super.getCacheDir(), tag);
            assertTrue(root.mkdir());
            db = Room.inMemoryDatabaseBuilder(getBaseContext(), AppDatabase.class).build();
            repo = new SyncRepository(this, db);
            SyncPreferences.Config config = new SyncPreferences.Config();
            config.url = "https://cloud-test.invalid/";
            client = new WebDavClient(config, token, server.transport);
        }

        @Override public Context getApplicationContext() { return this; }
        @Override public File getFilesDir() { return root; }
        @Override public File getCacheDir() { return root; }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            prefs.add(tag + name);
            return super.getSharedPreferences(tag + name, Context.MODE_PRIVATE);
        }

        JSONObject run(String action, Object... pairs) throws Exception {
            JSONObject args = new JSONObject();
            for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
            CloudSession session = new CloudSession(this, repo, client, token,
                    getSharedPreferences("dav2", MODE_PRIVATE), new File(root, "event-cache"), wifi);
            return session.run(action, args);
        }

        CloudOutbox outbox() throws Exception {
            return new CloudOutbox(getSharedPreferences("dav2", MODE_PRIVATE));
        }

        BookEntity novel(int number) throws Exception {
            File folder = new File(root, "fixture-" + number);
            assertTrue(folder.mkdirs());
            File text = new File(folder, "book.txt");
            try (FileWriter out = new FileWriter(text)) { out.write("独立测试正文 " + number); }
            BookEntity book = new BookEntity();
            book.title = "测试小说 " + number;
            book.author = "测试作者";
            book.category = "未分类";
            book.fileType = "txt";
            book.storageDirPath = folder.getAbsolutePath();
            book.originalFilePath = text.getAbsolutePath();
            book.totalChapters = 4;
            book.createdAt = book.updatedAt = book.syncUpdatedAt = 123L;
            book.id = db.bookDao().insert(book);
            List<ChapterEntity> chapters = new ArrayList<>();
            for (int i = 0; i < book.totalChapters; i++) {
                ChapterEntity chapter = new ChapterEntity();
                chapter.bookId = book.id;
                chapter.chapterIndex = i;
                chapter.title = "第 " + (i + 1) + " 章";
                chapter.contentPath = text.getAbsolutePath();
                chapters.add(chapter);
            }
            db.chapterDao().insertAll(chapters);
            return book;
        }

        BookEntity find(String id) { return db.bookDao().getBySyncId(id); }

        void readChapter(String id, int index) {
            db.bookDao().updateReadingProgress(find(id).id, index, 0, 0, 0, System.currentTimeMillis());
        }

        void close() {
            db.close();
            BookArchive.deleteRecursively(root);
            for (String name : prefs) getBaseContext().deleteSharedPreferences(name);
        }
    }

    @Before public void setup() {
        a = new Device(server);
        b = new Device(server);
    }

    @After public void teardown() {
        if (a != null) a.close();
        if (b != null) b.close();
    }

    private static JSONArray ids(Object... values) {
        JSONArray ids = new JSONArray();
        for (Object value : values) ids.put(String.valueOf(value));
        return ids;
    }

    private static JSONObject row(JSONObject result, String array, String id) throws Exception {
        JSONArray list = result.getJSONArray(array);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            if (id.equals(item.optString("id"))) return item;
        }
        throw new AssertionError("Missing " + id + " in " + array);
    }

    @Test public void offlineManualUploadSurvivesSessionRestartAndWaitsForWifiOnlyOnce() throws Exception {
        a.run("enable");
        BookEntity book = a.novel(10);
        server.offline = true;
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThrows(IOException.class, () -> a.run("upload", "ids", ids(book.id), "mode", "once"));
        }
        String id = a.db.bookDao().getById(book.id).syncId;
        assertFalse(id.isEmpty());
        assertEquals(1, a.outbox().size());
        assertEquals("once", a.outbox().mode(id));
        server.offline = false;
        a.wifi = false;
        assertTrue(a.run("automatic").getBoolean("waitingWifi"));
        assertEquals(1, a.outbox().size());
        assertEquals(0, server.objects());
        a.wifi = true;
        JSONObject result = a.run("automatic");
        assertEquals(0, a.outbox().size());
        assertEquals(1, server.objects());
        assertFalse(row(result, "books", id).getBoolean("selected"));
        int writes = server.eventWrites;
        a.readChapter(id, 2);
        JSONObject again = a.run("sync");
        assertEquals(0, row(again, "books", id).getInt("chapter"));
        assertEquals(2, a.find(id).currentChapterIndex);
        assertEquals(writes, server.eventWrites);
    }

    @Test public void acceptedUploadWithLostResponseReplaysSelectionWithoutDuplicatingBook() throws Exception {
        a.run("enable");
        BookEntity book = a.novel(11);
        server.loseNextEventResponse = true;
        assertThrows(IOException.class, () -> a.run("upload", "ids", ids(book.id), "mode", "sync"));
        String id = a.db.bookDao().getById(book.id).syncId;
        assertEquals("sync", a.outbox().mode(id));
        assertEquals(1, server.objects());
        JSONObject resumed = a.run("sync");
        assertEquals(1, resumed.getJSONArray("books").length());
        assertTrue(row(resumed, "books", id).getBoolean("selected"));
        assertEquals(0, a.outbox().size());
        int writes = server.eventWrites;
        a.run("automatic");
        assertEquals(writes, server.eventWrites);
        assertEquals(1, server.objects());
        CloudLedger remote = new CloudLedger(new CloudDav(a.client, a.token).read(new File(a.root, "audit")));
        int published = 0;
        for (JSONObject event : remote.events) {
            if (id.equals(event.getString("target")) && event.getJSONObject("data").has("content")) published++;
        }
        assertEquals(1, published);
    }

    @Test public void pendingDownloadsRemainOneTimeAndStoppingCancelsAnOutstandingCopy() throws Exception {
        a.run("enable");
        String me = b.run("enable").getString("me");
        BookEntity first = a.novel(12), second = a.novel(13);
        a.run("upload", "ids", ids(first.id, second.id), "mode", "once");
        String keep = a.db.bookDao().getById(first.id).syncId;
        String cancel = a.db.bookDao().getById(second.id).syncId;
        b.wifi = false;
        int reads = server.objectReads;
        assertTrue(b.run("download", "ids", ids(keep, cancel)).getBoolean("waitingWifi"));
        assertEquals(2, b.outbox().size());
        assertEquals("download", b.outbox().mode(keep));
        b.run("select", "device", me, "ids", ids(cancel), "mode", "off");
        assertEquals(1, b.outbox().size());
        assertEquals("download", b.outbox().mode(keep));
        assertTrue(b.run("automatic").getBoolean("waitingWifi"));
        assertEquals(reads, server.objectReads);
        assertTrue(b.db.bookDao().getAll().isEmpty());
        b.wifi = true;
        JSONObject completed = b.run("sync");
        assertEquals(0, b.outbox().size());
        assertNotNull(b.find(keep));
        assertNull(b.find(cancel));
        assertFalse(row(completed, "books", keep).getBoolean("selected"));
        b.run("download", "ids", ids(keep));
        b.run("automatic");
        assertEquals(0, b.outbox().size());
        assertEquals(1, b.db.bookDao().getAll().size());
        assertEquals(reads + 1, server.objectReads);
    }

    @Test public void excludeDropsPendingUploadUntilAnExplicitNewRequest() throws Exception {
        a.run("enable");
        BookEntity book = a.novel(14);
        a.wifi = false;
        a.run("upload", "ids", ids(book.id), "mode", "sync");
        String id = a.db.bookDao().getById(book.id).syncId;
        assertEquals("sync", a.outbox().mode(id));
        JSONObject excluded = a.run("exclude", "ids", ids(book.id));
        assertTrue(row(excluded, "local", id).getBoolean("excluded"));
        assertEquals(0, a.outbox().size());
        a.wifi = true;
        assertEquals(0, a.run("automatic").getJSONArray("books").length());
        assertEquals(0, server.objects());
        assertTrue(new File(book.originalFilePath).isFile());
        a.wifi = false;
        assertTrue(a.run("upload", "ids", ids(book.id), "mode", "sync").getBoolean("waitingWifi"));
        a.wifi = true;
        JSONObject included = a.run("automatic");
        assertFalse(row(included, "local", id).getBoolean("excluded"));
        assertTrue(row(included, "books", id).getBoolean("selected"));
        assertEquals(1, server.objects());
        assertEquals(0, a.outbox().size());
    }

    @Test public void restoringBooksOnAnotherPhoneCannotCloneIdentityOrQueuedCopies() throws Exception {
        String first = CloudSync.localStoreName(a, "account");
        SharedPreferences settings = a.getSharedPreferences(first, Context.MODE_PRIVATE);
        String id = CloudSync.device(settings);
        assertTrue(settings.edit().putBoolean("enabled", true).putString("outbox", "{\"book\":\"once\"}").commit());
        assertEquals(first, CloudSync.localStoreName(a, "account"));
        assertNotEquals(first, CloudSync.localStoreName(a, "different-account"));
        // Emulate a restore which contains the old account files but not the install key.
        assertTrue(a.getSharedPreferences("dav2_installation", Context.MODE_PRIVATE).edit().remove("key").commit());
        String second = CloudSync.localStoreName(a, "account");
        assertNotEquals(first, second);
        SharedPreferences restored = a.getSharedPreferences(second, Context.MODE_PRIVATE);
        assertNotEquals(id, CloudSync.device(restored));
        assertFalse(restored.getBoolean("enabled",false));
        assertEquals(0, new CloudOutbox(restored).size());
        assertEquals(1, new CloudOutbox(settings).size());
    }

    @Test public void cancelledUploadIsNeverReplayed() throws Exception {
        a.run("enable");
        BookEntity novel = a.novel(17);
        server.onList = a.token::cancel;
        assertThrows(InterruptedException.class, () -> a.run("upload", "ids", ids(novel.id), "mode", "once"));
        assertEquals(0, a.outbox().size());
        assertEquals(0, server.objects());
    }

    @Test public void offlineQueueCanBeClearedWithoutDiscardingReadingChanges() throws Exception {
        a.run("enable");
        BookEntity book = a.novel(18);
        a.run("upload", "ids", ids(book.id), "mode", "sync");
        String id = a.db.bookDao().getById(book.id).syncId;
        a.readChapter(id, 2);
        BookEntity other = a.novel(19);
        server.offline = true;
        assertThrows(IOException.class, () -> a.run("upload", "ids", ids(other.id), "mode", "once"));
        assertEquals(1, a.run("local").getInt("pendingCopies"));
        assertEquals(0, a.run("clearQueue").getInt("pendingCopies"));
        server.offline = false;
        JSONObject synced = a.run("sync");
        assertEquals(1, synced.getJSONArray("books").length());
        assertEquals(2, row(synced, "books", id).getInt("chapter"));
        assertNotNull(a.db.bookDao().getById(other.id));
    }

    @Test public void firstUploadDoesNotSwallowEditsMadeWhileSending() throws Exception {
        a.run("enable");
        BookEntity book = a.novel(20);
        server.afterWrite = () -> a.db.bookDao().updateReadingProgress(book.id, 2, 0, 0, 0, System.currentTimeMillis());
        a.run("upload", "ids", ids(book.id), "mode", "sync");
        String id = a.db.bookDao().getById(book.id).syncId;
        assertThrows(IllegalStateException.class, () -> a.run("removeLocal", "ids", ids(id)));
        assertEquals(2, row(a.run("sync"), "books", id).getInt("chapter"));
    }

    @Test public void unsyncedProgressProtectsCopyFromAllDeviceDeletion() throws Exception {
        String me = a.run("enable").getString("me");
        a.run("device", "device", me, "options", new JSONObject().put("progress", false));
        BookEntity book = a.novel(21);
        a.run("upload", "ids", ids(book.id), "mode", "sync");
        String id = a.db.bookDao().getById(book.id).syncId;
        a.readChapter(id, 2);
        assertThrows(IllegalStateException.class, () -> a.run("removeLocal", "ids", ids(id)));
        JSONObject removed = a.run("trash", "ids", ids(id), "all", true);
        assertTrue(removed.getString("message").contains("已保留副本"));
        assertEquals(2, a.find(id).currentChapterIndex);
    }

    @Test public void onAccountReturnOtherAccountsBooksAreNotNewArrivals() throws Exception {
        String me = a.run("enable").getString("me");
        a.run("device", "device", me, "options", new JSONObject().put("newBooks", true));
        BookEntity before = a.novel(22);
        CloudSync.excludeExisting(a.getSharedPreferences("dav2", Context.MODE_PRIVATE), a.repo);
        BookEntity after = a.novel(23);
        JSONObject synced = a.run("automatic");
        assertEquals(1, synced.getJSONArray("books").length());
        assertEquals(after.title, synced.getJSONArray("books").getJSONObject(0).getString("title"));
        assertNotNull(a.db.bookDao().getById(before.id));
    }

    private static JSONObject futureComic(String id) throws Exception {
        return new JSONObject().put("syncId",id).put("title","新客户端专用")
                .put("fileType","remote-manga").put("totalChapters",1).put("updatedAt",200)
                .put("publicComic",new JSONObject().put("source","future-press").put("id","12")
                        .put("v3",new JSONObject().put("translation","episode:cn")));
    }

    private static String append(CloudDav dav,CloudLedger log,String author,String type,
                                 String target,JSONObject patch) throws Exception {
        JSONObject event=log.event(author,type,target,patch);
        dav.append(event);
        log.apply(event);
        return event.getString("id");
    }

    @Test public void futureRecordsNeverOverwriteExistingBooksOrBlockRegularCopies() throws Exception {
        String first=a.run("enable").getString("me");
        String second=b.run("enable").getString("me");
        BookEntity one=a.novel(61),two=a.novel(62);
        a.run("upload","mode","sync","ids",ids(one.id,two.id));
        String protectedId=a.db.bookDao().getById(one.id).syncId;
        String regular=a.db.bookDao().getById(two.id).syncId;
        CloudDav dav=new CloudDav(a.client,a.token);
        CloudLedger log=new CloudLedger(dav.read(new File(a.root,"ahead")));
        JSONObject patch=new JSONObject().put("id",protectedId).put("title","新客户端专用")
                .put("fileType","remote-manga").put("comic",true).put("archive",false)
                .put("content",futureComic(protectedId)).put("progress",new JSONObject().put("currentChapterIndex",8));
        String revision=append(dav,log,first,"book",protectedId,patch);
        append(dav,log,first,"select",second,new JSONObject().put("ids",ids(protectedId,regular)).put("on",true));
        int writes=server.eventWrites;
        JSONObject result=b.run("sync");
        assertEquals(1,result.getJSONArray("books").length());
        assertNotNull(b.find(regular));
        assertNull(b.find(protectedId));
        b.run("download","ids",ids(protectedId));
        assertEquals(0,b.outbox().size());
        a.run("upload","ids",ids(one.id),"mode","sync");
        assertEquals(0,a.outbox().size());
        a.run("trash","ids",ids(protectedId),"all",true);
        a.run("removeLocal","ids",ids(protectedId));
        a.run("revert","id",revision);
        assertEquals(writes,server.eventWrites);
        assertEquals(one.title,a.find(protectedId).title);
        assertEquals(0,a.find(protectedId).currentChapterIndex);
        assertTrue(CloudLedger.ids(log.devices.get(second).getJSONArray("ids")).contains(protectedId));

        // A future client deleted its copy on all devices. The old local book remains recoverable.
        append(dav,log,second,"trash",protectedId,new JSONObject().put("all",true));
        writes=server.eventWrites;
        a.run("automatic");
        a.run("restore","ids",ids(protectedId));
        assertNotNull(a.find(protectedId));
        assertEquals(writes,server.eventWrites);
        CloudLedger after=new CloudLedger(dav.read(new File(a.root,"after")));
        assertTrue(after.tombs.containsKey(protectedId));
        assertEquals(CloudLedger.digest(patch.getJSONObject("content")),
                CloudLedger.digest(after.books.get(protectedId).getJSONObject("content")));
    }

    @Test public void selectiveMigrationSkipsUnknownLegacyCatalogAndItsStaleAlias() throws Exception {
        BookEntity normal=a.novel(63);
        normal.syncId="v1-known";
        a.db.bookDao().update(normal);
        JSONObject main=a.repo.buildManifest(a.client,a.token,null);
        main.getJSONArray("books").put(new JSONObject(main.getJSONArray("books").getJSONObject(0).toString())
                .put("syncId","future").put("updatedAt",999));
        JSONObject sidecar=new JSONObject().put("schema",1)
                .put("books",new JSONArray().put(futureComic("future"))).put("tombstones",new JSONArray());
        byte[] before=sidecar.toString().getBytes(StandardCharsets.UTF_8);
        server.files.put(V1,main.toString().getBytes(StandardCharsets.UTF_8));
        server.files.put(ROOT+"comics.json",before.clone());
        b.run("enable");
        JSONArray choices=b.run("preview").getJSONArray("legacy");
        assertEquals(1,choices.length());
        assertEquals(normal.syncId,choices.getJSONObject(0).getString("id"));
        b.run("migrate","ids",ids("future",normal.syncId));
        CloudLedger after=new CloudLedger(new CloudDav(b.client,b.token).read(new File(b.root,"check")));
        assertTrue(after.books.containsKey(normal.syncId));
        assertFalse(after.books.containsKey("future"));
        assertArrayEquals(before,server.files.get(ROOT+"comics.json"));
    }

    @Test public void laterLegacySidecarTombstonesSuppressBooksAndOnlyOlderAnnotations() throws Exception {
        BookEntity gone = a.novel(15), kept = a.novel(16);
        gone.syncId = UUID.randomUUID().toString();
        kept.syncId = UUID.randomUUID().toString();
        a.db.bookDao().update(gone);
        a.db.bookDao().update(kept);
        JSONObject main = a.repo.buildManifest(a.client, a.token, null);
        main.getJSONArray("notes").put(new JSONObject().put("syncId", "old-note")
                .put("bookSyncId", kept.syncId).put("updatedAt", 8L));
        main.getJSONArray("bookmarks").put(new JSONObject().put("syncId", "new-mark")
                .put("bookSyncId", kept.syncId).put("updatedAt", 10L));
        JSONArray deleted = new JSONArray()
                .put(new JSONObject().put("type", "book").put("syncId", gone.syncId).put("deletedAt", gone.syncUpdatedAt))
                .put(new JSONObject().put("type", "note").put("syncId", "old-note").put("deletedAt", 9L))
                .put(new JSONObject().put("type", "bookmark").put("syncId", "new-mark").put("deletedAt", 9L));
        JSONObject sidecar = new JSONObject().put("schema", 1).put("books", new JSONArray()).put("tombstones", deleted);
        byte[] legacy = main.toString().getBytes(StandardCharsets.UTF_8);
        byte[] comics = sidecar.toString().getBytes(StandardCharsets.UTF_8);
        server.files.put(V1, legacy.clone());
        server.files.put(ROOT + "comics.json", comics.clone());
        b.run("enable");
        JSONArray candidates = b.run("preview").getJSONArray("legacy");
        assertEquals(1, candidates.length());
        assertEquals(kept.syncId, candidates.getJSONObject(0).getString("id"));
        b.run("migrate", "ids", ids(gone.syncId, kept.syncId));
        CloudLedger ledger = new CloudLedger(new CloudDav(b.client, b.token).read(new File(b.root, "audit")));
        assertFalse(ledger.books.containsKey(gone.syncId));
        JSONObject imported = ledger.books.get(kept.syncId);
        assertEquals(0, imported.getJSONArray("notes").length());
        assertEquals("new-mark", imported.getJSONArray("bookmarks").getJSONObject(0).getString("syncId"));
        assertArrayEquals(legacy, server.files.get(V1));
        assertArrayEquals(comics, server.files.get(ROOT + "comics.json"));
    }

    @Test public void hundredCloudBooksOnlyThreeDownloadedAndOtherNinetySevenStayIntact() throws Exception {
        a.run("enable");
        JSONArray localIds = new JSONArray();
        a.db.runInTransaction(() -> {
            for (int i = 0; i < 100; i++) localIds.put(Long.toString(a.novel(i).id));
            return null;
        });
        JSONObject uploaded = a.run("upload", "ids", localIds, "mode", "once");
        assertEquals(100, uploaded.getJSONArray("books").length());
        assertEquals(100, server.objects());
        CloudDav inspect = new CloudDav(a.client, a.token);
        File auditCache = new File(a.root, "audit");
        CloudLedger before = new CloudLedger(inspect.read(auditCache));
        assertEquals(100, before.books.size());
        assertTrue(before.tombs.isEmpty());
        Map<String, byte[]> payloads = new HashMap<>();
        for (JSONObject entry : before.books.values()) {
            String hash = entry.getJSONObject("content").getString("contentHash");
            String path = OBJECTS + hash + ".zip";
            assertNotNull(server.files.get(path));
            payloads.put(path, server.files.get(path).clone());
        }
        assertEquals(100, payloads.size());
        server.downloadedObjects.clear();
        int reads = server.objectReads;
        JSONObject registered = b.run("enable");
        assertEquals(100, registered.getJSONArray("books").length());
        assertTrue(b.db.bookDao().getAll().isEmpty());
        assertEquals(reads, server.objectReads);
        JSONArray chosen = new JSONArray();
        Set<String> expectedPaths = new HashSet<>();
        for (int index : new int[]{0, 49, 99}) {
            String id = registered.getJSONArray("books").getJSONObject(index).getString("id");
            chosen.put(id);
            expectedPaths.add(OBJECTS + before.books.get(id).getJSONObject("content").getString("contentHash") + ".zip");
        }
        b.run("select", "device", registered.getString("me"), "ids", chosen, "mode", "sync");
        b.run("sync");
        JSONObject result = b.run("sync");
        assertEquals(3, b.db.bookDao().getAll().size());
        assertEquals(3, result.getJSONArray("local").length());
        assertEquals(100, result.getJSONArray("books").length());
        assertEquals(expectedPaths, server.downloadedObjects);
        assertEquals(reads + 3, server.objectReads);
        CloudLedger after = new CloudLedger(inspect.read(auditCache));
        assertTrue(after.tombs.isEmpty());
        assertEquals(before.books.keySet(), after.books.keySet());
        Set<String> selected = CloudLedger.ids(chosen);
        int retained = 0;
        for (Map.Entry<String, JSONObject> entry : before.books.entrySet()) {
            String id = entry.getKey();
            JSONObject item = row(result, "books", id);
            assertEquals(selected.contains(id), item.getBoolean("selected"));
            if (selected.contains(id)) {
                assertEquals(4, b.db.chapterDao().countForBook(b.find(id).id));
            } else {
                assertNull(b.find(id));
                assertEquals(CloudLedger.digest(entry.getValue()), CloudLedger.digest(after.books.get(id)));
                retained++;
            }
        }
        assertEquals(97, retained);
        for (Map.Entry<String, byte[]> payload : payloads.entrySet()) {
            assertArrayEquals(payload.getValue(), server.files.get(payload.getKey()));
        }
    }

    private static String latestRevision(JSONObject state, String id) throws Exception {
        JSONArray history = state.getJSONArray("history");
        for (int i = 0; i < history.length(); i++) {
            JSONObject item = history.getJSONObject(i);
            if (id.equals(item.optString("bookId"))) return item.getString("id");
        }
        throw new AssertionError("No history for " + id);
    }

    @Test public void offlineConflictLocalChoiceRollbackAndUndoPreserveAllLegacyBytes() throws Exception {
        Map<String, byte[]> legacy = new HashMap<>();
        legacy.put(V1, "{\"schema\":1,\"books\":[],\"profile\":{\"name\":\"旧版\"}}".getBytes(StandardCharsets.UTF_8));
        legacy.put(ROOT + "comics.json", "{\"schema\":1,\"books\":[]}".getBytes(StandardCharsets.UTF_8));
        legacy.put(ROOT + "history/previous-manifest.json",
                "{\"schema\":1,\"books\":[],\"updatedAt\":1}".getBytes(StandardCharsets.UTF_8));
        for (Map.Entry<String, byte[]> item : legacy.entrySet()) server.files.put(item.getKey(), item.getValue().clone());
        a.run("enable");
        String second = b.run("enable").getString("me");
        BookEntity source = a.novel(123);
        a.run("upload", "ids", ids(source.id), "mode", "sync");
        String id = a.db.bookDao().getById(source.id).syncId;
        b.run("select", "device", second, "ids", ids(id), "mode", "sync");
        a.readChapter(id, 1);
        b.readChapter(id, 3);
        String revisionA = latestRevision(a.run("sync"), id);
        assertTrue(row(b.run("sync"), "books", id).getBoolean("conflict"));
        JSONObject chosen = b.run("resolve", "id", id, "remote", false);
        String revisionB = latestRevision(chosen, id);
        assertNotEquals(revisionA, revisionB);
        assertFalse(row(chosen, "books", id).getBoolean("conflict"));
        a.run("sync");
        assertEquals(3, a.find(id).currentChapterIndex);
        assertEquals(3, b.find(id).currentChapterIndex);
        byte[] first = server.files.get(EVENTS + revisionA + ".json").clone();
        byte[] secondChoice = server.files.get(EVENTS + revisionB + ".json").clone();

        JSONObject rolledBack = a.run("revert", "id", revisionA);
        assertEquals(1, row(rolledBack, "books", id).getInt("chapter"));
        assertNotEquals(revisionA, latestRevision(rolledBack, id));
        a.run("sync");
        b.run("sync");
        assertEquals(1, a.find(id).currentChapterIndex);
        assertEquals(1, b.find(id).currentChapterIndex);
        JSONObject undone = b.run("revert", "id", revisionB);
        assertEquals(3, row(undone, "books", id).getInt("chapter"));
        assertNotEquals(revisionB, latestRevision(undone, id));
        a.run("sync");
        b.run("sync");
        assertEquals(3, a.find(id).currentChapterIndex);
        assertEquals(3, b.find(id).currentChapterIndex);
        assertArrayEquals(first, server.files.get(EVENTS + revisionA + ".json"));
        assertArrayEquals(secondChoice, server.files.get(EVENTS + revisionB + ".json"));
        for (Map.Entry<String, byte[]> item : legacy.entrySet()) assertArrayEquals(item.getValue(), server.files.get(item.getKey()));
    }

    @Test public void hundredLocalBooksOnlyThreePublishedTwoAssignedToOtherDevice() throws Exception {
        List<BookEntity> shelf = new ArrayList<>();
        a.db.runInTransaction(() -> {
            for (int i = 0; i < 100; i++) shelf.add(a.novel(i));
            return null;
        });
        String first = a.run("enable").getString("me");
        String second = b.run("enable").getString("me");
        assertNotEquals(first, second);
        assertEquals(0, server.objects());
        JSONObject sent = a.run("upload", "ids", ids(shelf.get(0).id, shelf.get(49).id, shelf.get(99).id),
                "mode", "sync");
        assertEquals(3, sent.getJSONArray("books").length());
        assertEquals(3, server.objects());
        String one = a.db.bookDao().getById(shelf.get(0).id).syncId;
        String two = a.db.bookDao().getById(shelf.get(49).id).syncId;
        String three = a.db.bookDao().getById(shelf.get(99).id).syncId;
        assertTrue(row(sent, "books", three).getBoolean("selected"));
        b.run("sync");
        assertTrue(b.db.bookDao().getAll().isEmpty());
        a.run("device", "device", second, "options", new JSONObject().put("progress", true)
                .put("category", true).put("pin", true).put("profile", true).put("statistics", true));
        a.run("select", "device", second, "ids", ids(one, two), "mode", "sync");
        JSONObject received = b.run("sync");
        assertEquals(2, received.getJSONArray("devices").length());
        JSONObject options = row(received, "devices", second).getJSONObject("options");
        assertTrue(options.getBoolean("pin"));
        assertFalse(options.getBoolean("profile"));
        assertFalse(options.getBoolean("statistics"));
        assertTrue(row(received, "books", one).getBoolean("selected"));
        assertFalse(row(received, "books", three).getBoolean("selected"));
        assertNotNull(b.find(one));
        assertNotNull(b.find(two));
        assertNull(b.find(three));
        assertEquals(2, b.db.bookDao().getAll().size());
        int reads = server.objectReads;
        b.run("sync");
        a.run("sync");
        assertEquals(reads, server.objectReads);
        assertTrue(server.listings > 0);
        assertEquals(3, server.objects());
        assertEquals(100, a.db.bookDao().getAll().size());
        assertEquals("", a.db.bookDao().getById(shelf.get(36).id).syncId);
        assertFalse(server.files.containsKey(V1));
    }

    @Test public void deleteEverywhereRequiresRestorablePayloadThenRestoresOnlyOnRequest() throws Exception {
        String first = a.run("enable").getString("me");
        String second = b.run("enable").getString("me");
        BookEntity novel = a.novel(4);
        a.run("upload", "ids", ids(novel.id), "mode", "sync");
        BookEntity local = a.db.bookDao().getById(novel.id);
        String id = local.syncId;
        a.run("select", "device", second, "ids", ids(id), "mode", "sync");
        b.run("sync");
        assertNotNull(b.find(id));
        String path = OBJECTS + local.syncContentHash + ".zip";
        byte[] missing = server.files.remove(path);
        assertNotNull(missing);
        int writes = server.eventWrites;
        assertThrows(IllegalStateException.class, () -> a.run("trash", "ids", ids(id), "all", true));
        assertEquals(writes, server.eventWrites);
        assertNotNull(a.find(id));
        assertTrue(new File(local.originalFilePath).isFile());

        server.files.put(path, missing);
        a.run("trash", "ids", ids(id), "all", true);
        b.run("sync");
        assertNull(a.find(id));
        assertNull(b.find(id));
        assertArrayEquals(missing, server.files.get(path));
        a.run("restore", "ids", ids(id));
        assertNull(a.find(id));
        a.run("select", "device", first, "ids", ids(id), "mode", "sync");
        assertEquals(4, a.db.chapterDao().countForBook(a.find(id).id));
        b.run("sync");
        assertNull(b.find(id));
    }

    @Test public void independentEditsMergeButCompetingProgressRequiresConsentAndOffRetainsCopy() throws Exception {
        a.run("enable");
        String second = b.run("enable").getString("me");
        BookEntity book = a.novel(1);
        a.run("upload", "ids", ids(book.id), "mode", "sync");
        String id = a.db.bookDao().getById(book.id).syncId;
        a.run("select", "device", second, "ids", ids(id), "mode", "sync");
        b.run("sync");
        assertNotNull(b.find(id));

        // The two edits are made offline against the same initial revision.
        BookEntity local = a.find(id);
        local.category = "历史";
        a.db.bookDao().update(local);
        b.readChapter(id, 1);
        a.run("sync");
        b.run("sync");
        a.run("sync");
        assertEquals("历史", b.find(id).category);
        assertEquals(1, a.find(id).currentChapterIndex);

        a.readChapter(id, 2);
        b.readChapter(id, 3);
        a.run("sync");
        JSONObject conflict = b.run("sync");
        assertTrue(row(conflict, "books", id).getBoolean("conflict"));
        assertEquals(3, b.find(id).currentChapterIndex);
        b.run("resolve", "id", id, "remote", true);
        assertEquals(2, b.find(id).currentChapterIndex);
        assertFalse(row(b.run("sync"), "books", id).optBoolean("conflict"));

        a.run("select", "device", second, "ids", ids(id), "mode", "off");
        a.readChapter(id, 0);
        a.run("sync");
        JSONObject stopped = b.run("sync");
        assertFalse(row(stopped, "books", id).getBoolean("selected"));
        assertEquals(2, b.find(id).currentChapterIndex);
        assertEquals(0, a.find(id).currentChapterIndex);
    }

    @Test public void oneTimeUploadCloudTrashAndRestoreKeepTheLocalCopy() throws Exception {
        a.run("enable");
        b.run("enable");
        BookEntity original = a.novel(7);
        JSONObject sent = a.run("upload", "ids", ids(original.id), "mode", "once");
        String id = sent.getJSONArray("books").getJSONObject(0).getString("id");
        assertFalse(row(sent, "books", id).getBoolean("selected"));
        a.readChapter(id, 2);
        a.run("sync");
        assertEquals(0, row(b.run("refresh"), "books", id).getInt("chapter"));
        a.run("trash", "ids", ids(id), "all", false);
        JSONObject removed = b.run("refresh");
        assertEquals(0, removed.getJSONArray("books").length());
        assertEquals(1, removed.getJSONArray("trash").length());
        assertEquals(2, a.find(id).currentChapterIndex);
        assertTrue(new File(original.originalFilePath).isFile());
        b.run("restore", "ids", ids(id));
        JSONObject restored = a.run("refresh");
        assertEquals(0, restored.getJSONArray("trash").length());
        assertEquals(0, row(restored, "books", id).getInt("chapter"));
        assertEquals(2, a.find(id).currentChapterIndex);
        assertEquals(1, server.objects());
    }

    @Test public void legacyPreviewAndSelectiveMigrationLeaveTheOriginalManifestUntouched() throws Exception {
        for (int i = 0; i < 2; i++) {
            BookEntity source = a.novel(i);
            source.syncId = UUID.randomUUID().toString();
            a.db.bookDao().update(source);
        }
        // Only the fixture builder seeds the legacy manifest. The transport rejects all legacy writes.
        JSONObject original = a.repo.buildManifest(a.client, a.token, null);
        byte[] bytes = original.toString().getBytes(StandardCharsets.UTF_8);
        server.files.put(V1, bytes.clone());
        b.run("enable");
        int before = server.eventWrites;
        JSONObject preview = b.run("preview");
        assertEquals(2, preview.getJSONArray("legacy").length());
        assertEquals(before, server.eventWrites);
        assertTrue(b.db.bookDao().getAll().isEmpty());
        String picked = preview.getJSONArray("legacy").getJSONObject(0).getString("id");
        b.run("migrate", "ids", ids(picked));
        JSONObject result = b.run("refresh");
        assertEquals(1, result.getJSONArray("books").length());
        assertNotNull(row(result, "books", picked));
        assertArrayEquals(bytes, server.files.get(V1));
        assertEquals(2, server.objects());
        assertEquals(2, a.db.bookDao().getAll().size());
    }
}
