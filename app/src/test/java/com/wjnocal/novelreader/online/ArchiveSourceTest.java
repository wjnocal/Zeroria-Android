package com.wjnocal.novelreader.online;
import org.junit.Test;
import static org.junit.Assert.*;
public class ArchiveSourceTest {
 @Test public void naturalPageOrder() {
    assertTrue(ArchiveSource.sortKey("vol3/p2.jpg").compareTo(ArchiveSource.sortKey("vol3/p11.jpg"))<0);
 }
}
