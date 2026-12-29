package com.wjnocal.novelreader;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.wjnocal.novelreader.online.*;
import java.util.*;
import java.util.concurrent.*;
import static com.wjnocal.novelreader.Ink.*;
import static com.wjnocal.novelreader.online.ComicSources.*;

/** One back stack for settings. Credentials are entered only in the explicit connection dialogs. */
public final class ComicSettingsActivity extends AppCompatActivity {
    private final ExecutorService worker=Executors.newFixedThreadPool(2);
    private final String[] scripts={"保持原文","简体中文","繁体中文"};
    private ComicSources sources;
    private ComicSettings forms;
    private ComicRulePanel rules;
    private final LocalNetworkAccess network = new LocalNetworkAccess(this);
    private SharedPreferences prefs;
    private LinearLayout body,top;
    private ScrollView scroll;
    private LinearLayout menuHeader,menuItems;
    private ScrollView menuScroll;
    private boolean libraryOnly;
    private static final int MAX_WIDTH = 1112;
    private String page="";
    private int homeY;
    private final Set<String> testing=new HashSet<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ink.configure(this);
        bars(this);
        prefs=ChapterCatalog.prefs(this);
        sources=new ComicSources(this);
        forms=new ComicSettings(this,sources,worker,this::refresh,network);
        rules=new ComicRulePanel(this,sources,worker,this::refresh,state);
        LinearLayout root=column(this);
        safe(root);
        root.setBackgroundColor(PAPER);
        libraryOnly = getIntent().getBooleanExtra("library", false);
        int width = getResources().getConfiguration().screenWidthDp;
        boolean split = !libraryOnly && TabletLayout.enabled(this) && width >= 840;
        LinearLayout content = split ? row(this) : column(this);
        root.addView(TabletLayout.center(content, split ? MAX_WIDTH : TabletLayout.FORM_WIDTH),
                new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout pane = content;
        if (split) {
            LinearLayout menu = column(this);
            content.addView(menu, new LinearLayout.LayoutParams(0, -1, .43f));
            menuHeader = row(this);
            pad(menuHeader,4,4,10,4);
            menu.addView(menuHeader);
            menuItems = column(this);
            menuItems.setId(R.id.comicSourceNavigation);
            pad(menuItems,16,0,12,28);
            menuScroll = new ScrollView(this);
            menuScroll.setVerticalScrollBarEnabled(false);
            menuScroll.addView(menuItems);
            menu.addView(menuScroll, new LinearLayout.LayoutParams(-1,0,1));
            pane = column(this);
            content.addView(pane, new LinearLayout.LayoutParams(0,-1,.57f));
        }
        top=row(this);
        pad(top,4,4,10,4);
        pane.addView(top);
        scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        body=column(this);
        pad(body,16,0,16,28);
        scroll.addView(body);
        pane.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed(){back();}
        });
        if(state!=null)homeY=state.getInt("scroll");
        page = state != null ? state.getString("page","") : libraryOnly ? "library" : "";
        int detailY = state != null ? state.getInt("detailScroll") : 0;
        render(menuScroll == null && page.isEmpty() ? homeY : detailY);
        Ink.reveal(body);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        rules.save(out);
        out.putString("page",page);
        out.putInt("scroll",menuScroll != null ? menuScroll.getScrollY() : page.isEmpty()?scroll.getScrollY():homeY);
        if (!page.isEmpty()) out.putInt("detailScroll",scroll.getScrollY());
    }
    @Override protected void onDestroy(){rules.close();worker.shutdownNow();super.onDestroy();}
    private void back(){
        if(page.isEmpty() || menuScroll!=null || ("library".equals(page)&&libraryOnly))finish();
        else show(libraryOnly?"library":"");
    }
    private void refresh(){
        if (menuScroll != null) homeY = menuScroll.getScrollY();
        render(scroll.getScrollY());
    }
    private void show(String next) {
        if (menuScroll != null) homeY = menuScroll.getScrollY();
        else if(page.isEmpty()&&body.getChildCount()>0)homeY=scroll.getScrollY();
        page=next;
        render(menuScroll==null&&page.isEmpty()?homeY:0);
        Ink.reveal(body);
    }
    private void title(String label) {
        if (menuScroll == null) top.addView(ComicUi.button(this,10,"返回",this::back),size(this,48,48));
        TextView heading = text(this,label,22,TEXT,true);
        if (menuScroll != null) {
            heading.setMinHeight(dp(this,48));
            heading.setGravity(Gravity.CENTER_VERTICAL);
            pad(heading,12,0,0,0);
        }
        top.addView(heading,flex());
    }
    private void render(int y) {
        if(isDestroyed() || isFinishing())return;
        top.removeAllViews();
        body.removeAllViews();
        if (menuScroll != null) {
            menuHeader.removeAllViews();
            menuItems.removeAllViews();
            home(menuHeader,menuItems);
            int restore = homeY;
            menuScroll.post(() -> menuScroll.scrollTo(0,restore));
        }
        switch(page) {
            case "":
                if (menuScroll != null) detail(DEX);
                else home(top,body);
                break;
            case "rules": title("更新与导入");rules.render(body);break;
            case "order": edit();break;
            case "language": languages();break;
            case "updates": updates();break;
            case "accounts": accounts();break;
            case "library": title("个人书库"); library(body);break;
            default:
                if (sources.sources(false).contains(page)) detail(page);
                else {
                    // Restored a settings page for a source removed in an update.
                    page="";
                    render(0);
                    return;
                }
        }
        scroll.post(()->scroll.scrollTo(0,y));
    }
    private void note(String msg) {
        TextView v=text(this,msg,14,MUTED,false);
        v.setLineSpacing(dp(this,4),1);
        pad(v,4,12,4,4);
        body.addView(v);
    }
    private String info(String id) {
        switch(id) {
            case DEX:return "搜索 · 在线阅读 · 追更";
            case PEPPER:return "中文连载 · 可离线";
            case NDL:return "数字馆藏 · 单独搜索";
            case XKCD:return "英文短漫 · 最新与期号";
            case BGM:return "中文资料与评分";
            case PIX:return "漫画、插画与画师";
            case SERVER:return sources.server().isEmpty()?"未连接":"个人书库已连接";
            default:
                ComicRuleStore.Entry entry=ComicRuleStore.get(this).entry(id);
                return entry==null?"来源未安装":entry.badge()+" · "+(sources.aggregatePreference(id)?"搜索与阅读":"单独搜索");
        }
    }
    private boolean testable(String id) {
        return (readable(id) && (!SERVER.equals(id)||!sources.server().isEmpty()))||BGM.equals(id);
    }
    private String latency(String id){
        if(testing.contains(id))return "正在测试…";
        long ms=prefs.getLong("latency."+id,0);
        String status=ComicHealth.status(this,id);
        if (!status.isEmpty() && !status.equals("最近访问正常")) return status;
        return ms==0?status:ms<0?"上次连接失败":ms+" ms";
    }
    private MaterialSwitch toggle(String label,boolean enabled,androidx.core.util.Consumer<Boolean> save) {
        MaterialSwitch button=new MaterialSwitch(this);
        button.setContentDescription(label);
        button.setChecked(enabled);
        ComicUi.styleSwitch(button);
        button.setOnClickListener(v->save.accept(button.isChecked()));
        return button;
    }
    private MaterialSwitch sourceSwitch(String id) {
        return toggle("启用 "+name(id),sources.enabled(id),on->{
            if(on && SERVER.equals(id) && sources.server().isEmpty()) {
                refresh();
                forms.configure();
            } else {
                sources.enable(id,on);
                refresh();
            }
        });
    }
    private TextView monogram(String id){
        String label=name(id);
        TextView mark=text(this,label.substring(0,label.offsetByCodePoints(0,1)),17,WHITE,true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(shape(this,FILL,12));
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return mark;
    }
    private void source(LinearLayout box,String id) {
        LinearLayout line=row(this);
        pad(line,14,9,12,9);
        line.setMinimumHeight(dp(this,76));
        line.addView(monogram(id),size(this,38,38));
        LinearLayout label=column(this);
        pad(label,12,4,6,4);
        TextView title=text(this,name(id),16,TEXT,true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setCompoundDrawables(null,null,icon(this,20,MUTED,14),null);
        title.setCompoundDrawablePadding(dp(this,4));
        label.addView(title,size(this,-2,-2));
        String time=testable(id)?latency(id):"";
        TextView sub=text(this,info(id),13,MUTED,false);
        if(!time.isEmpty()){
            sub.append(" · ");
            sub.append(time);
        }
        pad(sub,0,3,0,0);
        label.addView(sub);
        line.addView(label,flex());
        line.addView(sourceSwitch(id));
        if (menuScroll != null && id.equals(page.isEmpty() ? DEX : page)) {
            line.setSelected(true);
            line.setBackground(shape(this,SOFT,14));
        }
        line.setOnClickListener(v->show(id));
        ripple(line);
        box.addView(line);
    }
    private void home(LinearLayout header, LinearLayout items) {
        header.addView(ComicUi.button(this,10,"返回",this::back),size(this,48,48));
        header.addView(text(this,"漫画源管理",22,TEXT,true),flex());
        TextView edit=text(this,"编辑",15,ACCENT,true);
        edit.setGravity(Gravity.CENTER);
        edit.setOnClickListener(v->show("order"));
        edit.setCompoundDrawables(icon(this,16,ACCENT,17),null,null,null);
        edit.setCompoundDrawablePadding(dp(this,5));
        edit.setMinHeight(dp(this,48));
        edit.setBackground(new android.graphics.drawable.InsetDrawable(shape(this,SOFT,12),0,dp(this,5),0,dp(this,5)));
        pad(edit,12,0,12,0);
        ripple(edit);
        header.addView(edit);
        LinearLayout control=ComicUi.group(items,"");
        ComicUi.option(control,19,"漫画源更新与导入",rules.summary(),()->show("rules"));
        List<String> available=sources.sources(false);
        LinearLayout box=ComicUi.group(items,"漫画来源");
        for(String id:available)if(!SERVER.equals(id) && !custom(id))source(box,id);
        LinearLayout personal=null;
        for(String id:available)if(custom(id)){
            if(personal==null) personal=ComicUi.group(items,"自定义源");
            source(personal,id);
        }
        library(items);
        LinearLayout more=ComicUi.group(items,"更多设置");
        ComicUi.option(more,13,"语言与翻译",android.os.Build.VERSION.SDK_INT>=29?scripts[prefs.getInt("comicScript",0)]:"",()->show("language"));
        ComicUi.option(more,4,"网页账号管理","",()->show("accounts"));
        ComicUi.option(more,9,"追更与通知",prefs.getBoolean("reminders",false)?"定时追更已开启":"",()->show("updates"));
        LinearLayout cache=ComicUi.option(more,2,"漫画图片缓存","正在计算…",this::clearCache);
        TextView capacity=cache.findViewWithTag("optionSummary");
        worker.execute(()->{
            long bytes=ComicImages.manage(this,false);
            runOnUiThread(()->{
                if(!isDestroyed())capacity.setText(android.text.format.Formatter.formatFileSize(this,bytes));
            });
        });
    }
    private void library(LinearLayout items) {
        LinearLayout box=ComicUi.group(items,"个人书库");
        source(box,SERVER);
        if (network.needsPermission()) {
            ComicUi.option(box, 19, "使用局域网服务器", "仅自建书库需要", () -> network.request(this::refresh));
        }
        ComicUi.option(box,19,"Kavita",prefs.contains("opds")?"已连接 · 浏览 OPDS 书库":"未连接 · OPDS 书库",forms::kavita);
    }
    private void detail(String id){
        title(name(id));
        LinearLayout box=ComicUi.group(body,"来源详情");
        LinearLayout enabled=ComicUi.option(box,-1,"启用来源",info(id),null);
        LinearLayout.LayoutParams badge=size(this,38,38);
        badge.rightMargin=dp(this,12);
        enabled.addView(monogram(id),0,badge);
        enabled.addView(sourceSwitch(id));
        if(testable(id)) ComicUi.option(box,9,"测试连接",latency(id),()->test(id));
        if(SERVER.equals(id))ComicUi.option(box,19,"服务器与账号",sources.server().isEmpty()?"未连接":"已连接",forms::configure);
        if(readable(id)||BGM.equals(id)){
            LinearLayout cache=ComicUi.option(box,2,"此来源的图片缓存","正在统计…",()->
                    Ink.alert(this).setMessage("清除 "+name(id)+" 的临时图片？保留书架、离线文件和进度。")
                            .setNegativeButton("取消",null).setPositiveButton("清除",(d,i)->worker.execute(()->{
                                ComicImages.manage(this,id,true);
                                runOnUiThread(this::refresh);
                            })).show());
            TextView bytes=cache.findViewWithTag("optionSummary");
            worker.execute(()->{
                long size=ComicImages.manage(this,id,false);
                runOnUiThread(()->bytes.setText(android.text.format.Formatter.formatFileSize(this,size)));
            });
        }
        if (sources.enabled(id) && !SERVER.equals(id)) {
            ComicUi.option(box,15,"在此来源搜索",NDL.equals(id)?"支持馆藏编号和书名":"",()->
                    startActivity(MangaSearchActivity.forSource(this,id)));
        }
        if (ComicRuleStore.get(this).entry(id)!=null) {
            rules.detail(body,id);
            if (PEPPER.equals(id)) note("单部中文连载。输入作品名或作者名，或留空浏览目录。");
            if (NDL.equals(id)) note("仅显示公开可读的数字藏品。可用 851660 试读《北斎漫画》十五编。标题检索可能较慢。");
            if (!XKCD.equals(id)) return;
        }
        String desc,url;
        switch(id) {
            case XKCD:
                desc="按期号查看 Randall Munroe 的英文短漫，搜索框留空查看最新一期。互动作品请打开原站。";
                url="https://xkcd.com/";break;
            case DEX:
                desc="搜索、目录、在线阅读、收藏与追更。部分作品暂无中文章节，可以切换语言查看。";
                url="https://mangadex.org/";break;
            case BGM:
                desc="搜索作品资料。启用后，打开 MangaDex 详情时会按作品名查询中文简介与评分。";
                url="https://bgm.tv/";break;
            case PIX:
                desc="在漫画搜索中选择 Pixiv，可浏览榜单、搜索标签或标题、查看画师近期作品。支持画师关注和系列目录。仅支持公开的全年龄漫画和静态插画。原站登录与应用内阅读相互独立。";
                url="https://www.pixiv.net/";break;
            default:
                desc="连接自己的 HTTPS 书库后可浏览、阅读与同步进度。离线下载需要服务器授权。";
                url="https://komga.org/";
        }
        ComicUi.option(box,15,"访问官方网站","",()->ComicWeb.open(this,url));
        note(desc);
    }
    private void test(String id) {
        if (SERVER.equals(id) && network.defer(sources.server(), () -> test(id))) return;
        if(!testing.add(id))return;
        refresh();
        worker.execute(()->{
            long start=android.os.SystemClock.elapsedRealtime(), time=-1;
            try {
                if (ComicRuleStore.get(this).entry(id)!=null) {
                    ((RuleComicSource)sources.reader(id)).probe();
                } else sources.search(id,SERVER.equals(id)?"":"manga",0,"");
                ComicHealth.success(this,id);
                time=Math.max(1,android.os.SystemClock.elapsedRealtime()-start);
            } catch(Exception error) { ComicHealth.failure(this,id,error); }
            if(Thread.currentThread().isInterrupted())return;
            prefs.edit().putLong("latency."+id,time).apply();
            runOnUiThread(()->{
                testing.remove(id);
                if(page.equals(id)||page.isEmpty())refresh();
            });
        });
    }
    private void edit(){
        title("来源优先级");
        note("长按拖动调整搜索顺序，也可以点按一项将它置顶。修改会自动保存。");
        LinearLayout box=ComicUi.group(body,"搜索顺序");
        box.setId(R.id.comicSourceOrder);
        List<String> order=sources.sources(false);
        int rank=0;
        for(String id:order){
            LinearLayout line=ComicUi.option(box,22,name(id),info(id),null);
            TextView number=text(this,Integer.toString(++rank),14,ACCENT,true);
            number.setGravity(Gravity.CENTER);
            line.addView(number,size(this,32,-2));
            line.setOnClickListener(v->{sources.promote(id);refresh();});
            line.setOnLongClickListener(v->v.startDragAndDrop(null,new View.DragShadowBuilder(v),id,0));
            line.setOnDragListener((v,event)->{
                switch(event.getAction()){
                    case DragEvent.ACTION_DRAG_STARTED:return order.contains(event.getLocalState());
                    case DragEvent.ACTION_DRAG_ENTERED:v.setBackground(shape(this,SOFT,14));break;
                    case DragEvent.ACTION_DRAG_EXITED:
                    case DragEvent.ACTION_DRAG_ENDED:v.setBackground(null);break;
                    case DragEvent.ACTION_DROP:
                        int index=order.indexOf(id);
                        String moving=(String)event.getLocalState();
                        order.remove(moving);
                        order.add(index,moving);
                        sources.order(order);
                        refresh();break;
                }
                return true;
            });
            ripple(line);
        }
    }
    private void accounts() {
        title("网页账号管理");
        LinearLayout box=ComicUi.group(body,"在官方网站登录或退出");
        ComicUi.option(box,4,"Pixiv","",()->ComicWeb.open(this,"https://www.pixiv.net/"));
        ComicUi.option(box,4,"Bangumi","",()->ComicWeb.open(this,"https://bgm.tv/"));
    }
    private void languages() {
        title("语言与翻译");
        LinearLayout box=ComicUi.group(body,"漫画资料");
        if(android.os.Build.VERSION.SDK_INT>=29) ComicUi.option(box,13,"简繁转换",scripts[prefs.getInt("comicScript",0)],()->
            Ink.alert(this).setTitle("标题、简介和章节名")
                .setSingleChoiceItems(scripts,prefs.getInt("comicScript",0),(d,i)->{
                    prefs.edit().putInt("comicScript",i).apply();d.dismiss();refresh();
                }).show());
        ComicUi.option(box,1,"简介翻译",prefs.contains("translator")?"已启用 LibreTranslate":"未启用",forms::translate);
        note("简繁转换只处理文字资料。Pixiv 优先显示站点中文资料。可配置翻译服务，再从作品详情手动翻译。");
    }
    private void updates() {
        title("追更与通知");
        LinearLayout box=ComicUi.group(body,"后台检查");
        ComicUi.option(box,-1,"定时追更","约每 6 小时",null).addView(toggle("定时追更",prefs.getBoolean("reminders",false),on->{
            prefs.edit().putBoolean("reminders",on).apply();
            ComicJobs.schedule(this,true);
            if(on && android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},4173);
        }));
        ComicUi.option(box,-1,"仅在 Wi-Fi 下追更","",null).addView(toggle("仅在 Wi-Fi 下追更",prefs.getBoolean("updatesWifi",false),on->{
            prefs.edit().putBoolean("updatesWifi",on).apply();
            ComicJobs.schedule(this,true);
        }));
        note("开启后也会检查已关注画师的新作，每次轮询最多 10 位画师。时间由系统调度，可能受节电模式影响。可以在作品详情中为单部漫画关闭追更。");
    }
    private void clearCache() {
        Ink.alert(this).setMessage("清除漫画图片缓存？书架、阅读进度和离线文件会保留。")
                .setNegativeButton("取消",null).setPositiveButton("清除",(d,i)->worker.execute(()->{
                    ComicImages.manage(this,true);
                    runOnUiThread(this::refresh);
                })).show();
    }
}
