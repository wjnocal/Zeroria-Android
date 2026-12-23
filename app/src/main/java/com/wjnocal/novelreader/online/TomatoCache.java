package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.online.OnlineBookClient.OnlineChapterRef;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read Tomato's journal, never its lossy rendered EPUB. Body memory is bounded to one record. */
final class TomatoCache {
    static final String SOURCE = "tomato";
    static final class Result {
        final List<OnlineChapterRef> toc = new ArrayList<>();
        final List<File> files = new ArrayList<>();
        int images;
    }

    static File checked(File stage, String name) throws IOException {
        File file = new File(stage.getCanonicalFile(), name);
        if (!file.getCanonicalFile().equals(file)) throw new IOException("缓存路径异常");
        return file;
    }

    static Result read(File stage, String id, int total, int sample, File destination,
                       OnlineDownloadCancelToken token) throws Exception {
        return read(stage, id, total, sample, destination, token, new DownloadText(false, DownloadText.Script.ORIGINAL));
    }

    static Result read(File stage, String id, int total, int sample, File destination,
                       OnlineDownloadCancelToken token, DownloadText textOptions) throws Exception {
        if (!id.matches("[0-9]{10,22}") || sample < 0 || sample > total || total <= 0)
            throw new IOException("无效作品编号或目录范围");
        File directory = checked(stage,"tomato-novel-downloader/dir_cache/" + id + ".json");
        if (!directory.isFile() || directory.length() > 16 * 1024 * 1024)
            throw new IOException("Tomato 尚未生成有效目录，未导入");
        StringBuilder json = new StringBuilder();
        try (BufferedReader reader = reader(directory)) {
            char[] buffer = new char[8192];
            for (int n; (n = reader.read(buffer)) != -1;) json.append(buffer,0,n);
        }
        JSONObject data = new JSONObject(json.toString()).getJSONObject("data");
        JSONArray ids = data.getJSONArray("allItemIds");
        JSONArray volumes = data.getJSONArray("chapterListWithVolume");
        if (ids.length() != total) throw new IOException("作品目录与预览不一致");
        Result result = new Result();
        Map<String,Integer> positions = new HashMap<>();
        Set<String> seen = new HashSet<>();
        int number = 0;
        for (int i = 0; i < volumes.length(); i++) {
            JSONArray volume = volumes.getJSONArray(i);
            for (int j = 0; j < volume.length(); j++) {
                JSONObject entry = volume.getJSONObject(j);
                String key = entry.getString("itemId");
                String title = entry.getString("title").trim();
                if (!key.matches("[0-9]{10,22}") || !seen.add(key) || title.isEmpty()
                        || !key.equals(ids.optString(number)) || entry.optInt("realChapterOrder",number+1) != number+1)
                    throw new IOException("目录缺章、重复或顺序异常");
                number++;
                if (sample != 0 && number != sample) continue;
                OnlineChapterRef ref = new OnlineChapterRef();
                ref.title = title;
                ref.bookId = id;
                ref.url = "https://fanqienovel.com/reader/" + key;
                int index = result.toc.size();
                positions.put(key,index);
                result.toc.add(ref);
                result.files.add(new File(destination,String.format(Locale.ROOT,"%04d.txt",index)));
            }
        }
        if (number != total) throw new IOException("Tomato 分卷目录不完整");
        File journal = checked(stage,id+"/downloaded_chapters.jsonl");
        if (!journal.isFile()) throw new IOException("没有原始缓存，拒绝导入可能缺段的文件");
        try (BufferedReader input = reader(journal)) {
            for (String line; (line = input.readLine()) != null;) {
                token.throwIfCancelled();
                if (line.trim().isEmpty()) continue;
                JSONObject record = new JSONObject(line);
                String key = record.getString("id");
                Integer index = positions.remove(key);
                if (index == null) throw new IOException("缓存含错误或重复的章节");
                OnlineChapterRef ref = result.toc.get(index);
                if (!ref.title.equals(record.getString("title").trim()) || record.isNull("content"))
                    throw new IOException("缓存标题不匹配或正文缺失：" + ref.title);
                String body = text(record.getString("content"),ref.title,result);
                try (Writer out = new OutputStreamWriter(new FileOutputStream(result.files.get(index)),StandardCharsets.UTF_8)) {
                    out.write(ref.title + "\n\n");
                    out.write(textOptions.body(SOURCE, body));
                }
            }
        }
        if (!positions.isEmpty()) throw new IOException("原始缓存缺少 "+positions.size()+" 章，未入库");
        return result;
    }

    private static BufferedReader reader(File file) throws IOException {
        return new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8.newDecoder()));
    }

    static String text(String html, String title, Result stats) throws IOException {
        Document doc = Jsoup.parseBodyFragment(html);
        Element body = doc.body();
        body.select("script,style,noscript,nav").remove();
        Element heading = body.selectFirst("h1");
        if (heading != null && (heading.hasClass("chapterTitle") || heading.hasClass("cpTitle")
                || heading.text().trim().equals(title))) heading.remove();
        for (Element image : body.select("img")) {
            String replacement = glyph(image.attr("src"));
            if (replacement == null) {
                String alt = image.attr("alt").trim();
                replacement = alt.isEmpty() ? "〔插图〕" : "〔"+alt+"〕";
                stats.images++;
            }
            image.replaceWith(new TextNode(replacement));
        }
        // Keep direct text nodes, nested blk/span and text on both sides of an image.
        for (Element e : body.select("p,div,li,blockquote,section,h1,h2,h3,hr")) e.after("\n");
        String value = body.wholeText().replace('\u00a0',' ')
                .replaceAll("[\\t ]*\\r?\\n[\\s　]*","\n\n").trim()
                .replace("滴\ue82f","滴㳠").replace("菩提萨\ue485","菩提萨埵");
        if (value.replace("〔插图〕","").trim().isEmpty() || value.equals(title)
                || value.contains("打开番茄小说APP") || value.contains("本章未完，请点击下一页"))
            throw new IOException("无可读正文："+title);
        for (int i=0;i<value.length();) {
            int cp = value.codePointAt(i);
            if (Character.getType(cp)==Character.PRIVATE_USE || Character.getType(cp)==Character.SURROGATE
                    || cp==0xfffd || (cp<32 && cp!='\t' && cp!='\n' && cp!='\r'))
                throw new IOException("存在未识别的字符，未导入："+title);
            i+=Character.charCount(cp);
        }
        return value;
    }

    // These inline glyphs are identified by stable asset IDs, not expiring signed URLs.
    // Unknown/unencoded shapes keep an explicit transcription rather than a guessed character.
    private static final Pattern ASSET = Pattern.compile("/novel-pic/([0-9a-f]{32})(?:[~.?]|$)");
    static String glyph(String src) {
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
}
