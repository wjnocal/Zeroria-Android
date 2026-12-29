package com.wjnocal.novelreader.sync;

import android.content.Context;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookOrigin;
import com.wjnocal.novelreader.data.MangaRemoteBook;
import com.wjnocal.novelreader.data.MangaRemoteChapter;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.MangaShelf;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import okio.ByteString;

/** Immutable local CBZ/ZIP/folder pages. Never publish provider URIs or original filenames. */
final class LocalArchiveSync {
    // Old clients cached the hash of a cover-only payload. That object cannot restore a book.
    static final String PREFIX = "pages-v1:";
    private static final String OBJECTS = SyncRepository.ROOT + "objects/";

    private LocalArchiveSync() {}

    static JSONObject upload(Context context, AppDatabase db, WebDavClient client, SyncCancellationToken token,
                             BookEntity book, String id, JSONObject item) throws Exception {
        uploadPages(context, client, token, book, id, item, true);
        db.bookDao().setContentHash(book.id, PREFIX + item.getString("contentHash"));
        return item.put("readAt", ChapterCatalog.prefs(context).getLong("readAt." + book.id, 0));
    }

    static long uploadPages(Context context, WebDavClient client, SyncCancellationToken token,
                            BookEntity book, String id, JSONObject item, boolean verify) throws Exception {
        long bytes = 0L;
        ArchiveSource source = new ArchiveSource(context);
        if (!id.matches("[0-9a-f]{64}") ||
                !new File(MangaShelf.directory(context, ArchiveSource.ID, id), "index").isFile()) {
            throw new IOException("本地漫画目录缺失，已保留云端副本");
        }
        List<String> pages = source.pages(id);
        String hash = book.syncContentHash.startsWith(PREFIX) ? book.syncContentHash.substring(PREFIX.length()) : "";
        if (!hash.matches("[0-9a-f]{64}") || (verify && !client.exists(OBJECTS + hash + ".zip"))) {
            File temp = File.createTempFile("archive-", ".zip", context.getCacheDir());
            try {
                try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(temp))) {
                    out.setLevel(0);
                    byte[] buffer = new byte[65536];
                    for (int i = 0; i < pages.size(); i++) {
                        token.throwIfCancelled();
                        File page = source.image(pages.get(i), null);
                        if (!page.isFile() || page.length() == 0) throw new IOException("本地漫画缺少页面");
                        ZipEntry entry = new ZipEntry("p" + i);
                        entry.setTime(0);
                        out.putNextEntry(entry);
                        try (FileInputStream in = new FileInputStream(page)) {
                            int n;
                            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                        }
                        out.closeEntry();
                    }
                }
                token.throwIfCancelled();
                hash = BookArchive.sha256(temp);
                bytes = temp.length();
                String path = OBJECTS + hash + ".zip";
                if (!client.exists(path)) client.putAtomic(path, temp, null);
            } finally {
                temp.delete();
            }
        }
        item.put("contentHash", hash).put("archivePages", pages.size());
        return bytes;
    }

    static void restore(Context context, AppDatabase db, WebDavClient client, SyncCancellationToken token,
                        BookEntity incoming, JSONObject item) throws Exception {
        int pages = item.getInt("archivePages");
        String hash = item.getString("contentHash");
        if (!hash.matches("[0-9a-f]{64}") || pages < 1 || pages > 5000) {
            throw new IOException("同步漫画信息无效");
        }
        BookEntity local = db.bookDao().getBySyncId(incoming.syncId);
        MangaRemoteBook origin = local == null ? null : db.mangaRemoteBookDao().findByBookId(local.id);
        if (origin != null && !ArchiveSource.ID.equals(origin.sourceId)) return;
        // A provider URI is device-specific. Assign new copies a stable, local storage key.
        String id = origin == null ? ByteString.encodeUtf8("archive/" + incoming.syncId).sha256().hex() : origin.remoteId;
        if (!id.matches("[0-9a-f]{64}")) throw new IOException("本地漫画编号错误");
        File target = MangaShelf.directory(context, ArchiveSource.ID, id);
        File parent = target.getParentFile();
        if (origin != null && target.isDirectory()) {
            if (local.syncUpdatedAt >= incoming.syncUpdatedAt) return;
            if (local.syncContentHash.startsWith(PREFIX) && !local.syncContentHash.equals(PREFIX + hash)) {
                throw new IOException("同步漫画内容冲突，已保留本机副本");
            }
        } else if (!target.exists()) {
            if (!parent.mkdirs() && !parent.isDirectory()) throw new IOException("无法建立漫画目录");
            File stage = new File(parent, "part-" + UUID.randomUUID());
            if (!stage.mkdir()) throw new IOException("无法创建漫画临时目录");
            try {
                File temp = new File(stage, "book.zip");
                client.download(OBJECTS + hash + ".zip", temp);
                if (!hash.equals(BookArchive.sha256(temp))) throw new IOException("服务器漫画文件校验失败");
                token.throwIfCancelled();
                ArchiveSource.restorePages(temp, stage, pages, incoming.title);
                token.throwIfCancelled();
                if (!temp.delete() || !stage.renameTo(target)) throw new IOException("无法保存漫画");
            } finally {
                BookArchive.deleteRecursively(stage);
            }
        }
        ArchiveSource source = new ArchiveSource(context);
        List<String> restored = source.pages(id);
        if (restored.size() != pages) throw new IOException("同步漫画页数不匹配");
        for (String path : restored) {
            if (!source.image(path, null).isFile()) throw new IOException("本地漫画页图缺失");
        }
        incoming.storageDirPath = target.getAbsolutePath();
        incoming.coverPath = new File(target, "p0").getAbsolutePath();
        incoming.originalFilePath = "";
        incoming.syncContentHash = PREFIX + hash;
        incoming.totalChapters = 1;
        incoming.currentChapterIndex = 0;
        incoming.currentPageIndex = Math.max(0, Math.min(pages - 1, incoming.currentPageIndex));
        boolean saved = db.runInTransaction(() -> {
            BookEntity current = db.bookDao().getBySyncId(incoming.syncId);
            if (local == null ? current != null : current == null || current.id != local.id
                    || current.syncUpdatedAt != local.syncUpdatedAt) return false;
            MangaRemoteBook other = db.mangaRemoteBookDao().find(ArchiveSource.ID, id);
            if (other != null && (current == null || other.bookId != current.id)) return false;
            if (current == null) incoming.id = db.bookDao().insert(incoming);
            else {
                incoming.id = current.id;
                db.bookDao().update(incoming);
            }
            MangaRemoteBook remote = new MangaRemoteBook();
            remote.bookId = incoming.id;
            remote.sourceId = ArchiveSource.ID;
            remote.remoteId = id;
            remote.lastSyncedAt = incoming.syncUpdatedAt;
            db.mangaRemoteBookDao().save(remote);
            MangaRemoteChapter chapter = new MangaRemoteChapter();
            chapter.bookId = incoming.id;
            chapter.remoteId = id;
            chapter.title = incoming.title;
            chapter.groupName = "本地";
            chapter.pageCount = pages;
            db.mangaRemoteChapterDao().deleteForBook(incoming.id);
            db.mangaRemoteChapterDao().insertAll(Collections.singletonList(chapter));
            BookOrigin identity = new BookOrigin();
            identity.bookId = incoming.id;
            identity.sourceId = ArchiveSource.ID;
            db.bookDao().rememberOrigin(identity);
            return true;
        });
        if (saved) PublicComicSync.restoreReading(context, incoming, item, id);
    }
}
