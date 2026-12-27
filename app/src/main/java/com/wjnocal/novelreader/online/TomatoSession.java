package com.wjnocal.novelreader.online;

import android.content.Context;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

/** Single operation, private staging directory, random authenticated loopback listener. */
public final class TomatoSession implements AutoCloseable {
    public interface Progress { void show(String text); }
    public static boolean available(Context context) {
        return android.os.Build.VERSION.SDK_INT >= 26 &&
                new File(context.getApplicationInfo().nativeLibraryDir, "libtomato.so").canExecute();
    }
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final OkHttpClient http = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .followRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(2, TimeUnit.SECONDS).readTimeout(55, TimeUnit.SECONDS).build();
    private final String secret = UUID.randomUUID().toString();
    private final File stage;
    private final Process process;
    private final String origin;
    private final Progress status;
    private JSONObject preview;

    @androidx.annotation.RequiresApi(26)
    public TomatoSession(Context context, Progress status) throws Exception {
        if (!available(context)) throw new IOException("需要 Android 8 以上的 ARM64 双引擎版");
        this.status = status;
        File exe = new File(context.getApplicationInfo().nativeLibraryDir, "libtomato.so");
        if (!exe.canExecute()) throw new IOException("未找到可执行的 ARM64 组件");
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            origin = "http://127.0.0.1:" + s.getLocalPort();
        }
        stage = new File(context.getCacheDir().getCanonicalFile(), "tomato-" + UUID.randomUUID());
        if (!stage.mkdir()) throw new IOException("无法创建缓存目录");
        ProcessBuilder pb = new ProcessBuilder(exe.toString(), "--server", "--data-dir", stage.toString());
        pb.directory(stage).redirectErrorStream(true).redirectOutput(new File("/dev/null"));
        pb.environment().put("TOMATO_WEB_PASSWORD", secret);
        pb.environment().put("TOMATO_WEB_ADDR", origin.substring(7));
        pb.environment().put("HOME", stage.toString());
        pb.environment().put("TMPDIR", stage.toString());
        // Embedded test binary is pinned at build time; updates must come through the APK.
        pb.environment().put("CARGO", "");
        try { process = pb.start(); }
        catch (IOException ex) { stage.delete(); throw new IOException("无法启动下载器：" + ex.getMessage()); }
    }

    public void start() throws Exception {
        status.show("正在启动本机下载器…");
        for (int i = 0; i < 50; i++) {
            checkRunning();
            try {
                request("/api/config", null);
                return;
            } catch (ConnectException waiting) {
                Thread.sleep(200);
            }
        }
        throw new IOException("本机下载器启动超时");
    }

    private void checkRunning() throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        try { throw new IOException("下载器提前退出，状态码 " + process.exitValue()); }
        catch (IllegalThreadStateException running) { /* still running */ }
    }

    private JSONObject request(String route, JSONObject post) throws Exception {
        checkRunning();
        Request.Builder req = new Request.Builder().url(origin + route)
                .header("Origin", origin).header("x-tomato-password", secret);
        if (post != null) req.post(RequestBody.create(post.toString(), JSON));
        try (Response resp = http.newCall(req.build()).execute()) {
            if (!resp.isSuccessful() || resp.body() == null)
                throw new IOException("下载器请求失败（HTTP " + resp.code() + "）");
            return new JSONObject(resp.body().string());
        }
    }

    public JSONArray search(String query) throws Exception {
        status.show("正在搜索番茄小说…");
        JSONObject data = request("/api/search?q=" + URLEncoder.encode(query, "UTF-8"), null);
        if (data.has("error")) throw new IOException("暂时无法搜索，可粘贴番茄作品链接");
        return data.getJSONArray("items");
    }

    JSONObject preview(String id) throws Exception {
        if (!id.matches("[0-9]{10,22}")) throw new IOException("作品编号错误");
        JSONObject config = request("/api/config/full", null);
        // Download in EPUB mode so downloaded_chapters.jsonl keeps raw XHTML (inline glyph <img> and all blocks),
        // then choose txt on finalize to skip Tomato's redundant image fetches and EPUB packaging.
        config.put("auto_clear_dump", false).put("auto_open_downloaded_files", false)
                .put("novel_format", "epub").put("bulk_files", false)
                .put("enable_audiobook", false)
                .put("ask_format_after_download", true).put("enable_segment_comments", false);
        request("/api/config/full", config);
        JSONObject saved = request("/api/config/full", null);
        if (saved.optBoolean("auto_clear_dump", true) || !"epub".equalsIgnoreCase(saved.optString("novel_format")))
            throw new IOException("无法保留原始章节缓存");
        status.show("Tomato · 正在核对目录…");
        preview = request("/api/preview/" + id, null);
        if (!id.equals(preview.optString("book_id")) || preview.optInt("chapter_count") < 1
                || preview.optString("book_name").trim().isEmpty()) throw new IOException("Tomato 目录异常");
        return preview;
    }

    File download(String id, int index) throws Exception {
        if (!id.matches("[0-9]{1,22}") || index < 0) throw new IOException("作品编号或范围错误");
        if (preview == null || !id.equals(preview.getString("book_id"))) throw new IOException("作品不匹配");
        JSONObject task = new JSONObject().put("book_id", id);
        if (index != 0) {
            if (preview.getInt("chapter_count") < index) throw new IOException("该序号超出目录");
            task.put("range_start", index).put("range_end", index);
        }
        status.show("正在获取章节…");
        long job = request("/api/jobs", task).getLong("id");
        long deadline = SystemClock.elapsedRealtime() + (index == 0 ? 3600000L : 150000L);
        while (SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(1100);
            JSONArray jobs = request("/api/jobs?id=" + job, null).getJSONArray("items");
            if (jobs.length() != 1) throw new IOException("下载任务已结束，未找到结果");
            JSONObject info = jobs.getJSONObject(0);
            if (!id.equals(info.getString("book_id"))) throw new IOException("下载任务与作品不符");
            String state = info.getString("state");
            if ("failed".equals(state) || "canceled".equals(state)) throw failure();
            JSONArray nameOptions = info.optJSONArray("book_name_options");
            if (nameOptions != null && nameOptions.length() > 0)
                request("/api/jobs/" + job + "/book_name", new JSONObject().put("value", JSONObject.NULL));
            JSONArray formatOptions = info.optJSONArray("format_options");
            if (formatOptions != null && formatOptions.length() > 0)
                request("/api/jobs/" + job + "/format", new JSONObject().put("value", "txt"));
            JSONObject progress = info.optJSONObject("progress");
            int total = progress == null ? 0 : progress.optInt("chapter_total");
            int saved = progress == null ? 0 : progress.optInt("saved_chapters");
            if (total > 0) status.show("正在下载 · " + saved + " / " + total);
            if (!"done".equals(state)) continue;
            JSONObject history = request("/api/history?limit=1", null).getJSONArray("items").optJSONObject(0);
            if (history == null || !id.equals(history.optString("book_id")) ||
                !"success".equals(history.optString("status")) || history.optInt("failed_chapters", -1) != 0)
                throw new IOException("下载不完整，未导入");
            int chapterCount = index == 0 ? preview.getInt("chapter_count") : 1;
            if (history.getInt("selected_chapters") != chapterCount || history.getInt("success_chapters") != chapterCount)
                throw new IOException("未确认所有章节完成，未导入");
            return stage;
        }
        throw new IOException("下载超时，请重新尝试");
    }

    private IOException failure() {
        try (BufferedReader log = new BufferedReader(new FileReader(TomatoCache.checked(stage,"logs/latest.log")))) {
            for (String line; (line=log.readLine())!=null;) {
                if (line.contains("tls handshake") || line.contains("IID 注册失败"))
                    return new IOException("Tomato 无法连接正文服务，请检查网络后重试，或选择原生公开章节");
            }
        } catch (IOException ignored) { }
        return new IOException("Tomato 未完成下载，未导入。请稍后重试");
    }

    public void cancel() {
        http.dispatcher().cancelAll();
        process.destroy();
    }

    @Override public void close() {
        cancel();
        boolean interrupted = false;
        while (true) {
            try { process.waitFor(); break; }
            catch (InterruptedException ignored) { interrupted = true; }
        }
        removeStage(stage);
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static void removeStage(File file) {
        try {
            File[] files = OsConstants.S_ISDIR(Os.lstat(file.getPath()).st_mode) ? file.listFiles() : null;
            if (files != null) for (File child : files) removeStage(child);
            file.delete();
        } catch (android.system.ErrnoException ignored) { /* Android may have already reclaimed the cache. */ }
    }
}
