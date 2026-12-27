package com.wjnocal.novelreader.online;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.JSONObject;

/** xkcd publishes a current and a numbered JSON endpoint, not a keyword index. */
public final class XkcdSource implements ComicSource {
    private static final OkHttpClient HTTP=new OkHttpClient.Builder().followRedirects(false)
            .callTimeout(16,TimeUnit.SECONDS).build();
    private Manga current;

    private static HttpUrl picture(String raw)throws IOException{
        HttpUrl url=HttpUrl.parse(raw);
        if(url==null || !url.isHttps() || url.port()!=443 || !"imgs.xkcd.com".equals(url.host())
                ||!url.username().isEmpty() || !url.password().isEmpty() || !url.encodedPath().startsWith("/comics/"))
            throw new IOException("此期请在原站阅读");
        return url;
    }

    @Override public List<Manga> find(String term,int page,String feed)throws Exception{
        if(page!=0)return Collections.emptyList();
        if(!term.isEmpty() && !term.matches("[1-9][0-9]{0,6}"))return Collections.emptyList();
        return Collections.singletonList(detail(term));
    }

    @Override public Manga detail(String id)throws Exception{
        if(!id.isEmpty() && !id.matches("[1-9][0-9]{0,6}"))throw new IOException("无效期号");
        String url="https://xkcd.com/"+(id.isEmpty()?"":id+"/")+"info.0.json";
        try(Response r=HTTP.newCall(new Request.Builder().url(url).build()).execute()){
            if(!r.isSuccessful() || r.body()==null || r.body().source().request(1024*1024))throw new IOException("无法读取该期漫画");
            JSONObject o=new JSONObject(r.body().string());
            Manga m=new Manga();
            m.source=ComicSources.XKCD;
            m.id=o.getString("num");
            if(!m.id.matches("[1-9][0-9]{0,6}") || !id.isEmpty() && !m.id.equals(id))throw new IOException("期号不匹配");
            m.title="#"+m.id+" · "+o.getString("title");
            m.author="Randall Munroe";
            m.description=o.optString("alt");
            m.webUrl="https://xkcd.com/"+m.id+"/";
            m.coverUrl=picture(o.getString("img")).toString();
            m.year=o.optString("year");m.pageCount=1;
            current=m;
            return m;
        }
    }
    @Override public List<Chapter> directory(String id)throws Exception{
        if(current==null||!id.equals(current.id))detail(id);
        Chapter ch=new Chapter();ch.id=current.id;ch.title="第 "+ch.id+" 期";
        ch.volume=ch.number="";ch.language="en";ch.pageCount=1;
        return Collections.singletonList(ch);
    }
    @Override public List<String> pages(String id)throws Exception{return Collections.singletonList(detail(id).coverUrl);}
    @Override public File image(String url,File target)throws Exception{
        return ComicImages.fetch(HTTP,new Request.Builder().url(picture(url)).build(),target);
    }
}
