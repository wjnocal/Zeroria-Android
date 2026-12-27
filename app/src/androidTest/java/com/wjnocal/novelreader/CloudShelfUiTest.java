package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.closeSoftKeyboard;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

/** Requires -PisolatedDavTest. All configured screens use in-memory catalogue data only. */
@RunWith(AndroidJUnit4.class)
public final class CloudShelfUiTest {
    private static final String GUIDE = "cloudShelfV2";
    private Context app;
    private SharedPreferences tutorial;
    private boolean hadGuide, previous;

    @Before public void isolate() throws Exception {
        app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("com.wjnocal.novelreader.davqa.guidecheck.preview".equals(app.getPackageName()));
        assumeFalse(app.getSharedPreferences("webdav_sync", Context.MODE_PRIVATE).contains("url"));
        ReadingWindowTest.foreground();
        tutorial = app.getSharedPreferences("onboarding", Context.MODE_PRIVATE);
        hadGuide = tutorial.contains(GUIDE);
        previous = tutorial.getBoolean(GUIDE, false);
        tutorial.edit().putBoolean(GUIDE, true).apply();
    }

    @After public void restoreTutorialFlag() {
        if (tutorial == null) return;
        if (hadGuide) tutorial.edit().putBoolean(GUIDE, previous).apply();
        else tutorial.edit().remove(GUIDE).apply();
    }

    private static TextView label(View root, String text) {
        if (root.getVisibility() != View.VISIBLE) return null;
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView result = label(group.getChildAt(i), text);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void await(ActivityScenario<CloudShelfActivity> screen, String text) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        boolean[] ready = {false};
        do {
            screen.onActivity(a -> ready[0] = label(a.findViewById(android.R.id.content), text) != null);
            if (ready[0]) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Missing cloud shelf label " + text);
    }

    private static void menu(String title) {
        onView(withText(title)).inRoot(isDialog()).perform(scrollTo(), click());
    }

    @Test public void firstVisitWorksWithoutAccountAndGuideDoesNotReplay() {
        tutorial.edit().remove(GUIDE).apply();
        try (ActivityScenario<CloudShelfActivity> screen = ActivityScenario.launch(CloudShelfActivity.class)) {
            await(screen, "请先配置 WebDAV");
            onView(withText("认识云端书架")).inRoot(isDialog()).check(matches(isDisplayed()));
            menu("知道了");
            onView(withText("设置 WebDAV")).check(matches(isDisplayed()));
            assertTrue(tutorial.getBoolean(GUIDE, false));
            screen.recreate();
            await(screen, "请先配置 WebDAV");
            for (String tab : new String[]{"本机", "设备", "记录", "云端"}) {
                onView(withText(tab)).perform(click());
                onView(withText("设置 WebDAV")).check(matches(isDisplayed()));
            }
        }
    }

    private static JSONObject snapshot() throws JSONException {
        JSONObject global = new JSONObject().put("progress", true).put("notes", false).put("content", true);
        JSONObject override = new JSONObject().put("progress", false).put("notes", true);
        JSONObject device = new JSONObject().put("id", "phone").put("name", "阅读手机")
                .put("ids", new JSONArray().put("novel")).put("options", global)
                .put("overrides", new JSONObject().put("novel", override));
        JSONObject other = new JSONObject().put("id", "tablet").put("name", "平板")
                .put("ids", new JSONArray()).put("options", global);
        JSONObject novel = new JSONObject().put("id", "novel").put("title", "临江仙").put("author", "杨慎")
                .put("fileType", "txt").put("chapter", 8).put("selected", true).put("localId", 0);
        JSONObject comic = new JSONObject().put("id", "comic").put("title", "江边画集").put("author", "画者")
                .put("comic", true).put("chapter", 2).put("selected", false);
        JSONObject local = new JSONObject().put("localId", 98001).put("title", "清风集").put("author", "无名氏")
                .put("excluded", true).put("localChapter", 1).put("cloud", false);
        return new JSONObject().put("configured", true).put("enabled", true).put("me", "phone")
                .put("books", new JSONArray().put(novel).put(comic)).put("local", new JSONArray().put(local))
                .put("devices", new JSONArray().put(device).put(other));
    }

    private static void loadSample(ActivityScenario<CloudShelfActivity> screen) throws JSONException {
        await(screen, "请先配置 WebDAV");
        JSONObject sample = snapshot();
        screen.onActivity(activity -> activity.showSnapshot(sample));
        await(screen, "临江仙");
    }

    @Test public void localExclusionAndSingleBookSettingsUseCorrectScope() throws JSONException {
        try (ActivityScenario<CloudShelfActivity> screen = ActivityScenario.launch(CloudShelfActivity.class)) {
            loadSample(screen);
            onView(withText("本机")).perform(click());
            await(screen, "清风集");
            onView(withText("仅留本机  ·  第 2 章")).check(matches(isDisplayed()));
            onView(withText("清风集")).perform(click());
            onView(withText("仅留本机")).inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
            pressBack();
            onView(withText("云端")).perform(click());
            await(screen, "临江仙");
            onView(withText("临江仙")).perform(click());
            menu("本书同步设置");
            onView(withText("阅读进度")).inRoot(isDialog()).perform(scrollTo()).check(matches(not(isChecked())));
            onView(withText("笔记")).inRoot(isDialog()).perform(scrollTo()).check(matches(isChecked()));
            pressBack();
            onView(withText("设备")).perform(click());
            onView(withText("本机设置")).perform(click());
            onView(withText("阅读进度")).inRoot(isDialog()).perform(scrollTo()).check(matches(isChecked()));
            onView(withText("笔记")).inRoot(isDialog()).perform(scrollTo()).check(matches(not(isChecked())));
            pressBack();
        }
    }

    @Test public void searchMultiSelectAndDeleteConfirmationDoNotModifyData() throws JSONException {
        try (ActivityScenario<CloudShelfActivity> screen = ActivityScenario.launch(CloudShelfActivity.class)) {
            loadSample(screen);
            onView(isAssignableFrom(EditText.class)).perform(replaceText("画者"));
            closeSoftKeyboard();
            await(screen, "1 本 · 点此重置");
            onView(withText("多选")).perform(click());
            onView(withText("全选结果")).perform(click());
            onView(withText("操作 (1)")).check(matches(isDisplayed()));
            onView(withText("取消选择")).perform(click());
            onView(withText("江边画集")).perform(click());
            menu("移除或删除");
            menu("从所有设备删除");
            onView(withText("从所有设备删除？")).inRoot(isDialog()).check(matches(isDisplayed()));
            menu("返回");
            onView(withText("江边画集")).check(matches(isDisplayed()));
        }
    }

    @Test public void cardsFitNarrowScreensAndRenderInitialsInBothThemes() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                for (int mode : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
                    Configuration config = new Configuration(app.getResources().getConfiguration());
                    config.fontScale = 1.45f;
                    config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | mode;
                    Context context = app.createConfigurationContext(config);
                    Ink.configure(context);
                    CloudShelfView.Holder holder = new CloudShelfView.Holder(context);
                    CloudShelfView.Entry entry = new CloudShelfView.Entry(new JSONObject(), "novel", 34,
                            "风入松与长书名在小屏幕上的显示", "TXT  ·  作者", "持续同步", false);
                    for (boolean selected : new boolean[]{false, true}) {
                        holder.bind(entry, selected, selected);
                        View row = holder.itemView;
                        int width = Ink.dp(context, 288);
                        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        row.layout(0, 0, width, row.getMeasuredHeight());
                        assertTrue(holder.title.getWidth() > 0);
                        assertTrue(holder.title.getHeight() >= holder.title.getLayout().getHeight());
                        assertEquals("风", holder.letter.getText().toString());
                        assertEquals(selected, row.isSelected());
                        assertTrue(ColorUtils.calculateContrast(Ink.TEXT, selected ? Ink.SOFT : Ink.SURFACE) >= 4.5);
                    }
                }
            } finally {
                Ink.configure(app);
            }
        });
    }
}
