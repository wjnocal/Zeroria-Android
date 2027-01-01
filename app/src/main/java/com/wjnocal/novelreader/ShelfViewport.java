// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.content.SharedPreferences;
import android.view.View;

import androidx.core.view.OneShotPreDrawListener;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.AppBarLayout;
import com.wjnocal.novelreader.ui.BooksAdapter;

/** Each shelf remembers a book or folder, not a fragile adapter index or a device pixel count. */
final class ShelfViewport {
    private final RecyclerView grid;
    private final AppBarLayout header;
    private final SharedPreferences memory;
    private final BooksAdapter books;
    private int revision;
    private final String[] activeFilters = new String[2];
    private RecyclerView.OnScrollListener returning;

    ShelfViewport(RecyclerView grid, AppBarLayout header, SharedPreferences memory) {
        this.grid = grid;
        this.header = header;
        this.memory = memory;
        books = (BooksAdapter) grid.getAdapter();
    }

    private String prefix(boolean comic) {
        return comic ? "comic." : "novel.";
    }

    String filter(boolean comic, String fallback) {
        String filter = activeFilters[comic ? 1 : 0];
        return filter == null ? fallback : filter;
    }

    void remember(boolean comic, String filter) {
        if (!grid.isShown() || books.isSelectionMode() || grid.hasPendingAdapterUpdates()) return;
        LinearLayoutManager lm = (LinearLayoutManager) grid.getLayoutManager();
        int first = lm.findFirstVisibleItemPosition();
        View row = lm.findViewByPosition(first);
        if (first < 0 || row == null) return;
        String p = prefix(comic);
        activeFilters[comic ? 1 : 0] = filter;
        int top = lm.getDecoratedTop(row) - grid.getPaddingTop();
        float fold = header.getTotalScrollRange() <= 0 ? 0
                : Math.min(1f, -header.getTop() / (float) header.getTotalScrollRange());
        boolean atTop = first == 0 && top >= 0 && fold <= 0;
        memory.edit().putString(p + "filter", filter).putString(p + "row", atTop ? "" : books.rowKey(first))
                .putFloat(p + "offset", top / (float) Math.max(1, row.getHeight()))
                .putFloat(p + "fold", fold).apply();
    }

    void restore(boolean comic, String filter) {
        cancel();
        String p = prefix(comic);
        String key = filter.equals(memory.getString(p + "filter", "")) ? memory.getString(p + "row", "") : "";
        int index = key.isEmpty() ? -1 : books.positionOf(key);
        float fold = index < 0 ? 0 : memory.getFloat(p + "fold", 0);
        float offset = index < 0 ? 0 : memory.getFloat(p + "offset", 0);
        int target = Math.max(0, index);
        LinearLayoutManager lm = (LinearLayoutManager) grid.getLayoutManager();
        header.setExpanded(fold < 1, false);
        lm.scrollToPositionWithOffset(target, 0);
        int ticket = revision;
        if (offset == 0 && (fold == 0 || fold == 1)) return;
        OneShotPreDrawListener.add(grid, () -> {
            if (ticket != revision || grid.getLayoutManager() != lm) return;
            View row = lm.findViewByPosition(target);
            if (fold > 0 && fold < 1) {
                grid.nestedScrollBy(0, Math.round(fold * header.getTotalScrollRange()));
            }
            if (row != null && offset != 0) {
                int move = lm.getDecoratedTop(row) - grid.getPaddingTop() - Math.round(offset * row.getHeight());
                grid.scrollBy(0, move);
            }
        });
    }

    /** A recent read can move in front of the old first row. Anchor the new order before layout. */
    boolean followReading(long bookId, int previousPosition) {
        if (previousPosition <= 0 || grid.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return false;
        int target = books.findPositionById(bookId);
        if (target < 0 || target >= previousPosition) return false;
        cancel();
        LinearLayoutManager lm = (LinearLayoutManager) grid.getLayoutManager();
        // Keep visible pinned rows and the current header fold. Never scroll through intervening books.
        int first = lm.findFirstCompletelyVisibleItemPosition();
        boolean inView = first >= 0 && first <= target && target <= lm.findLastCompletelyVisibleItemPosition();
        lm.scrollToPositionWithOffset(inView ? first : target, 0);
        return true;
    }

    void cancel() {
        revision++;
        if (returning != null) {
            grid.removeOnScrollListener(returning);
            returning = null;
        }
        grid.stopScroll();
    }

    void top(boolean animate) {
        cancel();
        LinearLayoutManager lm = (LinearLayoutManager) grid.getLayoutManager();
        if (!animate || !grid.canScrollVertically(-1)) {
            if (!animate) lm.scrollToPositionWithOffset(0, 0);
            header.setExpanded(true, animate);
            return;
        }
        returning = new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(RecyclerView view, int state) {
                if (state == RecyclerView.SCROLL_STATE_SETTLING) return;
                grid.removeOnScrollListener(this);
                returning = null;
                if (state == RecyclerView.SCROLL_STATE_IDLE) header.setExpanded(true, true);
            }
        };
        grid.addOnScrollListener(returning);
        // Bound animated travel on very large shelves.
        if (lm.findFirstVisibleItemPosition() > 40) lm.scrollToPositionWithOffset(24, 0);
        grid.smoothScrollToPosition(0);
    }
}
