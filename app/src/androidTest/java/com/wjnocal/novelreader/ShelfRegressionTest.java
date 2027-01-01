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
        app.getSharedPreferences("shelf_view", 0).edit().clear().apply();
        ShelfReading.clear(app);
        OnboardingManager.save(app, null, false);
        ComicGuideProgress guide = new ComicGuideProgress(app);
        guide.initializeIfNeeded(app, true);
        guide.complete(ComicGuideProgress.Track.COMICS, false);
        app.getSharedPreferences("reader_stats", 0).edit().putBoolean("comicShelf", true)
                .putInt("bookshelfSortMode", 0)
                .remove("tabletNovelColumns").remove("novelColumns").remove("novelJacketStyle")
                .putBoolean("novelHero", true).putBoolean("comicHero", false).putInt("comicColumns", 3)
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
                int range = ((com.google.android.material.appbar.AppBarLayout)
                        a.findViewById(R.id.novelHeader)).getTotalScrollRange();
                assertTrue("Title must also compact", range > height);
                assertEquals(before + range, visibleHeight(list));
                assertTrue(visibleHeight(a.findViewById(R.id.moreButton)) >= Ink.dp(a, 48));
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

    @Test public void refreshAndSwitchingShelvesPreserveCollapse() throws Exception {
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
                assertEquals(0, visibleHeight(card));
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                assertTrue(list.canScrollVertically(-1));
                ((ViewGroup) a.findViewById(R.id.bottomNavBar)).getChildAt(0).performClick();
            });
        }
    }

    private static void tap(String label) {
        androidx.test.espresso.Espresso.onView(org.hamcrest.Matchers.allOf(
                androidx.test.espresso.matcher.ViewMatchers.isDisplayed(),
                androidx.test.espresso.matcher.ViewMatchers.withText(label)))
                .perform(androidx.test.espresso.action.ViewActions.click());
    }

    private static int[] location(MainActivity a) {
        RecyclerView list = a.findViewById(R.id.bookRecyclerView);
        androidx.recyclerview.widget.LinearLayoutManager lm =
                (androidx.recyclerview.widget.LinearLayoutManager) list.getLayoutManager();
        int first = lm.findFirstVisibleItemPosition();
        return new int[]{first, lm.getDecoratedTop(lm.findViewByPosition(first)),
                a.findViewById(R.id.novelHeader).getTop()};
    }

    @Test public void foldedControlsAcceptTouchesAndRememberBothShelves() throws Exception {
        db.runInTransaction(() -> {
            for (int i = 0; i < 64; i++) seed("epub-comic", "未分类");
        });
        seedScrollingNovels(BooksAdapter.DISPLAY_GRID);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            int[][] positions = new int[2][];
            for (int i = 0; i < 2; i++) {
                awaitScrollingShelf(screen);
                int shelf = i;
                screen.onActivity(a -> {
                    RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                    list.nestedScrollBy(0, (shelf + 2) * list.getHeight() + 37);
                    assertTrue(list.canScrollVertically(-1));
                    positions[shelf] = location(a);
                });
                // Use injected touch events: a clipped and invisible card must not steal this tap.
                tap(i == 0 ? "漫画" : "小说");
            }
            for (int i = 0; i < 2; i++) {
                awaitScrollingShelf(screen);
                int shelf = i;
                screen.onActivity(a -> {
                    assertEquals(shelf == 1, a.findViewById(R.id.bookshelfPage)
                            .findViewWithTag("comicGuideTab").isSelected());
                    assertArrayEquals(positions[shelf], location(a));
                });
                tap(i == 0 ? "漫画" : "书架");
            }
            long deadline = SystemClock.uptimeMillis() + 4200;
            boolean[] top = {false};
            while (!top[0] && SystemClock.uptimeMillis() < deadline) {
                screen.onActivity(a -> top[0] = !a.findViewById(R.id.bookRecyclerView).canScrollVertically(-1)
                        && a.findViewById(R.id.novelHeader).getTop() == 0);
                SystemClock.sleep(50);
            }
            assertTrue("Re-selecting the shelf should return to the top", top[0]);
        }
    }

    @Test public void editingMetadataCannotPromoteAnUnreadBook() {
        BookEntity a = db.bookDao().getById(seed("txt", "未分类"));
        BookEntity b = db.bookDao().getById(seed("txt", "未分类"));
        BookEntity c = db.bookDao().getById(seed("txt", "未分类"));
        ShelfReading.read(app, a, 1000);
        ShelfReading.read(app, b, 1200);
        a.novelChapterFraction = .6f;
        ShelfReading.read(app, a, 1300);
        c.category = "归档";
        c.updatedAt++;
        db.bookDao().update(c);
        java.util.List<BookEntity> rows = ShelfReading.load(app, db.bookDao().getAll(), db.chapterDao());
        assertEquals(2, rows.size());
        assertEquals(a.id, rows.get(0).id);
        assertEquals(b.id, rows.get(1).id);
        assertEquals(20, rows.get(0).chapterProgressPercent());
        // A position arriving from another device must invalidate the local page fraction.
        a.currentPageStartOffset = 500;
        db.bookDao().update(a);
        rows = ShelfReading.load(app, db.bookDao().getAll(), db.chapterDao());
        assertEquals(0, rows.get(0).novelChapterFraction, 0.001f);
        ShelfReading.appended(app, a, 1);
        rows = ShelfReading.load(app, db.bookDao().getAll(), db.chapterDao());
        assertEquals(2, rows.get(0).appendedChapters);
        ShelfReading.read(app, a, 1400);
        rows = ShelfReading.load(app, db.bookDao().getAll(), db.chapterDao());
        assertEquals(0, rows.get(0).appendedChapters);
    }

    private static void novelSettings() {
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.moreButton))
                .perform(androidx.test.espresso.action.ViewActions.click());
        tap("书架设置");
    }

    @Test public void novelLayoutAndJacketOptionsDoNotModifyBookFiles() throws Exception {
        seedScrollingNovels(BooksAdapter.DISPLAY_GRID);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitScrollingShelf(screen);
            for (int count : new int[]{2, 4, 3, 1}) {
                novelSettings();
                tap(new String[]{"", "列表", "两列", "三列", "四列"}[count]);
                awaitScrollingShelf(screen);
                screen.onActivity(a -> {
                    RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                    RecyclerView.LayoutManager layout = list.getLayoutManager();
                    if (count == 1) assertFalse(layout instanceof androidx.recyclerview.widget.GridLayoutManager);
                    else {
                        assertEquals(count, ((androidx.recyclerview.widget.GridLayoutManager) layout).getSpanCount());
                        View cover = list.getChildAt(0).findViewById(R.id.bookCover);
                        assertTrue(cover.getWidth() > 0);
                        if (count != 3) assertEquals(.7, cover.getWidth() / (double) cover.getHeight(), .025);
                    }
                });
            }
            novelSettings();
            tap("默认封面");
            tap("古典");
            screen.recreate();
            awaitScrollingShelf(screen);
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                assertFalse(list.getLayoutManager() instanceof androidx.recyclerview.widget.GridLayoutManager);
                android.widget.ImageView image = list.getChildAt(0).findViewById(R.id.bookCoverImage);
                assertTrue(image.getDrawable() instanceof com.wjnocal.novelreader.ui.BookJacket);
            });
            for (BookEntity book : db.bookDao().getAll()) assertNull(book.coverPath);
        }
    }

    private static void awaitWindow(Class<? extends android.app.Activity> type,
                                    java.util.function.Predicate<android.app.Activity> ready) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        boolean[] found = {false};
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                for (android.app.Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
                        .getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                    // Android can already report RESUMED while still rejecting touches during a shared return.
                    if (android.os.Build.VERSION.SDK_INT >= 26 && a.isActivityTransitionRunning()) continue;
                    if (type.isInstance(a) && a.hasWindowFocus() && ready.test(a)) found[0] = true;
                }
            });
            if (found[0]) return;
            SystemClock.sleep(60);
        }
        fail("Window not ready: " + type.getSimpleName());
    }

    private static boolean settled(View row) {
        return row != null && row.isShown() && row.getAlpha() == 1f && row.getTranslationX() == 0
                && row.getTranslationY() == 0 && row.getScaleX() == 1 && row.getScaleY() == 1;
    }

    private static void awaitRows(int count) {
        awaitWindow(MainActivity.class, a -> {
            RecyclerView grid = a.findViewById(R.id.bookRecyclerView);
            if (!settled(grid) || grid.hasPendingAdapterUpdates() || grid.isAnimating()
                    || grid.getAdapter().getItemCount() != count || grid.getChildCount() == 0) return false;
            for (int i = 0; i < grid.getChildCount(); i++) {
                if (!settled(grid.getChildAt(i))) return false;
            }
            return !OnboardingCoachMark.visible((MainActivity) a);
        });
    }

    private java.io.File attachChapter(long id) throws java.io.IOException {
        java.io.File file = java.io.File.createTempFile("shelf-chapter", ".txt", app.getCacheDir());
        try (java.io.FileWriter out = new java.io.FileWriter(file)) {
            for (int i = 0; i < 80; i++) out.write("一只小船慢慢驶向对岸，码头的灯光亮了。\n");
        }
        com.wjnocal.novelreader.data.ChapterEntity chapter = new com.wjnocal.novelreader.data.ChapterEntity();
        chapter.bookId = id;
        chapter.title = "第一章 码头";
        chapter.contentPath = file.getAbsolutePath();
        db.chapterDao().insertAll(java.util.Collections.singletonList(chapter));
        return file;
    }

    private static void awaitChapter() {
        awaitWindow(com.wjnocal.novelreader.ui.ReaderActivity.class, a -> {
            TextView content = a.findViewById(R.id.chapterContent);
            View page = a.findViewById(android.R.id.content);
            return content != null && content.getText().toString().contains("小船")
                    && settled(page) && settled(content);
        });
    }

    @Test public void openChapterFromCoverAndResumeThenReturnWithoutLosingEitherTarget() throws Exception {
        assumeTrue(app.getResources().getConfiguration().screenHeightDp >= (TabletLayout.enabled(app) ? 700 : 560));
        ReadingWindowTest.foreground();
        app.getSharedPreferences("reader_stats", 0).edit().putBoolean("comicShelf", false)
                .putInt("bookshelfDisplayMode", BooksAdapter.DISPLAY_GRID).apply();
        app.getSharedPreferences("onboarding", 0).edit().putBoolean("deferredReader", false).apply();
        long id = seed("txt", "未分类");
        java.io.File file = attachChapter(id);
        try {
            try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
                awaitRows(1);
                boolean[] shifted = {false};
                screen.onActivity(a -> {
                    View shelf = a.findViewById(R.id.main);
                    int top = shelf.getPaddingTop(), bottom = shelf.getPaddingBottom();
                    shelf.getViewTreeObserver().addOnPreDrawListener(() -> {
                        shifted[0] |= top != shelf.getPaddingTop() || bottom != shelf.getPaddingBottom();
                        return true;
                    });
                });
                for (int i = 0; i < 2; i++) {
                    if (i == 0) {
                        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers
                                .withId(R.id.bookCover)).perform(androidx.test.espresso.action.ViewActions.click());
                    } else tap("接着读");
                    awaitChapter();
                    androidx.test.espresso.Espresso.pressBack();
                    awaitRows(1);
                    awaitWindow(MainActivity.class, a -> {
                        View cover = a.findViewById(R.id.bookCover);
                        ViewGroup hero = a.findViewById(R.id.novelResumeCard);
                        return settled(cover) && hero.getChildCount() > 0 && settled(hero.getChildAt(0));
                    });
                }
                screen.onActivity(a -> {
                    assertEquals(0, adapter(a).findPositionById(id));
                    assertFalse("System bars displaced the shelf during the reader transition", shifted[0]);
                });
            }
        } finally {
            file.delete();
        }
    }

    @Test public void recentListReturnsToTheSecondBookAtItsNewPosition() throws Exception {
        checkReadingReturn(BooksAdapter.DISPLAY_LIST, false, false);
    }

    @Test public void deepGridFollowsTheBookWithoutExpandingTheHeader() throws Exception {
        checkReadingReturn(BooksAdapter.DISPLAY_GRID, true, false);
    }

    @Test public void nameOrderKeepsTheScrolledRowEvenForIdenticalTitles() throws Exception {
        checkReadingReturn(BooksAdapter.DISPLAY_LIST, true, true);
    }

    private void checkReadingReturn(int mode, boolean deep, boolean byName) throws Exception {
        app.getSharedPreferences("reader_stats", 0).edit().putInt("bookshelfSortMode", byName ? 1 : 0).apply();
        app.getSharedPreferences("onboarding", 0).edit().putBoolean("deferredReader", false).apply();
        seedScrollingNovels(mode);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitRows(64);
            if (deep) {
                screen.onActivity(a -> {
                    RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                    list.nestedScrollBy(0, 3 * list.getHeight() + 31);
                });
                awaitRows(64);
            }
            int[][] before = new int[1][];
            int[] position = new int[1];
            View[] clicked = new View[1];
            int[] listLocation = new int[2];
            long[] id = new long[1];
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                before[0] = location(a);
                assertEquals(deep, before[0][0] > 0);
                list.getLocationInWindow(listLocation);
                androidx.recyclerview.widget.LinearLayoutManager lm =
                        (androidx.recyclerview.widget.LinearLayoutManager) list.getLayoutManager();
                int pos = lm.findFirstCompletelyVisibleItemPosition() + 1;
                position[0] = pos;
                id[0] = Long.parseLong(adapter(a).rowKey(pos).substring("book:".length()));
                clicked[0] = list.findViewHolderForAdapterPosition(pos).itemView;
            });
            java.io.File file = attachChapter(id[0]);
            try {
                androidx.test.espresso.Espresso.onView(org.hamcrest.Matchers.sameInstance(clicked[0]))
                        .perform(androidx.test.espresso.action.ViewActions.click());
                awaitChapter();
                androidx.test.espresso.Espresso.pressBack();
                int expected = byName ? position[0] : 0;
                awaitWindow(MainActivity.class, a -> adapter((MainActivity) a).findPositionById(id[0]) == expected);
                awaitRows(64);
                screen.onActivity(a -> {
                    RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                    int[] after = location(a);
                    if (byName) {
                        assertEquals(before[0][0], after[0]);
                        assertEquals(before[0][1], after[1]);
                    } else assertEquals(0, after[0]);
                    if (deep) {
                        // The hidden hero can change height when its byline switches from author to chapter.
                        int[] current = new int[2];
                        list.getLocationInWindow(current);
                        assertArrayEquals(listLocation, current);
                        assertEquals(0, visibleHeight(a.findViewById(R.id.novelResumeCard)));
                    } else assertEquals(0, after[2]);
                    View row = list.findViewHolderForAdapterPosition(expected).itemView;
                    assertEquals(row.getHeight(), visibleHeight(row));
                    assertTrue(settled(row));
                    assertEquals(Ink.motionEnabled(a), list.getItemAnimator() != null);
                });
            } finally {
                file.delete();
            }
        }
    }

    @Test public void reopenAfterNewImportsRestoresTheBookRatherThanItsOldIndex() throws Exception {
        seedScrollingNovels(BooksAdapter.DISPLAY_LIST);
        int[][] saved = new int[1][];
        String[] key = new String[1];
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitRows(64);
            screen.onActivity(a -> {
                RecyclerView grid = a.findViewById(R.id.bookRecyclerView);
                grid.nestedScrollBy(0, 3 * grid.getHeight() + 53);
                saved[0] = location(a);
                assertTrue(saved[0][0] > 0);
                key[0] = adapter(a).rowKey(saved[0][0]);
            });
        }
        BookEntity first = db.bookDao().getById(seed("txt", "未分类"));
        first.pinnedAt = System.currentTimeMillis();
        db.bookDao().update(first);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitRows(65);
            screen.onActivity(a -> {
                int[] now = location(a);
                assertEquals(saved[0][0] + 1, now[0]);
                assertEquals(key[0], adapter(a).rowKey(now[0]));
                assertEquals(saved[0][1], now[1], 1);
                assertEquals(saved[0][2], now[2], 1);
            });
        }
    }

    @Test public void filtersDoNotChangeTheLibraryOrTheOriginalCategory() throws Exception {
        app.getSharedPreferences("reader_stats", 0).edit().putBoolean("comicShelf", false)
                .putInt("bookshelfDisplayMode", BooksAdapter.DISPLAY_GRID).apply();
        BookEntity old = db.bookDao().getById(seed("txt", "有更新"));
        old.createdAt -= java.util.concurrent.TimeUnit.DAYS.toMillis(90);
        db.bookDao().update(old);
        ShelfReading.read(app, old, System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(50));
        ShelfReading.appended(app, old, 2);
        long fresh = seed("txt", "未分类");
        ReadingWindowTest.foreground();
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitRows(2);
            for (String label : new String[]{"未读", "有更新", "最近添加", "长期未读", "全部"}) {
                boolean[] hidden = {true};
                screen.onActivity(a -> {
                    java.util.ArrayList<View> matches = new java.util.ArrayList<>();
                    a.findViewById(R.id.bookshelfPage).findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
                    for (View item : matches) {
                        if (item instanceof TextView && item.isShown() && item.isClickable()
                                && label.contentEquals(((TextView) item).getText())) {
                            hidden[0] = false;
                        }
                    }
                });
                if (hidden[0]) {
                    androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers
                            .withContentDescription("更多筛选")).perform(androidx.test.espresso.action.ViewActions.click());
                    tap(label);
                } else {
                    androidx.test.espresso.Espresso.onView(org.hamcrest.Matchers.allOf(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed(),
                            androidx.test.espresso.matcher.ViewMatchers.isClickable(),
                            androidx.test.espresso.matcher.ViewMatchers.withText(label)))
                            .perform(androidx.test.espresso.action.ViewActions.click());
                }
                awaitRows("全部".equals(label) ? 2 : 1);
                if (!"全部".equals(label)) screen.onActivity(a -> assertEquals("book:"
                        + ("未读".equals(label) || "最近添加".equals(label) ? fresh : old.id), adapter(a).rowKey(0)));
            }
            assertEquals(2, db.bookDao().getAll().size());
            assertEquals("有更新", db.bookDao().getById(old.id).category);
        }
    }

    @Test public void longShelfReturnsToTopAndRemovalLeavesNoRecycledTransforms() throws Exception {
        seedScrollingNovels(BooksAdapter.DISPLAY_LIST);
        java.util.List<BookEntity> rows = new java.util.ArrayList<>(db.bookDao().getAll());
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitRows(64);
            screen.onActivity(a -> {
                RecyclerView grid = a.findViewById(R.id.bookRecyclerView);
                ((androidx.recyclerview.widget.LinearLayoutManager) grid.getLayoutManager())
                        .scrollToPositionWithOffset(48, 0);
            });
            awaitWindow(MainActivity.class, a -> location((MainActivity) a)[0] > 40);
            tap("书架");
            awaitWindow(MainActivity.class, a -> !a.findViewById(R.id.bookRecyclerView).canScrollVertically(-1)
                    && a.findViewById(R.id.novelHeader).getTop() == 0);
            screen.onActivity(a -> {
                String first = adapter(a).rowKey(0);
                assertTrue(rows.removeIf(book -> first.equals("book:" + book.id)));
                adapter(a).submitBooks(rows);
            });
            awaitRows(63);
            screen.onActivity(a -> assertEquals("book:" + rows.get(0).id, adapter(a).rowKey(0)));
        }
    }

    @Test public void bottomNavigationAndFolderReturnKeepTheSelectedControl() throws Exception {
        try (ActivityScenario<MainActivity> screen = open("收藏", true)) {
            screen.onActivity(a -> tile(a, true).performClick());
            awaitRows(2);
            screen.onActivity(a -> a.findViewById(R.id.groupBackButton).performClick());
            awaitRows(2);
            tap("我的");
            awaitWindow(MainActivity.class, a -> ((ViewGroup) a.findViewById(R.id.bottomNavBar))
                    .getChildAt(4).isSelected());
            tap("书架");
            awaitRows(2);
            screen.onActivity(a -> {
                ViewGroup nav = a.findViewById(R.id.bottomNavBar);
                assertEquals(5, nav.getChildCount());
                assertTrue(nav.getChildAt(0).isSelected());
                assertTrue(adapter(a).isFolderPosition(0));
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
