package com.wjnocal.novelreader.online;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import com.wjnocal.novelreader.Ink;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

final class PixivPages {
    private PixivPages(){}
    static void show(MangaReaderActivity host,List<String> urls,String id,int current,IntConsumer select){
        ExecutorService images=Executors.newFixedThreadPool(3);
        RecyclerView grid=new RecyclerView(host);
        grid.setLayoutManager(new GridLayoutManager(host,3));
        Ink.pad(grid,8,4,8,4);
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle("选择页码 · "+urls.size()+" 页")
                .setView(grid).setNegativeButton("关闭",null).create();
        class Page extends RecyclerView.ViewHolder{
            ImageView preview=new ImageView(host);
            TextView number=Ink.text(host,"",14,Ink.TEXT,true);
            Future<?> task;
            Page(LinearLayout box){
                super(box);
                Ink.pad(box,5,5,5,5);
                preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
                preview.setClipToOutline(true);
                preview.setBackground(Ink.shape(host,Ink.SOFT,9));
                box.addView(preview,Ink.size(host,-1,105));
                number.setGravity(Gravity.CENTER);
                box.addView(number,Ink.size(host,-1,36));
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
                holder.number.setText("第 "+(i+1)+" 页");
                holder.number.setTextColor(current==i?Ink.WHITE:Ink.TEXT);
                holder.number.setBackground(Ink.shape(host,i==current?Ink.FILL:Ink.PAPER,8));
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
