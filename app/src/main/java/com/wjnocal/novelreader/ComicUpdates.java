package com.wjnocal.novelreader;

import android.app.*;
import android.content.*;
import android.widget.*;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.*;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class ComicUpdates {
    private static final Executor background = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean busy = new AtomicBoolean();
    private ComicUpdates() {}

    static void remind(Activity host) {
        SharedPreferences prefs=host.getSharedPreferences("comic_sources",Context.MODE_PRIVATE);
        if (!prefs.getBoolean("reminders",false)) return;
        if (System.currentTimeMillis()-prefs.getLong("checked",0)<6*3600000L) return;
        check(host,background,null);
    }

    static void check(Activity host, Executor executor, TextView status) {
        if (busy.get()) {
            if(status!=null) status.setText("正在检查书架更新…");
            return;
        }
        if (status!=null) status.setText("正在检查书架更新…");
        executor.execute(()->{
            if (!busy.compareAndSet(false,true)) return;
            List<MangaRemoteBook> updated=new ArrayList<>();
            List<String> labels=new ArrayList<>();
            int count=0, failures=0;
            try {
                ComicSources sources=new ComicSources(host);
                AppDatabase db=AppDatabase.getInstance(host);
                for (MangaRemoteBook book:db.mangaRemoteBookDao().all()) {
                    if (Thread.currentThread().isInterrupted()) return;
                    String key=book.sourceId.startsWith("komga-")?ComicSources.SERVER:book.sourceId;
                    if (!sources.enabled(key)) continue;
                    count++;
                    try {
                        List<MangaRemoteChapter> saved=db.mangaRemoteChapterDao().getForBook(book.bookId);
                        Set<String> known=new HashSet<>();
                        for (MangaRemoteChapter row:saved) known.add(row.remoteId);
                        int added=0;
                        for (ComicSource.Chapter c:sources.reader(book.sourceId).directory(book.remoteId)) {
                            if (!c.unavailable && !known.contains(c.id)) added++;
                        }
                        BookEntity entry=db.bookDao().getById(book.bookId);
                        if (entry!=null && added>0) {
                            updated.add(book);
                            labels.add(entry.title+" · 新增 "+added+" 话");
                        }
                    } catch (Exception e) { failures++; }
                }
                host.getSharedPreferences("comic_sources",Context.MODE_PRIVATE).edit()
                        .putLong("checked",System.currentTimeMillis()).apply();
            } finally { busy.set(false); }
            String result="检查 "+count+" 部 · "+updated.size()+" 部有更新"+(failures>0?" · 失败 "+failures+" 部":"");
            host.runOnUiThread(()->{
                if (host.isDestroyed() || host.isFinishing()) return;
                if(status!=null) status.setText(result);
                if (updated.isEmpty()) return;
                if (status==null) {
                    Toast.makeText(host,labels.get(0)+"，可在漫画搜索页查更新",Toast.LENGTH_LONG).show();
                    return;
                }
                new AlertDialog.Builder(host).setTitle("打开作品并选择章节即可更新目录")
                        .setItems(labels.toArray(new String[0]),(d,i)->{
                            MangaRemoteBook book=updated.get(i);
                            host.startActivity(MangaDetailActivity.createIntent(host,book.sourceId,book.remoteId));
                        }).show();
            });
        });
    }
}
