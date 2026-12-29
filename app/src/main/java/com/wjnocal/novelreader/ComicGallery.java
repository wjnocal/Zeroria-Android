package com.wjnocal.novelreader;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicImages;
import com.wjnocal.novelreader.online.ComicOffline;
import com.wjnocal.novelreader.online.ComicSource.Manga;
import com.wjnocal.novelreader.online.ComicSources;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Cover grid for discovery, with a compact text list for targeted searches. */
final class ComicGallery extends RecyclerView.Adapter<ComicGallery.Holder> {
    private static final int FEATURE = 0, TILE = 1, RESULT = 2, MORE = 3;
    private final MangaSearchActivity host;
    private final ComicSources sources;
    private final List<Manga> items = new ArrayList<>();
    private final ExecutorService images = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap image) { return image.getByteCount(); }
    };
    private boolean more;
    private final android.os.Handler carousel=new android.os.Handler(android.os.Looper.getMainLooper());
    private final RecyclerView view;
    private final Runnable rotate=new Runnable() {
        @Override public void run() {
            if ("推荐".equals(feed) && items.size()>1 && view.isShown() && host.hasWindowFocus()
                    && Ink.motionEnabled(host) && view.getScrollState()==RecyclerView.SCROLL_STATE_IDLE
                    && !view.canScrollVertically(-1) && !view.isComputingLayout()) {
                int i=1+(rotation++%(Math.min(5,items.size())-1));
                java.util.Collections.swap(items,0,i);
                notifyItemChanged(0);
                notifyItemChanged(i);
            }
            carousel.postDelayed(this,8000);
        }
    };
    private int rotation;
    private final List<com.wjnocal.novelreader.data.BookEntity> recent=new ArrayList<>();
    private String feed = "";

    ComicGallery(MangaSearchActivity host, ComicSources sources, RecyclerView view) {
        this.host = host;
        this.view=view;
        carousel.postDelayed(rotate,8000);
        refreshRecent();
        this.sources = sources;
        int tileWidth = Ink.dp(host, host.getResources().getConfiguration().fontScale > 1.25f ? 145 : 114);
        GridLayoutManager grid = new GridLayoutManager(host, 2);
        if (!(view instanceof TabletComicGrid)) view.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r <= l || r - l == oldR - oldL) return;
            grid.setSpanCount(Math.max(2, (r - l - Ink.dp(host, 12)) / tileWidth));
        });
        grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) {
                return getItemViewType(position) == TILE ? 1 : grid.getSpanCount();
            }
        });
        view.setLayoutManager(grid);
        view.setAdapter(this);
        view.setItemAnimator(null);
        view.setClipToPadding(false);
        Ink.pad(view, 11, 2, 11, 12);
    }

    void refreshRecent() {
        images.submit(()->{
            List<com.wjnocal.novelreader.data.BookEntity> snapshot=new ArrayList<>();
            for (com.wjnocal.novelreader.data.BookEntity b:com.wjnocal.novelreader.data.AppDatabase.getInstance(host).bookDao().getAll())
                if (b.isRemoteManga() && snapshot.size()<8 && (b.currentChapterIndex>0 || b.currentPageIndex>0
                        || com.wjnocal.novelreader.online.ChapterCatalog.prefs(host).contains("readAt."+b.id))) snapshot.add(b);
            view.post(()->{
                recent.clear(); recent.addAll(snapshot);
                if (!items.isEmpty() && !feed.isEmpty()) notifyItemChanged(0);
            });
        });
    }

    void refreshProofs() {
        if (!feed.isEmpty()) return;
        // The reader and the detail page can both validate a page while this screen
        // is stopped. Only rebind visible cells; new ones read the same evidence.
        GridLayoutManager grid=(GridLayoutManager)view.getLayoutManager();
        if (grid==null) return;
        int start=grid.findFirstVisibleItemPosition();
        int end=Math.min(items.size()-1,grid.findLastVisibleItemPosition());
        if (start>=0 && end>=start) notifyItemRangeChanged(start,end-start+1);
    }

    void reset(String mode) {
        if (view instanceof TabletComicGrid) view.stopScroll();
        int removed = getItemCount(); // Include the optional load-more row.
        feed = mode;
        items.clear();
        more = false;
        if (removed > 0) notifyItemRangeRemoved(0, removed);
    }

    void hideMore() {
        if (!more) return;
        more = false;
        notifyItemRemoved(items.size());
    }

    void append(List<Manga> batch, boolean hasMore) {
        int start = items.size();
        List<String> order=sources.sources(true);
        for (Manga item:batch) {
            Manga match=null;
            for (Manga old:items) {
                if (old.source.equals(item.source)) {
                    if (old.id.equals(item.id)) {match=old;break;}
                    continue;
                }
                if (!feed.isEmpty()) continue;
                if (old.editions.stream().anyMatch(e->e.source.equals(item.source))) {
                    if(old.editions.stream().anyMatch(e->e.source.equals(item.source)&&e.id.equals(item.id))) {match=old;break;}
                    continue;
                }
                if (sameWork(old,item)) {match=old;break;}
            }
            if (match==null) items.add(item);
            else if (!match.source.equals(item.source) && match.editions.stream().noneMatch(
                    e->e.source.equals(item.source)&&e.id.equals(item.id))) {
                int index=items.indexOf(match);
                items.set(index,ComicSources.combine(order,match,item));
                if(index<start) notifyItemChanged(index);
            }
        }
        more = hasMore;
        int inserted=items.size()-start+(more?1:0);
        if (inserted>0) notifyItemRangeInserted(start,inserted);
        if (start == 0 && inserted > 0 && view instanceof TabletComicGrid) {
            // An empty adapter cannot anchor position 0. Wait for the first actual
            // row so a keyboard resize cannot inherit the previous query's offset.
            ((GridLayoutManager) view.getLayoutManager()).scrollToPositionWithOffset(0, 0);
        }
    }

    private boolean sameWork(Manga left,Manga right) {
        if (left.source.equals(ComicSources.BGM) || right.source.equals(ComicSources.BGM)) {
            Manga info=left.source.equals(ComicSources.BGM)?left:right;
            Manga work=info==left?right:left;
            return com.wjnocal.novelreader.online.ComicMetadata.match(work,java.util.Collections.singletonList(info))!=null;
        }
        return !left.title.isEmpty() && left.title.equalsIgnoreCase(right.title)
                && !left.author.isEmpty() && !"未知作者".equals(left.author) && left.author.equalsIgnoreCase(right.author);
    }

    void close() {
        carousel.removeCallbacks(rotate);
        images.shutdownNow();
        cache.evictAll();
    }

    @Override public int getItemCount() { return items.size() + (more ? 1 : 0); }
    @Override public int getItemViewType(int position) {
        if (position == items.size()) return MORE;
        if (feed.isEmpty()) return RESULT;
        return position == 0 ? FEATURE : TILE;
    }

    private int dp(int value) { return Ink.dp(host, value); }

    private TextView label(int size, int color, boolean bold, int lines) {
        TextView text = Ink.text(host, "", size, color, bold);
        text.setMaxLines(lines);
        text.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    final class Holder extends RecyclerView.ViewHolder {
        TextView title, meta, note, badge, placeholder, availability;
        LinearLayout resume;
        ImageView cover, backdrop;
        Future<?> request;
        Manga bound;

        Holder(LinearLayout root, int type) {
            super(root);
            root.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            if (type == MORE) {
                Ink.pad(root,5,6,5,8);
                root.addView(Ink.action(host, "加载更多", false, v -> host.loadMore()));
                return;
            }
            Ink.pad(root,5,4,5,type==FEATURE?14:type==RESULT?6:10);
            FrameLayout jacket = new FrameLayout(host) {
                @Override protected void onMeasure(int width, int height) {
                    if (type == TILE) height = MeasureSpec.makeMeasureSpec(
                            Math.round(MeasureSpec.getSize(width) * 1.39f), MeasureSpec.EXACTLY);
                    super.onMeasure(width,height);
                }
            };
            jacket.setBackground(Ink.shape(host,Ink.SOFT,12));
            jacket.setClipToOutline(true);
            placeholder = label(19, Ink.ACCENT, true, 2);
            placeholder.setGravity(Gravity.CENTER);
            Ink.pad(placeholder, 6, 4, 6, 4);
            jacket.addView(placeholder, new FrameLayout.LayoutParams(-1,-1));
            cover = new ImageView(host);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            jacket.addView(cover,new FrameLayout.LayoutParams(-1,-1));
            if (type == FEATURE) feature(root,jacket);
            else if (type == TILE) tile(root,jacket);
            else result(root,jacket);
            root.setOnClickListener(v -> { if (bound != null) host.open(bound); });
            Ink.ripple(root);
        }

        private void feature(LinearLayout root, FrameLayout jacket) {
            FrameLayout banner = new FrameLayout(host);
            banner.setBackground(Ink.shape(host, Ink.PANEL, 20));
            banner.setClipToOutline(true);
            root.addView(banner, Ink.size(host,-1,-2));
            backdrop = new ImageView(host);
            backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
            backdrop.setAlpha(.55f);
            banner.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
            LinearLayout row = Ink.row(host);
            row.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Ink.PANEL,ColorUtils.setAlphaComponent(Ink.PANEL,220),
                            ColorUtils.setAlphaComponent(Ink.PANEL,70)}));
            Ink.pad(row,17,16,20,16);
            LinearLayout copy = Ink.column(host);
            Ink.pad(copy,0,0,14,0);
            badge = label(12,Ink.LIGHT_ACCENT,true,1);
            title = label(21,Color.WHITE,true,2);
            meta = label(13,0xffe5e4ed,false,1);
            Ink.pad(title,0,9,0,3);
            copy.addView(badge);
            copy.addView(title);
            copy.addView(meta);
            TextView details = label(13,Color.WHITE,true,1);
            details.setText("查看详情");
            details.setCompoundDrawables(null,null,Ink.icon(host,20,Color.WHITE,15),null);
            details.setCompoundDrawablePadding(dp(5));
            details.setBackground(Ink.shape(host,0x2cffffff,12));
            Ink.pad(details,10,6,7,6);
            LinearLayout.LayoutParams action=Ink.size(host,-2,-2);
            action.topMargin=dp(13);
            copy.addView(details,action);
            row.addView(copy,Ink.flex());
            jacket.setElevation(dp(6));
            jacket.setRotation(4);
            row.addView(jacket,Ink.size(host,90,126));
            banner.addView(row,new FrameLayout.LayoutParams(-1,-2));
            resume=Ink.column(host); root.addView(resume);
        }

        void resumeRow() {
            resume.removeAllViews();
            if (!"推荐".equals(feed) || recent.isEmpty()) return;
            TextView heading=label(16,Ink.TEXT,true,1);
            heading.setText("继续阅读"); Ink.pad(heading,0,16,0,8); resume.addView(heading);
            android.widget.HorizontalScrollView slider=new android.widget.HorizontalScrollView(host);
            slider.setHorizontalScrollBarEnabled(false);
            LinearLayout cards=Ink.row(host);
            for (com.wjnocal.novelreader.data.BookEntity b:recent) {
                LinearLayout card=Ink.column(host);
                card.setBackground(Ink.card(host,14));
                Ink.ripple(card);
                Ink.pad(card,14,12,14,12);
                TextView book=label(14,Ink.TEXT,true,1); book.setText(b.title);
                card.addView(book);
                TextView progress=label(12,Ink.MUTED,false,1);
                progress.setText(host.getString(R.string.page_number, b.currentPageIndex + 1));
                progress.setCompoundDrawables(null,null,Ink.icon(host,21,Ink.ACCENT,14),null);
                Ink.pad(progress,0,4,0,0);
                card.addView(progress);
                card.setOnClickListener(v->host.startActivity(com.wjnocal.novelreader.online.MangaReaderActivity.createIntent(host,b.id,-1)));
                LinearLayout.LayoutParams params=Ink.size(host,142,-2); params.rightMargin=dp(8);
                cards.addView(card,params);
            }
            slider.addView(cards); resume.addView(slider);
        }

        private void tile(LinearLayout root, FrameLayout jacket) {
            root.addView(jacket, Ink.size(host,-1,-2));
            badge = label(11, Color.WHITE,true,1);
            badge.setBackground(Ink.shape(host,Ink.FILL,6));
            Ink.pad(badge,5,2,5,2);
            FrameLayout.LayoutParams flag = new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
            flag.setMargins(dp(5),dp(5),0,0);
            jacket.addView(badge,flag);
            title = label(14, Ink.TEXT,true,2);
            Ink.pad(title,0,7,0,0);
            root.addView(title);
            meta = label(12,Ink.MUTED,false,1);
            Ink.pad(meta,0,2,0,0);
            root.addView(meta);
        }

        private void result(LinearLayout root, FrameLayout jacket) {
            LinearLayout row=Ink.row(host);
            row.setBackground(Ink.card(host,18));
            Ink.pad(row,11,11,12,11);
            row.addView(jacket,Ink.size(host,76,106));
            LinearLayout copy=Ink.column(host);
            Ink.pad(copy,14,0,0,0);
            title=label(17,Ink.TEXT,true,2);
            meta=label(13,Ink.ACCENT,false,2);
            availability=label(12,Ink.ACCENT,true,2);
            Ink.pad(availability,0,0,0,4);
            note=label(13,Ink.MUTED,false,2);
            note.setLineSpacing(dp(2),1);
            Ink.pad(meta,0,5,0,6);
            copy.addView(title);
            copy.addView(meta);
            copy.addView(availability);
            copy.addView(note);
            row.addView(copy,Ink.flex());
            root.addView(row,Ink.size(host,-1,-2));
        }

        void cancel() {
            bound = null;
            if (request != null) request.cancel(true);
        }

        void apply(Bitmap bitmap,boolean fresh) {
            ComicUi.setCover(cover,bitmap,fresh);
            placeholder.setVisibility(bitmap == null ? View.VISIBLE : View.GONE);
            if (backdrop != null) backdrop.setImageBitmap(bitmap);
        }
    }

    static String sourceName(String key) {
        String name=ComicSources.name(key);
        if (ComicSources.custom(key)) return "自定义 · "+name;
        return key!=null && key.startsWith("catalog-") ? "官方 · "+name : name;
    }

    static String availability(android.content.Context context,Manga result,String separator) {
        return availability(context,result,separator,true);
    }

    static String availability(android.content.Context context,Manga result,String separator,boolean aggregate) {
        boolean metadata=false, translated=false, listed=false, catalog=false, verified=false, offline=false;
        int alternatives=aggregate?result.editions.size():0;
        for (int i=-1; i<alternatives; i++) {
            Manga work=i<0 ? result : result.editions.get(i);
            metadata |= work.chineseSummary || work.chineseTitle || "机器翻译".equals(work.note);
            translated |= work.chineseChapters;
            listed |= !work.catalogChecked && work.languages.stream().anyMatch(ChapterCatalog::chinese);
            catalog |= work.catalogChecked;
            verified |= work.verified || ChapterCatalog.hasVerifiedImage(work.source,work.id);
            offline |= ComicOffline.supports(work.source);
        }
        List<String> labels=new ArrayList<>();
        if (metadata) labels.add("中文资料");
        if (translated) labels.add("有中文章节");
        else if (listed) labels.add("标注中文译本");
        if (verified) labels.add("已验证可读");
        else if (catalog) labels.add(context.getString(R.string.comic_catalog_readable));
        else if (alternatives==0) {
            if (ComicSources.BGM.equals(result.source)) labels.add(context.getString(R.string.comic_metadata_only));
            else if (ComicSources.NDL.equals(result.source)) labels.add("馆藏书目");
        }
        if (offline) labels.add(ComicSources.PEPPER.equals(result.source) ? "支持离线" : "授权后可离线");
        return TextUtils.join(separator,labels);
    }

    @Override public Holder onCreateViewHolder(ViewGroup parent,int type) {
        return new Holder(Ink.column(host),type);
    }

    @Override public void onViewRecycled(Holder h) { h.cancel(); }

    @Override public void onBindViewHolder(Holder h,int position) {
        h.cancel();
        int type=getItemViewType(position);
        if (type==MORE) return;
        Manga item=items.get(position);
        h.bound=item;
        String title=item.title;
        if (!item.chineseTitle && !ChapterCatalog.prefs(host).getBoolean("original."+item.id,false)) {
            for (Manga edition:item.editions) if (edition.chineseTitle && !TextUtils.isEmpty(edition.title)) {
                title=edition.title;
                break;
            }
        }
        h.title.setText(com.wjnocal.novelreader.online.ComicMetadata.display(host,title));
        h.placeholder.setText(item.title);
        if (type == FEATURE) {
            h.resumeRow();
            h.badge.setText("推荐".equals(feed) ? R.string.comic_feature_recommended
                    : "排行".equals(feed) ? R.string.comic_feature_top : R.string.comic_feature_latest);
        }
        if (type==TILE) {
            h.badge.setVisibility("排行".equals(feed)?View.VISIBLE:View.GONE);
            h.badge.setText(String.valueOf(position+1));
        }
        if (type == RESULT) {
            List<String> metadata = new ArrayList<>(4);
            metadata.add(item.editions.isEmpty() ? sourceName(item.source)
                    : host.getString(R.string.comic_source_count, item.editions.size() + 1));
            if (ComicSources.DEX.equals(item.source)) {
                if (item.languages.contains("zh")) metadata.add(host.getString(R.string.comic_lang_simplified));
                if (item.languages.contains("zh-hk")) metadata.add(host.getString(R.string.comic_lang_traditional));
            }
            if (!TextUtils.isEmpty(item.author)) metadata.add(item.author);
            String separator=host.getString(R.string.comic_result_separator);
            h.meta.setText(TextUtils.join(separator, metadata));
            String availability=availability(host,item,separator);
            h.availability.setText(availability);
            h.availability.setVisibility(availability.isEmpty()?View.GONE:View.VISIBLE);
            String summary=item.description;
            String annotation=item.note;
            if(!item.chineseSummary && !item.note.equals("机器翻译")) {
                for(Manga edition:item.editions) if(ComicSources.BGM.equals(edition.source)
                        && !TextUtils.isEmpty(edition.description) && edition.description.matches("(?s).*[一-鿿].*")) {
                    summary=edition.description;
                    annotation="Bangumi";
                    break;
                }
            }
            String description = com.wjnocal.novelreader.online.ComicMetadata.display(host, summary);
            h.note.setText(annotation.isEmpty() ? description
                    : host.getString(R.string.comic_result_pair, annotation, description));
            h.note.setVisibility(TextUtils.isEmpty(summary)?View.GONE:View.VISIBLE);
        } else h.meta.setText(item.author);
        String key=item.source+":"+item.coverUrl;
        Bitmap cached=cache.get(key);
        h.apply(cached,false);
        if (cached!=null || TextUtils.isEmpty(item.coverUrl)) return;
        h.request=images.submit(()->{
            try {
                Bitmap image=ComicImages.thumbnail(host,sources,item);
                cache.put(key,image);
                host.runOnUiThread(()->{
                    if (h.bound==item && !host.isDestroyed()) h.apply(image,true);
                });
            } catch (Exception ignored) { /* A title jacket remains usable offline. */ }
        });
    }
}
