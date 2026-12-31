package com.wjnocal.novelreader;

import android.Manifest;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.wjnocal.novelreader.OnboardingManager.Step;
import com.wjnocal.novelreader.online.OnlineBookClient;
import com.wjnocal.novelreader.online.FanqieSource;
import com.wjnocal.novelreader.online.TomatoSession;
import com.wjnocal.novelreader.online.OnlineBookResult;
import com.wjnocal.novelreader.online.OnlineBookSource;
import com.wjnocal.novelreader.online.OnlineBookUpdates;
import com.wjnocal.novelreader.online.OnlineReadingHistory;
import com.wjnocal.novelreader.online.OnlineDownloadCancelToken;
import com.wjnocal.novelreader.online.OnlineDownloadService;
import com.wjnocal.novelreader.online.OnlineSearchProgress;
import com.wjnocal.novelreader.online.OnlineSourceRepository;
import com.wjnocal.novelreader.online.SourceAvailability;
import com.wjnocal.novelreader.online.SourceAvailability.Check;
import com.wjnocal.novelreader.online.SourceUpdates;
import com.wjnocal.novelreader.ui.ReaderActivity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class OnlineSearchActivity extends AppCompatActivity {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService detailExecutor = Executors.newFixedThreadPool(3);
    private final ExecutorService updateExecutor = Executors.newFixedThreadPool(3);
    private OnlineDownloadCancelToken updateToken;
    private OnlineDownloadCancelToken detailToken;
    private OnlineBookClient bookClient;
    private final List<OnlineBookSource> allSources = new ArrayList<>();
    private final Map<String, CheckBox> sourceChecks = new LinkedHashMap<>();
    private final Map<String, ResultGroup> resultGroups = new LinkedHashMap<>();
    private boolean keepResultOrder;
    private SourceUpdates sourceUpdates;
    private Map<String, Integer> activeRules;
    private final Runnable ruleListener = this::refreshRules;
    private final Runnable statusExpiry = this::refreshSourceWarning;
    private boolean started;

    private EditText keywordInput;
    private TextView progressText;
    private LinearLayout sourceList;
    private LinearLayout resultList;
    private TextView resultSectionLabel;
    private TextView sourceWarning;
    private final Set<String> affectedSources = new HashSet<>();
    private ScrollView pageScrollView;
    private Button searchButton;
    private TextView sourceButton;
    private TextView fanqieFilter;
    private TextView downloadShelfButton;
    private LinearLayout demoFormat;
    private boolean demo;
    private Dialog currentDownloadDialog;
    private TextView currentDownloadProgress;
    private TextView currentDownloadReadButton;
    private final ActivityResultLauncher<Intent> fanqieLogin = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), response -> {
                Intent data = response.getData();
                if (data == null) return;
                OnlineBookResult book = FanqieSource.fromLink(data.getStringExtra(BrowserActivity.FANQIE_BOOK));
                if (book == null) return;
                if (bookClient == null) getIntent().putExtra("plazaFanqieId", book.url);
                else preview(book, book.url);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        demo = getIntent().getBooleanExtra(OnboardingManager.DEMO, false);
        LinearLayout screen = Ink.screen(this, TabletLayout.center(createContentView(), TabletLayout.LIST_WIDTH), 1);
        // The scrolling results stay mounted while the keyboard and display rotate.
        ViewCompat.setOnApplyWindowInsetsListener(screen, (v, insets) -> {
            int keyboard = WindowInsetsCompat.Type.ime();
            int bars = WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout();
            Insets safe = insets.getInsets(bars | keyboard);
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            screen.getChildAt(1).setVisibility(insets.isVisible(keyboard) ? View.GONE : View.VISIBLE);
            return insets;
        });
        setContentView(screen);
        hideSystemBars();
        if (demo) {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            keywordInput.setFocusable(false);
            showSearchGuide();
        } else {
            OnboardingManager.markOnlineSearchVisited(this);
            sourceUpdates = SourceUpdates.get(this);
            refreshRules();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        hideSystemBars();
        if (demo) return;
        started = true;
        sourceUpdates.addListener(ruleListener);
        refreshRules();
        OnlineDownloadService.setListener(new OnlineDownloadService.Listener() {
            @Override
            public void onDownloadStatus(String message) {
                runOnUiThread(() -> updateDownloadProgress(message));
            }

            @Override
            public void onBookAvailable(long bookId) {
                runOnUiThread(() -> showDownloadReadable(bookId));
            }

            @Override
            public void onDownloadFinished(long bookId, int updatedChapters) {
                runOnUiThread(() -> showDownloadFinished(bookId, updatedChapters));
            }

            @Override
            public void onDownloadCancelled() {
                runOnUiThread(() -> showDownloadStopped("下载已取消" + retainedChaptersMessage()));
            }

            @Override
            public void onDownloadFailed(String message) {
                runOnUiThread(() -> showDownloadStopped("下载失败：" + message + retainedChaptersMessage()));
            }
        });
    }

    @Override
    protected void onStop() {
        started = false;
        sourceWarning.removeCallbacks(statusExpiry);
        if (!demo) {
            sourceUpdates.removeListener(ruleListener);
            OnlineDownloadService.setListener(null);
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        refreshSourceWarning();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
        }
    }

    @Override
    protected void onDestroy() {
        if (updateToken != null) updateToken.cancel();
        updateExecutor.shutdownNow();
        if (detailToken != null) detailToken.cancel();
        detailExecutor.shutdownNow();
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        // Once the user starts browsing, keep existing rows under their fingers.
        if (!resultGroups.isEmpty()) keepResultOrder = true;
    }

    /** A focused search field may be above the results the reader is browsing.
     * Do not let ScrollView jump to that cursor when the task changes width. */
    private final class ResultScroll extends ScrollView {
        private View anchor;
        private int anchorOffset;

        ResultScroll() { super(OnlineSearchActivity.this); }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            // Taskbar insets may change in a second, height-only pass after leaving split screen.
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(this);
            boolean keyboard = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
            if (oldW > 0 && !keyboard && resultList != null && getScrollY() >= resultList.getTop()) {
                int top = getScrollY() - resultList.getTop();
                for (int i = 0; i < resultList.getChildCount(); i++) {
                    View row = resultList.getChildAt(i);
                    if (row.getBottom() <= top) continue;
                    anchor = row;
                    anchorOffset = top - row.getTop();
                    break;
                }
            }
            boolean smooth = isSmoothScrollingEnabled();
            if (anchor != null) setSmoothScrollingEnabled(false);
            super.onSizeChanged(w, h, oldW, oldH);
            if (anchor != null) setSmoothScrollingEnabled(smooth);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (anchor == null) return;
            if (anchor.getParent() == resultList) {
                scrollTo(0, resultList.getTop() + anchor.getTop() + anchorOffset);
            }
            postOnAnimation(() -> anchor = null);
        }

        @Override public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect rect, boolean immediate) {
            return anchor == null && super.requestChildRectangleOnScreen(child, rect, immediate);
        }
    }

    private View createContentView() {
        pageScrollView = TabletLayout.enabled(this) ? new ResultScroll() : new ScrollView(this);
        pageScrollView.setFillViewport(true);
        pageScrollView.setClipToPadding(false);
        pageScrollView.setBackgroundColor(Ink.PAPER);

        LinearLayout root = Ink.column(this);
        Ink.pad(root, 18, 14, 18, 18);
        LinearLayout topBar = Ink.row(this);
        Ink.pad(topBar, 2, 0, 0, 12);
        topBar.addView(Ink.text(this, "发现", 28, Ink.TEXT, true), Ink.flex());
        topBar.addView(shortcut("漫画", 2, v -> startActivity(new Intent(this, MangaSearchActivity.class))));
        LinearLayout.LayoutParams browserParams = Ink.size(this, -2, -2);
        browserParams.setMarginStart(dpToPx(8));
        topBar.addView(shortcut("浏览器", 1, v -> startActivity(BrowserActivity.createIntent(this,
                keywordInput.getText().toString().trim()))), browserParams);
        root.addView(topBar);

        LinearLayout entry = Ink.row(this);
        entry.setBackground(Ink.card(this, 19));
        Ink.pad(entry, 0, 5, 5, 5);
        keywordInput = new EditText(this);
        keywordInput.setSingleLine(true);
        keywordInput.setTextColor(Ink.TEXT);
        keywordInput.setHintTextColor(Ink.MUTED);
        keywordInput.setTextSize(16f);
        Ink.pad(keywordInput, 14, 8, 8, 8);
        keywordInput.setBackground(null);
        keywordInput.setHint("书名、作者、网址或番茄 ID");
        keywordInput.setMinHeight(dpToPx(48));
        keywordInput.setOnFocusChangeListener((v, focused) -> {
            GradientDrawable border = Ink.card(this, 19);
            if (focused) border.setStroke(dpToPx(1), Ink.ACCENT);
            entry.setBackground(border);
        });
        keywordInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        keywordInput.setOnEditorActionListener((v,id,event)->{
            if (id!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            startAction();return true;
        });
        entry.addView(keywordInput, Ink.flex());
        searchButton = new Button(this);
        searchButton.setText("搜索");
        searchButton.setAllCaps(false);
        searchButton.setStateListAnimator(null);
        Ink.styleAction(searchButton, true);
        searchButton.setMinWidth(dpToPx(72));
        searchButton.setOnClickListener(v -> startAction());
        entry.addView(searchButton, Ink.size(this, -2, -2));
        root.addView(entry);

        sourceButton = textButton("书源", v -> chooseSources());
        sourceButton.setBackground(Ink.shape(this, Ink.SOFT, 14));
        sourceButton.setCompoundDrawables(null, null, Ink.icon(this, 14, Ink.ACCENT, 16), null);
        sourceButton.setCompoundDrawablePadding(dpToPx(5));
        fanqieFilter=textButton("只搜番茄",v->{
            if(searching)return;
            setFanqieOnly(!fanqieOnly);
            if(fanqieOnly)startAction();
        });
        fanqieFilter.setBackground(Ink.card(this, 14));
        if(TomatoSession.available(this)){
            fanqieFilter.setOnLongClickListener(v->{
                startActivity(new Intent().setClassName(this,"com.wjnocal.novelreader.TomatoActivity")
                        .putExtra("query",keywordInput.getText().toString().trim()));
                return true;
            });
        }
        downloadShelfButton = textButton("下载管理", v -> DownloadShelf.show(this));
        downloadShelfButton.setBackground(Ink.card(this, 14));
        pageScrollView.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l == oldR - oldL) return;
            boolean show = r - l >= dpToPx(350) && getResources().getConfiguration().fontScale <= 1f;
            if (show == (downloadShelfButton.getCompoundDrawables()[0] != null)) return;
            downloadShelfButton.setCompoundDrawables(show ? Ink.icon(this, 17, Ink.ACCENT, 16) : null,
                    null, null, null);
            downloadShelfButton.setCompoundDrawablePadding(show ? dpToPx(5) : 0);
        });
        for (TextView filter : new TextView[]{sourceButton, fanqieFilter, downloadShelfButton}) {
            filter.setTextSize(14);
            Ink.pad(filter, 5, 8, 5, 8);
        }
        LinearLayout filters = Ink.actionRow(sourceButton, fanqieFilter, downloadShelfButton);
        Ink.pad(filters, 0, 10, 0, 2);
        root.addView(filters);
        progressText=Ink.text(this,"",14,Ink.ACCENT,false);
        Ink.pad(progressText,12,12,12,12);
        progressText.setBackground(Ink.shape(this,Ink.SOFT,14));
        Ink.ripple(progressText);
        progressText.setVisibility(View.GONE);
        LinearLayout.LayoutParams note=Ink.size(this,-1,-2);
        note.topMargin=dpToPx(10);
        root.addView(progressText,note);
        sourceList=Ink.column(this);
        history=Ink.column(this);
        root.addView(history);
        if (demo) {
            TextView sample = Ink.text(this, "目录预览 · 格式示例", 17, Ink.TEXT, true);
            Ink.pad(sample, 0, 24, 0, 4);
            history.addView(sample);
            demoFormat = formatOptions();
            history.addView(demoFormat);
        } else showHistory();

        resultSectionLabel=sectionLabel("搜索结果");
        resultSectionLabel.setVisibility(View.GONE);
        root.addView(resultSectionLabel);
        sourceWarning = Ink.text(this, "", 14, Ink.danger(), false);
        Ink.pad(sourceWarning, 4, 4, 4, 12);
        sourceWarning.setVisibility(View.GONE);
        root.addView(sourceWarning);
        resultList=Ink.column(this);
        root.addView(resultList);

        keywordInput.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){
                if(s.length()>0)return;
                clearSearchResults();
            }
        });
        pageScrollView.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return pageScrollView;
    }

    private TextView shortcut(String label, int icon, View.OnClickListener action) {
        TextView view = textButton(label, action);
        view.setTextSize(14);
        view.setTextColor(Ink.TEXT);
        view.setBackground(Ink.card(this, 15));
        Ink.pad(view, 12, 8, 12, 8);
        if (getResources().getConfiguration().fontScale <= 1.25f) {
            view.setCompoundDrawables(Ink.icon(this, icon, Ink.ACCENT, 17), null, null, null);
            view.setCompoundDrawablePadding(dpToPx(6));
        }
        return view;
    }

    private void showSearchGuide() {
        Step step = OnboardingManager.current(this);
        View target;
        if (step == Step.SEARCH) target = (View) keywordInput.getParent();
        else if (step == Step.SOURCES) target = sourceButton;
        else if (step == Step.FORMAT) target = demoFormat;
        else if (step == Step.TASKS) target = downloadShelfButton;
        else { finish(); return; }
        OnboardingCoachMark.show(this, step, target, this::showSearchGuide);
    }

    private LinearLayout formatOptions() {
        LinearLayout options = Ink.row(this);
        options.setBackground(Ink.card(this, 18));
        Ink.pad(options, 4, 4, 4, 4);
        LinearLayout.LayoutParams lp = Ink.size(this, -1, -2);
        lp.setMargins(0, dpToPx(12), 0, dpToPx(12));
        options.setLayoutParams(lp);
        format = prefs().getString("format", OnlineBookClient.FORMAT_TXT);
        for (String f : new String[]{OnlineBookClient.FORMAT_TXT, OnlineBookClient.FORMAT_EPUB}) {
            TextView opt = textButton(f.toUpperCase(Locale.ROOT));
            options.addView(opt, Ink.flex());
            if (!demo) opt.setOnClickListener(v -> {
                format = f;
                prefs().edit().putString("format", f).apply();
                selectFormat(options);
            });
        }
        selectFormat(options);
        return options;
    }

    private void selectFormat(LinearLayout options) {
        int selected = OnlineBookClient.FORMAT_EPUB.equals(format) ? 1 : 0;
        for (int i = 0; i < options.getChildCount(); i++) {
            TextView item = (TextView) options.getChildAt(i);
            item.setSelected(i == selected);
            item.setTextColor(i == selected ? Ink.ACCENT : Ink.MUTED);
            item.setBackground(Ink.shape(this, i == selected ? Ink.SOFT : Color.TRANSPARENT, 14));
        }
    }

    private void clearSearchResults() {
        if (updateToken != null) updateToken.cancel();
        searching = false;
        searchButton.setText("搜索");
        resultGroups.clear();
        resultList.removeAllViews();
        resultSectionLabel.setVisibility(View.GONE);
        affectedSources.clear();
        sourceWarning.setVisibility(View.GONE);
        showHistory();
        history.setVisibility(View.VISIBLE);
    }

    // Refresh selections only when the installed rule set changes. A catalog
    // check alone should leave the open sheet and current search untouched.
    private void refreshRules() {
        if (isDestroyed() || isFinishing()) return;
        Map<String, Integer> versions = new LinkedHashMap<>();
        for (SourceUpdates.Row source : sourceUpdates.snapshot().rows) {
            if (source.installed) versions.put(source.id, source.version);
        }
        if (versions.equals(activeRules)) {
            // A site may have recovered during a recheck without any rule changes.
            refreshSourceWarning();
            return;
        }
        if (activeRules != null) {
            // Results and open previews were resolved with the previous rules.
            if (detailToken != null) detailToken.cancel();
            clearSearchResults();
            bookClient = null;
        }
        activeRules = versions;
        executor.execute(() -> {
            try {
                List<OnlineBookSource> sources = new OnlineSourceRepository(this).loadAllSources();
                OnlineBookClient client = new OnlineBookClient(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || activeRules != versions) return;
                    bookClient = client;
                    allSources.clear();
                    allSources.addAll(sources);
                    renderSourceList();
                    refreshSourceWarning();
                    String title = getIntent().getStringExtra("plazaTitle");
                    OnlineBookResult direct = FanqieSource.fromLink(getIntent().getStringExtra("plazaFanqieId"));
                    getIntent().removeExtra("plazaFanqieId");
                    if (direct != null) {
                        getIntent().removeExtra("plazaTitle");
                        keywordInput.setText(title);
                        preview(direct, direct.url);
                        return;
                    }
                    if (title != null && !title.trim().isEmpty()) {
                        getIntent().removeExtra("plazaTitle");
                        keywordInput.setText(title);
                        startSearch(title);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || activeRules != versions) return;
                    activeRules = null;
                    Toast.makeText(this, "读取书源失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void renderSourceList() {
        sourceList.removeAllViews();
        sourceChecks.clear();
        for (OnlineBookSource source : allSources) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dpToPx(8), dpToPx(5), dpToPx(8), dpToPx(5));
            row.setBackground(Ink.card(this, 18));
            CheckBox check = new CheckBox(this);
            check.setText(twoLine(sourceLabel(source, SourceAvailability.status(this, source))));
            check.setMinHeight(dpToPx(48));
            check.setLineSpacing(dpToPx(3), 1f);
            Ink.pad(check, 6, 6, 6, 6);
            check.setTextColor(source.enabled ? Ink.TEXT : Ink.MUTED);
            check.setTextSize(15f);
            check.setChecked(source.enabled && prefs().getBoolean("source."+source.id,source.defaultSelected));
            check.setOnCheckedChangeListener((v,on)->{
                prefs().edit().putBoolean("source."+source.id,on).apply();
                sourceButton.setText(getString(R.string.search_source_count, fanqieOnly ? 1 : selectedSearchSourceIds().size()));
            });
            check.setEnabled(source.enabled);
            check.setButtonTintList(controlTint());
            sourceChecks.put(source.id, check);
            row.addView(check, new LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
            ));
            TextView openButton = textButton("官网");
            openButton.setTextSize(13f);
            openButton.setTextColor(source.enabled ? Ink.ACCENT : Ink.MUTED);
            openButton.setBackground(Ink.shape(this,source.enabled ? Ink.SOFT : Ink.PAPER,14));
            openButton.setOnClickListener(v -> openSourceInBrowser(source));
            row.addView(openButton, Ink.size(this, -2, -2));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rowParams.setMargins(0, 0, 0, dpToPx(7));
            sourceList.addView(row, rowParams);
        }
        sourceButton.setText(getString(R.string.search_source_count, fanqieOnly ? 1 : selectedSearchSourceIds().size()));
    }

    private String sourceLabel(OnlineBookSource source, SourceAvailability.Status status) {
        return source.name + "\n" + sourceStateText(source, status);
    }

    private String sourceStateText(OnlineBookSource source, SourceAvailability.Status status) {
        String proxy = source.needProxy ? " · 需代理" : "";
        if (!source.enabled) {
            return "暂不可用" + proxy;
        }
        String mode = isSearchable(source) ? "可搜索" : "仅网址下载";
        if (status.unavailable()) return mode + " · 站点暂时不可用" + proxy;
        if (SourceAvailability.isRestriction(status.result)) {
            return mode + " · " + SourceAvailability.restrictionLabel(status.result) + proxy;
        }
        if (status.failures > 0) return mode + " · 连接失败 " + status.failures + "/" + SourceAvailability.LIMIT + proxy;
        return mode + proxy + (source.mayRequireVerification ? " · 可能需验证" : "");
    }

    private void openSourceInBrowser(OnlineBookSource source) {
        String url = source.baseUrl == null ? "" : source.baseUrl.trim();
        if (url.isEmpty()) {
            Toast.makeText(this, "站点地址为空", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(BrowserActivity.createIntent(this, url));
    }

    private void setAllSearchSourcesChecked(boolean checked) {
        for (CheckBox check : sourceChecks.values()) {
            if (check.isEnabled()) {
                check.setChecked(checked);
            }
        }
    }

    private boolean fanqieOnly;

    private void setFanqieOnly(boolean enabled) {
        fanqieOnly = enabled;
        fanqieFilter.setText(enabled ? "番茄  ×" : "只搜番茄");
        fanqieFilter.setSelected(enabled);
        fanqieFilter.setBackground(enabled ? Ink.shape(this, Ink.SOFT, 14) : Ink.card(this, 14));
        sourceButton.setText(enabled ? "书源  1" : "书源  "+selectedSearchSourceIds().size());
    }
    private LinearLayout history;
    private String format=OnlineBookClient.FORMAT_TXT;
    private boolean searching;

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences("discovery",MODE_PRIVATE);
    }

    private void chooseSources() {
        setFanqieOnly(false);
        refreshSourceWarning(true);
        if(sourceList.getParent() instanceof ViewGroup) ((ViewGroup)sourceList.getParent()).removeView(sourceList);
        LinearLayout content=Ink.column(this);
        Ink.pad(content,16,8,16,18);
        LinearLayout header=Ink.row(this);
        header.addView(Ink.text(this,"选择书源",21,Ink.TEXT,true),Ink.flex());
        header.addView(textButton("全选",v->setAllSearchSourcesChecked(true)));
        header.addView(textButton("清空",v->setAllSearchSourcesChecked(false)));
        content.addView(header);
        ScrollView choices = new ScrollView(this);
        choices.addView(sourceList);
        content.addView(choices, new LinearLayout.LayoutParams(-1,-2,1));
        Dialog sheet=Ink.sheetFrame(this,content);
        TextView done = Ink.action(this, "完成", true, v -> sheet.dismiss());
        if (demo) content.addView(done);
        else {
            TextView rules = Ink.action(this, getString(R.string.rules_title), false, v -> {
                sheet.dismiss();
                startActivity(new Intent(this, SourceUpdatesActivity.class));
            });
            content.addView(Ink.actionRow(rules, done));
        }
        sheet.show();
    }

    private org.json.JSONArray recent() {
        try{return new org.json.JSONArray(prefs().getString("recent","[]"));}
        catch(org.json.JSONException ignored){return new org.json.JSONArray();}
    }

    private void remember(String value) {
        org.json.JSONArray items=recent(), next=new org.json.JSONArray().put(value);
        for(int i=0;i<items.length() && next.length()<8;i++){
            if(!value.equals(items.optString(i)))next.put(items.optString(i));
        }
        prefs().edit().putString("recent",next.toString()).apply();
    }

    private void showHistory(){
        history.removeAllViews();
        org.json.JSONArray items=recent();
        if(items.length()>0){
            LinearLayout h=Ink.row(this);
            Ink.pad(h,0,18,0,3);
            h.addView(Ink.text(this,"最近搜索",20,Ink.TEXT,true),Ink.flex());
            h.addView(textButton("清空",v->{prefs().edit().remove("recent").apply();showHistory();}));
            history.addView(h);
            LinearLayout card=Ink.column(this);
            card.setBackground(Ink.card(this,20));
            for(int i=0;i<items.length();i++){
                String query=items.optString(i);
                TextView t=Ink.text(this,query,16,Ink.TEXT,false);
                styleHistory(t, 5);
                t.setOnClickListener(v->{keywordInput.setText(query);startAction();});
                card.addView(t);
            }
            history.addView(card);
        }
        List<OnlineReadingHistory.Entry> online = OnlineReadingHistory.list(this);
        if (!online.isEmpty()) {
            LinearLayout h = Ink.row(this); Ink.pad(h,0,18,0,3);
            h.addView(Ink.text(this,"最近在线阅读",20,Ink.TEXT,true),Ink.flex());
            h.addView(textButton("清空",v->{OnlineReadingHistory.clear(this); showHistory();})); history.addView(h);
            LinearLayout card = Ink.column(this); card.setBackground(Ink.card(this,20));
            for (OnlineReadingHistory.Entry entry : online) {
                TextView item = Ink.text(this, entry.title.isEmpty() ? entry.url : entry.title,16,Ink.TEXT,false);
                styleHistory(item, 11);
                item.setOnClickListener(v -> startActivity(ReaderActivity.createOnlineIntent(this, entry.url)));
                card.addView(item);
            }
            history.addView(card);
        }
        LinearLayout guide = Ink.column(this);
        guide.setBackground(Ink.card(this, 20));
        Ink.pad(guide, 16, 16, 16, 12);
        TextView heading = Ink.text(this, "从书源开始", 19, Ink.TEXT, true);
        guide.addView(heading);
        TextView hint = Ink.text(this, "输入书名挑选书源、预览目录，或直接粘贴作品链接。请仅下载有权使用的内容。", 14, Ink.MUTED, false);
        hint.setLineSpacing(dpToPx(4), 1);
        Ink.pad(hint, 0, 8, 0, 12);
        guide.addView(hint);
        guide.addView(Ink.action(this, "查看可用书源", false, v -> chooseSources()));
        LinearLayout.LayoutParams panel = Ink.size(this, -1, -2);
        panel.topMargin = dpToPx(18);
        history.addView(guide, panel);

        FrameLayout discover = new FrameLayout(this);
        ShelfArt.round(discover, 20);
        ImageView landscape = new ImageView(this);
        landscape.setImageResource(R.drawable.river);
        landscape.setScaleType(ImageView.ScaleType.CENTER_CROP);
        discover.addView(landscape, new FrameLayout.LayoutParams(-1, dpToPx(112)));
        TextView plaza = Ink.text(this, "去广场看看人气新书", 16, Ink.WHITE, true);
        plaza.setCompoundDrawables(null, null, Ink.icon(this, 20, Ink.WHITE, 19), null);
        plaza.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xe3182026, 0x00182026}));
        plaza.setGravity(Gravity.BOTTOM);
        Ink.pad(plaza, 16, 44, 16, 16);
        discover.addView(plaza, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        discover.setMinimumHeight(dpToPx(112));
        discover.setOnClickListener(v -> Ink.navigate(this, 2));
        Ink.ripple(discover);
        LinearLayout.LayoutParams banner = Ink.size(this, -1, -2);
        banner.topMargin = dpToPx(12);
        history.addView(discover, banner);
    }

    private void styleHistory(TextView item, int symbol) {
        Ink.pad(item, 14, 12, 14, 12);
        item.setSingleLine();
        item.setEllipsize(TextUtils.TruncateAt.END);
        item.setMinHeight(dpToPx(52));
        item.setCompoundDrawables(Ink.icon(this, symbol, Ink.ACCENT, 18), null,
                Ink.icon(this, 20, Ink.MUTED, 15), null);
        item.setCompoundDrawablePadding(dpToPx(12));
        Ink.ripple(item);
    }

    private void startAction(){
        if(searching){
            if(updateToken!=null)updateToken.cancel();
            finishSearch(null);
            return;
        }
        String value=keywordInput.getText().toString().trim();
        if(value.isEmpty()){keywordInput.requestFocus();return;}
        if(bookClient==null){Toast.makeText(this,"正在加载书源",Toast.LENGTH_SHORT).show();return;}
        ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
            .hideSoftInputFromWindow(keywordInput.getWindowToken(),0);
        OnlineBookResult direct=FanqieSource.fromLink(value);
        if(direct!=null)preview(direct,direct.url);
        else if(value.startsWith("https://") || value.startsWith("http://"))preview(null,value);
        else startSearch(value);
    }

    private void preview(OnlineBookResult result, String url) {
        OnlineBookClient client = bookClient;
        if (client == null) {
            Toast.makeText(this, "正在加载书源", Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> selected=selectedEnabledSourceIds();
        if(result==null && selected.isEmpty()){
            Toast.makeText(this,"请先选择可用书源",Toast.LENGTH_SHORT).show();return;
        }
        OnlineDownloadCancelToken token=new OnlineDownloadCancelToken();
        detailToken=token;
        LinearLayout panel=Ink.column(this);
        Ink.pad(panel,20,16,20,14);
        Dialog dialog=Ink.sheet(this,panel);
        token.register(dialog::dismiss);
        dialog.setOnDismissListener(d -> {
            token.cancel();
            if (detailToken == token) detailToken = null;
        });
        LinearLayout waiting = Ink.row(this);
        ProgressBar loading = new ProgressBar(this);
        loading.setIndeterminateTintList(ColorStateList.valueOf(Ink.ACCENT));
        waiting.addView(loading, Ink.size(this, 28, 28));
        TextView loadingTitle = Ink.text(this, "正在读取作品和目录…", 17, Ink.TEXT, true);
        Ink.pad(loadingTitle, 12, 10, 0, 10);
        waiting.addView(loadingTitle, Ink.flex());
        panel.addView(waiting);
        panel.addView(textButton("取消",v->dialog.dismiss()));
        dialog.show();
        detailExecutor.execute(()->{
            try{
                OnlineBookClient.Preview p=client.preview(result,url,selected,token);
                runOnUiThread(()->{
                    if(!dialog.isShowing()||token.isCancelled()||isDestroyed())return;
                    panel.removeAllViews();
                    Ink.reveal(panel);
                    panel.addView(Ink.text(this,p.title,22,Ink.TEXT,true));
                    TextView author=Ink.text(this,p.author+"   ·   "+p.source,14,Ink.MUTED,false);
                    Ink.pad(author,0,5,0,12);panel.addView(author);
                    if(!android.text.TextUtils.isEmpty(p.intro)){
                        TextView intro=Ink.text(this,p.intro,15,Ink.TEXT,false);
                        intro.setLineSpacing(dpToPx(4),1f);
                        intro.setMaxLines(4);intro.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        intro.setOnClickListener(v->intro.setMaxLines(intro.getMaxLines()==4?Integer.MAX_VALUE:4));
                        panel.addView(intro);
                    }
                    if(p.fanqie){
                        if(result!=null){result.bookName=p.title;result.author=p.author;}
                        panel.addView(sectionLabel((p.webSession?"网页可读 ":"公开正文 ")+p.total+" 章"));
                        if(p.locked+p.frontMatter>0)panel.addView(messageText(
                                (p.locked>0?"锁定 "+p.locked+" 章，不下载。":"")+
                                (p.frontMatter>0?"跳过封面、版权等 "+p.frontMatter+" 页。":"")));
                        fanqieAccount(panel,dialog,url);
                    }else if(p.recentOnly){
                        panel.addView(sectionLabel("最近更新 · "+p.total+" 章"));
                        panel.addView(messageText("站点暂时无法提供完整目录。以下章节可试读，完整目录恢复后才能下载全书。"));
                    }else panel.addView(sectionLabel("共 "+p.total+" 章   ·   最多 "+p.parallelism+" 章并行"));
                    LinearLayout previewList = Ink.column(this);
                    previewList.setBackground(Ink.card(this, 18));
                    panel.addView(previewList);
                    for(int i=0;i<Math.min(p.chapters.size(),6);i++){
                        String title=p.chapters.get(i);
                        TextView row=Ink.text(this,title,14,Ink.MUTED,false);
                        Ink.pad(row,14,8,14,8);
                        row.setSingleLine();
                        row.setEllipsize(TextUtils.TruncateAt.END);
                        if (i < p.chapterUrls.size() && !p.chapterUrls.get(i).isEmpty()) {
                            row.setText(getString(R.string.search_preview_title, title));
                            row.setTextColor(Ink.TEXT);
                            row.setMinHeight(dpToPx(48));
                            row.setCompoundDrawables(null, null, Ink.icon(this, 20, Ink.ACCENT, 16), null);
                            row.setCompoundDrawablePadding(dpToPx(6));
                            Ink.ripple(row);
                            int chapterIndex = i; row.setOnClickListener(v -> openOnlinePreview(p, chapterIndex));
                        }
                        previewList.addView(row);
                    }
                    if(p.chapters.size()>6){
                        panel.addView(textButton(p.recentOnly?"查看最近更新  ›":"查看完整可读目录  ›",v->{
                            android.widget.ListView list=new android.widget.ListView(this);
                            list.setDivider(null);
                            list.setAdapter(new android.widget.ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,p.chapters){
                                @Override public View getView(int index,View recycled,ViewGroup parent){
                                    TextView row=recycled instanceof TextView?(TextView)recycled:Ink.text(
                                            OnlineSearchActivity.this,"",15,Ink.TEXT,false);
                                    Ink.pad(row,18,10,18,10);
                                    row.setText(getItem(index));
                                    row.setMinHeight(dpToPx(48));
                                    boolean readable = index < p.chapterUrls.size() && !p.chapterUrls.get(index).isEmpty();
                                    row.setTextColor(readable ? Ink.TEXT : Ink.MUTED);
                                    row.setOnClickListener(readable ? v -> openOnlinePreview(p, index) : null);
                                    row.setClickable(readable);
                                    if (recycled == null) Ink.ripple(row);
                                    return row;
                                }
                            });
                            LinearLayout body=dialogContent();
                            Dialog contents=Ink.sheetFrame(this, body);
                            body.addView(dialogTitle((p.recentOnly?"最近更新 · ":"可读目录 · ")+p.total+" 章"));
                            list.setBackground(Ink.card(this, 18));
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2,1f);
                            lp.bottomMargin = dpToPx(10);
                            body.addView(list,lp);
                            body.addView(Ink.action(this, "返回", false, back -> contents.dismiss()));
                            Runnable close = contents::dismiss;
                            token.register(close);
                            contents.setOnDismissListener(ignored -> token.unregister(close));
                            contents.show();
                        }));
                    }
                    if(p.recentOnly){
                        panel.addView(Ink.action(this,"重试完整目录",true,v->{dialog.dismiss();preview(result,url);}));
                    }else{
                        panel.addView(formatOptions());
                        boolean dual=p.fanqie && TomatoSession.available(this);
                        String label = p.fanqie ? (dual?"原生 · ":"后台")+"下载 "+p.total+" 章" : "后台下载全书";
                        panel.addView(Ink.action(this,label,true,v->{
                            dialog.dismiss();
                            if(result==null) startUrlDownload(url,p.catalogSignature);
                            else startResultDownload(result,p.catalogSignature);
                        }));
                        if(dual)tomatoOption(panel,dialog,url,p.title);
                    }
                    panel.addView(textButton("查看原网页",v->startActivity(BrowserActivity.createIntent(this,url))));
                });
            }catch(Exception error){
                runOnUiThread(()->{
                    if(!dialog.isShowing()||token.isCancelled()||isDestroyed())return;
                    panel.removeAllViews();
                    panel.addView(Ink.text(this,"目录读取失败",19,Ink.TEXT,true));
                    panel.addView(messageText(error.getMessage()));
                    if(FanqieSource.fromLink(url)!=null)fanqieAccount(panel,dialog,url);
                    if(TomatoSession.available(this)&&FanqieSource.fromLink(url)!=null)
                        tomatoOption(panel,dialog,url,result==null?"番茄作品":result.bookName);
                    LinearLayout retry = Ink.actionRow(
                            Ink.action(this,"查看原网页",false,v -> startActivity(BrowserActivity.createIntent(this,url))),
                            Ink.action(this,"重试",true,v -> {dialog.dismiss();preview(result,url);}));
                    Ink.pad(retry, 0, 10, 0, 0);
                    panel.addView(retry);
                    panel.addView(textButton("关闭",v->dialog.dismiss()));
                });
            }
        });
    }

    private void openOnlinePreview(OnlineBookClient.Preview preview, int index) {
        if (index < 0 || index >= preview.chapterUrls.size()) return;
        startActivity(ReaderActivity.createOnlineIntent(this, preview.chapterUrls.get(index)));
    }

    private void fanqieAccount(LinearLayout panel, Dialog dialog, String url) {
        panel.addView(textButton(PlatformAccounts.label(this) + "  ›", v ->
                PlatformAccounts.show(this, () -> {
                    dialog.dismiss();
                    fanqieLogin.launch(BrowserActivity.fanqieLogin(this, url));
                }, () -> {
                    dialog.dismiss();
                    preview(FanqieSource.fromLink(url), url);
                })));
    }

    private void tomatoOption(LinearLayout panel,Dialog preview,String url,String title){
        LinearLayout.LayoutParams extra = Ink.size(this,-1,-2);
        extra.topMargin = dpToPx(8);
        panel.addView(Ink.action(this,"Tomato · 下载整本",false,v->{
            String extension=format.toUpperCase(Locale.ROOT);
            new Ink.Prompt(this).setTitle("下载《"+title+"》")
                    .setMessage("Tomato 将在后台获取完整目录，核对原始正文后生成 "+extension+
                            "。不会覆盖书架中的同名书。请确认你有权下载这部作品。")
                    .setNegativeButton("取消",null)
                    .setPositiveButton("确认下载",(d,which)->{
                        if(OnlineDownloadService.isRunning()){
                            Toast.makeText(this,"已有下载任务正在进行",Toast.LENGTH_SHORT).show();return;
                        }
                        preview.dismiss();
                        downloadDialog("正在启动 Tomato…");
                        startDownloadService(OnlineDownloadService.tomatoIntent(this,url,format,0));
                    }).show();
        }), extra);
    }

    private void startSearch(String keyword) {
        OnlineBookClient client = bookClient;
        if (client == null) return;
        Set<String> selectedSources = fanqieOnly ? java.util.Collections.singleton(FanqieSource.ID) : selectedSearchSourceIds();
        if (selectedSources.isEmpty()) {
            Toast.makeText(this, "请选择至少一个可搜索书源", Toast.LENGTH_SHORT).show();
            return;
        }
        if (updateToken != null) updateToken.cancel();
        OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        updateToken = token;
        remember(keyword);
        history.setVisibility(View.GONE);
        resultSectionLabel.setVisibility(View.VISIBLE);
        affectedSources.clear();
        sourceWarning.setVisibility(View.GONE);
        resultGroups.clear();
        keepResultOrder = false;
        resultList.removeAllViews();
        showSearchProgress(0, selectedSources.size());
        executor.execute(() -> {
            try {
                OnlineBookUpdates updates = new OnlineBookUpdates(this, client);
                client.search(keyword, selectedSources, new OnlineSearchProgress() {
                    @Override public void onUnavailable(OnlineBookSource source) {
                        recordProblem(source);
                    }

                    @Override public void onRestricted(OnlineBookSource source, Check problem) {
                        recordProblem(source);
                    }

                    private void recordProblem(OnlineBookSource source) {
                        runOnUiThread(() -> {
                            if (token.isCancelled() || isFinishing() || isDestroyed()) return;
                            affectedSources.add(source.id);
                            refreshSourceWarning();
                        });
                    }

                    @Override public void onSourceComplete(List<OnlineBookResult> results, int completed, int total) {
                        // Normalize and score only this source's rows, off the UI thread.
                        List<RankedVersion> batch = new ArrayList<>(results.size());
                        for (OnlineBookResult result : results) {
                            batch.add(new RankedVersion(result, normalizeTitle(result.bookName),
                                    scoreResult(keyword, result), updates.mayMatch(result)));
                        }
                        runOnUiThread(() -> {
                            if (token.isCancelled() || isFinishing() || isDestroyed()) return;
                            showSearchProgress(completed, total);
                            if (!batch.isEmpty()) mergeResults(batch, updates, token);
                        });
                    }
                }, token);
                runOnUiThread(() -> { if(!token.isCancelled())finishSearch(null); });
            } catch (Exception e) {
                runOnUiThread(() -> {if(!token.isCancelled())finishSearch(e);});
            }
        });
    }

    private void showSearchProgress(int completed, int total) {
        if (completed == 0) {
            searching=true;
            searchButton.setText("停止");
        }
        resultSectionLabel.setText(getString(R.string.search_progress, completed, total));
    }

    private void refreshSourceWarning() {
        refreshSourceWarning(sourceList.isAttachedToWindow());
    }

    // Read only local state. Keep the current results, scroll position and checked items.
    private void refreshSourceWarning(boolean refreshChecks) {
        sourceWarning.removeCallbacks(statusExpiry);
        if (!started || isFinishing() || isDestroyed()) return;
        long next = Long.MAX_VALUE;
        Map<Check, List<OnlineBookSource>> issues = new LinkedHashMap<>();
        for (OnlineBookSource source : allSources) {
            boolean affected = affectedSources.contains(source.id);
            if (!refreshChecks && !affected) continue;
            SourceAvailability.Status status = SourceAvailability.status(this, source);
            if (refreshChecks) {
                CheckBox check = sourceChecks.get(source.id);
                String label = sourceLabel(source, status);
                if (check != null && !TextUtils.equals(check.getText(), label)) check.setText(twoLine(label));
                if (status.failures > 0 || SourceAvailability.isRestriction(status.result)) {
                    next = Math.min(next, status.expiresAt());
                }
            }
            if (affected && (status.unavailable() || SourceAvailability.isRestriction(status.result))) {
                issues.computeIfAbsent(status.result, key -> new ArrayList<>()).add(source);
                next = Math.min(next, status.expiresAt());
            }
        }
        if (next != Long.MAX_VALUE) {
            sourceWarning.postDelayed(statusExpiry, Math.max(16L, next - System.currentTimeMillis()));
        }
        sourceWarning.setVisibility(issues.isEmpty() ? View.GONE : View.VISIBLE);
        if (issues.isEmpty()) return;
        List<String> notes = new ArrayList<>();
        for (Map.Entry<Check, List<OnlineBookSource>> entry : issues.entrySet()) {
            Check problem = entry.getKey();
            List<OnlineBookSource> group = entry.getValue();
            OnlineBookSource first = group.get(0);
            String names = group.size() == 1 ? first.name : getString(R.string.source_group_name, first.name, group.size());
            String label = problem == Check.FAILED ? "站点暂时不可用" : SourceAvailability.restrictionLabel(problem);
            if (issues.size() == 1 && group.size() == 1 && (problem == Check.VERIFICATION || problem == Check.RESTRICTED)) {
                sourceWarning.setText(getString(R.string.source_access_warning, names, label));
                sourceWarning.setOnClickListener(v -> openSourceInBrowser(first));
                return;
            }
            notes.add(names + "：" + label);
        }
        sourceWarning.setText(getString(R.string.source_availability_warning, TextUtils.join("\n", notes)));
        sourceWarning.setOnClickListener(v -> chooseSources());
    }

    private void finishSearch(Exception error) {
        if (isFinishing() || isDestroyed()) return;
        searchButton.setEnabled(true);
        searchButton.setAlpha(1f);
        searching=false;
        searchButton.setText("搜索");
        resultSectionLabel.setText(getString(R.string.search_results_count, resultGroups.size()));
        if (updateToken != null && updateToken.isCancelled()) return;
        refreshSourceWarning();
        if (error != null) {
            if (sourceWarning.getVisibility() == View.VISIBLE) scrollToResults();
            else Toast.makeText(this, "搜索失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
        } else if (resultGroups.isEmpty()) {
            resultList.addView(messageText("没有搜索结果"));
            scrollToResults();
        }
    }

    private Set<String> selectedSearchSourceIds() {
        Set<String> selected = new HashSet<>();
        for (OnlineBookSource source : allSources) {
            CheckBox check = sourceChecks.get(source.id);
            if (check != null && check.isEnabled() && check.isChecked() && isSearchable(source)) {
                selected.add(source.id);
            }
        }
        return selected;
    }

    private Set<String> selectedEnabledSourceIds() {
        Set<String> selected = new HashSet<>();
        for (Map.Entry<String, CheckBox> entry : sourceChecks.entrySet()) {
            if (entry.getValue().isEnabled() && entry.getValue().isChecked()) {
                selected.add(entry.getKey());
            }
        }
        return selected;
    }

    private boolean isSearchable(OnlineBookSource source) {
        return source.enabled
                && !source.search.disabled
                && source.search.result != null
                && !source.search.result.trim().isEmpty();
    }

    void mergeResults(List<RankedVersion> results, OnlineBookUpdates updates, OnlineDownloadCancelToken token) {
        boolean firstBatch = resultGroups.isEmpty();
        if (firstBatch && !results.isEmpty()) history.setVisibility(View.GONE);
        List<ResultGroup> added = new ArrayList<>();
        Set<ResultGroup> changed = new HashSet<>();
        for (RankedVersion version : results) {
            ResultGroup group = resultGroups.get(version.titleKey);
            if (group == null) {
                group = new ResultGroup(OnlineBookResult.clean(version.result.bookName), resultRow(""));
                configureResultRow(group);
                resultGroups.put(version.titleKey, group);
                added.add(group);
            }
            group.versions.add(version);
            if (version.mayUpdate) checkForUpdates(group, version.result, updates, token);
            group.bestScore = Math.max(group.bestScore, version.score);
            if (group.openVersions != null) group.openVersions.accept(version.result);
            changed.add(group);
        }
        for (ResultGroup group : changed) group.refreshRow();

        // Rank all matches until the first interaction, then append only newly found titles.
        List<ResultGroup> ranked = keepResultOrder ? added : new ArrayList<>(resultGroups.values());
        ranked.sort(Comparator.comparingInt(ResultGroup::relevanceScore).reversed()
                .thenComparing(group -> group.title));
        int index = keepResultOrder ? resultList.getChildCount() : 0;
        for (ResultGroup group : ranked) {
            if (resultList.getChildAt(index) != group.row) {
                if (group.row.getParent() != null) resultList.removeView(group.row);
                resultList.addView(group.row, index);
            }
            index++;
        }
        if (firstBatch && !added.isEmpty()) {
            Ink.reveal(resultList);
            scrollToResults();
        }
    }

    private void checkForUpdates(ResultGroup group, OnlineBookResult result, OnlineBookUpdates updates,
                                 OnlineDownloadCancelToken token) {
        for (OnlineBookSource source : allSources) {
            if (!source.id.equals(result.sourceId)) continue;
            String author = result.author;
            group.checking++;
            updateExecutor.execute(() -> {
                if (token.isCancelled()) return;
                int added;
                try {
                    added = updates.check(source, result.bookName, author, result.url, token);
                } catch (Exception unavailable) {
                    added = OnlineBookUpdates.UNALIGNED;
                }
                int outcome = added;
                runOnUiThread(() -> {
                    if (token.isCancelled() || isDestroyed()) return;
                    group.checking--;
                    if (outcome >= 0) {
                        group.checked = true;
                        group.appended += outcome;
                    } else if (outcome == OnlineBookUpdates.UNALIGNED) {
                        group.checkFailed = true;
                    }
                    group.refreshRow();
                });
            });
            break;
        }
    }

    private String normalizeTitle(String title) {
        return OnlineBookResult.clean(title).replaceAll("\\s+", "").toLowerCase(Locale.US);
    }

    private int scoreResult(String keyword, OnlineBookResult result) {
        String cleanKeyword = OnlineBookResult.clean(keyword).toLowerCase(Locale.US);
        String normalizedKeyword = normalizeTitle(keyword);
        String title = OnlineBookResult.clean(result.bookName).toLowerCase(Locale.US);
        String normalizedTitle = normalizeTitle(result.bookName);
        String author = OnlineBookResult.clean(result.author).toLowerCase(Locale.US);
        String latest = OnlineBookResult.clean(result.latestChapter).toLowerCase(Locale.US);
        int score = 0;
        if (!normalizedKeyword.isEmpty()) {
            if (normalizedTitle.equals(normalizedKeyword)) {
                score += 10000;
            } else if (normalizedTitle.startsWith(normalizedKeyword)) {
                score += 8000;
            } else if (normalizedTitle.contains(normalizedKeyword)) {
                score += 6500;
            } else if (normalizedKeyword.contains(normalizedTitle)) {
                score += 5000;
            }
        }
        if (!cleanKeyword.isEmpty()) {
            if (title.contains(cleanKeyword)) {
                score += 1200;
            }
            if (author.contains(cleanKeyword)) {
                score += 700;
            }
            if (latest.contains(cleanKeyword)) {
                score += 200;
            }
            for (String token : cleanKeyword.split("\\s+")) {
                if (token.length() >= 2 && title.contains(token)) {
                    score += 150;
                }
            }
        }
        return score;
    }

    private void configureResultRow(ResultGroup group) {
        group.row.setOnClickListener(v -> showVersionDialog(group));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dpToPx(8);
        group.row.setLayoutParams(params);
    }

    private void scrollToResults() {
        if (pageScrollView == null || resultSectionLabel == null) {
            return;
        }
        pageScrollView.post(() -> {
            if (!keepResultOrder && !isFinishing() && !isDestroyed()) {
                int top = Math.max(0, resultSectionLabel.getTop() - dpToPx(8));
                if (Ink.motionEnabled(this)) pageScrollView.smoothScrollTo(0, top);
                else pageScrollView.scrollTo(0, top);
            }
        });
    }

    private void showVersionDialog(ResultGroup group) {
        keepResultOrder = true;
        if (detailToken != null) detailToken.cancel();
        OnlineDownloadCancelToken token = new OnlineDownloadCancelToken();
        detailToken = token;
        LinearLayout content = dialogContent();
        Dialog dialog = Ink.sheetFrame(this, content);
        TextView heading = dialogTitle(group.title);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        content.addView(heading);
        ScrollView versionScroll = new ScrollView(this);
        versionScroll.setVerticalScrollBarEnabled(true);
        LinearLayout versions = new LinearLayout(this);
        versions.setOrientation(LinearLayout.VERTICAL);
        group.openVersions = version -> {
            TextView row = resultRow(versionText(version, false));
            fillMissingDetails(version, row, token);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                preview(version,version.url);
            });
            versions.addView(row);
            versions.addView(divider());
        };
        token.register(dialog::dismiss);
        dialog.setOnDismissListener(ignored -> {
            token.cancel();
            if (detailToken == token) {
                detailToken = null;
                group.openVersions = null;
            }
        });
        group.versions.sort(Comparator.comparingInt((RankedVersion version) -> version.score)
                .reversed().thenComparing(version -> OnlineBookResult.clean(version.result.sourceName)));
        for (RankedVersion version : group.versions) group.openVersions.accept(version.result);
        versionScroll.addView(versions, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Only the list shrinks when the dialog reaches its height limit.
        content.addView(versionScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(Ink.action(this, "关闭", false, v -> dialog.dismiss()));
        dialog.show();
    }

    private String versionText(OnlineBookResult result, boolean loading) {
        String author = loading && OnlineBookResult.clean(result.author).isEmpty()
                ? "读取作者中…" : result.displayAuthor();
        String latest = loading && OnlineBookResult.clean(result.latestChapter).isEmpty()
                ? "读取最新章节中…" : result.displayLatest();
        return result.sourceName + "\n" + author + " · " + latest;
    }

    private void fillMissingDetails(OnlineBookResult result, TextView row, OnlineDownloadCancelToken token) {
        boolean needsAuthor = OnlineBookResult.clean(result.author).isEmpty();
        boolean needsLatest = OnlineBookResult.clean(result.latestChapter).isEmpty();
        OnlineBookClient client = bookClient;
        if (client == null || (!needsAuthor && !needsLatest) || token.isCancelled()) return;
        for (OnlineBookSource source : allSources) {
            if (!source.id.equals(result.sourceId)) continue;
            row.setText(twoLine(versionText(result, true)));
            detailExecutor.execute(() -> {
                if (token.isCancelled()) return;
                try {
                    OnlineBookClient.VersionDetails details = client.loadVersionDetails(source, result.url, token);
                    runOnUiThread(() -> {
                        if (token.isCancelled()) return;
                        if (needsAuthor) result.author = details.author;
                        if (needsLatest) result.latestChapter = details.latestChapter;
                        row.setText(twoLine(versionText(result, false)));
                    });
                } catch (Exception ignored) {
                    // The version is still usable even when the optional preview request fails.
                    runOnUiThread(() -> {
                        if (!token.isCancelled()) row.setText(twoLine(versionText(result, false)));
                    });
                }
            });
            return;
        }
    }

    private void startResultDownload(OnlineBookResult result, String catalogSignature) {
        String format = this.format;
        if (format.isEmpty()) {
            Toast.makeText(this, "请选择下载格式", Toast.LENGTH_SHORT).show();
            return;
        }
        if (OnlineDownloadService.isRunning()) {
            Toast.makeText(this, "已有下载任务正在进行", Toast.LENGTH_SHORT).show();
            return;
        }
        downloadDialog("准备下载《" + result.bookName + "》...");
        Intent intent = OnlineDownloadService.resultDownloadIntent(this, result, format);
        if (catalogSignature != null) intent.putExtra(OnlineDownloadService.EXTRA_FANQIE_CATALOG, catalogSignature);
        startDownloadService(intent);
    }

    private void startUrlDownload(String url, String catalogSignature) {
        String format = this.format;
        if (format.isEmpty()) {
            Toast.makeText(this, "请选择下载格式", Toast.LENGTH_SHORT).show();
            return;
        }
        if (OnlineDownloadService.isRunning()) {
            Toast.makeText(this, "已有下载任务正在进行", Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> selectedSources = selectedEnabledSourceIds();
        if (selectedSources.isEmpty()) {
            Toast.makeText(this, "请选择至少一个可用书源", Toast.LENGTH_SHORT).show();
            return;
        }
        downloadDialog("正在识别书源...");
        Intent intent = OnlineDownloadService.urlDownloadIntent(this, url, format, selectedSources);
        if (catalogSignature != null) intent.putExtra(OnlineDownloadService.EXTRA_FANQIE_CATALOG, catalogSignature);
        startDownloadService(intent);
    }

    private void startDownloadService(Intent intent) {
        requestNotificationPermissionIfNeeded();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3001);
        }
    }

    private Dialog downloadDialog(String message) {
        LinearLayout content = dialogContent();
        Dialog dialog = Ink.sheet(this, content);
        dialog.setCancelable(false);
        content.addView(dialogTitle("正在下载"));
        ProgressBar progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(Ink.ACCENT));
        content.addView(progressBar);
        TextView progressText = messageText(message);
        progressText.setId(View.generateViewId());
        content.addView(progressText);
        TextView readButton = Ink.action(this, "立即阅读（后续章节继续下载）", true, v -> {
            long bookId = OnlineDownloadService.readableBookId();
            if (bookId > 0) {
                dialog.dismiss();
                startActivity(ReaderActivity.createIntent(this, bookId));
            }
        });
        readButton.setVisibility(View.GONE);
        content.addView(readButton);
        TextView background = Ink.action(this, "后台下载", false, v -> {
            dialog.dismiss();
            Toast.makeText(this, "已转入后台下载，可从通知栏取消", Toast.LENGTH_SHORT).show();
        });
        TextView cancel = textButton("取消下载", v -> {
            progressText.setText("正在取消下载...");
            startService(OnlineDownloadService.cancelIntent(this));
        });
        LinearLayout actions = Ink.actionRow(cancel, background);
        Ink.pad(actions, 0, 8, 0, 0);
        content.addView(actions);
        dialog.setOnDismissListener(d -> {
            if (currentDownloadDialog == dialog) {
                currentDownloadDialog = null;
                currentDownloadProgress = null;
                currentDownloadReadButton = null;
            }
        });
        dialog.show();
        currentDownloadDialog = dialog;
        currentDownloadProgress = progressText;
        currentDownloadReadButton = readButton;
        return dialog;
    }

    private String retainedChaptersMessage() {
        return OnlineDownloadService.readableBookId() > 0 ? "，已下载章节保留在书架，可选择原书源继续下载" : "";
    }

    private void showDownloadReadable(long bookId) {
        if (currentDownloadReadButton != null) currentDownloadReadButton.setVisibility(View.VISIBLE);
        if (currentDownloadDialog == null) updateDownloadProgress(OnlineDownloadService.currentMessage());
    }

    private void finishDownload(Dialog dialog, long bookId, int updatedChapters) {
        dialog.dismiss();
        new Ink.Prompt(this)
                .setTitle(updatedChapters < 0 ? "已加入书架"
                        : updatedChapters == 0 ? "本书源暂无新章节" : "已更新 " + updatedChapters + " 章")
                .setMessage(updatedChapters < 0 ? OnlineDownloadService.currentMessage() : "已保留原来的阅读位置。")
                .setNegativeButton("留在这里", null)
                .setPositiveButton("打开阅读", (d, which) ->
                        startActivity(ReaderActivity.createIntent(this, bookId)))
                .show();
    }

    private void updateDownloadProgress(String message) {
        if (currentDownloadProgress != null) {
            currentDownloadProgress.setText(message);
        } else if (OnlineDownloadService.isRunning()) {
            progressText.setVisibility(View.VISIBLE);
            long bookId = OnlineDownloadService.readableBookId();
            progressText.setText(getString(bookId > 0 ? R.string.download_background_readable
                    : R.string.download_background, message));
            progressText.setOnClickListener(bookId > 0
                    ? v -> startActivity(ReaderActivity.createIntent(this, bookId)) : null);
        }
    }

    private void showDownloadFinished(long bookId, int updatedChapters) {
        progressText.setVisibility(View.GONE);
        Dialog dialog = currentDownloadDialog;
        currentDownloadDialog = null;
        currentDownloadProgress = null;
        currentDownloadReadButton = null;
        if (dialog != null) {
            finishDownload(dialog, bookId, updatedChapters);
        } else {
            Toast.makeText(this, updatedChapters < 0 ? OnlineDownloadService.currentMessage()
                    : updatedChapters == 0 ? "本书源暂无新章节" : "已更新 " + updatedChapters + " 章", Toast.LENGTH_LONG).show();
        }
    }

    private void showDownloadStopped(String message) {
        progressText.setVisibility(View.GONE);
        Dialog dialog = currentDownloadDialog;
        currentDownloadDialog = null;
        currentDownloadProgress = null;
        currentDownloadReadButton = null;
        if (dialog != null) {
            dialog.dismiss();
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private TextView sectionLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(Ink.TEXT);
        label.setTextSize(17f);
        label.setTypeface(null, Typeface.BOLD);
        label.setPadding(dpToPx(2), dpToPx(8), 0, dpToPx(7));
        return label;
    }

    private TextView textButton(String text) {
        return textButton(text, null);
    }

    private TextView textButton(String text, View.OnClickListener listener) {
        TextView button = Ink.text(this, text, 15, Ink.ACCENT, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dpToPx(48));
        button.setMinWidth(dpToPx(48));
        Ink.pad(button, 9, 8, 9, 8);
        if (listener != null) button.setOnClickListener(listener);
        Ink.ripple(button);
        return button;
    }

    private TextView messageText(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Ink.MUTED);
        view.setTextSize(15f);
        view.setPadding(0, dpToPx(8), 0, dpToPx(8));
        return view;
    }

    // Preserve the complete row text for accessibility while separating the title from its metadata.
    private static CharSequence twoLine(String value) {
        int end = value.indexOf('\n');
        if (end < 0) return value;
        SpannableString styled = new SpannableString(value);
        styled.setSpan(new StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        styled.setSpan(new RelativeSizeSpan(.86f), end + 1, value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        styled.setSpan(new ForegroundColorSpan(Ink.MUTED), end + 1, value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }

    private TextView resultRow(String text) {
        TextView row = Ink.text(this, "", 16, Ink.TEXT, false);
        row.setText(twoLine(text));
        row.setMinHeight(dpToPx(72));
        Ink.pad(row, 16, 12, 14, 12);
        row.setLineSpacing(dpToPx(4), 1);
        row.setCompoundDrawables(null, null, Ink.icon(this, 20, Ink.MUTED, 18), null);
        row.setCompoundDrawablePadding(dpToPx(10));
        row.setBackground(Ink.card(this, 18));
        Ink.ripple(row);
        return row;
    }

    private View divider() {
        View divider = new View(this);
        divider.setBackgroundColor(Color.TRANSPARENT);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpToPx(8)
        ));
        return divider;
    }

    private LinearLayout dialogContent() {
        LinearLayout content = Ink.column(this);
        Ink.pad(content, 16, 10, 16, 8);
        return content;
    }

    private TextView dialogTitle(String text) {
        TextView title = Ink.text(this, text, 21, Ink.TEXT, true);
        Ink.pad(title, 2, 0, 2, 14);
        return title;
    }

    private ColorStateList controlTint() {
        int[][] states = new int[][]{
                new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        int[] colors = new int[]{Ink.LINE, Ink.ACCENT, Ink.MUTED};
        return new ColorStateList(states, colors);
    }

    private void hideSystemBars() { Ink.bars(this); }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    static class RankedVersion {
        final OnlineBookResult result;
        final String titleKey;
        final int score;

        final boolean mayUpdate;

        RankedVersion(OnlineBookResult result, String titleKey, int score, boolean mayUpdate) {
            this.result = result;
            this.titleKey = titleKey;
            this.score = score;
            this.mayUpdate = mayUpdate;
        }
    }

    private static class ResultGroup {
        final String title;
        final TextView row;
        int bestScore;
        int checking;
        int appended;
        boolean checked;
        boolean checkFailed;
        final List<RankedVersion> versions = new ArrayList<>();
        Consumer<OnlineBookResult> openVersions;

        ResultGroup(String title, TextView row) {
            this.title = title;
            this.row = row;
        }

        int relevanceScore() {
            return bestScore + Math.min(50, versions.size() * 5);
        }

        void refreshRow() {
            String status = "";
            if (appended > 0) status = " · 已更新 " + appended + " 章" + (checking > 0 ? "，继续检查中" : "");
            else if (checking > 0) status = " · 正在检查更新";
            else if (checked) status = " · 暂无新章";
            else if (checkFailed) status = " · 未能确认更新";
            row.setText(twoLine(title + "\n" + versions.size() + " 个书源版本" + status));
        }
    }
}
