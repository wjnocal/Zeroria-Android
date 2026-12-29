package com.wjnocal.novelreader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.security.NetworkSecurityPolicy;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.wjnocal.novelreader.CloudLiveUiTest.Loopback;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.sync.CloudSync;
import com.wjnocal.novelreader.sync.SyncCancellationToken;
import com.wjnocal.novelreader.sync.SyncPreferences;
import com.wjnocal.novelreader.ui.BooksAdapter;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import okio.ByteString;

import static androidx.test.espresso.Espresso.closeSoftKeyboard;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isSelected;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

/** Entry routes use a disposable QA account, dynamically allocated book IDs and a loopback DAV. */
@RunWith(AndroidJUnit4.class)
public final class CloudEntryUiTest {
    private static final String QA = "com.wjnocal.novelreader.davqa.guidecheck.preview";
    private static final String TABLET = "演练平板";
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final List<SharedPreferences.Editor> restore = new ArrayList<>();
    private final List<BookEntity> fixtures = new ArrayList<>();
    private final List<File> temporary = new ArrayList<>();
    private Context app;
    private AppDatabase database;
    private Loopback dav;
    private String space;
    private boolean initialized;

    @Before public void isolate() throws Exception {
        app = instrumentation.getTargetContext();
        assumeTrue(QA.equals(app.getPackageName()));
        SharedPreferences account = prefs("webdav_sync");
        for (String key : new String[]{"url", "username", "password"}) assumeFalse(account.contains(key));
        assertTrue(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("127.0.0.1"));
        dav = new Loopback();
        ProxySelector proxy = ProxySelector.getDefault();
        if (proxy != null) {
            for (Proxy route : proxy.select(URI.create(dav.config.url))) assumeTrue(route.type() == Proxy.Type.DIRECT);
        }
        space = ByteString.encodeUtf8(dav.config.url + "\n" + dav.config.username).sha256().hex();
        assertFalse(new File(app.getCacheDir(), "dav2/" + space).exists());
        assertTrue(prefs(CloudSync.localStoreName(app, space)).getAll().isEmpty());
        remember(account, "url", "username", "password", "enabled", "status", "lastSync");
        remember(prefs("reader_stats"), "comicShelf", "bookshelfSortMode", "lastAppUpdateCheck");
        remember(prefs("novel_rule_updates"), "check");
        remember(prefs("onboarding"), "cloudShelfV2", "tutorialVersion", "tutorialStep", "deferredReader",
                "comicIntroduction", "comicInline", "comicReturning", "comicGuideRoute",
                "comicGuide.version", "comicGuide.skipped", "comicGuide.step", "comicNewsViewed");
        initialized = true;
        prefs("novel_rule_updates").edit().putBoolean("check", false).apply();
        prefs("reader_stats").edit().putBoolean("comicShelf", false).putInt("bookshelfSortMode", 0)
                .putLong("lastAppUpdateCheck", System.currentTimeMillis()).apply();
        prefs("onboarding").edit().putBoolean("cloudShelfV2", true).apply();
        OnboardingManager.save(app, null, false);
        new ComicGuideProgress(app).complete(ComicGuideProgress.Track.COMICS, false);
        database = AppDatabase.getInstance(app);
        ReadingWindowTest.foreground();
    }

    private SharedPreferences prefs(String key) {
        return app.getSharedPreferences(key, Context.MODE_PRIVATE);
    }

    private void remember(SharedPreferences prefs, String... keys) {
        Map<String, ?> old = prefs.getAll();
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : keys) {
            Object value = old.get(key);
            if (value == null) editor.remove(key);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else fail("Unsupported fixture preference");
        }
        restore.add(editor);
    }

    @After public void cleanup() throws Exception {
        try {
            if (!initialized) return;
            // Restore the connection first so a resumed shelf cannot schedule another DAV request.
            boolean saved = true;
            for (SharedPreferences.Editor editor : restore) saved &= editor.commit();
            instrumentation.runOnMainSync(() -> {
                for (Stage stage : Arrays.asList(Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)) {
                    for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(stage))) {
                        if (activity instanceof SyncActivity || activity instanceof CloudShelfActivity) activity.finish();
                    }
                }
            });
            instrumentation.waitForIdleSync();
            for (BookEntity book : fixtures) {
                BookEntity current = database.bookDao().getById(book.id);
                if (current != null && current.syncId.equals(book.syncId)) database.bookDao().delete(current);
            }
            app.deleteSharedPreferences(CloudSync.localStoreName(app, space));
            File cache = new File(app.getCacheDir(), "dav2/" + space);
            File[] entries = cache.listFiles();
            if (entries != null) {
                for (File file : entries) {
                    if (file.isFile() && (file.getName().endsWith(".verified") || file.getName().endsWith(".tmp"))) {
                        assertTrue(file.delete());
                    }
                }
                assertTrue(cache.delete());
            }
            Collections.reverse(temporary);
            for (File file : temporary) if (file.exists()) assertTrue(file.delete());
            assertTrue(saved);
            for (String key : new String[]{"url", "username", "password"}) assertFalse(prefs("webdav_sync").contains(key));
            assertNull(dav.failure);
        } finally {
            if (dav != null) dav.close();
        }
    }

    private BookEntity fixture(String name) throws Exception {
        BookEntity book = new BookEntity();
        book.title = name;
        book.syncId = UUID.randomUUID().toString();
        book.author = "回环测试";
        book.fileType = "txt";
        book.totalChapters = 2;
        book.currentChapterIndex = 1;
        book.pinnedAt = book.updatedAt = book.syncUpdatedAt = book.createdAt = System.currentTimeMillis();
        File dir = new File(app.getFilesDir(), "books/dav-entry-" + book.syncId);
        assertTrue(dir.mkdirs());
        temporary.add(dir);
        book.storageDirPath = dir.getPath();
        File file = new File(dir, "fixture.txt");
        temporary.add(file);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write("仅用于本机演练。".getBytes(StandardCharsets.UTF_8));
        }
        book.originalFilePath = file.getPath();
        book.id = database.bookDao().insert(book);
        fixtures.add(book);
        List<ChapterEntity> chapters = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            ChapterEntity chapter = new ChapterEntity();
            chapter.bookId = book.id;
            chapter.chapterIndex = i;
            chapter.title = "测试 " + (i + 1);
            chapter.contentPath = file.getPath();
            chapters.add(chapter);
        }
        database.chapterDao().insertAll(chapters);
        return book;
    }

    private static boolean contains(View view, String label) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view;
            for (int i = 0; i < parent.getChildCount(); i++) {
                if (contains(parent.getChildAt(i), label)) return true;
            }
        }
        return false;
    }

    private <T extends Activity> T await(Class<T> type, String label, Predicate<T> predicate) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        Activity[] match = {null};
        do {
            if (dav.failure != null) throw new AssertionError("Loopback server failed", dav.failure);
            instrumentation.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    if (type.isInstance(activity) && !activity.isFinishing() && predicate.test(type.cast(activity))) {
                        match[0] = activity;
                        break;
                    }
                }
            });
            if (match[0] != null) return type.cast(match[0]);
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Missing " + label + " in " + type.getSimpleName());
    }

    private <T extends Activity> T await(Class<T> type, String label) {
        return await(type, label, a -> contains(a.findViewById(android.R.id.content), label));
    }

    // The system animates the sheet window independently of RecyclerView and Espresso.
    // Wait for the window and any preceding scroll to settle before sending a real tap.
    private static final androidx.test.espresso.ViewAction SETTLE = new androidx.test.espresso.ViewAction() {
        @Override public org.hamcrest.Matcher<View> getConstraints() { return isDisplayed(); }
        @Override public String getDescription() { return "wait for window animation"; }
        @Override public void perform(androidx.test.espresso.UiController ui, View view) {
            ui.loopMainThreadForAtLeast(450);
            ui.loopMainThreadUntilIdle();
        }
    };

    private static void menu(String label) {
        onView(withText(label)).inRoot(isDialog()).perform(scrollTo(), SETTLE, click());
    }

    private void configure() {
        await(SyncActivity.class, "保存连接");
        onView(withHint("https://example.com/dav/")).perform(scrollTo(), replaceText(dav.config.url));
        onView(withHint("用户名")).perform(scrollTo(), replaceText(dav.config.username));
        onView(withHint("密码")).perform(scrollTo(), replaceText(dav.config.password));
        closeSoftKeyboard();
        onView(withText("保存连接")).perform(scrollTo(), SETTLE, click());
    }

    @Test public void newConnectionCannotStartFullSyncWithoutConfirmation() {
        try (ActivityScenario<SyncActivity> ignored = ActivityScenario.launch(SyncActivity.class)) {
            onView(withText("浏览书架")).check(matches(not(isDisplayed())));
            onView(withText("断开 WebDAV")).check(matches(not(isDisplayed())));
            onView(withText("保存连接")).perform(scrollTo(), SETTLE, click());
            assertFalse(SyncPreferences.isEnabled(app));
            configure();
            await(SyncActivity.class, "选择同步方式");
            assertEquals(1, dav.probes.get());
            assertTrue(CloudSync.choosing(app));
            assertFalse(CloudSync.enabled(app));
            onView(withText("使用旧版全量同步")).perform(scrollTo(), SETTLE, click());
            onView(withText("使用旧版全量同步？")).inRoot(isDialog()).check(matches(isDisplayed()));
            menu("取消");
            assertTrue(CloudSync.choosing(app));
            onView(withText("连接设置")).perform(scrollTo(), SETTLE, click());
            onView(withText("断开 WebDAV")).perform(scrollTo()).check(matches(isDisplayed()));
            assertTrue(dav.events.isEmpty());
            assertEquals(0, dav.listings.get());
        }
    }

    private static View tile(MainActivity main, BookEntity book) {
        RecyclerView list = main.findViewById(R.id.bookRecyclerView);
        BooksAdapter adapter = (BooksAdapter) list.getAdapter();
        int position = adapter.findPositionById(book.id);
        if (position == RecyclerView.NO_POSITION) return null;
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        return holder == null ? null : holder.itemView;
    }

    private void pickFromHome(BookEntity first, BookEntity second) {
        MainActivity main = await(MainActivity.class, "test books", screen -> tile(screen, first) != null
                && (second == null || tile(screen, second) != null) && !OnboardingCoachMark.visible(screen));
        instrumentation.runOnMainSync(() -> assertTrue(tile(main, first).performLongClick()));
        if (second != null) {
            menu("多选");
            await(MainActivity.class, "已选择 1 本 ⋯");
            instrumentation.runOnMainSync(() -> assertTrue(tile(main, second).performClick()));
            onView(withId(R.id.selectedCountText)).perform(SETTLE, click());
        }
        menu("上传到云端");
        CloudShelfActivity shelf = await(CloudShelfActivity.class, "preselection", screen -> true);
        long[] ids = shelf.getIntent().getLongArrayExtra("localIds");
        assertNotNull(ids);
        ids = ids.clone();
        long[] expected = second == null ? new long[]{first.id} : new long[]{first.id, second.id};
        Arrays.sort(expected);
        Arrays.sort(ids);
        assertArrayEquals(expected, ids);
    }

    private void enable() throws Exception {
        await(CloudShelfActivity.class, "启用后即可按书同步");
        assertTrue(CloudSync.choosing(app));
        assertTrue(dav.events.isEmpty());
        onView(withText("启用")).perform(SETTLE, click());
        menu("启用新版");
        await(CloudShelfActivity.class, "同步");
        assertTrue(CloudSync.enabled(app));
        assertEquals(1, dav.count("device"));
    }

    private void openCloudFromShelf(String status) {
        await(MainActivity.class, "shelf menu", a -> !OnboardingCoachMark.visible(a));
        onView(withId(R.id.moreButton)).perform(SETTLE, click());
        onView(withText("云端书架")).inRoot(isDialog()).perform(SETTLE, click());
        CloudShelfActivity shelf = await(CloudShelfActivity.class, status);
        assertFalse(shelf.getIntent().hasExtra("localIds"));
        onView(withText("云端")).check(matches(isSelected()));
    }

    @Test public void novelShelfShortcutReturnsFromSetupWithoutEnablingSync() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            openCloudFromShelf("请先配置 WebDAV");
            onView(withText("设置 WebDAV")).perform(scrollTo(), SETTLE, click());
            configure();
            await(CloudShelfActivity.class, "启用后即可按书同步");
            assertTrue(CloudSync.choosing(app));
            assertTrue(dav.events.isEmpty());
            pressBack();
            await(MainActivity.class, "小说");
            onView(withText("小说")).check(matches(isSelected()));
        }
    }

    @Test public void comicShelfShortcutOpensCloudAndReturnsToComics() throws Exception {
        prefs("reader_stats").edit().putBoolean("comicShelf", true).apply();
        CloudSync.connect(app, dav.config);
        run("enable", new JSONObject());
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            openCloudFromShelf("云端还没有书");
            pressBack();
            await(MainActivity.class, "漫画");
            onView(withText("漫画")).check(matches(isSelected()));
            assertEquals(0, dav.count("book"));
        }
    }

    @Test public void singleBookKeepsSelectionAfterFirstAccountSetup() throws Exception {
        BookEntity book = fixture("单书上传演练");
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            pickFromHome(book, null);
            await(CloudShelfActivity.class, "请先配置 WebDAV");
            onView(withText("启用")).perform(SETTLE, click());
            configure();
            enable();
            await(CloudShelfActivity.class, "上传 (1)");
            onView(withText("上传 (1)")).perform(SETTLE, click());
            onView(withText(book.title)).inRoot(isDialog()).check(matches(isDisplayed()));
            pressBack();
            assertEquals(0, dav.count("book"));
        }
    }

    @Test public void batchFromHomeSurvivesEnableAndActivityRecreation() throws Exception {
        BookEntity first = fixture("批量上传甲"), second = fixture("批量上传乙");
        CloudSync.connect(app, dav.config);
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            pickFromHome(first, second);
            enable();
            CloudShelfActivity previous = await(CloudShelfActivity.class, "上传 (2)");
            instrumentation.runOnMainSync(previous::recreate);
            await(CloudShelfActivity.class, "restored selection", next -> next != previous
                    && contains(next.findViewById(android.R.id.content), "上传 (2)"));
            onView(withText("上传 (2)")).perform(SETTLE, click());
            onView(withText("已选 2 本")).inRoot(isDialog()).check(matches(isDisplayed()));
            pressBack();
            assertEquals(0, dav.count("book"));
        }
    }

    private void event(String kind, String target, int sequence, JSONObject data) throws Exception {
        String id = UUID.randomUUID().toString();
        JSONObject event = new JSONObject().put("schema", 2).put("device", "qa-tablet")
                .put("id", id).put("target", target).put("kind", kind)
                .put("seq", sequence).put("time", System.currentTimeMillis()).put("data", data);
        dav.events.put(dav.directory + id + ".json", event.toString().getBytes(StandardCharsets.UTF_8));
    }

    private JSONObject run(String action, JSONObject args) throws Exception {
        return CloudSync.run(app, action, args, new SyncCancellationToken());
    }

    private static boolean findHistory(View view, String revision) {
        if (view instanceof RecyclerView && ((RecyclerView) view).getAdapter() instanceof CloudShelfView) {
            RecyclerView list = (RecyclerView) view;
            List<CloudShelfView.Entry> entries = ((CloudShelfView) list.getAdapter()).getCurrentList();
            for (int position = 0; position < entries.size(); position++) {
                if (revision.equals(entries.get(position).title)) {
                    list.scrollToPosition(position);
                    return true;
                }
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view;
            for (int i = 0; i < parent.getChildCount(); i++) {
                if (findHistory(parent.getChildAt(i), revision)) return true;
            }
        }
        return false;
    }

    private String prepareProgress(BookEntity book, JSONObject remoteProgress) throws Exception {
        event("device", "qa-tablet", 1, new JSONObject().put("name", TABLET));
        JSONObject content = new JSONObject().put("syncId", book.syncId).put("title", book.title)
                .put("fileType", "txt").put("totalChapters", 2)
                .put("contentHash", ByteString.of(dav.archive).sha256().hex());
        event("book", book.syncId, 2, new JSONObject().put("title", book.title).put("author", book.author)
                .put("fileType", "txt").put("content", content)
                .put("progress", remoteProgress));
        CloudSync.connect(app, dav.config);
        String me = run("enable", new JSONObject()).getString("me");
        // This fixture is intentionally position-only. Neither device may replace the local book files.
        JSONObject options = new JSONObject().put("content", false).put("category", false)
                .put("bookmarks", false).put("notes", false).put("finished", false).put("auto", false);
        run("device", new JSONObject().put("device", me).put("options", options));
        return me;
    }

    @Test public void sameChapterConflictShowsBothPositionsFromEachShelf() throws Exception {
        BookEntity book = fixture("同章进度演练");
        database.bookDao().updateReadingProgress(book.id, 1, 20, 1, 2, System.currentTimeMillis());
        String me = prepareProgress(book, new JSONObject().put("currentChapterIndex", 1)
                .put("currentPageIndex", 3).put("currentPageStartOffset", 7).put("scrollY", 120));
        run("select", new JSONObject().put("device", me).put("ids", new JSONArray().put(book.syncId))
                .put("mode", "sync"));
        try (ActivityScenario<CloudShelfActivity> ignored = ActivityScenario.launch(CloudShelfActivity.class)) {
            await(CloudShelfActivity.class, "多选");
            for (String shelf : new String[]{"云端", "本机"}) {
                onView(withText(shelf)).perform(SETTLE, click());
                await(CloudShelfActivity.class, "请选择阅读进度");
                onView(withText(book.title)).perform(SETTLE, click());
                menu("解决阅读进度冲突");
                onView(withText("第 2 章 · 第 2 页\n章内偏移 2\n滚动位置 20 px"))
                        .inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
                onView(withText("第 2 章 · 第 4 页\n章内偏移 7\n滚动位置 120 px"))
                        .inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
                pressBack();
            }
            assertEquals(1, database.bookDao().getById(book.id).currentPageIndex);
        }
    }

    @Test public void assignTabletResolveConflictingPositionAndInspectHistory() throws Exception {
        BookEntity book = fixture("进度冲突演练");
        prepareProgress(book, new JSONObject().put("currentChapterIndex", 0).put("currentPageIndex", 0));
        try (ActivityScenario<CloudShelfActivity> ignored = ActivityScenario.launch(CloudShelfActivity.class)) {
            await(CloudShelfActivity.class, "多选");
            onView(withText("设备")).perform(SETTLE, click());
            await(CloudShelfActivity.class, TABLET);
            onView(withText(TABLET)).perform(SETTLE, click());
            menu("分配书单");
            await(CloudShelfActivity.class, "未分配  ·  第 1 章");
            onView(withText(book.title)).perform(SETTLE, click());
            menu("加入这台设备");
            await(CloudShelfActivity.class, "已分配  ·  第 1 章");
            JSONObject select = dav.event("select");
            assertEquals("qa-tablet", select.getString("target"));
            assertEquals(book.syncId, select.getJSONObject("data").getJSONArray("ids").getString(0));
            pressBack();
            onView(withText("云端")).perform(SETTLE, click());
            await(CloudShelfActivity.class, "本机副本  ·  第 1 章");
            onView(withText(book.title)).perform(SETTLE, click());
            menu("在本机持续同步");
            await(CloudShelfActivity.class, "请选择阅读进度");
            assertEquals(1, database.bookDao().getById(book.id).currentChapterIndex);
            onView(withText(book.title)).perform(SETTLE, click());
            menu("解决阅读进度冲突");
            onView(withText("第 2 章")).inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("第 1 章")).inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
            menu("保留云端进度");
            await(CloudShelfActivity.class, "持续同步  ·  第 1 章");
            assertEquals(0, database.bookDao().getById(book.id).currentChapterIndex);
            onView(withText("记录")).perform(SETTLE, click());
            String revision = TABLET + " · 上传书籍 · " + book.title;
            await(CloudShelfActivity.class, revision, a -> findHistory(a.findViewById(android.R.id.content), revision));
            await(CloudShelfActivity.class, revision);
            onView(withText(revision)).perform(SETTLE, click());
            onView(withText("恢复历史版本？")).inRoot(isDialog()).check(matches(isDisplayed()));
            menu("返回");
            assertEquals(0, dav.count("revert"));
        }
    }
}
