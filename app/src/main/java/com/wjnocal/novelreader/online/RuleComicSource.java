package com.wjnocal.novelreader.online;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.Set;

/** A reader keeps its starting rule snapshot even if a later update is accepted. */
public final class RuleComicSource implements ComicSource {
    interface Fetch { byte[] get(String url, Set<String> hosts, int maxBytes) throws IOException; }

    private static final LinkedHashMap<String,Long> LAST_CALL = new LinkedHashMap<>();
    final ComicRule rule;
    private final String key;
    private final Fetch fetch;
    private final ComicVpn vpn;
    private final MappedComic mapped;
    private final PepperComic pepper;
    private final NdlComic ndl;
    private Manga current;

    public RuleComicSource(String sourceKey, ComicRule rule) {
        this(sourceKey, rule, null);
    }

    public ComicRule snapshot() { return rule; }

    // Keys of local and subscribed rules always belong to a separate namespace.
    // Checking the adapter also rejects user-defined JSON/HTML with a copied ID.
    static boolean fixedOrigin(String key, ComicRule rule) {
        return rule.id.equals(key) && (
                "peppercarrot".equals(key) && ComicRule.PEPPER.equals(rule.adapter)
                || "xkcd".equals(key) && ComicRule.XKCD.equals(rule.adapter)
                || "ndl".equals(key) && ComicRule.NDL.equals(rule.adapter));
    }

    RuleComicSource(String sourceKey, ComicRule rule, Fetch fetch) {
        this(sourceKey, rule, fetch, null);
    }

    RuleComicSource(String sourceKey, ComicRule rule, Fetch fetch, ComicVpn vpn) {
        this.key = sourceKey;
        this.rule = rule;
        this.fetch = fetch;
        this.vpn = vpn;
        mapped = new MappedComic(this);
        pepper = ComicRule.PEPPER.equals(rule.adapter) ? new PepperComic(this) : null;
        ndl = ComicRule.NDL.equals(rule.adapter) ? new NdlComic(this) : null;
    }

    public String attribution() { return rule.attribution(); }
    public int ruleVersion() { return rule.version; }
    public boolean allowsOffline() {
        return pepper != null && "peppercarrot".equals(key) && key.equals(rule.id);
    }

    // Shared across readers of the same source. Waiting for one site never blocks another.
    void pace() throws InterruptedIOException {
        while (!Thread.currentThread().isInterrupted()) {
            long delay;
            synchronized (LAST_CALL) {
                long now = System.nanoTime();
                Long prior = LAST_CALL.get(key);
                delay = prior == null ? 0 : TimeUnit.MILLISECONDS.toNanos(rule.minIntervalMs) - (now - prior);
                if (delay <= 0) {
                    LAST_CALL.remove(key);
                    LAST_CALL.put(key, now);
                    if (LAST_CALL.size() > 512) LAST_CALL.remove(LAST_CALL.keySet().iterator().next());
                    return;
                }
            }
            try {
                TimeUnit.NANOSECONDS.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        throw new InterruptedIOException();
    }

    // The package-private injection point supplies bytes in tests only. Hosts are always checked.
    byte[] get(String url) throws IOException {
        Set<String> hosts = rule.siteHosts;
        ComicPublicHttp.allowed(url, hosts);
        if (fetch != null) return fetch.get(url, hosts, 2 << 20);
        pace();
        return ComicPublicHttp.get(url, hosts, 2 << 20, fixedOrigin(key, rule), vpn);
    }

    Manga work(String id) {
        Manga m = new Manga();
        m.source = key;
        m.id = id;
        m.title = m.author = m.description = m.webUrl = m.coverUrl = "";
        return m;
    }

    public void probe() throws IOException {
        switch (rule.adapter) {
            case ComicRule.XKCD: xkcd(""); break;
            case ComicRule.PEPPER: pepper.directory("peppercarrot"); break;
            case ComicRule.NDL: ndl.probe(); break;
            default: get(rule.origin + rule.probePath);
        }
    }

    private static void number(String id) throws IOException {
        ComicRule.require(id.matches("[1-9][0-9]{0,6}"), "无效期号");
    }

    private String picture(String raw) throws IOException {
        okhttp3.HttpUrl url = ComicPublicHttp.allowed(raw, rule.imageHosts);
        ComicRule.require(url.encodedPath().startsWith("/comics/"), "此期请在 xkcd 原站阅读");
        return url.toString();
    }

    private String field(JSONObject o, String key) throws IOException {
        return MappedComic.scalar(MappedComic.pointer(o, rule.fields.get(key)));
    }

    private Manga xkcd(String id) throws IOException {
        if (!id.isEmpty()) number(id);
        if (current != null && id.equals(current.id)) return current;
        String path = rule.catalogPath.replace("{work}", id);
        if (path.startsWith("//")) path = path.substring(1);
        JSONObject data = ComicRule.strictObject(get(rule.origin + path));
        String actual = field(data, "id");
        number(actual);
        ComicRule.require(id.isEmpty() || actual.equals(id), "期号不匹配");
        Manga m = work(actual);
        String title = field(data, "title");
        ComicRule.require(!title.isEmpty(), "缺少标题");
        m.title = "#" + actual + " · " + title;
        m.author = "Randall Munroe";
        m.description = field(data, "description");
        m.webUrl = rule.origin + "/" + actual + "/";
        m.coverUrl = picture(field(data, "cover"));
        m.year = field(data, "year");
        m.languages.add("en");
        m.pageCount = 1;
        current = m;
        return m;
    }

    @Override public List<Manga> find(String keyword, int page, String feed) throws IOException {
        return findPage(keyword, page, feed, "").items;
    }

    @Override public SearchPage findPage(String keyword, int page, String feed, String cursor) throws IOException {
        ComicRule.require(page >= 0 && page <= 10000, "页码超出范围");
        String term = keyword.trim();
        switch (rule.adapter) {
            case ComicRule.NDL: return ndl.find(term, page);
            case ComicRule.PEPPER: return pepper.find(term, page);
            case ComicRule.XKCD:
                if (page != 0 || !term.isEmpty() && !term.matches("[1-9][0-9]{0,6}"))
                    return new SearchPage(Collections.emptyList(), "");
                return new SearchPage(Collections.singletonList(xkcd(term)), "");
            default: return mapped.findPage(term, page, cursor == null ? "" : cursor);
        }
    }

    @Override public Manga detail(String id) throws IOException {
        switch (rule.adapter) {
            case ComicRule.XKCD: return xkcd(id);
            case ComicRule.PEPPER: return pepper.detail(id);
            case ComicRule.NDL: return ndl.detail(id);
            default: return mapped.detail(id);
        }
    }

    @Override public List<Chapter> directory(String id) throws IOException {
        switch (rule.adapter) {
            case ComicRule.XKCD:
                Chapter c = new Chapter();
                c.id = xkcd(id).id;
                c.title = "第 " + c.id + " 期";
                c.volume = c.number = "";
                c.language = "en";
                c.pageCount = 1;
                return Collections.singletonList(c);
            case ComicRule.PEPPER: return pepper.directory(id);
            case ComicRule.NDL: return ndl.directory(id);
            default: return mapped.directory(id);
        }
    }

    @Override public List<String> pages(String chapter) throws IOException {
        switch (rule.adapter) {
            case ComicRule.XKCD: return Collections.singletonList(xkcd(chapter).coverUrl);
            case ComicRule.PEPPER: return pepper.pages(chapter);
            case ComicRule.NDL: return ndl.pages(chapter);
            default: return mapped.pages(chapter);
        }
    }

    @Override public File image(String url, File target) throws IOException {
        if (pepper != null) return pepper.image(url, target);
        if (ComicRule.XKCD.equals(rule.adapter)) url = picture(url);
        return fetchImage(url, target);
    }

    File fetchImage(String url, File target) throws IOException {
        ComicPublicHttp.allowed(url, rule.imageHosts);
        if (fetch == null && (!target.isFile() || target.length() == 0)) pace();
        return ComicPublicHttp.image(url, rule.imageHosts, target, fixedOrigin(key, rule), fetch, vpn);
    }
}
