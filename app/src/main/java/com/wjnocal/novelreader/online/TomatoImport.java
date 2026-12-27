package com.wjnocal.novelreader.online;

import android.content.Context;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.OnlineBookClient.OnlineBookInfo;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Build and validate the entire edition before publishing a single Room transaction. */
final class TomatoImport {
    private TomatoImport() {}

    static long download(Context context, String url, String format, int sample,
                         OnlineDownloadProgress progress, OnlineDownloadCancelToken token) throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 26) throw new IOException("Tomato 下载需要 Android 8 或更高版本");
        String id = FanqieSource.canonical(url).substring(FanqieSource.PAGE.length());
        if (token == null) throw new IllegalArgumentException("缺少下载任务");
        token.throwIfCancelled();
        try (TomatoSession session = new TomatoSession(context,progress::onProgress)) {
            Runnable cancel = session::cancel;
            token.register(cancel);
            try {
                session.start();
                return run(context,session,id,format,sample,progress,token);
            } finally { token.unregister(cancel); }
        }
    }

    private static long run(Context context, TomatoSession session, String id, String format, int sample,
                            OnlineDownloadProgress progress, OnlineDownloadCancelToken token) throws Exception {
        AppDatabase db = AppDatabase.getInstance(context);
        JSONObject info = session.preview(id);
        OnlineBookInfo meta = new OnlineBookInfo();
        meta.title = OnlineBookResult.clean(info.getString("book_name"));
        meta.author = info.isNull("author") ? "未知作者" : OnlineBookResult.clean(info.getString("author"));
        meta.intro = info.isNull("description") ? "" : info.getString("description");
        if (sample > 0) meta.title += "（第二回试读）";
        if (db.bookDao().getNovelByTitle(meta.title) != null) meta.title += "（Tomato）";
        if (db.bookDao().getNovelByTitle(meta.title) != null) throw new IOException("书架已有同名 Tomato 版本，未覆盖");
        int total = info.getInt("chapter_count");
        File stage = session.download(id,sample);
        return publish(context, stage, id, format, sample, total, meta, progress, token);
    }

    static long publish(Context context, File stage, String id, String format, int sample, int total,
                        OnlineBookInfo meta, OnlineDownloadProgress progress, OnlineDownloadCancelToken token) throws Exception {
        AppDatabase db = AppDatabase.getInstance(context);
        token.throwIfCancelled();
        progress.onProgress("Tomato · 正在核对原始章节和正文");
        File folder = new File(context.getFilesDir(),"books/online_"+UUID.randomUUID());
        File chapters = new File(folder,"chapters");
        if (!chapters.mkdirs()) throw new IOException("无法创建章节目录");
        boolean committed = false;
        try {
            TomatoCache.Result result = TomatoCache.read(stage,id,total,sample,chapters,token,DownloadText.current(context));
            String extension = "txt".equals(format) ? "txt" : "epub";
            File file = new File(folder,meta.title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_")+"."+extension);
            progress.onProgress("Tomato · 正在生成 "+extension.toUpperCase(java.util.Locale.ROOT));
            meta.cover = TomatoCache.checked(stage,id+"/cover.jpg");
            export(file,id,meta,result,token);
            BookEntity book = new BookEntity();
            book.title = meta.title;
            book.author = meta.author;
            book.category = "未分类";
            book.description = meta.intro;
            book.fileType = "online-"+extension;
            book.storageDirPath = folder.getAbsolutePath();
            book.originalFilePath = file.getAbsolutePath();
            book.totalChapters = result.toc.size();
            book.createdAt = book.updatedAt = book.syncUpdatedAt = System.currentTimeMillis();
            book.syncId = UUID.randomUUID().toString();
            File cover = meta.cover;
            File local = new File(folder,"cover.jpg");
            if (cover.isFile() && cover.length()>0 && cover.length()<5_000_000 && cover.renameTo(local))
                book.coverPath = local.getAbsolutePath();
            token.throwIfCancelled();
            db.beginTransaction();
            try {
                if (db.bookDao().getNovelByTitle(book.title)!=null) throw new IOException("书架已有同名作品");
                book.id = db.bookDao().insert(book);
                List<ChapterEntity> rows = new ArrayList<>();
                for (int i=0;i<book.totalChapters;i++) {
                    ChapterEntity chapter = new ChapterEntity();
                    chapter.bookId = book.id;
                    chapter.title = result.toc.get(i).title;
                    chapter.contentPath = result.files.get(i).getAbsolutePath();
                    chapter.chapterIndex = i;
                    rows.add(chapter);
                }
                db.chapterDao().insertAll(rows);
                BookOrigin origin = new BookOrigin();
                origin.bookId = book.id;
                origin.sourceId = TomatoCache.SOURCE;
                origin.bookUrl = FanqieSource.PAGE+id;
                db.bookDao().rememberOrigin(origin);
                token.throwIfCancelled();
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            committed = true;
            progress.onTomatoComplete(book.totalChapters,result.images);
            return book.id;
        } finally {
            if (!committed) new OnlineBookClient(context).deleteRecursively(folder);
        }
    }

    static void export(File file, String id, OnlineBookInfo meta,
                       TomatoCache.Result result, OnlineDownloadCancelToken token) throws Exception {
        if (file.getName().endsWith(".epub")) {
            BookExport.writeEpub(file,meta,result.toc,result.files,token);
        } else {
            OnlineBookSource source = new OnlineBookSource();
            source.name = "番茄小说 · Tomato";
            BookExport.writeTxt(file,meta,source,FanqieSource.PAGE+id,result.toc,result.files,token);
        }
    }
}
