package com.wjnocal.novelreader.online;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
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
}
