package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Document;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.*;

public class BookExportTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private final BookEntity book = new BookEntity();
    private final List<ChapterEntity> chapters = new ArrayList<>();
    private File root;

    @Before public void setup() throws Exception {
        root = tmp.newFolder();
        book.id = 8;
        book.title = "甲 & 乙";
        book.author = "作者";
        book.fileType = "online-txt";
        book.storageDirPath = root.getPath();
        book.totalChapters = 2;
        book.currentChapterIndex = 1;
        book.originalFilePath = new File(root, "missing.txt").getPath();
        add("第一章", "第一章\r\n\r\n开头<&>");
        add("第二章", "第二章的正文\n尾声");
    }

    private void add(String title, String content) throws Exception {
        ChapterEntity row = new ChapterEntity();
        row.bookId = book.id;
        row.chapterIndex = chapters.size();
        row.title = title;
        File file = new File(root, chapters.size() + ".txt");
        Files.writeString(file.toPath(), content);
        row.contentPath = file.getPath();
        chapters.add(row);
    }

    @Test public void txtFromEpubWithoutOriginal() throws Exception {
        book.fileType = "online-epub";
        File file = tmp.newFile();
        BookExport.rebuild(file, book, chapters, "txt");
        assertEquals("甲 & 乙\n作者\n\n第一章\r\n\r\n开头<&>\n\n第二章\n\n第二章的正文\n尾声\n\n",
                Files.readString(file.toPath()));
        assertEquals(1, book.currentChapterIndex);
        assertEquals("online-epub", book.fileType);
    }

    private Document xml(ZipFile zip, String path) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(zip.getInputStream(zip.getEntry("OEBPS/" + path)));
    }

    @Test public void epubWithCoverAndOrderedChapters() throws Exception {
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        File cover = new File(root, "cover.jpg");
        Files.write(cover.toPath(), png);
        File file = tmp.newFile();
        BookExport.rebuild(file, book, chapters, "epub");
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry first = zip.entries().nextElement();
            assertEquals("mimetype", first.getName());
            assertEquals(ZipEntry.STORED, first.getMethod());
            Document opf = xml(zip, "content.opf");
            assertEquals("甲 & 乙", opf.getElementsByTagName("dc:title").item(0).getTextContent());
            assertEquals(2, opf.getElementsByTagName("itemref").getLength());
            assertEquals("cover", opf.getElementsByTagName("meta").item(0).getAttributes().getNamedItem("content").getNodeValue());
            assertEquals("cover-image", opf.getElementsByTagName("item").item(1).getAttributes().getNamedItem("properties").getNodeValue());
            assertArrayEquals(png, zip.getInputStream(zip.getEntry("OEBPS/images/cover.png")).readAllBytes());
            assertEquals("第二章", xml(zip, "nav.xhtml").getElementsByTagName("a").item(1).getTextContent());
            Document chapter = xml(zip, "chapters/chapter0.xhtml");
            assertEquals(1, chapter.getElementsByTagName("p").getLength());
            assertEquals("开头<&>", chapter.getElementsByTagName("p").item(0).getTextContent());
        }
    }

    @Test public void noDanglingCover() throws Exception {
        File file = tmp.newFile();
        book.coverPath = new File(root, "missing.jpg").getPath();
        BookExport.rebuild(file, book, chapters, "epub");
        try (ZipFile zip = new ZipFile(file)) {
            assertEquals(3, xml(zip, "content.opf").getElementsByTagName("item").getLength());
        }
    }

    @Test public void rejectIncompleteOrMissingChaptersBeforeWriting() throws Exception {
        File target = tmp.newFile();
        Files.writeString(target.toPath(), "原文");
        File marker = new File(root, ".online-download");
        assertTrue(marker.createNewFile());
        assertThrows(IOException.class, () -> BookExport.rebuild(target, book, chapters, "txt"));
        assertTrue(marker.delete());
        chapters.get(1).chapterIndex = 0;
        assertThrows(IOException.class, () -> BookExport.rebuild(target, book, chapters, "txt"));
        chapters.get(1).chapterIndex = 1;
        assertTrue(new File(chapters.get(1).contentPath).delete());
        assertThrows(IOException.class, () -> BookExport.rebuild(target, book, chapters, "epub"));
        assertEquals("原文", Files.readString(target.toPath()));
    }
}
