package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;

import com.wjnocal.novelreader.R;

import org.json.JSONException;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** One publisher, one writer, and a lock-free immutable snapshot for all foreground readers. */
public final class SourceUpdates {
    private static volatile SourceUpdates instance;
    private static final Executor BACKGROUND = Executors.newSingleThreadExecutor();
    private static final String CHECK = "check", INSTALL = "install", ATTEMPT = "attempt";
    private static final String RECHECK = "recheck_failed_sites";
    private static final AtomicReference<OnlineDownloadCancelToken> activeRecheck = new AtomicReference<>();
    private static final String RETRY_INSTALL = "retry_install";
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Runnable> listeners = new CopyOnWriteArraySet<>();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final SourceRuleStore store;
    private volatile String error;

    public static SourceUpdates get(Context context) {
        SourceUpdates result = instance;
        if (result == null) {
            synchronized (SourceUpdates.class) {
                result = instance;
                if (result == null) {
                    result = new SourceUpdates(context.getApplicationContext());
                    instance = result;
                }
            }
        }
        return result;
    }

    private SourceUpdates(Context context) {
        prefs = context.getSharedPreferences("novel_rule_updates", Context.MODE_PRIVATE);
        try {
            byte[] key = SourceCatalog.read(context.getResources().openRawResource(R.raw.source_catalog_key), 4096);
            byte[] versions = SourceCatalog.read(context.getAssets().open("source_versions.json"), SourceCatalog.MAX_INDEX);
            byte[] rules = SourceCatalog.read(context.getAssets().open("online_sources.json"), 2 * 1024 * 1024);
            store = new SourceRuleStore(versions, rules, key, new LocalFiles(context), new GitHub());
            error = store.recoveryMessage();
            if (!error.isEmpty()) prefs.edit().putBoolean(INSTALL, false).apply();
        } catch (IOException e) {
            throw new IllegalStateException("无法载入内置书源", e);
        }
    }

    List<OnlineBookSource> sources() throws JSONException { return store.sources(); }

    public static final class Row {
        public final String id, name, comment;
        public final int version, remoteVersion;
        public final boolean installed, updatable, incompatible, builtinOnly;
        private Row(String id, SourceRuleStore.State state) {
            this.id = id;
            SourceRuleStore.Rule local = state.active.get(id);
            SourceCatalog.Entry remote = state.remote == null ? null : state.remote.entries.get(id);
            installed = local != null;
            version = installed ? local.entry.version : 0;
            remoteVersion = remote == null ? 0 : remote.version;
            name = installed ? local.entry.name : remote.name;
            comment = installed ? local.comment : "";
            builtinOnly = "fanqie".equals(id);
            incompatible = remote != null && state.newer(remote) && remote.api > SourceCatalog.API;
            updatable = remote != null && !incompatible && state.newer(remote);
        }
    }

    public static final class Snapshot {
        public final List<Row> rows;
        public final int available, remoteRevision, remoteCount;
        public final long checkedAt;
        public final boolean autoCheck, autoUpdate, autoRecheck, canRollback, canReset, busy, bundledAhead;
        public final String error;

        private Snapshot(SourceUpdates updates) {
            SourceRuleStore.State state = updates.store.state();
            Set<String> ids = new LinkedHashSet<>(state.active.keySet());
            if (state.remote != null) ids.addAll(state.remote.entries.keySet());
            List<Row> result = new ArrayList<>();
            int count = 0;
            for (String id : ids) {
                Row row = new Row(id, state);
                if (row.updatable) count++;
                result.add(row);
            }
            rows = Collections.unmodifiableList(result);
            available = count;
            remoteRevision = state.remote == null ? 0 : state.remote.revision;
            remoteCount = state.remote == null ? 0 : state.remote.entries.size();
            checkedAt = state.checkedAt;
            bundledAhead = checkedAt > 0 && state.remote == null;
            autoCheck = updates.prefs.getBoolean(CHECK, true);
            autoUpdate = autoCheck && updates.prefs.getBoolean(INSTALL, false);
            autoRecheck = autoCheck && updates.prefs.getBoolean(RECHECK, false);
            canRollback = state.previous != null;
            canReset = state.hasOverrides();
            busy = updates.busy.get();
            error = updates.error;
        }
    }

    public Snapshot snapshot() { return new Snapshot(this); }
    public void addListener(Runnable listener) { listeners.add(listener); }
    public void removeListener(Runnable listener) { listeners.remove(listener); }
    private void notifyChanged() {
        main.post(() -> {
            for (Runnable listener : listeners) listener.run();
        });
    }

    public void setAutoCheck(boolean enabled) {
        SharedPreferences.Editor editor = prefs.edit().putBoolean(CHECK, enabled);
        if (!enabled) editor.putBoolean(INSTALL, false).remove(RETRY_INSTALL).remove(RECHECK);
        editor.apply();
        if (!enabled) cancelRecheck();
        notifyChanged();
    }

    public void setAutoRecheck(boolean enabled) {
        boolean allowed = enabled && prefs.getBoolean(CHECK, true);
        prefs.edit().putBoolean(RECHECK, allowed).apply();
        if (!allowed) cancelRecheck();
        notifyChanged();
    }

    public void setAutoUpdate(boolean enabled) {
        SharedPreferences.Editor editor = prefs.edit().putBoolean(INSTALL, enabled);
        if (enabled) editor.putBoolean(CHECK, true);
        else editor.remove(RETRY_INSTALL);
        editor.apply();
        notifyChanged();
    }

    private interface Operation { void run() throws IOException; }
    private Snapshot execute(Operation operation) throws IOException {
        if (!busy.compareAndSet(false, true)) throw new IOException("正在处理书源，请稍候");
        error = "";
        notifyChanged();
        try {
            operation.run();
        } catch (IOException e) {
            error = e.getMessage() == null ? "更新未完成，已保留当前规则" : e.getMessage();
            throw e;
        } finally {
            busy.set(false);
            notifyChanged();
        }
        return snapshot();
    }

    public Snapshot check() throws IOException {
        return execute(() -> store.check(System.currentTimeMillis(), true));
    }
    public Snapshot install(String id) throws IOException { return execute(() -> store.install(id, false)); }
    public Snapshot rollback() throws IOException {
        return execute(() -> {
            store.rollback();
            setAutoUpdate(false);
        });
    }
    public Snapshot reset() throws IOException {
        return execute(() -> {
            store.reset();
            setAutoUpdate(false);
        });
    }

    static void onForeground(Context context) {
        BACKGROUND.execute(() -> {
            SourceUpdates updates = get(context);
            try {
                updates.checkIfDue(System.currentTimeMillis());
            } catch (IOException ignored) {
                // The settings screen retains the reason. Never interrupt reading with a network error.
            }
        });
    }

    /** Runs on the foreground timer only. No periodic worker, wakeup or persistent socket. */
    static void recheckUnavailable(Context app) {
        OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        if (!activeRecheck.compareAndSet(null, token)) return;
        BACKGROUND.execute(() -> {
            try {
                if (!token.isCancelled()) get(app).probeDueSites(app, token);
            } catch (JSONException | java.util.concurrent.CancellationException ignored) {
                // Checking a site never changes a rule or interrupts the reader.
            } finally {
                activeRecheck.compareAndSet(token, null);
            }
        });
    }

    public static void cancelRecheck() {
        OnlineDownloadCancelToken token = activeRecheck.getAndSet(null);
        if (token != null) token.cancel();
    }

    private boolean rechecksEnabled() {
        return prefs.getBoolean(RECHECK, false) && prefs.getBoolean(CHECK, true);
    }

    private void probeDueSites(Context app, OnlineDownloadCancelToken token) throws JSONException {
        if (!rechecksEnabled()) return;
        SourceRuleStore.State rules = store.state();
        for (OnlineBookSource source : sources()) {
            if (token.isCancelled() || !rechecksEnabled() || rules != store.state()) return;
            if (!SourceAvailability.reserveRecheck(app, source, System.currentTimeMillis())) continue;
            SourceAvailability.probe(app, source, token);
            notifyChanged();
        }
    }

    void checkIfDue(long now) throws IOException {
        if (!prefs.getBoolean(CHECK, true)) return;
        long last = store.state().checkedAt;
        long attempt = prefs.getLong(ATTEMPT, 0);
        boolean retry = prefs.getBoolean(INSTALL, false) && prefs.getBoolean(RETRY_INSTALL, false);
        if (!retry && now >= last && now - last < TimeUnit.DAYS.toMillis(1)) return;
        if (now >= attempt && now - attempt < TimeUnit.HOURS.toMillis(1)) return;
        execute(() -> {
            if (!prefs.getBoolean(CHECK, true)) return;
            prefs.edit().putLong(ATTEMPT, now).apply();
            store.check(now);
            if (store.state().remote == null) {
                prefs.edit().remove(RETRY_INSTALL).apply();
                return;
            }
            if (prefs.getBoolean(INSTALL, false)) {
                try {
                    store.install(null, true);
                    prefs.edit().remove(RETRY_INSTALL).apply();
                } catch (IOException e) {
                    // A successful index fetch shouldn't delay a failed payload for a full day.
                    prefs.edit().putBoolean(RETRY_INSTALL, true).apply();
                    throw e;
                }
            }
        });
    }

    // Only public repository data. No reader cookies, user tokens, account client or arbitrary redirects.
    private static final class GitHub implements SourceRuleStore.Remote {
        private static final String RAW = "https://raw.githubusercontent.com/wjnocal/Zeroria-Sources/main/";
        private static final String API = "https://api.github.com/repos/wjnocal/Zeroria-Sources/contents/";
        private final OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build();

        @Override public byte[] fetch(String path, int limit, boolean alternate) throws IOException {
            // The raw CDN can return its previous successful response for five minutes
            // even when sent Cache-Control: no-cache. Each check needs a fresh cache key.
            String url = (alternate ? API + path + "?ref=main&" : RAW + path + "?")
                    + "check=" + System.currentTimeMillis();
            Request request = new Request.Builder().url(url)
                    .header("User-Agent", "Zeroria-SourceUpdates")
                    .header("Accept", alternate ? "application/vnd.github.raw+json" : "*/*")
                    .header("Cache-Control", "no-cache").build();
            try (Response response = client.newCall(request).execute()) {
                ResponseBody body = response.body();
                if (response.code() != 200 || body == null)
                    throw new IOException("规则仓库响应异常（HTTP " + response.code() + "）");
                if (body.contentLength() > limit) throw new IOException("书源文件超出允许大小");
                return SourceCatalog.read(body.byteStream(), limit);
            } catch (java.net.UnknownHostException | java.net.ConnectException | javax.net.ssl.SSLException e) {
                throw new IOException("无法连接书源仓库，请检查网络后重试", e);
            } catch (java.io.InterruptedIOException e) {
                throw new IOException("书源仓库连接超时，请稍后再试", e);
            }
        }
    }

    private static final class LocalFiles implements SourceRuleStore.Storage {
        private final File directory;
        LocalFiles(Context app) { directory = new File(app.getNoBackupFilesDir(), "novel-rules-v1"); }

        @Override public byte[] read(String name, int limit) throws IOException {
            try {
                return SourceCatalog.read(new AtomicFile(new File(directory, name)).openRead(), limit);
            } catch (FileNotFoundException absent) {
                return null;
            }
        }

        @Override public void write(String name, byte[] data) throws IOException {
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建书源目录");
            AtomicFile file = new AtomicFile(new File(directory, name));
            FileOutputStream stream = file.startWrite();
            try {
                stream.write(data);
                file.finishWrite(stream);
            } catch (IOException e) {
                file.failWrite(stream);
                throw new IOException("无法保存书源文件，请检查剩余空间", e);
            }
            if (!Arrays.equals(data, read(name, data.length))) throw new IOException("书源文件保存失败");
        }

        @Override public void prune(Set<String> keep) {
            File[] files = directory.listFiles();
            if (files == null) return;
            for (File file : files) {
                String name = file.getName();
                if (!keep.contains(name) && name.matches("(index|sig|rule)-[a-f0-9]{64}")) file.delete();
            }
        }
    }
}
