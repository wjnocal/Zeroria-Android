package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.online.ComicSource.Chapter;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import com.wjnocal.novelreader.online.ComicSource.SearchPage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;

/** The author's episodes.json covers one series. Search that series locally. */
final class PepperComic {
    private static final String WORK = "peppercarrot";
    private static final Pattern NAME = Pattern.compile("ep([0-9]{2,4})_[-0-9a-zA-Z_]{1,160}");
    private static final String PREFIX = "https://www.peppercarrot.com/0_sources/";
    private final RuleComicSource source;
    private final ComicRule rule;
    private Map<Integer, Episode> episodes;

    PepperComic(RuleComicSource source) {
        this.source = source;
        rule = source.rule;
    }

    private static final class Episode {
        final String number, folder;
        final int last;
        final List<String> languages = new ArrayList<>();
        Episode(String number, String folder, int last) {
            this.number = number;
            this.folder = folder;
            this.last = last;
        }
        String stem(String language) {
            return PREFIX + folder + "/low-res/" + language + "_Pepper-and-Carrot_by-David-Revoy_E" + number;
        }
    }

    private Object mapped(Object item, String field) {
        return MappedComic.pointer(item, rule.fields.get(field));
    }

    private synchronized Map<Integer,Episode> index() throws IOException {
        if (episodes != null) return episodes;
        Map<Integer,Episode> catalog = new TreeMap<>();
        Object value = ComicWireJson.read(source.get(rule.origin + rule.catalogPath));
        String error = "连载目录解析失败，请检查规则";
        ComicRule.require(value instanceof JSONArray, error);
        JSONArray entries = (JSONArray)value;
        ComicRule.require(entries.length() > 0 && entries.length() <= 1000, error);
        for (int i = 0; i < entries.length(); i++) {
            Object row = entries.opt(i);
            String name = MappedComic.scalar(mapped(row, "episode"));
            Matcher m = NAME.matcher(name);
            ComicRule.require(m.matches(), error);
            Object last = mapped(row,"lastPageInclusive");
            Object languages = mapped(row,"languages");
            ComicRule.require(last instanceof Integer && (Integer)last >= 0 && (Integer)last <= 999
                    && languages instanceof JSONArray, error);
            Episode item = new Episode(m.group(1), name, (Integer)last);
            JSONArray codes = (JSONArray)languages;
            for (int j = 0; j < codes.length(); j++) item.languages.add(codes.optString(j, ""));
            ComicRule.require(catalog.put(Integer.parseInt(item.number), item) == null, "目录含重复集号");
        }
        episodes = catalog;
        return episodes;
    }

    private String language(Episode item) {
        for (String pref : new String[]{"zh-Hans", "zh-Hant", "en", "ja", "fr"}) {
            String code = rule.languageMap.get(pref);
            if (code != null && item.languages.contains(code)) return code;
        }
        return "";
    }

    private String tag(String code) {
        if (code.equals(rule.languageMap.get("zh-Hans"))) return "zh";
        if (code.equals(rule.languageMap.get("zh-Hant"))) return "zh-hk";
        return code;
    }

    SearchPage find(String term, int page) throws IOException {
        String query = term.toLowerCase(Locale.ROOT).replaceAll("[\\s&＆·与和]", "");
        if (page != 0 || !("小辣椒萝卜头".contains(query) || "小辣椒蘿蔔頭".contains(query)
                || "peppercarrot".contains(query) || "davidrevoy".contains(query)))
            return new SearchPage(Collections.emptyList(), "");
        return new SearchPage(Collections.singletonList(detail(WORK)), "");
    }

    Manga detail(String work) throws IOException {
        ComicRule.require(WORK.equals(work), "连载编号无效");
        Manga m = source.work(work);
        m.original = "Pepper&Carrot";
        m.title = m.zhTitle = "小辣椒与萝卜头";
        m.aliases.add(m.original);
        m.author = "David Revoy";
        m.chineseTitle = m.chineseSummary = true;
        m.webUrl = rule.origin + "/cn/webcomics/index.html";
        m.description = "女巫小辣椒和猫咪萝卜头的魔法冒险。目录优先选择中文译本。\n\n" + source.attribution();
        m.note = "CC BY 4.0";
        m.languages.add("zh");
        m.coverUrl = PREFIX + "ep01_Potion-of-Flight/low-res/cn_Pepper-and-Carrot_by-David-Revoy_E01.jpg";
        return m;
    }

    List<Chapter> directory(String work) throws IOException {
        ComicRule.require(WORK.equals(work), "连载编号无效");
        List<Chapter> result = new ArrayList<>();
        for (Episode episode : index().values()) {
            String language = language(episode);
            if (language.isEmpty()) continue;
            Chapter c = new Chapter();
            c.id = "ep" + episode.number + ":" + language;
            c.number = c.volume = "";
            c.title = "第 " + Integer.parseInt(episode.number) + " 集";
            c.language = tag(language);
            c.group = "Pepper&Carrot";
            c.pageCount = episode.last + 1;
            result.add(c);
        }
        ComicRule.require(!result.isEmpty(), "没有匹配语言的章节");
        return result;
    }

    List<String> pages(String id) throws IOException {
        ComicRule.require(id.matches("ep[0-9]{2,4}:[a-z]{2,5}"), "连载章节编号无效");
        int split = id.indexOf(':');
        String code = id.substring(split + 1);
        Episode item = index().get(Integer.parseInt(id.substring(2, split)));
        ComicRule.require(item != null && item.languages.contains(code), "本集或原有译本暂不可用");
        List<String> pages = new ArrayList<>();
        // total_pages is the last zero-based page number. P00 is not the standalone cover.
        for (int page = 0; page <= item.last; page++)
            pages.add(item.stem(code) + "P" + (page < 10 ? "0" : "") + page + ".jpg");
        return pages;
    }

    File image(String url, File file) throws IOException {
        ComicRule.require(url.startsWith(PREFIX) && url.matches(
                "https://www\\.peppercarrot\\.com/0_sources/ep[0-9]{2,4}_[-0-9a-zA-Z_]{1,160}/low-res/"
                + "[a-z]{2,5}_Pepper-and-Carrot_by-David-Revoy_E[0-9]{2,4}(P[0-9]{2,3})?\\.jpg"),
                "连载图片地址无效");
        try {
            return source.fetchImage(url, file);
        } catch (ComicPublicHttp.Failure e) {
            if (e.status != 404) throw e;
            return source.fetchImage(url.substring(0, url.length() - 3) + "gif", file);
        }
    }
}
