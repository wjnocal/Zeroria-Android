package com.wjnocal.novelreader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

/** A single sizing rule for discovery, Pixiv and their loading rows. */
final class TabletComicGrid extends RecyclerView {
    private final int edge;
    private int requested;

    public TabletComicGrid(Context context) {
        this(context, 11);
    }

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

    int pixivHeight(int width, float ratio) {
        int height = Math.round(width * ratio);
        // Reserve space for both title lines on short windows with large type.
        if (getResources().getConfiguration().screenHeightDp <= 650
                && getResources().getConfiguration().fontScale > 1.25f) {
            height = Math.min(height, Ink.dp(getContext(), 104));
        }
        return height;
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

    View placeholders(boolean pixiv) {
        Context c = getContext();
        int gap = Ink.dp(c, pixiv ? 6 : 5);
        int top = Ink.dp(c, pixiv ? 6 : 16);
        float radius = Ink.dp(c, 12);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(pixiv ? Ink.SOFT : Ink.SURFACE);
        return new View(c) {
            private int count, border, tile;

            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = MeasureSpec.getSize(widthSpec);
                count = columns(width);
                border = gutter(width);
                tile = Math.max(1, (width - border * 2) / count - gap * 2);
                int height = top + (pixiv ? pixivHeight(tile, 1.24f) : Math.round(tile * 1.39f));
                setMeasuredDimension(width, resolveSize(height, heightSpec));
            }

            @Override protected void onDraw(Canvas canvas) {
                for (int i = 0; i < count; i++) {
                    float ratio = !pixiv ? 1.39f : i % 2 == 0 ? 1.24f : 1f;
                    int x = border + i * (tile + 2 * gap) + gap;
                    float height = pixiv ? pixivHeight(tile, ratio) : tile * ratio;
                    canvas.drawRoundRect(x, top, x + tile, top + height, radius, radius, paint);
                }
            }
        };
    }
}
