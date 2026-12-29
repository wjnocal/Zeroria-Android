package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.online.ComicRule.Endpoint;
import com.wjnocal.novelreader.online.ComicSource.Chapter;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import com.wjnocal.novelreader.online.ComicSource.SearchPage;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Restricted JSON Pointer or simple CSS mappings. No evaluation, WebView or embedded fetches. */
final class MappedComic {
    private final RuleComicSource source;
    private final ComicRule rule;
    private final boolean html;

    MappedComic(RuleComicSource source) {
        this.source = source;
        rule = source.rule;
        html = ComicRule.HTML.equals(rule.adapter);
    }

    private static String encode(String raw) throws IOException {
        ComicRule.require(raw.length() <= 768 && !raw.equals(".") && !raw.equals(".."), "查询参数无效");
        return URLEncoder.encode(raw, "UTF-8").replace("+","%20");
    }

    private String url(Endpoint endpoint, String work, String chapter) throws IOException {
        return rule.origin + endpoint.path.replace("{work}", encode(work)).replace("{chapter}", encode(chapter));
    }

    private Object read(String url) throws IOException {
        byte[] bytes = source.get(url);
        if (!html) return ComicWireJson.read(bytes);
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        Element doc = Jsoup.parse(text);
        doc.select("script, style, iframe, object, embed, noscript").remove();
        return doc;
    }

    static Object pointer(Object value, String pointer) {
        if (pointer == null) return null;
        if (pointer.isEmpty()) return value;
        for (String segment : pointer.substring(1).split("/", -1)) {
            String key = segment.replace("~1", "/").replace("~0", "~");
            if (value instanceof JSONObject) value = ((JSONObject)value).opt(key);
            else if (value instanceof JSONArray && key.matches("0|[1-9][0-9]{0,5}"))
                value = ((JSONArray)value).opt(Integer.parseInt(key));
            else return null;
        }
        return value;
    }

    static String scalar(Object value) throws IOException {
        if (value == null || value == JSONObject.NULL) return "";
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean))
            throw new IOException("漫画解析失败，字段需要文本或数字");
        String s = value.toString().trim();
        ComicRule.require(s.length() <= 16384, "漫画字段过长");
        return s;
    }

    private String extract(Object item, String path) throws IOException {
        if (path == null) return "";
        if (!html) return scalar(pointer(item, path));
        int attr = path.indexOf('@');
        String selector = attr < 0 ? path : path.substring(0, attr);
        Element row = (Element)item;
        Element match = selector.isEmpty() ? row : row.selectFirst(selector);
        return match == null ? "" : scalar(attr < 0 ? match.text() : match.attr(path.substring(attr + 1)));
    }

    private final class Row {
        final Object item;
        final Map<String,String> fields;

        Row(Object item, Endpoint endpoint) throws IOException {
            ComicRule.require(item != null && item != JSONObject.NULL, "漫画解析失败，条目为空");
            this.item = item;
            this.fields = endpoint.fields;
        }

        String get(String key) throws IOException { return extract(item, fields.get(key)); }

        String id() throws IOException {
            String s = get("id");
            if (html && s.contains("/")) {
                HttpUrl link = ComicPublicHttp.checked(resolve(rule.origin + "/", s, false));
                List<String> parts = link.pathSegments();
                int i = parts.size() - 1;
                while (i >= 0 && parts.get(i).isEmpty()) i--;
                ComicRule.require(i >= 0, "漫画链接缺少作品或章节编号");
                s = parts.get(i);
            }
            return identifier(s);
        }
    }

    private static String identifier(String s) throws IOException {
        ComicRule.require(s.matches("[\\p{L}\\p{N}_~-][\\p{L}\\p{N}_.~-]{0,127}"), "作品或章节编号格式错误");
        return s;
    }

    private List<Row> rows(Object root, Endpoint endpoint, int limit) throws IOException {
        List<Row> result = new ArrayList<>();
        if (html) {
            List<Element> elements = ((Element)root).select(endpoint.items);
            ComicRule.require(elements.size() <= limit, "漫画条目数量超限");
            for (Element element : elements) result.add(new Row(element, endpoint));
        } else {
            Object list = pointer(root, endpoint.items);
            ComicRule.require(list instanceof JSONArray, "漫画解析失败，未找到列表");
            JSONArray array = (JSONArray)list;
            ComicRule.require(array.length() <= limit, "漫画条目数量超限");
            for (int i = 0; i < array.length(); i++) result.add(new Row(array.opt(i), endpoint));
        }
        return result;
    }

    private String resolve(String base, String raw, boolean image) throws IOException {
        if (raw.isEmpty()) return "";
        ComicRule.require(raw.length() <= 4096 && raw.indexOf('\\') < 0, "漫画链接无效");
        // Old pages sometimes embed absolute HTTP image URLs. Upgrade before any I/O.
        // Never reinterpret a link to another site, an explicit port or a redirect.
        if (image && raw.regionMatches(true, 0, "http://", 0, 7)) {
            String secure = "https" + raw.substring(4);
            HttpUrl url = ComicPublicHttp.allowed(secure, rule.imageHosts);
            ComicRule.require(url.host().equalsIgnoreCase(URI.create(secure).getRawAuthority()), "漫画图片地址无效");
            return url.toString();
        }
        return ComicPublicHttp.redirect(ComicPublicHttp.checked(base), raw,
                image ? rule.imageHosts : rule.siteHosts).toString();
    }

    private static String language(String raw) {
        String tag = raw.toLowerCase(Locale.ROOT).replace('_','-');
        switch (tag) {
            case "zh-hk": case "zh-tw": case "zh-hant": case "tw": case "繁中": case "繁体":
                return "zh-hk";
            case "zh-cn": case "zh-hans": case "cn": case "zh": case "简中": case "简体": case "中文":
                return "zh";
            default: return tag.matches("[a-z]{2,3}(-[a-z0-9]{2,8})?") ? tag : "";
        }
    }

    private Manga manga(String base, Row entry, String id) throws IOException {
        Manga m = source.work(id);
        m.original = entry.get("title");
        m.zhTitle = entry.get("zhTitle");
        m.title = m.zhTitle.isEmpty() ? m.original : m.zhTitle;
        ComicRule.require(!m.title.isEmpty() && m.title.length() <= 512, "漫画解析失败，标题无效");
        if (!m.original.equals(m.title) && !m.original.isEmpty()) m.aliases.add(m.original);
        m.author = entry.get("author");
        m.zhCaption = entry.get("zhSummary");
        m.description = m.zhCaption.isEmpty() ? entry.get("description") : m.zhCaption;
        m.year = entry.get("year");
        String lang = language(entry.get("language"));
        if (!lang.isEmpty()) m.languages.add(lang);
        m.chineseTitle = !m.zhTitle.isEmpty() || lang.startsWith("zh") && hasHan(m.title);
        m.chineseSummary = !m.zhCaption.isEmpty() || lang.startsWith("zh") && hasHan(m.description);
        m.webUrl = resolve(base, entry.get("web"), false);
        m.coverUrl = resolve(base, entry.get("cover"), true);
        return m;
    }

    private static boolean hasHan(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x3400 && c <= 0x9fff) return true;
        }
        return false;
    }

    SearchPage findPage(String query, int page, String token) throws IOException {
        Endpoint endpoint = rule.search;
        String path = endpoint.path.replace("{query}", encode(query)).replace("{cursor}", encode(token))
                .replace("{page}", String.valueOf(page + endpoint.firstPage))
                .replace("{offset}", String.valueOf(page * endpoint.pageSize));
        String url = rule.origin + path;
        Object root = read(url);
        List<Manga> books = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        List<Row> items = rows(root, endpoint, 200);
        for (Row row : items) {
            String id = row.id();
            if (ids.add(id)) books.add(manga(url, row, id));
        }
        String next = "";
        if (!endpoint.next.isEmpty()) {
            String signal = extract(root, endpoint.next);
            if (!signal.isEmpty() && !signal.equalsIgnoreCase("false") && !signal.equals("0")) {
                if (endpoint.path.contains("{cursor}")) {
                    ComicRule.require(signal.length() <= 768, "漫画分页游标过长");
                    if (!signal.equals(token)) next = signal;
                } else next = String.valueOf(page + 1);
            }
        } else if ((endpoint.path.contains("{page}") || endpoint.path.contains("{offset}"))
                && items.size() >= endpoint.pageSize) next = String.valueOf(page + 1);
        return new SearchPage(books, next);
    }

    Manga detail(String work) throws IOException {
        Endpoint detail = rule.details;
        String url = url(detail, identifier(work), "");
        Object root = read(url);
        Object item = detail.items.isEmpty() ? root : html
                ? ((Element)root).selectFirst(detail.items) : pointer(root, detail.items);
        Row row = new Row(item, detail);
        if (detail.fields.containsKey("id")) ComicRule.require(row.id().equals(work), "漫画编号不匹配");
        return manga(url, row, work);
    }

    List<Chapter> directory(String work) throws IOException {
        Endpoint endpoint = rule.chapters;
        Object root = read(url(endpoint, identifier(work), ""));
        List<Chapter> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Row row : rows(root, endpoint, 10_000)) {
            Chapter c = new Chapter();
            c.id = work + ":" + row.id();
            ComicRule.require(ids.add(c.id), "漫画目录含重复章节编号");
            c.title = row.get("title");
            c.language = language(row.get("language"));
            c.volume = row.get("volume");
            c.number = row.get("number");
            c.group = row.get("group");
            ComicRule.require(!c.title.isEmpty() && c.title.length() <= 512
                    && c.volume.length() <= 32 && c.number.length() <= 32 && c.group.length() <= 120,
                    "漫画目录字段无效");
            String pages = row.get("pageCount");
            if (pages.matches("[0-9]{1,4}")) c.pageCount = Integer.parseInt(pages);
            result.add(c);
        }
        ComicRule.require(!result.isEmpty(), "漫画目录为空，请检查来源或规则");
        MappedChapterOrder.normalize(result, c -> c.volume, c -> c.number, c -> c.title);
        return result;
    }

    List<String> pages(String id) throws IOException {
        String[] pair = id.split(":", -1);
        ComicRule.require(pair.length == 2, "章节编号无效");
        String url = url(rule.pages, identifier(pair[0]), identifier(pair[1]));
        List<String> result = new ArrayList<>();
        List<Row> pages = rows(read(url), rule.pages, 5000);
        for (int i = 0; i < pages.size(); i++) {
            Row row = pages.get(i);
            String link = resolve(url, row.get("url"), true);
            // Some HTML readers append a final empty lazy-load placeholder.
            // Interior holes must not silently renumber subsequent pages.
            if (html && link.isEmpty() && i > 0 && i == pages.size() - 1) break;
            ComicRule.require(!link.isEmpty(), "章节中存在空白图片地址");
            result.add(link);
        }
        ComicRule.require(!result.isEmpty(), "该章节暂无图片");
        return result;
    }
}
