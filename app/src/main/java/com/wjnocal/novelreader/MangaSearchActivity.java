package com.wjnocal.novelreader;

import android.os.Bundle;
import android.app.AlertDialog;
import android.net.Uri;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import static com.wjnocal.novelreader.online.ComicSources.*;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;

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
    private ComicSources sources;
    private String selected = "", keyword = "", feed = "";
    private TextView selector;
    private LinearLayout actions;
    private volatile int generation;
    private int page;
    private final Set<String> more = new LinkedHashSet<>();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sources = new ComicSources(this);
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
        TextView source = Ink.text(this, "漫画源管理", 14, Ink.MUTED, false);
        source.setGravity(android.view.Gravity.CENTER);
        source.setOnClickListener(v -> new ComicSettings(this,sources,executor,this::reset).show());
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

        LinearLayout tools=Ink.row(this);
        selector=Ink.action(this,"全部来源 ▾",false,v->choose());
        tools.addView(selector, Ink.flex());
        tools.addView(Ink.action(this,"网页书签",false,v->ComicWeb.bookmarks(this)));
        tools.addView(Ink.action(this,"查更新",false,v->checkUpdates()));
        root.addView(tools);
        actions=Ink.row(this);
        root.addView(actions);
        status = Ink.text(this, "选择漫画来源", 14, Ink.MUTED, false);
        Ink.pad(status, 2, 14, 2, 10);
        root.addView(status);
        results = Ink.column(this);
        root.addView(results);
        loadMore = Ink.action(this, "加载更多", false, v -> loadMore());
        loadMore.setVisibility(View.GONE);
        Ink.pad(loadMore, 0, 10, 0, 10);
        root.addView(loadMore);
        reset();
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    private void checkUpdates() {
        ComicUpdates.check(this, executor, status);
    }

    private void choose() {
        List<String> ids=sources.sources(true);
        ids.add(0,"");
        String[] labels=new String[ids.size()];
        for (int i=0;i<labels.length;i++) labels[i]=name(ids.get(i));
        new AlertDialog.Builder(this).setTitle("选择来源").setItems(labels,(d,i)->{
            selected=ids.get(i);
            reset();
        }).show();
    }

    private void shortcut(String label, Runnable run) {
        TextView v=Ink.text(this,label,14,Ink.ACCENT,true);
        v.setGravity(android.view.Gravity.CENTER);
        v.setOnClickListener(view->run.run());
        Ink.ripple(v);
        actions.addView(v,new LinearLayout.LayoutParams(0,Ink.dp(this,44),1));
    }

    private void reset() {
        generation++;
        if (!sources.enabled(selected)) selected="";
        selector.setText(name(selected)+" ▾");
        actions.removeAllViews();
        results.removeAllViews();
        loadMore.setVisibility(View.GONE);
        if (sources.enabled(DEX) && (selected.isEmpty() || DEX.equals(selected))) {
            for(String label:new String[]{"推荐","排行","更新"}) shortcut(label,()->begin(label));
        }
        for(String key:sources.sources(true)) {
            if (!selected.isEmpty() && !key.equals(selected)) continue;
            if (PIX.equals(key)) shortcut("Pixiv",()->ComicWeb.pixiv(this,input()));
            if (ART.equals(key)) shortcut("画廊",this::art);
        }
        status.setText(sources.sources(true).isEmpty() ? "请先在漫画源管理中启用来源" :
                SERVER.equals(selected) ? "留空搜索可浏览个人书库" :
                BGM.equals(selected) ? "Bangumi 提供漫画资料和评分" :
                PIX.equals(selected) ? "输入标签或作者，在 Pixiv 官方网页浏览" :
                ART.equals(selected) ? (sources.hasArtToken()?"按标签查询 DeviantArt · 官网查看原作":"在 DeviantArt 官方网页浏览") :
                "搜索已启用的漫画源，网页来源点上方入口打开");
    }

    private String input() { return query.getText().toString().trim(); }

    private void art() {
        ComicWeb.open(this,"https://www.deviantart.com/search/deviations?q="+Uri.encode(input()));
    }

    private void search() {
        if (PIX.equals(selected)) { ComicWeb.pixiv(this,input()); return; }
        if (ART.equals(selected) && !sources.hasArtToken()) { art(); return; }
        if (input().isEmpty() && !SERVER.equals(selected)) {query.requestFocus();return;}
        begin("");
    }

    private void begin(String mode) {
        feed=mode;
        keyword=mode.isEmpty()?input():"";
        page=0;
        more.clear();
        results.removeAllViews();
        if (!feed.isEmpty()) more.add(DEX);
        else for(String key:sources.sources(true)) {
            if (!selected.isEmpty() && !selected.equals(key)) continue;
            if (key.equals(PIX) || (key.equals(ART) && !sources.hasArtToken())) {
                results.addView(Ink.action(this,"在 "+name(key)+" 网页搜索「"+keyword+"」",false,
                    v->{ if (PIX.equals(key)) ComicWeb.pixiv(this,keyword); else art(); }));
            } else more.add(key);
        }
        loadMore();
    }

    private void loadMore() {
        int token=++generation, current=page;
        String term=keyword, mode=feed;
        List<String> keys=new ArrayList<>(more);
        loadMore.setVisibility(View.GONE);
        if(keys.isEmpty()) {status.setText("选择网页来源继续");return;}
        status.setText("正在加载…");
        executor.execute(()->{
            List<ComicSource.Manga> found=new ArrayList<>();
            List<String> errors=new ArrayList<>(), next=new ArrayList<>();
            for (String key:keys) {
                if (Thread.currentThread().isInterrupted() || token!=generation) return;
                try {
                    List<ComicSource.Manga> items=sources.search(key,term,current,mode);
                    found.addAll(items);
                    if (items.size()>=20) next.add(key);
                } catch(Exception e) { String reason = ART.equals(key) && e instanceof java.io.IOException
                            && ("授权已过期".equals(e.getMessage()) || String.valueOf(e.getMessage()).matches("HTTP [0-9]+"))
                            ? e.getMessage() : "加载失败";
                    errors.add(name(key)+" "+reason); }
            }
            runOnUiThread(()->{
                if(token!=generation || isDestroyed() || isFinishing()) return;
                more.clear();
                more.addAll(next);
                page++;
                String title=mode.isEmpty()?"搜索":("推荐".equals(mode)?"评分推荐":"排行".equals(mode)?"关注排行":"最近更新");
                status.setText(title+" · 本页 "+found.size()+" 部  "+android.text.TextUtils.join(" · ",errors));
                loadMore.setVisibility(next.isEmpty()?View.GONE:View.VISIBLE);
                render(found);
            });
        });
    }

    private void render(List<ComicSource.Manga> found) {
        for (ComicSource.Manga manga : found) {
            LinearLayout card = Ink.column(this);
            card.setBackground(Ink.shape(this, Ink.SURFACE, 18));
            Ink.pad(card, 16, 14, 16, 14);
            TextView title = Ink.text(this, manga.title, 18, Ink.TEXT, true);
            card.addView(title);
            TextView meta = Ink.text(this, name(manga.source)+" · "+manga.author+(DEX.equals(manga.source)?" · "+languageText(manga):""), 13, Ink.MUTED, false);
            Ink.pad(meta, 0, 5, 0, 0);
            card.addView(meta);
            if (!manga.description.isEmpty()) {
                TextView description = Ink.text(this, manga.description, 13, Ink.MUTED, false);
                description.setMaxLines(2);
                description.setEllipsize(android.text.TextUtils.TruncateAt.END);
                Ink.pad(description, 0, 7, 0, 0);
                card.addView(description);
            }
            card.setOnClickListener(v -> {
                if (BGM.equals(manga.source) || ART.equals(manga.source)) ComicWeb.open(this,manga.webUrl);
                else startActivity(MangaDetailActivity.createIntent(this,manga.source,manga.id));
            });
            Ink.ripple(card);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.setMargins(0, 0, 0, Ink.dp(this, 10));
            results.addView(card, p);
        }
    }

    private String languageText(ComicSource.Manga manga) {
        if (manga.languages.contains("zh")) return "简体中文";
        if (manga.languages.contains("zh-hk")) return "繁体中文";
        return "中文章节";
    }

    @Override protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
