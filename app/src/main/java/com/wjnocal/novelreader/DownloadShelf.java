package com.wjnocal.novelreader;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.*;
import com.wjnocal.novelreader.ui.ReaderActivity;
import java.util.*;

import static com.wjnocal.novelreader.Ink.*;

final class DownloadShelf {
    private static final class Entry {
        BookEntity book;
        BookOrigin origin;
        boolean incomplete;
        int count;
    }

    static void show(Activity a) {
        LinearLayout panel=column(a);
        pad(panel,20,16,20,18);
        Dialog d=sheet(a,panel);
        panel.addView(text(a,"下载管理",24,TEXT,true));
        TextView status=text(a,"",15,ACCENT,true);
        status.setCompoundDrawables(icon(a,17,ACCENT,18),null,null,null);
        status.setCompoundDrawablePadding(dp(a,8));
        pad(status,0,14,0,12);panel.addView(status);
        LinearLayout active=column(a);
        panel.addView(active);
        LinearLayout entries=column(a);
        panel.addView(entries);
        panel.addView(action(a,"完成",false,v->d.dismiss()));
        Runnable refresh=new Runnable(){
            boolean last;
            long lastBook=-1;
            @Override public void run(){
                if(!d.isShowing() || a.isDestroyed())return;
                boolean running=OnlineDownloadService.isRunning();
                long id=OnlineDownloadService.readableBookId();
                status.setText(running?OnlineDownloadService.currentMessage():"书架中的在线下载");
                if(running!=last || id!=lastBook){
                    active.removeAllViews();
                    if(running){
                        TextView pause=action(a,"暂停并保留进度",false,v->{
                            v.setEnabled(false);
                            a.startService(OnlineDownloadService.cancelIntent(a));
                        });
                        if(id>0)active.addView(actionRow(pause, action(a,"立即阅读",true,v->{
                            d.dismiss();a.startActivity(ReaderActivity.createIntent(a,id));
                        })));
                        else active.addView(pause);
                        active.addView(new View(a),size(a,-1,10));
                    }
                    if(!running)load(a,d,entries);
                    last=running;lastBook=id;
                }
                status.postDelayed(this,900);
            }
        };
        d.setOnDismissListener(ignored->status.removeCallbacks(refresh));
        d.show();load(a,d,entries);refresh.run();
    }

    private static void load(Activity a,Dialog d,LinearLayout target){
        new Thread(()->{
            AppDatabase db=AppDatabase.getInstance(a);
            List<Entry> data=new ArrayList<>();
            for(BookEntity book:db.bookDao().getOnlineBooks()){
                Entry item=new Entry();
                item.book=book;
                item.incomplete=OnlineDownloadState.isIncomplete(book);
                item.count=item.incomplete?db.chapterDao().countForBook(book.id):book.totalChapters;
                item.origin=db.bookDao().getOrigin(book.id);
                data.add(item);
            }
            a.runOnUiThread(()->{
                if(!d.isShowing()||a.isDestroyed())return;
                target.removeAllViews();
                if(data.isEmpty()){
                    TextView empty=text(a,"尚无可阅读的下载",15,MUTED,false);
                    empty.setGravity(Gravity.CENTER);
                    pad(empty,12,26,12,26);
                    empty.setBackground(card(a,18));
                    target.addView(empty);
                    target.addView(new View(a),size(a,-1,12));
                }
                for(Entry item:data){
                    BookEntity b=item.book;
                    LinearLayout row=row(a);pad(row,14,12,12,12);
                    row.setBackground(card(a,18));
                    LinearLayout info=column(a);
                    pad(info,0,0,10,0);
                    TextView heading=text(a,b.title,16,TEXT,true);
                    pad(heading,0,0,0,4);
                    info.addView(heading);
                    boolean fanqie=item.origin!=null&&FanqieSource.ID.equals(item.origin.sourceId);
                    boolean tomato=item.origin!=null&&"tomato".equals(item.origin.sourceId);
                    info.addView(text(a,(fanqie?"番茄原生  ":tomato?"Tomato  ":"")+item.count+" / "+b.totalChapters+" 章   ·   "+
                            (item.incomplete?"未完成":"已下载"),13,MUTED,false));
                    info.setOnClickListener(v->{d.dismiss();a.startActivity(ReaderActivity.createIntent(a,b.id));});
                    if(item.incomplete&&b.totalChapters>0){
                        ProgressBar meter=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
                        meter.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
                        meter.setMax(b.totalChapters);
                        meter.setProgress(item.count);
                        LinearLayout.LayoutParams bar=size(a,-1,5);
                        bar.topMargin=dp(a,6);
                        info.addView(meter,bar);
                    }
                    ripple(info);
                    row.addView(info,flex());
                    if(item.incomplete&&item.origin!=null&&!OnlineDownloadService.isRunning()){
                        row.addView(action(a,"续传",true,v->{
                            d.dismiss();
                            Intent intent=OnlineDownloadService.urlDownloadIntent(a,item.origin.bookUrl,
                                b.fileType.endsWith("epub")?"epub":"txt",Collections.singleton(item.origin.sourceId));
                            androidx.core.content.ContextCompat.startForegroundService(a,intent);
                        }));
                    }else row.addView(action(a,"阅读",false,v->info.performClick()));
                    LinearLayout.LayoutParams lp=size(a,-1,-2);
                    lp.bottomMargin=dp(a,10);
                    target.addView(row,lp);
                }
            });
        },"download-shelf").start();
    }
}
