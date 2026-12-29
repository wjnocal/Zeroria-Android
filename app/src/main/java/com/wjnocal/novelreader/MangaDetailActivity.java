package com.wjnocal.novelreader;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.data.*;
import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicMetadata;
import com.wjnocal.novelreader.online.ComicOffline;
import com.wjnocal.novelreader.online.ComicHealth;
import com.wjnocal.novelreader.online.ComicRule;
import com.wjnocal.novelreader.online.ComicRuleStore;
import com.wjnocal.novelreader.online.RuleComicSource;
import androidx.recyclerview.widget.*;
import java.util.*;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import com.wjnocal.novelreader.online.DiscoveryFilter;
import com.wjnocal.novelreader.online.ComicImages;
import com.wjnocal.novelreader.online.PixivText;

import androidx.appcompat.app.AppCompatActivity;

import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;
import com.wjnocal.novelreader.online.MangaReaderActivity;
import com.wjnocal.novelreader.online.MangaShelf;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MangaDetailActivity extends AppCompatActivity {
    private static final String EXTRA_ID = "manga_id";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService metadata=Executors.newSingleThreadExecutor();
    private LinearLayout content,bar;
    private void space(LinearLayout row) {
        for (int n=1;n<row.getChildCount();n++)
            ((LinearLayout.LayoutParams)row.getChildAt(n).getLayoutParams()).leftMargin=Ink.dp(this,6);
    }
    private ComicSource.Manga manga,originalPixiv,localizedPixiv;
    private boolean originalText,machine;
    private List<ComicSource.Chapter> chapters;
    private boolean opening, reversed, grid;
    private RecyclerView list;
    private SharedPreferences prefs;
    private String sourceId,id,key,current="",lost="";
    private long bookId;
    private int mode, page, generation;
    private List<ComicSource.Chapter> raw;
    private String group;
    private ComicRule loadedRule;
    private boolean missingChapters;
    private TextView proofState, proofButton;
    private boolean checkingImage;
    private String imageFailure="";
    private boolean pixiv(){return ComicSources.PIX.equals(sourceId);}
    private boolean dex() { return ComicSources.DEX.equals(sourceId); }

    public static Intent createIntent(Context context, String source, String id) {
        return new Intent(context, MangaDetailActivity.class).putExtra("source", source).putExtra(EXTRA_ID, id);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sourceId=getIntent().getStringExtra("source");
        id=getIntent().getStringExtra(EXTRA_ID);
        if (id==null || sourceId==null) { finish(); return; }
        key=ChapterCatalog.key(sourceId,id);
        prefs=ChapterCatalog.prefs(this);
        mode=ChapterCatalog.mode(this,sourceId,id);
        group=prefs.getString("group."+key,"");
        grid=prefs.getBoolean("comicGrid",false);
        reversed=prefs.getBoolean("reverse."+key,false);
        list=new RecyclerView(this);
        list.setItemAnimator(null);
        Ink.pad(list,16,0,16,20);
        list.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            // Reflow the current directory in place. Do not reload metadata or reset the selected edition.
            if (r - l == oldR - oldL || r <= l) return;
            GridLayoutManager layout = (GridLayoutManager) list.getLayoutManager();
            if (layout != null) layout.setSpanCount(directoryColumns());
            if (jacketView != null) sizeCover(jacketView);
        });
        LinearLayout screen=Ink.column(this);
        bar=Ink.row(this);
        Ink.pad(bar,4,4,6,4);
        screen.addView(bar);
        screen.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(Ink.screen(this,TabletLayout.center(screen, TabletLayout.LIST_WIDTH),1));
        Ink.bars(this);
        load(false);
    }

    private void header() {
        content=Ink.column(this);
        bar.removeAllViews();
        bar.addView(ComicUi.button(this,10,"返回",this::finish),Ink.size(this,48,48));
        TextView title=Ink.text(this,"作品详情",21,Ink.TEXT,true);
        bar.addView(title,Ink.flex());
        bar.addView(ComicUi.button(this,9,"刷新",()->load(true)),Ink.size(this,48,48));
        String url=manga==null?null:manga.webUrl;
        if (url==null && pixiv() && id.matches("[1-9][0-9]{0,14}"))
            url=com.wjnocal.novelreader.online.PixivSource.workLink(id);
        if ((url==null || url.isEmpty()) && ComicSources.NDL.equals(sourceId) && id.matches("[1-9][0-9]{1,13}"))
            url="https://dl.ndl.go.jp/pid/"+id;
        if (url!=null && !url.isEmpty()){
            String original=url;
            TextView link=Ink.text(this,"原站",14,Ink.ACCENT,true);
            link.setCompoundDrawables(null,null,Ink.icon(this,15,Ink.ACCENT,16),null);
            link.setCompoundDrawablePadding(Ink.dp(this,3));
            Ink.pad(link,8,0,10,0);
            link.setMinHeight(Ink.dp(this,48));
            link.setOnClickListener(v->openOriginal(original));
            Ink.ripple(link);
            bar.addView(link);
        }
    }

    private void openOriginal(String original) {
        if (!ComicSources.custom(sourceId)) {
            ComicWeb.open(this,original);
            return;
        }
        // A user-provided site must not inherit the app WebView's logged-in sessions.
        okhttp3.HttpUrl url=okhttp3.HttpUrl.parse(original);
        ComicRule current=ComicRuleStore.get(this).current(sourceId);
        if (url==null || !url.isHttps() || url.port()!=443 || !url.username().isEmpty()
                || !url.password().isEmpty() || current==null || !current.hosts.contains(url.host())) {
            Toast.makeText(this,"原站地址已变更，请刷新作品",Toast.LENGTH_SHORT).show();
            return;
        }
        Ink.alert(this).setTitle("在浏览器中打开原站")
                .setMessage("自定义来源将打开 "+url.host()+"，请核对域名。")
                .setNegativeButton("取消",null).setPositiveButton("打开",(d,i)->{
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url.toString()))
                                .addCategory(Intent.CATEGORY_BROWSABLE));
                    } catch (android.content.ActivityNotFoundException e) {
                        Toast.makeText(this,"没有可用的浏览器",Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private void actions(TextView... buttons) {
        LinearLayout row=Ink.actionRow(buttons);
        Ink.pad(row,0,0,0,8);
        content.addView(row);
    }

    private void line(String text,int size) {
        TextView label=Ink.text(this,text,size,size>17?Ink.TEXT:Ink.MUTED,size>17);
        Ink.pad(label,4,8,4,6);
        content.addView(label);
    }

    private void load(boolean refresh) {
        int token=++generation, language=mode;
        checkingImage=false;
        imageFailure="";
        proofState=proofButton=null;
        header();
        LinearLayout wait=Ink.row(this);
        wait.setBackground(Ink.card(this,18));
        Ink.pad(wait,18,20,18,20);
        android.widget.ProgressBar spinner=new android.widget.ProgressBar(this);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ink.ACCENT));
        wait.addView(spinner,Ink.size(this,24,24));
        TextView notice=Ink.text(this,"正在读取作品和目录…",15,Ink.MUTED,false);
        Ink.pad(notice,12,0,0,0);
        wait.addView(notice,Ink.flex());
        content.addView(wait);
        showList(Collections.emptyList());
        executor.execute(()->{
            long priorBook=0;
            try {
                AppDatabase db=AppDatabase.getInstance(this);
                MangaRemoteBook remote=db.mangaRemoteBookDao().find(sourceId,id);
                if (remote!=null) priorBook=remote.bookId;
                if (remote==null && ComicRule.legacyId(sourceId))
                    throw new java.io.IOException("此来源已停用，仅可从书架打开已有收藏");
                ComicSource source=new ComicSources(this).reader(sourceId);
                ComicRule rule=source instanceof RuleComicSource ? ((RuleComicSource)source).snapshot() : null;
                ComicSource.Manga work=source.detail(id);
                if (rule!=null && (!id.equals(work.id) || !sourceId.equals(work.source)))
                    throw new java.io.IOException("来源作品编号不匹配");
                ComicSource.Manga cached=pixiv()?PixivText.translate(this,work,false):null;
                runOnUiThread(()->{
                    if(generation!=token)return;
                    manga=work;
                    if(pixiv()){
                        originalPixiv=work;
                        machine=cached!=null;
                        localizedPixiv=machine?cached:PixivText.localized(work);
                        if(!originalText)manga=localizedPixiv;
                    }
                });
                ComicMetadata.enrich(this,work,false);
                List<ComicSource.Chapter> rows=ChapterCatalog.load(source,id,language,refresh);
                if (rule!=null && !currentRule(rule))
                    throw new java.io.IOException("规则已更新，请刷新");
                ComicHealth.success(this,sourceId);
                if (work.verified) ChapterCatalog.verifiedImage(sourceId,id);
                String active="", previous="";
                boolean partial=false;
                int offset=0;
                if (remote!=null) {
                    BookEntity book=db.bookDao().getById(remote.bookId);
                    List<MangaRemoteChapter> saved=db.mangaRemoteChapterDao().getForBook(remote.bookId);
                    if (rule!=null) partial=MangaShelf.losesChapters(saved,rows);
                    if (book!=null && book.currentChapterIndex>=0 && book.currentChapterIndex<saved.size()) {
                        MangaRemoteChapter old=saved.get(book.currentChapterIndex);
                        active=old.remoteId;
                        previous=old.displayLabel();
                        offset=book.currentPageIndex;
                    }
                }
                String resume=active,label=previous;
                int progress=offset;
                boolean missing=partial;
                runOnUiThread(()->{
                    if (generation!=token || isDestroyed() || isFinishing()) return;
                    bookId=remote==null?0:remote.bookId;
                    missingChapters=missing;
                    loadedRule=rule;
                    current=resume;
                    lost=label;
                    page=progress;
                    if(pixiv()){
                        PixivLibrary library=new PixivLibrary(this);
                        library.visit(manga);
                        if(bookId==0)page=Math.min(manga.pageCount-1,library.p.getInt("page."+id,0));
                    }
                    raw=rows;
                    render();
                    Ink.reveal(list);
                    if (dex() && !prefs.getBoolean("original."+id,false)) {
                        ComicSource.Manga copy=work.metadataCopy();
                        metadata.execute(()->{
                            ComicMetadata.enrich(this,copy,true);
                            runOnUiThread(()->{
                                if (generation!=token || isDestroyed() || isFinishing() || copy.note.isEmpty()) return;
                                manga=copy;
                                if (!list.canScrollVertically(-1) && !list.isComputingLayout()) render();
                            });
                        });
                    }
                });
            } catch (Exception error) {
                long saved=priorBook;
                if (Thread.currentThread().isInterrupted()) return;
                runOnUiThread(()->{
                    if (generation!=token || isDestroyed() || isFinishing()) return;
                    ComicHealth.failure(this,sourceId,error);
                    header();
                    line(pixiv()?"作品暂时无法打开":saved!=0?"目录加载失败，书架记录已保留":"作品目录暂不可用",18);
                    String reason=ComicSources.custom(sourceId)?ComicHealth.reason(error):error.getMessage();
                    line(reason==null?"请检查网络":reason,14);
                    if (saved!=0) actions(Ink.action(this,"打开书架原记录",false,v->
                            startActivity(MangaReaderActivity.createIntent(this,saved,-1))));
                    TextView retry=Ink.action(this,"重试",true,v->load(true));
                    if (dex()) actions(Ink.action(this,"切换语言",false,v->language()),retry);
                    else actions(retry);
                    showList(Collections.emptyList());
                });
            }
        });
    }

    private void language() {
        Ink.alert(this).setTitle("章节语言").setSingleChoiceItems(ChapterCatalog.MODES,mode,(d,i)->{
            d.dismiss();
            mode=i;
            prefs.edit().putInt("language."+key,i).apply();
            load(false);
        }).show();
    }

    private void groups() {
        Set<String> names=new LinkedHashSet<>();
        names.add("自动选择");
        for (ComicSource.Chapter c:raw) if (!c.group.isEmpty()) names.add(c.group);
        String[] options=names.toArray(new String[0]);
        Ink.alert(this).setTitle("优先汉化组 · 缺话时由其他组补全")
                .setItems(options,(d,i)->{
                    group=i==0?"":options[i];
                    prefs.edit().putString("group."+key,group).apply();
                    render();
                }).show();
    }

    private Bitmap jacket;
    private boolean fetching;
    private ImageView jacketView,backdropView;
    private int listWidth() {
        return list.getWidth() > 0 ? list.getWidth() : Ink.dp(this, getResources().getConfiguration().screenWidthDp);
    }

    private void sizeCover(ImageView view) {
        int width = listWidth() < Ink.dp(this, 350) ? 78 : 94;
        view.setLayoutParams(Ink.size(this, width, Math.round(width * 1.4f)));
    }

    private void banner() {
        FrameLayout card=new FrameLayout(this);
        card.setBackground(Ink.shape(this,Ink.PANEL,20));
        card.setClipToOutline(true);
        ImageView background=new ImageView(this);
        background.setScaleType(ImageView.ScaleType.CENTER_CROP);
        background.setAlpha(.32f);
        card.addView(background,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout row=Ink.row(this);
        row.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x3310182c,Ink.PANEL}));
        Ink.pad(row,14,18,12,18);
        ImageView cover=new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(Ink.shape(this,Ink.SOFT,10));
        cover.setClipToOutline(true);
        sizeCover(cover);
        row.addView(cover);
        jacketView=cover;
        backdropView=background;
        if (jacket!=null) {cover.setImageBitmap(jacket); background.setImageBitmap(jacket);}
        else if (!fetching && manga.coverUrl!=null && !manga.coverUrl.isEmpty()) {
            fetching=true;
            ComicSource.Manga item=manga;
            executor.execute(()->{
                try {
                    Bitmap image=ComicImages.thumbnail(this,new ComicSources(this),item);
                    runOnUiThread(()->{ if(!isDestroyed()) {
                        jacket=image;
                        // Metadata can refresh the banner while the cover is in flight.
                        ComicUi.setCover(jacketView,image,true);
                        backdropView.setImageBitmap(image);
                    }});
                } catch(Exception ignored) { runOnUiThread(()->fetching=false); }
            });
        }
        LinearLayout info=Ink.column(this);
        Ink.pad(info,14,0,0,0);
        String label=ComicGallery.sourceName(sourceId);
        if (ComicSources.localOnly(sourceId)) label+=" · 仅本机";
        TextView source=Ink.text(this,label,12,Ink.LIGHT_ACCENT,true);
        Ink.pad(source,0,0,0,5);
        info.addView(source);
        TextView title=Ink.text(this,ComicMetadata.display(this,manga.title),21,Color.WHITE,true);
        title.setMaxLines(3); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);
        String nativeTitle=manga.nativeName.isEmpty()?manga.original:manga.nativeName;
        if (!nativeTitle.isEmpty() && !nativeTitle.equals(manga.title)) {
            TextView original=Ink.text(this,nativeTitle,12,0xffe4e2ef,false);
            original.setMaxLines(2); info.addView(original);
        }
        TextView meta=Ink.text(this,manga.author,13,0xffe4e2ef,false);
        meta.setMaxLines(2);meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ink.pad(meta,0,8,0,4); info.addView(meta);
        String status=(pixiv()?manga.note+"  "+manga.year:manga.year+"  "+DiscoveryFilter.state(manga.status)).trim();
        if (!status.isEmpty())info.addView(Ink.text(this,status,13,0xfff8e4c0,true));
        row.addView(info,Ink.flex());
        card.addView(row,new FrameLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams params=Ink.size(this,-1,-2);
        params.setMargins(0,Ink.dp(this,4),0,Ink.dp(this,12));
        content.addView(card,params);
        readingActions();
        if (loadedRule!=null || dex()) availability();
        if(pixiv() && !manga.creatorId.isEmpty())creatorRow();
        if (!manga.tags.isEmpty()) {
            android.widget.HorizontalScrollView scroll=new android.widget.HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout tags=Ink.row(this);
            for (String tag:manga.tags) {
                if(pixiv()){
                    tags.addView(Ink.action(this,"#"+(originalText?tag:manga.tagNames.getOrDefault(tag,tag)),false,v->startActivity(
                            PixivPanel.related(this,tag,false,"插画".equals(manga.status)))));
                    continue;
                }
                if (!dex()) continue;
                int genre=Arrays.asList(DiscoveryFilter.GENRES).indexOf(tag);
                if (genre<1) continue;
                tags.addView(Ink.action(this,DiscoveryFilter.OPTIONS[0][genre]+" ↗",false,v->
                        startActivity(new Intent(this,MangaSearchActivity.class).putExtra("genre",genre))));
            }
            if (tags.getChildCount()>0) {space(tags); scroll.addView(tags); content.addView(scroll);}
        }
    }

    private boolean currentRule(ComicRule snapshot) {
        ComicRule active=ComicRuleStore.get(this).current(sourceId);
        // The fallback for a restored book is immutable and isn't an installed rule.
        if (active==null && ComicRule.legacyId(sourceId)) return true;
        return snapshot==active || snapshot!=null && active!=null &&
                snapshot.version==active.version && Arrays.equals(snapshot.bytes(),active.bytes());
    }

    private void availability() {
        ComicSource.Chapter first=null;
        for (ComicSource.Chapter chapter:chapters) if (!chapter.unavailable) {first=chapter;break;}
        if (first==null) return;
        ComicSource.Chapter sample=first;
        proofState=Ink.text(this,"",13,Ink.MUTED,false);
        proofButton=Ink.text(this,"",13,Ink.ACCENT,true);
        proofState.setGravity(Gravity.CENTER);
        proofButton.setGravity(Gravity.CENTER);
        proofButton.setMinHeight(Ink.dp(this,48));
        proofButton.setOnClickListener(v->checkFirstImage(sample));
        Ink.ripple(proofButton);
        bindImageCheck();
        if (loadedRule!=null) {
            String info=loadedRule.attribution();
            TextView credit=Ink.text(this,"来源说明",13,Ink.ACCENT,true);
            credit.setMinHeight(Ink.dp(this,48));
            credit.setGravity(Gravity.CENTER);
            credit.setOnClickListener(v->Ink.alert(this).setTitle("来源说明")
                    .setMessage(info).setPositiveButton("知道了",null).show());
            Ink.ripple(credit);
            actions(proofState,proofButton,credit);
        } else actions(proofState,proofButton);
    }

    private void bindImageCheck() {
        // The metadata task or a change of directory order can recreate this row
        // while the network request is in flight. Always update the visible row.
        if (proofState==null) return;
        boolean verified=manga.verified || ChapterCatalog.hasVerifiedImage(sourceId,id);
        String label=ChapterCatalog.hasChinese(chapters)?"有中文章节":getString(R.string.comic_catalog_readable);
        proofState.setText(verified || imageFailure.isEmpty()?label:imageFailure);
        proofButton.setEnabled(!verified && !checkingImage);
        proofButton.setText(verified?"已验证可读":checkingImage?"验证中…":imageFailure.isEmpty()?"验证首图":"重试首图");
        if (verified) {
            proofButton.setContentDescription(null);
            proofButton.setOnClickListener(null);
            proofButton.setClickable(false);
        } else {
            proofButton.setContentDescription(checkingImage?"正在验证首图":"加载并解码首张图片，验证能否阅读");
        }
    }

    private void checkFirstImage(ComicSource.Chapter sample) {
        if (checkingImage) return;
        if (!currentRule(loadedRule)) {load(true);return;}
        int token=generation;
        ComicRule snapshot=loadedRule;
        checkingImage=true;
        imageFailure="";
        bindImageCheck();
        metadata.execute(()->{
            String error="";
            try {
                ComicSource source=new ComicSources(this).reader(sourceId);
                ChapterCatalog.checkImage(this,source,sample);
            } catch (Exception failure) {
                error=getString(R.string.comic_image_check_failed,ComicHealth.reason(failure));
            }
            String result=error;
            runOnUiThread(()->{
                if (token!=generation || isDestroyed() || isFinishing()) return;
                if (!currentRule(snapshot)) {load(true);return;}
                if (result.isEmpty()) {
                    ChapterCatalog.verifiedImage(sourceId,id);
                    ComicHealth.success(this,sourceId);
                }
                checkingImage=false;
                imageFailure=result;
                bindImageCheck();
            });
        });
    }

    private void creatorRow(){
        LinearLayout row=Ink.row(this);
        Ink.pad(row,3,3,3,7);
        String url=getIntent().getStringExtra("pixivAvatar");
        if(url!=null && url.startsWith("https://i.pximg.net/")){
            ImageView avatar=new ImageView(this);
            avatar.setBackground(Ink.shape(this,Ink.SOFT,20));
            avatar.setClipToOutline(true);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            row.addView(avatar,Ink.size(this,38,38));
            ComicSource.Manga profile=new ComicSource.Manga();
            profile.source=sourceId;
            profile.coverUrl=url;
            metadata.execute(()->{
                try{
                    Bitmap image=ComicImages.thumbnail(this,new ComicSources(this),profile);
                    runOnUiThread(()->avatar.setImageBitmap(image));
                }catch(Exception ignored){runOnUiThread(()->avatar.setVisibility(View.GONE));}
            });
        }
        TextView name=Ink.text(this,manga.author,15,Ink.TEXT,true);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ink.pad(name,8,0,8,0);
        row.addView(name,Ink.flex());
        TextView artist=Ink.text(this,"画师作品",14,Ink.ACCENT,true);
        artist.setCompoundDrawables(null,null,Ink.icon(this,20,Ink.ACCENT,16),null);
        artist.setCompoundDrawablePadding(Ink.dp(this,4));
        row.addView(artist);
        row.setMinimumHeight(Ink.dp(this,52));
        row.setOnClickListener(v->startActivity(PixivPanel.related(this,manga.creatorId,true,false)));
        Ink.ripple(row);
        content.addView(row);
    }

    private void translatePixiv(TextView button){
        if(prefs.getString("translator","").isEmpty()){
            Ink.alert(this).setTitle("配置翻译服务")
                    .setMessage("可在漫画源管理的「语言与翻译」中填写 LibreTranslate 地址。")
                    .setPositiveButton("打开设置",(d,i)->startActivity(new Intent(this,ComicSettingsActivity.class)))
                    .setNegativeButton("取消",null).show();
            return;
        }
        Ink.alert(this).setMessage("将这部作品的公开标题、简介和标签发送至已配置的翻译服务？")
                .setNegativeButton("取消",null).setPositiveButton("翻译",(d,i)->{
                    int token=generation;
                    ComicSource.Manga item=originalPixiv;
                    button.setEnabled(false);button.setText("翻译中…");
                    metadata.execute(()->{
                        try{
                            ComicSource.Manga copy=PixivText.translate(this,item,true);
                            if(copy==null)throw new IllegalStateException();
                            runOnUiThread(()->{
                                if(token!=generation)return;
                                machine=true;originalText=false;manga=localizedPixiv=copy;render();
                            });
                        }catch(Exception e){runOnUiThread(()->{
                            if(token==generation){button.setEnabled(true);button.setText("翻译失败，重试");}
                        });}
                    });
                }).show();
    }

    private void readingActions(){
        int next=0;
        boolean resume=page>0 && page<manga.pageCount;
        if(!pixiv()) {
            if(!ChapterCatalog.readable(chapters)) {
                line(raw.isEmpty() ? (dex() && mode<3?"暂无中文章节，请切换语言或前往原站":"当前语言暂无章节") :
                        "章节需前往原站或暂不可用",16);
                return;
            }
            int start=-1,active=-1;
            for (int i=0;i<chapters.size();i++) if (!chapters.get(i).unavailable) {
                if (start<0) start=i;
                if (chapters.get(i).id.equals(current)) active=i;
            }
            resume=active>=0;
            next=resume?active:start;
            if(!current.isEmpty() && !resume) {
                line("上次的 "+lost+" 不在当前目录，切换版本或返回原记录",14);
                actions(Ink.action(this,"打开书架原记录",false,v->
                        startActivity(MangaReaderActivity.createIntent(this,bookId,-1))));
            }
        }
        int index=next;
        TextView read=Ink.action(this,resume?"继续 · 第 "+(page+1)+" 页":"开始阅读",true,v->open(index));
        TextView save=Ink.action(this,bookId==0?"收藏到书架":pixiv()?"已在书架 ✓":"更新目录",false,v->open(-1));
        save.setEnabled(!pixiv() || bookId==0);
        if(!save.isEnabled())save.setTextColor(Ink.MUTED);
        actions(read,save);
    }

    private void pixivPages(){
        List<TextView> series=new ArrayList<>();
        if(!manga.previous.isEmpty())series.add(Ink.action(this,"上一篇",false,v->
                startActivity(createIntent(this,sourceId,manga.previous))));
        if(!manga.seriesId.isEmpty())series.add(Ink.action(this,"系列目录",false,v->
                startActivity(PixivLibrary.feed(this,"series",manga.seriesId))));
        if(!manga.next.isEmpty())series.add(Ink.action(this,"下一篇",false,v->
                startActivity(createIntent(this,sourceId,manga.next))));
        if(!series.isEmpty()){
            if(!manga.seriesTitle.isEmpty())line(manga.seriesTitle,15);
            actions(series.toArray(new TextView[0]));
        }
        List<TextView> language=new ArrayList<>();
        language.add(Ink.action(this,originalText?"中文优先":machine?"机器翻译 · 看原文":"看原文",false,v->{
            originalText=!originalText;
            manga=originalText?originalPixiv:localizedPixiv;
            render();
        }));
        if(!machine)language.add(Ink.action(this,"翻译资料",false,v->translatePixiv((TextView)v)));
        language.add(Ink.action(this,"相似作品",false,v->
                startActivity(PixivLibrary.feed(this,"similar",id))));
        actions(language.toArray(new TextView[0]));
        if(bookId>0)actions(Ink.action(this,"管理离线阅读",false,v->ComicDownloads.manage(this,bookId)));
        int count=manga.pageCount;
        if(count>1)line("选择起始页 · 共 "+count+" 页",18);
        showList(count>1?chapters:Collections.emptyList());
    }

    private void summary() {
        TextView summary=Ink.text(this,ComicMetadata.display(this,manga.description),15,Ink.TEXT,false);
        Ink.pad(summary,2,10,2,6);
        summary.setLineSpacing(Ink.dp(this,4),1f);
        summary.setMaxLines(3);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        content.addView(summary);
        TextView more=Ink.text(this,"展开简介",14,Ink.ACCENT,true);
        more.setMinHeight(Ink.dp(this,48));
        more.setCompoundDrawables(null,null,Ink.icon(this,14,Ink.ACCENT,15),null);
        more.setCompoundDrawablePadding(Ink.dp(this,4));
        more.setVisibility(View.GONE);
        Ink.ripple(more);
        View.OnClickListener toggle=v->{
            boolean expand=summary.getMaxLines()==3;
            summary.setMaxLines(expand?Integer.MAX_VALUE:3);
            more.setText(expand?"收起简介":"展开简介");
            more.setCompoundDrawables(null,null,Ink.icon(this,expand?8:14,Ink.ACCENT,15),null);
        };
        more.setOnClickListener(toggle);
        content.addView(more,Ink.size(this,-2,-2));
        summary.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(summary.getMaxLines()!=3 || summary.getLayout()==null)return;
            int last=summary.getLayout().getLineCount()-1;
            boolean clipped=last>=0 && summary.getLayout().getEllipsisCount(last)>0;
            more.setVisibility(clipped?View.VISIBLE:View.GONE);
            summary.setOnClickListener(clipped?toggle:null);
            summary.setClickable(clipped);
        });
    }

    private void render() {
        chapters=ChapterCatalog.chosen(this,sourceId,id,raw);
        header();
        banner();
        if (!manga.score.isEmpty()) line("Bangumi  ★ "+manga.score,14);
        if (dex() && (!manga.note.isEmpty() || prefs.getBoolean("original."+id,false))) {
            boolean original=prefs.getBoolean("original."+id,false);
            actions(Ink.action(this,original?"恢复资料补全":manga.note+" · 查看原资料",false,v->{
                prefs.edit().putBoolean("original."+id,!original).apply(); load(false);
            }));
        }
        if (!manga.description.isEmpty()) summary();
        if(pixiv()){pixivPages();return;}
        if (bookId!=0 && ComicRule.legacyId(sourceId)) {
            if (ComicOffline.supports(sourceId)) actions(Ink.action(this,"管理已有离线文件",false,v->
                    ComicDownloads.manage(this,bookId)));
        } else if (bookId!=0 && (dex() || sourceId.startsWith("komga-") || loadedRule!=null && !ComicSources.singlePost(sourceId))) {
            boolean muted=prefs.getBoolean("mute."+bookId,false);
            TextView track=Ink.action(this,muted?"启用追更":"追更中 ✓",false,v->{
                prefs.edit().putBoolean("mute."+bookId,!muted).apply();render();
            });
            if (ComicOffline.supports(sourceId)) actions(track,Ink.action(this,"下载与离线",false,v->
                    ComicDownloads.manage(this,bookId)));
            else actions(track);
        }
        LinearLayout heading=Ink.row(this);
        heading.addView(Ink.text(this,"章节目录 · "+chapters.size()+" 话",17,Ink.TEXT,true),Ink.flex());
        TextView sort=Ink.text(this,reversed?"倒序":"正序",14,Ink.ACCENT,true);
        sort.setCompoundDrawables(Ink.icon(this,16,Ink.ACCENT,16),null,null,null);
        sort.setCompoundDrawablePadding(Ink.dp(this,4));
        Ink.pad(sort,8,0,8,0);
        sort.setMinHeight(Ink.dp(this,48));
        sort.setOnClickListener(v->{
            reversed=!reversed;
            prefs.edit().putBoolean("reverse."+key,reversed).apply();
            render();
        });
        Ink.ripple(sort);
        heading.addView(sort);
        heading.addView(ComicUi.button(this,grid?22:2,grid?"列表":"网格",()->{
            grid=!grid;
            prefs.edit().putBoolean("comicGrid",grid).apply();render();
        }),Ink.size(this,48,48));
        Ink.pad(heading,2,4,0,4);
        content.addView(heading);
        if(dex()) {
            TextView language=Ink.action(this,ChapterCatalog.MODES[mode],false,v->language());
            TextView translation=Ink.action(this,group.isEmpty()?"汉化组":group,false,v->groups());
            for(TextView menu:new TextView[]{language,translation}){
                menu.setCompoundDrawables(null,null,Ink.icon(this,14,Ink.ACCENT,16),null);
                menu.setCompoundDrawablePadding(Ink.dp(this,5));
            }
            actions(language,translation);
        }
        showList(chapters);
    }

    private int directoryColumns() {
        if (!pixiv() && !grid) return 1;
        int available = listWidth() - list.getPaddingLeft() - list.getPaddingRight();
        float font = Math.max(1f, getResources().getConfiguration().fontScale);
        int minCell = Ink.dp(this, (pixiv() ? 80 : 102) * font);
        return Math.max(1, Math.min(pixiv() ? 6 : 5, available / minCell));
    }

    private void showList(List<ComicSource.Chapter> rows) {
        int total=pixiv() && !rows.isEmpty()?rows.get(0).pageCount:rows.size();
        GridLayoutManager layout = new GridLayoutManager(this, directoryColumns());
        layout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup(){
            @Override public int getSpanSize(int pos) { return pos == 0 ? layout.getSpanCount() : 1; }
        });
        list.setLayoutManager(layout);
        final View head=content;
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>(){
            @Override public int getItemCount(){return 1+total;}
            @Override public int getItemViewType(int i){return i==0?0:1;}
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent,int type){
                View v=type==0?head:Ink.text(MangaDetailActivity.this,"",14,Ink.TEXT,false);
                RecyclerView.LayoutParams params=new RecyclerView.LayoutParams(-1,-2);
                if(type==1) {
                    int gap=Ink.dp(MangaDetailActivity.this,3);
                    int side = pixiv() || grid ? gap : 0;
                    params.setMargins(side, gap, side, gap);
                    v.setMinimumHeight(Ink.dp(MangaDetailActivity.this,48));
                    Ink.ripple(v);
                }
                v.setLayoutParams(params);
                return new RecyclerView.ViewHolder(v){};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder h,int pos) {
                if (pos==0) return;
                if(pixiv()){
                    TextView button=(TextView)h.itemView;
                    boolean selected=(bookId>0||page>0) && pos==page+1;
                    button.setText(getString(R.string.page_number, pos));
                    button.setGravity(Gravity.CENTER);
                    button.setTextColor(selected?Ink.ACCENT:Ink.TEXT);
                    button.setSelected(selected);
                    button.setBackground(selected?Ink.shape(button.getContext(),Ink.SOFT,14):Ink.card(button.getContext(),14));
                    Ink.pad(button,0,12,0,12);
                    button.setOnClickListener(v->save(0,pos-1));
                    return;
                }
                int index=reversed?rows.size()-pos:pos-1;
                ComicSource.Chapter c=rows.get(index);
                TextView t=(TextView)h.itemView;
                boolean active=c.id.equals(current);
                boolean read=prefs.contains("read."+bookId+"."+c.id);
                String status=c.unavailable?"不可用":active?"续读":read?"已读":"未读";
                String name=ComicMetadata.display(MangaDetailActivity.this,ChapterCatalog.label(c));
                String label=grid && !c.number.isEmpty()?"第 "+c.number+" 话":name;
                String metadata=status+(grid?"":"   "+c.language+"   "+c.group);
                android.text.SpannableString text=new android.text.SpannableString(label+"\n"+metadata);
                int start=label.length()+1;
                text.setSpan(new android.text.style.RelativeSizeSpan(.88f),start,text.length(),0);
                text.setSpan(new android.text.style.ForegroundColorSpan(active?Ink.ACCENT:Ink.MUTED),start,text.length(),0);
                t.setText(text);
                t.setTextSize(15);
                t.setLineSpacing(Ink.dp(t.getContext(),3),1f);
                t.setTextColor(c.unavailable||read&&!active?Ink.MUTED:active?Ink.ACCENT:Ink.TEXT);
                t.setGravity(grid?Gravity.CENTER:Gravity.START|Gravity.CENTER_VERTICAL);
                t.setSelected(active);
                t.setBackground(active?Ink.shape(t.getContext(),Ink.SOFT,14):Ink.card(t.getContext(),14));
                t.setCompoundDrawables(null,null,grid||c.unavailable?null:Ink.icon(t.getContext(),active?21:20,active?Ink.ACCENT:Ink.MUTED,18),null);
                Ink.pad(t,grid?6:14,12,grid?6:12,12);
                t.setOnClickListener(v->open(index));
                t.setEnabled(!c.unavailable);
            }
        });
    }

    private void open(int index) {
        if (opening) return;
        if (missingChapters || !current.isEmpty() && chapters.stream().noneMatch(c->current.equals(c.id)&&!c.unavailable)) {
            Ink.alert(this).setTitle(missingChapters?"新目录缺少已收藏的章节":"上次阅读的版本已变化")
                    .setMessage(missingChapters?"来源可能暂时缺页或更换了译本。建议保留原目录，稍后刷新。改用新目录可能影响原进度。":
                            "保留原目录，或改用当前目录并重新定位阅读进度？")
                    .setNegativeButton("保留",null).setPositiveButton("改用当前目录",(d,i)->save(index)).show();
        } else save(index);
    }

    private void save(int index) { save(index,-1); }

    private void save(int index,int targetPage) {
        if (opening) return;
        if(pixiv() && bookId==0 && index>=0){
            startActivity(MangaReaderActivity.preview(this,manga,targetPage>=0?targetPage:page));
            return;
        }
        if (loadedRule!=null && !currentRule(loadedRule)) {
            Toast.makeText(this,"来源规则已更新，正在刷新作品",Toast.LENGTH_SHORT).show();
            load(true);
            return;
        }
        opening=true;
        List<ComicSource.Chapter> snapshot=chapters;
        ComicSource.Manga work=manga;
        executor.execute(()->{
            try {
                long saved=MangaShelf.save(this,work,snapshot);
                runOnUiThread(()->{
                    opening=false;
                    if (isDestroyed() || isFinishing()) return;
                    bookId=saved;
                    if (index>=0) {
                        Intent intent=MangaReaderActivity.createIntent(this,saved,index);
                        if(pixiv() && targetPage>=0)intent.putExtra("pixivPage",targetPage);
                        startActivity(intent);
                    }
                    else {
                        Toast.makeText(this,"已保存到漫画书架",android.widget.Toast.LENGTH_SHORT).show();
                        load(false);
                    }
                });
                MangaShelf.downloadCover(getApplicationContext(),saved,work.coverUrl);
            } catch (Exception e) {
                runOnUiThread(()->{opening=false; Toast.makeText(this,"保存失败，原记录已保留",android.widget.Toast.LENGTH_SHORT).show();});
            }
        });
    }

    @Override protected void onRestart() {
        super.onRestart();
        if(pixiv() && bookId==0 && manga!=null && raw!=null){
            page=Math.min(manga.pageCount-1,new PixivLibrary(this).p.getInt("page."+id,0));
            render();
        }else if (bookId!=0) load(false);
    }

    @Override protected void onDestroy() {
        generation++;
        metadata.shutdownNow();
        executor.shutdownNow();
        super.onDestroy();
    }
}
