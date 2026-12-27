package com.wjnocal.novelreader;


import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.sync.SyncCancellationToken;
import com.wjnocal.novelreader.sync.SyncPreferences;
import com.wjnocal.novelreader.sync.SyncRepository;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** WebDAV configuration and complete-library sync controls. */
public class SyncActivity extends AppCompatActivity {
    private final LocalNetworkAccess network = new LocalNetworkAccess(this);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private EditText urlInput;
    private EditText usernameInput;
    private EditText passwordInput;
    private TextView passwordToggle;
    private TextView statusText;
    private TextView lastSyncText;
    private TextView saveButton;
    private TextView syncButton;
    private TextView cancelButton;
    private ProgressBar progressBar;
    private SyncCancellationToken activeCancellation;
    private boolean passwordVisible;

    @Override protected void onCreate(Bundle state) { super.onCreate(state); hideSystemBars(); buildScreen(); refreshConfiguration(); }
    @Override protected void onResume() { super.onResume(); hideSystemBars(); refreshStatus(); }
    @Override public void onWindowFocusChanged(boolean hasFocus) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideSystemBars(); }
    @Override protected void onDestroy() { if (activeCancellation != null) activeCancellation.cancel(); executor.shutdownNow(); super.onDestroy(); }

    private void buildScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ink.PAPER);
        LinearLayout content = Ink.column(this);
        Ink.pad(content, 18, 10, 18, 24);
        scroll.addView(content);

        LinearLayout header = Ink.row(this);
        TextView back = new TextView(this);
        Ink.tool(back, 10, "返回");
        back.setOnClickListener(v -> finish());
        header.addView(back, Ink.size(this, 48, 48));
        TextView title = Ink.text(this, "WebDAV 同步", 23, Ink.TEXT, true);
        Ink.pad(title, 12, 0, 0, 0);
        header.addView(title, Ink.flex());
        content.addView(header);
        TextView hint = Ink.text(this, "使用自己的 WebDAV 服务器同步书架、书籍、笔记和阅读记录", 14, Ink.MUTED, false);
        hint.setLineSpacing(dp(3), 1f);
        Ink.pad(hint, 2, 12, 2, 0);
        content.addView(hint);

        LinearLayout configCard = card();
        urlInput = input("https://example.com/dav/");
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        configCard.addView(label("服务器地址", urlInput));
        configCard.addView(urlInput);
        usernameInput = input("用户名");
        configCard.addView(label("WebDAV 用户名", usernameInput));
        configCard.addView(usernameInput);
        passwordInput = input("密码");
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        configCard.addView(label("密码", passwordInput));
        LinearLayout passwordRow = Ink.row(this);
        passwordRow.addView(passwordInput, Ink.flex());
        passwordToggle = Ink.text(this, "显示", 14, Ink.ACCENT, true);
        Ink.pad(passwordToggle, 12, 8, 8, 8);
        passwordToggle.setMinHeight(dp(48));
        passwordToggle.setOnClickListener(v -> togglePassword());
        Ink.ripple(passwordToggle);
        passwordRow.addView(passwordToggle);
        configCard.addView(passwordRow);
        TextView test = Ink.action(this, "测试连接", false, v -> testConnection());
        saveButton = Ink.action(this, "保存并同步", true, v -> saveAndSync());
        configCard.addView(Ink.actionRow(test, saveButton), marginTop(dp(18)));
        if (network.needsPermission()) {
            configCard.addView(Ink.action(this, "使用局域网服务器", false, button ->
                    network.request(() -> button.setVisibility(View.GONE))), marginTop(dp(8)));
        }

        LinearLayout stateCard = card();
        LinearLayout status = Ink.row(this);
        status.addView(Ink.text(this, "同步状态", 18, Ink.TEXT, true), Ink.flex());
        TextView disconnect = Ink.text(this, "断开 WebDAV", 14, Ink.ACCENT, true);
        Ink.pad(disconnect, 8, 6, 0, 6);
        disconnect.setMinHeight(dp(48));
        Ink.ripple(disconnect);
        disconnect.setOnClickListener(v -> confirmDisconnect());
        status.addView(disconnect);
        stateCard.addView(status);
        statusText = Ink.text(this, "未同步", 15, Ink.TEXT, false);
        stateCard.addView(statusText);
        lastSyncText = Ink.text(this, "最近同步：从未", 13, Ink.MUTED, false);
        stateCard.addView(lastSyncText, marginTop(dp(6)));
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ink.ACCENT));
        progressBar.setVisibility(View.GONE);
        stateCard.addView(progressBar, marginTop(dp(16)));
        syncButton = Ink.action(this, "立即同步", true, v -> startSync());
        stateCard.addView(syncButton, marginTop(dp(16)));
        cancelButton = Ink.action(this, "取消同步", false, v -> {
            if (activeCancellation != null) activeCancellation.cancel();
        });
        cancelButton.setVisibility(View.GONE);
        stateCard.addView(cancelButton, marginTop(dp(16)));

        // Put the action users need first, without hiding the editable connection details.
        boolean configured = SyncPreferences.isEnabled(this);
        content.addView(configured ? stateCard : configCard, marginTop(dp(16)));
        content.addView(configured ? configCard : stateCard, marginTop(dp(12)));
        Ink.safe(scroll);
        setContentView(scroll);
    }

    private void refreshConfiguration() { SyncPreferences.Config c = SyncPreferences.get(this); urlInput.setText(c.url); usernameInput.setText(c.username); passwordInput.setText(c.password); refreshStatus(); }
    private void refreshStatus() { if (statusText == null) return; statusText.setText(SyncPreferences.status(this)); long last = SyncPreferences.lastSync(this); lastSyncText.setText(last <= 0 ? "最近同步：从未" : "最近同步：" + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(last))); boolean ready = SyncPreferences.isEnabled(this) && activeCancellation == null; syncButton.setEnabled(ready); syncButton.setAlpha(ready ? 1f : 0.45f); }
    private SyncPreferences.Config readConfig() { SyncPreferences.Config c = new SyncPreferences.Config(); c.url = urlInput.getText().toString().trim(); c.username = usernameInput.getText().toString().trim(); c.password = passwordInput.getText().toString(); return c; }

    private void testConnection() { SyncPreferences.Config c = readConfig(); if (!c.isComplete()) { Toast.makeText(this, "请填写服务器地址、用户名和密码", Toast.LENGTH_SHORT).show(); return; } if (network.defer(c.url, this::testConnection)) return; saveButton.setEnabled(false); executor.execute(() -> { try { new SyncRepository(this).testConnection(c); runOnUiThread(() -> Toast.makeText(this, "连接成功", Toast.LENGTH_SHORT).show()); } catch (Exception e) { runOnUiThread(() -> Toast.makeText(this, "连接失败：" + message(e), Toast.LENGTH_LONG).show()); } finally { runOnUiThread(() -> saveButton.setEnabled(true)); } }); }
    private void saveAndSync() { SyncPreferences.Config c = readConfig(); if (!c.isComplete()) { Toast.makeText(this, "请填写服务器地址、用户名和密码", Toast.LENGTH_SHORT).show(); return; } if (network.defer(c.url, this::saveAndSync)) return; try { SyncPreferences.save(this, c); Toast.makeText(this, "WebDAV 配置已保存", Toast.LENGTH_SHORT).show(); startSync(); } catch (Exception e) { Toast.makeText(this, message(e), Toast.LENGTH_LONG).show(); } }

    private void startSync() {
        if (activeCancellation != null || network.defer(SyncPreferences.get(this).url, this::startSync)) return;
        SyncCancellationToken token = new SyncCancellationToken();
        activeCancellation = token; progressBar.setProgress(0); progressBar.setVisibility(View.VISIBLE); cancelButton.setVisibility(View.VISIBLE); syncButton.setVisibility(View.GONE); saveButton.setEnabled(false); saveButton.setAlpha(.45f);
        executor.execute(() -> {
            SyncRepository repository = new SyncRepository(this);
            SyncRepository.ProgressConflictException conflict = null;
            Exception failure = null;
            boolean completed = false;
            try {
                repository.sync(token, (message, percent) -> runOnUiThread(() -> { statusText.setText(message); progressBar.setProgress(percent); }));
                completed = true;
            } catch (SyncRepository.ProgressConflictException e) {
                conflict = e;
            } catch (Exception e) {
                failure = e;
            }
            final SyncRepository.ProgressConflictException pendingConflict = conflict;
            final Exception pendingFailure = failure;
            final boolean syncCompleted = completed;
            runOnUiThread(() -> {
                activeCancellation = null; progressBar.setVisibility(View.GONE); cancelButton.setVisibility(View.GONE); syncButton.setVisibility(View.VISIBLE); saveButton.setEnabled(true); saveButton.setAlpha(1f); refreshStatus();
                if (pendingConflict != null) {
                    showProgressConflict(repository, pendingConflict.getConflicts(), 0);
                } else if (syncCompleted) {
                    Toast.makeText(this, "同步完成", Toast.LENGTH_SHORT).show();
                } else if (pendingFailure != null) {
                    Toast.makeText(this, "同步失败：" + message(pendingFailure), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void showProgressConflict(SyncRepository repository, java.util.List<SyncRepository.ProgressConflict> conflicts, int index) {
        if (index >= conflicts.size()) {
            startSync();
            return;
        }
        SyncRepository.ProgressConflict conflict = conflicts.get(index);
        String message = "《" + conflict.title + "》在本机和云端均存在。书签与笔记会合并，请选择保留的阅读进度。";
        new Ink.Prompt(this)
                .setTitle("同名书籍进度冲突")
                .setMessage(message)
                .setNegativeButton("本机：第" + (conflict.localChapterIndex + 1) + "章", (dialog, which) -> resolveProgressConflict(repository, conflict, false, conflicts, index))
                .setPositiveButton("云端：第" + (conflict.remoteChapterIndex + 1) + "章", (dialog, which) -> resolveProgressConflict(repository, conflict, true, conflicts, index))
                .show();
    }

    private void resolveProgressConflict(SyncRepository repository, SyncRepository.ProgressConflict conflict, boolean keepRemote, java.util.List<SyncRepository.ProgressConflict> conflicts, int index) {
        executor.execute(() -> {
            try {
                repository.resolveProgressConflict(conflict, keepRemote);
                runOnUiThread(() -> showProgressConflict(repository, conflicts, index + 1));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "合并同名书籍失败：" + message(e), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void confirmDisconnect() { new Ink.Prompt(this).setTitle("断开 WebDAV 账号").setMessage("这只会清除本机的服务器地址和密码，不会删除服务器中的同步数据。").setNegativeButton("取消", null).setPositiveButton("断开", (d, w) -> { SyncPreferences.clear(this); passwordInput.setText(""); refreshStatus(); }).show(); }
    private void togglePassword() { passwordVisible = !passwordVisible; passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | (passwordVisible ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD)); passwordInput.setSelection(passwordInput.length()); passwordToggle.setText(passwordVisible ? "隐藏" : "显示"); }
    private void hideSystemBars() { Ink.bars(this); }
    private LinearLayout card() {
        LinearLayout card = Ink.column(this);
        Ink.pad(card, 16, 4, 16, 16);
        card.setBackground(Ink.card(this, 20));
        return card;
    }

    private TextView label(String value, EditText field) {
        TextView label = Ink.text(this, value, 14, Ink.MUTED, true);
        Ink.pad(label, 2, 12, 2, 6);
        label.setLabelFor(field.getId());
        return label;
    }

    private EditText input(String hint) {
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        field.setSaveEnabled(false);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setTextSize(16);
        field.setTextColor(Ink.TEXT);
        field.setHintTextColor(Ink.MUTED);
        field.setMinHeight(dp(48));
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = Ink.shape(this, Ink.SURFACE, 12);
        focused.setStroke(dp(1), Ink.ACCENT);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, Ink.shape(this, Ink.PAPER, 12));
        field.setBackground(states);
        Ink.pad(field, 12, 10, 12, 10);
        return field;
    }

    private LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private LinearLayout.LayoutParams marginTop(int value) { LinearLayout.LayoutParams p = wrap(); p.topMargin = value; return p; }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private String message(Exception e) { return e.getMessage() == null ? "未知错误" : e.getMessage(); }
}
