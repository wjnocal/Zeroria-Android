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
    private boolean opening, reversed, grid;
    private RecyclerView list;
    private SharedPreferences prefs;
    private String sourceId,id,key,current="",lost="";
    private long bookId;
    private int mode, page, generation;
    private List<ComicSource.Chapter> raw;
    private String group;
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
                runOnUiThread(()->{ if (generation==token) manga=work; });
                ComicMetadata.enrich(this,work,true);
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
                    raw=rows;
                    render();
                });
            } catch (Exception error) {
                runOnUiThread(()->{
                    if (generation!=token || isDestroyed()) return;
                    header();
                    line("目录加载失败，书架记录已保留",18);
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

    private void render() {
        chapters=ChapterCatalog.chosen(this,sourceId,id,raw);
        header();
        line(ComicMetadata.display(this,manga.title),24);
        if (!manga.score.isEmpty()) line("Bangumi  ★ "+manga.score,14);
        if (dex() && (!manga.note.isEmpty() || prefs.getBoolean("original."+id,false))) {
            boolean original=prefs.getBoolean("original."+id,false);
            content.addView(Ink.action(this,original?"恢复资料补全":manga.note+" · 查看原资料",false,v->{
                prefs.edit().putBoolean("original."+id,!original).apply(); load(false);
            }));
        }
        line(manga.author+"  ·  "+ComicSources.name(sourceId),14);
        if (!manga.description.isEmpty()) line(ComicMetadata.display(this,manga.description),14);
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
            content.addView(buttons);
        } else {
            line(raw.isEmpty() ? (dex() && mode<3?"暂无中文章节，请切换语言或前往原站":"当前语言暂无章节") :
                    "章节需前往原站或暂不可用",16);
        }
        line("章节目录 · "+chapters.size()+" 话",19);
        content.addView(tools);
        showList(chapters);
    }

    private void showList(List<ComicSource.Chapter> rows) {
        int columns=grid?3:1;
        GridLayoutManager layout=new GridLayoutManager(this,columns);
        layout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup(){
            @Override public int getSpanSize(int pos) { return pos==0?columns:1; }
        });
        list.setLayoutManager(layout);
        final View head=content;
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>(){
            @Override public int getItemCount(){return 1+rows.size();}
            @Override public int getItemViewType(int i){return i==0?0:1;}
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
                View v=type==0?head:Ink.text(MangaDetailActivity.this,"",14,Ink.TEXT,false);
                v.setLayoutParams(new RecyclerView.LayoutParams(-1,-2));
                return new RecyclerView.ViewHolder(v){};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder h,int pos) {
                if (pos==0) return;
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

    private void save(int index) {
        if (opening) return;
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
                    if (index>=0) startActivity(MangaReaderActivity.createIntent(this,saved,index));
                    else {
                        Toast.makeText(this,"已保存到漫画书架",0).show();
                        load(false);
                    }
                });
                MangaShelf.downloadCover(getApplicationContext(),saved,work.coverUrl);
            } catch (Exception e) {
                runOnUiThread(()->{opening=false; Toast.makeText(this,"保存失败，原记录已保留",0).show();});
            }
        });
    }

    @Override protected void onRestart() {
        super.onRestart();
        if (bookId!=0) load(false);
    }

    @Override protected void onDestroy() {
        generation++;
        executor.shutdownNow();
        super.onDestroy();
    }
}
