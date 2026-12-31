package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class MangaShelfStateTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private static MangaRemoteChapter chapter(long id, int index) {
        MangaRemoteChapter c = new MangaRemoteChapter();
        c.bookId = id;
        c.remoteId = "qa-" + index;
        c.chapterIndex = index;
        c.pageCount = 5 + index;
        c.title = "书" + id + " · 章节" + index;
        return c;
    }

    @Test public void batchedLookupSeparatesBooksAcrossEmptyLongAndOrdinaryCatalogs() {
        AppDatabase db = Room.inMemoryDatabaseBuilder(context, AppDatabase.class).build();
        try {
            Map<Long, BookEntity> books = new LinkedHashMap<>();
            db.runInTransaction(() -> {
                for (int i = 0; i < 72; i++) {
                    BookEntity book = new BookEntity();
                    book.id = 1000000L + i;
                    book.fileType = "remote-manga";
                    book.syncId = "test-" + i;
                    book.currentChapterIndex = 1;
                    book.totalChapters = i == 65 ? 0 : i == 67 ? 1050 : 4;
                    db.bookDao().insert(book);
                    books.put(book.id, book);
                    MangaRemoteBook link = new MangaRemoteBook();
                    link.bookId = book.id;
                    link.sourceId = ComicSources.DEX;
                    link.remoteId = book.syncId;
                    db.mangaRemoteBookDao().insertNew(link);
                    List<MangaRemoteChapter> rows = new ArrayList<>();
                    for (int j = book.totalChapters - 1; j >= 0; j--) {
                        MangaRemoteChapter row = chapter(book.id, j);
                        row.unavailable = j == book.totalChapters - 1;
                        rows.add(row);
                    }
                    if (!rows.isEmpty()) db.mangaRemoteChapterDao().insertAll(rows);
                }
            });
            MangaShelf.populateShelf(context, db, books);
            for (BookEntity book : books.values()) {
                assertEquals(ComicSources.DEX, book.comicSource);
                if (book.totalChapters == 0) {
                    assertEquals(0, book.unread);
                    assertEquals("", book.latestComic);
                    assertNull(book.remoteChapterLabel);
                } else {
                    assertEquals(book.totalChapters - 1, book.unread);
                    assertEquals(chapter(book.id, book.totalChapters - 2).title, book.latestComic);
                    assertEquals(chapter(book.id, 1).title, book.remoteChapterLabel);
                    assertEquals(6, book.chapterPages);
                }
            }
        } finally {
            db.close();
        }
    }

    @Test public void reversedDisplayOrderUsesStoredIndicesAndKeepsReadAndOfflineFlags() {
        String name = "shelf-fixture-" + UUID.randomUUID();
        SharedPreferences prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        try {
            BookEntity book = new BookEntity();
            book.id = 31;
            book.currentChapterIndex = 2;
            book.comicSource = ComicSources.PIX;
            MangaRemoteChapter first = chapter(book.id, 0);
            first.title = "插画合集";
            MangaRemoteChapter second = chapter(book.id, 1);
            MangaRemoteChapter last = chapter(book.id, 2);
            last.unavailable = true;
            List<MangaRemoteChapter> reversed = Arrays.asList(last, second, first);
            prefs.edit().putInt("chapterPages.31.qa-2", 42).putLong("readAt.31", 99)
                    .putString("queue.31.qa-1", "已下载").putLong("read.31.qa-0", 22).apply();
            MangaShelf.applyShelfState(book, reversed, prefs);
            assertEquals(last.title, book.remoteChapterLabel);
            assertEquals(42, book.chapterPages);
            assertEquals(first.title, book.latestComic);
            assertEquals(99, book.comicReadAt);
            assertEquals(1, book.unread);
            assertTrue(book.illustration);
            assertTrue(book.offlineComic);
            book.finishedAt = 123;
            MangaShelf.applyShelfState(book, reversed, prefs);
            assertEquals(0, book.unread);
            book.storageDirPath = "/fixture/manga/local-archive/first";
            MangaShelf.applyShelfState(book, Collections.emptyList(), prefs);
            assertTrue(book.offlineComic);
            assertEquals("", book.latestComic);
            assertFalse(book.illustration);
        } finally {
            context.deleteSharedPreferences(name);
        }
    }
}
