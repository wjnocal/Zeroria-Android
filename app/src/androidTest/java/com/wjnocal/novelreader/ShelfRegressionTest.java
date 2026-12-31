package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.FolderMetaEntity;
import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.ui.BooksAdapter;
import java.util.UUID;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** These fixtures must never replace a reader's own library. */
@RunWith(AndroidJUnit4.class)
public class ShelfRegressionTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private AppDatabase db;
    private long loose, grouped;

    @Before public void prepare() {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        db = AppDatabase.getInstance(app);
        db.clearAllTables();
        OnboardingManager.save(app, null, false);
        ComicGuideProgress guide = new ComicGuideProgress(app);
        guide.initializeIfNeeded(app, true);
        guide.complete(ComicGuideProgress.Track.COMICS, false);
        app.getSharedPreferences("reader_stats", 0).edit().putBoolean("comicShelf", true)
                .putBoolean("comicHero", false).putInt("comicColumns", 3)
                .putLong("lastAppUpdateCheck", System.currentTimeMillis()).apply();
    }

    private long seed(String type, String category) {
        BookEntity book = new BookEntity();
        book.fileType = type;
        book.title = type + " " + category;
        book.category = category;
        book.author = "QA";
        book.totalChapters = 3;
        book.updatedAt = book.createdAt = System.currentTimeMillis();
        book.syncId = UUID.randomUUID().toString();
        book.storageDirPath = app.getCacheDir().getAbsolutePath();
        return db.bookDao().insert(book);
    }

    private void pin(String folder) {
        FolderMetaEntity meta = new FolderMetaEntity();
        meta.name = folder;
        meta.syncId = "original";
        meta.pinnedAt = 123L;
        db.folderMetaDao().save(meta);
    }

    private static BooksAdapter adapter(MainActivity activity) {
        RecyclerView list = activity.findViewById(R.id.bookRecyclerView);
        return (BooksAdapter) list.getAdapter();
    }

    private static View tile(MainActivity activity, boolean folder) {
        RecyclerView list = activity.findViewById(R.id.bookRecyclerView);
        int pos = adapter(activity).isFolderPosition(0) == folder ? 0 : 1;
        return list.findViewHolderForAdapterPosition(pos).itemView;
    }

    private ActivityScenario<MainActivity> open(String folder, boolean pinned) throws Exception {
        loose = seed("epub-comic", "未分类");
        grouped = seed("epub-comic", folder);
        if (pinned) pin(folder);
        ReadingWindowTest.foreground();
        ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class);
        for (int i = 0; i < 60; i++) {
            boolean[] ready = {false};
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                ready[0] = adapter(a).getItemCount() == 2 && list.findViewHolderForAdapterPosition(0) != null
                        && list.findViewHolderForAdapterPosition(1) != null && !OnboardingCoachMark.visible(a);
            });
            if (ready[0]) return screen;
            SystemClock.sleep(100);
        }
        screen.close();
        throw new AssertionError("Shelf did not show a folder and a standalone book");
    }

    @Test public void duplicateFilterKeepsEveryMatchingIdAndBothFieldsDistinct() {
        java.util.List<BookEntity> books = new java.util.ArrayList<>();
        String[][] titles = {{"  山河 A", " Author"}, {"山河 a ", "author "}, {"山河 a", "AUTHOR"},
                {"山河 A", "译者"}, {"甲|乙", "丙"}, {"甲", "乙|丙"}, {null, ""}, {" ", null}};
        for (String[] pair : titles) {
            BookEntity book = new BookEntity();
            book.id = 1000 + books.size();
            book.title = pair[0];
            book.author = pair[1];
            books.add(book);
        }
        books.add(books.get(3));
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(1000L, 1001L, 1002L, 1006L, 1007L)),
                MainActivity.duplicateComicIds(books));
    }

    private static View awaitNovelHeader(ActivityScenario<MainActivity> screen, boolean folder,
                                         View previous) {
        View[] ready = {null};
        for (int i = 0; i < 60; i++) {
            screen.onActivity(a -> {
                if (adapter(a).getItemCount() != 1 || adapter(a).isFolderPosition(0) != folder) return;
                View tab = a.findViewById(R.id.bookshelfPage).findViewWithTag("comicGuideTab");
                if (tab != null && tab != previous && !OnboardingCoachMark.visible(a)) ready[0] = tab;
            });
            if (ready[0] != null) return ready[0];
            SystemClock.sleep(80);
        }
        throw new AssertionError("Novel shelf did not refresh");
    }

    @Test public void movingIntoFolderKeepsHeaderButReadingProgressRefreshesIt() throws Exception {
        app.getSharedPreferences("reader_stats", 0).edit().putBoolean("comicShelf", false).apply();
        long id = seed("txt", "未分类");
        ReadingWindowTest.foreground();
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            View first = awaitNovelHeader(screen, false, null);
            BookEntity book = db.bookDao().getById(id);
            book.category = "卷一";
            db.bookDao().update(book);
            screen.onActivity(MainActivity::onShelfUpdated);
            assertSame(first, awaitNovelHeader(screen, true, null));
            book.currentChapterIndex = 2;
            db.bookDao().update(book);
            screen.onActivity(MainActivity::onShelfUpdated);
            awaitNovelHeader(screen, true, first);
            screen.onActivity(a -> {
                if (a.getResources().getConfiguration().screenHeightDp < (TabletLayout.enabled(a) ? 700 : 560)) return;
                java.util.ArrayList<View> matches = new java.util.ArrayList<>();
                a.findViewById(R.id.bookshelfPage).findViewsWithText(matches, "第 3 章", View.FIND_VIEWS_WITH_TEXT);
                assertFalse(matches.isEmpty());
            });
        }
    }

    private static int visibleHeight(View view) {
        Rect bounds = new Rect();
        return view.getGlobalVisibleRect(bounds) ? bounds.height() : 0;
    }

    private static void awaitScrollingShelf(ActivityScenario<MainActivity> screen) {
        for (int i = 0; i < 80; i++) {
            boolean[] ready = {false};
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                View header = a.findViewById(R.id.novelHeader);
                ready[0] = adapter(a).getItemCount() == 64 && list.getChildCount() > 0
                        && header.getTranslationY() == 0 && header.getAlpha() == 1
                        && !list.isLayoutRequested() && !OnboardingCoachMark.visible(a);
            });
            if (ready[0]) return;
            SystemClock.sleep(50);
        }
        fail("Scrollable shelf did not finish layout");
    }

    private void seedScrollingNovels(int displayMode) throws Exception {
        assumeTrue(app.getResources().getConfiguration().screenHeightDp >= (TabletLayout.enabled(app) ? 700 : 560));
        SharedPreferences prefs = app.getSharedPreferences("reader_stats", 0);
        prefs.edit().putBoolean("comicShelf", false).putInt("bookshelfDisplayMode", displayMode).apply();
        db.runInTransaction(() -> {
            for (int i = 0; i < 64; i++) seed("txt", "未分类");
        });
        ReadingWindowTest.foreground();
    }

    private void checkResumeScroll(int displayMode) throws Exception {
        seedScrollingNovels(displayMode);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitScrollingShelf(screen);
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                View card = a.findViewById(R.id.novelResumeCard);
                View filters = a.findViewById(R.id.novelFilters);
                int height = card.getHeight();
                int before = visibleHeight(list);
                assertTrue(height > 0 && before > 0);
                assertEquals(height, visibleHeight(card));
                list.nestedScrollBy(0, height / 2);
                assertEquals(height - height / 2, visibleHeight(card));
                assertEquals(before + height / 2, visibleHeight(list));
                list.nestedScrollBy(0, height + before);
                assertEquals(0, visibleHeight(card));
                assertEquals(before + height, visibleHeight(list));
                assertEquals(filters.getHeight(), visibleHeight(filters));
                assertTrue(list.canScrollVertically(-1));
                list.nestedScrollBy(0, -height / 3);
                assertEquals(0, visibleHeight(card));
            });
            screen.recreate();
            awaitScrollingShelf(screen);
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                View card = a.findViewById(R.id.novelResumeCard);
                assertTrue(list.canScrollVertically(-1));
                assertEquals(0, visibleHeight(card));
                list.nestedScrollBy(0, -list.getHeight() * 4);
                assertFalse(list.canScrollVertically(-1));
                assertEquals(card.getHeight(), visibleHeight(card));
                assertTrue(((ViewGroup) card).getChildAt(0).isClickable());
            });
        }
    }

    @Test public void novelGridReclaimsCardSpaceUntilScrolledToTop() throws Exception {
        checkResumeScroll(BooksAdapter.DISPLAY_GRID);
    }

    @Test public void novelListReclaimsCardSpaceUntilScrolledToTop() throws Exception {
        checkResumeScroll(BooksAdapter.DISPLAY_LIST);
    }

    @Test public void refreshPreservesCollapseAndSwitchingShelvesResetsIt() throws Exception {
        seedScrollingNovels(BooksAdapter.DISPLAY_GRID);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitScrollingShelf(screen);
            View[] original = {null};
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                original[0] = ((ViewGroup) a.findViewById(R.id.novelResumeCard)).getChildAt(0);
                list.nestedScrollBy(0, list.getHeight());
            });
            BookEntity recent = db.bookDao().getAll().get(0);
            recent.currentChapterIndex = 1;
            db.bookDao().update(recent);
            screen.onActivity(MainActivity::onShelfUpdated);
            boolean[] refreshed = {false};
            for (int i = 0; i < 80 && !refreshed[0]; i++) {
                SystemClock.sleep(50);
                screen.onActivity(a -> {
                    ViewGroup card = a.findViewById(R.id.novelResumeCard);
                    refreshed[0] = card.getChildCount() > 0 && card.getChildAt(0) != original[0]
                            && !card.isLayoutRequested();
                });
            }
            assertTrue(refreshed[0]);
            screen.onActivity(a -> {
                assertEquals(0, visibleHeight(a.findViewById(R.id.novelResumeCard)));
                a.findViewById(R.id.bookshelfPage).findViewWithTag("comicGuideTab").performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screen.onActivity(a -> {
                assertEquals(0, a.findViewById(R.id.novelHeader).getHeight());
                View comic = a.findViewById(R.id.bookshelfPage).findViewWithTag("comicGuideTab");
                assertTrue(comic.isSelected());
                ((ViewGroup) comic.getParent()).getChildAt(0).performClick();
            });
            awaitScrollingShelf(screen);
            screen.onActivity(a -> {
                View card = a.findViewById(R.id.novelResumeCard);
                assertTrue(card.getHeight() > 0);
                assertEquals(card.getHeight(), visibleHeight(card));
            });
        }
    }

    @Test public void openingFolderCancelsSingleSelection() throws Exception {
        try (ActivityScenario<MainActivity> screen = open("收藏", false)) {
            screen.onActivity(a -> {
                assertTrue(tile(a, false).performLongClick());
                assertEquals(loose, adapter(a).getSelectedBooks().get(0).id);
                assertTrue(a.findViewById(R.id.selectedCountText).isShown());
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screen.onActivity(a -> {
                assertTrue(tile(a, true).performClick());
                assertTrue(adapter(a).findPositionById(grouped) >= 0);
                assertFalse(adapter(a).isSelectionMode());
                assertEquals(0, adapter(a).getSelectedCount());
                View action = a.findViewById(R.id.selectedCountText);
                assertFalse(action.isShown());
                assertFalse(action.performClick());
            });
        }
    }

    @Test public void pinnedFolderPrecedesUnpinnedComic() throws Exception {
        try (ActivityScenario<MainActivity> screen = open("收藏", true)) {
            screen.onActivity(a -> assertTrue(adapter(a).isFolderPosition(0)));
        }
    }

    @Test public void customFolderWinsEvenWhenNamedLikeFilter() throws Exception {
        try (ActivityScenario<MainActivity> screen = open("插画", false)) {
            screen.onActivity(a -> {
                assertTrue(tile(a, true).performClick());
                assertTrue(adapter(a).findPositionById(grouped) >= 0);
                assertEquals(RecyclerView.NO_POSITION, adapter(a).findPositionById(loose));
                TextView header = a.findViewById(R.id.groupTitleText);
                assertEquals("插画", header.getText().toString());
            });
        }
    }

    @Test public void renameAndDissolveCannotAffectOtherShelf() {
        long novel = seed("txt", "同名");
        long comic = seed("remote-manga", "同名");
        long epub = seed("epub-comic", "同名");
        pin("同名");
        ShelfFolders.load(db, db.bookDao().getAll());
        String comicKey = ShelfFolders.key("同名", true);
        FolderMetaEntity pin = db.folderMetaDao().getByName(comicKey);
        assertNotEquals("original", pin.syncId);
        assertEquals(123L, pin.pinnedAt);
        ShelfFolders.move(db, "同名", "改名后", true, 1001L);
        assertEquals("同名", db.bookDao().getById(novel).category);
        assertEquals("改名后", db.bookDao().getById(comic).category);
        assertEquals("改名后", db.bookDao().getById(epub).category);
        assertEquals(123L, db.folderMetaDao().getByName("同名").pinnedAt);
        assertEquals(pin.syncId, db.folderMetaDao().getByName(ShelfFolders.key("改名后", true)).syncId);
        ShelfFolders.move(db, "同名", "改名后", false, 1002L);
        assertEquals(pin.syncId, ShelfFolders.move(db, "改名后", "未分类", true, 1003L));
        assertEquals("未分类", db.bookDao().getById(comic).category);
        assertEquals("未分类", db.bookDao().getById(epub).category);
        assertEquals("改名后", db.bookDao().getById(novel).category);
        assertEquals("original", db.folderMetaDao().getByName("改名后").syncId);
    }

    @Test public void trackingRequiresEnabledSeriesAndUnmutedBook() {
        ComicSources sources = new ComicSources(app);
        SharedPreferences prefs = ChapterCatalog.prefs(app);
        prefs.edit().remove("mute.7").apply();
        sources.enable(ComicSources.DEX, true);
        assertTrue(sources.tracking(ComicSources.DEX, 7));
        assertFalse(sources.tracking(ArchiveSource.ID, 7));
        assertFalse(sources.tracking(ComicSources.PIX, 7));
        prefs.edit().putBoolean("mute.7", true).apply();
        assertFalse(sources.tracking(ComicSources.DEX, 7));
        prefs.edit().remove("mute.7").apply();
        sources.enable(ComicSources.DEX, false);
        assertFalse(sources.tracking(ComicSources.DEX, 7));
        sources.enable(ComicSources.DEX, true);
    }

    @Test public void clearProgressAlsoClearsComicReadMarkersOnly() {
        long id = seed("remote-manga", "漫画");
        SharedPreferences prefs = ChapterCatalog.prefs(app);
        db.bookDao().updateReadingProgress(id, 1, 0, 5, 0, 999L);
        prefs.edit().putLong("readAt." + id, 999L).putInt("read." + id + ".1", 5)
                .putBoolean("mute." + id, true).putString("queue." + id + ".1", "已下载").apply();
        MainActivity.clearReadingProgress(db, prefs);
        BookEntity book = db.bookDao().getById(id);
        assertEquals(0, book.currentChapterIndex);
        assertEquals(0, book.currentPageIndex);
        assertTrue(book.syncUpdatedAt > 999L);
        assertFalse(prefs.contains("readAt." + id));
        assertFalse(prefs.contains("read." + id + ".1"));
        assertTrue(prefs.getBoolean("mute." + id, false));
        assertEquals("已下载", prefs.getString("queue." + id + ".1", ""));
        prefs.edit().remove("mute." + id).remove("queue." + id + ".1").apply();
    }
}
