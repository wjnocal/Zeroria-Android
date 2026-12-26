package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.wjnocal.novelreader.Ink;
import java.io.File;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

/** Only mounted pages keep decoded bitmaps. Progress follows the page crossing the viewport center. */
final class ComicStrip extends RecyclerView {
    private final LinearLayoutManager layout;
    private final ExecutorService loaders = Executors.newFixedThreadPool(2);
    private final IntConsumer progress;
    private int last = -1;
    boolean crop;
    int gap;

    ComicStrip(Context context, IntConsumer progress) {
        super(context);
        this.progress=progress;
        layout=new LinearLayoutManager(context);
        setLayoutManager(layout);
        setItemViewCacheSize(1);
        setItemAnimator(null);
        addOnScrollListener(new OnScrollListener() {
            @Override public void onScrolled(RecyclerView v,int dx,int dy) { report(); }
        });
    }

    void clear() { setAdapter(null); last=-1; }
    void release() { clear(); loaders.shutdownNow(); }
    void go(int index) { layout.scrollToPositionWithOffset(index,0); }

    void display(ComicSource source,String key,String chapter,List<String> urls,int page) {
        clear();
        setAdapter(new Adapter<Row>() {
            @Override public int getItemCount() {return urls.size();}
            @Override public Row onCreateViewHolder(ViewGroup parent,int type) {
                return new Row(new FrameLayout(parent.getContext()));
            }
            @Override public void onViewRecycled(Row row) {row.cancel();}
            @Override public void onBindViewHolder(Row row,int index) {
                row.cancel();
                row.itemView.setPadding(0,0,0,gap);
                row.setHeight(Math.max(1,getWidth()*4/3));
                row.status.setText("第 "+(index+1)+" 页 · 加载中…");
                row.status.setVisibility(VISIBLE);
                row.status.setOnClickListener(null);
                int version=row.version;
                row.job=loaders.submit(()->{
                    try {
                        File f=ComicImages.page(getContext(),source,key,chapter,index,urls.get(index));
                        Bitmap b=ComicPages.decode(f,3000000,crop);
                        post(()->{
                            if (row.version!=version || getAdapter()!=this) { b.recycle(); return; }
                            row.image.setImageBitmap(b);
                            row.setHeight(Math.max(1,Math.round((float)getWidth()*b.getHeight()/b.getWidth())+gap));
                            row.status.setVisibility(GONE);
                            post(ComicStrip.this::report);
                        });
                    } catch (Exception e) {
                        post(()->{
                            if (row.version!=version || getAdapter()!=this) return;
                            row.status.setText("第 "+(index+1)+" 页加载失败 · 点击重试");
                            row.status.setOnClickListener(v->notifyItemChanged(index));
                        });
                    }
                });
            }
        });
        go(page);
    }

    boolean lastPageReady(int count) {
        if(count<1 || layout.findLastVisibleItemPosition()!=count-1)return false;
        View last=layout.findViewByPosition(count-1);
        return last!=null && ((Row)getChildViewHolder(last)).image.getDrawable()!=null;
    }

    boolean ready() {
        View child=findChildViewUnder(getWidth()/2f,getHeight()/2f);
        return child!=null && ((Row)getChildViewHolder(child)).image.getDrawable()!=null;
    }

    private void report() {
        View child=findChildViewUnder(getWidth()/2f,getHeight()/2f);
        if (child==null) return;
        int pos=getChildAdapterPosition(child);
        if (pos!=NO_POSITION && pos!=last && ((Row)getChildViewHolder(child)).image.getDrawable()!=null) {
            last=pos;
            progress.accept(pos);
        }
    }

    static final class Row extends ViewHolder {
        final ImageView image;
        final TextView status;
        int version;
        Future<?> job;
        Row(FrameLayout root) {
            super(root);
            image=new ImageView(root.getContext());
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            root.addView(image,new FrameLayout.LayoutParams(-1,-1));
            status=Ink.text(root.getContext(),"",15,Color.WHITE,false);
            status.setGravity(Gravity.CENTER);
            status.setBackgroundColor(0x9f181822);
            root.addView(status,new FrameLayout.LayoutParams(-1,-1));
        }
        void cancel() {
            version++;
            if (job!=null) job.cancel(true);
            image.setImageDrawable(null);
        }
        void setHeight(int height) {
            // RecyclerView stores its ViewHolder in these layout params after binding.
            ViewGroup.LayoutParams params=itemView.getLayoutParams();
            if (params==null) params=new RecyclerView.LayoutParams(-1,height);
            params.height=height;
            itemView.setLayoutParams(params);
        }
    }
}
