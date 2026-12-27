package com.wjnocal.novelreader;

import android.content.Context;
import android.graphics.Paint;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.Layout;
import android.view.MotionEvent;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.ui.*;
import java.util.*;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReadingWindowTest {
    @Test public void pagesCoverEveryCharacterExactlyOnce() {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(47);
        String text = "第一章\n\n" + Collections.nCopies(100, "一行江水照人间。月色与江声，谁与共？🌊\n").toString() + "\n\n";
        for (int width : new int[]{640,1080,1260}) {
            List<PageInfo> pages = TextPaginator.paginate(text, p, width, 1360, 0, 1.55f);
            int next = 0;
            for (PageInfo page : pages) {
                assertEquals(next, page.start);
                assertFalse(text.substring(page.start,page.end).trim().isEmpty());
                assertFalse(Character.isLowSurrogate(text.charAt(page.start)));
                assertEquals(page.start, pages.get(TextPaginator.findPageByOffset(pages,page.start)).start);
                next = page.end;
            }
            assertEquals(text.length(), next);
        }
    }

    private static void waitFor(ActivityScenario<ReaderActivity> screen, java.util.function.Predicate<ReaderActivity> ready) {
        for (int n=0; n<70; n++) {
            final boolean[] ok = {false};
            screen.onActivity(a -> ok[0] = ready.test(a));
            if (ok[0]) return;
            SystemClock.sleep(80);
        }
        screen.onActivity(a -> {
            ScrollView sc=a.findViewById(R.id.readerScrollView);
            LinearLayout group=a.findViewById(R.id.readingStack);
            StringBuilder msg=new StringBuilder("Unsettled: y="+sc.getScrollY()+" stack="+group.getHeight());
            for(int i=0;i<group.getChildCount();i++){
                TextView t=(TextView)group.getChildAt(i);
                msg.append(" ").append(t.getId()).append(":").append(t.getText().toString().split("\\n")[0]).append("@").append(t.getTop());
            }
            android.util.Log.e("ReadingWindowTest",msg.toString());
        });
        fail("Reader did not settle at expected chapter or offset");
    }
    private static boolean chapter(ReaderActivity a, int number) {
        TextView view=a.findViewById(R.id.chapterContent);
        return view != null && view.getText().toString().startsWith("章节"+number) && view.getHeight()>0;
    }
    private static boolean windowReady(ReaderActivity a, int index) {
        LinearLayout stack=a.findViewById(R.id.readingStack);
        return chapter(a,index) && stack.getChildCount()>=5 && !stack.isLayoutRequested()
                && stack.getChildAt(0).getHeight()>0 && stack.getChildAt(stack.getChildCount()-1).getHeight()>0;
    }

    private static void step(ActivityScenario<ReaderActivity> screen, int direction, int target) {
        waitFor(screen,a->{
            LinearLayout group=a.findViewById(R.id.readingStack);
            int index=group.indexOfChild(a.findViewById(R.id.chapterContent));
            return group.getChildAt(index+direction)!=null && group.getChildAt(index+direction).getHeight()>0;
        });
        screen.onActivity(a->{
            LinearLayout group=a.findViewById(R.id.readingStack);
            int index=group.indexOfChild(a.findViewById(R.id.chapterContent));
            ScrollView scroll=a.findViewById(R.id.readerScrollView);
            int y=group.getChildAt(index+direction).getTop()+240;
            // Move in viewport-sized increments, like a series of swipes.
            while (Math.abs(scroll.getScrollY()-y)>scroll.getHeight()) {
                int current=scroll.getScrollY();
                scroll.scrollBy(0,Integer.signum(y-current)*scroll.getHeight()/2);
                if(current==scroll.getScrollY()) break;
            }
            scroll.scrollTo(0,y);
        });
        android.util.Log.i("ReadingWindowTest","Target "+target);
        waitFor(screen,a->chapter(a,target));
        SystemClock.sleep(640);
        waitFor(screen,a->chapter(a,target));
    }

    public static void foreground() throws Exception {
        android.app.Instrumentation inst=InstrumentationRegistry.getInstrumentation();
        Context c=inst.getTargetContext();
        if (!c.getPackageName().endsWith(".preview"))return;
        // Some OEMs prevent an instrumentation process from launching the first Activity in background.
        try (android.os.ParcelFileDescriptor fd = inst.getUiAutomation().executeShellCommand(
                "am start -W -n "+c.getPackageName()+"/"+MainActivity.class.getName());
             InputStream stream=new android.os.ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] buffer=new byte[512];
            while(stream.read(buffer)!=-1) { }
        }
        inst.waitForIdleSync();
    }

    private static void tapNextTitle(ReaderActivity activity, boolean hit) {
        LinearLayout stack = activity.findViewById(R.id.readingStack);
        TextView next = (TextView) stack.getChildAt(stack.indexOfChild(activity.findViewById(R.id.chapterContent)) + 1);
        Layout layout = next.getLayout();
        int offset = next.getText().toString().indexOf('\uFFFC');
        assertTrue(offset >= 0);
        int[] at = new int[2];
        next.getLocationOnScreen(at);
        float x = at[0] + next.getTotalPaddingLeft() + (hit
                ? (layout.getPrimaryHorizontal(offset) + layout.getPrimaryHorizontal(offset + 1)) / 2f : 2);
        float y = at[1] + next.getTotalPaddingTop() + layout.getLineBaseline(layout.getLineForOffset(offset))
                - 8 * activity.getResources().getDisplayMetrics().density;
        ScrollView scroll = activity.findViewById(R.id.readerScrollView);
        scroll.getLocationOnScreen(at);
        assertTrue(y >= at[1] && y < at[1] + scroll.getHeight());
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(now, now + action * 15, action, x, y, 0);
            event.offsetLocation(-at[0], -at[1]);
            try { scroll.dispatchTouchEvent(event); }
            finally { event.recycle(); }
        }
    }

    @Test public void crossesBothWaysAndRestores() throws Exception {
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(c.getPackageName().endsWith(".preview"));
        foreground();
        AppDatabase db=AppDatabase.getInstance(c);
        ReaderSettingsEntity before=db.readerSettingsDao().get();
        ReaderSettingsEntity settings=new ReaderSettingsEntity();
        settings.readMode=1;
        BookEntity b=new BookEntity();
        b.title="连续阅读测试"; b.syncId=UUID.randomUUID().toString(); b.totalChapters=10; b.fileType="txt";
        File folder=new File(c.getCacheDir(),b.syncId);
        assertTrue(folder.mkdir());
        b.storageDirPath=folder.getPath();
        b.id=db.bookDao().insert(b);
        android.content.SharedPreferences prefs = c.getSharedPreferences("onboarding", 0);
        boolean opened = OnboardingManager.hasOpenedReader(c);
        boolean deferred = prefs.getBoolean("deferredReader", false);
        prefs.edit().putBoolean("deferredReader", false).apply();
        try {
            db.readerSettingsDao().save(settings);
            List<ChapterEntity> rows=new ArrayList<>();
            for (int i=0;i<b.totalChapters;i++){
                ChapterEntity row=new ChapterEntity();
                row.title="章节"+i;row.chapterIndex=i;row.bookId=b.id;
                File f=new File(folder,i+".txt");row.contentPath=f.getPath();
                try (FileWriter w=new FileWriter(f)){
                    for (int j=0;j<(i==2 ? 3 : 60);j++) w.write("山色入帘青，溪声到枕边。第"+j+"行。\n");
                }
                rows.add(row);
            }
            db.chapterDao().insertAll(rows);
            try(ActivityScenario<ReaderActivity> screen=ActivityScenario.launch(ReaderActivity.createIntent(c,b.id))){
                waitFor(screen,a->chapter(a,0));
                for(int i=1;i<=7;i++) step(screen,1,i);
                for(int i=6;i>=3;i--) step(screen,-1,i);
                SystemClock.sleep(900);
                BookEntity saved = db.bookDao().getById(b.id);
                assertEquals(3,saved.currentChapterIndex);
                assertEquals(240,saved.scrollY,3);
                screen.onActivity(a -> {
                    ScrollView scroll=a.findViewById(R.id.readerScrollView);
                    assertEquals(240,scroll.getScrollY()-a.findViewById(R.id.chapterContent).getTop(),3);
                });
            }
            foreground();
            try(ActivityScenario<ReaderActivity> screen=ActivityScenario.launch(ReaderActivity.createIntent(c,b.id))){
                waitFor(screen,a->windowReady(a,3));
                SystemClock.sleep(300);
                screen.onActivity(a->{
                    ScrollView scroll=a.findViewById(R.id.readerScrollView);
                    assertEquals(240,scroll.getScrollY()-a.findViewById(R.id.chapterContent).getTop(),3);
                    assertNull(a.findViewById(R.id.settingsPanel));
                    assertTrue(scroll.performClick());
                    assertTrue(a.findViewById(R.id.settingsButton).performClick());
                    assertNotNull(a.findViewById(R.id.settingsPanel));
                    assertTrue(a.findViewById(R.id.pagedModeButton).performClick());
                });
                waitFor(screen,a->((LinearLayout)a.findViewById(R.id.readingStack)).getChildCount()==1);
                screen.onActivity(a -> {
                    assertTrue(a.findViewById(R.id.scrollModeButton).performClick());
                    assertTrue(a.findViewById(R.id.settingsDoneButton).performClick());
                });
                waitFor(screen,a->windowReady(a,3));
                // Chapter 2 is shorter than the viewport. Its offset is only
                // reachable after the neighboring chapters have loaded.
                step(screen,-1,2);
                BookEntity shortChapter = db.bookDao().getById(b.id);
                assertEquals(2,shortChapter.currentChapterIndex);
                assertEquals(240,shortChapter.scrollY,3);
            }
            NoteEntity note = new NoteEntity();
            note.bookId = b.id;
            note.chapterIndex = 3;
            note.chapterTitle = note.selectedText = "章节3";
            note.noteText = "下一章的评论";
            note.syncId = UUID.randomUUID().toString();
            db.noteDao().insert(note);
            foreground();
            try(ActivityScenario<ReaderActivity> screen=ActivityScenario.launch(ReaderActivity.createIntent(c,b.id))){
                waitFor(screen,a->windowReady(a,2));
                screen.onActivity(a -> {
                    ScrollView scroll=a.findViewById(R.id.readerScrollView);
                    assertEquals(240,scroll.getScrollY()-a.findViewById(R.id.chapterContent).getTop(),3);
                    tapNextTitle(a, false);
                    assertTrue(chapter(a, 2));
                    tapNextTitle(a, true);
                    assertTrue(chapter(a, 3));
                });
            }
        } finally {
            db.readerSettingsDao().save(before==null?new ReaderSettingsEntity():before);
            db.bookDao().delete(b);
            prefs.edit().putBoolean("readerOpened", opened).putBoolean("deferredReader", deferred).apply();
            for(File f:Objects.requireNonNull(folder.listFiles())) f.delete();
            folder.delete();
        }
    }
}
