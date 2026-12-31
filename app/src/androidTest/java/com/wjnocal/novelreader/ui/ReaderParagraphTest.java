package com.wjnocal.novelreader.ui;

import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** A shared margin must not change measurements or persisted character offsets. */
public class ReaderParagraphTest {
    private static SpannableStringBuilder reference(String text, boolean starts, boolean title, int gap) {
        SpannableStringBuilder result = new SpannableStringBuilder(text);
        for (int p = 0; p < text.length();) {
            int end = text.indexOf('\n', p);
            if (end < 0) end = text.length();
            if (end > p && gap > 0 && end < text.length()) {
                result.setSpan((LineHeightSpan) (s, from, to, origin, v, fm) -> {
                    if (to > from && s.charAt(to - 1) == '\n') {
                        fm.descent += gap;
                        fm.bottom += gap;
                    }
                }, end, end + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (end > p && (p > 0 || (starts && !title)) && text.charAt(p) != '　') {
                result.setSpan(new LeadingMarginSpan.Standard(40, 0), p, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            p = end + 1;
        }
        return result;
    }

    private static StaticLayout layout(CharSequence text, TextPaint paint, int width) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).setIncludePad(false).build();
    }

    @Test public void sameLineGeometryAcrossTitlesGapsPartialPagesAndExistingIndents() {
        String lines = "第一段\n第二段字多一些，读到下一行\ud83c\udf19。\n第三段\n\n　已有缩进\n另起一段\n最后一段";
        TextPaint paint = new TextPaint();
        paint.setTextSize(20);
        for (String text : new String[]{lines, lines + "\n", "\n" + lines, "单", "\n\n"}) {
            for (int mode = 0; mode < 3; mode++) for (int gap : new int[]{0, 11}) {
                boolean starts = mode != 1, title = mode == 2;
                SpannableStringBuilder expected = reference(text, starts, title, gap);
                SpannableStringBuilder actual = new SpannableStringBuilder(text);
                ReaderActivity.styleParagraphs(actual, text, starts, title, 40, gap);
                for (int width : new int[]{110, 347, 816}) {
                    StaticLayout a = layout(expected, paint, width), b = layout(actual, paint, width);
                    assertEquals(a.getLineCount(), b.getLineCount());
                    for (int i = 0; i < a.getLineCount(); i++) {
                        assertEquals(a.getLineStart(i), b.getLineStart(i));
                        assertEquals(a.getLineBottom(i), b.getLineBottom(i));
                        assertEquals(a.getLineLeft(i), b.getLineLeft(i), .01f);
                        assertEquals(a.getLineRight(i), b.getLineRight(i), .01f);
                    }
                }
            }
        }
    }

    @Test public void longChapterUsesOneMarginAndPreservesEveryPageBreak() {
        StringBuilder chapter = new StringBuilder();
        for (int i = 1; i <= 525; i++) chapter.append("第").append(i).append("段 紧接正文 \ud83c\udf0a 山间云雾散开，天色已经亮了。\n");
        String text = chapter.toString();
        SpannableStringBuilder actual = new SpannableStringBuilder(text);
        ReaderActivity.styleParagraphs(actual, text, true, false, 40, 0);
        assertEquals(1, actual.getSpans(0, text.length(), LeadingMarginSpan.class).length);
        TextPaint paint = new TextPaint();
        paint.setTextSize(20);
        List<PageInfo> before = TextPaginator.paginate(reference(text, true, false, 0), paint, 315, 528, 0, 1.55f);
        List<PageInfo> after = TextPaginator.paginate(actual, paint, 315, 528, 0, 1.55f);
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            assertEquals(before.get(i).start, after.get(i).start);
            assertEquals(before.get(i).end, after.get(i).end);
        }
        assertEquals(text.length(), after.get(after.size() - 1).end);
    }
}
