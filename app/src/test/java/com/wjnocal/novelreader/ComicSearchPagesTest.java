package com.wjnocal.novelreader;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ComicSearchPagesTest {
    @Test public void cursorsAreIndependentAndOnlyFailedPagesRetry() {
        ComicSearchPages pages = new ComicSearchPages();
        pages.add("mangadex");
        pages.add("user-alpha");
        pages.add("peppercarrot");
        List<ComicSearchPages.Request> first = pages.requests(false);
        assertEquals(3,first.size());
        assertEquals("",first.get(1).cursor);
        pages.finish(first.get(2),"","");
        pages.finish(first.get(0),"13","");
        pages.finish(first.get(1),"a=b&v=1","");
        List<ComicSearchPages.Request> second = pages.requests(false);
        assertEquals(2,second.size());
        assertEquals(1,second.get(0).page);
        assertEquals("13",second.get(0).cursor);
        assertEquals("a=b&v=1",second.get(1).cursor);
        pages.finish(second.get(0),"26","");
        pages.finish(second.get(1),"should be ignored","连接超时");
        assertTrue(pages.hasMore());
        assertEquals("第 2 页 · 连接超时",pages.failures().get("user-alpha"));
        assertEquals(1,pages.requests(true).size());
        assertSame(second.get(1),pages.requests(true).get(0));
        assertEquals(1,pages.requests(false).size());
        ComicSearchPages.Request last = pages.requests(false).get(0);
        assertEquals("mangadex",last.source);
        assertEquals("26",last.cursor);
        assertEquals(2,last.page);
        pages.finish(last,null,"");
        assertFalse(pages.hasMore());
        pages.finish(pages.requests(true).get(0),"","");
        assertTrue(pages.failures().isEmpty());
        assertFalse(pages.hasMore());
    }

    @Test public void aBadDirectoryCanRetryAfterLaterPagesWithoutRewinding() {
        ComicSearchPages pages = new ComicSearchPages();
        pages.add("catalog-books");
        ComicSearchPages.Request first = pages.requests(false).get(0);
        pages.partial(first,"p2","连接超时");
        assertTrue(pages.hasMore());
        assertSame(first,pages.requests(true).get(0));
        pages.finish(pages.requests(false).get(0),"p3","");
        pages.finish(first,"p2","");
        assertEquals("p3",pages.requests(false).get(0).cursor);
        assertTrue(pages.failures().isEmpty());
        pages.partial(pages.requests(false).get(0),"","连接超时");
        assertFalse(pages.hasMore());
        assertEquals("p3",pages.requests(true).get(0).cursor);
        pages.finish(pages.requests(true).get(0),"","");
        assertTrue(pages.failures().isEmpty());
    }

    @Test public void changingSearchIgnoresLateMessagesFromSameSource() {
        ComicSearchPages pages = new ComicSearchPages();
        pages.add("a");
        ComicSearchPages.Request old = pages.requests(false).get(0);
        pages.clear();
        pages.add("a");
        pages.finish(old,"15","");
        pages.finish(old,"","error");
        assertTrue(pages.failures().isEmpty());
        assertEquals(0,pages.requests(false).get(0).page);
        assertEquals("",pages.requests(false).get(0).cursor);
    }

    @Test public void brokenCursorCannotLoopOrCorruptNextPage() {
        ComicSearchPages pages = new ComicSearchPages();
        pages.add("a");
        pages.finish(pages.requests(false).get(0),"1","");
        pages.finish(pages.requests(false).get(0),"2","");
        pages.finish(pages.requests(false).get(0),"1","");
        assertFalse(pages.hasMore());
        assertTrue(pages.failures().containsKey("a"));
        ComicSearchPages.Request retry = pages.requests(true).get(0);
        assertEquals("2",retry.cursor);
        pages.finish(retry,"3","");
        pages.finish(retry,"4","");
        assertEquals("3",pages.requests(false).get(0).cursor);
        pages.finish(pages.requests(false).get(0),new String(new char[4097]),"");
        assertFalse(pages.hasMore());
    }
}
