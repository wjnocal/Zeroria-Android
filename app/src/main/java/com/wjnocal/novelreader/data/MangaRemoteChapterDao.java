package com.wjnocal.novelreader.data;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.MapColumn;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;
import java.util.Map;

@Dao
public interface MangaRemoteChapterDao {
    @Query("SELECT * FROM manga_remote_chapters WHERE bookId = :bookId ORDER BY chapterIndex ASC")
    List<MangaRemoteChapter> getForBook(long bookId);

    @Query("SELECT * FROM manga_remote_chapters WHERE bookId IN (:bookIds) ORDER BY bookId, chapterIndex")
    Map<@MapColumn(columnName = "bookId") Long, List<MangaRemoteChapter>> forShelf(List<Long> bookIds);

    @Query("SELECT chapterIndex FROM manga_remote_chapters WHERE bookId=:bookId AND remoteId=:remoteId")
    Integer position(long bookId,String remoteId);

    @Query("DELETE FROM manga_remote_chapters WHERE bookId = :bookId")
    void deleteForBook(long bookId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAll(List<MangaRemoteChapter> chapters);
}
