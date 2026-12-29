package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.*;
import org.json.*;
import java.util.*;

/** WebDAV carries the public catalog and reading position only. Never import remote filesystem paths. */
public final class PublicComicSync {
    private PublicComicSync(){}
    // The portable subset is deliberately independent of the current rule registry.
    // A source becoming readable on Android does not grant permission to sync it.
    static boolean supported(String source) {
        return ComicSources.DEX.equals(source) || ComicSources.PIX.equals(source)
                || ComicSources.XKCD.equals(source);
    }

    static boolean unknown(JSONObject content) {
        if (content==null || !content.has("publicComic")) return false;
        JSONObject comic=content.optJSONObject("publicComic");
        return comic==null || !supported(comic.optString("source"));
    }

    static boolean unknownRecord(JSONObject record) {
        return record!=null && unknown(record.optJSONObject("content"));
    }

    static boolean valid(String source,String id){
        if(id==null) return false;
        if(ComicSources.DEX.equals(source))return id.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}");
        return (ComicSources.PIX.equals(source)||ComicSources.XKCD.equals(source)) && id.matches("[1-9][0-9]{0,14}");
    }

    /** Apply identical chapter identity rules to Room, v1 and v2, in both directions. */
    static boolean validChapters(String source,String id,List<MangaRemoteChapter> rows) {
        if(!valid(source,id) || rows.isEmpty() || rows.size()>20000) return false;
        boolean dex=ComicSources.DEX.equals(source);
        Set<String> seen=new HashSet<>();
        for(int i=0;i<rows.size();i++) {
            MangaRemoteChapter row=rows.get(i);
            if(row.chapterIndex!=i || !valid(source,row.remoteId) || (!dex&&!id.equals(row.remoteId))
                    || !seen.add(row.remoteId.toLowerCase(Locale.ROOT)) || row.pageCount<0) return false;
        }
        return true;
    }

    public static JSONObject catalog(Context c,AppDatabase db,long bookId)throws JSONException{
        MangaRemoteBook remote=db.mangaRemoteBookDao().findByBookId(bookId);
        if(remote==null || !valid(remote.sourceId,remote.remoteId))return null;
        BookEntity book=db.bookDao().getById(bookId);
        List<MangaRemoteChapter> rows=db.mangaRemoteChapterDao().getForBook(bookId);
        if(book==null || !book.isRemoteManga() || rows.size()!=book.totalChapters
                || !validChapters(remote.sourceId,remote.remoteId,rows))return null;
        JSONArray entries=new JSONArray();
        for(MangaRemoteChapter ch:rows){
            entries.put(new JSONObject().put("id",ch.remoteId).put("title",ch.title)
                    .put("volume",ch.volume).put("number",ch.chapterNumber).put("language",ch.language)
                    .put("group",ch.groupName).put("pages",ch.pageCount).put("unavailable",ch.unavailable)
                    .put("published",ch.publishedAt));
        }
        return new JSONObject().put("source",remote.sourceId).put("id",remote.remoteId).put("chapters",entries)
                .put("readAt",ChapterCatalog.prefs(c).getLong("readAt."+bookId,0));
    }

    static List<MangaRemoteChapter> chapters(JSONObject data)throws JSONException{
        String source=data.getString("source"),id=data.getString("id");
        JSONArray entries=data.getJSONArray("chapters");
        if(!(data.opt("id") instanceof String) || !valid(source,id) || entries.length()==0
                || entries.length()>20000)throw new JSONException("漫画同步记录无效");
        List<MangaRemoteChapter> rows=new ArrayList<>();
        for(int i=0;i<entries.length();i++){
            JSONObject entry=entries.getJSONObject(i);
            MangaRemoteChapter row=new MangaRemoteChapter();
            if(!(entry.opt("id") instanceof String))throw new JSONException("漫画章节标识无效");
            row.remoteId=entry.getString("id");
            row.chapterIndex=i;row.title=entry.optString("title");row.volume=entry.optString("volume");
            row.chapterNumber=entry.optString("number");row.groupName=entry.optString("group");
            row.language=entry.optString("language");row.publishedAt=entry.optLong("published");
            row.pageCount=entry.optInt("pages");row.unavailable=entry.optBoolean("unavailable");
            rows.add(row);
        }
        if(!validChapters(source,id,rows))throw new JSONException("漫画章节标识无效");
        return rows;
    }

    static String sourceUrl(String source, String id) {
        if (!valid(source,id)) throw new IllegalArgumentException("不支持的漫画来源或标识");
        if (ComicSources.DEX.equals(source)) return MangaDexSource.WEB + "/title/" + id;
        if (ComicSources.PIX.equals(source)) return PixivSource.workLink(id);
        if (ComicSources.XKCD.equals(source)) return "https://xkcd.com/" + id + "/";
        throw new IllegalArgumentException("不支持的漫画来源");
    }

    public static void restore(Context c,AppDatabase db,BookEntity incoming,JSONObject data)throws JSONException{
        if(!supported(data.optString("source")))return;
        if(!incoming.isRemoteManga()||incoming.syncId.isEmpty())throw new JSONException("漫画同步记录无效");
        String source=data.getString("source"),id=data.getString("id");
        List<MangaRemoteChapter> rows=chapters(data);
        if(incoming.totalChapters>0 && incoming.totalChapters!=rows.size()) throw new JSONException("漫画目录不完整");
        int index=Math.max(0,Math.min(rows.size()-1,incoming.currentChapterIndex));
        incoming.currentChapterIndex=index;
        incoming.currentPageIndex=Math.max(0,incoming.currentPageIndex);
        if(rows.get(index).pageCount>0)incoming.currentPageIndex=Math.min(incoming.currentPageIndex,rows.get(index).pageCount-1);
        long saved=db.runInTransaction(()->{
            MangaRemoteBook remote=db.mangaRemoteBookDao().find(source,id);
            BookEntity match=db.bookDao().getBySyncId(incoming.syncId);
            if(match!=null && (!match.isRemoteManga() || remote!=null && remote.bookId!=match.id))return 0L;
            if(match!=null && remote==null && db.mangaRemoteBookDao().findByBookId(match.id)!=null)return 0L;
            BookEntity old=remote==null?match:db.bookDao().getById(remote.bookId);
            if(old!=null && old.syncUpdatedAt>=incoming.syncUpdatedAt && remote!=null){
                // Devices may favorite the same work independently. Link the local row to
                // its cloud ID without replacing newer progress, cached pages or settings.
                if(match==null && !incoming.syncId.equals(old.syncId)){
                    old.syncId=incoming.syncId;
                    db.bookDao().update(old);
                }
                return 0L;
            }
            incoming.id=old==null?0:old.id;
            incoming.totalChapters=rows.size();
            incoming.coverPath=old==null?"":old.coverPath;
            incoming.storageDirPath=MangaShelf.directory(c,source,id).getAbsolutePath();
            incoming.originalFilePath="";
            if(incoming.id==0)incoming.id=db.bookDao().insert(incoming);
            else db.bookDao().update(incoming);
            if(remote==null)remote=new MangaRemoteBook();
            remote.bookId=incoming.id;remote.remoteId=id;remote.sourceId=source;
            remote.sourceUrl=sourceUrl(source,id);
            remote.lastSyncedAt=incoming.syncUpdatedAt;
            db.mangaRemoteBookDao().save(remote);
            db.mangaRemoteChapterDao().deleteForBook(incoming.id);
            for(MangaRemoteChapter row:rows)row.bookId=incoming.id;
            db.mangaRemoteChapterDao().insertAll(rows);
            BookOrigin origin=new BookOrigin();
            origin.bookId=incoming.id;origin.sourceId=source;origin.bookUrl=remote.sourceUrl;
            db.bookDao().rememberOrigin(origin);
            return incoming.id;
        });
        if (saved > 0) restoreReading(c, incoming, data, rows.get(index).remoteId);
    }

    static void restoreReading(Context context, BookEntity book, JSONObject data, String chapter) {
        // Older manifests omitted readAt entirely. Only an explicit reset clears local history.
        long read = data.optLong("readAt", -1L);
        if (read < 0) return;
        SharedPreferences prefs = ChapterCatalog.prefs(context);
        SharedPreferences.Editor edit = prefs.edit();
        String key = "readAt." + book.id;
        String prefix = "read." + book.id + ".";
        if (read > 0) {
            edit.putLong(key, read).putInt(prefix + chapter, book.currentPageIndex);
        } else if (book.currentChapterIndex == 0 && book.currentPageIndex == 0 && prefs.contains(key)) {
            edit.remove(key);
            for (String name : prefs.getAll().keySet()) if (name.startsWith(prefix)) edit.remove(name);
        }
        edit.apply();
    }
}
