package com.wjnocal.novelreader.online;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.R;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

final class PixivPages {
    private PixivPages(){}
    static void show(MangaReaderActivity host,List<String> urls,String id,int current,IntConsumer select){
        ExecutorService images=Executors.newFixedThreadPool(3);
        android.content.res.Configuration config=host.getResources().getConfiguration();
        LinearLayout body=Ink.column(host);
        Ink.pad(body,12,6,12,6);
        LinearLayout top=Ink.row(host);
        TextView title=Ink.text(host,"选择页码 · "+urls.size()+" 页",20,Ink.TEXT,true);
        Ink.pad(title,6,0,8,0);
        top.addView(title,Ink.flex());
        Dialog dialog=Ink.sheetFrame(host,body);
        ImageButton close=new ImageButton(host);
        close.setImageDrawable(Ink.icon(host,8,Ink.TEXT,20));
        close.setContentDescription("关闭");
        close.setBackground(null);
        close.setOnClickListener(v->dialog.dismiss());
        Ink.ripple(close);
        top.addView(close,Ink.size(host,48,48));
        body.addView(top);
        RecyclerView grid=new RecyclerView(host){
            @Override protected void onMeasure(int w,int h) {
                int limit=Ink.dp(host,config.screenHeightDp*.64f);
                if(MeasureSpec.getMode(h)!=MeasureSpec.UNSPECIFIED)limit=Math.min(limit,MeasureSpec.getSize(h));
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            }
        };
        int width=Math.min(config.screenWidthDp-20,560)-24;
        int columns=Math.max(2,width/Math.round(97*Math.max(1f,config.fontScale)));
        grid.setLayoutManager(new GridLayoutManager(host,columns));
        body.addView(grid);
        class Page extends RecyclerView.ViewHolder{
            ImageView preview=new ImageView(host);
            TextView number=Ink.text(host,"",14,Ink.TEXT,true);
            Future<?> task;
            Page(LinearLayout box){
                super(box);
                Ink.pad(box,5,5,5,5);
                Ink.ripple(box);
                preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
                preview.setClipToOutline(true);
                preview.setBackground(Ink.shape(host,Ink.SOFT,12));
                box.addView(preview,Ink.size(host,-1,105));
                number.setGravity(Gravity.CENTER);
                number.setMinHeight(Ink.dp(host,36));
                LinearLayout.LayoutParams p=Ink.size(host,-1,-2);
                p.topMargin=Ink.dp(host,5);
                box.addView(number,p);
            }
            void clear(){
                if(task!=null)task.cancel(true);
                preview.setImageDrawable(null);
            }
        }
        grid.setAdapter(new RecyclerView.Adapter<Page>(){
            @Override public int getItemCount(){return urls.size();}
            @Override public Page onCreateViewHolder(ViewGroup parent,int type){return new Page(Ink.column(host));}
            @Override public void onViewRecycled(Page holder){holder.clear();}
            @Override public void onBindViewHolder(Page holder,int i){
                holder.clear();
                holder.number.setText(host.getString(R.string.page_number, i + 1));
                holder.number.setTextColor(current==i?Ink.WHITE:Ink.TEXT);
                holder.itemView.setSelected(current==i);
                holder.number.setBackground(i==current?Ink.shape(host,Ink.FILL,12):Ink.card(host,12));
                holder.itemView.setOnClickListener(v->{dialog.dismiss();select.accept(i);});
                holder.task=images.submit(()->{
                    try{
                        Bitmap image=ComicImages.decode(ComicImages.page(host,new PixivSource(),
                                ComicSources.PIX,id,i,urls.get(i)),90000);
                        host.runOnUiThread(()->{
                            if(dialog.isShowing() && holder.getBindingAdapterPosition()==i)holder.preview.setImageBitmap(image);
                        });
                    }catch(Exception ignored){ /* Page number remains usable. */ }
                });
            }
        });
        dialog.setOnDismissListener(d->{grid.setAdapter(null);images.shutdownNow();});
        dialog.show();
        grid.scrollToPosition(current);
    }
}
