package com.wjnocal.novelreader.online;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.wjnocal.novelreader.Ink;
import com.wjnocal.novelreader.ui.ComicPageSurface;
import com.wjnocal.novelreader.ui.ComicPageFit;
import com.wjnocal.novelreader.TabletLayout;
import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.ui.ReaderChrome;
import com.wjnocal.novelreader.ComicTutorial;
import com.wjnocal.novelreader.OnboardingCoachMark;
import com.wjnocal.novelreader.data.AppDatabase;
import com.wjnocal.novelreader.data.BookEntity;
import com.wjnocal.novelreader.data.MangaRemoteChapter;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Remote image reader that shares the same reading position fields as local comics. */
final class MangaRemoteReaderView extends ComicPageSurface {
    private static final int RIGHT_TO_LEFT = 1, CONTINUOUS = 2;
    private final ComicStrip strip;
    private final ExecutorService prefetch = Executors.newSingleThreadExecutor();
    private Future<?> pending;
    private int mode;
    private ReaderOptions options;
    private boolean immersive;
    private LinearLayout upper,lower;
    private TextView stats;
    private int exhausted=-1;
    private final Runnable tick=new Runnable(){
        @Override public void run(){
            int speed=options.value("speed");
            if (mode==CONTINUOUS && speed>0 && hasWindowFocus() && !OnboardingCoachMark.visible(host) && !strip.touching() && strip.isShown()
                    && strip.getScrollState()==0 && strip.ready()) {
                if (strip.canScrollVertically(1)) strip.scrollBy(0,speed*2);
                else advance();
            }
            postDelayed(this,speed>0 && mode==CONTINUOUS?40:500);
        }
    };
    private void nextPart(){
        if(!(source instanceof PixivSource))return;
        String next=((PixivSource)source).nextId();
        if(!next.isEmpty() && !host.isFinishing())
            Ink.alert(host).setTitle("已读到本篇结尾").setMessage("查看同系列下一篇？")
                    .setPositiveButton("下一篇",(d,i)->host.startActivity(
                            com.wjnocal.novelreader.MangaDetailActivity.createIntent(host,sourceId,next)))
                    .setNegativeButton("留在本篇",null).show();
    }

    private void advance() {
        if(source instanceof PixivSource && exhausted!=chapterIndex && strip.lastPageReady(pageUrls.size())){
            exhausted=chapterIndex;nextPart();return;
        }
        if (exhausted==chapterIndex || !options.on("cross") || chapterIndex+1>=chapters.size()
                || !strip.lastPageReady(pageUrls.size())) return;
        exhausted=chapterIndex;
        loadChapter(chapterIndex+1,0);
    }
    private void toggleBars() {
        immersive=!immersive;
        ReaderChrome.visibility(upper, !immersive, -16, true);
        ReaderChrome.visibility(lower, !immersive, 18, true);
        androidx.core.view.WindowInsetsControllerCompat control=
                androidx.core.view.WindowCompat.getInsetsController(host.getWindow(),this);
        control.setSystemBarsBehavior(androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if(immersive) control.hide(WindowInsetsCompat.Type.systemBars()); else control.show(WindowInsetsCompat.Type.systemBars());
        ViewCompat.requestApplyInsets(this);
    }
    private void configure() {
        options.apply();
        setBackgroundColor(options.background());
        ReaderChrome.systemIcons(host, options.background());
        strip.crop=options.on("crop");
        strip.gap=Ink.dp(host,options.value("gap")*5);
        counter.setVisibility(options.on("noPage")?GONE:VISIBLE);
        stats.setVisibility(options.on("clock")?VISIBLE:GONE);
        if (options.on("clock")) stats.setContentDescription("时间和电量");
        int orientation=new int[]{-1,0,1}[options.value("orientation")];
        if(host.getRequestedOrientation()!=orientation) host.setRequestedOrientation(orientation);
        if (options.value("speed")>0 && mode!=CONTINUOUS)
            android.widget.Toast.makeText(host,"自动滚动在纵向连续模式生效",android.widget.Toast.LENGTH_SHORT).show();
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int key=event.getKeyCode();
        if (options != null && options.on("volume") && (key==24||key==25)) {
            if (event.getAction()==0 && event.getRepeatCount()==0) move(key==25?1:-1);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private MangaReaderActivity host;
    private String sourceId;
    private String workId;
    private ComicSource source;
    private BookEntity book;
    private List<MangaRemoteChapter> chapters;
    private AppDatabase database;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ImageView image;
    private final TextView message;
    private TextView caption;
    private TextView counter;
    private TextView previous;
    private TextView next;
    private SeekBar seek;
    private final Matrix matrix = new Matrix();
    private Future<?> task;
    private List<String> pageUrls = new ArrayList<>();
    private int chapterIndex;
    private int pageIndex;
    private int ticket;
    private Bitmap bitmap;
    private android.animation.ValueAnimator zoom;
    private float scale;
    private float fit;
    private final boolean tablet;
    private float x;
    private float y;

    public MangaRemoteReaderView(android.content.Context context) {
        super(context);
        tablet = TabletLayout.enabled(context);
        image = new ImageView(context);
        image.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if (r-l!=or-ol || b-t!=ob-ot) resetPosition();
        });
        image.setScaleType(ImageView.ScaleType.MATRIX);
        addView(image, new LayoutParams(-1, -1));
        strip = new ComicStrip(context, page -> {
            if (mode != CONTINUOUS || page >= pageUrls.size()) return;
            pageIndex = page;
            updateLabel(page);
            saveProgress(chapterIndex, page);
        });
        strip.setVisibility(GONE);
        addView(strip, new LayoutParams(-1,-1));
        message = Ink.text(context, "正在读取章节…", 16, Color.WHITE, false);
        message.setBackgroundColor(0xbf181822);
        message.setGravity(Gravity.CENTER);
        message.setPadding(Ink.dp(context, 24), Ink.dp(context, 100), Ink.dp(context, 24), Ink.dp(context, 100));
        message.setVisibility(GONE);
        addView(message, new LayoutParams(-1, -1));

    }

    MangaRemoteReaderView(MangaReaderActivity host, BookEntity book, List<MangaRemoteChapter> chapters, int startChapter, String sourceId, ComicSource source, String workId) {
        this(host);
        this.host = host;
        this.workId = workId;
        options = new ReaderOptions(host, book.id, sourceId);
        this.source = source;
        this.sourceId = sourceId;
        this.book = book;
        this.chapters = chapters;
        this.database = AppDatabase.getInstance(host);
        mode = host.getSharedPreferences("comic_sources", 0).getInt("mode."+book.id, 0);
        setPageActions(this::toggleBars, this::move);
        strip.setPageActions(this::toggleBars, this::advance);
        LinearLayout top = upper = bar();
        top.setBackgroundColor(Ink.PANEL);
        top.setClickable(true);
        TextView back = button(10, "返回");
        back.setOnClickListener(v -> host.finish());
        top.addView(back, Ink.size(host, 48, 58));
        LinearLayout titles = Ink.column(host);
        TextView title = label(book.title, 16, Color.WHITE);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        titles.addView(title);
        caption = label("", 12, 0xFFC8C6C8);
        caption.setSingleLine();
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(caption);
        Ink.pad(titles, 0, 4, 8, 4);
        top.addView(titles, Ink.flex());
        TextView settings = tool(13, "设置");
        if(source instanceof KomgaSource) {
            settings.setContentDescription("设置与同步");
            settings.setOnLongClickListener(v->{sync();return true;});
        }
        settings.setOnClickListener(v->{
            Runnable showSettings=()->options.show(()->{
            configure();
            loadChapter(chapterIndex,pageIndex);
            });
            if (source instanceof KomgaSource)
                Ink.alert(host).setItems(new String[]{"阅读设置","同步本册进度"},(d,i)->{
                    if(i==0)showSettings.run();else sync();
                }).show();
            else if(source instanceof PixivSource)
                Ink.alert(host).setItems(new String[]{"阅读设置与画质","保存当前页"},(d,i)->{
                    if(i==0){showSettings.run();return;}
                    if(pageUrls.isEmpty())return;
                    String id=chapters.get(chapterIndex).remoteId;
                    int page=pageIndex;
                    String url=pageUrls.get(page);
                    prefetch.execute(()->{
                        try{
                            File file=ComicImages.page(host,source,sourceId,id,page,url);
                            host.runOnUiThread(()->{if(isAttachedToWindow())host.exportPage(file,id,page);});
                        }catch(Exception failed){host.runOnUiThread(()->android.widget.Toast.makeText(host,"无法加载当前页",android.widget.Toast.LENGTH_SHORT).show());}
                    });
                }).show();
            else if (source instanceof RuleComicSource)
                Ink.alert(host).setItems(new String[]{"阅读设置","来源与署名"},(d,i)->{
                    if (i==0) showSettings.run();
                    else new Ink.Prompt(host).setTitle("来源与署名")
                            .setMessage(((RuleComicSource)source).attribution())
                            .setPositiveButton("知道了",null).show();
                }).show();
            else showSettings.run();
        });
        TextView modes = tool(19, "模式");
        modes.setOnClickListener(v -> Ink.alert(host).setTitle("阅读模式")
                .setSingleChoiceItems(new String[]{"从左向右","从右向左","纵向连续滚动","双页阅读"}, mode, (dialog,which)->{
                    dialog.dismiss();
                    if (mode == which) return;
                    mode = which;
                    host.getSharedPreferences("comic_sources", 0).edit().putInt("mode."+book.id, mode).apply();
                    loadChapter(chapterIndex, pageIndex);
                }).show());
        TextView directory = tool(22, "目录");
        directory.setOnClickListener(v -> showDirectory());
        top.addView(settings, Ink.size(host, 48, -2));
        top.addView(modes, Ink.size(host, 48, -2));
        top.addView(directory, Ink.size(host, 48, -2));
        addView(top, new LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = lower = bar();
        bottom.setBackground(ReaderChrome.tray(host));
        bottom.setClickable(true);
        Ink.pad(bottom, 4, 4, 4, 4);
        stats=label("",10,Color.WHITE);
        stats.setGravity(Gravity.CENTER);
        Ink.pad(stats, 8, 0, 0, 0);
        bottom.addView(stats, Ink.size(host, -2, -2));
        previous = button(10, "上一页");
        previous.setOnClickListener(v -> move(-1));
        next = button(20, "下一页");
        next.setOnClickListener(v -> move(1));
        bottom.addView(previous, Ink.size(host, 48, 48));
        seek = new SeekBar(host);
        seek.setContentDescription("阅读进度");
        seek.setProgressTintList(ColorStateList.valueOf(Ink.LIGHT_ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(Ink.LIGHT_ACCENT));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x45ffffff));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { }
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) { if (fromUser) updateLabel(value); }
            public void onStopTrackingTouch(SeekBar bar) { showPage(bar.getProgress()); }
        });
        bottom.addView(seek, new LinearLayout.LayoutParams(0, Ink.dp(host, 48), 1f));
        counter = label("", 13, Color.WHITE);
        counter.setGravity(Gravity.CENTER);
        counter.setOnClickListener(v -> showDirectory());
        counter.setMinHeight(Ink.dp(host, 48));
        counter.setMinWidth(Ink.dp(host, 48));
        counter.setMaxWidth(Ink.dp(host, 84));
        counter.setTextColor(Ink.LIGHT_ACCENT);
        Ink.ripple(counter);
        bottom.addView(counter, Ink.size(host, -2, -2));
        bottom.addView(next, Ink.size(host, 48, 48));
        LayoutParams bottomParams = new LayoutParams(-1, -2, Gravity.BOTTOM);
        bottomParams.setMargins(Ink.dp(host, 14), 0, Ink.dp(host, 14), Ink.dp(host, 12));
        addView(bottom, bottomParams);

        ViewCompat.setOnApplyWindowInsetsListener(this, (v, insets) -> {
            Insets safe = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            top.setPadding(safe.left + Ink.dp(host, 8), safe.top, safe.right + Ink.dp(host, 8), 0);
            ReaderChrome.layoutTray(this, bottom, safe, 14, tablet);
            viewInsets = safe;
            updateContentInsets();
            return insets;
        });

        OnLayoutChangeListener relayout = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) updateContentInsets();
        };
        top.addOnLayoutChangeListener(relayout);
        bottom.addOnLayoutChangeListener(relayout);
        configure();
        chapterIndex = Math.max(0, Math.min(startChapter, chapters.size() - 1));
        pageIndex = chapterIndex == book.currentChapterIndex ? Math.max(0, book.currentPageIndex) : 0;
        loadChapter(chapterIndex, pageIndex);
        post(()->{
            if(!isAttachedToWindow())return;
            ComicTutorial.ReaderKind kind=ComicTutorial.ReaderKind.STANDARD;
            if(ComicSources.PIX.equals(sourceId))
                kind=book.id<0?ComicTutorial.ReaderKind.PIXIV_PREVIEW:ComicTutorial.ReaderKind.PIXIV;
            ComicTutorial.reader(host,this,seek,modes,settings,directory,kind);
        });
    }

    @Override protected void scalePage(ScaleGestureDetector detector) {
        if (zoom != null) zoom.cancel();
        if (bitmap == null || scale <= 0) return;
        float nextScale = Math.max(fit, Math.min(fit * 5f, scale * detector.getScaleFactor()));
        float px = detector.getFocusX() - image.getLeft();
        float py = detector.getFocusY() - image.getTop();
        x = px - (px - x) * nextScale / scale;
        y = py - (py - y) * nextScale / scale;
        scale = nextScale;
        position();
    }

    @Override protected void zoomAt(float cx, float cy) {
        if (bitmap == null || fit <= 0 || scale <= 0) return;
        if (zoom != null) zoom.cancel();
        float start = scale, to = scale > fit ? fit : fit * 2, oldX = x, oldY = y;
        float px = cx - image.getLeft(), py = cy - image.getTop();
        zoom = android.animation.ValueAnimator.ofFloat(start, to);
        zoom.setDuration(190);
        zoom.addUpdateListener(anim -> {
            scale = (float) anim.getAnimatedValue();
            x = px - (px - oldX) * scale / start;
            y = py - (py - oldY) * scale / start;
            position();
        });
        zoom.start();
    }

    @Override protected void panPage(float dx, float dy) {
        if (bitmap == null) return;
        x -= dx;
        y -= dy;
        position();
    }

    @Override protected void flingPage(MotionEvent start, MotionEvent end, float vx, float vy) {
        if (scale <= fit && Math.abs(vx) > 280f && Math.abs(vx) > Math.abs(vy))
            tapEdge(vx < 0 ? 1 : -1);
    }

    @Override protected void tapEdge(int direction) {
        move(mode == RIGHT_TO_LEFT ? -direction : direction);
    }

    private LinearLayout bar() {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView label(String text, int size, int color) {
        return Ink.text(host, text, size, color, false);
    }

    private Insets viewInsets = Insets.NONE;

    // Font scaling can make both bars taller than their nominal size.
    private void updateContentInsets() {
        int left = immersive ? 0 : viewInsets.left;
        int right = immersive ? 0 : viewInsets.right;
        int top = immersive ? 0 : Math.max(upper.getHeight(), viewInsets.top + Ink.dp(host, 58));
        int bottom = immersive ? 0 : viewInsets.bottom + Math.max(lower.getHeight(), Ink.dp(host, 56)) + Ink.dp(host, 20);
        LayoutParams content = (LayoutParams) strip.getLayoutParams();
        if (content.leftMargin == left && content.topMargin == top && content.rightMargin == right
                && content.bottomMargin == bottom) return;
        content.setMargins(left, top, right, bottom);
        strip.setLayoutParams(content);
        image.setLayoutParams(new LayoutParams(content));
    }

    private TextView button(int icon, String name) {
        TextView button = label("", 14, Color.WHITE);
        button.setContentDescription(name);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setCompoundDrawables(Ink.icon(host, icon, Color.WHITE, 22), null, null, null);
        Ink.pad(button, 13, 0, 13, 0);
        Ink.ripple(button);
        return button;
    }

    private TextView tool(int icon, String name) {
        TextView tool = label(name, 12, Color.WHITE);
        tool.setContentDescription(name);
        tool.setMinHeight(Ink.dp(host, 58));
        tool.setGravity(Gravity.CENTER);
        tool.setCompoundDrawables(null, Ink.icon(host, icon, Ink.LIGHT_ACCENT, 20), null, null);
        tool.setCompoundDrawablePadding(Ink.dp(host, 3));
        Ink.pad(tool, 0, 5, 0, 5);
        Ink.ripple(tool);
        return tool;
    }

    private void loadChapter(int targetChapter, int targetPage) {
        if (targetChapter < 0 || targetChapter >= chapters.size()) return;
        if (chapters.get(targetChapter).unavailable) {
            int step=targetChapter<chapterIndex?-1:1, candidate=targetChapter;
            while (candidate>=0 && candidate<chapters.size() && chapters.get(candidate).unavailable) candidate+=step;
            boolean found=candidate>=0 && candidate<chapters.size();
            android.widget.Toast.makeText(host,found?"已跳过不可用章节":"没有更多可读章节",android.widget.Toast.LENGTH_SHORT).show();
            if (found) loadChapter(candidate,0);
            return;
        }
        if (task != null) task.cancel(true);
        if (pending!=null) pending.cancel(true);
        strip.clear();
        strip.setVisibility(GONE);
        image.setVisibility(mode==CONTINUOUS?GONE:VISIBLE);
        exhausted=-1;
        chapterIndex = targetChapter;
        pageIndex = Math.max(0, targetPage);
        pageUrls = new ArrayList<>();
        int quality=options.value("pixivQuality");
        int currentTicket = ++ticket;
        updateLabel(0);
        message.setOnClickListener(null);
        message.setClickable(false);
        message.setText("正在读取章节…");
        message.setVisibility(VISIBLE);
        image.setImageDrawable(null);
        task = worker.submit(() -> {
            try {
                MangaRemoteChapter chapter = chapters.get(targetChapter);
                if (chapter.unavailable) throw new java.io.IOException("这一章暂不可用");
                List<String> local=ComicOffline.saved(host,sourceId,chapter.remoteId);
                List<String> urls = local!=null?local:source instanceof PixivSource?
                        ((PixivSource)source).pages(chapter.remoteId,quality):source instanceof MangaDexSource && options.on("economy")?
                        MangaDexSource.saver(chapter.remoteId):source.pages(chapter.remoteId);
                if (urls.isEmpty()) throw new java.io.IOException("章节无图片");
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    if(source instanceof PixivSource && !options.prefs.contains("mode."+book.id)){
                        mode=!options.on("noAutoStrip") && ((PixivSource)source).tall()?CONTINUOUS:0;
                        image.setVisibility(mode==CONTINUOUS?GONE:VISIBLE);
                    }
                    pageUrls = urls;
                    seek.setMax(Math.max(0, urls.size() - 1));
                    pageIndex = Math.min(pageIndex, urls.size()-1);
                    if (mode==CONTINUOUS) {
                        message.setVisibility(GONE);
                        updateLabel(pageIndex);
                        strip.setVisibility(VISIBLE);
                        strip.display(source,sourceId,chapter.remoteId,urls,pageIndex);
                    } else showPage(pageIndex);
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    message.setText(error instanceof com.wjnocal.novelreader.LocalNetworkAccess.PermissionRequired
                            ? error.getMessage() : "章节加载失败 · 点击重试");
                    message.setOnClickListener(v -> loadChapter(targetChapter,targetPage));
                });
            }
        });
    }

    private void showPage(int requestedPage) {
        if(zoom!=null)zoom.cancel();
        int targetPage=ComicPages.start(requestedPage,mode);
        if (targetPage < 0 || targetPage >= pageUrls.size()) return;
        if (task != null) task.cancel(true);
        if (mode == CONTINUOUS) {
            strip.go(targetPage);
            return;
        }
        if (pending!=null) pending.cancel(true);
        pageIndex = targetPage;
        updateLabel(targetPage);
        message.setOnClickListener(null);
        message.setClickable(false);
        image.setImageDrawable(null);
        message.setText("正在加载图片…");
        message.setVisibility(VISIBLE);
        String chapterId = chapters.get(chapterIndex).remoteId;
        int currentTicket = ++ticket;
        List<String> urls=pageUrls;
        boolean spread=mode==3 && targetPage+1<urls.size();
        boolean crop=options.on("crop");
        String url = urls.get(targetPage);
        task = worker.submit(() -> {
            try {
                File file = ComicImages.page(host, source, sourceId, chapterId, targetPage, url);
                Bitmap first=ComicPages.decode(file,spread?2000000:5000000,crop);
                Bitmap decoded;
                if (spread) {
                    File other=ComicImages.page(host,source,sourceId,chapterId,targetPage+1,urls.get(targetPage+1));
                    Bitmap second=ComicPages.decode(other,2000000,crop);
                    decoded=ComicPages.combine(first,second,Ink.dp(host,options.value("gap")*5),options.background());
                } else decoded=first;
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) { decoded.recycle(); return; }
                    if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                    bitmap = decoded;
                    image.setImageBitmap(decoded);
                    message.setVisibility(GONE);
                    resetPosition();
                    saveProgress(chapterIndex, targetPage);
                    if (targetPage+1 < urls.size()) {
                        pending=prefetch.submit(()->{
                            try {
                                int start=targetPage+(spread?2:1);
                                android.net.ConnectivityManager cm=(android.net.ConnectivityManager)host.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
                                int count=cm!=null && !cm.isActiveNetworkMetered()?3:1;
                                for(int n=start;n<Math.min(start+count,urls.size());n++) {
                                    if (Thread.currentThread().isInterrupted()) return;
                                    ComicImages.page(host,source,sourceId,chapterId,n,urls.get(n));
                                }
                                if (targetPage%8==0) ComicImages.manage(host,false);
                            } catch (Exception ignored) { /* Visible page loads offer retry. */ }
                        });
                    }
                });
            } catch (Exception error) {
                host.runOnUiThread(() -> {
                    if (currentTicket != ticket) return;
                    if (url.startsWith("offline:")) {
                        message.setText("离线页损坏，请在离线管理中校验并补缺页");
                    } else {
                        ComicHealth.failure(host,sourceId,error);
                        message.setText(error instanceof com.wjnocal.novelreader.LocalNetworkAccess.PermissionRequired
                                ? error.getMessage() : "图片加载失败 · 点击重试");
                    }
                    message.setVisibility(VISIBLE);
                    message.setOnClickListener(v -> loadChapter(chapterIndex,targetPage));
                });
            }
        });
    }

    private void move(int delta) {
        if (pageUrls.isEmpty()) return;
        int nextPage = ComicPages.step(pageIndex,delta,mode);
        if (nextPage >= 0 && nextPage < pageUrls.size()) {
            showPage(nextPage);
            return;
        }
        if(delta>0 && source instanceof PixivSource && !((PixivSource)source).nextId().isEmpty()){
            nextPart();
            return;
        }
        int nextChapter = chapterIndex + (delta > 0 ? 1 : -1);
        if (nextChapter >= 0 && nextChapter < chapters.size()) loadChapter(nextChapter, delta > 0 ? 0 : Integer.MAX_VALUE);
    }

    private void updateLabel(int page) {
        MangaRemoteChapter chapter = chapters.get(chapterIndex);
        String prefix = chapter.displayLabel();
        if (!options.on("noPage") && !ComicSources.PIX.equals(sourceId) && chapters.size() > 1) {
            prefix = host.getString(R.string.comic_chapter_prefix, chapterIndex + 1, chapters.size(), prefix);
        }
        if (!pageUrls.isEmpty() && pageUrls.get(0).startsWith("offline:")) prefix="离线 · "+prefix;
        String by=chapter.groupName.isEmpty()?ComicSources.name(sourceId):chapter.groupName;
        if (ComicSources.PEPPER.equals(sourceId)) by="David Revoy · CC BY 4.0";
        caption.setText(host.getString(R.string.comic_chapter_caption,prefix,by));
        if (stats.getVisibility()==VISIBLE) {
            android.os.BatteryManager manager=(android.os.BatteryManager)host.getSystemService(android.content.Context.BATTERY_SERVICE);
            String battery = manager == null ? "" : host.getString(R.string.reader_percentage,
                    manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY));
            stats.setText(host.getString(R.string.comic_clock_battery,
                    android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis()), battery));
        }
        counter.setText(host.getString(R.string.page_count_progress, page + 1, Math.max(1, pageUrls.size())));
        seek.setProgress(Math.max(0, Math.min(page, seek.getMax())));
        previous.setAlpha(chapterIndex > 0 || page > 0 ? 1f : .35f);
        next.setAlpha(source instanceof PixivSource && !((PixivSource)source).nextId().isEmpty() || chapterIndex < chapters.size() - 1 || page < pageUrls.size() - 1 ? 1f : .35f);
    }

    private void saveProgress(int chapter, int page) {
        if (page>=0 && page<pageUrls.size() && !pageUrls.get(page).startsWith("offline:")
                && !ArchiveSource.ID.equals(sourceId) && !ChapterCatalog.hasVerifiedImage(sourceId,workId)) {
            ChapterCatalog.verifiedImage(sourceId,workId);
            ComicHealth.success(host,sourceId);
        }
        // Serialize displayed pages independently of cancellable image downloads.
        long now = System.currentTimeMillis();
        String id=chapters.get(chapter).remoteId;
        if(ComicSources.PIX.equals(sourceId)){
            host.getSharedPreferences("pixiv_library",0).edit().putInt("page."+id,page).apply();
            if(book.id<0)return;
        }
        ChapterCatalog.prefs(host).edit().putLong("readAt."+book.id,now)
                .putInt("chapterPages."+book.id+"."+id,pageUrls.size()).putInt("read."+book.id+"."+id,page).apply();
        database.getTransactionExecutor().execute(() ->
                database.runInTransaction(()->{
                    Integer position=database.mangaRemoteChapterDao().position(book.id,id);
                    if (position!=null) {
                        database.bookDao().updateReadingProgress(book.id,position,0,page,0,now);
                        if (!ComicSources.localOnly(sourceId) && com.wjnocal.novelreader.sync.CloudSync.enabled(host))
                            com.wjnocal.novelreader.sync.SyncRepository.requestAutomatic(host);
                    }
                }));
    }

    private void sync() {
        if (!(source instanceof KomgaSource) || pageUrls.isEmpty()) return;
        String id=chapters.get(chapterIndex).remoteId;
        int page=pageIndex,current=ticket;
        Ink.alert(host).setTitle("Komga · 当前分册进度")
                .setItems(new String[]{"读取服务器进度","将本机第 "+(page+1)+" 页同步到服务器"},(d,i)->prefetch.execute(()->{
                    try {
                        KomgaSource server=(KomgaSource)source;
                        if(i==1) server.sendProgress(id,page);
                        int remote=i==0?server.serverPage(id):-1;
                        host.runOnUiThread(()->{
                            if(current!=ticket || host.isDestroyed())return;
                            if(remote>=0 && remote<pageUrls.size()) showPage(remote);
                            else android.widget.Toast.makeText(host,i==1?"已同步":"暂无可用进度",android.widget.Toast.LENGTH_SHORT).show();
                        });
                    }catch(Exception failure){
                        host.runOnUiThread(()->android.widget.Toast.makeText(host,"同步失败，本机进度保留",android.widget.Toast.LENGTH_SHORT).show());
                    }
                })).show();
    }

    private void showDirectory() {
        if(ComicSources.PIX.equals(sourceId)){
            if(pageUrls.isEmpty())return;
            List<String> thumbs=((PixivSource)source).previews();
            PixivPages.show(host,thumbs.size()==pageUrls.size()?thumbs:pageUrls,
                    chapters.get(chapterIndex).remoteId,pageIndex,this::showPage);
            return;
        }
        String[] labels = new String[chapters.size()];
        for (int i = 0; i < chapters.size(); i++) {
            MangaRemoteChapter chapter = chapters.get(i);
            labels[i] = chapter.displayLabel()
                    + (chapter.groupName.isEmpty() ? "" : "  ·  " + chapter.groupName);
        }
        Ink.alert(host).setTitle("漫画目录").setSingleChoiceItems(labels, chapterIndex, (dialog, which) -> {
            dialog.dismiss();
            loadChapter(which, 0);
        }).setNegativeButton("关闭", null).show();
    }

    private void resetPosition() {
        if (bitmap == null || image.getWidth() == 0 || image.getHeight() == 0) return;
        if (zoom != null && zoom.isRunning()) zoom.cancel();
        float width = (float) image.getWidth() / bitmap.getWidth();
        float height = (float) image.getHeight() / bitmap.getHeight();
        fit = ComicPageFit.smart(tablet, bitmap.getWidth(), bitmap.getHeight(),
                image.getWidth(), image.getHeight());
        switch(options.value("fit")) {
            case 1: fit=width; break;
            case 2: fit=height; break;
            case 3: fit=1; break;
        }
        scale = fit;
        x = y = 0;
        position();
    }

    private void position() {
        if (bitmap == null) return;
        float dx = image.getWidth() - bitmap.getWidth() * scale;
        float dy = image.getHeight() - bitmap.getHeight() * scale;
        x = dx >= 0 ? dx / 2 : Math.max(dx, Math.min(0, x));
        y = dy >= 0 ? dy / 2 : Math.max(dy, Math.min(0, y));
        matrix.setScale(scale, scale);
        matrix.postTranslate(x, y);
        image.setImageMatrix(matrix);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (tablet && lower != null) ReaderChrome.layoutTray(this, lower, viewInsets, 14, true);
        resetPosition();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (host == null) return;
        requestFocus();
        post(tick);
        ViewCompat.requestApplyInsets(this);
    }

    @Override protected void onDetachedFromWindow() {
        if (task != null) task.cancel(true);
        ticket++;
        if(zoom!=null)zoom.cancel();
        removeCallbacks(tick);
        strip.release();
        prefetch.shutdownNow();
        worker.shutdownNow();
        if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        super.onDetachedFromWindow();
    }
}
