package com.wjnocal.novelreader;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.online.ArchiveSource;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.OnlineBookResult;

import org.junit.Test;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Exercise both sizes in the same window without changing the phone's rotation settings. */
public class WindowResizeTest {
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void largeShelfTitleFitsTheToolbarWithoutChangingPhoneHeight() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            screen.onActivity(a -> {
                TextView title = a.findViewById(R.id.readingTimeText);
                int minimum = Ink.dp(a, 48);
                if (!TabletLayout.enabled(a)) {
                    assertEquals(minimum, title.getLayoutParams().height);
                    return;
                }
                // Reproduce a tall fallback font without changing the device's font setting.
                View bar = a.findViewById(R.id.bookshelfTopBar);
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ink.dp(a, 40));
                bar.measure(View.MeasureSpec.makeMeasureSpec(Ink.dp(a, 475), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                assertNotNull(title.getLayout());
                assertTrue(title.getMeasuredHeight() >= minimum);
                assertTrue(title.getMeasuredHeight() >= title.getLayout().getHeight());
                assertTrue(bar.getMeasuredHeight() >= title.getMeasuredHeight());
            });
        }
    }

    @Test public void filterOverflowKeepsSelectedItemAndExpandsBack() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            screen.onActivity(a -> {
                TabletShelfFilters row = new TabletShelfFilters(a);
                for (String text : new String[]{"全部", "漫画作品", "插画", "关注", "在读", "未读", "追更 23", "已读完"}) {
                    TextView item = Ink.text(a, text, 14, Ink.TEXT, false);
                    Ink.pad(item, 10, 6, 10, 6);
                    item.setSelected(text.equals("已读完"));
                    row.choices.addView(item);
                }
                for (int dp : new int[]{1200, 395, 240, 1200}) {
                    resize(row, Ink.dp(a, dp), Ink.dp(a, 60));
                    assertEquals(View.VISIBLE, row.choices.getChildAt(7).getVisibility());
                    int visible = 0;
                    for (int i = 0; i < row.choices.getChildCount(); i++) {
                        TextView item = (TextView) row.choices.getChildAt(i);
                        if (item.getVisibility() == View.GONE) continue;
                        visible++;
                        assertTrue(item.getRight() <= row.getWidth());
                        assertEquals(1, item.getLineCount());
                    }
                    View menu = row.getChildAt(1);
                    if (dp == 1200) {
                        assertEquals(8, visible);
                        assertEquals(View.GONE, menu.getVisibility());
                    } else {
                        assertTrue(visible < 8);
                        assertEquals(View.VISIBLE, menu.getVisibility());
                        assertTrue(menu.getRight() <= row.getWidth());
                    }
                }
            });
        }
    }

    private static void resize(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static void window(Activity a, int widthDp, int heightDp) {
        ViewGroup content = a.findViewById(android.R.id.content);
        resize(content.getChildAt(0), Ink.dp(a, widthDp), Ink.dp(a, heightDp));
    }

    private static <T extends View> T find(View view, Class<T> type) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view;
            for (int i = 0; i < parent.getChildCount(); i++) {
                T child = find(parent.getChildAt(i), type);
                if (child != null) return child;
            }
        }
        return null;
    }

    private static void touch(View view, int action, float x) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, x, 320, 0);
        try { view.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    @Test public void cropPreservesSelectedPixelsThroughResize() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            AvatarCropActivity.CropAvatarView view = new AvatarCropActivity.CropAvatarView(app);
            Bitmap source = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888);
            source.eraseColor(Color.BLUE);
            Paint paint = new Paint();
            paint.setColor(Color.RED);
            new Canvas(source).drawRect(0, 0, 220, 300, paint);
            view.setBitmap(source);
            resize(view, 400, 640);
            assertEquals(Color.BLUE, view.exportCroppedBitmap(48).getPixel(24, 24));
            touch(view, MotionEvent.ACTION_DOWN, 100);
            touch(view, MotionEvent.ACTION_MOVE, 245);
            touch(view, MotionEvent.ACTION_UP, 245);
            assertEquals(Color.RED, view.exportCroppedBitmap(48).getPixel(24, 24));
            resize(view, 720, 220);
            assertEquals(Color.RED, view.exportCroppedBitmap(48).getPixel(24, 24));
            resize(view, 400, 640);
            assertEquals(Color.RED, view.exportCroppedBitmap(48).getPixel(24, 24));
        });
    }

    @Test public void browsingResultsDoesNotJumpBackToTheFocusedQuery() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        try (ActivityScenario<OnlineSearchActivity> screen = ActivityScenario.launch(OnlineSearchActivity.class)) {
            screen.onActivity(a -> {
                if (!TabletLayout.enabled(a)) return;
                ViewGroup root = a.findViewById(android.R.id.content);
                EditText input = find(root, EditText.class);
                input.setShowSoftInputOnFocus(false);
                input.setText("山谷");
                input.requestFocus();
                input.setSelection(1);
                java.util.List<OnlineSearchActivity.RankedVersion> batch = new java.util.ArrayList<>();
                for (int i = 0; i < 28; i++) {
                    OnlineBookResult book = new OnlineBookResult();
                    book.bookName = "山谷来信" + i;
                    batch.add(new OnlineSearchActivity.RankedVersion(book, book.bookName, 100 - i, false));
                }
                a.mergeResults(batch, null, null);
                window(a, 1200, 640);
                android.widget.ScrollView list = find(root, android.widget.ScrollView.class);
                list.scrollTo(0, Ink.dp(a, 440));
                for (int width : new int[]{839, 600, 475, 840, 1200}) {
                    window(a, width, 640);
                    assertTrue(input.hasFocus());
                    assertEquals(1, input.getSelectionStart());
                    assertEquals(Ink.dp(a, 440), list.getScrollY(), 2);
                }
            });
        }
    }

    @Test public void novelSearchRetainsTypedQueryAndRows() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        try (ActivityScenario<OnlineSearchActivity> screen = ActivityScenario.launch(OnlineSearchActivity.class)) {
            screen.onActivity(a -> {
                ViewGroup content = a.findViewById(android.R.id.content);
                EditText input = find(content, EditText.class);
                input.setText("小说测试");
                input.setSelection(2);
                OnlineBookResult book = new OnlineBookResult();
                book.bookName = "横竖屏测试作品";
                a.mergeResults(Collections.singletonList(
                        new OnlineSearchActivity.RankedVersion(book, book.bookName, 1, false)), null, null);
                for (int width : new int[]{800, 320}) {
                    window(a, width, width == 800 ? 340 : 720);
                    assertEquals("小说测试", input.getText().toString());
                    assertEquals(2, input.getSelectionStart());
                    java.util.ArrayList<View> matches = new java.util.ArrayList<>();
                    content.findViewsWithText(matches, book.bookName, View.FIND_VIEWS_WITH_TEXT);
                    assertEquals(1, matches.size());
                    assertTrue(((TextView) matches.get(0)).getText().toString().contains(book.bookName));
                }
            });
        }
    }

    private static void restore(SharedPreferences prefs, String key, Object old) {
        SharedPreferences.Editor edit = prefs.edit();
        if (old == null) edit.remove(key); else edit.putBoolean(key, (Boolean) old);
        edit.apply();
    }

    @Test public void comicSearchReflowsWithoutReplacingResults() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        SharedPreferences prefs = ChapterCatalog.prefs(app);
        String dex = "on." + ComicSources.DEX;
        String pixiv = "on." + ComicSources.PIX;
        Object oldDex = prefs.getAll().get(dex), oldPixiv = prefs.getAll().get(pixiv);
        prefs.edit().putBoolean(dex, false).putBoolean(pixiv, false).apply();
        try (ActivityScenario<MangaSearchActivity> screen = ActivityScenario.launch(MangaSearchActivity.class)) {
            screen.onActivity(a -> {
                ViewGroup content = a.findViewById(android.R.id.content);
                EditText input = find(content, EditText.class);
                input.setText("漫画测试");
                RecyclerView list = find(content, RecyclerView.class);
                ComicGallery gallery = (ComicGallery) list.getAdapter();
                ComicSource.Manga work = new ComicSource.Manga();
                work.title = "漫画测试";
                work.id = "resize";
                work.author = work.description = work.coverUrl = "";
                gallery.append(Collections.singletonList(work), false);
                GridLayoutManager layout = (GridLayoutManager) list.getLayoutManager();
                window(a, 320, 720);
                int narrow = layout.getSpanCount();
                window(a, 1080, 360);
                assertTrue(list.getHeight() > 0);
                assertTrue(layout.getSpanCount() > narrow);
                assertEquals(layout.getSpanCount(), layout.getSpanSizeLookup().getSpanSize(0));
                window(a, 320, 720);
                assertEquals(narrow, layout.getSpanCount());
                assertEquals("漫画测试", input.getText().toString());
                assertSame(gallery, list.getAdapter());
                assertEquals(1, gallery.getItemCount());
            });
        } finally {
            restore(prefs, dex, oldDex);
            restore(prefs, pixiv, oldPixiv);
        }
    }

    @Test public void directoryPreservesHeaderAndUsesAvailableWidth() throws Exception {
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        String uuid = UUID.randomUUID().toString().replace("-", "");
        String id = uuid + uuid;
        File fixture = new File(app.getFilesDir(), "manga/" + ArchiveSource.ID + "/" + id);
        assertTrue(fixture.mkdirs());
        File index = new File(fixture, "index");
        SharedPreferences prefs = ChapterCatalog.prefs(app);
        Object previous = prefs.getAll().get("comicGrid");
        try {
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(index))) {
                out.writeInt(1);
                out.writeUTF("测试目录");
            }
            prefs.edit().putBoolean("comicGrid", true).apply();
            try (ActivityScenario<MangaDetailActivity> screen = ActivityScenario.launch(
                    MangaDetailActivity.createIntent(app, ArchiveSource.ID, id))) {
                // A placeholder and a loaded directory both have a full-width header.
                // Wait for the local chapter before asserting that the same adapter survives.
                int[] count = {0};
                long deadline = SystemClock.uptimeMillis() + 5000;
                while (count[0] < 2 && SystemClock.uptimeMillis() < deadline) {
                    screen.onActivity(a -> count[0] = find(a.findViewById(android.R.id.content),
                            RecyclerView.class).getAdapter().getItemCount());
                    if (count[0] < 2) SystemClock.sleep(40);
                }
                assertEquals(2, count[0]);
                screen.onActivity(a -> {
                    RecyclerView list = find(a.findViewById(android.R.id.content), RecyclerView.class);
                    GridLayoutManager layout = (GridLayoutManager) list.getLayoutManager();
                    RecyclerView.Adapter<?> adapter = list.getAdapter();
                    window(a, 320, 720);
                    int narrow = layout.getSpanCount();
                    window(a, 1080, 360);
                    assertTrue(layout.getSpanCount() > narrow);
                    assertEquals(layout.getSpanCount(), layout.getSpanSizeLookup().getSpanSize(0));
                    window(a, 320, 720);
                    assertEquals(narrow, layout.getSpanCount());
                    assertSame(adapter, list.getAdapter());
                });
            }
        } finally {
            restore(prefs, "comicGrid", previous);
            index.delete();
            fixture.delete();
        }
    }
}
