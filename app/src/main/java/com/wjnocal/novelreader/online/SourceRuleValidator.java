package com.wjnocal.novelreader.online;

import org.json.JSONObject;
import org.jsoup.select.Selector;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

/** Validates a signed novel rule before it can become an active source. */
final class SourceRuleValidator {
    private static final List<String> CLEARTEXT = Arrays.asList("xbiqugu:ibiqugu.net", "mcxs:mcxs.la",
            "nines:99wx.info", "xbiquwk:xbiquwk.com", "ujxsw:ujxsw.org", "yeudusk:yeudusk.com",
            "xhytd:xhytd.com", "dongtanxs:dongtanxs.com");
    private static final Pattern HOST = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}");
    private static final Pattern LOCAL = Pattern.compile(
            "(?:^|\\.)(?:localhost|local|lan|home|internal|arpa|invalid|test|example|onion|localdomain)$");
    private static final Pattern CODE = Pattern.compile("(?i)@(?:java|js)\\s*:|(?:java|vb)script\\s*:|<\\s*script\\b");
    // These legacy labels select fixed client implementations. Never accept free-form scripts.
    private static final String NEXT_PAGE = "//*[@id=\"readbg\"]/script[4]@js:r=r.match(/nextpage = \"(.*?)\"/)[1]";
    private static final String QUERY = "@js:quanben5-search";
    private static final String META_FIELDS = "bookName author category latestChapter lastUpdateTime status";

    private SourceRuleValidator() {}

    static void validate(JSONObject rule, String expectedId) throws IOException {
        validate(rule, expectedId, SourceCatalog.API);
    }

    static void validateProfile(JSONObject rule, String id, int api) throws IOException {
        require(api > 0 && api <= SourceCatalog.API, "api");
        if (!rule.has("browserProfile")) return;
        Object profile = rule.opt("browserProfile");
        require(api >= 2 && !"fanqie".equals(id)
                && ("mobile".equals(profile) || "desktop".equals(profile)), "browserProfile");
    }

    static void validate(JSONObject rule, String expectedId, int api) throws IOException {
        try {
            require(rule != null && expectedId != null && expectedId.matches("[a-z][a-z0-9_]{0,47}")
                    && expectedId.equals(rule.opt("id")), "id");
            validateProfile(rule, expectedId, api);
            fields(rule, "id name baseUrl browserProfile enabled defaultSelected mayRequireVerification needProxy comment "
                    + "search book toc chapter crawl");
            flags(rule, "enabled", "defaultSelected", "mayRequireVerification", "needProxy");
            text(rule, "name", 80, true);
            text(rule, "comment", 1024, false);
            String base = text(rule, "baseUrl", 2048, true);
            URI uri = endpoint(base);
            require("/".equals(uri.getRawPath()) && uri.getRawQuery() == null, "baseUrl");
            String host = domain(uri);
            require("https".equals(uri.getScheme()) || CLEARTEXT.contains(expectedId + ":" + host), "baseUrl");
            if ("fanqie".equals(expectedId)) require("https://fanqienovel.com/".equals(base), "baseUrl");
            else require(!host.matches("(?:.+\\.)?(?:fanqienovel|snssdk)\\.com"), "baseUrl");
            search(section(rule, "search", true), expectedId, uri);
            JSONObject book = section(rule, "book", false);
            fields(book, "url timeoutMillis intro " + META_FIELDS);
            timeout(book);
            selectors(book, META_FIELDS + " intro");
            String bookPattern = text(book, "url", 2048, false);
            int groups = urlPattern(bookPattern, uri);
            toc(section(rule, "toc", true), uri, groups);
            chapter(section(rule, "chapter", true), uri);
            JSONObject crawl = section(rule, "crawl", false);
            fields(crawl, "timeoutMillis minIntervalMillis maxIntervalMillis maxRetries concurrency");
            timeout(crawl);
            number(crawl, "maxRetries", 0, 5);
            number(crawl, "concurrency", 1, 5);
            number(crawl, "minIntervalMillis", 0, 60_000);
            number(crawl, "maxIntervalMillis", 0, 60_000);
            require(crawl.optInt("minIntervalMillis", 500) <= crawl.optInt("maxIntervalMillis", 1200), "crawl");
        } catch (RuntimeException | XPathExpressionException | StackOverflowError error) {
            throw new IOException("书源规则中的网址、选择器或正则表达式无效", error);
        }
    }

    // Two legacy sources use a specific search provider. Only their search
    // requests can use it. Detail, directory and chapter URLs stay on the book site.
    private static boolean partnerSearch(String id, String template) {
        return ("tianxibook".equals(id) && "https://www.sososhu.com/?q=%s&site=xtxxs".equals(template))
                || ("xiaoshuohu".equals(id) && "https://www.sososhu.com/?q=%s&site=xshbook".equals(template));
    }

    static String requestOrigin(OnlineBookSource source, boolean search) {
        return search && partnerSearch(source.id, source.search.url)
                ? "https://www.sososhu.com/" : source.baseUrl;
    }

    private static void search(JSONObject search, String id, URI base) throws IOException, XPathExpressionException {
        fields(search, "disabled stripTitlePrefix timeoutMillis url method data result nextPage cookies minIntervalMillis "
                + META_FIELDS);
        flags(search, "disabled", "stripTitlePrefix");
        timeout(search);
        number(search, "minIntervalMillis", 0, 60_000);
        boolean enabled = !search.optBoolean("disabled");
        boolean fanqie = "fanqie".equals(id);
        String url = text(search, "url", 2048, enabled || search.has("url"), true);
        String method = text(search, "method", 4, false);
        boolean post = "post".equals(method);
        require(!search.has("method") || post || "get".equals(method), "search.method");
        require(QUERY.equals(url) || !CODE.matcher(url).find(), "search.url");
        boolean hasQuery = url.contains("%s");
        if (QUERY.equals(url)) {
            require("quanben5".equals(id) && "quanben5.com".equals(domain(base)), "search.url");
            hasQuery = true;
        } else if (fanqie) {
            require("https://novel.snssdk.com/api/novel/channel/homepage/search/search/v1/".equals(url), "search.url");
        } else if (!url.isEmpty()) {
            if (!partnerSearch(id, url)) sameOrigin(base, url);
        }
        JSONObject data = section(search, "data", false);
        require(data.length() <= 24 && (post || data.length() == 0), "search.data");
        Iterator<String> names = data.keys();
        while (names.hasNext()) {
            String name = names.next();
            require(name.matches("[A-Za-z0-9_.-]{1,64}"), "search.data");
            hasQuery |= text(data, name, 512, false).contains("%s");
        }
        require(!enabled || fanqie || hasQuery, "search.url");
        if (search.has("cookies")) {
            require("shuhaige".equals(id) && "shuhaige.net".equals(domain(base)) && post
                    && "waf_sc=''; HMACCOUNT=''".equals(search.opt("cookies")), "search.cookies");
        }
        if (enabled) {
            text(search, "result", 512, true);
            if (!fanqie) text(search, "bookName", 512, true);
        }
        selectors(search, META_FIELDS + " nextPage result");
    }

    private static void toc(JSONObject toc, URI base, int groups) throws IOException, XPathExpressionException {
        fields(toc, "item list nextPage url baseUri isDesc timeoutMillis");
        flags(toc, "isDesc");
        timeout(toc);
        text(toc, "item", 512, true);
        selectors(toc, "item list nextPage");
        if (!toc.optString("list").isEmpty()) text(toc, "baseUri", 2048, true);
        for (String key : new String[]{"url", "baseUri"}) {
            String template = text(toc, key, 2048, toc.has(key));
            if (template.isEmpty()) continue;
            // OnlineBookClient formats these templates with exactly one book ID.
            require(groups > 0 && template.contains("%s") && template.replaceFirst("%s", "").indexOf('%') < 0, "toc." + key);
            sameOrigin(base, template);
        }
    }

    private static void chapter(JSONObject chapter, URI base) throws IOException, XPathExpressionException {
        fields(chapter, "title content paragraphTagClosed filterTag filterTxt nextPage nextPageInJs "
                + "nextChapterLink sameChapterOnly timeoutMillis");
        flags(chapter, "paragraphTagClosed", "sameChapterOnly");
        timeout(chapter);
        selectors(chapter, "title filterTag nextPage");
        String content = text(chapter, "content", 512, true, true);
        for (String suffix : new String[]{"@java:writelnBase64", "@java:base64.decode()"}) {
            if (content.endsWith(suffix)) {
                content = content.substring(0, content.length() - suffix.length());
                break;
            }
        }
        require(!content.trim().isEmpty() && !CODE.matcher(content).find(), "chapter.content");
        selector(content, true);
        String next = text(chapter, "nextPageInJs", 512, false, true);
        require(!chapter.has("nextPageInJs") || "keyboardRight".equals(next) || NEXT_PAGE.equals(next), "chapter.nextPageInJs");
        urlPattern(text(chapter, "nextChapterLink", 2048, false), base);
        String filter = text(chapter, "filterTxt", 2048, false);
        if (!filter.isEmpty()) Pattern.compile(filter);
    }

    private static String domain(URI uri) {
        return uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
    }

    private static URI endpoint(String value) throws IOException {
        URI target = URI.create(value);
        String host = target.getHost();
        require(host != null && host.length() <= 253 && host.equals(target.getRawAuthority())
                && HOST.matcher(host).matches() && domain(target).contains(".") && !LOCAL.matcher(host).find(), "网址");
        require("https".equals(target.getScheme()) || "http".equals(target.getScheme()), "网址");
        require(target.getRawFragment() == null && value.indexOf('\\') < 0, "网址");
        return target;
    }

    private static void sameOrigin(URI base, String url) throws IOException {
        URI target = endpoint(url.replace("%s", "query"));
        require(url.startsWith(target.getScheme() + "://" + target.getHost() + "/")
                && base.getScheme().equals(target.getScheme()) && domain(base).equals(domain(target)), "网址");
    }

    // These are URL match patterns, not request templates. Permit only literal host names
    // (including the optional www prefix) and compile the full expression before activation.
    private static int urlPattern(String value, URI base) throws IOException {
        if (value.isEmpty()) return 0;
        String normalized = value.replaceFirst("^\\^", "").replace("https?://", base.getScheme() + "://")
                .replace("(?:www\\.)?", "www.").replace("\\.", ".");
        int slash = normalized.indexOf('/', normalized.indexOf("://") + 3);
        require(slash > 0, "网址匹配规则");
        sameOrigin(base, normalized.substring(0, slash + 1));
        return Pattern.compile(value).matcher("").groupCount();
    }

    private static void selectors(JSONObject section, String names) throws IOException, XPathExpressionException {
        for (String field : names.split(" ")) {
            String value = text(section, field, 512, false);
            if (!value.isEmpty()) selector(value, !"result".equals(field) && !"list".equals(field));
        }
    }

    private static void selector(String value, boolean xpathAllowed) throws XPathExpressionException {
        if (xpathAllowed && (value.startsWith("/") || value.startsWith("(/"))) {
            XPathFactory.newInstance().newXPath().compile(value);
        } else {
            Selector.evaluatorOf(value);
        }
    }

    private static void fields(JSONObject object, String fields) throws IOException {
        List<String> allowed = Arrays.asList(fields.split(" "));
        Iterator<String> names = object.keys();
        while (names.hasNext()) require(allowed.contains(names.next()), "未知字段");
    }

    private static JSONObject section(JSONObject object, String field, boolean required) throws IOException {
        if (!required && !object.has(field)) return new JSONObject();
        JSONObject section = object.optJSONObject(field);
        require(section != null, field);
        return section;
    }

    private static void flags(JSONObject object, String... names) throws IOException {
        for (String name : names) require(!object.has(name) || object.opt(name) instanceof Boolean, name);
    }

    private static void timeout(JSONObject object) throws IOException {
        number(object, "timeoutMillis", 1_000, 120_000);
    }

    private static void number(JSONObject object, String name, int min, int max) throws IOException {
        if (!object.has(name)) return;
        Object value = object.opt(name);
        require((value instanceof Integer || value instanceof Long)
                && ((Number) value).longValue() >= min && ((Number) value).longValue() <= max, name);
    }

    private static String text(JSONObject object, String key, int max, boolean required) throws IOException {
        return text(object, key, max, required, false);
    }

    private static String text(JSONObject object, String key, int max, boolean required, boolean marker) throws IOException {
        if (!object.has(key) && !required) return "";
        Object raw = object.opt(key);
        require(raw instanceof String, key);
        String value = (String) raw;
        require(value.length() <= max && (!required || !value.trim().isEmpty()) && (marker || !CODE.matcher(value).find()), key);
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            require(!Character.isISOControl(ch) && (ch < '\u202a' || ch > '\u202e')
                    && (ch < '\u2066' || ch > '\u2069'), key);
        }
        return value;
    }

    private static void require(boolean ok, String field) throws IOException {
        if (!ok) throw new IOException("书源规则无效（" + field + "）");
    }
}
