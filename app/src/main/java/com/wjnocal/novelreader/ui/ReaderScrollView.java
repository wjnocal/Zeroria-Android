package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.ScrollView;

/** Hand unclaimed drag gestures to ScrollView, without turning a scroll or a selection into a click. */
public final class ReaderScrollView extends ScrollView {
    enum Result { SCROLL, CONSUMED, CLICK }
    interface ReaderInput {
        Result handle(MotionEvent event);
    }

    private ReaderInput input;
    private boolean scrolling;

    public ReaderScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setReaderInput(ReaderInput input) {
        this.input = input;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        Result result = input == null ? Result.SCROLL : input.handle(event);
        if (result == Result.SCROLL) {
            boolean handled = super.onTouchEvent(event);
            int action = event.getActionMasked();
            scrolling = handled && action != MotionEvent.ACTION_CANCEL && action != MotionEvent.ACTION_UP;
            return handled;
        }
        if (scrolling) {
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.onTouchEvent(cancel);
            cancel.recycle();
            scrolling = false;
        }
        if (result == Result.CLICK) performClick();
        return true;
    }

    @Override public boolean performClick() {
        return isEnabled() && super.performClick();
    }
}
