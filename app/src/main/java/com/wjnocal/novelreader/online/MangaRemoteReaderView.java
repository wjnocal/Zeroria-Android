package com.wjnocal.novelreader.online;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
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
    private static final int RIGHT_TO_LEFT = 1, CONTINUOUS = 2;
    private final ComicStrip strip;
    private final ExecutorService prefetch = Executors.newSingleThreadExecutor();
    private Future<?> pending;
    private int mode;
    private final Activity host;
    private final String sourceId;
    private final ComicSource source;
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

    MangaRemoteReaderView(Activity host, BookEntity book, List<MangaRemoteChapter> chapters, int startChapter, String sourceId, ComicSource source) {
        super(host);
        this.host = host;
        this.source = source;
        this.sourceId = sourceId;
        this.book = book;
        this.chapters = chapters;
        this.database = AppDatabase.getInstance(host);
        setBackgroundColor(0xFF0D0D10);
        setFocusable(true);

        image = new ImageView(host);
        image.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if (r-l!=or-ol || b-t!=ob-ot) resetPosition();
        });
        image.setScaleType(ImageView.ScaleType.MATRIX);
        addView(image, new LayoutParams(-1, -1));
        mode = host.getSharedPreferences("comic_sources", 0).getInt("mode."+book.id, 0);
        strip = new ComicStrip(host, page -> {
            if (mode != CONTINUOUS || page >= pageUrls.size()) return;
            pageIndex = page;
            updateLabel(page);
            saveProgress(chapterIndex, page);
        });
        strip.setVisibility(GONE);
        addView(strip, new LayoutParams(-1,-1));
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
        TextView options = label("模式", 14, Color.WHITE);
        options.setGravity(Gravity.CENTER);
        options.setOnClickListener(v -> new AlertDialog.Builder(host).setTitle("阅读模式")
                .setSingleChoiceItems(new String[]{"从左向右","从右向左","纵向连续滚动"}, mode, (dialog,which)->{
                    dialog.dismiss();
                    if (mode == which) return;
                    mode = which;
                    host.getSharedPreferences("comic_sources", 0).edit().putInt("mode."+book.id, mode).apply();
                    loadChapter(chapterIndex, pageIndex);
                }).show());
        top.addView(options,Ink.size(host,52,58));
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
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (bitmap==null || fit<=0) return true;
                if (scale>fit) resetPosition();
                else {
                    x = 2*x-e.getX();
                    y = 2*y-e.getY();
                    scale = 2*fit;
                    position();
                }
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                if (event.getX() < getWidth() / 3f) move(mode == RIGHT_TO_LEFT ? 1 : -1);
                else if (event.getX() > getWidth() * 2f / 3f) move(mode == RIGHT_TO_LEFT ? -1 : 1);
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
                if (scale <= fit && Math.abs(vx) > 280f && Math.abs(vx) > Math.abs(vy)) move((vx < 0) != (mode == RIGHT_TO_LEFT) ? 1 : -1);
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
            LayoutParams content = (LayoutParams) strip.getLayoutParams();
            content.setMargins(safe.left, safe.top+Ink.dp(host,58),safe.right,safe.bottom+Ink.dp(host,76));
            strip.setLayoutParams(content);
            image.setLayoutParams(new LayoutParams(content));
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
        if (chapters.get(targetChapter).unavailable) {
            int step=targetChapter<chapterIndex?-1:1, candidate=targetChapter;
            while (candidate>=0 && candidate<chapters.size() && chapters.get(candidate).unavailable) candidate+=step;
            boolean found=candidate>=0 && candidate<chapters.size();
            android.widget.Toast.makeText(host,found?"已跳过不可用章节":"没有更多可读章节",0).show();
            if (found) loadChapter(candidate,0);
            return;
        }
        if (task != null) task.cancel(true);
        if (pending!=null) pending.cancel(true);
        strip.clear();
        strip.setVisibility(GONE);
        image.setVisibility(mode==CONTINUOUS?GONE:VISIBLE);
        chapterIndex = targetChapter;
        pageIndex = Math.max(0, targetPage);
        pageUrls = new ArrayList<>();
        int currentTicket = ++ticket;
        updateLabel(0);
        message.setOnClickListener(null);
        message.setClickable(false);
        message.setText("正在读取章节…");
        message.setVisibility(VISIBLE);
        image.setImageDrawable(null);
        task = worker.submit(() -> {
            try {
                MangaRemoteChapter chapter = chapters.get(targetChapter);
                if (chapter.unavailable) throw new java.io.IOException("这一章暂不可用");
                List<String> urls = source.pages(chapter.remoteId);
                if (urls.isEmpty()) throw new java.io.IOException("章节无图片");
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    pageUrls = urls;
                    seek.setMax(Math.max(0, urls.size() - 1));
                    pageIndex = Math.min(pageIndex, urls.size()-1);
                    if (mode==CONTINUOUS) {
                        message.setVisibility(GONE);
                        updateLabel(pageIndex);
                        strip.setVisibility(VISIBLE);
                        strip.display(source,sourceId,chapter.remoteId,urls,pageIndex);
                    } else showPage(pageIndex);
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    message.setText("章节加载失败 · 点击重试");
                    message.setOnClickListener(v -> loadChapter(targetChapter,targetPage));
                });
            }
        });
    }

    private void showPage(int targetPage) {
        if (targetPage < 0 || targetPage >= pageUrls.size()) return;
        if (task != null) task.cancel(true);
        if (mode == CONTINUOUS) {
            strip.go(targetPage);
            return;
        }
        if (pending!=null) pending.cancel(true);
        pageIndex = targetPage;
        updateLabel(targetPage);
        message.setOnClickListener(null);
        message.setClickable(false);
        image.setImageDrawable(null);
        message.setText("正在加载图片…");
        message.setVisibility(VISIBLE);
        String chapterId = chapters.get(chapterIndex).remoteId;
        int currentTicket = ++ticket;
        String url = pageUrls.get(targetPage);
        task = worker.submit(() -> {
            try {
                File file = ComicImages.page(host, source, sourceId, chapterId, targetPage, url);
                Bitmap decoded = ComicImages.decode(file, 6000000);
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) { decoded.recycle(); return; }
                    if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                    bitmap = decoded;
                    image.setImageBitmap(decoded);
                    message.setVisibility(GONE);
                    resetPosition();
                    saveProgress(chapterIndex, targetPage);
                    if (targetPage+1 < pageUrls.size()) {
                        String nextUrl=pageUrls.get(targetPage+1);
                        pending=prefetch.submit(()->{
                            try {
                                ComicImages.page(host, source, sourceId, chapterId, targetPage+1, nextUrl);
                                if (targetPage%8==0) ComicImages.manage(host,false);
                            } catch (Exception ignored) { /* Visible page loads offer retry. */ }
                        });
                    }
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    message.setText("图片加载失败 · 点击重试");
                    message.setVisibility(VISIBLE);
                    message.setOnClickListener(v -> loadChapter(chapterIndex,targetPage));
                });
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
        String prefix = chapter.displayLabel();
        caption.setText(prefix + "  ·  " + (chapter.groupName.isEmpty() ? ComicSources.name(sourceId) : chapter.groupName));
        counter.setText((chapterIndex + 1) + "/" + chapters.size() + "  " + (page + 1) + "/" + Math.max(1, pageUrls.size()));
        seek.setProgress(Math.max(0, Math.min(page, seek.getMax())));
        previous.setAlpha(chapterIndex > 0 || page > 0 ? 1f : .35f);
        next.setAlpha(chapterIndex < chapters.size() - 1 || page < pageUrls.size() - 1 ? 1f : .35f);
    }

    private void saveProgress(int chapter, int page) {
        // Serialize displayed pages independently of cancellable image downloads.
        long now = System.currentTimeMillis();
        String id=chapters.get(chapter).remoteId;
        ChapterCatalog.prefs(host).edit().putInt("read."+book.id+"."+id,page).apply();
        database.getTransactionExecutor().execute(() ->
                database.runInTransaction(()->{
                    Integer position=database.mangaRemoteChapterDao().position(book.id,id);
                    if (position!=null) database.bookDao().updateReadingProgress(book.id,position,0,page,0,now);
                }));
    }

    private void showDirectory() {
        String[] labels = new String[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            MangaRemoteChapter chapter = chapters.get(i);
            labels[i] = chapter.displayLabel()
                    + (chapter.groupName.isEmpty() ? "" : "  ·  " + chapter.groupName);
        }
        new AlertDialog.Builder(host).setTitle("漫画目录").setSingleChoiceItems(labels, chapterIndex, (dialog, which) -> {
            dialog.dismiss();
            loadChapter(which, 0);
        }).setNegativeButton("关闭", null).show();
    }

    private void resetPosition() {
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
        float width = (float) image.getWidth() / bitmap.getWidth();
        float height = (float) image.getHeight() / bitmap.getHeight();
        fit = width > height * 1.6f ? width : Math.min(width, height);
        scale = fit;
        x = y = 0;
        position();
    }

    private void position() {
        if (bitmap == null) return;
        float dx = image.getWidth() - bitmap.getWidth() * scale;
        float dy = image.getHeight() - bitmap.getHeight() * scale;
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
        strip.release();
        prefetch.shutdownNow();
        worker.shutdownNow();
        if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        super.onDetachedFromWindow();
    }
}
