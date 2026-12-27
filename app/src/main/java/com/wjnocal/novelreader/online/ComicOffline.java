package com.wjnocal.novelreader.online;

import android.content.*;
import android.graphics.BitmapFactory;
import java.io.*;
import java.util.*;
import okio.ByteString;
import com.wjnocal.novelreader.data.*;

/** The queue survives process death. Completed pages are outside the disposable network cache. */
public final class ComicOffline {
    private ComicOffline() {}
    private static String digest(String text) { return ByteString.encodeUtf8(text).sha256().hex(); }
    private static File folder(Context c,String source,String chapter) {
        return new File(c.getNoBackupFilesDir(),"offline-comics/"+digest(source+"/"+chapter));
    }
    private static String key(long book,String id) { return "queue."+book+"."+id; }
    public static void enqueue(Context c,long book,String id) {
        ChapterCatalog.prefs(c).edit().putString(key(book,id),"等待下载").apply();
    }
    public static String status(Context c,long book,String id) {
        return ChapterCatalog.prefs(c).getString(key(book,id),"");
    }
    public static boolean pending(Context c) {
        for(Map.Entry<String,?> entry:ChapterCatalog.prefs(c).getAll().entrySet())
            if(entry.getKey().startsWith("queue.") && "等待下载".equals(entry.getValue())) return true;
        return false;
    }
    public static void pause(Context c,long book,String id) {
        ChapterCatalog.prefs(c).edit().putString(key(book,id),"已暂停").apply();
    }
    public static long size(Context c,String source,String chapter) {
        File[] files=folder(c,source,chapter).listFiles();
        long total=0;
        if(files!=null) for(File file:files) total+=file.length();
        return total;
    }
    public static void remove(Context c,long book,String source,String id) {
        ChapterCatalog.prefs(c).edit().remove(key(book,id)).apply();
        File dir=folder(c,source,id);
        File[] files=dir.listFiles();
        if(files!=null) for(File file:files) file.delete();
        dir.delete();
    }
    static List<String> saved(Context c,String source,String chapter) {
        File dir=folder(c,source,chapter);
        try (DataInputStream in=new DataInputStream(new FileInputStream(new File(dir,"complete")))) {
            int n=in.readInt();
            if (n<1 || n>50000) return null;
            List<String> result=new ArrayList<>();
            for (int i=0;i<n;i++) {
                if (new File(dir,"p"+i).length()==0) return null;
                result.add("offline:"+i);
            }
            return result;
        } catch (IOException missing) { return null; }
    }
    static File page(Context c,String source,String chapter,int index) {
        return new File(folder(c,source,chapter),"p"+index);
    }
    static void download(Context c,ComicSource source,String sourceId,long book,String id) throws Exception {
        List<String> pages=source.pages(id);
        if(pages.isEmpty()) throw new IOException("空目录");
        File dir=folder(c,sourceId,id);
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("存储不可用");
        for (int i=0;i<pages.size();i++) {
            if (Thread.currentThread().isInterrupted() || !"等待下载".equals(status(c,book,id))) throw new InterruptedIOException();
            File f=page(c,sourceId,id,i);
            if (f.length()==0) source.image(pages.get(i),f);
            BitmapFactory.Options bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(f.toString(),bounds);
            if(bounds.outWidth<=0 || bounds.outHeight<=0) { f.delete(); throw new IOException("图片无效"); }
        }
        if (!"等待下载".equals(status(c,book,id))) return;
        File tmp=new File(dir,"manifest.tmp");
        try(DataOutputStream out=new DataOutputStream(new FileOutputStream(tmp))) { out.writeInt(pages.size()); }
        if(!tmp.renameTo(new File(dir,"complete"))) throw new IOException("目录保存失败");
        ChapterCatalog.prefs(c).edit().putString(key(book,id),"已下载").apply();
    }
    public static void run(Context context) {
        AppDatabase db=AppDatabase.getInstance(context);
        ComicSources sources=new ComicSources(context);
        for(MangaRemoteBook remote:db.mangaRemoteBookDao().all()) {
            if(!remote.sourceId.startsWith("komga-") && !ComicSources.PIX.equals(remote.sourceId)) continue;
            for(MangaRemoteChapter ch:db.mangaRemoteChapterDao().getForBook(remote.bookId)) {
                if(Thread.currentThread().isInterrupted()) return;
                if(!"等待下载".equals(status(context,remote.bookId,ch.remoteId))) continue;
                if(ChapterCatalog.prefs(context).getBoolean("wifiOnly",true) && !wifi(context)) return;
                try {
                    ComicSource source=sources.reader(remote.sourceId);
                    if(source instanceof KomgaSource)((KomgaSource)source).requireDownload(ch.remoteId);
                    download(context,source,remote.sourceId,remote.bookId,ch.remoteId);
                } catch (Exception failure) {
                    if(Thread.currentThread().isInterrupted()) return;
                    if("等待下载".equals(status(context,remote.bookId,ch.remoteId)))
                        ChapterCatalog.prefs(context).edit().putString(key(remote.bookId,ch.remoteId),
                            "书库未授权下载".equals(failure.getMessage())?"下载未授权":"下载失败").apply();
                }
            }
        }
    }
    public static boolean wifi(Context context) {
        android.net.ConnectivityManager cm=(android.net.ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        android.net.NetworkCapabilities nc=cm.getNetworkCapabilities(cm.getActiveNetwork());
        return nc!=null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
    }
}
