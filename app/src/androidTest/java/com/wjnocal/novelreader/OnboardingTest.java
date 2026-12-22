package com.wjnocal.novelreader;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.OnboardingManager.Step;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.online.OnlineDownloadService;
import com.wjnocal.novelreader.ui.ReaderActivity;

import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.runners.MethodSorters;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Run against a disposable .preview application ID only. */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING) // Exercise the empty shelf before importing a classic.
public class OnboardingTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final SharedPreferences guide = app.getSharedPreferences("onboarding", 0);

    @Before public void prepare() {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        guide.edit().clear().apply();
    }

    private void check(Step step) {
        // A page transition or async book load can span several frames.
        long until = SystemClock.uptimeMillis() + 5000;
        while (true) {
            try {
                onView(allOf(withText(step.title), isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                        .check((title, missing) -> {
                            if (missing != null) throw missing;
                            View parent = title;
                            while (!(parent instanceof OnboardingCoachMark)) parent = (View) parent.getParent();
                            OnboardingCoachMark mark = (OnboardingCoachMark) parent;
                            assertTrue(mark.isShown());
                            if (step.welcome()) return;
                            Rect card = new Rect();
                            assertTrue(mark.getChildAt(0).getGlobalVisibleRect(card));
                            Rect target = new Rect();
                            assertTrue(step.name(), mark.highlightedView().getGlobalVisibleRect(target));
                            assertFalse(step.name(), Rect.intersects(card, target));
                        });
                return;
            } catch (androidx.test.espresso.NoMatchingViewException loading) {
                if (SystemClock.uptimeMillis() >= until) throw loading;
                SystemClock.sleep(60);
            }
        }
    }

    private void press(String text) {
        onView(allOf(withText(text), isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                .perform(click());
    }

    @Test public void upgradeSkipAndReplay() {
        guide.edit().putBoolean("welcomeDone", true).putBoolean("readerDone", true)
                .putBoolean("onlineVisited", true).putBoolean("checklistDismissed", true).apply();
        // The bottom navigation reuses MainActivity via an explicit, actionless intent.
        Intent start = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(start)) {
            check(Step.NAV);
            press("下一步");
            screen.recreate();
            check(Step.BOOKS);
            press("跳过");
            assertNull(OnboardingManager.current(app));
            assertNull(OnboardingManager.deferredReader(app));
            screen.recreate();
            screen.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
            onView(allOf(withText("我的"), isDisplayed())).perform(click());
            onView(withText("通用设置")).perform(click());
            onView(withText("重新查看新手教程")).perform(click());
            check(Step.NAV);
            assertTrue(OnboardingManager.hasVisitedOnlineSearch(app));
            assertTrue(OnboardingManager.isChecklistDismissed(app));
            press("跳过");
        }
    }

    @Test public void blankShelfDefersReaderUntilFirstBook() throws Exception {
        AppDatabase db = AppDatabase.getInstance(app);
        assumeTrue(db.bookDao().getAll().isEmpty());
        OnboardingManager.save(app, Step.CACHE, false);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            check(Step.CACHE);
            press("下一步");
            check(Step.EMPTY);
            press("完成");
            assertNull(OnboardingManager.current(app));
            assertEquals(Step.MENU, OnboardingManager.deferredReader(app));
            screen.recreate();
            screen.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
        }
        long id = ShelfArt.importClassic(app, db, 1);
        Intent read = ReaderActivity.createIntent(app, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (ActivityScenario<ReaderActivity> reader = ActivityScenario.launch(read)) {
            for (Step step : Step.values()) {
                if (!step.reader()) continue;
                check(step);
                assertEquals(step, OnboardingManager.deferredReader(app));
                press(step == Step.SETTINGS ? "完成" : "下一步");
            }
            reader.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
            assertTrue(OnboardingManager.hasOpenedReader(app));
            assertNull(OnboardingManager.deferredReader(app));
            assertNull(OnboardingManager.current(app));
        }
    }

    @Test public void completeTourLeavesBookAndPreferencesUntouched() throws Exception {
        AppDatabase db = AppDatabase.getInstance(app);
        long id = ShelfArt.importClassic(app, db, 0);
        BookEntity before = db.bookDao().getById(id);
        SharedPreferences discovery = app.getSharedPreferences("discovery", 0);
        discovery.edit().putString("format", "epub").apply();
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            for (Step step : Step.values()) {
                if (step == Step.EMPTY) break;
                check(step);
                assertEquals(step, OnboardingManager.current(app));
                press(step == Step.SETTINGS ? "完成" : "下一步");
            }
            screen.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
            assertNull(OnboardingManager.current(app));
            screen.recreate();
            screen.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
            assertFalse(OnboardingManager.hasVisitedOnlineSearch(app));
            assertFalse(OnboardingManager.hasOpenedReader(app));
            assertFalse(OnlineDownloadService.isRunning());
            assertEquals("epub", discovery.getString("format", ""));
            assertEquals(before.updatedAt, db.bookDao().getById(id).updatedAt);
        }
    }

    @Test public void resumeNestedStepThenSkip() {
        OnboardingManager.save(app, Step.FORMAT, false);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            check(Step.FORMAT);
            press("跳过");
            screen.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
            assertNull(OnboardingManager.current(app));
            assertNull(OnboardingManager.deferredReader(app));
        }
    }
}
