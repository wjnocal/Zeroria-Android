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
            books.removeIf(b->!b.isRemoteManga() || b.storageDirPath==null || !b.storageDirPath.contains("/manga/komga-") && !b.storageDirPath.contains("/manga/pixiv/"));
            host.runOnUiThread(()->{
                if(host.isDestroyed())return;
                ComicUi.Menu menu=new ComicUi.Menu(host,"离线管理");
                com.google.android.material.materialswitch.MaterialSwitch wifi=
                        new com.google.android.material.materialswitch.MaterialSwitch(host);
                wifi.setContentDescription("仅使用 Wi-Fi 下载");
                wifi.setMinimumHeight(Ink.dp(host,48));
                ComicUi.option(menu.box,-1,"仅使用 Wi-Fi 下载","",null).addView(wifi);
                wifi.setChecked(ChapterCatalog.prefs(host).getBoolean("wifiOnly",true));
                wifi.setOnCheckedChangeListener((v,b)->{
                    ChapterCatalog.prefs(host).edit().putBoolean("wifiOnly",b).apply();
                    if(ComicOffline.pending(host)) ComicJobs.schedule(host,false);
                });
                LinearLayout items=ComicUi.group(menu.body,"可管理的漫画和插画");
                if(books.isEmpty()) ComicUi.option(items,19,"还没有可下载的漫画","收藏获准下载的 Komga 或 Pixiv 作品",()->{
                    menu.dialog.dismiss();
                    host.startActivity(new Intent(host,ComicSettingsActivity.class).putExtra("library",true));
                });
                for(BookEntity b:books) ComicUi.option(items,17,b.title,b.comicPosition(),()->{
                    menu.dialog.dismiss();manage(host,b.id);
                });
                TextView hint=Ink.text(host,"清除临时图片缓存会保留已下载的章节。",13,Ink.MUTED,false);
                Ink.pad(hint,6,14,6,6);
                menu.body.addView(hint);
                menu.show();
            });
        });
    }

    static void manage(Activity host,long id) {
        worker.execute(()->{
            AppDatabase db=AppDatabase.getInstance(host);
            MangaRemoteBook book=db.mangaRemoteBookDao().findByBookId(id);
            BookEntity entry=db.bookDao().getById(id);
            if (book==null || entry==null || !book.sourceId.startsWith("komga-") && !ComicSources.PIX.equals(book.sourceId)) return;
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
                                if(mode<2 && ComicSources.PIX.equals(book.sourceId))
                                    new AlertDialog.Builder(host).setTitle("确认保存权限")
                                            .setMessage("仅限本人作品或已获作者授权且原站允许离线保存的作品。确认你有权保存？")
                                            .setPositiveButton("有权保存",(x,y)->apply.run()).setNegativeButton("取消",null).show();
                                else if (mode!=3) apply.run();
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
            if(remote.sourceId.startsWith("komga-") || ComicSources.PIX.equals(remote.sourceId)) ComicOffline.remove(context,id,remote.sourceId,ch.remoteId);
            edit.remove("read."+id+"."+ch.remoteId).remove("chapterPages."+id+"."+ch.remoteId);
        }
        for(String prefix:new String[]{"new.","changes.","readAt.","mute.","mode."}) edit.remove(prefix+id);
        edit.apply();
    }
}
