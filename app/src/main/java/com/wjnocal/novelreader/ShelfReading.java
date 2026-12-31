// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterDao;
import com.wjnocal.novelreader.data.ChapterEntity;

import java.util.ArrayList;
import java.util.List;

/** Per-device reading activity. Editing a book or moving it into a folder is not a read. */
public final class ShelfReading {
    private static final int LIMIT = 6;
    private static final String PREFS = "shelf_reading";
    private ShelfReading() {}

    private static SharedPreferences store(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String key(BookEntity b) {
        return b.id + "." + b.createdAt;
    }

    // Keep the fraction only while the saved chapter and text offset still agree. A different
    // device can sync a new position without knowing anything about the local page geometry.
    private static long anchor(BookEntity b) {
        return ((long) b.currentChapterIndex << 32) | (b.currentPageStartOffset & 0xffffffffL);
    }

    public static void read(Context c, BookEntity book, long time) {
        if (book.id <= 0 || book.isComic()) return;
        SharedPreferences prefs = store(c);
        String key = key(book);
        prefs.edit().putLong(key, time).remove("new." + key)
                .putLong("at." + key, anchor(book)).putFloat("part." + key, book.novelChapterFraction).apply();
    }

    public static void appended(Context c, BookEntity book, int previousCount) {
        SharedPreferences prefs = store(c);
        String key = "new." + key(book);
        if (!prefs.contains(key)) prefs.edit().putInt(key, previousCount).apply();
    }

    static void clear(Context c) {
        store(c).edit().clear().apply();
    }

    static void forget(Context c, BookEntity b) {
        String key = key(b);
        store(c).edit().remove(key).remove("new." + key).remove("at." + key).remove("part." + key).apply();
    }

    static boolean progressed(BookEntity b) {
        return b.currentChapterIndex > 0 || b.currentPageIndex > 0
                || b.currentPageStartOffset > 0 || b.scrollY > 0 || b.finishedAt > 0;
    }

    // Only run on the shelf loader. Freeze legacy timestamps once, before later metadata edits.
    static List<BookEntity> load(Context c, List<BookEntity> books, ChapterDao chapters) {
        SharedPreferences prefs = store(c);
        SharedPreferences.Editor legacy = null;
        List<BookEntity> recent = new ArrayList<>(LIMIT);
        BookEntity first = null;
        for (BookEntity book : books) {
            if (book.isComic()) continue;
            String key = key(book);
            book.novelReadAt = prefs.getLong(key, 0);
            book.novelChapterFraction = prefs.getLong("at." + key, -1) == anchor(book)
                    ? prefs.getFloat("part." + key, 0f) : 0f;
            if (book.novelReadAt == 0 && progressed(book)) {
                book.novelReadAt = Math.max(1, Math.max(book.finishedAt, book.updatedAt));
                if (legacy == null) legacy = prefs.edit();
                legacy.putLong(key, book.novelReadAt);
            }
            book.appendedChapters = Math.max(0, book.totalChapters - prefs.getInt("new." + key, book.totalChapters));
            if (book.shelfFileMissing) continue;
            if (first == null || (first.finishedAt != 0 && book.finishedAt == 0)
                    || (first.finishedAt == 0) == (book.finishedAt == 0) && first.createdAt < book.createdAt) {
                first = book;
            }
            if (book.novelReadAt == 0 || book.finishedAt != 0) continue;
            int pos = 0;
            while (pos < recent.size() && recent.get(pos).novelReadAt >= book.novelReadAt) pos++;
            if (pos < LIMIT) {
                recent.add(pos, book);
                if (recent.size() > LIMIT) recent.remove(LIMIT);
            }
        }
        if (legacy != null) legacy.apply();
        if (recent.isEmpty() && first != null) recent.add(first);
        for (BookEntity book : recent) {
            ChapterEntity chapter = chapters.getByIndex(book.id, book.currentChapterIndex);
            if (chapter != null && chapter.title != null) book.novelChapterTitle = chapter.title.trim();
        }
        return recent;
    }

    static long sortTime(BookEntity book) {
        if (book.isComic()) return book.isRemoteManga() ? book.comicReadAt : book.updatedAt;
        return book.novelReadAt > 0 ? book.novelReadAt : book.createdAt;
    }
}
