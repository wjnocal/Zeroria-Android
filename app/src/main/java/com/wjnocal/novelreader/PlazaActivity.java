package com.wjnocal.novelreader;

import android.app.Dialog;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import org.json.*;
import com.wjnocal.novelreader.OnboardingManager.Step;
import java.util.*;
import java.text.SimpleDateFormat;
import static com.wjnocal.novelreader.Ink.*;

public class PlazaActivity extends AppCompatActivity {
    private final TextView[] channels=new TextView[2];
    private final TextView[] sources=new TextView[2];
    private FanqiePanel fanqie;
    private LinearLayout qidian, directoryEntry;
    private boolean tomato;
    private final Portal[] loaders=new Portal[2];
    private static final int PLAZA_WIDTH = 1008;
    private boolean tablet;
    private final JSONArray[] lists=new JSONArray[2];
    private final boolean[] loading=new boolean[2],failed=new boolean[2];
    private final long[] stamps=new long[2];
    private SharedPreferences prefs;
    private int channel,rotation;
    private LinearLayout picks,ranking;
    private ScrollView scroll;
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable refresh=()->select(channel,false);

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        tablet = TabletLayout.enabled(this);
        prefs=getSharedPreferences("plaza",0);
        channel=getIntent().getIntExtra("channel",0);
        if(getIntent().getBooleanExtra("directory",false)){showDirectory();return;}
        String slug=getIntent().getStringExtra("board");
        if(slug!=null){
            board=new BoardQuery(channel,slug);
            boardTitle=getIntent().getStringExtra("title");
            showBoard();return;
        }
        LinearLayout page=column(this),top=row(this);pad(top,20,12,18,10);
        top.addView(text(this,"广场",28,TEXT,true),flex());
        LinearLayout segment=row(this);
        segment.setBackground(card(this,18));
        pad(segment,4,4,4,4);
        for(int i=0;i<2;i++){
            final int n=i;
            TextView tab=text(this,i==0?"男频":"女频",14,TEXT,true);tab.setGravity(Gravity.CENTER);
            tab.setOnClickListener(v->{
                scroll.scrollTo(0,0);
                select(n,false);
                reveal(tomato?fanqie.root:qidian);
            });
            tab.setMinHeight(dp(this,48));
            tab.setMinWidth(dp(this,64));
            pad(tab,10,8,10,8);
            ripple(tab);
            segment.addView(tab,size(this,-2,-2));channels[i]=tab;
        }
        top.addView(segment);page.addView(top);
        LinearLayout sites=row(this);
        sites.setBackground(card(this,18));
        pad(sites,4,4,4,4);
        for(int i=0;i<2;i++){
            final boolean fq=i==1;
            TextView site=text(this,fq?"番茄小说":"起点中文网",15,TEXT,true);
            sources[i]=site;site.setGravity(Gravity.CENTER);
            site.setOnClickListener(v->{
                if(tomato==fq)return;
                tomato=fq;
                scroll.scrollTo(0,0);
                select(channel,false);
                reveal(tomato?fanqie.root:qidian);
            });
            site.setMinHeight(dp(this,48));
            pad(site,4,8,4,8);
            ripple(site);
            sites.addView(site,flex());
        }
        LinearLayout.LayoutParams siteParams=size(this,-1,-2);
        siteParams.setMargins(dp(this,18),0,dp(this,18),dp(this,6));
        page.addView(sites,siteParams);
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content=column(this);pad(content,18,4,18,22);
        picks=column(this);ranking=column(this);
        qidian=column(this);
        qidian.addView(picks);directoryButton(qidian);qidian.addView(ranking);
        content.addView(qidian);
        fanqie=new FanqiePanel(this);
        content.addView(fanqie.root);
        scroll.addView(content);page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(screen(this,TabletLayout.center(page, PLAZA_WIDTH),2));
        if (getIntent().getBooleanExtra(OnboardingManager.DEMO, false)) {
            // Keep the real directory entry available offline without switching the saved site.
            fanqie.root.setVisibility(View.GONE);
            for(int i=0;i<2;i++){
                styleTab(sources[i],i==0);
                styleTab(channels[i],i==0);
            }
            showPlazaGuide();
        } else {
            tomato=prefs.getBoolean("fanqie",false);
            select(prefs.getInt("channel",0),false);
        }
    }
    private BoardQuery board;
    private JSONArray categories = new JSONArray(), periods = new JSONArray();
    private String boardTitle, nextPath = "";
    private LinearLayout filters;
    private int requestId;

    void styleTab(TextView tab,boolean selected){
        tab.setSelected(selected);
        tab.setTextColor(selected?ACCENT:MUTED);
        tab.setBackground(selected?shape(this,SOFT,14):null);
    }

    private void directoryButton(LinearLayout content) {
        LinearLayout bar=row(this);
        directoryEntry = bar;
        bar.setBackground(shape(this,SOFT,16));
        TextView title=text(this,"全部榜单",16,ACCENT,true);
        title.setCompoundDrawables(icon(this,3,ACCENT,19),null,null,null);
        title.setCompoundDrawablePadding(dp(this,10));
        bar.addView(title,flex());
        TextView hint=text(this,"畅销 · 推荐 · 新书",13,ACCENT,false);
        hint.setCompoundDrawables(null,null,icon(this,20,ACCENT,16),null);
        hint.setCompoundDrawablePadding(dp(this,6));
        if(getResources().getConfiguration().fontScale>1.25f)hint.setText("");
        bar.addView(hint);
        pad(bar,16,14,16,14);ripple(bar);
        bar.setOnClickListener(v->startActivity(new Intent(this,PlazaActivity.class)
                .putExtra("directory",true).putExtra("channel",channel)));
        LinearLayout.LayoutParams p=size(this,-1,-2);
        p.bottomMargin=dp(this,16);
        content.addView(bar,p);
    }

    private void showPlazaGuide() {
        Step step = OnboardingManager.current(this);
        if (step != Step.SITES && step != Step.CHARTS) { finish(); return; }
        View target = step == Step.SITES ? (View) sources[0].getParent() : directoryEntry;
        OnboardingCoachMark.show(this, step, target, this::showPlazaGuide);
    }

    private LinearLayout boardHeader(String title){
        LinearLayout nav=row(this);
        pad(nav,16,10,16,10);
        TextView back=new TextView(this);
        tool(back,10,"返回");
        back.setOnClickListener(v->finish());
        nav.addView(back,size(this,48,48));
        TextView heading=text(this,title,22,TEXT,true);
        pad(heading,12,0,4,0);
        nav.addView(heading,flex());
        return nav;
    }

    private void showDirectory() {
        LinearLayout container=column(this);
        bars(this);safe(container);container.setBackgroundColor(PAPER);
        container.addView(boardHeader("全部榜单"));
        scroll=new ScrollView(this);
        LinearLayout body=column(this);
        pad(body,18,8,18,24);
        LinearLayout toggle=row(this);toggle.setBackground(card(this,18));pad(toggle,4,4,4,4);
        for(int i=0;i<2;i++){
            final int c=i;
            TextView t=text(this,i==0?"男频":"女频",15,TEXT,true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(this,48));
            styleTab(t,i==channel);
            ripple(t);
            t.setOnClickListener(v->{channel=c;showDirectory();});
            toggle.addView(t,flex());
        }
        body.addView(toggle);
        try(java.io.InputStream input=getAssets().open("QidianBoards.json");
                Scanner scanner=new Scanner(input,"UTF-8")){
            JSONArray entries=new JSONObject(scanner.useDelimiter("\\A").next()).getJSONArray(channel==0?"male":"female");
            String group="";
            LinearLayout line=null;
            for(int i=0;i<entries.length();i++){
                JSONObject entry=entries.getJSONObject(i);
                if(!entry.getString("group").equals(group)){
                    group=entry.getString("group");
                    TextView label=text(this,group,21,TEXT,true);
                    pad(label,0,22,0,12);body.addView(label);
                    line=null;
                }
                if(line==null || line.getChildCount()>=2) {
                    line=row(this);body.addView(line);
                }
                String title=entry.getString("name"),slug=entry.getString("slug");
                TextView tile=text(this,title,15,TEXT,true);
                tile.setMinHeight(dp(this,54));pad(tile,12,10,10,10);
                tile.setCompoundDrawables(null,null,icon(this,20,MUTED,15),null);
                tile.setCompoundDrawablePadding(dp(this,6));
                tile.setBackground(card(this,16));ripple(tile);
                tile.setOnClickListener(v->startActivity(new Intent(this,PlazaActivity.class)
                        .putExtra("board",slug).putExtra("title",title).putExtra("channel",channel)));
                LinearLayout.LayoutParams p=flex();p.bottomMargin=dp(this,10);
                if(line.getChildCount()==0)p.rightMargin=dp(this,10);
                line.addView(tile,p);
            }
        }catch(Exception unavailable){
            body.addView(text(this,"暂时无法读取榜单列表",15,MUTED,false));
        }
        body.addView(link("起点排行榜 ↗",v->open("https://www."+(channel==0?"qidian":"qdmm")+".com/rank/")));
        scroll.addView(body);container.addView(scroll);setContentView(TabletLayout.center(container, TabletLayout.LIST_WIDTH));
    }

    private void showBoard() {
        LinearLayout container=column(this);
        bars(this);safe(container);container.setBackgroundColor(PAPER);
        LinearLayout nav=boardHeader(boardTitle);
        nav.addView(link("原榜 ↗",v->open(board.url())));
        container.addView(nav);
        filters=row(this);
        container.addView(filters);
        scroll=new ScrollView(this);
        ranking=column(this);pad(ranking,18,0,18,22);
        scroll.addView(ranking);
        container.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(TabletLayout.center(container, TabletLayout.LIST_WIDTH));
        loadBoard(false,false);
    }

    private void filter(boolean category,JSONArray options,String initial,int start) {
        String current=category?board.category:board.period, name=initial;
        for(int i=start;i<options.length();i++){
            JSONObject item=options.optJSONObject(i);
            if(item!=null && item.optString("value").equals(current))name=item.optString("name");
        }
        TextView button=link(name,v->{
            LinearLayout box=column(this);pad(box,16,12,16,12);
            TextView heading=text(this,category?"榜单分类":"榜单周期",21,TEXT,true);
            pad(heading,6,0,0,12);
            box.addView(heading);
            Dialog dialog=sheet(this,box);
            for(int i=start-1;i<options.length();i++){
                JSONObject option=i<start?null:options.optJSONObject(i);
                String value=option==null?"":option.optString("value");
                String label=option==null?initial:option.optString("name");
                if(!value.matches("[0-9]{0,6}")) continue;
                TextView optionView=link(label,view->{
                    dialog.dismiss();
                    if(category)board.category=value;else board.period=value;
                    if(!value.equals(current))loadBoard(false,false);
                });
                boolean checked=current.equals(value);
                styleTab(optionView,checked);
                pad(optionView,14,10,14,10);
                if(checked)optionView.setCompoundDrawables(null,null,icon(this,23,ACCENT,18),null);
                box.addView(optionView);
            }
            dialog.show();
        });
        button.setBackground(shape(this,SOFT,14));pad(button,14,9,14,9);
        button.setCompoundDrawables(null,null,icon(this,14,ACCENT,16),null);
        button.setCompoundDrawablePadding(dp(this,4));
        LinearLayout.LayoutParams p=flex();p.rightMargin=dp(this,8);
        filters.addView(button,p);
    }

    private String boardError;
    private LinearLayout bookRows;
    private JSONArray renderedBooks;
    private void loadBoard(boolean more,boolean force) {
        final int ticket=++requestId;
        if(loaders[1]!=null){loaders[1].close();loaders[1]=null;}
        String key="board-"+board.host+board.path();
        if(!more && !force){
            scroll.scrollTo(0,0);nextPath="";lists[1]=new JSONArray();stamps[1]=0;
            try{
                JSONObject cache=new JSONObject(prefs.getString(key,"{}"));
                if(cache.has("books")){
                    lists[1]=cache.getJSONArray("books");
                    stamps[1]=cache.getLong("time");
                    updateOptions(cache);
                }
            }catch(JSONException ignored){}
        }
        boardError=null;
        loading[1]=more || force || lists[1].length()==0 || System.currentTimeMillis()-stamps[1]>=900000;
        renderBoard();
        if(!loading[1])return;
        int before=more?lists[1].length():0;
        String url=more?board.next(nextPath,before):board.url();
        try{
            if(url.isEmpty())throw new IllegalArgumentException();
            Portal source=new Portal(this,url,false);
            loaders[1]=source;
            source.readBoard(page->{
                if(ticket!=requestId || isFinishing() || isDestroyed())return;
                source.close();loaders[1]=null;loading[1]=false;
                JSONArray rows=page==null?null:page.optJSONArray("books");
                JSONArray combined=merge(more?lists[1]:new JSONArray(),rows,false);
                if(rows==null || rows.length()==0)boardError="榜单暂不可用";
                else if(combined.length()!=before+rows.length())boardError="排名已变化，请刷新";
                else{
                    lists[1]=combined;
                    Covers.index(this,rows);
                    if(!more){
                        stamps[1]=System.currentTimeMillis();
                        updateOptions(page);
                        try{
                            page.put("time",stamps[1]);
                            prefs.edit().putString(key,page.toString()).apply();
                        }catch(JSONException ignored){}
                    }else nextPath=page.optString("nextPath");
                }
                renderBoard();
            });
        }catch(RuntimeException error){
            loading[1]=false;boardError="无法打开榜单";renderBoard();
        }
    }

    private void updateOptions(JSONObject data) {
        JSONArray cats=data.optJSONArray("categories"),dates=data.optJSONArray("periods");
        if(cats!=null && cats.length()>0)categories=cats;
        if(dates!=null && dates.length()>0)periods=dates;
        nextPath=data.optString("nextPath");
    }

    private void renderBoard() {
        filters.removeAllViews();
        pad(filters,18,6,12,8);
        if(categories.length()>0)filter(true,categories,"全部分类",0);
        if(board.slug.equals("yuepiao"))filter(false,BoardQuery.months(),"当月",0);
        else if(periods.length()>1)filter(false,periods,periods.optJSONObject(0).optString("name"),1);
        ranking.removeAllViews();
        LinearLayout header=row(this);
        String status=channel==0?"男频":"女频";
        if(stamps[1]>0)status+="   ·   "+new SimpleDateFormat("M月d日 HH:mm",Locale.CHINA).format(new Date(stamps[1]))+" 更新";
        header.addView(text(this,status,12,MUTED,false),flex());
        TextView reload=link("刷新",v->loadBoard(false,true));
        reload.setEnabled(!loading[1]);header.addView(reload);ranking.addView(header);
        int count=lists[1].length();
        if(boardError!=null)ranking.addView(text(this,boardError+(count>0?"，已保留上次结果":""),14,MUTED,false));
        if(bookRows==null)bookRows=column(this);
        int existing=renderedBooks==null?0:renderedBooks.length();
        if(existing>count || (existing>0 && renderedBooks.optJSONObject(0)!=lists[1].optJSONObject(0))){
            bookRows.removeAllViews();
            existing=0;
        }
        for(int i=existing;i<count;i++)addRow(bookRows,lists[1].optJSONObject(i));
        renderedBooks=lists[1];
        ranking.addView(bookRows);
        if(loading[1]){
            TextView progress=text(this,"正在读取排名…",15,MUTED,false);
            progress.setGravity(Gravity.CENTER);ranking.addView(progress,size(this,-1,80));
        }else if(count==0)ranking.addView(action(this,"重新加载",false,v->loadBoard(false,true)));
        else if(!board.next(nextPath,count).isEmpty())
            ranking.addView(action(this,"继续查看排名   ↓",false,v->loadBoard(true,false)));
    }

    private String host(){return channel==0?"m.qidian.com":"m.qdmm.com";}
    private String url(int i){return "https://"+host()+(i==1?"/rank/yuepiao/":channel==0?"/rank/newbook/":"/strongrec/");}
    private String key(int i){
        SimpleDateFormat month=new SimpleDateFormat("yyyyMM",Locale.US);month.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return month.format(new Date())+"-"+channel+"-"+i;
    }
    private void select(int n,boolean force){
        timer.removeCallbacks(refresh);
        timer.postDelayed(refresh,900000);
        channel=n;rotation=0;prefs.edit().putInt("channel",n).putBoolean("fanqie",tomato).apply();
        qidian.setVisibility(tomato?View.GONE:View.VISIBLE);
        fanqie.root.setVisibility(tomato?View.VISIBLE:View.GONE);
        if(tomato)fanqie.show(n,force);else fanqie.pause();
        for(int i=0;i<2;i++){
            boolean active=(i==1)==tomato;
            styleTab(sources[i],active);
            styleTab(channels[i],i==n);
            if(loaders[i]!=null)loaders[i].close();
            loaders[i]=null;loading[i]=false;failed[i]=false;
            if(tomato)continue;
            try{lists[i]=new JSONArray(prefs.getString(key(i),"[]"));}catch(Exception e){lists[i]=new JSONArray();}
            stamps[i]=prefs.getLong(key(i)+"-time",0);
            Covers.index(this,lists[i]);
            if(force||lists[i].length()==0||System.currentTimeMillis()-stamps[i]>=900000)fetch(i,false);
            else render(i);
        }
    }
    private void fetch(int i,boolean more){
        if(loading[i])return;
        loading[i]=true;failed[i]=false;render(i);
        final String slot=key(i);
        try {
            if(!more||loaders[i]==null){
                if(loaders[i]!=null)loaders[i].close();
                loaders[i]=new Portal(this,url(i),false);
            }
            int before=more?lists[i].length():0;
            loaders[i].read(before,rows->{
                if(isDestroyed()||isFinishing()||tomato||!slot.equals(key(i)))return;
                loading[i]=false;
                JSONArray next=merge(more?lists[i]:new JSONArray(),rows,i==1);
                failed[i]=next.length()<=before;
                if(!failed[i]){
                    lists[i]=next;
                    if(!more)stamps[i]=System.currentTimeMillis();
                    prefs.edit().putString(slot,next.toString()).putLong(slot+"-time",stamps[i]).apply();
                    Covers.index(this,next);
                }
                if(i==0||failed[i]){loaders[i].close();loaders[i]=null;}
                render(i);
            });
        }catch(RuntimeException e){loading[i]=false;failed[i]=true;render(i);}
    }
    static JSONArray merge(JSONArray previous,JSONArray rows,boolean monthly){
        JSONArray out=new JSONArray();Set<String> ids=new HashSet<>();
        for(int i=0;i<previous.length();i++){JSONObject b=previous.optJSONObject(i);if(b==null)break;out.put(b);ids.add(b.optString("id"));}
        for(int i=0;rows!=null&&i<rows.length();i++){
            JSONObject b=rows.optJSONObject(i);if(b==null)break;
            int rank=b.optInt("rank");String id=b.optString("id");
            if(rank>0&&rank<=previous.length()){
                if(!previous.optJSONObject(rank-1).optString("id").equals(id))return previous;
                continue;
            }
            if(rank!=out.length()+1||!id.matches("[0-9]{1,16}")||b.optString("title").isEmpty()
                    ||(monthly&&!b.optString("votes").contains("月票"))||!ids.add(id))break;
            out.put(b);
        }
        return out;
    }
    TextView link(String s,View.OnClickListener listener){
        TextView v=text(this,s,14,ACCENT,true);
        v.setMinHeight(dp(this,48));
        v.setMinWidth(dp(this,48));
        pad(v,8,10,6,10);
        v.setOnClickListener(listener);
        ripple(v);
        return v;
    }
    void open(String url){
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(ActivityNotFoundException missing){startActivity(BrowserActivity.createIntent(this,url));}
    }
    View cover(JSONObject b){
        android.widget.FrameLayout jacket=new android.widget.FrameLayout(this);
        ShelfArt.round(jacket,9);
        jacket.setElevation(dp(this,1));
        String title=b.optString("title");
        // Keep the title legible while the network cover loads and when it never arrives.
        ImageView fallback=new ImageView(this);
        fallback.setImageBitmap(ShelfArt.jacket(this,title));
        fallback.setScaleType(ImageView.ScaleType.CENTER_CROP);
        jacket.addView(fallback);
        TextView name=text(this,title,14,ShelfArt.jacketInk(title),true);
        name.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        name.setMaxLines(3);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pad(name,5,8,5,4);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(name,
                10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        jacket.addView(name);
        ImageView iv=new ImageView(this);jacket.addView(iv);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if("fanqie".equals(b.optString("source")))Covers.bindFanqie(iv,b.optString("id"),b.optString("cover"));
        else Covers.bind(iv,b.optString("id"));
        return jacket;
    }
    TextView label(JSONObject b){
        TextView t=text(this,b.optString("title"),16,TEXT,true);
        t.setMaxLines(2);t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }
    private int jacketLimit() {
        return getResources().getConfiguration().screenHeightDp < 680 ? 126 : 164;
    }

    int featuredCount() {
        if (!tablet) return 3;
        int width = Math.min(PLAZA_WIDTH, getResources().getConfiguration().screenWidthDp);
        // Outer content padding is 18dp on each side. Reserve a 12dp gap per pair.
        return Math.max(3, (int) Math.ceil((width - 24f) / (jacketLimit() + 12)));
    }

    void featured(LinearLayout box, JSONArray books, int offset) {
        LinearLayout line=row(this);
        line.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        line.setBaselineAligned(false);
        pad(line,0,8,0,18);
        box.addView(line);
        int height=Math.min(226,Math.round((getResources().getConfiguration().screenWidthDp-60)*.46f));
        int count = featuredCount();
        for(int n=0;n<Math.min(books.length(),count);n++){
            JSONObject b=books.optJSONObject((offset+n)%books.length());
            LinearLayout tile=column(this);
            LinearLayout.LayoutParams p = tablet && books.length() < count
                    ? size(this, jacketLimit(), -2) : flex();
            if(n>0)p.leftMargin=dp(this,12);
            line.addView(tile,p);
            View jacket = cover(b);
            if (tablet) {
                android.widget.FrameLayout portrait = new android.widget.FrameLayout(this) {
                    @Override protected void onMeasure(int width, int height) {
                        int h = Math.round(MeasureSpec.getSize(width) * 1.4f);
                        super.onMeasure(width, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
                    }
                };
                portrait.addView(jacket);
                tile.addView(portrait, size(this, -1, -2));
            } else {
                tile.addView(jacket, size(this, -1, height));
            }
            TextView title=label(b);
            title.setTextSize(14);
            title.setMinLines(2);
            pad(title,0,9,0,3);
            tile.addView(title);
            TextView author=text(this,b.optString("author"),12,MUTED,false);
            author.setSingleLine();
            author.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(author);
            tile.setOnClickListener(v->detail(b));
            ripple(tile);
        }
    }

    private void render(int i){
        LinearLayout box=i==0?picks:ranking;box.removeAllViews();
        LinearLayout h=row(this);box.addView(h);
        JSONArray data=lists[i];int count=data.length();
        TextView heading=text(this,i==0?"人气新书  ›":"月票总榜",20,TEXT,true);
        heading.setMinHeight(dp(this,48));
        h.addView(heading,flex());
        if(i==0){
            heading.setOnClickListener(v->allBooks());
            ripple(heading);
            if(count>featuredCount())h.addView(link("换一批",v->{
                rotation=(rotation+featuredCount())%count;
                render(0);
                reveal(picks);
            }));
            if(count>0)featured(box,data,rotation);
        }else{
            h.addView(link("起点原榜 ↗",v->open(url(1))));
            if(count>0){
                LinearLayout info=row(this);box.addView(info);
                info.addView(text(this,"当月 · "+(channel==0?"男频":"女频")+"全站   /   "+new SimpleDateFormat("M月d日 HH:mm",Locale.CHINA).format(new Date(stamps[i]))+" 更新",12,MUTED,false),flex());
                info.addView(link("刷新",v->select(channel,true)));
            }
            for(int n=0;n<count;n++)addRow(box,data.optJSONObject(n));
        }
        if(loading[i]){
            TextView t=text(this,i==0?"正在挑选人气新书…":"正在读取排名…",14,MUTED,false);t.setGravity(Gravity.CENTER);
            box.addView(t,size(this,-1,count==0?130:55));
        }else if(failed[i]){
            LinearLayout err=row(this);err.addView(text(this,count>0?"已保留上次结果":"起点暂未返回榜单",14,MUTED,false),flex());
            err.addView(link("重试",v->fetch(i,false)));err.addView(link("原榜 ↗",v->open(url(i))));box.addView(err);
        }else if(i==1)box.addView(action(this,"继续查看排名   ↓",false,v->fetch(1,true)));
    }
    void addRow(LinearLayout box,JSONObject b){
        LinearLayout line=row(this);
        pad(line,8,12,12,12);
        line.setBackground(card(this,18));
        int n=b.optInt("rank");
        TextView number=text(this,String.format(Locale.US,"%02d",n),15,n<=3?ACCENT:MUTED,true);
        number.setMinWidth(dp(this,34));
        number.setMinHeight(dp(this,34));
        number.setGravity(Gravity.CENTER);
        pad(number,3,4,3,4);
        if(n<=3)number.setBackground(shape(this,SOFT,11));
        LinearLayout.LayoutParams badge=size(this,-2,-2);
        badge.setMarginEnd(dp(this,8));
        line.addView(number,badge);
        line.addView(cover(b),size(this,52,73));
        LinearLayout meta=column(this);
        pad(meta,12,0,0,0);
        meta.addView(label(b));
        String category=b.optString("category"),byline=b.optString("author");
        if(!category.isEmpty())byline+=(byline.isEmpty()?"":" · ")+category;
        TextView author=text(this,byline,13,MUTED,false);
        author.setSingleLine();
        author.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pad(author,0,4,0,3);
        meta.addView(author);
        String votes=b.optString("votes").isEmpty()?b.optString("words"):b.optString("votes");
        if(!votes.isEmpty())meta.addView(text(this,votes,13,ACCENT,true));
        line.addView(meta,flex());
        line.setOnClickListener(v->detail(b));
        ripple(line);
        LinearLayout.LayoutParams lp=size(this,-1,-2);
        lp.bottomMargin=dp(this,9);
        box.addView(line,lp);
    }
    private void allBooks(){
        if(lists[0].length()==0)return;
        LinearLayout content=column(this);pad(content,18,16,18,24);
        TextView title=text(this,"人气新书",22,TEXT,true);
        pad(title,0,0,0,14);
        content.addView(title);
        for(int i=0;i<lists[0].length();i++)addRow(content,lists[0].optJSONObject(i));
        sheet(this,content).show();
    }
    void detail(JSONObject b){
        boolean fq="fanqie".equals(b.optString("source"));
        LinearLayout body=column(this);pad(body,20,22,20,18);
        Dialog d=sheet(this,body);
        LinearLayout header=row(this);header.addView(cover(b),size(this,95,133));
        LinearLayout info=column(this);pad(info,16,0,0,0);
        info.addView(text(this,b.optString("title"),21,TEXT,true));
        TextView name=text(this,b.optString("author"),15,TEXT,false);pad(name,0,8,0,6);info.addView(name);
        String category=b.optString("category"),words=b.optString("words");
        info.addView(text(this,category+(category.isEmpty()||words.isEmpty()?"":" · ")+words,13,MUTED,false));
        info.addView(text(this,b.optString("votes"),14,ACCENT,true));header.addView(info,flex());
        pad(header,0,0,0,22);body.addView(header);
        TextView search=action(this,"在线搜这本书",!fq,v->{
            d.dismiss();
            startActivity(new Intent(this,OnlineSearchActivity.class).putExtra("plazaTitle",b.optString("title")));
        });
        if(fq){
            TextView catalog=action(this,"查看目录与下载",true,v->{
                d.dismiss();
                startActivity(new Intent(this,OnlineSearchActivity.class)
                        .putExtra("plazaFanqieId",b.optString("id")).putExtra("plazaTitle",b.optString("title")));
            });
            body.addView(actionRow(catalog,search));
        }else body.addView(search);
        TextView website=link(fq?"到番茄查看作品":"到起点查看作品",v->open(fq
                ? FanqieCharts.SITE+"/page/"+b.optString("id")
                : "https://"+host()+"/book/"+b.optString("id")+"/"));
        website.setGravity(Gravity.CENTER);
        website.setCompoundDrawables(null,null,icon(this,15,ACCENT,16),null);
        website.setCompoundDrawablePadding(dp(this,5));
        LinearLayout.LayoutParams params=size(this,-2,-2);
        params.gravity=Gravity.CENTER_HORIZONTAL;
        params.bottomMargin=dp(this,8);
        body.addView(website,params);
        body.addView(text(this,"作品简介",20,TEXT,true));
        TextView intro=text(this,b.optString("intro").isEmpty()?"暂无简介":b.optString("intro"),16,TEXT,false);intro.setLineSpacing(dp(this,7),1f);
        intro.setTextIsSelectable(true);pad(intro,0,12,0,14);body.addView(intro);
        body.addView(action(this,"关闭",false,v->d.dismiss()));d.show();
    }
    @Override protected void onDestroy(){
        timer.removeCallbacksAndMessages(null);
        if(fanqie!=null)fanqie.close();
        requestId++;
        for(Portal p:loaders)if(p!=null)p.close();
        super.onDestroy();
    }
}
