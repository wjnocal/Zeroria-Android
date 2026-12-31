package com.wjnocal.novelreader.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import android.widget.TextView;

import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.data.BookEntity;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Local shelf thumbnails. Never retain a binding or perform file I/O on the UI thread. */
final class ShelfCoverLoader {
    private ShelfCoverLoader() {}

    private static final LruCache<String, Bitmap> COVER_CACHE = new LruCache<String, Bitmap>(8 << 20) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor DECODERS = new ThreadPoolExecutor(
            2, 2, 15, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    static {
        DECODERS.allowCoreThreadTimeOut(true);
    }

    private static String key(File file, long modified, int maxPx) {
        return file.getAbsolutePath() + ":" + modified + ":" + maxPx;
    }

    static Bitmap cached(File file, long modified, int maxPx) {
        Bitmap bitmap = COVER_CACHE.get(key(file, modified, maxPx));
        return bitmap != null && !bitmap.isRecycled() ? bitmap : null;
    }

    // One batch per adapter. Handoff entries are weak so a screen larger than
    // the cache can use just-decoded images without raising the retention limit.
    static final class FirstScreen {
        private volatile Map<String, WeakReference<Bitmap>> ready;

        void cancel() {
            ready = null;
        }

        void warm(List<?> items, int maxPx, int limit) {
            cancel();
            if (limit <= 0 || items.isEmpty() || !DECODERS.getQueue().isEmpty()) return;
            Map<String, WeakReference<Bitmap>> batch = new ConcurrentHashMap<>();
            ready = batch;
            for (int i = 0; i < Math.min(limit, items.size()); i++) {
                Object item = items.get(i);
                if (!(item instanceof BookEntity)) break;
                BookEntity book = (BookEntity) item;
                long modified = book.coverModifiedAt;
                if (modified <= 0 || book.coverPath == null) continue;
                File file = new File(book.coverPath);
                String id = key(file, modified, maxPx);
                Bitmap prior = cached(file, modified, maxPx);
                if (prior != null) {
                    batch.put(id, new WeakReference<>(prior));
                    continue;
                }
                // Retain neither the adapter/list nor an Activity while reading.
                DECODERS.execute(() -> {
                    if (ready != batch) return;
                    Bitmap bitmap = decode(file, maxPx);
                    if (bitmap == null || ready != batch || file.lastModified() != modified) return;
                    bitmap.prepareToDraw();
                    batch.put(id, new WeakReference<>(bitmap));
                });
            }
        }

        Bitmap take(File file, long modified, int maxPx) {
            Map<String, WeakReference<Bitmap>> batch = ready;
            if (batch == null) return null;
            WeakReference<Bitmap> ref = batch.remove(key(file, modified, maxPx));
            Bitmap bitmap = ref == null ? null : ref.get();
            return bitmap != null && !bitmap.isRecycled() ? bitmap : null;
        }
    }

    static void cancel(ImageView image) {
        Request pending = (Request) image.getTag(R.id.bookCoverImage);
        if (pending == null) return;
        image.setTag(R.id.bookCoverImage, null);
        pending.cancelled = true;
        DECODERS.remove(pending);
    }

    // The caller supplies the same title jacket for absent, pending and unreadable covers.
    static boolean bind(ImageView image, TextView title, BookEntity book, int maxPx) {
        return bind(image, title, book, maxPx, null);
    }

    static boolean bind(ImageView image, TextView title, BookEntity book, int maxPx, FirstScreen initial) {
        cancel(image);
        if (book.coverPath == null || book.coverPath.trim().isEmpty()) return false;
        File file = new File(book.coverPath);
        // readFileState captured the modification time on the shelf worker.
        Bitmap cached = initial == null ? null : initial.take(file, book.coverModifiedAt, maxPx);
        if (cached == null) cached = cached(file, book.coverModifiedAt, maxPx);
        if (cached != null) {
            show(image, title, cached);
            return true;
        }
        Request request = new Request(image, title, file, maxPx);
        image.setTag(R.id.bookCoverImage, request);
        DECODERS.execute(request);
        return false;
    }

    private static void show(ImageView image, TextView title, Bitmap bitmap) {
        image.setImageBitmap(bitmap);
        if (title != null && title.length() != 0) title.setText("");
    }

    private static final class Request implements Runnable {
        final WeakReference<ImageView> image;
        final WeakReference<TextView> title;
        final File file;
        final int maxPx;
        volatile boolean cancelled;

        Request(ImageView image, TextView title, File file, int maxPx) {
            this.image = new WeakReference<>(image);
            this.title = new WeakReference<>(title);
            this.file = file;
            this.maxPx = maxPx;
        }

        @Override public void run() {
            if (cancelled || image.get() == null) return;
            Bitmap bitmap = decode(file, maxPx);
            if (cancelled) return;
            if (bitmap != null) bitmap.prepareToDraw();
            MAIN.post(() -> {
                ImageView view = image.get();
                // A recycled cell may now display a different book, including the same
                // file path with a new modification time after a restore.
                if (view == null || view.getTag(R.id.bookCoverImage) != this) return;
                view.setTag(R.id.bookCoverImage, null);
                if (bitmap != null) show(view, title.get(), bitmap);
            });
        }
    }

    static Bitmap decode(File coverFile, int maxPx) {
        if (coverFile == null || maxPx <= 0 || !coverFile.isFile()) {
            return null;
        }
        String key = key(coverFile, coverFile.lastModified(), maxPx);
        Bitmap cached = COVER_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(coverFile.getAbsolutePath(), options);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > maxPx) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        Bitmap decoded = BitmapFactory.decodeFile(coverFile.getAbsolutePath(), options);
        if (decoded != null) {
            COVER_CACHE.put(key, decoded);
        }
        return decoded;
    }
}
