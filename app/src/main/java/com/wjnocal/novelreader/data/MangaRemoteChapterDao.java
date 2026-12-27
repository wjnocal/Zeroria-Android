package com.wjnocal.novelreader.data;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface MangaRemoteChapterDao {
    @Query("SELECT * FROM manga_remote_chapters WHERE bookId = :bookId ORDER BY chapterIndex ASC")
    List<MangaRemoteChapter> getForBook(long bookId);

    @Query("SELECT c.* FROM manga_remote_chapters c JOIN books b ON c.bookId = b.id "
            + "AND c.chapterIndex = b.currentChapterIndex WHERE b.fileType = 'remote-manga'")
    List<MangaRemoteChapter> currentShelfChapters();

    @Query("SELECT chapterIndex FROM manga_remote_chapters WHERE bookId=:bookId AND remoteId=:remoteId")
    Integer position(long bookId,String remoteId);

    @Query("DELETE FROM manga_remote_chapters WHERE bookId = :bookId")
    void deleteForBook(long bookId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAll(List<MangaRemoteChapter> chapters);
}
