package com.wjnocal.novelreader;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.Layout;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.ReaderSettingsEntity;
import com.wjnocal.novelreader.ui.ReaderActivity;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.util.Collections;
import java.util.UUID;

/** The offsets alone can be continuous even when a TextView places real lines under the footer. */
public class ReaderReflowTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private AppDatabase db;
    private ReaderSettingsEntity previous;
    private BookEntity book;
    private File chapterFile;
    private SharedPreferences prefs;
    private boolean deferred, opened;
    private SharedPreferences tabletDisplay;
    private int originalWidth;
    private String source;

    @Before public void fixture() throws Exception {
        Assume.assumeTrue(context.getPackageName().endsWith(".davqa.guidecheck.preview"));
        ReadingWindowTest.foreground();
        tabletDisplay = context.getSharedPreferences("tablet_display", 0);
        originalWidth = tabletDisplay.getInt("novel_width", -1);
        tabletDisplay.edit().remove("novel_width").apply();
        prefs = context.getSharedPreferences("onboarding", 0);
        opened = OnboardingManager.hasOpenedReader(context);
        deferred = prefs.getBoolean("deferredReader", false);
        prefs.edit().putBoolean("deferredReader", false).apply();
        db = AppDatabase.getInstance(context);
        previous = db.readerSettingsDao().get();
        db.readerSettingsDao().save(new ReaderSettingsEntity());
        book = new BookEntity();
        book.syncId = UUID.randomUUID().toString();
        book.title = "清晨的码头";
        book.fileType = "txt";
        book.totalChapters = 1;
        book.id = db.bookDao().insert(book);
        ChapterEntity chapter = new ChapterEntity();
        chapter.title = "第一章 清晨的码头";
        chapter.bookId = book.id;
        chapterFile = File.createTempFile("reflow", ".txt", context.getCacheDir());
        chapter.contentPath = chapterFile.getPath();
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= 135; i++) {
            text.append('〔').append(i).append("〕孩子们跑过白色的栈桥，拿着纸折的小船，猜哪一只会先到对岸。")
                    .append("远处传来三声汽笛。有人向我们挥手，也有人从口袋里取出一张很久以前画的航海图。")
                    .append(i % 3 == 0 ? "海面上只留下了一道水纹。🌊" : "还没到涨潮的时候。").append('\n');
        }
        source = chapter.title + "\n\n" + text.toString().trim();
        try (FileWriter out = new FileWriter(chapterFile)) { out.write(text.toString()); }
        db.chapterDao().insertAll(Collections.singletonList(chapter));
    }

    @After public void cleanup() {
        if (tabletDisplay != null) {
            if (originalWidth == -1) tabletDisplay.edit().remove("novel_width").apply();
            else tabletDisplay.edit().putInt("novel_width", originalWidth).apply();
        }
        if (db == null) return;
        if (book != null) db.bookDao().delete(book);
        if (chapterFile != null) chapterFile.delete();
        db.readerSettingsDao().save(previous == null ? new ReaderSettingsEntity() : previous);
        prefs.edit().putBoolean("readerOpened", opened).putBoolean("deferredReader", deferred).apply();
    }

    private ActivityScenario<ReaderActivity> launch() {
        return ActivityScenario.launch(ReaderActivity.createIntent(context, book.id));
    }

    private String page(ActivityScenario<ReaderActivity> screen, String before, boolean checkLines) {
        String[] result = {null};
        for (int tries = 0; tries < 120; tries++) {
            screen.onActivity(a -> {
                TextView content = a.findViewById(R.id.chapterContent);
                Layout layout = content.getLayout();
                String text = content.getText().toString();
                if (layout == null || content.isLayoutRequested() || text.isEmpty() || text.equals(before)) return;
                result[0] = text;
                if (!checkLines) return;
                int[] origin = new int[2], foot = new int[2];
                content.getLocationInWindow(origin);
                int limit = Integer.MAX_VALUE;
                for (int id : new int[]{R.id.readerPosition, R.id.readerTime, R.id.readerBattery}) {
                    View v = a.findViewById(id);
                    v.getLocationInWindow(foot);
                    limit = Math.min(limit, foot[1]);
                }
                for (int i = 0; i < layout.getLineCount(); i++) {
                    String line = text.substring(layout.getLineStart(i), layout.getLineEnd(i));
                    if (line.trim().isEmpty()) continue;
                    int y = origin[1] + content.getTotalPaddingTop() + layout.getLineBaseline(i)
                            + content.getPaint().getFontMetricsInt().descent;
                    assertTrue("Line " + i + " ends at " + y + ", footer starts at " + limit, y <= limit);
                }
            });
            if (result[0] != null) return result[0];
            SystemClock.sleep(50);
        }
        throw new AssertionError("Reader did not present the requested page");
    }

    private static void turn(ActivityScenario<ReaderActivity> screen) {
        screen.onActivity(a -> a.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, null));
    }

    private void useCurl() {
        ReaderSettingsEntity settings = new ReaderSettingsEntity();
        settings.pageTurnMode = 1;
        db.readerSettingsDao().save(settings);
        tabletDisplay.edit().putInt("novel_width", 3).apply();
    }

    private long downTime;

    private void touch(ActivityScenario<ReaderActivity> screen, int action, float x, float y) {
        screen.onActivity(a -> {
            View surface = a.findViewById(R.id.readerScrollView);
            long now = SystemClock.uptimeMillis();
            if (action == MotionEvent.ACTION_DOWN) downTime = now;
            MotionEvent e = MotionEvent.obtain(downTime, now, action, x * surface.getWidth(),
                    y * surface.getHeight(), 0);
            try { surface.dispatchTouchEvent(e); }
            finally { e.recycle(); }
        });
    }

    private void awaitCurl(ActivityScenario<ReaderActivity> screen, boolean visible) {
        for (int i = 0; i < 120; i++) {
            boolean[] ready = {false};
            screen.onActivity(a -> {
                View curl = a.findViewById(R.id.pageCurl);
                View copy = a.findViewById(R.id.pageTransitionView);
                ready[0] = visible ? curl.isShown() && copy.isShown() && !copy.isLayoutRequested()
                        : !curl.isShown() && !copy.isShown();
            });
            if (ready[0]) return;
            SystemClock.sleep(25);
        }
        fail("Unexpected page curl visibility: " + visible);
    }

    private void awaitPosition(int chapter, int offset) {
        for (int i = 0; i < 100; i++) {
            BookEntity saved = db.bookDao().getById(book.id);
            if (saved.currentChapterIndex == chapter && saved.currentPageStartOffset == offset) return;
            SystemClock.sleep(20);
        }
        fail("Reading position was not saved at " + chapter + "/" + offset);
    }

    @Test public void curlFollowsDragAndCommitsOnlyOnRelease() {
        useCurl();
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String first = page(screen, null, false);
            touch(screen, MotionEvent.ACTION_DOWN, .92f, .9f);
            touch(screen, MotionEvent.ACTION_MOVE, .35f, .75f);
            if (Ink.motionEnabled(context)) awaitCurl(screen, true);
            assertEquals(first, page(screen, null, false));
            awaitPosition(0, 0);
            touch(screen, MotionEvent.ACTION_CANCEL, .35f, .75f);
            awaitCurl(screen, false);
            assertEquals(first, page(screen, null, false));
            touch(screen, MotionEvent.ACTION_DOWN, .9f, .2f);
            touch(screen, MotionEvent.ACTION_MOVE, .4f, .3f);
            touch(screen, MotionEvent.ACTION_UP, .88f, .2f);
            awaitCurl(screen, false);
            assertEquals(first, page(screen, null, false));
            touch(screen, MotionEvent.ACTION_DOWN, .92f, .5f);
            touch(screen, MotionEvent.ACTION_MOVE, .42f, .5f);
            touch(screen, MotionEvent.ACTION_UP, .23f, .5f);
            awaitCurl(screen, false);
            String next = page(screen, first, false);
            assertTrue(source.startsWith(next, first.length()));
            awaitPosition(0, first.length());
            touch(screen, MotionEvent.ACTION_DOWN, .1f, .12f);
            touch(screen, MotionEvent.ACTION_MOVE, .65f, .2f);
            touch(screen, MotionEvent.ACTION_UP, .82f, .25f);
            awaitCurl(screen, false);
            assertEquals(first, page(screen, next, false));
            awaitPosition(0, 0);
        }
    }

    @Test public void slideStillUsesTranslationAndResetsAfterCancellation() {
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String first = page(screen, null, false);
            touch(screen, MotionEvent.ACTION_DOWN, .88f, .5f);
            touch(screen, MotionEvent.ACTION_MOVE, .45f, .5f);
            screen.onActivity(a -> {
                assertFalse(a.findViewById(R.id.pageCurl).isShown());
                assertTrue(a.findViewById(R.id.chapterContent).getTranslationX() < 0);
                assertTrue(a.findViewById(R.id.pageTransitionView).getTranslationX() > 0);
            });
            touch(screen, MotionEvent.ACTION_CANCEL, .45f, .5f);
            awaitCurl(screen, false);
            assertEquals(first, page(screen, null, false));
            touch(screen, MotionEvent.ACTION_DOWN, .88f, .5f);
            touch(screen, MotionEvent.ACTION_MOVE, .25f, .5f);
            touch(screen, MotionEvent.ACTION_UP, .25f, .5f);
            awaitCurl(screen, false);
            assertTrue(source.startsWith(page(screen, first, false), first.length()));
            awaitPosition(0, first.length());
        }
    }

    @Test public void repeatedKeysAndTapsDoNotLoseOrDuplicateTurns() {
        useCurl();
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String first = page(screen, null, false);
            screen.onActivity(a -> {
                a.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, null);
                a.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, null);
            });
            String third = page(screen, first, false);
            assertTrue(source.indexOf(third) > first.length());
            for (int i = 0; i < 2; i++) {
                touch(screen, MotionEvent.ACTION_DOWN, .1f, .85f);
                touch(screen, MotionEvent.ACTION_UP, .1f, .85f);
            }
            awaitCurl(screen, false);
            assertEquals(first, page(screen, null, false));
            awaitPosition(0, 0);
        }
    }

    @Test public void curlCanPreviewAndCancelNeighborWithoutChangingChapter() throws Exception {
        useCurl();
        // A single short page in each chapter exercises both chapter boundaries.
        try (FileWriter out = new FileWriter(chapterFile)) { out.write("潮水正在退去。"); }
        ChapterEntity neighbor = new ChapterEntity();
        neighbor.title = "第二章 白色栈桥";
        neighbor.bookId = book.id;
        neighbor.chapterIndex = 1;
        neighbor.contentPath = chapterFile.getPath();
        db.chapterDao().insertAll(Collections.singletonList(neighbor));
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String first = page(screen, null, false);
            touch(screen, MotionEvent.ACTION_DOWN, .9f, .9f);
            touch(screen, MotionEvent.ACTION_MOVE, .27f, .7f);
            if (Ink.motionEnabled(context)) {
                awaitCurl(screen, true);
                screen.onActivity(a -> assertTrue(((TextView) a.findViewById(R.id.pageTransitionView))
                        .getText().toString().startsWith(neighbor.title)));
            }
            awaitPosition(0, 0);
            touch(screen, MotionEvent.ACTION_CANCEL, .27f, .7f);
            awaitCurl(screen, false);
            assertEquals(first, page(screen, null, false));
            touch(screen, MotionEvent.ACTION_DOWN, .9f, .15f);
            touch(screen, MotionEvent.ACTION_MOVE, .4f, .2f);
            touch(screen, MotionEvent.ACTION_UP, .38f, .22f);
            String next = page(screen, first, false);
            assertTrue(next.startsWith(neighbor.title));
            awaitPosition(1, 0);
            touch(screen, MotionEvent.ACTION_DOWN, .08f, .8f);
            touch(screen, MotionEvent.ACTION_MOVE, .62f, .75f);
            touch(screen, MotionEvent.ACTION_UP, .78f, .7f);
            assertEquals(first, page(screen, next, false));
            awaitPosition(0, 0);
        }
    }

    private void verifyPages() {
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String previousPage = null;
            int offset = 0;
            for (int i = 0; i < 4; i++) {
                if (i > 0) turn(screen);
                previousPage = page(screen, previousPage, true);
                assertTrue("Discontinuous source at " + offset, source.startsWith(previousPage, offset));
                offset += previousPage.length();
                SystemClock.sleep(420);
            }
        }
    }

    @Test public void largeIndicatorsLeaveRoomForThePageNumber() {
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            page(screen, null, true);
            screen.onActivity(a -> {
                if (!TabletLayout.enabled(a)) return;
                TextView time = a.findViewById(R.id.readerTime);
                TextView battery = a.findViewById(R.id.readerBattery);
                time.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ink.dp(a, 26));
                battery.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ink.dp(a, 26));
                battery.setText("100%");
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screen.onActivity(a -> {
                TextView position = a.findViewById(R.id.readerPosition);
                if (!TabletLayout.enabled(a)) {
                    assertEquals(android.text.TextUtils.TruncateAt.END, position.getEllipsize());
                    return;
                }
                View time = a.findViewById(R.id.readerTime);
                View battery = a.findViewById(R.id.readerBattery);
                assertEquals(android.text.TextUtils.TruncateAt.MIDDLE, position.getEllipsize());
                int gap = Ink.dp(a, 8);
                assertTrue(position.getWidth() > 0);
                assertTrue(Math.min(time.getRight(), battery.getRight()) + gap <= position.getLeft());
                assertTrue(position.getRight() + gap <= Math.max(time.getLeft(), battery.getLeft()));
            });
        }
    }

    @Test public void everyLineFitsBeforeFooter() {
        verifyPages();
    }

    @Test public void largeTypeAndParagraphGapsFit() {
        ReaderSettingsEntity settings = new ReaderSettingsEntity();
        settings.textSizeSp = 25;
        settings.pageMarginDp = 32;
        settings.paragraphSpacingDp = 10;
        settings.pageTurnMode = 1;
        db.readerSettingsDao().save(settings);
        verifyPages();
    }

    @Test public void returningFromScrollKeepsTheCharacterInsideTheLine() {
        int offset = 2070;
        db.bookDao().updateReadingProgress(book.id, 0, 0, 0, offset, System.currentTimeMillis());
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            page(screen, null, true);
            screen.onActivity(a -> a.findViewById(R.id.readerScrollView).performClick());
            SystemClock.sleep(350);
            screen.onActivity(a -> a.findViewById(R.id.settingsButton).performClick());
            SystemClock.sleep(350);
            screen.onActivity(a -> {
                View spread = a.findViewById(R.id.widthDouble);
                if (TabletLayout.enabled(a)) {
                    assertNotNull(spread);
                    spread.performClick();
                } else assertNull(spread);
            });
            SystemClock.sleep(300);
            String first = page(screen, null, false);
            int start = source.indexOf(first);
            assertTrue(start >= 0 && start <= offset && start + first.length() > offset);
            screen.onActivity(a -> a.findViewById(R.id.scrollModeButton).performClick());
            assertEquals(source, page(screen, first, false));
            SystemClock.sleep(300);
            screen.onActivity(a -> a.findViewById(R.id.pagedModeButton).performClick());
            assertEquals(first, page(screen, source, false));
        }
        SystemClock.sleep(350);
        assertEquals(offset, db.bookDao().getById(book.id).currentPageStartOffset);
    }

    @Test public void automaticRepaginationDoesNotOverwriteReadingPosition() throws Exception {
        int offset = 2070;
        db.bookDao().updateReadingProgress(book.id, 0, 0, 0, offset, System.currentTimeMillis());
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String first = page(screen, null, false);
            assertTrue(source.indexOf(first) <= offset && source.indexOf(first) + first.length() > offset);
            screen.recreate();
            assertEquals(first, page(screen, null, false));
            SystemClock.sleep(320);
            assertEquals(offset, db.bookDao().getById(book.id).currentPageStartOffset);
        }
        ReadingWindowTest.foreground();
        try (ActivityScenario<ReaderActivity> screen = launch()) {
            String first = page(screen, null, true);
            turn(screen);
            String next = page(screen, first, true);
            SystemClock.sleep(450);
            int nextOffset = source.indexOf(first) + first.length();
            assertTrue(source.startsWith(next, nextOffset));
            assertEquals(nextOffset, db.bookDao().getById(book.id).currentPageStartOffset);
        }
    }
}
