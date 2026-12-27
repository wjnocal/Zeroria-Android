package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import java.util.List;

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
        int requested = savedInstanceState != null ? -1 : getIntent().getIntExtra(EXTRA_CHAPTER, -1);
        AppDatabase database = AppDatabase.getInstance(this);
        database.getTransactionExecutor().execute(() -> {
            BookEntity book = database.bookDao().getById(bookId);
            List<MangaRemoteChapter> chapters = database.mangaRemoteChapterDao().getForBook(bookId);
            com.wjnocal.novelreader.data.MangaRemoteBook remote = database.mangaRemoteBookDao().findByBookId(bookId);
            String sourceId = remote == null ? "" : remote.sourceId;
            ComicSource source;
            try {
                source = new ComicSources(this).reader(sourceId);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    finish();
                });
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (book == null || chapters.isEmpty()) {
                    Toast.makeText(this, "漫画目录为空，请从搜索页重新打开作品", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                int start = requested >= 0 ? requested : book.currentChapterIndex;
                start = Math.max(0, Math.min(start, chapters.size() - 1));
                if (chapters.get(start).unavailable) {
                    Toast.makeText(this,"原章节已不可用，尝试相邻章节",Toast.LENGTH_SHORT).show();
                    while (start<chapters.size() && chapters.get(start).unavailable) start++;
                    if (start==chapters.size()) {
                        start=chapters.size()-1;
                        while (start>=0 && chapters.get(start).unavailable) start--;
                    }
                    if (start<0) { finish(); return; }
                }
                int page=getIntent().getIntExtra("pixivPage",-1);
                if(savedInstanceState==null && ComicSources.PIX.equals(sourceId) && page>=0
                        && page<chapters.get(start).pageCount) book.currentPageIndex=page;
                setContentView(new MangaRemoteReaderView(this, book, chapters, start, sourceId, source));
            });
        });
    }
}
