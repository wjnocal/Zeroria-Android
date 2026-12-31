package com.wjnocal.novelreader.online;
import org.junit.Test;
import static org.junit.Assert.*;
public class ArchiveSourceTest {
 @Test public void naturalKeysPreserveLeadingZeroesCaseAndLargeNumbers() {
    assertEquals(ArchiveSource.sortKey("VOL03/P0002.JPG"), ArchiveSource.sortKey("vol3/p2.jpg"));
    assertEquals("v00000000000000000000/p123456789012345678901.jpg",
            ArchiveSource.sortKey("V000/P000123456789012345678901.jpg"));
    assertEquals("漫画/no-page.webp", ArchiveSource.sortKey("漫画/NO-PAGE.WEBP"));
 }
 @Test public void naturalPageOrder() {
    assertTrue(ArchiveSource.sortKey("vol3/p2.jpg").compareTo(ArchiveSource.sortKey("vol3/p11.jpg"))<0);
 }
}
