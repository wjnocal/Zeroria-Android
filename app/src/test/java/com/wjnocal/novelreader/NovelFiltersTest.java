package com.wjnocal.novelreader;

import com.wjnocal.novelreader.data.BookEntity;
import org.junit.Test;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class NovelFiltersTest {
    private static final long DAY = TimeUnit.DAYS.toMillis(1);
    private static final long NOW = 100 * DAY;

    @Test public void unreadAndLongPauseDoNotOverlap() {
        BookEntity book = new BookEntity();
        assertTrue(NovelFilters.matches("未读", book, NOW));
        assertFalse(NovelFilters.matches("长期未读", book, NOW));
        book.novelReadAt = NOW - 30 * DAY;
        assertFalse(NovelFilters.matches("未读", book, NOW));
        assertTrue(NovelFilters.matches("长期未读", book, NOW));
        book.novelReadAt++;
        assertFalse(NovelFilters.matches("长期未读", book, NOW));
        book.novelReadAt -= DAY;
        book.finishedAt = NOW;
        assertFalse(NovelFilters.matches("长期未读", book, NOW));
    }

    @Test public void onlyNewImportsAndPublishedChaptersQualify() {
        BookEntity book = new BookEntity();
        book.createdAt = NOW - 7 * DAY;
        assertTrue(NovelFilters.matches("最近添加", book, NOW));
        book.createdAt--;
        book.updatedAt = NOW;
        assertFalse(NovelFilters.matches("最近添加", book, NOW));
        assertFalse(NovelFilters.matches("有更新", book, NOW));
        book.appendedChapters = 2;
        assertTrue(NovelFilters.matches("有更新", book, NOW));
        assertFalse(NovelFilters.matches("folder:有更新", book, NOW));
    }

    @Test public void includeTheVisiblePartOfASingleLongChapter() {
        BookEntity book = new BookEntity();
        book.totalChapters = 1;
        book.novelChapterFraction = .375f;
        assertEquals(38, book.chapterProgressPercent());
        book.novelChapterFraction = 1f;
        assertEquals(99, book.chapterProgressPercent());
        book.totalChapters = 8;
        book.currentChapterIndex = 3;
        book.novelChapterFraction = .5f;
        assertEquals(44, book.chapterProgressPercent());
    }

    @Test public void onlyFinishedBooksDisplayOneHundredPercent() {
        BookEntity book = new BookEntity();
        assertEquals(0, book.chapterProgressPercent());
        book.totalChapters = 5;
        book.currentChapterIndex = 1;
        assertEquals(20, book.chapterProgressPercent());
        book.currentChapterIndex = 4;
        assertEquals(80, book.chapterProgressPercent());
        book.finishedAt = NOW;
        assertEquals(100, book.chapterProgressPercent());
    }
}
