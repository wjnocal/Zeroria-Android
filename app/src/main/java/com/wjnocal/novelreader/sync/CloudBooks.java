package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.database.Cursor;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookOrigin;
import com.wjnocal.novelreader.data.BookmarkEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.data.MangaRemoteChapter;
import com.wjnocal.novelreader.data.NoteEntity;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.MangaShelf;
import com.wjnocal.novelreader.online.OnlineDownloadState;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import okio.BufferedSource;
import okio.ByteString;
import okio.Okio;

/** Single-book boundary. Conflict resolution belongs to the caller, never to a book timestamp. */
final class CloudBooks {
    private static final String OBJECTS = SyncRepository.ROOT + "objects/";
    private static final String HASH = "[0-9a-f]{64}";
    private final Context context;
    private final AppDatabase db;
    private final WebDavClient client;
    private final SyncCancellationToken token;
    private final Map<String, Long> knownSizes = new HashMap<>();

    CloudBooks(Context context, SyncRepository repo, WebDavClient client, SyncCancellationToken token) {
        this.context = context.getApplicationContext();
        this.db = repo.database;
        this.client = client;
        this.token = token == null ? new SyncCancellationToken() : token;
    }

    private static boolean archive(MangaRemoteBook source) {
        return source != null && ArchiveSource.ID.equals(source.sourceId);
    }

    private static boolean supported(BookEntity book, MangaRemoteBook source) {
        if (OnlineDownloadState.isIncomplete(book)) return false;
        if (book.isRemoteManga()) {
            return source != null && (archive(source) ? source.remoteId.matches(HASH)
                    : PublicComicSync.valid(source.sourceId, source.remoteId));
        }
        return source == null && book.fileType != null
                && book.fileType.matches("(online-)?(txt|epub)|epub-comic");
    }

    private static boolean localOnly(MangaRemoteBook source) {
        return source != null && !archive(source) && !PublicComicSync.supported(source.sourceId);
    }

    boolean localOnly(long localId) {
        return localOnly(db.mangaRemoteBookDao().findByBookId(localId));
    }

    Set<String> localOnlyIds() {
        Set<String> ids = new HashSet<>();
        for (MangaRemoteBook source : db.mangaRemoteBookDao().all()) {
            if (!localOnly(source)) continue;
            BookEntity book = db.bookDao().getById(source.bookId);
            if (book != null && !book.syncId.isEmpty()) ids.add(book.syncId);
        }
        return ids;
    }

    private static String hash(BookEntity book, MangaRemoteBook source) {
        String value = book.syncContentHash;
        if (archive(source)) {
            if (!value.startsWith(LocalArchiveSync.PREFIX)) return "";
            value = value.substring(LocalArchiveSync.PREFIX.length());
        }
        return value.matches(HASH) ? value : "";
    }

    private static JSONObject header(JSONObject result, BookEntity book, boolean archive) throws JSONException {
        return result.put("id", book.syncId).put("title", text(book.title))
                .put("author", text(book.author)).put("fileType", book.fileType)
                .put("comic", book.isComic()).put("archive", archive);
    }

    private static String text(String value) { return value == null ? "" : value; }

    JSONArray list() throws Exception {
        JSONArray result = new JSONArray();
        for (BookEntity book : db.bookDao().getAll()) {
            token.throwIfCancelled();
            MangaRemoteBook source = book.isRemoteManga() ? db.mangaRemoteBookDao().findByBookId(book.id) : null;
            if (!supported(book, source) || book.totalChapters <= 0) continue;
            if (source == null && db.chapterDao().countForBook(book.id) != book.totalChapters) continue;
            if (archive(source) && !new File(MangaShelf.directory(context, source.sourceId, source.remoteId), "index").isFile()) continue;
            if (source != null && !archive(source)) {
                List<MangaRemoteChapter> rows = db.mangaRemoteChapterDao().getForBook(book.id);
                if (rows.size() != book.totalChapters
                        || !PublicComicSync.validChapters(source.sourceId, source.remoteId, rows)) continue;
                boolean readable = false;
                for (MangaRemoteChapter row : rows) readable |= !row.unavailable;
                if (!readable) continue;
            }
            result.put(header(new JSONObject(), book, archive(source)).put("localId", book.id)
                    .put("chapter", book.currentChapterIndex).put("hash", hash(book, source)));
        }
        return result;
    }

    private static String identity(String value) {
        if (value == null || value.trim().isEmpty() || value.length() > 128 || "null".equals(value)) {
            throw new IllegalArgumentException("云端记录标识无效");
        }
        return value;
    }

    // syncId is not unique in older Room schemas. Never resolve ambiguity by title or LIMIT 1.
    private BookEntity find(String id) {
        identity(id);
        try (Cursor rows = db.query("SELECT id FROM books WHERE syncId = ? LIMIT 2", new Object[]{id})) {
            if (rows.getCount() > 1) throw new IllegalStateException("本机存在重复书籍标识，已停止操作");
            return rows.moveToFirst() ? db.bookDao().getById(rows.getLong(0)) : null;
        }
    }

    JSONObject exportBook(long localId, Set<String> fields, boolean verifyObject) throws Exception {
        return serialize(localId, fields, true, verifyObject);
    }

    /** Inspection, including deletion checks, must never initialize IDs or start an upload. */
    JSONObject snapshot(long localId, Set<String> fields) throws Exception {
        return serialize(localId, fields, false, false);
    }

    private JSONObject serialize(long localId, Set<String> fields, boolean exporting, boolean verifyObject)
            throws Exception {
        token.throwIfCancelled();
        JSONObject result = new JSONObject();
        BookEntity book = db.runInTransaction(() -> {
            BookEntity local = db.bookDao().getById(localId);
            MangaRemoteBook source = db.mangaRemoteBookDao().findByBookId(localId);
            if (local == null || !supported(local, source)) throw new IOException("所选书籍已移除或不支持同步");
            if (exporting && local.syncId.trim().isEmpty()) {
                local.syncId = UUID.randomUUID().toString();
                db.bookDao().update(local);
            }
            if (!local.syncId.trim().isEmpty()) find(local.syncId);
            header(result, local, archive(source));
            if (fields.contains("category")) result.put("category", local.category == null ? "未分类" : local.category);
            if (fields.contains("pin")) result.put("pin", local.pinnedAt);
            if (fields.contains("finished")) result.put("finished", local.finishedAt);
            if (fields.contains("bookmarks")) result.put("bookmarks", bookmarks(local, exporting));
            if (fields.contains("notes")) result.put("notes", notes(local, exporting));
            if (fields.contains("progress")) result.put("progress", progress(local, source));
            if (fields.contains("content")) {
                JSONObject data = new JSONObject().put("syncId", local.syncId).put("title", text(local.title))
                        .put("author", text(local.author)).put("fileType", local.fileType)
                        .put("description", text(local.description)).put("totalChapters", local.totalChapters)
                        .put("chapterSplitMode", local.chapterSplitMode).put("createdAt", local.createdAt);
                if (source != null && !archive(source)) {
                    JSONObject catalog = PublicComicSync.catalog(context, db, localId);
                    if (catalog == null) throw new IOException("漫画目录不完整，未上传");
                    catalog.remove("readAt");
                    data.put("publicComic", catalog).put("contentHash", "")
                            .put("totalChapters", catalog.getJSONArray("chapters").length());
                } else if (!exporting) {
                    data.put("contentHash", hash(local, source));
                    if (archive(source)) data.put("archivePages", new ArchiveSource(context).pages(source.remoteId).size());
                }
                result.put("content", data);
            }
            return local;
        });
        JSONObject data = result.optJSONObject("content");
        if (data != null && !data.has("publicComic")) {
            if (exporting) ensureObject(book, data, result.getBoolean("archive"), verifyObject);
            Long size = knownSizes.get(data.getString("contentHash"));
            if (size != null) result.put("size", size);
        }
        return result;
    }

    private void ensureObject(BookEntity book, JSONObject data, boolean archive, boolean verify) throws Exception {
        token.throwIfCancelled();
        String savedHash;
        if (archive) {
            MangaRemoteBook source = db.mangaRemoteBookDao().findByBookId(book.id);
            if (!archive(source)) throw new IOException("本地漫画已变化");
            long bytes = LocalArchiveSync.uploadPages(context, client, token, book, source.remoteId, data, verify);
            if (bytes > 0) knownSizes.put(data.getString("contentHash"), bytes);
            savedHash = LocalArchiveSync.PREFIX + data.getString("contentHash");
        } else {
            savedHash = hash(book, null);
            if (savedHash.isEmpty() || verify && !client.exists(OBJECTS + savedHash + ".zip")) {
                BookArchive.Archive zip = BookArchive.create(context, book, db.chapterDao().getForBook(book.id));
                try {
                    token.throwIfCancelled();
                    String path = OBJECTS + zip.sha256 + ".zip";
                    if (!client.exists(path)) client.putAtomic(path, zip.file, null);
                    savedHash = zip.sha256;
                    knownSizes.put(savedHash, zip.file.length());
                } finally {
                    zip.file.delete();
                }
            }
            data.put("contentHash", savedHash);
        }
        token.throwIfCancelled();
        if (!savedHash.equals(book.syncContentHash)) {
            String value = savedHash;
            db.runInTransaction(() -> {
                checkUnchanged(book, find(book.syncId));
                db.bookDao().setContentHash(book.id, value);
            });
        }
    }

    private static void checkUnchanged(BookEntity before, BookEntity current) {
        if (before == null ? current != null : current == null || current.id != before.id
                || current.updatedAt != before.updatedAt || current.syncUpdatedAt != before.syncUpdatedAt
                || current.totalChapters != before.totalChapters || !current.syncContentHash.equals(before.syncContentHash)
                || !Objects.equals(current.storageDirPath, before.storageDirPath)) {
            throw new IllegalStateException("同步时本机书籍已变化，请重试");
        }
    }

    private JSONObject progress(BookEntity book, MangaRemoteBook source) throws Exception {
        JSONObject data = new JSONObject().put("currentChapterIndex", book.currentChapterIndex)
                .put("currentPageIndex", book.currentPageIndex).put("scrollY", book.scrollY)
                .put("currentPageStartOffset", book.currentPageStartOffset);
        if (source != null) {
            data.put("readAt", ChapterCatalog.prefs(context).getLong("readAt." + book.id, 0));
            if (!archive(source)) {
                List<MangaRemoteChapter> rows = db.mangaRemoteChapterDao().getForBook(book.id);
                if (book.currentChapterIndex >= 0 && book.currentChapterIndex < rows.size()) {
                    data.put("remoteChapterId", rows.get(book.currentChapterIndex).remoteId);
                }
            }
        } else {
            ChapterEntity chapter = db.chapterDao().getByIndex(book.id, book.currentChapterIndex);
            if (chapter != null && chapter.title != null) data.put("chapterTitle", chapter.title);
            if (!book.isComic() && chapter != null && book.currentPageStartOffset > 0) {
                JSONObject anchor = textAnchor(book, chapter);
                if (anchor != null) data.put("textAnchor", anchor);
            }
        }
        return data;
    }

    // Keep in step with ReaderActivity.displayText. Offsets are Java UTF-16 indices, never
    // UTF-8 byte counts, rendered line numbers or coordinates on a particular display.
    private static int titlePrefix(ChapterEntity chapter) {
        String title = text(chapter.title).trim();
        return title.isEmpty() ? 0 : title.length() + 2;
    }

    private String body(ChapterEntity chapter) {
        if (chapter.contentPath == null) return null;
        try {
            File file = new File(chapter.contentPath).getCanonicalFile();
            long length = file.length();
            if (!file.getPath().startsWith(context.getFilesDir().getCanonicalPath() + File.separator)
                    || length <= 0 || length > 1024 * 1024) return null;
            try (BufferedSource in = Okio.buffer(Okio.source(file))) {
                String title = text(chapter.title).trim();
                String value = in.readUtf8(length).trim();
                if (!title.isEmpty() && value.startsWith(title)) value = value.substring(title.length()).trim();
                return value;
            }
        } catch (IOException unavailable) {
            return null; // The optional anchor must not prevent a progress-only sync.
        }
    }

    private static String fingerprint(BookEntity book, ChapterEntity chapter, String value) {
        String scope = "zeroria-text-v1\n" + book.syncId + "\n" + chapter.chapterIndex
                + "\n" + text(chapter.title).trim() + "\n";
        return ByteString.encodeUtf8(scope + value).sha256().hex();
    }

    private static boolean boundary(String value, int index) {
        return index >= 0 && index <= value.length()
                && (index == value.length() || !Character.isLowSurrogate(value.charAt(index)));
    }

    private JSONObject textAnchor(BookEntity book, ChapterEntity chapter) throws JSONException {
        String value = body(chapter);
        int offset = book.currentPageStartOffset - titlePrefix(chapter);
        if (value == null || value.length() < 32 || !boundary(value, offset)) return null;
        JSONObject anchor = new JSONObject().put("v", 1).put("unit", "utf16")
                .put("offset", offset).put("length", value.length())
                .put("bodyHash", fingerprint(book, chapter, value));
        int left = Math.max(0, Math.min(offset - 24, value.length() - 48));
        int right = Math.min(value.length(), left + 48);
        if (!boundary(value, left)) left--;
        if (!boundary(value, right)) right++;
        String context = value.substring(left, right);
        if (value.indexOf(context) == value.lastIndexOf(context)) {
            anchor.put("before", offset - left).put("width", right - left)
                    .put("contextHash", fingerprint(book, chapter, context));
        }
        return anchor;
    }

    private void locate(BookEntity book, ChapterEntity chapter, JSONObject anchor) {
        if (chapter == null || anchor == null || anchor.optInt("v") != 1
                || !"utf16".equals(anchor.optString("unit"))) return;
        int offset = anchor.optInt("offset", -1), length = anchor.optInt("length", -1);
        int prefix = titlePrefix(chapter);
        if (offset < 0 || length < 32 || length > 1024 * 1024 || offset > length
                || prefix + offset != book.currentPageStartOffset || !anchor.optString("bodyHash").matches(HASH)) return;
        String value = body(chapter);
        if (value == null) return;
        if (value.length() == length && boundary(value, offset)
                && anchor.optString("bodyHash").equals(fingerprint(book, chapter, value))) {
            book.scrollY = 0; // Non-zero pixel scroll takes precedence over text in scroll mode.
            return;
        }
        // Small edits only. The position and the entire window must be valid character boundaries.
        // Test uniqueness over the whole chapter, even though the search itself stays local.
        int radius = Math.min(256, Math.max(16, length / 8));
        int before = anchor.optInt("before", -1), width = anchor.optInt("width", -1);
        String digest = anchor.optString("contextHash");
        if (Math.abs(value.length() - length) > radius || !digest.matches(HASH)
                || width < 32 || width > 50 || before < 0 || before > width
                || offset < before || offset - before + width > length) return;
        int first = Math.max(0, offset - before - radius);
        int last = Math.min(value.length() - width, offset - before + radius);
        for (int left = first; left <= last; left++) {
            if (!boundary(value, left) || !boundary(value, left + before) || !boundary(value, left + width)) continue;
            String candidate = value.substring(left, left + width);
            if (!digest.equals(fingerprint(book, chapter, candidate))) continue;
            if (value.indexOf(candidate) != value.lastIndexOf(candidate)) return;
            book.currentPageStartOffset = prefix + left + before;
            book.scrollY = 0;
            return;
        }
    }

    private JSONArray bookmarks(BookEntity book, boolean exporting) throws Exception {
        JSONArray result = new JSONArray();
        for (BookmarkEntity mark : db.bookmarkDao().getForBook(book.id)) {
            if (exporting && mark.syncId.trim().isEmpty()) {
                mark.syncId = UUID.randomUUID().toString();
                db.bookmarkDao().update(mark);
            }
            result.put(new JSONObject().put("syncId", mark.syncId).put("bookSyncId", book.syncId)
                    .put("chapterIndex", mark.chapterIndex).put("pageIndex", mark.pageIndex)
                    .put("pageStartOffset", mark.pageStartOffset).put("chapterTitle", text(mark.chapterTitle))
                    .put("summary", text(mark.summary)).put("createdAt", mark.createdAt).put("updatedAt", mark.updatedAt));
        }
        return result;
    }

    private JSONArray notes(BookEntity book, boolean exporting) throws Exception {
        JSONArray result = new JSONArray();
        for (NoteEntity note : db.noteDao().getForBook(book.id)) {
            if (exporting && note.syncId.trim().isEmpty()) {
                note.syncId = UUID.randomUUID().toString();
                db.noteDao().update(note);
            }
            result.put(new JSONObject().put("syncId", note.syncId).put("bookSyncId", book.syncId)
                    .put("chapterIndex", note.chapterIndex).put("pageIndex", note.pageIndex)
                    .put("pageStartOffset", note.pageStartOffset).put("chapterTitle", text(note.chapterTitle))
                    .put("selectedText", text(note.selectedText)).put("noteText", text(note.noteText)).put("color", note.color)
                    .put("createdAt", note.createdAt).put("updatedAt", note.updatedAt));
        }
        return result;
    }

    // Read a v1 snapshot without touching the old manifests, upload flags, deletion log or Room.
    JSONObject legacy(JSONObject book, JSONObject manifest) throws Exception {
        if (PublicComicSync.unknown(book)) return null;
        BookEntity local = new BookEntity();
        local.syncId = identity(book.getString("syncId"));
        local.title = book.optString("title");
        local.author = book.optString("author");
        local.fileType = book.optString("fileType", "txt");
        boolean archive = book.has("archivePages");
        JSONObject data = new JSONObject(book, new String[]{"syncId", "title", "author", "fileType", "description",
                "totalChapters", "chapterSplitMode", "createdAt", "contentHash", "archivePages"});
        data.put("fileType", local.fileType);
        JSONObject progress = new JSONObject(book, new String[]{"currentChapterIndex", "currentPageIndex",
                "scrollY", "currentPageStartOffset", "readAt"});
        if (book.has("publicComic")) {
            JSONObject catalog = book.getJSONObject("publicComic");
            List<MangaRemoteChapter> rows = PublicComicSync.chapters(catalog);
            if (book.optInt("totalChapters", rows.size()) != rows.size()) throw new IOException("漫画目录不完整");
            data.put("publicComic", new JSONObject(catalog, new String[]{"source", "id", "chapters"}))
                    .put("totalChapters", rows.size());
            if (catalog.has("readAt")) progress.put("readAt", catalog.getLong("readAt"));
            int index = progress.optInt("currentChapterIndex");
            if (index >= 0 && index < rows.size()) progress.put("remoteChapterId", rows.get(index).remoteId);
        }
        return header(new JSONObject(), local, archive).put("content", data).put("progress", progress)
                .put("category", book.optString("category", "未分类")).put("pin", book.optLong("pinnedAt"))
                .put("finished", book.optLong("finishedAt"))
                .put("bookmarks", attached(manifest.optJSONArray("bookmarks"), local.syncId))
                .put("notes", attached(manifest.optJSONArray("notes"), local.syncId));
    }

    private static JSONArray attached(JSONArray all, String id) throws JSONException {
        JSONArray result = new JSONArray();
        if (all != null) for (int i = 0; i < all.length(); i++) {
            JSONObject row = all.getJSONObject(i);
            if (id.equals(row.optString("bookSyncId"))) result.put(new JSONObject(row.toString()));
        }
        return result;
    }

    /** New files have a fresh storage key. Switching the Room references is the only commit. */
    private static final class Content {
        BookArchive.RestoredPayload novel;
        File fresh;
        MangaRemoteBook source;
        List<MangaRemoteChapter> rows;
    }

    /** Before removing a local copy, prove the cloud object can actually be restored.
     * An existence check alone also succeeds for a truncated file. Never reuse local hashes here. */
    void verifyPayload(JSONObject record) throws Exception {
        token.throwIfCancelled();
        if (PublicComicSync.unknownRecord(record)) throw new IOException("此漫画来源尚不支持同步");
        Content check = new Content();
        try {
            stage(check, identity(record.getString("id")), null, null, record.getJSONObject("content"));
            token.throwIfCancelled();
        } finally {
            BookArchive.deleteRecursively(check.fresh);
        }
    }

    void apply(JSONObject record, Set<String> fields) throws Exception {
        apply(record, fields, null);
    }

    void apply(JSONObject record, Set<String> fields, JSONObject localAtMerge) throws Exception {
        token.throwIfCancelled();
        if (PublicComicSync.unknownRecord(record)) return;
        String id = identity(record.getString("id"));
        JSONObject data = fields.contains("content") && !record.isNull("content") ? record.getJSONObject("content") : null;
        JSONObject progress = fields.contains("progress") && !record.isNull("progress") ? record.getJSONObject("progress") : null;
        boolean category = fields.contains("category") && record.has("category");
        boolean pin = fields.contains("pin") && record.has("pin");
        boolean finished = fields.contains("finished") && record.has("finished");
        boolean updateBook = data != null || progress != null || category || pin || finished;
        if (!updateBook && !fields.contains("notes") && !fields.contains("bookmarks")) return;
        BookEntity before = find(id);
        if (localAtMerge != null && (before == null || !id.equals(localAtMerge.getString("id")))) {
            throw new IOException("同步时本机书籍已变化，已停止恢复");
        }
        if (before == null && data == null) return;
        MangaRemoteBook source = before == null ? null : db.mangaRemoteBookDao().findByBookId(before.id);
        if (before != null && !supported(before, source)) throw new IOException("本机书籍正在下载或不支持同步");
        // A book's updatedAt does not change when a note is edited or a bookmark is removed.
        // Compare the exact inputs to the merge again inside the transaction after staging.
        String noteState = annotationState(before, fields, localAtMerge, "notes");
        String markState = annotationState(before, fields, localAtMerge, "bookmarks");
        Content staged = new Content();
        BookEntity saved;
        try {
            if (data != null) stage(staged, id, before, source, data);
            token.throwIfCancelled();
            saved = db.runInTransaction(() -> {
                BookEntity current = find(id);
                checkUnchanged(before, current);
                if (current != null && (noteState != null && !noteState.equals(CloudLedger.digest(notes(current, false)))
                        || markState != null && !markState.equals(CloudLedger.digest(bookmarks(current, false))))) {
                    throw new IOException("同步期间书签或笔记已变化，已保留本机修改，请重试");
                }
                if (current == null) {
                    current = new BookEntity();
                    current.syncId = id;
                }
                if (data != null) installContent(current, data, staged);
                if (current.id == 0) current.id = db.bookDao().insert(current);
                if (staged.novel != null) {
                    db.chapterDao().deleteForBook(current.id);
                    for (ChapterEntity row : staged.novel.chapters) row.bookId = current.id;
                    db.chapterDao().insertAll(staged.novel.chapters);
                }
                if (staged.rows != null) installCatalog(current, staged);
                if (progress != null) setProgress(current, progress);
                if ((data != null || progress != null)
                        && (current.currentChapterIndex < 0 || current.currentChapterIndex >= current.totalChapters)) {
                    throw new IOException("阅读位置超出新目录，已保留本机副本");
                }
                if (category) current.category = record.getString("category");
                if (pin) current.pinnedAt = record.getLong("pin");
                if (finished) current.finishedAt = record.getLong("finished");
                if (fields.contains("bookmarks")) annotations(current, record, true);
                if (fields.contains("notes")) annotations(current, record, false);
                token.throwIfCancelled();
                if (updateBook) {
                    current.updatedAt = current.syncUpdatedAt = System.currentTimeMillis();
                    db.bookDao().update(current);
                }
                return current;
            });
        } catch (Exception failure) {
            BookArchive.deleteRecursively(staged.fresh);
            throw failure;
        }
        if (staged.fresh != null && before != null) {
            releasePayload(before.storageDirPath);
        }
        if (progress != null && saved.isRemoteManga()) {
            List<MangaRemoteChapter> rows = db.mangaRemoteChapterDao().getForBook(saved.id);
            if (saved.currentChapterIndex < rows.size()) {
                PublicComicSync.restoreReading(context, saved, progress, rows.get(saved.currentChapterIndex).remoteId);
            }
        }
    }

    private String annotationState(BookEntity book, Set<String> fields, JSONObject local, String key) throws Exception {
        if (book == null) return null;
        if (local != null && local.has(key)) return CloudLedger.digest(local.getJSONArray(key));
        if (!fields.contains(key)) return null;
        return CloudLedger.digest("notes".equals(key) ? notes(book, false) : bookmarks(book, false));
    }

    private void stage(Content target, String id, BookEntity old, MangaRemoteBook source, JSONObject data)
            throws Exception {
        BookEntity incoming = new BookEntity();
        incoming.fileType = data.getString("fileType");
        int count = data.getInt("totalChapters");
        boolean archive = data.has("archivePages");
        boolean catalog = data.has("publicComic");
        if (!id.equals(data.optString("syncId", id)) || count < 1 || data.optString("title").trim().isEmpty()
                || incoming.isRemoteManga() != (archive || catalog) || (archive && catalog)
                || old != null && (old.isComic() != incoming.isComic() || old.isRemoteManga() != incoming.isRemoteManga()
                || archive != archive(source))) throw new IOException("书籍标识、类型或目录不匹配");
        if (catalog) {
            JSONObject comic = data.getJSONObject("publicComic");
            target.rows = PublicComicSync.chapters(comic);
            String provider = comic.getString("source"), remoteId = comic.getString("id");
            if (count != target.rows.size() || source != null && (!provider.equals(source.sourceId)
                    || !remoteId.equals(source.remoteId))) throw new IOException("漫画来源或目录不匹配");
            boolean readable = false;
            for (MangaRemoteChapter chapter : target.rows) if (!chapter.unavailable) readable = true;
            if (!readable) throw new IOException("漫画没有可读章节");
            target.source = source == null ? new MangaRemoteBook() : source;
            target.source.remoteId = remoteId;
            target.source.sourceId = provider;
            target.source.sourceUrl = PublicComicSync.sourceUrl(provider, remoteId);
            return;
        }
        String sha = data.getString("contentHash");
        if (!sha.matches(HASH) || !archive && !supported(incoming, null)) throw new IOException("正文标识或格式无效");
        int pages = archive ? data.getInt("archivePages") : 0;
        if (archive && (count != 1 || pages < 1 || pages > 5000)) throw new IOException("漫画页数无效");
        if (old != null && old.totalChapters == count && sha.equals(hash(old, source))) {
            if (archive && completeArchive(source, pages)) return;
            if (!archive && BookArchive.complete(old, db.chapterDao().getForBook(old.id))) return;
        }
        File temp = File.createTempFile("sync-book-", ".zip", context.getCacheDir());
        try {
            client.download(OBJECTS + sha + ".zip", temp);
            token.throwIfCancelled();
            if (!sha.equals(BookArchive.sha256(temp))) throw new IOException("云端正文校验失败，本机副本未变更");
            knownSizes.put(sha, temp.length());
            if (archive) {
                stageArchive(target, temp, data.getString("title"), pages);
            } else {
                try (ZipFile zip = new ZipFile(temp)) {
                    ZipEntry meta = zip.getEntry("book.json");
                    if (meta == null || meta.getSize() < 1 || meta.getSize() > 16L * 1024 * 1024) {
                        throw new IOException("书籍目录文件无效");
                    }
                }
                target.novel = BookArchive.restore(context, temp, id, count, incoming.isComic());
                target.fresh = new File(target.novel.storageDirPath);
            }
        } finally {
            temp.delete();
        }
    }

    private boolean completeArchive(MangaRemoteBook source, int count) {
        try {
            ArchiveSource archive = new ArchiveSource(context);
            List<String> pages = archive.pages(source.remoteId);
            if (pages.size() != count) return false;
            for (String path : pages) if (archive.image(path, null).length() == 0) return false;
            return true;
        } catch (IOException missing) {
            return false;
        }
    }

    private void stageArchive(Content target, File temp, String title, int pages) throws Exception {
        MangaRemoteBook source = new MangaRemoteBook();
        source.sourceId = ArchiveSource.ID;
        source.remoteId = ByteString.encodeUtf8(UUID.randomUUID().toString()).sha256().hex();
        File root = MangaShelf.directory(context, source.sourceId, source.remoteId);
        if (!root.mkdirs()) throw new IOException("无法建立漫画临时目录");
        target.fresh = root;
        ArchiveSource.restorePages(temp, root, pages, title);
        target.source = source;
        MangaRemoteChapter chapter = new MangaRemoteChapter();
        chapter.remoteId = source.remoteId;
        chapter.title = title;
        chapter.pageCount = pages;
        chapter.groupName = "本地";
        target.rows = Collections.singletonList(chapter);
    }

    private void installContent(BookEntity book, JSONObject data, Content staged) throws JSONException {
        book.title = data.getString("title");
        book.author = data.optString("author");
        book.description = data.optString("description");
        book.fileType = data.getString("fileType");
        book.totalChapters = data.getInt("totalChapters");
        book.chapterSplitMode = data.optInt("chapterSplitMode");
        book.createdAt = data.optLong("createdAt", book.createdAt);
        if (!book.isRemoteManga()) {
            book.syncContentHash = data.getString("contentHash");
            if (staged.novel != null) {
                book.originalFilePath = staged.novel.originalFilePath;
                book.storageDirPath = staged.novel.storageDirPath;
                book.coverPath = staged.novel.coverPath;
            }
        } else if (staged.source != null) {
            book.originalFilePath = "";
            book.storageDirPath = MangaShelf.directory(context, staged.source.sourceId, staged.source.remoteId).getAbsolutePath();
            if (archive(staged.source)) {
                book.coverPath = new File(staged.fresh, "p0").getAbsolutePath();
                book.syncContentHash = LocalArchiveSync.PREFIX + data.getString("contentHash");
            } else {
                if (book.id == 0) book.coverPath = "";
                book.syncContentHash = "";
            }
        }
    }

    private void installCatalog(BookEntity book, Content staged) throws IOException {
        MangaRemoteBook source = staged.source;
        MangaRemoteBook owner = db.mangaRemoteBookDao().find(source.sourceId, source.remoteId);
        if (owner != null && owner.bookId != book.id) throw new IOException("本机已收藏同一作品，未改动原书");
        source.bookId = book.id;
        source.lastSyncedAt = System.currentTimeMillis();
        db.mangaRemoteBookDao().save(source);
        db.mangaRemoteChapterDao().deleteForBook(book.id);
        for (MangaRemoteChapter row : staged.rows) row.bookId = book.id;
        db.mangaRemoteChapterDao().insertAll(staged.rows);
        BookOrigin origin = new BookOrigin();
        origin.bookId = book.id;
        origin.sourceId = source.sourceId;
        origin.bookUrl = source.sourceUrl;
        db.bookDao().rememberOrigin(origin);
    }

    private void setProgress(BookEntity book, JSONObject data) throws Exception {
        int chapter = data.optInt("currentChapterIndex");
        int page = Math.max(0, data.optInt("currentPageIndex"));
        if (book.isRemoteManga()) {
            String anchor = data.optString("remoteChapterId");
            if (!anchor.isEmpty()) {
                Integer position = db.mangaRemoteChapterDao().position(book.id, anchor);
                if (position == null) throw new IOException("当前漫画目录没有这一话，已保留原进度");
                chapter = position;
            }
            List<MangaRemoteChapter> rows = db.mangaRemoteChapterDao().getForBook(book.id);
            if (chapter < 0 || chapter >= rows.size()) throw new IOException("漫画阅读位置无效");
            int pages = rows.get(chapter).pageCount;
            if (pages > 0) page = Math.min(page, pages - 1);
        } else {
            String title = data.optString("chapterTitle");
            ChapterEntity indexed = db.chapterDao().getByIndex(book.id, chapter);
            if (!title.isEmpty() && (indexed == null || !title.equals(indexed.title))) {
                int match = -1;
                for (ChapterEntity row : db.chapterDao().getForBook(book.id)) {
                    if (!title.equals(row.title)) continue;
                    if (match >= 0) throw new IOException("章节名称重复，已保留原进度");
                    match = row.chapterIndex;
                }
                if (match < 0) throw new IOException("本机目录没有该章节，已保留原进度");
                chapter = match;
            }
        }
        book.currentChapterIndex = chapter;
        book.currentPageIndex = page;
        book.scrollY = Math.max(0, data.optInt("scrollY"));
        book.currentPageStartOffset = Math.max(0, data.optInt("currentPageStartOffset"));
        if (!book.isComic() && data.has("textAnchor")) {
            locate(book, db.chapterDao().getByIndex(book.id, chapter), data.optJSONObject("textAnchor"));
        }
    }

    private void annotations(BookEntity book, JSONObject record, boolean marks) throws Exception {
        String key = marks ? "bookmarks" : "notes";
        String deleted = marks ? "deletedBookmarks" : "deletedNotes";
        JSONArray removed = record.optJSONArray(deleted);
        if (removed != null) for (int i = 0; i < removed.length(); i++) {
            String id = identity(removed.getString(i));
            if (marks) {
                BookmarkEntity mark = db.bookmarkDao().getBySyncId(id);
                if (mark != null && mark.bookId == book.id) db.bookmarkDao().delete(mark);
            } else {
                NoteEntity note = db.noteDao().getBySyncId(id);
                if (note != null && note.bookId == book.id) db.noteDao().delete(note);
            }
        }
        JSONArray items = record.optJSONArray(key);
        Set<String> seen = new HashSet<>();
        if (items == null) return;
        for (int i = 0; i < items.length(); i++) {
            token.throwIfCancelled();
            JSONObject item = items.getJSONObject(i);
            String id = identity(item.getString("syncId"));
            if (!book.syncId.equals(item.optString("bookSyncId", book.syncId)) || !seen.add(id)) {
                throw new IOException("书签或笔记不属于所选书籍或标识重复");
            }
            int chapter = item.getInt("chapterIndex"), offset = item.getInt("pageStartOffset");
            if (chapter < 0 || offset < 0) throw new IOException("书签或笔记位置无效");
            if (marks) {
                BookmarkEntity mark = db.bookmarkDao().getBySyncId(id);
                BookmarkEntity occupant = db.bookmarkDao().getAtPage(book.id, chapter, offset);
                // INSERT OR REPLACE would otherwise silently discard a different bookmark.
                if ((mark != null && mark.bookId != book.id)
                        || (occupant != null && (mark == null || occupant.id != mark.id))) {
                    throw new IOException("书签位置或标识冲突，已保留本机书签");
                }
                if (mark == null) mark = new BookmarkEntity();
                mark.bookId = book.id;
                mark.syncId = id;
                mark.chapterIndex = chapter;
                mark.pageIndex = item.optInt("pageIndex");
                mark.pageStartOffset = offset;
                mark.chapterTitle = item.optString("chapterTitle");
                mark.summary = item.optString("summary");
                mark.createdAt = item.optLong("createdAt");
                mark.updatedAt = item.optLong("updatedAt");
                if (mark.id == 0) db.bookmarkDao().insert(mark);
                else db.bookmarkDao().update(mark);
            } else {
                NoteEntity note = db.noteDao().getBySyncId(id);
                if (note != null && note.bookId != book.id) throw new IOException("笔记标识与其他书籍冲突");
                if (note == null) note = new NoteEntity();
                note.bookId = book.id;
                note.syncId = id;
                note.chapterIndex = chapter;
                note.pageIndex = item.optInt("pageIndex");
                note.pageStartOffset = offset;
                note.chapterTitle = item.optString("chapterTitle");
                note.selectedText = item.optString("selectedText");
                note.noteText = item.optString("noteText");
                note.color = item.optInt("color", 0x66FFE08A);
                note.createdAt = item.optLong("createdAt");
                note.updatedAt = item.optLong("updatedAt");
                if (note.id == 0) db.noteDao().insert(note);
                else db.noteDao().update(note);
            }
        }
    }

    /** Explicit local removal only. No v1 tombstone and no deletion of external originals. */
    void remove(String id) throws Exception {
        token.throwIfCancelled();
        BookEntity removed = db.runInTransaction(() -> {
            BookEntity book = find(id);
            if (book == null) return null;
            MangaRemoteBook source = db.mangaRemoteBookDao().findByBookId(book.id);
            if (!supported(book, source)) {
                throw new IOException("书籍正在下载或不支持同步，未移除");
            }
            if ((source == null || archive(source)) && hash(book, source).isEmpty()) {
                throw new IOException("本机正文尚未同步，已保留副本");
            }
            token.throwIfCancelled();
            db.bookDao().delete(book);
            return book;
        });
        if (removed != null) releasePayload(removed.storageDirPath);
    }

    // Some imported shelves share only chapter paths, not the book-level storage fields
    // checked by BookArchive. A cleanup failure must never turn a committed swap into a retry.
    private void releasePayload(String path) {
        if (path == null || path.isEmpty()) return;
        try {
            String prefix = new File(path).getCanonicalPath() + File.separator;
            try (Cursor rows = db.query("SELECT 1 FROM chapters WHERE instr(contentPath, ?) = 1"
                    + " OR instr(contentPath, ?) = 1 LIMIT 1", new Object[]{prefix, path + File.separator})) {
                if (rows.moveToFirst()) return;
            }
            BookArchive.removeUnusedPayload(context, db, path);
        } catch (IOException | android.database.SQLException unavailable) {
            // If another record's ownership cannot be established, keep the files.
        }
    }
}
