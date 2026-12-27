package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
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
        new ComicGuideProgress(app).complete(ComicGuideProgress.Track.COMICS, false);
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
