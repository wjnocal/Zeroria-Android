package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import com.wjnocal.novelreader.TabletLayout;

/** Keep books, folder jackets and add tiles aligned when the number of columns changes. */
public final class ShelfCover extends FrameLayout {
    private final boolean tablet;
    private boolean grid = true;
    private boolean comic;
    private boolean fit;

    void setFit(boolean enabled) {
        if (fit != enabled) {
            fit = enabled;
            requestLayout();
        }
    }

    public ShelfCover(Context context, AttributeSet attrs) {
        super(context, attrs);
        tablet = TabletLayout.enabled(context);
    }

    boolean isTablet() {
        return tablet;
    }

    void setComic(boolean comic) {
        if (this.comic == comic) return;
        this.comic = comic;
        if (tablet) requestLayout();
    }

    void setGrid(boolean grid) {
        this.grid = grid;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if ((tablet || fit) && grid && MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) {
            int height = Math.round(MeasureSpec.getSize(widthSpec) * (comic ? 4f / 3 : 10f / 7));
            heightSpec = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
