package com.wjnocal.novelreader;

import android.content.Context;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.online.SourceUpdates;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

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
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** These flows change app preferences temporarily. Never run them in the reader's real library. */
@RunWith(AndroidJUnit4.class)
public final class SourceUpdatesUiTest {
    private SourceUpdates updates;

    @Before public void prepare() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(context.getPackageName().endsWith(".guidecheck.preview"));
        ReadingWindowTest.foreground();
        updates = SourceUpdates.get(context);
    }

    private static void checkLargeType(View view, boolean enlarge) {
        if (view instanceof TextView) {
            TextView label = (TextView) view;
            if (enlarge) label.setTextSize(TypedValue.COMPLEX_UNIT_PX, label.getTextSize() * 1.5f);
            else if (label.length() > 0) {
                assertTrue(label.getText().toString(), label.getWidth() > label.getCompoundPaddingLeft() + label.getCompoundPaddingRight());
                assertTrue(label.getText().toString(), label.getHeight() >= label.getLayout().getHeight());
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view;
            for (int i = 0; i < parent.getChildCount(); i++) checkLargeType(parent.getChildAt(i), enlarge);
        }
    }

    @Test public void catalogSurvivesRecreationAndNarrowWindow() {
        try (ActivityScenario<SourceUpdatesActivity> screen = ActivityScenario.launch(SourceUpdatesActivity.class)) {
            onView(withText(R.string.rules_all)).perform(scrollTo(), click());
            onView(withText(R.string.rules_native)).perform(scrollTo()).check(matches(isDisplayed()));
            screen.recreate();
            onView(withText(R.string.rules_all)).check(matches(isDisplayed()));
            onView(withText(R.string.rules_native)).perform(scrollTo()).check(matches(isDisplayed()));
            screen.onActivity(activity -> {
                ViewGroup content = activity.findViewById(android.R.id.content);
                View root = content.getChildAt(0);
                checkLargeType(root, true);
                for (int width : new int[]{320, 800}) {
                    int w = Ink.dp(activity, width), h = Ink.dp(activity, width == 320 ? 760 : 320);
                    root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                    root.layout(0, 0, w, h);
                    assertEquals(w, root.getWidth());
                    checkLargeType(root, false);
                }
                activity.getOnBackPressedDispatcher().onBackPressed();
            });
            onView(withText(R.string.rules_check)).perform(scrollTo()).check(matches(isDisplayed()));
        }
    }

    @Test public void autoUpdateAndAutoCheckStayConsistent() {
        for (int i = 0; i < 450 && updates.snapshot().busy; i++) SystemClock.sleep(100);
        SourceUpdates.Snapshot before = updates.snapshot();
        assertFalse(before.busy);
        updates.setAutoCheck(false);
        try (ActivityScenario<SourceUpdatesActivity> screen = ActivityScenario.launch(SourceUpdatesActivity.class)) {
            onView(withContentDescription(R.string.rules_auto_recheck)).perform(scrollTo())
                    .check(matches(not(isEnabled()))).check(matches(not(isChecked())));
            onView(withContentDescription(R.string.rules_auto_update)).perform(scrollTo(), click());
            assertTrue(updates.snapshot().autoUpdate);
            assertTrue(updates.snapshot().autoCheck);
            onView(withContentDescription(R.string.rules_auto_recheck)).perform(scrollTo(), click());
            assertTrue(updates.snapshot().autoRecheck);
            screen.recreate();
            onView(withContentDescription(R.string.rules_auto_check)).check(matches(isChecked())).perform(scrollTo(), click());
            onView(withContentDescription(R.string.rules_auto_update)).check(matches(not(isChecked())));
            assertFalse(updates.snapshot().autoCheck);
            assertFalse(updates.snapshot().autoUpdate);
            assertFalse(updates.snapshot().autoRecheck);
        } finally {
            updates.setAutoUpdate(before.autoUpdate);
            updates.setAutoCheck(before.autoCheck);
            updates.setAutoRecheck(before.autoRecheck);
        }
    }

    @Test public void searchEntryPreservesQuery() throws Exception {
        try (ActivityScenario<OnlineSearchActivity> screen = ActivityScenario.launch(OnlineSearchActivity.class)) {
            onView(isAssignableFrom(EditText.class)).perform(replaceText("赤壁赋"));
            onView(withText(startsWith("书源"))).perform(scrollTo(), click());
            onView(withText(R.string.rules_title)).inRoot(isDialog()).check(matches(isDisplayed()));
            InstrumentationRegistry.getInstrumentation().getUiAutomation().waitForIdle(400, 5000);
            onView(withText(R.string.rules_title)).inRoot(isDialog()).perform(click());
            onView(withText(R.string.rules_all)).perform(scrollTo()).check(matches(isDisplayed()));
            pressBack();
            onView(isAssignableFrom(EditText.class)).check(matches(withText("赤壁赋")));
        }
    }
}
