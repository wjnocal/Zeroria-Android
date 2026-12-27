package com.wjnocal.novelreader.online;

import android.content.*;
import com.wjnocal.novelreader.sync.LocalSecrets;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import okhttp3.*;
import okio.ByteString;

/** Kavita OPDS-PS. Catalog URLs can include the user's auth key and never go into Room. */
public final class KavitaSource implements ComicSource {
    private static final OkHttpClient CLIENT=new OkHttpClient.Builder().followRedirects(false)
            .callTimeout(18,TimeUnit.SECONDS).build();
    private final OkHttpClient client;
    private final HttpUrl root;
    private final SharedPreferences p;
    public final String id;

    public KavitaSource(Context context,String endpoint) throws IOException {
        root=HttpUrl.parse(endpoint);
        if(root==null || !root.isHttps() || !root.username().isEmpty() || !root.password().isEmpty()
                || root.fragment()!=null) throw new IOException("请检查 HTTPS OPDS 地址");
        id="kavita-"+digest(root.toString());
        client=ComicSources.libraryClient(context,CLIENT);
        p=ChapterCatalog.prefs(context);
    }
    public String serverHost() { return root.host(); }
    private static String digest(String url){return ByteString.encodeUtf8(url).sha256().hex();}
    public static KavitaSource current(Context c) throws IOException {
        return new KavitaSource(c,LocalSecrets.decrypt(ChapterCatalog.prefs(c).getString("opds","")));
    }
    public void save(){p.edit().putString("opds",LocalSecrets.encrypt(root.toString())).apply();}
    public static void forget(Context c) {
        SharedPreferences prefs=ChapterCatalog.prefs(c);
        SharedPreferences.Editor edit=prefs.edit().remove("opds");
        for(String key:prefs.getAll().keySet()) if(key.startsWith("opds."))edit.remove(key);
        edit.apply();
    }
    static HttpUrl sameHost(HttpUrl origin,HttpUrl base,String link) throws IOException {
        HttpUrl url=base.resolve(link);
        if(url==null || !url.isHttps() || !url.host().equals(origin.host()) || url.port()!=origin.port()
                || !url.username().isEmpty() || !url.password().isEmpty()) throw new IOException("无效书库地址");
        return url;
    }
    public static final class Entry {
        public final String title;
        private final String location;
        public final int count;
        Entry(String title,String location,int count){this.title=title;this.location=location;this.count=count;}
    }
    static List<Entry> parse(HttpUrl origin,HttpUrl base,String xml) throws Exception {
        Element feed=Jsoup.parse(xml,"",Parser.xmlParser()).selectFirst("feed");
        if (feed==null) throw new IOException("不是 OPDS 目录");
        List<Entry> entries=new ArrayList<>();
        for(Element item:feed.children()) {
            boolean next=item.tagName().equals("link") && item.attr("rel").equals("next");
            if (!next && !item.tagName().equals("entry")) continue;
            String title=next?"下一页":item.select("title").text();
            Entry target=null;
            for (Element link:item.select("link[href]")) {
                String href=link.attr("href").replaceAll("(?i)%7B","{").replaceAll("(?i)%7D","}");
                if (href.isEmpty()) continue;
                boolean stream=link.attr("rel").endsWith("/stream") && href.contains("{pageNumber}");
                if (!stream && !next && !link.attr("type").contains("atom+xml")) continue;
                try {
                    String fixed=href.replace("{pageNumber}","PAGEINDEX").replace("{maxWidth}","1920");
                    HttpUrl url=sameHost(origin,base,fixed);
                    if (stream) {
                        int count=Integer.parseInt(link.hasAttr("pse:count")?link.attr("pse:count"):link.attr("count"));
                        if (count>0 && count<=50000) {
                            target=new Entry(title,url.toString(),count);
                            break;
                        }
                    } else target=new Entry(title,url.toString(),0);
                } catch (IOException | NumberFormatException ignored) { /* skip unsupported entries */ }
            }
            if (target!=null) entries.add(target);
        }
        return entries;
    }
    public List<Entry> list(Entry parent) throws Exception {
        HttpUrl url=parent==null?root:sameHost(root,root,parent.location);
        try(Response response=client.newCall(new Request.Builder().url(url).build()).execute()) {
            if(!response.isSuccessful() || response.body()==null) throw new IOException("目录请求失败");
            byte[] bytes=response.peekBody(4194305L).bytes();
            if(bytes.length>4194304) throw new IOException("目录过大");
            return parse(root,url,new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
        }
    }
    public String remember(Entry entry) throws Exception {
        String key=digest(entry.location);
        JSONObject obj=new JSONObject().put("title",entry.title).put("location",entry.location).put("count",entry.count);
        p.edit().putString("opds."+id+"."+key,LocalSecrets.encrypt(obj.toString())).apply();
        return key;
    }
    private JSONObject item(String key) throws Exception {
        return new JSONObject(LocalSecrets.decrypt(p.getString("opds."+id+"."+key,"")));
    }
    public List<Manga> find(String q,int page,String feed) {return Collections.emptyList();}
    public Manga detail(String key) throws Exception {
        JSONObject data=item(key);
        Manga m=new Manga();m.source=id;m.id=key;m.title=data.getString("title");
        m.author="Kavita · "+data.getInt("count")+" 页";m.description="";m.coverUrl="";return m;
    }
    public List<Chapter> directory(String key) throws Exception {
        Chapter ch=new Chapter();ch.id=key;ch.title=detail(key).title;ch.volume=ch.number=ch.language="";ch.group="Kavita";
        return Collections.singletonList(ch);
    }
    public List<String> pages(String key) throws Exception {
        JSONObject data=item(key);
        List<String> urls=new ArrayList<>();
        for (int i=0;i<data.getInt("count");i++)
            urls.add(sameHost(root,root,data.getString("location").replace("PAGEINDEX",String.valueOf(i))).toString());
        return urls;
    }
    public File image(String url,File target) throws Exception {
        return ComicImages.fetch(client,new Request.Builder().url(sameHost(root,root,url)).build(),target);
    }
}
