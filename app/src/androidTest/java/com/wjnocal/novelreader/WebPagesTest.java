package com.wjnocal.novelreader;

import android.net.Uri;
import com.wjnocal.novelreader.online.WebPages;
import org.junit.Test;
import static org.junit.Assert.*;

public class WebPagesTest {
    @Test public void rankingAndCoverRoutesStaySeparate() {
        assertTrue(Portal.trustedPage(Uri.parse("https://m.qidian.com/search?kw=test"), true));
        assertTrue(Portal.trustedPage(Uri.parse("https://www.qdmm.com/rank/yuepiao/"), false));
        assertTrue(Portal.trustedPage(Uri.parse("https://m.qdmm.com/strongrec/"), false));
        assertFalse(Portal.trustedPage(Uri.parse("https://www.qdmm.com/rank/yuepiao/"), true));
        assertFalse(Portal.trustedPage(Uri.parse("https://unrelated.example/rank/"), false));
        assertFalse(Portal.trustedPage(Uri.parse("https://m.qidian.com/account/"), true));
        assertFalse(Portal.trustedPage(Uri.parse("https://m.qidian.com/search?kw=test"), false));
    }

    @Test public void onlyNetworkDocumentsCanBeChapters() {
        String page="https://example.org/章节";
        assertEquals(page,WebPages.chapterLink(page));
        assertEquals("",WebPages.chapterLink("file:///example"));
        assertEquals("",WebPages.chapterLink("content://example"));
        assertEquals("",WebPages.chapterLink("about:blank"));
        assertFalse(WebPages.permits("http://example.org",true));
        assertFalse(WebPages.permits("https://",true));
    }
}
