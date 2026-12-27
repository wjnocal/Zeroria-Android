package com.wjnocal.novelreader;

import android.os.Bundle;
import android.widget.*;
import com.wjnocal.novelreader.online.DiscoveryFilter;
import com.wjnocal.novelreader.online.MangaDexSource;
import android.net.Uri;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import static com.wjnocal.novelreader.online.ComicSources.*;
import android.text.InputType;
import android.view.View;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.view.inputmethod.InputMethodManager;
import android.text.TextUtils;
import android.app.Dialog;
import androidx.recyclerview.widget.RecyclerView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Search entry point for API-backed manga sources. */
public final class MangaSearchActivity extends AppCompatActivity {
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final List<java.util.concurrent.Future<?>> queries=new ArrayList<>();
    private EditText query;
    private RecyclerView results;
    private ComicGallery gallery;
    private PixivPanel pixivPanel;
    private TextView updates;
    private View loading;
    private View skeleton() {
        LinearLayout placeholders=Ink.column(this);
        Ink.pad(placeholders,16,6,16,0);
        placeholders.setContentDescription("正在加载漫画");
        View banner=new View(this);
        banner.setBackground(Ink.shape(this,Ink.SOFT,20));
        placeholders.addView(banner,Ink.size(this,-1,148));
        LinearLayout covers=Ink.row(this);
        Ink.pad(covers,0,16,0,0);
        for (int i=0;i<3;i++) {
            View cover=new View(this);
            cover.setBackground(Ink.shape(this,Ink.SURFACE,12));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,Ink.dp(this,146),1);
            if (i!=0) params.leftMargin=Ink.dp(this,9);
            covers.addView(cover,params);
        }
        placeholders.addView(covers);
        return placeholders;
    }

    private void loading(boolean show) {
        loading.clearAnimation();
        loading.setVisibility(show?View.VISIBLE:View.GONE);
        if (results!=null && pixivPanel.getVisibility()!=View.VISIBLE) results.setVisibility(show?View.GONE:View.VISIBLE);
        if(show) {
            android.view.animation.AlphaAnimation pulse=new android.view.animation.AlphaAnimation(.45f,1f);
            pulse.setDuration(640);
            pulse.setRepeatMode(android.view.animation.Animation.REVERSE);
            pulse.setRepeatCount(android.view.animation.Animation.INFINITE);
            loading.startAnimation(pulse);
        }
    }
    private ImageButton clear;
    private TextView status;
    private ComicSources sources;
    private String selected = "", keyword = "", feed = "";
    private TextView selector;
    private LinearLayout actions;
    private volatile int generation;
    private int page;
    private boolean onlyReadable,busy;
    private int shown;
    private void statusForSearch() {
        if (!busy || !onlyReadable) return;
        status.setText("正在核对可读目录 · 已确认 "+shown+" 部");
        status.setVisibility(View.VISIBLE);
    }
    private DiscoveryFilter filter=new DiscoveryFilter();
    private float pull;

    private final Set<String> more = new LinkedHashSet<>();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sources = new ComicSources(this);
        LinearLayout screen=Ink.screen(this, content(), 1);
        ViewCompat.setOnApplyWindowInsetsListener(screen,(v,insets)->{
            int system=WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();
            androidx.core.graphics.Insets safe=insets.getInsets(system | WindowInsetsCompat.Type.ime());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
            screen.getChildAt(1).setVisibility(insets.isVisible(WindowInsetsCompat.Type.ime())?View.GONE:View.VISIBLE);
            return insets;
        });
        setContentView(screen);
        Ink.bars(this);
        if (getIntent().getBooleanExtra("updates",false)) ComicUpdates.center(this);
        int related=getIntent().getIntExtra("genre",0);
        if (related>0 && related<DiscoveryFilter.GENRES.length && sources.enabled(DEX)) {
            selected=DEX;
            filter.choice[0]=related;
        }
        String pixivTerm=getIntent().getStringExtra("pixivTerm");
        if(pixivTerm!=null && sources.enabled(PIX)){
            selected=PIX;
            query.setText(pixivTerm);
        }
        reset();
    }

    private void filters() {
        LinearLayout box=Ink.column(this);
        Ink.pad(box,18,10,18,18);
        Dialog dialog=Ink.sheet(this,box);
        box.addView(Ink.text(this,"MangaDex 分类",22,Ink.TEXT,true));
        int[] menus=filter.choice.clone();
        TextView[] labels=new TextView[5];
        for(int i=0;i<menus.length;i++) {
            LinearLayout row=Ink.row(this);
            row.addView(Ink.text(this,DiscoveryFilter.FIELDS[i],15,Ink.MUTED,true),Ink.size(this,88,52));
            int field=i;
            String[] choices=DiscoveryFilter.OPTIONS[i];
            TextView menu=labels[i]=Ink.action(this,choices[menus[i]]+" ▾",false,null);
            menu.setOnClickListener(v->new android.app.AlertDialog.Builder(this).setTitle(DiscoveryFilter.FIELDS[field])
                    .setSingleChoiceItems(choices,menus[field],(d,n)->{
                        menus[field]=n; menu.setText(choices[n]+" ▾"); d.dismiss();
                    }).show());
            row.addView(menu,Ink.flex());
            box.addView(row);
        }
        LinearLayout actions=Ink.row(this);
        actions.addView(Ink.action(this,"重置",false,v->{ for(int i=0;i<5;i++){menus[i]=0; labels[i].setText(DiscoveryFilter.OPTIONS[i][0]+" ▾");} }),Ink.flex());
        actions.addView(Ink.action(this,"查看漫画",true,v->{
            dialog.dismiss();
            for (int i=0;i<menus.length;i++) filter.choice[i]=menus[i];
            selected=DEX;
            selector.setText(name(selected));
            begin(input().isEmpty()?"推荐":"");
        }),Ink.flex());
        box.addView(actions);
        dialog.show();
    }

    private ImageButton icon(int index, String label, Runnable action) {
        ImageButton button=new ImageButton(this);
        button.setImageDrawable(Ink.icon(this,index,Ink.TEXT,21));
        button.setBackground(null);
        int side=index==8?8:10;
        int vertical=index==8?12:index==10?13:12;
        Ink.pad(button,side,vertical,side,vertical);
        button.setContentDescription(label);
        button.setOnClickListener(v->action.run());
        Ink.ripple(button);
        return button;
    }

    private View content() {
        LinearLayout root=Ink.column(this);
        LinearLayout top=Ink.row(this);
        Ink.pad(top,4,4,6,4);
        top.addView(ComicUi.button(this,10,"返回",this::finish),Ink.size(this,48,48));
        TextView heading=Ink.text(this,"漫画",25,Ink.TEXT,true);
        top.addView(heading);
        selector=Ink.text(this,"",13,Ink.MUTED,false);
        selector.setMaxLines(1);
        selector.setEllipsize(TextUtils.TruncateAt.END);
        selector.setCompoundDrawables(null,null,Ink.icon(this,14,Ink.MUTED,14),null);
        selector.setCompoundDrawablePadding(Ink.dp(this,3));
        selector.setOnClickListener(v->choose());
        Ink.pad(selector,12,3,2,0);
        selector.setMinHeight(Ink.dp(this,48));
        selector.setBackground(Ink.shape(this,Ink.SOFT,18));
        selector.setTextColor(Ink.ACCENT);
        Ink.pad(selector,12,4,10,4);
        Ink.ripple(selector);
        LinearLayout scope=Ink.row(this);
        Ink.pad(scope,10,0,4,0);
        scope.addView(selector,Ink.size(this,-2,-2));
        top.addView(scope,Ink.flex());
        top.addView(ComicUi.button(this,7,"漫画工具",()->{
            ComicUi.Menu menu=new ComicUi.Menu(this,"漫画工具");
            menu.add(11,"网页书签",()->ComicWeb.bookmarks(this));
            menu.add(9,"查更新",this::checkUpdates);
            menu.show();
        }),Ink.size(this,48,48));
        top.addView(ComicUi.button(this,13,"漫画源管理",this::settings),Ink.size(this,48,48));
        root.addView(top);

        LinearLayout entry=Ink.row(this);
        entry.setBackground(Ink.shape(this,Ink.SURFACE,16));
        Ink.pad(entry,14,4,5,4);
        query=new EditText(this);
        query.setSingleLine(true);
        query.setTextColor(Ink.TEXT);
        query.setHintTextColor(Ink.MUTED);
        query.setTextSize(15);
        query.setInputType(InputType.TYPE_CLASS_TEXT);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setBackground(null);
        query.setPadding(0,0,0,0);
        query.setCompoundDrawables(Ink.icon(this,5,Ink.MUTED,19),null,null,null);
        query.setCompoundDrawablePadding(Ink.dp(this,9));
        query.setOnEditorActionListener((v,action,event)->{
            if(event==null || event.getAction()==android.view.KeyEvent.ACTION_UP) search();
            return true;
        });
        entry.addView(query,new LinearLayout.LayoutParams(0,Ink.dp(this,44),1));
        clear=icon(8,"清空搜索",()->{
            query.setText("");
            if (feed.isEmpty()) reset();
        });
        clear.setVisibility(View.GONE);
        query.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                clear.setVisibility(s.length()==0?View.GONE:View.VISIBLE);
            }
            public void afterTextChanged(android.text.Editable s) {}
        });
        entry.addView(clear,Ink.size(this,34,42));
        TextView submit=Ink.action(this,"搜索",true,v->search());
        submit.setBackground(Ink.shape(this, Ink.FILL,12));
        Ink.pad(submit,10,0,10,0);
        submit.setMinHeight(Ink.dp(this,48));
        submit.setMinWidth(Ink.dp(this,64));
        entry.addView(submit,Ink.size(this,-2,-2));
        LinearLayout.LayoutParams params=Ink.size(this,-1,-2);
        params.setMargins(Ink.dp(this,16),Ink.dp(this,6),Ink.dp(this,16),Ink.dp(this,6));
        root.addView(entry,params);

        HorizontalScrollView scroller=new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        actions=Ink.row(this);
        Ink.pad(actions,8,0,8,4);
        scroller.addView(actions);
        root.addView(scroller,Ink.size(this,-1,-2));
        pixivPanel=new PixivPanel(this,query,sources);
        pixivPanel.setVisibility(View.GONE);
        root.addView(pixivPanel,new LinearLayout.LayoutParams(-1,0,1));
        updates=notice(root);
        status=notice(root);
        loading=skeleton();
        loading(false);
        root.addView(loading,new LinearLayout.LayoutParams(-1,0,1));
        results=new RecyclerView(this);
        gallery=new ComicGallery(this,sources,results);
        results.addOnScrollListener(new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView r,int dx,int dy) {
                if (dy>0 && !busy && !more.isEmpty() && !r.canScrollVertically(1)) r.post(()->{
                    if (!busy && !more.isEmpty() && !r.canScrollVertically(1)) loadMore();
                });
            }
        });
        results.setOnTouchListener((v,event)->{
            switch(event.getActionMasked()){
                case 0: pull=v.canScrollVertically(-1)?-1:event.getY(); break;
                case 1:
                    if (pull>=0 && event.getY()-pull>Ink.dp(this,96) && !v.canScrollVertically(-1) && !busy) {
                        v.post(()->begin(feed));
                    }
                    pull=-1; break;
                case 3: pull=-1; break;
            }
            return false;
        });
        root.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        return root;
    }

    private TextView notice(LinearLayout root) {
        TextView text=Ink.text(this,"",13,Ink.MUTED,false);
        Ink.pad(text,14,10,14,10);
        text.setBackground(Ink.shape(this,Ink.SOFT,15));
        text.setMinHeight(Ink.dp(this,48));
        text.setVisibility(View.GONE);
        LinearLayout.LayoutParams layout=Ink.size(this,-1,-2);
        layout.setMargins(Ink.dp(this,16),Ink.dp(this,4),Ink.dp(this,16),Ink.dp(this,6));
        root.addView(text,layout);
        return text;
    }

    void dismissKeyboard() {
        query.clearFocus();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0);
    }

    private final androidx.activity.result.ActivityResultLauncher<android.content.Intent> manageSources=
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),r->{
                if(!selected.isEmpty() && !sources.enabled(selected))selected="";
                reset();
            });

    private void settings() {
        dismissKeyboard();
        manageSources.launch(new android.content.Intent(this,ComicSettingsActivity.class));
    }

    private void checkUpdates() {
        updates.setVisibility(View.VISIBLE);
        updates.setOnClickListener(v->updates.setVisibility(View.GONE));
        ComicUpdates.check(this,executor,updates);
    }

    private void choose() {
        dismissKeyboard();
        List<String> ids=sources.sources(true);
        ids.add(0,"");
        ComicUi.Menu menu=new ComicUi.Menu(this,"搜索范围");
        if(getIntent().getBooleanExtra("fromComicShelf",false))
            menu.add(5,"搜索漫画书架",()->{setResult(RESULT_OK);finish();});
        for(String id:ids) {
            String sub=id.isEmpty()?"聚合已启用的搜索来源":PIX.equals(id)?"漫画、插画与画师":
                    BGM.equals(id)?"资料与评分":ART.equals(id)&&!sources.hasArtToken()?"网页入口":"在线检索";
            ComicUi.option(menu.box,id.equals(selected)?23:1,name(id),sub,()->{
                menu.dialog.dismiss();
                selected=id;
                filter=new DiscoveryFilter();
                onlyReadable=false;
                reset();
            });
        }
        menu.add(13,"漫画源管理",this::settings);
        Dialog sheet=menu.dialog;
        sheet.show();
    }

    private void shortcut(String title, String mode, Runnable run) {
        boolean active=!mode.isEmpty() && mode.equals(feed);
        LinearLayout tab=Ink.column(this);
        tab.setGravity(Gravity.CENTER);
        TextView label=Ink.text(this,title,active?17:15,active?Ink.TEXT:Ink.MUTED,active);
        Ink.pad(label,10,0,10,0);
        if (mode.isEmpty()) {
            label.setCompoundDrawables(null,null,Ink.icon(this,15,Ink.ACCENT,14),null);
            label.setTextColor(Ink.ACCENT);
        }
        label.setMinHeight(Ink.dp(this,45));
        tab.addView(label,Ink.size(this,-2,-2));
        View mark=new View(this);
        if(active && !mode.isEmpty()) mark.setBackground(Ink.shape(this,Ink.ACCENT,2));
        tab.addView(mark,Ink.size(this,20,3));
        tab.setOnClickListener(v->{dismissKeyboard();run.run();});
        Ink.ripple(tab);
        actions.addView(tab);
    }

    private void tabs() {
        actions.removeAllViews();
        if(sources.enabled(DEX) && (selected.isEmpty() || DEX.equals(selected))) {
            for(String label:new String[]{"推荐","排行","更新"}) {
                shortcut(label.equals("排行")?"人气榜":label.equals("更新")?"最近更新":label,label,()->{
                    query.setText("");
                    filter.choice[4]=0;
                    begin(label);
                });
            }
        }
        if (sources.enabled(PIX) && selected.isEmpty()) shortcut("Pixiv","pixiv",()->{
            selected=PIX;
            onlyReadable=false;
            reset();
        });
        if (sources.enabled(DEX) && (selected.isEmpty()||DEX.equals(selected))) {
            shortcut(filter.active()?"分类 ✓":"分类","genres",this::filters);
            shortcut("完结","finished",()->{
                filter.choice[1]=2;
                query.setText("");
                begin("推荐");
            });
        }
        if(XKCD.equals(selected))shortcut("最新一期","latest",()->{query.setText("");begin("");});
        if (selected.isEmpty() || DEX.equals(selected) || SERVER.equals(selected)) {
            shortcut(onlyReadable?"可读 ✓":"仅可读","filter",()->{
                onlyReadable=!onlyReadable;
                if (feed.isEmpty() && input().isEmpty()) reset(); else begin(feed);
            });
        }
        if (actions.getChildCount()>0) actions.addView(new View(this),Ink.spacer());
        for(String key:sources.sources(true)) {
            if(!selected.isEmpty() && !key.equals(selected)) continue;

            if(ART.equals(key)) shortcut("画廊","",this::art);
        }
        actions.setVisibility(actions.getChildCount()==0?View.GONE:View.VISIBLE);
    }

    private void cancelQueries(){
        generation++;
        busy=false;
        for(java.util.concurrent.Future<?> job:queries) job.cancel(true);
        queries.clear();
    }

    private void reset() {
        cancelQueries();
        if(!sources.enabled(selected)) selected="";
        selector.setText(name(selected));
        selector.setContentDescription("搜索范围，"+name(selected));
        query.setHint(XKCD.equals(selected)?"输入期号，留空看最新":PIX.equals(selected)?"输入标签或作者":ART.equals(selected)?"输入标签":"搜索漫画作品");
        boolean pixOnly=PIX.equals(selected) || (selected.isEmpty() && sources.sources(true).equals(java.util.Collections.singletonList(PIX)));
        if(!pixOnly)pixivPanel.stop();
        pixivPanel.setVisibility(pixOnly?View.VISIBLE:View.GONE);
        results.setVisibility(pixOnly?View.GONE:View.VISIBLE);
        updates.setVisibility(View.GONE);
        status.setOnClickListener(null);
        if(pixOnly) {
            feed="";
            pixivPanel.search();
            gallery.reset("");
            loading(false);
            status.setVisibility(View.GONE);
            actions.setVisibility(View.GONE);
            return;
        }
        if(XKCD.equals(selected)){begin("");return;}
        if (sources.enabled(DEX) && (selected.isEmpty() || DEX.equals(selected))) {
            begin("推荐");
            return;
        }
        feed="";
        gallery.reset(feed);
        loading(false);
        tabs();
        status.setVisibility(View.VISIBLE);
        if(sources.sources(true).isEmpty()) status.setOnClickListener(v->settings());
        status.setText(sources.sources(true).isEmpty()?"还没有启用漫画源，点此选择来源":
                SERVER.equals(selected)?"直接搜索可浏览个人书库":
                BGM.equals(selected)?"输入书名查看 Bangumi 资料与评分":
                PIX.equals(selected)?"点 Pixiv 浏览榜单，或输入标签与作者":
                ART.equals(selected)?"输入标签检索作品":"选择来源或输入关键词");
    }

    void open(ComicSource.Manga manga) {
        if (manga.editions.isEmpty()) {openEdition(manga);return;}
        List<ComicSource.Manga> editions=new ArrayList<>(manga.editions);
        editions.add(0,manga);
        List<String> order=sources.sources(true);
        editions.sort(java.util.Comparator.comparingInt(m->priority(order,m.source)));
        String[] names=new String[editions.size()];
        for (int i=0;i<names.length;i++) {
            ComicSource.Manga work=editions.get(i);
            names[i]=name(work.source)+(BGM.equals(work.source)?" · 作品资料":" · 章节目录")+
                    (work.title.equals(manga.title)?"":"\n"+work.title);
        }
        new android.app.AlertDialog.Builder(this).setTitle(manga.title).setItems(names,(d,i)->openEdition(editions.get(i))).show();
    }

    private void openEdition(ComicSource.Manga manga) {
        if(BGM.equals(manga.source) || ART.equals(manga.source)) ComicWeb.open(this,manga.webUrl);
        else {
            if (DEX.equals(manga.source) && filter.choice[3]>0)
                getSharedPreferences("comic_sources",0).edit().putInt("language."+manga.source+"."+manga.id,
                        new int[]{0,0,1,3,4}[filter.choice[3]]).apply();
            android.content.Intent intent=MangaDetailActivity.createIntent(this,manga.source,manga.id);
            if(PIX.equals(manga.source))intent.putExtra("pixivAvatar",manga.avatar);
            startActivity(intent);
        }
    }

    private String input() { return query.getText().toString().trim(); }

    private void art() {
        ComicWeb.open(this,"https://www.deviantart.com/search/deviations?q="+Uri.encode(input()));
    }

    private void search() {
        if (pixivPanel.getVisibility()==View.VISIBLE) { dismissKeyboard(); pixivPanel.search(); return; }
        if (ART.equals(selected) && !sources.hasArtToken()) { dismissKeyboard(); art(); return; }
        if(XKCD.equals(selected) && !input().isEmpty() && !input().matches("[1-9][0-9]{0,6}")){
            query.setError("请输入数字期号");return;
        }
        if (input().isEmpty() && !SERVER.equals(selected) && !XKCD.equals(selected)) {
            query.requestFocus();
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(query,InputMethodManager.SHOW_IMPLICIT);
            return;
        }
        dismissKeyboard();
        begin("");
    }

    private void begin(String mode) {
        cancelQueries();
        feed=mode;
        keyword=mode.isEmpty()?input():"";
        page=0;
        shown=0;
        more.clear();
        gallery.reset(mode);
        results.scrollToPosition(0);
        updates.setVisibility(View.GONE);
        tabs();
        if (!feed.isEmpty()) more.add(DEX);
        else for(String key:sources.sources(true)) {
            if (onlyReadable && !readable(key)) continue;
            if (!selected.isEmpty() && !selected.equals(key)) continue;
            if (!key.equals(PIX) && (!key.equals(ART) || sources.hasArtToken())) more.add(key);
        }
        loadMore();
    }

    void loadMore() {
        int token=++generation, current=page;
        List<String> keys=new ArrayList<>(more);
        gallery.hideMore();
        status.setOnClickListener(null);
        status.setVisibility(View.GONE);
        if(keys.isEmpty()) {
            loading(false);
            status.setVisibility(View.VISIBLE);
            status.setText(!sources.sources(true).isEmpty()?"选择网页来源继续":"请先启用漫画源");
            return;
        }
        loading(current==0);
        if(current>0) {
            status.setText("加载更多…");
            status.setVisibility(View.VISIBLE);
        }
        busy=true;
        statusForSearch();
        more.clear();
        request(keys,token,current);
    }

    private void request(List<String> keys,int token,int current) {
        DiscoveryFilter options=filter.copy();
        boolean verify=onlyReadable;
        String term=keyword,mode=feed;
        List<String> errors=new ArrayList<>(),retry=new ArrayList<>();
        int[] pending={keys.size()};
        long start=android.os.SystemClock.elapsedRealtime();
        queries.clear();
        for (String key:keys) queries.add(executor.submit(()->{
            if (token!=generation) return;
            List<ComicSource.Manga> batch=new ArrayList<>();
            boolean next=false;
            String failure="";
            try {
                List<ComicSource.Manga> items=DEX.equals(key)?
                    new MangaDexSource().find(term,current,mode,options):sources.search(key,term,current,mode);
                next=items.size()>=20;
                long ms=android.os.SystemClock.elapsedRealtime()-start;
                getSharedPreferences("comic_sources",0).edit().putLong("latency."+key,ms).apply();
                for(ComicSource.Manga m:items) {
                    if (token!=generation || Thread.currentThread().isInterrupted()) return;
                    com.wjnocal.novelreader.online.ComicMetadata.enrich(this,m,false);
                    if(!verify) batch.add(m);
                    else if(readable(key)) {
                        try {
                            int lang=options.choice[3]>0?new int[]{0,0,1,3,4}[options.choice[3]]:
                                    com.wjnocal.novelreader.online.ChapterCatalog.mode(this,m.source,m.id);
                            if(!com.wjnocal.novelreader.online.ChapterCatalog.readable(
                                    com.wjnocal.novelreader.online.ChapterCatalog.load(sources.reader(key),m.id,lang,false))) continue;
                            m.verified=true;
                            runOnUiThread(()->{
                                if(token!=generation || isDestroyed())return;
                                loading(false);
                                shown++;
                                statusForSearch();
                                gallery.append(java.util.Collections.singletonList(m),false);
                            });
                        } catch(Exception error) { failure="部分目录未能验证"; }
                    }
                }
            } catch(Exception e) {
                String reason=e.getMessage();
                failure="授权已过期".equals(reason)?"授权已过期":
                    reason!=null && reason.matches("HTTP [0-9]+")?reason:
                    e instanceof java.net.UnknownHostException?"域名解析失败":
                    e instanceof javax.net.ssl.SSLException?"安全连接失败":
                    e instanceof java.io.InterruptedIOException?"连接超时":
                    e instanceof org.json.JSONException?"响应格式异常":"加载失败";
                getSharedPreferences("comic_sources",0).edit().putLong("latency."+key,-1).apply();
            }
            boolean hasNext=next;
            String issue=failure;
            runOnUiThread(()->{
                if(token!=generation || isDestroyed() || isFinishing())return;
                if (hasNext) more.add(key);
                if(!issue.isEmpty()){errors.add(name(key)+" "+issue); retry.add(key);}
                if(!batch.isEmpty()) {
                    gallery.append(batch,false);
                    loading(false);
                }
                if(--pending[0]>0) return;
                busy=false;
                page=current+1;
                loading(false);
                status.setVisibility(View.GONE);
                boolean empty=gallery.getItemCount()==0;
                gallery.append(java.util.Collections.emptyList(),!more.isEmpty());
                if(!errors.isEmpty() || empty) {
                    status.setVisibility(View.VISIBLE);
                    status.setText(errors.isEmpty()?(more.isEmpty()?(verify?"未找到可读章节，关闭「仅可读」可查看原站资料":"没有找到作品，试试其他关键词或放宽筛选"):"本页无符合条件的作品，可继续加载"):
                            TextUtils.join(" · ",errors)+"，点此重试失败来源");
                    status.setOnClickListener(errors.isEmpty()?null:v->{
                        if (busy || token!=generation) return;
                        busy=true;
                        gallery.hideMore();
                        status.setText("正在重试…");
                        request(retry,++generation,current);
                    });
                }
            });
        }));
    }

    @Override protected void onRestart() {
        super.onRestart();
        gallery.refreshRecent();
    }

    @Override protected void onDestroy() {
        cancelQueries();
        loading(false);
        pixivPanel.close();
        gallery.close();
        executor.shutdownNow();
        super.onDestroy();
    }
}
