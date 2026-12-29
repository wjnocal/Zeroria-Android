package com.wjnocal.novelreader;

import android.content.Intent;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import com.wjnocal.novelreader.online.ComicImages;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.PixivSource;

import java.util.*;
import java.util.concurrent.*;

/** Separate, explicit Pixiv searches keep other providers' queries out of Pixiv. */
final class PixivPanel extends LinearLayout {
    private static final int MANGA=0, ILLUSTRATION=1, ARTIST=2;
    private static final String[] PERIODS={"daily","weekly","monthly","recommended","latest"};
    private MangaSearchActivity host;
    private ComicSources sources;
    private EditText query;
    private final LinearLayout header;
    private final LinearLayout controls;
    private final TextView notice;
    private final RecyclerView grid;
    private PixivLibrary library;
    private final HorizontalScrollView hints;
    private final LinearLayout words;
    private final View skeleton;
    private int sort;
    private int artistFilter;
    private String section="",sectionId="";
    private final LinearLayout profile;
    private float pull=-1;
    private final List<Manga> items=new ArrayList<>();
    private final Set<String> ids=new HashSet<>();
    private final ExecutorService requests=Executors.newFixedThreadPool(2);
    private final ExecutorService pictures=Executors.newFixedThreadPool(4);
    private static final Object RESIZE = new Object();
    private static final Object BADGES = new Object();
    private final Cards cards=new Cards();
    private Future<?> request;
    private int category,period,generation,page;
    private boolean titles,more;
    private String term="";

    static Intent related(MangaDetailActivity host,String value,boolean artist,boolean illustration){
        return new Intent(host,MangaSearchActivity.class).putExtra("pixivTerm",value)
                .putExtra("pixivCategory",artist?ARTIST:illustration?ILLUSTRATION:MANGA);
    }

    public PixivPanel(android.content.Context context) {
        super(context);
        setOrientation(VERTICAL);
        header = Ink.column(context);
        controls=Ink.column(context);
        Ink.pad(controls,16,2,16,6);
        header.addView(controls);
        profile=Ink.column(context);
        header.addView(profile);
        hints=new HorizontalScrollView(context);
        hints.setHorizontalScrollBarEnabled(false);
        hints.setVisibility(GONE);
        words=Ink.row(context);
        Ink.pad(words,14,0,14,5);
        hints.addView(words);
        header.addView(hints,Ink.size(context,-1,-2));
        notice=Ink.text(context,"",14,Ink.ACCENT,true);
        notice.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        notice.setMinHeight(Ink.dp(context,48));
        notice.setGravity(Gravity.CENTER);
        Ink.pad(notice,20,12,20,12);
        header.addView(notice,Ink.size(context,-1,-2));
        boolean tablet = TabletLayout.enabled(context);
        grid = tablet ? new TabletComicGrid(context, 10) : new RecyclerView(context);
        skeleton = tablet ? ((TabletComicGrid) grid).placeholders(true) : Ink.row(context);
        if (!tablet) Ink.pad(skeleton,10,4,10,4);
        ComicUi.loading(skeleton,false);
        addView(skeleton);
        grid.setItemAnimator(null);
        Ink.pad(grid,10,0,10,14);
        grid.setClipToPadding(false);
        addView(grid,new LayoutParams(-1,0,1));
    }

    PixivPanel(MangaSearchActivity host,EditText field,ComicSources sources){
        this(host);
        this.host=host;
        this.sources=sources;
        query=field;
        library=new PixivLibrary(host);
        category=host.getIntent().getIntExtra("pixivCategory",MANGA);
        String start=host.getIntent().getStringExtra("pixivSection");
        if(start!=null){section=start;sectionId=host.getIntent().getStringExtra("pixivId");}
        query.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){suggest();}
        });
        OnFocusChangeListener focus=query.getOnFocusChangeListener();
        query.setOnFocusChangeListener((v,on)->{
            if(focus!=null)focus.onFocusChange(v,on);
            suggest();
        });
        if (grid instanceof TabletComicGrid) {
            ((TabletComicGrid) grid).setColumns(library.p.getInt("tabletColumns", 0));
        } else for(int i=0;i<columns();i++){
            View card=new View(host);
            card.setBackground(Ink.shape(host,Ink.SOFT,14));
            LayoutParams lp=new LayoutParams(0,Ink.dp(host,i%2==0?180:152),1);
            lp.setMargins(Ink.dp(host,6),0,Ink.dp(host,6),0);
            ((LinearLayout) skeleton).addView(card,lp);
        }
        if (!(grid instanceof TabletComicGrid)) grid.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r <= l || r - l == oldR - oldL || grid.getAdapter() == null) return;
            StaggeredGridLayoutManager layout = (StaggeredGridLayoutManager) grid.getLayoutManager();
            if (layout.getSpanCount() != columns()) layout.setSpanCount(columns());
            if (!items.isEmpty()) cards.notifyItemRangeChanged(0, items.size(), RESIZE);
        });
        grid.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener(){
            @Override public boolean onInterceptTouchEvent(RecyclerView rv,MotionEvent e){
                if(e.getActionMasked()==MotionEvent.ACTION_DOWN)pull=rv.canScrollVertically(-1)?-1:e.getY();
                if(e.getActionMasked()==MotionEvent.ACTION_UP && pull>=0 && !rv.canScrollVertically(-1)
                        && e.getY()-pull>Ink.dp(host,92) && request==null)rv.post(()->{if(isShown())search();});
                return false;
            }
        });
        grid.addOnScrollListener(new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView v,int dx,int dy){
                if(dy>0 && more && request==null && !v.canScrollVertically(1))load();
            }
        });
    }

    View header() { return header; }

    void setActive(boolean active) {
        header.setVisibility(active ? VISIBLE : GONE);
        setVisibility(active ? VISIBLE : GONE);
    }

    private int columns() {
        boolean wide = grid.getWidth() > 0 ? grid.getWidth() >= Ink.dp(host, 600)
                : getResources().getConfiguration().screenWidthDp >= 600;
        return library.p.getInt("columns", wide ? 3 : 2);
    }

    private void suggest(){
        words.removeAllViews();
        hints.setVisibility(GONE);
        if(getVisibility()!=VISIBLE || !query.hasFocus() || category==ARTIST)return;
        for(String word:library.suggestions(input())){
            if(words.getChildCount()>=10)break;
            TextView item=Ink.action(host,word,false,v->submit(word));
            item.setTextSize(13);
            LayoutParams chip=Ink.size(host,-2,-2);
            chip.rightMargin=Ink.dp(host,8);
            words.addView(item,chip);
        }
        if(words.getChildCount()>0)hints.setVisibility(VISIBLE);
    }

    private void submit(String value){
        query.setText(value);
        host.dismissKeyboard();
        search();
    }

    private void options(){
        ComicUi.Menu menu=new ComicUi.Menu(host,"Pixiv 浏览设置");
        menu.add(11,"最近浏览",()->library.history(host));
        menu.add(1,"关注与动态",()->library.showFollows(host));
        if (grid instanceof TabletComicGrid) {
            int preferred = library.p.getInt("tabletColumns", 0);
            String[] names = {"自动", "双列", "三列"};
            int current = preferred == 2 ? 1 : preferred == 3 ? 2 : 0;
            menu.add(2, "画廊列数 · " + names[current], () ->
                    Ink.alert(host).setTitle("画廊列数").setSingleChoiceItems(names, current, (d, index) -> {
                        d.dismiss();
                        int value = index == 0 ? 0 : index + 1;
                        library.p.edit().putInt("tabletColumns", value).apply();
                        ((TabletComicGrid) grid).setColumns(value);
                        skeleton.requestLayout();
                    }).show());
        } else menu.add(2,columns()==2?"切换三列":"切换双列",()->{
            library.p.edit().putInt("columns",columns()==2?3:2).apply();
            if(grid.getLayoutManager()!=null){
                ((StaggeredGridLayoutManager)grid.getLayoutManager()).setSpanCount(columns());
                if (!items.isEmpty()) cards.notifyItemRangeChanged(0, items.size(), RESIZE);
            }
        });
        menu.add(16,"排序 · "+new String[]{"站点顺序","最新投稿","浏览热度"}[sort],()->{
            String[] labels=items.stream().anyMatch(m->m.views>0)?
                    new String[]{"站点顺序","最新投稿","浏览热度"}:new String[]{"站点顺序","最新投稿"};
            Ink.alert(host).setTitle("排序已加载的作品")
                    .setSingleChoiceItems(labels,sort,(d,i)->{
                        d.dismiss();
                        boolean badgesChanged = (sort == 2) != (i == 2);
                        sort = i;
                        if(i==0){search();return;}
                        order(items.size());
                        if (badgesChanged && !items.isEmpty()) {
                            cards.notifyItemRangeChanged(0, items.size(), BADGES);
                        }
                        grid.scrollToPosition(0);
                    }).show();
        });
        menu.add(13,"按标题文字屏蔽",this::languages);
        menu.add(5,"搜索历史与热门标签",()->choices());
        menu.add(8,"清空搜索历史",()->{library.p.edit().remove("queries").remove("related").apply();suggest();});
        if(library.p.contains("hidden"))menu.add(23,"解除全部屏蔽",()->{library.p.edit().remove("hidden").apply();search();});
        menu.add(15,"Pixiv 原站 ↗",()->ComicWeb.pixiv(host,input()));
        menu.show();
    }

    private void order(int previousSize) {
        if (sort == 0) return;
        // Only existing instances are reordered. Appending a sorted page can insert
        // several disjoint ranges between them without invalidating existing covers.
        List<Manga> before = new ArrayList<>(items.subList(0, previousSize));
        if (sort == 1) items.sort((a,b) -> Long.compare(Long.parseLong(b.id), Long.parseLong(a.id)));
        if (sort == 2) items.sort((a,b) -> Integer.compare(b.views, a.views));
        if (previousSize == 0) return;
        DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return before.size(); }
            @Override public int getNewListSize() { return items.size(); }
            @Override public boolean areItemsTheSame(int from, int to) {
                return before.get(from).id.equals(items.get(to).id);
            }
            @Override public boolean areContentsTheSame(int from, int to) {
                return before.get(from) == items.get(to);
            }
        }).dispatchUpdatesTo(cards);
    }

    private void languages(){
        String[] names={"日文","韩文","中文或纯汉字","拉丁字母","其他"};
        Set<String> selected=new HashSet<>(library.p.getStringSet("languages",Collections.emptySet()));
        boolean[] states=new boolean[names.length];
        for(int i=0;i<names.length;i++)states[i]=selected.contains(names[i]);
        Ink.alert(host).setTitle("按标题文字屏蔽 · 识别可能有误")
                .setMultiChoiceItems(names,states,(d,i,on)->{if(on)selected.add(names[i]);else selected.remove(names[i]);})
                .setPositiveButton("确定",(d,i)->{library.p.edit().putStringSet("languages",selected).apply();search();})
                .setNegativeButton("取消",null).show();
    }

    private void choices(){
        ComicUi.Menu menu=new ComicUi.Menu(host,"搜索历史与热门标签");
        List<String> all=library.suggestions("");
        if(all.isEmpty())menu.add(5,"查看推荐并获取热门标签",()->{period=3;category=MANGA;submit("");});
        for(String value:all)menu.add(5,value,()->{if(category==ARTIST)category=MANGA;submit(value);});
        menu.show();
    }

    private void quick(Manga item,ImageView image){
        ComicUi.Menu menu=new ComicUi.Menu(host,"作品预览");
        ImageView preview=new ImageView(host);
        preview.setImageDrawable(image.getDrawable());
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Ink.pad(preview,12,12,12,12);
        menu.box.addView(preview,Ink.size(host,-1,198));
        menu.add(1,item.title,()->host.open(item));
        menu.add(0,"收藏到漫画书架",()->requests.execute(()->{
            try{
                PixivSource source=new PixivSource();
                Manga full=source.detail(item.id);
                long id=com.wjnocal.novelreader.online.MangaShelf.save(host,full,source.directory(full.id));
                toast("已收藏到书架");
                com.wjnocal.novelreader.online.MangaShelf.downloadCover(host,id,full.coverUrl);
            }catch(Exception error){toast("收藏失败，请稍后重试");}
        }));
        menu.add(8,"屏蔽作品",()->hide(item.id));
        if(!item.creatorId.isEmpty())menu.add(8,"屏蔽画师",()->hide("user."+item.creatorId));
        menu.show();
    }

    private void hide(String key){
        library.block(key);
        for (int i = items.size() - 1; i >= 0; i--) {
            if (library.hidden(items.get(i))) {
                items.remove(i);
                cards.notifyItemRemoved(i);
            }
        }
        if(items.isEmpty()){
            if(more)load();else message("作品已屏蔽 · 点此管理",this::options);
        }
    }

    private void toast(String text){host.runOnUiThread(()->Toast.makeText(host,text,Toast.LENGTH_SHORT).show());}

    private String input(){return query.getText().toString().trim();}

    private void choice(LinearLayout row,String name,boolean active,boolean primary,Runnable run){
        TextView label=Ink.text(host,name,primary?15:13,active?Ink.ACCENT:Ink.MUTED,active);
        label.setGravity(Gravity.CENTER);
        label.setSelected(active);
        label.setMinHeight(Ink.dp(host,48));
        if(active)label.setBackground(primary?Ink.card(host,13):
                new android.graphics.drawable.InsetDrawable(Ink.shape(host,Ink.SOFT,12),0,Ink.dp(host,5),0,Ink.dp(host,5)));
        label.setOnClickListener(v->run.run());
        Ink.ripple(label);
        row.addView(label,Ink.flex());
    }

    private void controls(){
        controls.removeAllViews();
        LinearLayout tabs=Ink.row(host);
        tabs.setBackground(Ink.shape(host,Ink.SOFT,16));
        Ink.pad(tabs,3,3,3,3);
        String[] types={"漫画","插画","画师"};
        for(int i=0;i<types.length;i++){
            int value=i;
            choice(tabs,types[i],category==i,true,()->{
                if(category==value && section.isEmpty())return;
                section="";artistFilter=0;
                if(category==ARTIST && !PixivSource.publicId(input(),true).isEmpty())query.setText("");
                category=value;
                search();
            });
        }
        choice(tabs,"更多",false,true,this::options);
        controls.addView(tabs);
        query.setHint(category==ARTIST?"画师 ID 或主页链接":titles?"标题、简介或作品 ID":"标签、作品 ID 或链接");
        if(!section.isEmpty())return;
        if(category==ARTIST){
            if(!PixivSource.publicId(term,true).isEmpty()){
                LinearLayout filter=Ink.row(host);
                for(int i=0;i<3;i++){
                    int n=i;
                    choice(filter,new String[]{"全部投稿","漫画作品","插画作品"}[i],artistFilter==i,false,
                            ()->{artistFilter=n;search();});
                }
                controls.addView(filter);
            }
            return;
        }
        LinearLayout filters=Ink.row(host);
        Ink.pad(filters,0,3,0,0);
        if(term.isEmpty()){
            String[] names={"日榜","周榜","月榜","推荐","新作"};
            for(int i=0;i<names.length;i++){
                int value=i;
                choice(filters,names[i],period==i,false,()->{period=value;search();});
            }
        }else{
            choice(filters,"标签",!titles,false,()->{titles=false;search();});
            choice(filters,"标题与简介",titles,false,()->{titles=true;search();});
        }
        controls.addView(filters);
    }

    private void message(String text,Runnable action){
        notice.setVisibility(text.isEmpty()?GONE:VISIBLE);
        notice.setText(text);
        notice.setOnClickListener(action==null?null:v->action.run());
        notice.setClickable(action!=null);
    }

    void stop(){
        generation++;
        if(request!=null)request.cancel(true);
        request=null;
        more=false;
        page=0;
        profile.removeAllViews();profile.setPadding(0,0,0,0);
        grid.setAdapter(null);
        ids.clear();
        items.clear();
        ComicUi.loading(skeleton,false);
    }

    void close(){
        stop();
        requests.shutdownNow();
        pictures.shutdownNow();
    }

    void search(){
        String text=input();
        if(!text.isEmpty())section="";
        if(text.startsWith("https://") && !PixivSource.publicId(text,true).isEmpty())category=ARTIST;
        String work=PixivSource.publicId(text,false);
        if(!work.isEmpty() && (category!=ARTIST || text.startsWith("https://"))){
            if(items.isEmpty() && request==null){
                controls();
                message("清空搜索查看榜单",null);
            }
            host.startActivity(MangaDetailActivity.createIntent(host,ComicSources.PIX,work));
            return;
        }
        stop();
        term=text;
        host.dismissKeyboard();
        if(category!=ARTIST)library.remember("queries",text,18);
        controls();

        if(category==ARTIST && PixivSource.publicId(term,true).isEmpty()){
            message(term.isEmpty()?"输入画师 ID 或主页链接，查看近期公开作品":"按昵称查找画师需前往 Pixiv 原站 ↗",
                    term.isEmpty()?null:()->ComicWeb.pixiv(host,term));
            return;
        }
        load();
    }

    private void load(){
        if(request!=null)return;
        int token=generation, next=page+1, type=category;
        String word=term, chart=PERIODS[period];
        boolean byTitle=titles;
        String scope=section;
        int filter=artistFilter;
        more=false;
        if(page==0)ComicUi.loading(skeleton,true);
        message(page==0?"正在加载作品…":"正在加载更多…",null);
        long started=android.os.SystemClock.elapsedRealtime();
        request=requests.submit(()->{
            try{
                PixivSource source=new PixivSource();
                PixivSource.Results data=scope.equals("series")?source.series(sectionId,next):
                        scope.equals("similar")?source.related(sectionId):
                        scope.equals("following")?following(source,next):
                        type==ARTIST?source.profile(PixivSource.publicId(word,true),next,filter):
                        word.isEmpty()?source.discover(next,type==ILLUSTRATION,chart):
                        source.browse(word,next,type==ILLUSTRATION,byTitle,chart);
                host.runOnUiThread(()->{
                    if(token!=generation)return;
                    request=null;
                    ComicUi.loading(skeleton,false);
                    com.wjnocal.novelreader.online.ChapterCatalog.prefs(host).edit()
                            .putLong("latency.pixiv",Math.max(1,android.os.SystemClock.elapsedRealtime()-started)).apply();
                    page=next;
                    more=data.more;
                    if(next==1 && type==ARTIST)artistHeader(PixivSource.publicId(word,true),data);
                    int start=items.size();
                    library.tags(word.isEmpty()?"popular":"related",data.suggestions);
                    for(Manga m:data.items)if(!library.hidden(m) && ids.add(m.id))items.add(m);
                    if(sort==2 && start==0 && items.stream().noneMatch(m->m.views>0))sort=0;
                    int count=items.size()-start;
                    if (count > 0) order(start);
                    if(next%3==1)pictures.submit(()->ComicImages.manage(host,false));
                    if(count>0 && start==0){
                        // Reset both lanes together after replacing a query, including after IME resize.
                        int columns=columns();
                        grid.setLayoutManager(new StaggeredGridLayoutManager(columns,RecyclerView.VERTICAL));
                        grid.setAdapter(cards);
                        Ink.reveal(grid);
                    }else if(count>0 && sort==0){
                        cards.notifyItemRangeInserted(start,count);
                    }
                    if(count==0 && more)message("本页没有更多公开作品，点此加载下一页",this::load);
                    else if(items.isEmpty())message("未找到公开的全年龄作品 · 查看原站 ↗",()->ComicWeb.pixiv(host,word));
                    else if(!data.heading.isEmpty())message(data.heading,null);
                    else if(type==ARTIST)message("",null);
                    else if(period==4 && word.isEmpty())message("按投稿时间 · "+(type==ILLUSTRATION?"イラスト":"漫画")+" 标签",null);
                    else if(period==3 && word.isEmpty())message("热门标签 ›",this::choices);
                    else message("",null);
                });
            }catch(Exception error){
                host.runOnUiThread(()->{
                    if(token!=generation)return;
                    request=null;
                    ComicUi.loading(skeleton,false);
                    com.wjnocal.novelreader.online.ChapterCatalog.prefs(host).edit().putLong("latency.pixiv",-1).apply();
                    message("Pixiv 加载失败 · 点此重试或打开原站",()->{
                        ComicUi.Menu menu=new ComicUi.Menu(host,"暂时无法加载");
                        menu.add(9,"重试",this::load);
                        menu.add(15,"打开原站",()->ComicWeb.pixiv(host,word));
                        menu.show();
                    });
                });
            }
        });
    }

    private PixivSource.Results following(PixivSource source,int page)throws Exception{
        List<String> follow=library.follows();
        PixivSource.Results out=new PixivSource.Results();
        int start=(page-1)*5,end=Math.min(follow.size(),start+5);
        for(int i=start;i<end;i++){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            out.items.addAll(source.artist(follow.get(i)).items);
        }
        out.items.sort((a,b)->Long.compare(Long.parseLong(b.id),Long.parseLong(a.id)));
        out.heading="关注动态 · 按画师分组加载";
        out.more=end<follow.size();
        return out;
    }

    private void portrait(ImageView view,String url){
        if(!url.startsWith("https://i.pximg.net/"))return;
        Manga image=new Manga();image.source=ComicSources.PIX;image.coverUrl=url;
        pictures.execute(()->{
            try{
                Bitmap bitmap=ComicImages.thumbnail(host,sources,image);
                host.runOnUiThread(()->{if(view.isAttachedToWindow())view.setImageBitmap(bitmap);});
            }catch(Exception ignored){}
        });
    }

    private void artistHeader(String uid,PixivSource.Results data){
        library.p.edit().remove("unseen."+uid).apply();
        FrameLayout hero=new FrameLayout(host);
        hero.setBackground(Ink.shape(host,Ink.PANEL,20));
        hero.setClipToOutline(true);
        ImageView backdrop=new ImageView(host);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(.28f);
        hero.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        portrait(backdrop,data.banner);
        LinearLayout row=Ink.row(host);
        Ink.pad(row,12,14,12,14);
        ImageView avatar=new ImageView(host);
        avatar.setBackground(Ink.shape(host,Ink.SOFT,24));avatar.setClipToOutline(true);
        row.addView(avatar,Ink.size(host,48,48));portrait(avatar,data.avatar);
        LinearLayout intro=Ink.column(host);
        Ink.pad(intro,10,0,8,0);
        TextView name=Ink.text(host,data.artistName,16,Ink.WHITE,true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        intro.addView(name);
        if(!data.bio.isEmpty()){
            TextView bio=Ink.text(host,data.bio,12,Ink.WHITE,false);
            bio.setMaxLines(2);bio.setEllipsize(TextUtils.TruncateAt.END);
            intro.addView(bio);
            intro.setOnClickListener(v->Ink.alert(host).setTitle(data.artistName)
                    .setMessage(data.bio).setPositiveButton("关闭",null).show());
        }
        row.addView(intro,Ink.flex());
        long last=artistFilter!=0 || data.items.isEmpty()?0:Long.parseLong(data.items.get(0).id);
        TextView follow=Ink.action(host,library.follows().contains(uid)?"已关注":"关注",true,v->{
            library.follow(uid,data.artistName,last);
            ((TextView)v).setText(library.follows().contains(uid)?"已关注":"关注");
        });
        row.addView(follow);
        hero.addView(row,new FrameLayout.LayoutParams(-1,-2));
        Ink.pad(profile,16,2,16,8);profile.addView(hero);
    }

    private final class Card extends RecyclerView.ViewHolder {
        final ImageView image=new ImageView(host);
        final TextView badge=Ink.text(host,"",11,Ink.WHITE,true);
        final TextView rank=Ink.text(host,"",12,Ink.WHITE,true);
        final TextView title=Ink.text(host,"",14,Ink.TEXT,true);
        final TextView author=Ink.text(host,"",12,Ink.MUTED,false);
        final ImageView avatar=new ImageView(host);
        Future<?> picture;
        Manga bound;

        Card(LinearLayout box){
            super(box);
            Ink.pad(box,6,6,6,5);
            FrameLayout frame = new FrameLayout(host) {
                @Override protected void onMeasure(int width, int height) {
                    if (grid instanceof TabletComicGrid && bound != null) {
                        float ratio = bound.width <= 0 ? 1f :
                                Math.max(.78f, Math.min(1.45f, bound.height / (float) bound.width));
                        int artHeight = ((TabletComicGrid)grid).pixivHeight(MeasureSpec.getSize(width),ratio);
                        height = MeasureSpec.makeMeasureSpec(artHeight, MeasureSpec.EXACTLY);
                    }
                    super.onMeasure(width, height);
                }
            };
            frame.setBackground(Ink.shape(host,Ink.SOFT,14));
            frame.setClipToOutline(true);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(image,new FrameLayout.LayoutParams(-1,-1));
            for(TextView tag:new TextView[]{badge,rank}){
                tag.setBackground(Ink.shape(host,tag==rank?Ink.FILL:0xcc181b24,8));
                tag.setSingleLine();
                tag.setEllipsize(TextUtils.TruncateAt.END);
                Ink.pad(tag,7,3,7,3);
                FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-2,-2,
                        tag==rank?Gravity.TOP|Gravity.START:Gravity.BOTTOM|Gravity.END);
                int gap=Ink.dp(host,7);
                p.setMargins(gap,gap,gap,gap);
                frame.addView(tag,p);
            }
            box.addView(frame,Ink.size(host,-1,170));
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            Ink.pad(title,3,7,3,2);
            box.addView(title);
            author.setSingleLine();
            author.setEllipsize(TextUtils.TruncateAt.END);
            Ink.pad(author,3,0,3,3);
            LinearLayout artist=Ink.row(host);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setClipToOutline(true);
            avatar.setBackground(Ink.shape(host,Ink.SOFT,14));
            artist.addView(avatar,Ink.size(host,23,23));
            artist.addView(author,Ink.flex());
            artist.setMinimumHeight(Ink.dp(host,48));
            Ink.ripple(artist);
            box.addView(artist);
            artist.setOnClickListener(v->{
                if(bound!=null && !bound.creatorId.isEmpty())host.startActivity(new Intent(host,MangaSearchActivity.class)
                        .putExtra("pixivCategory",ARTIST).putExtra("pixivTerm",bound.creatorId));
            });
            box.setOnLongClickListener(v->{if(bound!=null)quick(bound,image);return true;});
            box.setOnClickListener(v->{if(bound!=null)host.open(bound);});
            Ink.ripple(box);
        }

        void release(){
            bound=null;
            if(picture!=null)picture.cancel(true);
            ComicUi.setCover(image,null,false);
            avatar.setImageDrawable(null);
        }

        void bindBadges(Manga m) {
            badge.setText(sort==2 && m.views>0?android.text.TextUtils.concat(
                    java.text.NumberFormat.getIntegerInstance().format(m.views)," 浏览"):m.pageCount+" 页");
            badge.setVisibility(m.pageCount>1 || sort==2?VISIBLE:GONE);
            rank.setText(host.getString(R.string.pixiv_rank, m.rank));
            rank.setVisibility(m.rank>0 && sort!=2?VISIBLE:GONE);
        }

        void resize(Manga m) {
            View frame=(View)image.getParent();
            if (grid instanceof TabletComicGrid) {
                frame.requestLayout();
                return;
            }
            int columns=((StaggeredGridLayoutManager)grid.getLayoutManager()).getSpanCount();
            int width=(grid.getMeasuredWidth()-grid.getPaddingLeft()-grid.getPaddingRight())/columns-Ink.dp(host,12);
            float ratio=m.width<=0?1f:Math.max(.78f,Math.min(1.45f,m.height/(float)m.width));
            frame.getLayoutParams().height=width>0?Math.round(width*ratio):Ink.dp(host,170);
            frame.requestLayout();
        }

        void bind(Manga m){
            release();
            bound=m;
            title.setText(com.wjnocal.novelreader.online.ComicMetadata.display(host,
                    m.zhTitle.isEmpty()?m.title:m.zhTitle));
            author.setText(m.author);
            avatar.setVisibility(m.avatar.startsWith("https://i.pximg.net/")?VISIBLE:GONE);
            bindBadges(m);
            resize(m);
            picture=pictures.submit(()->{
                try{
                    Bitmap thumb=ComicImages.thumbnail(host,sources,m);
                    host.runOnUiThread(()->{if(bound==m && !host.isDestroyed()){
                        ComicUi.setCover(image,thumb,true);
                    }});
                }catch(Exception ignored){ /* Text and detail navigation remain available. */ }
                if(!Thread.currentThread().isInterrupted() && m.avatar.startsWith("https://i.pximg.net/")){
                    Manga profile=new Manga();profile.source=ComicSources.PIX;profile.coverUrl=m.avatar;
                    try{
                        Bitmap icon=ComicImages.thumbnail(host,sources,profile);
                        host.runOnUiThread(()->{if(bound==m && !host.isDestroyed())avatar.setImageBitmap(icon);});
                    }catch(Exception ignored){host.runOnUiThread(()->{if(bound==m)avatar.setVisibility(GONE);});}
                }
            });
        }
    }

    private final class Cards extends RecyclerView.Adapter<Card>{
        @Override public int getItemCount(){return items.size();}
        @Override public Card onCreateViewHolder(ViewGroup parent,int type){return new Card(Ink.column(host));}
        @Override public void onBindViewHolder(Card card,int position){card.bind(items.get(position));}
        @Override public void onBindViewHolder(Card card, int position, List<Object> payloads) {
            Manga item = items.get(position);
            if (payloads.isEmpty() || card.bound != item) {
                card.bind(item);
                return;
            }
            if (payloads.contains(BADGES)) card.bindBadges(item);
            if (payloads.contains(RESIZE)) card.resize(item);
        }
        @Override public void onViewRecycled(Card card){card.release();}
    }
}
