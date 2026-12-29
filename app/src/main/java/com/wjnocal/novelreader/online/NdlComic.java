package com.wjnocal.novelreader.online;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.wjnocal.novelreader.online.ComicSource.Chapter;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import com.wjnocal.novelreader.online.ComicSource.SearchPage;

import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** NDL Search + IIIF 2 public-domain pilot. A catalog hit alone is not a readable volume. */
final class NdlComic {
    private static final String SITE = "https://dl.ndl.go.jp";
    private static final String SAMPLE = "851660";
    private static final String API = SITE + "/api/iiif/";
    private static final Pattern LINK = Pattern.compile("https://dl\\.ndl\\.go\\.jp/pid/([1-9][0-9]{1,13})/?");
    private static final int COUNT = 5;
    private static final Object GATE = new Object();
    private final RuleComicSource source;
    private Volume cached;

    static final class Volume {
        final Manga book;
        final List<String> pages;
        Volume(Manga book, List<String> pages) {
            this.book = book;
            this.pages = pages;
        }
    }

    NdlComic(RuleComicSource source) {
        this.source = source;
    }

    private static String pid(String raw) throws IOException {
        ComicRule.require(raw.matches("[1-9][0-9]{1,13}"), "NDL 馆藏编号无效");
        return raw;
    }

    private byte[] get(String url) throws IOException {
        // Keep catalog and verification requests serial across searches and reader instances.
        synchronized (GATE) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            return source.get(url);
        }
    }

    void probe() throws IOException {
        readManifest(SAMPLE, get(API + SAMPLE + "/manifest.json"));
    }

    private static String text(Element item, String tag) {
        Element first = item.getElementsByTag(tag).first();
        return first == null ? "" : first.text();
    }

    SearchPage find(String term, int page) throws IOException {
        if (term.isEmpty() || term.matches("[1-9][0-9]{1,13}")) {
            if (page > 0) return new SearchPage(Collections.emptyList(), "");
            return new SearchPage(Collections.singletonList(detail(term.isEmpty() ? SAMPLE : term)), "");
        }
        ComicRule.require(term.length() <= 160, "馆藏搜索词过长");
        HttpUrl.Builder request = ComicPublicHttp.checked(source.rule.origin + source.rule.catalogPath)
                .newBuilder().addQueryParameter("cnt", String.valueOf(COUNT))
                .addQueryParameter("title", term.replace("北斋漫画", "北斎漫画"))
                .addQueryParameter("dpid", "ndl-dl");
        if (page > 0) request.addQueryParameter("idx", String.valueOf(page * COUNT + 1));
        String xml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(get(request.build().toString()))).toString();
        Element rss = Jsoup.parse(xml, "", Parser.xmlParser());
        ComicRule.require(rss.getElementsByTag("channel").size() == 1, "馆藏检索解析失败");
        List<Element> records = rss.getElementsByTag("item");
        Set<String> seen = new HashSet<>();
        List<Manga> books = new ArrayList<>();
        for (Element record : records) {
            if (books.size() >= COUNT) break;
            String title = text(record,"title");
            if (title.isEmpty() || title.length() > 512) continue;
            for (Element entry : record.getElementsByTag("rdfs:seeAlso")) {
                Matcher link = LINK.matcher(entry.attr("rdf:resource"));
                if (!link.matches() || !seen.add(link.group(1))) continue;
                Manga m = source.work(link.group(1));
                m.title = m.original = title;
                m.webUrl = SITE + "/pid/" + m.id;
                m.author = text(record,"author");
                m.languages.add("ja");
                m.note = "NDL Search · 待核实公开范围";
                books.add(m);
                break;
            }
        }
        String total = text(rss,"openSearch:totalResults");
        boolean more = total.matches("[0-9]{1,12}") ? Long.parseLong(total) > (page + 1L) * COUNT
                : records.size() == COUNT;
        return new SearchPage(books, more && !records.isEmpty() ? String.valueOf(page+1) : "");
    }

    private static String metadata(JSONArray rows, String name) throws IOException {
        for (int i = 0; i < rows.length(); i++) {
            JSONObject record = rows.optJSONObject(i);
            if (record != null && name.equals(record.optString("label")))
                return MappedComic.scalar(record.opt("value"));
        }
        return "";
    }

    Volume readManifest(String id, byte[] bytes) throws IOException {
        JSONObject manifest = ComicRule.strictObject(bytes);
        String base = API + pid(id) + "/";
        String error = "暂未核实公开的馆藏画面，请在原站查看";
        ComicRule.require((base + "manifest.json").equals(manifest.optString("@id"))
                && "sc:Manifest".equals(manifest.optString("@type")), error);
        JSONArray metadata = manifest.optJSONArray("metadata");
        ComicRule.require(metadata != null && "PDM".equalsIgnoreCase(metadata(metadata,"Access Restrictions")),
                "该馆藏未明确标注公共领域，请在原站查看");
        Object canvases = MappedComic.pointer(manifest,"/sequences/0/canvases");
        ComicRule.require(canvases instanceof JSONArray, error);
        JSONArray list = (JSONArray)canvases;
        ComicRule.require(list.length() > 0 && list.length() <= 2000, error);
        List<String> pages = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String thumbnail = "";
        for (int i = 0; i < list.length(); i++) {
            Object canvas = list.opt(i);
            String service = MappedComic.scalar(MappedComic.pointer(canvas,"/images/0/resource/service/@id"));
            ComicRule.require(service.startsWith(base) && service.substring(base.length()).matches("R[0-9]{1,12}")
                    && seen.add(service), error);
            pages.add(service + "/full/1600,/0/default.jpg");
            if (i == 0) thumbnail = service + "/full/480,/0/default.jpg";
        }
        Manga m = source.work(id);
        m.title = m.original = MappedComic.scalar(manifest.opt("label"));
        ComicRule.require(!m.title.isEmpty() && m.title.length() <= 512, error);
        m.author = metadata(metadata, "Creator");
        m.year = metadata(metadata, "Publication Date (W3CDTF fortmat)");
        m.description = "公开馆藏 · " + pages.size() + " 幅 · Public Domain Mark\n" + source.attribution();
        m.webUrl = SITE + "/pid/" + id;
        m.coverUrl = thumbnail;
        m.languages.add("ja");
        m.pageCount = pages.size();
        return new Volume(m, Collections.unmodifiableList(pages));
    }

    private synchronized Volume volume(String id) throws IOException {
        if (cached != null && cached.book.id.equals(id)) return cached;
        Volume v = readManifest(id, get(API + pid(id) + "/manifest.json"));
        byte[] bytes = get(v.book.coverUrl);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        ComicRule.require(bounds.outWidth > 0 && bounds.outHeight > 0 &&
                (long)bounds.outWidth * bounds.outHeight <= 2_000_000L, "馆藏预览图无法读取");
        Bitmap sample = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        ComicRule.require(sample != null, "馆藏预览图无法解码");
        sample.recycle();
        v.book.verified = v.book.catalogChecked = true;
        cached = v;
        return v;
    }

    Manga detail(String id) throws IOException { return volume(id).book; }

    List<Chapter> directory(String id) throws IOException {
        Manga m = detail(id);
        Chapter c = new Chapter();
        c.id = id;
        c.title = m.title;
        c.language = "ja";
        c.volume = c.number = "";
        c.pageCount = m.pageCount;
        return Collections.singletonList(c);
    }

    List<String> pages(String id) throws IOException { return volume(id).pages; }
}
