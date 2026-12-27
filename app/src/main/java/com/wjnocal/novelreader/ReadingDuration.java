package com.wjnocal.novelreader;

/** Shared labels for the profile, goal dial and reading history. */
final class ReadingDuration {
    private ReadingDuration() {}

    static String minutes(long millis) {
        if (millis > 0L && millis < 60_000L) return "<1";
        return Long.toString(Math.max(0L, millis / 60_000L));
    }

    static String summary(long millis) {
        if (millis > 0L && millis < 60_000L) return "不足 1 分钟";
        if (millis < 3_600_000L) return minutes(millis) + " 分钟";
        return millis / 3_600_000L + " 小时 " + millis / 60_000L % 60 + " 分钟";
    }

    static String chart(long millis) {
        if (millis < 3_600_000L) return minutes(millis) + "m";
        return millis / 3_600_000L + "h";
    }

    static int percent(long millis, int goalMinutes) {
        if (goalMinutes <= 0 || millis <= 0) return 0;
        long goalMillis = goalMinutes * 60_000L;
        return (int) (Math.min(millis, goalMillis) * 100L / goalMillis);
    }
}
