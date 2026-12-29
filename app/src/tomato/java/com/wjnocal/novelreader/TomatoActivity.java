package com.wjnocal.novelreader;

import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.wjnocal.novelreader.online.TomatoSession;
import com.wjnocal.novelreader.online.OnlineDownloadService;
import org.json.*;
import java.util.concurrent.*;
import java.util.regex.*;

public final class TomatoActivity extends AppCompatActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile TomatoSession current;
    private LinearLayout list;
    private TextView status, go;
    private EditText input;
    private volatile int generation;
    private Future<?> task;
    private boolean working;
    private static final Pattern BOOK = Pattern.compile("^(?:https?://(?:www\\.)?fanqienovel\\.com/page/)?([0-9]{10,22})/?(?:[?#].*)?$");

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ink.bars(this);
        ScrollView scroll = new ScrollView(this);
        Ink.safe(scroll);
        scroll.setBackgroundColor(Ink.PAPER);
        LinearLayout root = Ink.column(this);
        Ink.pad(root, 20, 12, 20, 32);
        scroll.addView(root);
        LinearLayout top = Ink.row(this);
        String plazaId = getIntent().getStringExtra("plazaId");
        boolean fromPlaza = plazaId != null && plazaId.matches("[0-9]{10,22}");
        top.addView(Ink.action(this, fromPlaza ? "‹  广场" : "‹  发现", false, v -> finish()));
        top.addView(new View(this), Ink.spacer());
        top.addView(Ink.text(this, getString(R.string.tomato_local_download), 13, Ink.MUTED, false));
        root.addView(top);
        TextView title = Ink.text(this, "番茄小说", 30, Ink.TEXT, true);
        Ink.pad(title, 2, 25, 0, 16);
        root.addView(title);
        LinearLayout bar = Ink.row(this);
        bar.setBackground(Ink.shape(this, Ink.SURFACE, 26));
        Ink.pad(bar, 12, 5, 5, 5);
        input = new EditText(this);
        input.setBackground(null);
        input.setSingleLine(true);
        input.setHint("书名、作者或作品链接");
        input.setTextSize(16);
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setText(getIntent().getStringExtra("query"));
        input.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            if (!working) search();
            return true;
        });
        bar.addView(input, Ink.flex());
        go = Ink.action(this, "搜索", true, v -> { if (working) cancel(); else search(); });
        bar.addView(go);
        root.addView(bar);
        status = Ink.text(this, "", 14, Ink.ACCENT, false);
        Ink.pad(status, 4, 18, 4, 12);
        root.addView(status);
        list = Ink.column(this);
        root.addView(list);
        TextView hint = Ink.text(this, "由 Tomato 在后台下载并校验原始章节。仅下载你有权使用的内容。", 13, Ink.MUTED, false);
        Ink.pad(hint, 4, 16, 4, 8);
        root.addView(hint);
        setContentView(TabletLayout.center(scroll, TabletLayout.LIST_WIDTH));
        if (fromPlaza) {
            String name = getIntent().getStringExtra("plazaTitle");
            input.setText(name);
            status.setText("来自番茄广场 · 已定位到原作品");
            card(plazaId, name, getIntent().getStringExtra("plazaAuthor"));
        } else if (input.getText().toString().trim().isEmpty()) {
            examples();
        } else {
            status.setText("点击搜索查看作品");
        }
        // A card, including the direct-download action, belongs to the exact input
        // that produced it. Invalidate it before a different search can fail or cancel.
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable value) {
                if (working) cancel();
                list.removeAllViews();
                status.setText("");
            }
        });
    }

    private void examples() {
        status.setText("试试经典作品");
        list.removeAllViews();
        list.addView(Ink.action(this, "搜索《西游记》", false, v -> { input.setText("西游记"); search(); }));
        card("7294567301045554191", "西游记", "吴承恩 · 直达作品");
    }

    private void card(String id, String name, String author) {
        LinearLayout card = Ink.column(this);
        card.setBackground(Ink.shape(this, Ink.SURFACE, 20));
        Ink.pad(card, 17, 16, 17, 15);
        LinearLayout.LayoutParams p = Ink.size(this, -1, -2);
        p.topMargin = Ink.dp(this, 12);
        list.addView(card, p);
        card.addView(Ink.text(this, name, 18, Ink.TEXT, true));
        TextView by = Ink.text(this, author, 14, Ink.MUTED, false);
        Ink.pad(by, 0, 5, 0, 12);
        card.addView(by);
        LinearLayout row = Ink.row(this);
        if (id.equals("7294567301045554191")) {
            row.addView(Ink.action(this, "试读第二回", false, v -> download(id, 3)));
        }
        row.addView(new View(this), Ink.spacer());
        row.addView(Ink.action(this, "下载全书", true, v -> {
            new Ink.Prompt(this).setTitle("下载《" + name + "》")
                .setMessage("确认有权下载此作品？完成后将自动加入书架。")
                .setNegativeButton("取消", null)
                .setPositiveButton("下载", (d, which) -> download(id, 0)).show();
        }));
        card.addView(row);
    }

    private void search() {
        if (working) return;
        String q = input.getText().toString().trim();
        list.removeAllViews();
        if (q.isEmpty()) { examples(); return; }
        Matcher match = BOOK.matcher(q);
        if (match.matches()) {
            status.setText("已识别番茄作品");
            card(match.group(1), "作品 " + match.group(1), "番茄小说");
            return;
        }
        if (q.contains("://") || q.length() > 100) {
            status.setText(R.string.tomato_page_address);
            return;
        }
        run(session -> {
            JSONArray books = session.search(q);
            return () -> {
                int found = 0;
                for (int i = 0; i < books.length() && found < 30; i++) {
                    JSONObject item = books.optJSONObject(i);
                    if (item == null || !item.optString("book_id").matches("[0-9]{1,22}")) continue;
                    card(item.optString("book_id"), item.optString("title"), item.optString("author"));
                    found++;
                }
                status.setText(found == 0 ? "未找到作品，可粘贴作品链接" : "搜索结果 · " + found + " 本");
            };
        });
    }

    private void download(String id, int index) {
        if (OnlineDownloadService.isRunning()) { status.setText("已有任务正在下载"); return; }
        androidx.core.content.ContextCompat.startForegroundService(this,
                OnlineDownloadService.tomatoIntent(this,id,"epub",index));
        status.setText("已启动后台任务，请在下载管理中查看");
    }

    interface Operation { Runnable execute(TomatoSession session) throws Exception; }
    private void run(Operation operation) {
        if (android.os.Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "Tomato 下载需要 Android 8 或更高版本", Toast.LENGTH_SHORT).show();
            return;
        }
        if (working) return;
        int key = ++generation;
        busy(true);
        task = worker.submit(() -> {
            try (TomatoSession session = new TomatoSession(this, text -> runOnUiThread(() -> {
                if (key == generation) status.setText(text);
            }))) {
                current = session;
                if (key != generation) return;
                session.start();
                Runnable result = operation.execute(session);
                runOnUiThread(() -> { if (key == generation) result.run(); });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (key == generation) status.setText(getString(R.string.tomato_failure, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()));
                });
            } finally {
                current = null;
                runOnUiThread(() -> { if (key == generation) busy(false); });
            }
        });
    }

    private void busy(boolean value) {
        working = value;
        list.setVisibility(value ? View.GONE : View.VISIBLE);
        input.setEnabled(!value);
        go.setText(value ? "取消" : "搜索");
        if (value) status.setText("正在准备…");
    }

    private void cancel() {
        generation++;
        if (task != null) task.cancel(true);
        TomatoSession session = current;
        if (session != null) session.cancel();
        busy(false);
        status.setText("已取消");
    }

    @Override protected void onDestroy() {
        cancel();
        worker.shutdownNow();
        super.onDestroy();
    }
}
