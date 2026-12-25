package com.wjnocal.novelreader.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ComicShelfTest {
    @Test public void separatesComicsFromTextBooks() {
        BookEntity book = new BookEntity();
        assertFalse(book.isComic());
        for (String type : new String[]{"txt", "epub", "online-txt", "online-epub"}) {
            book.fileType = type;
            assertFalse(type, book.isComic());
        }
        book.currentChapterIndex = 1;
        book.currentPageIndex = 6;
        book.fileType = "epub-comic";
        assertTrue(book.isComic());
        assertFalse(book.isRemoteManga());
        assertEquals("第 2 页", book.comicPosition());
        book.fileType = "remote-manga";
        assertTrue(book.isComic());
        assertTrue(book.isRemoteManga());
        assertEquals("第 2 话 · 第 7 页", book.comicPosition());
    }

    @Test public void chapterNumbersCanStartAtZero() {
        MangaRemoteChapter chapter = new MangaRemoteChapter();
        chapter.chapterNumber = "0";
        BookEntity book = new BookEntity();
        book.fileType = "remote-manga";
        book.remoteChapterLabel = chapter.displayLabel();
        assertEquals("第 0 话 · 第 1 页", book.comicPosition());
        chapter.chapterNumber = "null";
        chapter.title = "null";
        assertEquals("第 1 话", chapter.displayLabel());
    }
}
