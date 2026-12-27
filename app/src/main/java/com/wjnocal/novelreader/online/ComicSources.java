package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.sync.LocalSecrets;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.*;

public final class ComicSources {
    public static final String DEX="mangadex", SERVER="komga", BGM="bangumi", PIX="pixiv", ART="deviantart";
    public static final String XKCD="xkcd";
    private static final String DEFAULT = "mangadex,pixiv,komga,bangumi,deviantart";
    private final Context context;
    private final SharedPreferences prefs;
    private static final OkHttpClient HTTP = new OkHttpClient.Builder().callTimeout(15,TimeUnit.SECONDS).build();

    public ComicSources(Context c) { context=c.getApplicationContext(); prefs = c.getSharedPreferences("comic_sources", Context.MODE_PRIVATE); }
    public static String name(String key) {
        if (key.startsWith("kavita-")) return "Kavita";
        if (ArchiveSource.ID.equals(key)) return "本地漫画";
        if (key.startsWith(SERVER)) return "Komga";
        switch(key) {
            case DEX: return "MangaDex";
            case BGM: return "Bangumi";
            case PIX: return "Pixiv";
            case XKCD:return "xkcd";
            case ART: return "DeviantArt";
            default: return "全部来源";
        }
    }

    public static int priority(List<String> order,String source) {
        String key=source.startsWith(SERVER+"-")?SERVER:source;
        int i=order.indexOf(key);
        return i<0?Integer.MAX_VALUE:i;
    }

    public static ComicSource.Manga combine(List<String> order,ComicSource.Manga old,ComicSource.Manga incoming) {
        if (old.source.equals(incoming.source) || old.editions.stream().anyMatch(m->m.source.equals(incoming.source))) return old;
        if (priority(order,incoming.source)<priority(order,old.source)) {
            incoming.editions.add(old);
            incoming.editions.addAll(old.editions);
            old.editions.clear();
            return incoming;
        }
        old.editions.add(incoming);
        return old;
    }

    public List<String> sources(boolean enabledOnly) {
        List<String> result = new ArrayList<>();
        for (String key : prefs.getString("order", DEFAULT).split(",")) {
            if (!enabledOnly || enabled(key)) result.add(key);
        }
        if(!result.contains(XKCD) && (!enabledOnly || enabled(XKCD)))result.add(XKCD);
        return result;
    }
    public static boolean readable(String key){
        return DEX.equals(key)||PIX.equals(key)||SERVER.equals(key)||XKCD.equals(key);
    }
    public static boolean singlePost(String key){return PIX.equals(key)||XKCD.equals(key);}
    public boolean enabled(String key) {
        return prefs.getBoolean("on."+key, DEX.equals(key) || PIX.equals(key));
    }
    public void enable(String key, boolean on) { prefs.edit().putBoolean("on."+key,on).apply(); }
    public void order(List<String> order) {
        List<String> old=sources(false);
        if(order.size()!=old.size() || !order.containsAll(old)) throw new IllegalArgumentException();
        prefs.edit().putString("order",android.text.TextUtils.join(",",order)).apply();
    }

    public void promote(String key) {
        List<String> order = sources(false);
        order.remove(key);
        order.add(0,key);
        prefs.edit().putString("order",android.text.TextUtils.join(",",order)).apply();
    }
    public String server() { return prefs.getString("server",""); }
    public String user() { return prefs.getString("user",""); }
    public void configure(String url,String user,String secret) {
        prefs.edit().putString("server",KomgaSource.normalize(url)).putString("user",user.trim())
                .putString("key",LocalSecrets.encrypt(secret)).putBoolean("on."+SERVER,true).apply();
    }
    public void forget() {
        prefs.edit().remove("server").remove("key").remove("user").putBoolean("on."+SERVER,false).apply();
    }

    public ComicSource reader(String id) throws IOException {
        if (id!=null && id.startsWith("kavita-")) {
            KavitaSource api=KavitaSource.current(context);
            if (id.equals(api.id)) return api;
            throw new IOException("请连接原 Kavita 书库");
        }
        if (ArchiveSource.ID.equals(id)) return new ArchiveSource(context);
        if (DEX.equals(id)) return new MangaDexSource();
        if (PIX.equals(id)) return new PixivSource();
        if (XKCD.equals(id))return new XkcdSource();
        if (id != null && id.startsWith(SERVER)) {
            Map<String,?> config = prefs.getAll();
            if (!(config.get("server") instanceof String)) throw new IOException("请先设置 Komga 服务器");
            KomgaSource source = new KomgaSource((String) config.get("server"), (String) config.get("user"), LocalSecrets.decrypt((String) config.get("key")));
            if (SERVER.equals(id) || source.id.equals(id)) return source;
        }
        throw new IOException("请在漫画源管理中连接原服务器");
    }

    public boolean hasArtToken() {
        return prefs.contains("artToken");
    }

    public void artToken(String token) {
        if (token.isEmpty()) prefs.edit().remove("artToken").apply();
        else prefs.edit().putString("artToken", LocalSecrets.encrypt(token)).putBoolean("on."+ART,true).apply();
    }

    private static final OkHttpClient BGM_HTTP=HTTP.newBuilder()
            .connectTimeout(6,TimeUnit.SECONDS).readTimeout(10,TimeUnit.SECONDS)
            .build();
    private static final OkHttpClient ART_HTTP=HTTP.newBuilder().followRedirects(false).build();

    private List<ComicSource.Manga> artworks(String tag,int page) throws Exception {
        String token=LocalSecrets.decrypt(prefs.getString("artToken",""));
        if (token.isEmpty()) throw new IOException("请重新授权");
        HttpUrl url=HttpUrl.get("https://www.deviantart.com/api/v1/oauth2/browse/tags")
                .newBuilder().addQueryParameter("tag",tag.replaceFirst("^#",""))
                .addQueryParameter("limit","20").addQueryParameter("offset",String.valueOf(page*20)).build();
        Request req=new Request.Builder().url(url).header("Authorization","Bearer "+token).build();
        try (Response r=ART_HTTP.newCall(req).execute()) {
            if (r.code()==401) throw new IOException("授权已过期");
            if (!r.isSuccessful() || r.body()==null) throw new IOException("HTTP "+r.code());
            return artResults(new JSONObject(r.body().string()).getJSONArray("results"));
        }
    }

    static List<ComicSource.Manga> artResults(JSONArray data) throws Exception {
        List<ComicSource.Manga> result=new ArrayList<>();
        for (int i=0;i<data.length();i++) {
            JSONObject item=data.getJSONObject(i);
            if (item.optBoolean("is_mature",true)) continue;
            HttpUrl link=HttpUrl.parse(item.optString("url",""));
            if (link==null || !link.isHttps() || !link.host().equals("www.deviantart.com")) continue;
            ComicSource.Manga m=new ComicSource.Manga();
            m.source=ART;
            m.id=item.getString("deviationid");
            m.title=item.optString("title","未命名作品");
            JSONObject author=item.optJSONObject("author");
            m.author=author==null ? "未知作者" : author.optString("username");
            m.description="打开 DeviantArt 原作";
            m.webUrl=link.toString();
            result.add(m);
        }
        return result;
    }

    public List<ComicSource.Manga> search(String key,String q,int page,String feed) throws Exception {
        if (ART.equals(key)) return artworks(q,page);
        if (!BGM.equals(key)) return reader(key).find(q,page,feed);
        JSONObject filter = new JSONObject().put("type",new JSONArray().put(1)).put("nsfw",false)
                .put("tag",new JSONArray().put("漫画"));
        JSONObject body = new JSONObject().put("keyword",q).put("filter",filter);
        Request req = new Request.Builder().url("https://api.bgm.tv/v0/search/subjects?limit=20&offset="+(page*20))
                .header("User-Agent","wjnocal/Zeroria-Android/"+com.wjnocal.novelreader.BuildConfig.VERSION_NAME+" (https://github.com/wjnocal/Zeroria-Android)")
                .post(RequestBody.create(body.toString(),MediaType.get("application/json"))).build();
        try (Response response = BGM_HTTP.newCall(req).execute()) {
            if (!response.isSuccessful() || response.body()==null) throw new IOException("HTTP "+response.code());
            return subjects(new JSONObject(response.body().string()).getJSONArray("data"));
        }
    }

    static List<ComicSource.Manga> subjects(JSONArray data) throws Exception {
        List<ComicSource.Manga> result = new ArrayList<>();
        for (int i=0;i<data.length();i++) {
            JSONObject item=data.getJSONObject(i);
            if (item.optBoolean("nsfw") || item.optInt("type")!=1) continue;
            ComicSource.Manga m=new ComicSource.Manga();
            m.source=BGM;
            m.id=String.valueOf(item.getLong("id"));
            m.webUrl="https://bgm.tv/subject/"+m.id;
            m.original=item.optString("name");
            m.nativeName=m.original;
            m.year=item.optString("date","").split("-")[0];
            m.title=item.isNull("name_cn")?"":item.optString("name_cn").trim();
            m.chineseTitle=!m.title.isEmpty();
            if (m.title.isEmpty()) m.title=item.optString("name");
            JSONObject rating=item.optJSONObject("rating");
            m.score=rating==null?"":rating.optString("score","");
            m.author=m.score.isEmpty()?"作品资料":"评分 "+m.score;
            JSONArray info=item.optJSONArray("infobox");
            if (info!=null) for (int k=0;k<info.length();k++) {
                JSONObject field=info.optJSONObject(k);
                if (field!=null && "作者".equals(field.optString("key"))) m.aliases.add(field.optString("value"));
            }
            JSONObject images=item.optJSONObject("images");
            if (images!=null) {
                String url=images.optString("medium");
                if (url.startsWith("https://lain.bgm.tv/")) m.coverUrl=url;
            }
            m.description=item.isNull("summary")?"":item.optString("summary");
            result.add(m);
        }
        return result;
    }
}
