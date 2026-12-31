package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.ReaderMotion;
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

    public static Intent preview(Context c,ComicSource.Manga m,int page){
        return new Intent(c,MangaReaderActivity.class).putExtra("previewId",m.id)
                .putExtra("previewTitle",m.title).putExtra("previewAuthor",m.author)
                .putExtra("previewLabel",m.note).putExtra("previewPages",m.pageCount).putExtra("pixivPage",page);
    }

    private void preview(String id,boolean restore){
        Intent args=getIntent();
        BookEntity book=new BookEntity();
        book.id=-Long.parseLong(id);
        book.title=args.getStringExtra("previewTitle");
        book.currentPageIndex=restore?getSharedPreferences("pixiv_library",0).getInt("page."+id,0)
                :Math.max(0,args.getIntExtra("pixivPage",0));
        MangaRemoteChapter chapter=new MangaRemoteChapter();
        chapter.title=args.getStringExtra("previewLabel");
        chapter.groupName=args.getStringExtra("previewAuthor");
        chapter.remoteId=id;chapter.pageCount=args.getIntExtra("previewPages",1);
        setContentView(new MangaRemoteReaderView(this,book,java.util.Collections.singletonList(chapter),
                0,ComicSources.PIX,new PixivSource(),id));
    }

    private java.io.File pendingExport;
    private final androidx.activity.result.ActivityResultLauncher<String> saveImage=registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png"),uri->{
                java.io.File source=pendingExport;
                if(uri==null||source==null)return;
                AppDatabase.getInstance(this).getQueryExecutor().execute(()->{
                    try(java.io.OutputStream stream=getContentResolver().openOutputStream(uri)){
                        android.graphics.Bitmap image=ComicImages.decode(source,8000000);
                        if(stream==null || !image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream))
                            throw new java.io.IOException();
                        runOnUiThread(()->Toast.makeText(this,"图片已保存",Toast.LENGTH_SHORT).show());
                    }catch(Exception e){runOnUiThread(()->Toast.makeText(this,"图片保存失败",Toast.LENGTH_SHORT).show());}
                });
            });
    void exportPage(java.io.File image,String id,int page){
        new Ink.Prompt(this).setTitle("保存当前页")
                .setMessage("仅限本人作品或已获作者授权且原站允许保存的作品。按当前画质导出 PNG，超大图片会缩小。")
                .setNegativeButton("取消",null).setPositiveButton("有权保存",(d,i)->{
                    pendingExport=image;
                    saveImage.launch("Pixiv-"+id+"-"+(page+1)+".png");
                }).show();
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ink.bars(this);
        ReaderMotion.enter(this, savedInstanceState != null);
        String preview=getIntent().getStringExtra("previewId");
        if(preview!=null && preview.matches("[1-9][0-9]{0,14}")){
            preview(preview,savedInstanceState!=null);
            return;
        }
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
                // A missing remote chapter must not hide a complete author-licensed edition.
                // Personal libraries retain their original connection and authorization requirements.
                if (ComicSources.PEPPER.equals(sourceId) && source instanceof RuleComicSource
                        && ((RuleComicSource)source).allowsOffline()) {
                    for (MangaRemoteChapter row:chapters)
                        if (row.unavailable && ComicOffline.complete(this,sourceId,row.remoteId)) row.unavailable=false;
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    finish();
                });
                return;
            }
            int selected = MangaShelf.readerStart(book, chapters, requested, source);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (book == null || chapters.isEmpty()) {
                    Toast.makeText(this, "漫画目录为空，请从搜索页重新打开作品", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                int start = selected >= 0 ? selected : book.currentChapterIndex;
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
                setContentView(new MangaRemoteReaderView(this, book, chapters, start, sourceId, source,
                        remote==null?"":remote.remoteId));
                ReaderMotion.ready(this);
            });
        });
    }
}
