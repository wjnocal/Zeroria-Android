package com.wjnocal.novelreader.ui;

import android.graphics.Paint;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class TextPaginator {
    private TextPaginator() {
    }

    public static List<PageInfo> paginate(
            CharSequence text,
            TextPaint paint,
            int width,
            int height,
            float lineSpacingExtra,
            float lineSpacingMultiplier
    ) {
        return paginate(text, paint, width, height, lineSpacingExtra, lineSpacingMultiplier, null);
    }

    static List<PageInfo> paginate(CharSequence text, TextView view, int width, int height) {
        return paginate(text, view.getPaint(), width, height,
                view.getLineSpacingExtra(), view.getLineSpacingMultiplier(), view);
    }

    private static List<PageInfo> paginate(CharSequence text, TextPaint paint, int width, int height,
            float lineSpacingExtra, float lineSpacingMultiplier, TextView view) {
        List<PageInfo> pages = new ArrayList<>();
        if (text == null || text.length() == 0 || width <= 0 || height <= 0) {
            pages.add(new PageInfo(0, 0));
            return pages;
        }

        // TextView expands lines for fallback fonts (notably CJK and emoji). StaticLayout
        // does not by default. A shorter measuring layout makes the next page skip real lines.
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(lineSpacingExtra, lineSpacingMultiplier)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setIncludePad(false);
        if (view != null) builder.setBreakStrategy(view.getBreakStrategy());
        if (Build.VERSION.SDK_INT >= 28) {
            builder.setUseLineSpacingFromFallbacks(view == null || view.isFallbackLineSpacing());
        }
        if (Build.VERSION.SDK_INT >= 35 && view != null) {
            Paint.FontMetrics minimum = view.getMinimumFontMetrics();
            if (minimum == null && view.isLocalePreferredLineHeightForMinimumUsed()) {
                minimum = new Paint.FontMetrics();
                paint.getFontMetricsForLocale(minimum);
            }
            builder.setMinimumFontMetrics(minimum).setUseBoundsForWidth(view.getUseBoundsForWidth());
        }
        StaticLayout layout = builder.build();

        int lineCount = layout.getLineCount();
        int startLine = 0;
        while (startLine < lineCount) {
            int top = layout.getLineTop(startLine);
            int endLine = startLine + 1;
            while (endLine < lineCount && layout.getLineBottom(endLine) - top <= height) {
                endLine++;
            }
            // Keep an inline note and the last word of its paragraph on the same page.
            // Otherwise rendering the slice would append the note below the measured page.
            if (endLine > startLine + 1 && endLine < lineCount) {
                int next = layout.getLineStart(endLine);
                if ((next < text.length() && text.charAt(next) == '\uFFFC')
                        || (next + 1 < text.length() && text.charAt(next + 1) == '\uFFFC')) {
                    endLine--;
                }
            }
            int start = layout.getLineStart(startLine);
            int end = layout.getLineEnd(Math.max(startLine, endLine - 1));
            // A trailing newline creates an extra zero-length line in StaticLayout.
            // Attach blank separators to their preceding page, preserving UTF-16 offsets.
            while (endLine < lineCount && blank(text, layout.getLineStart(endLine), layout.getLineEnd(endLine))) {
                end = layout.getLineEnd(endLine++);
            }
            if (end > start) pages.add(new PageInfo(start, Math.min(end, text.length())));
            startLine = endLine;
        }

        if (pages.isEmpty()) {
            pages.add(new PageInfo(0, text.length()));
        }
        return pages;
    }

    static List<PageInfo> spreads(List<PageInfo> columns) {
        List<PageInfo> pages = new ArrayList<>((columns.size() + 1) / 2);
        for (int i = 0; i < columns.size(); i += 2) {
            PageInfo first = columns.get(i);
            pages.add(i + 1 < columns.size()
                    ? new PageInfo(first.start, first.end, columns.get(i + 1).end) : first);
        }
        return pages;
    }

    private static boolean blank(CharSequence text, int start, int end) {
        for (int i = start; i < end; i++) if (!Character.isWhitespace(text.charAt(i))) return false;
        return true;
    }

    public static int findPageByOffset(List<PageInfo> pages, int offset) {
        if (pages == null || pages.isEmpty()) {
            return 0;
        }
        int safeOffset = Math.max(0, offset);
        for (int i = 0; i < pages.size(); i++) {
            PageInfo page = pages.get(i);
            if (safeOffset >= page.start && safeOffset < page.end) {
                return i;
            }
        }
        return safeOffset >= pages.get(pages.size() - 1).end ? pages.size() - 1 : 0;
    }
}
