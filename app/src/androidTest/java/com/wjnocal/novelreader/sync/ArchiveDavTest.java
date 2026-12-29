package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.SyncTombstoneEntity;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.MangaShelf;
import com.wjnocal.novelreader.parser.BookImporter;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import okio.Okio;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Two local storage roots and an in-memory object store. Never contact a real server. */
public final class ArchiveDavTest {
    private static final String MAIN = SyncRepository.ROOT + "manifest.json";

    private static SyncPreferences.Config testConfig() {
        SyncPreferences.Config cfg = new SyncPreferences.Config();
        cfg.url = "https://dav.invalid/";
        return cfg;
    }

    private static final class MemoryClient extends WebDavClient {
        final Map<String, byte[]> objects = new HashMap<>();
        int comicWrites;
        boolean refuseComics;
        String conflict;
        MemoryClient() { super(testConfig(), null); }
        @Override public boolean exists(String path) { return objects.containsKey(path); }
        @Override public String etag(String path) { return null; }
        @Override public byte[] getBytes(String path) { return objects.get(path); }
        @Override public void putAtomic(String path, File file, String tag) throws Exception {
            try (okio.BufferedSource input = Okio.buffer(Okio.source(file))) {
                objects.put(path, input.readByteArray());
            }
        }
        @Override public void download(String path, File target) throws Exception {
            assertTrue(objects.containsKey(path));
            try (FileOutputStream output = new FileOutputStream(target)) {
                output.write(objects.get(path));
            }
        }
        JSONObject read(String path) throws Exception {
            return new JSONObject(new String(objects.get(path), StandardCharsets.UTF_8));
        }
        void replace(String path, JSONObject value) {
            objects.put(path, value.toString().getBytes(StandardCharsets.UTF_8));
        }
        @Override void putManifest(String path, byte[] bytes, String tag, byte[] previous) throws Exception {
            if (ComicManifest.PATH.equals(path)) {
                if (refuseComics) throw new IOException("漫画清单写入失败");
                comicWrites++;
            }
            if (path.equals(conflict)) {
                conflict = null;
                JSONObject other = read(path);
                other.getJSONArray("books").getJSONObject(0)
                        .put("currentPageIndex", 2).put("updatedAt", 200L);
                replace(path, other);
            }
            if (!Arrays.equals(previous, objects.get(path))) throw new ConcurrentSyncException();
            objects.put(path, bytes);
        }
    }

    private static JSONObject publicComic() throws Exception {
        JSONObject chapter = new JSONObject().put("id", "12").put("pages", 5);
        JSONObject catalog = new JSONObject().put("source", "xkcd").put("id", "12")
                .put("chapters", new JSONArray().put(chapter));
        return new JSONObject().put("fileType", MangaShelf.FILE_TYPE).put("syncId", "comic")
                .put("updatedAt", 100L).put("title", "同名").put("currentPageIndex", 1)
                .put("totalChapters", 1).put("contentHash", "").put("publicComic", catalog);
    }

    @Test public void futureCatalogSurvivesMixedMigrationLocalOverwriteAndDeletion() throws Exception {
        MemoryClient server=new MemoryClient();
        JSONObject future=publicComic().put("syncId","future").put("client","v3")
                .put("publicComic",new JSONObject().put("source","future-press")
                        .put("version",7).put("differentDirectory",new JSONArray().put("ep01:de")));
        JSONObject priorTomb=new JSONObject().put("syncId","future").put("type","book").put("deletedAt",17);
        JSONObject sidecar=new JSONObject().put("schema",1).put("futureMetadata","keep")
                .put("books",new JSONArray().put(future)).put("tombstones",new JSONArray().put(priorTomb));
        server.replace(ComicManifest.PATH,sidecar);
        JSONObject mixed=new JSONObject().put("books",new JSONArray()
                .put(publicComic().put("syncId","future").put("updatedAt",500))
                .put(publicComic().put("syncId","second").put("publicComic",
                        new JSONObject().put("source","peppercarrot").put("id","pc"))))
                .put("tombstones",new JSONArray().put(new JSONObject().put("type","book")
                        .put("syncId","second").put("deletedAt",200)));
        JSONObject futureNote=new JSONObject().put("syncId","note-v3").put("bookSyncId","future")
                .put("customMarker","keep");
        mixed.put("notes",new JSONArray().put(futureNote));
        ComicManifest manifest=new ComicManifest(server,mixed);
        assertEquals(0,mixed.getJSONArray("notes").length());
        assertEquals(0,mixed.getJSONArray("books").length());
        assertEquals(0,mixed.getJSONArray("tombstones").length());
        JSONObject output=new JSONObject().put("books",new JSONArray().put(publicComic())
                .put(publicComic().put("syncId","future").put("updatedAt",600)))
                .put("tombstones",new JSONArray().put(new JSONObject().put("type","book")
                        .put("syncId","future").put("deletedAt",700)));
        output.put("notes",new JSONArray().put(new JSONObject().put("bookSyncId","future").put("noteText","local")));
        manifest.publish(server,output);
        assertEquals(1,output.getJSONArray("notes").length());
        assertEquals(CloudLedger.digest(futureNote),CloudLedger.digest(output.getJSONArray("notes").getJSONObject(0)));
        assertEquals(0,output.getJSONArray("books").length());
        assertEquals(0,output.getJSONArray("tombstones").length());
        JSONObject saved=server.read(ComicManifest.PATH);
        assertEquals("keep",saved.getString("futureMetadata"));
        assertEquals(3,saved.getJSONArray("books").length());
        assertEquals(CloudLedger.digest(future),CloudLedger.digest(saved.getJSONArray("books").getJSONObject(1)));
        assertEquals(2,saved.getJSONArray("tombstones").length());
        assertEquals(17,saved.getJSONArray("tombstones").getJSONObject(0).getInt("deletedAt"));

        JSONObject next=new JSONObject();
        new ComicManifest(server,next);
        assertEquals(1,next.getJSONArray("books").length());
        assertEquals("comic",next.getJSONArray("books").getJSONObject(0).getString("syncId"));
        assertEquals(0,next.getJSONArray("tombstones").length());
    }

    @Test public void legacyRewriteAndInterruptedMigrationPreserveBothShelves() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String tag = "dav-test-" + UUID.randomUUID();
        File root = new File(app.getCacheDir(), tag);
        assertTrue(root.mkdir());
        Context isolated = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return root; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return app.getSharedPreferences(tag, Context.MODE_PRIVATE);
            }
        };
        AppDatabase db = Room.inMemoryDatabaseBuilder(app, AppDatabase.class).build();
        try {
            File input = new File(root, "novel.txt");
            try (FileWriter writer = new FileWriter(input)) { writer.write("同名小说正文"); }
            BookEntity novel = new BookEntity();
            novel.title = "同名";
            novel.fileType = "txt";
            novel.syncId = "novel";
            novel.totalChapters = 1;
            novel.syncUpdatedAt = 10L;
            ChapterEntity row = new ChapterEntity();
            row.bookId = db.bookDao().insert(novel);
            row.contentPath = input.getAbsolutePath();
            db.chapterDao().insertAll(Collections.singletonList(row));

            MemoryClient server = new MemoryClient();
            SyncCancellationToken token = new SyncCancellationToken();
            SyncRepository repo = new SyncRepository(isolated, db);
            repo.syncManifests(server, token, null);
            assertFalse(server.exists(ComicManifest.PATH));
            JSONObject mixed = server.read(MAIN);
            mixed.getJSONArray("books").put(publicComic());
            server.replace(MAIN, mixed);
            byte[] original = server.getBytes(MAIN);

            server.refuseComics = true;
            try {
                repo.syncManifests(server, token, null);
                fail("No legacy record may be removed before the sidecar is accepted");
            } catch (IOException expected) {
                assertArrayEquals(original, server.getBytes(MAIN));
                assertFalse(server.exists(ComicManifest.PATH));
            }
            server.refuseComics = false;
            server.conflict = MAIN;
            repo.syncManifests(server, token, null);
            assertNull(server.conflict);
            assertEquals(1, server.comicWrites);
            assertEquals(2, db.bookDao().getBySyncId("novel").currentPageIndex);
            JSONObject main = server.read(MAIN);
            assertEquals(1, main.getInt("schema"));
            assertEquals(1, main.getJSONArray("books").length());
            assertEquals("novel", main.getJSONArray("books").getJSONObject(0).getString("syncId"));
            assertFalse(main.toString().contains("publicComic"));
            assertFalse(main.has("localArchives"));

            // An old client knows only the standard books array and rewrites that file.
            JSONObject rewritten = new JSONObject().put("schema", 1).put("books", main.getJSONArray("books"));
            rewritten.getJSONArray("books").getJSONObject(0).put("updatedAt", 300L).put("currentPageIndex", 3);
            server.replace(MAIN, rewritten);
            db.clearAllTables();
            repo.syncManifests(server, token, null);
            assertEquals(2, db.bookDao().getAll().size());
            assertEquals(3, db.bookDao().getBySyncId("novel").currentPageIndex);
            BookEntity comic = db.bookDao().getBySyncId("comic");
            assertEquals(1, comic.currentPageIndex);
            assertEquals(1, db.mangaRemoteChapterDao().getForBook(comic.id).size());
            assertEquals(1, server.comicWrites);

            // An independent favorite on a second device must keep its newer page,
            // converge on one cloud ID, and stay deleted on subsequent syncs.
            comic.syncId = "second-device";
            comic.syncUpdatedAt = 150L;
            comic.currentPageIndex = 4;
            db.bookDao().update(comic);
            repo.syncManifests(server, token, null);
            assertEquals(1, server.read(ComicManifest.PATH).getJSONArray("books").length());
            assertNull(db.bookDao().getBySyncId("second-device"));
            assertEquals(comic.id, db.bookDao().getBySyncId("comic").id);
            assertEquals(4, db.bookDao().getBySyncId("comic").currentPageIndex);

            // Older mixed manifests can also carry an alias after an interrupted write.
            JSONObject legacy = server.read(MAIN);
            legacy.getJSONArray("books").put(publicComic().put("syncId", "alias"));
            server.replace(MAIN, legacy);
            repo.syncManifests(server, token, null);
            assertEquals(1, server.read(ComicManifest.PATH).getJSONArray("books").length());
            assertEquals(4, db.bookDao().getBySyncId("comic").currentPageIndex);
            comic = db.bookDao().getBySyncId("comic");
            comic.syncUpdatedAt = 160L;
            db.bookDao().update(comic);
            server.conflict = ComicManifest.PATH;
            repo.syncManifests(server, token, null);
            assertNull(server.conflict);
            assertEquals(2, db.bookDao().getBySyncId("comic").currentPageIndex);
            assertEquals(2, server.read(ComicManifest.PATH).getJSONArray("books")
                    .getJSONObject(0).getInt("currentPageIndex"));
            assertTrue(server.exists(ComicManifest.HISTORY));

            SyncTombstoneEntity deleted = new SyncTombstoneEntity();
            deleted.entityType = "book";
            deleted.syncId = "comic";
            deleted.key = "book:comic";
            deleted.deletedAt = 400L;
            db.bookDao().delete(comic);
            db.syncTombstoneDao().save(deleted);
            repo.syncManifests(server, token, null);
            repo.syncManifests(server, token, null);
            assertEquals(1, db.bookDao().getAll().size());
            assertEquals(0, server.read(ComicManifest.PATH).getJSONArray("books").length());
            assertEquals(1, server.read(ComicManifest.PATH).getJSONArray("tombstones").length());
            assertEquals(0, server.read(MAIN).getJSONArray("tombstones").length());
            assertEquals(1, server.read(MAIN).getJSONArray("books").length());
            byte[] before = server.getBytes(MAIN);
            server.replace(ComicManifest.PATH, new JSONObject().put("schema", 999));
            try {
                repo.syncManifests(server, token, null);
                fail("Never replace an unreadable comic catalog");
            } catch (org.json.JSONException expected) {
                assertArrayEquals(before, server.getBytes(MAIN));
                assertEquals(999, server.read(ComicManifest.PATH).getInt("schema"));
            }
        } finally {
            db.close();
            BookArchive.deleteRecursively(root);
            app.deleteSharedPreferences(tag);
        }
    }

    @Test public void placeholderCanRecoverButBrokenPayloadCannotReplaceNovel() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        File input = File.createTempFile("novel-", ".txt", app.getCacheDir());
        AppDatabase db = AppDatabase.getInstance(app);
        AppDatabase other = Room.inMemoryDatabaseBuilder(app, AppDatabase.class).build();
        try {
            db.clearAllTables();
            try (FileWriter out = new FileWriter(input)) {
                out.write("第一章 还原\n即使本地备份更新，也需要从云端找回正文。\n");
            }
            long id = new BookImporter(app).importBook(Uri.fromFile(input));
            BookEntity source = db.bookDao().getById(id);
            MemoryClient client = new MemoryClient();
            SyncCancellationToken token = new SyncCancellationToken();
            SyncRepository sender = new SyncRepository(app, db);
            SyncRepository receiver = new SyncRepository(app, other);
            JSONObject item = sender.buildManifest(client, token, null).getJSONArray("books").getJSONObject(0);
            BookEntity missing = new BookEntity();
            missing.title = "改名后的小说";
            missing.fileType = "txt";
            missing.syncId = source.syncId;
            missing.syncContentHash = item.getString("contentHash");
            missing.syncUpdatedAt = item.getLong("updatedAt") + 100;
            missing.scrollY = 39;
            long restoredId = other.bookDao().insert(missing);
            assertEquals(0, receiver.buildManifest(client, token, null).getJSONArray("books").length());
            receiver.applyRemoteBook(client, item, token);
            BookEntity repaired = other.bookDao().getById(restoredId);
            assertEquals(missing.title, repaired.title);
            assertEquals(missing.scrollY, repaired.scrollY);
            assertEquals(source.totalChapters, repaired.totalChapters);
            String path = other.chapterDao().getByIndex(restoredId, 0).contentPath;
            assertTrue(BookArchive.readableFile(path));
            JSONObject bad = new JSONObject(item.toString()).put("updatedAt", missing.syncUpdatedAt + 100)
                    .put("totalChapters", 0).put("title", "空目录");
            receiver.applyRemoteBook(client, bad, token);
            assertEquals(missing.title, other.bookDao().getById(restoredId).title);
            File damaged = File.createTempFile("damaged-", ".zip", app.getCacheDir());
            try {
                try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(damaged))) {
                    zip.putNextEntry(new ZipEntry("book.json"));
                    zip.write(new JSONObject().put("chapters", new JSONArray()).toString().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
                String hash = BookArchive.sha256(damaged);
                client.putAtomic(SyncRepository.ROOT + "objects/" + hash + ".zip", damaged, null);
                bad.put("totalChapters", 1).put("contentHash", hash);
                try {
                    receiver.applyRemoteBook(client, bad, token);
                    fail("A valid hash alone must not authorize replacing chapters");
                } catch (IllegalArgumentException expected) {
                    assertEquals(path, other.chapterDao().getByIndex(restoredId, 0).contentPath);
                    assertTrue(BookArchive.readableFile(path));
                    assertEquals(missing.title, other.bookDao().getById(restoredId).title);
                }
            } finally {
                damaged.delete();
            }
        } finally {
            input.delete();
            other.close();
        }
    }

    @Test public void mixedShelfRoundTripAndStaleChoices() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        String tag = "dav-" + UUID.randomUUID();
        File root = new File(app.getCacheDir(), tag);
        assertTrue(root.mkdir());
        Context receiver = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return root; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return app.getSharedPreferences(tag, Context.MODE_PRIVATE);
            }
        };
        AppDatabase db = AppDatabase.getInstance(app);
        AppDatabase other = Room.inMemoryDatabaseBuilder(app, AppDatabase.class).build();
        try {
            db.clearAllTables();
            SyncRepository local = new SyncRepository(app, db);
            SyncRepository remote = new SyncRepository(receiver, other);
            MemoryClient client = new MemoryClient();
            SyncCancellationToken token = new SyncCancellationToken();
            File input = new File(root, "本地漫画.txt");
            try (FileWriter out = new FileWriter(input)) {
                out.write("第一章 书与画\n这本小说与漫画同名，但内容和来源完全不同。\n");
            }
            long txtId = new BookImporter(app).importBook(Uri.fromFile(input));
            BookEntity novel = db.bookDao().getById(txtId);
            // Capture a valid prompt before the shelf changes underneath it.
            JSONObject pending = new JSONObject().put("syncId", "other-id").put("title", novel.title).put("fileType", "txt");
            JSONObject old = new JSONObject().put("books", new JSONArray().put(pending));
            SyncRepository.ProgressConflict stale = local.findProgressConflicts(old).get(0);
            for (String type : new String[]{"epub-comic", MangaShelf.FILE_TYPE}) {
                pending.put("fileType", type);
                assertTrue(local.findProgressConflicts(old).isEmpty());
            }
            pending.put("fileType", "txt");
            File zip = new File(root, "本地漫画.cbz");
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                for (int page = 0; page < 2; page++) {
                    out.putNextEntry(new ZipEntry("page" + page + ".png"));
                    Bitmap image = Bitmap.createBitmap(100, 120 + page, Bitmap.Config.ARGB_8888);
                    assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
                    image.recycle();
                    out.closeEntry();
                }
            }
            long comicId = new ArchiveSource(app).add(Uri.fromFile(zip), false);
            BookEntity comic = db.bookDao().getById(comicId);
            assertEquals(novel.title, comic.title);
            comic.syncId = "other-id";
            comic.syncContentHash = BookArchive.sha256(new File(comic.coverPath)); // old cover-only cache
            comic.syncUpdatedAt = System.currentTimeMillis();
            comic.currentPageIndex = 1;
            db.bookDao().update(comic);
            ChapterCatalog.prefs(app).edit().putLong("readAt." + comicId, 123L).apply();

            assertTrue(local.findProgressConflicts(old).isEmpty());
            pending.put("fileType", MangaShelf.FILE_TYPE);
            assertTrue(local.findProgressConflicts(old).isEmpty());
            remote.mergeRemote(client, old, token, null);
            assertTrue(other.bookDao().getAll().isEmpty());
            for (boolean keepRemote : new boolean[]{false, true}) {
                try {
                    local.resolveProgressConflict(stale, keepRemote);
                    fail("A stale progress choice must be rejected");
                } catch (IllegalStateException expected) {
                    assertEquals(novel.syncId, db.bookDao().getById(txtId).syncId);
                    assertEquals(comic.syncId, db.bookDao().getById(comicId).syncId);
                    assertTrue(new File(comic.storageDirPath, "p1").isFile());
                }
            }
            BookEntity privateBook = new BookEntity();
            privateBook.syncId = "private";
            privateBook.title = "private server title";
            privateBook.fileType = MangaShelf.FILE_TYPE;
            MangaRemoteBook server = new MangaRemoteBook();
            server.bookId = db.bookDao().insert(privateBook);
            server.sourceId = "komga-my-server";
            server.remoteId = "private ID";
            db.mangaRemoteBookDao().save(server);
            JSONObject manifest = local.buildManifest(client, token, null);
            assertFalse(manifest.toString().contains("private"));
            assertEquals(1, manifest.getJSONArray("books").length());
            assertEquals(1, manifest.getJSONArray("localArchives").length());
            assertTrue(local.findProgressConflicts(manifest).isEmpty());
            JSONObject invalid = new JSONObject(manifest.getJSONArray("localArchives").getJSONObject(0).toString());
            invalid.put("archivePages", 3);
            try {
                remote.applyRemoteBook(client, invalid, token);
                fail("Do not install incomplete page sets");
            } catch (java.io.IOException expected) {
                assertNull(other.bookDao().getBySyncId(comic.syncId));
            }
            remote.mergeRemote(client, manifest, token, null);
            remote.mergeRemote(client, manifest, token, null);
            assertEquals(2, other.bookDao().getAll().size());
            assertTrue(remote.findProgressConflicts(manifest).isEmpty());
            BookEntity copy = other.bookDao().getBySyncId(comic.syncId);
            assertNotNull(copy);
            assertEquals(1, copy.currentPageIndex);
            assertEquals(123L, ChapterCatalog.prefs(receiver).getLong("readAt." + copy.id, 0));
            assertEquals(2, other.mangaRemoteChapterDao().getForBook(copy.id).get(0).pageCount);
            MangaRemoteBook origin = other.mangaRemoteBookDao().findByBookId(copy.id);
            assertEquals(ArchiveSource.ID, origin.sourceId);
            ArchiveSource source = new ArchiveSource(receiver);
            List<String> pages = source.pages(origin.remoteId);
            assertEquals(2, pages.size());
            assertEquals(121, BitmapFactory.decodeFile(source.image(pages.get(1), null).getPath()).getHeight());
            assertTrue(new File(copy.coverPath).isFile());
            assertTrue(new File(other.bookDao().getBySyncId(novel.syncId).originalFilePath).isFile());
            JSONObject back = remote.buildManifest(client, token, null);
            local.mergeRemote(client, back, token, null);
            assertEquals(3, db.bookDao().getAll().size());
            assertTrue(new File(comic.storageDirPath, "p1").isFile());
            assertTrue(new File(novel.originalFilePath).isFile());
            db.bookDao().updateReadingProgress(comicId, 0, 0, 0, 0, comic.syncUpdatedAt + 1L);
            ChapterCatalog.prefs(app).edit().remove("readAt." + comicId).apply();
            remote.mergeRemote(client, local.buildManifest(client, token, null), token, null);
            assertFalse(ChapterCatalog.prefs(receiver).contains("readAt." + copy.id));
            assertFalse(ChapterCatalog.prefs(receiver).contains("read." + copy.id + "." + origin.remoteId));
            assertEquals(0, other.bookDao().getById(copy.id).currentPageIndex);
            assertTrue(zip.isFile());
            assertTrue(input.isFile());
            // Move the previous mixed-format archive to the independent file before
            // allowing an older client to rewrite the standard book manifest.
            client.replace(MAIN, local.buildManifest(client, token, null));
            local.syncManifests(client, token, null);
            assertFalse(client.read(MAIN).has("localArchives"));
            assertEquals(1, client.read(MAIN).getJSONArray("books").length());
            assertEquals(2, client.read(ComicManifest.PATH).getJSONArray("books").getJSONObject(0).getInt("archivePages"));
            assertFalse(client.read(ComicManifest.PATH).toString().contains("private"));
            File index = new File(copy.storageDirPath, "index");
            assertTrue(index.delete());
            try {
                remote.buildManifest(client, token, null);
                fail("Never publish a silently truncated archive collection");
            } catch (IOException expected) {
                assertNotNull(other.bookDao().getBySyncId(comic.syncId));
            }
        } finally {
            other.close();
            BookArchive.deleteRecursively(root);
            app.deleteSharedPreferences(tag);
        }
    }
}
