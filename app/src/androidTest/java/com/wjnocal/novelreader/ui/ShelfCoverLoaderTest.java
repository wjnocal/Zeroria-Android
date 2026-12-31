package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.data.BookEntity;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import static org.junit.Assert.*;

public class ShelfCoverLoaderTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private static <T> T onUi(Callable<T> operation) throws Exception {
        FutureTask<T> task = new FutureTask<>(operation);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        return task.get();
    }

    private static BookEntity book(long id, String type) {
        BookEntity b = new BookEntity();
        b.fileType = type;
        b.id = id;
        b.title = "测试 " + id;
        b.totalChapters = 3;
        return b;
    }

    private static void write(File file, int color) throws Exception {
        Bitmap page = Bitmap.createBitmap(160, 240, Bitmap.Config.ARGB_8888);
        try (FileOutputStream out = new FileOutputStream(file)) {
            page.eraseColor(color);
            assertTrue(page.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            page.recycle();
        }
    }

    private static void waitForImage(ImageView view, int color) throws Exception {
        long until = SystemClock.elapsedRealtime() + 5000;
        do {
            boolean loaded = onUi(() -> {
                if (view.getTag(R.id.bookCoverImage) != null) return false;
                assertTrue(view.getDrawable() instanceof BitmapDrawable);
                assertEquals(color, ((BitmapDrawable) view.getDrawable()).getBitmap().getPixel(0, 0));
                return true;
            });
            if (loaded) return;
            SystemClock.sleep(16);
        } while (SystemClock.elapsedRealtime() < until);
        fail("Timed out waiting for an image in a recycled cell");
    }

    @Test public void rebindAndReplacementCannotShowAnOldImage() throws Exception {
        File one = File.createTempFile("shelf-a-", ".png", context.getCacheDir());
        File two = File.createTempFile("shelf-b-", ".png", context.getCacheDir());
        try {
            write(one, Color.RED);
            write(two, Color.GREEN);
            BookEntity a = book(1, "txt"), b = book(2, "txt");
            a.coverPath = one.getPath();
            b.coverPath = two.getPath();
            BooksAdapter.readFileState(a);
            BooksAdapter.readFileState(b);
            ImageView view = onUi(() -> {
                ImageView image = new ImageView(context);
                TextView title = new TextView(context);
                title.setText(a.title);
                assertFalse(ShelfCoverLoader.bind(image, title, a, 512));
                assertFalse(ShelfCoverLoader.bind(image, title, b, 512));
                return image;
            });
            waitForImage(view, Color.GREEN);
            long modified = b.coverModifiedAt;
            write(two, Color.BLUE);
            assertTrue(two.setLastModified(modified + 5000));
            BooksAdapter.readFileState(b);
            assertNotEquals(modified, b.coverModifiedAt);
            assertFalse(onUi(() -> ShelfCoverLoader.bind(view, null, b, 512)));
            waitForImage(view, Color.BLUE);
            assertTrue(onUi(() -> ShelfCoverLoader.bind(view, null, b, 512)));
        } finally {
            one.delete();
            two.delete();
        }
    }

    @Test public void warmReadsOnlySixCoversAndNeverUsesAStaleModificationTime() throws Exception {
        File[] files = new File[7];
        BookEntity[] books = new BookEntity[files.length];
        try {
            for (int i = 0; i < files.length; i++) {
                files[i] = File.createTempFile("warm-cover", ".png", context.getCacheDir());
                write(files[i], Color.rgb(110 + i, 80, 40));
                books[i] = book(100 + i, "txt");
                books[i].coverPath = files[i].getAbsolutePath();
                BooksAdapter.readFileState(books[i]);
            }
            onUi(() -> {
                new ShelfCoverLoader.FirstScreen().warm(Arrays.asList(books), 768, 6);
                return null;
            });
            long until = SystemClock.elapsedRealtime() + 5000;
            for (int i = 0; i < 6; i++) {
                Bitmap bitmap;
                while ((bitmap = ShelfCoverLoader.cached(files[i], books[i].coverModifiedAt, 768)) == null
                        && SystemClock.elapsedRealtime() < until) {
                    SystemClock.sleep(16);
                }
                assertNotNull(bitmap);
                assertEquals(Color.rgb(110 + i, 80, 40), bitmap.getPixel(0, 0));
                assertNull(ShelfCoverLoader.cached(files[i], books[i].coverModifiedAt + 1, 768));
            }
            assertNull(ShelfCoverLoader.cached(files[6], books[6].coverModifiedAt, 768));
        } finally {
            for (File file : files) if (file != null) file.delete();
        }
    }

    @Test public void tabletPreviewIsBoundedOneShotAndCancelledWhenTheShelfChanges() throws Exception {
        assertEquals(24, BooksAdapter.tabletPreviewLimit(1032, 1376));
        assertEquals(24, BooksAdapter.tabletPreviewLimit(2048, 2732));
        assertEquals(12, BooksAdapter.tabletPreviewLimit(620, 880));
        File file = File.createTempFile("grid-first", ".png", context.getCacheDir());
        ShelfCoverLoader.FirstScreen first = new ShelfCoverLoader.FirstScreen();
        try {
            write(file, Color.RED);
            BookEntity book = book(112, "txt");
            book.coverPath = file.getAbsolutePath();
            BooksAdapter.readFileState(book);
            Bitmap reference = ShelfCoverLoader.decode(file, 768);
            assertNotNull(reference);
            onUi(() -> {
                first.warm(Collections.singletonList(book), 768, 24);
                assertNull(first.take(file, book.coverModifiedAt + 1, 768));
                assertNull(first.take(file, book.coverModifiedAt, 512));
                assertSame(reference, first.take(file, book.coverModifiedAt, 768));
                assertNull(first.take(file, book.coverModifiedAt, 768));
                first.warm(Collections.singletonList(book), 768, 24);
                first.cancel();
                assertNull(first.take(file, book.coverModifiedAt, 768));
                return null;
            });
        } finally {
            first.cancel();
            file.delete();
        }
    }

    @Test public void novelComicAndMissingBookCanShareAHolderInBothLayouts() throws Exception {
        onUi(() -> {
            RecyclerView parent = new RecyclerView(new ContextThemeWrapper(context, R.style.Theme_NovelReader));
            parent.setLayoutManager(new GridLayoutManager(parent.getContext(), 3));
            BookEntity novel = book(1, "txt"), comic = book(2, "remote-manga");
            comic.unread = 120;
            comic.offlineComic = true;
            comic.pinnedAt = 10;
            for (int mode : new int[]{BooksAdapter.DISPLAY_GRID, BooksAdapter.DISPLAY_LIST}) {
                BooksAdapter adapter = new BooksAdapter(null);
                adapter.setDisplayMode(mode);
                novel.shelfFileMissing = false;
                adapter.submitBooks(Arrays.asList(novel, comic));
                RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0));
                adapter.onBindViewHolder(holder, 0);
                View row = holder.itemView;
                assertNull(row.findViewWithTag("comicUnread"));
                assertNull(row.findViewWithTag("offline"));
                adapter.onBindViewHolder(holder, 1);
                TextView unread = row.findViewWithTag("comicUnread");
                View saved = row.findViewWithTag("offline");
                assertEquals("99+", unread.getText().toString());
                assertEquals(View.VISIBLE, unread.getVisibility());
                assertEquals(View.VISIBLE, saved.getVisibility());
                novel.shelfFileMissing = true;
                adapter.submitBooks(Collections.singletonList(novel));
                adapter.onBindViewHolder(holder, 0);
                assertEquals(View.GONE, unread.getVisibility());
                assertEquals(View.GONE, saved.getVisibility());
                TextView badge = row.findViewById(R.id.bookStatusBadge);
                assertEquals(View.VISIBLE, badge.getVisibility());
                assertEquals("缺失", badge.getText().toString());
                adapter.onViewRecycled(holder);
                assertNull(((ImageView) row.findViewById(R.id.bookCoverImage)).getDrawable());
            }
            return null;
        });
    }
}
