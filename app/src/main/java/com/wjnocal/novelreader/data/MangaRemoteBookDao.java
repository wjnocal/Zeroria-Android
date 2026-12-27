package com.wjnocal.novelreader.data;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface MangaRemoteBookDao {
    @Query("SELECT * FROM manga_remote_books")
    List<MangaRemoteBook> all();

    @Query("SELECT * FROM manga_remote_books WHERE sourceId = :sourceId AND remoteId = :remoteId LIMIT 1")
    MangaRemoteBook find(String sourceId, String remoteId);

    @Query("SELECT * FROM manga_remote_books WHERE bookId = :bookId LIMIT 1")
    MangaRemoteBook findByBookId(long bookId);

    // A restore must never transfer a source association from an existing book.
    @Insert
    void insertNew(MangaRemoteBook book);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void save(MangaRemoteBook book);
}
