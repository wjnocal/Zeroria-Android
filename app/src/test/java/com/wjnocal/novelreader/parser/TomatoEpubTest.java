package com.wjnocal.novelreader.parser;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class TomatoEpubTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static void add(ZipOutputStream zip, String path, String data) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(data.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private File fixture(boolean chapters) throws IOException {
        File book = tmp.newFile("sample.epub");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(book))) {
            add(zip, "META-INF/container.xml", "<container><rootfile full-path='OEBPS/content.opf'/></container>");
            String[] names = {"aux_00000.xhtml", "table-of-contents.html", "chapter_00001.xhtml", "chapter_00002.xhtml"};
            StringBuilder manifest = new StringBuilder(), spine = new StringBuilder();
            for (int i = 0; i < (chapters ? 4 : 2); i++) {
                manifest.append("<item id='i").append(i).append("' href='").append(names[i]).append("'/>");
                spine.append("<itemref idref='i").append(i).append("'/>");
                add(zip, "OEBPS/" + names[i], "<html><body><p>测试段落" + i + "</p></body></html>");
            }
            add(zip,"OEBPS/content.opf","<package><manifest>" + manifest + "</manifest><spine>" + spine + "</spine></package>");
        }
        return book;
    }

    @Test public void onlyFilterTomatoDownloads() throws Exception {
        File sample = fixture(true);
        EpubParser parser = new EpubParser();
        assertEquals(4, parser.parse(sample, "test.epub").chapters.size());
        ParsedBook imported = parser.parse(sample, "test.epub", true);
        assertEquals(2, imported.chapters.size());
        assertEquals("测试段落2", imported.chapters.get(0).content);
        assertEquals("测试段落3", imported.chapters.get(1).content);
    }

    @Test public void rejectEmptyBookEvenWithIntro() throws Exception {
        File book = fixture(false);
        assertThrows(IOException.class, () -> new EpubParser().parse(book, "empty.epub", true));
    }
}
