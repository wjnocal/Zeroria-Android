package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.LocalNetworkAccess;
import com.wjnocal.novelreader.sync.LocalSecrets;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.*;

public final class ComicSources {
    public static final String DEX="mangadex", SERVER="komga", BGM="bangumi", PIX="pixiv";
    public static final String XKCD="xkcd", PEPPER="peppercarrot", NDL="ndl";
    private final ComicRuleStore rules;
    private static final List<String> SUPPORTED = Arrays.asList(DEX, PIX, SERVER, BGM);
    private final Context context;
    private final SharedPreferences prefs;

    public ComicSources(Context c) {
        context=c.getApplicationContext();
        prefs = c.getSharedPreferences("comic_sources", Context.MODE_PRIVATE);
        rules = ComicRuleStore.get(context);
    }

    public static boolean custom(String key) {
        return key != null && key.startsWith("user-");
    }

    public static boolean localOnly(String key) {
        return key != null && !key.isEmpty() && !DEX.equals(key) && !PIX.equals(key)
                && !XKCD.equals(key) && !ArchiveSource.ID.equals(key);
    }

    public static boolean requiresConsent(String key) {
        return custom(key) || (key!=null && key.startsWith("catalog-"));
    }

    public boolean aggregate(String key) {
        if (!enabled(key) || PIX.equals(key)) return false;
        return !requiresConsent(key) || aggregatePreference(key);
    }

    private boolean approved(ComicRuleStore.Entry row) {
        return row!=null && row.consent.equals(prefs.getString("aggregateConsent."+row.key,""));
    }

    public boolean aggregatePreference(String key) {
        return approved(rules.entry(key));
    }

    public void aggregate(String key, boolean allow) {
        aggregate(rules.entry(key),allow);
    }

    public void aggregate(ComicRuleStore.Entry displayed, boolean allow) {
        if (displayed==null || !requiresConsent(displayed.key)) return;
        prefs.edit().putString("aggregateConsent."+displayed.key,allow?displayed.consent:"").apply();
    }

    public boolean vpnAllowed(ComicRuleStore.Entry row) {
        return row!=null && row.file() && rules.entry(row.key)==row
                && row.consent.equals(prefs.getString("vpnConsent."+row.key,""));
    }

    public void allowVpn(ComicRuleStore.Entry row, boolean allow) {
        if (row==null || !row.file() || rules.entry(row.key)!=row) return;
        prefs.edit().putString("vpnConsent."+row.key,allow?row.consent:"").apply();
    }

    private RuleComicSource reader(ComicRuleStore.Entry row) {
        ComicVpn vpn=row.file()?new ComicVpn(context,()->vpnAllowed(row)):null;
        return new RuleComicSource(row.key,row.rule,null,vpn);
    }

    /** Authorize and use one immutable rule even if an update arrives while the request is queued. */
    public ComicSource.SearchPage searchAggregatePage(String key,String q,int page,String feed,String cursor)
            throws Exception {
        if (requiresConsent(key)) {
            ComicRuleStore.Entry selected=rules.entry(key);
            if (enabled(key) && approved(selected))
                return reader(selected).findPage(q,page,feed,cursor);
        } else if (aggregate(key)) return searchPage(key,q,page,feed,cursor);
        throw new IOException("此来源未参与聚合搜索");
    }

    public void forgetOptions(String key) {
        if (custom(key) && rules.current(key)==null) {
            prefs.edit().remove("aggregateConsent."+key).remove("vpnConsent."+key).remove("on."+key)
                    .putString("order",android.text.TextUtils.join(",",sources(false))).apply();
        }
    }

    // ComicImages.fetch returns cached files before OkHttp is called. Keep the guard here
    // so opening a saved book or reading cached pages never requires LAN access.
    static OkHttpClient libraryClient(Context context, OkHttpClient transport) {
        Context app = context.getApplicationContext();
        return transport.newBuilder().addInterceptor(chain -> {
            LocalNetworkAccess.requireAccess(app, chain.request().url(), "漫画源管理");
            return chain.proceed(chain.request());
        }).build();
    }

    public static String name(String key) {
        if (key==null || key.isEmpty()) return "全部来源";
        String ruleName=ComicRuleStore.installedName(key);
        if (ruleName!=null) return ruleName;
        if (key.startsWith("kavita-")) return "Kavita";
        if (ArchiveSource.ID.equals(key)) return "本地漫画";
        if (SERVER.equals(key) || key.startsWith(SERVER+"-")) return "Komga";
        switch(key) {
            case DEX: return "MangaDex";
            case BGM: return "Bangumi";
            case PIX: return "Pixiv";
            case XKCD:return "xkcd";
            case PEPPER:return "小辣椒与萝卜头";
            case NDL:return "日本国会图书馆";
            default: return custom(key) ? "未安装的自定义源" : "未识别的来源";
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

    // Keep the user's ordering across upgrades, ignoring sources no longer shipped.
    static List<String> sourceOrder(String saved) {
        return sourceOrder(saved, SUPPORTED);
    }

    static List<String> sourceOrder(String saved, Collection<String> known) {
        List<String> order = new ArrayList<>();
        for (String key : saved.split(",")) {
            if (known.contains(key) && !order.contains(key)) order.add(key);
        }
        for (String key : known) if (!order.contains(key)) order.add(key);
        return order;
    }

    public List<String> sources(boolean enabledOnly) {
        Set<String> known = new LinkedHashSet<>(SUPPORTED);
        known.addAll(rules.keys());
        List<String> result = sourceOrder(prefs.getString("order", ""), known);
        if (enabledOnly) result.removeIf(key -> !enabled(key));
        return result;
    }
    public static boolean readable(String key){
        return DEX.equals(key)||PIX.equals(key)||SERVER.equals(key)||ComicRuleStore.installedName(key)!=null;
    }
    public static boolean singlePost(String key){return PIX.equals(key)||XKCD.equals(key);}
    /** The shelf badge, tracking filter and background scan must use the same eligibility. */
    public boolean tracking(String source, long bookId) {
        if (source == null) return false;
        String key = source.startsWith(SERVER + "-") ? SERVER : source;
        return readable(key) && !singlePost(key) && enabled(key)
                && !prefs.getBoolean("mute." + bookId, false);
    }
    private boolean available(String key) {
        ComicRuleStore.Entry row=rules.entry(key);
        return SUPPORTED.contains(key) || (row!=null && !row.legacy());
    }
    public boolean enabled(String key) {
        return available(key) && prefs.getBoolean("on."+key, DEX.equals(key) || PIX.equals(key));
    }
    public void enable(String key, boolean on) {
        if (available(key)) prefs.edit().putBoolean("on."+key,on).apply();
    }
    public void order(List<String> order) {
        List<String> old=sources(false);
        if(order.size()!=old.size() || !order.containsAll(old)) throw new IllegalArgumentException();
        prefs.edit().putString("order",android.text.TextUtils.join(",",order)).apply();
    }

    public void promote(String key) {
        List<String> order = sources(false);
        if (!order.remove(key)) return;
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
        ComicRuleStore.Entry active = rules.entry(id);
        if (active != null) return reader(active);
        // Old shelves and WebDAV restores may predate the local rule catalog.
        if (ComicRule.legacyId(id)) return new RuleComicSource(id,ComicRule.builtin(id));
        if (SERVER.equals(id) || (id != null && id.startsWith(SERVER+"-"))) {
            Map<String,?> config = prefs.getAll();
            if (!(config.get("server") instanceof String)) throw new IOException("请先设置 Komga 服务器");
            KomgaSource source = new KomgaSource(context, (String) config.get("server"), (String) config.get("user"), LocalSecrets.decrypt((String) config.get("key")));
            if (SERVER.equals(id) || source.id.equals(id)) return source;
        }
        throw new IOException(id != null && id.startsWith(SERVER+"-")
                ? "请在漫画源管理中连接原服务器" : "此漫画源未安装，收藏和阅读进度已保留");
    }

    private static final OkHttpClient BGM_HTTP = new OkHttpClient.Builder()
            .callTimeout(15,TimeUnit.SECONDS)
            .connectTimeout(6,TimeUnit.SECONDS).readTimeout(10,TimeUnit.SECONDS)
            .build();

    public List<ComicSource.Manga> search(String key,String q,int page,String feed) throws Exception {
        return searchPage(key,q,page,feed,"").items;
    }

    public ComicSource.SearchPage searchPage(String key, String q, int page, String feed, String cursor)
            throws Exception {
        if (!available(key)) throw new IOException("此来源已停用或未安装");
        if (!BGM.equals(key)) return reader(key).findPage(q,page,feed,cursor);
        JSONObject filter = new JSONObject().put("type",new JSONArray().put(1)).put("nsfw",false)
                .put("tag",new JSONArray().put("漫画"));
        JSONObject body = new JSONObject().put("keyword",q).put("filter",filter);
        int offset=bangumiOffset(page,cursor);
        Request req = new Request.Builder().url("https://api.bgm.tv/v0/search/subjects?limit=20&offset="+offset)
                .header("User-Agent","wjnocal/Zeroria-Android/"+com.wjnocal.novelreader.BuildConfig.VERSION_NAME+" (https://github.com/wjnocal/Zeroria-Android)")
                .post(RequestBody.create(body.toString(),MediaType.get("application/json"))).build();
        try (Response response = BGM_HTTP.newCall(req).execute()) {
            if (!response.isSuccessful() || response.body()==null) throw new IOException("HTTP "+response.code());
            return bangumiPage(new JSONObject(response.body().string()),offset);
        }
    }

    static int bangumiOffset(int page,String cursor) throws IOException {
        if (cursor==null || cursor.isEmpty()) {
            // Direct page-number callers have no previous response. Search always
            // supplies the server-derived offset after the initial request.
            if (page<0 || page>Integer.MAX_VALUE/20) throw new IOException("Bangumi 页码无效");
            return page*20;
        }
        try {
            int offset=Integer.parseInt(cursor);
            if (offset<0) throw new IOException("Bangumi 分页游标无效");
            return offset;
        } catch (NumberFormatException e) {
            throw new IOException("Bangumi 分页游标无效");
        }
    }

    static ComicSource.SearchPage bangumiPage(JSONObject result,int requestedOffset) throws Exception {
        JSONArray data=result.getJSONArray("data");
        long offset=result.has("offset")?result.getLong("offset"):requestedOffset;
        long total=result.has("total")?result.getLong("total"):-1;
        int limit=result.optInt("limit",0);
        if (offset<0 || offset!=requestedOffset || (data.length()==0 && offset<total))
            throw new IOException("Bangumi 分页游标无效");
        // Count raw records. Filtering non-book and sensitive entries is local.
        long next=offset+data.length();
        boolean more=total>=0 ? next<total : limit>0 && data.length()>=limit;
        if (more && next>Integer.MAX_VALUE) throw new IOException("Bangumi 分页游标无效");
        return new ComicSource.SearchPage(subjects(data),more ? Long.toString(next) : "");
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
