// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Checks the stable GitHub release and selects the APK matching this build. */
public final class AppUpdateChecker {
    private static final String API_URL =
            "https://api.github.com/repos/wjnocal/Zeroria-Android/releases/latest";
    private static final String RELEASES_URL =
            "https://github.com/wjnocal/Zeroria-Android/releases";
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .callTimeout(10, TimeUnit.SECONDS)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build();

    private AppUpdateChecker() { }

    public interface Listener {
        void onComplete(ReleaseInfo release, Exception error);
    }

    public static final class ReleaseInfo {
        public final String versionName;
        public final String pageUrl;
        public final String downloadUrl;
        public final String notes;

        ReleaseInfo(String versionName, String pageUrl, String downloadUrl, String notes) {
            this.versionName = versionName;
            this.pageUrl = pageUrl;
            this.downloadUrl = downloadUrl;
            this.notes = notes;
        }

        public boolean isNewerThan(String currentVersion) {
            return compareVersions(versionName, currentVersion) > 0;
        }
    }

    public static void check(Context context, Listener listener) {
        boolean tomato = BuildConfig.TOMATO_BUILD;
        Request request = new Request.Builder()
                .url(API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Zeroria-Android/" + BuildConfig.VERSION_NAME)
                .build();
        CLIENT.newCall(request).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException error) {
                deliver(listener, null, error);
            }

            @Override public void onResponse(Call call, Response response) {
                try (Response ignored = response) {
                    if (!response.isSuccessful()) {
                        throw new IOException("GitHub 返回 HTTP " + response.code());
                    }
                    String body = response.body() == null ? "" : response.body().string();
                    deliver(listener, parseRelease(body, tomato), null);
                } catch (Exception error) {
                    deliver(listener, null, error);
                }
            }
        });
    }

    static ReleaseInfo parseRelease(String json, boolean tomato) throws Exception {
        JSONObject release = new JSONObject(json);
        String tag = release.optString("tag_name", "").trim();
        String version = normalizeVersion(tag);
        if (version.isEmpty()) throw new IOException("GitHub Release 缺少有效版本号");
        String page = release.optString("html_url", RELEASES_URL);
        if (!page.startsWith("https://github.com/wjnocal/Zeroria-Android/")) page = RELEASES_URL;
        String wanted = tomato ? "zeroria_tomato.apk" : "zeroria.apk";
        String download = "";
        JSONArray assets = release.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null || !wanted.equals(asset.optString("name"))) continue;
                String candidate = asset.optString("browser_download_url", "");
                if (candidate.startsWith("https://github.com/wjnocal/Zeroria-Android/")) {
                    download = candidate;
                }
                break;
            }
        }
        return new ReleaseInfo(version, page, download, release.optString("body", "").trim());
    }

    static String normalizeVersion(String tag) {
        String value = tag == null ? "" : tag.trim();
        if (value.startsWith("v") || value.startsWith("V")) value = value.substring(1);
        String[] parts = value.split("\\.");
        if (parts.length < 2) return "";
        for (String part : parts) {
            if (part.isEmpty() || !part.matches("\\d+")) return "";
        }
        return value;
    }

    static int compareVersions(String left, String right) {
        String[] a = normalizeVersion(left).split("\\.");
        String[] b = normalizeVersion(right).split("\\.");
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            int av = i < a.length && !a[i].isEmpty() ? Integer.parseInt(a[i]) : 0;
            int bv = i < b.length && !b[i].isEmpty() ? Integer.parseInt(b[i]) : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    private static void deliver(Listener listener, ReleaseInfo release, Exception error) {
        new Handler(Looper.getMainLooper()).post(() -> listener.onComplete(release, error));
    }
}
