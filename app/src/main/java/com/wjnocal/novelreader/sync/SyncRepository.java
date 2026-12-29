package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.net.Uri;

import com.wjnocal.novelreader.LocalNetworkAccess;
import com.wjnocal.novelreader.UserProfile;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookmarkEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.DailyReadingEntity;
import com.wjnocal.novelreader.data.FolderMetaEntity;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.data.NoteEntity;
import com.wjnocal.novelreader.data.ReadingEventEntity;
import com.wjnocal.novelreader.data.ReaderSettingsEntity;
import com.wjnocal.novelreader.data.SyncTombstoneEntity;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.MangaShelf;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/** Merges Room data and complete book payloads with a user-owned WebDAV directory. */
public class SyncRepository {
    static final String ROOT = "NovelReaderSync/";
    private static final String MANIFEST = ROOT + "manifest.json";
    static final ReentrantLock SYNC_LOCK = new ReentrantLock();

    /** Keep an archive upload/restore from overlapping the short catalog publication step. */
    public static void publishBookUpdate(Runnable commit) throws InterruptedException {
        SYNC_LOCK.lockInterruptibly();
        try {
            commit.run();
        } finally {
            SYNC_LOCK.unlock();
        }
    }

    private final Context context;
    final AppDatabase database;

    public interface Listener {
        void onProgress(String message, int percent);
    }

    public SyncRepository(Context context) {
        this(context, AppDatabase.getInstance(context.getApplicationContext()));
    }

    SyncRepository(Context context, AppDatabase database) {
        this.context = context.getApplicationContext();
        this.database = database;
    }

    public void testConnection(SyncPreferences.Config config) throws Exception {
        clientFor(config, new SyncCancellationToken()).testConnection();
    }

    private WebDavClient clientFor(SyncPreferences.Config config, SyncCancellationToken cancellation)
            throws LocalNetworkAccess.PermissionRequired {
        LocalNetworkAccess.requireAccess(context, okhttp3.HttpUrl.parse(config.url), "WebDAV 同步");
        return new WebDavClient(config, cancellation);
    }

    public void sync(SyncCancellationToken cancellation, Listener listener) throws Exception {
        if (!SyncPreferences.isEnabled(context)) {
            throw new IllegalStateException("请先保存 WebDAV 配置");
        }
        String account=CloudSync.space(SyncPreferences.get(context));
        if (CloudSync.choosing(context)) throw new IllegalStateException("请先选择云端书架或旧版同步");
        if (CloudSync.enabled(context)) {
            progress(listener, "正在同步所选书籍", 10);
            CloudSync.run(context, listener == null ? "automatic" : "sync", new JSONObject().put("space",account), cancellation);
            progress(listener, SyncPreferences.status(context), 100);
            return;
        }
        if (!SYNC_LOCK.tryLock()) {
            throw new IllegalStateException("已有同步任务正在进行");
        }
        try {
            SyncPreferences.Config config = SyncPreferences.get(context);
            if (!config.isComplete() || !account.equals(CloudSync.space(config))
                    || CloudSync.enabled(context) || CloudSync.choosing(context))
                throw new IllegalStateException("账号或同步方式已变化，请重新同步");
            SyncPreferences.setStatus(context, "正在同步");
            WebDavClient client = clientFor(config, cancellation);
            progress(listener, "连接 WebDAV 服务器", 4);
            client.testConnection();
            client.ensureDirectory(ROOT + "objects/");
            client.ensureDirectory(ROOT + "avatars/");
            client.ensureDirectory(ROOT + "tmp/");
            client.ensureDirectory(ROOT + "history/");

            syncManifests(client, cancellation, listener);
            long now = System.currentTimeMillis();
            SyncPreferences.setLastSync(context, now);
            SyncPreferences.setStatus(context, "同步完成 " + formatTime(now));
            progress(listener, "同步完成", 100);
        } catch (ProgressConflictException e) {
            SyncPreferences.setStatus(context, "等待选择同名书籍的阅读进度");
            throw e;
        } catch (InterruptedException e) {
            SyncPreferences.setStatus(context, "同步已取消");
            throw new IllegalStateException("同步已取消");
        } catch (Exception e) {
            SyncPreferences.setStatus(context, "同步失败：" + safeMessage(e));
            throw e;
        } finally {
            SYNC_LOCK.unlock();
        }
    }

    void syncManifests(WebDavClient client, SyncCancellationToken cancellation, Listener listener) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            cancellation.throwIfCancelled();
            progress(listener, "整理本机同步数据", 10);
            prepareLocalState();
            String etag = client.etag(MANIFEST);
            byte[] previous = client.getBytes(MANIFEST);
            JSONObject remote = previous == null ? new JSONObject()
                    : new JSONObject(new String(previous, StandardCharsets.UTF_8));
            ComicManifest comics = new ComicManifest(client, remote);
            List<ProgressConflict> conflicts = findProgressConflicts(remote);
            if (!conflicts.isEmpty()) throw new ProgressConflictException(conflicts);

            progress(listener, "合并服务器数据", 24);
            mergeRemote(client, remote, cancellation, listener);
            progress(listener, "上传书籍和头像", 56);
            JSONObject output = buildManifest(client, cancellation, listener, comics);
            cancellation.throwIfCancelled();
            if (previous != null) client.putAtomic(ROOT + "history/previous-manifest.json", previous, null);
            try {
                progress(listener, "发布同步清单", 92);
                // Publish and verify comics before removing legacy mixed records. On any
                // conflict re-read BOTH files, including a comic write that already succeeded.
                comics.publish(client, output);
                cancellation.throwIfCancelled();
                client.putManifest(MANIFEST, output.toString().getBytes(StandardCharsets.UTF_8), etag, previous);
                return;
            } catch (WebDavClient.ConcurrentSyncException conflict) {
                if (attempt == 1) throw new IllegalStateException("同步冲突，请稍后重试", conflict);
            }
        }
    }

    public static void requestAutomatic(Context context) {
        SyncScheduler.request(context);
    }

    public static void recordDeletion(Context context, String type, String syncId, long deletedAt) {
        if (syncId == null || syncId.trim().isEmpty()) {
            return;
        }
        AppDatabase database = AppDatabase.getInstance(context.getApplicationContext());
        SyncTombstoneEntity tombstone = new SyncTombstoneEntity();
        tombstone.entityType = type;
        tombstone.syncId = syncId;
        tombstone.key = type + ":" + syncId;
        tombstone.deletedAt = deletedAt;
        if (!CloudSync.recordRemoval(context,tombstone.key,deletedAt))
            database.syncTombstoneDao().save(tombstone);
        requestAutomatic(context);
    }

    public static void recordReadingEvent(Context context, String date, long millis) {
        if (millis <= 0L || date == null || date.isEmpty()) {
            return;
        }
        ReadingEventEntity event = new ReadingEventEntity();
        event.syncId = UUID.randomUUID().toString();
        event.date = date;
        event.readingMillis = millis;
        event.createdAt = System.currentTimeMillis();
        SyncPreferences.Config current=SyncPreferences.get(context);
        if (current.isComplete()) CloudSync.eventOrigins(context).edit()
                .putString(event.syncId,CloudSync.space(current)).apply();
        AppDatabase.getInstance(context.getApplicationContext()).readingEventDao().insert(event);
        requestAutomatic(context);
    }

    public static final class ProgressConflict {
        public final String localSyncId;
        public final String remoteSyncId;
        public final String title;
        public final int localChapterIndex;
        public final int remoteChapterIndex;
        public final int remoteScrollY;
        public final int remotePageIndex;
        public final int remotePageStartOffset;
        public final long remoteFinishedAt;

        private ProgressConflict(BookEntity local, JSONObject remote) {
            localSyncId = local.syncId;
            remoteSyncId = remote.optString("syncId", "");
            title = remote.optString("title", local.title == null ? "" : local.title);
            localChapterIndex = local.currentChapterIndex;
            remoteChapterIndex = remote.optInt("currentChapterIndex", 0);
            remoteScrollY = remote.optInt("scrollY", 0);
            remotePageIndex = remote.optInt("currentPageIndex", 0);
            remotePageStartOffset = remote.optInt("currentPageStartOffset", 0);
            remoteFinishedAt = remote.optLong("finishedAt", 0L);
        }
    }

    public static final class ProgressConflictException extends Exception {
        private final List<ProgressConflict> conflicts;

        private ProgressConflictException(List<ProgressConflict> conflicts) {
            super("发现同名书籍，请选择保留的阅读进度");
            this.conflicts = new ArrayList<>(conflicts);
        }

        public List<ProgressConflict> getConflicts() {
            return conflicts;
        }
    }

    /** Only link an unmatched pair. No choice of progress authorizes deleting an existing book. */
    public void resolveProgressConflict(ProgressConflict conflict, boolean keepRemoteProgress) {
        database.runInTransaction(() -> {
            BookEntity local = database.bookDao().getBySyncId(conflict.localSyncId);
            if (local == null || local.isComic() || !safeTitle(local.title).equals(safeTitle(conflict.title))
                    || database.bookDao().getBySyncId(conflict.remoteSyncId) != null) {
                throw new IllegalStateException("书架已变化，请重新同步");
            }
            if (keepRemoteProgress) {
                local.currentChapterIndex = conflict.remoteChapterIndex;
                local.scrollY = conflict.remoteScrollY;
                local.currentPageIndex = conflict.remotePageIndex;
                local.currentPageStartOffset = conflict.remotePageStartOffset;
                local.finishedAt = conflict.remoteFinishedAt;
            }
            long now = System.currentTimeMillis();
            local.syncId = conflict.remoteSyncId;
            local.updatedAt = now;
            local.syncUpdatedAt = now;
            database.bookDao().update(local);
        });
    }

    private static boolean comicRecord(JSONObject item) {
        String type = item.optString("fileType");
        return MangaShelf.FILE_TYPE.equals(type) || "epub-comic".equals(type)
                || item.has("publicComic") || item.has("archivePages");
    }

    List<ProgressConflict> findProgressConflicts(JSONObject remote) {
        List<ProgressConflict> conflicts = new ArrayList<>();
        JSONArray books = remote.optJSONArray("books");
        if (books == null) return conflicts;

        // Match stable identities first, even if a book has been renamed. Only unmatched,
        // unambiguous text books may fall back to the legacy title-based progress prompt.
        Set<String> remoteIds = new HashSet<>();
        Set<String> localIds = new HashSet<>();
        for (JSONArray items : new JSONArray[]{books, remote.optJSONArray("localArchives")}) {
            if (items == null) continue;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) remoteIds.add(item.optString("syncId"));
            }
        }
        Map<String, BookEntity> localTitles = new HashMap<>();
        for (BookEntity local : database.bookDao().getAll()) {
            localIds.add(local.syncId);
            if (local.isComic() || remoteIds.contains(local.syncId) || empty(local.syncId)) continue;
            String title = safeTitle(local.title);
            localTitles.put(title, localTitles.containsKey(title) ? null : local);
        }
        Map<String, ProgressConflict> candidates = new HashMap<>();
        for (int i = 0; i < books.length(); i++) {
            JSONObject item = books.optJSONObject(i);
            if (item == null || comicRecord(item) || item.optInt("totalChapters", -1) == 0) continue;
            String id = item.optString("syncId");
            String title = item.optString("title").trim();
            BookEntity local = localTitles.get(title);
            if (local == null || empty(id) || empty(title) || localIds.contains(id)) continue;
            candidates.put(title, candidates.containsKey(title) ? null : new ProgressConflict(local, item));
        }
        for (ProgressConflict conflict : candidates.values()) if (conflict != null) conflicts.add(conflict);
        return conflicts;
    }

    private void prepareLocalState() {
        long now = System.currentTimeMillis();
        database.runInTransaction(() -> {
            for (BookEntity book : database.bookDao().getAll()) {
                boolean changed = false;
                if (empty(book.syncId)) {
                    book.syncId = UUID.randomUUID().toString();
                    changed = true;
                }
                if (book.syncUpdatedAt <= 0L) {
                    book.syncUpdatedAt = book.updatedAt > 0L ? book.updatedAt : now;
                    changed = true;
                }
                if (changed) {
                    database.bookDao().update(book);
                }
            }
            for (BookmarkEntity bookmark : database.bookmarkDao().getAll()) {
                if (empty(bookmark.syncId) || bookmark.updatedAt <= 0L) {
                    bookmark.syncId = empty(bookmark.syncId) ? UUID.randomUUID().toString() : bookmark.syncId;
                    bookmark.updatedAt = bookmark.createdAt > 0L ? bookmark.createdAt : now;
                    database.bookmarkDao().update(bookmark);
                }
            }
            for (NoteEntity note : database.noteDao().getAll()) {
                if (empty(note.syncId) || note.updatedAt <= 0L) {
                    note.syncId = empty(note.syncId) ? UUID.randomUUID().toString() : note.syncId;
                    note.updatedAt = note.createdAt > 0L ? note.createdAt : now;
                    database.noteDao().update(note);
                }
            }
            for (FolderMetaEntity folder : database.folderMetaDao().getAll()) {
                if (empty(folder.syncId)) {
                    folder.syncId = UUID.randomUUID().toString();
                    database.folderMetaDao().save(folder);
                }
            }
            for (DailyReadingEntity daily : database.dailyReadingDao().getAll()) {
                String legacyId = "legacy-" + daily.date;
                if (database.readingEventDao().getBySyncId(legacyId) == null) {
                    ReadingEventEntity event = new ReadingEventEntity();
                    event.syncId = legacyId;
                    event.date = daily.date;
                    event.readingMillis = daily.readingMillis;
                    event.createdAt = now;
                    database.readingEventDao().insert(event);
                }
            }
        });
        if (SyncPreferences.nameUpdatedAt(context) <= 0L) {
            SyncPreferences.markNameChanged(context);
        }
        if (new File(context.getFilesDir(), "avatars/current_avatar.png").isFile()
                && SyncPreferences.avatarUpdatedAt(context) <= 0L) {
            SyncPreferences.markAvatarChanged(context);
        }
        if (SyncPreferences.settingsUpdatedAt(context) <= 0L) {
            SyncPreferences.markSettingsChanged(context);
        }
    }

    void mergeRemote(WebDavClient client, JSONObject remote, SyncCancellationToken cancellation, Listener listener) throws Exception {
        applyRemoteTombstones(remote.optJSONArray("tombstones"));
        JSONArray books = remote.optJSONArray("books");
        if (books != null) {
            for (int i = 0; i < books.length(); i++) {
                cancellation.throwIfCancelled();
                applyRemoteBook(client, books.getJSONObject(i), cancellation);
                progress(listener, "恢复服务器书籍 " + (i + 1) + "/" + books.length(), 25 + Math.min(25, (i + 1) * 25 / Math.max(1, books.length())));
            }
        }
        JSONArray archives = remote.optJSONArray("localArchives");
        if (archives != null) {
            for (int i = 0; i < archives.length(); i++) {
                cancellation.throwIfCancelled();
                JSONObject archive = archives.getJSONObject(i);
                if (archive.has("archivePages")) applyRemoteBook(client, archive, cancellation);
            }
        }
        applyRemoteBookmarks(remote.optJSONArray("bookmarks"));
        applyRemoteNotes(remote.optJSONArray("notes"));
        applyRemoteFolders(remote.optJSONArray("folders"));
        applyRemoteProfile(client, remote.optJSONObject("profile"), cancellation);
        applyRemoteSettings(remote.optJSONObject("readerSettings"));
        applyRemoteReadingEvents(remote.optJSONArray("readingEvents"));
    }

    private void applyRemoteTombstones(JSONArray items) {
        if (items == null) {
            return;
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String type = item.optString("type", "");
            String syncId = item.optString("syncId", "");
            long deletedAt = item.optLong("deletedAt", 0L);
            if (empty(type) || empty(syncId) || deletedAt <= 0L) {
                continue;
            }
            SyncTombstoneEntity local = database.syncTombstoneDao().getByKey(type + ":" + syncId);
            if (local != null && local.deletedAt >= deletedAt) {
                continue;
            }
            if ("book".equals(type)) {
                BookEntity book = database.bookDao().getBySyncId(syncId);
                if (book != null && book.isRemoteManga()) {
                    MangaRemoteBook origin = database.mangaRemoteBookDao().findByBookId(book.id);
                    if (origin != null && !ArchiveSource.ID.equals(origin.sourceId)
                            && !PublicComicSync.supported(origin.sourceId)) continue;
                }
                if (book != null && book.syncUpdatedAt <= deletedAt) {
                    database.bookDao().delete(book);
                    BookArchive.removeUnusedPayload(context, database, book.storageDirPath);
                }
            } else if ("bookmark".equals(type)) {
                BookmarkEntity itemToDelete = database.bookmarkDao().getBySyncId(syncId);
                if (itemToDelete != null && itemToDelete.updatedAt <= deletedAt) {
                    database.bookmarkDao().delete(itemToDelete);
                }
            } else if ("note".equals(type)) {
                NoteEntity itemToDelete = database.noteDao().getBySyncId(syncId);
                if (itemToDelete != null && itemToDelete.updatedAt <= deletedAt) {
                    database.noteDao().delete(itemToDelete);
                }
            } else if ("folder".equals(type)) {
                FolderMetaEntity folder = database.folderMetaDao().getBySyncId(syncId);
                if (folder != null && folder.updatedAt <= deletedAt) {
                    database.folderMetaDao().deleteByName(folder.name);
                }
            }
            SyncTombstoneEntity saved = new SyncTombstoneEntity();
            saved.entityType = type;
            saved.syncId = syncId;
            saved.key = type + ":" + syncId;
            saved.deletedAt = deletedAt;
            database.syncTombstoneDao().save(saved);
        }
    }

    void applyRemoteBook(WebDavClient client, JSONObject item, SyncCancellationToken cancellation) throws Exception {
        if (PublicComicSync.unknown(item)) return;
        String syncId = item.optString("syncId", "");
        long updatedAt = item.optLong("updatedAt", 0L);
        if (empty(syncId) || isDeleted("book", syncId, updatedAt)) {
            return;
        }
        BookEntity local = database.bookDao().getBySyncId(syncId);
        if (local != null && local.isComic() != comicRecord(item)) return;
        if (MangaShelf.FILE_TYPE.equals(item.optString("fileType"))) {
            if (local != null && !local.isRemoteManga()) return;
            BookEntity comic = new BookEntity();
            copyBook(item, comic);
            comic.syncId = syncId;
            comic.syncUpdatedAt = updatedAt;
            if (item.has("publicComic")) {
                PublicComicSync.restore(context, database, comic, item.getJSONObject("publicComic"));
            } else if (item.has("archivePages")) {
                LocalArchiveSync.restore(context, database, client, cancellation, comic, item);
            }
            // Legacy remote-manga payloads contain just a cover. Never import them as novels.
            return;
        }
        if (item.has("publicComic") || item.has("archivePages") || (local != null && local.isRemoteManga())) return;
        String contentHash = item.optString("contentHash", "");
        int expected = item.optInt("totalChapters", -1);
        // Old JSON restores could publish a fresh timestamp with an empty chapter table.
        // A timestamp may decide whose progress wins, never whether a missing book can be repaired.
        if (empty(contentHash) || expected == 0) return;
        boolean missing = local == null || local.totalChapters <= 0
                || database.chapterDao().countForBook(local.id) != local.totalChapters;
        boolean preserveProgress = local != null && local.syncUpdatedAt > updatedAt;
        if (preserveProgress && !missing) return;
        BookArchive.RestoredPayload payload = null;
        if (missing || !contentHash.equals(local.syncContentHash)) {
            if (!contentHash.matches("[a-fA-F0-9]{64}")) throw new IllegalArgumentException("同步书籍校验值无效");
            cancellation.throwIfCancelled();
            File cacheDir = new File(context.getFilesDir(), "sync-cache");
            if (!cacheDir.exists() && !cacheDir.mkdirs()) {
                throw new IllegalStateException("无法创建本地同步目录");
            }
            File temp = File.createTempFile("remote-book-", ".zip", cacheDir);
            try {
                client.download(ROOT + "objects/" + contentHash + ".zip", temp);
                if (!contentHash.equals(BookArchive.sha256(temp))) {
                    throw new IllegalArgumentException("服务器书籍文件校验失败");
                }
                payload = BookArchive.restore(context, temp, syncId, expected,
                        "epub-comic".equals(item.optString("fileType")));
            } finally {
                temp.delete();
            }
        } else if (expected > 0 && expected != local.totalChapters) {
            return;
        }
        if (local == null) local = new BookEntity();
        String previousPath = local.storageDirPath;
        int previousCount = local.totalChapters;
        if (!preserveProgress) {
            copyBook(item, local);
            local.syncUpdatedAt = updatedAt;
        }
        local.syncId = syncId;
        local.syncContentHash = contentHash;
        if (payload != null) {
            local.storageDirPath = payload.storageDirPath;
            local.originalFilePath = payload.originalFilePath;
            local.coverPath = payload.coverPath;
            local.totalChapters = payload.chapters.size();
            local.currentChapterIndex = Math.max(0, Math.min(local.currentChapterIndex, local.totalChapters - 1));
        } else {
            local.totalChapters = previousCount;
        }
        BookEntity saved = local;
        BookArchive.RestoredPayload files = payload;
        database.runInTransaction(() -> {
            if (saved.id == 0L) saved.id = database.bookDao().insert(saved);
            else database.bookDao().update(saved);
            if (files != null) {
                database.chapterDao().deleteForBook(saved.id);
                for (ChapterEntity chapter : files.chapters) chapter.bookId = saved.id;
                database.chapterDao().insertAll(files.chapters);
            }
        });
        if (files != null) BookArchive.removeUnusedPayload(context, database, previousPath);
    }

    private void applyRemoteBookmarks(JSONArray items) {
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String syncId = item.optString("syncId", "");
            long updatedAt = item.optLong("updatedAt", 0L);
            if (empty(syncId) || isDeleted("bookmark", syncId, updatedAt)) continue;
            BookmarkEntity local = database.bookmarkDao().getBySyncId(syncId);
            if (local != null && local.updatedAt > updatedAt) continue;
            BookEntity book = database.bookDao().getBySyncId(item.optString("bookSyncId", ""));
            if (book == null || book.isRemoteManga()) continue;
            if (local == null) local = new BookmarkEntity();
            local.bookId = book.id;
            local.chapterIndex = item.optInt("chapterIndex", 0);
            local.pageIndex = item.optInt("pageIndex", 0);
            local.pageStartOffset = item.optInt("pageStartOffset", 0);
            local.chapterTitle = item.optString("chapterTitle", "");
            local.summary = item.optString("summary", "");
            local.createdAt = item.optLong("createdAt", updatedAt);
            local.syncId = syncId;
            local.updatedAt = updatedAt;
            if (local.id == 0L) database.bookmarkDao().insert(local); else database.bookmarkDao().update(local);
        }
    }

    private void applyRemoteNotes(JSONArray items) {
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String syncId = item.optString("syncId", "");
            long updatedAt = item.optLong("updatedAt", 0L);
            if (empty(syncId) || isDeleted("note", syncId, updatedAt)) continue;
            NoteEntity local = database.noteDao().getBySyncId(syncId);
            if (local != null && local.updatedAt > updatedAt) continue;
            BookEntity book = database.bookDao().getBySyncId(item.optString("bookSyncId", ""));
            if (book == null || book.isRemoteManga()) continue;
            if (local == null) local = new NoteEntity();
            local.bookId = book.id;
            local.chapterIndex = item.optInt("chapterIndex", 0);
            local.pageIndex = item.optInt("pageIndex", 0);
            local.pageStartOffset = item.optInt("pageStartOffset", 0);
            local.chapterTitle = item.optString("chapterTitle", "");
            local.selectedText = item.optString("selectedText", "");
            local.noteText = item.optString("noteText", "");
            local.color = item.optInt("color", 0x66FFE08A);
            local.createdAt = item.optLong("createdAt", updatedAt);
            local.syncId = syncId;
            local.updatedAt = updatedAt;
            if (local.id == 0L) database.noteDao().insert(local); else database.noteDao().update(local);
        }
    }

    private void applyRemoteFolders(JSONArray items) {
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String syncId = item.optString("syncId", "");
            long updatedAt = item.optLong("updatedAt", 0L);
            if (empty(syncId) || isDeleted("folder", syncId, updatedAt)) continue;
            FolderMetaEntity local = database.folderMetaDao().getBySyncId(syncId);
            if (local != null && local.updatedAt > updatedAt) continue;
            String name = item.optString("name", "").trim();
            if (name.isEmpty() || "未分类".equals(name)) continue;
            if (local != null && !name.equals(local.name)) database.folderMetaDao().deleteByName(local.name);
            FolderMetaEntity sameName = database.folderMetaDao().getByName(name);
            if (sameName != null && (local == null || sameName != local)) local = sameName;
            if (local == null) local = new FolderMetaEntity();
            local.name = name;
            local.pinnedAt = item.optLong("pinnedAt", 0L);
            local.updatedAt = updatedAt;
            local.syncId = syncId;
            database.folderMetaDao().save(local);
        }
    }

    private void applyRemoteProfile(WebDavClient client, JSONObject profile, SyncCancellationToken cancellation) throws Exception {
        if (profile == null) return;
        long remoteNameAt = profile.optLong("nameUpdatedAt", 0L);
        if (remoteNameAt > SyncPreferences.nameUpdatedAt(context)) {
            UserProfile.saveNameFromSync(context, profile.optString("name", "默认用户"), remoteNameAt);
        }
        String hash = profile.optString("avatarHash", "");
        long remoteAvatarAt = profile.optLong("avatarUpdatedAt", 0L);
        if (remoteAvatarAt > SyncPreferences.avatarUpdatedAt(context) && empty(hash)) {
            UserProfile.clearAvatarFromSync(context, remoteAvatarAt);
            SyncPreferences.setAvatarHash(context, "");
        } else if (!empty(hash) && remoteAvatarAt > SyncPreferences.avatarUpdatedAt(context)) {
            cancellation.throwIfCancelled();
            File avatar = new File(context.getFilesDir(), "avatars/current_avatar.png");
            client.download(ROOT + "avatars/" + hash + ".png", avatar);
            if (!hash.equals(BookArchive.sha256(avatar))) {
                throw new IllegalArgumentException("服务器头像文件校验失败");
            }
            UserProfile.saveAvatarFromSync(context, Uri.fromFile(avatar), remoteAvatarAt);
            SyncPreferences.setAvatarHash(context, hash);
        }
    }

    private void applyRemoteSettings(JSONObject remote) {
        if (remote == null) return;
        long updatedAt = remote.optLong("updatedAt", 0L);
        if (updatedAt <= SyncPreferences.settingsUpdatedAt(context)) return;
        ReaderSettingsEntity settings = database.readerSettingsDao().get();
        if (settings == null) settings = new ReaderSettingsEntity();
        settings.textSizeSp = (float) remote.optDouble("textSizeSp", settings.textSizeSp);
        settings.lineSpacingMultiplier = (float) remote.optDouble("lineSpacingMultiplier", settings.lineSpacingMultiplier);
        settings.themeMode = remote.optInt("themeMode", settings.themeMode);
        settings.readMode = remote.optInt("readMode", settings.readMode);
        settings.fontMode = remote.optInt("fontMode", settings.fontMode);
        settings.paragraphSpacingDp = (float) remote.optDouble("paragraphSpacingDp", settings.paragraphSpacingDp);
        settings.firstLineIndentEm = (float) remote.optDouble("firstLineIndentEm", settings.firstLineIndentEm);
        settings.pageMarginDp = remote.optInt("pageMarginDp", settings.pageMarginDp);
        settings.pageTurnMode = remote.optInt("pageTurnMode", settings.pageTurnMode);
        database.readerSettingsDao().save(settings);
        SyncPreferences.setSettingsUpdatedAt(context, updatedAt);
    }

    private void applyRemoteReadingEvents(JSONArray items) {
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || empty(item.optString("syncId", ""))) continue;
            ReadingEventEntity event = new ReadingEventEntity();
            event.syncId = item.optString("syncId", "");
            event.date = item.optString("date", "");
            event.readingMillis = item.optLong("readingMillis", 0L);
            event.createdAt = item.optLong("createdAt", 0L);
            database.readingEventDao().insert(event);
        }
        rebuildDailyReading();
    }

    JSONObject buildManifest(WebDavClient client, SyncCancellationToken cancellation, Listener listener) throws Exception {
        return buildManifest(client, cancellation, listener, null);
    }

    private JSONObject buildManifest(WebDavClient client, SyncCancellationToken cancellation, Listener listener,
                                     ComicManifest comics) throws Exception {
        JSONObject root = new JSONObject();
        root.put("schema", 1);
        root.put("deviceId", SyncPreferences.deviceId(context));
        root.put("updatedAt", System.currentTimeMillis());
        root.put("profile", buildProfile(client, cancellation));
        root.put("readerSettings", buildSettings());
        JSONArray books = new JSONArray();
        // Separate collection so older clients cannot parse a local comic as a novel.
        JSONArray archives = new JSONArray();
        List<BookEntity> localBooks = database.bookDao().getAll();
        for (int i = 0; i < localBooks.size(); i++) {
            cancellation.throwIfCancelled();
            BookEntity book = localBooks.get(i);
            if (comics != null && comics.protects(book.syncId)) continue;
            if (com.wjnocal.novelreader.online.OnlineDownloadState.isIncomplete(book)) continue;
            if (book.isRemoteManga()) {
                MangaRemoteBook origin = database.mangaRemoteBookDao().findByBookId(book.id);
                if (origin != null && ArchiveSource.ID.equals(origin.sourceId)) {
                    JSONObject archive = LocalArchiveSync.upload(context, database, client, cancellation,
                            book, origin.remoteId, bookJson(book));
                    archives.put(archive);
                } else {
                    JSONObject catalog = PublicComicSync.catalog(context, database, book.id);
                    if (catalog != null) books.put(bookJson(book).put("contentHash", "").put("publicComic", catalog));
                }
                // Private servers and incomplete catalogs must not fall back to generic uploads.
                continue;
            }
            if (book.totalChapters <= 0 || database.chapterDao().countForBook(book.id) != book.totalChapters) continue;
            ensureBookPayload(client, book, cancellation);
            books.put(bookJson(book));
            progress(listener, "准备书籍 " + (i + 1) + "/" + localBooks.size(), 56 + Math.min(26, (i + 1) * 26 / Math.max(1, localBooks.size())));
        }
        root.put("books", books);
        if (archives.length() > 0) root.put("localArchives", archives);
        root.put("bookmarks", bookmarksJson());
        root.put("notes", notesJson());
        root.put("folders", foldersJson());
        root.put("readingEvents", readingEventsJson());
        root.put("tombstones", tombstonesJson());
        return root;
    }

    private JSONObject buildProfile(WebDavClient client, SyncCancellationToken cancellation) throws Exception {
        JSONObject profile = new JSONObject();
        profile.put("name", UserProfile.name(context));
        profile.put("nameUpdatedAt", SyncPreferences.nameUpdatedAt(context));
        File avatar = new File(context.getFilesDir(), "avatars/current_avatar.png");
        String hash = "";
        if (avatar.isFile()) {
            cancellation.throwIfCancelled();
            hash = BookArchive.sha256(avatar);
            if (!client.exists(ROOT + "avatars/" + hash + ".png")) {
                client.putAtomic(ROOT + "avatars/" + hash + ".png", avatar, null);
            }
            SyncPreferences.setAvatarHash(context, hash);
        }
        profile.put("avatarHash", hash);
        profile.put("avatarUpdatedAt", SyncPreferences.avatarUpdatedAt(context));
        return profile;
    }

    private JSONObject buildSettings() throws Exception {
        ReaderSettingsEntity settings = database.readerSettingsDao().get();
        if (settings == null) settings = new ReaderSettingsEntity();
        JSONObject item = new JSONObject();
        item.put("updatedAt", SyncPreferences.settingsUpdatedAt(context));
        item.put("textSizeSp", settings.textSizeSp);
        item.put("lineSpacingMultiplier", settings.lineSpacingMultiplier);
        item.put("themeMode", settings.themeMode);
        item.put("readMode", settings.readMode);
        item.put("fontMode", settings.fontMode);
        item.put("paragraphSpacingDp", settings.paragraphSpacingDp);
        item.put("firstLineIndentEm", settings.firstLineIndentEm);
        item.put("pageMarginDp", settings.pageMarginDp);
        item.put("pageTurnMode", settings.pageTurnMode);
        return item;
    }

    private void ensureBookPayload(WebDavClient client, BookEntity book, SyncCancellationToken cancellation) throws Exception {
        if (empty(book.syncContentHash)) {
            List<ChapterEntity> chapters = database.chapterDao().getForBook(book.id);
            BookArchive.Archive archive = BookArchive.create(context, book, chapters);
            try {
                cancellation.throwIfCancelled();
                if (!client.exists(ROOT + "objects/" + archive.sha256 + ".zip")) {
                    client.putAtomic(ROOT + "objects/" + archive.sha256 + ".zip", archive.file, null);
                }
                book.syncContentHash = archive.sha256;
                database.bookDao().setContentHash(book.id, archive.sha256);
            } finally {
                archive.file.delete();
            }
        }
    }

    private JSONObject bookJson(BookEntity book) throws Exception {
        JSONObject item = new JSONObject();
        item.put("syncId", book.syncId);
        item.put("contentHash", book.syncContentHash);
        item.put("updatedAt", book.syncUpdatedAt);
        item.put("title", book.title);
        item.put("author", book.author);
        item.put("fileType", book.fileType);
        item.put("category", book.category);
        item.put("description", book.description);
        item.put("totalChapters", book.totalChapters);
        item.put("currentChapterIndex", book.currentChapterIndex);
        item.put("scrollY", book.scrollY);
        item.put("currentPageIndex", book.currentPageIndex);
        item.put("currentPageStartOffset", book.currentPageStartOffset);
        item.put("chapterSplitMode", book.chapterSplitMode);
        item.put("pinnedAt", book.pinnedAt);
        item.put("finishedAt", book.finishedAt);
        item.put("createdAt", book.createdAt);
        return item;
    }

    private JSONArray bookmarksJson() throws Exception {
        JSONArray output = new JSONArray();
        for (BookmarkEntity bookmark : database.bookmarkDao().getAll()) {
            BookEntity book = database.bookDao().getById(bookmark.bookId);
            if (book == null || book.isRemoteManga()) continue;
            JSONObject item = new JSONObject();
            item.put("syncId", bookmark.syncId); item.put("bookSyncId", book.syncId);
            item.put("chapterIndex", bookmark.chapterIndex); item.put("pageIndex", bookmark.pageIndex);
            item.put("pageStartOffset", bookmark.pageStartOffset); item.put("chapterTitle", bookmark.chapterTitle);
            item.put("summary", bookmark.summary); item.put("createdAt", bookmark.createdAt); item.put("updatedAt", bookmark.updatedAt);
            output.put(item);
        }
        return output;
    }

    private JSONArray notesJson() throws Exception {
        JSONArray output = new JSONArray();
        for (NoteEntity note : database.noteDao().getAll()) {
            BookEntity book = database.bookDao().getById(note.bookId);
            if (book == null || book.isRemoteManga()) continue;
            JSONObject item = new JSONObject();
            item.put("syncId", note.syncId); item.put("bookSyncId", book.syncId);
            item.put("chapterIndex", note.chapterIndex); item.put("pageIndex", note.pageIndex);
            item.put("pageStartOffset", note.pageStartOffset); item.put("chapterTitle", note.chapterTitle);
            item.put("selectedText", note.selectedText); item.put("noteText", note.noteText); item.put("color", note.color);
            item.put("createdAt", note.createdAt); item.put("updatedAt", note.updatedAt);
            output.put(item);
        }
        return output;
    }

    private JSONArray foldersJson() throws Exception {
        JSONArray output = new JSONArray();
        for (FolderMetaEntity folder : database.folderMetaDao().getAll()) {
            JSONObject item = new JSONObject();
            item.put("syncId", folder.syncId); item.put("name", folder.name);
            item.put("pinnedAt", folder.pinnedAt); item.put("updatedAt", folder.updatedAt); output.put(item);
        }
        return output;
    }

    private JSONArray readingEventsJson() throws Exception {
        JSONArray output = new JSONArray();
        for (ReadingEventEntity event : database.readingEventDao().getAll()) {
            JSONObject item = new JSONObject();
            item.put("syncId", event.syncId); item.put("date", event.date);
            item.put("readingMillis", event.readingMillis); item.put("createdAt", event.createdAt); output.put(item);
        }
        return output;
    }

    private JSONArray tombstonesJson() throws Exception {
        JSONArray output = new JSONArray();
        for (SyncTombstoneEntity tombstone : database.syncTombstoneDao().getAll()) {
            JSONObject item = new JSONObject();
            item.put("type", tombstone.entityType); item.put("syncId", tombstone.syncId);
            item.put("deletedAt", tombstone.deletedAt); output.put(item);
        }
        return output;
    }

    private boolean isDeleted(String type, String syncId, long changedAt) {
        SyncTombstoneEntity tombstone = database.syncTombstoneDao().getByKey(type + ":" + syncId);
        return tombstone != null && tombstone.deletedAt >= changedAt;
    }

    private void copyBook(JSONObject item, BookEntity book) {
        book.title = item.optString("title", ""); book.author = item.optString("author", "");
        book.fileType = item.optString("fileType", "txt"); book.category = item.optString("category", "未分类");
        book.description = item.optString("description", ""); book.totalChapters = item.optInt("totalChapters", 0);
        book.currentChapterIndex = item.optInt("currentChapterIndex", 0); book.scrollY = item.optInt("scrollY", 0);
        book.currentPageIndex = item.optInt("currentPageIndex", 0); book.currentPageStartOffset = item.optInt("currentPageStartOffset", 0);
        book.chapterSplitMode = item.optInt("chapterSplitMode", 0); book.pinnedAt = item.optLong("pinnedAt", 0L);
        book.finishedAt = item.optLong("finishedAt", 0L); book.createdAt = item.optLong("createdAt", System.currentTimeMillis());
        book.updatedAt = item.optLong("updatedAt", book.createdAt);
    }

    private void rebuildDailyReading() {
        Map<String, Long> totals = new HashMap<>();
        long totalReadingMillis = 0L;
        for (ReadingEventEntity event : database.readingEventDao().getAll()) {
            if (!empty(event.date) && event.readingMillis > 0L) {
                totals.put(event.date, (totals.containsKey(event.date) ? totals.get(event.date) : 0L) + event.readingMillis);
                totalReadingMillis += event.readingMillis;
            }
        }
        database.dailyReadingDao().deleteAll();
        for (Map.Entry<String, Long> entry : totals.entrySet()) {
            DailyReadingEntity daily = new DailyReadingEntity(); daily.date = entry.getKey(); daily.readingMillis = entry.getValue(); database.dailyReadingDao().save(daily);
        }
        context.getSharedPreferences("reader_stats", Context.MODE_PRIVATE).edit()
                .putLong("totalReadingMillis", totalReadingMillis).apply();
    }

    private static void progress(Listener listener, String message, int percent) { if (listener != null) listener.onProgress(message, percent); }
    private static boolean empty(String value) { return value == null || value.trim().isEmpty(); }
    private static String safeTitle(String value) { return value == null ? "" : value.trim(); }
    private static String safeMessage(Exception e) { return e.getMessage() == null ? "未知错误" : e.getMessage(); }
    private static String formatTime(long time) { return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(time)); }
}
