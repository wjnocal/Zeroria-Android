package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.wjnocal.novelreader.AvatarCropActivity;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.ReadingWindowTest;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReaderInputTest {
    private ActivityScenario<AvatarCropActivity> sample() throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(c.getPackageName().endsWith(".preview"));
        ReadingWindowTest.foreground();
        return ActivityScenario.launch(AvatarCropActivity.createIntent(c,
                Uri.parse("android.resource://" + c.getPackageName() + "/" + R.drawable.river)));
    }

    private static void dispatch(View view, long down, long time, int action, float x) {
        MotionEvent event = MotionEvent.obtain(down, time, action, view.getWidth() * x, view.getHeight() / 2f, 0);
        try { view.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static void tap(View view, long down, float x) {
        dispatch(view, down, down, MotionEvent.ACTION_DOWN, x);
        dispatch(view, down, down + 15, MotionEvent.ACTION_UP, x);
    }

    private static class Surface extends ComicPageSurface {
        int toggles, turns, zooms;
        public Surface(Context context) {
            super(context);
            setPageActions(() -> toggles++, direction -> turns += direction);
        }
        @Override protected void zoomAt(float x, float y) { zooms++; }
        @Override protected void scalePage(ScaleGestureDetector detector) {}
        @Override protected void panPage(float dx, float dy) {}
        @Override protected void flingPage(MotionEvent start, MotionEvent end, float vx, float vy) {}
        @Override protected void tapEdge(int direction) { turns += direction; }
    }

    @Test public void comicSingleDoubleEdgeAndAccessibilityAreDistinct() throws Exception {
        try (ActivityScenario<AvatarCropActivity> screen = sample()) {
            Surface[] holder = new Surface[1];
            CountDownLatch laidOut = new CountDownLatch(1);
            screen.onActivity(a -> {
                holder[0] = new Surface(a);
                holder[0].addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
                    if (r > l && b > t) laidOut.countDown();
                });
                a.setContentView(holder[0]);
            });
            assertTrue(laidOut.await(5, TimeUnit.SECONDS));
            Surface page = holder[0];
            int delay = ViewConfiguration.getDoubleTapTimeout() + 140;
            screen.onActivity(a -> {
                assertTrue(page.getWidth() > 0);
                tap(page, SystemClock.uptimeMillis(), .5f);
            });
            SystemClock.sleep(delay);
            screen.onActivity(a -> {
                assertEquals(1, page.toggles);
                long down = SystemClock.uptimeMillis();
                tap(page, down, .5f);
                tap(page, down + 95, .5f);
            });
            SystemClock.sleep(delay);
            screen.onActivity(a -> {
                assertEquals(1, page.toggles);
                assertEquals(1, page.zooms);
                tap(page, SystemClock.uptimeMillis(), .9f);
            });
            SystemClock.sleep(delay);
            screen.onActivity(a -> {
                assertEquals(1, page.turns);
                assertEquals(1, page.toggles);
                assertTrue(page.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
                assertEquals(2, page.toggles);
            });
        }
    }

    @Test public void readerDoesNotClickOnDragOrCancel() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            ReaderScrollView body = new ReaderScrollView(c, null);
            body.addView(new View(c), new FrameLayout.LayoutParams(-1, 1600));
            int exact = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY);
            body.measure(exact, exact);
            body.layout(0, 0, 600, 600);
            int[] clicks = {0};
            ReaderActions.click(body, R.string.accessible_reader_controls, () -> clicks[0]++);
            body.setReaderInput(event -> event.getActionMasked() == MotionEvent.ACTION_UP
                    ? ReaderScrollView.Result.CLICK : ReaderScrollView.Result.SCROLL);
            long time = SystemClock.uptimeMillis();
            dispatch(body, time, time, MotionEvent.ACTION_DOWN, .5f);
            dispatch(body, time, time + 40, MotionEvent.ACTION_MOVE, .1f);
            dispatch(body, time, time + 80, MotionEvent.ACTION_CANCEL, .1f);
            assertEquals(0, clicks[0]);
            tap(body, time + 90, .5f);
            assertEquals(1, clicks[0]);
            assertTrue(body.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
            assertEquals(2, clicks[0]);
        });
    }

    private static Bitmap cropSample(View crop) {
        Bitmap sample = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sample);
        canvas.scale(96f / crop.getWidth(), 96f / crop.getHeight());
        crop.draw(canvas);
        return sample;
    }

    @Test public void cropDragDoesNotOpenAdjustmentMenuButAccessibleClickDoes() throws Exception {
        Bitmap[] before = new Bitmap[1];
        try (ActivityScenario<AvatarCropActivity> screen = sample()) {
            onView(withContentDescription(R.string.accessible_avatar_crop)).check((crop, error) -> {
                if (error != null) throw error;
                long now = SystemClock.uptimeMillis();
                dispatch(crop, now, now, MotionEvent.ACTION_DOWN, .2f);
                dispatch(crop, now, now + 60, MotionEvent.ACTION_MOVE, .6f);
                dispatch(crop, now, now + 90, MotionEvent.ACTION_UP, .8f);
            });
            onView(withContentDescription(R.string.accessible_avatar_crop)).check(matches(isDisplayed()));
            onView(withContentDescription(R.string.accessible_avatar_crop)).check((crop, error) -> {
                if (error != null) throw error;
                before[0] = cropSample(crop);
                assertTrue(crop.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
            });
            // Wait for the dialog's window transition to settle before tapping the list row.
            onView(withText(R.string.accessible_avatar_zoom_in)).inRoot(isDialog()).check(matches(isDisplayed()));
            InstrumentationRegistry.getInstrumentation().getUiAutomation().waitForIdle(400, 5000);
            onView(withText(R.string.accessible_avatar_zoom_in)).inRoot(isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            onView(withContentDescription(R.string.accessible_avatar_crop)).inRoot(not(isDialog()))
                    .check(matches(isDisplayed())).check((crop, error) -> {
                        if (error != null) throw error;
                        assertFalse("Zoom should change the preview", before[0].sameAs(cropSample(crop)));
                    });
        }
    }
}
