package com.wjnocal.novelreader.online;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.online.OnlineBookClient.OnlineBookInfo;
import com.wjnocal.novelreader.online.OnlineBookClient.OnlineChapterRef;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Writers shared by downloads, incremental updates and offline bookshelf exports. */
public final class BookExport {
    private BookExport() {}

    public static void rebuild(File target, BookEntity book, List<ChapterEntity> chapters,
                               String format) throws Exception {
        if ("epub-comic".equals(book.fileType)) throw new IOException("漫画请导出原文件");
        if (OnlineDownloadState.isIncomplete(book) || chapters.isEmpty() || chapters.size() != book.totalChapters)
            throw new IOException("章节不完整，请先完成下载");
        if (book.storageDirPath == null) throw new IOException("找不到书籍目录");
        String root = new File(book.storageDirPath).getCanonicalPath() + File.separator;
        List<OnlineChapterRef> toc = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (ChapterEntity row : chapters) {
            File file = row.contentPath == null ? null : new File(row.contentPath);
            if (row.bookId != book.id || row.chapterIndex != files.size() || file == null
                    || !file.isFile() || file.length() == 0 || !file.getCanonicalPath().startsWith(root)) {
                throw new IOException("第 " + (files.size() + 1) + " 章缺失或顺序异常");
            }
            OnlineChapterRef ref = new OnlineChapterRef();
            ref.title = OnlineBookResult.clean(row.title);
            if (ref.title.isEmpty()) ref.title = "第 " + (files.size() + 1) + " 章";
            toc.add(ref);
            files.add(file);
        }
        OnlineBookInfo info = new OnlineBookInfo();
        info.title = OnlineBookResult.clean(book.title);
        info.author = book.author;
        info.cover = coverOf(book);
        if ("epub".equals(format)) writeEpub(target, info, toc, files, null);
        else if ("txt".equals(format)) writeTxt(target, info, null, null, toc, files, null);
        else throw new IOException("不支持的导出格式");
    }

    static File coverOf(BookEntity book) {
        if (book == null || book.storageDirPath == null) return null;
        File cover = book.coverPath == null ? null : new File(book.coverPath);
        if (cover == null || !cover.isFile()) cover = new File(book.storageDirPath, "cover.jpg");
        return cover.isFile() ? cover : null;
    }

    private static byte[] jpegFallback(File cover) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(cover.getPath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1600)
            options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap image = BitmapFactory.decodeFile(cover.getPath(), options);
        if (image == null) return null;
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            return image.compress(Bitmap.CompressFormat.JPEG, 90, output) ? output.toByteArray() : null;
        } finally {
            image.recycle();
        }
    }

    private static String modified() {
        SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        stamp.setTimeZone(TimeZone.getTimeZone("UTC"));
        return stamp.format(new Date());
    }

    // Sync archives can rename a cover. Use its signature instead of the filename extension.
    private static String putCover(ZipOutputStream zip, StringBuilder manifest, File cover) throws IOException {
        if (cover == null || !cover.isFile() || cover.length() < 12 || cover.length() > 16L * 1024 * 1024) return "";
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(cover)))) {
            byte[] header = new byte[12];
            in.readFully(header);
            String type;
            byte[] converted = null;
            if (header[0] == (byte) 0xff && header[1] == (byte) 0xd8 && header[2] == (byte) 0xff) type = "jpeg";
            else if (header[0] == (byte) 0x89 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G') type = "png";
            else if (header[0] == 'G' && header[1] == 'I' && header[2] == 'F') type = "gif";
            else {
                converted = jpegFallback(cover);
                if (converted == null) return "";
                type = "jpeg";
            }
            String href = "images/cover." + type;
            zip.putNextEntry(new ZipEntry("OEBPS/" + href));
            if (converted != null) {
                zip.write(converted);
            } else {
                zip.write(header);
                byte[] buffer = new byte[16384];
                for (int n; (n = in.read(buffer)) != -1;) zip.write(buffer, 0, n);
            }
            zip.closeEntry();
            manifest.append("<item id=\"cover\" href=\"").append(href).append("\" media-type=\"image/")
                    .append(type).append("\" properties=\"cover-image\"/>");
            return "<meta name=\"cover\" content=\"cover\"/>";
        }
    }

    static void writeTxt(File file, OnlineBookInfo bookInfo, OnlineBookSource source, String url, List<OnlineChapterRef> toc, List<File> contents, OnlineDownloadCancelToken token) throws Exception {
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(bookInfo.title + "\n" + OnlineBookResult.clean(bookInfo.author) + "\n");
            if (source != null) writer.write("source=" + source.name + "\nurl=" + url + "\n");
            writer.write("\n");
            for (int i = 0; i < contents.size(); i++) {
                OnlineHttpClient.checkCancelled(token);
                String text = readText(contents.get(i)).replaceAll("\\[\\[NOVEL_IMAGE:[^\\]]+\\]\\]", "〔插图〕");
                String heading = toc.get(i).title;
                // Imported TXT chapters omit the heading; downloaded chapters include it.
                int newline = text.indexOf('\n');
                String first = newline < 0 ? text : text.substring(0, newline);
                if (toc.get(i).url == null && heading != null && !heading.equals(OnlineBookResult.clean(first))
                        && (source == null || !heading.equals("序章"))) {
                    writer.write(heading + "\n\n");
                }
                writer.write(text);
                writer.write("\n\n");
            }
        }
    }

    static void writeEpub(File file, OnlineBookInfo bookInfo, List<OnlineChapterRef> toc, List<File> contents, OnlineDownloadCancelToken token) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            putStoredMimetype(zip);
            putZipEntry(zip, "META-INF/container.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                    + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                    + "</rootfiles></container>");
            StringBuilder manifest = new StringBuilder();
            String coverMeta = putCover(zip, manifest, bookInfo.cover);
            StringBuilder spine = new StringBuilder();
            StringBuilder nav = new StringBuilder();
            nav.append("<!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>")
                    .append(escapeXml(bookInfo.title)).append("</title></head><body><nav epub:type=\"toc\"><ol>");
            for (int i = 0; i < contents.size(); i++) {
                OnlineHttpClient.checkCancelled(token);
                String id = "chapter" + i;
                String href = "chapters/" + id + ".xhtml";
                manifest.append("<item id=\"").append(id).append("\" href=\"").append(href).append("\" media-type=\"application/xhtml+xml\"/>");
                spine.append("<itemref idref=\"").append(id).append("\"/>");
                nav.append("<li><a href=\"").append(href).append("\">").append(escapeXml(toc.get(i).title)).append("</a></li>");
                putZipEntry(zip, "OEBPS/" + href, chapterXhtml(toc.get(i).title, readText(contents.get(i)), zip, manifest, i));
            }
            nav.append("</ol></nav></body></html>");
            putZipEntry(zip, "OEBPS/nav.xhtml", nav.toString());
            putZipEntry(zip, "OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" unique-identifier=\"bookid\" version=\"3.0\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"bookid\">" + System.currentTimeMillis()
                    + "</dc:identifier><dc:title>" + escapeXml(bookInfo.title) + "</dc:title><dc:creator>" + escapeXml(bookInfo.author)
                    + "</dc:creator><dc:language>zh-CN</dc:language>" + coverMeta
                    + "<meta property=\"dcterms:modified\">" + modified() + "</meta></metadata><manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                    + manifest + "</manifest><spine>" + spine + "</spine></package>");
        }
    }

    private static void putStoredMimetype(ZipOutputStream zip) throws Exception {
        byte[] data = "application/epub+zip".getBytes(StandardCharsets.UTF_8);
        ZipEntry entry = new ZipEntry("mimetype");
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(data.length);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(data);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }

    private static void putZipEntry(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String chapterXhtml(String chapterTitle, String content, ZipOutputStream zip,
                                       StringBuilder manifest, int chapterIndex) throws Exception {
        StringBuilder body = new StringBuilder();
        body.append("<!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>")
                .append(escapeXml(chapterTitle)).append("</title></head><body><h1>")
                .append(escapeXml(chapterTitle)).append("</h1>");
        int image = 0;
        for (String paragraph : content.split("\\r?\\n+")) {
            String clean = OnlineBookResult.clean(paragraph);
            if (clean.isEmpty()) continue;
            if (clean.equals(OnlineBookResult.clean(chapterTitle))) continue;
            java.util.regex.Matcher marker = java.util.regex.Pattern
                    .compile("\\[\\[NOVEL_IMAGE:(https?://[^\\]]+)\\]\\]").matcher(clean);
            StringBuilder line = new StringBuilder();
            int cursor = 0;
            while (marker.find()) {
                line.append(escapeXml(clean.substring(cursor, marker.start())));
                String href = writeChapterImage(zip, manifest, marker.group(1), chapterIndex, image++);
                line.append(href.isEmpty() ? "〔插图〕" :
                        "<img src=\"../" + href + "\" alt=\"插图\"/>");
                cursor = marker.end();
            }
            line.append(escapeXml(clean.substring(cursor)));
            body.append("<p>").append(line).append("</p>");
        }
        body.append("</body></html>");
        return body.toString();
    }

    private static String writeChapterImage(ZipOutputStream zip, StringBuilder manifest, String url,
                                            int chapter, int index) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8000); connection.setReadTimeout(12000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 Zeroria");
            connection.setInstanceFollowRedirects(true);
            if (connection.getResponseCode() / 100 != 2) return "";
            String type = connection.getContentType() == null ? "" : connection.getContentType().toLowerCase(Locale.ROOT);
            String ext = type.contains("png") ? "png" : type.contains("gif") ? "gif" : type.contains("webp") ? "webp" : "jpg";
            String href = "images/chapter" + chapter + "-" + index + "." + ext;
            zip.putNextEntry(new ZipEntry("OEBPS/" + href));
            byte[] buffer = new byte[16384]; int total = 0;
            try (java.io.InputStream input = connection.getInputStream()) {
                for (int n; (n = input.read(buffer)) != -1;) {
                    total += n; if (total > 8 * 1024 * 1024) { zip.closeEntry(); return ""; }
                    zip.write(buffer, 0, n);
                }
            }
            zip.closeEntry();
            manifest.append("<item id=\"chapter-image-").append(chapter).append('-').append(index)
                    .append("\" href=\"").append(href).append("\" media-type=\"image/").append(ext).append("\"/>");
            return href;
        } catch (Exception ignored) { return ""; }
        finally { if (connection != null) connection.disconnect(); }
    }

    private static String escapeXml(String value) {
        return OnlineBookResult.clean(value).replaceAll("[\\p{Cntrl}\\uFFFE\\uFFFF]", "")
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    static String readText(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int read; (read = input.read(buffer)) != -1;) output.write(buffer, 0, read);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }
}
