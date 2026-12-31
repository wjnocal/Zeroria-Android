package com.wjnocal.novelreader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ActivityScenario;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.OnboardingManager.Step;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.online.ComicOffline;
import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.MangaReaderActivity;
import com.wjnocal.novelreader.online.MangaShelf;
import com.wjnocal.novelreader.online.OnlineDownloadService;
import com.wjnocal.novelreader.ui.ReaderActivity;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.runners.MethodSorters;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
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
        // The OEM foreground workaround starts its own MainActivity. Its asynchronous shelf query
        // must finish before we assign the next demo, or the outgoing window may open it first.
        OnboardingManager.save(app, null, false);
        ReadingWindowTest.foreground();
        long deadline = SystemClock.uptimeMillis() + 10000;
        boolean[] ready = {false};
        while (!ready[0] && SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    if (activity instanceof MainActivity && activity.hasWindowFocus()
                            && activity.findViewById(R.id.shelfScrollHost).getVisibility() == View.VISIBLE) ready[0] = true;
                }
            });
            if (!ready[0]) SystemClock.sleep(50);
        }
        assertTrue("Foreground shelf did not finish loading", ready[0]);
        guide.edit().clear().apply();
        app.getSharedPreferences("comic_sources",0).edit().clear().apply();
        app.getSharedPreferences("reader_stats",0).edit().remove("comicShelf").apply();
    }

    // A dismissed window can still be the Espresso root during transitions between demo activities.
    private void awaitGuide(String title) {
        long deadline=SystemClock.uptimeMillis()+15000;
        boolean[] ready={false};
        do {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                for(Activity activity:ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)){
                    if(activity.isFinishing() || !activity.hasWindowFocus())continue;
                    ViewGroup root=activity.findViewById(android.R.id.content);
                    View top=root.getChildAt(root.getChildCount()-1);
                    if(top instanceof OnboardingCoachMark && top.isShown() && top.getHeight()>0
                            && title.contentEquals(androidx.core.view.ViewCompat.getAccessibilityPaneTitle(top))){
                        ready[0]=true;
                        return;
                    }
                }
            });
            if(ready[0])return;
            SystemClock.sleep(60);
        }while(SystemClock.uptimeMillis()<deadline);
        fail("Missing guide in foreground: "+title);
    }

    private void check(Step step) {
        verifySlide(step.title,!step.welcome(),step);
        if(step==Step.EMPTY || step==Step.MENU)capture(step.name());
    }

    private void verifySlide(String name,boolean highlight,Step step) {
        awaitGuide(name);
        onView(allOf(withText(name),isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                .check((title,error)->{
                    if(error!=null)throw error;
                    View parent=title;
                    while(!(parent instanceof OnboardingCoachMark))parent=(View)parent.getParent();
                    OnboardingCoachMark mark=(OnboardingCoachMark)parent;
                    assertTrue(mark.isShown());
                    if(!highlight)return;
                    Rect card=new Rect(),target=new Rect();
                    assertTrue(mark.getChildAt(0).getGlobalVisibleRect(card));
                    View anchor=mark.highlightedView();
                    assertNotNull(name,anchor);
                    assertTrue(name,anchor.getGlobalVisibleRect(target));
                    assertFalse(name,Rect.intersects(card,target));
                    if(step==null){
                        checkTopic(name,anchor);
                        return;
                    }
                    switch(step) {
                        case MENU:
                            Rect page=new Rect();
                            assertTrue(mark.getRootView().findViewById(R.id.readerScrollView).getGlobalVisibleRect(page));
                            assertEquals(page.centerX(),target.centerX(),2);
                            assertEquals(page.centerY(),target.centerY(),2);
                            assertTrue(target.width()<page.width()/2);
                            break;
                        case CATALOG: assertEquals(R.id.catalogButton,anchor.getId());break;
                        case BOOKMARK: assertEquals(R.id.bookmarkButton,anchor.getId());break;
                        case SETTINGS: assertEquals(R.id.settingsButton,anchor.getId());break;
                        case EMPTY:
                        case IMPORT: assertEquals(R.id.homeImportButton,anchor.getId());break;
                        case SYNC: expectLabel(anchor,"WebDAV 同步");break;
                        default: break;
                    }
                });
    }

    private void capture(String page) {
        if(!InstrumentationRegistry.getArguments().containsKey("guideScreens"))return;
        SystemClock.sleep(430);
        android.graphics.Bitmap image=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        try(FileOutputStream out=new FileOutputStream(new File(app.getCacheDir(),"guide-"+page+".png"))){
            assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));
        }catch(java.io.IOException failed){throw new AssertionError(failed);}
        finally{image.recycle();}
    }

    private void press(String text) {
        // Wait for the cross-activity transition before dispatching a physical touch.
        SystemClock.sleep(350);
        onView(allOf(withText(text), isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                .perform(click());
    }

    private static void expectLabel(View target,String text) {
        boolean found=withText(text).matches(target)||hasDescendant(withText(text)).matches(target);
        assertTrue("Expected highlighted control "+text+" but got "+target,found);
    }

    private final Rect sourceRow=new Rect();

    private void checkTopic(String name,View target){
        switch(name){
            case "你的漫画书架": expectLabel(target,"漫画");break;
            case "添加喜欢的漫画": assertEquals(R.id.historyButton,target.getId());break;
            case "书架右上角的更多菜单": assertEquals(R.id.moreButton,target.getId());break;
            case "发现更多漫画":
            case "探索 Pixiv": assertEquals(R.id.searchButton,target.getId());break;
            case "按设备同步书籍": expectLabel(target,"云端书架");break;
            case "选择漫画来源":
                expectLabel(target,"漫画源管理");
                screenRect(target,sourceRow);
                break;
            case "更新与导入漫画源": expectLabel(target,"漫画源更新与导入");break;
            case "收藏与追更": expectLabel(target,"追更中心");break;
            case "试读和收藏": expectLabel(target,"收藏与浏览");break;
            case "离线阅读": expectLabel(target,"离线管理");break;
            case "调整阅读体验":
            case "阅读和画质": expectLabel(target,"设置");break;
            case "试读后继续阅读":
            case "打开漫画目录": expectLabel(target,"目录");break;
            case "选择阅读模式": expectLabel(target,"模式");break;
            default:break;
        }
    }

    private static void screenRect(View v,Rect bounds){
        int[] xy=new int[2];
        v.getLocationOnScreen(xy);
        bounds.set(xy[0],xy[1],xy[0]+v.getWidth(),xy[1]+v.getHeight());
    }

    private void slide(String name,boolean highlight) {
        verifySlide(name,highlight,null);
        capture(name);
    }

    @Test public void upgradeSkipAndReplay() {
        guide.edit().putBoolean("welcomeDone", true).putBoolean("readerDone", true)
                .putBoolean("onlineVisited", true).putBoolean("checklistDismissed", true).apply();
        // The bottom navigation reuses MainActivity via an explicit, actionless intent.
        Intent start = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(start)) {
            slide("云端书架与漫画源更新",false);
            press("了解新功能");
            slide("书架右上角的更多菜单",true);
            press("下一步");
            screen.recreate();
            slide("按设备同步书籍",true);
            press("上一步");
            slide("书架右上角的更多菜单",true);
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
        app.getSharedPreferences("reader_stats",0).edit().putBoolean("comicShelf",true).apply();
        new ComicGuideProgress(app).complete(ComicGuideProgress.Track.COMICS,false);
        OnboardingManager.save(app, Step.CACHE, false);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            check(Step.CACHE);
            press("下一步");
            check(Step.EMPTY);
            press("完成");
            assertNull(OnboardingManager.current(app));
            assertEquals(Step.MENU, OnboardingManager.deferredReader(app));
            assertTrue(app.getSharedPreferences("reader_stats",0).getBoolean("comicShelf",false));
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
                    for(String title:new String[]{"你的漫画书架","添加喜欢的漫画","发现更多漫画",
                            "书架右上角的更多菜单","按设备同步书籍","选择漫画来源","更新与导入漫画源",
                            "收藏与追更","离线阅读","探索 Pixiv","试读和收藏"}){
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
        guide.edit().putInt("comicIntroduction",2).putInt("comicGuide.version",2)
                .putInt("comicNewsViewed",2).putInt("comicReaderGuide.version",1).apply();
        app.getSharedPreferences("reader_stats",0).edit().putBoolean("comicShelf",true).apply();
        try(ActivityScenario<MainActivity> screen=ActivityScenario.launch(MainActivity.class)){
            slide("云端书架与漫画源更新",false);
            press("了解新功能");
            for(String name:new String[]{"书架右上角的更多菜单","按设备同步书籍","选择漫画来源"}){
                slide(name,true);
                press("下一步");
            }
            slide("更新与导入漫画源",true);
            press("上一步");
            slide("选择漫画来源",true);
            press("下一步");
            slide("更新与导入漫画源",true);
            press("完成");
            screen.recreate();
            screen.onActivity(a->assertFalse(OnboardingCoachMark.visible(a)));
            assertFalse(new ComicGuideProgress(app).readerPending());
            assertTrue(app.getSharedPreferences("comic_sources",0).getAll().isEmpty());
            onView(withId(R.id.moreButton)).perform(click());
            SystemClock.sleep(500);
            capture("实际菜单");
            onView(withText("漫画源管理")).inRoot(isDialog()).check((title,error)->{
                if(error!=null)throw error;
                Rect actual=new Rect();
                screenRect((View)title.getParent().getParent(),actual);
                assertEquals("width",actual.width(),sourceRow.width(),1);
                assertEquals("left",actual.left,sourceRow.left,1);
                assertEquals("top",actual.top,sourceRow.top,2);
            });
            androidx.test.espresso.Espresso.pressBack();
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

    @Test public void pixivTrialAndSavedWorkHaveDifferentResumeDestinations() throws Exception {
        ComicSource.Manga work=new ComicSource.Manga();
        work.source=ComicSources.PIX;
        work.id=Long.toString(System.currentTimeMillis());
        work.title="阅读引导示例";
        work.author="本地测试";
        work.note="第 1 页";
        work.pageCount=1;
        // One local legacy offline page keeps the real reader independent of external sites.
        String folder=okio.ByteString.encodeUtf8(work.source+"/"+work.id).sha256().hex();
        File dir=new File(app.getNoBackupFilesDir(),"offline-comics/"+folder);
        assertTrue(dir.mkdirs());
        File page=new File(dir,"p0"), index=new File(dir,"complete");
        AppDatabase db=AppDatabase.getInstance(app);
        long id=0;
        try{
            try(FileOutputStream out=new FileOutputStream(page);
                DataOutputStream marker=new DataOutputStream(new FileOutputStream(index))){
                android.graphics.Bitmap sample=android.graphics.Bitmap.createBitmap(200,300,android.graphics.Bitmap.Config.ARGB_8888);
                assertTrue(sample.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));
                sample.recycle();
                marker.writeInt(1);
            }
            assertTrue(ComicOffline.complete(app,work.source,work.id));
            assertNull(db.mangaRemoteBookDao().find(work.source,work.id));
            checkPixivReader(MangaReaderActivity.preview(app,work,0),"试读后继续阅读","最近浏览 · Pixiv");
            assertNull(db.mangaRemoteBookDao().find(work.source,work.id));
            ComicSource.Chapter chapter=new ComicSource.Chapter();
            chapter.id=work.id;
            chapter.title=work.note;
            chapter.pageCount=1;
            id=MangaShelf.save(app,work,Collections.singletonList(chapter));
            checkPixivReader(MangaReaderActivity.createIntent(app,id,0),"打开漫画目录","已收藏的作品");
        } finally {
            if(id>0)db.bookDao().delete(db.bookDao().getById(id));
            app.getSharedPreferences("pixiv_library",0).edit().remove("page."+work.id).apply();
            assertTrue(index.delete());
            assertTrue(page.delete());
            assertTrue(dir.delete());
        }
    }

    private void checkPixivReader(Intent intent,String last,String destination){
        guide.edit().remove("comicReaderGuide.version").putInt("comicReaderGuide.step",3).apply();
        try(ActivityScenario<MangaReaderActivity> ignored=ActivityScenario.launch(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))){
            slide("阅读和画质",true);
            press("下一步");
            slide(last,true);
            onView(allOf(withSubstring(destination),isDescendantOfA(isAssignableFrom(OnboardingCoachMark.class))))
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()));
            press("完成");
            assertFalse(new ComicGuideProgress(app).readerPending());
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
            for(String title:new String[]{"轻触画面中间","翻页与定位","选择阅读模式","阅读和画质","打开漫画目录"}){
                slide(title,true);
                press(title.equals("打开漫画目录")?"完成":"下一步");
            }
            openHelp("查看本次更新内容");
            slide("云端书架与漫画源更新",false);
            press("了解新功能");
            slide("书架右上角的更多菜单",true);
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
