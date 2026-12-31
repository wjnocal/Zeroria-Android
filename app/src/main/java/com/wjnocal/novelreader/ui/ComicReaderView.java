package com.wjnocal.novelreader.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.ChapterEntity;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Read a single page from the original archive; chapter files hold only its ZIP path. */
final class ComicReaderView extends ComicPageSurface {
    private static final int MUTED = 0xFFC8C6C8;
    private Dialog directory;
    private ImageButton previous, next;
    private boolean barsVisible = true;
    private final boolean tablet;
    private Insets viewInsets = Insets.NONE;
    private Activity host;
    private File archive;
    private List<ChapterEntity> pages;
    private IntConsumer onPage;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final ImageView image;
    private final TextView message;
    private TextView caption, counter;
    private final ScrollView textPage;
    private LinearLayout top, bottom;
    private SeekBar seek;
    private final Matrix matrix = new Matrix();
    private Bitmap bitmap;
    private Future<?> task;
    private int index, generation;
    private float scale, fit, x, y;

    public ComicReaderView(android.content.Context context) {
        super(context);
        tablet = com.wjnocal.novelreader.TabletLayout.enabled(context);
        image = new ImageView(context);
        image.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) reset();
        });
        image.setScaleType(ImageView.ScaleType.MATRIX);
        addView(image, new LayoutParams(-1, -1));
        textPage = new ScrollView(context);
        message = text("", 16, Color.WHITE);
        message.setSingleLine(false);
        message.setEllipsize(null);
        message.setLineSpacing(dp(6), 1f);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(24), dp(88), dp(24), dp(100));
        textPage.addView(message);
        textPage.setFillViewport(true);
        addView(textPage, new LayoutParams(-1, -1));
    }

    ComicReaderView(Activity host, BookEntity book, List<ChapterEntity> pages, IntConsumer onPage) {
        this(host);
        this.host = host;
        archive = new File(book.originalFilePath);
        this.pages = pages;
        this.onPage = onPage;
        ReaderActions.click(textPage, R.string.accessible_reader_controls, this::toggleBars);
        setPageActions(this::toggleBars, this::turn);
        top = bar();
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF5131317, 0xDC131317, 0x00131317}));
        top.addView(icon(R.drawable.comic_back, "返回", () -> com.wjnocal.novelreader.ReaderMotion.close(host)));
        LinearLayout titles = new LinearLayout(host);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, dp(10), 0);
        TextView title = text(book.title, 17, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title);
        caption = text("", 12, MUTED);
        caption.setPadding(0, dp(3), 0, 0);
        titles.addView(caption);
        top.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        View directory=icon(R.drawable.comic_grid, "漫画目录", this::catalog);
        top.addView(directory);
        addView(top, new LayoutParams(-1, -2, Gravity.TOP));

        bottom = bar();
        bottom.setBackground(ReaderChrome.tray(host));
        bottom.setClickable(true);
        bottom.setElevation(dp(8));
        bottom.setPadding(dp(4), dp(4), dp(4), dp(4));
        previous = icon(R.drawable.comic_back, "上一页", () -> turn(-1));
        next = icon(R.drawable.comic_back, "下一页", () -> turn(1));
        next.setRotation(180);
        bottom.addView(previous);
        seek = new SeekBar(host);
        seek.setMax(pages.size() - 1);
        seek.setContentDescription("阅读进度");
        seek.setProgressTintList(ColorStateList.valueOf(Ink.LIGHT_ACCENT));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF57575F));
        seek.setThumbTintList(ColorStateList.valueOf(Ink.LIGHT_ACCENT));
        bottom.addView(seek, new LinearLayout.LayoutParams(0, dp(48), 1));
        counter = text("", 14, Ink.LIGHT_ACCENT);
        counter.setMinWidth(dp(48));
        counter.setMaxWidth(dp(100));
        Ink.ripple(counter);
        counter.setGravity(Gravity.CENTER);
        counter.setTypeface(Typeface.DEFAULT_BOLD);
        counter.setPadding(dp(6), 0, dp(8), 0);
        counter.setOnClickListener(v -> catalog());
        bottom.addView(counter, new LinearLayout.LayoutParams(-2, dp(48)));
        bottom.addView(next);
        addView(bottom, new LayoutParams(-1, -2, Gravity.BOTTOM));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                if (user) updateLabels(progress);
            }
            public void onStopTrackingTouch(SeekBar bar) { show(bar.getProgress()); }
        });
        ViewCompat.setOnApplyWindowInsetsListener(this, (v, insets) -> {
            Insets safe = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            top.setPadding(safe.left + dp(12), safe.top + dp(6), safe.right + dp(12), dp(30));
            viewInsets = safe;
            ReaderChrome.layoutTray(this, bottom, safe, 16, tablet);
            layoutImage();
            return insets;
        });

        if (tablet) {
            OnLayoutChangeListener relayout = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (b - t != ob - ot) layoutImage();
            };
            top.addOnLayoutChangeListener(relayout);
            bottom.addOnLayoutChangeListener(relayout);
        }
        post(()->{
            if(isAttachedToWindow())com.wjnocal.novelreader.ComicTutorial.reader(
                    (ReaderActivity)host,this,seek,null,null,directory);
        });
        index = Math.max(0, Math.min(book.currentChapterIndex, pages.size() - 1));
        post(() -> { if (!decoder.isShutdown() && task == null) show(index); });
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private LinearLayout bar() {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private GradientDrawable rounded(int fill, int radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(radius));
        bg.setColor(fill);
        if (stroke != 0) bg.setStroke(dp(1), stroke);
        return bg;
    }

    private TextView text(String value, int size, int color) {
        TextView label = new TextView(getContext());
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setSingleLine();
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return label;
    }

    private ImageButton icon(int drawable, String name, Runnable tap) {
        ImageButton button = new ImageButton(host);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setImageResource(drawable);
        button.setContentDescription(name);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x35FFFFFF), null,
                rounded(Color.WHITE, 24, 0)));
        button.setOnClickListener(v -> tap.run());
        return button;
    }

    private void updateLabels(int page) {
        counter.setText(host.getString(R.string.page_count_progress, page + 1, pages.size()));
        caption.setText(host.getString(R.string.reader_current_position, pages.get(page).title,
                host.getString(R.string.reader_percentage, Math.round(100f * (page + 1) / pages.size()))));
    }

    private void toggleBars() {
        barsVisible = !barsVisible;
        ReaderChrome.visibility(top, barsVisible, -16, true);
        ReaderChrome.visibility(bottom, barsVisible, 18, true);
        layoutImage();
    }

    private void layoutImage() {
        if (!tablet || top == null || bottom == null) return;
        int above = barsVisible ? Math.max(top.getHeight() - dp(24), viewInsets.top + dp(56)) : 0;
        int below = barsVisible ? Math.max(bottom.getHeight(), dp(56)) + viewInsets.bottom + dp(20) : 0;
        int left = barsVisible ? viewInsets.left : 0;
        int right = barsVisible ? viewInsets.right : 0;
        LayoutParams params = (LayoutParams) image.getLayoutParams();
        if (params.leftMargin == left && params.topMargin == above
                && params.rightMargin == right && params.bottomMargin == below) return;
        params.setMargins(left, above, right, below);
        image.setLayoutParams(params);
    }

    private void catalog() {
        if (directory != null || decoder.isShutdown()) return;
        LinearLayout panel = Ink.column(host);
        Dialog sheet = Ink.sheetFrame(host, panel);
        directory = sheet;
        Ink.pad(panel, 10, 4, 10, 4);
        LinearLayout header = bar();
        header.setPadding(dp(8), 0, 0, dp(8));
        TextView title = Ink.text(host, "漫画目录", 19, Ink.TEXT, true);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView locate = Ink.text(host, "定位当前页", 14, Ink.ACCENT, true);
        Ink.ripple(locate);
        locate.setGravity(Gravity.CENTER);
        locate.setPadding(dp(12), 0, dp(12), 0);
        header.addView(locate, new LinearLayout.LayoutParams(-2, dp(48)));
        ImageButton close = icon(R.drawable.comic_close, "关闭目录", sheet::dismiss);
        close.setImageTintList(ColorStateList.valueOf(Ink.TEXT));
        Ink.ripple(close);
        header.addView(close);
        panel.addView(header);

        RecyclerView grid = new RecyclerView(host);
        int panelWidth = Math.min(dp(560), getWidth() - dp(20));
        int columns = Math.max(2, panelWidth / dp(112));
        GridLayoutManager layout = new GridLayoutManager(host, columns);
        grid.setLayoutManager(layout);
        int height = Math.min(dp(180), (panelWidth - dp(24)) * 4 / (3 * columns));
        PreviewAdapter previews = new PreviewAdapter(sheet, height);
        grid.setAdapter(previews);
        panel.addView(grid, new LinearLayout.LayoutParams(-1, (int) (getHeight() * .68f), 1));
        locate.setOnClickListener(v -> layout.scrollToPositionWithOffset(index, 0));
        layout.scrollToPositionWithOffset(index, 0);
        sheet.setOnDismissListener(d -> {
            grid.setAdapter(null);
            previews.worker.shutdownNow();
            directory = null;
        });
        sheet.show();
    }

    private final class PreviewHolder extends RecyclerView.ViewHolder {
        final FrameLayout cover = new FrameLayout(host);
        final ImageView picture = new ImageView(host);
        final TextView label = text("", 13, Ink.MUTED);
        final TextView badge = text("正在读", 11, Ink.WHITE);
        Future<?> pending;
        ChapterEntity bound;

        PreviewHolder(LinearLayout card, int height) {
            super(card);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(6), dp(5), dp(6), dp(10));
            cover.setPadding(dp(2), dp(2), dp(2), dp(2));
            card.addView(cover, new LinearLayout.LayoutParams(-1, height));
            Ink.ripple(card);
            TextView placeholder = text("暂无预览", 12, Ink.MUTED);
            placeholder.setGravity(Gravity.CENTER);
            cover.addView(placeholder, new LayoutParams(-1, -1));
            picture.setBackground(rounded(Color.TRANSPARENT, 9, 0));
            picture.setClipToOutline(true);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.addView(picture, new LayoutParams(-1, -1));
            badge.setBackground(rounded(Ink.FILL, 7, 0));
            badge.setPadding(dp(6), dp(3), dp(6), dp(3));
            LayoutParams tag = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            tag.setMargins(dp(5), 0, dp(5), dp(5));
            cover.addView(badge, tag);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(6), 0, 0);
            card.addView(label, new LinearLayout.LayoutParams(-1, -2));
        }

        void clear() {
            bound = null;
            if (pending != null) pending.cancel(true);
            picture.setImageDrawable(null);
            picture.setBackground(rounded(Color.TRANSPARENT, 9, 0));
        }
    }

    private final class PreviewAdapter extends RecyclerView.Adapter<PreviewHolder> {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final Dialog sheet;
        final int height;

        PreviewAdapter(Dialog sheet, int height) {
            this.sheet = sheet;
            this.height = height;
        }

        @Override public int getItemCount() { return pages.size(); }

        @Override public PreviewHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new PreviewHolder(new LinearLayout(host), height);
        }

        @Override public void onViewRecycled(PreviewHolder holder) { holder.clear(); }

        @Override public void onBindViewHolder(PreviewHolder holder, int page) {
            holder.clear();
            ChapterEntity chapter = pages.get(page);
            holder.bound = chapter;
            boolean current = page == index;
            holder.cover.setBackground(rounded(Ink.SURFACE, 11, current ? Ink.ACCENT : Ink.LINE));
            holder.itemView.setSelected(current);
            holder.badge.setVisibility(current ? VISIBLE : GONE);
            holder.label.setText(chapter.title);
            holder.label.setTextColor(current ? Ink.ACCENT : Ink.MUTED);
            holder.itemView.setOnClickListener(v -> {
                int selected = holder.getBindingAdapterPosition();
                if (selected == RecyclerView.NO_POSITION) return;
                sheet.dismiss();
                if (selected != index) show(selected);
            });
            holder.pending = worker.submit(() -> {
                try {
                    String ref = ReaderActivity.readText(new File(chapter.contentPath));
                    if (!ref.startsWith("image:")) return;
                    Bitmap preview = decode(ref.substring(6), 384, 100000);
                    if (preview == null) return;
                    host.runOnUiThread(() -> {
                        if (!worker.isShutdown() && holder.bound == chapter) {
                            holder.picture.setBackground(rounded(0xFF303138, 9, 0));
                            holder.picture.setImageBitmap(preview);
                        }
                        else preview.recycle();
                    });
                } catch (Exception | OutOfMemoryError ignored) {
                    // Keep the page label usable even if the preview cannot be decoded.
                }
            });
        }
    }

    void turn(int delta) { show(index + delta); }

    private void show(int page) {
        if (page < 0 || page >= pages.size() || decoder.isShutdown()) return;
        if (task != null) task.cancel(true);
        int ticket = ++generation;
        index = page;
        updateLabels(page);
        previous.setEnabled(page > 0);
        next.setEnabled(page < pages.size() - 1);
        previous.setAlpha(previous.isEnabled() ? 1f : .32f);
        next.setAlpha(next.isEnabled() ? 1f : .32f);
        seek.setProgress(page);

        image.setImageDrawable(null);
        bitmap = null;
        message.setText("加载中…");
        textPage.setVisibility(VISIBLE);
        textPage.scrollTo(0, 0);
        onPage.accept(page);
        task = decoder.submit(() -> {
            try {
                String ref = ReaderActivity.readText(new File(pages.get(page).contentPath));
                if (ref.startsWith("text:")) {
                    note(ticket, ref.substring(5));
                    return;
                }
                if (!ref.startsWith("image:")) throw new java.io.IOException();
                Bitmap picture = decode(ref.substring(6), 4096, 6000000);
                if (picture == null) throw new java.io.IOException();
                host.runOnUiThread(() -> {
                    if (ticket != generation) { picture.recycle(); return; }
                    textPage.setVisibility(GONE);
                    bitmap = picture;
                    image.setImageBitmap(picture);
                    reset();
                });
            } catch (Exception | OutOfMemoryError unavailable) {
                note(ticket, "此页图片无法读取，可继续翻页");
            }
        });
    }

    private void note(int ticket, String text) {
        host.runOnUiThread(() -> {
            if (ticket != generation) return;
            message.setText(text);
            if (!barsVisible) toggleBars();
        });
    }

    private Bitmap decode(String path, int edge, int pixels) throws Exception {
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream input = zip.getInputStream(entry)) {
                BitmapFactory.decodeStream(input, null, options);
            }
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while ((long) (options.outWidth / options.inSampleSize) * (options.outHeight / options.inSampleSize) > pixels
                    || Math.max(options.outWidth, options.outHeight) / options.inSampleSize > edge) {
                options.inSampleSize *= 2;
            }
            if (Thread.currentThread().isInterrupted()) return null;
            try (InputStream input = zip.getInputStream(entry)) {
                return BitmapFactory.decodeStream(input, null, options);
            }
        }
    }

    private void reset() {
        if (bitmap == null || image.getWidth() == 0 || image.getHeight() == 0) return;
        fit = ComicPageFit.smart(tablet, bitmap.getWidth(), bitmap.getHeight(), image.getWidth(), image.getHeight());
        scale = fit;
        x = y = 0;
        position();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (tablet && bottom != null) ReaderChrome.layoutTray(this, bottom, viewInsets, 16, true);
    }

    private void position() {
        float dx = image.getWidth() - bitmap.getWidth() * scale;
        float dy = image.getHeight() - bitmap.getHeight() * scale;
        x = dx >= 0 ? dx / 2 : Math.max(dx, Math.min(0, x));
        y = dy >= 0 ? dy / 2 : Math.max(dy, Math.min(0, y));
        matrix.setScale(scale, scale);
        matrix.postTranslate(x, y);
        image.setImageMatrix(matrix);
    }

    private void zoom(float factor, float focusX, float focusY) {
        if (bitmap == null || scale <= 0) return;
        float next = Math.max(fit, Math.min(fit * 5, scale * factor));
        x = focusX - (focusX - x) * next / scale;
        y = focusY - (focusY - y) * next / scale;
        scale = next;
        position();
    }

    @Override protected void scalePage(ScaleGestureDetector detector) {
        zoom(detector.getScaleFactor(), detector.getFocusX() - image.getLeft(), detector.getFocusY() - image.getTop());
    }

    @Override protected void zoomAt(float px, float py) {
        if (scale > fit) reset();
        else zoom(2.5f, px - image.getLeft(), py - image.getTop());
    }

    @Override protected void panPage(float dx, float dy) {
        if (bitmap == null) return;
        x -= dx;
        y -= dy;
        position();
    }

    @Override protected void flingPage(MotionEvent start, MotionEvent end, float vx, float vy) {
        if (scale > fit || Math.abs(vx) <= Math.abs(vy)
                || Math.abs(end.getX() - start.getX()) < dp(40)) return;
        turn(vx < 0 ? 1 : -1);
    }

    @Override protected void tapEdge(int direction) {
        turn(direction);
    }

    void close() {
        if (directory != null) directory.dismiss();
        generation++;
        decoder.shutdownNow();
        bitmap = null;
        image.setImageDrawable(null);
    }
}
