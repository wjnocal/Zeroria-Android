package com.wjnocal.novelreader.online;

import androidx.test.filters.SdkSuppress;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DownloadTextDeviceTest {
    @Test @SdkSuppress(minSdkVersion = 29)
    public void convertOnlyChapterBodies() throws Exception {
        DownloadText traditional = new DownloadText(true, DownloadText.Script.TRADITIONAL);
        DownloadText simplified = new DownloadText(true, DownloadText.Script.SIMPLIFIED);
        String chapter = "书名\n\n读书。请记住本站：example.org";
        assertEquals("书名\n\n讀書。", traditional.chapter("test", chapter));
        assertEquals("书名\n\n讀書。請記住本站：example.org", traditional.chapter("fanqie", chapter));
        assertEquals("读书。", simplified.body("tomato", "讀書。"));
    }
}
