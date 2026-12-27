package com.wjnocal.novelreader;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.OnlineBookClient;
import com.wjnocal.novelreader.online.OnlineBookResult;
import com.wjnocal.novelreader.online.OnlineBookUpdates;
import com.wjnocal.novelreader.sync.BookArchive;
import java.io.File;
import java.io.FileOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.*;
import org.junit.*;
import static org.junit.Assert.*;

public class ShelfBackupTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private AppDatabase db;

    @Before public void prepare() {
        Assume.assumeTrue(context.getPackageName().endsWith(".guidecheck.preview"));
        db = AppDatabase.getInstance(context);
        db.clearAllTables();
    }

    private BookEntity importComic() throws Exception {
        File file = File.createTempFile("backup", ".cbz", context.getCacheDir());
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("1.png"));
            Bitmap bitmap = Bitmap.createBitmap(50, 60, Bitmap.Config.ARGB_8888);
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip));
            bitmap.recycle();
        }
        long id = new ArchiveSource(context).add(Uri.fromFile(file), false);
        BookEntity comic = db.bookDao().getById(id);
        comic.title = ShelfArt.TITLES[0];
        db.bookDao().update(comic);
        return comic;
    }

    @Test public void mixedShelfRestoresOriginalSourceOnlyOnce() throws Exception {
        BookEntity comic = importComic();
        OnlineBookResult search = new OnlineBookResult();
        search.bookName = comic.title;
        search.author = comic.author;
        assertFalse(new OnlineBookUpdates(context, new OnlineBookClient(context)).mayMatch(search));
        assertEquals(1, db.mangaRemoteChapterDao().getForBook(comic.id).get(0).pageCount);
        long novelId = ShelfArt.importClassic(context, db, 0);
        assertNotEquals(comic.id, novelId);
        assertFalse(db.bookDao().getById(novelId).isComic());
        assertEquals(novelId, ShelfArt.importClassic(context, db, 0));
        assertEquals(novelId, db.bookDao().getNovelByTitle(comic.title).id);

        JSONObject backup = new JSONObject(ShelfBackup.exportJson(db));
        // Older backups have no stable sync ID.
        JSONArray books = backup.getJSONArray("books");
        for (int i=0; i<books.length(); i++) books.getJSONObject(i).remove("syncId");
        comic.title = "改过的书名";
        comic.currentPageIndex = 3;
        db.bookDao().update(comic);
        String source = db.mangaRemoteBookDao().findByBookId(comic.id).remoteId;
        assertEquals(2, ShelfBackup.restore(context, db, backup));
        assertEquals(2, db.bookDao().getAll().size());
        assertEquals(3, db.bookDao().getById(comic.id).currentPageIndex);
        assertEquals(comic.id, db.mangaRemoteBookDao().find(ArchiveSource.ID, source).bookId);

        db.bookDao().delete(comic); // Remove the row only, as if the local catalog were lost.
        assertEquals(1, ShelfBackup.restore(context, db, backup));
        long restored = db.mangaRemoteBookDao().find(ArchiveSource.ID, source).bookId;
        assertEquals(1, db.mangaRemoteChapterDao().getForBook(restored).size());
        assertEquals(2, ShelfBackup.restore(context, db, backup));
        assertEquals(2, db.bookDao().getAll().size());
        assertEquals(novelId, db.bookDao().getNovelByTitle(ShelfArt.TITLES[0]).id);
        assertEquals(1, new ArchiveSource(context).pages(source).size());
    }

    @Test public void restoresChapterIndexAndNeverRollsBackDailyTime() throws Exception {
        long id = ShelfArt.importClassic(context, db, 0);
        BookEntity book = db.bookDao().getById(id);
        DailyReadingEntity day = new DailyReadingEntity();
        day.date = "2026-12-01";
        day.readingMillis = 123L;
        db.dailyReadingDao().save(day);
        JSONObject backup = new JSONObject(ShelfBackup.exportJson(db));
        day.readingMillis = 456L;
        db.dailyReadingDao().save(day);
        db.bookDao().delete(book);
        assertEquals(0, ShelfBackup.restore(context, db, backup));
        BookEntity restored = db.bookDao().getBySyncId(book.syncId);
        ChapterEntity first = db.chapterDao().getByIndex(restored.id, 0);
        assertEquals(book.title, first.title);
        assertTrue(new File(first.contentPath).isFile());
        assertEquals(456L, db.dailyReadingDao().getByDate(day.date).readingMillis);
        db.bookDao().delete(restored);
        backup.getJSONArray("books").getJSONObject(0).remove("localChapters");
        assertEquals(0, ShelfBackup.restore(context, db, backup));
        restored = db.bookDao().getBySyncId(book.syncId);
        assertEquals(1, db.chapterDao().countForBook(restored.id));
        db.bookDao().delete(restored);
        BookArchive.removeUnusedPayload(context, db, restored.storageDirPath);
        assertEquals(0, ShelfBackup.restore(context, db, backup));
        restored = db.bookDao().getBySyncId(book.syncId);
        assertEquals(0, restored.totalChapters);
        assertEquals("", restored.storageDirPath);
        assertEquals(1, ShelfBackup.restore(context, db, backup));
    }

    @Test public void legacySharedStorageIsNeverDeletedWhileInUse() throws Exception {
        BookEntity comic = importComic();
        BookEntity duplicate = new BookEntity();
        duplicate.fileType = comic.fileType;
        duplicate.storageDirPath = comic.storageDirPath;
        duplicate.title = "旧备份中的记录";
        duplicate.id = db.bookDao().insert(duplicate);
        db.bookDao().delete(duplicate);
        BookArchive.removeUnusedPayload(context, db, duplicate.storageDirPath);
        assertTrue(new File(comic.storageDirPath, "p0").isFile());
        assertNotNull(db.mangaRemoteBookDao().findByBookId(comic.id));
    }

    @Test public void missingArchiveAndMalformedSourceDoNotCreateGhosts() throws Exception {
        BookEntity comic = importComic();
        JSONObject backup = new JSONObject(ShelfBackup.exportJson(db));
        db.bookDao().delete(comic);
        BookArchive.removeUnusedPayload(context, db, comic.storageDirPath);
        assertFalse(new File(comic.storageDirPath, "index").exists());
        assertEquals(1, ShelfBackup.restore(context, db, backup));
        backup.getJSONArray("books").getJSONObject(0).remove("mangaRemote");
        assertEquals(1, ShelfBackup.restore(context, db, backup));
        assertTrue(db.bookDao().getAll().isEmpty());
    }
}
