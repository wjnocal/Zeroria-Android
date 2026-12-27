package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.FrameLayout;
import com.wjnocal.novelreader.R;
import java.util.function.IntConsumer;

/** Only confirmed single taps activate the controls. Pinch, pan and double tap remain separate. */
public abstract class ComicPageSurface extends FrameLayout {
    private GestureDetector detector;
    private ScaleGestureDetector pinch;
    private boolean multiTouch;

    protected ComicPageSurface(Context context) {
        super(context);
        setBackgroundColor(0xFF0D0D10);
    }

    protected final void setPageActions(Runnable toggle, IntConsumer turn) {
        setContentDescription(getResources().getString(R.string.accessible_comic_page));
        ReaderActions.click(this, R.string.accessible_reader_controls, toggle);
        ReaderActions.add(this, R.string.accessible_previous_page, () -> turn.accept(-1));
        ReaderActions.add(this, R.string.accessible_next_page, () -> turn.accept(1));
        ReaderActions.add(this, R.string.accessible_zoom_toggle, () -> zoomAt(getWidth() / 2f, getHeight() / 2f));
    }

    protected abstract void zoomAt(float x, float y);
    protected abstract void scalePage(ScaleGestureDetector detector);
    protected abstract void panPage(float dx, float dy);
    protected abstract void flingPage(MotionEvent start, MotionEvent end, float vx, float vy);
    protected abstract void tapEdge(int direction);

    @Override public boolean performClick() {
        if (!isEnabled() || multiTouch) return false;
        return super.performClick();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || !isClickable()) return super.onTouchEvent(event);
        if (detector == null) {
            pinch = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    scalePage(d);
                    return true;
                }
            });
            detector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    zoomAt(e.getX(), e.getY());
                    return true;
                }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (multiTouch || !isAttachedToWindow()) return false;
                    if (e.getX() < getWidth() / 3f) tapEdge(-1);
                    else if (e.getX() > getWidth() * 2f / 3f) tapEdge(1);
                    else performClick();
                    return true;
                }
                @Override public boolean onScroll(MotionEvent start, MotionEvent end, float dx, float dy) {
                    if (!multiTouch && !pinch.isInProgress()) panPage(dx, dy);
                    return true;
                }
                @Override public boolean onFling(MotionEvent start, MotionEvent end, float vx, float vy) {
                    if (start != null && !multiTouch) flingPage(start, end, vx, vy);
                    return true;
                }
            });
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) multiTouch = false;
        if (event.getPointerCount() > 1) multiTouch = true;
        pinch.onTouchEvent(event);
        detector.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL)
            multiTouch = false;
        return true;
    }
}
