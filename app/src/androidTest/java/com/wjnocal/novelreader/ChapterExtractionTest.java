package com.wjnocal.novelreader;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitor;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.wjnocal.novelreader.ui.ReaderActivity;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class ChapterExtractionTest {
    private static final String URL = "https://example.invalid/test/chapter";
    private static final String NEXT = "https://example.invalid/test/next";
    private static final String HTML = "<html><head><meta charset='utf-8'><title>测试</title></head>"
            + "<body><h1>第一章</h1><div id='content'><p>山间的清风拂过小路，沿途的花草在风中轻轻摇曳。"
            + "溪水映着蓝天，一叶小舟慢慢远去。村边的孩子们追着风筝跑向田野，天边的云朵渐渐染上晚霞。</p></div>"
            + "<a href='#disabled'>上一章</a><a href='about:blank'>上一章</a>"
            + "<a href='about:blank'>下一章</a><a href='http://example.invalid/bad'>下一章</a>"
            + "<a href='next'>下一章</a></body></html>";

    @Test public void mainFrameExtractionRendersTextAndValidatesLinks() throws Exception {
        render(URL, HTML, "山间的清风", true);
    }

    @Test public void successfulHttpChallengeDoesNotRenderAsChapter() throws Exception {
        render(URL, HTML.replace("<title>测试", "<title>安全验证"), "需要网页验证", false);
    }

    @Test public void successfulHttpScriptErrorDoesNotRenderAsChapter() throws Exception {
        render(URL, "<html><body><div id='content'>errorconsole.log('space_invalid3')stat_info_invalid</div>"
                + "</body></html>", "未取得正文", false);
    }

    @Test public void desktopPlaceholderDoesNotRenderAsChapter() throws Exception {
        render("https://xbiquge.cc/book/42/1.html",
                HTML.replace("id='content'", "class='info_dv1'").replace("山间的清风", "正在手打中，请刷新页面"),
                "暂未提供本章正文", false);
    }

    private void render(String url, String pageHtml, String expected, boolean checkNavigation) throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        assumeTrue(Build.VERSION.SDK_INT >= 26); // WebView.getWebViewClient
        ReadingWindowTest.foreground();
        ActivityLifecycleMonitor monitor = ActivityLifecycleMonitorRegistry.getInstance();
        AtomicBoolean intercepted = new AtomicBoolean();
        // Supply a deterministic page for the original request, without a second navigation.
        ActivityLifecycleCallback fixture = (activity, stage) -> {
            if (!(activity instanceof ReaderActivity) || stage != Stage.CREATED) return;
            ViewGroup root = activity.findViewById(R.id.readerRoot);
            root.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                @Override public void onChildViewRemoved(View parent, View child) {}
                @Override public void onChildViewAdded(View parent, View child) {
                    if (!(child instanceof WebView) || Build.VERSION.SDK_INT < 26) return;
                    WebView view = (WebView) child;
                    assertFalse(view.getSettings().getAllowFileAccess());
                    assertFalse(view.getSettings().getAllowContentAccess());
                    WebViewClient reader = view.getWebViewClient();
                    view.setWebViewClient(new WebViewClient() {
                        @Override public WebResourceResponse shouldInterceptRequest(WebView web, WebResourceRequest request) {
                            boolean page = request.isForMainFrame() && url.equals(request.getUrl().toString());
                            if (page) intercepted.set(true);
                            boolean next = request.isForMainFrame() && NEXT.equals(request.getUrl().toString());
                            String content = page ? pageHtml : next ? HTML.replace("山间的清风", "第二章的清风") : "";
                            byte[] payload = content.getBytes(StandardCharsets.UTF_8);
                            return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(payload));
                        }
                        @Override public void onPageFinished(WebView web, String url) {
                            reader.onPageFinished(web, url);
                        }
                    });
                }
            });
        };
        monitor.addLifecycleCallback(fixture);
        try (ActivityScenario<ReaderActivity> screen = ActivityScenario.launch(ReaderActivity.createOnlineIntent(app, url))) {
            awaitBody(screen, expected);
            assertTrue("Fixture not loaded", intercepted.get());
            if (!checkNavigation) return;
            screen.onActivity(activity -> {
                assertTrue(activity.findViewById(R.id.nextChapterButton).isEnabled());
                assertFalse(activity.findViewById(R.id.previousChapterButton).isEnabled());
                activity.findViewById(R.id.nextChapterButton).performClick();
            });
            awaitBody(screen, "第二章的清风");
            screen.onActivity(activity -> assertFalse(activity.findViewById(R.id.nextChapterButton).isEnabled()));
        } finally {
            monitor.removeLifecycleCallback(fixture);
        }
    }

    private static void awaitBody(ActivityScenario<ReaderActivity> screen, String sample) {
        AtomicReference<String> text = new AtomicReference<>("");
        for (int n = 0; n < 100; n++) {
            screen.onActivity(activity -> {
                TextView body = activity.findViewById(R.id.chapterContent);
                text.set(body.getText().toString());
            });
            if (text.get().contains(sample)) return;
            SystemClock.sleep(100);
        }
        fail("Reader state: " + text.get());
    }
}
