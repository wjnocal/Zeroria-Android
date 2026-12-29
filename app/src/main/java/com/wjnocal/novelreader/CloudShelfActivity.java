package com.wjnocal.novelreader;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.wjnocal.novelreader.CloudShelfView.Entry;
import com.wjnocal.novelreader.sync.CloudSync;
import com.wjnocal.novelreader.sync.SyncCancellationToken;
import com.wjnocal.novelreader.sync.SyncPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.wjnocal.novelreader.Ink.*;

/** Selective WebDAV sync. Opening this activity never opts the user into the new library. */
public final class CloudShelfActivity extends AppCompatActivity {
    private enum Page {
        CLOUD("books"), LOCAL("local"), DEVICES("devices"), HISTORY("history"),
        TRASH("trash"), LEGACY("legacy"), ASSIGN("books");

        final String array;
        Page(String array) { this.array = array; }
        boolean books() { return this != DEVICES && this != HISTORY; }
    }

    private static final String GUIDE = "cloudShelfV2";
    private static final String[] TABS = {"云端", "本机", "设备", "记录"};
    private static final String[] KINDS = {"全部类型", "小说", "漫画"};
    private static final String[] ORDER = {"默认顺序", "书名升序", "书名降序", "章节进度优先"};
    private static final String[] CLOUD_FILTER = {"全部状态", "持续同步", "未开启同步", "本机已有", "仅在云端", "进度冲突"};
    private static final String[] LOCAL_FILTER = {"全部状态", "持续同步", "未开启同步", "云端已有", "尚未上传", "仅留本机"};
    private static final String[] DEVICE_FILTER = {"全部状态", "已分配", "未分配"};

    private final LocalNetworkAccess network = new LocalNetworkAccess(this);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Set<String> checked = new LinkedHashSet<>();
    private final Set<String> assigned = new HashSet<>();
    private final List<Entry> items = new ArrayList<>();
    private final List<Entry> matches = new ArrayList<>();
    private final SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
    private final Collator collator = Collator.getInstance(Locale.CHINA);
    private final Runnable search = () -> filter(true);
    private final TextView[] tabs = new TextView[TABS.length];

    private LinearLayout body, strip, searchBar, summary, actions, empty;
    private View more, filterButton;
    private TextView heading, primary, status, auxiliary, selection;
    private ProgressBar progress;
    private EditText query;
    private RecyclerView list;
    private ScrollView emptyScroll;
    private CloudShelfView rows;
    private Page page = Page.CLOUD;
    private JSONObject state = new JSONObject();
    private String target = "", working = "", error = "";
    private int kind, order, scope;
    private boolean loaded, selecting, returningFromSetup;
    private SyncCancellationToken active;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ink.configure(this);
        bars(this);
        String requested = saved == null ? getIntent().getStringExtra("page") : saved.getString("page");
        if ("local".equals(requested)) page = Page.LOCAL;
        if ("devices".equals(requested)) page = Page.DEVICES;
        if ("history".equals(requested)) page = Page.HISTORY;
        if ("trash".equals(requested)) page = Page.TRASH;
        long[] ids = saved == null ? getIntent().getLongArrayExtra("localIds") : null;
        if (ids != null && ids.length > 0) {
            page = Page.LOCAL;
            for (long id : ids) checked.add(Long.toString(id));
            selecting = true;
        }
        if (saved != null) {
            if ("assign".equals(requested)) page = Page.ASSIGN;
            target = saved.getString("target", "");
            selecting = saved.getBoolean("selecting");
            returningFromSetup = saved.getBoolean("returningFromSetup");
            List<String> savedKeys = saved.getStringArrayList("checked");
            if (savedKeys != null) checked.addAll(savedKeys);
        }
        build();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        execute("local", json());
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page.name().toLowerCase(Locale.ROOT));
        out.putString("target", target);
        out.putBoolean("selecting", selecting);
        out.putBoolean("returningFromSetup", returningFromSetup);
        out.putStringArrayList("checked", new ArrayList<>(checked));
    }

    @Override protected void onResume() {
        super.onResume();
        bars(this);
        if (returningFromSetup) {
            returningFromSetup = false;
            execute("local", json());
        }
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        margins();
    }

    @Override protected void onDestroy() {
        if (active != null) active.cancel();
        query.removeCallbacks(search);
        rows.release();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void build() {
        LinearLayout root = column(this);
        safe(root);
        root.setBackgroundColor(PAPER);
        body = column(this);
        root.addView(body, size(this, -1, -1));
        margins();

        LinearLayout bar = row(this);
        bar.addView(ComicUi.button(this, 10, "返回", this::back), size(this, 48, 48));
        heading = text(this, "云端书架", 22, TEXT, true);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(heading, flex());
        primary = link("同步", this::primaryAction);
        bar.addView(primary);
        more = ComicUi.button(this, 7, "更多操作与同步设置", this::menu);
        bar.addView(more, size(this, 48, 48));
        body.addView(bar);
        strip = row(this);
        strip.setBackground(card(this, 18));
        pad(strip, 4, 4, 4, 4);
        for (int i = 0; i < TABS.length; i++) {
            Page destination = Page.values()[i];
            tabs[i] = text(this, TABS[i], 15, MUTED, true);
            tabs[i].setMinHeight(dp(this, 44));
            tabs[i].setGravity(Gravity.CENTER);
            tabs[i].setOnClickListener(v -> navigate(destination));
            ripple(tabs[i]);
            strip.addView(tabs[i], flex());
        }
        body.addView(strip, space(6));

        searchBar = row(this);
        searchBar.setBackground(card(this, 16));
        query = field("搜索书名或作者");
        query.setBackground(null);
        query.setCompoundDrawables(icon(this, 5, MUTED, 19), null, null, null);
        query.setCompoundDrawablePadding(dp(this, 9));
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((v, action, event) -> { closeKeyboard(); return true; });
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                query.removeCallbacks(search);
                query.postDelayed(search, 120);
            }
        });
        searchBar.addView(query, flex());
        filterButton = ComicUi.button(this, 13, "筛选和排序", this::filters);
        searchBar.addView(filterButton, size(this, 48, 48));
        body.addView(searchBar, space(10));

        summary = row(this);
        pad(summary, 4, 0, 0, 0);
        status = text(this, "", 13, MUTED, false);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setOnClickListener(v -> {
            if (active == null) {
                if (filtered()) resetFilters();
                else menu();
            }
        });
        status.setMinHeight(dp(this, 48));
        summary.addView(status, flex());
        auxiliary = link("", this::auxiliaryAction);
        summary.addView(auxiliary);
        body.addView(summary);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        body.addView(progress, size(this, -1, 4));

        FrameLayout stage = new FrameLayout(this);
        list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setItemAnimator(null);
        rows = new CloudShelfView(checked, this::open);
        list.setAdapter(rows);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(RecyclerView recycler, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) closeKeyboard();
            }
        });
        stage.addView(list);
        emptyScroll = new ScrollView(this);
        empty = column(this);
        emptyScroll.addView(empty);
        stage.addView(emptyScroll);
        body.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        actions = row(this);
        pad(actions, 0, 6, 0, 4);
        selection = action(this, "批量操作", true, v -> batch());
        actions.addView(actionRow(action(this, "取消选择", false, v -> stopSelection()), selection), flex());
        body.addView(actions);
        if (TabletLayout.enabled(this)) {
            query.setImeOptions(query.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            body.addOnLayoutChangeListener((v, left, top, right, bottom, ol, ot, or, ob) -> {
                // This height already excludes the system bars and keyboard. In a short
                // window leave the query, a complete result and any selection actions.
                int available = bottom - top;
                androidx.core.view.WindowInsetsCompat insets = androidx.core.view.ViewCompat.getRootWindowInsets(v);
                boolean searching = query.hasFocus() && searchBar.isShown() && insets != null
                        && insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
                boolean shortSearch = searching && available < dp(this, 390);
                strip.setVisibility(shortSearch ? View.GONE : View.VISIBLE);
                summary.setVisibility(shortSearch ? View.GONE : View.VISIBLE);
                bar.setVisibility(shortSearch && available < dp(this, 290) ? View.GONE : View.VISIBLE);
            });
        }
        setContentView(root);
    }

    private void margins() {
        int gutter = Math.max(14, (getResources().getConfiguration().screenWidthDp - 640) / 2);
        pad(body, gutter, 6, gutter, 8);
    }

    private TextView link(String label, Runnable action) {
        TextView button = text(this, label, 15, ACCENT, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(this, 48));
        button.setMinWidth(dp(this, 48));
        pad(button, 8, 0, 8, 0);
        ripple(button);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private EditText field(String hint) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setHint(hint);
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(15);
        input.setMinHeight(dp(this, 48));
        input.setBackground(card(this, 14));
        pad(input, 14, 8, 8, 8);
        return input;
    }

    private void closeKeyboard() {
        if (!query.hasFocus()) return;
        query.clearFocus();
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(query.getWindowToken(), 0);
    }

    private LinearLayout.LayoutParams space(int top) {
        LinearLayout.LayoutParams params = size(this, -1, -2);
        params.topMargin = dp(this, top);
        return params;
    }

    private void back() {
        if (active != null) {
            confirm("取消当前任务？", "已完成的更改会保留。取消后可重新刷新书架。", "取消任务", this::cancelTask);
        } else if (selecting) stopSelection();
        else if (page == Page.ASSIGN) navigate(Page.DEVICES);
        else if (page == Page.TRASH) navigate(Page.HISTORY);
        else if (page == Page.LEGACY) navigate(Page.CLOUD);
        else if (filtered()) resetFilters();
        else finish();
    }

    private void navigate(Page destination) {
        if (active != null) return;
        closeKeyboard();
        selecting = false;
        checked.clear();
        page = destination;
        kind = scope = order = 0;
        query.setText(null);
        render(true);
        reveal(list);
    }

    private void render(boolean reset) {
        items.clear();
        assigned.clear();
        JSONObject device = device(target);
        if (page == Page.ASSIGN) {
            if (device == null || device.optBoolean("removed")) {
                navigate(Page.DEVICES);
                return;
            }
            JSONArray ids = device.optJSONArray("ids");
            if (ids != null) for (int i = 0; i < ids.length(); i++) assigned.add(ids.optString(i));
        }
        Set<String> available = new HashSet<>();
        for (JSONObject item : array(state, page.array)) {
            Entry entry = entry(item);
            items.add(entry);
            available.add(entry.key);
        }
        // A first-time connection has no local snapshot yet. Keep the shelf's selection
        // until we can compare it with the actual list of eligible books.
        if (page != Page.LOCAL || state.has("local")) {
            if (checked.retainAll(available) && page == Page.LOCAL)
                toast("已跳过未下载完成或不支持同步的书籍");
            if (items.isEmpty()) selecting = false;
        }
        rows.updateSelection(selecting);
        filter(reset);
    }

    private Entry entry(JSONObject item) {
        String id = item.optString("id");
        if (page == Page.DEVICES) {
            boolean removed = item.optBoolean("removed"), paused = item.optBoolean("paused");
            JSONArray ids = item.optJSONArray("ids");
            String detail = removed ? "已移除" : (paused ? "已暂停" : "可同步") + "  ·  "
                    + (ids == null ? 0 : ids.length()) + " 本";
            return new Entry(item, id, isMe(item) ? 19 : 26, deviceName(item),
                    "最近连接  " + time(item.optLong("last")), detail, paused || removed);
        }
        if (page == Page.HISTORY) {
            return new Entry(item, id, 24, item.optString("text"), time(item.optLong("time")),
                    id.isEmpty() ? "" : "查看历史版本", false);
        }
        boolean local = page == Page.LOCAL;
        boolean conflict = item.optBoolean("conflict") && (page == Page.CLOUD || local);
        String detail;
        if (page == Page.TRASH) detail = "移除于 " + time(item.optLong("deletedAt"));
        else if (page == Page.ASSIGN) detail = assigned.contains(id) ? "已分配" : "未分配";
        else if (page == Page.LEGACY) detail = "旧版书架";
        else if (conflict) detail = "请选择阅读进度";
        else if (item.optBoolean("selected")) detail = "持续同步";
        else if (local) detail = item.optBoolean("excluded") ? "仅留本机"
                : item.optBoolean("cloud") ? "云端已有" : "未上传";
        else detail = item.optLong("localId") > 0 ? "本机副本" : "仅在云端";
        if (page != Page.TRASH && !conflict) {
            int chapter = item.optInt(local ? "localChapter" : "chapter", item.optInt("chapter", -1));
            if (chapter >= 0) detail += "  ·  第 " + (chapter + 1) + (comic(item) ? " 话" : " 章");
        }
        String byline = bookType(item);
        String author = item.optString("author").trim();
        if (!author.isEmpty()) byline += "  ·  " + author;
        return new Entry(item, local ? item.optString("localId") : id, comic(item) ? 29 : 34,
                item.optString("title", "未命名书籍"), byline, detail, conflict);
    }

    private static boolean comic(JSONObject book) {
        return book.optBoolean("comic") || book.optBoolean("archive");
    }

    private static String bookType(JSONObject book) {
        if (book.optBoolean("archive")) return "本地漫画";
        if (comic(book)) return "在线漫画";
        String format = book.optString("fileType").trim().toUpperCase(Locale.ROOT);
        return format.isEmpty() ? "小说" : format;
    }

    private String[] scopes() {
        if (page == Page.CLOUD) return CLOUD_FILTER;
        if (page == Page.LOCAL) return LOCAL_FILTER;
        if (page == Page.ASSIGN) return DEVICE_FILTER;
        return new String[]{"全部状态"};
    }

    private boolean passes(Entry item) {
        JSONObject book = item.data;
        if (kind != 0 && comic(book) != (kind == 2)) return false;
        if (scope == 0) return true;
        if (scope <= 2) {
            boolean selected = page == Page.ASSIGN ? assigned.contains(item.key) : book.optBoolean("selected");
            return selected == (scope == 1);
        }
        if (scope == 5) return book.optBoolean(page == Page.LOCAL ? "excluded" : "conflict");
        boolean both = page == Page.LOCAL ? book.optBoolean("cloud") : book.optLong("localId") > 0;
        return both == (scope == 3);
    }

    private boolean filtered() {
        return kind != 0 || scope != 0 || order != 0 || !query.getText().toString().trim().isEmpty();
    }

    private void resetFilters() {
        kind = scope = order = 0;
        query.setText(null);
        filter(true);
    }

    private void filter(boolean reset) {
        query.removeCallbacks(search);
        String needle = query.getText().toString().trim().toLowerCase(Locale.ROOT);
        matches.clear();
        for (Entry item : items) {
            if ((needle.isEmpty() || item.terms.contains(needle)) && passes(item)) matches.add(item);
        }
        if (order == 1 || order == 2) {
            matches.sort((a, b) -> order == 1 ? collator.compare(a.title, b.title) : collator.compare(b.title, a.title));
        } else if (order == 3) {
            String chapter = page == Page.LOCAL ? "localChapter" : "chapter";
            matches.sort((a, b) -> Integer.compare(b.data.optInt(chapter), a.data.optInt(chapter)));
        }
        rows.submitList(new ArrayList<>(matches), () -> {
            if (reset && !matches.isEmpty()) list.scrollToPosition(0);
        });
        update();
    }

    private void filters() {
        closeKeyboard();
        ComicUi.Menu menu = new ComicUi.Menu(this, "筛选与排序");
        menu.add(34, "类型", KINDS[kind], () -> choose("类型", KINDS, kind, n -> kind = n));
        if (scopes().length > 1) {
            menu.add(35, "状态", scopes()[scope], () -> choose("状态", scopes(), scope, n -> scope = n));
        }
        menu.add(16, "排序", ORDER[order], () -> choose("排序", ORDER, order, n -> order = n));
        menu.add(9, "重置筛选与搜索", this::resetFilters);
        menu.show();
    }

    private void choose(String title, String[] labels, int current, java.util.function.IntConsumer set) {
        ComicUi.Menu menu = new ComicUi.Menu(this, title);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            menu.add(i == current ? 23 : -1, labels[i], () -> {
                set.accept(index);
                filter(true);
            });
        }
        menu.show();
    }

    private void update() {
        boolean busy = active != null;
        boolean enabled = enabled();
        boolean subpage = page == Page.ASSIGN || page == Page.LEGACY;
        String title = page == Page.LEGACY ? "旧库预览" : page == Page.TRASH ? "回收站"
                : page == Page.ASSIGN ? deviceName(device(target)) : "云端书架";
        heading.setText(title);
        String call = busy ? "取消" : !enabled ? "启用" : "同步";
        primary.setText(call);
        primary.setContentDescription(busy ? "取消当前任务" : !enabled ? "启用云端书架" : "立即同步");
        more.setEnabled(!busy);
        strip.setVisibility(subpage ? View.GONE : View.VISIBLE);
        for (int i = 0; i < tabs.length; i++) {
            boolean current = (page == Page.TRASH ? Page.HISTORY : page) == Page.values()[i];
            tabs[i].setSelected(current);
            tabs[i].setBackground(current ? shape(this, SOFT, 14) : null);
            tabs[i].setTextColor(current ? ACCENT : MUTED);
            tabs[i].setEnabled(!busy);
        }
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        searchBar.setVisibility(page.books() && !items.isEmpty() ? View.VISIBLE : View.GONE);
        query.setEnabled(!busy);
        filterButton.setEnabled(!busy);
        filterButton.setBackground(filtered() ? shape(this, SOFT, 14) : null);
        String info = matches.size() + (page.books() ? " 本" : page == Page.DEVICES ? " 台设备" : " 条记录");
        if (kind != 0) info += " · " + KINDS[kind];
        if (scope != 0) info += " · " + scopes()[scope];
        if (filtered()) info += " · 点此重置";
        else if (page == Page.LEGACY) info += " · 仅迁移选中书籍";
        else if (page == Page.ASSIGN) info += " · 已分配 " + assigned.size() + " 本";
        else if (state.optInt("pending") > 0) info += " · " + state.optInt("pending") + " 项待处理";
        else if (enabled && page == Page.CLOUD) info += " · 最近同步 " + time(state.optLong("last"));
        if (busy) info = working;
        else if (!error.isEmpty()) info = error;
        else if (!enabled) info = state.optBoolean("configured") ? "启用后即可按书同步" : "请先配置 WebDAV";
        status.setText(info);
        status.setTextColor(!busy && !error.isEmpty() ? danger() : MUTED);
        String secondary = page == Page.HISTORY ? "回收站" : page == Page.DEVICES ? "本机设置"
                : selecting ? (allChecked() ? "取消全选" : "全选结果") : "多选";
        if (!error.isEmpty()) secondary = "刷新";
        auxiliary.setText(secondary);
        boolean showLink = !error.isEmpty() || enabled && (!page.books() || !items.isEmpty());
        auxiliary.setVisibility(!busy && showLink ? View.VISIBLE : View.GONE);
        actions.setVisibility(selecting && !busy && enabled ? View.VISIBLE : View.GONE);
        String label = (page == Page.LEGACY ? "迁移" : page == Page.TRASH ? "恢复"
                : page == Page.LOCAL ? "上传" : "操作") + " (" + checked.size() + ")";
        selection.setText(label);
        selection.setEnabled(!checked.isEmpty());
        selection.setAlpha(checked.isEmpty() ? .5f : 1f);
        list.setVisibility(matches.isEmpty() ? View.GONE : View.VISIBLE);
        emptyScroll.setVisibility(matches.isEmpty() && !busy ? View.VISIBLE : View.GONE);
        if (matches.isEmpty() && !busy) emptyState();
    }

    private void emptyState() {
        empty.removeAllViews();
        String headline, message, button = null;
        Runnable action = null;
        if (!error.isEmpty()) {
            headline = "暂时无法更新"; message = error;
            button = "重新加载"; action = this::refresh;
        } else if (filtered()) {
            headline = "没有匹配的书"; message = "换个关键词，或查看全部书籍。";
            button = "清除筛选"; action = this::resetFilters;
        } else if (!enabled()) {
            headline = "让书架跟着你走"; message = "按设备选择书籍，也可以只保存一个独立副本。";
            button = state.optBoolean("configured") ? "启用云端书架" : "设置 WebDAV";
            action = this::enable;
        } else if (page == Page.HISTORY || page == Page.TRASH) {
            headline = page == Page.TRASH ? "回收站为空" : "暂无同步记录";
            message = page == Page.TRASH ? "移出云端的书籍会在这里显示。" : "完成同步后，可在这里查看操作记录。";
        } else if (page == Page.LEGACY) {
            headline = "没有可迁移的书"; message = "请确认使用了原来的 WebDAV 账号和目录。";
        } else if (page == Page.LOCAL) {
            headline = "还没有可上传的书"; message = "先将书籍加入本机书架，完成下载后再来选择。";
        } else if (page == Page.DEVICES) {
            headline = "暂无设备"; message = "刷新后查看使用这个云端书架的设备。";
            button = "刷新"; action = this::refresh;
        } else {
            headline = "云端还没有书"; message = "从本机选择书籍上传，或预览旧版书架再迁移。";
            button = "选择本机书籍"; action = () -> navigate(Page.LOCAL);
        }
        LinearLayout box = column(this);
        box.setBackground(card(this, 20));
        pad(box, 20, 22, 20, 20);
        box.addView(text(this, headline, 19, TEXT, true));
        box.addView(copy(message), space(8));
        if (action != null) {
            Runnable callback = action;
            box.addView(action(this, button, true, v -> callback.run()), space(18));
        }
        if (page == Page.CLOUD && enabled() && !filtered() && error.isEmpty()) {
            box.addView(action(this, "预览旧版书架", false, v -> preview()), space(8));
        }
        empty.addView(box);
    }

    private void primaryAction() {
        if (active != null) cancelTask();
        else if (!enabled()) enable();
        else execute("sync", json());
    }

    private void auxiliaryAction() {
        if (!error.isEmpty()) refresh();
        else if (page == Page.HISTORY) navigate(Page.TRASH);
        else if (page == Page.DEVICES) settings(me(), null);
        else {
            closeKeyboard();
            if (selecting) {
                boolean remove = allChecked();
                for (Entry item : matches) {
                    if (remove) checked.remove(item.key);
                    else checked.add(item.key);
                }
            }
            selecting = true;
            changedSelection();
        }
    }

    private boolean allChecked() {
        if (matches.isEmpty()) return false;
        for (Entry item : matches) if (!checked.contains(item.key)) return false;
        return true;
    }

    private void changedSelection() {
        rows.updateSelection(selecting);
        update();
    }

    private void stopSelection() {
        checked.clear();
        selecting = false;
        changedSelection();
    }

    private void open(Entry item, boolean longPress) {
        if (active != null || !items.contains(item)) return;
        closeKeyboard();
        if (!enabled()) {
            enable();
            return;
        }
        if (page.books() && (longPress || selecting)) {
            selecting = true;
            if (!checked.add(item.key)) checked.remove(item.key);
            changedSelection();
        } else if (page == Page.DEVICES) deviceMenu(item.data);
        else if (page == Page.HISTORY) history(item);
        else bookMenu(Collections.singletonList(item));
    }

    private void batch() {
        if (active != null || checked.isEmpty()) return;
        List<Entry> selected = new ArrayList<>();
        for (Entry item : items) if (checked.contains(item.key)) selected.add(item);
        if (!selected.isEmpty()) bookMenu(selected);
    }

    private void menu() {
        if (active != null) return;
        closeKeyboard();
        ComicUi.Menu menu = new ComicUi.Menu(this, "云端书架");
        if (enabled()) {
            menu.add(9, "刷新书架", "查看云端最新状态", this::refresh);
            if (state.optInt("pendingCopies") > 0)
                menu.add(8, "取消待传输任务", "仅取消尚未完成的手动上传和下载", () ->
                        confirm("取消待传输任务？", "已完成的副本会保留。持续同步的书单和阅读进度不受影响。",
                                "取消待传输", () -> execute("clearQueue", json())));
            menu.add(13, "本机同步设置", "同步内容、自动同步与网络偏好", () -> settings(me(), null));
            menu.add(27, "从本机上传", () -> navigate(Page.LOCAL));
            menu.add(19, "管理设备", () -> navigate(Page.DEVICES));
            menu.add(24, "历史记录", () -> navigate(Page.HISTORY));
            menu.add(28, "回收站", () -> navigate(Page.TRASH));
            menu.add(18, "迁移旧版书架", "先预览，再选择要迁移的书籍", this::preview);
        } else menu.add(35, "启用云端书架", this::enable);
        menu.add(34, "使用指南", () -> guide(false));
        menu.show();
    }

    private void bookMenu(List<Entry> books) {
        JSONArray ids = keys(books);
        Entry single = books.size() == 1 ? books.get(0) : null;
        String headline = single != null ? single.title : "已选 " + books.size() + " 本";
        if (page == Page.LEGACY || page == Page.TRASH) {
            boolean migrate = page == Page.LEGACY;
            String details = migrate ? "所选书籍将加入新版云端书架，旧版书架保留。"
                    : "所选书籍将回到云端书架。请在需要的设备上重新检查同步选择。";
            confirm(headline, details, migrate ? "确认迁移" : "确认恢复",
                    () -> execute(migrate ? "migrate" : "restore", json("ids", ids)));
            return;
        }
        ComicUi.Menu menu = new ComicUi.Menu(this, headline);
        if (single != null) {
            JSONObject book = single.data;
            String subtitle = single.detail;
            if (book.optLong("size") > 0) {
                subtitle += "  ·  " + android.text.format.Formatter.formatShortFileSize(this, book.optLong("size"));
            }
            if (page != Page.LOCAL || book.optBoolean("cloud")) subtitle += "\n" + deviceSummary(book);
            ComicUi.option(menu.box, single.symbol, single.byline, subtitle, null);
            if (book.optBoolean("conflict") && page != Page.ASSIGN) {
                menu.add(35, "解决阅读进度冲突", "对比本机与云端进度", () -> resolve(book));
            }
        } else {
            int hidden = 0;
            Set<Entry> visible = new HashSet<>(matches);
            for (Entry item : books) if (!visible.contains(item)) hidden++;
            if (hidden > 0) ComicUi.option(menu.box, 13, "包含筛选外的 " + hidden + " 本", "将一起处理", null);
        }
        if (page == Page.LOCAL) {
            menu.add(27, "仅上传一次", "在云端保存副本", () -> upload(ids, "once"));
            menu.add(35, "上传并持续同步", "按本机设置同步后续变化", () -> upload(ids, "sync"));
            menu.add(19, "仅留本机", "不自动上传，已上传的书停止本机同步",
                    () -> execute("exclude", json("ids", ids)));
            if (single != null && single.data.optBoolean("cloud") && !single.data.optString("id").isEmpty()) {
                menu.add(13, "本书同步设置", "单独设置这本书在本机的同步内容", () -> settings(me(), single.data));
            }
        } else if (page == Page.ASSIGN) {
            JSONObject destination = device(target);
            menu.add(6, "加入这台设备", deviceName(destination), () -> select(ids, destination, true));
            menu.add(8, "取消分配", "保留云端书籍和已有本地副本", () -> select(ids, destination, false));
            if (single != null) menu.add(13, "本书同步设置", () -> settings(destination, single.data));
        } else {
            if (single == null || !single.data.optBoolean("selected")) {
                menu.add(17, "只下载副本", "保存到本机，不开启持续同步",
                        () -> execute("download", json("ids", ids)));
                menu.add(35, "在本机持续同步", "按本机设置同步后续变化", () -> select(ids, me(), true));
            }
            if (single == null || single.data.optBoolean("selected")) {
                menu.add(8, "取消本机同步", "保留已有副本", () -> select(ids, me(), false));
            }
            menu.add(19, "选择同步设备", "分配给其他设备或取消分配", () -> chooseDevice(ids));
            if (single != null) menu.add(13, "本书同步设置", "仅对本机的这本书有效", () -> settings(me(), single.data));
            menu.add(28, "移除或删除", "选择影响范围", () -> deletion(books));
        }
        menu.show();
    }

    private void upload(JSONArray ids, String mode) {
        execute("upload", json("ids", ids, "mode", mode));
    }

    private void chooseDevice(JSONArray ids) {
        ComicUi.Menu menu = new ComicUi.Menu(this, "选择同步设备");
        int count = 0;
        for (JSONObject device : array(state, "devices")) {
            if (device.optBoolean("removed")) continue;
            count++;
            menu.add(19, deviceName(device), device.optBoolean("paused") ? "已暂停" : "设置书单", () -> {
                ComicUi.Menu options = new ComicUi.Menu(this, deviceName(device));
                String note = isMe(device) ? "仅修改本机的书单" : "在目标设备下次同步时生效";
                options.add(35, "持续同步", note, () -> select(ids, device, true));
                options.add(8, "取消分配", note, () -> select(ids, device, false));
                options.show();
            });
        }
        if (count == 0) toast("暂无可分配的设备");
        else menu.show();
    }

    private void select(JSONArray ids, JSONObject device, boolean on) {
        if (!validDevice(device)) return;
        execute("select", json("ids", ids, "device", device.optString("id"), "mode", on ? "sync" : "off"));
    }

    private void deletion(List<Entry> books) {
        JSONArray ids = keys(books);
        String count = books.size() == 1 ? "《" + books.get(0).title + "》" : "这 " + books.size() + " 本书";
        ComicUi.Menu menu = new ComicUi.Menu(this, "移除范围");
        JSONArray local = new JSONArray();
        for (Entry item : books) if (item.data.optLong("localId") > 0) local.put(item.key);
        if (local.length() > 0) {
            menu.add(19, "移除本机副本", "保留云端和其他设备的副本", () ->
                    confirm("移除 " + local.length() + " 本本机副本？", "同时取消本机同步。本机尚未同步的内容可能丢失。",
                            "移除本机副本", () -> execute("removeLocal", json("ids", local))));
        }
        menu.add(28, "仅从云端移除", "保留各设备已下载的副本", () -> confirm("从云端移除？",
                count + "将移到云端回收站，30 天内可恢复。各设备已有的本地副本会保留。",
                "移至回收站", () -> execute("trash", json("ids", ids, "all", false))));
        menu.add(8, "从所有设备删除", "包括已同步的本地副本", () -> confirm("从所有设备删除？",
                count + "将移至云端回收站，30 天内可恢复。删除会传播到同步设备，尚未同步的进度和笔记可能丢失。请先备份。",
                "确认删除", () -> execute("trash", json("ids", ids, "all", true))));
        menu.show();
    }

    private void resolve(JSONObject book) {
        ComicUi.Menu menu = new ComicUi.Menu(this, "保留哪一处进度？");
        ComicUi.option(menu.box, 34, book.optString("title"), "选择后将以这一处进度继续同步。", null);
        for (boolean remote : new boolean[]{false, true}) {
            String position = conflictPosition(book, remote);
            menu.add(remote ? 26 : 19, remote ? "保留云端进度" : "保留本机进度", position, () ->
                    execute("resolve", json("id", book.optString("id"), "remote", remote)));
        }
        menu.show();
    }

    private String conflictPosition(JSONObject book, boolean remote) {
        JSONObject progress = object(book, remote ? "progress" : "localProgress");
        int chapter = progress.optInt("currentChapterIndex", book.optInt(remote ? "chapter" : "localChapter", -1));
        if (chapter < 0) return "尚无进度";
        String label = "第 " + (chapter + 1L) + (comic(book) ? " 话" : " 章");
        JSONObject other = object(book, remote ? "localProgress" : "progress");
        int otherChapter = other.optInt("currentChapterIndex", book.optInt(remote ? "localChapter" : "chapter", -1));
        if (chapter != otherChapter) return label;
        int page = progress.optInt("currentPageIndex", -1);
        if (page >= 0) label += " · 第 " + (page + 1L) + " 页";
        // A page number alone cannot distinguish different layouts or continuous scrolling.
        int offset = progress.optInt("currentPageStartOffset");
        if (offset > 0 || other.optInt("currentPageStartOffset") > 0) label += "\n章内偏移 " + offset;
        int scroll = progress.optInt("scrollY");
        if (scroll > 0 || other.optInt("scrollY") > 0) label += "\n滚动位置 " + scroll + " px";
        long readAt = progress.optLong("readAt");
        if (readAt > 0) label += "\n" + time(readAt);
        return label;
    }

    private void history(Entry item) {
        if (item.key.isEmpty()) {
            new Prompt(this).setTitle(item.byline).setMessage(item.title).setPositiveButton("知道了", null).show();
        } else {
            confirm("恢复历史版本？", item.byline + "\n" + item.title + "\n\n恢复后，后续同步会使用这个版本。请先备份当前内容。",
                    "确认恢复", () -> execute("revert", json("id", item.key)));
        }
    }

    private JSONObject device(String id) {
        if (id.isEmpty()) return null;
        for (JSONObject row : array(state, "devices")) if (id.equals(row.optString("id"))) return row;
        return null;
    }

    private JSONObject me() { return device(state.optString("me")); }

    private boolean isMe(JSONObject device) {
        return device != null && device.optString("id").equals(state.optString("me"));
    }

    private boolean validDevice(JSONObject device) {
        if (device == null) {
            toast("暂未找到设备，请刷新书架");
            return false;
        }
        if (device.optBoolean("removed")) {
            toast("请先在「设备」中重新启用这台设备");
            return false;
        }
        return true;
    }

    private String deviceName(JSONObject device) {
        if (device == null) return "设备";
        String name = device.optString("name").trim();
        return (name.isEmpty() ? "未命名设备" : name) + (isMe(device) ? "（本机）" : "");
    }

    private String deviceSummary(JSONObject book) {
        JSONArray devices = book.optJSONArray("devices");
        List<String> names = new ArrayList<>();
        if (devices != null) {
            for (int i = 0; i < devices.length(); i++) {
                JSONObject device = device(devices.optString(i));
                if (device != null && !device.optBoolean("removed")) names.add(deviceName(device));
            }
        }
        return names.isEmpty() ? "暂未分配设备" : "同步设备  " + TextUtils.join("、", names);
    }

    private void deviceMenu(JSONObject device) {
        String id = device.optString("id");
        String name = deviceName(device);
        ComicUi.Menu menu = new ComicUi.Menu(this, name);
        if (device.optBoolean("removed")) {
            menu.add(9, "重新启用", "恢复这台设备的同步资格", () ->
                    confirm("重新启用设备？", name + " 将能再次同步，启用后请核对书单。", "重新启用",
                            () -> execute("device", json("device", id, "removed", false, "paused", false))));
        } else {
            if (!isMe(device)) ComicUi.option(menu.box, 19, "远程管理", "修改在目标设备下次同步时生效。", null);
            menu.add(0, "分配书单", "添加或取消书籍，单独设置每本书的同步内容", () -> {
                target = id;
                navigate(Page.ASSIGN);
            });
            menu.add(13, "同步设置", "选择这台设备的默认同步内容", () -> settings(device, null));
            menu.add(31, "重命名", () -> rename(device));
            boolean paused = device.optBoolean("paused");
            menu.add(35, paused ? "继续同步" : "暂停同步", "保留书单和本地副本", () ->
                    execute("device", json("device", id, "paused", !paused)));
            menu.add(8, "移除设备", () -> confirm("移除设备？", name
                    + " 将停止同步。已有本地副本会保留，此操作不会撤销 WebDAV 账号权限。",
                    "确认移除", () -> execute("device", json("device", id, "removed", true))));
        }
        menu.show();
    }

    private void rename(JSONObject device) {
        ComicUi.Menu menu = new ComicUi.Menu(this, "设备名称");
        EditText name = field("例如 我的平板");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        name.setText(device.optString("name"));
        name.setSelection(name.length());
        menu.box.addView(name);
        menu.body.addView(action(this, "保存名称", true, v -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError("请填写设备名称");
                return;
            }
            menu.dialog.dismiss();
            execute("device", json("device", device.optString("id"), "name", value));
        }), space(12));
        TabletLayout.showEditor(this, menu.dialog);
    }

    private void settings(JSONObject device, JSONObject book) {
        if (!validDevice(device)) return;
        String deviceId = device.optString("id");
        boolean single = book != null;
        boolean here = isMe(device);
        String title = single ? book.optString("title") : deviceName(device);
        ComicUi.Menu menu = new ComicUi.Menu(this, single ? "本书同步设置" : "同步设置");
        JSONObject defaults = object(device, "options");
        JSONObject previous = single ? object(object(device, "overrides"), book.optString("id")) : new JSONObject();
        JSONObject pending = new JSONObject();
        String description = single ? "仅对 " + deviceName(device) + " 有效。未单独设置的项目跟随设备。"
                : "更改默认设置不会改写单书的独立设置。";
        if (!here) description += "下次在目标设备同步时生效。头像昵称、阅读时长和新书自动上传仅能在本机更改。";
        ComicUi.option(menu.box, single ? 34 : 19, title, description, null);
        LinearLayout content = ComicUi.group(menu.body, "书籍与漫画");
        if (!single || !comic(book)) toggle(content, "小说正文", "content", defaults, previous, pending);
        if (!single || (comic(book) && !book.optBoolean("archive"))) {
            toggle(content, "漫画收藏与目录", "comics", defaults, previous, pending);
        }
        if (!single || book.optBoolean("archive")) toggle(content, "本地漫画原文件", "archives", defaults, previous, pending);
        toggle(content, "分类", "category", defaults, previous, pending);
        toggle(content, "置顶", "pin", defaults, previous, pending);
        LinearLayout reading = ComicUi.group(menu.body, "阅读数据");
        toggle(reading, "阅读进度", "progress", defaults, previous, pending);
        toggle(reading, "书签", "bookmarks", defaults, previous, pending);
        toggle(reading, "笔记", "notes", defaults, previous, pending);
        toggle(reading, "已读完标记", "finished", defaults, previous, pending);
        if (!single) {
            if (here) toggle(reading, "阅读时长", "statistics", defaults, previous, pending);
            LinearLayout prefs = ComicUi.group(menu.body, "偏好与资料");
            if (here) toggle(prefs, "头像与昵称", "profile", defaults, previous, pending);
            toggle(prefs, "字号与字体", "font", defaults, previous, pending);
            toggle(prefs, "阅读主题", "theme", defaults, previous, pending);
            toggle(prefs, "排版", "layout", defaults, previous, pending);
            LinearLayout strategy = ComicUi.group(menu.body, "传输方式");
            toggle(strategy, "自动同步", "auto", defaults, previous, pending);
            toggle(strategy, "大文件仅使用 Wi-Fi", "wifi", defaults, previous, pending);
            if (here) toggle(strategy, "自动上传新增书籍", "newBooks", defaults, previous, pending);
        }
        TextView save = action(this, "保存设置", true, v -> {
            JSONObject changes = new JSONObject();
            for (java.util.Iterator<String> keys = pending.keys(); keys.hasNext();) {
                String key = keys.next();
                boolean value = pending.optBoolean(key);
                if (value != defaults.optBoolean(key) || single && previous.has(key)) put(changes, key, value);
            }
            menu.dialog.dismiss();
            if (single) execute("options", json("device", deviceId, "id", book.optString("id"), "options", changes));
            else if (changes.length() > 0) execute("device", json("device", deviceId, "options", changes));
            else toast("设置未改变");
        });
        if (single) {
            TextView reset = action(this, "跟随设备", false, v -> {
                menu.dialog.dismiss();
                execute("options", json("device", deviceId, "id", book.optString("id"), "options", json()));
            });
            menu.body.addView(actionRow(reset, save), space(16));
        } else menu.body.addView(save, space(16));
        menu.show();
    }

    private void toggle(LinearLayout group, String label, String key, JSONObject defaults,
                        JSONObject previous, JSONObject pending) {
        MaterialSwitch control = new MaterialSwitch(this);
        ComicUi.styleSwitch(control);
        control.setText(label);
        control.setTextColor(TEXT);
        control.setTextSize(15);
        pad(control, 16, 6, 14, 6);
        boolean checked = previous.optBoolean(key, defaults.optBoolean(key));
        control.setChecked(checked);
        put(pending, key, checked);
        control.setOnCheckedChangeListener((button, value) -> put(pending, key, value));
        group.addView(control, size(this, -1, -2));
    }

    private void preview() {
        execute("preview", json());
    }

    private void guide(boolean refreshAfter) {
        ComicUi.Menu menu = new ComicUi.Menu(this, "认识云端书架");
        ComicUi.option(menu.box, 27, "从本机挑选", "在「本机」长按多选，可仅上传一次，也可持续同步。", null);
        ComicUi.option(menu.box, 17, "按需下载", "在「云端」点书名，选择下载副本或持续同步。长按可批量操作。", null);
        ComicUi.option(menu.box, 19, "分配给不同设备", "在「设备」为手机、平板设置不同书单和同步内容。", null);
        ComicUi.option(menu.box, 24, "保留旧书架", "从右上角更多菜单预览旧库。启用新版后，旧版设备仍使用原书架。", null);
        menu.body.addView(action(this, "知道了", true, v -> menu.dialog.dismiss()), space(14));
        menu.dialog.setOnDismissListener(ignored -> {
            if (!isFinishing() && !isDestroyed() && !isChangingConfigurations()) {
                getSharedPreferences("onboarding", MODE_PRIVATE).edit().putBoolean(GUIDE, true).apply();
                if (refreshAfter) refresh();
            }
        });
        menu.show();
    }

    private void enable() {
        if (!state.optBoolean("configured")) {
            returningFromSetup = true;
            startActivity(new Intent(this, SyncActivity.class).putExtra("returnToCloud",true));
            return;
        }
        confirm("启用新版云端书架？",
                "本机将切换到按书、按设备同步。原有书架会保留，本机不再自动写入旧版书架。旧版设备的后续变化不会自动同步到新版。\n\n启用前建议先备份。启用后可从更多菜单预览并迁移旧书籍。",
                "启用新版", () -> execute("enable", json()));
    }

    private boolean enabled() {
        return state.optBoolean("configured") && state.optBoolean("enabled");
    }

    private void confirm(String title, String message, String button, Runnable action) {
        new Prompt(this).setTitle(title).setMessage(message).setNegativeButton("返回", null)
                .setPositiveButton(button, (dialog, which) -> action.run()).show();
    }

    private TextView copy(String message) {
        TextView text = text(this, message, 14, MUTED, false);
        text.setLineSpacing(dp(this, 4), 1f);
        return text;
    }

    private void refresh() {
        if (!enabled()) execute("local", json());
        else execute(page == Page.LEGACY ? "preview" : "refresh", json());
    }

    private void cancelTask() {
        if (active == null) return;
        active.cancel();
        working = "正在取消…";
        update();
    }

    private void execute(String action, JSONObject args) {
        if (isFinishing() || isDestroyed() || active != null) return;
        if (!"local".equals(action) && !"clearQueue".equals(action)) {
            if (!"enable".equals(action) && !enabled()) {
                enable();
                return;
            }
            if (network.defer(SyncPreferences.get(this).url, () -> execute(action, args))) return;
        }
        if (!"local".equals(action) && state.has("space")) {
            try { args.put("space", state.optString("space")); }
            catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
        }
        closeKeyboard();
        SyncCancellationToken token = new SyncCancellationToken();
        active = token;
        working = taskLabel(action);
        error = "";
        update();
        worker.execute(() -> {
            try {
                JSONObject result = CloudSync.run(getApplicationContext(), action, args, token);
                runOnUiThread(() -> complete(token, action, result, null));
            } catch (Exception failure) {
                runOnUiThread(() -> complete(token, action, null, failure));
            }
        });
    }

    private void complete(SyncCancellationToken token, String action, JSONObject result, Exception failure) {
        if (isFinishing() || isDestroyed() || active != token) return;
        active = null;
        if (failure != null) {
            if (failure instanceof InterruptedException) {
                toast("任务已取消，刷新可查看最新状态");
            } else {
                boolean copy = "upload".equals(action) || "download".equals(action);
                if (copy && failure instanceof IOException) {
                    int pending = CloudSync.pendingCopies(this);
                    try {
                        state.put("pendingCopies", pending).put("pending", Math.max(state.optInt("pending"), pending));
                    } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
                }
                error = copy && failure instanceof IOException && state.optInt("pendingCopies") > 0
                        ? "连接失败，任务待重试，可在更多菜单取消"
                        : failure instanceof IOException ? "连接失败，请检查网络或 WebDAV 设置"
                        : safeMessage(failure.getMessage(), "操作未完成，请刷新后重试");
                toast(error);
            }
            update();
            return;
        }
        boolean local = "local".equals(action);
        boolean refresh = "refresh".equals(action);
        if (!local && !refresh && !"enable".equals(action)) {
            checked.clear();
            selecting = false;
        }
        if ("preview".equals(action) || "migrate".equals(action)
                || page == Page.LEGACY && !result.has("legacy")) {
            state = result;
            navigate("preview".equals(action) ? Page.LEGACY : Page.CLOUD);
        } else {
            showSnapshot(result);
        }
        if (!local && !refresh && !"preview".equals(action)) {
            toast(safeMessage(result.optString("message"), "操作已完成"));
        }
        if (local) {
            boolean showGuide = !loaded && !getSharedPreferences("onboarding", MODE_PRIVATE).getBoolean(GUIDE, false);
            loaded = true;
            if (showGuide) guide(enabled());
            else if (enabled()) refresh();
        }
    }

    void showSnapshot(JSONObject snapshot) {
        state = snapshot;
        render(false);
    }

    private String safeMessage(String value, String fallback) {
        if (value == null || value.trim().isEmpty() || value.length() > 180) return fallback;
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.contains("://") || lower.contains("authorization") || lower.contains("password")
                || lower.contains("token") || lower.contains("密码") || lower.contains("口令")
                || lower.contains("secret") || lower.contains("@")) return fallback;
        return value;
    }

    private String taskLabel(String action) {
        switch (action) {
            case "local": return "正在读取本机书架…";
            case "refresh": return "正在刷新云端书架…";
            case "enable": return "正在启用云端书架…";
            case "preview": return "正在读取旧版书架…";
            case "migrate": return "正在迁移所选书籍…";
            case "upload": return "正在上传所选书籍…";
            case "download": return "正在下载副本…";
            case "restore": case "revert": return "正在恢复…";
            case "sync": return "正在同步书架…";
            default: return "正在保存更改…";
        }
    }

    private String time(long value) {
        return value > 0 ? date.format(new Date(value)) : "暂无";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private static List<JSONObject> array(JSONObject json, String key) {
        List<JSONObject> objects = new ArrayList<>();
        JSONArray data = json.optJSONArray(key);
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item != null) objects.add(item);
            }
        }
        return objects;
    }

    private static JSONArray keys(List<Entry> items) {
        JSONArray ids = new JSONArray();
        for (Entry item : items) ids.put(item.key);
        return ids;
    }

    private static JSONObject object(JSONObject parent, String key) {
        JSONObject data = parent.optJSONObject(key);
        return data == null ? new JSONObject() : data;
    }

    private static JSONObject json(Object... pairs) {
        JSONObject result = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) put(result, (String) pairs[i], pairs[i + 1]);
        return result;
    }

    private static void put(JSONObject target, String key, Object value) {
        try {
            target.put(key, value);
        } catch (JSONException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }
}
