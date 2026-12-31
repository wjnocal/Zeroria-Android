package com.wjnocal.novelreader;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.wjnocal.novelreader.online.SourceUpdates;
import com.wjnocal.novelreader.online.SourceUpdates.Row;
import com.wjnocal.novelreader.online.SourceUpdates.Snapshot;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static com.wjnocal.novelreader.Ink.*;

/** Manage novel rule data separately from application updates and source selection. */
public final class SourceUpdatesActivity extends AppCompatActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable listener = this::onRulesChanged;
    private SourceUpdates updates;
    private SourceAvailabilityPanel availability;
    private ScrollView scroll;
    private LinearLayout body;
    private TextView title;
    private boolean all, started;
    private int homeY, restoredY, operation;
    private String failure;

    static String summary(Context context) {
        int count = SourceUpdates.get(context).snapshot().available;
        return count > 0 ? context.getString(R.string.rules_pending, count)
                : context.getString(R.string.rules_entry);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ink.configure(this);
        bars(this);
        updates = SourceUpdates.get(this);
        availability = new SourceAvailabilityPanel(this);
        LinearLayout root = column(this);
        safe(root);
        root.setBackgroundColor(PAPER);
        LinearLayout top = row(this);
        int gutter = TabletLayout.enabled(this) ? 16
                : Math.max(16, (getResources().getConfiguration().screenWidthDp - 640) / 2);
        pad(top, gutter - 12, 4, gutter, 4);
        top.addView(ComicUi.button(this, 10, getString(R.string.rules_back), this::back), size(this, 48, 48));
        title = text(this, "", 22, TEXT, true);
        top.addView(title, flex());
        root.addView(top);
        scroll = new ScrollView(this);
        body = column(this);
        pad(body, gutter, 8, gutter, 30);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(TabletLayout.center(root, 672));
        if (saved != null) {
            all = saved.getBoolean("all");
            homeY = saved.getInt("homeY");
            restoredY = saved.getInt("scrollY");
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("all", all);
        out.putInt("scrollY", scroll.getScrollY());
        out.putInt("homeY", homeY);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        updates.addListener(listener);
        render(restoredY);
    }

    @Override protected void onStop() {
        restoredY = scroll.getScrollY();
        started = false;
        availability.leave();
        updates.removeListener(listener);
        super.onStop();
    }

    @Override protected void onDestroy() {
        // Leaving the screen must not interrupt a rule set being committed.
        worker.shutdown();
        super.onDestroy();
    }

    private void back() {
        if (!all) {
            finish();
            return;
        }
        availability.leave();
        all = false;
        render(homeY);
        reveal(body);
    }

    private void onRulesChanged() {
        if (operation == 0 && started) {
            failure = null;
            render(scroll.getScrollY());
        }
    }

    private void render(int y) {
        if (!started || isFinishing() || isDestroyed()) return;
        Snapshot state = updates.snapshot();
        boolean busy = operation != 0 || state.busy;
        title.setText(all ? R.string.rules_all : R.string.rules_title);
        body.removeAllViews();
        int installed = 0, additions = 0, incompatible = 0;
        for (Row item : state.rows) {
            if (item.installed) installed++;
            if (item.updatable && !item.installed) additions++;
            if (item.incompatible) incompatible++;
        }
        String error = TextUtils.isEmpty(failure) ? state.error : failure;
        if (all) {
            availability.attach(body, state.rows);
            if (busy) note(getString(operation != 0 ? operation : R.string.rules_working), ACCENT);
            else if (!TextUtils.isEmpty(error)) note(error, danger());
            LinearLayout list = ComicUi.group(body, getString(R.string.rules_count, installed));
            for (Row item : state.rows) rule(list, item, busy, true);
        } else {
            summaryCard(state, installed, additions, incompatible, busy, error);
            if (state.available > 0) {
                LinearLayout pending = ComicUi.group(body, getString(R.string.rules_changed));
                for (Row item : state.rows) if (item.updatable) rule(pending, item, busy, false);
            }
            if (incompatible > 0) {
                LinearLayout skipped = ComicUi.group(body, getString(R.string.rules_incompatible));
                for (Row item : state.rows) if (item.incompatible) rule(skipped, item, true, false);
            }
            preferences(state, busy);
        }
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void summaryCard(Snapshot state, int installed, int additions, int incompatible,
                             boolean busy, String error) {
        LinearLayout card = column(this);
        card.setBackground(Ink.card(this, 22));
        pad(card, 16, 18, 16, 16);
        LinearLayout heading = row(this);
        if (busy) {
            ProgressBar progress = new ProgressBar(this);
            pad(progress, 6, 6, 6, 6);
            heading.addView(progress, size(this, 42, 42));
        } else {
            ImageView mark = new ImageView(this);
            boolean latest = state.checkedAt > 0 && state.available == 0 && incompatible == 0
                    && TextUtils.isEmpty(error);
            mark.setImageDrawable(icon(this, latest ? 23 : state.available > 0 ? 17 : 26, ACCENT, 22));
            mark.setBackground(shape(this, SOFT, 15));
            pad(mark, 10, 10, 10, 10);
            heading.addView(mark, size(this, 42, 42));
        }
        LinearLayout info = column(this);
        pad(info, 12, 0, 0, 0);
        String status;
        if (busy) status = getString(operation != 0 ? operation : R.string.rules_working);
        else if (state.available > 0) status = getString(R.string.rules_pending, state.available);
        else if (!TextUtils.isEmpty(error)) status = getString(R.string.rules_failure);
        else if (incompatible > 0) status = getString(R.string.rules_attention);
        else if (state.bundledAhead) status = getString(R.string.rules_bundled_ahead);
        else status = getString(state.checkedAt == 0 ? R.string.rules_unchecked : R.string.rules_current);
        TextView label = text(this, status, 19, TEXT, true);
        ViewCompat.setAccessibilityHeading(label, true);
        info.addView(label);
        String detail = getString(R.string.rules_count, installed);
        if (state.checkedAt > 0) {
            String last = DateUtils.formatDateTime(this, state.checkedAt,
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH);
            detail = getString(R.string.rules_checked, detail, last);
        }
        if (state.remoteRevision > 0) {
            detail += "\n" + getString(R.string.rules_remote_catalog, state.remoteRevision, state.remoteCount);
        }
        TextView meta = text(this, detail, 13, MUTED, false);
        pad(meta, 0, 4, 0, 0);
        info.addView(meta);
        heading.addView(info, flex());
        card.addView(heading);
        if (!busy && !TextUtils.isEmpty(error)) {
            TextView issue = text(this, error, 14, danger(), false);
            pad(issue, 0, 12, 0, 0);
            card.addView(issue);
        }
        TextView check = action(this, getString(R.string.rules_check), state.available == 0,
                v -> run(R.string.rules_checking, 0, SourceUpdates::check));
        enabled(check, !busy);
        LinearLayout actions;
        if (state.available > 0) {
            TextView install = action(this, getString(R.string.rules_update_all), true,
                    v -> updateAll(additions));
            enabled(install, !busy);
            actions = actionRow(check, install);
        } else {
            actions = actionRow(check);
        }
        pad(actions, 0, 16, 0, 0);
        card.addView(actions);
        body.addView(card);
    }

    private void rule(LinearLayout list, Row item, boolean busy, boolean showComment) {
        LinearLayout line = row(this);
        pad(line, 16, 12, 14, 12);
        LinearLayout labels = column(this);
        labels.addView(text(this, item.name, 16, TEXT, true));
        String version = item.installed ? getString(R.string.rules_version, item.version)
                : getString(R.string.rules_no_local);
        if (item.builtinOnly) version = getString(R.string.rules_native);
        else if (item.remoteVersion > 0) version = getString(R.string.rules_versions, version, item.remoteVersion);
        TextView meta = text(this, version, 13, MUTED, false);
        pad(meta, 0, 4, 6, 0);
        labels.addView(meta);
        if (item.incompatible) labels.addView(text(this, getString(R.string.rules_incompatible), 13, ACCENT, true));
        line.addView(labels, flex());
        if (item.updatable) {
            String label = getString(item.installed ? R.string.rules_update : R.string.rules_add);
            TextView install = action(this, label, false, v -> install(item.id));
            install.setContentDescription(getString(R.string.rules_action_label, label, item.name));
            enabled(install, !busy);
            line.addView(install);
        }
        if (showComment && (item.installed || !TextUtils.isEmpty(item.comment))) {
            LinearLayout entry = column(this);
            entry.addView(line);
            if (!TextUtils.isEmpty(item.comment)) {
                TextView description = text(this, getString(R.string.rules_current_note, item.comment), 14, MUTED, false);
                description.setLineSpacing(dp(this, 3), 1);
                pad(description, 16, 0, 16, item.installed ? 4 : 13);
                entry.addView(description);
            }
            if (item.installed) availability.addRow(entry, item);
            list.addView(entry);
        } else list.addView(line);
    }

    private void preferences(Snapshot state, boolean busy) {
        LinearLayout settings = ComicUi.group(body, getString(R.string.rules_preferences));
        ComicUi.option(settings, 0, getString(R.string.rules_all), getString(R.string.rules_all_summary), () -> {
            homeY = scroll.getScrollY();
            all = true;
            render(0);
            reveal(body);
        });
        toggle(settings, R.string.rules_auto_check, R.string.rules_auto_check_note,
                state.autoCheck, busy, updates::setAutoCheck);
        toggle(settings, R.string.rules_auto_update, R.string.rules_auto_update_note,
                state.autoUpdate, busy, updates::setAutoUpdate);
        toggle(settings, R.string.rules_auto_recheck, R.string.rules_auto_recheck_note,
                state.autoRecheck, busy || !state.autoCheck, updates::setAutoRecheck);
        if (state.canRollback || state.canReset) {
            LinearLayout restore = ComicUi.group(body, getString(R.string.rules_recovery));
            if (state.canRollback) enabled(ComicUi.option(restore, 24,
                    getString(R.string.rules_rollback), "", () -> recover(false)), !busy);
            if (state.canReset) enabled(ComicUi.option(restore, 12,
                    getString(R.string.rules_reset), "", () -> recover(true)), !busy);
        }
        note(getString(R.string.rules_official), MUTED);
    }

    private void note(String message, int color) {
        TextView label = text(this, message, 13, color, false);
        pad(label, 4, 14, 4, 0);
        body.addView(label);
    }

    private void toggle(LinearLayout box, int label, int note, boolean on, boolean busy, Consumer<Boolean> save) {
        String title = getString(label);
        LinearLayout line = ComicUi.option(box, -1, title, getString(note), null);
        MaterialSwitch toggle = new MaterialSwitch(this);
        toggle.setContentDescription(title);
        toggle.setChecked(on);
        ComicUi.styleSwitch(toggle);
        toggle.setEnabled(!busy);
        toggle.setOnCheckedChangeListener((v, checked) -> save.accept(checked));
        line.addView(toggle);
        line.setOnClickListener(v -> toggle.performClick());
        enabled(line, !busy);
        ripple(line);
    }

    private static void enabled(View view, boolean on) {
        view.setEnabled(on);
        view.setAlpha(on ? 1f : .55f);
    }

    private void updateAll(int additions) {
        if (additions == 0) install(null);
        else new Ink.Prompt(this)
                .setTitle(getString(R.string.rules_add_confirm))
                .setMessage(getString(R.string.rules_add_message, additions))
                .setNegativeButton(getString(R.string.rules_cancel), null)
                .setPositiveButton(getString(R.string.rules_update_all), (d, i) -> install(null))
                .show();
    }

    private void install(String id) {
        run(R.string.rules_updating, R.string.rules_updated, manager -> manager.install(id));
    }

    private void recover(boolean reset) {
        new Ink.Prompt(this)
                .setTitle(getString(reset ? R.string.rules_confirm_reset : R.string.rules_confirm_rollback))
                .setMessage(getString(reset ? R.string.rules_reset_message : R.string.rules_rollback_message))
                .setNegativeButton(getString(R.string.rules_cancel), null)
                .setPositiveButton(getString(reset ? R.string.rules_reset : R.string.rules_rollback), (d, i) ->
                        run(R.string.rules_restoring, R.string.rules_restored, reset ? SourceUpdates::reset : SourceUpdates::rollback))
                .show();
    }

    private interface Task {
        Snapshot execute(SourceUpdates manager) throws IOException;
    }

    private void run(int status, int success, Task task) {
        if (operation != 0 || updates.snapshot().busy) return;
        failure = null;
        operation = status;
        render(scroll.getScrollY());
        // A batch can outlive this window, e.g. across a rotation. Its work only
        // needs the application-scoped manager, never the old view hierarchy.
        SourceUpdates manager = updates;
        WeakReference<SourceUpdatesActivity> owner = new WeakReference<>(this);
        worker.execute(() -> {
            try {
                report(owner, success, task.execute(manager).error);
            } catch (IOException ex) {
                report(owner, -1, ex.getMessage());
            }
        });
    }

    private static void report(WeakReference<SourceUpdatesActivity> owner, int success, String error) {
        SourceUpdatesActivity screen = owner.get();
        if (screen != null) screen.runOnUiThread(() -> screen.finishTask(success, error));
    }

    private void finishTask(int success, String error) {
        operation = 0;
        failure = success < 0 && TextUtils.isEmpty(error) ? getString(R.string.rules_retry) : error;
        if (!started || isFinishing() || isDestroyed()) return;
        render(TextUtils.isEmpty(failure) ? scroll.getScrollY() : 0);
        if (success > 0 && TextUtils.isEmpty(failure)) Toast.makeText(this, success, Toast.LENGTH_SHORT).show();
    }
}
