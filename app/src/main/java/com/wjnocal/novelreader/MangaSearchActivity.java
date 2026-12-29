package com.wjnocal.novelreader;

import android.os.Bundle;
import android.widget.*;
import com.wjnocal.novelreader.online.DiscoveryFilter;
import com.wjnocal.novelreader.online.MangaDexSource;
import java.util.ArrayList;
import android.content.Context;
import android.content.Intent;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicHealth;
import com.wjnocal.novelreader.online.ComicOffline;
import com.wjnocal.novelreader.online.ComicMetadata;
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
    private boolean onlyReadable,onlyChinese,onlyOffline,busy;
    private void statusForSearch() {
        if (!busy || !(onlyReadable || onlyChinese)) return;
        status.setText(getString(R.string.comic_search_readable, gallery.getItemCount()));
        status.setVisibility(View.VISIBLE);
    }
    private DiscoveryFilter filter=new DiscoveryFilter();

    private final ComicSearchPages pages = new ComicSearchPages();

    public static Intent forSource(Context context,String source) {
        return new Intent(context,MangaSearchActivity.class).putExtra("comicSource",source);
    }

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
        String scope=getIntent().getStringExtra("comicSource");
        if (scope!=null) selected=scope;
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
            onlyOffline=false;
            if (menus[3]>=3) onlyChinese=false;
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
        selector.setContentDescription("搜索范围，"+ComicGallery.sourceName(selected));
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
        results = tablet ? new TabletComicGrid(this) : new RecyclerView(this);
        loading=skeleton();
        loading(false);
        pages.addView(loading);
        gallery=new ComicGallery(this,sources,results);
        results.addOnScrollListener(new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView r,int dx,int dy) {
                if (dy>0 && !busy && MangaSearchActivity.this.pages.hasMore() && !r.canScrollVertically(1)) r.post(()->{
                    if (!busy && MangaSearchActivity.this.pages.hasMore() && !r.canScrollVertically(1)) loadMore();
                });
            }
        });
        Runnable refresh = () -> {
            if (!results.isShown() || busy) return;
            if (feed.isEmpty()) search(); else begin(feed);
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
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),r->reset());

    private void settings() {
        dismissKeyboard();
        // An update or a revocation in management invalidates both the query
        // and its results before we can safely use the source again.
        cancelQueries();
        if (pixivPanel.getVisibility()==View.VISIBLE) pixivPanel.stop();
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
            String sub=id.isEmpty()?"仅搜索允许参与聚合的来源":PIX.equals(id)?"漫画、插画与画师":
                    BGM.equals(id)?"资料与评分":NDL.equals(id)?"独立馆藏 · 书名或数字编号":
                    PEPPER.equals(id)?"中文连载 · 可直接浏览":
                    requiresConsent(id)?(custom(id)?"自定义 · ":"官方 · ")+
                            (sources.aggregate(id)?"参与聚合搜索":"仅单独搜索"):"在线检索";
            if(!id.isEmpty() && ComicHealth.unavailable(this,id))sub+=" · 站点暂时不可用";
            ComicUi.option(menu.box,id.equals(selected)?23:1,name(id),sub,()->{
                menu.dialog.dismiss();
                // A switch to Pixiv, xkcd or a new source can start a request on entry.
                // Never pass a term typed for one private source to another implicitly.
                if (selected.equals(id)) return;
                query.setText("");
                selected=id;
                filter=new DiscoveryFilter();
                onlyReadable=onlyChinese=onlyOffline=false;
                reset();
            });
        }
        menu.add(13,"漫画源管理",this::settings);
        Dialog sheet=menu.dialog;
        sheet.show();
    }

    private void shortcut(String title, String mode, Runnable run) {
        boolean active=mode.equals(feed) || "filter".equals(mode) && onlyReadable
                || "options".equals(mode) && (onlyChinese || onlyOffline)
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

    private boolean showDexTools() {
        return !onlyOffline && sources.enabled(DEX) && (selected.isEmpty() || DEX.equals(selected));
    }

    private void searchFilters() {
        boolean offlineAvailable = selected.isEmpty() || SERVER.equals(selected) || ComicOffline.supports(selected);
        String[] names=offlineAvailable ? new String[]{"有中文章节","仅可读目录","支持离线的来源"} :
                new String[]{"有中文章节","仅可读目录"};
        boolean[] checked=offlineAvailable ? new boolean[]{onlyChinese,onlyReadable,onlyOffline} :
                new boolean[]{onlyChinese,onlyReadable};
        Ink.alert(this).setTitle("筛选漫画")
                .setMultiChoiceItems(names,checked,(dialog,index,on)->checked[index]=on)
                .setPositiveButton("应用",(dialog,which)->{
                    onlyChinese=checked[0];
                    onlyReadable=checked[1];
                    onlyOffline=offlineAvailable && checked[2];
                    if (onlyChinese && filter.choice[3]>=3)filter.choice[3]=0;
                    applySearchFilters();
                })
                .setNegativeButton("取消",null).show();
    }

    private void applySearchFilters() {
        if (!input().isEmpty()) begin("");
        else if (showDexTools() && !feed.isEmpty()) begin(feed);
        else reset();
    }

    private void tabs() {
        actions.removeAllViews();
        if(showDexTools()) {
            for(String label:new String[]{"推荐","排行","更新"}) {
                shortcut(label.equals("排行")?"人气榜":label.equals("更新")?"最近更新":label,label,()->{
                    query.setText("");
                    filter.choice[4]=0;
                    begin(label);
                });
            }
        }
        if (sources.enabled(PIX) && selected.isEmpty()) shortcut("Pixiv","pixiv",()->{
            query.setText("");
            selected=PIX;
            onlyReadable=onlyChinese=onlyOffline=false;
            reset();
        });
        if (showDexTools()) {
            shortcut(filter.active()?"分类 ✓":"分类","genres",this::filters);
            shortcut("完结","finished",()->{
                filter.choice[1]=2;
                query.setText("");
                begin("推荐");
            });
        }
        if(XKCD.equals(selected))shortcut("最新一期","latest",()->{query.setText("");begin("");});
        if (NDL.equals(selected)) shortcut("示例 · 北斋漫画","sample",()->{query.setText("");begin("");});
        if (PEPPER.equals(selected)) shortcut("浏览连载","series",()->{query.setText("");begin("");});
        if (selected.isEmpty() || readable(selected) && !singlePost(selected)) {
            shortcut(onlyReadable?"可读 ✓":"仅可读","filter",()->{
                onlyReadable=!onlyReadable;
                applySearchFilters();
            });
            String label=onlyChinese ? (onlyOffline ? "中文 · 离线" : "中文章节 ✓") :
                    (onlyOffline ? "支持离线 ✓" : "筛选");
            shortcut(label,"options",this::searchFilters);
        }
        actions.setVisibility(actions.getChildCount()==0?View.GONE:View.VISIBLE);
    }

    private void cancelQueries(){
        generation++;
        busy=false;
        pages.clear();
        for(java.util.concurrent.Future<?> job:queries) job.cancel(true);
        queries.clear();
    }

    private boolean scopeUnavailable() {
        return !selected.isEmpty() && !sources.enabled(selected);
    }

    private void reset() {
        cancelQueries();
        updateSelector();
        if (scopeUnavailable()) {
            // A disabled/deleted source must never fall through to all sources.
            feed="";
            keyword="";
            query.setText("");
            query.setHint("请切换漫画源");
            onlyReadable=onlyChinese=onlyOffline=false;
            pixivPanel.stop();
            pixivPanel.setActive(false);
            gallery.reset("");
            loading(false);
            results.setVisibility(View.VISIBLE);
            actions.setVisibility(View.GONE);
            updates.setVisibility(View.GONE);
            status.setVisibility(View.VISIBLE);
            status.setText("此来源已停用或未安装，点此管理漫画源");
            status.setOnClickListener(v->settings());
            return;
        }
        query.setHint(XKCD.equals(selected)?"输入期号，留空看最新":PIX.equals(selected)?"输入标签或作者":
                NDL.equals(selected)?"书名或数字编号":PEPPER.equals(selected)?"作品名或作者":"搜索漫画作品");
        boolean pixOnly=PIX.equals(selected) || (selected.isEmpty() && sources.sources(true).equals(java.util.Collections.singletonList(PIX)));
        if(!pixOnly)pixivPanel.stop();
        pixivPanel.setActive(pixOnly);
        results.setVisibility(pixOnly?View.GONE:View.VISIBLE);
        updates.setVisibility(View.GONE);
        status.setOnClickListener(null);
        if(pixOnly) {
            feed="";
            if (selected.isEmpty()) query.setText("");
            pixivPanel.search();
            gallery.reset("");
            loading(false);
            status.setVisibility(View.GONE);
            actions.setVisibility(View.GONE);
            return;
        }
        if(XKCD.equals(selected)||PEPPER.equals(selected)){begin("");return;}
        if (showDexTools()) {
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
                NDL.equals(selected)?"单独检索日本国会图书馆。留空可查看示例，部分条目仅提供书目。":
                onlyOffline?"当前只搜索支持离线的来源，保存前仍需核对授权。":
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
            String note=ComicGallery.availability(this,work," · ",false);
            if (note.isEmpty()) note=info?"作品资料":"章节目录";
            menu.add(info?1:22,ComicGallery.sourceName(work.source),note+(work.title.equals(manga.title)?"":" · "+work.title),
                    ()->openEdition(work));
        }
        menu.show();
    }

    private void openEdition(ComicSource.Manga manga) {
        if(BGM.equals(manga.source)) ComicWeb.open(this,manga.webUrl);
        else {
            if (DEX.equals(manga.source) && (filter.choice[3]>0 ||
                    onlyChinese && ChapterCatalog.mode(this,manga.source,manga.id)>=3))
                ChapterCatalog.prefs(this).edit().putInt("language."+manga.source+"."+manga.id,
                        new int[]{0,0,1,3,4}[filter.choice[3]]).apply();
            android.content.Intent intent=MangaDetailActivity.createIntent(this,manga.source,manga.id);
            if(PIX.equals(manga.source))intent.putExtra("pixivAvatar",manga.avatar);
            startActivity(intent);
        }
    }

    private String input() { return query.getText().toString().trim(); }

    private void search() {
        if (scopeUnavailable()) { dismissKeyboard(); choose(); return; }
        if (pixivPanel.getVisibility()==View.VISIBLE) { dismissKeyboard(); pixivPanel.search(); return; }
        if(XKCD.equals(selected) && !input().isEmpty() && !input().matches("[1-9][0-9]{0,6}")){
            query.setError("请输入数字期号");return;
        }
        if (input().isEmpty() && !SERVER.equals(selected) && !XKCD.equals(selected)
                && !PEPPER.equals(selected) && !NDL.equals(selected)) {
            query.requestFocus();
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(query,InputMethodManager.SHOW_IMPLICIT);
            return;
        }
        dismissKeyboard();
        begin("");
    }

    private void begin(String mode) {
        if (scopeUnavailable()) { reset(); return; }
        cancelQueries();
        feed=mode;
        keyword=mode.isEmpty()?input():"";
        gallery.reset(mode);
        if (!tablet) results.scrollToPosition(0);
        updates.setVisibility(View.GONE);
        tabs();
        if (!mode.isEmpty() && showDexTools()) pages.add(DEX);
        else if (mode.isEmpty()) for(String key:sources.sources(true)) {
            if (PIX.equals(key)) continue;
            if (selected.isEmpty() ? !sources.aggregate(key) : !key.equals(selected)) continue;
            if ((onlyReadable || onlyChinese) && !readable(key)) continue;
            if (onlyOffline && !SERVER.equals(key) && !ComicOffline.supports(key)) continue;
            pages.add(key);
        }
        loadMore();
    }

    void loadMore() {
        runBatch(false,null);
    }

    private void runBatch(boolean retry,String singleSource) {
        if (busy || isDestroyed() || isFinishing()) return;
        List<ComicSearchPages.Request> requests=pages.requests(retry);
        if (singleSource!=null) requests.removeIf(r->!singleSource.equals(r.source));
        if (requests.isEmpty() && (retry || gallery.getItemCount()!=0)) return;
        gallery.hideMore();
        status.setOnClickListener(null);
        status.setVisibility(View.GONE);
        if(requests.isEmpty()) {
            loading(false);
            status.setVisibility(View.VISIBLE);
            status.setText(sources.sources(true).isEmpty()?"请先启用漫画源":
                    onlyOffline?"没有可参与搜索的离线来源，试试切换来源或关闭筛选":
                    "当前范围没有匹配来源，请单独选择漫画源或放宽筛选");
            status.setOnClickListener(v->choose());
            return;
        }
        boolean initial=gallery.getItemCount()==0;
        loading(initial);
        if(!initial || retry) {
            status.setText(retry?"正在重试失败来源…":"加载更多…");
            status.setVisibility(View.VISIBLE);
        }
        busy=true;
        statusForSearch();
        int token=++generation;
        DiscoveryFilter options=filter.copy();
        boolean chinese=onlyChinese, verify=onlyReadable || chinese;
        boolean pooled=selected.isEmpty() && feed.isEmpty();
        String term=keyword,mode=feed;
        int[] pending={requests.size()};
        queries.clear();
        for (ComicSearchPages.Request request:requests) queries.add(executor.submit(()->{
            if (token!=generation) return;
            String key=request.source;
            List<ComicSource.Manga> batch=new ArrayList<>();
            String next="",failure="",partial="";
            long start=android.os.SystemClock.elapsedRealtime();
            try {
                if (!sources.enabled(key) || (pooled && !sources.aggregate(key))) {
                    failure="搜索权限已变更，请刷新";
                } else {
                    ComicSource.SearchPage response;
                    if (pooled) response=sources.searchAggregatePage(key,term,request.page,mode,request.cursor);
                    else if (DEX.equals(key)) response=new MangaDexSource().findPage(term,request.page,mode,request.cursor,options);
                    else response=sources.searchPage(key,term,request.page,mode,request.cursor);
                    if (token!=generation) return;
                    next=response.next;
                    long ms=android.os.SystemClock.elapsedRealtime()-start;
                    ChapterCatalog.prefs(this).edit().putLong("latency."+key,ms).apply();
                    ComicSource reader=verify?sources.reader(key):null;
                    for(ComicSource.Manga m:response.items) {
                        if (token!=generation || Thread.currentThread().isInterrupted()) return;
                        ComicMetadata.enrich(this,m,false);
                        if (!verify) {
                            batch.add(m);
                            continue;
                        }
                        try {
                            // Verify chapter availability only. Loading search results never
                            // downloads full-size pages in the background.
                            int lang=DEX.equals(key) && options.choice[3]>0 ?
                                    new int[]{0,0,1,3,4}[options.choice[3]] :
                                    ChapterCatalog.mode(this,m.source,m.id);
                            if(chinese && lang>=3)lang=0;
                            if (chinese && NDL.equals(key)) continue; // NDL's catalog is Japanese.
                            List<ComicSource.Chapter> rows=ChapterCatalog.load(reader,m.id,lang,false);
                            if (!ChapterCatalog.readable(rows)) continue;
                            m.catalogChecked=true;
                            if (NDL.equals(key)) {
                                // NDL.directory already checked the public-domain manifest and
                                // decoded the thumbnail. detail reuses the same cached volume.
                                m.verified=reader.detail(m.id).verified;
                                if (m.verified) ChapterCatalog.verifiedImage(m.source,m.id);
                            }
                            m.chineseChapters=ChapterCatalog.hasChinese(rows);
                            if(chinese && !m.chineseChapters)continue;
                            runOnUiThread(()->{
                                if(token!=generation || isDestroyed() || isFinishing())return;
                                loading(false);
                                gallery.append(java.util.Collections.singletonList(m),false);
                                statusForSearch();
                            });
                        } catch(Exception error) {
                            if (token!=generation || Thread.currentThread().isInterrupted())return;
                            String why=ComicHealth.reason(error);
                            if ("暂无中文章节".equals(why) || "内容暂不可用".equals(why)
                                    || "仅限原站查看".equals(why)) continue;
                            partial="部分目录未能验证 · "+why;
                        }
                    }
                    if(token!=generation)return;
                    if (partial.isEmpty()) ComicHealth.success(this,key);
                }
            } catch(Exception e) {
                if (token!=generation || Thread.currentThread().isInterrupted()) return;
                ComicHealth.failure(this,key,e);
                failure=ComicHealth.unavailable(this,key)?ComicHealth.status(this,key):ComicHealth.reason(e);
                ChapterCatalog.prefs(this).edit().putLong("latency."+key,-1).apply();
            }
            String cursor=next,issue=failure,warning=partial;
            runOnUiThread(()->{
                if(token!=generation || isDestroyed() || isFinishing())return;
                if (issue.isEmpty() && !warning.isEmpty()) pages.partial(request,cursor,warning);
                else pages.finish(request,cursor,issue);
                if(!batch.isEmpty()) {
                    gallery.append(batch,false);
                    loading(false);
                }
                if(--pending[0]==0) finishBatch(token);
            });
        }));
    }

    private void finishBatch(int token) {
        busy=false;
        loading(false);
        status.setVisibility(View.GONE);
        boolean empty=gallery.getItemCount()==0;
        gallery.append(java.util.Collections.emptyList(),pages.hasMore());
        java.util.Map<String,String> errors=pages.failures();
        if (!errors.isEmpty()) {
            status.setVisibility(View.VISIBLE);
            if (errors.size()==1) {
                String key=errors.keySet().iterator().next();
                String detail=ComicGallery.sourceName(key)+" · "+errors.get(key);
                status.setText(getString(R.string.comic_search_retry_sources,detail));
                status.setOnClickListener(v->{if(token==generation)runBatch(true,key);});
            } else {
                status.setText(getString(R.string.comic_search_choose_retry,errors.size()));
                status.setOnClickListener(v->{
                    if (token!=generation) return;
                    ComicUi.Menu menu=new ComicUi.Menu(this,"重试失败来源");
                    for (java.util.Map.Entry<String,String> e:errors.entrySet()) {
                        String key=e.getKey();
                        menu.add(9,ComicGallery.sourceName(key),e.getValue(),()->{
                            if(token==generation)runBatch(true,key);
                        });
                    }
                    menu.add(9,"重试全部失败来源",()->{if(token==generation)runBatch(true,null);});
                    menu.show();
                });
            }
        } else if(empty) {
            status.setVisibility(View.VISIBLE);
            status.setText(pages.hasMore()?"本页无符合条件的作品，可继续加载":
                    onlyChinese?"未找到可读的中文章节，试试放宽筛选":
                    onlyReadable?"未找到可读章节，关闭「仅可读」可查看原站资料":
                    "没有找到作品，试试其他关键词或放宽筛选");
        }
    }

    @Override protected void onRestart() {
        super.onRestart();
        gallery.refreshRecent();
        gallery.refreshProofs();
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
