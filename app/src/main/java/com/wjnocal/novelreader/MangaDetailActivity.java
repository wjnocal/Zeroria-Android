package com.wjnocal.novelreader;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicMetadata;
import androidx.recyclerview.widget.*;
import java.util.*;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import com.wjnocal.novelreader.online.DiscoveryFilter;
import com.wjnocal.novelreader.online.ComicImages;
import com.wjnocal.novelreader.online.PixivText;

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
    private final ExecutorService metadata=Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private void space(LinearLayout row) {
        for (int n=1;n<row.getChildCount();n++)
            ((LinearLayout.LayoutParams)row.getChildAt(n).getLayoutParams()).leftMargin=Ink.dp(this,6);
    }
    private ComicSource.Manga manga,originalPixiv,localizedPixiv;
    private boolean originalText,machine;
    private List<ComicSource.Chapter> chapters;
    private boolean opening, reversed, grid;
    private RecyclerView list;
    private SharedPreferences prefs;
    private String sourceId,id,key,current="",lost="";
    private long bookId;
    private int mode, page, generation;
    private List<ComicSource.Chapter> raw;
    private String group;
    private boolean pixiv(){return ComicSources.PIX.equals(sourceId);}
    private boolean dex() { return ComicSources.DEX.equals(sourceId); }

    public static Intent createIntent(Context context, String source, String id) {
        return new Intent(context, MangaDetailActivity.class).putExtra("source", source).putExtra(EXTRA_ID, id);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sourceId=getIntent().getStringExtra("source");
        id=getIntent().getStringExtra(EXTRA_ID);
        if (id==null || sourceId==null) { finish(); return; }
        key=ChapterCatalog.key(sourceId,id);
        prefs=ChapterCatalog.prefs(this);
        mode=ChapterCatalog.mode(this,sourceId,id);
        group=prefs.getString("group."+key,"");
        grid=prefs.getBoolean("comicGrid",false);
        reversed=prefs.getBoolean("reverse."+key,false);
        list=new RecyclerView(this);
        list.setItemAnimator(null);
        Ink.pad(list,14,0,14,20);
        setContentView(Ink.screen(this,list,1));
        Ink.bars(this);
        load(false);
    }

    private void header() {
        content=Ink.column(this);
        LinearLayout bar=Ink.row(this);
        bar.addView(Ink.action(this,"‹ 返回",false,v->finish()),Ink.flex());
        bar.addView(Ink.action(this,"刷新",false,v->load(true)),Ink.flex());
        if (manga!=null && manga.webUrl!=null)
            bar.addView(Ink.action(this,"原站 ↗",false,v->ComicWeb.open(this,manga.webUrl)),Ink.flex());
        else if(pixiv() && id.matches("[1-9][0-9]{0,14}"))
            bar.addView(Ink.action(this,"原站 ↗",false,v->ComicWeb.open(this,
                    com.wjnocal.novelreader.online.PixivSource.workLink(id))),Ink.flex());
        space(bar);
        content.addView(bar);
        Ink.pad(content,0,10,0,8);
    }

    private void line(String text,int size) {
        TextView label=Ink.text(this,text,size,size>17?Ink.TEXT:Ink.MUTED,size>17);
        Ink.pad(label,4,8,4,6);
        content.addView(label);
    }

    private void load(boolean refresh) {
        int token=++generation, language=mode;
        header();
        line("正在读取作品和目录…",16);
        showList(Collections.emptyList());
        executor.execute(()->{
            try {
                ComicSource source=new ComicSources(this).reader(sourceId);
                ComicSource.Manga work=source.detail(id);
                ComicSource.Manga cached=pixiv()?PixivText.translate(this,work,false):null;
                runOnUiThread(()->{
                    if(generation!=token)return;
                    manga=work;
                    if(pixiv()){
                        originalPixiv=work;
                        machine=cached!=null;
                        localizedPixiv=machine?cached:PixivText.localized(work);
                        if(!originalText)manga=localizedPixiv;
                    }
                });
                ComicMetadata.enrich(this,work,false);
                List<ComicSource.Chapter> rows=ChapterCatalog.load(source,id,language,refresh);
                AppDatabase db=AppDatabase.getInstance(this);
                MangaRemoteBook remote=db.mangaRemoteBookDao().find(sourceId,id);
                String active="", previous="";
                int offset=0;
                if (remote!=null) {
                    BookEntity book=db.bookDao().getById(remote.bookId);
                    List<MangaRemoteChapter> saved=db.mangaRemoteChapterDao().getForBook(remote.bookId);
                    if (book!=null && book.currentChapterIndex>=0 && book.currentChapterIndex<saved.size()) {
                        MangaRemoteChapter old=saved.get(book.currentChapterIndex);
                        active=old.remoteId;
                        previous=old.displayLabel();
                        offset=book.currentPageIndex;
                    }
                }
                String resume=active,label=previous;
                int progress=offset;
                runOnUiThread(()->{
                    if (generation!=token || isDestroyed() || isFinishing()) return;
                    bookId=remote==null?0:remote.bookId;
                    current=resume;
                    lost=label;
                    page=progress;
                    if(pixiv()){
                        PixivLibrary library=new PixivLibrary(this);
                        library.visit(manga);
                        if(bookId==0)page=Math.min(manga.pageCount-1,library.p.getInt("page."+id,0));
                    }
                    raw=rows;
                    render();
                    if (dex() && !prefs.getBoolean("original."+id,false)) {
                        ComicSource.Manga copy=work.metadataCopy();
                        metadata.execute(()->{
                            ComicMetadata.enrich(this,copy,true);
                            runOnUiThread(()->{
                                if (generation!=token || isDestroyed() || isFinishing() || copy.note.isEmpty()) return;
                                manga=copy;
                                if (!list.canScrollVertically(-1) && !list.isComputingLayout()) render();
                            });
                        });
                    }
                });
            } catch (Exception error) {
                runOnUiThread(()->{
                    if (generation!=token || isDestroyed()) return;
                    header();
                    line(pixiv()?"作品暂时无法打开":"目录加载失败，书架记录已保留",18);
                    line(error.getMessage()==null?"请检查网络":error.getMessage(),14);
                    content.addView(Ink.action(this,"重试",true,v->load(true)));
                    if (dex()) content.addView(Ink.action(this,"切换语言",false,v->language()));
                    showList(Collections.emptyList());
                });
            }
        });
    }

    private void language() {
        new AlertDialog.Builder(this).setTitle("章节语言").setSingleChoiceItems(ChapterCatalog.MODES,mode,(d,i)->{
            d.dismiss();
            mode=i;
            prefs.edit().putInt("language."+key,i).apply();
            load(false);
        }).show();
    }

    private void groups() {
        Set<String> names=new LinkedHashSet<>();
        names.add("自动选择");
        for (ComicSource.Chapter c:raw) if (!c.group.isEmpty()) names.add(c.group);
        String[] options=names.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("优先汉化组 · 缺话时由其他组补全")
                .setItems(options,(d,i)->{
                    group=i==0?"":options[i];
                    prefs.edit().putString("group."+key,group).apply();
                    render();
                }).show();
    }

    private Bitmap jacket;
    private boolean fetching;
    private void banner() {
        FrameLayout card=new FrameLayout(this);
        card.setBackground(Ink.shape(this,Ink.PANEL,20));
        card.setClipToOutline(true);
        ImageView background=new ImageView(this);
        background.setScaleType(ImageView.ScaleType.CENTER_CROP);
        background.setAlpha(.32f);
        card.addView(background,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout row=Ink.row(this);
        row.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x3310182c,Ink.PANEL}));
        Ink.pad(row,14,18,12,18);
        ImageView cover=new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(Ink.shape(this,Ink.SOFT,10));
        cover.setClipToOutline(true);
        row.addView(cover,Ink.size(this,94,134));
        if (jacket!=null) {cover.setImageBitmap(jacket); background.setImageBitmap(jacket);}
        else if (!fetching && manga.coverUrl!=null && !manga.coverUrl.isEmpty()) {
            fetching=true;
            ComicSource.Manga item=manga;
            executor.execute(()->{
                try {
                    Bitmap image=ComicImages.thumbnail(this,new ComicSources(this),item);
                    runOnUiThread(()->{ if(!isDestroyed()) {
                        jacket=image;
                        cover.setImageBitmap(image); background.setImageBitmap(image);
                    }});
                } catch(Exception ignored) { runOnUiThread(()->fetching=false); }
            });
        }
        LinearLayout info=Ink.column(this);
        Ink.pad(info,14,0,0,0);
        TextView title=Ink.text(this,ComicMetadata.display(this,manga.title),21,Color.WHITE,true);
        title.setMaxLines(3); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);
        String nativeTitle=manga.nativeName.isEmpty()?manga.original:manga.nativeName;
        if (!nativeTitle.isEmpty() && !nativeTitle.equals(manga.title)) {
            TextView original=Ink.text(this,nativeTitle,12,0xffe4e2ef,false);
            original.setMaxLines(2); info.addView(original);
        }
        TextView meta=Ink.text(this,manga.author+"  ·  "+ComicSources.name(sourceId),12,0xffe4e2ef,false);
        Ink.pad(meta,0,8,0,4); info.addView(meta);
        info.addView(Ink.text(this,(pixiv()?manga.note+"  "+manga.year:manga.year+"  "+DiscoveryFilter.state(manga.status)),13,0xfff8e4c0,true));
        row.addView(info,Ink.flex());
        card.addView(row,new FrameLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams params=Ink.size(this,-1,-2);
        params.setMargins(0,Ink.dp(this,12),0,Ink.dp(this,10));
        content.addView(card,params);
        if(pixiv() && !manga.creatorId.isEmpty())creatorRow();
        if (!manga.tags.isEmpty()) {
            android.widget.HorizontalScrollView scroll=new android.widget.HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout tags=Ink.row(this);
            for (String tag:manga.tags) {
                if(pixiv()){
                    tags.addView(Ink.action(this,"#"+(originalText?tag:manga.tagNames.getOrDefault(tag,tag)),false,v->startActivity(
                            PixivPanel.related(this,tag,false,"插画".equals(manga.status)))));
                    continue;
                }
                int genre=Arrays.asList(DiscoveryFilter.GENRES).indexOf(tag);
                if (genre<1) continue;
                tags.addView(Ink.action(this,DiscoveryFilter.OPTIONS[0][genre]+" ↗",false,v->
                        startActivity(new Intent(this,MangaSearchActivity.class).putExtra("genre",genre))));
            }
            if (tags.getChildCount()>0) {space(tags); scroll.addView(tags); content.addView(scroll);}
        }
    }

    private void creatorRow(){
        LinearLayout row=Ink.row(this);
        Ink.pad(row,3,2,3,12);
        String url=getIntent().getStringExtra("pixivAvatar");
        if(url!=null && url.startsWith("https://i.pximg.net/")){
            ImageView avatar=new ImageView(this);
            avatar.setBackground(Ink.shape(this,Ink.SOFT,20));
            avatar.setClipToOutline(true);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            row.addView(avatar,Ink.size(this,38,38));
            ComicSource.Manga profile=new ComicSource.Manga();
            profile.source=sourceId;
            profile.coverUrl=url;
            metadata.execute(()->{
                try{
                    Bitmap image=ComicImages.thumbnail(this,new ComicSources(this),profile);
                    runOnUiThread(()->avatar.setImageBitmap(image));
                }catch(Exception ignored){runOnUiThread(()->avatar.setVisibility(View.GONE));}
            });
        }
        TextView name=Ink.text(this,manga.author,15,Ink.TEXT,true);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ink.pad(name,8,0,8,0);
        row.addView(name,Ink.flex());
        row.addView(Ink.text(this,"画师作品 ›",14,Ink.ACCENT,true));
        row.setMinimumHeight(Ink.dp(this,52));
        row.setOnClickListener(v->startActivity(PixivPanel.related(this,manga.creatorId,true,false)));
        Ink.ripple(row);
        content.addView(row);
    }

    private void translatePixiv(TextView button){
        if(prefs.getString("translator","").isEmpty()){
            new AlertDialog.Builder(this).setTitle("配置翻译服务")
                    .setMessage("可在漫画源管理的「语言与翻译」中填写 LibreTranslate 地址。")
                    .setPositiveButton("打开设置",(d,i)->startActivity(new Intent(this,ComicSettingsActivity.class)))
                    .setNegativeButton("取消",null).show();
            return;
        }
        new AlertDialog.Builder(this).setMessage("将这部作品的公开标题、简介和标签发送至已配置的翻译服务？")
                .setNegativeButton("取消",null).setPositiveButton("翻译",(d,i)->{
                    int token=generation;
                    ComicSource.Manga item=originalPixiv;
                    button.setEnabled(false);button.setText("翻译中…");
                    metadata.execute(()->{
                        try{
                            ComicSource.Manga copy=PixivText.translate(this,item,true);
                            if(copy==null)throw new IllegalStateException();
                            runOnUiThread(()->{
                                if(token!=generation)return;
                                machine=true;originalText=false;manga=localizedPixiv=copy;render();
                            });
                        }catch(Exception e){runOnUiThread(()->{
                            if(token==generation){button.setEnabled(true);button.setText("翻译失败，重试");}
                        });}
                    });
                }).show();
    }

    private void pixivPages(){
        LinearLayout series=Ink.row(this);
        if(!manga.previous.isEmpty())series.addView(Ink.action(this,"上一篇",false,v->
                startActivity(createIntent(this,sourceId,manga.previous))),Ink.flex());
        if(!manga.seriesId.isEmpty())series.addView(Ink.action(this,"系列目录",false,v->
                startActivity(PixivLibrary.feed(this,"series",manga.seriesId))),Ink.flex());
        if(!manga.next.isEmpty())series.addView(Ink.action(this,"下一篇",false,v->
                startActivity(createIntent(this,sourceId,manga.next))),Ink.flex());
        if(series.getChildCount()>0){
            line(manga.seriesTitle,15);
            space(series);content.addView(series);
        }
        LinearLayout language=Ink.row(this);
        language.addView(Ink.action(this,originalText?"中文优先":machine?"机器翻译 · 看原文":"看原文",false,v->{
            originalText=!originalText;
            manga=originalText?originalPixiv:localizedPixiv;
            render();
        }),Ink.flex());
        if(!machine)language.addView(Ink.action(this,"翻译资料",false,v->translatePixiv((TextView)v)),Ink.flex());
        language.addView(Ink.action(this,"相似作品",false,v->
                startActivity(PixivLibrary.feed(this,"similar",id))),Ink.flex());
        space(language);Ink.pad(language,0,6,0,8);content.addView(language);
        LinearLayout buttons=Ink.row(this);
        int count=manga.pageCount;
        boolean resume=page>0 && page<count;
        buttons.addView(Ink.action(this,resume?"继续 · 第 "+(page+1)+" 页":"开始阅读",true,v->open(0)),Ink.flex());
        TextView save=Ink.action(this,bookId>0?"已在书架 ✓":"收藏到书架",false,v->open(-1));
        save.setEnabled(bookId==0);
        buttons.addView(save,Ink.flex());
        space(buttons);
        content.addView(buttons);
        if(bookId>0)content.addView(Ink.action(this,"管理离线阅读",false,v->ComicDownloads.manage(this,bookId)));
        if(count>1)line("选择起始页 · 共 "+count+" 页",18);
        showList(count>1?chapters:Collections.emptyList());
    }

    private void render() {
        chapters=ChapterCatalog.chosen(this,sourceId,id,raw);
        header();
        banner();
        if (!manga.score.isEmpty()) line("Bangumi  ★ "+manga.score,14);
        if (dex() && (!manga.note.isEmpty() || prefs.getBoolean("original."+id,false))) {
            boolean original=prefs.getBoolean("original."+id,false);
            content.addView(Ink.action(this,original?"恢复资料补全":manga.note+" · 查看原资料",false,v->{
                prefs.edit().putBoolean("original."+id,!original).apply(); load(false);
            }));
        }
        if (!manga.description.isEmpty()) {
            TextView summary=Ink.text(this,ComicMetadata.display(this,manga.description),14,Ink.MUTED,false);
            Ink.pad(summary,3,10,3,12);
            summary.setMaxLines(3);
            summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
            summary.setOnClickListener(v->summary.setMaxLines(summary.getMaxLines()==3?Integer.MAX_VALUE:3));
            content.addView(summary);
            if (manga.description.length()>70) {
                TextView more=Ink.text(this,"展开简介 ↓",13,Ink.ACCENT,true);
                Ink.pad(more,3,0,0,10);
                more.setOnClickListener(v->{summary.performClick(); more.setText(summary.getMaxLines()==3?"展开简介 ↓":"收起简介 ↑");});
                content.addView(more);
            }
        }
        if(pixiv()){pixivPages();return;}
        LinearLayout tools=Ink.row(this);
        if (dex()) {
            tools.addView(Ink.action(this,ChapterCatalog.MODES[mode]+" ▾",false,v->language()),Ink.flex());
            tools.addView(Ink.action(this,group.isEmpty()?"汉化组":group,false,v->groups()),Ink.flex());
        }
        tools.addView(Ink.action(this,reversed?"倒序 ↓":"正序 ↑",false,v->{
            reversed=!reversed;
            prefs.edit().putBoolean("reverse."+key,reversed).apply();
            render();
        }),Ink.flex());
        if (ChapterCatalog.readable(chapters)) {
            int start=-1,resume=-1;
            for (int i=0;i<chapters.size();i++) if (!chapters.get(i).unavailable) {
                if (start<0) start=i;
                if (chapters.get(i).id.equals(current)) resume=i;
            }
            int next=resume<0?start:resume;
            if (!current.isEmpty() && resume<0) {
                line("上次的 "+lost+" 不在当前目录，切换版本或返回原记录",14);
                content.addView(Ink.action(this,"打开书架原记录",false,v->
                        startActivity(MangaReaderActivity.createIntent(this,bookId,-1))));
            }
            LinearLayout buttons=Ink.row(this);
            buttons.addView(Ink.action(this,resume<0?"开始阅读":"继续 · 第 "+(page+1)+" 页",true,v->open(next)),Ink.flex());
            buttons.addView(Ink.action(this,bookId==0?"收藏到书架":"更新目录",false,v->open(-1)),Ink.flex());
            space(buttons);
            content.addView(buttons);
        } else {
            line(raw.isEmpty() ? (dex() && mode<3?"暂无中文章节，请切换语言或前往原站":"当前语言暂无章节") :
                    "章节需前往原站或暂不可用",16);
        }
        if (bookId!=0 && (dex() || sourceId.startsWith("komga-"))) {
            LinearLayout manage=Ink.row(this);
            boolean muted=prefs.getBoolean("mute."+bookId,false);
            manage.addView(Ink.action(this,muted?"启用追更":"追更中 ✓",false,v->{
                prefs.edit().putBoolean("mute."+bookId,!muted).apply();render();
            }),Ink.flex());
            if (sourceId.startsWith("komga-")) manage.addView(Ink.action(this,"下载与离线",false,v->
                    ComicDownloads.manage(this,bookId)),Ink.flex());
            space(manage); content.addView(manage);
        }
        LinearLayout heading=Ink.row(this);
        heading.addView(Ink.text(this,"章节目录 · "+chapters.size()+" 话",17,Ink.TEXT,true),Ink.flex());
        heading.addView(Ink.action(this,grid?"列表":"网格",false,v->{
            grid=!grid;
            prefs.edit().putBoolean("comicGrid",grid).apply(); render();
        }));
        Ink.pad(heading,2,12,0,8); content.addView(heading);
        space(tools);
        content.addView(tools);
        showList(chapters);
    }

    private void showList(List<ComicSource.Chapter> rows) {
        int columns=pixiv()?4:grid?3:1;
        int total=pixiv() && !rows.isEmpty()?rows.get(0).pageCount:rows.size();
        GridLayoutManager layout=new GridLayoutManager(this,columns);
        layout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup(){
            @Override public int getSpanSize(int pos) { return pos==0?columns:1; }
        });
        list.setLayoutManager(layout);
        final View head=content;
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>(){
            @Override public int getItemCount(){return 1+total;}
            @Override public int getItemViewType(int i){return i==0?0:1;}
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
                View v=type==0?head:Ink.text(MangaDetailActivity.this,"",14,Ink.TEXT,false);
                v.setLayoutParams(new RecyclerView.LayoutParams(-1,-2));
                return new RecyclerView.ViewHolder(v){};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder h,int pos) {
                if (pos==0) return;
                if(pixiv()){
                    TextView button=(TextView)h.itemView;
                    boolean selected=(bookId>0||page>0) && pos==page+1;
                    button.setText("第 "+pos+" 页");
                    button.setGravity(Gravity.CENTER);
                    button.setTextColor(selected?Ink.ACCENT:Ink.TEXT);
                    button.setBackground(Ink.shape(button.getContext(),selected?Ink.SOFT:Ink.SURFACE,12));
                    Ink.pad(button,0,12,0,12);
                    ((RecyclerView.LayoutParams)button.getLayoutParams()).setMargins(6,6,6,6);
                    button.setOnClickListener(v->save(0,pos-1));
                    return;
                }
                int index=reversed?rows.size()-pos:pos-1;
                ComicSource.Chapter c=rows.get(index);
                TextView t=(TextView)h.itemView;
                boolean active=c.id.equals(current);
                boolean read=prefs.contains("read."+bookId+"."+c.id);
                String status=c.unavailable?"不可用":active?"续读":read?"已读":"未读";
                String name=ComicMetadata.display(MangaDetailActivity.this,ChapterCatalog.label(c));
                String label=grid && !c.number.isEmpty()?"第 "+c.number+" 话":name;
                t.setText(label+"\n"+status+(grid?"":"   "+c.language+"   "+c.group));
                t.setTextColor(c.unavailable||read&&!active?Ink.MUTED:active?Ink.ACCENT:Ink.TEXT);
                t.setGravity(grid?Gravity.CENTER:Gravity.START);
                t.setBackground(Ink.shape(t.getContext(),Ink.SURFACE,12));
                Ink.pad(t,10,12,10,12);
                ((RecyclerView.LayoutParams)t.getLayoutParams()).setMargins(6,6,6,6);
                t.setOnClickListener(v->open(index));
                t.setEnabled(!c.unavailable);
            }
        });
    }

    private void open(int index) {
        if (opening) return;
        if (!current.isEmpty() && chapters.stream().noneMatch(c->current.equals(c.id)&&!c.unavailable)) {
            new AlertDialog.Builder(this).setTitle("上次阅读的版本已变化")
                    .setMessage("保留原目录，或改用当前目录并重新定位阅读进度？")
                    .setNegativeButton("保留",null).setPositiveButton("改用当前目录",(d,i)->save(index)).show();
        } else save(index);
    }

    private void save(int index) { save(index,-1); }

    private void save(int index,int targetPage) {
        if (opening) return;
        if(pixiv() && bookId==0 && index>=0){
            startActivity(MangaReaderActivity.preview(this,manga,targetPage>=0?targetPage:page));
            return;
        }
        opening=true;
        List<ComicSource.Chapter> snapshot=chapters;
        ComicSource.Manga work=manga;
        executor.execute(()->{
            try {
                long saved=MangaShelf.save(this,work,snapshot);
                runOnUiThread(()->{
                    opening=false;
                    if (isDestroyed() || isFinishing()) return;
                    bookId=saved;
                    if (index>=0) {
                        Intent intent=MangaReaderActivity.createIntent(this,saved,index);
                        if(pixiv() && targetPage>=0)intent.putExtra("pixivPage",targetPage);
                        startActivity(intent);
                    }
                    else {
                        Toast.makeText(this,"已保存到漫画书架",android.widget.Toast.LENGTH_SHORT).show();
                        load(false);
                    }
                });
                MangaShelf.downloadCover(getApplicationContext(),saved,work.coverUrl);
            } catch (Exception e) {
                runOnUiThread(()->{opening=false; Toast.makeText(this,"保存失败，原记录已保留",android.widget.Toast.LENGTH_SHORT).show();});
            }
        });
    }

    @Override protected void onRestart() {
        super.onRestart();
        if(pixiv() && bookId==0 && manga!=null && raw!=null){
            page=Math.min(manga.pageCount-1,new PixivLibrary(this).p.getInt("page."+id,0));
            render();
        }else if (bookId!=0) load(false);
    }

    @Override protected void onDestroy() {
        generation++;
        metadata.shutdownNow();
        executor.shutdownNow();
        super.onDestroy();
    }
}
