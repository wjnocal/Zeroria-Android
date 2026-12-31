// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.data.BookEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/** A bounded pager of novels. No bitmap snapshots, auto-advance or network work. */
final class ResumeShelf {
    private ResumeShelf() {}

    static List<Object> state(Context c, List<BookEntity> books) {
        List<Object> state = new ArrayList<>();
        state.add(new android.content.res.Configuration(c.getResources().getConfiguration()));
        state.add(Ink.PAPER);
        state.add(Ink.ACCENT);
        for (BookEntity b : books) {
            state.add(b.id);
            state.add(b.title);
            state.add(b.author);
            state.add(b.currentChapterIndex);
            state.add(b.totalChapters);
            state.add(b.chapterProgressPercent());
            state.add(b.novelChapterTitle);
            state.add(b.novelReadAt > 0);
            state.add(b.finishedAt > 0);
        }
        return state;
    }

    static View create(Context c, List<BookEntity> rows, BiConsumer<BookEntity, View> open) {
        if (rows.size() == 1) return ShelfArt.hero(c, rows.get(0), v -> open.accept(rows.get(0), v));
        RecyclerView list = new RecyclerView(c);
        list.setTag("novelPager");
        list.setLayoutManager(new LinearLayoutManager(c, RecyclerView.HORIZONTAL, false));
        list.setNestedScrollingEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        new PagerSnapHelper().attachToRecyclerView(list);
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override public int getItemCount() { return rows.size(); }
            @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                FrameLayout frame = new FrameLayout(c);
                frame.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
                return new RecyclerView.ViewHolder(frame) {};
            }
            @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                FrameLayout frame = (FrameLayout) holder.itemView;
                frame.removeAllViews();
                BookEntity book = rows.get(position);
                frame.addView(ShelfArt.hero(c, book, position, rows.size(), v -> open.accept(book, v)), -1, -2);
            }
        });
        return list;
    }
}
