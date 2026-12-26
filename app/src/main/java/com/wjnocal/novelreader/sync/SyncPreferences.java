package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;


/** Local WebDAV configuration. Only the password is encrypted. */
public final class SyncPreferences {
    private static final String PREFS = "webdav_sync";
    private static final String KEY_URL = "url";
    private static final String KEY_USER = "username";
    private static final String KEY_PASSWORD = "password";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_DEVICE_ID = "deviceId";
    private static final String KEY_STATUS = "status";
    private static final String KEY_LAST_SYNC = "lastSync";
    private static final String KEY_SETTINGS_UPDATED_AT = "settingsUpdatedAt";
    private static final String KEY_AVATAR_HASH = "avatarHash";
    private static final String KEY_AVATAR_UPDATED_AT = "avatarUpdatedAt";
    private static final String KEY_NAME_UPDATED_AT = "nameUpdatedAt";
    private SyncPreferences() {
    }

    public static final class Config {
        public String url = "";
        public String username = "";
        public String password = "";

        public boolean isComplete() {
            return !url.trim().isEmpty() && !username.trim().isEmpty() && !password.isEmpty();
        }
    }

    public static Config get(Context context) {
        SharedPreferences prefs = prefs(context);
        Config config = new Config();
        config.url = prefs.getString(KEY_URL, "");
        config.username = prefs.getString(KEY_USER, "");
        config.password = LocalSecrets.decrypt(prefs.getString(KEY_PASSWORD, ""));
        return config;
    }

    public static void save(Context context, Config config) {
        prefs(context).edit()
                .putString(KEY_URL, normalizeUrl(config.url))
                .putString(KEY_USER, config.username == null ? "" : config.username.trim())
                .putString(KEY_PASSWORD, LocalSecrets.encrypt(config.password == null ? "" : config.password))
                .putBoolean(KEY_ENABLED, true)
                .apply();
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false) && get(context).isComplete();
    }

    public static void clear(Context context) {
        prefs(context).edit()
                .remove(KEY_URL).remove(KEY_USER).remove(KEY_PASSWORD).remove(KEY_ENABLED)
                .remove(KEY_STATUS).remove(KEY_LAST_SYNC).apply();
    }

    public static String deviceId(Context context) {
        SharedPreferences prefs = prefs(context);
        String id = prefs.getString(KEY_DEVICE_ID, "");
        if (id == null || id.trim().isEmpty()) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    public static void setStatus(Context context, String status) {
        prefs(context).edit().putString(KEY_STATUS, status == null ? "" : status).apply();
    }

    public static String status(Context context) {
        return prefs(context).getString(KEY_STATUS, "未同步");
    }

    public static void setLastSync(Context context, long time) {
        prefs(context).edit().putLong(KEY_LAST_SYNC, time).apply();
    }

    public static long lastSync(Context context) {
        return prefs(context).getLong(KEY_LAST_SYNC, 0L);
    }

    public static long settingsUpdatedAt(Context context) {
        return prefs(context).getLong(KEY_SETTINGS_UPDATED_AT, 0L);
    }

    public static void markSettingsChanged(Context context) {
        prefs(context).edit().putLong(KEY_SETTINGS_UPDATED_AT, System.currentTimeMillis()).apply();
    }

    public static void setSettingsUpdatedAt(Context context, long updatedAt) {
        prefs(context).edit().putLong(KEY_SETTINGS_UPDATED_AT, updatedAt).apply();
    }

    public static long avatarUpdatedAt(Context context) {
        return prefs(context).getLong(KEY_AVATAR_UPDATED_AT, 0L);
    }

    public static void markAvatarChanged(Context context) {
        prefs(context).edit().putLong(KEY_AVATAR_UPDATED_AT, System.currentTimeMillis()).apply();
    }

    public static long nameUpdatedAt(Context context) {
        return prefs(context).getLong(KEY_NAME_UPDATED_AT, 0L);
    }

    public static void markNameChanged(Context context) {
        prefs(context).edit().putLong(KEY_NAME_UPDATED_AT, System.currentTimeMillis()).apply();
    }

    public static String avatarHash(Context context) {
        return prefs(context).getString(KEY_AVATAR_HASH, "");
    }

    public static void setAvatarHash(Context context, String hash) {
        prefs(context).edit().putString(KEY_AVATAR_HASH, hash == null ? "" : hash).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String normalizeUrl(String url) {
        String value = url == null ? "" : url.trim();
        return value.endsWith("/") ? value : value + "/";
    }
}
