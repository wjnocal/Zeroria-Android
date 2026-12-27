package com.wjnocal.novelreader.sync;

import android.content.Context;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.data.ChapterEntity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Creates portable book payloads without persisting device-specific paths. */
public final class BookArchive {
    private BookArchive() {
    }

    public static final class Archive {
        public File file;
        public String sha256;
    }

    public static final class RestoredPayload {
        public String originalFilePath;
        public String coverPath;
        public String storageDirPath;
        public List<ChapterEntity> chapters = new ArrayList<>();
    }

    static boolean readableFile(String path) {
        if (path == null || path.isEmpty()) return false;
        File file = new File(path);
        return file.isFile() && file.length() > 0;
    }

    static boolean complete(BookEntity book, List<ChapterEntity> chapters) {
        if (chapters.isEmpty() || chapters.size() != book.totalChapters) return false;
        if ("epub-comic".equals(book.fileType) && !readableFile(book.originalFilePath)) return false;
        for (int i = 0; i < chapters.size(); i++) {
            ChapterEntity chapter = chapters.get(i);
            if (chapter.chapterIndex != i || !readableFile(chapter.contentPath)) return false;
        }
        return true;
    }

    public static Archive create(Context context, BookEntity book, List<ChapterEntity> chapters) throws Exception {
        if (!complete(book, chapters)) throw new IllegalArgumentException("本地章节不完整，已保留云端副本");
        File cacheDir = new File(context.getFilesDir(), "sync-cache");
        ensureDir(cacheDir);
        File archive = File.createTempFile("book-" + safe(book.syncId) + "-", ".zip", cacheDir);
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
            JSONObject writtenMeta = new JSONObject();
            writtenMeta.put("format", 1);
            writtenMeta.put("original", putFile(zip, book.originalFilePath, "original"));
            writtenMeta.put("cover", putFile(zip, book.coverPath, "cover"));
            JSONArray chapterArray = new JSONArray();
            for (ChapterEntity chapter : chapters) {
                JSONObject item = new JSONObject();
                item.put("index", chapter.chapterIndex);
                item.put("title", chapter.title == null ? "" : chapter.title);
                String path = putFile(zip, chapter.contentPath,
                        "chapters/" + String.format(Locale.US, "%05d", chapter.chapterIndex));
                if (path.isEmpty()) throw new IllegalArgumentException("本地章节缺失，已保留云端副本");
                item.put("path", path);
                chapterArray.put(item);
            }
            writtenMeta.put("chapters", chapterArray);
            zip.putNextEntry(new ZipEntry("book.json"));
            zip.write(writtenMeta.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (Exception e) {
            archive.delete();
            throw e;
        }
        Archive result = new Archive();
        result.file = archive;
        result.sha256 = sha256(archive);
        return result;
    }

    public static RestoredPayload restore(Context context, File archive, String bookSyncId) throws Exception {
        return restore(context, archive, bookSyncId, -1, false);
    }

    static RestoredPayload restore(Context context, File archive, String bookSyncId,
                                   int expectedChapters, boolean requireOriginal) throws Exception {
        File booksDir = new File(context.getFilesDir(), "books");
        ensureDir(booksDir);
        File target = new File(booksDir, "sync_" + safe(bookSyncId) + "_" + UUID.randomUUID());
        if (!target.mkdir()) throw new IllegalStateException("无法创建临时书籍目录");
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry metaEntry = zip.getEntry("book.json");
            if (metaEntry == null) {
                throw new IllegalArgumentException("同步书籍包缺少元数据");
            }
            JSONObject meta;
            try (InputStream input = zip.getInputStream(metaEntry)) {
                meta = new JSONObject(new String(readAll(input), StandardCharsets.UTF_8));
            }
            RestoredPayload result = new RestoredPayload();
            result.storageDirPath = target.getAbsolutePath();
            result.originalFilePath = extractEntry(zip, meta.optString("original", ""), target);
            result.coverPath = extractEntry(zip, meta.optString("cover", ""), target);
            JSONArray chapters = meta.optJSONArray("chapters");
            if (chapters == null || chapters.length() == 0
                    || (expectedChapters >= 0 && chapters.length() != expectedChapters)
                    || (requireOriginal && !readableFile(result.originalFilePath))) {
                throw new IllegalArgumentException("同步书籍包目录或原文件不完整，已保留本机副本");
            }
            for (int i = 0; i < chapters.length(); i++) {
                JSONObject item = chapters.getJSONObject(i);
                ChapterEntity chapter = new ChapterEntity();
                chapter.chapterIndex = item.optInt("index", i);
                chapter.title = item.optString("title", "");
                chapter.contentPath = extractEntry(zip, item.optString("path", ""), target);
                if (chapter.chapterIndex != i || !readableFile(chapter.contentPath)) {
                    throw new IllegalArgumentException("同步书籍包章节缺失，已保留本机副本");
                }
                result.chapters.add(chapter);
            }
            return result;
        } catch (Exception e) {
            deleteRecursively(target);
            throw e;
        }
    }

    private static String putFile(ZipOutputStream zip, String path, String prefix) throws Exception {
        if (path == null || path.trim().isEmpty()) {
            return "";
        }
        File file = new File(path);
        if (!file.isFile()) {
            return "";
        }
        String entryName = "payload/" + prefix + "/" + safe(file.getName());
        zip.putNextEntry(new ZipEntry(entryName));
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            copy(input, zip);
        }
        zip.closeEntry();
        return entryName;
    }

    private static String extractEntry(ZipFile zip, String entryName, File target) throws Exception {
        if (entryName == null || entryName.isEmpty()) {
            return "";
        }
        if (!entryName.startsWith("payload/")) {
            throw new IllegalArgumentException("同步书籍包路径不安全");
        }
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null || entry.isDirectory()) {
            throw new IllegalArgumentException("同步书籍包文件缺失");
        }
        File output = new File(target, entryName.substring("payload/".length()));
        String root = target.getCanonicalPath() + File.separator;
        if (output.exists() || !output.getCanonicalPath().startsWith(root)) {
            throw new IllegalArgumentException("同步书籍包路径不安全");
        }
        File parent = output.getParentFile();
        ensureDir(parent);
        try (InputStream input = zip.getInputStream(entry); OutputStream stream = new FileOutputStream(output)) {
            copy(input, stream);
        }
        return output.getAbsolutePath();
    }

    public static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        StringBuilder value = new StringBuilder();
        for (byte b : digest.digest()) {
            value.append(String.format(Locale.US, "%02x", b));
        }
        return value.toString();
    }

    // Only remove a direct child of a managed storage root, after its Room reference is gone.
    // Legacy JSON restores can leave two records pointing at the same underlying files.
    public static void removeUnusedPayload(Context context, AppDatabase database, String path) {
        if (path == null || path.isEmpty()) return;
        try {
            File dir = new File(path).getCanonicalFile();
            File parent = dir.getParentFile();
            if (!new File(context.getFilesDir(), "books").getCanonicalFile().equals(parent)
                    && !(new File(context.getFilesDir(), "manga/" + ArchiveSource.ID).getCanonicalFile().equals(parent)
                         && dir.getName().matches("[0-9a-f]{64}"))) return;
            for (BookEntity other : database.bookDao().getAll()) {
                for (String ref : new String[]{other.storageDirPath, other.originalFilePath, other.coverPath}) {
                    if (ref == null || ref.isEmpty()) continue;
                    String used = new File(ref).getCanonicalPath();
                    if (dir.getPath().equals(used) || used.startsWith(dir.getPath() + File.separator)
                            || dir.getPath().startsWith(used + File.separator)) return;
                }
            }
            BookArchive.deleteRecursively(dir);
        } catch (java.io.IOException ignored) {
            // If ownership is uncertain, keep the files.
        }
    }

    public static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            try {
                File parent = file.getParentFile();
                if (parent == null || !file.getCanonicalFile().equals(new File(parent.getCanonicalFile(), file.getName()))) return;
            } catch (java.io.IOException ignored) {
                return;
            }
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    private static void ensureDir(File dir) {
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建同步目录");
        }
    }

    private static void copy(InputStream input, OutputStream output) throws Exception {
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            output.write(buffer, 0, count);
        }
    }

    private static byte[] readAll(InputStream input) throws Exception {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        copy(input, output);
        return output.toByteArray();
    }

    private static String safe(String value) {
        return (value == null ? "" : value).replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
