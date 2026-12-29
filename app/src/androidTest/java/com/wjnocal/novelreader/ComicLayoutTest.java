package com.wjnocal.novelreader;

import android.content.Context;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookDao;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.ui.BooksAdapter;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static org.hamcrest.Matchers.allOf;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

/** Layout checks run in the same isolated installation as the guide scenarios. */
@RunWith(AndroidJUnit4.class)
public class ComicLayoutTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Before public void setup() throws Exception {
        Assume.assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        OnboardingManager.save(app,null,false);
        new ComicGuideProgress(app).complete(ComicGuideProgress.Track.COMICS,false);
        app.getSharedPreferences("reader_stats",0).edit().putBoolean("comicShelf",true)
                .putInt("comicColumns",3).putInt("bookshelfDisplayMode",1).apply();
        ReadingWindowTest.foreground();
    }

    private void choose(String label) {
        SystemClock.sleep(350);
        onView(withText(label)).perform(click());
    }

    @Test public void shelfLayoutIndependentAndPersistent(){
        try(ActivityScenario<MainActivity> main=ActivityScenario.launch(MainActivity.class)){
            SystemClock.sleep(600);
            for(int span:new int[]{2,4,3}){
                onView(withContentDescription("漫画更多操作")).perform(click());
                choose("书架设置");
                choose(new String[]{"","","两列","三列","四列"}[span]);
                SystemClock.sleep(330);
                main.onActivity(a->{
                    RecyclerView list=a.findViewById(R.id.bookRecyclerView);
                    assertEquals(span,((GridLayoutManager)list.getLayoutManager()).getSpanCount());
                    if(list.getChildCount()>0) {
                        View cover=list.getChildAt(0).findViewById(R.id.bookCover);
                        if(cover!=null)assertEquals(.75f,cover.getWidth()/(float)cover.getHeight(),.04f);
                    }
                });
            }
            choose("小说");
            main.onActivity(a->{
                RecyclerView list=a.findViewById(R.id.bookRecyclerView);
                assertFalse(list.getLayoutManager() instanceof GridLayoutManager);
            });
            choose("漫画");
            main.recreate();
            onView(withContentDescription("添加漫画")).perform(click());
            SystemClock.sleep(310);
            onView(withText("导入 CBZ / ZIP")).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()));
            pressBack();
        }
    }

    private BookEntity comic(BookDao dao, long time) {
        BookEntity book = new BookEntity();
        book.syncId = UUID.randomUUID().toString();
        book.title = "布局测试 " + time;
        book.fileType = "epub-comic";
        book.storageDirPath = app.getCacheDir().getAbsolutePath();
        book.createdAt = book.updatedAt = time;
        book.id = dao.insert(book);
        return book;
    }

    private void awaitRow(ActivityScenario<MainActivity> screen, long id) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        boolean[] ready = {false};
        do {
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                BooksAdapter adapter = (BooksAdapter) list.getAdapter();
                int position = adapter.findPositionById(id);
                ready[0] = position >= 0 && list.findViewHolderForAdapterPosition(position) != null;
            });
            if (ready[0]) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Comic row missing after recreation");
    }

    @Test public void selectionSurvivesRecreationByIdAndExcludesDeletedComics() {
        BookDao dao = AppDatabase.getInstance(app).bookDao();
        long now = System.currentTimeMillis();
        BookEntity first = comic(dao, now);
        BookEntity second = comic(dao, now + 1);
        BookEntity other = comic(dao, now + 2);
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            awaitRow(screen, first.id);
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                BooksAdapter adapter = (BooksAdapter) list.getAdapter();
                list.findViewHolderForAdapterPosition(adapter.findPositionById(first.id)).itemView.performLongClick();
                list.findViewHolderForAdapterPosition(adapter.findPositionById(second.id)).itemView.performClick();
                assertEquals(2, adapter.getSelectedCount());
            });
            first.updatedAt = now + 5;
            dao.update(first);
            screen.recreate();
            awaitRow(screen, other.id);
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                BooksAdapter adapter = (BooksAdapter) list.getAdapter();
                assertTrue(a.findViewById(R.id.selectionBar).isShown());
                long[] ids = adapter.selectedIds();
                Arrays.sort(ids);
                assertArrayEquals(new long[]{first.id, second.id}, ids);
            });
            dao.delete(first);
            screen.recreate();
            awaitRow(screen, other.id);
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.bookRecyclerView);
                BooksAdapter adapter = (BooksAdapter) list.getAdapter();
                assertArrayEquals(new long[]{second.id}, adapter.selectedIds());
                a.findViewById(R.id.cancelSelectionButton).performClick();
                assertFalse(adapter.isSelectionMode());
            });
        } finally {
            dao.delete(first);
            dao.delete(second);
            dao.delete(other);
        }
    }

    @Test public void sourcePagesAndOrder(){
        ComicSources sources=new ComicSources(app);
        List<String> original=sources.sources(false);
        try(ActivityScenario<MainActivity> screen=ActivityScenario.launch(MainActivity.class)){
            SystemClock.sleep(600);
            onView(withContentDescription("漫画更多操作")).perform(click());
            choose("漫画源管理");
            choose("编辑");
            boolean[] split = {false};
            onView(isRoot()).check((view, error) -> {
                if (error != null) throw error;
                split[0] = view.findViewById(R.id.comicSourceNavigation) != null;
            });
            onView(allOf(withText("Bangumi"), isDescendantOfA(withId(R.id.comicSourceOrder))))
                    .perform(scrollTo(),click());
            assertEquals("bangumi",sources.sources(false).get(0));
            if (split[0]) {
                onView(allOf(withText("MangaDex"), isDescendantOfA(withId(R.id.comicSourceNavigation))))
                        .perform(scrollTo(), click());
            } else {
                pressBack();
                onView(withText("MangaDex")).perform(scrollTo(), click());
            }
            onView(withText("测试连接")).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()));
            if (split[0]) {
                onView(allOf(withText("Komga"), isDescendantOfA(withId(R.id.comicSourceNavigation))))
                        .perform(scrollTo(), click());
            } else {
                pressBack();
                // User-defined sources may push the personal library below the fold.
                onView(withText("Komga")).perform(scrollTo(), click());
            }
            onView(withText("服务器与账号")).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()));
            if (!split[0]) pressBack();
            pressBack();
            SystemClock.sleep(400);
            screen.onActivity(a->assertTrue(a.findViewById(R.id.bookshelfPage).isShown()));
        } finally {sources.order(original);}
    }

    @Test public void largeTypeRowsWrapInBothThemes(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            try {
                for(int theme:new int[]{Configuration.UI_MODE_NIGHT_NO,Configuration.UI_MODE_NIGHT_YES}){
                    Configuration config=new Configuration(app.getResources().getConfiguration());
                    config.fontScale=1.6f;
                    config.uiMode=(config.uiMode&~Configuration.UI_MODE_NIGHT_MASK)|theme;
                    Context c=app.createConfigurationContext(config);
                    Ink.configure(c);
                    LinearLayout group=Ink.column(c);
                    LinearLayout line=ComicUi.option(group,19,"漫画阅读器教程","连接 Komga 并收藏有下载权限的作品",()->{});
                    line.measure(View.MeasureSpec.makeMeasureSpec(Ink.dp(c,288),View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
                    line.layout(0,0,line.getMeasuredWidth(),line.getMeasuredHeight());
                    TextView summary=line.findViewWithTag("optionSummary");
                    assertTrue(summary.getLineCount()>1);
                    assertTrue(summary.getHeight()>=summary.getLayout().getHeight());
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(Ink.TEXT,Ink.SURFACE)>4.5);
                }
            } finally {Ink.configure(app);}
        });
    }
}
