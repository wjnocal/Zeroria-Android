package com.wjnocal.novelreader;

import android.content.Context;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.MangaShelf;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.wjnocal.novelreader.MainActivity.normalizeCategory;

/** The local JSON backup holds metadata. Existing works and their files always take precedence. */
final class ShelfBackup {
    private ShelfBackup() {}

    static String exportJson(AppDatabase database) throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", 2);
        JSONArray books = new JSONArray();
        for (BookEntity book : database.bookDao().getAll()) {
            JSONObject item = new JSONObject();
            item.put("title", book.title);
            item.put("syncId", book.syncId);
            item.put("author", book.author);
            item.put("fileType", book.fileType);
            item.put("category", normalizeCategory(book.category));
            item.put("description", book.description);
            item.put("coverPath", book.coverPath);
            item.put("originalFilePath", book.originalFilePath);
            item.put("storageDirPath", book.storageDirPath);
            item.put("totalChapters", book.totalChapters);
            item.put("currentChapterIndex", book.currentChapterIndex);
            item.put("scrollY", book.scrollY);
            item.put("currentPageIndex", book.currentPageIndex);
            item.put("currentPageStartOffset", book.currentPageStartOffset);
            item.put("chapterSplitMode", book.chapterSplitMode);
            item.put("pinnedAt", book.pinnedAt);
            item.put("finishedAt", book.finishedAt);
            item.put("createdAt", book.createdAt);
            item.put("updatedAt", book.updatedAt);
            if (!book.isRemoteManga() && book.storageDirPath != null && !book.storageDirPath.isEmpty()) {
                String prefix = new File(book.storageDirPath).getAbsolutePath() + File.separator;
                JSONArray files = new JSONArray();
                for (ChapterEntity chapter : database.chapterDao().getForBook(book.id)) {
                    if (chapter.contentPath == null || !chapter.contentPath.startsWith(prefix)) break;
                    files.put(new JSONObject().put("title", chapter.title)
                            .put("file", chapter.contentPath.substring(prefix.length())));
                }
                if (files.length() == book.totalChapters) item.put("localChapters", files);
            }
            JSONArray bookmarks = new JSONArray();
            for (BookmarkEntity bookmark : database.bookmarkDao().getForBook(book.id)) {
                JSONObject saved = new JSONObject();
                saved.put("chapterIndex", bookmark.chapterIndex);
                saved.put("pageIndex", bookmark.pageIndex);
                saved.put("pageStartOffset", bookmark.pageStartOffset);
                saved.put("chapterTitle", bookmark.chapterTitle);
                saved.put("summary", bookmark.summary);
                saved.put("createdAt", bookmark.createdAt);
                bookmarks.put(saved);
            }
            item.put("bookmarks", bookmarks);
            JSONArray notes = new JSONArray();
            for (NoteEntity note : database.noteDao().getForBook(book.id)) {
                JSONObject saved = new JSONObject();
                saved.put("chapterIndex", note.chapterIndex);
                saved.put("pageIndex", note.pageIndex);
                saved.put("pageStartOffset", note.pageStartOffset);
                saved.put("chapterTitle", note.chapterTitle);
                saved.put("selectedText", note.selectedText);
                saved.put("noteText", note.noteText);
                saved.put("color", note.color);
                saved.put("createdAt", note.createdAt);
                notes.put(saved);
            }
            item.put("notes", notes);
            if ("remote-manga".equals(book.fileType)) {
                MangaRemoteBook remote = database.mangaRemoteBookDao().findByBookId(book.id);
                if (remote != null) {
                    JSONObject remoteItem = new JSONObject();
                    remoteItem.put("sourceId", remote.sourceId);
                    remoteItem.put("remoteId", remote.remoteId);
                    remoteItem.put("sourceUrl", remote.sourceUrl);
                    remoteItem.put("coverUrl", remote.coverUrl);
                    remoteItem.put("language", remote.language);
                    JSONArray remoteChapters = new JSONArray();
                    for (MangaRemoteChapter chapter : database.mangaRemoteChapterDao().getForBook(book.id)) {
                        JSONObject saved = new JSONObject();
                        saved.put("remoteId", chapter.remoteId);
                        saved.put("title", chapter.title);
                        saved.put("volume", chapter.volume);
                        saved.put("chapterNumber", chapter.chapterNumber);
                        saved.put("language", chapter.language);
                        saved.put("groupName", chapter.groupName);
                        saved.put("chapterIndex", chapter.chapterIndex);
                        saved.put("pageCount", chapter.pageCount);
                        saved.put("unavailable", chapter.unavailable);
                        saved.put("publishedAt", chapter.publishedAt);
                        remoteChapters.put(saved);
                    }
                    remoteItem.put("chapters", remoteChapters);
                    item.put("mangaRemote", remoteItem);
                }
            }
            books.put(item);
        }
        root.put("books", books);
        JSONArray folderMeta = new JSONArray();
        for (FolderMetaEntity folder : database.folderMetaDao().getAll()) {
            JSONObject item = new JSONObject();
            item.put("name", folder.name);
            item.put("pinnedAt", folder.pinnedAt);
            item.put("updatedAt", folder.updatedAt);
            folderMeta.put(item);
        }
        root.put("folderMeta", folderMeta);
        JSONArray daily = new JSONArray();
        for (com.wjnocal.novelreader.data.DailyReadingEntity day : database.dailyReadingDao().getRecent(365)) {
            JSONObject item = new JSONObject();
            item.put("date", day.date);
            item.put("readingMillis", day.readingMillis);
            daily.put(item);
        }
        root.put("dailyReading", daily);
        return root.toString(2);
    }

    // Each book and its source, catalog, notes and bookmarks are restored as one unit.
    static int restore(Context context, AppDatabase database, JSONObject root) {
        return database.runInTransaction(() -> restoreRecords(context, database, root));
    }

    private static int restoreRecords(Context context, AppDatabase database, JSONObject root) throws Exception {
        int skipped = 0;
        JSONArray books = root.optJSONArray("books");
        if (books != null) {
            for (int i = 0; i < books.length(); i++) {
                JSONObject item = books.getJSONObject(i);
                String title = item.optString("title", "");
                BookEntity book = new BookEntity();
                book.title = title;
                book.author = item.optString("author", "");
                book.fileType = item.optString("fileType", "txt");
                book.category = normalizeCategory(item.optString("category", ""));
                book.description = item.optString("description", "");
                book.coverPath = item.optString("coverPath", "");
                book.originalFilePath = item.optString("originalFilePath", "");
                book.storageDirPath = item.optString("storageDirPath", "");
                book.totalChapters = item.optInt("totalChapters", 0);
                book.currentChapterIndex = item.optInt("currentChapterIndex", 0);
                book.scrollY = item.optInt("scrollY", 0);
                book.currentPageIndex = item.optInt("currentPageIndex", 0);
                book.currentPageStartOffset = item.optInt("currentPageStartOffset", 0);
                book.chapterSplitMode = item.optInt("chapterSplitMode", 0);
                book.pinnedAt = item.optLong("pinnedAt", 0L);
                book.finishedAt = item.optLong("finishedAt", 0L);
                book.createdAt = item.optLong("createdAt", System.currentTimeMillis());
                book.updatedAt = item.optLong("updatedAt", book.createdAt);
                book.syncId = item.optString("syncId", "");
                JSONObject remoteItem = item.optJSONObject("mangaRemote");
                if (!canRestore(context, database, book, remoteItem)) {
                    skipped++;
                    continue;
                }
                List<ChapterEntity> chapters = null;
                if (remoteItem == null) {
                    chapters = localChapters(book, item.optJSONArray("localChapters"));
                    if (chapters.isEmpty()) {
                        // Metadata-only placeholders can be rebound. They must never publish an empty archive.
                        book.totalChapters = 0;
                        book.storageDirPath = book.originalFilePath = book.coverPath = "";
                    }
                }
                long restoredBookId = database.bookDao().insert(book);
                if (chapters != null && !chapters.isEmpty()) {
                    for (ChapterEntity chapter : chapters) chapter.bookId = restoredBookId;
                    database.chapterDao().insertAll(chapters);
                }
                if (remoteItem != null) {
                    MangaRemoteBook remote = new MangaRemoteBook();
                    remote.bookId = restoredBookId;
                    remote.sourceId = remoteItem.optString("sourceId", "mangadex");
                    remote.remoteId = remoteItem.optString("remoteId", "");
                    remote.sourceUrl = remoteItem.optString("sourceUrl", "");
                    remote.coverUrl = remoteItem.optString("coverUrl", "");
                    remote.language = remoteItem.optString("language", "zh");
                    remote.lastSyncedAt = System.currentTimeMillis();
                    database.mangaRemoteBookDao().insertNew(remote);
                    BookOrigin origin = new BookOrigin();
                    origin.bookId = restoredBookId;
                    origin.sourceId = remote.sourceId;
                    origin.bookUrl = remote.sourceUrl;
                    origin.automatic = false;
                    database.bookDao().rememberOrigin(origin);
                    JSONArray remoteChapters = remoteItem.optJSONArray("chapters");
                    if (remoteChapters != null) {
                        List<MangaRemoteChapter> restored = new ArrayList<>();
                        for (int j = 0; j < remoteChapters.length(); j++) {
                            JSONObject saved = remoteChapters.getJSONObject(j);
                            MangaRemoteChapter chapter = new MangaRemoteChapter();
                            chapter.bookId = restoredBookId;
                            chapter.remoteId = saved.optString("remoteId", "");
                            chapter.title = saved.optString("title", "");
                            chapter.volume = saved.optString("volume", "");
                            chapter.chapterNumber = saved.optString("chapterNumber", "");
                            chapter.language = saved.optString("language", "zh");
                            chapter.groupName = saved.optString("groupName", "");
                            chapter.chapterIndex = saved.optInt("chapterIndex", j);
                            chapter.pageCount = saved.optInt("pageCount", 0);
                            chapter.unavailable = saved.optBoolean("unavailable", false);
                            chapter.publishedAt = saved.optLong("publishedAt", 0L);
                            if (!chapter.remoteId.isEmpty()) restored.add(chapter);
                        }
                        if (!restored.isEmpty()) database.mangaRemoteChapterDao().insertAll(restored);
                    }
                }
                JSONArray bookmarks = item.optJSONArray("bookmarks");
                if (bookmarks != null) {
                    for (int j = 0; j < bookmarks.length(); j++) {
                        JSONObject saved = bookmarks.getJSONObject(j);
                        BookmarkEntity bookmark = new BookmarkEntity();
                        bookmark.bookId = restoredBookId;
                        bookmark.chapterIndex = saved.optInt("chapterIndex", 0);
                        bookmark.pageIndex = saved.optInt("pageIndex", 0);
                        bookmark.pageStartOffset = saved.optInt("pageStartOffset", 0);
                        bookmark.chapterTitle = saved.optString("chapterTitle", "");
                        bookmark.summary = saved.optString("summary", "");
                        bookmark.createdAt = saved.optLong("createdAt", System.currentTimeMillis());
                        database.bookmarkDao().insert(bookmark);
                    }
                }
                JSONArray notes = item.optJSONArray("notes");
                if (notes != null) {
                    for (int j = 0; j < notes.length(); j++) {
                        JSONObject saved = notes.getJSONObject(j);
                        NoteEntity note = new NoteEntity();
                        note.bookId = restoredBookId;
                        note.chapterIndex = saved.optInt("chapterIndex", 0);
                        note.pageIndex = saved.optInt("pageIndex", 0);
                        note.pageStartOffset = saved.optInt("pageStartOffset", 0);
                        note.chapterTitle = saved.optString("chapterTitle", "");
                        note.selectedText = saved.optString("selectedText", "");
                        note.noteText = saved.optString("noteText", "");
                        note.color = saved.optInt("color", 0x66FFE08A);
                        note.createdAt = saved.optLong("createdAt", System.currentTimeMillis());
                        database.noteDao().insert(note);
                    }
                }
            }
        }
        JSONArray folderMeta = root.optJSONArray("folderMeta");
        if (folderMeta != null) {
            for (int i = 0; i < folderMeta.length(); i++) {
                JSONObject item = folderMeta.getJSONObject(i);
                String name = item.optString("name", "");
                if ("未分类".equals(normalizeCategory(name)) || database.folderMetaDao().getByName(name) != null) {
                    continue;
                }
                FolderMetaEntity meta = new FolderMetaEntity();
                meta.name = name;
                meta.pinnedAt = item.optLong("pinnedAt", 0L);
                meta.updatedAt = item.optLong("updatedAt", System.currentTimeMillis());
                database.folderMetaDao().save(meta);
            }
        }
        JSONArray daily = root.optJSONArray("dailyReading");
        if (daily != null) {
            for (int i = 0; i < daily.length(); i++) {
                JSONObject item = daily.getJSONObject(i);
                com.wjnocal.novelreader.data.DailyReadingEntity entity = new com.wjnocal.novelreader.data.DailyReadingEntity();
                entity.date = item.optString("date", "");
                entity.readingMillis = item.optLong("readingMillis", 0L);
                if (!entity.date.isEmpty()) {
                    DailyReadingEntity existing = database.dailyReadingDao().getByDate(entity.date);
                    if (existing == null || existing.readingMillis < entity.readingMillis) {
                        database.dailyReadingDao().save(entity);
                    }
                }
            }
        }
        return skipped;
    }

    // A legacy local backup knows only the standard numbered chapter paths. Newer backups
    // also cover re-split chapters and books previously restored from WebDAV.
    private static List<ChapterEntity> localChapters(BookEntity book, JSONArray saved) throws Exception {
        List<ChapterEntity> rows = new ArrayList<>();
        if (book.storageDirPath.isEmpty() || (saved != null && saved.length() != book.totalChapters))
            return rows;
        File dir = new File(book.storageDirPath);
        for (int i = 0; i < book.totalChapters; i++) {
            JSONObject item = saved == null ? null : saved.getJSONObject(i);
            String name = item == null ? String.format(Locale.US, "chapters/%04d.txt", i) : item.getString("file");
            String path = containedFile(dir, new File(dir, name).getPath());
            if (path.isEmpty() || !new File(path).isFile()) return java.util.Collections.emptyList();
            ChapterEntity row = new ChapterEntity();
            row.chapterIndex = i;
            row.title = item == null ? "第 " + (i + 1) + " 章" : item.optString("title", "");
            row.contentPath = path;
            rows.add(row);
        }
        return rows;
    }

    private static boolean canRestore(Context context, AppDatabase db, BookEntity book, JSONObject remote) throws Exception {
        if (book.title.trim().isEmpty() || book.isRemoteManga() != (remote != null)) return false;
        if (!book.syncId.isEmpty() && db.bookDao().getBySyncId(book.syncId) != null) return false;
        if (remote != null) {
            // Backups from before syncId was included must survive a local rename as well.
            String source = remote.optString("sourceId", "mangadex");
            String id = remote.optString("remoteId", "");
            if (source.trim().isEmpty() || id.trim().isEmpty()
                    || db.mangaRemoteBookDao().find(source, id) != null) return false;
            JSONArray chapters = remote.optJSONArray("chapters");
            if (chapters == null || chapters.length() == 0) return false;
            for (int i = 0; i < chapters.length(); i++) {
                if (chapters.getJSONObject(i).optString("remoteId").trim().isEmpty()) return false;
            }
            File directory = MangaShelf.directory(context, source, id);
            if (ArchiveSource.ID.equals(source)) {
                if (chapters.length() != 1 || !id.equals(chapters.getJSONObject(0).optString("remoteId"))) return false;
                ArchiveSource archive = new ArchiveSource(context);
                try {
                    List<String> pages = archive.pages(id);
                    for (String page : pages) if (archive.image(page, null).length() == 0) return false;
                    chapters.getJSONObject(0).put("pageCount", pages.size());
                } catch (java.io.IOException missing) {
                    return false;
                }
                book.coverPath = new File(directory, "p0").getAbsolutePath();
            } else {
                book.coverPath = "";
            }
            book.storageDirPath = directory.getAbsolutePath();
            book.originalFilePath = "";
        } else {
            BookEntity existing = book.isComic() ? db.bookDao().getEpubComicByTitle(book.title)
                    : db.bookDao().getNovelByTitle(book.title);
            if (existing != null) return false;
            if (!book.storageDirPath.isEmpty()) {
                File directory = new File(book.storageDirPath).getCanonicalFile();
                if (!new File(context.getFilesDir(), "books").getCanonicalFile().equals(directory.getParentFile())) {
                    // A backup copied from a different Android profile can still restore the notes.
                    book.storageDirPath = book.originalFilePath = book.coverPath = "";
                    return true;
                }
                book.storageDirPath = directory.getPath();
                book.originalFilePath = containedFile(directory, book.originalFilePath);
                book.coverPath = containedFile(directory, book.coverPath);
            } else {
                book.originalFilePath = book.coverPath = "";
            }
        }
        return !db.bookDao().usesStorage(book.storageDirPath);
    }

    private static String containedFile(File directory, String path) throws java.io.IOException {
        if (path.isEmpty()) return "";
        String file = new File(path).getCanonicalPath();
        return file.startsWith(directory.getPath() + File.separator) ? file : "";
    }
}
