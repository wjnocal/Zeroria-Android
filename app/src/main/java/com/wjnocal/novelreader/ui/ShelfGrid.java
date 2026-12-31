package com.wjnocal.novelreader.ui;

import android.content.Context;
import android.util.AttributeSet;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.TabletLayout;

/** Span count follows the measured space below the shelf header, including in split-screen. */
public final class ShelfGrid extends RecyclerView {
    private final boolean tablet;
    private int requestedColumns;

    public ShelfGrid(Context context, AttributeSet attrs) {
        super(context, attrs);
        tablet = TabletLayout.enabled(context);
    }

    public void setRequestedColumns(int columns) {
        if (requestedColumns == columns) return;
        requestedColumns = columns;
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if ((tablet || requestedColumns >= 2) && getLayoutManager() instanceof GridLayoutManager
                && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
            GridLayoutManager grid = (GridLayoutManager) getLayoutManager();
            int width = MeasureSpec.getSize(widthSpec);
            int height = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
            float fontScale = getResources().getConfiguration().fontScale;
            int captions = Ink.dp(getContext(), 22 + 64 * fontScale);
            int gap = Ink.dp(getContext(), 14);
            int card = Math.min(Ink.dp(getContext(), 166), Math.max(Ink.dp(getContext(), 96),
                    Math.round((height - captions) * .7f)));
            int slot = card + gap;
            int columns = requestedColumns >= 2 ? requestedColumns : Math.max(2, (width + slot - 1) / slot);
            if (grid.getSpanCount() != columns) grid.setSpanCount(columns);
            // Explicit 2/3/4 column choices keep their count, with a narrower centered grid.
            if (requestedColumns >= 2 && width > columns * slot) {
                widthSpec = MeasureSpec.makeMeasureSpec(columns * slot, MeasureSpec.EXACTLY);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
