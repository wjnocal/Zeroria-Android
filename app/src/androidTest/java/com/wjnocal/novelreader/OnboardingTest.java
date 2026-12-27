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

    @Before public void prepare() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        guide.edit().clear().apply();
        app.getSharedPreferences("comic_sources",0).edit().clear().apply();
        app.getSharedPreferences("reader_stats",0).edit().remove("comicShelf").apply();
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
        // Wait for the cross-activity transition before dispatching a physical touch.
        SystemClock.sleep(350);
        onView(allOf(withText(text), isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                .perform(click());
    }

    private void slide(String name,boolean highlight) {
        long until=SystemClock.uptimeMillis()+5000;
        while(true) {
            try {
                onView(allOf(withText(name),isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                        .check((title,error)->{
                            if(error!=null)throw error;
                            View mark=title;
                            while(!(mark instanceof OnboardingCoachMark))mark=(View)mark.getParent();
                            if(highlight){
                                OnboardingCoachMark overlay=(OnboardingCoachMark)mark;
                                Rect card=new Rect(),target=new Rect();
                                assertTrue(overlay.getChildAt(0).getGlobalVisibleRect(card));
                                assertNotNull(name,overlay.highlightedView());
                                assertTrue(name,overlay.highlightedView().getGlobalVisibleRect(target));
                                assertFalse(name,Rect.intersects(card,target));
                            }
                        });
                return;
            } catch(androidx.test.espresso.NoMatchingViewException loading) {
                if(SystemClock.uptimeMillis()>=until)throw loading;
                SystemClock.sleep(60);
            }
        }
    }

    @Test public void upgradeSkipAndReplay() {
        guide.edit().putBoolean("welcomeDone", true).putBoolean("readerDone", true)
                .putBoolean("onlineVisited", true).putBoolean("checklistDismissed", true).apply();
        // The bottom navigation reuses MainActivity via an explicit, actionless intent.
        Intent start = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(start)) {
            slide("Zeroria 支持漫画了",false);
            press("了解新功能");
            slide("你的漫画书架",true);
            press("下一步");
            screen.recreate();
            slide("添加喜欢的漫画",true);
            press("上一步");
            slide("你的漫画书架",true);
            press("跳过");
            assertNull(OnboardingManager.current(app));
            assertNull(OnboardingManager.deferredReader(app));
            screen.recreate();
            screen.onActivity(a -> assertFalse(OnboardingCoachMark.visible(a)));
            onView(allOf(withText("我的"), isDisplayed())).perform(click());
            onView(withText("通用设置")).perform(click());
            onView(withText("帮助与教程")).perform(click());
            SystemClock.sleep(300);
            onView(withText("重新查看完整新手教程")).perform(click());
            check(Step.NAV);
            assertTrue(OnboardingManager.hasVisitedOnlineSearch(app));
            assertTrue(OnboardingManager.isChecklistDismissed(app));
            press("跳过");
        }
    }

    @Test public void blankShelfDefersReaderUntilFirstBook() throws Exception {
        AppDatabase db = AppDatabase.getInstance(app);
        // The package guard above limits fixtures to the dedicated preview install.
        db.clearAllTables();
        new ComicGuideProgress(app).complete(ComicGuideProgress.Track.COMICS,false);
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
                if(step==Step.ACCOUNT){
                    for(String title:new String[]{"你的漫画书架","添加喜欢的漫画","发现更多漫画","选择漫画来源","收藏与追更","离线阅读","探索 Pixiv","试读和收藏","阅读和画质"}){
                        slide(title,true);
                        press("下一步");
                    }
                }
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

    @Test public void returningReaderOnlySeesChanges() {
        OnboardingManager.save(app,null,false);
        new ComicGuideProgress(app).initialize(true,true);
        try(ActivityScenario<MainActivity> screen=ActivityScenario.launch(MainActivity.class)){
            slide("Pixiv 原生阅读升级",false);
            press("了解新功能");
            slide("探索 Pixiv",true);
            press("下一步");
            slide("试读和收藏",true);
            press("下一步");
            slide("阅读和画质",true);
            press("完成");
            screen.recreate();
            screen.onActivity(a->assertFalse(OnboardingCoachMark.visible(a)));
            assertFalse(new ComicGuideProgress(app).readerPending());
        }
    }

    @Test public void standaloneComicReaderUsesRealControls() throws Exception {
        java.io.File zip=java.io.File.createTempFile("guide",".cbz",app.getCacheDir());
        try(java.util.zip.ZipOutputStream out=new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip))){
            out.putNextEntry(new java.util.zip.ZipEntry("1.png"));
            android.graphics.Bitmap.createBitmap(200,300,android.graphics.Bitmap.Config.ARGB_8888)
                    .compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
        }
        long id=new com.wjnocal.novelreader.online.ArchiveSource(app).add(android.net.Uri.fromFile(zip),false);
        Intent i=com.wjnocal.novelreader.online.MangaReaderActivity.createIntent(app,id,0)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try(ActivityScenario<com.wjnocal.novelreader.online.MangaReaderActivity> screen=ActivityScenario.launch(i)){
            slide("轻触画面中间",true);
            press("下一步");
            screen.recreate();
            for(String text:new String[]{"翻页与定位","选择阅读模式","调整阅读体验","打开漫画目录"}){
                slide(text,true);
                press(text.equals("打开漫画目录")?"完成":"下一步");
            }
            assertFalse(new ComicGuideProgress(app).readerPending());
            screen.recreate();
            SystemClock.sleep(400);
            screen.onActivity(a->assertFalse(OnboardingCoachMark.visible(a)));
        }
    }

    private void openHelp(String name) {
        onView(allOf(withText("我的"),isDescendantOfA(withId(R.id.bottomNavBar)),isDisplayed())).perform(click());
        SystemClock.sleep(260);
        onView(withText("通用设置")).perform(click());
        SystemClock.sleep(260);
        onView(withText("帮助与教程")).perform(click());
        SystemClock.sleep(310);
        onView(withText(name)).perform(click());
    }

    @Test public void tutorialMenuDoesNotRequireABookOrAccount(){
        OnboardingManager.save(app,Step.MENU,true);
        ComicGuideProgress state=new ComicGuideProgress(app);
        state.initialize(false,false);
        state.skipNews();
        // The bottom navigation delivers an actionless single-top intent to this same activity.
        Intent start=new Intent(app,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try(ActivityScenario<MainActivity> screen=ActivityScenario.launch(start)){
            openHelp("漫画功能教程");
            slide("你的漫画书架",true);
            press("下一步");
            slide("添加喜欢的漫画",true);
            press("跳过");
            openHelp("漫画阅读器教程");
            for(String title:new String[]{"轻触画面中间","翻页与定位","选择阅读模式","调整阅读体验","打开漫画目录"}){
                slide(title,true);
                press(title.equals("打开漫画目录")?"完成":"下一步");
            }
            openHelp("查看本次更新内容");
            slide("Zeroria 支持漫画了",false);
            press("跳过");
            screen.recreate();
            screen.onActivity(a->assertFalse(OnboardingCoachMark.visible(a)));
            assertTrue(state.readerPending());
            assertEquals(Step.MENU,OnboardingManager.deferredReader(app));
            assertFalse(app.getSharedPreferences("reader_stats",0).contains("comicShelf"));
            assertTrue(app.getSharedPreferences("comic_sources",0).getAll().isEmpty());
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
