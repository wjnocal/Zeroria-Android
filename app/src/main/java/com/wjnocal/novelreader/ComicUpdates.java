package com.wjnocal.novelreader;

import android.app.*;
import android.content.*;
import android.widget.*;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class ComicUpdates {
    private static final Executor background=Executors.newSingleThreadExecutor();
    private static final AtomicBoolean busy=new AtomicBoolean();
    private ComicUpdates() {}

    static void remind(Activity host) {
        SharedPreferences p=ChapterCatalog.prefs(host);
        if (ComicOffline.pending(host)) ComicJobs.schedule(host,false);
        if (p.getBoolean("reminders",false)) {
            ComicJobs.schedule(host,true);
            if (System.currentTimeMillis()-p.getLong("checked",0)>21600000L) check(host,background,null);
        }
    }

    static int additions(List<MangaRemoteChapter> old,List<ComicSource.Chapter> fresh) {
        Set<String> known=new HashSet<>();
        for(MangaRemoteChapter c:old) if (!c.unavailable)
            known.add(ChapterCatalog.identity(c.volume,c.chapterNumber,c.remoteId));
        int count=0;
        for(ComicSource.Chapter c:fresh) if(!c.unavailable && known.add(ChapterCatalog.identity(c))) count++;
        return count;
    }

    static final class Report {
        String message;
        int changed;
    }

    static Report scan(Context context) {
        Report report=new Report();
        if(!busy.compareAndSet(false,true)) {report.message="正在检查更新";return report;}
        try {
            SharedPreferences p=ChapterCatalog.prefs(context);
            if(p.getBoolean("updatesWifi",false) && !ComicOffline.wifi(context)) {
                report.message="等待 Wi-Fi 连接";return report;
            }
            ComicSources sources=new ComicSources(context);
            AppDatabase db=AppDatabase.getInstance(context);
            int count=0,failures=0;
            for (MangaRemoteBook book:db.mangaRemoteBookDao().all()) {
                if(Thread.currentThread().isInterrupted()) break;
                String key=book.sourceId.startsWith("komga-")?ComicSources.SERVER:book.sourceId;
                if(ComicSources.singlePost(key)||!sources.enabled(key)||p.getBoolean("mute."+book.bookId,false)) continue;
                count++;
                try {
                    List<MangaRemoteChapter> saved=db.mangaRemoteChapterDao().getForBook(book.bookId);
                    int mode=ChapterCatalog.mode(context,book.sourceId,book.remoteId);
                    List<ComicSource.Chapter> rows=ChapterCatalog.chosen(context,book.sourceId,book.remoteId,
                            ChapterCatalog.load(sources.reader(book.sourceId),book.remoteId,mode,true));
                    int added=additions(saved,rows);
                    if (added==0) {
                        if (!ChapterCatalog.readable(rows)) failures++;
                        continue;
                    }
                    boolean applied=MangaShelf.refresh(context,book,rows);
                    String label="新增 "+added+" 话"+(applied?"":" · 需确认版本");
                    if (!applied && label.equals(p.getString("changes."+book.bookId,""))) continue;
                    report.changed++;
                    p.edit().putLong("new."+book.bookId,System.currentTimeMillis())
                            .putString("changes."+book.bookId,label).apply();
                } catch(Exception e) {failures++;}
            }
            if(!Thread.currentThread().isInterrupted()) p.edit().putLong("checked",System.currentTimeMillis()).apply();
            report.message="已查 "+count+" 部 · "+report.changed+" 部有更新"+(failures>0?" · "+failures+" 部未能核实":"");
        } finally {busy.set(false);}
        return report;
    }

    static void check(Activity host,Executor executor,TextView status) {
        if(status!=null) status.setText("正在检查漫画更新…");
        executor.execute(()->{
            Report r=scan(host);
            host.runOnUiThread(()->{
                if(host.isDestroyed()||host.isFinishing())return;
                if(status!=null) status.setText(r.message);
                if(r.changed>0 && status!=null) center(host);
                else if(r.changed>0) Toast.makeText(host,r.message,Toast.LENGTH_LONG).show();
                if(host instanceof MainActivity) ((MainActivity)host).refreshComicBooks();
            });
        });
    }

    static void detail(Activity host,long id) {
        background.execute(()->{
            MangaRemoteBook book=AppDatabase.getInstance(host).mangaRemoteBookDao().findByBookId(id);
            host.runOnUiThread(()->{
                if (book!=null && !host.isDestroyed()) host.startActivity(MangaDetailActivity.createIntent(host,book.sourceId,book.remoteId));
            });
        });
    }

    static void center(Activity host) {
        background.execute(()->{
            SharedPreferences p=ChapterCatalog.prefs(host);
            List<BookEntity> items=AppDatabase.getInstance(host).bookDao().getAll();
            items.removeIf(b->!b.isRemoteManga() || !p.contains("new."+b.id));
            items.sort((a,b)->Long.compare(p.getLong("new."+b.id,0),p.getLong("new."+a.id,0)));
            host.runOnUiThread(()->{
                if (host.isDestroyed() || host.isFinishing()) return;
                ComicUi.Menu menu=new ComicUi.Menu(host,"追更中心");
                Dialog sheet=menu.dialog;
                TextView status=Ink.text(host,items.isEmpty()?"暂无更新，检查收藏后会在这里显示新章节":"按最近更新排序",14,Ink.MUTED,false);
                Ink.pad(status,6,14,6,4);
                menu.body.addView(status);
                ComicUi.option(menu.box,9,"检查全部收藏","",()->check(host,background,status));
                PixivLibrary library=new PixivLibrary(host);
                if(!library.follows().isEmpty())menu.add(1,"关注的画师",()->library.showFollows(host));
                String date="";
                LinearLayout group=null;
                for(BookEntity b:items) {
                    String day=android.text.format.DateFormat.format("yyyy-MM-dd",p.getLong("new."+b.id,0)).toString();
                    if(!day.equals(date)) {group=ComicUi.group(menu.body,day);date=day;}
                    ComicUi.option(group,11,b.title,p.getString("changes."+b.id,""),()->{
                        sheet.dismiss();detail(host,b.id);
                    });
                }
                sheet.show();
            });
        });
    }
}
