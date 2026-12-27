package com.wjnocal.novelreader.ui;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.function.Function;

/**
 * Adapter data with a separate snapshot of what was displayed. Room objects can be
 * edited in place, so comparing old and new entity references would miss changes.
 * Submissions are synchronous: callers can locate and scroll to the new rows immediately.
 */
final class RowList<T> extends AbstractList<T> {
    static final class State {
        private final Object key;
        private final Object[] fields;

        // Capture only value types (including immutable strings), never live entities.
        State(Object key, Object... fields) {
            this.key = key;
            this.fields = fields;
        }
    }

    private final RecyclerView.Adapter<?> owner;
    private final Function<T, State> describe;
    private List<T> items = Collections.emptyList();
    private List<State> states = Collections.emptyList();

    RowList(RecyclerView.Adapter<?> owner, Function<T, State> describe) {
        this.owner = owner;
        this.describe = describe;
    }

    @Override public T get(int position) { return items.get(position); }
    @Override public int size() { return items.size(); }

    // Switching between independent shelves can replace thousands of rows with
    // no shared keys. Avoid a quadratic move search when there is nothing to move.
    private static boolean overlaps(List<State> before, List<State> after) {
        if (before.isEmpty() || after.isEmpty()) return false;
        if (Objects.equals(before.get(0).key, after.get(0).key)) return true;
        Set<Object> keys = new HashSet<>();
        for (State row : before) keys.add(row.key);
        for (State row : after) if (keys.contains(row.key)) return true;
        return false;
    }

    void submit(List<? extends T> source) {
        List<T> replacement = new ArrayList<>(source);
        List<State> before = states;
        List<State> after = new ArrayList<>(source.size());
        for (T item : replacement) after.add(describe.apply(item));
        if (!overlaps(before, after)) {
            items = replacement;
            states = after;
            if (!before.isEmpty()) owner.notifyItemRangeRemoved(0, before.size());
            if (!after.isEmpty()) owner.notifyItemRangeInserted(0, after.size());
            return;
        }
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return before.size(); }
            @Override public int getNewListSize() { return after.size(); }

            @Override public boolean areItemsTheSame(int from, int to) {
                return Objects.equals(before.get(from).key, after.get(to).key);
            }

            @Override public boolean areContentsTheSame(int from, int to) {
                return Arrays.equals(before.get(from).fields, after.get(to).fields);
            }
        });
        items = replacement;
        states = after;
        diff.dispatchUpdatesTo(owner);
    }
}
