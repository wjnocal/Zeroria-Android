package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Immutable, data-only v1 comic descriptor. Trust and ownership come from the store. */
public final class ComicRule {
    public static final int MAX_BYTES = 64 * 1024;
    public static final String JSON = "jsonV1", HTML = "htmlV1", PEPPER = "pepperEpisodesV1",
            XKCD = "xkcdV1", NDL = "ndlV1";

    /** Bare IDs belong to previously shipped books. Imported sites have independent local keys. */
    public static boolean legacyId(String key) {
        return ComicSources.XKCD.equals(key) || ComicSources.PEPPER.equals(key) || ComicSources.NDL.equals(key);
    }

    static boolean legacyAdapter(String adapter) {
        return XKCD.equals(adapter) || PEPPER.equals(adapter) || NDL.equals(adapter);
    }

    private static final String COMICS = "search details chapters read";
    private static final String META = "title zhTitle author description zhSummary cover web language year";
    private static final String COMMON = "kind api version id adapter label origin capabilities probePath minIntervalMs";
    private static final Pattern PARAM = Pattern.compile("\\{([a-z]+)\\}");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    public final String id, name, adapter, origin;
    public final int version, api, minIntervalMs;
    public final Set<String> hosts, imageHosts, capabilities;
    final Set<String> siteHosts;
    private final byte[] original;
    private final String stableId;
    final String catalogPath, probePath;
    final Map<String,String> fields, languageMap;
    final Endpoint search, details, chapters, pages;

    public static JSONObject strictObject(byte[] raw) throws IOException {
        Object obj = ComicWireJson.read(raw);
        if (!(obj instanceof JSONObject)) throw new IOException("漫画源 JSON 顶层必须是对象");
        return (JSONObject)obj;
    }

    public static ComicRule parse(byte[] raw) throws IOException {
        if (raw == null || raw.length == 0 || raw.length > MAX_BYTES)
            throw new IOException("漫画规则大小须在 1 字节到 64 KiB 之间");
        try {
            byte[] copy = raw.clone();
            return new ComicRule(copy, strictObject(copy));
        } catch (JSONException | IllegalArgumentException e) {
            throw new IOException("漫画源字段类型错误或缺少必要配置");
        }
    }

    public String identity() { return stableId; }
    public byte[] bytes() { return original.clone(); }

    public String attribution() {
        switch (adapter) {
            case PEPPER:
                return "《小辣椒与萝卜头》Pepper&Carrot · David Revoy\n"
                        + "https://www.peppercarrot.com/cn/webcomics/index.html\n"
                        + "CC BY 4.0 · https://creativecommons.org/licenses/by/4.0/\n"
                        + "未修改原图，翻译与协作者署名见各集原页。";
            case XKCD:
                return "xkcd · Randall Munroe · CC BY-NC 2.5\nhttps://xkcd.com/license.html";
            case NDL:
                return "日本国立国会图书馆 · NDL Search API\nNational Diet Library, JAPAN · https://dl.ndl.go.jp/ja/help_iiif";
            default:
                return name + " · " + origin;
        }
    }

    static void require(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }

    private static boolean has(String words, String value) {
        return value != null && !value.isEmpty() && value.indexOf(' ') < 0
                && (" " + words + " ").contains(" " + value + " ");
    }

    private static void keys(JSONObject obj, String allowed) throws IOException {
        Iterator<String> it = obj.keys();
        while (it.hasNext()) require(has(allowed, it.next()), "漫画规则包含不支持的字段");
    }

    private static String string(Object value, String key, int max) throws IOException {
        require(value instanceof String, "缺少文本字段 " + key);
        String s = (String)value;
        require(s.length() <= max && s.equals(s.trim()) && !CONTROL.matcher(s).find(),
                "漫画规则字段无效 " + key);
        return s;
    }

    private static String text(JSONObject obj, String key) throws IOException {
        String result = string(obj.opt(key), key, 256);
        require(!result.isEmpty(), "漫画规则字段为空 " + key);
        return result;
    }

    private static int integer(JSONObject obj, String key, int min, int max) throws IOException {
        Object value = obj.opt(key);
        require(value instanceof Integer && (Integer)value >= min && (Integer)value <= max,
                "漫画规则数值无效 " + key);
        return (Integer)value;
    }

    private static String label(JSONObject obj) throws IOException {
        require(obj.length() >= 1 && obj.length() <= 16, "漫画源名称无效");
        String fallback = "";
        Iterator<String> it = obj.keys();
        while (it.hasNext()) {
            String key = it.next();
            require(key.matches("[A-Za-z][A-Za-z0-9-]{0,23}"), "漫画源语言标识无效");
            String name = text(obj, key);
            require(name.length() <= 64, "漫画源名称过长");
            if (fallback.isEmpty()) fallback = name;
        }
        return obj.optString("zh-Hans", obj.optString("zh", obj.optString("en", fallback)));
    }

    private static Set<String> list(JSONArray array, boolean domains) throws IOException {
        Set<String> values = new LinkedHashSet<>();
        require(array.length() <= 12, "漫画规则列表过长");
        for (int i = 0; i < array.length(); i++) {
            String s = string(array.opt(i), domains ? "imageHosts" : "capabilities", 253);
            if (domains) require(ComicPublicHttp.host("https://" + s).equals(s), "图片域名格式错误");
            require(values.add(s), "漫画规则含重复域名或能力");
        }
        return values;
    }

    private ComicRule(byte[] bytes, JSONObject data) throws IOException, JSONException {
        original = bytes;
        require(text(data,"kind").equals("comicRule"), "这不是 Zeroria 漫画规则");
        api = integer(data, "api", 1, Integer.MAX_VALUE);
        require(api == 1, "漫画规则需要更新应用");
        version = integer(data, "version", 1, Integer.MAX_VALUE);
        id = text(data, "id");
        require(id.matches("[a-z][a-z0-9_]{0,47}"), "漫画规则 ID 格式错误");
        name = label(data.getJSONObject("label"));
        adapter = text(data, "adapter");
        origin = text(data, "origin");
        String primary = ComicPublicHttp.host(origin);
        require(origin.equals("https://" + primary), "origin 应只包含 HTTPS 协议和域名");
        minIntervalMs = data.has("minIntervalMs") ? integer(data, "minIntervalMs", 100, 5000) : 200;
        probePath = data.has("probePath") ? path(text(data, "probePath"), "") : "/";
        Set<String> all = new LinkedHashSet<>(), pictures = new LinkedHashSet<>();
        all.add(primary);
        capabilities = Collections.unmodifiableSet(list(data.getJSONArray("capabilities"), false));
        String expected = PEPPER.equals(adapter) ? "searchLocal details chapters read" : COMICS;
        require(capabilities.equals(new LinkedHashSet<>(Arrays.asList(expected.split(" ")))),
                "此适配器只支持 " + expected);
        String identity = adapter + ":" + id;
        String catalog = "";
        Map<String,String> language = Collections.emptyMap(), paths = Collections.emptyMap();
        Endpoint s = null, d = null, c = null, p = null;
        switch (adapter) {
            case PEPPER:
                keys(data, COMMON + " catalogPath languageMap fields");
                require(origin.equals("https://www.peppercarrot.com"), "Pepper&Carrot 站点错误");
                catalog = path(text(data,"catalogPath"), "");
                language = mapping(data.getJSONObject("languageMap"), "zh-Hans zh-Hant en ja fr", false, true);
                require(language.containsKey("zh-Hans"), "缺少简体中文语言映射");
                paths = mapping(data.getJSONObject("fields"), "episode lastPageInclusive languages", false, false);
                require(paths.size() == 3, "缺少连载字段");
                pictures.add(primary);
                break;
            case XKCD:
                keys(data, COMMON + " catalogPath fields");
                require(origin.equals("https://xkcd.com"), "xkcd 站点错误");
                catalog = path(text(data, "catalogPath"), "work");
                require(catalog.contains("{work}"), "xkcd 需要期号占位符");
                paths = mapping(data.getJSONObject("fields"), "id title description cover year", false, false);
                require(paths.size() == 5, "缺少 xkcd 字段");
                pictures.add("imgs.xkcd.com");
                break;
            case NDL:
                keys(data, COMMON + " catalogPath");
                require(origin.equals("https://ndlsearch.ndl.go.jp"), "NDL Search 站点错误");
                catalog = path(text(data, "catalogPath"), "");
                require(!catalog.contains("?"), "NDL 目录路径无需查询参数");
                pictures.add("dl.ndl.go.jp");
                break;
            case JSON:
            case HTML:
                keys(data, COMMON + " imageHosts idSchema search details chapters pages");
                pictures.add(primary);
                if (data.has("imageHosts")) pictures.addAll(list(data.getJSONArray("imageHosts"), true));
                boolean html = HTML.equals(adapter);
                s = new Endpoint(data.getJSONObject("search"), "search", html, "id " + META, "query page offset cursor");
                d = new Endpoint(data.getJSONObject("details"), "details", html, "id " + META, "work");
                c = new Endpoint(data.getJSONObject("chapters"), "chapters", html,
                        "id title number volume group language pageCount", "work");
                p = new Endpoint(data.getJSONObject("pages"), "pages", html, "url", "work chapter");
                String scheme = data.has("idSchema") ? text(data, "idSchema") : "v1";
                require(scheme.matches("[a-zA-Z0-9_-]{1,32}"), "作品标识格式无效");
                String workId = s.fields.get("id");
                identity += ":" + scheme + ":" + workId.length() + ":" + workId + ":" + c.fields.get("id");
                break;
            default: throw new IOException("暂不支持此漫画适配器，请更新应用");
        }
        all.addAll(pictures);
        hosts = Collections.unmodifiableSet(all);
        siteHosts = NDL.equals(adapter) ? hosts : Collections.singleton(primary);
        imageHosts = Collections.unmodifiableSet(pictures);
        catalogPath = catalog;
        languageMap = language;
        fields = paths;
        stableId = identity;
        search = s;
        details = d;
        chapters = c;
        pages = p;
    }

    private static String path(String value, String allowed) throws IOException {
        String message = "漫画请求路径无效";
        require(value.startsWith("/") && !value.startsWith("//") && !value.contains("#")
                && !value.contains("\\") && !value.contains(".."), message);
        Matcher matcher = PARAM.matcher(value);
        while (matcher.find()) require(has(allowed, matcher.group(1)), "漫画请求包含未知占位符");
        String sample = matcher.replaceAll("1");
        for (String key : ComicPublicHttp.checked("https://reader.example" + sample).queryParameterNames()) {
            String normalized = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            require(!has("token accesstoken refreshtoken cookie sessionid password passwd authorization apikey secret",
                    normalized), "漫画请求路径不能包含凭据");
        }
        return value;
    }

    // A short, positive subset of CSS: tags/classes/IDs, descendants and child combinators.
    // No selectors containing user regexes, expensive recursion, scripts or arbitrary attributes.
    static void selector(String value, boolean html, boolean field) throws IOException {
        if (!html) {
            require(value.isEmpty() || (value.startsWith("/") && value.length() <= 192
                    && !value.matches(".*~(?![01]).*") && value.split("/", -1).length <= 17),
                    "请使用 JSON Pointer 字段路径");
            return;
        }
        String css = value;
        int pos = value.indexOf('@');
        if (field && pos >= 0) {
            String attr = value.substring(pos + 1);
            require(attr.matches("[a-zA-Z][a-zA-Z0-9_-]{0,39}"), "HTML 属性名错误");
            css = value.substring(0, pos);
        }
        require(css.length() <= 112 && css.matches("[a-zA-Z0-9_ .#>\\-]*")
                && css.split("[ >]+").length <= 6, "仅支持简单 CSS 选择器");
        if (css.isEmpty()) {
            require(field, "HTML 列表需要选择器");
            return;
        }
        try { Jsoup.parse("").select(css); }
        catch (IllegalArgumentException e) { throw new IOException("HTML 选择器无效"); }
    }

    private static Map<String,String> mapping(JSONObject fields, String allowed,
                                               boolean html, boolean language) throws IOException {
        keys(fields, allowed);
        Map<String,String> map = new LinkedHashMap<>();
        Iterator<String> it = fields.keys();
        while (it.hasNext()) {
            String key = it.next();
            String value = string(fields.opt(key), key, 192);
            if (language) require(value.matches("[a-z]{2,5}"), "语言标识无效");
            else selector(value, html, true);
            map.put(key, value);
        }
        return Collections.unmodifiableMap(map);
    }

    static final class Endpoint {
        final String path, items, next;
        final int firstPage, pageSize;
        final Map<String,String> fields;

        Endpoint(JSONObject obj, String kind, boolean html, String allowedFields, String params)
                throws IOException, JSONException {
            boolean search = kind.equals("search"), detail = kind.equals("details"), pages = kind.equals("pages");
            keys(obj, search ? "path items fields pageSize firstPage next" : "path items fields");
            path = path(text(obj,"path"), params);
            items = detail && !obj.has("items") ? "" : string(obj.opt("items"), "items", 192);
            if (!detail || !items.isEmpty()) selector(items, html, false);
            fields = mapping(obj.getJSONObject("fields"), allowedFields, html, false);
            String missing = "请检查 " + kind + " 的路径和字段";
            require(fields.containsKey(pages ? "url" : "title"), missing);
            if (!(pages || detail)) require(fields.containsKey("id"), missing);
            String param = search ? "query" : pages ? "chapter" : "work";
            require(path.contains("{" + param + "}"), missing);
            firstPage = obj.has("firstPage") ? integer(obj,"firstPage",0,1) : 1;
            pageSize = obj.has("pageSize") ? integer(obj,"pageSize",1,100) : 20;
            next = obj.has("next") ? text(obj, "next") : "";
            if (!next.isEmpty()) selector(next, html, true);
            if (path.contains("{cursor}")) require(!next.isEmpty(), "游标分页缺少 next 字段");
            if (!next.isEmpty()) require(path.contains("{cursor}") || path.contains("{page}")
                    || path.contains("{offset}"), "请在分页路径中指定页码、偏移或游标");
        }
    }

    /** Copyable placeholder. Replace the sample domains and JSON field mappings before use. */
    public static String template() {
        return "{\n"
                + "  \"kind\": \"comicRule\",\n"
                + "  \"api\": 1,\n"
                + "  \"version\": 1,\n"
                + "  \"id\": \"demo\",\n"
                + "  \"adapter\": \"jsonV1\",\n"
                + "  \"label\": {\n"
                + "    \"zh-Hans\": \"示例漫画\"\n"
                + "  },\n"
                + "  \"origin\": \"https://reader.example\",\n"
                + "  \"imageHosts\": [\n"
                + "    \"images.example\"\n"
                + "  ],\n"
                + "  \"capabilities\": [\n"
                + "    \"search\",\n"
                + "    \"details\",\n"
                + "    \"chapters\",\n"
                + "    \"read\"\n"
                + "  ],\n"
                + "  \"search\": {\n"
                + "    \"path\": \"/search?q={query}&page={page}\",\n"
                + "    \"pageSize\": 10,\n"
                + "    \"items\": \"/items\",\n"
                + "    \"fields\": {\n"
                + "      \"id\": \"/id\",\n"
                + "      \"title\": \"/title\",\n"
                + "      \"cover\": \"/cover\",\n"
                + "      \"zhTitle\": \"/zhTitle\",\n"
                + "      \"language\": \"/language\"\n"
                + "    }\n"
                + "  },\n"
                + "  \"details\": {\n"
                + "    \"path\": \"/works/{work}\",\n"
                + "    \"fields\": {\n"
                + "      \"title\": \"/title\",\n"
                + "      \"author\": \"/author\",\n"
                + "      \"description\": \"/description\",\n"
                + "      \"cover\": \"/cover\"\n"
                + "    }\n"
                + "  },\n"
                + "  \"chapters\": {\n"
                + "    \"path\": \"/works/{work}/chapters\",\n"
                + "    \"items\": \"/chapters\",\n"
                + "    \"fields\": {\n"
                + "      \"id\": \"/id\",\n"
                + "      \"title\": \"/title\",\n"
                + "      \"language\": \"/language\"\n"
                + "    }\n"
                + "  },\n"
                + "  \"pages\": {\n"
                + "    \"path\": \"/chapters/{chapter}\",\n"
                + "    \"items\": \"/pages\",\n"
                + "    \"fields\": {\n"
                + "      \"url\": \"\"\n"
                + "    }\n"
                + "  }\n"
                + "}\n";
    }

    public static ComicRule builtin(String id) throws IOException {
        String descriptor;
        switch (id) {
            case "xkcd":
                descriptor = "{\n"
                + "  \"kind\": \"comicRule\",\n"
                + "  \"api\": 1,\n"
                + "  \"version\": 1,\n"
                + "  \"id\": \"xkcd\",\n"
                + "  \"adapter\": \"xkcdV1\",\n"
                + "  \"label\": {\n"
                + "    \"en\": \"xkcd\"\n"
                + "  },\n"
                + "  \"origin\": \"https://xkcd.com\",\n"
                + "  \"catalogPath\": \"/{work}/info.0.json\",\n"
                + "  \"fields\": {\n"
                + "    \"id\": \"/num\",\n"
                + "    \"title\": \"/title\",\n"
                + "    \"description\": \"/alt\",\n"
                + "    \"cover\": \"/img\",\n"
                + "    \"year\": \"/year\"\n"
                + "  },\n"
                + "  \"capabilities\": [\n"
                + "    \"search\",\n"
                + "    \"details\",\n"
                + "    \"chapters\",\n"
                + "    \"read\"\n"
                + "  ]\n"
                + "}\n";
                break;
            case "peppercarrot":
                descriptor = "{\n"
                + "  \"kind\": \"comicRule\",\n"
                + "  \"api\": 1,\n"
                + "  \"version\": 1,\n"
                + "  \"id\": \"peppercarrot\",\n"
                + "  \"adapter\": \"pepperEpisodesV1\",\n"
                + "  \"label\": {\n"
                + "    \"zh-Hans\": \"小辣椒与萝卜头\",\n"
                + "    \"en\": \"Pepper&Carrot\"\n"
                + "  },\n"
                + "  \"origin\": \"https://www.peppercarrot.com\",\n"
                + "  \"catalogPath\": \"/0_sources/episodes.json\",\n"
                + "  \"languageMap\": {\n"
                + "    \"zh-Hans\": \"cn\",\n"
                + "    \"en\": \"en\",\n"
                + "    \"ja\": \"ja\"\n"
                + "  },\n"
                + "  \"fields\": {\n"
                + "    \"episode\": \"/name\",\n"
                + "    \"lastPageInclusive\": \"/total_pages\",\n"
                + "    \"languages\": \"/translated_languages\"\n"
                + "  },\n"
                + "  \"capabilities\": [\n"
                + "    \"searchLocal\",\n"
                + "    \"details\",\n"
                + "    \"chapters\",\n"
                + "    \"read\"\n"
                + "  ]\n"
                + "}\n";
                break;
            case "ndl":
                descriptor = "{\n"
                + "  \"kind\": \"comicRule\",\n"
                + "  \"api\": 1,\n"
                + "  \"version\": 1,\n"
                + "  \"id\": \"ndl\",\n"
                + "  \"adapter\": \"ndlV1\",\n"
                + "  \"label\": {\n"
                + "    \"zh-Hans\": \"日本国会图书馆\"\n"
                + "  },\n"
                + "  \"origin\": \"https://ndlsearch.ndl.go.jp\",\n"
                + "  \"catalogPath\": \"/api/opensearch\",\n"
                + "  \"capabilities\": [\n"
                + "    \"search\",\n"
                + "    \"details\",\n"
                + "    \"chapters\",\n"
                + "    \"read\"\n"
                + "  ]\n"
                + "}\n";
                break;
            default: throw new IOException("未知内置漫画源");
        }
        return parse(descriptor.getBytes(StandardCharsets.UTF_8));
    }
}
