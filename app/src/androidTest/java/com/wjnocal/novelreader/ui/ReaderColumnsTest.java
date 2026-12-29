package com.wjnocal.novelreader.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.PointF;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.View;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class ReaderColumnsTest {
    @Test public void spreadsPreserveBothSidesAndTheFinalOddPage() {
        List<PageInfo> result = TextPaginator.spreads(Arrays.asList(
                new PageInfo(0, 260), new PageInfo(260, 503), new PageInfo(503, 610)));
        assertEquals(2, result.size());
        assertEquals(0, result.get(0).start);
        assertEquals(260, result.get(0).middle);
        assertEquals(503, result.get(0).end);
        assertEquals(503, result.get(1).start);
        assertEquals(-1, result.get(1).middle);
        assertEquals(610, result.get(1).end);
        assertEquals(0, TextPaginator.findPageByOffset(result, 260));
        assertEquals(1, TextPaginator.findPageByOffset(result, 503));
    }

    @Test public void rightColumnUsesSourceCoordinatesAndTheGutterIsNotSelectable() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            ReaderTextView view = new ReaderTextView(context, null);
            view.setPadding(20, 12, 540, 12);
            view.setTextSize(16);
            view.columns(520, 600);
            SpannableStringBuilder text = new SpannableStringBuilder("第一行\n下一栏");
            text.setSpan(new ReaderTextView.ColumnBreak(), 4, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            view.setText(text);
            view.measure(View.MeasureSpec.makeMeasureSpec(1040, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
            assertEquals(600, view.getHeight());
            int split = view.splitTop();
            assertTrue(split > 0);
            PointF right = new PointF(540, 2);
            assertTrue(ReaderTextView.mapPoint(view, right));
            assertEquals(20, right.x, .1f);
            assertEquals(split + 2, right.y, .1f);
            assertFalse(ReaderTextView.mapPoint(view, new PointF(495, 2)));
            assertFalse(ReaderTextView.mapPoint(view, new PointF(16, split + 1)));
            view.columns(0, 0);
            assertEquals(0, view.splitTop());
        });
    }
}
