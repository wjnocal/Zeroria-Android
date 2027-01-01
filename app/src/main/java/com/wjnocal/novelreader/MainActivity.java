// SPDX-License-Identifier: AGPL-3.0-only
// Source attribution and brand notices under section 7(c), (e) are in NOTICE.
package com.wjnocal.novelreader;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.WebView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.OnboardingManager.Step;
import com.wjnocal.novelreader.ComicTutorial.Topic;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookOrigin;
import com.wjnocal.novelreader.data.FolderMetaEntity;
import com.wjnocal.novelreader.data.ImportRecordEntity;
import com.wjnocal.novelreader.online.OnlineBookClient;
import com.wjnocal.novelreader.online.BookExport;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.MangaShelf;
import com.wjnocal.novelreader.online.DownloadText;
import com.wjnocal.novelreader.online.OnlineBookResult;
import com.wjnocal.novelreader.online.OnlineBookSource;
import com.wjnocal.novelreader.online.OnlineDownloadService;
import com.wjnocal.novelreader.online.OnlineSourceRepository;
import com.wjnocal.novelreader.parser.BookImporter;
import com.wjnocal.novelreader.sync.SyncRepository;
import com.wjnocal.novelreader.sync.BookArchive;
import com.wjnocal.novelreader.sync.SyncPreferences;
import com.wjnocal.novelreader.ui.BookJacket;
import com.wjnocal.novelreader.ui.BooksAdapter;
import com.wjnocal.novelreader.ui.ShelfGrid;
import com.wjnocal.novelreader.ui.ReaderActivity;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS_NAME = "reader_stats";
    private static final String KEY_TOTAL_READING_MILLIS = "totalReadingMillis";
    private static final String KEY_COMIC_SHELF = "comicShelf";
    private static final String KEY_SORT_MODE = "bookshelfSortMode";
    private static final String KEY_DISPLAY_MODE = "bookshelfDisplayMode";
    private static final String KEY_BOOKSHELF_BG_URI = "bookshelfBackgroundUri";
    private static final String KEY_BOOKSHELF_BG_ALPHA = "bookshelfBackgroundAlpha";
    private static final String KEY_DAILY_GOAL_MINUTES = "dailyGoalMinutes";
    private static final String KEY_LAST_APP_UPDATE_CHECK = "lastAppUpdateCheck";
    private static final String KEY_IGNORED_APP_UPDATE = "ignoredAppUpdate";
    private static final long APP_UPDATE_CHECK_INTERVAL_MILLIS = 12L * 60L * 60L * 1000L;
    private static final int SORT_RECENT = 0;
    private static final int SORT_NAME = 1;
    private static final int TAB_BOOKSHELF = 0;
    private static final int TAB_HOME = 1;
    private static final String CATEGORY_ALL = "全部";
    private static final String CATEGORY_READING = "在读";
    private static final String CATEGORY_FINISHED = "已读";
    // Only UI state uses this prefix. A folder named “全部” or “插画” is still a folder.
    private static final String FOLDER_FILTER = "folder:";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean comicShelf;
    private ComicSources comicSources;
    private final List<BookEntity> allBooks = new ArrayList<>();
    private final List<BookEntity> currentBooks = new ArrayList<>();
    private List<BookEntity> recentNovels = Collections.emptyList();
    private final List<FolderMetaEntity> currentFolderMetas = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private AppDatabase database;
    private BooksAdapter adapter;
    private View bookshelfPage;
    private View homePage;
    private LinearLayout bookshelfTopBar;
    private LinearLayout inlineShelfTabs;
    private View tabBalance;
    private TextView groupBackButton;
    private TextView groupTitleText;
    private TextView readingTimeText;
    private TextView readingStreakBadge;
    private TextView homeReadingTimeText;
    private TextView homeBookCountText;
    private TextView homeReadingCountText;
    private TextView homeFinishedCountText;
    private TextView homeTitleText;
    private TextView homeAvatarButton;
    private TextView homeAccountButton;
    private TextView syncButton, downloadsButton, cacheButton;
    private boolean booksLoaded, tutorialReady;
    private final ActivityResultLauncher<Intent> accountLogin = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (this.mainTab != TAB_HOME) switchMainTab(TAB_HOME);
                showAccounts();
            });
    private View onboardingChecklist;
    private TextView onboardingChecklistItems;
    private TextView emptyView;
    private View selectionBar;
    private TextView selectedCountText;
    private ImageView bookshelfBackground;
    private ExtendedFloatingActionButton importButton;
    private final ActivityResultLauncher<String[]> comicFile=registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),uri->importPictures(uri,false));
    private final ActivityResultLauncher<android.net.Uri> comicFolder=registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),uri->importPictures(uri,true));
    private void importPictures(android.net.Uri uri,boolean folder) {
        if (uri==null) return;
        Toast.makeText(this,"正在导入本地漫画…",Toast.LENGTH_SHORT).show();
        executor.execute(()->{
            try {
                new com.wjnocal.novelreader.online.ArchiveSource(this).add(uri,folder);
                runOnUiThread(()->{loadBooks(); Toast.makeText(this,"已保存到漫画书架",Toast.LENGTH_SHORT).show();});
            } catch (Exception e) {
                runOnUiThread(()->Toast.makeText(this,"无法导入，请检查文件格式和可用空间",Toast.LENGTH_LONG).show());
            }
        });
    }
    private ActivityResultLauncher<String[]> importLauncher;
    private ActivityResultLauncher<String[]> backgroundLauncher;
    private ActivityResultLauncher<String[]> avatarLauncher;
    private ActivityResultLauncher<Intent> avatarCropLauncher;
    private ActivityResultLauncher<String[]> rebindLauncher;
    private ActivityResultLauncher<Intent> exportLauncher;
    private ActivityResultLauncher<String> backupLauncher;
    private ActivityResultLauncher<String[]> restoreLauncher;
    private ShelfGrid recyclerView;
    private boolean tablet;
    private SharedPreferences prefs;
    private int sortMode = SORT_RECENT;
    private int displayMode = BooksAdapter.DISPLAY_GRID;
    private int mainTab = TAB_BOOKSHELF;
    private String categoryFilter = CATEGORY_ALL;
    private long[] pendingSelection;
    private String pendingBackupJson;
    private long pendingExportId = -1;
    private String pendingExportFormat;
    private long pendingRebindBookId = -1L;
    private boolean appUpdateCheckInFlight;

    private interface CategoryChoiceCallback {
        void onCategorySelected(String category);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingExportId = savedInstanceState.getLong("exportBookId", -1);
            pendingExportFormat = savedInstanceState.getString("exportFormat");
        }
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        comicShelf = prefs.getBoolean(KEY_COMIC_SHELF, false);
        if (!comicShelf) ShelfArt.warmUp(this);
        Covers.shelf = new java.lang.ref.WeakReference<>(this);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackNavigation();
            }
        });
        hideSystemBars();
        database = AppDatabase.getInstance(this);
        comicSources = new ComicSources(this);
        new ComicGuideProgress(this).initializeIfNeeded(this,prefs.contains(KEY_COMIC_SHELF));
        if (savedInstanceState != null && comicShelf == savedInstanceState.getBoolean(KEY_COMIC_SHELF)) {
            pendingSelection = savedInstanceState.getLongArray("shelfSelection");
            categoryFilter = savedInstanceState.getString("shelfFilter", CATEGORY_ALL);
            returnBookId = savedInstanceState.getLong("returnBookId", -1);
            returnBookPosition = savedInstanceState.getInt("returnBookPosition", -1);
        }
        comicOrder=prefs.getInt("comicOrder",0);
        sortMode = prefs.getInt(KEY_SORT_MODE, SORT_RECENT);
        displayMode = prefs.getInt(KEY_DISPLAY_MODE, BooksAdapter.DISPLAY_GRID);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            // The immersive reader can hide system bars while the shelf is still visible behind it.
            Insets systemBars = insets.getInsetsIgnoringVisibility(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            TabletLayout.resizeEditor(v);
            return insets;
        });

        tablet = TabletLayout.enabled(this);
        bookshelfPage = findViewById(R.id.bookshelfPage);
        if (tablet) {
            TabletLayout.constrain(bookshelfPage, TabletLayout.SHELF_WIDTH);
            TabletLayout.constrain(findViewById(R.id.homePage), 992);
            TabletLayout.constrain(findViewById(R.id.bottomNavBar), TabletLayout.NAV_WIDTH);
        }
        homePage = findViewById(R.id.homePage);
        bookshelfTopBar = findViewById(R.id.bookshelfTopBar);
        groupBackButton = findViewById(R.id.groupBackButton);
        groupTitleText = findViewById(R.id.groupTitleText);
        readingTimeText = findViewById(R.id.readingTimeText);
        readingStreakBadge = findViewById(R.id.readingStreakBadge);
        homeReadingTimeText = findViewById(R.id.homeReadingTimeText);
        homeBookCountText = findViewById(R.id.homeBookCountText);
        homeReadingCountText = findViewById(R.id.homeReadingCountText);
        homeFinishedCountText = findViewById(R.id.homeFinishedCountText);
        homeTitleText = findViewById(R.id.homeTitleText);
        homeAvatarButton = findViewById(R.id.homeAvatarButton);
        emptyView = findViewById(R.id.emptyView);
        selectionBar = findViewById(R.id.selectionBar);
        selectedCountText = findViewById(R.id.selectedCountText);
        TextView cancelSelectionButton = findViewById(R.id.cancelSelectionButton);
        TextView groupSelectedButton = findViewById(R.id.groupSelectedButton);
        TextView markReadSelectedButton = findViewById(R.id.markReadSelectedButton);
        TextView markUnreadSelectedButton = findViewById(R.id.markUnreadSelectedButton);
        TextView deleteSelectedButton = findViewById(R.id.deleteSelectedButton);
        TextView homeStatsButton = findViewById(R.id.homeStatsButton);
        TextView homeGoalButton = findViewById(R.id.homeGoalButton);
        TextView homeHistoryButton = findViewById(R.id.homeHistoryButton);
        TextView homeImportButton = findViewById(R.id.homeImportButton);
        TextView homeOnlineSearchButton = findViewById(R.id.homeOnlineSearchButton);
        TextView homeBrowserButton = findViewById(R.id.homeBrowserButton);
        onboardingChecklist = findViewById(R.id.onboardingChecklist);
        onboardingChecklistItems = findViewById(R.id.onboardingChecklistItems);
        TextView onboardingChecklistDismiss = findViewById(R.id.onboardingChecklistDismiss);
        TextView homeBackupButton = findViewById(R.id.homeBackupButton);
        TextView homeRestoreButton = findViewById(R.id.homeRestoreButton);
        recyclerView = findViewById(R.id.bookRecyclerView);
        applyLayoutManager();
        adapter = new BooksAdapter(new BooksAdapter.Listener() {
            @Override
            public void onBookClick(BookEntity book) {
                if (adapter.isSelectionMode()) {
                    toggleBookSelection(book);
                } else {
                    int position = adapter.findPositionById(book.id);
                    RecyclerView.ViewHolder row = recyclerView.findViewHolderForAdapterPosition(position);
                    openFromShelf(book, row == null ? null : row.itemView.findViewById(R.id.bookCover));
                }
            }

            @Override
            public void onBookLongClick(BookEntity book, View anchor) {
                if (adapter.isSelectionMode()) {
                    toggleBookSelection(book);
                } else {
                    if (comicShelf && anchor.getId()!=R.id.bookMore) enterSelectionMode(book);
                    else showBookActionMenu(book);
                }
            }

            @Override
            public void onFolderClick(String folderName) {
                if (adapter.isSelectionMode()) exitSelectionMode();
                rememberShelf();
                shelfMotion.rearrange(folderName, () -> {
                    categoryFilter = folderFilter(folderName);
                    submitSortedBooks();
                    updateGroupHeader();
                    viewport.top(false);
                });
            }

            @Override
            public void onFolderLongClick(String folderName, View anchor) {
                showFolderActionMenu(folderName);
            }

            @Override
            public void onAddToFolderClick(String folderName) {
                showAddBookToFolderDialog(folderName);
            }
        });
        configureShelf();
        adapter.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        recyclerView.setAdapter(adapter);

        importLauncher = registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), this::handleImportUris);
        backgroundLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::handleBackgroundUri);
        avatarLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::handleAvatarUri);
        avatarCropLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                handleCroppedAvatarResult(result.getData());
            }
        });
        rebindLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::handleRebindUri);
        exportLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                writeExportToUri(result.getData().getData());
            } else {
                pendingExportId = -1;
                pendingExportFormat = null;
            }
        });
        backupLauncher = registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), this::writeBackupToUri);
        restoreLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::restoreFromUri);
        importButton = findViewById(R.id.importButton);
        View.OnClickListener importClickListener = v -> {
            importLauncher.launch(new String[]{"text/plain", "application/epub+zip", "application/octet-stream"});
        };
        importButton.setOnClickListener(importClickListener);
        homeImportButton.setOnClickListener(importClickListener);
        View.OnClickListener onlineSearchClickListener = v -> {
            OnboardingManager.markOnlineSearchVisited(this);
            updateOnboardingChecklist();
            startActivity(new Intent(this, OnlineSearchActivity.class));
        };
        homeOnlineSearchButton.setOnClickListener(onlineSearchClickListener);
        View.OnClickListener browserClickListener = v -> {
            startActivity(BrowserActivity.createIntent(this, ""));
        };
        homeBrowserButton.setOnClickListener(browserClickListener);
        cancelSelectionButton.setOnClickListener(v -> exitSelectionMode());
        groupSelectedButton.setOnClickListener(v -> showGroupSelectedDialog());
        markReadSelectedButton.setOnClickListener(v -> markSelectedBooksFinished(true));
        markUnreadSelectedButton.setOnClickListener(v -> markSelectedBooksFinished(false));
        deleteSelectedButton.setOnClickListener(v -> confirmDeleteSelectedBooks());
        groupBackButton.setOnClickListener(v -> exitGroupView());
        homeStatsButton.setOnClickListener(v -> showStatsDialog());
        homeGoalButton.setOnClickListener(v -> showReadingGoalDialog());
        homeHistoryButton.setOnClickListener(v -> showHistoryDialog());
        homeAvatarButton.setOnClickListener(v -> showUserProfilePanel());
        onboardingChecklistDismiss.setOnClickListener(v -> {
            OnboardingManager.dismissChecklist(this);
            updateOnboardingChecklist();
            renderIntro();
        });
        homeBackupButton.setOnClickListener(v -> startBackup());
        View.OnClickListener restoreClickListener = v -> {
            restoreLauncher.launch(new String[]{"application/json", "text/plain", "application/octet-stream"});
        };
        homeRestoreButton.setOnClickListener(restoreClickListener);
        // onResume refreshes the profile and reading stats before the first frame.
        applyBookshelfBackground();
        updateGroupHeader();
        setupShelf();
        restoreShelf = savedInstanceState == null;
        int initialTab = getIntent().getIntExtra("section", 0) == 4 ? TAB_HOME : TAB_BOOKSHELF;
        switchMainTab(savedInstanceState == null ? initialTab : savedInstanceState.getInt("mainTab", initialTab));
        updateOnboardingChecklist();
    }

    @Override
    protected void onResume() {
        super.onResume();
        openingReader = false;
        shelfMotion.refresh();
        loadBooks();
        ComicUpdates.remind(this);
        hideSystemBars();
        homeAccountButton.setText(PlatformAccounts.label(this));
        updateReadingTimeText();
        updateHomeUserName();
        updateHomeAvatar();
        uiHandler.postDelayed(() -> checkForAppUpdate(false), 1200L);
        if (OnboardingManager.current(this) == null) SyncRepository.requestAutomatic(this);
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        tutorialReady = true;
        showTutorial();
    }

    @Override protected void onPause() {
        shelfMotion.cancel();
        rememberShelf();
        tutorialReady = false;
        super.onPause();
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
        super.onDestroy();
        executor.shutdown();
    }

    private void handleBackNavigation() {
        if (mainTab == TAB_HOME) {
            switchMainTab(TAB_BOOKSHELF);
            return;
        }
        if (adapter != null && adapter.isSelectionMode()) {
            exitSelectionMode();
            return;
        }
        if (!CATEGORY_ALL.equals(categoryFilter)) {
            exitGroupView();
            return;
        }
        finish();
    }

    private void handleImportUri(Uri uri) {
        if (uri == null) {
            return;
        }
        persistUriPermission(uri);
        String possibleTitle = stripExtension(getDisplayName(uri));
        executor.execute(() -> {
            BookEntity duplicate = database.bookDao().getNovelByTitle(possibleTitle);
            runOnUiThread(() -> {
                if (duplicate != null) {
                    showDuplicateImportDialog(uri, possibleTitle);
                } else {
                    importBook(uri, false);
                }
            });
        });
    }

    private void handleImportUris(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) {
            return;
        }
        if (uris.size() == 1) {
            handleImportUri(uris.get(0));
            return;
        }
        Toast.makeText(this, "开始批量导入 " + uris.size() + " 个文件", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            BookImporter importer = new BookImporter(this);
            int total = uris.size();
            for (int i = 0; i < total; i++) {
                Uri uri = uris.get(i);
                persistUriPermission(uri);
                String displayName = getDisplayName(uri);
                int current = i + 1;
                runOnUiThread(() -> Toast.makeText(this, "正在导入 " + current + "/" + total + "：" + displayName, Toast.LENGTH_SHORT).show());
                importBookWithRecord(importer, uri, displayName, false, false);
            }
            runOnUiThread(() -> {
                Toast.makeText(this, "批量导入完成", Toast.LENGTH_SHORT).show();
                loadBooks();
            });
        });
    }

    private void showDuplicateImportDialog(Uri uri, String title) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("可能重复导入"));
        content.addView(createDialogMessage("书架里已经有《" + title + "》。是否继续导入？"));
        dialogActions(content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"继续导入",true,v -> {
            dialog.dismiss();
            importBook(uri, true);
        }));
        showPlainDialog(dialog,content);
    }

    private void importBook(Uri uri) {
        importBook(uri, false);
    }

    private void importBook(Uri uri, boolean allowDuplicate) {
        persistUriPermission(uri);
        Toast.makeText(this, "正在导入...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            boolean success = importBookWithRecord(new BookImporter(this), uri, getDisplayName(uri), true, allowDuplicate);
            if (success) {
                runOnUiThread(() -> {
                    Toast.makeText(this, "导入成功", Toast.LENGTH_SHORT).show();
                    loadBooks();
                });
            }
        });
    }

    private boolean importBookWithRecord(BookImporter importer, Uri uri, String displayName, boolean notifyFailure, boolean allowDuplicate) {
        ImportRecordEntity record = new ImportRecordEntity();
        long now = System.currentTimeMillis();
        record.uri = uri.toString();
        record.displayName = displayName;
        record.status = "导入中";
        record.errorMessage = "";
        record.bookId = 0L;
        record.createdAt = now;
        record.updatedAt = now;
        record.id = database.importRecordDao().insert(record);
        try {
            String possibleTitle = stripExtension(displayName);
            if (!allowDuplicate && database.bookDao().getNovelByTitle(possibleTitle) != null) {
                throw new IllegalStateException("书架里已存在同名书籍");
            }
            long bookId = importer.importBook(uri);
            record.status = "成功";
            record.errorMessage = "";
            record.bookId = bookId;
            record.updatedAt = System.currentTimeMillis();
            database.importRecordDao().update(record);
            return true;
        } catch (Exception e) {
            record.status = "失败";
            record.errorMessage = e.getMessage() == null ? "未知错误" : e.getMessage();
            record.updatedAt = System.currentTimeMillis();
            database.importRecordDao().update(record);
            if (notifyFailure) {
                runOnUiThread(() -> Toast.makeText(this, "导入失败：" + record.errorMessage, Toast.LENGTH_LONG).show());
            }
            return false;
        }
    }

    private void showImportRecordsDialog() {
        executor.execute(() -> {
            List<ImportRecordEntity> records = database.importRecordDao().getAll();
            runOnUiThread(() -> {
                Dialog dialog = createPlainDialog();
                LinearLayout content = createDialogContent();
                content.addView(createDialogTitle("导入记录"));
                if (records.isEmpty()) {
                    content.addView(createDialogMessage("还没有导入记录"));
                }
                int count = Math.min(records.size(), 30);
                for (int i = 0; i < count; i++) {
                    ImportRecordEntity record = records.get(i);
                    StringBuilder rowText = new StringBuilder();
                    rowText.append(record.displayName == null ? "未知文件" : record.displayName)
                            .append("\n")
                            .append(record.status == null ? "未知状态" : record.status)
                            .append(" · ")
                            .append(formatDateTime(record.updatedAt));
                    if ("失败".equals(record.status) && record.errorMessage != null && !record.errorMessage.trim().isEmpty()) {
                        rowText.append("\n").append(record.errorMessage).append(" · 点击重试");
                    }
                    TextView row = createDialogOption(rowText.toString(), v -> {
                        if ("失败".equals(record.status)) {
                            dialog.dismiss();
                            retryImportRecord(record.id);
                        }
                    });
                    row.setMinHeight(dpToPx("失败".equals(record.status) ? 76 : 58));
                    content.addView(row);
                    if (i < count - 1) {
                        content.addView(createDivider());
                    }
                }
                showPlainDialog(dialog,content);
            });
        });
    }

    private void retryImportRecord(long recordId) {
        executor.execute(() -> {
            ImportRecordEntity record = database.importRecordDao().getById(recordId);
            if (record == null || record.uri == null || record.uri.trim().isEmpty()) {
                runOnUiThread(() -> Toast.makeText(this, "导入记录不可重试", Toast.LENGTH_SHORT).show());
                return;
            }
            Uri uri = Uri.parse(record.uri);
            persistUriPermission(uri);
            record.status = "导入中";
            record.errorMessage = "";
            record.updatedAt = System.currentTimeMillis();
            database.importRecordDao().update(record);
            try {
                String displayName = record.displayName == null || record.displayName.trim().isEmpty() ? getDisplayName(uri) : record.displayName;
                String possibleTitle = stripExtension(displayName);
                if (database.bookDao().getNovelByTitle(possibleTitle) != null) {
                    throw new IllegalStateException("书架里已存在同名书籍");
                }
                long bookId = new BookImporter(this).importBook(uri);
                record.status = "成功";
                record.errorMessage = "";
                record.bookId = bookId;
                record.updatedAt = System.currentTimeMillis();
                database.importRecordDao().update(record);
                runOnUiThread(() -> {
                    Toast.makeText(this, "重试导入成功", Toast.LENGTH_SHORT).show();
                    loadBooks();
                });
            } catch (Exception e) {
                record.status = "失败";
                record.errorMessage = e.getMessage() == null ? "未知错误" : e.getMessage();
                record.updatedAt = System.currentTimeMillis();
                database.importRecordDao().update(record);
                runOnUiThread(() -> Toast.makeText(this, "重试失败：" + record.errorMessage, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void startRebindBook(BookEntity book) {
        pendingRebindBookId = book.id;
        rebindLauncher.launch(new String[]{"text/plain", "application/epub+zip", "application/octet-stream"});
    }

    private void handleRebindUri(Uri uri) {
        if (uri == null || pendingRebindBookId <= 0) {
            pendingRebindBookId = -1L;
            return;
        }
        long bookId = pendingRebindBookId;
        pendingRebindBookId = -1L;
        persistUriPermission(uri);
        Toast.makeText(this, "正在重新绑定...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                new BookImporter(this).rebindBook(bookId, uri);
                runOnUiThread(() -> {
                    Toast.makeText(this, "已重新绑定文件", Toast.LENGTH_SHORT).show();
                    loadBooks();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "重新绑定失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void handleAvatarUri(Uri uri) {
        if (uri == null) {
            return;
        }
        persistUriPermission(uri);
        avatarCropLauncher.launch(AvatarCropActivity.createIntent(this, uri));
    }

    private void handleCroppedAvatarResult(Intent data) {
        Uri uri = data.getParcelableExtra(AvatarCropActivity.EXTRA_CROPPED_URI);
        if (uri == null) {
            return;
        }
        UserProfile.saveAvatarUri(this, uri);
        updateHomeAvatar();
        Toast.makeText(this, "头像已更新", Toast.LENGTH_SHORT).show();
    }

    public void onShelfUpdated() {
        if (!isFinishing() && !isDestroyed()) loadBooks();
    }

    private LinearLayout shelfIntro;
    private List<Object> novelIntroState;
    private ScrollView introScroll;
    private AppBarLayout novelHeader;
    private ShelfHeading shelfHeading;
    private ShelfViewport viewport;
    private ShelfMotion shelfMotion;
    private boolean restoreShelf;

    private void rememberShelf() {
        if (booksLoaded && mainTab == TAB_BOOKSHELF && beforeTour < 0 && !isRealFolderFilter()) {
            viewport.remember(comicShelf, categoryFilter);
        }
    }

    private void shelfTop() {
        if (adapter.isSelectionMode()) return;
        introScroll.smoothScrollTo(0, 0);
        viewport.top(Ink.motionEnabled(this));
    }
    private ViewGroup novelResumeCard, novelFilters;
    private android.widget.ProgressBar goalMeter;
    private String goalText = "";
    private final java.util.Set<Long> coverAttempts = new java.util.HashSet<>();

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        switchMainTab(intent.getIntExtra("section",0)==4 ? TAB_HOME : TAB_BOOKSHELF);
    }

    private void setupShelf() {
        findViewById(R.id.main).setBackgroundColor(Ink.PAPER);
        for (int id:new int[]{R.id.groupSelectedButton,R.id.markReadSelectedButton,R.id.markUnreadSelectedButton,R.id.deleteSelectedButton}) {
            TextView button=findViewById(id);
            button.setBackground(Ink.card(this,14));
            button.setTextColor(id==R.id.deleteSelectedButton?Ink.danger():Ink.ACCENT);
            Ink.ripple(button);
        }
        Ink.ripple(selectedCountText);
        Ink.ripple(findViewById(R.id.cancelSelectionButton));
        groupBackButton.setText("");
        groupBackButton.setContentDescription("返回书架");
        groupBackButton.setCompoundDrawables(Ink.icon(this,10,Ink.TEXT,24),null,null,null);
        Ink.pad(groupBackButton,6,0,0,0);
        Ink.ripple(groupBackButton);
        ((TextView)findViewById(R.id.onboardingChecklistDismiss)).setTextColor(Ink.ACCENT);
        shelfIntro = Ink.column(this);
        novelHeader = findViewById(R.id.novelHeader);
        novelHeader.setBackground(null);
        novelResumeCard = findViewById(R.id.novelResumeCard);
        novelFilters = findViewById(R.id.novelFilters);
        LinearLayout page = (LinearLayout) bookshelfPage;
        shelfHeading = findViewById(R.id.shelfHeading);
        shelfHeading.bind(bookshelfTopBar, readingTimeText, page);
        viewport = new ShelfViewport(recyclerView, novelHeader, getSharedPreferences("shelf_view", MODE_PRIVATE));
        shelfMotion = new ShelfMotion(recyclerView, adapter);
        introScroll=new ScrollView(this){
            @Override protected void onMeasure(int width,int height){
                // Leave space for the list, even in a split window or with large fonts.
                if(!currentBooks.isEmpty() && MeasureSpec.getMode(height)!=MeasureSpec.UNSPECIFIED){
                    int available=MeasureSpec.getSize(height);
                    int reserved=Math.min(available/2,dpToPx(128));
                    height=MeasureSpec.makeMeasureSpec(available-reserved,MeasureSpec.AT_MOST);
                }
                super.onMeasure(width,height);
            }
        };
        introScroll.setVerticalScrollBarEnabled(false);
        introScroll.addView(shelfIntro);
        page.addView(introScroll,page.indexOfChild(emptyView),Ink.size(this,-1,-2));
        Ink.tool(findViewById(R.id.searchButton),5,"搜索书架");
        Ink.tool(findViewById(R.id.historyButton),6,"导入书籍");
        findViewById(R.id.historyButton).setOnClickListener(v->{
            if(comicShelf) addComic(); else importButton.performClick();
        });
        findViewById(R.id.searchButton).setOnClickListener(v->{
            if(comicShelf) searchComics(); else showSearchDialog();
        });
        findViewById(R.id.moreButton).setOnClickListener(v->{
            if(comicShelf) comicMenu(); else novelMenu();
        });
        Ink.tool(findViewById(R.id.moreButton),7,"更多操作");
        readingTimeText.setText("我的书架");
        readingTimeText.setTextSize(28);
        if (tablet) {
            readingTimeText.setMinHeight(dpToPx(48));
            readingTimeText.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        readingTimeText.setTypeface(android.graphics.Typeface.SERIF,android.graphics.Typeface.BOLD);
        readingTimeText.setOnClickListener(v->showHistoryDialog());
        readingStreakBadge.setVisibility(View.GONE);
        setupProfile();
    }

    private void setupProfile() {
        ((ScrollView)homePage).setVerticalScrollBarEnabled(false);
        LinearLayout profile=findViewById(R.id.profileContent);
        profile.addView(Ink.text(this,"我的",28,Ink.TEXT,true),0);
        onboardingChecklist.setBackground(Ink.card(this,20));
        LinearLayout identity=findViewById(R.id.homeProfileRow);
        homeAccountButton=Ink.action(this,"",false,v->showAccounts());
        if (getResources().getConfiguration().fontScale>1.35f) {
            ((LinearLayout)identity.getParent()).addView(homeAccountButton,1);
        } else identity.addView(homeAccountButton);
        homeTitleText.setOnClickListener(v->showUserProfilePanel());
        LinearLayout overview=findViewById(R.id.homeOverview);
        overview.setBackground(Ink.card(this,22));
        homeReadingTimeText.setTextColor(Ink.MUTED);
        homeReadingTimeText.setOnClickListener(v->showReadingGoalDialog());
        Ink.ripple(homeReadingTimeText);
        goalMeter=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        goalMeter.setProgressTintList(android.content.res.ColorStateList.valueOf(Ink.FILL));
        goalMeter.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ink.SOFT));
        goalMeter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overview.addView(goalMeter,overview.indexOfChild(homeReadingTimeText)+1,Ink.size(this,-1,6));
        for(TextView count:new TextView[]{homeBookCountText,homeReadingCountText,homeFinishedCountText}){
            count.setTextColor(Ink.ACCENT);
            count.setTextSize(20);
        }

        syncButton=profileLink("WebDAV 同步",()->startActivity(new Intent(this,SyncActivity.class)));
        downloadsButton=profileLink("下载管理",()->DownloadShelf.show(this));
        cacheButton=profileLink("清除缓存",this::showClearCacheDialog);
        LinearLayout primary = profile, secondary = profile;
        boolean wide = tablet && getResources().getConfiguration().screenWidthDp >= 760;
        if (tablet) profile.removeView(onboardingChecklist);
        if (wide) {
            profile.removeView(overview);
            LinearLayout spread = Ink.row(this);
            spread.setGravity(android.view.Gravity.TOP);
            spread.setBaselineAligned(false);
            primary = Ink.column(this);
            secondary = Ink.column(this);
            Ink.pad(primary, 0, 0, 8, 0);
            Ink.pad(secondary, 8, 0, 0, 0);
            spread.addView(primary, Ink.flex());
            spread.addView(secondary, Ink.flex());
            profile.addView(spread);
            primary.addView(overview);
            primary.addView(onboardingChecklist);
        }
        LinearLayout common=ComicUi.group(secondary,"常用功能");
        profileRow(common,13,profileLink("通用设置",this::showGeneralSettingsDialog));
        profileRow(common,35,syncButton);
        profileRow(common,17,downloadsButton);
        profileRow(common,28,cacheButton);
        if (tablet && !wide) profile.addView(onboardingChecklist);
        LinearLayout reading=ComicUi.group(primary,"阅读");
        profileRow(reading,3,findViewById(R.id.homeStatsButton));
        profileRow(reading,25,findViewById(R.id.homeGoalButton));
        profileRow(reading,24,findViewById(R.id.homeHistoryButton));
        LinearLayout books=ComicUi.group(secondary,"书籍与数据");
        profileRow(books,6,findViewById(R.id.homeImportButton));
        profileRow(books,5,findViewById(R.id.homeOnlineSearchButton));
        profileRow(books,26,findViewById(R.id.homeBrowserButton));
        profileRow(books,27,findViewById(R.id.homeBackupButton));
        profileRow(books,9,findViewById(R.id.homeRestoreButton));
    }

    private TextView profileLink(String title,Runnable open) {
        TextView link=Ink.text(this,title,16,Ink.TEXT,false);
        link.setOnClickListener(v->open.run());
        return link;
    }

    private void profileRow(LinearLayout group,int symbol,TextView link) {
        if(link.getParent()!=null)((ViewGroup)link.getParent()).removeView(link);
        link.setTextSize(16);
        link.setTextColor(Ink.TEXT);
        link.setGravity(android.view.Gravity.CENTER_VERTICAL);
        link.setCompoundDrawables(Ink.icon(this,symbol,Ink.ACCENT,21),null,Ink.icon(this,20,Ink.MUTED,16),null);
        link.setCompoundDrawablePadding(dpToPx(14));
        link.setMinimumHeight(dpToPx(54));
        Ink.pad(link,16,10,16,10);
        Ink.ripple(link);
        group.addView(link,Ink.size(this,-1,-2));
    }

    private boolean openingReader;
    private long returnBookId = -1;
    private int returnBookPosition;

    private void openFromShelf(BookEntity book, View source) {
        if (openingReader) return;
        openingReader = true;
        returnBookId = book.id;
        returnBookPosition = adapter.findPositionById(book.id);
        ReaderMotion.open(this, book, source);
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        // A slow shelf reload must never take the list away from a new gesture.
        if (!openingReader) returnBookId = -1;
    }

    private void refreshShelfBooks() {
        currentBooks.clear();
        for (BookEntity book : allBooks) {
            if (book.isComic() == comicShelf) currentBooks.add(book);
        }
    }

    private LinearLayout shelfTabs;

    private void addShelfTab(LinearLayout tabs, boolean comics) {
        boolean active = comics == comicShelf;
        TextView tab = Ink.text(this, comics ? "漫画" : "小说", 16, active ? Ink.ACCENT : Ink.MUTED, active);
        tab.setGravity(android.view.Gravity.CENTER);
        tab.setSelected(active);
        if(comics)tab.setTag("comicGuideTab");
        tab.setMinHeight(dpToPx(48));
        tab.setCompoundDrawables(Ink.icon(this,comics?29:34,active?Ink.ACCENT:Ink.MUTED,18),null,null,null);
        tab.setCompoundDrawablePadding(dpToPx(7));
        tab.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int label=(int)Math.ceil(tab.getPaint().measureText(tab.getText().toString()));
            int inset=Math.max(0,(r-l-label-dpToPx(25))/2);
            if(tab.getPaddingLeft()!=inset)tab.setPadding(inset,0,inset,0);
        });
        tab.setOnClickListener(v -> {
            if (comicShelf == comics) {
                shelfTop();
                return;
            }
            shelfMotion.cancel();
            rememberShelf();
            viewport.cancel();
            comicShelf = comics;
            applyLayoutManager();
            configureShelf();
            prefs.edit().putBoolean(KEY_COMIC_SHELF, comics).apply();
            categoryFilter = viewport.filter(comicShelf, CATEGORY_ALL);
            refreshShelfBooks();
            submitSortedBooks();
            updateGroupHeader();
            viewport.restore(comicShelf, categoryFilter);
            if (novelResumeCard.getChildCount() > 0) Ink.reveal(novelResumeCard);
            shelfMotion.switchShelf(comics);
        });
        Ink.ripple(tab);
        tabs.addView(tab,Ink.flex());
    }

    private final ActivityResultLauncher<Intent> comicSearch=registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),result->{
                if(comicShelf && result.getResultCode()==RESULT_OK) showSearchDialog();
            });

    private void searchComics() {
        comicSearch.launch(new Intent(this,MangaSearchActivity.class).putExtra("fromComicShelf",true));
    }

    private void comicSources() {
        startActivity(new Intent(this,ComicSettingsActivity.class));
    }

    private void addComic() {
        ComicUi.Menu menu=new ComicUi.Menu(this,"添加漫画");
        menu.add(5,"在线搜索漫画",this::searchComics);
        menu.add(0,"导入 CBZ / ZIP",()->comicFile.launch(new String[]{"*/*"}));
        menu.add(18,"导入图片文件夹",()->comicFolder.launch(null));
        menu.add(19,"连接个人书库",()->startActivity(new Intent(this,ComicSettingsActivity.class)
                .putExtra("library",true)));
        menu.show();
    }

    private ComicUi.Menu shelfMenu(String title) {
        ComicUi.Menu menu=new ComicUi.Menu(this,title);
        menu.add(35,"云端书架",()->startActivity(new Intent(this,CloudShelfActivity.class))).setTag(Topic.CLOUD);
        return menu;
    }

    private void comicMenu() {
        ComicUi.Menu menu=shelfMenu("漫画书架");
        fillComicMenu(menu);
        menu.show();
    }

    private void fillComicMenu(ComicUi.Menu menu) {
        menu.add(1,"收藏与浏览",this::comicCollections).setTag(Topic.COLLECTIONS);
        menu.add(9,"追更中心",()->ComicUpdates.center(this)).setTag(Topic.UPDATES);
        menu.add(17,"离线管理",()->ComicDownloads.manager(this)).setTag(Topic.OFFLINE);
        menu.add(19,"漫画源管理",this::comicSources).setTag(Topic.SOURCES);
        menu.add(5,"搜索漫画书架",this::showSearchDialog);
        menu.add(13,"书架设置",this::comicLayout);
    }

    private void comicCollections(){
        ComicUi.Menu menu=new ComicUi.Menu(this,"收藏与浏览");
        PixivLibrary library=new PixivLibrary(this);
        menu.add(11,"最近浏览 · Pixiv",()->library.history(this));
        menu.add(1,"关注与动态",()->library.showFollows(this));
        menu.add(5,"搜索收藏",this::showSearchDialog);
        menu.add(18,"收藏夹与筛选",this::showCategoryDialog);
        menu.add(2,"查看疑似重复作品",()->{
            categoryFilter="疑似重复";submitSortedBooks();updateGroupHeader();
            if (adapter.getItemCount() == 0)
                Toast.makeText(this,"没有发现同名同作者作品",Toast.LENGTH_SHORT).show();
        });
        menu.add(4,"WebDAV 同步",()->startActivity(new Intent(this,SyncActivity.class)));
        menu.show();
    }

    private int comicColumns() {
        // Desktop density is independent of the phone layout, including on foldables.
        return tablet ? prefs.getInt("tabletComicColumns", 0) : prefs.getInt("comicColumns", 3);
    }

    private int shelfMode() {
        return comicShelf ? (comicColumns() == 1 ? BooksAdapter.DISPLAY_LIST : BooksAdapter.DISPLAY_GRID) : displayMode;
    }

    private static final String[] COLUMNS = {"自动列数", "列表", "两列", "三列", "四列"};
    private static final String[] JACKETS = {"混合", "山水", "极简", "古典", "渐变"};

    private int novelColumns() {
        if (displayMode == BooksAdapter.DISPLAY_LIST) return 1;
        return prefs.getInt(tablet ? "tabletNovelColumns" : "novelColumns", tablet ? 0 : 3);
    }

    private int jacketStyle() {
        int mode = prefs.getInt("novelJacketStyle", BookJacket.MIXED);
        return mode >= 0 && mode < JACKETS.length ? mode : BookJacket.MIXED;
    }

    private void configureShelf() {
        adapter.setDisplayMode(shelfMode());
        adapter.configureJackets(jacketStyle(), !comicShelf && (novelColumns() == 2 || novelColumns() == 4));
    }

    private void changeLayout(int count) {
        if (count == (comicShelf ? comicColumns() : novelColumns())) return;
        viewport.remember(comicShelf, categoryFilter);
        SharedPreferences.Editor change = prefs.edit();
        if (comicShelf) {
            change.putInt(tablet ? "tabletComicColumns" : "comicColumns", count);
        } else {
            displayMode = count == 1 ? BooksAdapter.DISPLAY_LIST : BooksAdapter.DISPLAY_GRID;
            change.putInt(KEY_DISPLAY_MODE, displayMode);
            if (count != 1) change.putInt(tablet ? "tabletNovelColumns" : "novelColumns", count);
        }
        change.apply();
        shelfMotion.rearrange(null, () -> {
            applyLayoutManager();
            configureShelf();
            viewport.restore(comicShelf, categoryFilter);
        });
    }

    private void novelLayout() {
        ComicUi.Menu menu = new ComicUi.Menu(this, "小说书架设置");
        int current = novelColumns();
        for (int i = tablet ? 0 : 1; i < COLUMNS.length; i++) {
            int count = i;
            menu.add(current == i ? 23 : i == 1 ? 22 : 2, COLUMNS[i], () -> changeLayout(count));
        }
        menu.add(29, "默认封面", JACKETS[jacketStyle()] + " · 仅用于没有封面的小说", this::chooseJackets);
        boolean visible = prefs.getBoolean("novelHero", true);
        menu.add(21, visible ? "隐藏继续阅读" : "显示继续阅读", () -> {
            prefs.edit().putBoolean("novelHero", !visible).apply();
            novelIntroState = null;
            renderIntro();
        });
        menu.add(29, "书架背景", this::showBookshelfBackgroundDialog);
        menu.show();
    }

    private void chooseJackets() {
        ComicUi.Menu menu = new ComicUi.Menu(this, "默认封面");
        for (int i = 0; i < JACKETS.length; i++) {
            int style = i;
            LinearLayout option = menu.add(style == jacketStyle() ? 23 : -1, JACKETS[i], () -> {
                prefs.edit().putInt("novelJacketStyle", style).apply();
                configureShelf();
            });
            for (int slot = 0; slot < 3; slot++) {
                ImageView cover = new ImageView(this);
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                ShelfArt.round(cover, 4);
                BookJacket.display(cover, ShelfArt.TITLES[slot], style == 0 ? slot + 1 : style);
                LinearLayout.LayoutParams lp = Ink.size(this, 29, 40);
                lp.setMarginEnd(dpToPx(5));
                option.addView(cover, option.getChildCount() - 1, lp);
            }
        }
        menu.show();
    }

    private void comicLayout() {
        ComicUi.Menu menu=new ComicUi.Menu(this,"漫画书架设置");
        int columns = comicColumns();
        for (int i = tablet ? 0 : 1; i <= 4; i++) {
            int count=i;
            menu.add(i==columns?23:i==1?22:2, COLUMNS[i], () -> changeLayout(count));
        }
        boolean visible=prefs.getBoolean("comicHero",true);
        menu.add(21,visible?"隐藏继续阅读":"显示继续阅读",()->{
            prefs.edit().putBoolean("comicHero",!visible).apply();
            renderIntro();
        });
        menu.add(18,"分组与筛选",this::showCategoryDialog);
        menu.show();
    }

    private void comicSort() {
        Ink.alert(this).setTitle("漫画排序")
            .setSingleChoiceItems(new String[]{"最近阅读","最近更新","收藏时间","画师或作者","漫画来源"},comicOrder,(d,i)->{
                comicOrder=i;
                prefs.edit().putInt("comicOrder",i).apply();
                submitSortedBooks();
                d.dismiss();
            }).show();
    }

    private void toolLabel(int id,String label) {
        View tool=findViewById(id);
        tool.setContentDescription(label);
        ViewCompat.setTooltipText(tool,label);
    }

    private void renderIntro() {
        if(shelfIntro==null)return;
        android.content.res.Configuration config = getResources().getConfiguration();
        // Keep the horizontal page and the fold when a cover or folder refreshes.
        List<Object> state = !comicShelf && !currentBooks.isEmpty()
                && CATEGORY_ALL.equals(categoryFilter) && !adapter.isSelectionMode()
                ? ResumeShelf.state(this, recentNovels) : null;
        introScroll.scrollTo(0, 0);
        if (state != null && state.equals(novelIntroState)) return;
        novelIntroState = state;
        shelfIntro.removeAllViews();
        novelResumeCard.removeAllViews();
        novelFilters.removeAllViews();
        boolean showHero = config.screenHeightDp >= (tablet ? 700 : 560);
        boolean scrollWithBooks = !currentBooks.isEmpty() && !adapter.isSelectionMode()
                && CATEGORY_ALL.equals(categoryFilter);
        if (!scrollWithBooks) shelfHeading.arrange(false, null);
        if (inlineShelfTabs != null) {
            bookshelfTopBar.removeView(inlineShelfTabs);
            bookshelfTopBar.removeView(tabBalance);
            readingTimeText.getLayoutParams().width = 0;
            inlineShelfTabs = null;
        }
        readingTimeText.setTextSize(Math.max(16,Math.min(28,(config.screenWidthDp-204)/4.3f/config.fontScale)));
        readingTimeText.setMaxLines(1);
        readingTimeText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolLabel(R.id.historyButton,comicShelf?"添加漫画":"导入书籍");
        toolLabel(R.id.searchButton,comicShelf?"搜索漫画":"搜索书架");
        toolLabel(R.id.moreButton,comicShelf?"漫画更多操作":"更多操作");
        if(adapter.isSelectionMode() || isRealFolderFilter())return;
        LinearLayout tabs = Ink.row(this);
        tabs.setBaselineAligned(false);
        Ink.pad(tabs, 3, 3, 3, 3);
        addShelfTab(tabs, false);
        addShelfTab(tabs, true);
        int selected = comicShelf ? 1 : 0;
        SelectionMotion.tabs(tabs, selected, SelectionMotion.position(shelfTabs, selected));
        shelfTabs = tabs;
        if (tablet && config.screenWidthDp >= 760 && config.fontScale <= 1.35f) {
            // Share the title row on wide screens, leaving more vertical space for book covers.
            inlineShelfTabs = tabs;
            tabBalance = new android.widget.Space(this);
            int index = bookshelfTopBar.indexOfChild(findViewById(R.id.historyButton));
            bookshelfTopBar.addView(tabs, index, Ink.size(this, 324, -2));
            LinearLayout.LayoutParams spacer = new LinearLayout.LayoutParams(0, 1, 1);
            readingTimeText.getLayoutParams().width = dpToPx(162);
            bookshelfTopBar.addView(tabBalance, index + 1, spacer);
            if (scrollWithBooks) shelfHeading.arrange(true, null);
        } else if (scrollWithBooks) {
            shelfHeading.arrange(true, tabs);
        } else {
            LinearLayout.LayoutParams tabParams = Ink.size(this, -1, -2);
            tabParams.bottomMargin = dpToPx(12);
            shelfIntro.addView(tabs, tabParams);
        }
        if (comicShelf && currentBooks.isEmpty()) {
            shelfIntro.addView(ShelfArt.comicWelcome(this,v->searchComics()));
            LinearLayout panel=ComicUi.group(shelfIntro,"");
            ((LinearLayout.LayoutParams)panel.getLayoutParams()).topMargin=dpToPx(12);
            ComicUi.option(panel,5,"寻找第一部漫画","在线搜索、查看目录或收藏",this::searchComics);
            ComicUi.option(panel,18,"添加已有漫画","导入本地文件或连接个人书库",this::addComic);
            return;
        }
        if (scrollWithBooks && showHero && comicShelf && prefs.getBoolean("comicHero", true)) {
            View carousel = ComicUi.carousel(this, currentBooks, this::openFromShelf);
            int h = 112 + (int) (88 * Math.max(0, config.fontScale - 1));
            if (carousel != null) novelResumeCard.addView(carousel, -1, dpToPx(h));
        } else if (scrollWithBooks && showHero && !comicShelf && !recentNovels.isEmpty()
                && prefs.getBoolean("novelHero", true)) {
            View pager = ResumeShelf.create(this, recentNovels, this::openFromShelf);
            novelResumeCard.addView(pager, -1, -2);
        } else if (!comicShelf && currentBooks.isEmpty()) {
            shelfIntro.addView(ShelfArt.hero(this, null, v -> importButton.performClick()), -1, -2);
        }
        LinearLayout bar=Ink.row(this);
        Ink.pad(bar,0,8,0,5);
        (scrollWithBooks ? novelFilters : shelfIntro).addView(bar, -1, -2);
        if(!currentBooks.isEmpty()){
            android.widget.HorizontalScrollView scroll;
            LinearLayout filters;
            if (tablet || !comicShelf) {
                TabletShelfFilters row = new TabletShelfFilters(this);
                filters = row.choices;
                bar.addView(row, Ink.flex());
                scroll = null;
            } else {
                scroll = new android.widget.HorizontalScrollView(this);
                scroll.setHorizontalScrollBarEnabled(false);
                filters = Ink.row(this);
                scroll.addView(filters);
                bar.addView(scroll, Ink.flex());
            }
            for(String name:comicShelf?new String[]{CATEGORY_ALL,"漫画作品","插画","关注",CATEGORY_READING,"未读","追更中",CATEGORY_FINISHED}:
                    new String[]{CATEGORY_ALL,CATEGORY_READING,CATEGORY_FINISHED, NovelFilters.UNREAD,
                            NovelFilters.UPDATED, NovelFilters.NEW, NovelFilters.LATER}){
                TextView choice=Ink.text(this,CATEGORY_FINISHED.equals(name)?"已读完":name,16,
                        name.equals(categoryFilter)?Ink.ACCENT:Ink.MUTED,name.equals(categoryFilter));
                Ink.pad(choice,10,6,10,6);
                choice.setMinHeight(dpToPx(48));
                choice.setTextSize(14);
                choice.setSelected(name.equals(categoryFilter));
                choice.setGravity(android.view.Gravity.CENTER);
                Ink.ripple(choice);
                if(comicShelf){
                    if("追更中".equals(name)){
                        int n=0;
                        for(BookEntity b:currentBooks)if(b.unread>0 && b.comicUpdateAt>b.comicReadAt
                                && comicSources.tracking(b.comicSource, b.id))n++;
                        choice.setText(n==0?"追更":"追更 "+n);
                    }
                }
                if(choice.isSelected()){
                    choice.setBackground(Ink.shape(this,Ink.SOFT,15));
                    if (scroll != null) choice.post(()->scroll.scrollTo(Math.max(0,choice.getLeft()-(scroll.getWidth()-choice.getWidth())/2),0));
                }
                choice.setOnClickListener(v->{
                    if(comicShelf && "关注".equals(name)){new PixivLibrary(this).showFollows(this);return;}
                    if (categoryFilter.equals(name)) { shelfTop(); return; }
                    categoryFilter=name;submitSortedBooks();updateGroupHeader();
                    viewport.top(false);
                });
                filters.addView(choice);
            }
        }else bar.addView(Ink.text(this,"随手读",22,Ink.TEXT,true),Ink.flex());
        if(comicShelf) {
            bar.addView(ComicUi.button(this,16,"漫画排序",this::comicSort),Ink.size(this,48,48));
            return;
        }
        TextView search=Ink.text(this,"在线搜书",14,Ink.ACCENT,true);
        search.setCompoundDrawables(Ink.icon(this,5,Ink.ACCENT,16),null,null,null);
        search.setCompoundDrawablePadding(dpToPx(4));Ink.pad(search,3,10,2,10);
        search.setOnClickListener(v -> Ink.navigate(this, 1));
        search.setMinHeight(dpToPx(48));
        Ink.ripple(search);
        bar.addView(search);
        if(!currentBooks.isEmpty())return;
        LinearLayout row=Ink.row(this);row.setGravity(android.view.Gravity.TOP);shelfIntro.addView(row);
        for(int n=0;n<3;n++){
            final int i=n;
            LinearLayout.LayoutParams p=Ink.flex();if(n!=0)p.leftMargin=dpToPx(14);
            row.addView(ShelfArt.classic(this,i,v->executor.execute(()->{
                try{
                    long id=ShelfArt.importClassic(this,database,i);
                    runOnUiThread(()->{if(!isFinishing()&&!isDestroyed())startActivity(ReaderActivity.createIntent(this,id));});
                }catch(Exception failure){runOnUiThread(()->Toast.makeText(this,"试读载入失败",Toast.LENGTH_SHORT).show());}
            })),p);
        }
        if(!OnboardingManager.isChecklistDismissed(this)){
            LinearLayout tips=Ink.column(this);tips.setBackground(Ink.card(this,20));Ink.pad(tips,18,12,18,14);
            LinearLayout.LayoutParams p=Ink.size(this,-1,-2);p.topMargin=dpToPx(22);shelfIntro.addView(tips,p);
            LinearLayout heading=Ink.row(this);heading.addView(Ink.text(this,"初次见面",18,Ink.TEXT,true),Ink.flex());
            TextView close=Ink.text(this,"×",24,Ink.MUTED,false);Ink.pad(close,10,0,6,0);
            close.setContentDescription("关闭引导");close.setOnClickListener(v->{OnboardingManager.dismissChecklist(this);updateOnboardingChecklist();renderIntro();});
            close.setGravity(android.view.Gravity.CENTER);
            Ink.ripple(close);
            heading.addView(close,Ink.size(this,48,48));tips.addView(heading);
            for(int i=0;i<3;i++){
                final int pos=i;TextView option=Ink.text(this,new String[]{"本机导入 · TXT / EPUB","发现 · 在线搜书","我的 · WebDAV 同步"}[i],14,Ink.ACCENT,false);
                option.setOnClickListener(v->{if(pos==0)importButton.performClick();else if(pos==1)Ink.navigate(this,1);else startActivity(new Intent(this,SyncActivity.class));});
                option.setCompoundDrawables(Ink.icon(this,new int[]{6,5,35}[i],Ink.ACCENT,18),null,
                        Ink.icon(this,20,Ink.MUTED,16),null);
                option.setCompoundDrawablePadding(dpToPx(10));
                option.setMinHeight(dpToPx(48));
                Ink.ripple(option);
                tips.addView(option);
            }
        }
    }

    void refreshComicBooks() {loadBooks();}
    private int comicOrder;
    private void loadBooks() {
        // An earlier background refresh may still be queued when the reader closes.
        long returning = openingReader ? -1 : returnBookId;
        executor.execute(() -> {
            List<BookEntity> books = database.bookDao().getAll();
            Map<Long, BookEntity> manga = new HashMap<>();
            for (BookEntity book : books) {
                BooksAdapter.readFileState(book);
                if (book.isRemoteManga()) manga.put(book.id, book);
            }
            if (!manga.isEmpty()) MangaShelf.populateShelf(this, database, manga);
            List<BookEntity> recent = ShelfReading.load(this, books, database.chapterDao());
            List<FolderMetaEntity> folderMetas = ShelfFolders.load(database, books);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                allBooks.clear();
                allBooks.addAll(books);
                recentNovels = recent;
                refreshShelfBooks();
                if (currentBooks.isEmpty() || (isRealFolderFilter() && currentBooks.stream()
                        .noneMatch(b -> folderName().equals(normalizeCategory(b.category))))) {
                    categoryFilter = CATEGORY_ALL;
                }
                booksLoaded = true;
                for (BookEntity b : books) if (Covers.missing(b) && coverAttempts.add(b.id)) Covers.enqueue(this,b.id);
                currentFolderMetas.clear();
                currentFolderMetas.addAll(folderMetas);
                if (pendingSelection != null) {
                    if (mainTab == TAB_BOOKSHELF) adapter.restoreSelection(pendingSelection);
                    pendingSelection = null;
                }
                submitSortedBooks();
                if (!openingReader && returning > 0 && returning == returnBookId) {
                    boolean byReading = comicShelf ? comicOrder == 0
                            : sortMode == SORT_RECENT && !NovelFilters.NEW.equals(categoryFilter);
                    if (byReading && mainTab == TAB_BOOKSHELF && !adapter.isSelectionMode()
                            && viewport.followReading(returning, returnBookPosition)) {
                        shelfMotion.settleRows();
                    }
                    returnBookId = -1;
                }
                updateGroupHeader();
                // Restore the app bar and book position together, once the card can be measured.
                findViewById(R.id.shelfScrollHost).setVisibility(View.VISIBLE);
                if (restoreShelf) {
                    restoreShelf = false;
                    viewport.restore(comicShelf, categoryFilter);
                }
                updateHomePageStats();
                updateOnboardingChecklist();
                showTutorial();
            });
        });
    }

    private void switchMainTab(int tab) {
        if (tab != mainTab && mainTab == TAB_BOOKSHELF) rememberShelf();
        mainTab = tab;
        if (tab == TAB_HOME && adapter != null && adapter.isSelectionMode()) {
            exitSelectionMode();
        }
        boolean showBookshelf = tab == TAB_BOOKSHELF;
        bookshelfPage.setVisibility(showBookshelf ? View.VISIBLE : View.GONE);
        homePage.setVisibility(showBookshelf ? View.GONE : View.VISIBLE);
        if(booksLoaded) Ink.reveal(showBookshelf?bookshelfPage:homePage);
        LinearLayout nav = findViewById(R.id.bottomNavBar);
        Ink.nav(this, nav, showBookshelf ? 0 : 4);
        // Both destinations live in this activity. Starting it again interrupts the indicator,
        // re-queries the library and can discard a pending touch during the window transition.
        if (showBookshelf) {
            nav.getChildAt(0).setOnClickListener(v -> shelfTop());
            nav.getChildAt(4).setOnClickListener(v -> switchMainTab(TAB_HOME));
        } else {
            nav.getChildAt(0).setOnClickListener(v -> switchMainTab(TAB_BOOKSHELF));
        }
        updateHomePageStats();
    }

    private void updateHomePageStats() {
        if (homeReadingTimeText != null && readingTimeText != null) {
            homeReadingTimeText.setText(goalText);
        }
        if (homeBookCountText == null || homeReadingCountText == null || homeFinishedCountText == null) {
            return;
        }
        int finishedCount = 0;
        for (BookEntity book : allBooks) {
            if (book.finishedAt > 0L) {
                finishedCount++;
            }
        }
        int totalCount = allBooks.size();
        int readingCount = Math.max(0, totalCount - finishedCount);
        homeBookCountText.setText(getString(R.string.shelf_book_count, totalCount));
        homeReadingCountText.setText(getString(R.string.shelf_book_count, readingCount));
        homeFinishedCountText.setText(getString(R.string.shelf_book_count, finishedCount));
    }

    private void updateOnboardingChecklist() {
        if (onboardingChecklist == null || onboardingChecklistItems == null) {
            return;
        }
        boolean hasBook = !allBooks.isEmpty();
        boolean visitedSearch = OnboardingManager.hasVisitedOnlineSearch(this);
        boolean openedReader = OnboardingManager.hasOpenedReader(this);
        boolean enabledSync = SyncPreferences.isEnabled(this);
        int completed = (hasBook ? 1 : 0) + (visitedSearch ? 1 : 0)
                + (openedReader ? 1 : 0) + (enabledSync ? 1 : 0);
        String done = getString(R.string.profile_check_done);
        String pending = getString(R.string.profile_check_pending);
        onboardingChecklistItems.setText(getString(R.string.profile_checklist_progress,
                hasBook ? done : pending, visitedSearch ? done : pending,
                openedReader ? done : pending, enabledSync ? done : pending));
        boolean hidden = OnboardingManager.isChecklistDismissed(this) || completed == 4;
        onboardingChecklist.setVisibility(hidden ? View.GONE : View.VISIBLE);
    }

    private View guideMenu;
    private int beforeTour=-1;
    private String beforeFilter;

    private void removeMenuPreview(){
        if(guideMenu!=null){
            ((ViewGroup)guideMenu.getParent()).removeView(guideMenu);
            guideMenu=null;
        }
    }

    private View comicTarget(Topic topic) {
        if(beforeTour<0) {
            beforeTour=mainTab;
            beforeFilter=categoryFilter;
        }
        if(mainTab!=TAB_BOOKSHELF)switchMainTab(TAB_BOOKSHELF);
        if(!comicShelf || !CATEGORY_ALL.equals(categoryFilter)){
            comicShelf=true;
            categoryFilter=CATEGORY_ALL;
            applyLayoutManager();
            configureShelf();
            refreshShelfBooks();
            submitSortedBooks();
            updateGroupHeader();
        }
        switch(topic){
            case SHELF:return bookshelfPage.findViewWithTag("comicGuideTab");
            case ADD:return findViewById(R.id.historyButton);
            case SEARCH:
            case PIXIV:return findViewById(R.id.searchButton);
            case MORE:return findViewById(R.id.moreButton);
            case RULES:
                launchDemo(ComicSettingsActivity.class);
                return null;
            default:break;
        }
        ComicUi.Menu preview=shelfMenu("漫画书架");
        fillComicMenu(preview);
        guideMenu=Ink.previewSheet(this,preview.dialog);
        return preview.box.findViewWithTag(topic);
    }

    private void finishComicPreview() {
        if(beforeTour<0)return;
        comicShelf=prefs.getBoolean(KEY_COMIC_SHELF,false);
        categoryFilter=beforeFilter;
        applyLayoutManager();
        configureShelf();
        refreshShelfBooks();
        submitSortedBooks();
        updateGroupHeader();
        switchMainTab(beforeTour);
        beforeTour=-1;
    }

    private void showTutorial() {
        if (isFinishing() || isDestroyed() || OnboardingCoachMark.visible(this)
                || !tutorialReady) return;
        Step step = OnboardingManager.current(this);
        removeMenuPreview();
        ComicGuideProgress guide=new ComicGuideProgress(this);
        ComicGuideProgress.Route route=guide.route(step);
        if(route!=ComicGuideProgress.Route.NONE) {
            if(booksLoaded)ComicTutorial.shelf(this,guide,route,this::comicTarget,this::showTutorial);
            return;
        }
        finishComicPreview();
        if (step == null) return;
        View target = null;
        if (!step.welcome()) {
            switch (step) {
                case DISCOVER:
                case PLAZA:
                    ViewGroup nav = findViewById(R.id.bottomNavBar);
                    target = nav.getChildAt(step == Step.DISCOVER ? 1 : 2);
                    break;
                case SEARCH:
                case SOURCES:
                case FORMAT:
                case TASKS:
                    launchDemo(OnlineSearchActivity.class);
                    return;
                case SITES:
                case CHARTS:
                    launchDemo(PlazaActivity.class);
                    return;
                case IMPORT:
                case ACCOUNT:
                case SYNC:
                case DOWNLOADS:
                case CACHE:
                    if (mainTab != TAB_HOME) switchMainTab(TAB_HOME);
                    if (step == Step.IMPORT) target = findViewById(R.id.homeImportButton);
                    else if (step == Step.ACCOUNT) target = homeAccountButton;
                    else if (step == Step.SYNC) target = syncButton;
                    else if (step == Step.DOWNLOADS) target = downloadsButton;
                    else target = cacheButton;
                    break;
                default:
                    if (!booksLoaded) return;
                    if (allBooks.stream().anyMatch(book -> !book.isComic()
                            && book.totalChapters > 0)) {
                        launchDemo(ReaderActivity.class);
                        return;
                    }
                    step = Step.EMPTY;
                    if (mainTab != TAB_HOME) switchMainTab(TAB_HOME);
                    target = findViewById(R.id.homeImportButton);
            }
        }
        OnboardingCoachMark.show(this, step, target, this::showTutorial);
    }

    private void launchDemo(Class<?> screen) {
        tutorialReady = false;
        startActivity(new Intent(this, screen).putExtra(OnboardingManager.DEMO, true));
    }

    private void updateHomeAvatar() {
        if (homeAvatarButton != null) {
            UserProfile.applyAvatar(homeAvatarButton, this, dpToPx(58));
        }
    }

    private void updateHomeUserName() {
        if (homeTitleText != null) {
            homeTitleText.setText(UserProfile.name(this));
        }
    }

    private void showAccounts() {
        PlatformAccounts.show(this, () -> accountLogin.launch(BrowserActivity.fanqieLogin(this, null)),
                () -> homeAccountButton.setText(PlatformAccounts.label(this)));
    }

    private void showUserProfilePanel() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        TextView avatar = new TextView(this);
        UserProfile.applyAvatar(avatar, this, dpToPx(76));
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dpToPx(76), dpToPx(76));
        avatarParams.setMargins(0, 0, 0, dpToPx(10));
        content.addView(avatar, avatarParams);

        TextView name = createDialogTitle(UserProfile.name(this));
        name.setGravity(android.view.Gravity.CENTER);
        content.addView(name);

        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        content.addView(menu, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        menu.addView(createProfileOption("更改头像", v -> {
            dialog.dismiss();
            avatarLauncher.launch(new String[]{"image/*"});
        }));
        menu.addView(createProfileOption("更改名称", v -> {
            dialog.dismiss();
            showChangeUserNameDialog();
        }));
        menu.addView(createProfileOption("通用设置", v -> {
            dialog.dismiss();
            showGeneralSettingsDialog();
        }));
        menu.addView(createProfileOption("关于软件", v -> {
            dialog.dismiss();
            showAboutSoftwareDialog();
        }));
        menu.addView(createProfileOption("开源说明", v -> {
            dialog.dismiss();
            showOpenSourceNoticeDialog();
        }));

        showPlainDialog(dialog,content);
    }

    private TextView createProfileOption(String text, View.OnClickListener listener) {
        TextView option = createDialogOption(text, listener);
        option.setMinHeight(dpToPx(52));
        option.setPadding(dpToPx(18), 0, dpToPx(18), 0);
        return option;
    }

    private void showChangeUserNameDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("更改名称"));
        EditText input = dialogInput();
        input.setSingleLine(true);
        input.setText(UserProfile.name(this));
        input.setSelectAllOnFocus(true);
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        showEditor(dialog,content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"保存",true,v -> {
            String newName = input.getText().toString().trim();
            if (!isValidUserName(newName)) {
                Toast.makeText(this, "名称需为中文0-10字、英文0-20字母，可混搭", Toast.LENGTH_SHORT).show();
                return;
            }
            UserProfile.saveName(this, newName);
            updateHomeUserName();
            updateHomeAvatar();
            dialog.dismiss();
            Toast.makeText(this, "名称已更新", Toast.LENGTH_SHORT).show();
        }));
        input.requestFocus();
    }

    private boolean isValidUserName(String name) {
        if (name == null) {
            return false;
        }
        int chineseCount = 0;
        int englishCount = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (isChineseChar(c)) {
                chineseCount++;
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                englishCount++;
            } else {
                return false;
            }
        }
        return chineseCount <= 10 && englishCount <= 20;
    }

    private boolean isChineseChar(char c) {
        return c >= '\u4E00' && c <= '\u9FFF';
    }

    private void showGeneralSettingsDialog() {
        ComicUi.Menu menu=new ComicUi.Menu(this,"通用设置");
        menu.add(29,"界面颜色",Ink.choiceName(this),()->{
            getIntent().putExtra("section",mainTab==TAB_HOME?4:0);
            Ink.chooseTheme(this);
        });
        menu.add(34,"阅读主题跟随系统",UserProfile.followSystemTheme(this)?"已开启":"已关闭",()->{
            boolean enabled=!UserProfile.followSystemTheme(this);
            UserProfile.setFollowSystemTheme(this,enabled);
            Toast.makeText(this,enabled?"已开启跟随系统":"已关闭跟随系统",Toast.LENGTH_SHORT).show();
        });
        menu.add(17,"下载正文","去广告与简繁转换",this::showDownloadTextSettings);
        menu.add(26, getString(R.string.rules_title), SourceUpdatesActivity.summary(this),
                () -> startActivity(new Intent(this, SourceUpdatesActivity.class)));
        menu.add(1,"帮助与教程",this::showGuides);
        menu.add(9,"检查软件更新","当前版本 "+getVersionName(),()->checkForAppUpdate(true));
        menu.show();
    }

    private void showGuides(){
        ComicUi.Menu menu=new ComicUi.Menu(this,"帮助与教程");
        menu.add(1,"重新查看完整新手教程",()->{
            OnboardingManager.replay(this);
            showTutorial();
        });
        menu.add(0,"漫画功能教程",()->review(ComicGuideProgress.Route.FULL));
        menu.add(21,"漫画阅读器教程",()->review(ComicGuideProgress.Route.READER_PREVIEW));
        menu.add(11,"查看本次更新内容",()->review(ComicGuideProgress.Route.NEWS));
        menu.show();
    }

    private void review(ComicGuideProgress.Route route) {
        new ComicGuideProgress(this).start(route);
        showTutorial();
    }

    private void showDownloadTextSettings() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("下载正文"));
        content.addView(createDialogMessage("设置用于新下载和追加的章节。已有正文保持不变，续传沿用开始下载时的设置。"));
        DownloadText options = DownloadText.current(this);
        android.widget.CheckBox filter = new android.widget.CheckBox(this);
        filter.setText("过滤第三方书源的广告");
        filter.setTextColor(Ink.TEXT);
        filter.setTextSize(16);
        filter.setChecked(options.filter);
        filter.setMinHeight(dpToPx(48));
        content.addView(filter);
        content.addView(createDialogMessage("此选项不影响番茄原生和 Tomato 下载。"));
        content.addView(createDivider());
        android.widget.RadioGroup group = new android.widget.RadioGroup(this);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            content.addView(createDialogMessage("简繁转换仅处理正文，目录标题保持原样。"));
            for (DownloadText.Script script : DownloadText.Script.values()) {
                android.widget.RadioButton radio = new android.widget.RadioButton(this);
                radio.setId(View.generateViewId());
                radio.setText(script.label);
                radio.setTextSize(16);
                radio.setTextColor(Ink.TEXT);
                radio.setMinHeight(dpToPx(46));
                radio.setTag(script);
                group.addView(radio);
                if (script == options.script) group.check(radio.getId());
            }
            content.addView(group);
        } else {
            content.addView(createDialogMessage("简繁转换需要 Android 10 或更高版本。"));
        }
        dialogActions(content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"保存",true,v -> {
            View selected = group.findViewById(group.getCheckedRadioButtonId());
            DownloadText.Script script = selected == null ? DownloadText.Script.ORIGINAL
                    : (DownloadText.Script) selected.getTag();
            new DownloadText(filter.isChecked(), script).save(this);
            dialog.dismiss();
            Toast.makeText(this, "下载正文设置已保存", Toast.LENGTH_SHORT).show();
        }));
        showPlainDialog(dialog,content);
    }

    private void checkForAppUpdate(boolean manual) {
        if (isFinishing() || isDestroyed() || appUpdateCheckInFlight) return;
        if (!manual && (OnboardingManager.current(this) != null || OnboardingCoachMark.visible(this))) return;
        long now = System.currentTimeMillis();
        if (!manual && now - prefs.getLong(KEY_LAST_APP_UPDATE_CHECK, 0L)
                < APP_UPDATE_CHECK_INTERVAL_MILLIS) return;
        if (!manual) prefs.edit().putLong(KEY_LAST_APP_UPDATE_CHECK, now).apply();
        appUpdateCheckInFlight = true;
        AppUpdateChecker.check(this, (release, error) -> {
            appUpdateCheckInFlight = false;
            if (isFinishing() || isDestroyed()) return;
            if (error != null) {
                if (manual) Toast.makeText(this, "检查更新失败，请检查网络", Toast.LENGTH_SHORT).show();
                return;
            }
            if (release == null || !release.isNewerThan(getVersionName())) {
                if (manual) Toast.makeText(this, "当前已是最新版本", Toast.LENGTH_SHORT).show();
                return;
            }
            if (release.versionName.equals(prefs.getString(KEY_IGNORED_APP_UPDATE, ""))) return;
            showAppUpdateDialog(release);
        });
    }

    private void showAppUpdateDialog(AppUpdateChecker.ReleaseInfo release) {
        if (OnboardingManager.current(this) != null || OnboardingCoachMark.visible(this)) return;
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("发现新版本 " + release.versionName));
        String notes = release.notes == null ? "" : release.notes.trim();
        if (notes.length() > 1600) notes = notes.substring(0, 1600) + "…";
        String message = "当前版本 " + getVersionName() + "\n"
                + (notes.isEmpty() ? "有新的版本可用。" : "\n" + notes);
        TextView details = createDialogMessage(message);
        content.addView(details);
        if (!release.downloadUrl.isEmpty()) {
            content.addView(createDialogOption("立即下载 APK", v -> {
                dialog.dismiss();
                openUpdateUrl(release.downloadUrl);
            }));
        }
        content.addView(createDialogOption("查看发布说明", v -> openUpdateUrl(release.pageUrl)));
        content.addView(createDialogOption("忽略此版本", v -> {
            prefs.edit().putString(KEY_IGNORED_APP_UPDATE, release.versionName).apply();
            dialog.dismiss();
        }));
        content.addView(createDialogOption("稍后提醒", v -> dialog.dismiss()));
        showPlainDialog(dialog,content);
    }

    private void openUpdateUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开下载页面", Toast.LENGTH_SHORT).show();
        }
    }

    private void showClearCacheDialog() {
        ComicUi.Menu menu=new ComicUi.Menu(this,"清除缓存");
        menu.add(17,"清除在线章节缓存",this::clearOnlineChapterCache);
        menu.add(26,"清除浏览器缓存","保留网站登录状态",this::clearBrowserCache);
        menu.add(4,"清除历史头像图片",()->confirmCleanup("清除历史头像图片","头像将恢复为默认样式。",()->{
            UserProfile.clearAvatar(this);
            updateHomeAvatar();
            Toast.makeText(this,"已清除头像",Toast.LENGTH_SHORT).show();
        }));
        menu.add(29,"清除背景图片",()->confirmCleanup("清除背景图片","书架将恢复默认背景。",()->{
            prefs.edit().remove(KEY_BOOKSHELF_BG_URI).apply();
            applyBookshelfBackground();
            Toast.makeText(this,"已清除背景图片",Toast.LENGTH_SHORT).show();
        }));
        LinearLayout records=ComicUi.group(menu.body,"记录与统计");
        cleanupRow(menu,records,"清除阅读记录","小说和漫画的阅读进度将重置。已开启自动同步时，变更也会同步。",this::clearReadingRecords);
        cleanupRow(menu,records,"清除导入记录","将清空导入历史，书架上的书籍会保留。",this::clearImportRecords);
        cleanupRow(menu,records,"清除阅读统计","累计阅读时长和每日统计都将清空。",this::clearReadingStats);
        menu.show();
    }

    private void cleanupRow(ComicUi.Menu menu,LinearLayout group,String title,String message,Runnable confirm) {
        TextView row=createDialogOption(title,v->{
            menu.dialog.dismiss();
            confirmCleanup(title,message,confirm);
        });
        Ink.pad(row,16,10,16,10);
        row.setTextColor(Ink.danger());
        group.addView(row);
    }

    private void confirmCleanup(String title,String message,Runnable confirm) {
        confirmRemoval(title,message,"清除",confirm);
    }

    private void clearReadingRecords() {
        executor.execute(() -> {
            clearReadingProgress(database, getSharedPreferences("comic_sources", MODE_PRIVATE));
            ShelfReading.clear(this);
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                loadBooks();
                Toast.makeText(this, "已清除阅读记录", Toast.LENGTH_SHORT).show();
            });
        });
    }

    static void clearReadingProgress(AppDatabase database, SharedPreferences comics) {
        database.bookDao().clearReadingProgress(System.currentTimeMillis());
        SharedPreferences.Editor changes = comics.edit();
        for (String key : comics.getAll().keySet()) {
            if (key.startsWith("readAt.") || key.startsWith("read.")) changes.remove(key);
        }
        changes.apply();
    }

    private void clearImportRecords() {
        executor.execute(() -> {
            database.importRecordDao().deleteAll();
            runOnUiThread(() -> Toast.makeText(this, "已清除导入记录", Toast.LENGTH_SHORT).show());
        });
    }

    private void clearReadingStats() {
        prefs.edit().remove(KEY_TOTAL_READING_MILLIS).apply();
        executor.execute(() -> {
            database.dailyReadingDao().deleteAll();
            runOnUiThread(() -> {
                updateReadingTimeText();
                Toast.makeText(this, "已清除阅读统计", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void clearOnlineChapterCache() {
        if (OnlineDownloadService.isRunning()) {
            Toast.makeText(this, "下载进行中，暂时不能清除在线章节缓存", Toast.LENGTH_SHORT).show();
            return;
        }
        executor.execute(() -> {
            File directory = new File(getCacheDir(), "online_chapters");
            deleteRecursively(directory);
            directory.mkdirs();
            runOnUiThread(() -> Toast.makeText(this, "已清除在线章节缓存", Toast.LENGTH_SHORT).show());
        });
    }

    private void clearBrowserCache() {
        try {
            WebView cacheCleaner = new WebView(this);
            cacheCleaner.clearCache(true);
            cacheCleaner.destroy();
            Toast.makeText(this, "已清除浏览器缓存，网站登录状态已保留", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "清除浏览器缓存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showAboutSoftwareDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        content.addView(createDialogTitle("关于软件"));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_app_icon);
        icon.setAdjustViewBounds(true);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dpToPx(86), dpToPx(86));
        iconParams.setMargins(0, dpToPx(12), 0, dpToPx(20));
        content.addView(icon, iconParams);

        TextView name = createDialogMessage(getString(R.string.app_name) + " " + getVersionName());
        name.setGravity(android.view.Gravity.CENTER);
        name.setTextSize(19f);
        name.setTextColor(Ink.TEXT);
        content.addView(name);

        TextView words = createDialogMessage("开发者的话：来点彩蛋找一找，找一找。");
        words.setGravity(android.view.Gravity.CENTER);
        words.setPadding(0, dpToPx(24), 0, dpToPx(12));
        final int[] easterTapCount = {0};
        words.setOnClickListener(v -> {
            easterTapCount[0]++;
            if (easterTapCount[0] >= 5) {
                easterTapCount[0] = 0;
                showDeveloperEasterEggDialog();
            }
        });
        content.addView(words);

        showPlainDialog(dialog,content);
    }

    private void showOpenSourceNoticeDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("开源说明"));
        content.addView(createDialogMessage("Zeroria · Android\nCopyright © 2026 wjnocal\n\n"
                + "项目自有代码采用 GNU AGPL 第 3 版（AGPL-3.0-only）。可以按协议使用、修改、分发和商用。"
                + "分发修改版时请标明修改并提供对应源码。软件在法律允许的范围内不提供担保。"));
        content.addView(createDialogMessage("项目源码与发布记录（长按复制）"));
        String projectUrl = "https://github.com/wjnocal/Zeroria-Android";
        TextView urlView = createDialogMessage(projectUrl);
        urlView.setTextColor(Ink.ACCENT);
        urlView.setOnClickListener(v -> startActivity(BrowserActivity.createIntent(this, projectUrl)));
        urlView.setTypeface(null, android.graphics.Typeface.BOLD);
        urlView.setOnLongClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name) + " GitHub", projectUrl));
                Toast.makeText(this, "已复制项目地址", Toast.LENGTH_SHORT).show();
            }
            return true;
        });
        content.addView(urlView);

        content.addView(createDivider());
        addLicenseOption(content, "GNU AGPL 第 3 版全文", "LICENSE");
        addLicenseOption(content, "版权、品牌与素材使用规则", "NOTICE");
        content.addView(createDivider());
        addLicenseOption(content, "第三方组件与书源声明", "THIRD_PARTY_NOTICES");
        try {
            String[] files = getAssets().list("licenses");
            if (files != null) {
                for (String file : files) {
                    if (file.endsWith(".txt")) {
                        String title = file.substring(0, file.length() - 4).replace('-', ' ');
                        addLicenseOption(content, title, file);
                    }
                }
            }
        } catch (IOException unavailable) {
            content.addView(createDialogMessage("无法列出第三方许可文件，请前往项目仓库查看。"));
        }
        content.addView(createDialogOption("关闭", v -> dialog.dismiss()));
        showPlainDialog(dialog,content);
    }

    private void addLicenseOption(LinearLayout content, String title, String file) {
        content.addView(createDialogOption(title, v -> showLicenseText(title, file)));
    }

    private void showLicenseText(String title, String file) {
        try (InputStream input = getAssets().open("licenses/" + file)) {
            Dialog dialog = createPlainDialog();
            LinearLayout content = createDialogContent();
            content.addView(createDialogTitle(title));
            TextView text = createDialogMessage(readUtf8(input));
            text.setTextSize(15f);
            text.setTextIsSelectable(true);
            content.addView(text);
            content.addView(createDialogOption("返回", v -> dialog.dismiss()));
            showPlainDialog(dialog,content);
        } catch (IOException unavailable) {
            Toast.makeText(this, "无法读取许可文件，请前往项目仓库查看", Toast.LENGTH_SHORT).show();
        }
    }

    private void showDeveloperEasterEggDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("彩蛋"));
        TextView message = createDialogMessage("你居然真的点进来了。\n\n"
                + "好吧其实这里什么都没有，你觉得彩蛋应该写什么在QQ跟我说得了。");
        message.setLineSpacing(dpToPx(3), 1.05f);
        content.addView(message);
        dialogActions(content,Ink.action(this,"知道了",true,v -> dialog.dismiss()));
        showPlainDialog(dialog,content);
    }

    private String getVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "未知版本";
        }
    }

    private void enterSelectionMode(BookEntity book) {
        adapter.setSelectionMode(true);
        adapter.setBookSelected(book, true);
        updateSelectionUi();
    }

    private void toggleBookSelection(BookEntity book) {
        adapter.toggleBookSelected(book);
        if (adapter.getSelectedCount() == 0) {
            exitSelectionMode();
        } else {
            updateSelectionUi();
        }
    }

    private void exitSelectionMode() {
        adapter.setSelectionMode(false);
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        if (adapter.isSelectionMode() && adapter.getSelectedCount() == 0) {
            adapter.setSelectionMode(false);
        }
        renderIntro();
        boolean selectionMode = adapter.isSelectionMode();
        bookshelfTopBar.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        boolean entering=selectionMode && selectionBar.getVisibility()!=View.VISIBLE;
        selectionBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        if(entering)Ink.reveal(selectionBar);
        importButton.setVisibility(View.GONE);
        if (!selectionMode) {
            selectedCountText.setOnClickListener(null);
            selectedCountText.setClickable(false);
        } else {
            boolean single=comicShelf && adapter.getSelectedCount()==1;
            selectedCountText.setText(single?"操作  ⋯":"已选择 " + adapter.getSelectedCount() + " 本 ⋯");
            selectedCountText.setTextColor(single?Ink.ACCENT:Ink.TEXT);
            selectedCountText.setBackground(single?Ink.shape(this,Ink.SOFT,14):null);
            selectedCountText.setOnClickListener(single?v->{
                List<BookEntity> selected=adapter.getSelectedBooks();
                if (!adapter.isSelectionMode() || selected.size()!=1) {
                    updateSelectionUi();
                    return;
                }
                exitSelectionMode();
                showBookActionMenu(selected.get(0));
            }:null);
            if (!single) selectedCountText.setOnClickListener(v -> {
                ComicUi.Menu menu=new ComicUi.Menu(this,"所选书籍");
                menu.add(35,"上传到云端",()->uploadCloud(adapter.getSelectedBooks()));
                menu.show();
            });
            selectedCountText.setClickable(true);
        }
    }

    private void submitSortedBooks() {
        Set<Long> duplicates = comicShelf && "疑似重复".equals(categoryFilter)
                ? duplicateComicIds(currentBooks) : null;
        List<BookEntity> sortedBooks = new ArrayList<>(currentBooks.size());
        long now = System.currentTimeMillis();
        for (BookEntity book : currentBooks) {
            if (duplicates != null ? duplicates.contains(book.id) : matchesCategoryFilter(book, now)) {
                sortedBooks.add(book);
            }
        }
        if (sortMode == SORT_NAME) {
            Collections.sort(sortedBooks, (left, right) -> {
                int pinned = Boolean.compare(right.pinnedAt > 0, left.pinnedAt > 0);
                if (pinned != 0) return pinned;
                int title = safeText(left.title).compareToIgnoreCase(safeText(right.title));
                // Room returns recently updated books first. A read must not break ties in name order.
                return title != 0 ? title : Long.compare(left.id, right.id);
            });
        } else {
            Collections.sort(sortedBooks, (left, right) -> {
                int pinned = Boolean.compare(right.pinnedAt > 0, left.pinnedAt > 0);
                return pinned != 0 ? pinned : Long.compare(ShelfReading.sortTime(right), ShelfReading.sortTime(left));
            });
        }
        if(comicShelf) sortedBooks.sort((a,b)->{
            int pin=Boolean.compare(b.pinnedAt>0,a.pinnedAt>0);
            if (pin!=0) return pin;
            if (comicOrder==3) return safeText(a.author).compareToIgnoreCase(safeText(b.author));
            if (comicOrder==4) return a.comicSource.compareToIgnoreCase(b.comicSource);
            if (comicOrder==1) return Long.compare(b.comicUpdateAt,a.comicUpdateAt);
            if (comicOrder==2) return Long.compare(b.createdAt,a.createdAt);
            return Long.compare(b.isRemoteManga()?b.comicReadAt:b.updatedAt,a.isRemoteManga()?a.comicReadAt:a.updatedAt);
        });
        if (!comicShelf && NovelFilters.NEW.equals(categoryFilter)) {
            sortedBooks.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
        }
        if (CATEGORY_ALL.equals(categoryFilter)) {
            adapter.submitShelfItems(buildShelfItems(sortedBooks));
        } else if (isRealFolderFilter()) {
            List<Object> folderItems = new ArrayList<>();
            folderItems.addAll(sortedBooks);
            folderItems.add(new BooksAdapter.AddBookItem(folderName()));
            adapter.submitShelfItems(folderItems);
        } else {
            adapter.submitBooks(sortedBooks);
        }
        emptyView.setText(comicShelf ? "这里暂时没有漫画" : NovelFilters.empty(categoryFilter));
        emptyView.setVisibility(!currentBooks.isEmpty() && sortedBooks.isEmpty() ? View.VISIBLE : View.GONE);
        if (adapter.isSelectionMode()) updateSelectionUi();
        else renderIntro();
    }

    private static String folderFilter(String name) {
        return "未分类".equals(name) ? name : FOLDER_FILTER + name;
    }

    private boolean isRealFolderFilter() {
        return categoryFilter.startsWith(FOLDER_FILTER);
    }

    private String folderName() {
        return isRealFolderFilter() ? categoryFilter.substring(FOLDER_FILTER.length()) : categoryFilter;
    }

    private List<Object> buildShelfItems(List<BookEntity> books) {
        List<Object> items = new ArrayList<>();
        // Keep the order of the sorted input, including ties on the comic shelf.
        Map<String, List<BookEntity>> groups = new LinkedHashMap<>();
        for (BookEntity book : books) {
            String category = normalizeCategory(book.category);
            if ("未分类".equals(category)) {
                items.add(book);
            } else {
                groups.computeIfAbsent(category, ignored -> new ArrayList<>()).add(book);
            }
        }
        if (groups.isEmpty()) return items;
        Map<String, FolderMetaEntity> metadata = new HashMap<>();
        for (FolderMetaEntity row : currentFolderMetas) metadata.putIfAbsent(row.name, row);
        for (Map.Entry<String, List<BookEntity>> group : groups.entrySet()) {
            String folderName = group.getKey();
            List<BookEntity> folderBooks = group.getValue();
            FolderMetaEntity meta = metadata.get(ShelfFolders.key(folderName, comicShelf));
            items.add(new BooksAdapter.FolderItem(
                    folderName,
                    folderBooks,
                    meta == null ? 0L : meta.pinnedAt,
                    folderUpdatedAt(meta, folderBooks)
            ));
        }
        Collections.sort(items, this::compareShelfItems);
        return items;
    }

    private int compareShelfItems(Object left, Object right) {
        int pinned = Boolean.compare(itemPinnedAt(right) > 0, itemPinnedAt(left) > 0);
        if (pinned != 0) {
            return pinned;
        }
        // Preserve the selected comic ordering within each pin group.
        if (comicShelf) return 0;
        if (sortMode == SORT_NAME) {
            return itemName(left).compareToIgnoreCase(itemName(right));
        }
        return Long.compare(itemUpdatedAt(right), itemUpdatedAt(left));
    }

    private long itemPinnedAt(Object item) {
        if (item instanceof BooksAdapter.FolderItem) {
            return ((BooksAdapter.FolderItem) item).pinnedAt;
        }
        if (item instanceof BookEntity) {
            return ((BookEntity) item).pinnedAt;
        }
        return 0L;
    }

    private long itemUpdatedAt(Object item) {
        if (item instanceof BooksAdapter.FolderItem) {
            return ((BooksAdapter.FolderItem) item).updatedAt;
        }
        if (item instanceof BookEntity) {
            return ShelfReading.sortTime((BookEntity) item);
        }
        return 0L;
    }

    private String itemName(Object item) {
        if (item instanceof BooksAdapter.FolderItem) {
            return safeText(((BooksAdapter.FolderItem) item).name);
        }
        if (item instanceof BookEntity) {
            return safeText(((BookEntity) item).title);
        }
        return "";
    }

    private long folderUpdatedAt(FolderMetaEntity meta, List<BookEntity> books) {
        long updatedAt = meta == null ? 0L : meta.updatedAt;
        for (BookEntity book : books) {
            updatedAt = Math.max(updatedAt, ShelfReading.sortTime(book));
        }
        return updatedAt;
    }

    private FolderMetaEntity findFolderMeta(String folderName) {
        String normalized = ShelfFolders.key(normalizeCategory(folderName), comicShelf);
        for (FolderMetaEntity meta : currentFolderMetas) {
            if (normalized.equals(meta.name)) {
                return meta;
            }
        }
        return null;
    }

    static Set<Long> duplicateComicIds(List<BookEntity> books) {
        // Preserve equalsIgnoreCase semantics without combining the fields into a delimited key.
        Comparator<BookEntity> byWork = Comparator
                .comparing((BookEntity b) -> safeText(b.title).trim(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(b -> safeText(b.author).trim(), String.CASE_INSENSITIVE_ORDER);
        Map<BookEntity, Long> first = new TreeMap<>(byWork);
        Set<Long> matches = new HashSet<>();
        for (BookEntity book : books) {
            Long other = first.putIfAbsent(book, book.id);
            if (other != null && other != book.id) {
                matches.add(other);
                matches.add(book.id);
            }
        }
        return matches;
    }

    private boolean matchesCategoryFilter(BookEntity book, long now) {
        if (CATEGORY_ALL.equals(categoryFilter)) {
            return true;
        }
        if(comicShelf && "插画".equals(categoryFilter))return book.illustration;
        if(comicShelf && "漫画作品".equals(categoryFilter))return !book.illustration;
        if (comicShelf && "未读".equals(categoryFilter))
            return book.finishedAt==0 && (book.isRemoteManga()?book.comicReadAt==0:book.currentChapterIndex==0);
        if (comicShelf && "追更中".equals(categoryFilter))
            return book.isRemoteManga() && comicSources.tracking(book.comicSource, book.id);
        if (CATEGORY_READING.equals(categoryFilter)) {
            return book.finishedAt == 0L && (comicShelf ? !book.isRemoteManga() || book.comicReadAt>0 : book.novelReadAt>0);
        }
        if (CATEGORY_FINISHED.equals(categoryFilter)) {
            return book.finishedAt > 0L;
        }
        if (!comicShelf && !isRealFolderFilter() && !"未分类".equals(categoryFilter)) {
            return NovelFilters.matches(categoryFilter, book, now);
        }
        return folderName().equals(normalizeCategory(book.category));
    }

    private void applyLayoutManager() {
        if (recyclerView == null) {
            return;
        }
        if (tablet) {
            int cap = shelfMode() == BooksAdapter.DISPLAY_LIST ? TabletLayout.LIST_WIDTH : TabletLayout.SHELF_WIDTH;
            TabletLayout.constrain(bookshelfPage, cap);
        }
        if (shelfMode() == BooksAdapter.DISPLAY_LIST) {
            recyclerView.setLayoutManager(new LinearLayoutManager(this));
        } else {
            int count = comicShelf ? comicColumns() : novelColumns();
            recyclerView.setRequestedColumns(!tablet && comicShelf ? 0 : count);
            recyclerView.setLayoutManager(new GridLayoutManager(this, count >= 2 ? count : 3));
        }
    }

    private void exitGroupView() {
        shelfMotion.cancel();
        boolean folder = isRealFolderFilter();
        categoryFilter = CATEGORY_ALL;
        submitSortedBooks();
        updateGroupHeader();
        if (folder) viewport.restore(comicShelf, categoryFilter);
        else viewport.top(false);
    }

    private void updateGroupHeader() {
        if (groupBackButton == null || groupTitleText == null || readingTimeText == null) {
            return;
        }
        boolean inGroup = !CATEGORY_ALL.equals(categoryFilter);
        groupBackButton.setVisibility(inGroup ? View.VISIBLE : View.GONE);
        groupTitleText.setVisibility(inGroup ? View.VISIBLE : View.GONE);
        readingTimeText.setVisibility(inGroup ? View.GONE : View.VISIBLE);
        if (readingStreakBadge != null) {
            readingStreakBadge.setVisibility(View.GONE);
        }
        groupTitleText.setText(inGroup ? folderName() : "");
    }

    private void novelMenu() {
        ComicUi.Menu menu=shelfMenu("小说书架");
        menu.add(16,"书架排序",this::showSortDialog);
        menu.add(13,"书架设置", COLUMNS[novelColumns()] + " · " + JACKETS[jacketStyle()] + "封面", this::novelLayout);
        menu.add(18,"分类筛选",this::showCategoryDialog);
        menu.add(24,"导入记录",this::showImportRecordsDialog);
        menu.add(5,"在线搜书",()->findViewById(R.id.homeOnlineSearchButton).performClick());
        menu.add(26,"网页浏览器",()->findViewById(R.id.homeBrowserButton).performClick());
        menu.show();
    }

    private void uploadCloud(List<BookEntity> selection) {
        if (selection.isEmpty()) return;
        long[] ids=new long[selection.size()];
        for(int i=0;i<ids.length;i++) ids[i]=selection.get(i).id;
        exitSelectionMode();
        startActivity(new Intent(this,CloudShelfActivity.class).putExtra("localIds",ids));
    }

    private void showBookActionMenu(BookEntity book) {
        ComicUi.Menu menu=new ComicUi.Menu(this,book.title);
        menu.add(30,"详情",()->showBookDetailDialog(book));
        menu.add(35,"上传到云端",()->uploadCloud(java.util.Collections.singletonList(book)));
        if (book.isRemoteManga()) menu.add(34,"作品与目录",()->ComicUpdates.detail(this,book.id));
        else menu.add(27,"导出 TXT/EPUB",()->startExportBook(book));
        if (isBookFileMissing(book)) menu.add(9,"重新绑定",()->startRebindBook(book));
        menu.add(32,book.pinnedAt>0?"取消置顶":"置顶",()->togglePinBook(book));
        menu.add(11,book.finishedAt>0?"标为在读":"标为已读",()->toggleFinished(book));
        menu.add(18,"修改分类",()->showChangeCategoryDialog(book));
        menu.add(31,"改名",()->showRenameBookDialog(book));
        menu.add(33,"多选",()->enterSelectionMode(book));
        TextView remove=Ink.action(this,"删除",false,v->{
            menu.dialog.dismiss();
            confirmDeleteBook(book);
        });
        remove.setTextColor(Ink.danger());
        remove.setBackground(Ink.card(this,15));
        LinearLayout.LayoutParams params=Ink.size(this,-1,-2);
        params.topMargin=dpToPx(12);
        menu.body.addView(remove,params);
        menu.show();
    }

    private void showFolderActionMenu(String folderName) {
        String normalized=normalizeCategory(folderName);
        FolderMetaEntity meta=findFolderMeta(normalized);
        ComicUi.Menu menu=new ComicUi.Menu(this,normalized);
        menu.add(31,"改名",()->showRenameFolderDialog(normalized));
        menu.add(32,meta!=null && meta.pinnedAt>0?"取消置顶":"置顶",()->togglePinFolder(normalized));
        menu.add(18,"解散分类",()->dissolveFolder(normalized));
        menu.show();
    }

    private void showRenameBookDialog(BookEntity book) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("改名"));

        EditText input = dialogInput();
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(book.title);
        input.setSelectAllOnFocus(true);
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        showEditor(dialog,content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"保存",true,v -> {
            String newTitle = input.getText().toString().trim();
            if (newTitle.isEmpty()) {
                Toast.makeText(this, "书名不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            renameBook(book, newTitle);
        }));
        input.requestFocus();
    }

    private void renameBook(BookEntity book, String newTitle) {
        if (newTitle.equals(book.title)) {
            return;
        }
        book.title = newTitle;
        markBookForSync(book);
        executor.execute(() -> {
            database.bookDao().update(book);
            runOnUiThread(() -> {
                Toast.makeText(this, "已改名", Toast.LENGTH_SHORT).show();
                loadBooks();
            });
        });
    }

    private void showRenameFolderDialog(String folderName) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("分类改名"));

        EditText input = dialogInput();
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(folderName);
        input.setSelectAllOnFocus(true);
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        showEditor(dialog,content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"保存",true,v -> {
            String newName = normalizeCategory(input.getText().toString());
            if ("未分类".equals(newName)) {
                Toast.makeText(this, "分类名不能为未分类", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            renameFolder(folderName, newName);
        }));
        input.requestFocus();
    }

    private void renameFolder(String oldName, String newName) {
        String normalizedOld = normalizeCategory(oldName);
        String normalizedNew = normalizeCategory(newName);
        if (normalizedOld.equals(normalizedNew)) {
            return;
        }
        boolean comics = comicShelf;
        long now = System.currentTimeMillis();
        executor.execute(() -> {
            String removed = ShelfFolders.move(database, normalizedOld, normalizedNew, comics, now);
            SyncRepository.recordDeletion(this, "folder", removed, now);
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "已改名", Toast.LENGTH_SHORT).show();
                if (comicShelf == comics && folderFilter(normalizedOld).equals(categoryFilter)) {
                    categoryFilter = folderFilter(normalizedNew);
                }
                loadBooks();
                updateGroupHeader();
            });
        });
    }

    private void togglePinBook(BookEntity book) {
        boolean pinned = book.pinnedAt > 0;
        book.pinnedAt = pinned ? 0L : System.currentTimeMillis();
        markBookForSync(book);
        executor.execute(() -> {
            database.bookDao().update(book);
            runOnUiThread(() -> {
                Toast.makeText(this, pinned ? "已取消置顶" : "已置顶", Toast.LENGTH_SHORT).show();
                loadBooks();
            });
        });
    }

    private void togglePinFolder(String folderName) {
        String normalized = ShelfFolders.key(normalizeCategory(folderName), comicShelf);
        executor.execute(() -> {
            FolderMetaEntity meta = database.folderMetaDao().getByName(normalized);
            if (meta == null) {
                meta = new FolderMetaEntity();
                meta.name = normalized;
            }
            boolean pinned = meta.pinnedAt > 0;
            meta.pinnedAt = pinned ? 0L : System.currentTimeMillis();
            meta.updatedAt = System.currentTimeMillis();
            database.folderMetaDao().save(meta);
            SyncRepository.requestAutomatic(this);
            boolean nowPinned = !pinned;
            runOnUiThread(() -> {
                Toast.makeText(this, nowPinned ? "已置顶" : "已取消置顶", Toast.LENGTH_SHORT).show();
                loadBooks();
            });
        });
    }

    private void dissolveFolder(String folderName) {
        String normalized = normalizeCategory(folderName);
        boolean comics = comicShelf;
        long now = System.currentTimeMillis();
        executor.execute(() -> {
            String removed = ShelfFolders.move(database, normalized, "未分类", comics, now);
            SyncRepository.recordDeletion(this, "folder", removed, now);
            SyncRepository.requestAutomatic(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "已解散分类", Toast.LENGTH_SHORT).show();
                if (comicShelf == comics && folderFilter(normalized).equals(categoryFilter)) {
                    categoryFilter = CATEGORY_ALL;
                }
                loadBooks();
                updateGroupHeader();
            });
        });
    }

    private void toggleFinished(BookEntity book) {
        boolean finished = book.finishedAt > 0;
        book.finishedAt = finished ? 0L : System.currentTimeMillis();
        markBookForSync(book);
        executor.execute(() -> {
            database.bookDao().update(book);
            runOnUiThread(() -> {
                Toast.makeText(this, finished ? "已标为在读" : "已标为已读", Toast.LENGTH_SHORT).show();
                loadBooks();
            });
        });
    }

    private void showChangeCategoryDialog(BookEntity book) {
        showCategoryPickerDialog("修改分类", normalizeCategory(book.category), selectedCategory -> {
            book.category = selectedCategory;
            long now = System.currentTimeMillis();
            book.updatedAt = now;
            book.syncUpdatedAt = now;
            executor.execute(() -> {
                database.bookDao().update(book);
                saveFolderMetaIfNeeded(selectedCategory, now, book.isComic());
                runOnUiThread(() -> {
                    Toast.makeText(this, "已修改分类", Toast.LENGTH_SHORT).show();
                    if (book.isComic() == comicShelf && !CATEGORY_ALL.equals(categoryFilter)) {
                        categoryFilter = folderFilter(selectedCategory);
                    }
                    loadBooks();
                    updateGroupHeader();
                });
            });
        });
    }

    private void showCategoryPickerDialog(String title, String selectedCategory, CategoryChoiceCallback callback) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle(title));
        for (String category : buildAssignableCategoryOptions()) {
            boolean selected = category.equals(normalizeCategory(selectedCategory));
            content.addView(createDialogOption((selected ? "✓ " : "") + category, v -> {
                dialog.dismiss();
                callback.onCategorySelected(category);
            }));
        }
        content.addView(createDialogOption("+ 新建分类", v -> {
            dialog.dismiss();
            showCreateCategoryDialog(callback);
        }));
        showPlainDialog(dialog,content);
    }

    private void showCreateCategoryDialog(CategoryChoiceCallback callback) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("新建分类"));
        EditText input = dialogInput();
        input.setSingleLine(true);
        input.setHint("输入分类名称");
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        showEditor(dialog,content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"保存",true,v -> {
            String category = normalizeCategory(input.getText().toString());
            dialog.dismiss();
            callback.onCategorySelected(category);
        }));
    }

    private String originName(BookOrigin origin) {
        if (origin == null) return "";
        try {
            for (OnlineBookSource source : new OnlineSourceRepository(this).loadAllSources()) {
                if (origin.sourceId.equals(source.id)) return source.name;
            }
        } catch (Exception ignored) { }
        return origin.sourceId + "（暂不可用）";
    }

    private void showBookDetailDialog(BookEntity book) {
        executor.execute(() -> {
            int bookmarkCount = database.bookmarkDao().countForBook(book.id);
            int noteCount = database.noteDao().countForBook(book.id);
            BookOrigin origin = ("online-txt".equals(book.fileType) || "online-epub".equals(book.fileType)
                    || "remote-manga".equals(book.fileType))
                    ? database.bookDao().getOrigin(book.id) : null;
            String sourceName = book.isRemoteManga() && origin != null ? com.wjnocal.novelreader.online.ComicSources.name(origin.sourceId) : originName(origin);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Dialog dialog = createPlainDialog();
                LinearLayout content = createDialogContent();
                content.addView(createDialogTitle(book.title));
                int chapterNumber = book.totalChapters == 0 ? 0 : Math.min(book.currentChapterIndex + 1, book.totalChapters);
                int progressPercent = book.chapterProgressPercent();
                StringBuilder details = new StringBuilder();
                details.append("作者：").append(safeText(book.author).isEmpty() ? "未知" : book.author).append("\n");
                boolean comic = "epub-comic".equals(book.fileType);
                String type = "epub-comic".equals(book.fileType) ? "EPUB 漫画"
                        : "remote-manga".equals(book.fileType) ? "在线漫画"
                        : safeText(book.fileType).toUpperCase(Locale.US);
                details.append("类型：").append(type).append("\n");
                if (origin != null) details.append("原书源：").append(sourceName).append("\n");
                details.append("分类：").append(normalizeCategory(book.category)).append("\n");
                details.append(comic ? "页码：" : "章节：").append(chapterNumber).append("/").append(book.totalChapters).append("\n");
                details.append("进度：").append(progressPercent).append("%").append("\n");
                details.append("状态：").append(book.finishedAt > 0 ? "已读" : "在读").append("\n");
                details.append("预计剩余阅读时间：").append(formatEstimatedRemaining(book)).append("\n");
                details.append("书签：").append(bookmarkCount).append(" 个").append("\n");
                details.append("笔记：").append(noteCount).append(" 条").append("\n");
                long readAt = book.isComic() ? ShelfReading.sortTime(book) : book.novelReadAt;
                details.append("最近阅读：").append(readAt == 0 ? "未读" : formatDateTime(readAt)).append("\n");
                if (book.isRemoteManga()) details.append("读至：").append(book.comicPosition());
                else details.append("原文件：").append(isBookFileMissing(book) ? "文件缺失" : "存在");
                if (!safeText(book.description).isEmpty()) {
                    details.append("\n简介：").append(book.description);
                }
                content.addView(createDialogMessage(details.toString()));
                if (origin != null && !book.isRemoteManga()) {
                    CheckBox automatic = new CheckBox(this);
                    automatic.setText("仅从原书源自动更新本书");
                    automatic.setTextColor(Ink.TEXT);
                    automatic.setChecked(origin.automatic);
                    automatic.setOnCheckedChangeListener((button, checked) -> executor.execute(() ->
                            database.bookDao().setAutomatic(book.id, origin.sourceId, origin.bookUrl, checked)));
                    content.addView(automatic);
                }
                content.addView(createDialogOption("继续阅读", v -> {
                    dialog.dismiss();
                    startActivity(ReaderActivity.createIntent(MainActivity.this, book.id));
                }));
                content.addView(createDialogOption("修改分类", v -> {
                    dialog.dismiss();
                    showChangeCategoryDialog(book);
                }));
                if (isBookFileMissing(book)) {
                    content.addView(createDialogOption("重新绑定本地文件", v -> {
                        dialog.dismiss();
                        startRebindBook(book);
                    }));
                }
                content.addView(createDialogOption(book.finishedAt > 0 ? "标为在读" : "标为已读", v -> {
                    dialog.dismiss();
                    toggleFinished(book);
                }));
                showPlainDialog(dialog,content);
            });
        });
    }

    private void showAddBookToFolderDialog(String folderName) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("加入《" + folderName + "》"));
        List<BookEntity> candidates = new ArrayList<>();
        for (BookEntity book : currentBooks) {
            if (!folderName.equals(normalizeCategory(book.category))) {
                candidates.add(book);
            }
        }
        Collections.sort(candidates, (left, right) -> safeText(left.title).compareToIgnoreCase(safeText(right.title)));
        if (candidates.isEmpty()) {
            content.addView(createDialogMessage(comicShelf ? "没有可加入的漫画" : "没有可加入的小说"));
        } else {
            for (BookEntity book : candidates) {
                TextView option = createDialogOption(book.title + "\n" + normalizeCategory(book.category), v -> {
                    dialog.dismiss();
                    moveBookToFolder(book, folderName, true);
                });
                option.setMinHeight(dpToPx(58));
                content.addView(option);
            }
        }
        showPlainDialog(dialog,content);
    }

    private void moveBookToFolder(BookEntity book, String folderName, boolean stayInFolder) {
        book.category = normalizeCategory(folderName);
        long now = System.currentTimeMillis();
        book.updatedAt = now;
        book.syncUpdatedAt = now;
        executor.execute(() -> {
            database.bookDao().update(book);
            saveFolderMetaIfNeeded(folderName, now, book.isComic());
            runOnUiThread(() -> {
                Toast.makeText(this, "已加入分组：" + folderName, Toast.LENGTH_SHORT).show();
                if (stayInFolder && book.isComic() == comicShelf) {
                    categoryFilter = folderFilter(folderName);
                }
                loadBooks();
                updateGroupHeader();
            });
        });
    }

    private void showSortDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("书架排序"));
        content.addView(createDialogOption((sortMode==SORT_RECENT?"✓ ":"")+"按照最近阅读时间排序", v -> {
            sortMode = SORT_RECENT;
            prefs.edit().putInt(KEY_SORT_MODE, sortMode).apply();
            submitSortedBooks();
            dialog.dismiss();
        }));
        content.addView(createDialogOption((sortMode==SORT_NAME?"✓ ":"")+"按照名称排序", v -> {
            sortMode = SORT_NAME;
            prefs.edit().putInt(KEY_SORT_MODE, sortMode).apply();
            submitSortedBooks();
            dialog.dismiss();
        }));
        showPlainDialog(dialog,content);
    }

    private void showCategoryDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("分类筛选"));
        List<String> categories = buildCategoryOptions();
        for (String category : categories) {
            String label = category.startsWith(FOLDER_FILTER)
                    ? "分组 · " + category.substring(FOLDER_FILTER.length()) : category;
            content.addView(createDialogOption((category.equals(categoryFilter) ? "✓ " : "") + label, v -> {
                categoryFilter = category;
                submitSortedBooks();
                updateGroupHeader();
                dialog.dismiss();
            }));
        }
        showPlainDialog(dialog,content);
    }

    private List<String> buildCategoryOptions() {
        List<String> categories = new ArrayList<>();
        categories.add(CATEGORY_ALL);
        categories.add(CATEGORY_READING);
        categories.add(CATEGORY_FINISHED);
        if (!comicShelf) Collections.addAll(categories, NovelFilters.EXTRA);
        Set<String> custom = new HashSet<>();
        for (BookEntity book : currentBooks) {
            custom.add(normalizeCategory(book.category));
        }
        List<String> sorted = new ArrayList<>(custom);
        Collections.sort(sorted);
        for (String name : sorted) categories.add(folderFilter(name));
        return categories;
    }

    private List<String> buildAssignableCategoryOptions() {
        List<String> categories = new ArrayList<>();
        categories.add("未分类");
        Set<String> custom = new HashSet<>();
        for (BookEntity book : currentBooks) {
            String category = normalizeCategory(book.category);
            if (!"未分类".equals(category)) {
                custom.add(category);
            }
        }
        List<String> sorted = new ArrayList<>(custom);
        Collections.sort(sorted);
        categories.addAll(sorted);
        return categories;
    }

    private void showStatsDialog() {
        startActivity(new Intent(this, ReadingStatsActivity.class));
    }

    private void showBookshelfBackgroundDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("书架背景"));
        content.addView(createDialogOption("选择背景图片", v -> {
            dialog.dismiss();
            backgroundLauncher.launch(new String[]{"image/*"});
        }));
        content.addView(createDialogOption("透明度 30%", v -> {
            setBookshelfBackgroundAlpha(0.3f);
            dialog.dismiss();
        }));
        content.addView(createDialogOption("透明度 50%", v -> {
            setBookshelfBackgroundAlpha(0.5f);
            dialog.dismiss();
        }));
        content.addView(createDialogOption("透明度 70%", v -> {
            setBookshelfBackgroundAlpha(0.7f);
            dialog.dismiss();
        }));
        content.addView(createDialogOption("透明度 90%", v -> {
            setBookshelfBackgroundAlpha(0.9f);
            dialog.dismiss();
        }));
        content.addView(createDialogOption("恢复默认背景", v -> {
            prefs.edit().remove(KEY_BOOKSHELF_BG_URI).putFloat(KEY_BOOKSHELF_BG_ALPHA, 1f).apply();
            applyBookshelfBackground();
            dialog.dismiss();
        }));
        showPlainDialog(dialog,content);
    }

    private void handleBackgroundUri(Uri uri) {
        if (uri == null) {
            return;
        }
        persistUriPermission(uri);
        prefs.edit().putString(KEY_BOOKSHELF_BG_URI, uri.toString()).apply();
        applyBookshelfBackground();
    }

    private void persistUriPermission(Uri uri) {
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
    }

    private void setBookshelfBackgroundAlpha(float alpha) {
        prefs.edit().putFloat(KEY_BOOKSHELF_BG_ALPHA, alpha).apply();
        applyBookshelfBackground();
    }

    private void applyBookshelfBackground() {
        if (bookshelfBackground == null || prefs == null) {
            return;
        }
        String uriText = prefs.getString(KEY_BOOKSHELF_BG_URI, "");
        if (uriText == null || uriText.trim().isEmpty()) {
            bookshelfBackground.setImageDrawable(null);
        } else {
            try {
                bookshelfBackground.setImageURI(Uri.parse(uriText));
            } catch (Exception e) {
                bookshelfBackground.setImageDrawable(null);
            }
        }
        bookshelfBackground.setAlpha(prefs.getFloat(KEY_BOOKSHELF_BG_ALPHA, 1f));
    }

    private void startBackup() {
        executor.execute(() -> {
            try {
                pendingBackupJson = ShelfBackup.exportJson(database);
                runOnUiThread(() -> backupLauncher.launch(getString(R.string.app_name) + "-backup.json"));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "备份失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void writeBackupToUri(Uri uri) {
        if (uri == null || pendingBackupJson == null) {
            return;
        }
        try (OutputStream output = getContentResolver().openOutputStream(uri)) {
            if (output == null) {
                throw new IllegalArgumentException("无法打开备份文件");
            }
            output.write(pendingBackupJson.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "备份完成", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "备份失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            pendingBackupJson = null;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        // A rotation during the tour must restore the user's tab and filter, not its temporary shelf.
        state.putInt("mainTab", beforeTour>=0 ? beforeTour : mainTab);
        state.putBoolean(KEY_COMIC_SHELF, beforeTour>=0 ? prefs.getBoolean(KEY_COMIC_SHELF,false) : comicShelf);
        state.putString("shelfFilter", beforeTour>=0 ? beforeFilter : categoryFilter);
        state.putLong("returnBookId", returnBookId);
        state.putInt("returnBookPosition", returnBookPosition);
        if (pendingSelection != null) state.putLongArray("shelfSelection", pendingSelection);
        else if (adapter.isSelectionMode()) state.putLongArray("shelfSelection", adapter.selectedIds());
        state.putLong("exportBookId", pendingExportId);
        state.putString("exportFormat", pendingExportFormat);
        super.onSaveInstanceState(state);
    }

    private void startExportBook(BookEntity book) {
        if ("remote-manga".equals(book.fileType)) {
            Toast.makeText(this, "在线漫画暂不支持导出，请在有网络时阅读", Toast.LENGTH_LONG).show();
            return;
        }
        if (com.wjnocal.novelreader.online.OnlineDownloadState.isIncomplete(book)) {
            Toast.makeText(this, "请先完成下载，再导出完整书籍", Toast.LENGTH_LONG).show();
            return;
        }
        if ("epub-comic".equals(book.fileType)) {
            chooseExportTarget(book, "original");
            return;
        }
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("导出《" + book.title + "》"));
        content.addView(createDialogMessage("从本地章节生成新文件，无需联网。要保留原有排版和插图，请选原文件。"));
        content.addView(createDialogOption("导出原文件", v -> {
            dialog.dismiss();
            chooseExportTarget(book, "original");
        }));
        content.addView(createDialogOption("生成 TXT · 纯文本", v -> {
            dialog.dismiss();
            chooseExportTarget(book, "txt");
        }));
        content.addView(createDialogOption("生成 EPUB · 目录和已有封面", v -> {
            dialog.dismiss();
            chooseExportTarget(book, "epub");
        }));
        content.addView(createDialogOption("取消", v -> dialog.dismiss()));
        showPlainDialog(dialog,content);
    }

    private void chooseExportTarget(BookEntity book, String format) {
        String extension = format;
        if ("original".equals(format)) {
            if (book.originalFilePath == null || !new File(book.originalFilePath).isFile()) {
                Toast.makeText(this, "原文件不存在，请重新绑定或从本地章节生成", Toast.LENGTH_LONG).show();
                return;
            }
            extension = book.originalFilePath.toLowerCase(Locale.US).endsWith(".epub") ? "epub" : "txt";
        }
        String title = book.title == null || book.title.trim().isEmpty() ? "novel" : book.title.trim();
        title = title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceFirst("(?i)\\.(epub|txt)$", "");
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("epub".equals(extension) ? "application/epub+zip" : "text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, title + "." + extension);
        pendingExportId = book.id;
        pendingExportFormat = format;
        exportLauncher.launch(intent);
    }

    private void writeExportToUri(Uri uri) {
        long id = pendingExportId;
        String format = pendingExportFormat;
        pendingExportId = -1;
        pendingExportFormat = null;
        if (uri == null || id < 0 || format == null) return;
        Toast.makeText(this, "正在导出…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            File temporary = null;
            try {
                BookEntity book = database.bookDao().getById(id);
                if (book == null) throw new java.io.IOException("书籍已移除");
                File source;
                if ("original".equals(format)) {
                    source = new File(book.originalFilePath);
                } else {
                    temporary = File.createTempFile("export-", "." + format, getCacheDir());
                    BookExport.rebuild(temporary, book, database.chapterDao().getForBook(id), format);
                    source = temporary;
                }
                try (InputStream input = new FileInputStream(source);
                     OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new java.io.IOException("无法创建导出文件");
                    byte[] buffer = new byte[16384];
                    for (int n; (n = input.read(buffer)) != -1;) output.write(buffer, 0, n);
                }
                uiHandler.post(() -> Toast.makeText(this, "导出完成", Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                uiHandler.post(() -> Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            } finally {
                if (temporary != null) temporary.delete();
            }
        });
    }

    private void restoreFromUri(Uri uri) {
        if (uri == null) {
            return;
        }
        executor.execute(() -> {
            try {
                String json = readTextFromUri(uri);
                JSONObject root = new JSONObject(json);
                int skipped = ShelfBackup.restore(this, database, root);
                String result = skipped == 0 ? "恢复完成" : "恢复完成，跳过 " + skipped + " 本已存在或文件不完整的书";
                runOnUiThread(() -> {
                    Toast.makeText(this, result, Toast.LENGTH_LONG).show();
                    loadBooks();
                    updateReadingTimeText();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "恢复失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showSearchDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle(comicShelf ? "搜索漫画书架" : "搜索小说书架"));
        EditText input = dialogInput();
        input.setSingleLine(true);
        input.setHint("输入书名");
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        showEditor(dialog,content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"搜索",true,v -> {
            List<BookEntity> results = findBooks(input.getText().toString().trim());
            if (results.isEmpty()) {
                Toast.makeText(this, "书架里没有找到这本书", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            if (results.size() == 1) {
                locateSearchResult(results.get(0));
            } else {
                showSearchResultsDialog(results);
            }
        }));
    }

    private void showHistoryDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("最近阅读"));
        List<BookEntity> recentBooks = new ArrayList<>(mainTab == TAB_HOME ? allBooks : currentBooks);
        recentBooks.removeIf(b -> !b.isComic() && b.novelReadAt == 0);
        recentBooks.sort((left, right) -> Long.compare(ShelfReading.sortTime(right), ShelfReading.sortTime(left)));
        int count = Math.min(10, recentBooks.size());
        if (count == 0) {
            content.addView(createDialogMessage("还没有阅读记录"));
        }
        for (int i = 0; i < count; i++) {
            BookEntity book = recentBooks.get(i);
            int chapterNumber = book.totalChapters == 0 ? 0 : Math.min(book.currentChapterIndex + 1, book.totalChapters);
            TextView row = createDialogOption(book.title + "\n进度 " + chapterNumber + "/" + book.totalChapters, v -> {
                dialog.dismiss();
                startActivity(ReaderActivity.createIntent(MainActivity.this, book.id));
            });
            row.setMinHeight(dpToPx(58));
            content.addView(row);
            if (i < count - 1) {
                content.addView(createDivider());
            }
        }
        showPlainDialog(dialog,content);
    }

    private void showSearchResultsDialog(List<BookEntity> results) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("搜索结果"));
        for (int i = 0; i < results.size(); i++) {
            content.addView(createSearchResultRow(results.get(i), dialog));
            if (i < results.size() - 1) {
                content.addView(createDivider());
            }
        }
        showPlainDialog(dialog,content);
    }

    private TextView createSearchResultRow(BookEntity book, Dialog dialog) {
        int chapterNumber = book.totalChapters == 0 ? 0 : Math.min(book.currentChapterIndex + 1, book.totalChapters);
        int progressPercent = book.chapterProgressPercent();
        TextView row = createDialogOption(book.title + "\n进度 " + chapterNumber + "/" + book.totalChapters + " · 已读" + progressPercent + "%", v -> {
            dialog.dismiss();
            startActivity(ReaderActivity.createIntent(MainActivity.this, book.id));
        });
        row.setMinHeight(dpToPx(58));
        return row;
    }

    private void locateSearchResult(BookEntity book) {
        int position = adapter.findPositionById(book.id);
        String target = folderFilter(normalizeCategory(book.category));
        if (position == RecyclerView.NO_POSITION && !target.equals(categoryFilter)) {
            categoryFilter = target;
            submitSortedBooks();
            updateGroupHeader();
            recyclerView.post(() -> locateSearchResult(book));
            return;
        }
        if (position != RecyclerView.NO_POSITION) {
            recyclerView.smoothScrollToPosition(position);
            highlightSearchResult(book.id);
        }
    }

    private void highlightSearchResult(long bookId) {
        uiHandler.removeCallbacksAndMessages(null);
        adapter.clearHighlight();
        uiHandler.postDelayed(() -> adapter.setHighlight(bookId, true), 260L);
        uiHandler.postDelayed(() -> adapter.clearHighlight(), 1260L);
    }

    private List<BookEntity> findBooks(String keyword) {
        List<BookEntity> results = new ArrayList<>();
        if (keyword.isEmpty()) {
            return results;
        }
        for (BookEntity book : currentBooks) {
            if (safeText(book.title).contains(keyword)) {
                results.add(book);
            }
        }
        return results;
    }

    private void showOnlineSearchDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("在线搜书"));
        content.addView(createDialogMessage("从内置书源搜索，下载后会保存到本地书架。"));
        EditText input = dialogInput();
        input.setSingleLine(true);
        input.setHint("输入书名、作者或详情页网址");
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        content.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        showEditor(dialog,content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"用网址下载",false,v -> {
            String bookUrl = input.getText().toString().trim();
            if (bookUrl.isEmpty()) {
                Toast.makeText(this, "请输入详情页网址", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            startOnlineBookUrlDownload(bookUrl);
        }),
                Ink.action(this,"搜索",true,v -> {
            String keyword = input.getText().toString().trim();
            if (keyword.isEmpty()) {
                Toast.makeText(this, "请输入书名", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            searchOnlineBooks(keyword);
        }));
    }

    private void startOnlineBookUrlDownload(String bookUrl) {
        Dialog progressDialog = createPlainDialog();
        progressDialog.setCancelable(false);
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("正在下载"));
        TextView progressText = createDialogMessage("正在识别书源...");
        content.addView(progressText);
        showPlainDialog(progressDialog,content);

        executor.execute(() -> {
            try {
                long bookId = new OnlineBookClient(this).downloadUrlToLibrary(bookUrl, message ->
                        runOnUiThread(() -> progressText.setText(message)));
                runOnUiThread(() -> {
                    progressDialog.dismiss();
                    Toast.makeText(this, "下载完成", Toast.LENGTH_SHORT).show();
                    loadBooks();
                    showOnlineDownloadFinishedDialog(bookId);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progressDialog.dismiss();
                    Toast.makeText(this, "网址下载失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void searchOnlineBooks(String keyword) {
        Toast.makeText(this, "正在在线搜索...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                List<OnlineBookResult> results = new OnlineBookClient(this).search(keyword);
                runOnUiThread(() -> showOnlineSearchResultsDialog(keyword, results));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "在线搜索失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void showOnlineSearchResultsDialog(String keyword, List<OnlineBookResult> results) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("在线搜索结果"));
        LinearLayout resultList = new LinearLayout(this);
        resultList.setOrientation(LinearLayout.VERTICAL);
        if (results.isEmpty()) {
            resultList.addView(createDialogMessage("没有从内置书源找到《" + keyword + "》。"));
        } else {
            int count = Math.min(12, results.size());
            for (int i = 0; i < count; i++) {
                resultList.addView(createOnlineSearchResultRow(results.get(i), dialog));
                if (i < count - 1) {
                    resultList.addView(createDivider());
                }
            }
            if (results.size() > count) {
                resultList.addView(createDialogMessage("还有 " + (results.size() - count) + " 条结果未显示，请换更精确的关键词。"));
            }
        }
        content.addView(resultList);
        dialogActions(content,Ink.action(this,"关闭",true,v -> dialog.dismiss()));
        showPlainDialog(dialog,content);
    }

    private TextView createOnlineSearchResultRow(OnlineBookResult result, Dialog dialog) {
        StringBuilder text = new StringBuilder();
        text.append(result.bookName).append('\n');
        text.append(result.displayAuthor()).append(" · ").append(result.sourceName);
        String latest = result.displayLatest();
        if (!latest.isEmpty()) {
            text.append('\n').append(latest);
        }
        TextView row = createDialogOption(text.toString(), v -> {
            dialog.dismiss();
            showOnlineDownloadConfirmDialog(result);
        });
        row.setMinHeight(dpToPx(72));
        return row;
    }

    private void showOnlineDownloadConfirmDialog(OnlineBookResult result) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("下载到书架"));
        content.addView(createDialogMessage("《" + result.bookName + "》\n" + result.displayAuthor() + " · " + result.sourceName + "\n" + result.displayLatest()));
        dialogActions(content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"下载",true,v -> {
            dialog.dismiss();
            startOnlineBookDownload(result);
        }));
        showPlainDialog(dialog,content);
    }

    private void startOnlineBookDownload(OnlineBookResult result) {
        Dialog progressDialog = createPlainDialog();
        progressDialog.setCancelable(false);
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("正在下载"));
        TextView progressText = createDialogMessage("准备下载《" + result.bookName + "》...");
        content.addView(progressText);
        showPlainDialog(progressDialog,content);

        executor.execute(() -> {
            try {
                long bookId = new OnlineBookClient(this).downloadToLibrary(result, message ->
                        runOnUiThread(() -> progressText.setText(message)));
                runOnUiThread(() -> {
                    progressDialog.dismiss();
                    Toast.makeText(this, "下载完成", Toast.LENGTH_SHORT).show();
                    loadBooks();
                    showOnlineDownloadFinishedDialog(bookId);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progressDialog.dismiss();
                    Toast.makeText(this, "下载失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showOnlineDownloadFinishedDialog(long bookId) {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("已加入书架"));
        content.addView(createDialogMessage("在线下载的章节已经保存到本地，可以离线阅读。"));
        dialogActions(content,Ink.action(this,"留在书架",false,v -> dialog.dismiss()),
                Ink.action(this,"打开阅读",true,v -> {
            dialog.dismiss();
            startActivity(ReaderActivity.createIntent(MainActivity.this, bookId));
        }));
        showPlainDialog(dialog,content);
    }

    private void updateReadingTimeText() {
        if (readingTimeText == null || prefs == null) {
            return;
        }
        int goalMinutes = prefs.getInt(KEY_DAILY_GOAL_MINUTES, 30);
        executor.execute(() -> {
            List<com.wjnocal.novelreader.data.DailyReadingEntity> recent = database.dailyReadingDao().getRecent(7);
            long todayMillis = getTodayMillis(recent);
            int progress = ReadingDuration.percent(todayMillis, goalMinutes);
            int streak = countReadingStreak(recent);
            runOnUiThread(() -> {
                if (readingTimeText != null) {
                    goalText = goalMinutes > 0
                            ? "今日目标    " + ReadingDuration.minutes(todayMillis) + " / " + goalMinutes + " 分钟    ·    " + progress + "%"
                            : "今日阅读    " + ReadingDuration.summary(todayMillis) + "    ·    设置目标";
                    if (goalMeter != null) {
                        goalMeter.setVisibility(goalMinutes > 0 ? View.VISIBLE : View.GONE);
                        goalMeter.setProgress(progress, Ink.motionEnabled(this));
                    }
                }
                if (readingStreakBadge != null) {
                    readingStreakBadge.setText(getString(R.string.profile_streak, streak));
                }
                updateHomePageStats();
            });
        });
    }

    private void showReadingGoalDialog() {
        Dialog dialog = createPlainDialog();
        LinearLayout content = createDialogContent();
        content.addView(createDialogTitle("每日阅读目标"));
        int current = Math.max(0, Math.min(23 * 60 + 59, prefs.getInt(KEY_DAILY_GOAL_MINUTES, 30)));

        LinearLayout pickerRow = new LinearLayout(this);
        pickerRow.setOrientation(LinearLayout.HORIZONTAL);
        pickerRow.setGravity(android.view.Gravity.CENTER);
        pickerRow.setPadding(0, dpToPx(8), 0, dpToPx(16));

        NumberPicker hourPicker = createGoalNumberPicker(0, 23, current / 60, "%02d h");
        NumberPicker minutePicker = createGoalNumberPicker(0, 59, current % 60, "%02d min");
        pickerRow.addView(hourPicker);
        pickerRow.addView(minutePicker);
        content.addView(pickerRow);

        dialogActions(content,Ink.action(this,"取消",false,v -> dialog.dismiss()),
                Ink.action(this,"保存",true,v -> {
            int goalMinutes = hourPicker.getValue() * 60 + minutePicker.getValue();
            prefs.edit().putInt(KEY_DAILY_GOAL_MINUTES, goalMinutes).apply();
            updateReadingTimeText();
            dialog.dismiss();
        }));
        showPlainDialog(dialog,content);
    }

    private NumberPicker createGoalNumberPicker(int min, int max, int value, String format) {
        NumberPicker picker = new NumberPicker(this);
        picker.setMinValue(min);
        picker.setMaxValue(max);
        picker.setValue(value);
        picker.setWrapSelectorWheel(false);
        picker.setFormatter(number -> String.format(Locale.getDefault(), format, number));
        picker.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dpToPx(150), 1f);
        params.setMargins(dpToPx(6), 0, dpToPx(6), 0);
        picker.setLayoutParams(params);
        styleGoalNumberPicker(picker);
        return picker;
    }

    private void styleGoalNumberPicker(NumberPicker picker) {
        picker.setBackgroundColor(Color.TRANSPARENT);
        picker.setAlpha(1f);
        picker.setFadingEdgeLength(0);
        picker.setVerticalFadingEdgeEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            picker.setTextColor(Ink.TEXT);
            picker.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                    18, getResources().getDisplayMetrics()));
        }
        styleNumberPickerText(picker);
    }

    private void styleNumberPickerText(View view) {
        if (view instanceof TextView) {
            TextView textView = (TextView) view;
            textView.setTextColor(Ink.TEXT);
            textView.setTextSize(18f);
            textView.setTypeface(null, android.graphics.Typeface.BOLD);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                styleNumberPickerText(group.getChildAt(i));
            }
        }
    }

    private Dialog createPlainDialog() {
        return Ink.floating(this,false);
    }

    private EditText dialogInput() {
        EditText input=new EditText(this);
        if (tablet) input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setMinHeight(dpToPx(52));
        input.setTextSize(16);
        input.setTextColor(Ink.TEXT);
        input.setHintTextColor(Ink.MUTED);
        android.graphics.drawable.GradientDrawable field=Ink.shape(this,Ink.PAPER,14);
        field.setStroke(Math.max(1,dpToPx(1)),Ink.LINE);
        input.setBackground(field);
        Ink.pad(input,14,10,14,10);
        input.setOnFocusChangeListener((v,focused)->field.setStroke(dpToPx(1),focused?Ink.ACCENT:Ink.LINE));
        return input;
    }

    private LinearLayout createDialogContent() {
        LinearLayout content=Ink.column(this);
        Ink.pad(content,20,20,20,18);
        return content;
    }

    private TextView createDialogTitle(String text) {
        TextView title=Ink.text(this,text,22,Ink.TEXT,true);
        Ink.pad(title,2,0,2,12);
        return title;
    }

    private TextView createDialogMessage(String text) {
        TextView message=Ink.text(this,text,15,Ink.MUTED,false);
        message.setLineSpacing(dpToPx(4),1);
        Ink.pad(message,2,5,2,10);
        return message;
    }

    private TextView createDialogOption(String text, View.OnClickListener listener) {
        boolean selected=text.startsWith("✓ ");
        TextView option=Ink.text(this,text,16,selected?Ink.ACCENT:Ink.TEXT,selected);
        option.setSelected(selected);
        if(selected)option.setBackground(Ink.shape(this,Ink.SOFT,14));
        option.setMinHeight(dpToPx(52));
        option.setLineSpacing(dpToPx(2),1);
        Ink.pad(option,8,10,8,10);
        option.setOnClickListener(listener);
        Ink.ripple(option);
        return option;
    }

    private View createDivider() {
        View divider=new View(this);
        divider.setBackgroundColor(Ink.LINE);
        divider.setLayoutParams(new LinearLayout.LayoutParams(-1,Math.max(1,Ink.dp(this,.5f))));
        return divider;
    }

    private void dialogActions(LinearLayout content,TextView... buttons) {
        LinearLayout row=Ink.actionRow(buttons);
        Ink.pad(row,0,16,0,0);
        content.addView(row);
    }

    private void showEditor(Dialog dialog, LinearLayout content, TextView... buttons) {
        if (!tablet) {
            dialogActions(content, buttons);
            showPlainDialog(dialog, content);
            return;
        }
        if (isFinishing() || isDestroyed()) return;
        TabletLayout.editorFrame(dialog, content, Ink.actionRow(buttons));
        TabletLayout.showEditor(this, dialog);
    }

    private void showPlainDialog(Dialog dialog,LinearLayout content) {
        if(isFinishing() || isDestroyed())return;
        LinearLayout frame=Ink.dialogFrame(this,false);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(content);
        frame.addView(scroll,Ink.size(this,-1,-2));
        dialog.setContentView(frame);
        dialog.show();
    }

    private void confirmDeleteSelectedBooks() {
        List<BookEntity> selectedBooks = adapter.getSelectedBooks();
        if (selectedBooks.isEmpty()) {
            exitSelectionMode();
            return;
        }
        confirmDeleteBooks(selectedBooks, "确定删除选中的 " + selectedBooks.size() + " 本书和本地缓存吗？");
    }

    private void confirmDeleteBook(BookEntity book) {
        if (book == null) {
            return;
        }
        confirmDeleteBooks(Collections.singletonList(book), "确定删除《" + book.title + "》和本地缓存吗？");
    }

    private void confirmDeleteBooks(List<BookEntity> books, String messageText) {
        if (books == null || books.isEmpty()) {
            return;
        }
        confirmRemoval("删除书籍",messageText,"删除",()->deleteBooks(books));
    }

    private void confirmRemoval(String heading,String messageText,String action,Runnable confirm) {
        Dialog dialog=createPlainDialog();
        LinearLayout content=createDialogContent();
        TextView title=createDialogTitle(heading);
        title.setCompoundDrawables(Ink.icon(this,28,Ink.danger(),23),null,null,null);
        title.setCompoundDrawablePadding(dpToPx(10));
        content.addView(title);
        content.addView(createDialogMessage(messageText));
        TextView cancel=Ink.action(this,"取消",false,v->dialog.dismiss());
        TextView remove=Ink.action(this,action,true,v->{
            v.setEnabled(false);
            dialog.dismiss();
            confirm.run();
        });
        remove.setBackground(Ink.shape(this,0xffb32b25,14));
        dialogActions(content,cancel,remove);
        showPlainDialog(dialog,content);
    }

    private void showGroupSelectedDialog() {
        List<BookEntity> selectedBooks = adapter.getSelectedBooks();
        if (selectedBooks.isEmpty()) {
            exitSelectionMode();
            return;
        }
        showCategoryPickerDialog("移动到分组", "", category -> groupBooks(selectedBooks, category));
    }

    private void groupBooks(List<BookEntity> books, String folderName) {
        long now = System.currentTimeMillis();
        String normalizedFolderName = normalizeCategory(folderName);
        executor.execute(() -> {
            for (BookEntity book : books) {
                book.category = normalizedFolderName;
                book.updatedAt = now;
                book.syncUpdatedAt = now;
                database.bookDao().update(book);
            }
            saveFolderMetaIfNeeded(normalizedFolderName, now, books.get(0).isComic());
            runOnUiThread(() -> {
                Toast.makeText(this, "已移动到分组：" + normalizedFolderName, Toast.LENGTH_SHORT).show();
                categoryFilter = CATEGORY_ALL;
                exitSelectionMode();
                loadBooks();
                updateGroupHeader();
            });
        });
    }

    private void markSelectedBooksFinished(boolean finished) {
        List<BookEntity> selectedBooks = adapter.getSelectedBooks();
        if (selectedBooks.isEmpty()) {
            exitSelectionMode();
            return;
        }
        long now = System.currentTimeMillis();
        executor.execute(() -> {
            for (BookEntity book : selectedBooks) {
                book.finishedAt = finished ? now : 0L;
                book.updatedAt = now;
                book.syncUpdatedAt = now;
                database.bookDao().update(book);
            }
            runOnUiThread(() -> {
                Toast.makeText(this, finished ? "已批量标为已读" : "已批量标为在读", Toast.LENGTH_SHORT).show();
                exitSelectionMode();
                loadBooks();
            });
        });
    }

    private void saveFolderMetaIfNeeded(String folderName, long updatedAt, boolean comics) {
        String normalized = normalizeCategory(folderName);
        if ("未分类".equals(normalized)) {
            SyncRepository.requestAutomatic(this);
            return;
        }
        normalized = ShelfFolders.key(normalized, comics);
        FolderMetaEntity meta = database.folderMetaDao().getByName(normalized);
        if (meta == null) {
            meta = new FolderMetaEntity();
            meta.name = normalized;
        }
        meta.updatedAt = updatedAt;
        database.folderMetaDao().save(meta);
        SyncRepository.requestAutomatic(this);
    }

    private void deleteBooks(List<BookEntity> books) {
        executor.execute(() -> {
            for (BookEntity book : books) {
                SyncRepository.recordDeletion(this, "book", book.syncId, System.currentTimeMillis());
                if (book.isRemoteManga()) ComicDownloads.forget(this,book.id);
                database.bookDao().delete(book);
                ShelfReading.forget(this, book);
                BookArchive.removeUnusedPayload(this, database, book.storageDirPath);
            }
            runOnUiThread(() -> {
                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
                exitSelectionMode();
                loadBooks();
            });
        });
    }

    private void markBookForSync(BookEntity book) {
        long now = System.currentTimeMillis();
        book.updatedAt = now;
        book.syncUpdatedAt = now;
        SyncRepository.requestAutomatic(this);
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

    private String getDisplayName(Uri uri) {
        ContentResolver resolver = getContentResolver();
        try (Cursor cursor = resolver.query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                }
            }
        }
        String lastPath = uri.getLastPathSegment();
        return lastPath == null || lastPath.trim().isEmpty() ? "imported_book" : lastPath;
    }

    private String readTextFromUri(Uri uri) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) {
                throw new IllegalArgumentException("无法读取文件");
            }
            return readUtf8(input);
        }
    }

    private static String readUtf8(InputStream input) throws IOException {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
        return output.toString(StandardCharsets.UTF_8.name());
    }

    private long getTodayMillis(List<com.wjnocal.novelreader.data.DailyReadingEntity> recent) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
        for (com.wjnocal.novelreader.data.DailyReadingEntity day : recent) {
            if (today.equals(day.date)) {
                return day.readingMillis;
            }
        }
        return 0L;
    }

    private int countReadingStreak(List<com.wjnocal.novelreader.data.DailyReadingEntity> recent) {
        Set<String> activeDays = new HashSet<>();
        for (com.wjnocal.novelreader.data.DailyReadingEntity day : recent) {
            if (day.readingMillis > 0) {
                activeDays.add(day.date);
            }
        }
        Calendar calendar = Calendar.getInstance();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        int streak = 0;
        for (int i = 0; i < 7; i++) {
            if (!activeDays.contains(format.format(calendar.getTime()))) {
                break;
            }
            streak++;
            calendar.add(Calendar.DAY_OF_YEAR, -1);
        }
        return streak;
    }

    private String formatEstimatedRemaining(BookEntity book) {
        if (book == null || book.finishedAt > 0) {
            return "已读完";
        }
        int current = book.totalChapters == 0 ? 0 : Math.min(book.currentChapterIndex + 1, book.totalChapters);
        int remainingChapters = Math.max(0, book.totalChapters - current);
        long estimatedMinutes = Math.max(1, remainingChapters * 5L);
        if (remainingChapters == 0) {
            return "不足 5 分钟";
        }
        if (estimatedMinutes < 60) {
            return "约 " + estimatedMinutes + " 分钟";
        }
        return "约 " + (estimatedMinutes / 60) + " 小时 " + (estimatedMinutes % 60) + " 分钟";
    }

    private String formatDateTime(long millis) {
        if (millis <= 0L) {
            return "无";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new java.util.Date(millis));
    }

    private static String stripExtension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : safeText(name);
    }

    static String normalizeCategory(String category) {
        String clean = category == null ? "" : category.trim();
        return clean.isEmpty() ? "未分类" : clean;
    }

    private static boolean isBookFileMissing(BookEntity book) {
        if (book == null || book.isRemoteManga()) {
            return false;
        }
        if (book.storageDirPath != null && !book.storageDirPath.trim().isEmpty() && !new File(book.storageDirPath).exists()) {
            return true;
        }
        if (com.wjnocal.novelreader.online.OnlineDownloadState.isIncomplete(book)) return false;
        if (book.totalChapters == 0) return true;
        return book.originalFilePath != null && !book.originalFilePath.trim().isEmpty() && !new File(book.originalFilePath).exists();
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private static String safeText(String value) {
        return value == null ? "" : value;
    }

    private void hideSystemBars() { Ink.bars(this); }
}
