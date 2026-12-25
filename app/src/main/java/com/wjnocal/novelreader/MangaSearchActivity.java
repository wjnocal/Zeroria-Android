package com.wjnocal.novelreader;

import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.online.MangaDexSource;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Search entry point for API-backed manga sources. */
public final class MangaSearchActivity extends AppCompatActivity {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private EditText query;
    private LinearLayout results;
    private TextView status;
    private TextView loadMore;
    private String lastQuery = "";
    private int offset;
    private boolean loading;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(Ink.screen(this, content(), 1));
        Ink.bars(this);
    }

    private View content() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = Ink.column(this);
        root.setBackgroundColor(Ink.PAPER);
        Ink.pad(root, 16, 18, 16, 18);

        LinearLayout top = Ink.row(this);
        TextView back = Ink.text(this, "‹ 返回", 15, Ink.ACCENT, true);
        back.setOnClickListener(v -> finish());
        top.addView(back, Ink.size(this, 74, 44));
        TextView title = Ink.text(this, "漫画", 30, Ink.TEXT, true);
        top.addView(title, Ink.flex());
        TextView source = Ink.text(this, "MangaDex", 13, Ink.MUTED, false);
        source.setGravity(android.view.Gravity.CENTER);
        top.addView(source, Ink.size(this, 88, 44));
        root.addView(top);

        LinearLayout entry = Ink.row(this);
        entry.setBackground(Ink.shape(this, Ink.SURFACE, 22));
        Ink.pad(entry, 0, 4, 5, 4);
        query = new EditText(this);
        query.setSingleLine(true);
        query.setHint("搜索漫画标题");
        query.setTextColor(Ink.TEXT);
        query.setHintTextColor(Ink.MUTED);
        query.setTextSize(16f);
        query.setInputType(InputType.TYPE_CLASS_TEXT);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setBackground(null);
        query.setPadding(Ink.dp(this, 16), 0, Ink.dp(this, 8), 0);
        query.setOnEditorActionListener((v, action, event) -> {
            search();
            return true;
        });
        entry.addView(query, Ink.flex());
        TextView search = Ink.action(this, "搜索", true, v -> search());
        entry.addView(search, Ink.size(this, 78, 42));
        root.addView(entry, new LinearLayout.LayoutParams(-1, Ink.dp(this, 54)));

        status = Ink.text(this, "支持 MangaDex 公开 API，默认查找中文章节。", 14, Ink.MUTED, false);
        Ink.pad(status, 2, 14, 2, 10);
        root.addView(status);
        results = Ink.column(this);
        root.addView(results);
        loadMore = Ink.action(this, "加载更多", false, v -> loadMore());
        loadMore.setVisibility(View.GONE);
        Ink.pad(loadMore, 0, 10, 0, 10);
        root.addView(loadMore);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    private void search() {
        String value = query.getText().toString().trim();
        if (value.isEmpty()) {
            query.requestFocus();
            return;
        }
        lastQuery = value;
        offset = 0;
        loadPage(false);
    }

    private void loadMore() {
        if (lastQuery.isEmpty()) return;
        offset += 20;
        loadPage(true);
    }

    private void loadPage(boolean append) {
        if (loading) return;
        loading = true;
        status.setText(append ? "正在加载更多…" : "正在搜索…");
        if (!append) results.removeAllViews();
        String request = lastQuery;
        int requestOffset = offset;
        executor.execute(() -> {
            try {
                List<MangaDexSource.Manga> found = MangaDexSource.search(request, requestOffset);
                runOnUiThread(() -> render(found, append));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    loading = false;
                    if (append) offset = Math.max(0, offset - 20);
                    status.setText("搜索失败，请稍后重试");
                    Toast.makeText(this, e.getMessage() == null ? "MangaDex 暂时不可用" : e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void render(List<MangaDexSource.Manga> found, boolean append) {
        loading = false;
        if (!append) results.removeAllViews();
        if (!append && found.isEmpty()) status.setText("没有找到中文章节可用的作品");
        else status.setText(append ? "已加载更多结果" : "找到 " + found.size() + " 部作品");
        loadMore.setVisibility(found.size() >= 20 ? View.VISIBLE : View.GONE);
        for (MangaDexSource.Manga manga : found) {
            LinearLayout card = Ink.column(this);
            card.setBackground(Ink.shape(this, Ink.SURFACE, 18));
            Ink.pad(card, 16, 14, 16, 14);
            TextView title = Ink.text(this, manga.title, 18, Ink.TEXT, true);
            card.addView(title);
            TextView meta = Ink.text(this, manga.author + "  ·  " + languageText(manga), 13, Ink.MUTED, false);
            Ink.pad(meta, 0, 5, 0, 0);
            card.addView(meta);
            if (!manga.description.isEmpty()) {
                TextView description = Ink.text(this, manga.description, 13, Ink.MUTED, false);
                description.setMaxLines(2);
                description.setEllipsize(android.text.TextUtils.TruncateAt.END);
                Ink.pad(description, 0, 7, 0, 0);
                card.addView(description);
            }
            card.setOnClickListener(v -> startActivity(MangaDetailActivity.createIntent(this, manga.id)));
            Ink.ripple(card);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.setMargins(0, 0, 0, Ink.dp(this, 10));
            results.addView(card, p);
        }
    }

    private String languageText(MangaDexSource.Manga manga) {
        if (manga.languages.contains("zh")) return "简体中文";
        if (manga.languages.contains("zh-hk")) return "繁体中文";
        return "中文章节";
    }

    @Override protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
