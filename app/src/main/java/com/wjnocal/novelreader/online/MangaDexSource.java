package com.wjnocal.novelreader.online;

import android.os.SystemClock;

import com.wjnocal.novelreader.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Small, API-only MangaDex adapter used by the first comic source. */
public final class MangaDexSource implements ComicSource {
    public static final String ID = "mangadex";
    public static final String API = "https://api.mangadex.org";
    public static final String WEB = "https://mangadex.org";
    private static final String USER_AGENT = "Zeroria-Android/" + BuildConfig.VERSION_NAME + " (https://github.com/wjnocal/Zeroria-Android)";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build();
    private static long lastRequestAt;

    public static final class PageSet {
        public String baseUrl;
        public String hash;
        public final List<String> small = new ArrayList<>();
        public final List<String> files = new ArrayList<>();
        public List<String> urls() {
            List<String> result = new ArrayList<>();
            for (String file : files) result.add(baseUrl + "/data/" + hash + "/" + file);
            return result;
        }
    }

    public MangaDexSource() { }

    public Manga detail(String id) throws Exception { return getManga(id); }
    public List<Chapter> directory(String id) throws Exception { return getChapters(id); }
    public List<String> pages(String chapter) throws Exception { return getPageSet(chapter).urls(); }
    public File image(String url, File target) throws Exception { return downloadToCache(url, target); }

    public List<Manga> find(String keyword, int page, String feed) throws Exception {
        return find(keyword,page,feed,new DiscoveryFilter());
    }
    public List<Manga> find(String keyword,int page,String feed,DiscoveryFilter options) throws Exception {
        return findPage(keyword,page,feed,"",options).items;
    }

    @Override public SearchPage findPage(String keyword,int page,String feed,String cursor) throws Exception {
        return findPage(keyword,page,feed,cursor,new DiscoveryFilter());
    }

    public SearchPage findPage(String keyword,int page,String feed,String cursor,DiscoveryFilter options) throws Exception {
        String order = "更新".equals(feed) ? "latestUploadedChapter" :
                "排行".equals(feed) ? "followedCount" : "rating";
        if (options.choice[4]>0) order=new String[]{"","followedCount","latestUploadedChapter","rating"}[options.choice[4]];
        String filter="title="+encode(feed.isEmpty()?keyword:"");
        if (!feed.isEmpty() || options.choice[4]>0) filter="order["+order+"]=desc"+(feed.isEmpty()?"&"+filter:"");
        int offset=cursor==null||cursor.isEmpty()?page*20:Integer.parseInt(cursor);
        return list(filter,offset,options.parameters());
    }

    public static List<Manga> search(String query, String language, int offset) throws Exception {
        String url = API + "/manga?title=" + encode(query) + "&limit=20&offset=" + Math.max(0, offset)
                + "&contentRating[]=safe&includes[]=cover_art&includes[]=author&includes[]=artist"
                + "&availableTranslatedLanguage[]=" + encode(language);
        JSONObject root = getJson(url);
        JSONArray data = root.optJSONArray("data");
        List<Manga> result = new ArrayList<>();
        if (data == null) return result;
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            Manga manga = parseManga(item);
            if (manga != null) result.add(manga);
        }
        return result;
    }

    public static List<Manga> search(String query, int offset) throws Exception {
        return list("title=" + encode(query), offset,new DiscoveryFilter().parameters()).items;
    }

    private static SearchPage list(String filter, int offset,String parameters) throws Exception {
        offset=Math.max(0,offset);
        String url = API + "/manga?" + filter + "&limit=20&offset=" + offset
                + "&contentRating[]=safe&includes[]=cover_art&includes[]=author&includes[]=artist"
                + parameters;
        return parseSearchPage(getJson(url), offset);
    }

    static SearchPage parseSearchPage(JSONObject root,int requestedOffset) throws Exception {
        JSONArray data = root.getJSONArray("data");
        int offset = root.optInt("offset",requestedOffset);
        int total = root.optInt("total",-1);
        int limit = root.optInt("limit",0);
        if (offset != requestedOffset || offset < 0 || (data.length()==0 && offset<total))
            throw new java.io.IOException("分页游标无效");
        List<Manga> result = new ArrayList<>();
        for (int i=0; i<data.length(); i++) {
            Manga manga = parseManga(data.optJSONObject(i));
            if (manga != null) result.add(manga);
        }
        // Advance by the server's raw rows, regardless of discarded records or local filtering.
        int next = offset + data.length();
        boolean more = next<10000 && (total>=0 ? next<total : limit>0 && data.length()>=limit);
        return new SearchPage(result,more ? String.valueOf(next) : "");
    }

    public static Manga getManga(String id) throws Exception {
        JSONObject item = getJson(API + "/manga/" + encode(id) + "?includes[]=cover_art&includes[]=author&includes[]=artist").optJSONObject("data");
        Manga manga = parseManga(item);
        if (manga == null) throw new java.io.IOException("作品信息为空");
        return manga;
    }

    public static List<Chapter> getChapters(String id, String language) throws Exception {
        List<Chapter> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int offset = 0; offset < 10000; offset += 100) {
            String url = API + "/manga/" + encode(id) + "/feed?limit=100&offset=" + offset
                    + "&order[volume]=asc&order[chapter]=asc&translatedLanguage[]=" + encode(language)
                    + "&includes[]=scanlation_group&includeFutureUpdates=false";
            JSONObject root = getJson(url);
            JSONArray data = root.optJSONArray("data");
            if (data == null || (data.length()==0 && offset<root.optInt("total",0)))
                throw new java.io.IOException("目录不完整，请重试");
            if (data.length() == 0) break;
            for (int i = 0; i < data.length(); i++) {
                Chapter chapter = parseChapter(data.optJSONObject(i), language);
                if (chapter != null && seen.add(chapter.id)) result.add(chapter);
            }
            int total = root.optInt("total", offset + data.length());
            if (offset + data.length() >= total) break;
            if (data.length()<100 || offset>=9900) throw new java.io.IOException("目录未完整返回");
        }
        Collections.sort(result, new Comparator<Chapter>() {
            @Override public int compare(Chapter a, Chapter b) {
                int volume = compareNumber(a.volume, b.volume);
                if (volume != 0) return volume;
                int number = compareNumber(a.number, b.number);
                if (number != 0) return number;
                return Long.compare(a.publishedAt, b.publishedAt);
            }
        });
        return result;
    }

    public static List<Chapter> getChapters(String id) throws Exception {
        List<Chapter> result = getChapters(id, "zh");
        Set<String> seen = new HashSet<>();
        for (Chapter chapter : result) seen.add(chapter.id);
        for (Chapter chapter : getChapters(id, "zh-hk")) if (seen.add(chapter.id)) result.add(chapter);
        Collections.sort(result, new Comparator<Chapter>() {
            @Override public int compare(Chapter a, Chapter b) {
                int language = a.language.compareToIgnoreCase(b.language);
                if (language != 0) return language;
                int volume = compareNumber(a.volume, b.volume);
                if (volume != 0) return volume;
                int number = compareNumber(a.number, b.number);
                if (number != 0) return number;
                return Long.compare(a.publishedAt, b.publishedAt);
            }
        });
        return result;
    }

    public static PageSet getPageSet(String chapterId) throws Exception {
        JSONObject root = getJson(API + "/at-home/server/" + encode(chapterId));
        JSONObject chapter = root.optJSONObject("chapter");
        if (chapter == null) throw new java.io.IOException("MangaDex 返回的章节图片信息为空");
        PageSet set = new PageSet();
        set.baseUrl = root.optString("baseUrl", "").trim();
        set.hash = chapter.optString("hash", "").trim();
        JSONArray reduced=chapter.optJSONArray("dataSaver");
        if (reduced!=null) for(int i=0;i<reduced.length();i++) set.small.add(reduced.getString(i));
        JSONArray files = chapter.optJSONArray("data");
        if (files != null) for (int i = 0; i < files.length(); i++) set.files.add(files.optString(i, ""));
        if (set.baseUrl.isEmpty() || set.hash.isEmpty() || set.files.isEmpty()) {
            throw new java.io.IOException("MangaDex 章节没有可用图片");
        }
        return set;
    }

    static List<String> saver(String chapter) throws Exception {
        PageSet data=getPageSet(chapter);
        if (data.small.size()!=data.files.size()) return data.urls();
        List<String> urls=new ArrayList<>();
        for (String file:data.small) urls.add(data.baseUrl+"/data-saver/"+data.hash+"/"+file);
        return urls;
    }

    public static File downloadToCache(String url, File target) throws Exception {
        Request request = new Request.Builder().url(url).header("User-Agent", USER_AGENT).build();
        return ComicImages.fetch(HTTP, request, target);
    }

    public static String coverUrl(String mangaId, String fileName) {
        return fileName == null || fileName.trim().isEmpty() ? "" : "https://uploads.mangadex.org/covers/" + mangaId + "/" + fileName;
    }

    static Manga parseManga(JSONObject item) {
        if (item == null) return null;
        Manga manga = new Manga();
        manga.id = item.optString("id", "").trim();
        if (manga.id.isEmpty()) return null;
        JSONObject attributes = item.optJSONObject("attributes");
        if (attributes == null) return null;
        manga.title = localizedText(attributes.optJSONObject("title"), attributes.optJSONArray("altTitles"), "未命名漫画");
        manga.description = localizedText(attributes.optJSONObject("description"), null, "")
                .replaceAll("\\s+", " ");
        JSONObject names=attributes.optJSONObject("title");
        manga.original=localizedText(names,null,manga.title);
        manga.aliases.add(manga.original);
        manga.aliases.add(manga.title);
        manga.year=optionalText(attributes,"year");
        manga.region=optionalText(attributes,"originalLanguage");
        manga.status=optionalText(attributes,"status");
        JSONArray aliases=attributes.optJSONArray("altTitles");
        for (int i=-1;i<(aliases==null?0:aliases.length());i++) {
            JSONObject label=i<0?names:aliases.optJSONObject(i);
            if (label==null) continue;
            java.util.Iterator<String> keys=label.keys();
            while (keys.hasNext()) {
                String key=keys.next(), value=optionalText(label,key);
                if (value.isEmpty()) continue;
                if (languageRank(key)<2) manga.chineseTitle=true;
                if (key.equals(manga.region) && manga.nativeName.isEmpty()) manga.nativeName=value;
                if (key.equals("en") || key.equals(manga.region) || languageRank(key)<2) manga.aliases.add(value);
            }
        }
        JSONObject summaries=attributes.optJSONObject("description");
        if (summaries!=null) {
            java.util.Iterator<String> keys=summaries.keys();
            while (keys.hasNext()) {
                String k=keys.next();
                if (languageRank(k)<2 && !optionalText(summaries,k).isEmpty()) manga.chineseSummary=true;
            }
        }
        JSONArray tags=attributes.optJSONArray("tags");
        if (tags!=null) for (int i=0;i<tags.length();i++) {
            JSONObject t=tags.optJSONObject(i);
            JSONObject a=t==null?null:t.optJSONObject("attributes");
            if (a!=null && a.optJSONObject("name")!=null) manga.tags.add(a.optJSONObject("name").optString("en"));
        }
        manga.author = "未知作者";
        JSONArray available = attributes.optJSONArray("availableTranslatedLanguages");
        if (available != null) for (int i = 0; i < available.length(); i++) manga.languages.add(available.optString(i, ""));
        JSONArray relationships = item.optJSONArray("relationships");
        if (relationships != null) for (int i = 0; i < relationships.length(); i++) {
            JSONObject relation = relationships.optJSONObject(i);
            if (relation == null) continue;
            if ("author".equals(relation.optString("type")) || "artist".equals(relation.optString("type"))) {
                JSONObject relAttr = relation.optJSONObject("attributes");
                if (relAttr != null && !relAttr.optString("name", "").trim().isEmpty()) manga.author = relAttr.optString("name").trim();
            }
            if ("cover_art".equals(relation.optString("type"))) {
                JSONObject relAttr = relation.optJSONObject("attributes");
                if (relAttr != null) manga.coverUrl = coverUrl(manga.id, relAttr.optString("fileName", ""));
            }
        }
        manga.webUrl = WEB + "/title/" + manga.id;
        return manga;
    }

    private static String optionalText(JSONObject object, String key) {
        return object.isNull(key) ? "" : object.optString(key, "").trim();
    }

    static Chapter parseChapter(JSONObject item, String language) {
        if (item == null) return null;
        Chapter chapter = new Chapter();
        chapter.id = item.optString("id", "").trim();
        if (chapter.id.isEmpty()) return null;
        JSONObject a = item.optJSONObject("attributes");
        if (a == null) return null;
        chapter.title = optionalText(a, "title");
        chapter.volume = optionalText(a, "volume");
        chapter.number = optionalText(a, "chapter");
        chapter.language = a.optString("translatedLanguage", language).trim();
        chapter.publishedAt = parseDate(a.optString("publishedAt", ""));
        chapter.unavailable = a.optBoolean("isUnavailable", false)
                || !optionalText(a, "externalUrl").isEmpty() || a.optInt("pages", 1) <= 0;
        JSONArray relationships = item.optJSONArray("relationships");
        if (relationships != null) for (int i = 0; i < relationships.length(); i++) {
            JSONObject relation = relationships.optJSONObject(i);
            if (relation != null && "scanlation_group".equals(relation.optString("type"))) {
                JSONObject relAttr = relation.optJSONObject("attributes");
                if (relAttr != null) chapter.group = optionalText(relAttr, "name");
            }
        }
        if (chapter.title.isEmpty() && !chapter.number.isEmpty()) chapter.title = "第 " + chapter.number + " 话";
        return chapter;
    }

    private static JSONObject getJson(String url) throws Exception {
        waitForRateLimit();
        for (int attempt = 0; attempt < 3; attempt++) {
            Request request = new Request.Builder().url(url).header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT).build();
            try (Response response = HTTP.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) return new JSONObject(response.body().string());
                int code = response.code();
                if (attempt < 2 && (code == 429 || code >= 500)) {
                    String retry = response.header("Retry-After");
                    long delay = 500L * (attempt + 1);
                    try {
                        if (retry != null) {
                            long seconds=Long.parseLong(retry);
                            if(seconds>5) throw new java.io.IOException("MangaDex API HTTP " + code);
                            delay=Math.max(0,seconds)*1000L;
                        }
                    } catch (NumberFormatException ignored) { }
                    Thread.sleep(delay);
                    continue;
                }
                throw new java.io.IOException("MangaDex API HTTP " + code);
            }
        }
        throw new java.io.IOException("MangaDex API 暂时不可用");
    }

    private static synchronized void waitForRateLimit() throws InterruptedException {
        long wait = 250L - (SystemClock.elapsedRealtime() - lastRequestAt);
        if (wait > 0) Thread.sleep(wait);
        lastRequestAt = SystemClock.elapsedRealtime();
    }

    private static String encode(String value) throws Exception {
        return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
    }

    // MangaDex often stores Chinese names only in altTitles. Keep the main title on a tie.
    private static String localizedText(JSONObject primary, JSONArray aliases, String fallback) {
        int best = Integer.MAX_VALUE;
        String result = fallback;
        int count = aliases == null ? 0 : aliases.length();
        for (int i = -1; i < count; i++) {
            JSONObject texts = i < 0 ? primary : aliases.optJSONObject(i);
            if (texts == null) continue;
            java.util.Iterator<String> keys = texts.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                String text = optionalText(texts, key);
                if (text.isEmpty()) continue;
                int rank = languageRank(key);
                // A foreign alias should never displace a usable original title.
                if (i >= 0 && rank >= 2) rank += 4;
                if (rank < best) {
                    if (rank == 0) return text;
                    best = rank;
                    result = text;
                }
            }
        }
        return result;
    }

    private static int languageRank(String key) {
        switch (key.toLowerCase(Locale.ROOT).replace('_', '-')) {
            case "zh": case "zh-hans": case "zh-cn": case "zh-sg": return 0;
            case "zh-hant": case "zh-hk": case "zh-tw": case "zh-mo": return 1;
            case "en": return 2;
            case "ja-ro": return 3;
            case "ja": return 4;
            default: return 5;
        }
    }

    private static long parseDate(String value) {
        try {
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return format.parse(value).getTime();
        } catch (Exception ignored) { return 0L; }
    }

    private static int compareNumber(String left, String right) {
        try { return Double.compare(Double.parseDouble(left), Double.parseDouble(right)); }
        catch (Exception ignored) { return left.compareToIgnoreCase(right); }
    }
}
