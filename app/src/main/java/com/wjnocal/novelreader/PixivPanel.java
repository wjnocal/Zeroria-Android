package com.wjnocal.novelreader;

import android.content.Intent;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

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
    private static final String[] PERIODS={"daily","weekly","monthly"};
    private final MangaSearchActivity host;
    private final ComicSources sources;
    private final EditText query;
    private final LinearLayout controls;
    private final TextView notice;
    private final RecyclerView grid;
    private final List<Manga> items=new ArrayList<>();
    private final Set<String> ids=new HashSet<>();
    private final ExecutorService requests=Executors.newFixedThreadPool(2);
    private final ExecutorService pictures=Executors.newFixedThreadPool(4);
    private final Cards cards=new Cards();
    private Future<?> request;
    private int category,period,generation,page;
    private boolean titles,more;
    private String term="";

    static Intent related(MangaDetailActivity host,String value,boolean artist,boolean illustration){
        return new Intent(host,MangaSearchActivity.class).putExtra("pixivTerm",value)
                .putExtra("pixivCategory",artist?ARTIST:illustration?ILLUSTRATION:MANGA);
    }

    PixivPanel(MangaSearchActivity host,EditText field,ComicSources sources){
        super(host);
        this.host=host;
        this.sources=sources;
        query=field;
        category=host.getIntent().getIntExtra("pixivCategory",MANGA);
        setOrientation(VERTICAL);
        controls=Ink.column(host);
        Ink.pad(controls,16,2,16,6);
        addView(controls);
        notice=Ink.text(host,"",14,Ink.ACCENT,true);
        notice.setGravity(Gravity.CENTER);
        Ink.pad(notice,20,12,20,12);
        addView(notice,Ink.size(host,-1,-2));
        grid=new RecyclerView(host);
        grid.setItemAnimator(null);
        Ink.pad(grid,10,0,10,14);
        grid.setClipToPadding(false);
        addView(grid,new LayoutParams(-1,0,1));
        grid.addOnScrollListener(new RecyclerView.OnScrollListener(){
            @Override public void onScrolled(RecyclerView v,int dx,int dy){
                if(dy>0 && more && request==null && !v.canScrollVertically(1))load();
            }
        });
    }

    private String input(){return query.getText().toString().trim();}

    private void choice(LinearLayout row,String name,boolean active,boolean primary,Runnable run){
        TextView label=Ink.text(host,name,primary?15:13,active?Ink.ACCENT:Ink.MUTED,active);
        label.setGravity(Gravity.CENTER);
        label.setSelected(active);
        label.setMinHeight(Ink.dp(host,primary?42:38));
        if(active)label.setBackground(Ink.shape(host,primary?Ink.SURFACE:Ink.SOFT,12));
        label.setOnClickListener(v->run.run());
        Ink.ripple(label);
        row.addView(label,Ink.flex());
    }

    private void controls(){
        controls.removeAllViews();
        LinearLayout tabs=Ink.row(host);
        String[] types={"漫画","插画","画师"};
        for(int i=0;i<types.length;i++){
            int value=i;
            choice(tabs,types[i],category==i,true,()->{
                if(category==value)return;
                if(category==ARTIST && !PixivSource.publicId(input(),true).isEmpty())query.setText("");
                category=value;
                search();
            });
        }
        choice(tabs,"原站 ↗",false,true,()->ComicWeb.pixiv(host,input()));
        controls.addView(tabs);
        query.setHint(category==ARTIST?"画师 ID 或主页链接":titles?"标题、简介或作品 ID":"标签、作品 ID 或链接");
        if(category==ARTIST)return;
        LinearLayout filters=Ink.row(host);
        Ink.pad(filters,0,5,0,0);
        if(term.isEmpty()){
            String[] names={"日榜","周榜","月榜"};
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
        grid.setAdapter(null);
        ids.clear();
        items.clear();
    }

    void close(){
        stop();
        requests.shutdownNow();
        pictures.shutdownNow();
    }

    void search(){
        String text=input();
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
        more=false;
        message(page==0?"正在加载作品…":"正在加载更多…",null);
        request=requests.submit(()->{
            try{
                PixivSource source=new PixivSource();
                PixivSource.Results data=type==ARTIST?source.artist(PixivSource.publicId(word,true)):
                        source.browse(word,next,type==ILLUSTRATION,byTitle,chart);
                host.runOnUiThread(()->{
                    if(token!=generation)return;
                    request=null;
                    page=next;
                    more=data.more;
                    int start=items.size();
                    for(Manga m:data.items)if(ids.add(m.id))items.add(m);
                    int count=items.size()-start;
                    if(count>0 && start==0){
                        // Reset both lanes together after replacing a query, including after IME resize.
                        int columns=getResources().getConfiguration().screenWidthDp>=600?3:2;
                        grid.setLayoutManager(new StaggeredGridLayoutManager(columns,RecyclerView.VERTICAL));
                        grid.setAdapter(cards);
                    }else if(count>0)cards.notifyItemRangeInserted(start,count);
                    if(count==0 && more)message("本页没有更多公开作品，点此加载下一页",this::load);
                    else if(items.isEmpty())message("未找到公开的全年龄作品 · 查看原站 ↗",()->ComicWeb.pixiv(host,word));
                    else if(type==ARTIST)message(items.get(0).author+" · 近期公开作品",null);
                    else message("",null);
                });
            }catch(Exception error){
                host.runOnUiThread(()->{
                    if(token!=generation)return;
                    request=null;
                    message("Pixiv 加载失败，点此重试或选择原站",this::load);
                });
            }
        });
    }

    private final class Card extends RecyclerView.ViewHolder {
        final ImageView image=new ImageView(host);
        final TextView badge=Ink.text(host,"",11,Ink.WHITE,true);
        final TextView rank=Ink.text(host,"",12,Ink.WHITE,true);
        final TextView title=Ink.text(host,"",14,Ink.TEXT,true);
        final TextView author=Ink.text(host,"",12,Ink.MUTED,false);
        Future<?> picture;
        Manga bound;

        Card(LinearLayout box){
            super(box);
            Ink.pad(box,6,6,6,10);
            FrameLayout frame=new FrameLayout(host);
            frame.setBackground(Ink.shape(host,Ink.SOFT,14));
            frame.setClipToOutline(true);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(image,new FrameLayout.LayoutParams(-1,-1));
            for(TextView tag:new TextView[]{badge,rank}){
                tag.setBackground(Ink.shape(host,tag==rank?Ink.FILL:0xb5181b24,8));
                Ink.pad(tag,7,3,7,3);
                FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(-2,-2,
                        Gravity.TOP|(tag==rank?Gravity.START:Gravity.END));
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
            box.addView(author);
            box.setOnClickListener(v->{if(bound!=null)host.open(bound);});
            Ink.ripple(box);
        }

        void release(){
            bound=null;
            if(picture!=null)picture.cancel(true);
            image.setImageDrawable(null);
        }

        void bind(Manga m){
            release();
            bound=m;
            title.setText(m.title);
            author.setText(m.author);
            badge.setText(m.pageCount+" 页");
            badge.setVisibility(m.pageCount>1?VISIBLE:GONE);
            rank.setText("#"+m.rank);
            rank.setVisibility(m.rank>0?VISIBLE:GONE);
            View frame=(View)image.getParent();
            int columns=((StaggeredGridLayoutManager)grid.getLayoutManager()).getSpanCount();
            int width=(grid.getMeasuredWidth()-grid.getPaddingLeft()-grid.getPaddingRight())/columns-Ink.dp(host,12);
            float ratio=m.width<=0?1f:Math.max(.78f,Math.min(1.45f,m.height/(float)m.width));
            frame.getLayoutParams().height=width>0?Math.round(width*ratio):Ink.dp(host,170);
            frame.requestLayout();
            picture=pictures.submit(()->{
                try{
                    Bitmap thumb=ComicImages.thumbnail(host,sources,m);
                    host.runOnUiThread(()->{if(bound==m && !host.isDestroyed())image.setImageBitmap(thumb);});
                }catch(Exception ignored){ /* Text and detail navigation remain available. */ }
            });
        }
    }

    private final class Cards extends RecyclerView.Adapter<Card>{
        @Override public int getItemCount(){return items.size();}
        @Override public Card onCreateViewHolder(ViewGroup parent,int type){return new Card(Ink.column(host));}
        @Override public void onBindViewHolder(Card card,int position){card.bind(items.get(position));}
        @Override public void onViewRecycled(Card card){card.release();}
    }
}
