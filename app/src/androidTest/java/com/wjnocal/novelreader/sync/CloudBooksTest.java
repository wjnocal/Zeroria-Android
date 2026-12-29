package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookmarkEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.data.MangaRemoteChapter;
import com.wjnocal.novelreader.data.NoteEntity;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.MangaShelf;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import okio.Okio;

import static org.junit.Assert.*;

/** Both devices have disposable Room databases, app files and preferences. No real DAV endpoints. */
public final class CloudBooksTest {
    private Device a, b;
    private MemoryDav dav;

    private static Set<String> fields(String... names) {
        return new HashSet<>(Arrays.asList(names));
    }

    private static SyncPreferences.Config config() {
        SyncPreferences.Config cfg = new SyncPreferences.Config();
        cfg.url = "https://dav.invalid/";
        return cfg;
    }

    private static final class MemoryDav extends WebDavClient {
        final Map<String, byte[]> files = new HashMap<>();
        int existenceChecks;
        boolean corrupt;
        SyncCancellationToken cancel;
        Runnable onDownload;
        MemoryDav() { super(config(), null); }
        @Override public boolean exists(String path) { existenceChecks++; return files.containsKey(path); }
        @Override public void putAtomic(String path, File file, String tag) throws Exception {
            assertTrue(path.startsWith(SyncRepository.ROOT + "objects/"));
            try (okio.BufferedSource input = Okio.buffer(Okio.source(file))) {
                files.put(path, input.readByteArray());
            }
        }
        @Override public void download(String path, File target) throws Exception {
            if (!files.containsKey(path)) throw new IOException("测试对象缺失");
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(corrupt ? new byte[]{1} : files.get(path));
            }
            if (onDownload != null) onDownload.run();
            if (cancel != null) cancel.cancel();
        }
    }

    private static final class Device extends ContextWrapper {
        final String name = "cloud-test-" + UUID.randomUUID();
        final File root;
        final AppDatabase db;
        final CloudBooks books;
        final SyncCancellationToken token = new SyncCancellationToken();

        Device(MemoryDav dav) {
            super(InstrumentationRegistry.getInstrumentation().getTargetContext());
            root = new File(super.getCacheDir(), name);
            assertTrue(root.mkdir());
            db = Room.inMemoryDatabaseBuilder(getBaseContext(), AppDatabase.class).build();
            books = new CloudBooks(this, new SyncRepository(this, db), dav, token);
        }
        @Override public Context getApplicationContext() { return this; }
        @Override public File getFilesDir() { return root; }
        @Override public File getCacheDir() { return root; }
        @Override public SharedPreferences getSharedPreferences(String key, int mode) {
            return super.getSharedPreferences(name, Context.MODE_PRIVATE);
        }
        void close() {
            db.close();
            getBaseContext().deleteSharedPreferences(name);
            BookArchive.deleteRecursively(root);
        }
        BookEntity novel(String id, String content) throws IOException {
            File text = File.createTempFile("chapter-", ".txt", root);
            try (FileWriter writer = new FileWriter(text)) { writer.write(content); }
            BookEntity book = new BookEntity();
            book.title = "同名";
            book.author = "作者";
            book.fileType = "txt";
            book.syncId = id;
            book.storageDirPath = root.getAbsolutePath();
            book.originalFilePath = text.getAbsolutePath();
            book.totalChapters = 1;
            book.id = db.bookDao().insert(book);
            ChapterEntity chapter = new ChapterEntity();
            chapter.title = "序章";
            chapter.contentPath = text.getAbsolutePath();
            chapter.bookId = book.id;
            db.chapterDao().insertAll(Collections.singletonList(chapter));
            return book;
        }
        void annotate(BookEntity book, String id) {
            NoteEntity note = new NoteEntity();
            note.syncId = id;
            note.noteText = "笔记";
            note.bookId = book.id;
            db.noteDao().insert(note);
            BookmarkEntity mark = new BookmarkEntity();
            mark.syncId = id;
            mark.summary = "书签";
            mark.bookId = book.id;
            db.bookmarkDao().insert(mark);
        }
    }

    @Before public void setup() {
        dav = new MemoryDav();
        a = new Device(dav);
        b = new Device(dav);
    }

    @After public void teardown() {
        if (a != null) a.close();
        if (b != null) b.close();
    }

    @Test public void progressHasNoPayloadNoSideEffectsOnUnselectedBooksOrAnnotations() throws Exception {
        BookEntity selected = a.novel("", "正文");
        BookEntity other = a.novel("", "其他");
        a.annotate(selected, "");
        assertEquals(2, a.books.list().length());
        assertEquals("", a.db.bookDao().getById(selected.id).syncId);
        a.db.bookDao().updateReadingProgress(selected.id, 0, 22, 5, 120, 100L);
        JSONObject patch = a.books.exportBook(selected.id, fields("progress"), true);
        String id = patch.getString("id");
        assertFalse(id.isEmpty());
        assertFalse(patch.has("content"));
        assertFalse(patch.has("notes"));
        assertFalse(patch.getJSONObject("progress").has("updatedAt"));
        assertTrue(dav.files.isEmpty());
        assertEquals("", a.db.bookDao().getById(other.id).syncId);
        assertEquals("", a.db.noteDao().getForBook(selected.id).get(0).syncId);
        b.books.apply(patch, fields("progress"));
        assertTrue(b.db.bookDao().getAll().isEmpty());
        BookEntity target = b.novel(id, "本机");
        target.category = "保留";
        target.syncUpdatedAt = 99999L;
        b.db.bookDao().update(target);
        patch.put("category", "不应用").put("pin", 12L).put("finished", 34L);
        b.books.apply(patch, fields("progress"));
        BookEntity result = b.db.bookDao().getById(target.id);
        assertEquals(120, result.currentPageStartOffset);
        assertEquals(22, result.scrollY);
        assertEquals("保留", result.category);
        assertEquals(0, result.pinnedAt);
        assertEquals(0, result.finishedAt);
        assertEquals(target.originalFilePath, result.originalFilePath);
    }

    @Test public void deletionInspectionDoesNotPublishOrAssignIdsAndUnsyncedBodiesAreProtected() throws Exception {
        BookEntity source = a.novel("", "尚未同步");
        a.annotate(source, "");
        CloudBooks offline = new CloudBooks(a, new SyncRepository(a, a.db), null, a.token);
        JSONObject record = offline.snapshot(source.id, fields("content", "bookmarks", "notes", "progress"));
        assertEquals("", record.getString("id"));
        assertEquals("", record.getJSONObject("content").getString("contentHash"));
        assertFalse(record.has("size"));
        assertEquals("", a.db.bookDao().getById(source.id).syncId);
        assertEquals("", a.db.noteDao().getForBook(source.id).get(0).syncId);
        assertEquals("", a.db.bookmarkDao().getForBook(source.id).get(0).syncId);
        source.syncId = "local-only";
        a.db.bookDao().update(source);
        try {
            offline.remove(source.syncId);
            fail("An assigned ID is not proof of a published payload");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("未同步"));
        }
        assertNotNull(a.db.bookDao().getById(source.id));
        assertTrue(new File(source.originalFilePath).isFile());
        assertEquals(0, dav.existenceChecks);
        assertTrue(dav.files.isEmpty());
    }

    @Test public void completeRoundTripRepairsMissingCloudObjectAndAllowsRedownload() throws Exception {
        BookEntity source = a.novel("selected", "原书正文");
        a.annotate(source, "item");
        Set<String> selected = fields("content", "bookmarks", "notes");
        JSONObject record = a.books.exportBook(source.id, selected, true);
        assertEquals(1, dav.files.size());
        assertEquals(dav.files.values().iterator().next().length, record.getLong("size"));
        assertFalse(record.getJSONObject("content").has("size"));
        int checks = dav.existenceChecks;
        assertEquals(record.getLong("size"), a.books.exportBook(source.id, selected, false).getLong("size"));
        CloudBooks fresh = new CloudBooks(a, new SyncRepository(a, a.db), dav, a.token);
        assertFalse(fresh.exportBook(source.id, selected, false).has("size"));
        assertEquals(checks, dav.existenceChecks);
        dav.files.clear();
        record = a.books.exportBook(source.id, selected, true);
        assertEquals(1, dav.files.size());
        assertFalse(record.getJSONObject("content").has("currentChapterIndex"));
        assertFalse(record.getJSONObject("content").has("category"));
        assertFalse(record.getJSONObject("content").has("updatedAt"));
        assertFalse(record.toString().contains(a.root.getAbsolutePath()));
        b.books.apply(record, selected);
        b.books.apply(record, selected);
        BookEntity saved = b.db.bookDao().getBySyncId(source.syncId);
        assertTrue(BookArchive.complete(saved, b.db.chapterDao().getForBook(saved.id)));
        dav.corrupt = true;
        try {
            b.books.verifyPayload(record);
            fail("A cached local hash is insufficient evidence of a good remote copy");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("校验"));
        }
        dav.corrupt = false;
        b.books.verifyPayload(record);
        assertEquals(1, new File(b.root, "books").list().length);
        assertTrue(BookArchive.complete(saved, b.db.chapterDao().getForBook(saved.id)));
        assertEquals(1, b.db.noteDao().countForBook(saved.id));
        assertEquals(1, b.db.bookmarkDao().countForBook(saved.id));
        b.books.remove(source.syncId);
        assertNull(b.db.bookDao().getById(saved.id));
        assertFalse(new File(saved.storageDirPath).exists());
        assertTrue(b.db.syncTombstoneDao().getAll().isEmpty());
        b.books.apply(record, selected);
        assertNotNull(b.db.bookDao().getBySyncId(source.syncId));
        a.books.remove(source.syncId);
        assertTrue(new File(source.originalFilePath).isFile());
    }

    @Test public void removingOneBookCannotRemoveFilesUsedByAnUnselectedBook() throws Exception {
        BookEntity source = a.novel("selected", "章节内容");
        Set<String> content = fields("content");
        b.books.apply(a.books.exportBook(source.id, content, true), content);
        BookEntity saved = b.db.bookDao().getBySyncId(source.syncId);
        BookEntity other = b.novel("other", "另一本");
        other.storageDirPath = "";
        b.db.bookDao().update(other);
        ChapterEntity shared = new ChapterEntity();
        shared.bookId = other.id;
        shared.contentPath = b.db.chapterDao().getByIndex(saved.id, 0).contentPath;
        b.db.chapterDao().deleteForBook(other.id);
        b.db.chapterDao().insertAll(Collections.singletonList(shared));
        b.books.remove(source.syncId);
        assertNull(b.db.bookDao().getById(saved.id));
        assertTrue(BookArchive.complete(other, b.db.chapterDao().getForBook(other.id)));
    }

    @Test public void invalidOrCancelledPayloadKeepsPriorBodyAndPosition() throws Exception {
        BookEntity source = a.novel("selected", "新的内容");
        BookEntity prior = b.novel(source.syncId, "已有内容");
        b.db.bookDao().updateReadingProgress(prior.id, 0, 0, 2, 50, 90);
        Set<String> selected = fields("content");
        JSONObject record = a.books.exportBook(source.id, selected, true);
        dav.corrupt = true;
        try {
            b.books.apply(record, selected);
            fail("Corrupt payload");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("校验"));
        }
        assertEquals(prior.originalFilePath, b.db.bookDao().getById(prior.id).originalFilePath);
        dav.corrupt = false;
        dav.cancel = b.token;
        try {
            b.books.apply(record, selected);
            fail("Cancelled transfer");
        } catch (InterruptedException expected) {
            assertEquals(prior.originalFilePath, b.db.bookDao().getById(prior.id).originalFilePath);
        }
        dav.cancel = null;
        CloudBooks retry = new CloudBooks(b, new SyncRepository(b, b.db), dav, new SyncCancellationToken());
        retry.apply(record, selected);
        BookEntity saved = b.db.bookDao().getById(prior.id);
        assertNotEquals(prior.originalFilePath, saved.originalFilePath);
        assertEquals(50, saved.currentPageStartOffset);
        assertTrue(BookArchive.complete(saved, b.db.chapterDao().getForBook(prior.id)));
    }

    @Test public void changesWhileStagingCannotBeOverwrittenByCloudDeletesOrEdits() throws Exception {
        BookEntity source = a.novel("selected", "云端更新");
        BookEntity prior = b.novel(source.syncId, "本机正文");
        b.annotate(prior, "item");
        Set<String> selected = fields("content", "notes", "bookmarks");
        JSONObject remote = a.books.exportBook(source.id, selected, true)
                .put("deletedNotes", new JSONArray().put("item"))
                .put("deletedBookmarks", new JSONArray().put("item"));
        JSONObject local = b.books.snapshot(prior.id, selected);
        dav.onDownload = () -> {
            NoteEntity note = b.db.noteDao().getBySyncId("item");
            note.noteText = "下载过程中写入的笔记";
            b.db.noteDao().update(note);
        };
        try {
            b.books.apply(remote, selected, local);
            fail("The book timestamp alone cannot detect this edit");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("书签或笔记"));
        }
        assertEquals("下载过程中写入的笔记", b.db.noteDao().getBySyncId("item").noteText);
        assertEquals(1, b.db.bookmarkDao().countForBook(prior.id));
        assertEquals(prior.originalFilePath, b.db.bookDao().getById(prior.id).originalFilePath);
        assertEquals(0, new File(b.root, "books").list().length);
        dav.onDownload = () -> b.db.bookmarkDao().delete(b.db.bookmarkDao().getBySyncId("item"));
        try {
            b.books.apply(remote, selected);
            fail("Fallback checks must detect a removal during the download too");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("书签或笔记"));
        }
        assertEquals(0, b.db.bookmarkDao().countForBook(prior.id));
        assertEquals("下载过程中写入的笔记", b.db.noteDao().getBySyncId("item").noteText);
        assertEquals(0, new File(b.root, "books").list().length);
    }

    @Test public void editBetweenMergeAndApplyIsDetectedEvenWithoutDownloading() throws Exception {
        BookEntity book = b.novel("selected", "正文");
        b.annotate(book, "item");
        Set<String> selected = fields("notes");
        JSONObject local = b.books.snapshot(book.id, selected);
        JSONObject remote = new JSONObject(local.toString());
        remote.getJSONArray("notes").getJSONObject(0).put("noteText", "另一台设备的编辑");
        NoteEntity note = b.db.noteDao().getBySyncId("item");
        note.noteText = "本地刚刚编辑";
        b.db.noteDao().update(note);
        try {
            b.books.apply(remote, selected, local);
            fail("Stale merge input");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("书签或笔记"));
        }
        assertEquals("本地刚刚编辑", b.db.noteDao().getBySyncId("item").noteText);
    }

    @Test public void ownershipCollisionRollsBackFilesAndOnlyExplicitDeletesRemoveAnnotations() throws Exception {
        BookEntity source = a.novel("selected", "新的内容");
        a.annotate(source, "belongs-to-other");
        BookEntity existing = b.novel(source.syncId, "原书");
        BookEntity other = b.novel("other", "其他书");
        b.annotate(existing, "existing");
        b.annotate(other, "belongs-to-other");
        Set<String> selected = fields("content", "notes");
        JSONObject record = a.books.exportBook(source.id, selected, true);
        record.put("deletedNotes", new JSONArray().put("existing"));
        try {
            b.books.apply(record, selected);
            fail("Cross-book annotation");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("冲突"));
        }
        assertEquals(existing.originalFilePath, b.db.bookDao().getById(existing.id).originalFilePath);
        assertEquals(0, new File(b.root, "books").list().length);
        assertEquals(1, b.db.noteDao().countForBook(existing.id));
        JSONObject empty = new JSONObject().put("id", existing.syncId)
                .put("notes", new JSONArray()).put("bookmarks", new JSONArray());
        b.books.apply(empty, fields("notes", "bookmarks"));
        assertEquals(1, b.db.noteDao().countForBook(existing.id));
        assertEquals(1, b.db.bookmarkDao().countForBook(existing.id));
        JSONArray deleted = new JSONArray().put("existing").put("belongs-to-other");
        empty.put("deletedNotes", deleted).put("deletedBookmarks", deleted);
        b.books.apply(empty, fields("notes"));
        assertEquals(0, b.db.noteDao().countForBook(existing.id));
        assertEquals(1, b.db.bookmarkDao().countForBook(existing.id));
        b.books.apply(empty, fields("bookmarks"));
        assertEquals(0, b.db.bookmarkDao().countForBook(existing.id));
        assertEquals(1, b.db.noteDao().countForBook(other.id));
        assertEquals(1, b.db.bookmarkDao().countForBook(other.id));
    }

    @Test public void legacyPublicComicFiltersOtherBooksAndNeverReassignsAnExistingWork() throws Exception {
        JSONObject catalog = new JSONObject().put("source", "xkcd").put("id", "12")
                .put("chapters", new JSONArray().put(new JSONObject().put("id", "12").put("pages", 5)))
                .put("readAt", 80L);
        JSONObject old = new JSONObject().put("syncId", "comic").put("title", "漫画")
                .put("fileType", MangaShelf.FILE_TYPE).put("totalChapters", 1)
                .put("currentChapterIndex", 0).put("currentPageIndex", 3).put("publicComic", catalog);
        JSONArray notes = new JSONArray().put(new JSONObject().put("bookSyncId", "comic").put("syncId", "yes"))
                .put(new JSONObject().put("bookSyncId", "other").put("syncId", "no"));
        JSONObject record = a.books.legacy(old, new JSONObject().put("notes", notes));
        assertEquals(1, record.getJSONArray("notes").length());
        assertEquals("yes", record.getJSONArray("notes").getJSONObject(0).getString("syncId"));
        assertTrue(catalog.has("readAt"));
        assertFalse(record.getJSONObject("content").getJSONObject("publicComic").has("readAt"));
        b.books.apply(record, fields("content"));
        BookEntity saved = b.db.bookDao().getBySyncId("comic");
        assertEquals(0, saved.currentPageIndex);
        b.books.apply(record, fields("progress"));
        assertEquals(3, b.db.bookDao().getById(saved.id).currentPageIndex);
        assertEquals(80L, ChapterCatalog.prefs(b).getLong("readAt." + saved.id, -1));
        JSONObject result = b.books.exportBook(saved.id, fields("content", "progress"), true);
        assertEquals("12", result.getJSONObject("progress").getString("remoteChapterId"));
        assertFalse(result.has("size"));
        assertTrue(dav.files.isEmpty());
        record.put("id", "different");
        record.getJSONObject("content").put("syncId", "different");
        try {
            b.books.apply(record, fields("content"));
            fail("Must not steal a pre-existing source association");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("已收藏"));
        }
        assertEquals(1, b.db.bookDao().getAll().size());
        assertEquals("comic", b.db.bookDao().getById(saved.id).syncId);
        MangaRemoteBook source = b.db.mangaRemoteBookDao().findByBookId(saved.id);
        source.sourceId = "komga-local";
        b.db.mangaRemoteBookDao().save(source);
        assertEquals(0, b.books.list().length());
    }

    @Test public void nonPortableSourcesNeverEnterLocalSyncOrOverwriteByProgressOnly() throws Exception {
        BookEntity book=new BookEntity();
        book.syncId="local-only";
        book.title="本机收藏";
        book.fileType=MangaShelf.FILE_TYPE;
        book.totalChapters=1;
        book.id=a.db.bookDao().insert(book);
        MangaRemoteBook source=new MangaRemoteBook();
        source.bookId=book.id;
        source.remoteId="123";
        source.sourceId="peppercarrot";
        a.db.mangaRemoteBookDao().save(source);
        MangaRemoteChapter row=new MangaRemoteChapter();
        row.bookId=book.id;
        row.remoteId="123";
        row.pageCount=10;
        a.db.mangaRemoteChapterDao().insertAll(Collections.singletonList(row));
        for(String name:Arrays.asList("peppercarrot","user-demo","ndl","komga-test")) {
            source.sourceId=name;
            a.db.mangaRemoteBookDao().save(source);
            assertEquals(0,a.books.list().length());
            assertTrue(a.books.localOnlyIds().contains(book.syncId));
            assertNull(PublicComicSync.catalog(a,a.db,book.id));
            assertThrows(IOException.class,()->a.books.exportBook(book.id,fields("content"),true));
            assertThrows(IOException.class,()->a.books.remove(book.syncId));
            assertNotNull(a.db.bookDao().getById(book.id));
        }
        source.sourceId="xkcd";
        a.db.mangaRemoteBookDao().save(source);
        assertEquals(1,a.books.list().length());
        assertNotNull(PublicComicSync.catalog(a,a.db,book.id));
        JSONObject catalog=new JSONObject().put("source","future-site").put("id","123");
        JSONObject content=new JSONObject().put("syncId",book.syncId).put("publicComic",catalog);
        assertNull(a.books.legacy(content,new JSONObject()));
        JSONObject record=new JSONObject().put("id",book.syncId).put("content",content)
                .put("progress",new JSONObject().put("currentPageIndex",7));
        a.books.apply(record,fields("progress"));
        assertEquals(0,a.db.bookDao().getById(book.id).currentPageIndex);
        assertThrows(IOException.class,()->a.books.verifyPayload(record));
        source.remoteId="124";
        a.db.mangaRemoteBookDao().save(source);
        assertEquals(0,a.books.list().length());
        assertNull(PublicComicSync.catalog(a,a.db,book.id));
        assertTrue(dav.files.isEmpty());
    }

    private static String sampleText() {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < 80; i++) value.append("第").append(i).append("段，落叶🌿穿过窗边，缓缓落在摊开的纸页上。\n");
        return value.toString().trim();
    }

    @Test public void textPositionSurvivesLayoutAndSmallUtf16EditsWithoutSharingExcerpt() throws Exception {
        String body = sampleText(), title = "序章\n\n";
        BookEntity source = a.novel("same", "  序章\n\n   " + body + "\n ");
        int offset = title.length() + body.indexOf("第35段");
        a.db.bookDao().updateReadingProgress(source.id, 0, 984, 7, offset, 10);
        JSONObject patch = a.books.exportBook(source.id, fields("progress"), true);
        JSONObject anchor = patch.getJSONObject("progress").getJSONObject("textAnchor");
        assertEquals("utf16", anchor.getString("unit"));
        assertEquals(body.length(), anchor.getInt("length"));
        assertEquals(64, anchor.getString("contextHash").length());
        assertFalse(patch.toString().contains("落叶"));
        assertFalse(patch.toString().contains("第35段"));
        assertTrue(dav.files.isEmpty());
        BookEntity target = b.novel("same", body);
        b.books.apply(patch, fields("progress"));
        BookEntity exact = b.db.bookDao().getById(target.id);
        assertEquals(offset, exact.currentPageStartOffset);
        assertEquals(0, exact.scrollY);
        String insertion = "🍃补记。";
        try (FileWriter out = new FileWriter(target.originalFilePath)) { out.write(insertion + body); }
        b.books.apply(patch, fields("progress"));
        BookEntity shifted = b.db.bookDao().getById(target.id);
        assertEquals(offset + insertion.length(), shifted.currentPageStartOffset);
        assertEquals(0, shifted.scrollY);
        assertEquals(7, shifted.currentPageIndex);
    }

    @Test public void ambiguousOrUnrelatedTextNeverSelectsAnArbitraryMatch() throws Exception {
        String body = sampleText(), insertion = "调整。";
        BookEntity source = a.novel("same", body);
        int offset = "序章\n\n".length() + body.indexOf("第35段");
        a.db.bookDao().updateReadingProgress(source.id, 0, 123, 3, offset, 10);
        JSONObject patch = a.books.exportBook(source.id, fields("progress"), true);
        JSONObject anchor = patch.getJSONObject("progress").getJSONObject("textAnchor");
        int start = anchor.getInt("offset") - anchor.getInt("before");
        String copy = body.substring(start, start + anchor.getInt("width"));
        BookEntity target = b.novel("same", insertion + body + copy);
        b.books.apply(patch, fields("progress"));
        assertEquals(offset, b.db.bookDao().getById(target.id).currentPageStartOffset);
        assertEquals(123, b.db.bookDao().getById(target.id).scrollY);
        BookEntity other = b.novel("other", insertion + body);
        patch.put("id", "other");
        b.books.apply(patch, fields("progress"));
        assertEquals(offset, b.db.bookDao().getById(other.id).currentPageStartOffset);
        assertEquals(123, b.db.bookDao().getById(other.id).scrollY);
        patch.put("id", "same");
        anchor.put("width", Integer.MAX_VALUE);
        b.books.apply(patch, fields("progress"));
        assertEquals(offset, b.db.bookDao().getById(target.id).currentPageStartOffset);
    }

    @Test public void archivePagesAndReadingPositionAreIndependent() throws Exception {
        String id = new String(new char[64]).replace('\0', 'a');
        File dir = MangaShelf.directory(a, ArchiveSource.ID, id);
        assertTrue(dir.mkdirs());
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(new File(dir, "index")))) {
            out.writeInt(2);
            out.writeUTF("本地漫画");
        }
        Bitmap bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        for (int page = 0; page < 2; page++) {
            try (FileOutputStream out = new FileOutputStream(new File(dir, "p" + page))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }
        bitmap.recycle();
        BookEntity book = new BookEntity();
        book.fileType = MangaShelf.FILE_TYPE;
        book.syncId = "archive";
        book.title = "本地漫画";
        book.currentPageIndex = 1;
        book.totalChapters = 1;
        book.storageDirPath = dir.getAbsolutePath();
        book.id = a.db.bookDao().insert(book);
        MangaRemoteBook origin = new MangaRemoteBook();
        origin.bookId = book.id;
        origin.sourceId = ArchiveSource.ID;
        origin.remoteId = id;
        a.db.mangaRemoteBookDao().save(origin);
        MangaRemoteChapter chapter = new MangaRemoteChapter();
        chapter.bookId = book.id;
        chapter.remoteId = id;
        chapter.pageCount = 2;
        a.db.mangaRemoteChapterDao().insertAll(Collections.singletonList(chapter));
        ChapterCatalog.prefs(a).edit().putLong("readAt." + book.id, 11).apply();
        JSONObject patch = a.books.exportBook(book.id, fields("progress"), true);
        assertTrue(dav.files.isEmpty());
        assertFalse(patch.toString().contains(id));
        JSONObject inspection = a.books.snapshot(book.id, fields("content"));
        assertEquals("", inspection.getJSONObject("content").getString("contentHash"));
        assertEquals(0, dav.existenceChecks);
        JSONObject record = a.books.exportBook(book.id, fields("content"), true);
        assertTrue(record.getBoolean("archive"));
        assertEquals(dav.files.values().iterator().next().length, record.getLong("size"));
        assertFalse(record.getJSONObject("content").has("size"));
        assertEquals(2, record.getJSONObject("content").getInt("archivePages"));
        assertFalse(record.getJSONObject("content").has("readAt"));
        b.books.apply(record, fields("content"));
        BookEntity saved = b.db.bookDao().getBySyncId(book.syncId);
        assertEquals(0, saved.currentPageIndex);
        assertTrue(new File(saved.storageDirPath, "p1").isFile());
        b.books.apply(patch, fields("progress"));
        assertEquals(1, b.db.bookDao().getById(saved.id).currentPageIndex);
        assertEquals(11L, ChapterCatalog.prefs(b).getLong("readAt." + saved.id, -1));
    }
}
