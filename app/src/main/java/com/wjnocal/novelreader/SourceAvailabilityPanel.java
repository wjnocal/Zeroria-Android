package com.wjnocal.novelreader;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.view.ViewCompat;

import com.wjnocal.novelreader.online.OnlineBookSource;
import com.wjnocal.novelreader.online.OnlineDownloadCancelToken;
import com.wjnocal.novelreader.online.OnlineSourceRepository;
import com.wjnocal.novelreader.online.SourceAvailability;
import com.wjnocal.novelreader.online.SourceAvailability.Check;
import com.wjnocal.novelreader.online.SourceAvailability.Status;
import com.wjnocal.novelreader.online.SourceUpdates;
import com.wjnocal.novelreader.online.SourceUpdates.Row;

import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Date;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static com.wjnocal.novelreader.Ink.*;

/** Opening or recreating this panel only reads local status. Manual probes are cancellable. */
final class SourceAvailabilityPanel {
    private static final int LIMIT = 3;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Shared across windows so even a fast close/reopen cannot exceed three site requests.
    private static final ThreadPoolExecutor WORK = new ThreadPoolExecutor(
            LIMIT, LIMIT, 20, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    static { WORK.allowCoreThreadTimeOut(true); }

    private final Context context;
    private final Runnable expiration = this::expireStatus;
    private final SimpleDateFormat date = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
    private final Map<String, Indicator> indicators = new LinkedHashMap<>();
    private final Map<String, Site> sites = new LinkedHashMap<>();
    private Map<String, Integer> versions;
    private Batch active;
    private TextView button, summary;
    private ProgressBar progress;
    private boolean loading, failed;
    private String lastRun = "";

    SourceAvailabilityPanel(Context context) {
        this.context = context;
    }

    // Rebuilding rule rows (e.g. when a background catalogue refresh completes) need not
    // interrupt a running check unless a source was added, removed or changed version.
    void attach(LinearLayout body, List<Row> rows) {
        Map<String, Integer> current = new LinkedHashMap<>();
        for (Row item : rows) if (item.installed) current.put(item.id, item.version);
        if (!current.equals(versions)) {
            leave();
            versions = current;
            load();
        }
        refreshLocalStatus(false);
        indicators.clear();
        LinearLayout card = column(context);
        card.setBackground(Ink.card(context, 20));
        pad(card, 16, 12, 14, 14);
        TextView title = text(context, "站点可用性", 18, TEXT, true);
        ViewCompat.setAccessibilityHeading(title, true);
        button = action(context, "检测全部", false, v -> {
            if (active != null) cancel();
            else if (failed) load();
            else start(null);
        });
        LinearLayout head = actionRow(title, button);
        head.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(head);
        TextView detail = text(context, "仅访问已启用书源的站点首页，不发送搜索词。连续 3 次连接失败才标记异常，恢复后自动解除。",
                13, MUTED, false);
        detail.setLineSpacing(dp(context, 3), 1);
        pad(detail, 0, 8, 0, 0);
        card.addView(detail);
        summary = text(context, "", 13, ACCENT, true);
        pad(summary, 0, 10, 0, 0);
        card.addView(summary);
        progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        card.addView(progress, size(context, -1, 10));
        body.addView(card);
        header();
    }

    void addRow(LinearLayout entry, Row item) {
        LinearLayout line = row(context);
        pad(line, 16, 0, 10, 8);
        LinearLayout labels = column(context);
        pad(labels, 0, 0, 6, 0);
        TextView label = text(context, "", 14, MUTED, true);
        TextView when = text(context, "", 12, MUTED, false);
        labels.addView(label);
        labels.addView(when);
        line.addView(labels, flex());
        TextView retry = action(context, "复测", false, v -> start(item.id));
        retry.setContentDescription("复测" + item.name);
        line.addView(retry);
        entry.addView(line);
        indicators.put(item.id, new Indicator(label, when, retry, labels));
        bind(item.id);
    }

    void leave() {
        MAIN.removeCallbacks(expiration);
        if (active != null) active.token.cancel();
        active = null;
        versions = null;
        indicators.clear();
        sites.clear();
        summary = button = null;
        progress = null;
        lastRun = "";
    }

    private void load() {
        if (versions == null) return;
        loading = true;
        failed = false;
        if (button != null) header();
        WeakReference<SourceAvailabilityPanel> owner = new WeakReference<>(this);
        Context app = context.getApplicationContext();
        Map<String, Integer> request = versions;
        WORK.execute(() -> {
            Map<String, Site> loaded = new LinkedHashMap<>();
            try {
                for (OnlineBookSource source : new OnlineSourceRepository(app).loadAllSources()) {
                    Integer version = request.get(source.id);
                    if (version != null && version == source.ruleVersion && source.enabled) {
                        loaded.put(source.id, new Site(source, SourceAvailability.status(app, source)));
                    }
                }
            } catch (Exception error) {
                MAIN.post(() -> loaded(owner, request, null));
                return;
            }
            MAIN.post(() -> loaded(owner, request, loaded));
        });
    }

    private static void loaded(WeakReference<SourceAvailabilityPanel> owner,
                               Map<String, Integer> request, Map<String, Site> loaded) {
        SourceAvailabilityPanel panel = owner.get();
        if (panel == null || panel.versions != request) return;
        panel.loading = false;
        panel.failed = loaded == null;
        if (loaded != null) panel.sites.putAll(loaded);
        panel.refreshControls();
    }

    private void start(String id) {
        if (versions == null || active != null || loading || failed || sites.isEmpty()) return;
        if (id != null && !sites.containsKey(id)) return;
        SourceUpdates.cancelRecheck();
        active = new Batch(id == null ? sites.values() : java.util.Collections.singleton(sites.get(id)));
        lastRun = "";
        refreshControls();
        dispatch();
    }

    private void dispatch() {
        Batch batch = active;
        while (batch.running < LIMIT && !batch.queue.isEmpty()) {
            Site site = batch.queue.removeFirst();
            batch.running++;
            site.running = true;
            bind(site.source.id);
            Context app = context.getApplicationContext();
            WeakReference<SourceAvailabilityPanel> owner = new WeakReference<>(this);
            WORK.execute(() -> {
                if (batch.token.isCancelled()) return;
                Check result;
                Status status;
                try {
                    result = SourceAvailability.probe(app, site.source, batch.token);
                    batch.token.throwIfCancelled();
                    status = SourceAvailability.status(app, site.source);
                } catch (CancellationException cancelled) {
                    if (batch.token.isCancelled()) return;
                    result = Check.UNKNOWN;
                    status = null;
                } catch (Exception failed) {
                    result = Check.UNKNOWN;
                    status = null;
                }
                Check outcome = result;
                Status stored = status;
                MAIN.post(() -> {
                    SourceAvailabilityPanel panel = owner.get();
                    if (panel != null && panel.active == batch) panel.finished(site, outcome, stored);
                });
            });
        }
    }

    private void finished(Site site, Check result, Status status) {
        site.running = false;
        site.outcome = result;
        if (status != null) site.status = status;
        active.running--;
        active.done++;
        active.counts.merge(result, 1, Integer::sum);
        if (active.done == active.total) {
            lastRun = active.total == 1 ? "检测完成" : active.summary();
            active = null;
            refreshControls();
        } else {
            // Update only the completed row, its successor and the compact progress display.
            bind(site.source.id);
            header();
            dispatch();
        }
    }

    private void cancel() {
        lastRun = "已取消，完成 " + active.done + " / " + active.total;
        active.token.cancel();
        active = null;
        for (Site site : sites.values()) site.running = false;
        refreshControls();
    }

    private void expireStatus() {
        if (versions == null) return;
        refreshLocalStatus(true);
        header();
    }

    // Only schedule the earliest visible expiry. Refreshed rules or a completed batch
    // replace this one-shot callback. On expiry only changed rows need to be rebound.
    private void refreshLocalStatus(boolean rebind) {
        MAIN.removeCallbacks(expiration);
        if (active != null) return;
        long next = Long.MAX_VALUE;
        for (Site site : sites.values()) {
            Status latest = SourceAvailability.status(context, site.source);
            if (latest.lastChecked != site.status.lastChecked || latest.result != site.status.result
                    || latest.failures != site.status.failures) {
                site.status = latest;
                site.outcome = null;
                lastRun = "";
                if (rebind) bind(site.source.id);
            }
            next = Math.min(next, latest.expiresAt());
        }
        if (next != Long.MAX_VALUE) {
            MAIN.postDelayed(expiration, Math.max(16L, next - System.currentTimeMillis()));
        }
    }

    private void refreshControls() {
        refreshLocalStatus(false);
        header();
        for (String id : indicators.keySet()) bind(id);
    }

    private void header() {
        boolean running = active != null;
        String action = running ? "取消检测" : failed ? "重新载入" : "检测全部";
        button.setText(action);
        button.setEnabled(!loading && (failed || !sites.isEmpty()));
        button.setAlpha(button.isEnabled() ? 1f : .55f);
        progress.setVisibility(running ? View.VISIBLE : View.GONE);
        String message;
        if (running) {
            message = "正在检测 " + active.done + " / " + active.total;
            progress.setMax(active.total);
            progress.setProgress(active.done);
        } else if (loading) message = "正在读取检测记录…";
        else if (failed) message = "暂时无法读取书源，请重新载入";
        else if (!lastRun.isEmpty()) message = lastRun;
        else if (sites.isEmpty()) message = "没有已启用的书源";
        else {
            int unavailable = 0;
            for (Site site : sites.values()) if (site.status.unavailable()) unavailable++;
            message = "已启用 " + sites.size() + " 个";
            if (unavailable > 0) message += "  ·  " + unavailable + " 个暂时不可用";
        }
        summary.setText(message);
    }

    private void bind(String id) {
        Indicator indicator = indicators.get(id);
        if (indicator == null) return;
        Site site = sites.get(id);
        boolean enabled = site != null && active == null;
        indicator.retry.setVisibility(site != null || loading ? View.VISIBLE : View.INVISIBLE);
        indicator.retry.setEnabled(enabled);
        indicator.retry.setAlpha(enabled ? 1f : .5f);
        String label;
        int color = MUTED;
        long checked = 0;
        boolean openable = false;
        if (site == null) {
            label = loading ? "读取中…" : failed ? "暂无状态" : "未启用";
        } else if (site.running) {
            label = "检测中…";
            color = ACCENT;
        } else {
            Status status = site.status;
            checked = status.lastChecked;
            if (site.outcome == Check.OFFLINE || site.outcome == Check.UNKNOWN) {
                checked = 0;
                label = site.outcome == Check.OFFLINE ? "网络不可用" : "未能确认";
            } else if (status.unavailable()) {
                label = "站点暂时不可用";
                color = danger();
            } else if (SourceAvailability.isRestriction(status.result)) {
                label = SourceAvailability.restrictionLabel(status.result);
                if (status.result == Check.RATE_LIMITED) label += " · 请稍后再试";
                else openable = true;
            } else if (status.failures > 0) {
                label = "连接失败 " + status.failures + "/" + SourceAvailability.LIMIT;
            } else if (status.available()) {
                label = "站点可访问";
                color = ACCENT;
            } else label = "未检测";
        }
        if (openable && indicator.open == null) {
            indicator.open = action(context, "打开官网", false, v ->
                    context.startActivity(BrowserActivity.createIntent(context, site.source.baseUrl)));
            indicator.open.setContentDescription("打开" + site.source.name + "官网");
            indicator.labels.addView(indicator.open, size(context, -2, -2));
        } else if (!openable && indicator.open != null) {
            indicator.labels.removeView(indicator.open);
            indicator.open = null;
        }
        indicator.label.setText(label);
        indicator.label.setTextColor(color);
        indicator.when.setVisibility(checked > 0 ? View.VISIBLE : View.GONE);
        indicator.when.setText(checked > 0 ? date.format(new Date(checked)) : null);
    }

    private static final class Indicator {
        final TextView label, when, retry;
        final LinearLayout labels;
        TextView open;

        Indicator(TextView label, TextView when, TextView retry, LinearLayout labels) {
            this.labels = labels;
            this.label = label;
            this.when = when;
            this.retry = retry;
        }
    }

    private static final class Site {
        final OnlineBookSource source;
        Status status;
        Check outcome;
        boolean running;

        Site(OnlineBookSource source, Status status) {
            this.source = source;
            this.status = status;
        }
    }

    private static final class Batch {
        final OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        final ArrayDeque<Site> queue;
        final int total;
        final Map<Check,Integer> counts = new EnumMap<>(Check.class);
        int running, done;

        String summary() {
            StringBuilder info = new StringBuilder("已完成 ").append(total).append(" 个，")
                    .append(counts.getOrDefault(Check.SUCCESS, 0)).append(" 个可访问");
            for (Map.Entry<Check, Integer> entry : counts.entrySet()) {
                Check result = entry.getKey();
                if (result == Check.SUCCESS) continue;
                String label = result == Check.FAILED ? "连接失败" : result == Check.OFFLINE
                        ? "检测时网络不可用" : SourceAvailability.restrictionLabel(result);
                info.append("，").append(entry.getValue()).append(" 个").append(label);
            }
            return info.toString();
        }

        Batch(Collection<Site> entries) {
            queue = new ArrayDeque<>(entries);
            total = queue.size();
        }
    }
}
