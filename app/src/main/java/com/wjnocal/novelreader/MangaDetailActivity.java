package com.wjnocal.novelreader;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.MangaReaderActivity;
import com.wjnocal.novelreader.online.MangaShelf;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MangaDetailActivity extends AppCompatActivity {
    private static final String EXTRA_ID = "manga_id";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private ComicSource.Manga manga;
    private List<ComicSource.Chapter> chapters;
    private boolean opening;

    public static Intent createIntent(Context context, String source, String id) {
        return new Intent(context, MangaDetailActivity.class).putExtra("source", source).putExtra(EXTRA_ID, id);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(Ink.screen(this, createContent(), 1));
        Ink.bars(this);
        load();
    }

    private View createContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = Ink.column(this);
        content.setBackgroundColor(Ink.PAPER);
        Ink.pad(content, 16, 18, 16, 18);
        TextView back = Ink.text(this, "‹ 返回漫画搜索", 15, Ink.ACCENT, true);
        back.setOnClickListener(v -> finish());
        content.addView(back, Ink.size(this, -1, 44));
        content.addView(Ink.text(this, "正在读取作品…", 20, Ink.TEXT, true));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    private void load() {
        String id = getIntent().getStringExtra(EXTRA_ID);
        if (id == null || id.trim().isEmpty()) {
            finish();
            return;
        }
        executor.execute(() -> {
            try {
                ComicSource source = new ComicSources(this).reader(getIntent().getStringExtra("source"));
                ComicSource.Manga loaded = source.detail(id);
                List<ComicSource.Chapter> loadedChapters = source.directory(id);
                ComicSource.Manga finalLoaded = loaded;
                List<ComicSource.Chapter> finalChapters = loadedChapters;
                runOnUiThread(() -> render(finalLoaded, finalChapters));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    content.removeAllViews();
                    content.addView(Ink.action(this, "重试", false, v -> load()));
                    content.addView(Ink.text(this, "读取失败", 22, Ink.TEXT, true));
                    content.addView(Ink.text(this, e.getMessage() == null ? "漫画源暂时不可用" : e.getMessage(), 15, Ink.MUTED, false));
                });
            }
        });
    }

    private void render(ComicSource.Manga loaded, List<ComicSource.Chapter> loadedChapters) {
        manga = loaded;
        chapters = loadedChapters;
        content.removeAllViews();
        TextView back = Ink.text(this, "‹ 返回漫画搜索", 15, Ink.ACCENT, true);
        back.setOnClickListener(v -> finish());
        content.addView(back, Ink.size(this, -1, 44));
        content.addView(Ink.text(this, loaded.title, 27, Ink.TEXT, true));
        content.addView(Ink.text(this, loaded.author + "  ·  " + ComicSources.name(loaded.source), 14, Ink.MUTED, false));
        if (!loaded.description.isEmpty()) {
            TextView description = Ink.text(this, loaded.description, 14, Ink.TEXT, false);
            description.setLineSpacing(Ink.dp(this, 3), 1f);
            Ink.pad(description, 0, 14, 0, 14);
            content.addView(description);
        }
        TextView save = Ink.action(this, "收藏到书架", true, v -> open(-1));
        Ink.pad(save, 0, 4, 0, 12);
        if (!chapters.isEmpty()) content.addView(save);
        content.addView(Ink.text(this, "章节目录 · " + chapters.size() + " 话", 20, Ink.TEXT, true));
        if (chapters.isEmpty()) {
            content.addView(Ink.text(this, "暂无可读章节", 15, Ink.MUTED, false));
            return;
        }
        for (int i = 0; i < chapters.size(); i++) {
            final int index = i;
            ComicSource.Chapter chapter = chapters.get(i);
            String label = (chapter.volume.isEmpty() ? "" : "卷 " + chapter.volume + "  ·  ") + (chapter.title.isEmpty() ? "第 " + (i + 1) + " 话" : chapter.title);
            if (!chapter.group.isEmpty()) label += "\n" + chapter.group;
            TextView row = Ink.text(this, label, 15, chapter.unavailable ? Ink.MUTED : Ink.TEXT, false);
            row.setSingleLine(false);
            Ink.pad(row, 14, 12, 14, 12);
            row.setBackground(Ink.shape(this, Ink.SURFACE, 14));
            row.setEnabled(!chapter.unavailable);
            if (chapter.unavailable) row.setText(label + "\n暂不可用");
            else row.setOnClickListener(v -> open(index));
            content.addView(row, new LinearLayout.LayoutParams(-1, -2));
            if (i < chapters.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(Ink.LINE);
                content.addView(divider, Ink.size(this, -1, 1));
            }
        }
    }

    private void open(int chapterIndex) {
        if (opening || manga == null || chapters == null || chapters.isEmpty()) return;
        opening = true;
        executor.execute(() -> {
            try {
                long bookId = MangaShelf.save(this, manga, chapters);
                runOnUiThread(() -> {
                    opening = false;
                    if (!isFinishing() && !isDestroyed()) {
                        startActivity(MangaReaderActivity.createIntent(this, bookId, chapterIndex));
                    }
                });
                MangaShelf.downloadCover(getApplicationContext(), bookId, manga.coverUrl);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    opening = false;
                    Toast.makeText(this, "收藏失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    @Override protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
