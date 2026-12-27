package com.wjnocal.novelreader.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.UserProfile;
import com.wjnocal.novelreader.data.NoteEntity;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class NotesAdapter extends RecyclerView.Adapter<NotesAdapter.NoteViewHolder> {

    public interface Listener {
        void onNoteClick(NoteEntity note);

        void onNoteLongClick(NoteEntity note);
    }

    private final Listener listener;
    private final RowList<NoteEntity> notes = new RowList<>(this, n -> new RowList.State(
            n.id, n.bookId, n.chapterIndex, n.pageIndex, n.pageStartOffset, n.chapterTitle,
            n.createdAt, n.noteText, n.selectedText, n.color, n.syncId, n.updatedAt));
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());

    public NotesAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submitList(List<NoteEntity> newNotes) {
        notes.submit(newNotes);
    }

    @NonNull
    @Override
    public NoteViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_bookmark, parent, false);
        view.setBackground(Ink.card(parent.getContext(), 16));
        Ink.ripple(view);
        return new NoteViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull NoteViewHolder holder, int position) {
        NoteEntity note = notes.get(position);
        holder.title.setText(note.chapterTitle == null ? "阅读笔记" : note.chapterTitle);
        holder.title.setTextColor(Ink.ACCENT);
        holder.meta.setText(holder.itemView.getContext().getString(R.string.reader_note_info,
                note.pageIndex + 1, dateFormat.format(new Date(note.createdAt))));
        holder.meta.setTextColor(Ink.MUTED);
        String body = CommentReply.display(note.noteText, UserProfile.name(holder.itemView.getContext()));
        if (body == null || body.trim().isEmpty()) {
            body = note.selectedText;
            holder.summary.setText(body == null ? "" : body.trim());
        } else {
            holder.summary.setText(body.trim());
        }
        holder.summary.setTextColor(Ink.TEXT);
        holder.itemView.setOnClickListener(v -> listener.onNoteClick(note));
        holder.itemView.setOnLongClickListener(v -> {
            listener.onNoteLongClick(note);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return notes.size();
    }

    static class NoteViewHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView meta;
        final TextView summary;

        NoteViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.bookmarkTitle);
            meta = itemView.findViewById(R.id.bookmarkMeta);
            summary = itemView.findViewById(R.id.bookmarkSummary);
        }
    }
}
