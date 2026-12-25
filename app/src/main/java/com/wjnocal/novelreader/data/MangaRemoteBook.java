package com.wjnocal.novelreader.data;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;

@Entity(tableName = "manga_remote_books",
        foreignKeys = @ForeignKey(entity = BookEntity.class, parentColumns = "id",
                childColumns = "bookId", onDelete = ForeignKey.CASCADE),
        indices = {@Index("bookId"), @Index(value = {"sourceId", "remoteId"}, unique = true)})
public class MangaRemoteBook {
    @androidx.room.PrimaryKey public long bookId;
    @NonNull public String sourceId = "";
    @NonNull public String remoteId = "";
    @NonNull public String sourceUrl = "";
    @NonNull public String coverUrl = "";
    @NonNull public String language = "";
    public long lastSyncedAt;
}
