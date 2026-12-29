package com.wjnocal.novelreader;


import android.content.Intent;
import com.wjnocal.novelreader.sync.CloudSync;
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

/** WebDAV configuration and selective and legacy sync controls. */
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
    private TextView modeLabel, detailsButton, cloudInfo, disconnect;
    private LinearLayout configCard, dashboard, stateCard;
    private boolean tablet, keyboardVisible;

    @Override protected void onCreate(Bundle state) { super.onCreate(state); Ink.configure(this); hideSystemBars(); buildScreen(); refreshConfiguration(); }
    @Override protected void onResume() { super.onResume(); hideSystemBars(); refreshStatus(); }
    @Override public void onWindowFocusChanged(boolean hasFocus) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideSystemBars(); }
    @Override protected void onDestroy() { if (activeCancellation != null) activeCancellation.cancel(); executor.shutdownNow(); super.onDestroy(); }

    private void buildScreen() {
        tablet = TabletLayout.enabled(this);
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
        TextView hint = Ink.text(this, "选择要带走的书，在不同设备上接着读。", 14, Ink.MUTED, false);
        hint.setLineSpacing(dp(3), 1f);
        Ink.pad(hint, 2, 12, 2, 0);
        content.addView(hint);

        configCard = card();
        urlInput = input("https://example.com/dav/");
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        configCard.addView(label("服务器地址", urlInput));
        configCard.addView(urlInput);
        LinearLayout userColumn = configCard;
        LinearLayout passwordColumn = configCard;
        if (tablet && getResources().getConfiguration().screenWidthDp >= 440) {
            LinearLayout credentials = Ink.row(this);
            credentials.setGravity(android.view.Gravity.TOP);
            credentials.setBaselineAligned(false);
            userColumn = Ink.column(this);
            passwordColumn = Ink.column(this);
            Ink.pad(userColumn, 0, 0, 6, 0);
            Ink.pad(passwordColumn, 6, 0, 0, 0);
            credentials.addView(userColumn, Ink.flex());
            credentials.addView(passwordColumn, Ink.flex());
            configCard.addView(credentials);
        }
        usernameInput = input("用户名");
        userColumn.addView(label("WebDAV 用户名", usernameInput));
        userColumn.addView(usernameInput);
        passwordInput = input("密码");
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordColumn.addView(label("密码", passwordInput));
        LinearLayout passwordRow = Ink.row(this);
        passwordRow.addView(passwordInput, Ink.flex());
        passwordToggle = Ink.text(this, "显示", 14, Ink.ACCENT, true);
        Ink.pad(passwordToggle, 12, 8, 8, 8);
        passwordToggle.setMinHeight(dp(48));
        passwordToggle.setOnClickListener(v -> togglePassword());
        Ink.ripple(passwordToggle);
        passwordRow.addView(passwordToggle);
        passwordColumn.addView(passwordRow);
        TextView test = Ink.action(this, "测试连接", false, v -> testConnection());
        saveButton = Ink.action(this, "保存连接", true, v -> saveConnection());
        configCard.addView(Ink.actionRow(test, saveButton), marginTop(dp(tablet ? 12 : 18)));
        if (network.needsPermission()) {
            configCard.addView(Ink.action(this, "使用局域网服务器", false, button ->
                    network.request(() -> button.setVisibility(View.GONE))), marginTop(dp(8)));
        }

        stateCard = card();
        LinearLayout status = Ink.row(this);
        modeLabel = Ink.text(this, "同步状态", 18, Ink.TEXT, true);
        status.addView(modeLabel, Ink.flex());
        disconnect = Ink.text(this, "断开 WebDAV", 14, Ink.ACCENT, true);
        Ink.pad(disconnect, 8, 6, 0, 6);
        disconnect.setMinHeight(dp(48));
        Ink.ripple(disconnect);
        disconnect.setOnClickListener(v -> confirmDisconnect());
        configCard.addView(disconnect, marginTop(dp(8)));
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

        dashboard = card();
        TextView heading = Ink.text(this, "云端书架", 20, Ink.TEXT, true);
        dashboard.addView(heading, marginTop(dp(14)));
        cloudInfo = Ink.text(this,"",14,Ink.MUTED,false);
        dashboard.addView(cloudInfo, marginTop(dp(6)));
        dashboard.addView(Ink.actionRow(Ink.action(this, "浏览书架", true, v -> cloud("cloud")),
                Ink.action(this, "上传本地书籍", false, v -> cloud("local"))), marginTop(dp(16)));
        dashboard.addView(Ink.actionRow(Ink.action(this, "设备与设置", false, v -> cloud("devices")),
                Ink.action(this, "同步历史", false, v -> cloud("history"))), marginTop(dp(8)));
        detailsButton = Ink.action(this, "连接设置", false, v -> {
            boolean open = configCard.getVisibility() == View.VISIBLE;
            configCard.setVisibility(open ? View.GONE : View.VISIBLE);
            detailsButton.setText(open ? "连接设置" : "收起连接设置");
            if (!open) configCard.post(() -> scroll.smoothScrollTo(0, configCard.getTop()));
        });
        boolean configured = SyncPreferences.isEnabled(this);
        configCard.setVisibility(configured ? View.GONE : View.VISIBLE);
        content.addView(dashboard, marginTop(dp(16)));
        content.addView(stateCard, marginTop(dp(12)));
        content.addView(detailsButton, marginTop(dp(12)));
        content.addView(configCard, marginTop(dp(12)));
        if (tablet) {
            Ink.safe(scroll, visible -> {
                keyboardVisible = visible;
                if (visible) revealConnection(scroll);
            });
            View.OnFocusChangeListener focus = (v, active) -> {
                if (active && keyboardVisible) revealConnection(scroll);
            };
            urlInput.setOnFocusChangeListener(focus);
            usernameInput.setOnFocusChangeListener(focus);
            passwordInput.setOnFocusChangeListener(focus);
        } else {
            Ink.safe(scroll);
        }
        setContentView(TabletLayout.center(scroll, TabletLayout.FORM_WIDTH));
    }

    /** Keep the active editor and the whole action row in the inset-adjusted viewport. */
    private void revealConnection(ScrollView scroll) {
        androidx.core.view.OneShotPreDrawListener.add(scroll, () -> {
            if (!keyboardVisible || !configCard.hasFocus() || !configCard.isShown()) return;
            View editor = configCard.findFocus();
            android.graphics.Rect area = new android.graphics.Rect();
            editor.getDrawingRect(area);
            scroll.offsetDescendantRectToMyCoords(editor, area);
            int start = area.top - scroll.getPaddingTop() - dp(6);
            saveButton.getDrawingRect(area);
            scroll.offsetDescendantRectToMyCoords(saveButton, area);
            int end = area.bottom + dp(8) - scroll.getHeight() + scroll.getPaddingBottom();
            scroll.scrollTo(0, Math.min(start, Math.max(scroll.getScrollY(), end)));
        });
    }

    private void refreshConfiguration() { SyncPreferences.Config c = SyncPreferences.get(this); urlInput.setText(c.url); usernameInput.setText(c.username); passwordInput.setText(c.password); refreshStatus(); }
    private void cloud(String page) {
        if (activeCancellation != null) return;
        startActivity(new Intent(this, CloudShelfActivity.class).putExtra("page",page));
    }

    private void refreshStatus() {
        boolean configured=SyncPreferences.isEnabled(this);
        boolean v2=configured && CloudSync.enabled(this);
        boolean pending=configured && CloudSync.choosing(this);
        disconnect.setVisibility(configured ? View.VISIBLE : View.GONE);
        dashboard.setVisibility(configured?View.VISIBLE:View.GONE);
        detailsButton.setVisibility(configured?View.VISIBLE:View.GONE);
        stateCard.setVisibility(configured?View.VISIBLE:View.GONE);
        if(!configured) configCard.setVisibility(View.VISIBLE);
        cloudInfo.setText(v2?CloudSync.overview(this):"按书籍和设备选择同步内容。进入书架后确认启用，可预览并导入旧版书籍。");
        modeLabel.setText(v2?"按需同步":pending?"选择同步方式":"旧版全量同步");
        statusText.setText(pending?"建议先进入云端书架。旧版会双向同步全部书籍和删除记录。":SyncPreferences.status(this));
        long last=SyncPreferences.lastSync(this);
        lastSyncText.setText(last<=0?"最近同步：从未":"最近同步："+new SimpleDateFormat("MM-dd HH:mm",Locale.getDefault()).format(new Date(last)));
        syncButton.setText(v2?"立即同步":pending?"使用旧版全量同步":"立即全量同步");
        boolean ready=configured && activeCancellation==null;
        syncButton.setEnabled(ready);
        syncButton.setAlpha(ready?1f:0.45f);
    }

    private SyncPreferences.Config readConfig() { SyncPreferences.Config c = new SyncPreferences.Config(); c.url = urlInput.getText().toString().trim(); c.username = usernameInput.getText().toString().trim(); c.password = passwordInput.getText().toString(); return c; }

    private void testConnection() { SyncPreferences.Config c = readConfig(); if (!c.isComplete()) { Toast.makeText(this, "请填写服务器地址、用户名和密码", Toast.LENGTH_SHORT).show(); return; } if (network.defer(c.url, this::testConnection)) return; saveButton.setEnabled(false); executor.execute(() -> { try { new SyncRepository(this).testConnection(c); runOnUiThread(() -> Toast.makeText(this, "连接成功", Toast.LENGTH_SHORT).show()); } catch (Exception e) { runOnUiThread(() -> Toast.makeText(this, "连接失败：" + message(e), Toast.LENGTH_LONG).show()); } finally { runOnUiThread(() -> saveButton.setEnabled(true)); } }); }
    private void saveConnection() {
        SyncPreferences.Config config=readConfig();
        if(!config.isComplete()) {
            Toast.makeText(this,"请填写服务器地址、用户名和密码",Toast.LENGTH_SHORT).show();
            return;
        }
        if(network.defer(config.url,this::saveConnection)) return;
        saveButton.setEnabled(false);
        executor.execute(()->{
            try {
                new SyncRepository(this).testConnection(config);
                CloudSync.connect(this,config);
                runOnUiThread(()->{
                    if(isDestroyed()) return;
                    configCard.setVisibility(View.GONE);
                    detailsButton.setText("连接设置");
                    refreshConfiguration();
                    Toast.makeText(this,"连接已保存",Toast.LENGTH_SHORT).show();
                    if(getIntent().getBooleanExtra("returnToCloud",false)) finish();
                });
            } catch(Exception e) {
                runOnUiThread(()->Toast.makeText(this,"连接失败，请检查地址、网络和账号",Toast.LENGTH_LONG).show());
            } finally { runOnUiThread(()->saveButton.setEnabled(true)); }
        });
    }

    private void startSync() {
        if(CloudSync.choosing(this)) {
            new Ink.Prompt(this).setTitle("使用旧版全量同步？")
                    .setMessage("会上传所有支持的本地书籍，并同步云端书籍与删除记录。只想选几本书时，请进入云端书架。")
                    .setNegativeButton("取消",null).setPositiveButton("确认全量同步",(d,w)->{
                        CloudSync.chooseMode(this,false);
                        startSync();
                    }).show();
            return;
        }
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
                    Toast.makeText(this, SyncPreferences.status(this), Toast.LENGTH_SHORT).show();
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

    private void confirmDisconnect() { if(activeCancellation!=null)return; new Ink.Prompt(this).setTitle("断开 WebDAV 账号").setMessage("这只会清除本机的服务器地址和密码，不会删除服务器中的同步数据。").setNegativeButton("取消", null).setPositiveButton("断开", (d, w) -> { if (CloudSync.disconnect(this)) refreshConfiguration();
            else Toast.makeText(this,"请等待当前同步完成后再断开",Toast.LENGTH_SHORT).show(); }).show(); }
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
        Ink.pad(label, 2, tablet ? 7 : 12, 2, tablet ? 3 : 6);
        label.setLabelFor(field.getId());
        return label;
    }

    private EditText input(String hint) {
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        field.setSaveEnabled(false);
        if (tablet) field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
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
