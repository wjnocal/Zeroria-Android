package com.wjnocal.novelreader.online;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

public class BookExportDeviceTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void reencodeWebpForEpub() throws Exception {
        BookEntity book = new BookEntity();
        book.title = "测试";
        book.fileType = "online-txt";
        book.totalChapters = 1;
        book.storageDirPath = tmp.getRoot().getPath();
        book.coverPath = tmp.newFile("web-cover").getPath();
        Bitmap bitmap = Bitmap.createBitmap(60, 90, Bitmap.Config.ARGB_8888);
        try (FileOutputStream out = new FileOutputStream(book.coverPath)) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.WEBP, 90, out));
        } finally { bitmap.recycle(); }
        ChapterEntity row = new ChapterEntity();
        row.title = "第一章";
        row.contentPath = tmp.newFile("chapter").getPath();
        try (FileOutputStream out = new FileOutputStream(row.contentPath)) {
            out.write("测试正文".getBytes(StandardCharsets.UTF_8));
        }
        File target = tmp.newFile("test.epub");
        BookExport.rebuild(target, book, Collections.singletonList(row), "epub");
        try (ZipFile epub = new ZipFile(target)) {
            Bitmap cover = BitmapFactory.decodeStream(epub.getInputStream(epub.getEntry("OEBPS/images/cover.jpeg")));
            assertEquals(60, cover.getWidth());
            assertEquals(90, cover.getHeight());
            cover.recycle();
        }
    }

    @Test public void embedChapterImageDownloadedOnDevice() throws Exception {
        byte[] png = Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
                Base64.DEFAULT);
        try (ServerSocket server = new ServerSocket(0)) {
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    InputStream input = socket.getInputStream();
                    byte[] request = new byte[1024];
                    input.read(request);
                    OutputStream output = socket.getOutputStream();
                    output.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: "
                            + png.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    output.write(png);
                    output.flush();
                } catch (Exception ignored) {
                }
            });
            worker.start();

            OnlineBookClient.OnlineBookInfo info = new OnlineBookClient.OnlineBookInfo();
            info.title = "真机图片导出";
            info.author = "测试作者";
            OnlineBookClient.OnlineChapterRef ref = new OnlineBookClient.OnlineChapterRef();
            ref.title = "第一章";
            File chapter = tmp.newFile("image-chapter");
            try (FileOutputStream out = new FileOutputStream(chapter)) {
                out.write(("第一章\n\n正文前\n[[NOVEL_IMAGE:http://127.0.0.1:" + server.getLocalPort()
                        + "/image.png]]\n正文后").getBytes(StandardCharsets.UTF_8));
            }
            File target = tmp.newFile("image.epub");
            BookExport.writeEpub(target, info, Collections.singletonList(ref),
                    Collections.singletonList(chapter), null);
            worker.join(3000);

            try (ZipFile epub = new ZipFile(target)) {
                assertNotNull(epub.getEntry("OEBPS/images/chapter0-0.png"));
                String chapterXhtml = new String(epub.getInputStream(
                        epub.getEntry("OEBPS/chapters/chapter0.xhtml")).readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(chapterXhtml.contains("<img src=\"../images/chapter0-0.png\""));
                String opf = new String(epub.getInputStream(epub.getEntry("OEBPS/content.opf"))
                        .readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(opf.contains("chapter-image-0-0"));
                assertTrue(opf.contains("images/chapter0-0.png"));
            }
        }
    }
}
