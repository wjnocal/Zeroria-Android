package com.wjnocal.novelreader.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.data.BookmarkEntity;

import java.util.List;

public class BookmarksAdapter extends RecyclerView.Adapter<BookmarksAdapter.BookmarkViewHolder> {
    public interface Listener {
        void onBookmarkClick(BookmarkEntity bookmark);
    }

    private final Listener listener;
    private final RowList<BookmarkEntity> bookmarks = new RowList<>(this, n -> new RowList.State(
            n.id, n.bookId, n.chapterIndex, n.pageIndex, n.pageStartOffset, n.chapterTitle, n.summary));

    public BookmarksAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<BookmarkEntity> newBookmarks) {
        bookmarks.submit(newBookmarks);
    }

    @NonNull
    @Override
    public BookmarkViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_bookmark, parent, false);
        view.setBackground(Ink.card(parent.getContext(), 16));
        Ink.ripple(view);
        return new BookmarkViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull BookmarkViewHolder holder, int position) {
        BookmarkEntity bookmark = bookmarks.get(position);
        holder.title.setText(bookmark.chapterTitle);
        holder.title.setTextColor(Ink.ACCENT);
        holder.meta.setText(holder.itemView.getContext().getString(R.string.page_number, bookmark.pageIndex + 1));
        holder.meta.setTextColor(Ink.MUTED);
        holder.summary.setText(bookmark.summary);
        holder.summary.setTextColor(Ink.TEXT);
        holder.itemView.setOnClickListener(v -> listener.onBookmarkClick(bookmark));
    }

    @Override
    public int getItemCount() {
        return bookmarks.size();
    }

    static class BookmarkViewHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView meta;
        final TextView summary;

        BookmarkViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.bookmarkTitle);
            meta = itemView.findViewById(R.id.bookmarkMeta);
            summary = itemView.findViewById(R.id.bookmarkSummary);
        }
    }
}
