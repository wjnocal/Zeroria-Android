package com.wjnocal.novelreader.ui;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextPaint;
import android.text.style.AlignmentSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.text.style.UpdateAppearance;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import com.wjnocal.novelreader.online.WebPages;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.graphics.drawable.GradientDrawable;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.room.InvalidationTracker;

import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.ReaderMotion;
import com.wjnocal.novelreader.OnboardingManager;
import com.wjnocal.novelreader.OnboardingManager.Step;
import com.wjnocal.novelreader.OnboardingCoachMark;
import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.TabletLayout;
import com.wjnocal.novelreader.UserProfile;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookmarkEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.DailyReadingEntity;
import com.wjnocal.novelreader.data.NoteEntity;
import com.wjnocal.novelreader.data.ReaderSettingsEntity;
import com.wjnocal.novelreader.sync.SyncRepository;
import com.wjnocal.novelreader.sync.SyncPreferences;
import com.wjnocal.novelreader.parser.ParsedBook;
import com.wjnocal.novelreader.parser.ParsedChapter;
import com.wjnocal.novelreader.parser.TxtParser;
import com.wjnocal.novelreader.online.OnlineBookSource;
import com.wjnocal.novelreader.online.OnlinePageExtractor;
import com.wjnocal.novelreader.online.FanqieWeb;
import com.wjnocal.novelreader.online.OnlineSourceRepository;
import com.wjnocal.novelreader.online.SourceAvailability;
import com.wjnocal.novelreader.online.OnlineReadingHistory;
import com.wjnocal.novelreader.online.OnlineDownloadService;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ReaderActivity extends AppCompatActivity {
    private static final String EXTRA_BOOK_ID = "book_id";
    private static final String EXTRA_ONLINE_URL = "online_url";
    private static final int MODE_PAGED = 0;
    private static final int MODE_SCROLL = 1;
    private static final int DRAWER_CATALOG = 0;
    private static final int DRAWER_BOOKMARKS = 1;
    private static final int DRAWER_NOTES = 2;
    private static final int OPEN_LAST_PAGE = Integer.MAX_VALUE;
    private static final String PREFS_NAME = "reader_stats";
    private static final String KEY_TOTAL_READING_MILLIS = "totalReadingMillis";
    private static final int NOTE_YELLOW = 0xD6FFE08A;
    private static final int NOTE_GREEN = 0xD67ED68A;
    private static final int NOTE_BLUE = 0xD67AB7FF;
    private static final int NOTE_RED = 0xD6FF8A8A;
    private static final int NOTE_PINK = 0xD6FF9BC8;
    private static final int SELECTION_MENU_DELAY_MS = 700;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private AppDatabase database;
    private SharedPreferences readingStatsPrefs;
    private ActivityResultLauncher<String> notesExportLauncher;
    private String pendingNotesExportText;
    private long bookId;
    private BookEntity book;
    private ComicReaderView comicReader;
    private List<ChapterEntity> chapters = new ArrayList<>();
    private List<PageInfo> currentPages = new ArrayList<>();
    private List<BookmarkEntity> bookmarks = new ArrayList<>();
    private List<NoteEntity> notes = new ArrayList<>();
    private ReaderSettingsEntity settings;
    private boolean onlineMode;
    private String onlineCurrentUrl = "";
    private String onlinePreviousUrl = "";
    private String onlineNextUrl = "";
    private int onlinePendingDirection;
    private WebView onlineWebView;

    private DrawerLayout readerDrawer;
    private FrameLayout root;
    private LinearLayout toolbar;
    private LinearLayout chapterNav;
    private boolean tutorialPreview;
    private LinearLayout settingsPanel;
    private LinearLayout drawerPanel;
    private ReaderScrollView scrollView;
    private TextView titleView;
    private static final int STANDARD = 0, COMPACT = 1, FULL = 2, DOUBLE = 3;
    private boolean tablet;
    private int preferredWidth;
    private TextView[] widthButtons;
    private TextView contentView;
    private TextView pageTransitionView;
    private PageCurlView pageCurl;
    private int paperColor;
    private boolean ignorePageGesture;
    private float pageTurnBias = .85f;
    private TextView pageIndicator;
    private TextView drawerBookTitle;
    private TextView bookmarksTab;
    private TextView catalogTab;
    private TextView notesTab;
    private View bookmarksIndicator;
    private View catalogIndicator;
    private View notesIndicator;
    private TextView emptyBookmarksView;
    private TextView bookmarkButton;
    private TextView previousButton;
    private TextView nextButton;
    private TextView timeView;
    private TextView batteryView;
    private ProgressBar novelProgressBar;
    private SeekBar brightnessSeekBar;
    private SeekBar textSizeSeekBar;
    private SeekBar lineSpacingSeekBar;
    private SeekBar paragraphSpacingSeekBar;
    private SeekBar firstLineIndentSeekBar;
    private SeekBar pageMarginSeekBar;
    private TextView textSizeLabel;
    private TextView lineSpacingLabel;
    private TextView paragraphSpacingLabel;
    private TextView firstLineIndentLabel;
    private TextView pageMarginLabel;
    private TextView pagedModeButton;
    private TextView scrollModeButton;
    private TextView systemFontButton;
    private TextView serifFontButton;
    private TextView monoFontButton;
    private TextView slideTurnButton;
    private TextView simulatedTurnButton;
    private TextView chapterSplitLabel;
    private TextView chapterSplitButton;
    private LinearLayout chapterSplitOptions;
    private TextView chapterSplitDefaultOption;
    private TextView chapterSplitChineseOption;
    private TextView chapterSplitArabicOption;
    private TextView chapterSplitMarkOption;
    private TextView chapterSplitChapterOption;
    private TextView chapterSplitSectionOption;
    private TextView chapterSplitVolumeOption;
    private TextView chapterSplitPrologueOption;
    private TextView lightThemeButton;
    private TextView darkThemeButton;
    private TextView eyeThemeButton;
    private TextView paperThemeButton;
    private TextView grayThemeButton;
    private TextView greenThemeButton;
    private TextView settingsDoneButton;
    private RecyclerView catalogRecyclerView;
    private RecyclerView bookmarksRecyclerView;
    private RecyclerView notesRecyclerView;
    private ChaptersAdapter chaptersAdapter;
    private BookmarksAdapter bookmarksAdapter;
    private NotesAdapter notesAdapter;
    private GestureDetector gestureDetector;
    private boolean controlsTapped;

    private String currentChapterTitle = "";
    private String currentDisplayText = "";
    private int currentTitleLength = 0;
    // This is the displayed page boundary. The durable position in BookEntity is the
    // user's source offset, which need not be the first character after a reflow.
    private int renderedTextStartOffset = 0;
    private int restoredChapter = -1;
    private int restoredOffset;
    private int restoredScroll;
    private int restoredWidth;
    private boolean readerControlsVisible = false;
    private boolean settingsPanelVisible = false;
    private boolean chapterSplitOptionsVisible = false;
    private boolean pageAnimating = false;
    private boolean pageDragActive = false;
    private float pageDragStartX = 0f;
    private float pageDragStartY = 0f;
    private float pageDragLastDx = 0f;
    private int pageDragDirection = 0;
    private int pageDragTargetIndex = -1;
    private ChapterPreview chapterPreview;

    // A chapter in the middle of a drag is never a persisted reading position.
    private static final class ChapterPreview {
        final int index;
        String display;
        List<PageInfo> pages;
        boolean released;

        ChapterPreview(int index) {
            this.index = index;
        }
    }
    private boolean textSelectionActive = false;
    private int textSelectionStart = -1;
    private int textSelectionEnd = -1;
    private View selectionStartHandle;
    private View selectionEndHandle;
    private PopupWindow selectionActionsPopup;
    private PopupWindow selectionColorPopup;
    private final List<View> commentBubbleViews = new ArrayList<>();
    private int currentDrawerPage = DRAWER_CATALOG;
    private long readingSessionStartMillis = 0L;
    private final Handler statusHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshDownloadedChaptersRunnable = this::refreshDownloadedChapters;
    private final InvalidationTracker.Observer downloadedChaptersObserver = new InvalidationTracker.Observer("chapters") {
        @Override
        public void onInvalidated(Set<String> tables) {
            statusHandler.removeCallbacks(refreshDownloadedChaptersRunnable);
            statusHandler.postDelayed(refreshDownloadedChaptersRunnable, 200);
        }
    };
    private final Runnable statusRunnable = new Runnable() {
        @Override
        public void run() {
            updateReaderStatus();
            statusHandler.postDelayed(this, 60000);
        }
    };
    private final Runnable selectionMenuRunnable = this::showSelectionActionsPopup;

    public static Intent createIntent(Context context, long bookId) {
        Intent intent = new Intent(context, ReaderActivity.class);
        intent.putExtra(EXTRA_BOOK_ID, bookId);
        return intent;
    }

    public static Intent createOnlineIntent(Context context, String url) {
        Intent intent = new Intent(context, ReaderActivity.class);
        intent.putExtra(EXTRA_ONLINE_URL, url);
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reader);
        ReaderMotion.enter(this, savedInstanceState != null);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (readerDrawer != null && readerDrawer.isDrawerOpen(GravityCompat.START)) {
                    readerDrawer.closeDrawer(GravityCompat.START);
                } else if (chapterSplitOptionsVisible) {
                    setChapterSplitOptionsVisible(false, false);
                } else if (settingsPanelVisible) {
                    hideInlineSettingsPanel();
                } else {
                    ReaderMotion.close(ReaderActivity.this);
                }
            }
        });
        database = AppDatabase.getInstance(this);
        readingStatsPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        notesExportLauncher = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/markdown"), this::writeNotesExportToUri);
        bookId = getIntent().getLongExtra(EXTRA_BOOK_ID, -1);
        onlineCurrentUrl = getIntent().getStringExtra(EXTRA_ONLINE_URL);
        onlineCurrentUrl = onlineCurrentUrl == null ? "" : onlineCurrentUrl.trim();
        onlineMode = !onlineCurrentUrl.isEmpty();
        if (savedInstanceState != null) {
            restoredChapter = savedInstanceState.getInt("reading.chapter", -1);
            restoredOffset = savedInstanceState.getInt("reading.offset");
            restoredScroll = savedInstanceState.getInt("reading.scroll");
            restoredWidth = savedInstanceState.getInt("reading.width");
            if (onlineMode) {
                onlineCurrentUrl = savedInstanceState.getString("reading.url", onlineCurrentUrl);
            }
        }
        tablet = TabletLayout.enabled(this);
        if (tablet) preferredWidth = getSharedPreferences("tablet_display", MODE_PRIVATE)
                .getInt("novel_width", STANDARD);
        bindViews();
        styleControls();
        setupSystemBars();
        tutorialPreview = getIntent().getBooleanExtra(OnboardingManager.DEMO, false);
        if (tutorialPreview) {
            // Use the reader's own controls without opening a private book or recording a session.
            settings = new ReaderSettingsEntity();
            applyReaderSettings();
            titleView.setText("阅读操作演示");
            contentView.setText("　　夜色渐深，窗外的灯一盏盏亮起来。翻开书，刚才读到的那一行还在等你。");
            novelProgressBar.setProgress(3500);
            showReaderGuide();
            return;
        }
        if (!onlineMode) database.getInvalidationTracker().addObserver(downloadedChaptersObserver);
        setupDrawer();
        setupGestures();
        setupButtons();
        setupBrightness();
        hideSystemBars();
        loadReader();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (tutorialPreview || comicReader != null) return;
        if (book != null && !TextUtils.isEmpty(currentDisplayText)) {
            restoredChapter = book.currentChapterIndex;
            restoredOffset = book.currentPageStartOffset;
            restoredScroll = book.scrollY;
            restoredWidth = contentView.getWidth();
        }
        if (restoredChapter < 0) return;
        outState.putInt("reading.chapter", restoredChapter);
        outState.putInt("reading.offset", restoredOffset);
        outState.putInt("reading.scroll", restoredScroll);
        outState.putInt("reading.width", restoredWidth);
        if (onlineMode) outState.putString("reading.url", onlineCurrentUrl);
    }

    @Override
    protected void onPause() {
        super.onPause();
        pageCurl.finishSettling();
        if (pageCurl.active() || pageDragActive) resetPageTransition();
        pageCurl.release();
        if (tutorialPreview) return;
        clearTextSelection();
        saveReadingSessionTime();
        lastShelfRead = 0;
        saveProgress();
        statusHandler.removeCallbacks(statusRunnable);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        if (tutorialPreview) return;
        readingSessionStartMillis = System.currentTimeMillis();
        updateReaderStatus();
        SyncRepository.requestAutomatic(this);
        statusHandler.postDelayed(statusRunnable, 60000);
        refreshDownloadedChapters();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (tutorialPreview || OnboardingCoachMark.visible(this)) return true;
            if (event == null || event.getRepeatCount() == 0) {
                if (comicReader != null) comicReader.turn(keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1);
                else handleVolumePageKey(keyCode);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        ++openVersion;
        ++windowVersion;
        statusHandler.removeCallbacks(settleReading);
        if (comicReader != null) comicReader.close();
        if (!tutorialPreview && !onlineMode) database.getInvalidationTracker().removeObserver(downloadedChaptersObserver);
        statusHandler.removeCallbacks(refreshDownloadedChaptersRunnable);
        statusHandler.removeCallbacks(statusRunnable);
        finishChapterRequest();
        if (onlineWebView != null) {
            onlineWebView.setWebViewClient(null);
            onlineWebView.stopLoading();
            onlineWebView.destroy();
            onlineWebView = null;
        }
        executor.shutdown();
        super.onDestroy();
    }

    private void handleVolumePageKey(int keyCode) {
        pageCurl.finishSettling();
        if (book == null || textSelectionActive || pageAnimating || pageDragActive) {
            return;
        }
        setReaderControlsVisible(false, true);
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            previousPage();
        } else if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            nextPage();
        }
    }

    private void bindViews() {
        readerDrawer = findViewById(R.id.readerDrawer);
        root = findViewById(R.id.readerRoot);
        toolbar = findViewById(R.id.readerToolbar);
        chapterNav = findViewById(R.id.chapterNav);
        drawerPanel = findViewById(R.id.drawerPanel);
        scrollView = findViewById(R.id.readerScrollView);
        // Restore by chapter and source offset, never by framework pixels from another viewport.
        scrollView.setSaveEnabled(false);
        scrollView.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l == oldR - oldL && b - t == oldB - oldT) return;
            if (pageCurl.active() || pageDragActive) resetPageTransition();
            if (tablet) {
                resizeReaderControls(r - l, b - t);
                if (settings != null && comicReader == null) applyReaderSettings();
            }
            if (oldR == oldL || oldB == oldT) return;
            if (isFinishing() || isDestroyed() || tutorialPreview || comicReader != null
                    || book == null || TextUtils.isEmpty(currentDisplayText)) return;
            // A split resize can deliver the taskbar/viewport adjustment after the first draw.
            clearTextSelection();
            rerenderCurrentChapterKeepingOffset();
        });
        titleView = findViewById(R.id.chapterTitle);
        contentView = findViewById(R.id.chapterContent);
        readingStack = findViewById(R.id.readingStack);
        pageTransitionView = findViewById(R.id.pageTransitionView);
        pageCurl = findViewById(R.id.pageCurl);
        pageIndicator = findViewById(R.id.pageIndicator);
        timeView = findViewById(R.id.readerTime);
        batteryView = findViewById(R.id.readerBattery);
        if (tablet) {
            TextView position = findViewById(R.id.readerPosition);
            position.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            View.OnLayoutChangeListener fitStatus = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (r - l != or - ol) fitPositionBetweenIndicators(position);
            };
            timeView.addOnLayoutChangeListener(fitStatus);
            batteryView.addOnLayoutChangeListener(fitStatus);
        }
        novelProgressBar = findViewById(R.id.novelProgressBar);
        brightnessSeekBar = findViewById(R.id.brightnessSeekBar);
        drawerBookTitle = findViewById(R.id.drawerBookTitle);
        bookmarksTab = findViewById(R.id.bookmarksTab);
        catalogTab = findViewById(R.id.catalogTab);
        notesTab = findViewById(R.id.notesTab);
        bookmarksIndicator = findViewById(R.id.bookmarksIndicator);
        catalogIndicator = findViewById(R.id.catalogIndicator);
        notesIndicator = findViewById(R.id.notesIndicator);
        emptyBookmarksView = findViewById(R.id.emptyBookmarksView);
        bookmarkButton = findViewById(R.id.bookmarkButton);
        previousButton = findViewById(R.id.previousChapterButton);
        nextButton = findViewById(R.id.nextChapterButton);
        catalogRecyclerView = findViewById(R.id.catalogRecyclerView);
        bookmarksRecyclerView = findViewById(R.id.bookmarksRecyclerView);
        notesRecyclerView = findViewById(R.id.notesRecyclerView);
    }

    private void styleControls() {
        // Never allow blank areas of a control panel to turn the page underneath.
        toolbar.setClickable(true);
        chapterNav.setClickable(true);
        toolbar.setBackgroundColor(Ink.PANEL);
        chapterNav.setBackground(ReaderChrome.tray(this));
        TextView back = findViewById(R.id.backButton);
        back.setCompoundDrawables(Ink.icon(this, 10, Ink.WHITE, 24), null, null, null);
        Ink.pad(back, 12, 0, 12, 0);
        Ink.ripple(back);
        navAction(bookmarkButton, 11, false);
        navAction(findViewById(R.id.catalogButton), 22, false);
        navAction(findViewById(R.id.settingsButton), 13, false);
        ColorStateList navColor = new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{0x88ffffff, Ink.WHITE});
        for (TextView button : new TextView[]{previousButton, nextButton}) {
            button.setTextColor(navColor);
            Ink.ripple(button);
        }
        brightnessSeekBar.setContentDescription("阅读亮度");
        ColorStateList accent = ColorStateList.valueOf(Ink.LIGHT_ACCENT);
        ColorStateList track = ColorStateList.valueOf(0x42ffffff);
        novelProgressBar.setProgressTintList(accent);
        novelProgressBar.setProgressBackgroundTintList(track);
        tintSlider(brightnessSeekBar, accent, track);
        drawerPanel.setBackgroundColor(Ink.PAPER);
        drawerBookTitle.setTextColor(Ink.TEXT);
        emptyBookmarksView.setTextColor(Ink.MUTED);
        findViewById(R.id.drawerTabs).setBackground(Ink.card(this, 18));
        for (TextView tab : new TextView[]{bookmarksTab, catalogTab, notesTab}) Ink.ripple(tab);
        for (View indicator : new View[]{catalogIndicator, bookmarksIndicator, notesIndicator}) {
            indicator.setBackground(Ink.shape(this, Ink.ACCENT, 2));
        }
    }

    private void navAction(TextView button, int icon, boolean selected) {
        button.setSelected(selected);
        int color = selected ? Ink.PANEL : Ink.WHITE;
        button.setTextColor(color);
        button.setBackground(Ink.shape(this, selected ? Ink.LIGHT_ACCENT : Ink.PANEL_CONTROL, 14));
        button.setCompoundDrawables(null, Ink.icon(this, icon, color, 21), null, null);
        button.setCompoundDrawablePadding(dp(4));
        Ink.ripple(button);
    }

    private void setupSystemBars() {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsetsIgnoringVisibility(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            toolbar.setPadding(safe.left + dp(10), safe.top + dp(6), safe.right + dp(10), dp(6));
            if (settingsPanel != null) settingsPanel.setPadding(safe.left + dp(14), dp(10), safe.right + dp(14), safe.bottom + dp(8));
            FrameLayout.LayoutParams tray = (FrameLayout.LayoutParams) chapterNav.getLayoutParams();
            int side = tablet ? controlMargin(v.getWidth()) : dp(10);
            tray.setMarginStart(safe.left + side);
            tray.setMarginEnd(safe.right + side);
            tray.bottomMargin = safe.bottom + dp(8);
            chapterNav.setLayoutParams(tray);
            TabletLayout.resizeEditor(v);
            return insets;
        });
    }

    private int controlMargin(int width) {
        return Math.max(dp(10), (width - dp(704)) / 2);
    }

    private void resizeReaderControls(int width, int height) {
        if (width <= 0 || height <= 0) return;
        FrameLayout.LayoutParams tray = (FrameLayout.LayoutParams) chapterNav.getLayoutParams();
        androidx.core.graphics.Insets safe = androidx.core.graphics.Insets.NONE;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        if (insets != null) safe = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
        tray.setMarginStart(safe.left + controlMargin(width));
        tray.setMarginEnd(safe.right + controlMargin(width));
        chapterNav.setLayoutParams(tray);
        if (settingsPanel != null) {
            FrameLayout.LayoutParams sheet = (FrameLayout.LayoutParams) settingsPanel.getLayoutParams();
            sheet.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            sheet.width = Math.min(width, dp(704));
            sheet.height = Math.min(dp(520), Math.round(height * .78f));
            settingsPanel.setLayoutParams(sheet);
        }
    }

    private void hideSystemBars() {
        View decorView = getWindow().getDecorView();
        decorView.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    private void setupDrawer() {
        readerDrawer.setScrimColor(0x99000000);
        drawerPanel.post(() -> {
            ViewGroup.LayoutParams params = drawerPanel.getLayoutParams();
            params.width = Math.min(dp(420), Math.round(getResources().getDisplayMetrics().widthPixels * 0.88f));
            drawerPanel.setLayoutParams(params);
        });

        catalogRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        bookmarksRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        notesRecyclerView.setLayoutManager(new LinearLayoutManager(this));

        chaptersAdapter = new ChaptersAdapter(chapter -> {
            readerDrawer.closeDrawer(GravityCompat.START);
            if (onlineMode) {
                return;
            }
            openChapter(chapter.chapterIndex, 0, 0);
        });
        catalogRecyclerView.setAdapter(chaptersAdapter);
        ((CatalogRail)findViewById(R.id.catalogRail)).bind(catalogRecyclerView);

        bookmarksAdapter = new BookmarksAdapter(bookmark -> {
            readerDrawer.closeDrawer(GravityCompat.START);
            openChapter(bookmark.chapterIndex, 0, bookmark.pageStartOffset);
        });
        bookmarksRecyclerView.setAdapter(bookmarksAdapter);

        notesAdapter = new NotesAdapter(new NotesAdapter.Listener() {
            @Override
            public void onNoteClick(NoteEntity note) {
                readerDrawer.closeDrawer(GravityCompat.START);
                openChapter(note.chapterIndex, 0, note.pageStartOffset);
            }

            @Override
            public void onNoteLongClick(NoteEntity note) {
                showNoteActionDialog(note);
            }
        });
        notesRecyclerView.setAdapter(notesAdapter);

        bookmarksTab.setOnClickListener(v -> showDrawerPage(DRAWER_BOOKMARKS));
        catalogTab.setOnClickListener(v -> showDrawerPage(DRAWER_CATALOG));
        notesTab.setOnClickListener(v -> showDrawerPage(DRAWER_NOTES));
        notesTab.setOnLongClickListener(v -> {
            exportNotes();
            return true;
        });
        showDrawerPage(DRAWER_CATALOG);
    }

    private void setupGestures() {
        ReaderActions.click(scrollView, R.string.accessible_reader_controls, () -> {
            if (textSelectionActive) clearTextSelection();
            else if (!pageAnimating) toggleReaderControls();
        });
        ReaderActions.add(scrollView, R.string.accessible_previous_page, () -> stepForAccessibility(false));
        ReaderActions.add(scrollView, R.string.accessible_next_page, () -> stepForAccessibility(true));
        ViewCompat.enableAccessibleClickableSpanSupport(contentView);
        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (pageAnimating) return true;
                if (openCommentBubbleAtTouch(e)) return true;
                float third = scrollView.getWidth() / 3f;
                if (e.getX() >= third && e.getX() <= third * 2f) {
                    controlsTapped = true;
                    return true;
                }
                if (!isPagedMode() || book == null || currentPages.isEmpty()) return false;
                if (e.getX() < third) previousPage();
                else nextPage();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (!isPagedMode() || e1 == null || e2 == null || book == null || currentPages.isEmpty()) {
                    return false;
                }
                float dx = e2.getX() - e1.getX();
                if (Math.abs(dx) < dp(48) || Math.abs(dx) < Math.abs(e2.getY() - e1.getY())) {
                    return false;
                }
                if (dx < 0) {
                    nextPage();
                } else {
                    previousPage();
                }
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (onlineMode) {
                    Toast.makeText(ReaderActivity.this, "在线阅读暂不保存笔记，请下载到书架后使用", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (pageAnimating || pageDragActive) {
                    return;
                }
                activateTouchedLeaf(e);
                beginTextSelection(e);
            }
        });
        scrollView.setReaderInput(event -> {
            if (textSelectionActive) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) clearTextSelection();
                return ReaderScrollView.Result.CONSUMED;
            }
            if (handlePagedDragTouch(event)) return ReaderScrollView.Result.CONSUMED;
            controlsTapped = false;
            boolean handled = gestureDetector.onTouchEvent(event);
            if (controlsTapped) return ReaderScrollView.Result.CLICK;
            if (isPagedMode() || handled) return ReaderScrollView.Result.CONSUMED;
            return ReaderScrollView.Result.SCROLL;
        });
        scrollView.setOnScrollChangeListener((v,x,y,oldX,oldY) -> {
            if (!leaves.isEmpty() && !adjustingStack && !textSelectionActive) {
                pendingScrollY = -1;
                if (y != oldY) restoredLineOffset = -1;
                followScroll();
                statusHandler.removeCallbacks(settleReading);
                statusHandler.postDelayed(settleReading, 320);
            }
        });
        // The transient copy is drawn above the scroll area only during a page animation.
        pageTransitionView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private void stepForAccessibility(boolean forward) {
        pageCurl.finishSettling();
        if (book == null || pageAnimating || textSelectionActive) return;
        if (!isPagedMode()) {
            scrollView.pageScroll(forward ? View.FOCUS_DOWN : View.FOCUS_UP);
        } else if (!currentPages.isEmpty()) {
            if (forward) nextPage();
            else previousPage();
        }
    }

    private void openCommentBubble(View widget, CommentBubbleTarget target) {
        if (textSelectionActive || pageAnimating || adjustingStack) return;
        for (java.util.Map.Entry<Integer, TextView> entry : leaves.entrySet()) {
            if (entry.getValue() == widget) {
                activateLeaf(entry.getKey());
                break;
            }
        }
        if (widget != contentView) return;
        setReaderControlsVisible(false, true);
        showCommentSheetForRange(target.selectedText, target.start, target.end, false);
    }

    private void setupButtons() {
        TextView backButton = findViewById(R.id.backButton);
        TextView catalogButton = findViewById(R.id.catalogButton);
        TextView settingsButton = findViewById(R.id.settingsButton);

        backButton.setOnClickListener(v -> ReaderMotion.close(this));
        catalogButton.setOnClickListener(v -> showCatalog());
        bookmarkButton.setOnClickListener(v -> toggleBookmark());
        settingsButton.setOnClickListener(v -> showInlineSettingsPanel());
        previousButton.setOnClickListener(v -> {
            if (onlineMode) {
                loadOnlineChapter(onlinePreviousUrl, 1);
                return;
            }
            if (book != null) {
                openChapter(book.currentChapterIndex - 1, 0, OPEN_LAST_PAGE);
            }
        });
        nextButton.setOnClickListener(v -> {
            if (onlineMode) {
                loadOnlineChapter(onlineNextUrl, -1);
                return;
            }
            if (book != null) {
                openChapter(book.currentChapterIndex + 1, 0, 0);
            }
        });
        setReaderControlsVisible(false, false);
    }

    private void setupBrightness() {
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        float currentBrightness = attributes.screenBrightness;
        int progress = currentBrightness >= 0f ? Math.round(currentBrightness * 100f) : 50;
        brightnessSeekBar.setProgress(Math.max(1, Math.min(100, progress)));
        brightnessSeekBar.setOnSeekBarChangeListener(new SimpleSeekListener(progressValue -> {
            WindowManager.LayoutParams params = getWindow().getAttributes();
            params.screenBrightness = Math.max(0.02f, progressValue / 100f);
            getWindow().setAttributes(params);
        }));
    }

    private void loadReader() {
        if (onlineMode) {
            loadOnlineReader();
            return;
        }
        executor.execute(() -> {
            BookEntity loaded = database.bookDao().getById(bookId);
            if (loaded != null && loaded.isRemoteManga()) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    startActivity(com.wjnocal.novelreader.online.MangaReaderActivity.createIntent(this, bookId, -1));
                    finish();
                });
                return;
            }
            book = loaded;
            chapters = database.chapterDao().getForBook(bookId);
            bookmarks = database.bookmarkDao().getForBook(bookId);
            settings = database.readerSettingsDao().get();
            if (settings == null) {
                settings = new ReaderSettingsEntity();
                database.readerSettingsDao().save(settings);
            }
            runOnUiThread(() -> {
                if (book == null || chapters.isEmpty()) {
                    Toast.makeText(this, "书籍不存在或章节为空", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                if (isFinishing() || isDestroyed()) return;
                if ("epub-comic".equals(book.fileType)) {
                    if (book.originalFilePath == null || book.originalFilePath.isEmpty()) {
                        Toast.makeText(this, "漫画原文件缺失，请重新绑定 EPUB", Toast.LENGTH_LONG).show();
                        finish();
                        return;
                    }
                    comicReader = new ComicReaderView(this, book, chapters, page -> {
                        book.currentChapterIndex = page;
                        book.currentPageIndex = 0;
                        book.currentPageStartOffset = 0;
                        saveProgress();
                    });
                    setContentView(comicReader);
                    ReaderMotion.ready(this);
                    hideSystemBars();
                    ReaderChrome.systemIcons(this, 0xff0d0d10);
                    return;
                }
                drawerBookTitle.setText(book.title);
                applyReaderSettings();
                refreshDrawerLists();
                if (restoredChapter >= 0 && restoredChapter < chapters.size()) {
                    book.currentChapterIndex = restoredChapter;
                    book.currentPageStartOffset = restoredOffset;
                    book.scrollY = restoredWidth == contentView.getWidth() ? restoredScroll : 0;
                }
                int chapterIndex = Math.max(0, Math.min(book.currentChapterIndex, chapters.size() - 1));
                openChapter(chapterIndex, book.scrollY, book.currentPageStartOffset);
                refreshDownloadedChapters();
            });
        });
    }

    private boolean hasPendingDownloadChapters() {
        return book != null && book.fileType != null && book.fileType.startsWith("online-")
                && chapters.size() < book.totalChapters;
    }

    private void showPendingDownloadMessage() {
        String message = OnlineDownloadService.isDownloading(bookId)
                ? "下一章还在下载，请稍候再翻页"
                : "后续章节尚未下载，请到在线搜书选择原书源继续下载";
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        refreshDownloadedChapters();
    }

    private void refreshDownloadedChapters() {
        if (onlineMode || book == null || "epub-comic".equals(book.fileType) || isDestroyed() || executor.isShutdown()) return;
        executor.execute(() -> {
            List<ChapterEntity> available = database.chapterDao().getForBook(bookId);
            runOnUiThread(() -> {
                if (isDestroyed() || available.size() <= chapters.size()) return;
                chapters = available;
                book.totalChapters = Math.max(book.totalChapters, available.size());
                // Updating the catalog must not reload the open chapter or move the reading position.
                chaptersAdapter.submitList(chapters, book.currentChapterIndex);
                nextButton.setEnabled(book.currentChapterIndex < Math.max(chapters.size(), book.totalChapters) - 1);
                requestNeighbors();
                updateNovelProgress();
            });
        });
    }

    private void loadOnlineReader() {
        executor.execute(() -> {
            settings = database.readerSettingsDao().get();
            if (settings == null) {
                settings = new ReaderSettingsEntity();
                database.readerSettingsDao().save(settings);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                book = new BookEntity();
                book.title = "在线阅读";
                book.fileType = "online-live";
                book.totalChapters = 1;
                book.currentChapterIndex = 0;
                chapters = new ArrayList<>();
                bookmarks = new ArrayList<>();
                notes = new ArrayList<>();
                drawerBookTitle.setText("在线阅读");
                bookmarksTab.setVisibility(View.GONE);
                bookmarksIndicator.setVisibility(View.GONE);
                notesTab.setVisibility(View.GONE);
                notesIndicator.setVisibility(View.GONE);
                bookmarkButton.setText("网页模式");
                bookmarkButton.setAlpha(.65f);
                bookmarkButton.setEnabled(false);
                applyReaderSettings();
                setupOnlineWebView();
                loadOnlineChapter(onlineCurrentUrl, 0);
            });
        });
    }

    private void setupOnlineWebView() {
        onlineWebView = new WebView(this);
        WebSettings webSettings = onlineWebView.getSettings();
        webSettings.setAllowContentAccess(false);
        webSettings.setAllowFileAccess(false);
        webSettings.setDomStorageEnabled(true);
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        onlineWebView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                if (!request.isForMainFrame()) return false;
                if (!loadingChapter) return true;
                if (WebPages.permits(request.getUrl().toString(), false)) return false;
                onOnlineChapterError("无法载入该章节地址");
                return true;
            }

            @Override public void onReceivedError(WebView view, android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceError error) {
                if (loadingChapter && request.isForMainFrame() && view == onlineWebView) {
                    int code = error.getErrorCode();
                    boolean failed = code == ERROR_HOST_LOOKUP || code == ERROR_CONNECT
                            || code == ERROR_TIMEOUT || code == ERROR_FAILED_SSL_HANDSHAKE;
                    chapterLoadError(request.getUrl().toString(), failed ? SourceAvailability.Check.FAILED
                            : SourceAvailability.Check.UNKNOWN, "章节加载失败，请检查网络或返回重试");
                }
            }

            @Override public void onReceivedHttpError(WebView view, android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceResponse response) {
                if (loadingChapter && request.isForMainFrame() && view == onlineWebView)
                    chapterLoadError(request.getUrl().toString(), SourceAvailability.response(response.getStatusCode()),
                            "站点未能提供此章节（HTTP " + response.getStatusCode() + "）");
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (!loadingChapter || view != onlineWebView) return;
                int generation = chapterRequest;
                view.postDelayed(() -> {
                    if (view != onlineWebView || !loadingChapter || generation != chapterRequest) return;
                    String location = view.getUrl();
                    if (WebPages.permits(location, false) && sameDocument(url, location))
                        extractOnlineChapter(location);
                }, 450L);
            }
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(1, 1);
        params.leftMargin = -2;
        params.topMargin = -2;
        onlineWebView.setAlpha(0.01f);
        root.addView(onlineWebView, params);
    }

    private int chapterRequest;
    private boolean loadingChapter;
    private SourceAvailability.Observation chapterConnection;
    private final Runnable chapterTimeout = () -> {
        if (loadingChapter && onlineWebView != null) {
            chapterLoadError(onlineCurrentUrl, SourceAvailability.Check.FAILED, "读取章节超时，请检查网络或返回重试");
            onlineWebView.stopLoading();
        }
    };

    private void finishChapterRequest() {
        loadingChapter = false;
        chapterConnection = null;
        chapterRequest++;
        statusHandler.removeCallbacks(chapterTimeout);
    }

    private static boolean sameDocument(String a, String b) {
        return a != null && b != null && a.split("#", 2)[0].equals(b.split("#", 2)[0]);
    }

    private void loadOnlineChapter(String url, int direction) {
        String target = url == null ? "" : url.trim();
        if (target.isEmpty()) {
            pageAnimating = false;
            Toast.makeText(this, direction < 0 ? "未识别到下一章" : "未识别到上一章", Toast.LENGTH_SHORT).show();
            return;
        }
        if (onlineWebView == null) {
            pageAnimating = false;
            return;
        }
        boolean permitted = WebPages.permits(target, false);
        onlineWebView.getSettings().setJavaScriptEnabled(permitted);
        if (!permitted) {
            onOnlineChapterError("无法载入该章节地址");
            return;
        }
        finishChapterRequest();
        loadingChapter = true;
        chapterConnection = new SourceAvailability.Observation(this);
        String host = android.net.Uri.parse(target).getHost();
        OnlineBookSource source = chapterSource(target);
        int requestTimeout = source == null ? 0
                : source.chapter.timeoutMillis > 0 ? source.chapter.timeoutMillis : source.crawl.timeoutMillis;
        statusHandler.postDelayed(chapterTimeout, Math.max(20_000, Math.min(30_000, requestTimeout)));
        boolean fanqie = "fanqienovel.com".equals(host) || (host != null && host.endsWith(".fanqienovel.com"));
        // A previous chapter may have used a different browser profile. Null restores the WebView default.
        String profile = source != null && source.desktopBrowser() ? OnlineBookSource.DESKTOP_AGENT : null;
        onlineWebView.getSettings().setUserAgentString(fanqie ? FanqieWeb.DESKTOP_UA : profile);
        onlinePendingDirection = direction;
        pageAnimating = direction != 0;
        onlineCurrentUrl = target;
        setReaderControlsVisible(false, false);
        titleView.setText("正在读取网页...");
        // Keep the current paper in place until a real destination is ready.
        if (direction == 0 || !isPagedMode() || !simulatedTurn()) {
            contentView.setText("正在自动识别章节正文与上下章链接");
        }
        previousButton.setEnabled(false);
        nextButton.setEnabled(false);
        onlineWebView.loadUrl(target);
    }

    private OnlineBookSource chapterSource(String url) {
        try {
            return new OnlineSourceRepository(this).findSourceForUrl(url);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void chapterLoadError(String url, SourceAvailability.Check result, String message) {
        if (chapterConnection != null) {
            OnlineBookSource source = chapterSource(url);
            if (source == null) source = chapterSource(onlineCurrentUrl);
            SourceAvailability.Status status = chapterConnection.finish(source, result);
            if (SourceAvailability.isRestriction(result)) {
                message = SourceAvailability.restrictionLabel(result)
                        + (result == SourceAvailability.Check.RATE_LIMITED ? "，请稍后重试" : "，请打开原网页查看");
            } else if (source != null && result == SourceAvailability.Check.FAILED && status.unavailable()) {
                message = source.name + "：站点暂时不可用，请稍后重试";
            }
        }
        onOnlineChapterError(message);
    }

    private void extractOnlineChapter(String url) {
        OnlineBookSource source = chapterSource(url);
        // Read one result from the current main frame. No page receives a native Java interface.
        int generation = chapterRequest;
        onlineWebView.evaluateJavascript(OnlinePageExtractor.buildScript(source), result -> {
            if (generation != chapterRequest || !loadingChapter || onlineWebView == null
                    || !sameDocument(url, onlineWebView.getUrl())) return;
            try {
                JSONObject data = new JSONObject(result == null ? "null" : result);
                if (data.optBoolean("verification")) {
                    chapterLoadError(url, SourceAvailability.Check.VERIFICATION, "需要网页验证");
                    return;
                }
                if (data.has("error")) {
                    onOnlineChapterError("网页识别失败");
                    return;
                }
                data.put("url", url);
                renderOnlineChapter(data, source);
            } catch (org.json.JSONException invalid) {
                onOnlineChapterError("网页数据解析失败");
            }
        });
    }

    // Some sites put disabled navigation anchors above the real chapter links.
    private String firstChapterLink(org.json.JSONArray candidates) {
        if (candidates == null) return "";
        for (int i = 0; i < candidates.length(); i++) {
            String link = WebPages.chapterLink(candidates.optString(i).trim());
            if (!link.isEmpty() && !sameDocument(onlineCurrentUrl, link)) return link;
        }
        return "";
    }

    private void renderOnlineChapter(JSONObject data, OnlineBookSource source) {
        String notice = OnlinePageExtractor.chapterNotice(source, data);
        if (!notice.isEmpty()) {
            onOnlineChapterError(notice);
            return;
        }
        String content = data.optString("content").trim();
        String title = data.optString("title").trim();
        if (content.length() < 40) {
            onOnlineChapterError("没有识别到足够的正文，请确认当前是章节阅读页");
            return;
        }
        if (chapterConnection != null) chapterConnection.finish(source, SourceAvailability.Check.SUCCESS);
        finishChapterRequest();
        onlineCurrentUrl = data.optString("url", onlineCurrentUrl);
        onlinePreviousUrl = firstChapterLink(data.optJSONArray("previousUrls"));
        onlineNextUrl = firstChapterLink(data.optJSONArray("nextUrls"));
        String bookTitle = data.optString("bookTitle").trim();
        if (!bookTitle.isEmpty()) {
            book.title = bookTitle;
            drawerBookTitle.setText(getString(R.string.reader_online_title, bookTitle));
        }
        OnlineReadingHistory.remember(this, book.title, onlineCurrentUrl);
        if (title.isEmpty()) {
            title = "在线章节";
        }
        ChapterEntity chapter = new ChapterEntity();
        chapter.bookId = -1L;
        chapter.chapterIndex = 0;
        chapter.title = title;
        chapters = new ArrayList<>();
        chapters.add(chapter);
        book.currentChapterIndex = 0;
        book.currentPageIndex = 0;
        book.currentPageStartOffset = restoredChapter >= 0 ? restoredOffset : 0;
        restoredChapter = -1;
        currentChapterTitle = title;
        titleView.setText(title);
        buildCurrentDisplayText(title, content);
        previousButton.setEnabled(!onlinePreviousUrl.isEmpty());
        nextButton.setEnabled(!onlineNextUrl.isEmpty());
        refreshDrawerLists();
        int direction = onlinePendingDirection;
        onlinePendingDirection = 0;
        pageAnimating = false;
        if (isPagedMode()) {
            renderPagedChapter(direction > 0 ? OPEN_LAST_PAGE : book.currentPageStartOffset, direction);
        } else {
            renderScrollChapter(direction > 0 ? Integer.MAX_VALUE : 0, book.currentPageStartOffset);
        }
        updateNovelProgress();
    }

    private void onOnlineChapterError(String message) {
        finishChapterRequest();
        onlinePendingDirection = 0;
        pageAnimating = false;
        titleView.setText("网页识别失败");
        contentView.setText(message);
        previousButton.setEnabled(!onlinePreviousUrl.isEmpty());
        nextButton.setEnabled(!onlineNextUrl.isEmpty());
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void showReaderGuide() {
        if (isFinishing() || isDestroyed() || OnboardingCoachMark.visible(this)) return;
        Step step = tutorialPreview ? OnboardingManager.current(this) : OnboardingManager.deferredReader(this);
        if (step == null || !step.reader()) {
            if (tutorialPreview) finish();
            else setReaderControlsVisible(false, false);
            return;
        }
        if (step == Step.MENU) {
            // The gesture belongs to the viewport, not the scrolling text or the tray it opens.
            setReaderControlsVisible(false, false);
            View center = new View(this);
            root.addView(center, new FrameLayout.LayoutParams(dp(76), dp(52), Gravity.CENTER));
            OnboardingCoachMark.show(this, step, center, () -> {
                root.removeView(center);
                showReaderGuide();
            });
            return;
        }
        setReaderControlsVisible(true, false);
        View target = step == Step.CATALOG ? findViewById(R.id.catalogButton)
                : step == Step.BOOKMARK ? bookmarkButton : findViewById(R.id.settingsButton);
        OnboardingCoachMark.show(this, step, target, this::showReaderGuide);
    }

    private void openChapter(int index, int targetScrollY, int targetPageStartOffset) {
        openChapter(index, targetScrollY, targetPageStartOffset, 0);
    }

    private void openChapter(int index, int targetScrollY, int targetPageStartOffset, int direction) {
        if (pageDragActive || pageCurl.active()) resetPageTransition();
        if (index < 0 || index >= chapters.size()) {
            pageAnimating = false;
            if (index >= chapters.size() && hasPendingDownloadChapters()) showPendingDownloadMessage();
            return;
        }
        clearTextSelection();
        clearCommentBubbles();
        int ticket = ++openVersion;
        ChapterEntity chapter = chapters.get(index);
        executor.execute(() -> {
            try {
                String content = readText(new File(chapter.contentPath));
                runOnUiThread(() -> {
                    if (ticket != openVersion || isDestroyed() || isFinishing()) return;
                    setReaderControlsVisible(false, false);
                    book.scrollY = targetScrollY;
                    book.currentPageStartOffset = targetPageStartOffset == OPEN_LAST_PAGE ? 0 : Math.max(0, targetPageStartOffset);
                    selectLocalChapter(index, displayText(chapter.title, content));
                    if (isPagedMode()) {
                        renderPagedChapter(targetPageStartOffset, direction);
                    } else {
                        renderScrollChapter(targetScrollY, book.currentPageStartOffset);
                    }
                    refreshCatalogSelection();
                    updateBookmarkButton();
                    updateNovelProgress();
                    saveProgress();
                    ReaderMotion.ready(this);
                    OnboardingManager.markReaderOpened(this);
                    if (OnboardingManager.deferredReader(this) != null) showReaderGuide();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    pageAnimating = false;
                    Toast.makeText(this, "章节读取失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void selectLocalChapter(int index, String display) {
        book.currentChapterIndex = index;
        String title = chapters.get(index).title;
        currentChapterTitle = title == null ? "" : title.trim();
        currentTitleLength = currentChapterTitle.length();
        currentDisplayText = display;
        titleView.setText(currentChapterTitle);
        previousButton.setEnabled(index > 0);
        nextButton.setEnabled(index < chapters.size() - 1 || hasPendingDownloadChapters());
    }

    private static String displayText(String chapterTitle, String content) {
        String title = chapterTitle == null ? "" : chapterTitle.trim();
        String body = content == null ? "" : content.trim();
        if (!title.isEmpty() && body.startsWith(title)) body = body.substring(title.length()).trim();
        return title.isEmpty() ? body : title + "\n\n" + body;
    }

    private void buildCurrentDisplayText(String chapterTitle, String content) {
        currentChapterTitle = chapterTitle == null ? "" : chapterTitle.trim();
        currentTitleLength = currentChapterTitle.length();
        currentDisplayText = displayText(chapterTitle, content);
    }

    // Keep a small moving window. Coordinates saved to Room are relative to one chapter,
    // never to the current arrangement of the views above it.
    private LinearLayout readingStack;
    private int windowVersion, openVersion;
    private boolean adjustingStack;
    private int pendingScrollY = -1;
    // A paged anchor can land midway through a wider scroll line. Keep that exact
    // character until a real scroll, even while neighboring chapters are measured.
    private int restoredLineOffset = -1;
    private final java.util.TreeMap<Integer, TextView> leaves = new java.util.TreeMap<>();
    private final java.util.HashSet<Integer> requested = new java.util.HashSet<>();
    private final Runnable settleReading = () -> {
        if (!leaves.isEmpty() && !adjustingStack && !textSelectionActive && !isDestroyed()) {
            followScroll();
            trimWindow();
            saveProgress();
        }
    };

    private void resetWindow() {
        if (pageDragActive || pageCurl.active()) resetPageTransition();
        windowVersion++;
        statusHandler.removeCallbacks(settleReading);
        adjustingStack = false;
        pendingScrollY = -1;
        restoredLineOffset = -1;
        requested.clear();
        leaves.clear();
        if (readingStack.getChildCount() != 1 || readingStack.getChildAt(0) != contentView) {
            readingStack.removeAllViews();
            readingStack.addView(contentView);
        }
        contentView.setTag(null);
    }

    private void renderScrollChapter(int y, int offset) {
        resetWindow();
        resetPageTransition();
        int version = windowVersion;
        renderedTextStartOffset = 0;
        contentView.setText(formatTextSlice(0, currentDisplayText.length()));
        pageIndicator.setVisibility(View.GONE);
        scrollView.setFillViewport(false);
        if (!onlineMode) {
            leaves.put(book.currentChapterIndex, contentView);
            contentView.setTag(currentDisplayText);
        }
        adjustingStack = true;
        beforeDraw(() -> {
            if (version != windowVersion) return;
            Layout layout = contentView.getLayout();
            int line = layout == null || offset <= 0 ? 0 :
                    layout.getLineTop(layout.getLineForOffset(layoutOffset(offset)));
            // Preserve a pixel position only when it still shows the same source line.
            boolean sameLine = layout == null || offset <= 0 || layout.getLineForVertical(y)
                    == layout.getLineForOffset(layoutOffset(offset));
            if (offset > 0 && offset < currentDisplayText.length()) restoredLineOffset = offset;
            restoreScroll(y > 0 && sameLine ? y : line);
        });
        updateNovelProgress();
    }

    private void restoreScroll(int y) {
        int target = contentView.getTop() + y;
        scrollView.scrollTo(0, target);
        adjustingStack = false;
        // Before the next chapter has been measured, ScrollView clamps a short
        // chapter or a position near its end. Retry the relative offset on append.
        boolean awaitingNext = !leaves.isEmpty() && leaves.lastKey() < chapters.size() - 1
                && leaves.lastKey() - book.currentChapterIndex < 2;
        pendingScrollY = awaitingNext && y < contentView.getHeight() && scrollView.getScrollY() < target ? y : -1;
        rememberLine();
        requestNeighbors();
    }

    private void beforeDraw(Runnable task) {
        androidx.core.view.OneShotPreDrawListener.add(scrollView, task);
        scrollView.invalidate();
    }

    private void requestNeighbors() {
        if (leaves.isEmpty() || isDestroyed() || executor.isShutdown()) return;
        int first = leaves.firstKey(), last = leaves.lastKey();
        if (last - book.currentChapterIndex < 2) fetchLeaf(last + 1);
        if (book.currentChapterIndex - first < 2) fetchLeaf(first - 1);
    }

    private void fetchLeaf(int index) {
        if (index < 0 || index >= chapters.size() || !requested.add(index)) return;
        int version = windowVersion;
        ChapterEntity chapter = chapters.get(index);
        executor.execute(() -> {
            try {
                String body = readText(new File(chapter.contentPath));
                runOnUiThread(() -> attachLeaf(version, index, chapter.title, body));
            } catch (Exception error) {
                runOnUiThread(() -> { if (version == windowVersion) requested.remove(index); });
            }
        });
    }

    private void attachLeaf(int version, int index, String title, String body) {
        if (isDestroyed() || version != windowVersion || leaves.isEmpty()) return;
        if (adjustingStack) {
            beforeDraw(() -> attachLeaf(version, index, title, body));
            return;
        }
        requested.remove(index);
        if (index != leaves.firstKey() - 1 && index != leaves.lastKey() + 1) return;
        TextView leaf = tablet ? new ReaderTextView(this, null) : new TextView(this);
        ViewCompat.enableAccessibleClickableSpanSupport(leaf);
        styleBody(leaf);
        String display = displayText(title, body);
        leaf.setTag(display);
        // Format against this chapter's own note and title offsets.
        CharSequence styled = withNeighbor(index, title, display, () -> formatTextSlice(0, display.length()));
        leaf.setText(styled);
        boolean prepend = index < leaves.firstKey();
        leaves.put(index, leaf);
        if (prepend) anchorStack();
        readingStack.addView(leaf, prepend ? 0 : -1, new LinearLayout.LayoutParams(-1, -2));
        scrollView.requestLayout();
        if (prepend) return;
        if (pendingScrollY < 0) {
            requestNeighbors();
        } else {
            adjustingStack = true;
            beforeDraw(() -> {
                if (version == windowVersion) restoreScroll(pendingScrollY);
            });
        }
    }

    private void anchorStack() {
        TextView anchor = contentView;
        int oldTop = anchor.getTop(), version = windowVersion;
        adjustingStack = true;
        beforeDraw(() -> {
            if (version != windowVersion) return;
            scrollView.scrollBy(0, anchor.getTop() - oldTop);
            adjustingStack = false;
            requestNeighbors();
        });
    }

    private void followScroll() {
        if (leaves.isEmpty() || adjustingStack || textSelectionActive) return;
        int mid = scrollView.getScrollY() + contentView.getPaddingTop();
        int index = leaves.firstKey();
        for (java.util.Map.Entry<Integer, TextView> entry : leaves.entrySet()) {
            if (entry.getValue().getHeight() <= 0) continue;
            if (entry.getValue().getTop() > mid) break;
            index = entry.getKey();
        }
        if (!scrollView.canScrollVertically(1) && leaves.lastKey() == chapters.size() - 1
                && scrollView.getScrollY() > 0) index = leaves.lastKey();
        activateLeaf(index);
        rememberLine();
        requestNeighbors();
        updateNovelProgress();
        updateBookmarkButton();
    }

    // A ScrollView fling keeps its own absolute destination. Remove preceding
    // chapters only once it settles, otherwise a fling can skip an entire chapter.
    private void trimWindow() {
        int index = book.currentChapterIndex;
        if (index - leaves.firstKey() > 3) {
            anchorStack();
            while (index - leaves.firstKey() > 3) readingStack.removeView(leaves.pollFirstEntry().getValue());
        }
        while (leaves.lastKey() - index > 3) readingStack.removeView(leaves.pollLastEntry().getValue());
    }

    private void activateLeaf(int index) {
        if (book.currentChapterIndex == index || !leaves.containsKey(index)) return;
        restoredLineOffset = -1;
        contentView.setId(View.NO_ID);
        contentView = leaves.get(index);
        contentView.setId(R.id.chapterContent);
        book.currentChapterIndex = index;
        currentDisplayText = (String) contentView.getTag();
        currentChapterTitle = chapters.get(index).title;
        currentTitleLength = currentChapterTitle == null ? 0 : currentChapterTitle.trim().length();
        titleView.setText(currentChapterTitle);
        previousButton.setEnabled(index > 0);
        nextButton.setEnabled(index + 1 < chapters.size() || hasPendingDownloadChapters());
        refreshCatalogSelection();
    }

    private void activateTouchedLeaf(MotionEvent event) {
        if (leaves.isEmpty() || adjustingStack || textSelectionActive) return;
        int[] at = new int[2];
        readingStack.getLocationOnScreen(at);
        float y = event.getRawY() - at[1];
        for (java.util.Map.Entry<Integer, TextView> entry : leaves.entrySet()) {
            TextView view = entry.getValue();
            if (view.getTop() <= y && y < view.getBottom()) {
                activateLeaf(entry.getKey());
                return;
            }
        }
    }

    private void rememberLine() {
        if (leaves.isEmpty() || adjustingStack || contentView.getLayout() == null) return;
        Layout layout = contentView.getLayout();
        book.scrollY = pendingScrollY >= 0 ? pendingScrollY : Math.max(0, scrollView.getScrollY() - contentView.getTop());
        book.currentPageStartOffset = restoredLineOffset >= 0 ? restoredLineOffset
                : sourceOffset(layout.getText(), layout.getLineStart(layout.getLineForVertical(book.scrollY)));
        book.currentPageIndex = 0;
    }

    private <T> T withNeighbor(int index, String title, String display, java.util.function.Supplier<T> format) {
        String saved = currentDisplayText;
        int length = currentTitleLength;
        try {
            currentDisplayText = display;
            currentTitleLength = title == null ? 0 : title.trim().length();
            stylingChapter = index;
            return format.get();
        } finally {
            stylingChapter = -1;
            currentTitleLength = length;
            currentDisplayText = saved;
        }
    }

    private int stylingChapter = -1;

    private void styleBody(TextView leaf) {
        leaf.setTypeface(contentView.getTypeface());
        leaf.setTextColor(contentView.getCurrentTextColor());
        leaf.setIncludeFontPadding(false);
        leaf.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, contentView.getTextSize());
        leaf.setLineSpacing(0, settings.lineSpacingMultiplier);
        leaf.setBreakStrategy(contentView.getBreakStrategy());
        leaf.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        leaf.setPadding(contentView.getPaddingLeft(), contentView.getPaddingTop(),
                contentView.getPaddingRight(), contentView.getPaddingBottom());
    }

    private void renderPagedChapter(int targetPageStartOffset) {
        renderPagedChapter(targetPageStartOffset, 0);
    }

    private void renderPagedChapter(int targetPageStartOffset, int direction) {
        resetWindow();
        int version = windowVersion;
        scrollView.setFillViewport(true);
        pageIndicator.setVisibility(readerControlsVisible ? View.VISIBLE : View.GONE);
        scrollView.scrollTo(0, 0);
        beforeDraw(() -> {
            if (version != windowVersion || isDestroyed()) return;
            currentPages = paginateChapter();
            int pageIndex = targetPageStartOffset == OPEN_LAST_PAGE
                    ? currentPages.size() - 1
                    : TextPaginator.findPageByOffset(currentPages, targetPageStartOffset);
            renderPage(pageIndex, direction, targetPageStartOffset);
        });
    }

    private List<PageInfo> paginateChapter() {
        int width = contentView.getWidth() - contentView.getPaddingStart() - contentView.getPaddingEnd();
        CharSequence text = formatTextSlice(0, currentDisplayText.length());
        List<PageInfo> pages = TextPaginator.paginate(text, contentView, width, getPagedContentHeight());
        // Inline comment markers take up space but are not part of persisted source offsets.
        if (text.length() != currentDisplayText.length()) {
            List<PageInfo> sourcePages = new ArrayList<>(pages.size());
            int start = 0;
            for (PageInfo page : pages) {
                int end = sourceOffset(text, page.end);
                if (end > start) sourcePages.add(new PageInfo(start, end));
                start = end;
            }
            pages = sourcePages;
        }
        return twoColumns() ? TextPaginator.spreads(pages) : pages;
    }

    private int getPagedContentHeight() {
        int height = scrollView.getHeight() - contentView.getPaddingTop() - contentView.getPaddingBottom();
        height -= getPagedBottomSafetyInset();
        return Math.max(dp(80), height);
    }

    private int getPagedBottomSafetyInset() {
        int statusReserve = Math.max(bottomReserveFor(findViewById(R.id.readerPosition)),
                Math.max(bottomReserveFor(timeView), bottomReserveFor(batteryView))) + dp(6);
        int extraForStatus = Math.max(0, statusReserve - contentView.getPaddingBottom());
        int lineGuard = Math.max(dp(6), Math.round(contentView.getPaint().getFontSpacing() * 0.35f));
        return extraForStatus + lineGuard;
    }

    private int bottomReserveFor(View view) {
        if (view == null || view.getVisibility() == View.GONE) {
            return 0;
        }
        int height = view.getHeight();
        if (height <= 0) {
            view.measure(
                    View.MeasureSpec.makeMeasureSpec(root == null ? 0 : root.getWidth(), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.UNSPECIFIED
            );
            height = view.getMeasuredHeight();
        }
        int bottomMargin = 0;
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            bottomMargin = ((ViewGroup.MarginLayoutParams) params).bottomMargin;
        }
        return height + bottomMargin;
    }

    private void renderPage(int pageIndex, int direction) {
        renderPage(pageIndex, direction, -1);
    }

    private void renderPage(int pageIndex, int direction, int anchor) {
        if (currentPages.isEmpty()) {
            pageAnimating = false;
            return;
        }
        int safeIndex = Math.max(0, Math.min(pageIndex, currentPages.size() - 1));
        PageInfo page = currentPages.get(safeIndex);
        if ((tablet || simulatedTurn()) && !Ink.motionEnabled(this)) direction = 0;
        if (direction != 0) primePageTransition(direction);
        book.currentPageIndex = safeIndex;
        book.currentPageStartOffset = anchor >= page.start && anchor < page.end ? anchor : page.start;
        renderedTextStartOffset = page.start;
        contentView.setText(formatPage(page));
        pageIndicator.setText(getString(R.string.page_count_compact, safeIndex + 1, currentPages.size()));
        pageIndicator.setVisibility(readerControlsVisible ? View.VISIBLE : View.GONE);
        updateBookmarkButton();
        updateNovelProgress();
        if (direction != 0) {
            animatePageTransition(direction);
        } else {
            resetPageTransition();
        }
        saveProgress();
    }

    private CharSequence formatPage(PageInfo page) {
        CharSequence text = formatTextSlice(page.start, page.end);
        if (page.middle > page.start && text instanceof SpannableStringBuilder) {
            int at = layoutOffset(text, page.start, page.middle);
            if (at < text.length()) ((SpannableStringBuilder) text).setSpan(
                    new ReaderTextView.ColumnBreak(), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    private CharSequence formatTextSlice(int start, int end) {
        if (TextUtils.isEmpty(currentDisplayText)) {
            return "";
        }
        int safeStart = Math.max(0, Math.min(start, currentDisplayText.length()));
        int safeEnd = Math.max(safeStart, Math.min(end, currentDisplayText.length()));
        String pageText = currentDisplayText.substring(safeStart, safeEnd);
        SpannableStringBuilder styled = new SpannableStringBuilder(pageText);
        applyTitleStyle(styled, safeStart);
        applyFirstLineIndent(styled, pageText, safeStart);
        applyNoteUnderlines(styled, safeStart, safeEnd);
        if (stylingChapter < 0) applyActiveSelectionHighlight(styled, safeStart, safeEnd);
        appendCommentBubbles(styled, safeStart, safeEnd);
        return styled;
    }

    private void applyTitleStyle(SpannableStringBuilder styled, int sliceStart) {
        if (styled == null || sliceStart != 0 || currentTitleLength <= 0) {
            return;
        }
        int titleEnd = Math.min(currentTitleLength, styled.length());
        styled.setSpan(
                new AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER),
                0,
                titleEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        );
        styled.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, titleEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        styled.setSpan(new RelativeSizeSpan(1.15f), 0, titleEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void applyActiveSelectionHighlight(SpannableStringBuilder styled, int sliceStart, int sliceEnd) {
        if (!textSelectionActive || textSelectionStart < 0 || textSelectionEnd <= textSelectionStart) {
            return;
        }
        int spanStart = Math.max(textSelectionStart, sliceStart) - sliceStart;
        int spanEnd = Math.min(textSelectionEnd, sliceEnd) - sliceStart;
        if (spanEnd > spanStart) {
            styled.setSpan(new BackgroundColorSpan(0x663BAA78), spanStart, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void applyFirstLineIndent(SpannableStringBuilder styled, String pageText, int sliceStart) {
        if (settings == null || TextUtils.isEmpty(pageText)) {
            return;
        }
        int indent = Math.round(contentView.getTextSize() * settings.firstLineIndentEm);
        int gap = dp(Math.round(settings.paragraphSpacingDp));
        styleParagraphs(styled, pageText, sliceStart == 0 || currentDisplayText.charAt(sliceStart - 1) == '\n',
                sliceStart == 0 && currentTitleLength > 0, indent, gap);
    }

    // LeadingMarginSpan.Standard restarts at each paragraph. Share it across
    // consecutive paragraphs with the same indent, keeping all source offsets intact.
    static void styleParagraphs(SpannableStringBuilder styled, String text, boolean firstStartsParagraph,
                                boolean firstIsTitle, int indent, int gap) {
        if (indent <= 0 && gap <= 0) return;
        int runStart = -1;
        for (int start = 0; start < text.length();) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            boolean indented = indent > 0 && end > start && text.charAt(start) != '　'
                    && (start > 0 || (firstStartsParagraph && !firstIsTitle));
            if (indented && runStart < 0) runStart = start;
            if (!indented && runStart >= 0) {
                styled.setSpan(new LeadingMarginSpan.Standard(indent, 0), runStart, start - 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                runStart = -1;
            }
            if (gap > 0 && end < text.length() && end > start) {
                styled.setSpan((android.text.style.LineHeightSpan) (txt, from, to, origin, v, fm) -> {
                    if (to > from && txt.charAt(to - 1) == '\n') {
                        fm.descent += gap;
                        fm.bottom += gap;
                    }
                }, end, end + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            start = end + 1;
        }
        if (runStart >= 0) {
            int end = text.endsWith("\n") ? text.length() - 1 : text.length();
            styled.setSpan(new LeadingMarginSpan.Standard(indent, 0), runStart, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void applyNoteUnderlines(SpannableStringBuilder styled, int sliceStart, int sliceEnd) {
        if (notes == null || notes.isEmpty() || book == null) {
            return;
        }
        for (NoteEntity note : notes) {
            if (note.chapterIndex != (stylingChapter < 0 ? book.currentChapterIndex : stylingChapter)
                    || TextUtils.isEmpty(note.selectedText)
                    || !TextUtils.isEmpty(note.noteText)) {
                continue;
            }
            int noteStart = Math.max(0, note.pageStartOffset);
            int noteEnd = Math.min(currentDisplayText.length(), noteStart + note.selectedText.length());
            if (noteEnd <= sliceStart || noteStart >= sliceEnd) {
                continue;
            }
            int spanStart = Math.max(noteStart, sliceStart) - sliceStart;
            int spanEnd = Math.min(noteEnd, sliceEnd) - sliceStart;
            if (spanEnd > spanStart) {
                styled.setSpan(
                        new ColoredUnderlineSpan(normalizeUnderlineColor(note.color)),
                        spanStart,
                        spanEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                );
            }
        }
    }

    private void appendCommentBubbles(SpannableStringBuilder styled, int sliceStart, int sliceEnd) {
        if (notes == null || notes.isEmpty() || book == null || styled == null) {
            return;
        }
        List<CommentBubbleTarget> targets = collectCommentBubbleTargets(sliceStart, sliceEnd);
        targets.sort((a, b) -> Integer.compare(b.end, a.end));
        for (CommentBubbleTarget target : targets) {
            if (target.end > sliceEnd) {
                continue;
            }
            int localEnd = Math.max(0, Math.min(styled.length(), target.end - sliceStart));
            if (localEnd < 0 || localEnd > styled.length()) {
                continue;
            }
            String marker = " \uFFFC";
            styled.insert(localEnd, marker);
            int spanStart = localEnd + 1;
            int spanEnd = localEnd + marker.length();
            styled.setSpan(new CommentBubbleSpan(target), spanStart, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new android.text.style.ClickableSpan() {
                @Override public void onClick(View widget) {
                    openCommentBubble(widget, target);
                }

                @Override public void updateDrawState(TextPaint paint) {
                    // The replacement span paints the bubble, including its count.
                }
            }, spanStart, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private NoteEntity findNoteAtTouch(TextView textView, MotionEvent event) {
        if (notes == null || notes.isEmpty() || textView.getLayout() == null || book == null) {
            return null;
        }
        int x = Math.round(event.getX()) - textView.getTotalPaddingLeft() + textView.getScrollX();
        int y = Math.round(event.getY()) - textView.getTotalPaddingTop() + textView.getScrollY();
        if (twoColumns()) {
            PointF point = new PointF(x, y);
            if (!ReaderTextView.mapPoint(textView, point)) return null;
            x = Math.round(point.x);
            y = Math.round(point.y);
        }
        if (x < 0 || y < 0) {
            return null;
        }
        Layout layout = textView.getLayout();
        int line = layout.getLineForVertical(y);
        int localOffset = layout.getOffsetForHorizontal(line, x);
        int absoluteOffset = renderedTextStartOffset + sourceOffset(layout.getText(), localOffset);
        for (NoteEntity note : notes) {
            if (note.chapterIndex != (stylingChapter < 0 ? book.currentChapterIndex : stylingChapter) || TextUtils.isEmpty(note.selectedText)) {
                continue;
            }
            int noteStart = Math.max(0, note.pageStartOffset);
            int noteEnd = Math.min(currentDisplayText.length(), noteStart + note.selectedText.length());
            if (absoluteOffset >= noteStart && absoluteOffset <= noteEnd) {
                return note;
            }
        }
        return null;
    }

    private boolean openCommentBubbleAtTouch(MotionEvent event) {
        if (adjustingStack || notes == null || notes.isEmpty()) return false;
        if (leaves.isEmpty()) return hitBubble(contentView, event);
        for (TextView leaf : leaves.values()) {
            if (hitBubble(leaf, event)) return true;
        }
        return false;
    }

    private boolean hitBubble(TextView leaf, MotionEvent event) {
        Layout layout = leaf.getLayout();
        if (layout == null || !(leaf.getText() instanceof Spanned)) return false;
        int[] at = new int[2];
        leaf.getLocationOnScreen(at);
        float x = event.getRawX() - at[0] - leaf.getTotalPaddingLeft() + leaf.getScrollX();
        float y = event.getRawY() - at[1] - leaf.getTotalPaddingTop() + leaf.getScrollY();
        if (twoColumns()) {
            PointF point = new PointF(x, y);
            if (!ReaderTextView.mapPoint(leaf, point)) return false;
            x = point.x;
            y = point.y;
        }
        if (x < 0 || x >= layout.getWidth() || y < 0 || y >= layout.getHeight()) return false;
        int line = layout.getLineForVertical((int) y);
        Spanned text = (Spanned) leaf.getText();
        for (CommentBubbleSpan bubble : text.getSpans(layout.getLineStart(line), layout.getLineEnd(line),
                CommentBubbleSpan.class)) {
            if (!bubble.bounds.contains(x, y)) continue;
            openCommentBubble(leaf, bubble.target);
            return true;
        }
        return false;
    }

    // Inline bubbles add a space and an object character to the Layout only.
    // Persisted positions and selection ranges always refer to the original chapter.
    private static int sourceOffset(CharSequence text, int offset) {
        if (!(text instanceof Spanned)) return offset;
        Spanned styled = (Spanned) text;
        int source = offset;
        for (CommentBubbleSpan bubble : styled.getSpans(0, Math.min(offset + 1, text.length()), CommentBubbleSpan.class)) {
            int start = styled.getSpanStart(bubble) - 1;
            source -= Math.max(0, Math.min(offset, styled.getSpanEnd(bubble)) - start);
        }
        return source;
    }

    private int layoutOffset(int chapterOffset) {
        return layoutOffset(contentView.getText(), renderedTextStartOffset, chapterOffset);
    }

    private int layoutOffset(CharSequence text, int start, int chapterOffset) {
        int local = chapterOffset - start;
        if (text instanceof Spanned) {
            Spanned styled = (Spanned) text;
            for (CommentBubbleSpan bubble : styled.getSpans(0, text.length(), CommentBubbleSpan.class)) {
                if (bubble.target.end < chapterOffset) local += 2;
            }
        }
        return Math.max(0, Math.min(text.length(), local));
    }

    private void beginTextSelection(MotionEvent event) {
        if (TextUtils.isEmpty(currentDisplayText) || contentView.getLayout() == null || book == null) {
            return;
        }
        setReaderControlsVisible(false, true);
        int absoluteOffset = getTextOffsetForTouch(event);
        if (absoluteOffset < 0) {
            return;
        }
        int[] range = expandSelectionAroundOffset(absoluteOffset);
        textSelectionActive = true;
        textSelectionStart = range[0];
        textSelectionEnd = range[1];
        ensureSelectionHandles();
        refreshVisibleText();
        placeSelectionHandles();
        scheduleSelectionMenu();
    }

    private int getTextOffsetForTouch(MotionEvent event) {
        int[] contentLocation = new int[2];
        contentView.getLocationOnScreen(contentLocation);
        float rawX = event.getRawX();
        float rawY = event.getRawY();
        return getTextOffsetForScreenPoint(rawX, rawY);
    }

    private int getTextOffsetForScreenPoint(float rawX, float rawY) {
        Layout layout = contentView.getLayout();
        if (layout == null) {
            return -1;
        }
        int[] contentLocation = new int[2];
        contentView.getLocationOnScreen(contentLocation);
        int x = Math.round(rawX - contentLocation[0]) - contentView.getTotalPaddingLeft() + contentView.getScrollX();
        int y = Math.round(rawY - contentLocation[1]) - contentView.getTotalPaddingTop() + contentView.getScrollY();
        if (twoColumns()) {
            PointF point = new PointF(x, y);
            if (!ReaderTextView.mapPoint(contentView, point)) return -1;
            x = Math.round(point.x);
            y = Math.round(point.y);
        }
        if (x < 0 || y < 0) {
            return -1;
        }
        int line = Math.max(0, Math.min(layout.getLineCount() - 1, layout.getLineForVertical(y)));
        int localOffset = layout.getOffsetForHorizontal(line, x);
        int absoluteOffset = renderedTextStartOffset + sourceOffset(layout.getText(), localOffset);
        int sliceEnd = getRenderedSliceEnd();
        return Math.max(renderedTextStartOffset, Math.min(sliceEnd, absoluteOffset));
    }

    private int[] expandSelectionAroundOffset(int absoluteOffset) {
        int safeOffset = Math.max(0, Math.min(currentDisplayText.length(), absoluteOffset));
        int start = safeOffset;
        int end = safeOffset;
        while (start > 0 && isSelectableChar(currentDisplayText.charAt(start - 1))) {
            start--;
        }
        while (end < currentDisplayText.length() && isSelectableChar(currentDisplayText.charAt(end))) {
            end++;
        }
        if (end <= start) {
            int pageStart = renderedTextStartOffset;
            int pageEnd = getRenderedSliceEnd();
            start = Math.max(pageStart, safeOffset - 4);
            end = Math.min(pageEnd, safeOffset + 8);
        }
        if (end <= start) {
            end = Math.min(currentDisplayText.length(), start + 1);
        }
        return new int[]{start, end};
    }

    private boolean isSelectableChar(char c) {
        int type = Character.getType(c);
        return !Character.isWhitespace(c)
                && type != Character.START_PUNCTUATION
                && type != Character.END_PUNCTUATION
                && type != Character.OTHER_PUNCTUATION
                && type != Character.DASH_PUNCTUATION
                && type != Character.INITIAL_QUOTE_PUNCTUATION
                && type != Character.FINAL_QUOTE_PUNCTUATION;
    }

    private void ensureSelectionHandles() {
        if (selectionStartHandle == null) {
            selectionStartHandle = createSelectionHandle(true);
            root.addView(selectionStartHandle);
        }
        if (selectionEndHandle == null) {
            selectionEndHandle = createSelectionHandle(false);
            root.addView(selectionEndHandle);
        }
        selectionStartHandle.setVisibility(View.VISIBLE);
        selectionEndHandle.setVisibility(View.VISIBLE);
    }

    private View createSelectionHandle(boolean startHandle) {
        View handle = new View(this);
        handle.setBackground(roundedBackground(Ink.FILL, 18, Ink.WHITE, 1));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(22), dp(22));
        handle.setLayoutParams(params);
        handle.setElevation(dp(8));
        handle.setContentDescription(getString(startHandle ? R.string.accessible_selection_start
                : R.string.accessible_selection_end));
        ReaderActions.click(handle, R.string.accessible_selection_menu, this::showSelectionActionsPopup);
        ReaderActions.add(handle, R.string.accessible_selection_backward, () -> stepSelection(startHandle, -1));
        ReaderActions.add(handle, R.string.accessible_selection_forward, () -> stepSelection(startHandle, 1));
        handle.setOnKeyListener((v, key, event) -> {
            if (!textSelectionActive || (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT))
                return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN)
                stepSelection(startHandle, key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            return true;
        });
        handle.setOnTouchListener(new View.OnTouchListener() {
            private final int slop = android.view.ViewConfiguration.get(ReaderActivity.this).getScaledTouchSlop();
            private float x, y;
            private boolean moved;

            @Override public boolean onTouch(View v, MotionEvent event) {
                if (!textSelectionActive) return false;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    x = event.getRawX();
                    y = event.getRawY();
                    moved = false;
                    statusHandler.removeCallbacks(selectionMenuRunnable);
                    dismissSelectionPopups();
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    scheduleSelectionMenu();
                } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                    if (Math.abs(x - event.getRawX()) > slop || Math.abs(y - event.getRawY()) > slop) moved = true;
                    if (moved) {
                        moveSelection(startHandle, getTextOffsetForScreenPoint(event.getRawX(), event.getRawY()));
                        if (action == MotionEvent.ACTION_UP) scheduleSelectionMenu();
                    } else if (action == MotionEvent.ACTION_UP) {
                        v.performClick();
                    }
                }
                return true;
            }
        });
        return handle;
    }

    private void stepSelection(boolean start, int direction) {
        if (!textSelectionActive || TextUtils.isEmpty(currentDisplayText)) return;
        int at = start ? textSelectionStart : textSelectionEnd;
        if (at < 0 || at > currentDisplayText.length()
                || (direction < 0 ? at == 0 : at == currentDisplayText.length())) return;
        int offset = Character.offsetByCodePoints(currentDisplayText, at, direction);
        if (start ? offset >= textSelectionEnd : offset <= textSelectionStart) return;
        statusHandler.removeCallbacks(selectionMenuRunnable);
        dismissSelectionPopups();
        moveSelection(start, offset);
        scheduleSelectionMenu();
    }

    private void moveSelection(boolean start, int offset) {
        if (offset < 0) return;
        if (start) textSelectionStart = Math.min(offset, textSelectionEnd - 1);
        else textSelectionEnd = Math.max(offset, textSelectionStart + 1);
        clampSelectionToRenderedSlice();
        refreshVisibleText();
        placeSelectionHandles();
    }

    private void clampSelectionToRenderedSlice() {
        int sliceStart = renderedTextStartOffset;
        int sliceEnd = getRenderedSliceEnd();
        textSelectionStart = Math.max(sliceStart, Math.min(sliceEnd - 1, textSelectionStart));
        textSelectionEnd = Math.max(textSelectionStart + 1, Math.min(sliceEnd, textSelectionEnd));
    }

    private void placeSelectionHandles() {
        if (!textSelectionActive || selectionStartHandle == null || selectionEndHandle == null) {
            return;
        }
        contentView.post(() -> {
            positionHandle(selectionStartHandle, textSelectionStart, true);
            positionHandle(selectionEndHandle, textSelectionEnd, false);
        });
    }

    private void positionHandle(View handle, int absoluteOffset, boolean startHandle) {
        Layout layout = contentView.getLayout();
        if (layout == null) {
            return;
        }
        int localOffset = layoutOffset(absoluteOffset);
        int line = layout.getLineForOffset(localOffset);
        float x = layout.getPrimaryHorizontal(localOffset);
        int y = startHandle ? layout.getLineTop(line) : layout.getLineBottom(line);
        int shift = verticalShift(layout, line);
        if (shift > 0) {
            x += ((ReaderTextView) contentView).stride();
            y -= shift;
        }
        int[] contentLocation = new int[2];
        int[] rootLocation = new int[2];
        contentView.getLocationOnScreen(contentLocation);
        root.getLocationOnScreen(rootLocation);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) handle.getLayoutParams();
        params.leftMargin = Math.round(contentLocation[0] - rootLocation[0] + contentView.getTotalPaddingLeft() + x - dp(11));
        params.topMargin = Math.round(contentLocation[1] - rootLocation[1] + contentView.getTotalPaddingTop() + y - dp(11));
        handle.setLayoutParams(params);
    }

    private void scheduleSelectionMenu() {
        statusHandler.removeCallbacks(selectionMenuRunnable);
        statusHandler.postDelayed(selectionMenuRunnable, SELECTION_MENU_DELAY_MS);
    }

    private void showSelectionActionsPopup() {
        if (!textSelectionActive || root == null || textSelectionStart < 0 || textSelectionEnd <= textSelectionStart) {
            return;
        }
        dismissSelectionPopups();
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER);
        Ink.pad(bar, 6, 4, 6, 4);
        bar.setBackground(ReaderChrome.tray(this));

        boolean hasMark = hasMarkInSelection();
        TextView mark = createSelectionActionButton(hasMark ? "\u5220\u9664\u6807\u8bb0" : "\u6807\u8bb0");
        TextView copy = createSelectionActionButton("\u590d\u5236");
        TextView comment = createSelectionActionButton("\u8bc4\u8bba");
        mark.setOnClickListener(v -> {
            if (hasMark) {
                deleteMarksInSelection();
            } else {
                showSelectionColorPopup(mark);
            }
        });
        copy.setOnClickListener(v -> copySelectedText());
        comment.setOnClickListener(v -> showCommentSheetForSelection());
        bar.addView(mark);
        bar.addView(copy);
        bar.addView(comment);

        selectionActionsPopup = new PopupWindow(bar, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false);
        selectionActionsPopup.setAnimationStyle(Ink.motionEnabled(this) ? R.style.InkDialogMotion : 0);
        selectionActionsPopup.setOutsideTouchable(false);
        selectionActionsPopup.setClippingEnabled(false);
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] position = selectionMenuPosition(bar.getMeasuredWidth(), bar.getMeasuredHeight());
        selectionActionsPopup.showAtLocation(root, android.view.Gravity.NO_GRAVITY, position[0], position[1]);
        Ink.reveal(bar);
    }

    private TextView createSelectionActionButton(String text) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextColor(0xFFFFFFFF);
        button.setTextSize(15f);
        button.setGravity(android.view.Gravity.CENTER);
        button.setMinWidth(dp(text.length() > 2 ? 88 : 58));
        button.setMinHeight(dp(48));
        Ink.ripple(button);
        button.setTypeface(null, Typeface.BOLD);
        return button;
    }

    private int verticalShift(Layout layout, int line) {
        if (!twoColumns()) return 0;
        int split = ((ReaderTextView) contentView).splitTop();
        return layout.getLineTop(line) >= split ? split : 0;
    }

    private int[] selectionMenuPosition(int menuWidth, int menuHeight) {
        Layout layout = contentView.getLayout();
        int x = Math.max(dp(8), (root.getWidth() - menuWidth) / 2);
        int y = dp(80);
        if (layout != null) {
            int local = layoutOffset(textSelectionStart);
            int line = layout.getLineForOffset(local);
            int[] contentLocation = new int[2];
            int[] rootLocation = new int[2];
            contentView.getLocationOnScreen(contentLocation);
            root.getLocationOnScreen(rootLocation);
            float lineX = layout.getPrimaryHorizontal(local);
            int shift = verticalShift(layout, line);
            if (shift > 0) lineX += ((ReaderTextView) contentView).stride();
            x = Math.round(contentLocation[0] - rootLocation[0] + contentView.getTotalPaddingLeft() + lineX - menuWidth / 2f);
            y = Math.round(contentLocation[1] - rootLocation[1] + contentView.getTotalPaddingTop() + layout.getLineTop(line) - shift - menuHeight - dp(14));
            if (y < dp(12)) {
                y = Math.round(contentLocation[1] - rootLocation[1] + contentView.getTotalPaddingTop() + layout.getLineBottom(line) - shift + dp(14));
            }
        }
        x = Math.max(dp(8), Math.min(root.getWidth() - menuWidth - dp(8), x));
        y = Math.max(dp(8), Math.min(root.getHeight() - menuHeight - dp(8), y));
        return new int[]{x, y};
    }

    private void showSelectionColorPopup(View markButton) {
        if (!textSelectionActive) {
            return;
        }
        if (selectionColorPopup != null) {
            selectionColorPopup.dismiss();
        }
        LinearLayout colors = Ink.row(this);
        Ink.pad(colors, 4, 4, 4, 4);
        colors.setBackground(ReaderChrome.tray(this));
        int[] palette = {NOTE_RED, NOTE_YELLOW, NOTE_BLUE, NOTE_GREEN, NOTE_PINK};
        String[] names = {"红色", "黄色", "蓝色", "绿色", "粉色"};
        for (int i = 0; i < palette.length; i++) {
            int color = palette[i];
            FrameLayout choice = new FrameLayout(this);
            choice.setContentDescription(names[i] + "下划线");
            View stripe = new View(this);
            stripe.setBackground(Ink.shape(this, color, 4));
            choice.addView(stripe, new FrameLayout.LayoutParams(dp(26), dp(7), Gravity.CENTER));
            choice.setOnClickListener(v -> saveSelectionAsMark(color));
            Ink.ripple(choice);
            colors.addView(choice, Ink.size(this, 48, 48));
        }
        int width = Math.min(dp(248), root.getWidth() - dp(16));
        selectionColorPopup = new PopupWindow(colors, width, dp(56), false);
        selectionColorPopup.setAnimationStyle(Ink.motionEnabled(this) ? R.style.InkDialogMotion : 0);
        int[] markLocation = new int[2];
        int[] rootLocation = new int[2];
        markButton.getLocationOnScreen(markLocation);
        root.getLocationOnScreen(rootLocation);
        int x = Math.max(dp(8), Math.min(markLocation[0] - rootLocation[0], root.getWidth() - width - dp(8)));
        int y = markLocation[1] - rootLocation[1] - dp(66);
        if (y < dp(8)) y = markLocation[1] - rootLocation[1] + markButton.getHeight() + dp(10);
        selectionColorPopup.showAtLocation(root, Gravity.NO_GRAVITY, x, y);
        Ink.reveal(colors);
    }

    private void saveSelectionAsMark(int color) {
        saveNoteAtRange(textSelectionStart, textSelectionEnd, "", color);
        clearTextSelection();
    }

    private boolean hasMarkInSelection() {
        return !getMarksInSelection().isEmpty();
    }

    private List<NoteEntity> getMarksInSelection() {
        List<NoteEntity> result = new ArrayList<>();
        if (notes == null || book == null || textSelectionStart < 0 || textSelectionEnd <= textSelectionStart) {
            return result;
        }
        for (NoteEntity note : notes) {
            if (note.chapterIndex != (stylingChapter < 0 ? book.currentChapterIndex : stylingChapter)
                    || TextUtils.isEmpty(note.selectedText)
                    || !TextUtils.isEmpty(note.noteText)) {
                continue;
            }
            int markStart = Math.max(0, note.pageStartOffset);
            int markEnd = Math.min(currentDisplayText.length(), markStart + note.selectedText.length());
            if (markEnd > textSelectionStart && markStart < textSelectionEnd) {
                result.add(note);
            }
        }
        return result;
    }

    private void deleteMarksInSelection() {
        List<NoteEntity> marks = getMarksInSelection();
        if (marks.isEmpty()) {
            clearTextSelection();
            return;
        }
        executor.execute(() -> {
            for (NoteEntity mark : marks) {
                SyncRepository.recordDeletion(this, "note", mark.syncId, System.currentTimeMillis());
                database.noteDao().delete(mark);
            }
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "\u5df2\u5220\u9664\u6807\u8bb0", Toast.LENGTH_SHORT).show();
                clearTextSelection();
                loadNotes();
            });
        });
    }

    private void copySelectedText() {
        String selected = getSelectedText();
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("\u9009\u4e2d\u6587\u672c", selected));
            Toast.makeText(this, "\u5df2\u590d\u5236\u9009\u4e2d\u6587\u672c", Toast.LENGTH_SHORT).show();
        }
        clearTextSelection();
    }

    private void showCommentSheetForSelection() {
        int[] paragraph = paragraphRangeForOffset(textSelectionStart);
        dismissSelectionPopups();
        showCommentSheetForRange(textForRange(paragraph[0], paragraph[1]), paragraph[0], paragraph[1], true);
    }

    private void showCommentSheetForRange(String selected, int start, int end, boolean keepSelection) {
        if (book == null || TextUtils.isEmpty(selected)) return;
        statusHandler.removeCallbacks(settleReading);
        LinearLayout sheet = Ink.column(this);
        Ink.pad(sheet, 16, 4, 16, 6);
        sheet.setMinimumHeight((int) (getResources().getDisplayMetrics().heightPixels * .62f));
        Dialog dialog = Ink.sheetFrame(this, sheet);
        LinearLayout header = Ink.row(this);
        TextView title = Ink.text(this, "", 21, Ink.TEXT, true);
        header.addView(title, Ink.flex());
        TextView close = Ink.text(this, "", 14, Ink.TEXT, false);
        close.setContentDescription("关闭评论");
        close.setCompoundDrawables(Ink.icon(this, 8, Ink.TEXT, 20), null, null, null);
        Ink.pad(close, 14, 0, 14, 0);
        Ink.ripple(close);
        close.setOnClickListener(v -> {
            dialog.dismiss();
            if (keepSelection) clearTextSelection();
        });
        header.addView(close, Ink.size(this, 48, 48));
        sheet.addView(header);

        RecyclerView list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        CommentsAdapter adapter = new CommentsAdapter(start, end, selected);
        list.setAdapter(adapter);
        TextView empty = Ink.text(this, "还没有评论", 15, Ink.MUTED, false);
        empty.setGravity(Gravity.CENTER);
        FrameLayout thread = new FrameLayout(this);
        thread.addView(list);
        thread.addView(empty);
        adapter.onCountChanged = () -> {
            title.setText(getString(R.string.reader_comment_total, adapter.comments.size()));
            empty.setVisibility(adapter.comments.isEmpty() ? View.VISIBLE : View.GONE);
        };
        adapter.onCountChanged.run();
        sheet.addView(thread, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout inputRow = Ink.row(this);
        Ink.pad(inputRow, 0, 8, 0, 0);
        EditText input = noteInput("写下评论", 1);
        input.setMaxLines(3);
        LinearLayout.LayoutParams field = Ink.flex();
        field.setMarginEnd(dp(8));
        inputRow.addView(input, field);
        inputRow.addView(Ink.action(this, "发布", true, v -> {
            String comment = input.getText().toString().trim();
            if (TextUtils.isEmpty(comment)) return;
            insertComment(comment, adapter);
            input.setText("");
            if (keepSelection) clearTextSelection();
        }));
        sheet.addView(inputRow);
        TabletLayout.showEditor(this, dialog);
    }

    private List<NoteEntity> getCommentsForRange(int paragraphStart, int paragraphEnd) {
        List<NoteEntity> comments = new ArrayList<>();
        if (notes == null) {
            return comments;
        }
        for (NoteEntity note : notes) {
            int noteStart = Math.max(0, Math.min(currentDisplayText.length(), note.pageStartOffset));
            if (note.chapterIndex == book.currentChapterIndex
                    && noteStart >= paragraphStart
                    && noteStart < paragraphEnd
                    && !TextUtils.isEmpty(note.noteText)) {
                comments.add(note);
            }
        }
        comments.sort((a, b) -> Long.compare(a.createdAt, b.createdAt));
        return comments;
    }

    private void saveReplyToComment(NoteEntity parent, String reply, CommentsAdapter adapter) {
        if (parent == null || TextUtils.isEmpty(reply)) {
            return;
        }
        // Threads have one reply level. Keep replies to replies visible under the same root.
        long rootId = CommentReply.rootId(parent.id, parent.noteText);
        if (rootId <= 0) return;
        insertComment(CommentReply.encode(rootId, reply), adapter);
    }

    private void insertComment(String noteText, CommentsAdapter adapter) {
        NoteEntity note = new NoteEntity();
        note.bookId = bookId;
        note.chapterIndex = adapter.chapterIndex;
        note.pageIndex = adapter.pageIndex;
        note.pageStartOffset = adapter.paragraphStart;
        note.chapterTitle = adapter.chapterTitle;
        note.selectedText = adapter.paragraphText;
        note.noteText = noteText;
        note.color = 0;
        note.createdAt = System.currentTimeMillis();
        note.updatedAt = note.createdAt;
        note.syncId = UUID.randomUUID().toString();
        executor.execute(() -> {
            long id = database.noteDao().insert(note);
            note.id = id;
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "\u5df2\u53d1\u5e03\u8bc4\u8bba", Toast.LENGTH_SHORT).show();
                adapter.addComment(note);
                loadNotes();
            });
        });
    }

    private String getSelectedText() {
        if (TextUtils.isEmpty(currentDisplayText) || textSelectionStart < 0 || textSelectionEnd <= textSelectionStart) {
            return "";
        }
        return textForRange(textSelectionStart, textSelectionEnd);
    }

    private String textForRange(int startOffset, int endOffset) {
        if (TextUtils.isEmpty(currentDisplayText)) {
            return "";
        }
        int start = Math.max(0, Math.min(currentDisplayText.length(), startOffset));
        int end = Math.max(start, Math.min(currentDisplayText.length(), endOffset));
        return currentDisplayText.substring(start, end);
    }

    private int[] paragraphRangeForOffset(int offset) {
        if (TextUtils.isEmpty(currentDisplayText)) {
            return new int[]{0, 0};
        }
        int safeOffset = Math.max(0, Math.min(currentDisplayText.length(), offset));
        if (safeOffset == currentDisplayText.length() && safeOffset > 0) {
            safeOffset--;
        }
        int start = currentDisplayText.lastIndexOf('\n', safeOffset);
        start = start < 0 ? 0 : start + 1;
        while (start < currentDisplayText.length() && currentDisplayText.charAt(start) == '\n') {
            start++;
        }
        int end = currentDisplayText.indexOf('\n', safeOffset);
        end = end < 0 ? currentDisplayText.length() : end;
        while (end > start && Character.isWhitespace(currentDisplayText.charAt(end - 1))) {
            end--;
        }
        if (end <= start) {
            end = Math.min(currentDisplayText.length(), start + 1);
        }
        return new int[]{start, end};
    }

    private void refreshVisibleText() {
        if (TextUtils.isEmpty(currentDisplayText)) {
            return;
        }
        int sliceStart = isPagedMode() ? renderedTextStartOffset : 0;
        int sliceEnd = getRenderedSliceEnd();
        if (twoColumns() && currentPages != null && book != null
                && book.currentPageIndex >= 0 && book.currentPageIndex < currentPages.size()) {
            contentView.setText(formatPage(currentPages.get(book.currentPageIndex)));
        } else {
            contentView.setText(formatTextSlice(sliceStart, sliceEnd));
        }
        contentView.post(this::renderCommentBubbles);
    }

    private int getRenderedSliceEnd() {
        if (!isPagedMode() || currentPages == null || currentPages.isEmpty() || book == null) {
            return currentDisplayText.length();
        }
        int index = Math.max(0, Math.min(book.currentPageIndex, currentPages.size() - 1));
        return currentPages.get(index).end;
    }

    private void clearTextSelection() {
        boolean hadSelectionUi = textSelectionActive || selectionActionsPopup != null || selectionColorPopup != null;
        statusHandler.removeCallbacks(selectionMenuRunnable);
        dismissSelectionPopups();
        textSelectionActive = false;
        textSelectionStart = -1;
        textSelectionEnd = -1;
        if (selectionStartHandle != null) {
            selectionStartHandle.setVisibility(View.GONE);
        }
        if (selectionEndHandle != null) {
            selectionEndHandle.setVisibility(View.GONE);
        }
        if (hadSelectionUi) {
            refreshVisibleText();
        }
    }

    private void dismissSelectionPopups() {
        if (selectionColorPopup != null) {
            selectionColorPopup.dismiss();
            selectionColorPopup = null;
        }
        if (selectionActionsPopup != null) {
            selectionActionsPopup.dismiss();
            selectionActionsPopup = null;
        }
    }

    private void renderCommentBubbles() {
        // Comment bubbles are inline spans now, so they move with text, scrolling, and page animations.
    }

    private List<CommentBubbleTarget> collectCommentBubbleTargets(int sliceStart, int sliceEnd) {
        List<CommentBubbleTarget> targets = new ArrayList<>();
        for (NoteEntity note : notes) {
            if (note.chapterIndex != (stylingChapter < 0 ? book.currentChapterIndex : stylingChapter) || TextUtils.isEmpty(note.selectedText) || TextUtils.isEmpty(note.noteText)) {
                continue;
            }
            int[] paragraph = paragraphRangeForOffset(note.pageStartOffset);
            int start = paragraph[0];
            int end = paragraph[1];
            if (end <= sliceStart || start >= sliceEnd) {
                continue;
            }
            CommentBubbleTarget target = null;
            for (CommentBubbleTarget existing : targets) {
                if (existing.start == start) {
                    target = existing;
                    break;
                }
            }
            if (target == null) {
                target = new CommentBubbleTarget(start, end, textForRange(start, end));
                targets.add(target);
            }
            target.count++;
        }
        return targets;
    }

    private void addCommentBubble(CommentBubbleTarget target) {
    }

    private void clearCommentBubbles() {
        commentBubbleViews.clear();
    }

    private void nextPage() {
        if (!isPagedMode() || pageAnimating) {
            return;
        }
        setReaderControlsVisible(false, true);
        if (book.currentPageIndex < currentPages.size() - 1) {
            renderPage(book.currentPageIndex + 1, -1);
        } else if (onlineMode) {
            loadOnlineChapter(onlineNextUrl, -1);
        } else if (book.currentChapterIndex < chapters.size() - 1) {
            pageAnimating = true;
            openChapter(book.currentChapterIndex + 1, 0, 0, -1);
        } else {
            if (hasPendingDownloadChapters()) showPendingDownloadMessage();
            else markBookFinished();
        }
    }

    private void markBookFinished() {
        if (onlineMode || book == null || book.finishedAt > 0) {
            return;
        }
        if (hasPendingDownloadChapters()) {
            showPendingDownloadMessage();
            return;
        }
        book.finishedAt = System.currentTimeMillis();
        long finishedAt = book.finishedAt;
        executor.execute(() -> {
            database.bookDao().markFinished(bookId, finishedAt);
            int noteCount = database.noteDao().countForBook(bookId);
            int bookmarkCount = database.bookmarkDao().countForBook(bookId);
            runOnUiThread(() -> showFinishedSummaryDialog(noteCount, bookmarkCount));
        });
    }

    private void showFinishedSummaryDialog(int noteCount, int bookmarkCount) {
        LinearLayout content = readerSheet();
        Dialog dialog = Ink.sheet(this, content);
        TextView title = Ink.text(this, "完读总结", 24, Ink.TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setCompoundDrawables(null, Ink.icon(this, 23, Ink.ACCENT, 32), null, null);
        title.setCompoundDrawablePadding(dp(8));
        content.addView(title);
        TextView subtitle = Ink.text(this, "《" + (book == null ? "" : book.title) + "》已读完", 15, Ink.MUTED, false);
        subtitle.setGravity(Gravity.CENTER);
        Ink.pad(subtitle, 0, 8, 0, 18);
        content.addView(subtitle);
        LinearLayout stats = Ink.row(this);
        stats.setBackground(Ink.card(this, 18));
        Ink.pad(stats, 6, 14, 6, 14);
        stats.addView(finishedStat("章节", chapters.size()), Ink.flex());
        stats.addView(finishedStat("书签", bookmarkCount), Ink.flex());
        stats.addView(finishedStat("笔记", noteCount), Ink.flex());
        content.addView(stats);
        TextView tip = Ink.text(this, "已标记为读完，进度保留在书架中。", 14, Ink.MUTED, false);
        tip.setGravity(Gravity.CENTER);
        Ink.pad(tip, 0, 16, 0, 16);
        content.addView(tip);
        content.addView(Ink.action(this, "知道了", true, v -> dialog.dismiss()));
        dialog.show();
    }

    private LinearLayout finishedStat(String label, int value) {
        LinearLayout stat = Ink.column(this);
        TextView number = Ink.text(this, String.valueOf(value), 20, Ink.ACCENT, true);
        number.setGravity(Gravity.CENTER);
        TextView heading = Ink.text(this, label, 13, Ink.MUTED, false);
        heading.setGravity(Gravity.CENTER);
        stat.addView(number);
        stat.addView(heading);
        return stat;
    }

    private void previousPage() {
        if (!isPagedMode() || pageAnimating) {
            return;
        }
        setReaderControlsVisible(false, true);
        if (book.currentPageIndex > 0) {
            renderPage(book.currentPageIndex - 1, 1);
        } else if (onlineMode) {
            loadOnlineChapter(onlinePreviousUrl, 1);
        } else if (book.currentChapterIndex > 0) {
            pageAnimating = true;
            openChapter(book.currentChapterIndex - 1, 0, OPEN_LAST_PAGE, 1);
        }
    }

    private boolean simulatedTurn() {
        return settings != null && settings.pageTurnMode == 1;
    }

    private boolean handlePagedDragTouch(MotionEvent event) {
        if (!isPagedMode() || settings == null || currentPages == null || currentPages.isEmpty()) {
            return false;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pageCurl.finishSettling();
            ignorePageGesture = pageAnimating || pageDragActive;
            if (ignorePageGesture) return true;
            pageDragStartX = event.getX();
            pageDragStartY = event.getY();
            pageTurnBias = pageDragStartY < scrollView.getHeight() * .4f ? -.85f : .85f;
            pageDragLastDx = 0f;
            contentView.animate().cancel();
            pageTransitionView.animate().cancel();
            return false;
        }
        if (ignorePageGesture) return true;
        if (action == MotionEvent.ACTION_POINTER_DOWN && simulatedTurn()) {
            ignorePageGesture = true;
            if (pageDragActive) finishPageDrag(false);
            else {
                cancelPendingGestureLongPress(event);
                gestureDetector.setIsLongpressEnabled(true);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (pageAnimating && !pageDragActive) {
                return true;
            }
            float dx = event.getX() - pageDragStartX;
            float dy = event.getY() - pageDragStartY;
            if (!pageDragActive) {
                if (Math.abs(dx) < dp(10) || Math.abs(dx) < Math.abs(dy) * (simulatedTurn() ? .8f : 1.15f)) {
                    return false;
                }
                if (!preparePageDrag(dx, event)) {
                    return false;
                }
            }
            updatePageDrag(dx, dy);
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (pageDragActive) {
                if (action == MotionEvent.ACTION_UP && simulatedTurn()) {
                    updatePageDrag(event.getX() - pageDragStartX, event.getY() - pageDragStartY);
                }
                finishPageDrag(action == MotionEvent.ACTION_UP);
                return true;
            }
            return false;
        }
        return pageDragActive;
    }

    private boolean preparePageDrag(float dx, MotionEvent event) {
        if (book == null || currentPages == null || currentPages.isEmpty()) {
            return false;
        }
        int direction = dx < 0 ? -1 : 1;
        int targetIndex = book.currentPageIndex + (direction < 0 ? 1 : -1);
        boolean crossesChapter = targetIndex < 0 || targetIndex >= currentPages.size();
        if (crossesChapter && !simulatedTurn()) return false;
        pageDragActive = true;
        pageAnimating = true;
        pageDragDirection = direction;
        pageDragTargetIndex = crossesChapter ? -1 : targetIndex;
        cancelPendingGestureLongPress(event);
        setReaderControlsVisible(false, true);

        if (crossesChapter) {
            int index = book.currentChapterIndex - direction;
            if (!onlineMode && index >= 0 && index < chapters.size()) prepareChapterPreview(index);
            return true;
        }
        PageInfo targetPage = currentPages.get(targetIndex);
        if (simulatedTurn()) {
            showCurlTarget(formatPage(targetPage));
            return true;
        }
        int offscreen = direction < 0 ? dragWidth() : -dragWidth();
        pageTransitionView.setText(formatPage(targetPage));
        pageTransitionView.setVisibility(View.VISIBLE);
        pageTransitionView.setTranslationX(offscreen);
        return true;
    }

    private void showCurlTarget(CharSequence text) {
        if (!pageCurl.begin(contentView, pageTransitionView, paperColor, twoColumns(),
                pageDragDirection < 0, pageTurnBias)) return;
        pageTransitionView.setText(text);
        pageTransitionView.setBackgroundColor(paperColor);
        pageTransitionView.setVisibility(View.VISIBLE);
        pageCurl.drag(Math.abs(pageDragLastDx), pageTurnBias);
    }

    private void prepareChapterPreview(int index) {
        ChapterEntity chapter = chapters.get(index);
        ChapterPreview preview = new ChapterPreview(index);
        chapterPreview = preview;
        executor.execute(() -> {
            try {
                String display = displayText(chapter.title, readText(new File(chapter.contentPath)));
                runOnUiThread(() -> {
                    if (chapterPreview != preview || isDestroyed() || isFinishing()) return;
                    preview.display = display;
                    CharSequence text = withNeighbor(index, chapter.title, display, () -> {
                        preview.pages = paginateChapter();
                        pageDragTargetIndex = pageDragDirection < 0 ? 0 : preview.pages.size() - 1;
                        return formatPage(preview.pages.get(pageDragTargetIndex));
                    });
                    showCurlTarget(text);
                    if (preview.released) finishPageDrag(true);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (chapterPreview != preview || isDestroyed() || isFinishing()) return;
                    ignorePageGesture = true;
                    resetPageTransition();
                    Toast.makeText(this, "章节读取失败：" + error.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void cancelPendingGestureLongPress(MotionEvent event) {
        if (gestureDetector == null) {
            return;
        }
        gestureDetector.setIsLongpressEnabled(false);
        MotionEvent cancelEvent = MotionEvent.obtain(event);
        cancelEvent.setAction(MotionEvent.ACTION_CANCEL);
        gestureDetector.onTouchEvent(cancelEvent);
        cancelEvent.recycle();
    }

    private void updatePageDrag(float dx, float dy) {
        int width = dragWidth();
        if (width <= 0) {
            return;
        }
        float clampedDx;
        if (pageDragDirection < 0) {
            clampedDx = Math.max(-width, Math.min(0f, dx));
        } else {
            clampedDx = Math.min(width, Math.max(0f, dx));
        }
        pageDragLastDx = clampedDx;
        if (simulatedTurn()) {
            float tilt = 2f * pageDragStartY / Math.max(1, scrollView.getHeight()) - 1f;
            pageTurnBias = tilt - 1.6f * dy / width;
            if (pageCurl.active()) pageCurl.drag(Math.abs(clampedDx), pageTurnBias);
            return;
        }
        float progress = Math.min(1f, Math.abs(clampedDx) / width);
        float oldX = pageDragDirection < 0 ? -progress * width : progress * width;
        float targetX = pageDragDirection < 0 ? width - progress * width : -width + progress * width;
        contentView.setTranslationX(oldX);
        contentView.setAlpha(1f - progress * 0.22f);
        pageTransitionView.setTranslationX(targetX);
        pageTransitionView.setAlpha(0.72f + progress * 0.28f);
    }

    private void finishPageDrag(boolean canComplete) {
        int width = dragWidth();
        float threshold = tablet ? Math.min(dp(72), width / 10f) : width / 10f;
        boolean complete = canComplete && width > 0 && Math.abs(pageDragLastDx) >= threshold;
        if (simulatedTurn()) {
            if (complete && pageDragTargetIndex < 0) {
                if (chapterPreview != null) {
                    // The finger can lift before the adjacent file has arrived.
                    chapterPreview.released = true;
                } else {
                    // Never fetch a web chapter or mark a book finished on a tentative drag.
                    int direction = pageDragDirection;
                    float tilt = pageTurnBias;
                    resetPageTransition();
                    pageTurnBias = tilt;
                    if (direction < 0) nextPage(); else previousPage();
                }
                return;
            }
            pageCurl.settle(complete, true, complete ? this::commitPageDrag : this::resetPageTransition);
            return;
        }
        contentView.animate().cancel();
        pageTransitionView.animate().cancel();
        if (tablet && !Ink.motionEnabled(this)) {
            if (complete) commitPageDrag(); else resetPageTransition();
            return;
        }
        if (complete) {
            float oldEnd = pageDragDirection < 0 ? -width : width;
            PathInterpolator interpolator = new PathInterpolator(0.22f, 0f, 0f, 1f);
            contentView.animate()
                    .translationX(oldEnd)
                    .alpha(0.35f)
                    .setDuration(tablet ? 215 : 180)
                    .setInterpolator(interpolator)
                    .start();
            pageTransitionView.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(tablet ? 215 : 180)
                    .setInterpolator(interpolator)
                    .withEndAction(this::commitPageDrag)
                    .start();
        } else {
            float targetOffscreen = pageDragDirection < 0 ? width : -width;
            PathInterpolator interpolator = new PathInterpolator(0.22f, 0f, 0f, 1f);
            contentView.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(160)
                    .setInterpolator(interpolator)
                    .start();
            pageTransitionView.animate()
                    .translationX(targetOffscreen)
                    .alpha(0.72f)
                    .setDuration(160)
                    .setInterpolator(interpolator)
                    .withEndAction(this::resetPageTransition)
                    .start();
        }
    }

    private void commitPageDrag() {
        if (chapterPreview != null) {
            selectLocalChapter(chapterPreview.index, chapterPreview.display);
            currentPages = chapterPreview.pages;
            refreshCatalogSelection();
        }
        renderPage(pageDragTargetIndex, 0);
    }

    private int dragWidth() {
        if (simulatedTurn()) return Math.max(1, scrollView.getWidth());
        int width = Math.max(contentView.getWidth(), root.getWidth());
        // Move the outer edge of the text offscreen, without sliding an empty margin across it.
        if (tablet) return Math.max(1, width - contentView.getPaddingLeft()) + dp(16);
        return Math.max(1, width) + dp(36);
    }

    private void primePageTransition(int direction) {
        pageAnimating = true;
        if (simulatedTurn()) {
            pageCurl.begin(contentView, contentView, paperColor, twoColumns(), direction < 0, pageTurnBias);
            return;
        }
        contentView.animate().cancel();
        pageTransitionView.animate().cancel();
        pageTransitionView.setText(contentView.getText());
        pageTransitionView.setVisibility(View.VISIBLE);
        contentView.setTranslationX(-direction * dragWidth());
        contentView.setAlpha(.58f);
    }

    private void animatePageTransition(int direction) {
        if (simulatedTurn()) {
            pageCurl.settle(true, false, this::resetPageTransition);
            return;
        }
        PathInterpolator interpolator = new PathInterpolator(.22f, 0f, 0f, 1f);
        pageTransitionView.animate()
                .translationX(direction * dragWidth())
                .alpha(.35f)
                .setDuration(tablet ? 305 : 280)
                .setInterpolator(interpolator)
                .start();
        contentView.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(tablet ? 305 : 280)
                .setInterpolator(interpolator)
                .withEndAction(this::resetPageTransition)
                .start();
    }

    private void resetPageTransition() {
        pageAnimating = false;
        pageCurl.clear();
        pageTurnBias = .85f;
        pageTransitionView.setBackground(null);
        contentView.animate().cancel();
        pageTransitionView.animate().cancel();
        contentView.setTranslationX(0f);
        contentView.setAlpha(1f);
        pageTransitionView.setVisibility(View.GONE);
        pageTransitionView.setTranslationX(0f);
        pageTransitionView.setAlpha(1f);
        clearCommentBubbles();
        pageDragActive = false;
        pageDragDirection = 0;
        pageDragTargetIndex = -1;
        chapterPreview = null;
        pageDragLastDx = 0f;
        if (gestureDetector != null) {
            gestureDetector.setIsLongpressEnabled(true);
        }
    }

    private void toggleReaderControls() {
        if (settingsPanelVisible) {
            setReaderControlsVisible(false, true);
        } else {
            setReaderControlsVisible(!readerControlsVisible, true);
        }
    }

    private void setReaderControlsVisible(boolean visible, boolean animate) {
        readerControlsVisible = visible;
        if (!visible && settingsPanelVisible) {
            settingsPanelVisible = false;
            setChapterSplitOptionsVisible(false, false);
        }
        if (visible) pageIndicator.setVisibility(isPagedMode() ? View.VISIBLE : View.GONE);
        ReaderChrome.visibility(toolbar, visible, -20, animate);
        ReaderChrome.visibility(chapterNav, visible && !settingsPanelVisible, 24, animate);
        if (settingsPanel != null) ReaderChrome.visibility(settingsPanel, visible && settingsPanelVisible, 32, animate);
    }

    private long lastShelfRead;
    private void saveProgress() {
        if (onlineMode || book == null) {
            return;
        }
        if (comicReader != null || isPagedMode()) {
            book.scrollY = 0;
        } else {
            rememberLine();
        }
        book.updatedAt = System.currentTimeMillis();
        book.syncUpdatedAt = book.updatedAt;
        int chapterIndex = book.currentChapterIndex;
        int scrollY = book.scrollY;
        int pageIndex = book.currentPageIndex;
        int pageStartOffset = book.currentPageStartOffset;
        long updatedAt = book.updatedAt;
        // A new reader session always wins, even when quickly alternating between two books.
        if (!book.isComic() && !TextUtils.isEmpty(currentDisplayText)
                && (lastShelfRead == 0 || updatedAt - lastShelfRead >= 15000)) {
            book.novelChapterFraction = visibleChapterFraction();
            com.wjnocal.novelreader.ShelfReading.read(this, book, updatedAt);
            lastShelfRead = updatedAt;
        }
        executor.execute(() -> {
            database.bookDao().updateReadingProgress(bookId, chapterIndex, scrollY, pageIndex, pageStartOffset, updatedAt);
            SyncRepository.requestAutomatic(this);
        });
    }

    private void saveReadingSessionTime() {
        if (readingSessionStartMillis <= 0L || readingStatsPrefs == null) {
            return;
        }
        long elapsed = Math.max(0L, System.currentTimeMillis() - readingSessionStartMillis);
        if (elapsed > 0L) {
            long total = readingStatsPrefs.getLong(KEY_TOTAL_READING_MILLIS, 0L) + elapsed;
            readingStatsPrefs.edit().putLong(KEY_TOTAL_READING_MILLIS, total).apply();
            saveDailyReading(elapsed);
        }
        readingSessionStartMillis = 0L;
    }

    private void saveDailyReading(long elapsed) {
        executor.execute(() -> {
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            DailyReadingEntity entity = database.dailyReadingDao().getByDate(today);
            if (entity == null) {
                entity = new DailyReadingEntity();
                entity.date = today;
            }
            entity.readingMillis += elapsed;
            database.dailyReadingDao().save(entity);
            SyncRepository.recordReadingEvent(this, today, elapsed);
        });
    }

    private void showCatalog() {
        setReaderControlsVisible(false, true);
        refreshDrawerLists();
        showDrawerPage(DRAWER_CATALOG);
        readerDrawer.openDrawer(GravityCompat.START);
    }

    private void showDrawerPage(int page) {
        boolean changed = currentDrawerPage != page;
        currentDrawerPage = page;
        boolean bookmarksPage = page == DRAWER_BOOKMARKS;
        boolean notesPage = page == DRAWER_NOTES;
        boolean catalogPage = page == DRAWER_CATALOG;
        bookmarksRecyclerView.setVisibility(bookmarksPage && !bookmarks.isEmpty() ? View.VISIBLE : View.GONE);
        notesRecyclerView.setVisibility(notesPage && !notes.isEmpty() ? View.VISIBLE : View.GONE);
        emptyBookmarksView.setVisibility((bookmarksPage && bookmarks.isEmpty()) || (notesPage && notes.isEmpty()) ? View.VISIBLE : View.GONE);
        findViewById(R.id.catalogPane).setVisibility(catalogPage ? View.VISIBLE : View.GONE);
        emptyBookmarksView.setText(notesPage ? "还没有笔记" : "还没有书签");
        emptyBookmarksView.setCompoundDrawables(null, Ink.icon(this, notesPage ? 22 : 11, Ink.MUTED, 32), null, null);
        emptyBookmarksView.setCompoundDrawablePadding(dp(12));
        bookmarksTab.setSelected(bookmarksPage);
        catalogTab.setSelected(catalogPage);
        notesTab.setSelected(notesPage);
        bookmarksTab.setTextColor(bookmarksPage ? Ink.ACCENT : Ink.MUTED);
        catalogTab.setTextColor(catalogPage ? Ink.ACCENT : Ink.MUTED);
        notesTab.setTextColor(notesPage ? Ink.ACCENT : Ink.MUTED);
        bookmarksTab.setTypeface(null, bookmarksPage ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        catalogTab.setTypeface(null, catalogPage ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        notesTab.setTypeface(null, notesPage ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        bookmarksIndicator.setVisibility(bookmarksPage ? View.VISIBLE : View.INVISIBLE);
        catalogIndicator.setVisibility(catalogPage ? View.VISIBLE : View.INVISIBLE);
        notesIndicator.setVisibility(notesPage ? View.VISIBLE : View.INVISIBLE);
        if (changed && readerDrawer.isDrawerOpen(GravityCompat.START)) {
            View pane = catalogPage ? findViewById(R.id.catalogPane)
                    : notesPage ? notesRecyclerView : bookmarksRecyclerView;
            Ink.reveal(pane.getVisibility() == View.VISIBLE ? pane : emptyBookmarksView);
        }
    }

    // Bookmarks and notes belong to the whole book. Reloading notes whenever a
    // chapter becomes active rebuilt the scroll window and cancelled its pending save.
    private void refreshCatalogSelection() {
        if (chaptersAdapter == null) return;
        int index = book == null ? 0 : book.currentChapterIndex;
        chaptersAdapter.selectChapter(index);
        catalogRecyclerView.scrollToPosition(index);
    }

    private void refreshDrawerLists() {
        chaptersAdapter.submitList(chapters, book == null ? 0 : book.currentChapterIndex);
        catalogRecyclerView.scrollToPosition(book == null ? 0 : book.currentChapterIndex);
        if (onlineMode) {
            bookmarks = new ArrayList<>();
            notes = new ArrayList<>();
            if (bookmarksAdapter != null) bookmarksAdapter.submitList(bookmarks);
            if (notesAdapter != null) notesAdapter.submitList(notes);
            showDrawerPage(DRAWER_CATALOG);
            return;
        }
        loadBookmarks();
        loadNotes(false);
    }

    private void loadBookmarks() {
        executor.execute(() -> {
            List<BookmarkEntity> loaded = database.bookmarkDao().getForBook(bookId);
            runOnUiThread(() -> {
                bookmarks = loaded;
                bookmarksAdapter.submitList(bookmarks);
                updateBookmarkButton();
                if (currentDrawerPage == DRAWER_BOOKMARKS) {
                    showDrawerPage(DRAWER_BOOKMARKS);
                }
            });
        });
    }

    private void loadNotes() {
        loadNotes(true);
    }

    private void loadNotes(boolean edited) {
        executor.execute(() -> {
            List<NoteEntity> loaded = database.noteDao().getForBook(bookId);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                boolean changed = edited || loaded.size() != notes.size();
                for (int i = 0; !changed && i < loaded.size(); i++) {
                    NoteEntity old = notes.get(i), fresh = loaded.get(i);
                    changed = old.id != fresh.id || old.updatedAt != fresh.updatedAt;
                }
                notes = loaded;
                notesAdapter.submitList(notes);
                if (changed && !TextUtils.isEmpty(currentDisplayText)) {
                    if (isPagedMode()) {
                        renderPagedChapter(book.currentPageStartOffset);
                    } else {
                        saveProgress();
                        renderScrollChapter(book.scrollY, book.currentPageStartOffset);
                    }
                }
                if (currentDrawerPage == DRAWER_NOTES) {
                    showDrawerPage(DRAWER_NOTES);
                }
            });
        });
    }

    private void showAddNoteDialog() {
        if (book == null || TextUtils.isEmpty(currentDisplayText)) {
            return;
        }
        int pageStart = book.currentPageStartOffset;
        String selectedText = buildBookmarkSummary(pageStart);
        showNoteEditorDialog(null, selectedText);
    }

    private LinearLayout readerSheet() {
        LinearLayout body = Ink.column(this);
        Ink.pad(body, 18, 10, 18, 8);
        return body;
    }

    private EditText noteInput(String hint, int lines) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextSize(16);
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        input.setGravity(lines > 1 ? Gravity.TOP : Gravity.CENTER_VERTICAL);
        input.setMinLines(tablet ? Math.min(2, lines) : lines);
        if (tablet) {
            input.setMaxLines(Math.max(3, lines));
            input.setImeOptions(input.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        }
        input.setSingleLine(false);
        input.setMinimumHeight(dp(48));
        input.setBackground(Ink.card(this, 14));
        Ink.pad(input, 14, 12, 14, 12);
        return input;
    }

    private void showTextEditor(Dialog dialog, LinearLayout content, TextView cancel, TextView save) {
        LinearLayout actions = Ink.actionRow(cancel, save);
        if (tablet) TabletLayout.editorFrame(dialog, content, actions);
        else content.addView(actions);
        TabletLayout.showEditor(this, dialog);
    }

    private void addNoteHeading(LinearLayout content, TextView title, TextView quote) {
        if (!tablet) {
            content.addView(title);
            return;
        }
        // Long excerpts can push the editor below the fold at large font scales.
        // Limit only the preview, keeping the original selection for storage.
        int previewLines = getResources().getConfiguration().fontScale > 1.5f ? 2 : 3;
        quote.setMaxLines(previewLines);
        quote.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout header = Ink.row(this);
        header.addView(title, Ink.flex());
        TextView toggle = Ink.text(this, "展开原文", 14, Ink.ACCENT, true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setMinHeight(dp(48));
        Ink.pad(toggle, 8, 0, 8, 0);
        Ink.ripple(toggle);
        toggle.setVisibility(View.GONE);
        header.addView(toggle, Ink.size(this, -2, -2));
        content.addView(header);
        quote.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            Layout layout = quote.getLayout();
            if (quote.getMaxLines() != previewLines || layout == null) return;
            int last = layout.getLineCount() - 1;
            boolean clipped = last >= 0 && layout.getEllipsisCount(last) > 0;
            toggle.setVisibility(clipped ? View.VISIBLE : View.GONE);
        });
        toggle.setOnClickListener(v -> {
            boolean expand = quote.getMaxLines() == previewLines;
            quote.setMaxLines(expand ? Integer.MAX_VALUE : previewLines);
            toggle.setText(expand ? "收起原文" : "展开原文");
        });
    }

    private void showNoteEditorDialog(NoteEntity editingNote, String selectedText) {
        LinearLayout content = readerSheet();
        Dialog dialog = tablet ? Ink.floating(this, false) : Ink.sheet(this, content);
        TextView heading = Ink.text(this, editingNote == null ? "添加笔记" : "编辑笔记", 22, Ink.TEXT, true);
        TextView quote = Ink.text(this, selectedText, 15, Ink.TEXT, false);
        addNoteHeading(content, heading, quote);
        quote.setLineSpacing(dp(3), 1);
        quote.setBackground(Ink.shape(this, Ink.SOFT, 14));
        Ink.pad(quote, 14, 12, 14, 12);
        LinearLayout.LayoutParams quoteParams = Ink.size(this, -1, -2);
        quoteParams.setMargins(0, dp(12), 0, dp(12));
        content.addView(quote, quoteParams);
        String original = editingNote == null ? null : editingNote.noteText;
        boolean reply = CommentReply.parentId(original) > 0;
        EditText input = noteInput(reply ? "写下你的回复" : "写下想法，也可以留空只保存划线", 4);
        if (editingNote != null) {
            input.setText(CommentReply.body(original));
            input.setSelection(input.getText().length());
        }
        content.addView(input);
        TextView label = Ink.text(this, "原文下划线颜色", 14, Ink.MUTED, false);
        Ink.pad(label, 0, 14, 0, 8);
        content.addView(label);
        int[] selectedColor = {editingNote == null ? NOTE_YELLOW : editingNote.color};
        int[] palette = {NOTE_YELLOW, NOTE_GREEN, NOTE_BLUE, NOTE_RED, NOTE_PINK};
        String[] names = {"黄", "绿", "蓝", "红", "粉"};
        LinearLayout colors = Ink.row(this);
        Ink.pad(colors, 0, 0, 0, 14);
        Runnable markChoice = () -> {
            for (int i = 0; i < palette.length; i++) {
                TextView choice = (TextView) colors.getChildAt(i);
                boolean selected = normalizeUnderlineColor(selectedColor[0]) == normalizeUnderlineColor(palette[i]);
                choice.setSelected(selected);
                choice.setText(selected ? "✓" : names[i]);
                choice.setBackground(roundedBackground(palette[i], 14, Ink.TEXT, selected ? 2 : 0));
            }
        };
        for (int i = 0; i < palette.length; i++) {
            int color = palette[i];
            TextView choice = Ink.text(this, "", 16, 0xff17171b, true);
            choice.setGravity(Gravity.CENTER);
            choice.setContentDescription(names[i] + "色");
            choice.setMinHeight(dp(48));
            choice.setOnClickListener(v -> {
                selectedColor[0] = color;
                markChoice.run();
            });
            Ink.ripple(choice);
            LinearLayout.LayoutParams params = Ink.flex();
            if (i > 0) params.setMarginStart(dp(6));
            colors.addView(choice, params);
        }
        markChoice.run();
        content.addView(colors);
        TextView cancel = Ink.action(this, "取消", false, v -> dialog.dismiss());
        TextView save = Ink.action(this, "保存", true, v -> {
            String inputText = input.getText().toString();
            if (reply && inputText.trim().isEmpty()) {
                input.setError("请输入回复内容");
                return;
            }
            String text = CommentReply.edited(original, inputText);
            dialog.dismiss();
            if (editingNote == null) saveNote(selectedText, text, selectedColor[0]);
            else updateNote(editingNote, text, selectedColor[0]);
        });
        showTextEditor(dialog, content, cancel, save);
    }

    private void showNoteActionDialog(NoteEntity note) {
        LinearLayout content = readerSheet();
        Dialog dialog = Ink.sheet(this, content);
        content.addView(Ink.text(this, "笔记操作", 22, Ink.TEXT, true));
        content.addView(noteAction(dialog, "编辑", () -> showNoteEditorDialog(note, note.selectedText)));
        content.addView(noteAction(dialog, "复制", () -> copyNote(note)));
        content.addView(noteAction(dialog, "导出本书笔记", this::exportNotes));
        content.addView(noteAction(dialog, "删除", () -> confirmDelete("删除这条笔记？", () -> deleteNote(note))));
        dialog.show();
    }

    private void confirmDelete(String title, Runnable action) {
        Ink.alert(this).setTitle(title).setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> action.run()).show();
    }

    private TextView noteAction(Dialog dialog, String text, Runnable action) {
        TextView option = Ink.text(this, text, 16, "删除".equals(text) ? Ink.danger() : Ink.TEXT, false);
        option.setMinHeight(dp(52));
        Ink.pad(option, 6, 8, 6, 8);
        Ink.ripple(option);
        option.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        return option;
    }

    private GradientDrawable roundedBackground(int color, int radiusDp, int strokeColor, int strokeWidthDp) {
        GradientDrawable drawable = Ink.shape(this, color, radiusDp);
        if (strokeWidthDp > 0) drawable.setStroke(dp(strokeWidthDp), strokeColor);
        return drawable;
    }

    private void saveNote(String selectedText, String noteText, int color) {
        if (book == null) {
            return;
        }
        int start = book.currentPageStartOffset;
        int end = Math.min(currentDisplayText.length(), start + (selectedText == null ? 0 : selectedText.length()));
        saveNoteAtRange(start, end, noteText, color);
    }

    private void saveNoteAtRange(int startOffset, int endOffset, String noteText, int color) {
        if (book == null) {
            return;
        }
        int safeStart = Math.max(0, Math.min(currentDisplayText.length(), startOffset));
        int safeEnd = Math.max(safeStart, Math.min(currentDisplayText.length(), endOffset));
        if (safeEnd <= safeStart) {
            return;
        }
        String selectedText = currentDisplayText.substring(safeStart, safeEnd);
        NoteEntity note = new NoteEntity();
        note.bookId = bookId;
        note.chapterIndex = book.currentChapterIndex;
        note.pageIndex = isPagedMode() && currentPages != null && !currentPages.isEmpty()
                ? TextPaginator.findPageByOffset(currentPages, safeStart)
                : 0;
        note.pageStartOffset = safeStart;
        note.chapterTitle = currentChapterTitle;
        note.selectedText = selectedText;
        note.noteText = noteText;
        note.color = color;
        note.createdAt = System.currentTimeMillis();
        note.updatedAt = note.createdAt;
        note.syncId = UUID.randomUUID().toString();
        executor.execute(() -> {
            database.noteDao().insert(note);
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, TextUtils.isEmpty(noteText) ? "\u5df2\u6dfb\u52a0\u6807\u8bb0" : "\u5df2\u53d1\u5e03\u8bc4\u8bba", Toast.LENGTH_SHORT).show();
                loadNotes();
            });
        });
    }

    private void updateNote(NoteEntity note, String noteText, int color) {
        updateNote(note, noteText, color, null);
    }

    private void updateNote(NoteEntity note, String noteText, int color, Runnable onDone) {
        note.noteText = noteText;
        note.color = color;
        note.updatedAt = System.currentTimeMillis();
        executor.execute(() -> {
            database.noteDao().update(note);
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "已更新笔记", Toast.LENGTH_SHORT).show();
                loadNotes();
                if (onDone != null) {
                    onDone.run();
                }
            });
        });
    }

    private void deleteNote(NoteEntity note) {
        executor.execute(() -> {
            SyncRepository.recordDeletion(this, "note", note.syncId, System.currentTimeMillis());
            database.noteDao().delete(note);
            runOnUiThread(() -> {
                Toast.makeText(this, "已删除笔记", Toast.LENGTH_SHORT).show();
                loadNotes();
            });
        });
    }

    private void copyNote(NoteEntity note) {
        String text = (note.selectedText == null ? "" : note.selectedText)
                + (TextUtils.isEmpty(note.noteText) ? "" : "\n" + note.noteText);
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("阅读笔记", text.trim()));
            Toast.makeText(this, "已复制笔记", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportNotes() {
        executor.execute(() -> {
            List<NoteEntity> loaded = database.noteDao().getForBook(bookId);
            String markdown = buildNotesMarkdown(loaded);
            pendingNotesExportText = markdown;
            runOnUiThread(() -> notesExportLauncher.launch((book == null ? "阅读笔记" : book.title) + "-笔记.md"));
        });
    }

    private String buildNotesMarkdown(List<NoteEntity> source) {
        StringBuilder builder = new StringBuilder();
        builder.append("# ").append(book == null ? "阅读笔记" : book.title).append(" 笔记\n\n");
        int lastChapter = Integer.MIN_VALUE;
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        for (NoteEntity note : source) {
            if (note.chapterIndex != lastChapter) {
                builder.append("## ").append(TextUtils.isEmpty(note.chapterTitle) ? "第 " + (note.chapterIndex + 1) + " 章" : note.chapterTitle).append("\n\n");
                lastChapter = note.chapterIndex;
            }
            builder.append("- 时间：").append(format.format(new Date(note.createdAt))).append("\n");
            builder.append("  摘录：").append(note.selectedText == null ? "" : note.selectedText.replace("\n", " ")).append("\n");
            if (!TextUtils.isEmpty(note.noteText)) {
                builder.append("  笔记：").append(note.noteText.replace("\n", " ")).append("\n");
            }
            builder.append("\n");
        }
        if (source.isEmpty()) {
            builder.append("暂无笔记\n");
        }
        return builder.toString();
    }

    private void writeNotesExportToUri(Uri uri) {
        if (uri == null || pendingNotesExportText == null) {
            return;
        }
        try (OutputStream output = getContentResolver().openOutputStream(uri)) {
            if (output == null) {
                throw new IllegalArgumentException("无法创建导出文件");
            }
            output.write(pendingNotesExportText.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "笔记已导出", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            pendingNotesExportText = null;
        }
    }

    private void toggleBookmark() {
        if (onlineMode) {
            Toast.makeText(this, "在线阅读不保存书签，可先下载到书架", Toast.LENGTH_SHORT).show();
            return;
        }
        if (book == null) {
            return;
        }
        int chapterIndex = book.currentChapterIndex;
        int pageStart = bookmarkOffset();
        int pageIndex = isPagedMode() ? book.currentPageIndex : 0;
        executor.execute(() -> {
            BookmarkEntity existing = database.bookmarkDao().getAtPage(bookId, chapterIndex, pageStart);
            if (existing == null) {
                BookmarkEntity bookmark = new BookmarkEntity();
                bookmark.bookId = bookId;
                bookmark.chapterIndex = chapterIndex;
                bookmark.pageIndex = pageIndex;
                bookmark.pageStartOffset = pageStart;
                bookmark.chapterTitle = currentChapterTitle;
                bookmark.summary = buildBookmarkSummary(pageStart);
                bookmark.createdAt = System.currentTimeMillis();
                bookmark.updatedAt = bookmark.createdAt;
                bookmark.syncId = UUID.randomUUID().toString();
                database.bookmarkDao().insert(bookmark);
                SyncRepository.requestAutomatic(this);
                runOnUiThread(() -> Toast.makeText(this, "已添加书签", Toast.LENGTH_SHORT).show());
            } else {
                SyncRepository.recordDeletion(this, "bookmark", existing.syncId, System.currentTimeMillis());
                database.bookmarkDao().delete(existing);
                runOnUiThread(() -> Toast.makeText(this, "已取消书签", Toast.LENGTH_SHORT).show());
            }
            loadBookmarks();
        });
    }

    private String buildBookmarkSummary(int startOffset) {
        if (TextUtils.isEmpty(currentDisplayText)) {
            return "";
        }
        int start = Math.max(0, Math.min(startOffset, currentDisplayText.length()));
        int end = Math.min(currentDisplayText.length(), start + 80);
        return currentDisplayText.substring(start, end).replace('\n', ' ').trim();
    }

    // A bookmark can be inside the new page after resizing. Toggle that same bookmark.
    private int bookmarkOffset() {
        if (!isPagedMode()) return book.currentPageStartOffset;
        int end = getRenderedSliceEnd();
        for (BookmarkEntity bookmark : bookmarks) {
            if (bookmark.chapterIndex == book.currentChapterIndex
                    && bookmark.pageStartOffset >= renderedTextStartOffset && bookmark.pageStartOffset < end) {
                return bookmark.pageStartOffset;
            }
        }
        return renderedTextStartOffset;
    }

    private void updateBookmarkButton() {
        if (bookmarkButton == null || book == null) {
            return;
        }
        int pageStart = bookmarkOffset();
        boolean bookmarked = false;
        for (BookmarkEntity bookmark : bookmarks) {
            if (bookmark.chapterIndex == book.currentChapterIndex && bookmark.pageStartOffset == pageStart) {
                bookmarked = true;
                break;
            }
        }
        bookmarkButton.setText(bookmarked ? "已收藏" : "收藏");
        if (bookmarkButton.isSelected() != bookmarked) navAction(bookmarkButton, bookmarked ? 23 : 11, bookmarked);
    }

    private float visibleChapterFraction() {
        if (isPagedMode()) {
            return currentPages == null || currentPages.isEmpty() ? 0f
                    : Math.min(1f, (book.currentPageIndex + 1f) / currentPages.size());
        }
        return contentView.getHeight() <= 0 ? 0f
                : Math.min(1f, (book.scrollY + scrollView.getHeight()) / (float) contentView.getHeight());
    }

    private void updateNovelProgress() {
        if (novelProgressBar == null || book == null || chapters.isEmpty()) {
            return;
        }
        int total = Math.max(chapters.size(), book.totalChapters);
        boolean paged = isPagedMode() && currentPages != null && !currentPages.isEmpty();
        float progress = (book.currentChapterIndex + visibleChapterFraction()) / total;
        TextView position = findViewById(R.id.readerPosition);
        if (comicReader == null) {
            String detail = paged
                    ? getString(R.string.page_count_progress, book.currentPageIndex + 1, currentPages.size())
                    : getString(R.string.reader_percentage, Math.round(progress * 100));
            position.setText(getString(R.string.reader_current_position, currentChapterTitle, detail));
        }
        novelProgressBar.setProgress(Math.max(0, Math.min(10000, Math.round(progress * 10000f))));
    }

    // At large font sizes the clock and battery can each exceed the fixed 68 dp inset.
    private void fitPositionBetweenIndicators(TextView position) {
        ViewGroup.MarginLayoutParams clock = (ViewGroup.MarginLayoutParams) timeView.getLayoutParams();
        ViewGroup.MarginLayoutParams charge = (ViewGroup.MarginLayoutParams) batteryView.getLayoutParams();
        int used = Math.max(clock.getMarginStart() + timeView.getWidth(),
                charge.getMarginEnd() + batteryView.getWidth());
        int inset = Math.max(dp(68), used + dp(8));
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) position.getLayoutParams();
        if (params.getMarginStart() == inset && params.getMarginEnd() == inset) return;
        params.setMarginStart(inset);
        params.setMarginEnd(inset);
        position.setLayoutParams(params);
    }

    private void updateReaderStatus() {
        if (timeView != null) {
            timeView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        }
        if (batteryView != null) {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int level = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) {
                batteryView.setText(getString(R.string.reader_percentage, Math.round(level * 100f / scale)));
            } else {
                batteryView.setText("--%");
            }
        }
    }

    private static void tintSlider(SeekBar slider, ColorStateList accent, ColorStateList track) {
        slider.setProgressTintList(accent);
        slider.setThumbTintList(accent);
        slider.setProgressBackgroundTintList(track);
    }

    // Most reading sessions never open the controls. Inflate and wire the panel just once.
    private void ensureSettingsPanel() {
        if (settingsPanel != null) return;
        android.view.ViewStub stub = findViewById(R.id.readerSettingsStub);
        settingsPanel = (LinearLayout) stub.inflate();
        settingsPanel.setClickable(true);
        textSizeSeekBar = findViewById(R.id.textSizeSeekBar);
        lineSpacingSeekBar = findViewById(R.id.lineSpacingSeekBar);
        paragraphSpacingSeekBar = findViewById(R.id.paragraphSpacingSeekBar);
        firstLineIndentSeekBar = findViewById(R.id.firstLineIndentSeekBar);
        pageMarginSeekBar = findViewById(R.id.pageMarginSeekBar);
        textSizeLabel = findViewById(R.id.textSizeLabel);
        lineSpacingLabel = findViewById(R.id.lineSpacingLabel);
        paragraphSpacingLabel = findViewById(R.id.paragraphSpacingLabel);
        firstLineIndentLabel = findViewById(R.id.firstLineIndentLabel);
        pageMarginLabel = findViewById(R.id.pageMarginLabel);
        pagedModeButton = findViewById(R.id.pagedModeButton);
        scrollModeButton = findViewById(R.id.scrollModeButton);
        systemFontButton = findViewById(R.id.systemFontButton);
        serifFontButton = findViewById(R.id.serifFontButton);
        monoFontButton = findViewById(R.id.monoFontButton);
        slideTurnButton = findViewById(R.id.slideTurnButton);
        simulatedTurnButton = findViewById(R.id.simulatedTurnButton);
        chapterSplitLabel = findViewById(R.id.chapterSplitLabel);
        chapterSplitButton = findViewById(R.id.chapterSplitButton);
        chapterSplitOptions = findViewById(R.id.chapterSplitOptions);
        chapterSplitDefaultOption = findViewById(R.id.chapterSplitDefaultOption);
        chapterSplitChineseOption = findViewById(R.id.chapterSplitChineseOption);
        chapterSplitArabicOption = findViewById(R.id.chapterSplitArabicOption);
        chapterSplitMarkOption = findViewById(R.id.chapterSplitMarkOption);
        chapterSplitChapterOption = findViewById(R.id.chapterSplitChapterOption);
        chapterSplitSectionOption = findViewById(R.id.chapterSplitSectionOption);
        chapterSplitVolumeOption = findViewById(R.id.chapterSplitVolumeOption);
        chapterSplitPrologueOption = findViewById(R.id.chapterSplitPrologueOption);
        lightThemeButton = findViewById(R.id.lightThemeButton);
        darkThemeButton = findViewById(R.id.darkThemeButton);
        eyeThemeButton = findViewById(R.id.eyeThemeButton);
        paperThemeButton = findViewById(R.id.paperThemeButton);
        grayThemeButton = findViewById(R.id.grayThemeButton);
        greenThemeButton = findViewById(R.id.greenThemeButton);
        settingsDoneButton = findViewById(R.id.settingsDoneButton);
        GradientDrawable sheet = Ink.shape(this, Ink.PANEL, 0);
        float radius = dp(24);
        sheet.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        settingsPanel.setBackground(sheet);
        settingsPanel.getLayoutParams().height = Math.min(dp(520),
                (int) (getResources().getDisplayMetrics().heightPixels * .72f));

        if (tablet) {
            ScrollView scroll = findViewById(R.id.readerSettingsScroll);
            LinearLayout body = (LinearLayout) scroll.getChildAt(0);
            body.addView(getLayoutInflater().inflate(R.layout.reader_tablet_columns, body, false), 1);
            widthButtons = new TextView[]{findViewById(R.id.widthStandard), findViewById(R.id.widthCompact),
                    findViewById(R.id.widthFull), findViewById(R.id.widthDouble)};
            for (int i = 0; i < widthButtons.length; i++) {
                int choice = i;
                widthButtons[i].setOnClickListener(v -> chooseWidth(choice));
            }
            resizeReaderControls(scrollView.getWidth(), scrollView.getHeight());
        }
        settingsDoneButton.setBackground(Ink.shape(this, Ink.LIGHT_ACCENT, 14));
        settingsDoneButton.setTextColor(Ink.PANEL);
        Ink.ripple(settingsDoneButton);
        serifFontButton.setTypeface(Typeface.SERIF);
        monoFontButton.setTypeface(Typeface.MONOSPACE);
        chapterSplitOptions.setBackground(Ink.shape(this, Ink.PANEL_CONTROL, 14));
        option(chapterSplitButton, false);
        updateSplitArrow();
        if (onlineMode) {
            chapterSplitLabel.setVisibility(View.GONE);
            chapterSplitButton.setVisibility(View.GONE);
        }
        ColorStateList accent = ColorStateList.valueOf(Ink.LIGHT_ACCENT);
        ColorStateList track = ColorStateList.valueOf(0x42ffffff);
        for (SeekBar slider : new SeekBar[]{textSizeSeekBar, lineSpacingSeekBar, paragraphSpacingSeekBar,
                firstLineIndentSeekBar, pageMarginSeekBar}) {
            tintSlider(slider, accent, track);
        }
        pagedModeButton.setOnClickListener(v -> switchReadMode(MODE_PAGED));
        scrollModeButton.setOnClickListener(v -> switchReadMode(MODE_SCROLL));
        chapterSplitButton.setOnClickListener(v -> toggleChapterSplitOptions());
        chapterSplitDefaultOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_DEFAULT));
        chapterSplitChineseOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_CHINESE_CHAPTER));
        chapterSplitArabicOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_ARABIC_CHAPTER));
        chapterSplitMarkOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_ARABIC_MARK));
        chapterSplitChapterOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_CHAPTER_ARABIC));
        chapterSplitSectionOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_CHINESE_SECTION));
        chapterSplitVolumeOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_CHINESE_VOLUME));
        chapterSplitPrologueOption.setOnClickListener(v -> selectChapterSplitMode(TxtParser.SPLIT_PROLOGUE));
        lightThemeButton.setOnClickListener(v -> switchTheme(0));
        darkThemeButton.setOnClickListener(v -> switchTheme(1));
        eyeThemeButton.setOnClickListener(v -> switchTheme(2));
        paperThemeButton.setOnClickListener(v -> switchTheme(3));
        grayThemeButton.setOnClickListener(v -> switchTheme(4));
        greenThemeButton.setOnClickListener(v -> switchTheme(5));
        systemFontButton.setOnClickListener(v -> switchFontMode(0));
        serifFontButton.setOnClickListener(v -> switchFontMode(1));
        monoFontButton.setOnClickListener(v -> switchFontMode(2));
        slideTurnButton.setOnClickListener(v -> switchPageTurnMode(0));
        simulatedTurnButton.setOnClickListener(v -> switchPageTurnMode(1));
        settingsDoneButton.setOnClickListener(v -> hideInlineSettingsPanel());
        textSizeSeekBar.setOnSeekBarChangeListener(new SimpleSeekListener(progress -> {
            settings.textSizeSp = 14f + progress;
            updateSettingsPanelValues();
            applyReaderSettings();
            rerenderCurrentChapterKeepingOffset();
        }));
        lineSpacingSeekBar.setOnSeekBarChangeListener(new SimpleSeekListener(progress -> {
            settings.lineSpacingMultiplier = 1.2f + progress / 10f;
            updateSettingsPanelValues();
            applyReaderSettings();
            rerenderCurrentChapterKeepingOffset();
        }));
        paragraphSpacingSeekBar.setOnSeekBarChangeListener(new SimpleSeekListener(progress -> {
            settings.paragraphSpacingDp = progress;
            updateSettingsPanelValues();
            applyReaderSettings();
            rerenderCurrentChapterKeepingOffset();
        }));
        firstLineIndentSeekBar.setOnSeekBarChangeListener(new SimpleSeekListener(progress -> {
            settings.firstLineIndentEm = progress;
            updateSettingsPanelValues();
            rerenderCurrentChapterKeepingOffset();
        }));
        pageMarginSeekBar.setOnSeekBarChangeListener(new SimpleSeekListener(progress -> {
            settings.pageMarginDp = 12 + progress;
            updateSettingsPanelValues();
            applyReaderSettings();
            rerenderCurrentChapterKeepingOffset();
        }));
        ViewCompat.requestApplyInsets(root);
    }

    private void showInlineSettingsPanel() {
        if (settings == null) {
            return;
        }
        ensureSettingsPanel();
        updateSettingsPanelValues();
        settingsPanelVisible = true;
        readerControlsVisible = true;
        ReaderChrome.visibility(toolbar, true, -20, false);
        ReaderChrome.visibility(chapterNav, false, 24, false);
        ReaderChrome.visibility(settingsPanel, true, 32, true);
    }

    private void hideInlineSettingsPanel() {
        saveSettings();
        setChapterSplitOptionsVisible(false, false);
        settingsPanelVisible = false;
        setReaderControlsVisible(readerControlsVisible, true);
    }

    private void updateSettingsPanelValues() {
        if (settings == null || settingsPanel == null) {
            return;
        }
        if (widthButtons != null) {
            for (int i = 0; i < widthButtons.length; i++) option(widthButtons[i], preferredWidth == i);
        }
        textSizeLabel.setText(getString(R.string.reader_setting_text_size, Math.round(settings.textSizeSp)));
        textSizeSeekBar.setProgress(Math.max(0, Math.min(16, Math.round(settings.textSizeSp) - 14)));
        lineSpacingLabel.setText(getString(R.string.reader_setting_line_spacing, settings.lineSpacingMultiplier));
        lineSpacingSeekBar.setProgress(Math.max(0, Math.min(10, Math.round((settings.lineSpacingMultiplier - 1.2f) * 10f))));
        paragraphSpacingLabel.setText(getString(R.string.reader_setting_paragraph_spacing, Math.round(settings.paragraphSpacingDp)));
        paragraphSpacingSeekBar.setProgress(Math.max(0, Math.min(12, Math.round(settings.paragraphSpacingDp))));
        firstLineIndentLabel.setText(getString(R.string.reader_setting_indent, Math.round(settings.firstLineIndentEm)));
        firstLineIndentSeekBar.setProgress(Math.max(0, Math.min(4, Math.round(settings.firstLineIndentEm))));
        pageMarginLabel.setText(getString(R.string.reader_setting_margin, settings.pageMarginDp));
        pageMarginSeekBar.setProgress(Math.max(0, Math.min(28, settings.pageMarginDp - 12)));
        boolean txtBook = book != null && "txt".equalsIgnoreCase(book.fileType);
        chapterSplitLabel.setText(txtBook ? "选择分章关键词" : "选择分章关键词（仅 TXT）");
        chapterSplitButton.setText(txtBook ? TxtParser.labelForMode(book.chapterSplitMode) : "EPUB 使用内置目录");
        chapterSplitButton.setEnabled(txtBook);
        chapterSplitButton.setAlpha(txtBook ? 1f : 0.45f);
        updateChapterSplitOptionStyles();
        if (!txtBook) {
            setChapterSplitOptionsVisible(false, false);
        }
        option(pagedModeButton, settings.readMode == MODE_PAGED);
        option(scrollModeButton, settings.readMode == MODE_SCROLL);
        paperOption(lightThemeButton, 0, R.color.reader_bg_light, R.color.reader_text_light);
        paperOption(darkThemeButton, 1, R.color.reader_bg_dark, R.color.reader_text_dark);
        paperOption(eyeThemeButton, 2, R.color.reader_bg_eye, R.color.reader_text_eye);
        paperOption(paperThemeButton, 3, R.color.reader_bg_paper, R.color.reader_text_paper);
        paperOption(grayThemeButton, 4, R.color.reader_bg_gray, R.color.reader_text_gray);
        paperOption(greenThemeButton, 5, R.color.reader_bg_green, R.color.reader_text_green);
        option(systemFontButton, settings.fontMode == 0);
        option(serifFontButton, settings.fontMode == 1);
        option(monoFontButton, settings.fontMode == 2);
        option(slideTurnButton, settings.pageTurnMode == 0);
        option(simulatedTurnButton, settings.pageTurnMode == 1);
    }

    private void option(TextView button, boolean selected) {
        if (button.getBackground() != null && button.isSelected() == selected) return;
        button.setBackground(Ink.shape(this, selected ? Ink.LIGHT_ACCENT : Ink.PANEL_CONTROL, 14));
        button.setTextColor(selected ? Ink.PANEL : Ink.WHITE);
        button.setSelected(selected);
        Ink.ripple(button);
    }

    private void paperOption(TextView button, int mode, int paper, int text) {
        boolean selected = settings.themeMode == mode;
        if (button.getBackground() != null && button.isSelected() == selected) return;
        int color = getColor(text);
        GradientDrawable sample = Ink.shape(this, getColor(paper), 14);
        sample.setStroke(dp(selected ? 2 : 1), selected ? color : 0x33ffffff);
        button.setBackground(sample);
        button.setTextColor(color);
        button.setSelected(selected);
        button.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        Ink.pad(button,8,0,8,0);
        button.setCompoundDrawablePadding(dp(3));
        button.setCompoundDrawables(selected ? Ink.icon(this, 23, color, 16) : null, null, null, null);
        Ink.ripple(button);
    }

    private void toggleChapterSplitOptions() {
        if (book == null || !"txt".equalsIgnoreCase(book.fileType)) {
            Toast.makeText(this, "只有 TXT 书籍可以选择分章关键词", Toast.LENGTH_SHORT).show();
            return;
        }
        setChapterSplitOptionsVisible(!chapterSplitOptionsVisible, true);
    }

    private void selectChapterSplitMode(int mode) {
        setChapterSplitOptionsVisible(false, true);
        if (book == null || mode == book.chapterSplitMode) return;
        Ink.alert(this).setTitle("重新分章？")
                .setMessage("按“" + TxtParser.labelForMode(mode) + "”重新分章会清除本书书签，阅读进度也会回到第一章。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重新分章", (dialog, which) -> changeChapterSplitMode(mode)).show();
    }

    private void updateSplitArrow() {
        chapterSplitButton.setCompoundDrawables(null, null,
                Ink.icon(this, chapterSplitOptionsVisible ? 8 : 14, Ink.LIGHT_ACCENT, 18), null);
    }

    private void setChapterSplitOptionsVisible(boolean visible, boolean animate) {
        if (chapterSplitOptionsVisible == visible) return;
        chapterSplitOptionsVisible = visible;
        updateSplitArrow();
        if (visible) {
            updateChapterSplitOptionStyles();
            // Keep all eight choices inside the scrolling panel, even in landscape.
            androidx.core.view.OneShotPreDrawListener.add(chapterSplitOptions, () -> {
                if (!chapterSplitOptionsVisible) return;
                ScrollView scroll = findViewById(R.id.readerSettingsScroll);
                int y = chapterSplitButton.getTop();
                if (animate && Ink.motionEnabled(this)) scroll.smoothScrollTo(0, y);
                else scroll.scrollTo(0, y);
            });
        }
        ReaderChrome.visibility(chapterSplitOptions, visible, -8, animate);
    }

    private void updateChapterSplitOptionStyles() {
        if (book == null) {
            return;
        }
        updateChapterSplitOption(chapterSplitDefaultOption, TxtParser.SPLIT_DEFAULT);
        updateChapterSplitOption(chapterSplitChineseOption, TxtParser.SPLIT_CHINESE_CHAPTER);
        updateChapterSplitOption(chapterSplitArabicOption, TxtParser.SPLIT_ARABIC_CHAPTER);
        updateChapterSplitOption(chapterSplitMarkOption, TxtParser.SPLIT_ARABIC_MARK);
        updateChapterSplitOption(chapterSplitChapterOption, TxtParser.SPLIT_CHAPTER_ARABIC);
        updateChapterSplitOption(chapterSplitSectionOption, TxtParser.SPLIT_CHINESE_SECTION);
        updateChapterSplitOption(chapterSplitVolumeOption, TxtParser.SPLIT_CHINESE_VOLUME);
        updateChapterSplitOption(chapterSplitPrologueOption, TxtParser.SPLIT_PROLOGUE);
    }

    private void updateChapterSplitOption(TextView option, int mode) {
        if (option == null) return;
        boolean selected = book.chapterSplitMode == mode;
        if (option.getBackground() != null && option.isSelected() == selected && option.length() > 0) return;
        String label = TxtParser.labelForMode(mode);
        option.setText(selected ? getString(R.string.reader_split_selected, label) : label);
        option.setSelected(selected);
        option.setBackground(Ink.shape(this, selected ? Ink.LIGHT_ACCENT : Ink.PANEL_CONTROL, 12));
        option.setTextColor(selected ? Ink.PANEL : Ink.WHITE);
        Ink.ripple(option);
    }

    private void changeChapterSplitMode(int mode) {
        if (book == null || mode == book.chapterSplitMode) {
            return;
        }
        Toast.makeText(this, "正在重新分章...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                ParsedBook parsedBook = new TxtParser().parse(new File(book.originalFilePath), book.title, mode);
                List<File> oldChapterDirs = new ArrayList<>();
                for (ChapterEntity chapter : chapters) {
                    if (chapter.contentPath != null) {
                        File parent = new File(chapter.contentPath).getParentFile();
                        if (parent != null && !oldChapterDirs.contains(parent)) {
                            oldChapterDirs.add(parent);
                        }
                    }
                }
                File chaptersDir = new File(book.storageDirPath, "chapters_" + System.currentTimeMillis());
                ensureDir(chaptersDir);

                List<ChapterEntity> newChapters = new ArrayList<>();
                for (int i = 0; i < parsedBook.chapters.size(); i++) {
                    ParsedChapter parsedChapter = parsedBook.chapters.get(i);
                    File chapterFile = new File(chaptersDir, String.format(Locale.US, "%04d.txt", i));
                    writeText(chapterFile, parsedChapter.content);

                    ChapterEntity chapter = new ChapterEntity();
                    chapter.bookId = bookId;
                    chapter.chapterIndex = i;
                    chapter.title = parsedChapter.title;
                    chapter.contentPath = chapterFile.getAbsolutePath();
                    newChapters.add(chapter);
                }

                database.bookmarkDao().deleteForBook(bookId);
                for (BookmarkEntity bookmark : bookmarks) {
                    SyncRepository.recordDeletion(this, "bookmark", bookmark.syncId, System.currentTimeMillis());
                }
                database.chapterDao().deleteForBook(bookId);
                database.chapterDao().insertAll(newChapters);
                for (File oldChapterDir : oldChapterDirs) {
                    deleteRecursively(oldChapterDir);
                }

                book.chapterSplitMode = mode;
                book.totalChapters = newChapters.size();
                book.currentChapterIndex = 0;
                book.scrollY = 0;
                book.currentPageIndex = 0;
                book.currentPageStartOffset = 0;
                book.updatedAt = System.currentTimeMillis();
                book.syncUpdatedAt = book.updatedAt;
                book.syncContentHash = "";
                database.bookDao().update(book);
                SyncRepository.requestAutomatic(this);

                chapters = database.chapterDao().getForBook(bookId);
                bookmarks = new ArrayList<>();
                runOnUiThread(() -> {
                    updateSettingsPanelValues();
                    refreshDrawerLists();
                    openChapter(0, 0, 0);
                    Toast.makeText(this, "已按“" + TxtParser.labelForMode(mode) + "”重新分章", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "重新分章失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void switchTheme(int themeMode) {
        settings.themeMode = themeMode;
        updateSettingsPanelValues();
        applyReaderSettings();
        saveSettings();
    }

    private void switchReadMode(int mode) {
        if (settings.readMode == mode || book == null) return;
        rememberLine();
        settings.readMode = mode;
        if (tablet) applyReaderSettings();
        updateSettingsPanelValues();
        saveSettings();
        if (mode == MODE_PAGED) {
            renderPagedChapter(book.currentPageStartOffset);
        } else {
            renderScrollChapter(0, book.currentPageStartOffset);
        }
    }

    private void switchFontMode(int mode) {
        settings.fontMode = mode;
        updateSettingsPanelValues();
        applyReaderSettings();
        rerenderCurrentChapterKeepingOffset();
        saveSettings();
    }

    private void switchPageTurnMode(int mode) {
        settings.pageTurnMode = mode;
        updateSettingsPanelValues();
        saveSettings();
    }

    private void rerenderCurrentChapterKeepingOffset() {
        if (TextUtils.isEmpty(currentDisplayText)) {
            return;
        }
        if (isPagedMode()) {
            renderPagedChapter(book.currentPageStartOffset);
        } else {
            renderScrollChapter(0, book.currentPageStartOffset);
        }
    }

    private void chooseWidth(int mode) {
        if (book == null || settings == null) return;
        rememberLine();
        preferredWidth = mode;
        getSharedPreferences("tablet_display", MODE_PRIVATE).edit().putInt("novel_width", mode).apply();
        if (mode == DOUBLE && !twoColumns()) {
            Toast.makeText(this, R.string.reading_width_hint, Toast.LENGTH_SHORT).show();
        }
        updateSettingsPanelValues();
        applyReaderSettings();
        rerenderCurrentChapterKeepingOffset();
    }

    private boolean twoColumns() {
        return tablet && preferredWidth == DOUBLE && isPagedMode() && scrollView.getWidth() >= dp(840);
    }

    private void applyReaderSettings() {
        if (settings == null) {
            return;
        }
        int background;
        int text;
        switch (effectiveThemeMode()) {
            case 1:
                background = ContextCompat.getColor(this, R.color.reader_bg_dark);
                text = ContextCompat.getColor(this, R.color.reader_text_dark);
                break;
            case 2:
                background = ContextCompat.getColor(this, R.color.reader_bg_eye);
                text = ContextCompat.getColor(this, R.color.reader_text_eye);
                break;
            case 3:
                background = ContextCompat.getColor(this, R.color.reader_bg_paper);
                text = ContextCompat.getColor(this, R.color.reader_text_paper);
                break;
            case 4:
                background = ContextCompat.getColor(this, R.color.reader_bg_gray);
                text = ContextCompat.getColor(this, R.color.reader_text_gray);
                break;
            case 5:
                background = ContextCompat.getColor(this, R.color.reader_bg_green);
                text = ContextCompat.getColor(this, R.color.reader_text_green);
                break;
            default:
                background = ContextCompat.getColor(this, R.color.reader_bg_light);
                text = ContextCompat.getColor(this, R.color.reader_text_light);
                break;
        }
        paperColor = background;
        root.setBackgroundColor(background);
        TextView position = findViewById(R.id.readerPosition);
        position.setTextColor(text);position.setAlpha(.68f);
        titleView.setTextColor(Ink.WHITE);
        contentView.setTextColor(text);
        pageTransitionView.setTextColor(text);
        pageIndicator.setTextColor(0xFFEEEEF2);
        timeView.setTextColor(text);
        batteryView.setTextColor(text);
        Typeface typeface;
        if (settings.fontMode == 1) {
            typeface = Typeface.SERIF;
        } else if (settings.fontMode == 2) {
            typeface = Typeface.MONOSPACE;
        } else {
            typeface = Typeface.DEFAULT;
        }
        int horizontalPadding = dp(settings.pageMarginDp);
        int stride = 0;
        if (tablet) {
            int viewport = scrollView.getWidth();
            int limit = twoColumns() ? 1320 : preferredWidth == COMPACT ? 560 : 720;
            if (preferredWidth != FULL) horizontalPadding += Math.max(0, (viewport - dp(limit)) / 2);
            if (twoColumns()) {
                int gap = Math.max(dp(32), dp(settings.pageMarginDp * 2));
                stride = (viewport - 2 * horizontalPadding + gap) / 2;
            }
            ((ReaderTextView) contentView).columns(stride, scrollView.getHeight());
            ((ReaderTextView) pageTransitionView).columns(stride, scrollView.getHeight());
        }
        int cameraSafeTopOffset = Math.round(settings.textSizeSp * getResources().getDisplayMetrics().scaledDensity * settings.lineSpacingMultiplier);
        int topPadding = dp(Math.max(12, settings.pageMarginDp)) + cameraSafeTopOffset;
        int bottomPadding = dp(Math.max(48, settings.pageMarginDp + 26));
        contentView.setTypeface(typeface);
        contentView.setIncludeFontPadding(false);
        contentView.setTextSize(settings.textSizeSp);
        contentView.setLineSpacing(0, settings.lineSpacingMultiplier);
        contentView.setPadding(horizontalPadding, topPadding, horizontalPadding + stride, bottomPadding);
        pageTransitionView.setTypeface(typeface);
        pageTransitionView.setIncludeFontPadding(false);
        pageTransitionView.setTextSize(settings.textSizeSp);
        pageTransitionView.setLineSpacing(0, settings.lineSpacingMultiplier);
        pageTransitionView.setPadding(horizontalPadding, topPadding, horizontalPadding + stride, bottomPadding);
        styleBody(contentView);
        styleBody(pageTransitionView);
        for (TextView leaf : leaves.values()) styleBody(leaf);
    }

    private int effectiveThemeMode() {
        if (!UserProfile.followSystemTheme(this)) {
            return settings.themeMode;
        }
        int nightMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return nightMode == Configuration.UI_MODE_NIGHT_YES ? 1 : 0;
    }

    private void saveSettings() {
        if (settings == null) {
            return;
        }
        ReaderSettingsEntity snapshot = settings;
        executor.execute(() -> {
            database.readerSettingsDao().save(snapshot);
            SyncPreferences.markSettingsChanged(this);
            SyncRepository.requestAutomatic(this);
        });
    }

    private boolean isPagedMode() {
        return settings == null || settings.readMode == MODE_PAGED;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int normalizeUnderlineColor(int color) {
        if (color == 0x66FFE08A || color == NOTE_YELLOW) {
            return 0xFFFFB300;
        }
        if (color == 0x667ED68A || color == NOTE_GREEN) {
            return 0xFF20A35B;
        }
        if (color == 0x667AB7FF || color == NOTE_BLUE) {
            return 0xFF1976D2;
        }
        if (color == 0x66FF8A8A || color == NOTE_RED) {
            return 0xFFE53935;
        }
        if (color == NOTE_PINK) {
            return 0xFFE85DA0;
        }
        return color == 0 ? 0xFFFFB300 : color;
    }

    private static class ColoredUnderlineSpan extends CharacterStyle implements UpdateAppearance {
        private final int color;

        ColoredUnderlineSpan(int color) {
            this.color = color;
        }

        @Override
        public void updateDrawState(TextPaint textPaint) {
            textPaint.setUnderlineText(true);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                textPaint.underlineColor = color;
                textPaint.underlineThickness = Math.max(2.5f, textPaint.density * 2.5f);
            }
        }
    }

    private class CommentBubbleSpan extends ReplacementSpan {
        final CommentBubbleTarget target;
        final RectF bounds = new RectF();
        private final String label;

        CommentBubbleSpan(CommentBubbleTarget target) {
            this.target = target;
            this.label = target.count > 100 ? "100+" : String.valueOf(target.count);
            if (Build.VERSION.SDK_INT >= 30) setContentDescription(getString(R.string.accessible_comment));
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            int height = dp(20);
            if (fm != null) {
                fm.ascent = Math.min(fm.ascent, -height);
                fm.top = Math.min(fm.top, -height);
                fm.descent = Math.max(fm.descent, dp(4));
                fm.bottom = Math.max(fm.bottom, dp(4));
            }
            float oldTextSize = paint.getTextSize();
            paint.setTextSize(11f * getResources().getDisplayMetrics().scaledDensity);
            int width = Math.round(paint.measureText(label)) + dp(16);
            paint.setTextSize(oldTextSize);
            return width;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            int oldColor = paint.getColor();
            Paint.Style oldStyle = paint.getStyle();
            float oldTextSize = paint.getTextSize();
            float oldStrokeWidth = paint.getStrokeWidth();
            boolean oldAntiAlias = paint.isAntiAlias();

            paint.setAntiAlias(true);
            paint.setTextSize(11f * getResources().getDisplayMetrics().scaledDensity);
            float width = paint.measureText(label) + dp(16);
            float height = dp(20);
            float rectTop = y - height + dp(2);
            RectF rect = bounds;
            rect.set(x, rectTop, x + width, rectTop + height);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(target.count > 100 ? 0xFFE45F5F : 0xFFEAF1EC);
            canvas.drawRoundRect(rect, dp(9), dp(9), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density));
            paint.setColor(0x666A746E);
            canvas.drawRoundRect(rect, dp(9), dp(9), paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(target.count > 100 ? 0xFFFFFFFF : 0xFF6A746E);
            float textX = rect.left + (width - paint.measureText(label)) / 2f;
            float textY = rect.centerY() - (paint.descent() + paint.ascent()) / 2f;
            canvas.drawText(label, textX, textY, paint);

            paint.setColor(oldColor);
            paint.setStyle(oldStyle);
            paint.setTextSize(oldTextSize);
            paint.setStrokeWidth(oldStrokeWidth);
            paint.setAntiAlias(oldAntiAlias);
        }
    }

    private static class CommentBubbleTarget {
        final int start;
        final int end;
        final String selectedText;
        int count;

        CommentBubbleTarget(int start, int end, String selectedText) {
            this.start = start;
            this.end = end;
            this.selectedText = selectedText;
        }
    }

    private String displayCommentText(NoteEntity note) {
        return CommentReply.display(note.noteText, UserProfile.name(this));
    }

    private void showCommentActionDialog(NoteEntity comment, CommentsAdapter adapter) {
        LinearLayout content = readerSheet();
        Dialog dialog = Ink.sheet(this, content);
        content.addView(Ink.text(this, "评论操作", 22, Ink.TEXT, true));
        content.addView(noteAction(dialog, "复制", () -> copyCommentText(comment)));
        content.addView(noteAction(dialog, "回复", () -> showReplyDialog(comment, adapter)));
        content.addView(noteAction(dialog, "删除", () -> confirmDelete("删除此评论及其回复？",
                () -> deleteCommentTree(comment, adapter))));
        dialog.show();
    }

    private void copyCommentText(NoteEntity comment) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("\u8bc4\u8bba", displayCommentText(comment)));
            Toast.makeText(this, "\u5df2\u590d\u5236\u8bc4\u8bba", Toast.LENGTH_SHORT).show();
        }
    }

    private void showReplyDialog(NoteEntity parent, CommentsAdapter adapter) {
        LinearLayout content = readerSheet();
        Dialog dialog = tablet ? Ink.floating(this, false) : Ink.sheet(this, content);
        content.addView(Ink.text(this, "回复 " + UserProfile.name(this), 22, Ink.TEXT, true));
        EditText input = noteInput("写下你的回复", 3);
        LinearLayout.LayoutParams inputParams = Ink.size(this, -1, -2);
        inputParams.setMargins(0, dp(14), 0, dp(12));
        content.addView(input, inputParams);
        TextView cancel = Ink.action(this, "取消", false, v -> dialog.dismiss());
        TextView send = Ink.action(this, "发布", true, v -> {
            String reply = input.getText().toString().trim();
            if (TextUtils.isEmpty(reply)) return;
            dialog.dismiss();
            saveReplyToComment(parent, reply, adapter);
        });
        showTextEditor(dialog, content, cancel, send);
    }

    private void deleteCommentTree(NoteEntity comment, CommentsAdapter adapter) {
        List<NoteEntity> deleting = new ArrayList<>();
        deleting.add(comment);
        for (NoteEntity item : new ArrayList<>(adapter.comments)) {
            if (CommentReply.parentId(item.noteText) == comment.id) {
                deleting.add(item);
            }
        }
        executor.execute(() -> {
            for (NoteEntity item : deleting) {
                SyncRepository.recordDeletion(this, "note", item.syncId, System.currentTimeMillis());
                database.noteDao().delete(item);
            }
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "\u5df2\u5220\u9664\u8bc4\u8bba", Toast.LENGTH_SHORT).show();
                adapter.removeCommentTree(comment);
                loadNotes();
            });
        });
    }

    private class CommentsAdapter extends RecyclerView.Adapter<CommentsAdapter.CommentViewHolder> {
        private final List<NoteEntity> comments;
        private final RowList<CommentRow> rows = new RowList<>(this, row -> new RowList.State(
                row.expandButton ? "replies:" + row.comment.id : row.comment.id,
                row.comment.noteText, row.comment.createdAt, row.floor, row.level, row.replyCount));
        private Runnable onCountChanged;
        private final Set<Long> expandedParents = new HashSet<>();
        private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());

        // The visible chapter may change while the sheet is open. Replies and
        // new comments belong to the paragraph that opened this thread.
        private final int chapterIndex, pageIndex, paragraphStart;
        private final String chapterTitle, paragraphText;

        CommentsAdapter(int start, int end, String selected) {
            this.comments = getCommentsForRange(start, end);
            chapterIndex = book.currentChapterIndex;
            chapterTitle = currentChapterTitle;
            paragraphStart = start;
            paragraphText = selected;
            pageIndex = isPagedMode() && currentPages != null && !currentPages.isEmpty()
                    ? TextPaginator.findPageByOffset(currentPages, start) : 0;
            rebuildRows();
        }

        void addComment(NoteEntity comment) {
            comments.add(comment);
            comments.sort((a, b) -> Long.compare(a.createdAt, b.createdAt));
            long root = CommentReply.parentId(comment.noteText);
            if (root > 0) expandedParents.add(root);
            rebuildRows();
        }

        void expand(long parentId) {
            if (expandedParents.add(parentId)) rebuildRows();
        }

        private void rebuildRows() {
            // The source is chronological. Group replies once, keeping their original
            // floor numbers even when their parents have been collapsed.
            java.util.Map<Long, List<CommentRow>> replies = new java.util.HashMap<>();
            List<CommentRow> roots = new ArrayList<>();
            for (int i = 0; i < comments.size(); i++) {
                NoteEntity comment = comments.get(i);
                long parent = CommentReply.parentId(comment.noteText);
                if (parent > 0) {
                    replies.computeIfAbsent(parent, id -> new ArrayList<>())
                            .add(new CommentRow(comment, i + 1, 1, 0));
                } else {
                    roots.add(new CommentRow(comment, i + 1, 0, 0));
                }
            }
            List<CommentRow> visible = new ArrayList<>();
            for (CommentRow root : roots) {
                visible.add(root);
                List<CommentRow> children = replies.get(root.comment.id);
                if (children == null) continue;
                if (expandedParents.contains(root.comment.id)) visible.addAll(children);
                else visible.add(new CommentRow(root.comment, 0, 0, children.size()));
            }
            rows.submit(visible);
            if (onCountChanged != null) onCountChanged.run();
        }

        @Override
        public CommentViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(parent.getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(16), 0, dp(12));
            row.setGravity(android.view.Gravity.TOP);

            TextView avatar = new TextView(parent.getContext());
            avatar.setText("\u9ed8");
            avatar.setTextColor(0xFFFFFFFF);
            avatar.setTextSize(15f);
            avatar.setGravity(android.view.Gravity.CENTER);
            avatar.setTypeface(null, Typeface.BOLD);
            avatar.setBackground(Ink.shape(ReaderActivity.this, Ink.FILL, 22));
            row.addView(avatar, new LinearLayout.LayoutParams(dp(44), dp(44)));

            LinearLayout body = new LinearLayout(parent.getContext());
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(14), 0, 0, 0);
            row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(parent.getContext());
            name.setTextColor(Ink.TEXT);
            name.setTextSize(16f);
            name.setTypeface(null, Typeface.BOLD);
            body.addView(name);

            TextView content = new TextView(parent.getContext());
            content.setTextColor(Ink.TEXT);
            content.setTextSize(16f);
            content.setLineSpacing(0f, 1.25f);
            content.setPadding(0, dp(8), 0, dp(6));
            body.addView(content);

            TextView meta = new TextView(parent.getContext());
            meta.setTextColor(Ink.MUTED);
            meta.setTextSize(13f);
            meta.setMinHeight(dp(48));
            meta.setGravity(Gravity.CENTER_VERTICAL);
            Ink.ripple(meta);
            body.addView(meta);

            TextView replies = new TextView(parent.getContext());
            replies.setTextColor(Ink.ACCENT);
            replies.setMinHeight(dp(48));
            replies.setTextSize(16f);
            replies.setTypeface(null, Typeface.BOLD);
            replies.setPadding(0, dp(10), 0, 0);
            body.addView(replies);
            Ink.ripple(row);
            return new CommentViewHolder(row, avatar, name, content, meta, replies);
        }

        @Override
        public void onBindViewHolder(CommentViewHolder holder, int position) {
            CommentRow row = rows.get(position);
            NoteEntity comment = row.comment;
            if (row.expandButton) {
                holder.avatar.setVisibility(View.INVISIBLE);
                holder.name.setVisibility(View.GONE);
                holder.content.setVisibility(View.GONE);
                holder.meta.setVisibility(View.GONE);
                holder.replies.setVisibility(View.VISIBLE);
                holder.replies.setText(getString(R.string.reader_comment_more, row.replyCount));
                holder.itemView.setPadding(0, 0, 0, dp(8));
                holder.itemView.setOnClickListener(v -> expand(comment.id));
                holder.itemView.setOnLongClickListener(null);
                return;
            }
            holder.avatar.setVisibility(View.VISIBLE);
            holder.name.setVisibility(View.VISIBLE);
            holder.content.setVisibility(View.VISIBLE);
            holder.meta.setVisibility(View.VISIBLE);
            holder.replies.setVisibility(View.GONE);
            holder.itemView.setPadding(row.level == 0 ? 0 : dp(58), dp(16), 0, dp(12));
            UserProfile.applyAvatar(holder.avatar, ReaderActivity.this, dp(44));
            holder.name.setText(UserProfile.name(ReaderActivity.this));
            holder.content.setText(displayCommentText(comment));
            int floor = row.floor;
            holder.meta.setText(getString(R.string.reader_comment_info, floor,
                    dateFormat.format(new Date(comment.createdAt))));
            holder.itemView.setOnClickListener(null);
            holder.meta.setOnClickListener(v -> showReplyDialog(comment, this));
            holder.itemView.setOnLongClickListener(v -> {
                showCommentActionDialog(comment, this);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        private void removeCommentTree(NoteEntity comment) {
            List<NoteEntity> removing = new ArrayList<>();
            removing.add(comment);
            for (NoteEntity item : comments) {
                if (CommentReply.parentId(item.noteText) == comment.id) {
                    removing.add(item);
                }
            }
            comments.removeAll(removing);
            expandedParents.remove(comment.id);
            rebuildRows();
        }

        class CommentViewHolder extends RecyclerView.ViewHolder {
            final TextView avatar;
            final TextView name;
            final TextView content;
            final TextView meta;
            final TextView replies;

            CommentViewHolder(View itemView, TextView avatar, TextView name, TextView content, TextView meta, TextView replies) {
                super(itemView);
                this.avatar = avatar;
                this.name = name;
                this.content = content;
                this.meta = meta;
                this.replies = replies;
            }
        }
    }

    private static class CommentRow {
        final NoteEntity comment;
        final boolean expandButton;
        final int replyCount;
        final int level;

        final int floor;

        CommentRow(NoteEntity comment, int floor, int level, int replyCount) {
            this.comment = comment;
            this.floor = floor;
            this.level = level;
            this.replyCount = replyCount;
            this.expandButton = replyCount > 0;
        }
    }

    static String readText(File file) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try (FileInputStream input = new FileInputStream(file)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        }
        return output.toString(StandardCharsets.UTF_8.name());
    }

    private static void writeText(File file, String text) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void ensureDir(File dir) {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录：" + dir.getAbsolutePath());
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    private interface ProgressCallback {
        void onChanged(int progress);
    }

    private static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        private final ProgressCallback callback;

        SimpleSeekListener(ProgressCallback callback) {
            this.callback = callback;
        }

        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            if (fromUser) {
                callback.onChanged(progress);
            }
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
