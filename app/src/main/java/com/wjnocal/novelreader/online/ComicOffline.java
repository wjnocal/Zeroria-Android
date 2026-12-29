package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import com.wjnocal.novelreader.data.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

/** The queue survives process death. Completed pages are outside the disposable network cache. */
public final class ComicOffline {
    private ComicOffline() {}
    private static final String PENDING="等待下载";
    private static final long DISK_RESERVE=16L<<20;
    private static final ReentrantLock TRANSFER=new ReentrantLock();
    private static final Object STATE=new Object();
    private static final Map<File,List<WeakReference<List<String>>>> READERS=new HashMap<>();

    public static boolean canDownload(String source) {
        return source!=null && (source.startsWith("komga-") || ComicSources.PIX.equals(source));
    }

    /** Existing downloads stay readable and manageable after a source is retired. */
    public static boolean supports(String source) {
        return canDownload(source) || ComicSources.PEPPER.equals(source);
    }

    static File folder(Context c,String source,String chapter) {
        // Preserve the directory of the 4.246 four-byte index.
        return new File(c.getNoBackupFilesDir(),"offline-comics/"+OfflineChapter.digest(source+"/"+chapter));
    }
    private static String key(long book,String id) { return "queue."+book+"."+id; }
    private static String generation(long book,String id) { return "revision."+book+"."+id; }

    public static void enqueue(Context c,long book,String id) {
        synchronized (STATE) {
            ChapterCatalog.prefs(c).edit().putString(key(book,id),PENDING)
                    .putString(generation(book,id),UUID.randomUUID().toString()).apply();
        }
    }
    public static String status(Context c,long book,String id) {
        return ChapterCatalog.prefs(c).getString(key(book,id),"");
    }
    public static boolean pending(Context c) {
        for (Map.Entry<String,?> entry:ChapterCatalog.prefs(c).getAll().entrySet())
            if (entry.getKey().startsWith("queue.") && PENDING.equals(entry.getValue())) return true;
        return false;
    }
    public static void pause(Context c,long book,String id) {
        synchronized (STATE) {
            if (PENDING.equals(status(c,book,id))) {
                ChapterCatalog.prefs(c).edit().putString(key(book,id),"已暂停").remove(generation(book,id)).apply();
            }
        }
    }
    /** Cancel an update or a new transfer without removing the last published edition. */
    public static void cancel(Context c,long book,String source,String id) {
        synchronized (STATE) {
            File dir=folder(c,source,id);
            OfflineChapter published=OfflineChapter.read(dir);
            SharedPreferences.Editor editor=ChapterCatalog.prefs(c).edit().remove(generation(book,id));
            if (published==null) editor.remove(key(book,id));
            else editor.putString(key(book,id),"已下载");
            editor.apply();
            if (published!=null) published.prune(pinned(dir));
            else if (!new File(dir,"complete").exists()) new OfflineChapter(dir,"","").prune(pinned(dir));
        }
    }

    public static long size(Context c,String source,String chapter) {
        File[] files=folder(c,source,chapter).listFiles();
        long total=0;
        if (files!=null) for (File file:files) total+=file.length();
        return total;
    }
    public static void remove(Context c,long book,String source,String id) {
        synchronized (STATE) {
            ChapterCatalog.prefs(c).edit().remove(key(book,id)).remove(generation(book,id)).apply();
            File dir=folder(c,source,id);
            READERS.remove(dir);
            File[] files=dir.listFiles();
            if (files!=null) for (File file:files) file.delete();
            dir.delete();
        }
    }

    private static Set<String> pinned(File dir) {
        Set<String> files=new HashSet<>();
        Iterator<Map.Entry<File,List<WeakReference<List<String>>>>> all=READERS.entrySet().iterator();
        while (all.hasNext()) {
            Map.Entry<File,List<WeakReference<List<String>>>> entry=all.next();
            Iterator<WeakReference<List<String>>> readers=entry.getValue().iterator();
            while (readers.hasNext()) {
                List<String> urls=readers.next().get();
                if (urls==null) readers.remove();
                else if (entry.getKey().equals(dir)) for (String url:urls) {
                    String name=url.substring("offline:".length());
                    files.add(name.length()==64?"b-"+name:"p"+name);
                }
            }
            if (entry.getValue().isEmpty()) all.remove();
        }
        return files;
    }

    static List<String> saved(Context c,String source,String chapter) {
        synchronized (STATE) {
            File dir=folder(c,source,chapter);
            if (READERS.size()>=32) pinned(null);
            OfflineChapter snapshot=OfflineChapter.read(dir);
            if (snapshot==null) return null;
            try {
                List<String> urls=snapshot.links();
                if (urls!=null) {
                    List<WeakReference<List<String>>> readers=READERS.computeIfAbsent(dir,unused->new ArrayList<>());
                    readers.removeIf(ref->ref.get()==null);
                    readers.add(new WeakReference<>(urls));
                }
                return urls;
            } catch (IOException unreadable) { return null; }
        }
    }

    public static boolean complete(Context c,String source,String chapter) {
        OfflineChapter snapshot=OfflineChapter.read(folder(c,source,chapter));
        try { return snapshot!=null && snapshot.links()!=null; }
        catch (IOException unreadable) { return false; }
    }

    static File page(Context c,String source,String chapter,int index) {
        File dir=folder(c,source,chapter);
        OfflineChapter snapshot=OfflineChapter.read(dir);
        return snapshot!=null && index>=0 && index<snapshot.pages.size()
                ?snapshot.file(index):new File(dir,"p"+index);
    }

    static File page(Context c,String source,String chapter,int index,String token) throws IOException {
        if (!supports(source)) throw new IOException("该来源没有离线副本");
        return OfflineChapter.resolve(folder(c,source,chapter),index,token);
    }

    private static OfflineChapter.Entry inspect(File file,String pageId) throws IOException {
        if (file.length()<=0 || file.length()>OfflineChapter.BYTE_LIMIT) throw new IOException("页图超限或为空");
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),options);
        if (options.outMimeType==null || !options.outMimeType.startsWith("image/"))
            throw new IOException("下载内容不是图片");
        String extension=options.outMimeType.substring("image/".length());
        if (extension.equals("jpeg")) extension="jpg";
        OfflineChapter.Entry page=new OfflineChapter.Entry(pageId,OfflineChapter.hash(file),file.length(),
                options.outWidth,options.outHeight,extension);
        // Bounds alone can succeed on a truncated header. Decode a small sample as well.
        Bitmap sample=ComicImages.decode(file,65536);
        sample.recycle();
        return page;
    }

    /** Count space that can be used immediately without asking Android to evict other caches. */
    public static long availableBytes(Context context) {
        try {
            return new android.os.StatFs(context.getNoBackupFilesDir().getPath()).getAvailableBytes();
        } catch (IllegalArgumentException inaccessible) {
            return 0L;
        }
    }

    static void checkStorage(long usable,long required) throws IOException {
        if (usable<DISK_RESERVE || required>usable-DISK_RESERVE) throw new IOException("存储空间不足");
    }

    /** Holds a queue generation so a quick pause/resume cannot let the old network callback publish. */
    private static final class Transfer {
        final Context context;
        final long book;
        final String sourceId, chapter, token, scope;
        final SharedPreferences prefs;
        final ComicSources registry;
        final Network network;

        Transfer(Context context,long book,String sourceId,String chapter,String scope,boolean scheduled) {
            this.context=context;
            this.book=book;
            this.sourceId=sourceId;
            this.chapter=chapter;
            this.scope=scope;
            registry=scheduled?new ComicSources(context):null;
            network=scheduled?activeNetwork(context):null;
            prefs=ChapterCatalog.prefs(context);
            token=prefs.getString(generation(book,chapter),"");
        }

        boolean current() {
            return PENDING.equals(status(context,book,chapter))
                    && token.equals(prefs.getString(generation(book,chapter),""));
        }

        boolean interruptedNetwork() {
            return registry!=null && (!Objects.equals(network,activeNetwork(context)) || !networkReady(context));
        }

        void guard() throws IOException {
            if (Thread.currentThread().isInterrupted() || !current()) throw new InterruptedIOException();
            if (registry!=null) {
                if (interruptedNetwork()) throw new InterruptedIOException("网络条件已变化");
                if (!registry.enabled(sourceId.startsWith("komga-")?ComicSources.SERVER:sourceId))
                    throw new IOException("来源已停用");
            }
        }

        void finish(String state) {
            synchronized (STATE) {
                if (current()) prefs.edit().putString(key(book,chapter),state)
                        .remove(generation(book,chapter)).apply();
            }
        }

        void start(ComicSource source) throws Exception {
            TRANSFER.lockInterruptibly();
            try {
                guard();
                if (source instanceof KomgaSource) ((KomgaSource)source).requireDownload(chapter);
                else if (source instanceof RuleComicSource) {
                    if (!ComicSources.PEPPER.equals(sourceId) || !((RuleComicSource)source).allowsOffline())
                        throw new IOException("书库未授权下载");
                } else if (registry!=null && !(source instanceof PixivSource && ComicSources.PIX.equals(sourceId))) {
                    throw new IOException("书库未授权下载");
                }
                guard();
                List<String> urls=source.pages(chapter);
                String revision="", credit="";
                if (source instanceof KomgaSource) {
                    revision=((KomgaSource)source).downloadRevision();
                    // Without a file hash or modification time an ordinal URL doesn't identify content.
                    if (revision.startsWith("||")) revision=UUID.randomUUID().toString();
                } else if (source instanceof RuleComicSource) {
                    revision=Integer.toString(((RuleComicSource)source).ruleVersion());
                    credit=((RuleComicSource)source).attribution();
                }
                String identity=sourceId+"\n"+chapter+"\n"+scope+"\nstandard\n"+revision;
                File dir=folder(context,sourceId,chapter);
                OfflineChapter next=new OfflineChapter(dir,OfflineChapter.identity(identity,urls),credit);
                OfflineChapter prior=OfflineChapter.read(dir);
                synchronized (STATE) {
                    guard();
                    if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("存储不可用");
                }
                for (int i=0;i<urls.size();i++) {
                    guard();
                    String url=urls.get(i);
                    String pageId=OfflineChapter.digest(i+"\n"+url);
                    OfflineChapter.Entry row=next.resume(prior,i,pageId);
                    if (row==null) {
                        checkStorage(availableBytes(context),1);
                        File temp=File.createTempFile("load-", ".part",dir);
                        try {
                            source.image(url,temp);
                            guard();
                            checkStorage(availableBytes(context),0);
                            row=inspect(temp,pageId);
                            synchronized (STATE) {
                                guard();
                                next.record(i,temp,row);
                            }
                        } finally {
                            if (temp.exists()) temp.delete();
                        }
                    }
                    next.pages.add(row);
                }
                next.verify();
                guard();
                // Recheck the current connection and permissions before publishing a long transfer.
                if (source instanceof KomgaSource) {
                    KomgaSource current=registry==null?(KomgaSource)source:(KomgaSource)registry.reader(sourceId);
                    current.requireDownload(chapter);
                    current.checkRevision(chapter,((KomgaSource)source).downloadRevision());
                } else if (source instanceof RuleComicSource && registry!=null) {
                    RuleComicSource current=(RuleComicSource)registry.reader(sourceId);
                    if (!current.allowsOffline() || current.ruleVersion()!=((RuleComicSource)source).ruleVersion())
                        throw new IOException("书库内容已更新");
                }
                synchronized (STATE) {
                    guard();
                    next.publish();
                    finish("已下载");
                    next.prune(pinned(dir));
                }
            } finally {
                TRANSFER.unlock();
            }
        }
    }

    /** Package-private entry for deterministic transfer fixtures. Production uses the persisted queue. */
    static void download(Context c,ComicSource source,String sourceId,long book,String id) throws Exception {
        new Transfer(c,book,sourceId,id,Long.toString(book),false).start(source);
    }

    static String failureMessage(Exception error) {
        String message=String.valueOf(error.getMessage());
        if (message.contains("401") || message.contains("登录") || message.contains("凭据")) return "请重新登录";
        if (message.contains("403") || message.contains("未授权")) return "下载未授权";
        if (message.contains("429")) return "访问频繁，稍后重试";
        if (message.contains("空间不足") || message.contains("ENOSPC")) return "存储空间不足";
        if (message.contains("来源已停用") || message.contains("书库内容已更新")) return message;
        return "下载失败";
    }

    public static void run(Context context) {
        // A server refresh may have removed a queued chapter before the job actually started.
        // Only settle keys and generations seen in this snapshot. New tasks wait for the next run.
        SharedPreferences prefs=ChapterCatalog.prefs(context);
        Map<String,?> snapshot=prefs.getAll();
        Set<String> unmatched=new HashSet<>();
        for (Map.Entry<String,?> entry:snapshot.entrySet()) {
            String k=entry.getKey();
            if (k.startsWith("queue.") && !k.startsWith("queue.-") && PENDING.equals(entry.getValue()))
                unmatched.add(k);
        }
        if (unmatched.isEmpty()) return;
        AppDatabase db=AppDatabase.getInstance(context);
        ComicSources sources=new ComicSources(context);
        for (MangaRemoteBook remote:db.mangaRemoteBookDao().all()) {
            if (!supports(remote.sourceId)) continue;
            for (MangaRemoteChapter ch:db.mangaRemoteChapterDao().getForBook(remote.bookId)) {
                if (Thread.currentThread().isInterrupted()) return;
                if (!unmatched.remove(key(remote.bookId,ch.remoteId))
                        || !PENDING.equals(status(context,remote.bookId,ch.remoteId))) continue;
                if (!networkReady(context)) return;
                String scope=remote.remoteId+"\n"+ch.language+"\n"+ch.groupName;
                Transfer transfer=new Transfer(context,remote.bookId,remote.sourceId,ch.remoteId,scope,true);
                try {
                    if (ch.unavailable) throw new IOException("书库内容已更新");
                    transfer.start(sources.reader(remote.sourceId));
                } catch (Exception failure) {
                    if (failure instanceof InterruptedException || Thread.currentThread().isInterrupted()
                            || transfer.interruptedNetwork()) return;
                    transfer.finish(failureMessage(failure));
                }
            }
        }
        synchronized (STATE) {
            if (Thread.currentThread().isInterrupted() || unmatched.isEmpty()) return;
            SharedPreferences.Editor edit=prefs.edit();
            for (String k:unmatched) {
                String token="revision."+k.substring("queue.".length());
                if (PENDING.equals(prefs.getString(k,""))
                        && Objects.equals(snapshot.get(token),prefs.getString(token,null))) {
                    edit.putString(k,"目录已变化").remove(token);
                }
            }
            edit.apply();
        }
    }

    private static Network activeNetwork(Context context) {
        ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
        return cm==null?null:cm.getActiveNetwork();
    }

    static boolean networkAllowed(boolean connected,boolean wifi,boolean wifiOnly) {
        return connected && (!wifiOnly || wifi);
    }

    private static boolean networkReady(Context context) {
        boolean wifiOnly=ChapterCatalog.prefs(context).getBoolean("wifiOnly",true);
        return networkAllowed(activeNetwork(context)!=null,wifiOnly && wifi(context),wifiOnly);
    }

    public static boolean wifi(Context context) {
        ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities nc=cm==null?null:cm.getNetworkCapabilities(cm.getActiveNetwork());
        return nc!=null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
}
