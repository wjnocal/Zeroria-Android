package com.wjnocal.novelreader;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ReadingDurationTest {
    @Test public void separatesPartialMinutesFromEmptyDays() {
        assertEquals("0m", ReadingDuration.chart(0));
        assertEquals("<1m", ReadingDuration.chart(1));
        assertEquals("不足 1 分钟", ReadingDuration.summary(59_999));
        assertEquals("1 分钟", ReadingDuration.summary(60_000));
        assertEquals("1 小时 5 分钟", ReadingDuration.summary(3_900_000));
    }

    @Test public void countsPartialMinutesWithoutShowingCompletionTooEarly() {
        assertEquals(0, ReadingDuration.percent(60_000, 0));
        assertEquals(50, ReadingDuration.percent(30_000, 1));
        assertEquals(99, ReadingDuration.percent(1_799_999, 30));
        assertEquals(100, ReadingDuration.percent(1_800_000, 30));
        assertEquals(100, ReadingDuration.percent(Long.MAX_VALUE, 30));
    }
}
