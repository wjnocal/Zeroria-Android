package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.online.OnlineBookClient.OnlineChapterRef;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

/** Only accept chapters the website marks readable, including for an opted-in web session. */
public final class FanqieSource {
    public static final String ID = "fanqie";
    private static final String SITE = "https://fanqienovel.com";
    static final String PAGE = SITE + "/page/";
    static final String DIRECTORY = SITE + "/api/reader/directory/detail?bookId=";
    private static final String READER = SITE + "/reader/";
    private static final Pattern BOOK = Pattern.compile(
            "(?:https?://(?:www\\.)?fanqienovel\\.com/page/)?([0-9]{10,22})/?(?:[?#].*)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern STATE = Pattern.compile("window\\.__INITIAL_STATE__\\s*=\\s*");

    private FanqieSource() {}

    static boolean is(OnlineBookSource source) {
        return ID.equals(source.id);
    }

    // Older editions can use the same work URL with a different source ID.
    public static boolean isEdition(String sourceId, String bookUrl) {
        return ID.equals(sourceId) || (bookUrl != null && bookUrl.startsWith(PAGE));
    }

    public static OnlineBookResult fromLink(String value) {
        if (value == null) return null;
        Matcher matcher = BOOK.matcher(value.trim());
        if (!matcher.matches()) return null;
        OnlineBookResult result = new OnlineBookResult();
        result.sourceId = ID;
        result.sourceName = "番茄小说";
        result.url = PAGE + matcher.group(1);
        result.bookName = "番茄作品";
        return result;
    }

    static String canonical(String value) {
        OnlineBookResult result = fromLink(value);
        if (result == null) throw new IllegalArgumentException("请使用番茄作品链接或书籍 ID");
        return result.url;
    }

    private static JSONObject data(Document raw) throws Exception {
        JSONObject root = new JSONObject(raw.body().wholeText());
        if (root.optInt("code", -1) != 0) throw new IOException("番茄接口暂不可用");
        return root.getJSONObject("data");
    }

    static List<OnlineBookResult> search(OnlineHttpClient http, OnlineBookSource source, String keyword,
                                         OnlineDownloadCancelToken token) throws Exception {
        Map<String, OnlineBookResult> books = new LinkedHashMap<>();
        HttpUrl endpoint = HttpUrl.get(source.search.url);
        int offset = 0;
        for (int page = 0; page < 3; page++) {
            JSONObject response = null;
            for (String host : new String[]{endpoint.host(), "api-lf.fanqiesdk.com"}) {
                if (token != null) token.throwIfCancelled();
                String url = endpoint.newBuilder().host(host).addQueryParameter("aid", "1967")
                        .addQueryParameter("offset", String.valueOf(offset)).addQueryParameter("q", keyword)
                        .build().toString();
                try {
                    response = data(http.search(url, source, null, token));
                    if (response.optJSONArray("ret_data") == null) throw new IOException("搜索响应异常");
                    break;
                } catch (CancellationException cancelled) {
                    throw cancelled;
                } catch (Exception failure) {
                    if (host.equals(endpoint.host())) continue;
                    if (books.isEmpty()) throw new IOException("番茄搜索暂不可用，请稍后重试", failure);
                    return new ArrayList<>(books.values());
                }
            }
            JSONArray rows = response.getJSONArray("ret_data");
            int before = books.size();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                JSONArray nested = row.optJSONArray("book_data");
                if (nested != null) {
                    for (int j = 0; j < nested.length(); j++) add(books, nested.optJSONObject(j));
                } else {
                    add(books, row.optJSONObject("book_data") == null ? row : row.optJSONObject("book_data"));
                }
            }
            int next = response.optInt("offset", 0);
            if (!response.optBoolean("has_more") || next <= offset || books.size() == before) break;
            offset = next;
        }
        return new ArrayList<>(books.values());
    }

    private static void add(Map<String, OnlineBookResult> books, JSONObject row) {
        if (row == null) return;
        OnlineBookResult result = fromLink(row.optString("book_id"));
        if (result == null || books.containsKey(result.url)) return;
        result.bookName = OnlineBookResult.clean(row.optString("book_name", row.optString("title")));
        if (result.bookName.isEmpty()) return;
        result.author = OnlineBookResult.clean(row.optString("author"));
        result.category = row.optString("category");
        result.latestChapter = row.optString("last_chapter_title");
        result.lastUpdateTime = "";
        result.status = "";
        books.put(result.url, result);
    }

    // Parse the embedded JSON value only. The containing script is never executed.
    private static JSONObject state(Document page) throws Exception {
        for (Element script : page.select("script:not([src])")) {
            String js = script.data();
            Matcher start = STATE.matcher(js);
            if (start.find()) {
                Object value = new JSONTokener(js.substring(start.end())).nextValue();
                if (value instanceof JSONObject) return (JSONObject) value;
            }
        }
        throw new IOException("番茄网页没有返回作品数据，请稍后重试");
    }

    static void prepareDetail(Document detail, String url) throws Exception {
        JSONObject page = state(detail).getJSONObject("page");
        if (!url.equals(PAGE + page.optString("bookId")) || page.optString("bookName").trim().isEmpty()) {
            throw new IOException("番茄作品信息与链接不符");
        }
        // Normalize desktop and mobile templates for previews, downloads and origin updates.
        Element body = detail.body().empty();
        body.attr("data-count", page.optString("chapterTotal"));
        body.attr("data-cover", page.optString("thumbUrl", page.optString("thumbUri")));
        body.appendElement("h1").text(page.getString("bookName"));
        body.appendElement("span").addClass("author-name-text").text(page.optString("author"));
        body.appendElement("p").addClass("page-abstract-content").text(page.optString("abstract"));
        detail.head().appendElement("meta").attr("property", "og:novel:latest_chapter_name")
                .attr("content", page.optString("lastChapterTitle"));
    }

    static final class Catalog {
        final List<OnlineChapterRef> chapters = new ArrayList<>();
        int locked, frontMatter;
    }

    static Catalog catalog(OnlineHttpClient http, OnlineBookSource source, String url, Document detail,
                           OnlineDownloadCancelToken token) throws Exception {
        return catalog(http, source, url, detail, token, null);
    }

    static Catalog catalog(OnlineHttpClient http, OnlineBookSource source, String url, Document detail,
                           OnlineDownloadCancelToken token, FanqieWeb.Session session) throws Exception {
        String id = canonical(url).substring(PAGE.length());
        JSONObject directory;
        try {
            directory = data(http.get(DIRECTORY + id, source, token, 0, session));
        } catch (org.json.JSONException invalid) {
            throw new IOException("未能读取番茄目录，请在官网确认登录状态后重试");
        }
        JSONArray ids = directory.getJSONArray("allItemIds");
        String advertised = detail.body().attr("data-count");
        if (!advertised.isEmpty() && Integer.parseInt(advertised) > ids.length()) {
            throw new IOException("番茄目录少于作品标注的章数，请刷新重试");
        }
        Catalog result = parseCatalog(id, directory);
        for (OnlineChapterRef ref : result.chapters) ref.session = session;
        return result;
    }

    static Catalog parseCatalog(String bookId, JSONObject directory) throws Exception {
        JSONArray ids = directory.getJSONArray("allItemIds");
        JSONArray volumes = directory.getJSONArray("chapterListWithVolume");
        Set<String> seen = new HashSet<>();
        Catalog result = new Catalog();
        for (int i = 0; i < volumes.length(); i++) {
            JSONArray volume = volumes.getJSONArray(i);
            for (int j = 0; j < volume.length(); j++) {
                JSONObject item = volume.getJSONObject(j);
                String id = item.optString("itemId");
                String title = item.isNull("title") ? "" : item.optString("title").trim();
                if (title.isEmpty() || !id.matches("[0-9]{10,22}") ||
                        (item.has("realChapterOrder") && item.optInt("realChapterOrder", -1) != seen.size() + 1) ||
                        !id.equals(ids.optString(seen.size())) || !seen.add(id)) {
                    throw new IOException("番茄目录重复、乱序或缺章，请刷新重试");
                }
                if (!available(item)) {
                    result.locked++;
                } else if (result.chapters.isEmpty() && title.matches("版权信息页?|书封页|封面|书名页")) {
                    result.frontMatter++;
                } else {
                    OnlineChapterRef ref = new OnlineChapterRef();
                    ref.bookId = bookId;
                    ref.url = READER + id;
                    ref.title = title;
                    result.chapters.add(ref);
                }
            }
        }
        if (seen.size() != ids.length()) throw new IOException("番茄目录不完整，请重试");
        if (result.chapters.isEmpty()) throw new IOException("当前没有可读章节，请在番茄官网确认阅读权限");
        return result;
    }

    private static boolean available(JSONObject item) {
        return Boolean.FALSE.equals(item.opt("isChapterLock")) && item.optInt("needPay", -1) == 0
                && !restricted(item, "isPreview") && !restricted(item, "isTrial");
    }

    private static boolean restricted(JSONObject item, String key) {
        if (item.isNull(key)) return false;
        String flag = item.optString(key);
        return !"false".equalsIgnoreCase(flag) && !"0".equals(flag);
    }

    static String chapter(Document page, OnlineChapterRef ref) throws Exception {
        JSONObject chapter;
        try {
            chapter = state(page).getJSONObject("reader").getJSONObject("chapterData");
        } catch (org.json.JSONException invalid) {
            // Android JSON errors can contain the raw page, including account metadata.
            throw new IOException("番茄未返回有效章节，请在官网确认阅读权限后重试");
        }
        if (!ref.url.equals(READER + chapter.optString("itemId")) ||
                !chapter.optString("bookId").equals(ref.bookId) || !ref.title.equals(chapter.optString("title").trim())) {
            throw new IOException("番茄返回了不同章节，请刷新目录：" + ref.title);
        }
        if (!available(chapter)) throw new IOException("章节已锁定或仅供试读：" + ref.title
                + (ref.session == null ? "" : "，请确认番茄登录状态和阅读权限"));
        Document html = Jsoup.parse(chapter.isNull("content") ? "" : chapter.getString("content"));
        html.select("script,style,noscript").remove();
        for (Element image : html.select("img")) {
            String glyph = imageGlyph(image.attr("src"));
            if (glyph != null) image.replaceWith(new org.jsoup.nodes.TextNode(glyph));
            else image.remove();
        }
        // Keep inline text and line breaks even in nested or malformed publication markup.
        html.select("p,div,section,h1,h2,h3,li,blockquote").forEach(e -> e.after("\n"));
        String body = unicode(html.body().wholeText()).replace('\u00a0', ' ')
                .replaceAll("[\\t \\r]*\\n[\\s　]*", "\n\n").trim();
        int words = chapter.optInt("chapterWordNumber", 0);
        int length = body.replaceAll("[\\s　]", "").length();
        // The web reader may append a separate ellipsis beyond the advertised text.
        if (words > 0 && length == words + 3 && body.endsWith("\n\n...")) {
            body = body.substring(0, body.length() - 5).trim();
            length -= 3;
        }
        if (length == 0 || length + Math.max(8, words / 10) < words ||
                body.contains("打开番茄小说APP") || body.contains("本章未完，请点击下一页")) {
            throw new IOException("正文为空或疑似截断，未保存：" + ref.title);
        }
        return ref.title + "\n\n" + body;
    }

    // These inline glyphs are identified by stable asset IDs, not expiring signed URLs.
    // Unknown/unencoded shapes keep an explicit transcription rather than a guessed character.
    private static final Pattern ASSET = Pattern.compile("/novel-pic/([0-9a-f]{32})(?:[~.?]|$)");
    private static String imageGlyph(String src) {
        Matcher m = ASSET.matcher(src);
        if (!m.find()) return null;
        switch (m.group(1)) {
            case "17545bf43c11185ce69ebb516db74816": return "𡤫";
            case "09a2a4aa965fcc805cdc2f3cb3895267": return "𤝛";
            case "aff291ed626f9d87a19cf4cccc602569": return "𤟹";
            case "f0ee8ab796d23e59587ea3d912d833b4": return "𠺗";
            case "f56414e4440d025413aafad8cfd9db90": return "〔矢及〕";
            case "aad03521991526745dcdb15505655a0c":
            case "bf56d0e83e5260d42e7d172e49bafd5c": return "兜";
            case "3679c9a80ef51363c44193863cba8fc1": return "𤜱";
            case "b2c1bee281970ae0c4e7c3bb52d09831": return "𦩅";
            case "9e5ac554fd5329acdcc4c1afb1c409b7": return "𦪀";
            default: return null;
        }
    }

    // Transcribed from the public web font dc027189e0ba4cd, U+E3E8..U+E55B.
    // '_' denotes an unassigned position, not a literal underscore.
    private static final String GLYPHS =
            "D在主特家军然表场4要只v和_6别还g现" +
            "儿岁__此象月3出战工相o男直失世F都平" +
            "文什VO将真T那当_会立些u是十张学气大" +
            "爱两命全后东性通被1它乐接而感车山公了常" +
            "以何可话先pi叫轻M士w着变尔快l个说少" +
            "色里安花远7难师放t报认面道S_克地度I" +
            "好机U民写把万同水新没书电吃像斯5为y白" +
            "几日教看但第加候作上拉住有法r事应位利你" +
            "声身国问马女他Y比父xAHNsX边美对所" +
            "金活回意到z从j知又内因点Q三定8Rb正" +
            "或夫向德听更_得告并本q过记L让打f人就" +
            "者去原满体做经K走如孩cG给使物_最笑部" +
            "_员等受k行一条果动光门头见往自解成处天" +
            "能于名其发总母的死手入路进心来h时力多开" +
            "已许d至由很界n小与Z想代么分生口再妈望" +
            "次西风种带J_实情才这_E我神格长觉间年" +
            "眼无不亲关结0友信下却重己老2音字m呢明" +
            "之前高PB目太e9起稜她也W用方子英每理" +
            "便四数期中C外样a海们任";

    static String unicode(String text) throws IOException {
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\ue82f') c = '㳠'; // Legacy GBK private-use form found in 西游记.
            if (c >= '\ue000' && c <= '\uf8ff') {
                int index = c - 0xe3e8;
                if (index < 0 || index >= GLYPHS.length() || GLYPHS.charAt(index) == '_') {
                    throw new IOException("番茄正文字体包含未知字符，未写入乱码");
                }
                c = GLYPHS.charAt(index);
            }
            if (c == '\ufffd' || c == 0) throw new IOException("正文编码异常，未保存");
            result.append(c);
        }
        return result.toString();
    }
}
