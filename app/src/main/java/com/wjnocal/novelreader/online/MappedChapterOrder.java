package com.wjnocal.novelreader.online;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only reverse an unambiguous newest-first sequence. Never sort away specials or translations. */
final class MappedChapterOrder {
    private static final String NUMBER = "[0-9]{1,12}(?:\\.[0-9]{1,8})?";
    private static final Pattern EXPLICIT = Pattern.compile(NUMBER);
    private static final Pattern TITLE = Pattern.compile("^第\\s*(" + NUMBER + ")\\s*([话話章回集卷])");

    private MappedChapterOrder() {}

    static <T> boolean normalize(List<T> rows, Function<T,String> volume,
                                 Function<T,String> number, Function<T,String> title) {
        if (rows.size() < 2) return false;
        String firstVolume = volume.apply(rows.get(0));
        String unit = null;
        BigDecimal previous = null;
        for (T row : rows) {
            if (!firstVolume.equals(volume.apply(row))) return false;
            String value = number.apply(row);
            String kind = "";
            if (value.isEmpty()) {
                Matcher match = TITLE.matcher(title.apply(row));
                if (!match.find()) return false;
                value = match.group(1);
                kind = match.group(2);
            } else if (!EXPLICIT.matcher(value).matches()) return false;
            if (unit != null && !unit.equals(kind)) return false;
            BigDecimal current = new BigDecimal(value);
            if (previous != null && previous.compareTo(current) <= 0) return false;
            previous = current;
            unit = kind;
        }
        Collections.reverse(rows);
        return true;
    }
}
