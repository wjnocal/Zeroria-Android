package com.wjnocal.novelreader.data;

import androidx.room.Entity;
import androidx.room.PrimaryKey;
import androidx.annotation.NonNull;

@Entity(tableName = "books")
public class BookEntity {
    @PrimaryKey(autoGenerate = true)
    public long id;
    public String title;
    public String author;
    public String fileType;

    public String category = "未分类";
    public String description;
    public String coverPath;
    public String originalFilePath;
    public String storageDirPath;
    public int totalChapters;
    public int currentChapterIndex;
    public int scrollY;
    public int currentPageIndex;
    public int currentPageStartOffset;
    public int chapterSplitMode;
    public long pinnedAt;
    public long finishedAt;
    public long createdAt;
    public long updatedAt;
    @NonNull
    public String syncId = "";
    @NonNull
    public String syncContentHash = "";
    public long syncUpdatedAt;

    @androidx.room.Ignore
    public String remoteChapterLabel;
    @androidx.room.Ignore public int unread;
    @androidx.room.Ignore public boolean shelfFileMissing;
    @androidx.room.Ignore public long coverModifiedAt;
    @androidx.room.Ignore public boolean offlineComic;
    @androidx.room.Ignore public int chapterPages;
    @androidx.room.Ignore public String latestComic="";
    @androidx.room.Ignore public long comicReadAt,comicUpdateAt;

    @androidx.room.Ignore public String comicSource="";
    @androidx.room.Ignore public boolean illustration;
    // Local shelf presentation only. Never part of the synced or backed-up book.
    @androidx.room.Ignore public long novelReadAt;
    @androidx.room.Ignore public float novelChapterFraction;
    @androidx.room.Ignore public String novelChapterTitle = "";
    @androidx.room.Ignore public int appendedChapters;

    /** A partially read last chapter is not a completed book. */
    public int chapterProgressPercent() {
        if (finishedAt > 0) return 100;
        if (totalChapters <= 0) return 0;
        float chapter = Math.max(0, currentChapterIndex) + Math.max(0f, Math.min(1f, novelChapterFraction));
        return Math.min(99, Math.round(chapter * 100f / totalChapters));
    }

    public boolean isRemoteManga() {
        return "remote-manga".equals(fileType);
    }

    public boolean isComic() {
        return isRemoteManga() || "epub-comic".equals(fileType);
    }

    public String comicPosition() {
        if (isRemoteManga()) {
            String label = remoteChapterLabel != null ? remoteChapterLabel : "第 " + (currentChapterIndex + 1) + " 话";
            return label + " · 第 " + (currentPageIndex + 1) + " 页";
        }
        return "第 " + (currentChapterIndex + 1) + " 页";
    }
}
