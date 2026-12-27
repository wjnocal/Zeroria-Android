package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import android.widget.CheckBox;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.OnlineSearchActivity;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.ReadingWindowTest;
import com.wjnocal.novelreader.SourceUpdatesActivity;

import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static androidx.test.espresso.Espresso.closeSoftKeyboard;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.hasSibling;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isClickable;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withParent;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public final class SourceAvailabilityUiTest {
    private static final String UNAVAILABLE = "站点暂时不可用";
    private final List<SharedPreferences.Editor> restore = new ArrayList<>();
    private Context app;
    private OnlineBookSource source;
    private SharedPreferences discovery;

    @Before public void prepare() throws Exception {
        app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("com.wjnocal.novelreader.davqa.guidecheck.preview".equals(app.getPackageName()));
        // Suppress foreground rule checks and automatic book scans before starting any Activity.
        save("novel_rule_updates", "check").edit().putBoolean("check", false).apply();
        save("onboarding", "tutorialVersion", "deferredReader", "onlineVisited").edit()
                .putInt("tutorialVersion", 0).putBoolean("deferredReader", false).apply();
        source = new OnlineSourceRepository(app).findById("shuhaige");
        assertNotNull(source);
        assertTrue(source.enabled);
        discovery = save("discovery", "source." + source.id);
        String key = source.id + ":" + source.ruleVersion;
        save("novel_source_availability", key, key + ".at", key + ".restriction", key + ".retry")
                .edit().remove(key).remove(key + ".at").remove(key + ".restriction").remove(key + ".retry").apply();
    }

    private SharedPreferences save(String name, String... keys) {
        SharedPreferences prefs = app.getSharedPreferences(name, Context.MODE_PRIVATE);
        Map<String, ?> values = prefs.getAll();
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : keys) {
            Object value = values.get(key);
            if (value == null) editor.remove(key);
            else if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else throw new AssertionError("Unexpected preference type for " + key);
        }
        restore.add(editor);
        return prefs;
    }

    @After public void restorePreferences() {
        for (int i = restore.size() - 1; i >= 0; i--) restore.get(i).apply();
    }

    @Test public void failedSiteRemainsSelectableAndRecoversInBothPanels() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThrows(IOException.class, () -> SourceAvailability.measure(app, source, null, () -> {
                throw new ConnectException("Simulated connection failure");
            }));
        }
        assertTrue("Recording failures requires a validated Android network",
                SourceAvailability.status(app, source).unavailable());
        checkSearch(UNAVAILABLE);
        checkManagement(UNAVAILABLE);

        SourceAvailability.measure(app, source, null, () -> true);
        assertTrue(SourceAvailability.status(app, source).available());
        checkSearch(null);
        checkManagement("站点可访问");
    }

    @Test public void verificationShowsOriginalSiteButtonWithoutOpeningIt() throws Exception {
        assertThrows(IOException.class, () -> SourceAvailability.measure(app, source, null, () -> {
            throw new SourceAvailability.Verification();
        }));
        checkManagement("需要网页验证");
        checkSearch("需要网页验证");
    }

    private void checkSearch(String expected) throws Exception {
        boolean selected = discovery.getBoolean("source." + source.id, source.defaultSelected);
        ReadingWindowTest.foreground();
        try (ActivityScenario<OnlineSearchActivity> ignored = ActivityScenario.launch(OnlineSearchActivity.class)) {
            closeSoftKeyboard();
            Matcher<View> button = allOf(withText(startsWith("书源  ")), isClickable());
            awaitEnabled(button);
            onView(button).perform(scrollTo(), click());
            InstrumentationRegistry.getInstrumentation().getUiAutomation().waitForIdle(400, 5000);
            Matcher<View> row = allOf(isAssignableFrom(CheckBox.class), withText(startsWith(source.name + "\n")));
            Matcher<View> warning = expected == null ? not(withText(containsString(UNAVAILABLE)))
                    : withText(containsString(expected));
            onView(row).inRoot(isDialog()).perform(scrollTo())
                    .check(matches(allOf(isDisplayed(), isEnabled(), isClickable(), warning)))
                    .check(matches(selected ? isChecked() : not(isChecked())))
                    .perform(click()).check(matches(selected ? not(isChecked()) : isChecked()))
                    .perform(click()).check(matches(selected ? isChecked() : not(isChecked())));
            onView(withText("完成")).inRoot(isDialog()).perform(click());
        }
    }

    private void checkManagement(String expected) throws Exception {
        ReadingWindowTest.foreground();
        try (ActivityScenario<SourceUpdatesActivity> ignored = ActivityScenario.launch(SourceUpdatesActivity.class)) {
            onView(withText(R.string.rules_all)).perform(scrollTo(), click());
            onView(withText("站点可用性")).perform(scrollTo()).check(matches(isDisplayed()));
            // Both actions would initiate real network requests, so check their state only.
            Matcher<View> all = withText("检测全部");
            awaitEnabled(all);
            onView(all).perform(scrollTo()).check(matches(allOf(isDisplayed(), isClickable())));
            Matcher<View> retry = withContentDescription("复测" + source.name);
            onView(retry).perform(scrollTo()).check(matches(allOf(withText("复测"), isDisplayed(), isEnabled(), isClickable())));
            onView(allOf(withText(expected), withParent(hasSibling(retry))))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            if ("需要网页验证".equals(expected)) {
                onView(withContentDescription("打开" + source.name + "官网")).perform(scrollTo())
                        .check(matches(allOf(isDisplayed(), isEnabled(), isClickable())));
            }
        }
    }

    // The search rules and management indicators are populated by separate local workers.
    private static void awaitEnabled(Matcher<View> view) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (true) {
            try {
                onView(allOf(view, isEnabled())).check(matches(isEnabled()));
                return;
            } catch (NoMatchingViewException waiting) {
                if (SystemClock.uptimeMillis() >= deadline) throw waiting;
                SystemClock.sleep(50);
            }
        }
    }
}
