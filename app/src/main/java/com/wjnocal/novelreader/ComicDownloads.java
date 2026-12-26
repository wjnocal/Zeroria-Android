package com.wjnocal.novelreader;

import android.app.*;
import android.content.*;
import android.widget.*;
import com.wjnocal.novelreader.online.*;
import com.wjnocal.novelreader.data.*;
import java.util.*;
import java.util.concurrent.*;

final class ComicDownloads {
    private static final Executor worker=Executors.newSingleThreadExecutor();
    static void manager(Activity host) {
        worker.execute(()->{
            List<BookEntity> books=AppDatabase.getInstance(host).bookDao().getAll();
            books.removeIf(b->!b.isRemoteManga());
            host.runOnUiThread(()->{
                if(host.isDestroyed())return;
                LinearLayout box=Ink.column(host);Ink.pad(box,16,10,16,16);
                Dialog d=Ink.sheet(host,box);
                box.addView(Ink.text(host,"离线管理",22,Ink.TEXT,true));
                box.addView(Ink.text(host,"仅支持已获下载许可的 Komga 个人书库。完成的章节可离线阅读，清除临时缓存不会移除下载。",14,Ink.MUTED,false));
                CheckBox wifi=new CheckBox(host);
                wifi.setText("仅使用 Wi-Fi 下载");wifi.setTextColor(Ink.TEXT);
                wifi.setChecked(ChapterCatalog.prefs(host).getBoolean("wifiOnly",true));
                wifi.setOnCheckedChangeListener((v,b)->{
                    ChapterCatalog.prefs(host).edit().putBoolean("wifiOnly",b).apply();
                    if(ComicOffline.pending(host)) ComicJobs.schedule(host,false);
                });
                box.addView(wifi);
                for(BookEntity b:books) if(b.storageDirPath!=null && b.storageDirPath.contains("/manga/komga-"))
                    box.addView(Ink.action(host,b.title,false,v->{d.dismiss();manage(host,b.id);}));
                d.show();
            });
        });
    }

    static void manage(Activity host,long id) {
        worker.execute(()->{
            AppDatabase db=AppDatabase.getInstance(host);
            MangaRemoteBook book=db.mangaRemoteBookDao().findByBookId(id);
            BookEntity entry=db.bookDao().getById(id);
            if (book==null || entry==null || !book.sourceId.startsWith("komga-")) return;
            List<MangaRemoteChapter> rows=db.mangaRemoteChapterDao().getForBook(id);
            String[] names=new String[rows.size()];
            long size=0;
            for (int i=0;i<rows.size();i++) {
                MangaRemoteChapter row=rows.get(i);
                names[i]=row.displayLabel()+"  "+ComicOffline.status(host,id,row.remoteId);
                size+=ComicOffline.size(host,book.sourceId,row.remoteId);
            }
            String title=entry.title+" · "+android.text.format.Formatter.formatFileSize(host,size);
            host.runOnUiThread(()->{
                if(host.isDestroyed())return;
                boolean[] picked=new boolean[rows.size()];
                if(entry.currentChapterIndex>=0 && entry.currentChapterIndex<picked.length) picked[entry.currentChapterIndex]=true;
                new AlertDialog.Builder(host).setTitle(title).setMultiChoiceItems(names,picked,(d,i,b)->picked[i]=b)
                        .setNegativeButton("关闭",null).setNeutralButton("刷新",(d,i)->manage(host,id))
                        .setPositiveButton("任务操作",(d,i)->new AlertDialog.Builder(host).setTitle("按页续传")
                            .setItems(new String[]{"下载选中 / 继续 / 重试","下载未读","暂停选中","删除选中离线文件"},(a,mode)->{
                                Runnable apply=()->worker.execute(()->{
                                    for (int n=0;n<rows.size();n++) {
                                        MangaRemoteChapter row=rows.get(n);
                                        if (mode==1?ChapterCatalog.prefs(host).contains("read."+id+"."+row.remoteId):!picked[n]) continue;
                                        if(mode==3) ComicOffline.remove(host,id,book.sourceId,row.remoteId);
                                        else if(!row.unavailable && !"已下载".equals(ComicOffline.status(host,id,row.remoteId))) {
                                            if(mode==2) ComicOffline.pause(host,id,row.remoteId);
                                            else ComicOffline.enqueue(host,id,row.remoteId);
                                        }
                                    }
                                    if(mode<2) ComicJobs.schedule(host,false);
                                    manage(host,id);
                                });
                                if (mode!=3) apply.run();
                                else new AlertDialog.Builder(host).setMessage("删除选中的离线文件？书架与进度保留。")
                                        .setPositiveButton("删除",(x,y)->apply.run()).setNegativeButton("取消",null).show();
                            }).show()).show();
            });
        });
    }
    static void forget(Context context,long id) {
        AppDatabase db=AppDatabase.getInstance(context);
        MangaRemoteBook remote=db.mangaRemoteBookDao().findByBookId(id);
        if(remote==null)return;
        SharedPreferences.Editor edit=ChapterCatalog.prefs(context).edit();
        for(MangaRemoteChapter ch:db.mangaRemoteChapterDao().getForBook(id)) {
            if(remote.sourceId.startsWith("komga-")) ComicOffline.remove(context,id,remote.sourceId,ch.remoteId);
            edit.remove("read."+id+"."+ch.remoteId);
        }
        for(String prefix:new String[]{"new.","changes.","readAt.","mute.","mode."}) edit.remove(prefix+id);
        edit.apply();
    }
}
