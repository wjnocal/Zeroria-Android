package com.wjnocal.novelreader.online;
import org.junit.Test;
import static org.junit.Assert.*;
public class ComicPagesTest {
    @Test public void spreadNavigationHandlesOddPageCounts() {
        assertEquals(2,ComicPages.start(3,3));
        assertEquals(4,ComicPages.step(2,1,3));
        assertEquals(2,ComicPages.step(4,-1,3));
        assertEquals(4,ComicPages.step(3,1,1));
    }
}
