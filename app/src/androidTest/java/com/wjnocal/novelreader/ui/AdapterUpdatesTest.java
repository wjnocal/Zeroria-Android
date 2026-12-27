package com.wjnocal.novelreader.ui;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.BookmarkEntity;
import com.wjnocal.novelreader.data.ChapterEntity;
import com.wjnocal.novelreader.data.NoteEntity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AdapterUpdatesTest {
    private static final class Events extends RecyclerView.AdapterDataObserver {
        final List<Integer> changed = new ArrayList<>();
        int inserted, removed, moved;

        Events(RecyclerView.Adapter<?> adapter) { adapter.registerAdapterDataObserver(this); }

        @Override public void onChanged() { fail("Unexpected full refresh"); }
        @Override public void onItemRangeChanged(int start, int count, Object payload) {
            for (int i = 0; i < count; i++) changed.add(start + i);
        }
        @Override public void onItemRangeInserted(int start, int count) { inserted += count; }
        @Override public void onItemRangeRemoved(int start, int count) { removed += count; }
        @Override public void onItemRangeMoved(int from, int to, int count) { moved += count; }
    }

    private static BookEntity book(long id) {
        BookEntity b = new BookEntity();
        b.id = id;
        b.title = "book" + id;
        return b;
    }

    @Test public void selectionAndHighlightOnlyChangeAffectedBooks() {
        BooksAdapter adapter = new BooksAdapter(null);
        BookEntity a = book(1), b = book(2), c = book(3);
        adapter.submitBooks(Arrays.asList(a, b, c));
        Events events = new Events(adapter);
        adapter.setSelectionMode(true);
        adapter.setBookSelected(b, true);
        adapter.setBookSelected(b, true);
        adapter.setHighlight(a.id, true);
        adapter.setHighlight(c.id, true);
        adapter.clearHighlight();
        adapter.clearHighlight();
        adapter.setSelectionMode(false);
        assertEquals(Arrays.asList(1, 0, 0, 2, 2, 1), events.changed);
        assertEquals(0, adapter.getSelectedCount());
    }

    @Test public void shelfMoveAndInPlaceEditsPreserveSelectionAndFolderUpdates() {
        BooksAdapter adapter = new BooksAdapter(null);
        BookEntity a = book(1), b = book(2);
        BooksAdapter.FolderItem folder = new BooksAdapter.FolderItem("1", Collections.singletonList(b), 0, 0);
        adapter.submitShelfItems(Arrays.asList(a, folder));
        adapter.setSelectionMode(true);
        adapter.setBookSelected(a, true);
        Events events = new Events(adapter);
        BookEntity fresh = book(1);
        adapter.submitShelfItems(Arrays.asList(folder, fresh));
        assertEquals(1, events.moved);
        assertSame(fresh, adapter.getSelectedBooks().get(0));
        assertTrue(events.changed.isEmpty());
        fresh.unread = 4;
        b.coverModifiedAt = 1;
        adapter.submitShelfItems(Arrays.asList(folder, fresh));
        Collections.sort(events.changed);
        assertEquals(Arrays.asList(0, 1), events.changed);
        adapter.submitShelfItems(Collections.singletonList(folder));
        assertEquals(1, events.removed);
        assertEquals(0, adapter.getSelectedCount());
        adapter.submitBooks(Arrays.asList(book(7), book(8)));
        assertEquals(2, events.removed);
        assertEquals(2, events.inserted);
    }

    @Test public void chapterSwitchChangesTwoRowsAndAppendOnlyInserts() {
        ChaptersAdapter adapter = new ChaptersAdapter(null);
        ChapterEntity a = new ChapterEntity(), b = new ChapterEntity(), c = new ChapterEntity();
        b.chapterIndex = 1;
        c.chapterIndex = 2;
        adapter.submitList(Arrays.asList(a, b), 0);
        Events events = new Events(adapter);
        adapter.selectChapter(1);
        adapter.selectChapter(1);
        adapter.submitList(Arrays.asList(a, b, c), 1);
        assertEquals(Arrays.asList(0, 1), events.changed);
        assertEquals(1, events.inserted);
        assertEquals(0, events.removed);
    }

    @Test public void noteAndBookmarkChangesComparePreviousDisplayedValues() {
        NotesAdapter notes = new NotesAdapter(null);
        BookmarksAdapter bookmarks = new BookmarksAdapter(null);
        NoteEntity note = new NoteEntity();
        BookmarkEntity bookmark = new BookmarkEntity();
        notes.submitList(Collections.singletonList(note));
        bookmarks.submitList(Collections.singletonList(bookmark));
        Events n = new Events(notes);
        Events b = new Events(bookmarks);
        note.noteText = "edited";
        bookmark.pageStartOffset = 47;
        for (int i = 0; i < 2; i++) {
            notes.submitList(Collections.singletonList(note));
            bookmarks.submitList(Collections.singletonList(bookmark));
        }
        assertEquals(Collections.singletonList(0), n.changed);
        assertEquals(Collections.singletonList(0), b.changed);
    }
}
