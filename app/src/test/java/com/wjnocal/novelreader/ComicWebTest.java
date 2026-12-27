package com.wjnocal.novelreader;

import org.junit.Test;
import static org.junit.Assert.*;

public class ComicWebTest {
    @Test public void bookmarkOnlyPublicPageUrls() {
        assertTrue(ComicWeb.bookmarkable("https://www.pixiv.net/artworks/123"));
        assertTrue(ComicWeb.bookmarkable("https://www.pixiv.net/ranking.php?mode=daily&content=manga"));
        assertFalse(ComicWeb.bookmarkable("https://accounts.pixiv.net/login"));
        assertFalse(ComicWeb.bookmarkable("https://www.pixiv.net/?access_token=x"));
        assertFalse(ComicWeb.bookmarkable("https://www.pixiv.net.attacker.example/"));
        assertFalse(ComicWeb.bookmarkable("http://www.pixiv.net/"));
    }
}
