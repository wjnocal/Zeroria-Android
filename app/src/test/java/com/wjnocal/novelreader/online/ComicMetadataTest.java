package com.wjnocal.novelreader.online;
import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;
import com.wjnocal.novelreader.online.ComicSource.Manga;

public class ComicMetadataTest {
    @Test public void requiresCorroborationAndRejectsAmbiguity() {
        Manga a=new Manga(),b=new Manga();
        a.aliases.add("作品A"); a.author="作者"; b.original="作品Ａ"; b.title="作品甲";
        assertNull(ComicMetadata.match(a,Arrays.asList(b)));
        a.year="2019"; b.year="2020";
        assertNull(ComicMetadata.match(a,Arrays.asList(b)));
        b.year="2019";
        assertSame(b,ComicMetadata.match(a,Arrays.asList(b)));
        assertNull(ComicMetadata.match(a,Arrays.asList(b,b)));
        b.original="另一作品";
        assertNull(ComicMetadata.match(a,Arrays.asList(b)));
    }
}
