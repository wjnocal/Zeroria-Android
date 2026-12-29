package com.wjnocal.novelreader.online;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.IOException;
import java.util.regex.Pattern;

/** A successful response can contain the site's "typing in progress" notice instead of a chapter. */
final class XbiqugeChapterGuard {
    static final String MESSAGE = "笔趣阁中文网暂未提供本章正文，请稍后重试或切换书源";
    private static final Pattern SPACING = Pattern.compile("[\\s\\p{Z}\\u200b\\ufeff]+");

    private XbiqugeChapterGuard() {}

    static final class Pending extends IOException {
        Pending() { super(MESSAGE); }
    }

    static boolean applies(OnlineBookSource source) {
        return source != null && "xbiqugecc".equals(source.id);
    }

    static boolean pending(OnlineBookSource source, String text) {
        // The observed notice is about 270 characters including both navigation rows.
        if (!applies(source) || text == null || text.length() > 1024) return false;
        String compact = SPACING.matcher(text).replaceAll("");
        return (compact.contains("手打中") && compact.contains("刷新页面"))
                || compact.contains("正在手打中，请稍等片刻")
                || compact.contains("正在手打中,请稍等片刻")
                || compact.contains("内容更新后，请重新刷新页面")
                || compact.contains("正在手打中，请稍后")
                || compact.equals("正在手打中")
                || compact.contains("本章正文暂未发布")
                || compact.contains("本章节内容尚未更新");
    }

    static void check(OnlineBookSource source, Document page, String body) throws Pending {
        if (!applies(source)) return;
        // Prefer actual decoded content. A placeholder page can have no encoded blocks at all.
        if (body.isEmpty()) {
            Element panel = page.selectFirst("div.info_dv1");
            body = (panel == null ? page.body() : panel).text();
        }
        if (pending(source, body)) throw new Pending();
    }
}
