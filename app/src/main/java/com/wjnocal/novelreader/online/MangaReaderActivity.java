package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MangaReaderActivity extends AppCompatActivity {
    private static final String EXTRA_BOOK_ID = "manga_book_id";
    private static final String EXTRA_CHAPTER = "manga_chapter_index";

    public static Intent createIntent(Context context, long bookId, int chapterIndex) {
        return new Intent(context, MangaReaderActivity.class)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_CHAPTER, chapterIndex);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ink.bars(this);
        long bookId = getIntent().getLongExtra(EXTRA_BOOK_ID, 0L);
        int requested = getIntent().getIntExtra(EXTRA_CHAPTER, -1);
        AppDatabase database = AppDatabase.getInstance(this);
        ExecutorService loader = Executors.newSingleThreadExecutor();
        loader.execute(() -> {
            BookEntity book = database.bookDao().getById(bookId);
            List<MangaRemoteChapter> chapters = database.mangaRemoteChapterDao().getForBook(bookId);
            runOnUiThread(() -> {
                loader.shutdown();
                if (book == null || chapters.isEmpty()) {
                    finish();
                    return;
                }
                int start = requested >= 0 ? requested : book.currentChapterIndex;
                start = Math.max(0, Math.min(start, chapters.size() - 1));
                setContentView(new MangaRemoteReaderView(this, book, chapters, start));
            });
        });
    }
}
