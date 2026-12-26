package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One settings snapshot per download. Cache entries and chapter identities stay in the source script. */
public final class DownloadText {
    public enum Script {
        ORIGINAL("保持原文"), SIMPLIFIED("转为简体"), TRADITIONAL("转为繁体");
        public final String label;
        Script(String label) { this.label = label; }
    }

    public final boolean filter;
    public final Script script;

    public DownloadText(boolean filter, Script script) {
        this.filter = filter;
        this.script = script;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("download_text", Context.MODE_PRIVATE);
    }

    public static DownloadText current(Context context) {
        if (context == null) return new DownloadText(true, Script.ORIGINAL);
        SharedPreferences settings = prefs(context);
        int index = settings.getInt("script", 0);
        return new DownloadText(settings.getBoolean("filter", true),
                Build.VERSION.SDK_INT >= 29 && index >= 0 && index < Script.values().length
                        ? Script.values()[index] : Script.ORIGINAL);
    }

    public void save(Context context) {
        prefs(context).edit().putBoolean("filter", filter).putInt("script", script.ordinal()).apply();
    }

    // Keep interrupted downloads consistent even if the user changes the global defaults.
    static DownloadText forDownload(File directory, boolean resume, DownloadText current) throws IOException {
        File snapshot = new File(directory, ".download-text");
        if (!resume) {
            try (FileOutputStream out = new FileOutputStream(snapshot)) {
                out.write(current.filter ? 1 : 0);
                out.write(current.script.ordinal());
            }
            return current;
        }
        if (!snapshot.exists()) return new DownloadText(false, Script.ORIGINAL); // legacy queue
        try (FileInputStream in = new FileInputStream(snapshot)) {
            int filter = in.read(), index = in.read();
            if (filter < 0 || filter > 1 || index < 0 || index >= Script.values().length)
                throw new IOException("下载的正文设置已损坏");
            return new DownloadText(filter == 1, Script.values()[index]);
        }
    }

    String chapter(String sourceId, String content) throws IOException {
        int split = content.indexOf("\n\n");
        if (split < 0) throw new IOException("章节缺少正文");
        return content.substring(0, split + 2) + body(sourceId, content.substring(split + 2));
    }

    String body(String sourceId, String text) throws IOException {
        if (filter && !FanqieSource.ID.equals(sourceId) && !TomatoCache.SOURCE.equals(sourceId))
            text = clean(text);
        if (text.trim().isEmpty()) throw new IOException("清洗后正文为空，请检查书源或关闭去广告");
        if (script == Script.ORIGINAL) return text;
        if (Build.VERSION.SDK_INT < 29) throw new IOException("当前系统不支持简繁转换");
        return Converter.convert(text, script);
    }

    static String display(String value,int script) {
        if (value==null || script==0 || Build.VERSION.SDK_INT<29) return value;
        try { return Converter.convert(value, Script.values()[script]); }
        catch (RuntimeException unsupported) { return value; }
    }

    @androidx.annotation.RequiresApi(29)
    private static class Converter {
        private static final ThreadLocal<android.icu.text.Transliterator> SIMPLE = new ThreadLocal<>();
        private static final ThreadLocal<android.icu.text.Transliterator> TRAD = new ThreadLocal<>();

        static String convert(String text, Script script) {
            boolean simplify = script == Script.SIMPLIFIED;
            ThreadLocal<android.icu.text.Transliterator> local = simplify ? SIMPLE : TRAD;
            android.icu.text.Transliterator converter = local.get();
            if (converter == null) {
                converter = android.icu.text.Transliterator.getInstance(simplify ? "Hant-Hans" : "Hans-Hant");
                local.set(converter);
            }
            return converter.transliterate(text);
        }
    }

    private static final Pattern CUE = Pattern.compile(
            "(?:请|請)?(?:牢记本站|記住本站|记住本站|收藏本站|收藏本书|收藏本書|记住本书|記住本書|"
            + "一秒记住|一秒記住|最新网址|最新網址|本站地址|本站网址|本站網址|本书首发于|本書首發於|"
            + "本书来自|本書來自|更多精彩小说|更多精彩小說|无弹窗阅读|無彈窗閱讀|"
            + "最快更新|免费阅读|免費閱讀|投稿邮箱|联系邮箱|纠错邮箱|举报邮箱|广告联系|廣告聯繫)");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)(?:[a-z0-9._%+-]++@)?(?:[a-z0-9-]{1,63}\\.){1,5}(?:com|net|org|cn|cc|io|me|xyz|top|vip|info|co|tv|la|tw|hk|app)(?![a-z0-9])");
    private static final Pattern GAP = Pattern.compile("[\\s　·•_\\-]*[.。．点點][\\s　·•_\\-]*");
    private static final Pattern QUOTE = Pattern.compile("[“”「」『』‘’\"？?]");

    static String clean(String text) {
        StringBuilder result = new StringBuilder();
        for (String part : text.replace("\u200b", "").replace("\ufeff", "").split("\\r?\\n+")) {
            String line = part.trim();
            Matcher cue = CUE.matcher(line);
            while (cue.find()) {
                int start = cue.start();
                if (line.length() - start > 180) continue;
                String tail = line.substring(start);
                // Match normalized text, but always slice the original to preserve typography.
                if (QUOTE.matcher(tail).find()) continue;
                String probe = Normalizer.normalize(tail, Normalizer.Form.NFKC);
                probe = GAP.matcher(probe).replaceAll(".").replaceAll("\\s+", "");
                Matcher address = ADDRESS.matcher(probe);
                if (!address.find()) continue;
                // A narrative sentence following a URL is never an ad-only suffix.
                if (!probe.substring(address.end()).matches("[a-zA-Z0-9./_~#?=+%&:!，,。！、】)）\\]\\-]*")) continue;
                if (start > 0 && "【[(（".indexOf(line.charAt(start - 1)) >= 0) start--;
                // Ordinary prose may mention a contact address or a site's URL.
                if (start > 0 && "。！…）】.! \t".indexOf(line.charAt(start - 1)) < 0
                        && !cue.group().startsWith("请") && !cue.group().startsWith("請")) continue;
                line = line.substring(0, start).trim();
                break;
            }
            if (line.isEmpty()) continue;
            if (result.length() > 0) result.append("\n\n");
            result.append(line);
        }
        return result.toString();
    }
}
