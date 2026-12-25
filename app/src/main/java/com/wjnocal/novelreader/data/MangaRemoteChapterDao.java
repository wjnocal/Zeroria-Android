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

    @Query("DELETE FROM manga_remote_chapters WHERE bookId = :bookId")
    void deleteForBook(long bookId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAll(List<MangaRemoteChapter> chapters);
}
