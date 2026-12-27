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
