package com.wjnocal.novelreader;

import com.wjnocal.novelreader.online.WebPages;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.wjnocal.novelreader.ui.ReaderActivity;
import com.wjnocal.novelreader.online.FanqieWeb;

public class BrowserActivity extends AppCompatActivity {
    private static final String EXTRA_URL = "url";
    static final String FANQIE_BOOK = "fanqie_login_book";
    private static final String FANQIE_LOGIN = "fanqie_login";
    private static final String DEFAULT_HOME = "https://www.bing.com/search?q=%E5%B0%8F%E8%AF%B4";

    private WebView webView;
    private boolean waitingForComic;
    private final Runnable comicTimeout = () -> {
        if (waitingForComic && !isFinishing() && !isDestroyed()) {
            Toast.makeText(this, "网页响应较慢，可点地址栏用外部浏览器打开", Toast.LENGTH_LONG).show();
        }
    };
    private EditText addressInput;
    private ProgressBar progressBar;
    private ImageButton backButton;
    private ImageButton forwardButton;

    public static Intent createIntent(Context context, String url) {
        Intent intent = new Intent(context, BrowserActivity.class);
        intent.putExtra(EXTRA_URL, url);
        return intent;
    }

    static Intent fanqieLogin(Context context, String book) {
        return createIntent(context, FanqieWeb.HOME).putExtra(FANQIE_LOGIN, true).putExtra(FANQIE_BOOK, book);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_browser);
        configureSystemBars();
        applyBrowserInsets(findViewById(R.id.browserRoot));
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) webView.goBack(); else finish();
            }
        });

        webView = findViewById(R.id.browserWebView);
        addressInput = findViewById(R.id.browserAddress);
        progressBar = findViewById(R.id.browserProgress);
        backButton = findViewById(R.id.browserBack);
        forwardButton = findViewById(R.id.browserForward);
        ImageButton refreshButton = findViewById(R.id.browserRefresh);
        TextView goButton = findViewById(R.id.browserGo);
        TextView onlineReaderButton = findViewById(R.id.onlineReaderBall);
        final String book = getIntent().getStringExtra(FANQIE_BOOK);
        boolean login = getIntent().getBooleanExtra(FANQIE_LOGIN, false);
        boolean fitFanqie = login && TabletLayout.enabled(this);
        if (fitFanqie) {
            webView.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                if (r - l != oldR - oldL) fitPublicHome(webView);
            });
        }

        boolean comic = getIntent().getBooleanExtra("comic_web",false);
        styleControls(refreshButton, goButton, onlineReaderButton, comic);
        WebSettings settings = webView.getSettings();
        secureOnly = login || comic;
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setDomStorageEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setUserAgentString(login ? FanqieWeb.DESKTOP_UA : settings.getUserAgentString() + " NovelReader/OnlineBrowser");
        if (login || comic) {
            settings.setSupportZoom(true);
            settings.setBuiltInZoomControls(true);
            settings.setDisplayZoomControls(false);
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    return !WebPages.permits(uri.toString(), secureOnly);
                if (secureOnly || !request.hasGesture() || !request.isForMainFrame()) return true;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception e) {
                    Toast.makeText(BrowserActivity.this, "无法打开这个链接", Toast.LENGTH_SHORT).show();
                }
                return true;
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (comic) {
                    addressInput.setText(url);
                    updateNavigationButtons();
                }
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                progressBar.setVisibility(View.VISIBLE);
                addressInput.setText(url);
                updateNavigationButtons();
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, android.webkit.WebResourceResponse response) {
                if (!comic || !request.isForMainFrame() || isFinishing() || isDestroyed()) return;
                waitingForComic=false;
                int code=response.getStatusCode();
                Uri url=request.getUrl();
                String message=code==403 ? "站点拒绝了当前访问（HTTP 403）" : "网页暂不可用（HTTP "+code+"）";
                new Ink.Prompt(BrowserActivity.this).setTitle(url.getHost())
                        .setMessage(message+"。可稍后重试，或使用外部浏览器打开。")
                        .setNegativeButton("关闭",null)
                        .setPositiveButton("外部打开",(d,i)->openExternal(url)).show();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (comic && request.isForMainFrame()) {
                    waitingForComic = false;
                    Toast.makeText(BrowserActivity.this, "网页无法连接，可刷新或点地址栏外部打开", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                if (fitFanqie) {
                    fitPublicHome(view);
                    // The client-rendered header can arrive after the first painted frame.
                    view.postDelayed(() -> fitPublicHome(view), 650);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (fitFanqie) fitPublicHome(view);
                if (comic) ComicWeb.history(BrowserActivity.this,url,view.getTitle());
                waitingForComic = false;
                addressInput.setText(url);
                updateNavigationButtons();
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                progressBar.setProgress(progress);
                progressBar.setVisibility(progress >= 100 ? View.INVISIBLE : View.VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                setTitle(title);
            }
        });

        backButton.setOnClickListener(v -> {
            if (webView.canGoBack()) webView.goBack(); else finish();
        });
        forwardButton.setOnClickListener(v -> {
            if (webView.canGoForward()) webView.goForward();
        });
        refreshButton.setOnClickListener(v -> webView.reload());
        goButton.setOnClickListener(v -> loadAddress());
        addressInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                loadAddress();
                return true;
            }
            return false;
        });
        onlineReaderButton.setOnClickListener(v -> {
            String url = webView.getUrl();
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
                Toast.makeText(this, "当前页面不能进入在线阅读", Toast.LENGTH_SHORT).show();
                return;
            }
            startActivity(ReaderActivity.createOnlineIntent(this, url));
        });

        if (comic) {
            String startUrl = getIntent().getStringExtra(EXTRA_URL);
            addressInput.setText(startUrl);
            addressInput.setTextColor(Ink.ACCENT);
            addressInput.setOnClickListener(v -> {
                Uri uri = Uri.parse(addressInput.getText().toString());
                if (!"https".equals(uri.getScheme())) return;
                new Ink.Prompt(this).setTitle("外部打开").setMessage("用外部浏览器打开 " + uri.getHost() + "？")
                        .setNegativeButton("取消",null).setPositiveButton("打开",(d,i)->openExternal(uri)).show();
            });
            waitingForComic = true;
            webView.postDelayed(comicTimeout,12000);
            webView.setBackgroundColor(Ink.SURFACE);
            onlineReaderButton.setText("书签");
            onlineReaderButton.setOnClickListener(v -> ComicWeb.toggle(this, webView.getUrl(), webView.getTitle()));
            addressInput.setFocusable(false);
            addressInput.setSaveEnabled(false);
            goButton.setText("关闭");
            goButton.setOnClickListener(v -> finish());
        }
        if (login) {
            Intent response = new Intent().putExtra(FANQIE_BOOK, book);
            setResult(RESULT_CANCELED, response);
            addressInput.setFocusable(false);
            addressInput.setSingleLine(true);
            addressInput.setSaveEnabled(false);
            if (fitFanqie) {
                onlineReaderButton.setCompoundDrawables(null, null, null, null);
                onlineReaderButton.setText("外部打开");
                // Never pass session or redirect parameters to another app.
                onlineReaderButton.setOnClickListener(v -> new Ink.Prompt(this)
                        .setTitle("在浏览器打开番茄首页？")
                        .setMessage("外部浏览器的登录状态不会同步到 Zeroria。要启用账号，请在当前页面登录。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("打开", (d, i) -> openExternal(Uri.parse(FanqieWeb.HOME))).show());
            } else {
                onlineReaderButton.setVisibility(View.GONE);
            }
            goButton.setText("完成");
            goButton.setOnClickListener(v -> {
                goButton.setEnabled(false);
                CookieManager cookies = CookieManager.getInstance();
                new Thread(() -> {
                    try {
                        cookies.flush();
                    } catch (RuntimeException unavailable) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            goButton.setEnabled(true);
                            Toast.makeText(this, "登录状态保存失败，请重试", Toast.LENGTH_SHORT).show();
                        });
                        return;
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        FanqieWeb.setEnabled(this, true);
                        setResult(RESULT_OK, response);
                        finish();
                    });
                }, "fanqie-cookie-flush").start();
            });
            Toast.makeText(this, "在番茄官网登录后，点右上角「完成」启用网页登录", Toast.LENGTH_LONG).show();
        }

        if (savedInstanceState == null) {
            String initialUrl = getIntent().getStringExtra(EXTRA_URL);
            loadNetworkPage(normalizeAddress(initialUrl));
        } else {
            android.webkit.WebBackForwardList history = webView.restoreState(savedInstanceState);
            if (history != null && history.getCurrentItem() != null) {
                settings.setJavaScriptEnabled(WebPages.permits(history.getCurrentItem().getUrl(), secureOnly));
            } else loadNetworkPage(normalizeAddress(getIntent().getStringExtra(EXTRA_URL)));
        }
    }

    private void openExternal(Uri uri) {
        if (!"https".equals(uri.getScheme())) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW,uri)); }
        catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this,"未找到浏览器",Toast.LENGTH_SHORT).show();
        }
    }

    private void loadAddress() {
        addressInput.clearFocus();
        WindowCompat.getInsetsController(getWindow(),addressInput).hide(WindowInsetsCompat.Type.ime());
        loadNetworkPage(normalizeAddress(addressInput.getText().toString()));
    }

    /** The desktop home page pins its viewport to 1x and clips the right end of its
     * 1240px header. Fit only that layout, leaving mobile pages and login redirects alone.
     * Use the WebView width, not screen.width, which spans both apps in split-screen. */
    private void fitPublicHome(WebView view) {
        if (isFinishing() || isDestroyed() || !view.isAttachedToWindow()
                || !FanqieWeb.HOME.equals(view.getUrl()) || view.getWidth() <= 0) return;
        int width = Math.round(view.getWidth() / getResources().getDisplayMetrics().density);
        view.evaluateJavascript("(function(){"
                + "if(location.href!=='https://fanqienovel.com/'||!document.body)return;"
                + "var m=document.querySelector('meta[name=viewport]'),w=" + width + ";"
                + "if(!m||m.dataset.zeroriaWidth===String(w))return;"
                + "if(!m.dataset.zeroriaWidth&&(w>=1280||document.documentElement.scrollWidth<1200))return;"
                + "var s=Math.min(1,w/1280);m.dataset.zeroriaWidth=String(w);"
                + "m.content='width='+Math.max(w,1280)+',initial-scale='+s+',minimum-scale='+s"
                + "+',maximum-scale=5,user-scalable=yes';"
                + "})()", null);
    }

    private boolean secureOnly;

    private void loadNetworkPage(String url) {
        if (!WebPages.permits(url, secureOnly)) {
            Toast.makeText(this, "此网址不受支持，请检查网址或使用 HTTPS", Toast.LENGTH_SHORT).show();
            return;
        }
        webView.getSettings().setJavaScriptEnabled(WebPages.permits(url, secureOnly));
        webView.loadUrl(url);
    }

    private String normalizeAddress(String value) {
        String clean = value == null ? "" : value.trim();
        if (clean.isEmpty()) return DEFAULT_HOME;
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean;
        if (clean.contains(".") && !clean.contains(" ")) return "https://" + clean;
        return "https://www.bing.com/search?q=" + Uri.encode(clean);
    }

    private void updateNavigationButtons() {
        forwardButton.setEnabled(webView.canGoForward());
        forwardButton.setAlpha(forwardButton.isEnabled() ? 1f : 0.35f);
    }

    private void styleControls(ImageButton refresh, TextView go, TextView reader, boolean comic) {
        findViewById(R.id.browserRoot).setBackgroundColor(Ink.PAPER);
        findViewById(R.id.browserToolbar).setBackgroundColor(Ink.SURFACE);
        addressInput.setBackground(Ink.card(this, 14));
        addressInput.setTextColor(Ink.TEXT);
        addressInput.setHintTextColor(Ink.MUTED);
        go.setTextColor(Ink.WHITE);
        go.setBackground(Ink.shape(this, Ink.FILL, 14));
        Ink.ripple(go);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ink.ACCENT));
        navButton(backButton, 10);
        navButton(forwardButton, 20);
        navButton(refresh, 9);
        reader.setBackground(Ink.shape(this, Ink.SOFT, 14));
        reader.setTextColor(Ink.ACCENT);
        if (getResources().getConfiguration().fontScale <= 1.3f) {
            reader.setCompoundDrawables(Ink.icon(this, comic ? 11 : 0, Ink.ACCENT, 18), null, null, null);
            reader.setCompoundDrawablePadding(Ink.dp(this, 6));
        }
        Ink.ripple(reader);
        updateNavigationButtons();
    }

    private void navButton(ImageButton view, int icon) {
        view.setBackground(null);
        view.setImageDrawable(Ink.icon(this, icon, Ink.TEXT, 22));
        Ink.pad(view, 13, 13, 13, 13);
        Ink.ripple(view);
    }

    private void applyBrowserInsets(View root) {
        View toolbar = findViewById(R.id.browserToolbar);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            // Leave room for login forms and search suggestions above the keyboard.
            toolbar.setVisibility(insets.isVisible(WindowInsetsCompat.Type.ime()) ? View.GONE : View.VISIBLE);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    private void configureSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                getWindow(),
                getWindow().getDecorView()
        );
        controller.show(WindowInsetsCompat.Type.statusBars());
        controller.hide(WindowInsetsCompat.Type.navigationBars());
        Ink.bars(this);
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        configureSystemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            configureSystemBars();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        webView.saveState(outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeCallbacks(comicTimeout);
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
        }
        super.onDestroy();
    }
}
