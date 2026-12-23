package com.wjnocal.novelreader.online;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import static org.junit.Assert.*;

public class DownloadTextTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private final DownloadText enabled = new DownloadText(true, DownloadText.Script.ORIGINAL);
    private final DownloadText disabled = new DownloadText(false, DownloadText.Script.ORIGINAL);

    @Test public void removeOnlyPromotionalSuffixes() throws Exception {
        String text = "\ufeff前\u200b文。请记住本站：ｗｗｗ．ｅｘａｍｐｌｅ．ｃｏｍ\n\n"
                + "【最新网址：e x a m p l e 点 c o m】\n\n"
                + "纠错邮箱：ａｄ＠ｅｘａｍｐｌｅ。ｎｅｔ\n\n下文！";
        assertEquals("前文。\n\n下文！", enabled.body("normal", text));
        assertEquals(text, disabled.body("normal", text));
        assertEquals(text, enabled.body("fanqie", text));
        assertEquals(text, enabled.body("tomato", text));
    }

    @Test public void preserveNarrativeAndHeader() throws Exception {
        String value = "第六章 最新网址 example.com\n\n"
                + "“请记住本站 example.com。”\n\n他写下 name@example.org。\n\n他记下了联系邮箱 test@example.net。\n\n"
                + "她要免费阅读小说。\n\n联系邮箱 test@example.net，等我回来。\n\n她访问了 example.com。";
        assertEquals(value, enabled.chapter("normal", value));
        assertThrows(IOException.class, () -> enabled.body("normal", "请记住本站：example.org"));
    }

    @Test public void resumeUsesOriginalDownloadOptions() throws Exception {
        File dir = tmp.newFolder();
        assertFalse(DownloadText.forDownload(dir, true, enabled).filter);
        DownloadText initial = new DownloadText(true, DownloadText.Script.TRADITIONAL);
        DownloadText.forDownload(dir, false, initial);
        DownloadText restored = DownloadText.forDownload(dir, true, disabled);
        assertTrue(restored.filter);
        assertEquals(DownloadText.Script.TRADITIONAL, restored.script);
    }
}
