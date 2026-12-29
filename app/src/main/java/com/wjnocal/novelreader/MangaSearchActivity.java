package com.wjnocal.novelreader;

import android.os.Bundle;
import android.widget.*;
import com.wjnocal.novelreader.online.DiscoveryFilter;
import com.wjnocal.novelreader.online.MangaDexSource;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import static com.wjnocal.novelreader.online.ComicSources.*;
import android.text.InputType;
import android.view.View;
import android.view.MotionEvent;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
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
    private boolean tablet;
    private View skeleton() {
        LinearLayout placeholders=Ink.column(this);
        if (tablet) Ink.pad(placeholders, 0, 6, 0, 0);
        else Ink.pad(placeholders,16,6,16,0);
        placeholders.setContentDescription("正在加载漫画");
        View banner=new View(this);
        banner.setBackground(Ink.shape(this,Ink.SOFT,20));
        if (results instanceof TabletComicGrid) {
            LinearLayout.LayoutParams lp = Ink.size(this, -1, 158);
            lp.leftMargin = lp.rightMargin = Ink.dp(this, 16);
            placeholders.addView(banner, lp);
            placeholders.addView(((TabletComicGrid) results).placeholders(false));
            return placeholders;
        }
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
        boolean loaded=loading.getVisibility()==View.VISIBLE && !show;
        ComicUi.loading(loading,show);
        if (results!=null && pixivPanel.getVisibility()!=View.VISIBLE) {
            results.setVisibility(show?View.GONE:View.VISIBLE);
            if (loaded) Ink.reveal(results);
        }
    }
    private ImageButton clear;
    private TextView status;
    private ComicSources sources;
    private String selected = "", keyword = "", feed = "";
    private TextView selector;
    private android.view.ViewGroup actions;
    private boolean keyboardVisible;
    private volatile int generation;
    private int page;
    private boolean onlyReadable,busy;
    private int shown;
    private void statusForSearch() {
        if (!busy || !onlyReadable) return;
        status.setText(getString(R.string.comic_search_readable, shown));
        status.setVisibility(View.VISIBLE);
    }
    private DiscoveryFilter filter=new DiscoveryFilter();

    private final Set<String> more = new LinkedHashSet<>();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tablet = TabletLayout.enabled(this);
        sources = new ComicSources(this);
        LinearLayout screen=Ink.screen(this, content(), 1);
        ViewCompat.setOnApplyWindowInsetsListener(screen,(v,insets)->{
            int system=WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();
            androidx.core.graphics.Insets safe=insets.getInsets(system | WindowInsetsCompat.Type.ime());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
            keyboardVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            screen.getChildAt(1).setVisibility(keyboardVisible ? View.GONE : View.VISIBLE);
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
        ComicUi.Menu sheet=new ComicUi.Menu(this,"MangaDex 分类");
        int[] menus=filter.choice.clone();
        TextView[] labels=new TextView[menus.length];
        for(int i=0;i<menus.length;i++) {
            int field=i;
            String[] choices=DiscoveryFilter.OPTIONS[i];
            LinearLayout line=ComicUi.option(sheet.box,-1,DiscoveryFilter.FIELDS[i],"",null);
            TextView menu=labels[i]=Ink.text(this,choices[menus[i]],15,Ink.ACCENT,true);
            menu.setCompoundDrawables(null,null,Ink.icon(this,14,Ink.ACCENT,16),null);
            menu.setCompoundDrawablePadding(Ink.dp(this,6));
            line.addView(menu);
            line.setOnClickListener(v->Ink.alert(this).setTitle(DiscoveryFilter.FIELDS[field])
                    .setSingleChoiceItems(choices,menus[field],(d,n)->{
                        menus[field]=n; menu.setText(choices[n]); d.dismiss();
                    }).show());
            Ink.ripple(line);
        }
        TextView reset=Ink.action(this,"重置",false,v->{
            for(int i=0;i<menus.length;i++){menus[i]=0;labels[i].setText(DiscoveryFilter.OPTIONS[i][0]);}
        });
        TextView apply=Ink.action(this,"查看漫画",true,v->{
            sheet.dialog.dismiss();
            System.arraycopy(menus,0,filter.choice,0,menus.length);
            selected=DEX;
            updateSelector();
            begin(input().isEmpty()?"推荐":"");
        });
        LinearLayout row=Ink.actionRow(reset,apply);
        Ink.pad(row,0,14,0,0);
        sheet.body.addView(row);
        sheet.show();
    }

    private void updateSelector(){
        selector.setText(name(selected));
        selector.setContentDescription("搜索范围，"+name(selected));
    }

    // Move the same controls beside the results when height is scarce. Keep the running
    // search, source filters, input selection and both RecyclerViews alive during resizing.
    private View searchLayout(LinearLayout controls, FrameLayout pages, View title) {
        ScrollView tools = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // Large type and long artist profiles must leave room for scrolling results.
                if (MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                    heightSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightSpec) * 2 / 3,
                            MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        tools.addView(controls);
        LinearLayout layout = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int w = MeasureSpec.getSize(widthSpec);
                int h = MeasureSpec.getSize(heightSpec);
                // Opening the keyboard changes height but not the available column width.
                boolean split = tablet ? w >= Ink.dp(getContext(), 840)
                        : w >= Ink.dp(getContext(), 660) && h <= Ink.dp(getContext(), 520);
                if (tablet) {
                    boolean typing = !split && keyboardVisible && h < Ink.dp(getContext(), 420);
                    title.setVisibility(typing ? GONE : VISIBLE);
                }
                setOrientation(split ? HORIZONTAL : VERTICAL);
                LayoutParams header = (LayoutParams) tools.getLayoutParams();
                int side = tablet ? Math.min(Ink.dp(getContext(), 388), Math.max(Ink.dp(getContext(), 336), w / 3))
                        : Math.min(Ink.dp(getContext(), 388), w / 2);
                header.width = split ? side : LayoutParams.MATCH_PARENT;
                header.height = split ? LayoutParams.MATCH_PARENT : LayoutParams.WRAP_CONTENT;
                LayoutParams body = (LayoutParams) pages.getLayoutParams();
                body.width = split ? 0 : LayoutParams.MATCH_PARENT;
                body.height = split ? LayoutParams.MATCH_PARENT : 0;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        layout.setBaselineAligned(false);
        layout.addView(tools, new LinearLayout.LayoutParams(-1, -2));
        layout.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
        return layout;
    }

    private View content() {
        LinearLayout root=Ink.column(this);
        FrameLayout pages = new FrameLayout(this);
        LinearLayout top=Ink.row(this);
        Ink.pad(top,4,4,6,4);
        top.addView(ComicUi.button(this,10,"返回",this::finish),Ink.size(this,48,48));
        TextView heading=Ink.text(this,"漫画",25,Ink.TEXT,true);
        top.addView(heading);
        selector=Ink.text(this,"",14,Ink.ACCENT,true);
        selector.setMaxLines(1);
        selector.setEllipsize(TextUtils.TruncateAt.END);
        selector.setCompoundDrawables(null,null,Ink.icon(this,14,Ink.ACCENT,16),null);
        selector.setCompoundDrawablePadding(Ink.dp(this,4));
        selector.setOnClickListener(v->choose());
        selector.setMinHeight(Ink.dp(this,48));
        Ink.pad(selector,10,4,6,4);
        Ink.ripple(selector);
        LinearLayout scope=Ink.row(this);
        Ink.pad(scope,2,0,2,0);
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
        entry.setBackground(Ink.card(this,18));
        Ink.pad(entry,14,4,5,4);
        query=new EditText(this);
        query.setSingleLine(true);
        query.setTextColor(Ink.TEXT);
        query.setHintTextColor(Ink.MUTED);
        query.setTextSize(16);
        query.setInputType(InputType.TYPE_CLASS_TEXT);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                | (tablet ? android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI : 0));
        query.setBackground(null);
        query.setPadding(0,0,0,0);
        query.setCompoundDrawables(Ink.icon(this,5,Ink.MUTED,19),null,null,null);
        query.setCompoundDrawablePadding(Ink.dp(this,9));
        query.setOnEditorActionListener((v,action,event)->{
            if(event==null || event.getAction()==android.view.KeyEvent.ACTION_UP) search();
            return true;
        });
        query.setMinHeight(Ink.dp(this,48));
        query.setOnFocusChangeListener((v,focused)->{
            android.graphics.drawable.GradientDrawable outline=Ink.card(this,18);
            if(focused)outline.setStroke(Ink.dp(this,1.5f),Ink.ACCENT);
            entry.setBackground(outline);
        });
        entry.addView(query,Ink.flex());
        clear=ComicUi.button(this,8,"清空搜索",()->{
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
        entry.addView(clear,Ink.size(this,48,48));
        TextView submit=Ink.action(this,"搜索",true,v->search());
        Ink.pad(submit,10,0,10,0);
        submit.setMinHeight(Ink.dp(this,48));
        submit.setMinWidth(Ink.dp(this,64));
        entry.addView(submit,Ink.size(this,-2,-2));
        LinearLayout.LayoutParams params=Ink.size(this,-1,-2);
        params.setMargins(Ink.dp(this,16),Ink.dp(this,6),Ink.dp(this,16),Ink.dp(this,6));
        root.addView(entry,params);

        FrameLayout shortcuts;
        if (tablet) {
            // The side panel has room for a second line. Keep all filters discoverable.
            shortcuts = new FrameLayout(this);
            com.google.android.material.chip.ChipGroup group = new com.google.android.material.chip.ChipGroup(this);
            group.setSingleLine(false);
            group.setChipSpacing(0);
            actions = group;
        } else {
            HorizontalScrollView scroller = new HorizontalScrollView(this);
            scroller.setHorizontalScrollBarEnabled(false);
            scroller.setFillViewport(true);
            shortcuts = scroller;
            actions = Ink.row(this);
        }
        Ink.pad(actions,8,0,8,6);
        shortcuts.addView(actions);
        root.addView(shortcuts,Ink.size(this,-1,-2));
        pixivPanel=new PixivPanel(this,query,sources);
        pixivPanel.setActive(false);
        root.addView(pixivPanel.header());
        pages.addView(pixivPanel);
        updates=notice(root);
        status=notice(root);
        results = tablet ? new TabletComicGrid(this, 11) : new RecyclerView(this);
        loading=skeleton();
        loading(false);
        pages.addView(loading);
        gallery=new ComicGallery(this,sources,results);
        results.addOnScrollListener(new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView r,int dx,int dy) {
                if (dy>0 && !busy && !more.isEmpty() && !r.canScrollVertically(1)) r.post(()->{
                    if (!busy && !more.isEmpty() && !r.canScrollVertically(1)) loadMore();
                });
            }
        });
        Runnable refresh = () -> {
            if (results.isShown() && !busy) begin(feed);
        };
        ViewCompat.addAccessibilityAction(results, getString(R.string.accessible_manga_refresh), (v, args) -> {
            if (busy) return false;
            refresh.run();
            return true;
        });
        // Observe the pull without taking clicks or scrolling away from RecyclerView.
        results.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            private float pull = -1;

            @Override public boolean onInterceptTouchEvent(RecyclerView rv, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        pull = rv.canScrollVertically(-1) ? -1 : event.getY();
                        break;
                    case MotionEvent.ACTION_UP:
                        if (pull >= 0 && event.getY() - pull > Ink.dp(rv.getContext(), 96)
                                && !rv.canScrollVertically(-1) && !busy) rv.post(refresh);
                        pull = -1;
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        pull = -1;
                        break;
                }
                return false;
            }
        });
        pages.addView(results);
        return searchLayout(root, pages, top);
    }

    private TextView notice(LinearLayout root) {
        TextView text=Ink.text(this,"",13,Ink.MUTED,false);
        Ink.pad(text,14,10,14,10);
        text.setBackground(Ink.card(this,15));
        text.setCompoundDrawables(Ink.icon(this,1,Ink.ACCENT,18),null,null,null);
        text.setCompoundDrawablePadding(Ink.dp(this,10));
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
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
                    BGM.equals(id)?"资料与评分":"在线检索";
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
        boolean active=mode.equals(feed) || "filter".equals(mode) && onlyReadable
                || "genres".equals(mode) && filter.active() || "finished".equals(mode) && filter.choice[1]==2;
        TextView label=Ink.text(this,title,15,active?Ink.ACCENT:Ink.MUTED,active);
        label.setMinHeight(Ink.dp(this,48));
        label.setSelected(active);
        label.setGravity(Gravity.CENTER);
        if(active)label.setBackground(new android.graphics.drawable.InsetDrawable(
                Ink.shape(this,Ink.SOFT,13),0,Ink.dp(this,5),0,Ink.dp(this,5)));
        Ink.pad(label,11,0,11,0);
        label.setOnClickListener(v->{dismissKeyboard();run.run();});
        Ink.ripple(label);
        actions.addView(label);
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
        updateSelector();
        query.setHint(XKCD.equals(selected)?"输入期号，留空看最新":PIX.equals(selected)?"输入标签或作者":"搜索漫画作品");
        boolean pixOnly=PIX.equals(selected) || (selected.isEmpty() && sources.sources(true).equals(java.util.Collections.singletonList(PIX)));
        if(!pixOnly)pixivPanel.stop();
        pixivPanel.setActive(pixOnly);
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
                PIX.equals(selected)?"点 Pixiv 浏览榜单，或输入标签与作者":"选择来源或输入关键词");
    }

    void open(ComicSource.Manga manga) {
        if (manga.editions.isEmpty()) {openEdition(manga);return;}
        List<ComicSource.Manga> editions=new ArrayList<>(manga.editions);
        editions.add(0,manga);
        List<String> order=sources.sources(true);
        editions.sort(java.util.Comparator.comparingInt(m->priority(order,m.source)));
        ComicUi.Menu menu=new ComicUi.Menu(this,manga.title);
        for(ComicSource.Manga work:editions) {
            boolean info=BGM.equals(work.source);
            String note=info?"作品资料":"章节目录";
            menu.add(info?1:22,name(work.source),note+(work.title.equals(manga.title)?"":" · "+work.title),
                    ()->openEdition(work));
        }
        menu.show();
    }

    private void openEdition(ComicSource.Manga manga) {
        if(BGM.equals(manga.source)) ComicWeb.open(this,manga.webUrl);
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

    private void search() {
        if (pixivPanel.getVisibility()==View.VISIBLE) { dismissKeyboard(); pixivPanel.search(); return; }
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
        if (!tablet) results.scrollToPosition(0);
        updates.setVisibility(View.GONE);
        tabs();
        if (!feed.isEmpty()) more.add(DEX);
        else for(String key:sources.sources(true)) {
            if (onlyReadable && !readable(key)) continue;
            if (!selected.isEmpty() && !selected.equals(key)) continue;
            if (!key.equals(PIX)) more.add(key);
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
            status.setText(!sources.sources(true).isEmpty()?"请切换来源或关闭「仅可读」":"请先启用漫画源");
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
                failure=e instanceof LocalNetworkAccess.PermissionRequired ? reason :
                        "授权已过期".equals(reason)?"授权已过期":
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
