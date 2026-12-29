package com.wjnocal.novelreader;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.online.ComicRule;
import com.wjnocal.novelreader.online.ComicRuleStore;

import org.junit.Before;
import org.junit.Test;
import java.util.HashSet;
import java.util.Set;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** UI smoke tests deliberately stop before installation, with no network requests. */
public class ComicRuleUiTest {
    private ComicRuleStore store;

    @Before public void setup() throws Exception {
        android.content.Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(c.getPackageName().endsWith(".davqa.guidecheck.preview"));
        ReadingWindowTest.foreground();
        store=ComicRuleStore.get(c);
    }
    private static void waitForReveal() {
        // Espresso cannot track the settings page's ViewPropertyAnimator.
        onView(isRoot()).perform(new androidx.test.espresso.ViewAction() {
            @Override public org.hamcrest.Matcher<android.view.View> getConstraints(){return isRoot();}
            @Override public String getDescription(){return "等待来源菜单入场动画结束";}
            @Override public void perform(androidx.test.espresso.UiController ui,android.view.View v) {
                ui.loopMainThreadForAtLeast(350);
            }
        });
    }

    private void open(String action) {
        waitForReveal();
        onView(withText("漫画源更新与导入")).perform(scrollTo(),click());
        waitForReveal();
        onView(withText(action)).perform(scrollTo(),click());
    }

    @Test public void unsignedPreviewIsCancelable() {
        Set<String> before=new HashSet<>(store.keys());
        String draft=ComicRule.template().replace("\"demo\"","\"draft_preview\"");
        try (ActivityScenario<ComicSettingsActivity> screen=ActivityScenario.launch(ComicSettingsActivity.class)) {
            open("粘贴规则");
            onView(withContentDescription("漫画规则内容")).perform(replaceText(draft),closeSoftKeyboard());
            onView(withText("预览")).perform(click());
            onView(withText("预览漫画源")).check(matches(isDisplayed()));
            onView(withText(org.hamcrest.Matchers.containsString("此规则未签名"))).check(matches(isDisplayed()));
            onView(withText("取消")).perform(click());
            screen.recreate();
            onView(withText("更新与导入")).check(matches(isDisplayed()));
        }
        assertEquals(before,store.keys());
    }

    @Test public void rejectLoopbackBeforeFetchingSubscription() {
        int n=store.subscriptions().size();
        try (ActivityScenario<ComicSettingsActivity> screen=ActivityScenario.launch(ComicSettingsActivity.class)) {
            open("添加订阅");
            onView(withContentDescription("漫画订阅地址"))
                    .perform(replaceText("https://127.0.0.1/feeds"),closeSoftKeyboard());
            onView(withText("预览")).perform(click());
            onView(withContentDescription("漫画订阅地址")).check((view,error)->{
                if(error!=null) throw error;
                assertNotNull(((android.widget.EditText)view).getError());
            });
        }
        assertEquals(n,store.subscriptions().size());
    }
}
