package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.json.*;
import okhttp3.*;
import okio.ByteString;

/** On-demand translation of a single public work, never account or reading history. */
public final class PixivText {
    private PixivText(){}
    private static final OkHttpClient HTTP=new OkHttpClient.Builder().followRedirects(false)
            .callTimeout(18,TimeUnit.SECONDS).build();

    public static Manga localized(Manga work){
        Manga view=work.metadataCopy();
        if(!view.zhTitle.isEmpty())view.title=view.zhTitle;
        if(!view.zhCaption.isEmpty())view.description=view.zhCaption;
        return view;
    }

    public static Manga translate(Context c,Manga work,boolean fetch)throws Exception{
        return translate(c,work,fetch,ChapterCatalog.prefs(c).getString("translator",""),HTTP);
    }

    static Manga translate(Context c,Manga work,boolean fetch,String base,OkHttpClient transport)throws Exception{
        if(base.isEmpty())return null;
        String[] fields={work.title,work.description,android.text.TextUtils.join(" | ",work.tags)};
        String key=ByteString.encodeUtf8(base+"\n"+new JSONArray(java.util.Arrays.asList(fields))).sha256().hex();
        SharedPreferences cache=c.getSharedPreferences("pixiv_translations",0);
        String stored=cache.getString(key,"");
        JSONArray output=stored.isEmpty()?new JSONArray():new JSONArray(stored);
        if(stored.isEmpty()){
            if(!fetch)return null;
            for(String field:fields){
                if(field.isEmpty()||field.length()>5000){
                    output.put(field);continue;
                }
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
                Request req=new Request.Builder().url(KomgaSource.normalize(base)+"/translate")
                        .post(new FormBody.Builder().add("q",field).add("source","auto").add("target","zh")
                                .add("format","text").build()).build();
                try(Response response=transport.newCall(req).execute()){
                    if(!response.isSuccessful()||response.body()==null||response.body().source().request(262145))
                        throw new IOException("翻译服务不可用");
                    String value=new JSONObject(response.body().string()).getString("translatedText").trim();
                    if(value.isEmpty())throw new IOException("译文为空");
                    output.put(value);
                }
            }
            if(cache.getAll().size()>=300)cache.edit().remove(cache.getAll().keySet().iterator().next()).apply();
            cache.edit().putString(key,output.toString()).apply();
        }
        Manga copy=localized(work);
        if(work.zhTitle.isEmpty())copy.title=output.getString(0);
        if(work.zhCaption.isEmpty())copy.description=output.getString(1);
        String[] labels=output.getString(2).split("[|｜]");
        if(labels.length==work.tags.size())for(int i=0;i<labels.length;i++)
            copy.tagNames.putIfAbsent(work.tags.get(i),labels[i].trim());
        return copy;
    }
}
