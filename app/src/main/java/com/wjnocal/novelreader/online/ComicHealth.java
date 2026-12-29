package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;

import com.wjnocal.novelreader.LocalNetworkAccess;

import org.json.JSONException;

import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

/** Public-facing health uses a short memory and never stores remote messages or URLs. */
public final class ComicHealth {
    private static final long WINDOW = 30 * 60 * 1000L;
    private static final int FAILURES = 3;
    private static final Pattern HTTP = Pattern.compile("\\bHTTP\\s+([1-5][0-9]{2})\\b",Pattern.CASE_INSENSITIVE);

    private ComicHealth() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("comic_health", Context.MODE_PRIVATE);
    }

    private static String key(String source) {
        return source.startsWith("komga-") ? ComicSources.SERVER : source;
    }

    public static synchronized void clear(Context c, String source) {
        String k=key(source);
        prefs(c).edit().remove("at."+k).remove("count."+k).remove("error."+k).apply();
    }

    public static synchronized void success(Context c, String source) {
        String k = key(source);
        prefs(c).edit().putLong("at."+k,System.currentTimeMillis()).putInt("count."+k,0)
                .remove("error."+k).apply();
    }

    public static synchronized void failure(Context c, String source, Exception error) {
        if (Thread.currentThread().isInterrupted() || error instanceof InterruptedException) return;
        SharedPreferences p = prefs(c);
        String k = key(source);
        long now = System.currentTimeMillis();
        String reason = reason(error);
        int old = fresh(p,k,now) ? p.getInt("count."+k,0) : 0;
        int count = counts(reason) ? Math.min(FAILURES,old+1) : 0;
        p.edit().putLong("at."+k,now).putInt("count."+k,count).putString("error."+k,reason).apply();
    }

    static boolean counts(String reason) {
        return "服务暂时异常".equals(reason) || "解析失败，请检查规则".equals(reason);
    }

    private static boolean fresh(SharedPreferences p, String k, long now) {
        long age = now - p.getLong("at."+k,0);
        return age >= 0 && age < WINDOW;
    }

    public static boolean unavailable(Context c, String source) {
        SharedPreferences p = prefs(c);
        String k = key(source);
        return fresh(p,k,System.currentTimeMillis()) && p.getInt("count."+k,0) >= FAILURES;
    }

    public static String status(Context c, String source) {
        SharedPreferences p = prefs(c);
        String k = key(source);
        if (!fresh(p,k,System.currentTimeMillis())) return "";
        int n = p.getInt("count."+k,0);
        String error = p.getString("error."+k,"");
        if (error.isEmpty()) return "最近访问正常";
        if (n >= FAILURES) return "站点暂时不可用 · "+error;
        return n > 0 ? error+" · 连续 "+n+" 次" : error;
    }

    public static String reason(Exception error) {
        if (error instanceof LocalNetworkAccess.PermissionRequired) return error.getMessage();
        if (error instanceof ComicPublicHttp.RestrictedAddress) return "域名指向非公网地址";
        if (error instanceof UnknownHostException) return "域名解析失败";
        if (error instanceof SSLException) return "安全连接失败";
        if (error instanceof InterruptedIOException) return "连接超时";
        if (error instanceof SocketException) return "网络连接中断";
        String msg = String.valueOf(error.getMessage());
        Matcher http = HTTP.matcher(msg);
        if (http.find()) {
            int code = Integer.parseInt(http.group(1));
            if (code == 401) return "需要重新登录";
            if (code == 403 || code == 451) return "访问受限";
            if (code == 404 || code == 410) return "内容暂不可用";
            if (code == 408 || code == 504) return "连接超时";
            if (code == 429) return "请求过于频繁，请稍后重试";
            if (code >= 500) return "服务暂时异常";
            return "HTTP "+code;
        }
        if (msg.contains("请在原站查看")) return "仅限原站查看";
        if (msg.contains("登录") || msg.contains("凭据") || msg.contains("授权已过期")) return "需要重新登录";
        if (msg.contains("限流") || msg.contains("频繁")) return "请求过于频繁，请稍后重试";
        if (msg.contains("未授权") || msg.contains("受限")) return "访问受限";
        if (msg.contains("超时")) return "连接超时";
        if (msg.contains("请先设置 Komga")) return "请先设置 Komga 服务器";
        if (msg.contains("页码") || msg.contains("游标")) return "分页信息异常";
        if (msg.contains("无中文") || msg.contains("暂无中文")) return "暂无中文章节";
        if (msg.contains("漫画目录为空")) return "来源未返回可读章节，可换一本或稍后重试";
        if (msg.contains("空白图片地址")) return "本章有图片地址缺失，请换章或更新规则";
        if (msg.contains("未确认的漫画源域名")) return "域名未获授权，请检查来源规则";
        if (msg.contains("图片无法解码")) return "图片无法解码";
        if (msg.contains("域名") || msg.contains("主机") || msg.contains("目标地址")) return "请检查来源域名";
        if (error instanceof JSONException || msg.contains("解析") || msg.contains("字段")
                || msg.contains("格式") || msg.contains("响应结构")) return "解析失败，请检查规则";
        return "加载失败";
    }
}
