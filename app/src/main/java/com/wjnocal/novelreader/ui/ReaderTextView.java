package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.Spanned;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatTextView;

/** A spread is one selectable, accessible text range. A non-rendering span travels
 * with that range during page turns, including when a drag is cancelled. */
public final class ReaderTextView extends AppCompatTextView {
    static final class ColumnBreak {}

    private final Paint rule = new Paint();
    private int stride;
    private int viewportHeight;

    public ReaderTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void columns(int advance, int height) {
        if (stride == advance && viewportHeight == height) return;
        stride = advance;
        viewportHeight = height;
        requestLayout();
        invalidate();
    }

    int stride() {
        return stride;
    }

    int splitTop() {
        Layout layout = getLayout();
        if (stride == 0 || layout == null || !(layout.getText() instanceof Spanned)) return 0;
        Spanned text = (Spanned) layout.getText();
        ColumnBreak[] breaks = text.getSpans(0, text.length(), ColumnBreak.class);
        if (breaks.length == 0) return 0;
        return layout.getLineTop(layout.getLineForOffset(text.getSpanStart(breaks[0])));
    }

    /** Map a point in the padded view to the continuous text layout. */
    static boolean mapPoint(android.widget.TextView view, android.graphics.PointF p) {
        if (!(view instanceof ReaderTextView)) return true;
        ReaderTextView body = (ReaderTextView) view;
        if (body.stride == 0) return true;
        int split = body.splitTop();
        if (p.y < 0 || p.x < 0) return false;
        if (p.x >= body.stride && split > 0) {
            p.x -= body.stride;
            p.y += split;
        } else if (split > 0 && p.y >= split) {
            return false;
        }
        return p.x < body.getLayout().getWidth() && p.y < body.getLayout().getHeight();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (stride > 0 && viewportHeight > 0) {
            heightSpec = MeasureSpec.makeMeasureSpec(viewportHeight, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onDraw(Canvas canvas) {
        int split = splitTop();
        if (split == 0) {
            super.onDraw(canvas);
            return;
        }
        Layout layout = getLayout();
        int height = getHeight() - getPaddingTop() - getPaddingBottom();
        getPaint().setColor(getCurrentTextColor());
        getPaint().drawableState = getDrawableState();
        int original = canvas.save();
        canvas.translate(getPaddingLeft(), getPaddingTop());
        int left = canvas.save();
        canvas.clipRect(0, 0, layout.getWidth(), Math.min(split, height));
        layout.draw(canvas);
        canvas.restoreToCount(left);
        rule.setColor(getCurrentTextColor());
        rule.setAlpha(30);
        float middle = (layout.getWidth() + stride) * .5f;
        canvas.drawLine(middle, 0, middle, height, rule);
        canvas.translate(stride, -split);
        canvas.clipRect(0, split, layout.getWidth(), height + split);
        layout.draw(canvas);
        canvas.restoreToCount(original);
    }
}
