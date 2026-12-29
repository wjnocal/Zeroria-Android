package com.wjnocal.novelreader.online;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import okio.ByteString;
import org.json.*;

public final class KomgaSource implements ComicSource {
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder().followRedirects(false)
            .callTimeout(22, TimeUnit.SECONDS).build();
    private static final OkHttpClient COMPAT=CLIENT.newBuilder().protocols(Collections.singletonList(Protocol.HTTP_1_1))
            .callTimeout(12,TimeUnit.SECONDS).build();
    private volatile boolean compat;
    private final OkHttpClient client, compatClient;
    private final String base, user, secret;
    public final String id;

    public static String normalize(String raw) {
        HttpUrl u = HttpUrl.parse(raw.trim());
        if (u == null || !u.isHttps() || !u.username().isEmpty() || !u.password().isEmpty()
                || u.query() != null || u.fragment() != null) throw new IllegalArgumentException("请填写 HTTPS 服务器地址，不含账号和参数");
        return u.toString().replaceFirst("/+$", "");
    }

    // Package tests construct an isolated source without an Android application.
    KomgaSource(String url, String user, String secret) {
        this(url, user, secret, CLIENT, COMPAT);
    }

    public KomgaSource(Context context, String url, String user, String secret) {
        this(url, user, secret, ComicSources.libraryClient(context, CLIENT), ComicSources.libraryClient(context, COMPAT));
    }

    KomgaSource(String url, String user, String secret, OkHttpClient client, OkHttpClient compatClient) {
        this.base = normalize(url);
        this.client = client;
        this.compatClient = compatClient;
        this.user = user.trim();
        this.secret = secret;
        this.id = "komga-" + ByteString.encodeUtf8(base + "|" + this.user).sha256().hex().substring(0,24);
    }

    private Request.Builder request(String url) throws IOException {
        if (!url.startsWith(base + "/api/v1/") || !HttpUrl.get(url).toString().startsWith(base + "/api/v1/"))
            throw new IOException("服务器地址不匹配");
        Request.Builder req = new Request.Builder().url(url);
        if (secret.isEmpty()) throw new IOException("请重新设置 Komga 凭据");
        if (user.isEmpty()) req.header("X-API-Key", secret);
        else req.header("Authorization", Credentials.basic(user, secret, java.nio.charset.StandardCharsets.UTF_8));
        return req;
    }

    // Only retry read-only metadata. Never replay a progress write after an ambiguous timeout.
    private Response metadata(Request request) throws IOException {
        if (compat) return compatClient.newCall(request).execute();
        try {return client.newCall(request).execute();}
        catch(java.io.InterruptedIOException timeout) {
            if (Thread.currentThread().isInterrupted()) throw timeout;
            Response result=compatClient.newCall(request).execute();
            if (result.isSuccessful()) compat=true;
            return result;
        }
    }

    private JSONObject json(String path, JSONObject body) throws Exception {
        Request.Builder req = request(base + "/api/v1/" + path);
        if (body != null) req.post(RequestBody.create(body.toString(), MediaType.get("application/json")));
        try (Response r = metadata(req.build())) {
            if (!r.isSuccessful() || r.body() == null) throw new IOException("Komga HTTP " + r.code());
            return new JSONObject(r.body().string());
        }
    }

    private static String segment(String value) throws IOException {
        if (!value.matches("[A-Za-z0-9_-]+")) throw new IOException("无效的 Komga 编号");
        return value;
    }

    Manga parse(JSONObject item) throws Exception {
        Manga m = new Manga();
        m.source = id;
        m.id = segment(item.getString("id"));
        JSONObject meta = item.optJSONObject("metadata");
        if (meta == null) meta = new JSONObject();
        m.title = meta.optString("title", item.optString("name"));
        m.description = meta.optString("summary");
        m.author = item.optInt("booksCount") + " 册";
        m.webUrl = base + "/series/" + m.id;
        m.coverUrl = base + "/api/v1/series/" + m.id + "/thumbnail";
        return m;
    }

    public List<Manga> find(String keyword, int page, String feed) throws Exception {
        return findPage(keyword,page,feed,"").items;
    }

    @Override public SearchPage findPage(String keyword,int page,String feed,String cursor) throws Exception {
        int number = cursor == null || cursor.isEmpty() ? page : Integer.parseInt(cursor);
        if (number < 0 || number == Integer.MAX_VALUE) throw new IOException("无效的书库页码");
        JSONObject body = new JSONObject();
        if (!keyword.isEmpty()) body.put("fullTextSearch", keyword);
        return seriesPage(json("series/list?size=20&page=" + number, body),number);
    }

    SearchPage seriesPage(JSONObject result,int number) throws Exception {
        JSONArray items=result.getJSONArray("content");
        List<Manga> out=new ArrayList<>();
        for (int i=0;i<items.length();i++) out.add(parse(items.getJSONObject(i)));
        boolean more;
        if (result.has("last")) more=!result.getBoolean("last");
        else if (result.has("totalPages")) more=number+1<result.getInt("totalPages");
        else if (result.has("totalElements")) {
            more=(long)number*result.optInt("size",20)+out.size()<result.getLong("totalElements");
        } else more=out.size()>=result.optInt("size",20);
        return new SearchPage(out,more && !out.isEmpty()?Integer.toString(number+1):"");
    }

    public Manga detail(String id) throws Exception { return parse(json("series/" + segment(id), null)); }

    public List<Chapter> directory(String id) throws Exception {
        List<Chapter> chapters = new ArrayList<>();
        for (int page=0; ; page++) {
            JSONObject result = json("series/" + segment(id) + "/books?size=100&page=" + page + "&sort=metadata.numberSort,asc", null);
            JSONArray books = result.getJSONArray("content");
            for (int i=0; i<books.length(); i++) {
                JSONObject b = books.getJSONObject(i);
                Chapter c = new Chapter();
                c.id = segment(b.getString("id"));
                c.title = b.getJSONObject("metadata").optString("title", b.optString("name"));
                c.group = "Komga";
                c.volume = c.number = c.language = "";
                c.unavailable = b.optBoolean("deleted");
                chapters.add(c);
            }
            if (result.optBoolean("last") || books.length()==0 || page+1>=result.optInt("totalPages",1)) break;
        }
        return chapters;
    }

    public int serverPage(String book) throws Exception {
        JSONObject progress=json("books/"+segment(book),null).optJSONObject("readProgress");
        return progress==null?-1:progress.optInt("page",0)-1;
    }

    public void sendProgress(String book,int page) throws Exception {
        RequestBody data=RequestBody.create(new JSONObject().put("page",page+1).toString(),MediaType.get("application/json"));
        Request req=request(base+"/api/v1/books/"+segment(book)+"/read-progress").patch(data).build();
        try(Response r=client.newCall(req).execute()) {
            if (!r.isSuccessful()) throw new IOException("无法同步进度");
        }
    }

    public void requireDownload(String chapter) throws IOException {
        Request req=request(base+"/api/v1/books/"+segment(chapter)+"/file")
                .header("Range","bytes=0-0").build();
        try(Response result=client.newCall(req).execute()) {
            if (result.code()==403) throw new IOException("书库未授权下载");
            if (result.code()!=200 && result.code()!=206) throw new IOException("Komga HTTP "+result.code());
            String mime=result.header("Content-Type","");
            if (mime.toLowerCase(Locale.ROOT).contains("text/html")) throw new IOException("请重新登录书库");
        }
    }

    /** Page URLs contain only ordinal numbers. A changed book file must invalidate every old receipt. */
    static String fileVersion(JSONObject book) {
        String hash=book.isNull("fileHash")?"":book.optString("fileHash","");
        String changed=book.isNull("fileLastModified")?"":book.optString("fileLastModified","");
        return hash+"|"+changed+"|"+book.optLong("sizeBytes",-1)+"|"
                +(book.optJSONObject("media")==null?-1:book.optJSONObject("media").optInt("pagesCount",-1));
    }

    private String revision;
    String downloadRevision() { return revision; }

    void checkRevision(String chapter,String original) throws Exception {
        JSONObject book=json("books/"+segment(chapter),null);
        if (book.optBoolean("deleted") || !fileVersion(book).equals(original))
            throw new IOException("书库内容已更新");
    }

    public List<String> pages(String chapter) throws Exception {
        String path = "books/" + segment(chapter);
        JSONObject book=json(path, null);
        revision=fileVersion(book);
        int n = book.getJSONObject("media").getInt("pagesCount");
        if (n < 1 || n > 50000) throw new IOException("此书没有可读页面");
        List<String> urls = new ArrayList<>();
        for (int i=1;i<=n;i++) urls.add(base + "/api/v1/" + path + "/pages/" + i);
        return urls;
    }

    public File image(String url, File target) throws Exception {
        return ComicImages.fetch(compat?compatClient:client, request(url).build(), target);
    }
}
