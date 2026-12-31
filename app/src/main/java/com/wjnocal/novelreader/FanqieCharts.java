package com.wjnocal.novelreader;

import org.json.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

/** Public page data only. Book IDs are decimal strings, not JavaScript numbers. */
final class FanqieCharts {
    static final String SITE = "https://fanqienovel.com";
    static final String HOME = "/";
    static final String[] DEFAULTS = {"1140", "749"};
    static final String[] DEFAULT_NAMES = {"东方仙侠", "青春甜宠"};
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .callTimeout(12, TimeUnit.SECONDS).followRedirects(false).build();

    static String path(int channel, boolean fresh, String category) {
        if ((channel != 0 && channel != 1) || !category.matches("[0-9]{1,9}"))
            throw new IllegalArgumentException("无效分类");
        return "/rank/" + (channel == 0 ? "1" : "0") + (fresh ? "_1_" : "_2_") + category;
    }

    static String get(String path) throws IOException {
        if (!path.equals(HOME) && !path.matches("/(page/[0-9]{10,22}|rank/[01]_[12]_[0-9]{1,9})"))
            throw new IOException("无效作品地址");
        Request request = new Request.Builder().url(SITE + path).header("User-Agent", "Zeroria/" + BuildConfig.VERSION_NAME).build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (response.code() != 200 || response.body() == null) throw new IOException("官网暂不可用");
            // Detail metadata precedes the full directory, which can be several MB.
            return response.peekBody(path.startsWith("/page/") ? 65536 : 1500000).string();
        }
    }

    static JSONObject state(String html, String section) throws JSONException {
        String marker = "window.__INITIAL_STATE__=";
        int idx = html.indexOf(marker);
        if (idx < 0) throw new JSONException("页面没有榜单数据");
        Object value = new JSONTokener(html.substring(idx + marker.length())).nextValue();
        if (!(value instanceof JSONObject)) throw new JSONException("榜单结构已变化");
        return ((JSONObject)value).getJSONObject(section);
    }

    static String clean(String s) {
        return s == null || s.equals("null") || s.matches("(?s).*[\\uE000-\\uF8FF\\uFFFD].*") ? "" : s.trim();
    }

    static String imageUrl(String url) {
        HttpUrl u = HttpUrl.parse(url);
        if (u == null || !u.isHttps() || u.port() != 443 || !u.username().isEmpty() || !u.password().isEmpty()) return "";
        String h = u.host();
        return h.endsWith(".byteimg.com") || h.endsWith(".fqnovelpic.com")
                || h.endsWith(".fanqiesdkpic.com") ? u.toString() : "";
    }

    static JSONObject metadata(String html) throws JSONException {
        Document doc = Jsoup.parse(html);
        String title = clean(doc.select("h1").first() == null ? "" : doc.select("h1").first().text());
        if (title.isEmpty()) throw new JSONException("书名无法读取");
        String author = clean(doc.select(".author-name-text, .info-author").text().replaceAll("\\s*/\\s*著$", ""));
        String intro = clean(doc.select(".page-abstract-content").text());
        return new JSONObject().put("title", title).put("author", author).put("intro", intro);
    }

    static String amount(long value, String unit) {
        if (value <= 0) return "";
        return (value >= 10000 ? String.format(Locale.CHINA,"%.1f万",value/10000d) : Long.toString(value)) + unit;
    }

    private static String rankCategory(JSONObject entry) {
        // The public state sometimes serializes a missing position as the literal
        // "undefined". Only a missing position may use the site's legacy field.
        String primary = entry.optString("pos_category_id", "").trim();
        if (primary.isEmpty() || "undefined".equals(primary) || "null".equals(primary))
            return entry.optString("curent_category_id", "").trim();
        return primary;
    }

    static JSONArray parseBooks(JSONObject section, int channel, String category) throws JSONException {
        boolean home = category.isEmpty();
        JSONArray items = section.getJSONArray(home ? (channel == 0 ? "boyList" : "girlList") : "book_list");
        JSONArray books = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int i=0; i<items.length(); i++) {
            JSONObject entry = items.getJSONObject(i);
            String id = entry.getString("bookId");
            if (!id.matches("[0-9]{10,22}") || !seen.add(id)) throw new JSONException("异常作品编号");
            if (!home && (!category.equals(rankCategory(entry))
                    || entry.optInt("currentPos") != i+1)) throw new JSONException("榜单与当前分类不一致");
            JSONObject b = new JSONObject().put("source","fanqie").put("id",id)
                    .put("title",clean(entry.optString("bookName"))).put("author",clean(entry.optString("author")))
                    .put("intro",clean(entry.optString("abstract"))).put("cover",imageUrl(entry.optString("thumbUri")))
                    .put("words",amount(entry.optLong("wordNumber"),"字"))
                    .put("votes",amount(entry.optLong("read_count")," 在读")).put("rank",i+1)
                    .put("category",clean(entry.optString("category")));
            books.put(b);
        }
        if (books.length()==0 && (home || section.optInt("total_num")>0)) throw new JSONException("榜单暂不可用");
        return books;
    }
}
