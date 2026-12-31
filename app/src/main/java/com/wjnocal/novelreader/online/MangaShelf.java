package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookOrigin;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Creates and refreshes the local shelf representation of a remote manga. */
public final class MangaShelf {
    public static final String FILE_TYPE = "remote-manga";

    private MangaShelf() { }

    /** Read chapter state on the shelf worker, keeping only a small batch in memory. */
    public static void populateShelf(Context context, AppDatabase db, Map<Long, BookEntity> books) {
        for (MangaRemoteBook remote : db.mangaRemoteBookDao().all()) {
            BookEntity book = books.get(remote.bookId);
            if (book != null) book.comicSource = remote.sourceId;
        }
        SharedPreferences settings = context.getSharedPreferences("comic_sources", 0);
        ComicRuleStore rules = ComicRuleStore.get(context);
        List<Long> ids = new ArrayList<>(books.keySet());
        for (int from = 0; from < ids.size();) {
            int to = from;
            int budget = 1024;
            // Long series (or unknown counts from old backups) load individually.
            while (to < ids.size() && to - from < 64) {
                int count = books.get(ids.get(to)).totalChapters;
                if (to > from && (count <= 0 || count > budget)) break;
                to++;
                if (count <= 0 || count >= budget) break;
                budget -= count;
            }
            List<Long> batch = ids.subList(from, to);
            Map<Long, List<MangaRemoteChapter>> chapters = db.mangaRemoteChapterDao().forShelf(batch);
            for (long id : batch) {
                BookEntity book = books.get(id);
                List<MangaRemoteChapter> rows = chapters.getOrDefault(id, Collections.emptyList());
                normalizeStored(rules.current(book.comicSource), rows);
                applyShelfState(book, rows, settings);
            }
            from = to;
        }
    }

    static void applyShelfState(BookEntity book, List<MangaRemoteChapter> rows, SharedPreferences settings) {
        long fallback = book.currentChapterIndex > 0 || book.currentPageIndex > 0 ? book.updatedAt : 0;
        book.comicReadAt = settings.getLong("readAt." + book.id, fallback);
        book.comicUpdateAt = settings.getLong("new." + book.id, 0);
        MangaRemoteChapter latest = null;
        book.unread = 0;
        book.offlineComic = false;
        book.remoteChapterLabel = null;
        book.chapterPages = 0;
        for (MangaRemoteChapter chapter : rows) {
            // Normalization may reverse display order. Progress always uses the stored index.
            if (chapter.chapterIndex == book.currentChapterIndex) {
                book.remoteChapterLabel = chapter.displayLabel();
                book.chapterPages = settings.getInt("chapterPages." + book.id + "." + chapter.remoteId, chapter.pageCount);
            }
            if (chapter.unavailable) continue;
            latest = chapter;
            String key = book.id + "." + chapter.remoteId;
            if (!book.offlineComic && "已下载".equals(settings.getString("queue." + key, ""))) book.offlineComic = true;
            if (book.finishedAt == 0 && !settings.contains("read." + key)) book.unread++;
        }
        book.latestComic = latest == null ? "" : latest.displayLabel();
        if (book.storageDirPath != null && book.storageDirPath.contains("/manga/local-archive/")) {
            book.latestComic = "";
            book.offlineComic = true;
        }
        book.illustration = ComicSources.PIX.equals(book.comicSource) && book.latestComic.startsWith("插画");
    }

    /** Old mapped shelves can still be stored newest-first until their next successful refresh. */
    public static boolean normalizeStored(ComicRule rule, List<MangaRemoteChapter> rows) {
        return rule != null && (ComicRule.HTML.equals(rule.adapter) || ComicRule.JSON.equals(rule.adapter))
                && MappedChapterOrder.normalize(rows, c -> c.volume, c -> c.chapterNumber, c -> c.title);
    }

    /** Adjust the reader snapshot only. Progress is written back by remoteId to the stored index. */
    static int readerStart(BookEntity book, List<MangaRemoteChapter> rows, int requested, ComicSource source) {
        if (book != null && source instanceof RuleComicSource && normalizeStored(((RuleComicSource) source).rule, rows)) {
            int last = rows.size() - 1;
            if (book.currentChapterIndex >= 0 && book.currentChapterIndex <= last)
                book.currentChapterIndex = last - book.currentChapterIndex;
            if (requested >= 0 && requested <= last) requested = last - requested;
        }
        return requested;
    }

    public static long save(Context context, ComicSource.Manga manga,
                            List<ComicSource.Chapter> chapters) {
        if (chapters==null || !ChapterCatalog.readable(chapters)) throw new IllegalArgumentException("没有可读章节，已保留原目录");
        AppDatabase database = AppDatabase.getInstance(context);
        return database.runInTransaction(() -> saveInTransaction(context, database, manga, chapters));
    }

    /** Count only chapters that could previously be opened. A new unavailable marker
     * must not silently replace a user's last usable translation. */
    public static boolean losesChapters(List<MangaRemoteChapter> saved,List<ComicSource.Chapter> incoming) {
        java.util.Set<String> active=new java.util.HashSet<>();
        for (ComicSource.Chapter row:incoming) if (!row.unavailable) active.add(row.id);
        for (MangaRemoteChapter prior:saved) if (!prior.unavailable && !active.contains(prior.remoteId)) return true;
        return false;
    }

    /** Reconcile a remote refresh only while the saved edition still exists. */
    public static boolean refresh(Context context,MangaRemoteBook remote,List<ComicSource.Chapter> rows) {
        if (!ChapterCatalog.readable(rows)) return false;
        return refresh(context,AppDatabase.getInstance(context),remote,rows);
    }

    static boolean refresh(Context context,AppDatabase db,MangaRemoteBook remote,List<ComicSource.Chapter> rows) {
        if (!ChapterCatalog.readable(rows)) return false;
        return db.runInTransaction(()->{
            BookEntity book=db.bookDao().getById(remote.bookId);
            MangaRemoteBook actual=db.mangaRemoteBookDao().findByBookId(remote.bookId);
            if (book==null || actual==null || remote.lastSyncedAt!=actual.lastSyncedAt) return false;
            List<MangaRemoteChapter> old=db.mangaRemoteChapterDao().getForBook(book.id);
            if (losesChapters(old,rows)) return false;
            ComicSource.Manga work=new ComicSource.Manga();
            work.id=remote.remoteId; work.source=remote.sourceId; work.title=book.title;
            work.author=book.author; work.description=book.description;
            work.webUrl=remote.sourceUrl; work.coverUrl=remote.coverUrl;
            saveInTransaction(context,db,work,rows);
            BookEntity refreshed=db.bookDao().getById(remote.bookId);
            refreshed.updatedAt=book.updatedAt;
            db.bookDao().update(refreshed);
            return true;
        });
    }

    static long saveInTransaction(Context context, AppDatabase database, ComicSource.Manga manga,
                                          List<ComicSource.Chapter> chapters) {
        MangaRemoteBook remote = database.mangaRemoteBookDao().find(manga.source, manga.id);
        BookEntity book = null;
        if (remote != null) {
            book = database.bookDao().getById(remote.bookId);
            if (book == null) remote = null;
        }
        if (remote == null) {
            book = new BookEntity();
            book.title = clean(manga.title, "未命名漫画");
            book.author = clean(manga.author, "未知作者");
            book.fileType = FILE_TYPE;
            book.category = "未分类";
            book.description = clean(manga.description, "");
            book.coverPath = "";
            book.originalFilePath = "";
            book.storageDirPath = directory(context, manga.source, manga.id).getAbsolutePath();
            book.createdAt = System.currentTimeMillis();
            book.updatedAt = book.createdAt;
            book.syncId = java.util.UUID.randomUUID().toString();
            long id = database.bookDao().insert(book);
            book.id = id;
            remote = new MangaRemoteBook();
            remote.bookId = id;
            remote.sourceId = manga.source;
            remote.remoteId = manga.id;
        }
        book.title = clean(manga.title, book.title);
        book.author = clean(manga.author, book.author);
        book.description = clean(manga.description, book.description);
        String currentChapterId = "";
        List<MangaRemoteChapter> previousChapters = database.mangaRemoteChapterDao().getForBook(book.id);
        if (book.currentChapterIndex >= 0 && book.currentChapterIndex < previousChapters.size()) {
            currentChapterId = previousChapters.get(book.currentChapterIndex).remoteId;
        }
        book.totalChapters = chapters == null ? 0 : chapters.size();
        book.updatedAt = System.currentTimeMillis();
        database.bookDao().update(book);

        remote.sourceUrl = manga.webUrl == null ? "" : manga.webUrl;
        remote.coverUrl = manga.coverUrl == null ? "" : manga.coverUrl;
        remote.language = MangaDexSource.ID.equals(manga.source) ? "zh" : "";
        remote.lastSyncedAt = book.updatedAt;
        database.mangaRemoteBookDao().save(remote);

        BookOrigin origin = new BookOrigin();
        origin.bookId = book.id;
        origin.sourceId = manga.source;
        origin.bookUrl = remote.sourceUrl;
        origin.automatic = false;
        database.bookDao().rememberOrigin(origin);

        database.mangaRemoteChapterDao().deleteForBook(book.id);
        List<MangaRemoteChapter> rows = new ArrayList<>();
        if (chapters != null) {
            for (int i = 0; i < chapters.size(); i++) {
                ComicSource.Chapter source = chapters.get(i);
                MangaRemoteChapter row = new MangaRemoteChapter();
                row.bookId = book.id;
                row.remoteId = source.id;
                row.title = clean(source.title, "第 " + (i + 1) + " 话");
                row.volume = clean(source.volume, "");
                row.chapterNumber = clean(source.number, "");
                boolean dex=MangaDexSource.ID.equals(manga.source);
                row.language = clean(source.language, dex?"zh":"");
                row.groupName = clean(source.group, dex?"未知汉化组":"");
                row.chapterIndex = i;
                row.pageCount = source.pageCount;
                row.unavailable = source.unavailable;
                row.publishedAt = source.publishedAt;
                rows.add(row);
            }
        }
        if (!rows.isEmpty()) {
            database.mangaRemoteChapterDao().insertAll(rows);
            int previousPage = book.currentPageIndex;
            int preview=ComicSources.PIX.equals(manga.source) && previousChapters.isEmpty()
                    ?context.getSharedPreferences("pixiv_library",0).getInt("page."+manga.id,-1):-1;
            MangaRemoteChapter prior = currentChapterId.isEmpty()?null:previousChapters.get(book.currentChapterIndex);
            book.currentChapterIndex = 0;
            for (MangaRemoteChapter row:rows) if (!row.unavailable) { book.currentChapterIndex=row.chapterIndex; break; }
            book.currentPageIndex = 0;
            for (MangaRemoteChapter row : rows) {
                if (row.unavailable) continue;
                if (prior!=null && ChapterCatalog.identity(prior.volume,prior.chapterNumber,prior.remoteId)
                        .equals(ChapterCatalog.identity(row.volume,row.chapterNumber,row.remoteId))) {
                    book.currentChapterIndex=row.chapterIndex;
                }
                if (row.remoteId.equals(currentChapterId)) {
                    book.currentChapterIndex = row.chapterIndex;
                    book.currentPageIndex = previousPage;
                    break;
                }
            }
            if(preview>=0){
                book.currentPageIndex=Math.min(preview,Math.max(0,rows.get(0).pageCount-1));
                ChapterCatalog.prefs(context).edit().putLong("readAt."+book.id,book.updatedAt)
                        .putInt("read."+book.id+"."+manga.id,book.currentPageIndex).apply();
            }
            database.bookDao().update(book);
        }
        return book.id;
    }

    public static void downloadCover(Context context, long bookId, String url) {
        if (url == null || url.trim().isEmpty()) return;
        AppDatabase database = AppDatabase.getInstance(context);
        BookEntity book = database.bookDao().getById(bookId);
        if (book == null) return;
        File target = new File(context.getFilesDir(), "manga/covers/" + bookId + ".jpg");
        try {
            MangaRemoteBook remote = database.mangaRemoteBookDao().findByBookId(bookId);
            if (remote == null) return;
            new ComicSources(context).reader(remote.sourceId).image(url, target);
            database.bookDao().updateMangaCover(bookId, target.getAbsolutePath());
        } catch (Exception ignored) { }
    }

    private static String clean(String value, String fallback) {
        String result = value == null ? "" : value.replaceAll("\\s+", " ").trim();
        return result.isEmpty() ? fallback : result;
    }

    public static File directory(Context context, String source, String id) {
        // Rule identifiers can contain Han characters or other punctuation. Replacing
        // every such character with "_" can alias two unrelated shelf directories.
        String work=ComicSources.custom(source) || source!=null && source.startsWith("catalog-")
                ? okio.ByteString.encodeUtf8(id).sha256().hex() : safe(id);
        return new File(context.getFilesDir(), "manga/" + safe(source) + "/" + work);
    }

    private static String safe(String value) {
        return value == null ? "unknown" : value.replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
