package com.wjnocal.novelreader.data;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(tableName = "manga_remote_chapters",
        foreignKeys = @ForeignKey(entity = BookEntity.class, parentColumns = "id",
                childColumns = "bookId", onDelete = ForeignKey.CASCADE),
        indices = {@Index("bookId"), @Index(value = {"bookId", "remoteId"}, unique = true)})
public class MangaRemoteChapter {
    @PrimaryKey(autoGenerate = true) public long id;
    public long bookId;
    @NonNull public String remoteId = "";
    @NonNull public String title = "";
    @NonNull public String volume = "";
    @NonNull public String chapterNumber = "";
    @NonNull public String language = "";
    @NonNull public String groupName = "";
    public int chapterIndex;
    public int pageCount;
    public boolean unavailable;
    public long publishedAt;

    public String displayLabel() {
        // Older shelf entries can contain literal JSON nulls.
        if (!chapterNumber.isEmpty() && !"null".equals(chapterNumber)) {
            return "第 " + chapterNumber + " 话";
        }
        if (!title.isEmpty() && !"null".equals(title)) return title;
        return "第 " + (chapterIndex + 1) + " 话";
    }
}
