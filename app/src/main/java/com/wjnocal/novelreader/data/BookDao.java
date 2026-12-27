package com.wjnocal.novelreader.data;

import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

@Dao
public interface BookDao {
    @Query("SELECT * FROM books ORDER BY updatedAt DESC")
    List<BookEntity> getAll();

    @Query("SELECT * FROM books WHERE fileType IN ('online-txt', 'online-epub') ORDER BY updatedAt DESC")
    List<BookEntity> getOnlineBooks();

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    void rememberOrigin(BookOrigin origin);

    @Query("SELECT * FROM book_origins WHERE bookId = :bookId")
    BookOrigin getOrigin(long bookId);

    @Query("UPDATE book_origins SET automatic = :automatic WHERE bookId = :bookId "
            + "AND sourceId = :sourceId AND bookUrl = :bookUrl")
    int setAutomatic(long bookId, String sourceId, String bookUrl, boolean automatic);

    @Query("DELETE FROM book_origins WHERE bookId = :bookId")
    void forgetOrigin(long bookId);

    @Query("SELECT * FROM books WHERE id = :bookId LIMIT 1")
    BookEntity getById(long bookId);

    @Query("SELECT * FROM books WHERE syncId = :syncId LIMIT 1")
    BookEntity getBySyncId(String syncId);

    @Query("SELECT * FROM books WHERE title = :title AND (fileType IS NULL OR fileType NOT IN ('remote-manga', 'epub-comic')) ORDER BY updatedAt DESC LIMIT 1")
    BookEntity getNovelByTitle(String title);

    @Query("SELECT * FROM books WHERE title = :title AND fileType = 'epub-comic' LIMIT 1")
    BookEntity getEpubComicByTitle(String title);

    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE storageDirPath = :path AND storageDirPath != '')")
    boolean usesStorage(String path);

    // Never write back a stale snapshot of the reader's position when publishing new chapters.
    @Query("UPDATE books SET totalChapters = :total, originalFilePath = :path, syncContentHash = '', "
            + "syncUpdatedAt = :now WHERE id = :bookId AND totalChapters = :previous")
    int publishNewChapters(long bookId, int previous, int total, String path, long now);

    @Query("UPDATE books SET coverPath=:path, syncContentHash='', syncUpdatedAt=:now WHERE id=:id AND title=:title AND author=:author AND storageDirPath=:dir AND fileType LIKE 'online-%' AND (coverPath IS NULL OR coverPath='')")
    int fillCover(long id, String title, String author, String dir, String path, long now);

    @Query("UPDATE books SET coverPath=:path WHERE id=:id AND fileType='remote-manga'")
    void updateMangaCover(long id, String path);

    @Query("UPDATE books SET syncContentHash = :hash WHERE id = :bookId")
    void setContentHash(long bookId, String hash);

    @Query("SELECT COUNT(*) FROM books WHERE finishedAt > 0")
    int countFinished();

    @Query("SELECT COUNT(*) FROM books WHERE finishedAt = 0")
    int countReading();

    @Query("UPDATE books SET category = :newCategory, updatedAt = :updatedAt, syncUpdatedAt = :updatedAt "
            + "WHERE TRIM(category) = :oldCategory AND "
            + "(COALESCE(fileType, '') IN ('remote-manga', 'epub-comic')) = :comics")
    void renameCategory(String oldCategory, String newCategory, long updatedAt, boolean comics);

    @Query("UPDATE books SET currentChapterIndex = 0, scrollY = 0, currentPageIndex = 0, "
            + "currentPageStartOffset = 0, syncUpdatedAt = :now "
            + "WHERE currentChapterIndex != 0 OR scrollY != 0 OR currentPageIndex != 0 "
            + "OR currentPageStartOffset != 0 OR fileType = 'remote-manga'")
    void clearReadingProgress(long now);

    @Query("UPDATE books SET currentChapterIndex = :chapterIndex, scrollY = :scrollY, currentPageIndex = :pageIndex, "
            + "currentPageStartOffset = :pageStartOffset, updatedAt = :updatedAt, syncUpdatedAt = :updatedAt WHERE id = :bookId")
    void updateReadingProgress(long bookId, int chapterIndex, int scrollY, int pageIndex, int pageStartOffset, long updatedAt);

    @Query("UPDATE books SET finishedAt = :finishedAt, updatedAt = :finishedAt, syncUpdatedAt = :finishedAt WHERE id = :bookId")
    void markFinished(long bookId, long finishedAt);

    @Insert
    long insert(BookEntity book);

    @Update
    void update(BookEntity book);

    @Delete
    void delete(BookEntity book);
}
