package com.wjnocal.novelreader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.format.Formatter;
import android.widget.*;
import com.wjnocal.novelreader.online.*;
import com.wjnocal.novelreader.data.*;
import java.util.*;
import java.util.concurrent.*;

final class ComicDownloads {
    private static final Executor worker=Executors.newSingleThreadExecutor();

    static void manager(Activity host) {
        worker.execute(()->{
            AppDatabase db=AppDatabase.getInstance(host);
            Set<Long> allowed=new HashSet<>();
            for (MangaRemoteBook entry:db.mangaRemoteBookDao().all()) {
                if (ComicOffline.supports(entry.sourceId)) allowed.add(entry.bookId);
            }
            List<BookEntity> books=db.bookDao().getAll();
            books.removeIf(b->!b.isRemoteManga() || !allowed.contains(b.id));
            String space=Formatter.formatFileSize(host,ComicOffline.availableBytes(host));
            host.runOnUiThread(()->{
                if (host.isFinishing() || host.isDestroyed()) return;
                ComicUi.Menu menu=new ComicUi.Menu(host,"离线管理");
                com.google.android.material.materialswitch.MaterialSwitch wifi=
                        new com.google.android.material.materialswitch.MaterialSwitch(host);
                wifi.setContentDescription("仅使用 Wi-Fi 下载");
                ComicUi.styleSwitch(wifi);
                ComicUi.option(menu.box,-1,"仅使用 Wi-Fi 下载","可用空间 "+space,null).addView(wifi);
                wifi.setChecked(ChapterCatalog.prefs(host).getBoolean("wifiOnly",true));
                wifi.setOnCheckedChangeListener((v,b)->{
                    ChapterCatalog.prefs(host).edit().putBoolean("wifiOnly",b).apply();
                    if (ComicOffline.pending(host)) ComicJobs.schedule(host,false);
                });
                LinearLayout items=ComicUi.group(menu.body,"可管理的漫画和插画");
                if (books.isEmpty()) ComicUi.option(items,19,"还没有可下载的漫画",
                        "可收藏个人 Komga 书库或 Pixiv 中获准离线保存的作品",()->{
                    menu.dialog.dismiss();
                    host.startActivity(new Intent(host,ComicSettingsActivity.class));
                });
                for (BookEntity b:books) ComicUi.option(items,17,b.title,b.comicPosition(),()->{
                    menu.dialog.dismiss();
                    manage(host,b.id);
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
            if (book==null || entry==null || !ComicOffline.supports(book.sourceId)) return;
            List<MangaRemoteChapter> rows=db.mangaRemoteChapterDao().getForBook(id);
            String[] names=new String[rows.size()];
            long size=0;
            int count=0;
            boolean waitingForWifi=ChapterCatalog.prefs(host).getBoolean("wifiOnly",true) && !ComicOffline.wifi(host);
            for (int i=0;i<rows.size();i++) {
                MangaRemoteChapter row=rows.get(i);
                String state=ComicOffline.status(host,id,row.remoteId);
                long bytes=ComicOffline.size(host,book.sourceId,row.remoteId);
                boolean ready=bytes>0 && ComicOffline.complete(host,book.sourceId,row.remoteId);
                if (ready) count++;
                if ("等待下载".equals(state) && waitingForWifi) state="等待 Wi-Fi";
                if (ready && state.isEmpty()) state="已下载";
                else if (!ready && "已下载".equals(state)) state="需补页";
                else if (ready && !"已下载".equals(state)) state+=" · 原版可读";
                else if (row.unavailable && !ready) state="章节不可用";
                names[i]=row.displayLabel()+"  "+state+(bytes==0?"":"  "+Formatter.formatShortFileSize(host,bytes));
                size+=bytes;
            }
            String title=entry.title+" · "+count+"/"+rows.size()+" · "+Formatter.formatShortFileSize(host,size);
            host.runOnUiThread(()->{
                if (host.isFinishing() || host.isDestroyed()) return;
                boolean[] picked=new boolean[rows.size()];
                if (entry.currentChapterIndex>=0 && entry.currentChapterIndex<picked.length)
                    picked[entry.currentChapterIndex]=true;
                Ink.alert(host).setTitle(title).setMultiChoiceItems(names,picked,(d,i,b)->picked[i]=b)
                        .setNegativeButton("关闭",null).setNeutralButton("刷新",(d,i)->manage(host,id))
                        .setPositiveButton("任务操作",(d,i)->actions(host,book,rows,picked)).show();
            });
        });
    }

    private enum Action { DOWNLOAD, UNREAD, REPAIR, PAUSE, CANCEL, REMOVE }

    private static void actions(Activity host,MangaRemoteBook book,List<MangaRemoteChapter> rows,boolean[] picked) {
        List<MangaRemoteChapter> selected=new ArrayList<>(), unread=new ArrayList<>();
        SharedPreferences prefs=ChapterCatalog.prefs(host);
        for (int i=0;i<rows.size();i++) {
            MangaRemoteChapter row=rows.get(i);
            if (picked[i]) selected.add(row);
            if (!row.unavailable && !prefs.contains("read."+book.bookId+"."+row.remoteId)) unread.add(row);
        }
        ComicUi.Menu menu=new ComicUi.Menu(host,"已选 "+selected.size()+" 章");
        boolean canDownload=ComicOffline.canDownload(book.sourceId);
        if (canDownload && !selected.isEmpty()) {
            menu.add(17,"下载选中 / 继续 / 重试","跳过已完成的章节",
                    ()->confirm(host,book,selected,Action.DOWNLOAD));
            menu.add(19,"校验并补缺页","复核完整性，内容变化时重新暂存整章",
                    ()->confirm(host,book,selected,Action.REPAIR));
        }
        if (!selected.isEmpty()) {
            if (selected.stream().anyMatch(row->"等待下载".equals(ComicOffline.status(host,book.bookId,row.remoteId))))
                menu.add(16,"暂停选中",()->apply(host,book,selected,Action.PAUSE));
            if (selected.stream().anyMatch(row->{
                String state=ComicOffline.status(host,book.bookId,row.remoteId);
                return !state.isEmpty() && !"已下载".equals(state);
            })) menu.add(10,"取消任务","丢弃未完成的部分，保留已下载的章节",
                    ()->apply(host,book,selected,Action.CANCEL));
        }
        if (canDownload && !unread.isEmpty()) menu.add(17,"下载未读","共 "+unread.size()+" 章，跳过已完成的章节",
                ()->confirm(host,book,unread,Action.UNREAD));
        if (!selected.isEmpty()) {
            if (ComicSources.PEPPER.equals(book.sourceId)) {
                menu.add(17,"导出所选 CBZ","限已下载章节，保留原始图片和署名",
                        ()->PepperArchiveExport.create(host,selected));
            }
            menu.add(15,"删除选中离线文件","停止对应任务，保留书架与进度",
                    ()->confirm(host,book,selected,Action.REMOVE));
        }
        menu.add(10,"重新选择章节",()->manage(host,book.bookId));
        menu.show();
    }

    private static void confirm(Activity host,MangaRemoteBook book,List<MangaRemoteChapter> rows,Action action) {
        if (action==Action.REMOVE) {
            new Ink.Prompt(host).setTitle("删除离线文件")
                    .setMessage("删除 "+rows.size()+" 章的离线文件及未完成的下载？书架与进度保留。")
                    .setPositiveButton("删除",(d,i)->apply(host,book,rows,action))
                    .setNegativeButton("取消",null).show();
            return;
        }
        String title="加入下载队列";
        String hint;
        if (ComicSources.PIX.equals(book.sourceId)) {
            title="确认保存权限";
            hint="仅限本人作品或已获作者授权且原站允许离线保存的作品。使用标准画质。";
        } else hint="仅下载当前书库允许离线保存的章节。";
        int pages=0;
        boolean known=true;
        for (MangaRemoteChapter chapter:rows) {
            pages+=chapter.pageCount;
            known&=chapter.pageCount>0;
        }
        String amount=rows.size()+" 章"+(known?" · "+pages+" 页":"");
        String space=Formatter.formatFileSize(host,ComicOffline.availableBytes(host));
        new Ink.Prompt(host).setTitle(title).setMessage(amount+" · 可用空间 "+space+"\n\n"+hint)
                .setNegativeButton("取消",null)
                .setPositiveButton(ComicSources.PIX.equals(book.sourceId)?"有权保存":"确认",
                        (d,i)->apply(host,book,rows,action)).show();
    }

    private static void apply(Activity host,MangaRemoteBook book,List<MangaRemoteChapter> rows,Action action) {
        worker.execute(()->{
            long id=book.bookId;
            AppDatabase db=AppDatabase.getInstance(host);
            MangaRemoteBook current=db.mangaRemoteBookDao().findByBookId(id);
            if (current==null || !book.sourceId.equals(current.sourceId) || !book.remoteId.equals(current.remoteId)) return;
            Set<String> available=new HashSet<>();
            for (MangaRemoteChapter ch:db.mangaRemoteChapterDao().getForBook(id))
                if (!ch.unavailable) available.add(ch.remoteId);
            boolean scheduled=false;
            for (MangaRemoteChapter ch:rows) {
                String chapter=ch.remoteId;
                if (action==Action.REMOVE) ComicOffline.remove(host,id,book.sourceId,chapter);
                else if (action==Action.PAUSE) ComicOffline.pause(host,id,chapter);
                else if (action==Action.CANCEL) ComicOffline.cancel(host,id,book.sourceId,chapter);
                else if (available.contains(chapter) && (action==Action.REPAIR
                        || !ComicOffline.complete(host,book.sourceId,chapter))) {
                    ComicOffline.enqueue(host,id,chapter);
                    scheduled=true;
                }
            }
            if (scheduled) ComicJobs.schedule(host,false);
            manage(host,id);
        });
    }

    static void forget(Context context,long id) {
        AppDatabase db=AppDatabase.getInstance(context);
        MangaRemoteBook remote=db.mangaRemoteBookDao().findByBookId(id);
        if (remote==null) return;
        SharedPreferences.Editor edit=ChapterCatalog.prefs(context).edit();
        for (MangaRemoteChapter ch:db.mangaRemoteChapterDao().getForBook(id)) {
            if (ComicOffline.supports(remote.sourceId)) ComicOffline.remove(context,id,remote.sourceId,ch.remoteId);
            edit.remove("read."+id+"."+ch.remoteId).remove("chapterPages."+id+"."+ch.remoteId);
        }
        for (String prefix:new String[]{"new.","changes.","readAt.","mute.","mode."}) edit.remove(prefix+id);
        edit.apply();
    }
}
