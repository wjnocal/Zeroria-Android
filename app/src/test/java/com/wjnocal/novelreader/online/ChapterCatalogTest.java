package com.wjnocal.novelreader.online;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
import com.wjnocal.novelreader.online.ComicSource.Chapter;

public class ChapterCatalogTest {
    private Chapter row(String id,String n,String lang,boolean blocked) {
        Chapter c=new Chapter();
        c.id=id; c.title=""; c.volume="1"; c.number=n; c.language=lang; c.group=id; c.unavailable=blocked;
        return c;
    }
    @Test public void ordersAndChoosesReadableVersions() {
        Chapter a=row("a","1","zh",false),b=row("b","1.0","zh-hk",false),
                c=row("c","2.5","zh",true),d=row("d","2.5","zh-hk",false),e=row("e","0","zh",false);
        List<Chapter> raw=Arrays.asList(d,b,c,e,a);
        assertEquals(Arrays.asList(e,a,d),ChapterCatalog.select(raw,0,""));
        assertEquals(Arrays.asList(e,b,d),ChapterCatalog.select(raw,1,""));
        assertEquals(Arrays.asList(e,b,d),ChapterCatalog.select(raw,0,"b"));
        assertEquals(5,ChapterCatalog.select(raw,2,"").size());
        assertFalse(ChapterCatalog.readable(Arrays.asList(c)));
    }
    @Test public void keepsUnnumberedSpecials() {
        assertEquals(2,ChapterCatalog.select(Arrays.asList(row("a","","zh",false),row("b","","zh",false)),0,"").size());
    }
}
