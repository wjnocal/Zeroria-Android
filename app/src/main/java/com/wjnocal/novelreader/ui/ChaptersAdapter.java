package com.wjnocal.novelreader.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.data.ChapterEntity;

import java.util.List;

public class ChaptersAdapter extends RecyclerView.Adapter<ChaptersAdapter.ChapterViewHolder> {
    public interface Listener {
        void onChapterClick(ChapterEntity chapter);
    }

    private final Listener listener;
    private final RowList<ChapterEntity> chapters = new RowList<>(this, n -> new RowList.State(
            n.chapterIndex, n.bookId, n.title));
    private int selectedIndex = -1;

    public ChaptersAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<ChapterEntity> newChapters, int selectedIndex) {
        chapters.submit(newChapters);
        selectChapter(selectedIndex);
    }

    void selectChapter(int index) {
        if (selectedIndex == index) return;
        int previous = selectedIndex;
        selectedIndex = index;
        notifyChapter(previous);
        notifyChapter(index);
    }

    private void notifyChapter(int index) {
        if (index < 0) return;
        if (index < chapters.size() && chapters.get(index).chapterIndex == index) {
            notifyItemChanged(index);
            return;
        }
        // Partially downloaded catalogs may still have gaps.
        for (int i = 0; i < chapters.size(); i++) {
            if (chapters.get(i).chapterIndex == index) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    @NonNull
    @Override
    public ChapterViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chapter, parent, false);
        Ink.ripple(view);
        return new ChapterViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ChapterViewHolder holder, int position) {
        ChapterEntity chapter = chapters.get(position);
        holder.title.setText(holder.itemView.getContext().getString(R.string.reader_chapter_row, chapter.chapterIndex + 1, chapter.title));
        boolean selected = chapter.chapterIndex == selectedIndex;
        holder.title.setSelected(selected);
        holder.title.setTextColor(selected ? Ink.ACCENT : Ink.TEXT);
        holder.title.setBackground(selected ? Ink.shape(holder.title.getContext(), Ink.SOFT, 14) : null);
        holder.title.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        holder.itemView.setOnClickListener(v -> listener.onChapterClick(chapter));
    }

    @Override
    public int getItemCount() {
        return chapters.size();
    }

    static class ChapterViewHolder extends RecyclerView.ViewHolder {
        final TextView title;

        ChapterViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.chapterRowTitle);
        }
    }
}
