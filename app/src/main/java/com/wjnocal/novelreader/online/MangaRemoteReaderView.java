package com.wjnocal.novelreader.online;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Remote image reader that shares the same reading position fields as local comics. */
final class MangaRemoteReaderView extends FrameLayout {
    private static final int ACCENT = 0xFFFFAB8F;
    private final Activity host;
    private final BookEntity book;
    private final List<MangaRemoteChapter> chapters;
    private final AppDatabase database;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ImageView image;
    private final TextView message;
    private final TextView caption;
    private final TextView counter;
    private final TextView previous;
    private final TextView next;
    private final SeekBar seek;
    private final Matrix matrix = new Matrix();
    private final ScaleGestureDetector pinch;
    private final GestureDetector taps;
    private Future<?> task;
    private List<String> pageUrls = new ArrayList<>();
    private int chapterIndex;
    private int pageIndex;
    private int ticket;
    private Bitmap bitmap;
    private float scale;
    private float fit;
    private float x;
    private float y;

    MangaRemoteReaderView(Activity host, BookEntity book, List<MangaRemoteChapter> chapters, int startChapter) {
        super(host);
        this.host = host;
        this.book = book;
        this.chapters = chapters;
        this.database = AppDatabase.getInstance(host);
        setBackgroundColor(0xFF0D0D10);
        setFocusable(true);

        image = new ImageView(host);
        image.setScaleType(ImageView.ScaleType.MATRIX);
        addView(image, new LayoutParams(-1, -1));
        message = label("正在读取章节…", 16, Color.WHITE);
        message.setGravity(Gravity.CENTER);
        message.setPadding(Ink.dp(host, 24), Ink.dp(host, 100), Ink.dp(host, 24), Ink.dp(host, 100));
        addView(message, new LayoutParams(-1, -1));

        LinearLayout top = bar();
        top.setBackgroundColor(0xE61A1A20);
        TextView back = label("‹", 34, Color.WHITE);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> host.finish());
        top.addView(back, Ink.size(host, 52, 58));
        LinearLayout titles = Ink.column(host);
        TextView title = label(book.title, 16, Color.WHITE);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        titles.addView(title);
        caption = label("", 12, 0xFFC8C6C8);
        caption.setSingleLine();
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(caption);
        top.addView(titles, Ink.flex());
        TextView directory = label("目录", 14, Color.WHITE);
        directory.setGravity(Gravity.CENTER);
        directory.setOnClickListener(v -> showDirectory());
        top.addView(directory, Ink.size(host, 62, 58));
        addView(top, new LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = bar();
        bottom.setBackground(Ink.shape(host, 0xF21E1E23, 24));
        Ink.pad(bottom, 4, 4, 4, 4);
        previous = button("‹");
        previous.setOnClickListener(v -> move(-1));
        next = button("›");
        next.setOnClickListener(v -> move(1));
        bottom.addView(previous, Ink.size(host, 48, 48));
        seek = new SeekBar(host);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) { if (fromUser) updateLabel(value); }
            public void onStopTrackingTouch(SeekBar bar) { showPage(bar.getProgress()); }
        });
        bottom.addView(seek, new LinearLayout.LayoutParams(0, Ink.dp(host, 48), 1f));
        counter = label("", 13, Color.WHITE);
        counter.setGravity(Gravity.CENTER);
        counter.setOnClickListener(v -> showDirectory());
        bottom.addView(counter, Ink.size(host, 68, 48));
        bottom.addView(next, Ink.size(host, 48, 48));
        LayoutParams bottomParams = new LayoutParams(-1, -2, Gravity.BOTTOM);
        bottomParams.setMargins(Ink.dp(host, 14), 0, Ink.dp(host, 14), Ink.dp(host, 12));
        addView(bottom, bottomParams);

        pinch = new ScaleGestureDetector(host, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                if (bitmap == null || scale <= 0) return true;
                float nextScale = Math.max(fit, Math.min(fit * 5f, scale * detector.getScaleFactor()));
                x = detector.getFocusX() - (detector.getFocusX() - x) * nextScale / scale;
                y = detector.getFocusY() - (detector.getFocusY() - y) * nextScale / scale;
                scale = nextScale;
                position();
                return true;
            }
        });
        taps = new GestureDetector(host, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                if (event.getX() < getWidth() / 3f) move(-1);
                else if (event.getX() > getWidth() * 2f / 3f) move(1);
                return true;
            }
            @Override public boolean onScroll(MotionEvent start, MotionEvent end, float dx, float dy) {
                if (bitmap == null || pinch.isInProgress()) return false;
                x -= dx;
                y -= dy;
                position();
                return true;
            }
            @Override public boolean onFling(MotionEvent start, MotionEvent end, float vx, float vy) {
                if (scale <= fit && Math.abs(vx) > 280f && Math.abs(vx) > Math.abs(vy)) move(vx < 0 ? 1 : -1);
                return true;
            }
        });
        setOnTouchListener((v, event) -> {
            pinch.onTouchEvent(event);
            taps.onTouchEvent(event);
            return true;
        });
        ViewCompat.setOnApplyWindowInsetsListener(this, (v, insets) -> {
            Insets safe = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            top.setPadding(safe.left + Ink.dp(host, 8), safe.top, safe.right + Ink.dp(host, 8), 0);
            bottomParams.setMargins(safe.left + Ink.dp(host, 14), 0, safe.right + Ink.dp(host, 14), safe.bottom + Ink.dp(host, 12));
            bottom.setLayoutParams(bottomParams);
            return insets;
        });

        chapterIndex = Math.max(0, Math.min(startChapter, chapters.size() - 1));
        pageIndex = chapterIndex == book.currentChapterIndex ? Math.max(0, book.currentPageIndex) : 0;
        loadChapter(chapterIndex, pageIndex);
    }

    private LinearLayout bar() {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView label(String text, int size, int color) {
        return Ink.text(host, text, size, color, false);
    }

    private TextView button(String text) {
        TextView button = label(text, 30, Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(text);
        button.setBackground(Ink.shape(host, 0x00000000, 20));
        return button;
    }

    private void loadChapter(int targetChapter, int targetPage) {
        if (targetChapter < 0 || targetChapter >= chapters.size()) return;
        if (task != null) task.cancel(true);
        chapterIndex = targetChapter;
        pageIndex = Math.max(0, targetPage);
        pageUrls = new ArrayList<>();
        int currentTicket = ++ticket;
        updateLabel(0);
        message.setText("正在读取章节…");
        message.setVisibility(VISIBLE);
        image.setImageDrawable(null);
        task = worker.submit(() -> {
            try {
                MangaRemoteChapter chapter = chapters.get(targetChapter);
                if (chapter.unavailable) throw new java.io.IOException("这一章暂不可用");
                List<String> urls = MangaDexSource.getPageSet(chapter.remoteId).urls();
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    pageUrls = urls;
                    seek.setMax(Math.max(0, urls.size() - 1));
                    showPage(Math.min(pageIndex, Math.max(0, urls.size() - 1)));
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (currentTicket == ticket) message.setText(error.getMessage() == null ? "章节加载失败" : error.getMessage());
                });
            }
        });
    }

    private void showPage(int targetPage) {
        if (targetPage < 0 || targetPage >= pageUrls.size()) return;
        if (task != null) task.cancel(true);
        pageIndex = targetPage;
        updateLabel(targetPage);
        message.setText("正在加载图片…");
        message.setVisibility(VISIBLE);
        String chapterId = chapters.get(chapterIndex).remoteId;
        int currentTicket = ++ticket;
        String url = pageUrls.get(targetPage);
        task = worker.submit(() -> {
            try {
                String ext = url.contains(".") ? url.substring(url.lastIndexOf('.')) : ".jpg";
                File target = new File(host.getCacheDir(), "mangadex-pages/" + chapterId + "-" + targetPage + ext);
                File file = MangaDexSource.downloadToCache(url, target);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                options.inSampleSize = 1;
                while ((long) options.outWidth / options.inSampleSize * (long) options.outHeight / options.inSampleSize > 6000000L
                        || Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 4096) options.inSampleSize *= 2;
                options.inJustDecodeBounds = false;
                Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                if (decoded == null) {
                    file.delete();
                    throw new java.io.IOException("图片无法解码");
                }
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) { decoded.recycle(); return; }
                    if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                    bitmap = decoded;
                    image.setImageBitmap(decoded);
                    message.setVisibility(GONE);
                    resetPosition();
                    saveProgress(chapterIndex, targetPage);
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> { if (currentTicket == ticket) message.setText("图片加载失败，可点击右侧继续"); });
            }
        });
    }

    private void move(int delta) {
        if (pageUrls.isEmpty()) return;
        int nextPage = pageIndex + delta;
        if (nextPage >= 0 && nextPage < pageUrls.size()) {
            showPage(nextPage);
            return;
        }
        int nextChapter = chapterIndex + (delta > 0 ? 1 : -1);
        if (nextChapter >= 0 && nextChapter < chapters.size()) loadChapter(nextChapter, delta > 0 ? 0 : Integer.MAX_VALUE);
    }

    private void updateLabel(int page) {
        MangaRemoteChapter chapter = chapters.get(chapterIndex);
        String prefix = chapterLabel(chapter);
        caption.setText(prefix + "  ·  " + (chapter.groupName.isEmpty() ? "MangaDex" : chapter.groupName));
        counter.setText((chapterIndex + 1) + "/" + chapters.size() + "  " + (page + 1) + "/" + Math.max(1, pageUrls.size()));
        seek.setProgress(Math.max(0, Math.min(page, seek.getMax())));
        previous.setAlpha(chapterIndex > 0 || page > 0 ? 1f : .35f);
        next.setAlpha(chapterIndex < chapters.size() - 1 || page < pageUrls.size() - 1 ? 1f : .35f);
    }

    private void saveProgress(int chapter, int page) {
        // Serialize displayed pages independently of cancellable image downloads.
        long now = System.currentTimeMillis();
        database.getTransactionExecutor().execute(() ->
                database.bookDao().updateReadingProgress(book.id, chapter, 0, page, 0, now));
    }

    private static String chapterLabel(MangaRemoteChapter chapter) {
        // Older shelf entries can contain literal JSON nulls.
        if (!chapter.chapterNumber.isEmpty() && !"null".equals(chapter.chapterNumber)) {
            return "第 " + chapter.chapterNumber + " 话";
        }
        if (!chapter.title.isEmpty() && !"null".equals(chapter.title)) return chapter.title;
        return "第 " + (chapter.chapterIndex + 1) + " 话";
    }

    private void showDirectory() {
        String[] labels = new String[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            MangaRemoteChapter chapter = chapters.get(i);
            labels[i] = chapterLabel(chapter)
                    + (chapter.groupName.isEmpty() ? "" : "  ·  " + chapter.groupName);
        }
        new AlertDialog.Builder(host).setTitle("漫画目录").setSingleChoiceItems(labels, chapterIndex, (dialog, which) -> {
            dialog.dismiss();
            loadChapter(which, 0);
        }).setNegativeButton("关闭", null).show();
    }

    private void resetPosition() {
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
        float width = (float) getWidth() / bitmap.getWidth();
        float height = (float) getHeight() / bitmap.getHeight();
        fit = width > height * 1.6f ? width : Math.min(width, height);
        scale = fit;
        x = y = 0;
        position();
    }

    private void position() {
        if (bitmap == null) return;
        float dx = getWidth() - bitmap.getWidth() * scale;
        float dy = getHeight() - bitmap.getHeight() * scale;
        x = dx >= 0 ? dx / 2 : Math.max(dx, Math.min(0, x));
        y = dy >= 0 ? dy / 2 : Math.max(dy, Math.min(0, y));
        matrix.setScale(scale, scale);
        matrix.postTranslate(x, y);
        image.setImageMatrix(matrix);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        resetPosition();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ViewCompat.requestApplyInsets(this);
    }

    @Override protected void onDetachedFromWindow() {
        if (task != null) task.cancel(true);
        ticket++;
        worker.shutdownNow();
        if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        super.onDetachedFromWindow();
    }
}
