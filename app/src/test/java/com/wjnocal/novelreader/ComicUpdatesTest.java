package com.wjnocal.novelreader;
import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.data.MangaRemoteChapter;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class ComicUpdatesTest {
    @Test public void doesNotAnnounceReuploadsAndAlternateTranslations() {
        MangaRemoteChapter prior=new MangaRemoteChapter();
        prior.chapterNumber="1.0";
        ComicSource.Chapter c=new ComicSource.Chapter();
        c.id="new"; c.number="1"; c.volume="";
        assertEquals(0,ComicUpdates.additions(Arrays.asList(prior),Arrays.asList(c)));
        c.number="1.5";
        assertEquals(1,ComicUpdates.additions(Arrays.asList(prior),Arrays.asList(c,c)));
    }
}
