package com.wjnocal.novelreader.online;

import android.os.SystemClock;

import com.wjnocal.novelreader.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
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
public final class MangaDexSource {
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

    public static final class Manga {
        public String id;
        public String title;
        public String author;
        public String description;
        public String coverUrl;
        public String webUrl;
        public final Set<String> languages = new HashSet<>();
    }

    public static final class Chapter {
        public String id;
        public String title;
        public String volume;
        public String number;
        public String language;
        public String group = "";
        public long publishedAt;
        public boolean unavailable;
    }

    public static final class PageSet {
        public String baseUrl;
        public String hash;
        public final List<String> files = new ArrayList<>();
        public List<String> urls() {
            List<String> result = new ArrayList<>();
            for (String file : files) result.add(baseUrl + "/data/" + hash + "/" + file);
            return result;
        }
    }

    private MangaDexSource() { }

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
        String url = API + "/manga?title=" + encode(query) + "&limit=20&offset=" + Math.max(0, offset)
                + "&contentRating[]=safe&includes[]=cover_art&includes[]=author&includes[]=artist"
                + "&availableTranslatedLanguage[]=zh&availableTranslatedLanguage[]=zh-hk";
        JSONObject root = getJson(url);
        JSONArray data = root.optJSONArray("data");
        List<Manga> result = new ArrayList<>();
        if (data == null) return result;
        for (int i = 0; i < data.length(); i++) {
            Manga manga = parseManga(data.optJSONObject(i));
            if (manga != null) result.add(manga);
        }
        return result;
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
            if (data == null || data.length() == 0) break;
            for (int i = 0; i < data.length(); i++) {
                Chapter chapter = parseChapter(data.optJSONObject(i), language);
                if (chapter != null && seen.add(chapter.id)) result.add(chapter);
            }
            int total = root.optInt("total", offset + data.length());
            if (offset + data.length() >= total) break;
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
        JSONArray files = chapter.optJSONArray("data");
        if (files != null) for (int i = 0; i < files.length(); i++) set.files.add(files.optString(i, ""));
        if (set.baseUrl.isEmpty() || set.hash.isEmpty() || set.files.isEmpty()) {
            throw new java.io.IOException("MangaDex 章节没有可用图片");
        }
        return set;
    }

    public static File downloadToCache(String url, File target) throws Exception {
        if (target.isFile() && target.length() > 0) return target;
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new java.io.IOException("无法建立漫画缓存目录");
        Request request = new Request.Builder().url(url).header("User-Agent", USER_AGENT).build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new java.io.IOException("图片请求失败 HTTP " + response.code());
            File part = new File(target.getPath() + ".part");
            try (InputStream input = response.body().byteStream(); FileOutputStream output = new FileOutputStream(part)) {
                byte[] buffer = new byte[32 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            if (!part.renameTo(target)) throw new java.io.IOException("无法保存漫画图片");
            return target;
        }
    }

    public static String coverUrl(String mangaId, String fileName) {
        return fileName == null || fileName.trim().isEmpty() ? "" : "https://uploads.mangadex.org/covers/" + mangaId + "/" + fileName;
    }

    private static Manga parseManga(JSONObject item) {
        if (item == null) return null;
        Manga manga = new Manga();
        manga.id = item.optString("id", "").trim();
        if (manga.id.isEmpty()) return null;
        JSONObject attributes = item.optJSONObject("attributes");
        if (attributes == null) return null;
        manga.title = title(attributes.optJSONObject("title"));
        manga.description = description(attributes.optJSONObject("description"));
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
        chapter.unavailable = a.optBoolean("isUnavailable", false);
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
                if (code == 429 || code >= 500) {
                    String retry = response.header("Retry-After");
                    long delay = 500L * (attempt + 1);
                    try {
                        if (retry != null) delay = Math.min(5000L, Long.parseLong(retry) * 1000L);
                    } catch (NumberFormatException ignored) { }
                    SystemClock.sleep(delay);
                    continue;
                }
                throw new java.io.IOException("MangaDex API HTTP " + code);
            }
        }
        throw new java.io.IOException("MangaDex API 暂时不可用");
    }

    private static synchronized void waitForRateLimit() {
        long wait = 250L - (SystemClock.elapsedRealtime() - lastRequestAt);
        if (wait > 0) SystemClock.sleep(wait);
        lastRequestAt = SystemClock.elapsedRealtime();
    }

    private static String encode(String value) throws Exception {
        return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
    }

    private static String title(JSONObject object) {
        if (object == null) return "未命名漫画";
        String[] keys = {"zh-hans", "zh", "zh-hk", "en", "ja-ro", "ja"};
        for (String key : keys) if (!object.optString(key, "").trim().isEmpty()) return object.optString(key).trim();
        java.util.Iterator<String> keysIt = object.keys();
        return keysIt.hasNext() ? object.optString(keysIt.next(), "未命名漫画") : "未命名漫画";
    }

    private static String description(JSONObject object) {
        if (object == null) return "";
        String value = object.optString("zh-hans", object.optString("zh", object.optString("en", "")));
        return value.replaceAll("\\s+", " ").trim();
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
