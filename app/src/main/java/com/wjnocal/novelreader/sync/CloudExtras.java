package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.system.Os;

import com.wjnocal.novelreader.UserProfile;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.DailyReadingEntity;
import com.wjnocal.novelreader.data.ReaderSettingsEntity;
import com.wjnocal.novelreader.data.ReadingEventEntity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Optional account-wide data. Book selection never implies consent to send these groups. */
final class CloudExtras {
    interface Publisher {
        void publish(String kind, JSONObject data) throws Exception;
    }

    private static final String[] GROUPS = {"profile", "theme", "font", "layout"};

    private CloudExtras() {}

    static void sync(Context context, SyncRepository repo, WebDavClient client, SyncCancellationToken token,
                     CloudLedger ledger, JSONObject options, JSONObject baseline, Publisher send) throws Exception {
        token.throwIfCancelled();
        if (options.optBoolean("profile") || options.optBoolean("theme")
                || options.optBoolean("font") || options.optBoolean("layout")) {
            settings(context, repo.database, client, token, ledger, options, baseline, send);
        }
        if (options.optBoolean("statistics")) {
            token.throwIfCancelled();
            statistics(context, repo.database, ledger, token, send);
        }
    }

    private static void settings(Context context, AppDatabase db, WebDavClient client, SyncCancellationToken token,
                                 CloudLedger ledger, JSONObject options, JSONObject baseline, Publisher send) throws Exception {
        File avatar = new File(context.getFilesDir(), "avatars/current_avatar.png");
        JSONObject before = snapshot(context, db, options, avatar);
        JSONObject desired = new JSONObject();
        JSONObject changes = new JSONObject();
        for (String key : GROUPS) {
            JSONObject local = before.optJSONObject(key);
            if (local == null) continue;
            JSONObject remote = ledger.globals.optJSONObject(key);
            JSONObject previous = baseline.optJSONObject(key);
            JSONObject result = new JSONObject();
            boolean changed = remote == null;
            // Merge individual fields, preserving simultaneous edits to different fields. A new
            // device and a genuine same-field conflict both prefer the existing cloud value.
            for (String field : CloudLedger.ids(local.names())) {
                Object value = local.get(field);
                Object old = previous == null ? null : previous.opt(field);
                Object cloud = remote == null ? null : remote.opt(field);
                boolean edited = old != null && !same(value, old);
                if (cloud != null && (!edited || !same(old, cloud))) value = cloud;
                else if (edited && !same(value, cloud)) changed = true;
                result.put(field, value);
            }
            desired.put(key, result);
            if (changed) {
                JSONObject group = remote == null ? new JSONObject() : CloudLedger.copy(remote);
                for (String field : CloudLedger.ids(result.names())) group.put(field, result.get(field));
                changes.put(key, group);
            }
        }

        // Validate before changing either side. Group values exclude local timestamps so a pull
        // cannot be mistaken for a fresh local edit after the baseline is persisted and reloaded.
        applySettings(new ReaderSettingsEntity(), desired);
        JSONObject profile = desired.optJSONObject("profile");
        File staged = null;
        try {
            if (profile != null) {
                if (!(profile.get("name") instanceof String) || profile.getString("name").trim().isEmpty()
                        || profile.getString("name").length() > 128 || !(profile.get("avatarHash") instanceof String)) {
                    throw new IOException("云端个人资料无效");
                }
                String hash = profile.getString("avatarHash");
                if (!hash.isEmpty()) {
                    if (!hash.matches("[a-f0-9]{64}")) throw new IOException("云端头像标识无效");
                    String path = SyncRepository.ROOT + "avatars/" + hash + ".png";
                    token.throwIfCancelled();
                    if (!hash.equals(before.getJSONObject("profile").getString("avatarHash"))) {
                        File parent = avatar.getParentFile();
                        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建头像目录");
                        staged = File.createTempFile("incoming-", ".tmp", parent);
                        client.download(path, staged);
                        if (!hash.equals(BookArchive.sha256(staged))) throw new IOException("云端头像校验失败");
                        BitmapFactory.Options bounds = new BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeFile(staged.getAbsolutePath(), bounds);
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0
                                || bounds.outWidth > 2048 || bounds.outHeight > 2048) {
                            throw new IOException("云端头像格式或尺寸无效");
                        }
                    } else if (changes.has("profile") && !client.exists(path)) {
                        client.putAtomic(path, avatar, null);
                    }
                }
            }
            token.throwIfCancelled();
            if (changes.length() > 0) send.publish("settings", changes);
            token.throwIfCancelled();
            db.runInTransaction(() -> {
                if (!before.toString().equals(snapshot(context, db, options, avatar).toString())) {
                    throw new IOException("同步期间本机设置已变化，请重新同步");
                }
                if (desired.has("theme") || desired.has("font") || desired.has("layout")) {
                    ReaderSettingsEntity reader = db.readerSettingsDao().get();
                    if (reader == null) reader = new ReaderSettingsEntity();
                    applySettings(reader, desired);
                    if (different(before, desired, "font") || different(before, desired, "layout")
                            || different(before, desired, "theme")) {
                        db.readerSettingsDao().save(reader);
                        SyncPreferences.markSettingsChanged(context);
                    }
                }
                return null;
            });
            if (desired.has("theme")) {
                boolean follow = desired.getJSONObject("theme").getBoolean("followSystemTheme");
                if (follow != UserProfile.followSystemTheme(context)) UserProfile.setFollowSystemTheme(context, follow);
            }
            if (profile != null) {
                JSONObject old = before.getJSONObject("profile");
                String hash = profile.getString("avatarHash");
                long now = System.currentTimeMillis();
                if (!hash.equals(old.getString("avatarHash"))) {
                    if (staged != null) Os.rename(staged.getAbsolutePath(), avatar.getAbsolutePath());
                    else if (avatar.exists() && !avatar.delete()) throw new IOException("无法移除旧头像");
                    UserProfile.saveAvatarFromSync(context, hash.isEmpty() ? null : Uri.fromFile(avatar), now);
                    SyncPreferences.setAvatarHash(context, hash);
                }
                if (!old.getString("name").equals(profile.getString("name"))) {
                    UserProfile.saveNameFromSync(context, profile.getString("name"), now);
                }
            }
            for (String key : GROUPS) if (desired.has(key)) baseline.put(key, desired.getJSONObject(key));
        } finally {
            if (staged != null) staged.delete();
        }
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) {
            return Float.compare(((Number) a).floatValue(), ((Number) b).floatValue()) == 0;
        }
        return a != null && a.equals(b);
    }

    private static boolean different(JSONObject before, JSONObject after, String key) throws Exception {
        if (!after.has(key)) return false;
        JSONObject group = after.getJSONObject(key);
        for (String field : CloudLedger.ids(group.names())) {
            if (!same(group.get(field), before.getJSONObject(key).get(field))) return true;
        }
        return false;
    }

    private static JSONObject snapshot(Context context, AppDatabase db, JSONObject options, File avatar) throws Exception {
        JSONObject result = new JSONObject();
        if (options.optBoolean("profile")) {
            result.put("profile", new JSONObject().put("name", UserProfile.name(context))
                    .put("avatarHash", avatar.isFile() ? BookArchive.sha256(avatar) : ""));
        }
        if (!options.optBoolean("theme") && !options.optBoolean("font") && !options.optBoolean("layout")) return result;
        ReaderSettingsEntity reader = db.readerSettingsDao().get();
        if (reader == null) reader = new ReaderSettingsEntity();
        if (options.optBoolean("theme")) result.put("theme", new JSONObject().put("themeMode", reader.themeMode)
                .put("followSystemTheme", UserProfile.followSystemTheme(context)));
        if (options.optBoolean("font")) result.put("font", new JSONObject().put("fontMode", reader.fontMode)
                .put("textSizeSp", reader.textSizeSp));
        if (options.optBoolean("layout")) result.put("layout", new JSONObject().put("readMode", reader.readMode)
                .put("pageTurnMode", reader.pageTurnMode).put("pageMarginDp", reader.pageMarginDp)
                .put("lineSpacingMultiplier", reader.lineSpacingMultiplier)
                .put("paragraphSpacingDp", reader.paragraphSpacingDp).put("firstLineIndentEm", reader.firstLineIndentEm));
        return result;
    }

    private static void applySettings(ReaderSettingsEntity reader, JSONObject groups) throws Exception {
        JSONObject theme = groups.optJSONObject("theme");
        if (theme != null) {
            reader.themeMode = integer(theme, "themeMode", 5);
            if (!(theme.get("followSystemTheme") instanceof Boolean)) throw new IOException("跟随系统设置无效");
        }
        JSONObject font = groups.optJSONObject("font");
        if (font != null) {
            reader.fontMode = integer(font, "fontMode", 2);
            reader.textSizeSp = number(font, "textSizeSp", 6, 100);
        }
        JSONObject layout = groups.optJSONObject("layout");
        if (layout != null) {
            reader.readMode = integer(layout, "readMode", 1);
            reader.pageTurnMode = integer(layout, "pageTurnMode", 1);
            reader.pageMarginDp = integer(layout, "pageMarginDp", 128);
            reader.lineSpacingMultiplier = number(layout, "lineSpacingMultiplier", 0.5f, 5);
            reader.paragraphSpacingDp = number(layout, "paragraphSpacingDp", 0, 128);
            reader.firstLineIndentEm = number(layout, "firstLineIndentEm", 0, 16);
        }
    }

    private static int integer(JSONObject group, String key, int max) throws Exception {
        float value = number(group, key, 0, max);
        if (value != (int) value) throw new IOException("云端阅读选项不是整数");
        return (int) value;
    }

    private static float number(JSONObject group, String key, float min, float max) throws Exception {
        Object value = group.get(key);
        if (!(value instanceof Number)) throw new IOException("云端阅读设置无效");
        float n = ((Number) value).floatValue();
        if (!(n >= min && n <= max)) throw new IOException("云端阅读设置超出范围");
        return n;
    }

    private static void statistics(Context context, AppDatabase db, CloudLedger ledger,
                                   SyncCancellationToken token, Publisher send) throws Exception {
        SharedPreferences origins=CloudSync.eventOrigins(context);
        String account=CloudSync.space(SyncPreferences.get(context));
        SharedPreferences.Editor imported=origins.edit();
        for (String key:ledger.stats.keySet()) if (!origins.contains(key)) imported.putString(key,account);
        if (!imported.commit()) throw new IOException("无法记录阅读统计的来源");
        long total = db.runInTransaction(() -> {
            // Migrate only time which lacks an immutable session. A modern session already
            // increments both daily_reading and reading_events and must never be counted twice.
            Map<String, Long> known = totals(db.readingEventDao().getAll());
            for (DailyReadingEntity day : db.dailyReadingDao().getAll()) {
                long missing = day.readingMillis - known.getOrDefault(day.date, 0L);
                if (missing <= 0) continue;
                ReadingEventEntity legacy = new ReadingEventEntity();
                legacy.syncId = UUID.randomUUID().toString();
                legacy.date = day.date;
                legacy.readingMillis = missing;
                legacy.createdAt = System.currentTimeMillis();
                db.readingEventDao().insert(legacy);
            }
            for (JSONObject item : ledger.stats.values()) {
                token.throwIfCancelled();
                ReadingEventEntity event = new ReadingEventEntity();
                event.syncId = item.getString("syncId");
                event.date = item.getString("date");
                event.readingMillis = item.getLong("readingMillis");
                event.createdAt = item.optLong("createdAt");
                if (event.syncId.isEmpty() || event.syncId.length() > 128 || event.readingMillis <= 0
                        || !event.date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                    throw new IOException("云端阅读时长记录无效");
                }
                db.readingEventDao().insert(event); // Immutable primary key, INSERT OR IGNORE.
            }
            long sum = 0;
            for (Map.Entry<String, Long> entry : totals(db.readingEventDao().getAll()).entrySet()) {
                DailyReadingEntity day = new DailyReadingEntity();
                day.date = entry.getKey();
                day.readingMillis = entry.getValue();
                db.dailyReadingDao().save(day);
                sum = Math.addExact(sum, day.readingMillis);
            }
            return sum;
        });
        SharedPreferences prefs = context.getSharedPreferences("reader_stats", Context.MODE_PRIVATE);
        if (total > prefs.getLong("totalReadingMillis", 0L)) prefs.edit().putLong("totalReadingMillis", total).apply();
        JSONArray batch = new JSONArray();
        for (ReadingEventEntity event : db.readingEventDao().getAll()) {
            token.throwIfCancelled();
            if (ledger.stats.containsKey(event.syncId) || event.readingMillis <= 0
                    || !account.equals(origins.getString(event.syncId,account))) continue;
            batch.put(new JSONObject().put("syncId", event.syncId).put("date", event.date)
                    .put("readingMillis", event.readingMillis).put("createdAt", event.createdAt));
            if (batch.length() == 500) {
                send.publish("statistics", new JSONObject().put("events", batch));
                batch = new JSONArray();
            }
        }
        if (batch.length() > 0) send.publish("statistics", new JSONObject().put("events", batch));
    }

    private static Map<String, Long> totals(List<ReadingEventEntity> events) {
        Map<String, Long> totals = new HashMap<>();
        for (ReadingEventEntity event : events) {
            if (event.readingMillis > 0) totals.put(event.date, Math.addExact(
                    totals.getOrDefault(event.date, 0L), event.readingMillis));
        }
        return totals;
    }
}
