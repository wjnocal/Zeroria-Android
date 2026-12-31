package com.wjnocal.novelreader.online;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Some sites serve a short script error or a challenge as a successful chapter response. */
final class ChapterErrorPage extends IOException {
    static final String MESSAGE = "站点返回了错误信息，未取得正文，请稍后重试";
    private static final Pattern SPACING = Pattern.compile("[\\s\\p{Z}\\u200b\\ufeff]+");

    ChapterErrorPage() { super(MESSAGE); }

    static boolean matches(String body) {
        if (body == null || body.isEmpty() || body.length() > 1024) return false;
        String text = SPACING.matcher(body).replaceAll("").toLowerCase(Locale.ROOT);
        if (text.equals("stat_info_invalid") || text.equals("errorstat_info_invalid")
                || text.startsWith("errorconsole.log(")) return true;
        if (text.contains("console.log(") && (text.contains("space_invalid")
                || text.contains("stat_info_invalid"))) return true;
        // A line of English dialogue can also begin with "Just a moment...".
        return text.startsWith("justamoment...") && (text.equals("justamoment...")
                || text.contains("cloudflare") || text.contains("verifyyouarehuman")
                || text.contains("enablejavascriptandcookies"));
    }

    static boolean inCache(String chapter) {
        if (chapter == null || chapter.length() > 1536) return false;
        // The cache stores title + two newlines + body, unlike the page extractor.
        int split = chapter.indexOf("\n\n");
        return matches(split < 0 ? chapter : chapter.substring(split + 2));
    }
}
