package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Small local history for chapters read without adding a book to the shelf. */
public final class OnlineReadingHistory {
    private static final String PREFS = "online_reading_history";
    private static final String KEY = "items";
    private OnlineReadingHistory() {}
    public static final class Entry {
        public final String title, url;
        Entry(String title, String url) { this.title = title; this.url = url; }
    }
    public static void remember(Context context, String title, String url) {
        if (context == null || url == null || url.trim().isEmpty()) return;
        try {
            JSONArray old = read(context), out = new JSONArray();
            JSONObject item = new JSONObject().put("title", OnlineBookResult.clean(title)).put("url", url.trim());
            out.put(item);
            for (int i = 0; i < old.length() && out.length() < 12; i++) {
                JSONObject previous = old.optJSONObject(i);
                if (previous != null && !url.trim().equals(previous.optString("url"))) out.put(previous);
            }
            prefs(context).edit().putString(KEY, out.toString()).apply();
        } catch (Exception ignored) { }
    }
    public static List<Entry> list(Context context) {
        List<Entry> result = new ArrayList<>();
        try {
            JSONArray items = read(context);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null || item.optString("url").trim().isEmpty()) continue;
                result.add(new Entry(OnlineBookResult.clean(item.optString("title")), item.optString("url").trim()));
            }
        } catch (Exception ignored) { }
        return result;
    }
    public static void clear(Context context) { prefs(context).edit().remove(KEY).apply(); }
    private static JSONArray read(Context context) {
        try { return new JSONArray(prefs(context).getString(KEY, "[]")); }
        catch (Exception ignored) { return new JSONArray(); }
    }
    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
}
