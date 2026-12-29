package com.wjnocal.novelreader.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ComicPageFitTest {
    @Test public void tabletShowsWholePagesAndSpreadsInShortWindows() {
        for (int[] frame : new int[][]{{2560, 1600}, {1920, 728}, {950, 820}, {1600, 2560}}) {
            for (int w : new int[]{540, 1080, 1320}) {
                float scale = ComicPageFit.smart(true, w, 780, frame[0], frame[1]);
                assertTrue(w * scale <= frame[0] + .001f);
                assertTrue(780 * scale <= frame[1] + .001f);
                assertEquals(Math.min(frame[0] / (float) w, frame[1] / 780f), scale, .0001f);
            }
        }
    }

    @Test public void longStripKeepsTheWindowWidth() {
        assertEquals(1920f / 540, ComicPageFit.smart(true, 540, 2850, 1920, 780), .0001f);
    }

    @Test public void phoneKeepsOriginalSmartFit() {
        assertEquals(1920f / 540, ComicPageFit.smart(false, 540, 780, 1920, 1080), .0001f);
        assertEquals(1080f / 540, ComicPageFit.smart(false, 540, 780, 1080, 1920), .0001f);
    }
}
