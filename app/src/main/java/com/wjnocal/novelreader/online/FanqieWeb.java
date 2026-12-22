package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;

import java.io.IOException;
import java.util.regex.Pattern;

/** One opt-in for the native Fanqie source. Cookies stay in the WebView store. */
public final class FanqieWeb {
    public static final String HOME = "https://fanqienovel.com/";
    public static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";
    private static final Pattern ENDPOINT = Pattern.compile(
            "https://fanqienovel\\.com/(?:reader/[0-9]{10,22}|api/reader/directory/detail\\?bookId=[0-9]{10,22})");

    private FanqieWeb() {}

    private static final String ENABLED = "enabled";

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("fanqie_web_books", Context.MODE_PRIVATE);
    }

    public static synchronized boolean enabled(Context context) {
        SharedPreferences prefs = preferences(context);
        if (!prefs.contains(ENABLED)) {
            // The previous test build stored one true flag per authorized book URL.
            boolean optedIn = prefs.getAll().entrySet().stream().anyMatch(entry ->
                    entry.getKey().startsWith(FanqieSource.PAGE) && Boolean.TRUE.equals(entry.getValue()));
            prefs.edit().clear().putBoolean(ENABLED, optedIn).apply();
        }
        return prefs.getBoolean(ENABLED, false);
    }

    public static synchronized void setEnabled(Context context, boolean enabled) {
        preferences(context).edit().clear().putBoolean(ENABLED, enabled).apply();
    }

    interface Session {
        String cookies(String url) throws IOException;
    }

    static Session session(Context context) {
        if (context == null || !enabled(context)) return null;
        return url -> {
            if (!enabled(context)) throw new IOException("已全局停用番茄网页登录，请刷新目录");
            try {
                return CookieManager.getInstance().getCookie(url);
            } catch (RuntimeException unavailable) {
                throw new IOException("无法读取番茄网页登录状态，请重新登录或切换为公开章节");
            }
        };
    }

    static String cookieHeader(Session session, OnlineBookSource source, String url) throws IOException {
        if (!FanqieSource.is(source) || !ENDPOINT.matcher(url).matches()) {
            throw new IOException("番茄登录状态仅限官网目录和章节");
        }
        String value = session.cookies(url);
        if (value == null || value.trim().isEmpty()) {
            throw new IOException("番茄网页登录状态不可用，请重新登录或切换为公开章节");
        }
        // Do not let the HTTP library include invalid header contents in an exception.
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < 32 || value.charAt(i) > 126) throw new IOException("番茄登录信息无效，请重新登录");
        }
        return value;
    }
}
