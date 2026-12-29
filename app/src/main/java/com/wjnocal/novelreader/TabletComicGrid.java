package com.wjnocal.novelreader;

import android.content.Context;
import android.widget.LinearLayout;
import android.view.View;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

/** A single sizing rule for discovery, Pixiv and their loading rows. */
final class TabletComicGrid extends RecyclerView {
    private final int edge;
    private int requested;

    TabletComicGrid(Context context, int edgeDp) {
        super(context);
        edge = Ink.dp(context, edgeDp);
    }

    void setColumns(int preferred) {
        requested = preferred;
        requestLayout();
    }

    private int columns(int width) {
        if (requested == 2 || requested == 3) return requested;
        boolean shortPane = getResources().getConfiguration().screenHeightDp <= 650
                && width < Ink.dp(getContext(), 580);
        boolean large = getResources().getConfiguration().fontScale > 1.25f;
        int tile = Ink.dp(getContext(), shortPane ? 118 : large ? 176 : 146);
        return Math.max(2, Math.round((width - Ink.dp(getContext(), 22)) / (float) tile));
    }

    private int gutter(int width) {
        return requested == 0 ? edge : Math.max(edge, (width - requested * Ink.dp(getContext(), 212)) / 2);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // A post-layout change can skip the next traversal if the keyboard dismisses
        // or a sheet closes in the same frame. Resolve spans before RecyclerView lays out.
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
            int width = MeasureSpec.getSize(widthSpec);
            int span = columns(width);
            int border = gutter(width);
            if (getPaddingLeft() != border) setPadding(border, getPaddingTop(), border, getPaddingBottom());
            LayoutManager manager = getLayoutManager();
            if (manager instanceof GridLayoutManager) {
                GridLayoutManager grid = (GridLayoutManager) manager;
                if (span != grid.getSpanCount()) grid.setSpanCount(span);
            } else if (manager instanceof StaggeredGridLayoutManager) {
                StaggeredGridLayoutManager grid = (StaggeredGridLayoutManager) manager;
                if (span != grid.getSpanCount()) grid.setSpanCount(span);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    LinearLayout placeholders(boolean pixiv) {
        Context c = getContext();
        return new LinearLayout(c) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = MeasureSpec.getSize(widthSpec);
                int count = columns(width);
                int border = gutter(width);
                int gap = Ink.dp(c, pixiv ? 6 : 5);
                int tile = Math.max(1, (width - border * 2) / count - gap * 2);
                setPadding(border, Ink.dp(c, pixiv ? 6 : 16), border, 0);
                if (getChildCount() != count) {
                    removeAllViews();
                    for (int i = 0; i < count; i++) {
                        View cover = new View(c);
                        cover.setBackground(Ink.shape(c, pixiv ? Ink.SOFT : Ink.SURFACE, 12));
                        LayoutParams p = new LayoutParams(0, 1, 1);
                        p.setMargins(gap, 0, gap, 0);
                        addView(cover, p);
                    }
                }
                for (int i = 0; i < count; i++) {
                    float ratio = !pixiv ? 1.39f : i % 2 == 0 ? 1.24f : 1f;
                    getChildAt(i).getLayoutParams().height = Math.round(tile * ratio);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
    }
}
