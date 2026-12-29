package com.wjnocal.novelreader;

import android.content.Context;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import java.util.function.Function;
import static com.wjnocal.novelreader.Ink.*;
import static com.wjnocal.novelreader.ComicGuideProgress.*;

/** Every highlight is under the coach mark. Preview controls never receive input. */
public final class ComicTutorial {
    private ComicTutorial(){}
    enum Topic {
        SHELF("你的漫画书架","点「漫画」查看收藏和阅读进度。小说和漫画可以分别设置列表和封面布局。"),
        ADD("添加喜欢的漫画","点「＋」在线找漫画，或导入 CBZ、ZIP 和图片文件夹。这里也能连接个人书库。"),
        SEARCH("发现更多漫画","点放大镜进入漫画搜索。点「Pixiv」查找漫画、插画和画师。其他来源可用「仅可读」核对章节。"),
        MORE("书架右上角的更多菜单","小说和漫画书架都能从「⋯」打开云端书架。在漫画书架还可以从这里管理漫画源。"),
        CLOUD("按设备同步书籍","点「云端书架」选择要同步的书。在「设备」选中一台设备，点「分配书单」选书，点「同步设置」选择同步内容。"),
        SOURCES("选择漫画来源","点「漫画源管理」查看来源和测速。最上方有「漫画源更新与导入」，点「编辑」还能调整搜索顺序。"),
        RULES("更新与导入漫画源","点这里检查官方更新，或从可信来源导入规则文件、粘贴规则、添加 HTTPS 订阅。确认前请核对站点和权限。"),
        UPDATES("收藏与追更","在作品详情点「收藏到书架」，再从「⋯」打开追更中心。需要提醒时，去漫画源管理的「追更与通知」开启定时追更。"),
        OFFLINE("离线阅读","从「⋯」打开离线管理，保存获准下载的章节、检查和修复缺页。导入的本地漫画可以直接离线阅读。"),
        PIXIV("探索 Pixiv","在漫画搜索中点 Pixiv。长按作品可预览、收藏或屏蔽。点画师名进入主页，在本机关注新作。"),
        COLLECTIONS("试读和收藏","Pixiv 试读不会自动收藏。点「收藏与浏览 → 最近浏览 · Pixiv」接着看，已收藏的作品可以从书架续读。");

        final String title,body;
        Topic(String title,String body){this.title=title;this.body=body;}
    }
    private static final Topic[] FULL=Topic.values();
    private static final Topic[] CHANGES={Topic.MORE,Topic.CLOUD,Topic.SOURCES,Topic.RULES};

    public enum ReaderKind { STANDARD, PIXIV, PIXIV_PREVIEW }

    private static final String[][] READER={
        {"轻触画面中间","轻点画面中间隐藏或显示工具栏，专心看漫画。"},
        {"翻页与定位","单页模式下左右滑动或点画面两侧翻页。拖动底部进度条可以跳到指定页。"},
        {"选择阅读模式","可切换左右翻页方向。长条漫画适合纵向连续滚动，横屏时可以选择双页阅读。"},
        {"调整阅读体验","点「设置」调整亮度、背景、缩放和裁边。阅读偏好可按作品保存。"},
        {"打开漫画目录","点「目录」切换章节或选择页面。返回书架后，可从继续阅读卡片回到上次看到的位置。"}
    };

    static View illustration(Context c){
        FrameLayout art=new FrameLayout(c);
        for(int i=-1;i<=1;i++){
            ImageView page=new ImageView(c);
            page.setImageDrawable(icon(c,i==0?0:i<0?2:11,i==0?WHITE:ACCENT,26));
            page.setBackground(shape(c,i==0?FILL:SOFT,10));
            page.setRotation(i*14);
            page.setTranslationX(dp(c,42*i));
            page.setTranslationY(dp(c,i==0?-3:5));
            page.setElevation(dp(c,i==0?5:1));
            pad(page,11,16,11,16);
            art.addView(page,new FrameLayout.LayoutParams(dp(c,52),dp(c,68),Gravity.CENTER));
        }
        return art;
    }

    static void shelf(MainActivity host,ComicGuideProgress progress,Route route,Function<Topic,View> anchor,Runnable refresh) {
        if(route==Route.NEWS) {
            OnboardingCoachMark.showSlide(host,null,new OnboardingCoachMark.Slide("本次更新",
                    "云端书架与漫画源更新",
                    "从书架右上角直接选书、按设备同步。漫画源可以单独更新，也能导入文件、粘贴规则或添加订阅。",
                    "了解新功能",0,0,null,()->{progress.acceptNews();refresh.run();},
                    ()->{progress.skipNews();refresh.run();}));
            return;
        }
        if(route==Route.READER_PREVIEW){
            previewReader(host,progress,refresh);
            return;
        }
        Topic[] order=route==Route.CHANGES?CHANGES:FULL;
        int index=progress.step(Track.COMICS,order.length);
        Topic topic=order[index];
        View target=anchor.apply(topic);
        if(topic!=Topic.RULES)showTopic(host,progress,order,index,target,refresh);
    }

    // Use the same control as the settings screen, including its tablet navigation pane.
    static void rulesGuide(ComicSettingsActivity host,View entry){
        ComicGuideProgress progress=new ComicGuideProgress(host);
        Route route=progress.route(OnboardingManager.current(host));
        Topic[] order=route==Route.CHANGES?CHANGES:FULL;
        int index=progress.step(Track.COMICS,order.length);
        if((route!=Route.CHANGES && route!=Route.FULL)||order[index]!=Topic.RULES){
            host.finish();
            return;
        }
        showTopic(host,progress,order,index,entry,host::finish);
    }

    private static void showTopic(AppCompatActivity host,ComicGuideProgress progress,Topic[] order,
                                  int index,View target,Runnable refresh){
        Topic topic=order[index];
        boolean inline=OnboardingManager.current(host)==OnboardingManager.Step.ACCOUNT;
        boolean update=order==CHANGES;
        String body=update && topic==Topic.SOURCES
                ?"从漫画书架的「⋯」打开「漫画源管理」，就能找到新的更新与导入入口。":topic.body;
        present(host,progress,Track.COMICS,target,update?"新版入口":"书架与漫画",
                topic.title,body,index,order.length,inline,refresh);
    }

    private static void present(AppCompatActivity host,ComicGuideProgress p,Track track,View anchor,
                                String section,String title,String body,int index,int total,boolean inline,Runnable refresh) {
        boolean last=index+1==total;
        OnboardingCoachMark.showSlide(host,anchor,new OnboardingCoachMark.Slide(section,title,body,
                last&&!inline?"完成":"下一步",index,total,
                index==0?null:()->{p.move(track,index-1);refresh.run();},
                ()->{if(last)p.complete(track,false);else p.move(track,index+1);refresh.run();},
                ()->{p.complete(track,true);refresh.run();}));
    }

    public static void reader(AppCompatActivity host,FrameLayout surface,View seek,View modes,View settings,View directory){
        reader(host,surface,seek,modes,settings,directory,ReaderKind.STANDARD);
    }

    public static void reader(AppCompatActivity host,FrameLayout surface,View seek,View modes,View settings,
                              View directory,ReaderKind kind){
        ComicGuideProgress p=new ComicGuideProgress(host);
        if(!p.readerPending() || OnboardingCoachMark.visible(host))return;
        View center=new View(host);
        surface.addView(center,new FrameLayout.LayoutParams(dp(host,76),dp(host,52),Gravity.CENTER));
        readerSlides(host,p,new View[]{center,seek,modes,settings,directory},modes==null,kind,
                ()->surface.removeView(center));
    }

    private static void previewReader(MainActivity host,ComicGuideProgress p,Runnable refresh){
        // Same chapter controls as the reader, without opening a book or changing its history.
        FrameLayout sample=new FrameLayout(host);
        sample.setBackgroundColor(0xff16161c);
        safe(sample);
        LinearLayout top=row(host);
        top.setBackgroundColor(PANEL);
        ImageView back=new ImageView(host);
        back.setImageDrawable(icon(host,10,WHITE,20));
        pad(back,14,19,14,19);
        top.addView(back,size(host,48,58));
        TextView title=text(host,"阅读器预览",16,WHITE,true);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title,flex());
        TextView settings=previewTool(top,13,"设置");
        TextView modes=previewTool(top,19,"模式");
        TextView directory=previewTool(top,22,"目录");
        sample.addView(top,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
        LinearLayout bar=row(host);
        bar.setBackground(com.wjnocal.novelreader.ui.ReaderChrome.tray(host));
        pad(bar,4,4,4,4);
        ImageView previous=new ImageView(host);
        previous.setImageDrawable(icon(host,10,WHITE,20));
        pad(previous,14,14,14,14);
        bar.addView(previous,size(host,48,48));
        SeekBar seek=new SeekBar(host);
        seek.setProgress(30);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(LIGHT_ACCENT));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(LIGHT_ACCENT));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x45ffffff));
        bar.addView(seek,new LinearLayout.LayoutParams(0,dp(host,48),1f));
        bar.addView(text(host,"6 / 20",13,LIGHT_ACCENT,false));
        ImageView next=new ImageView(host);
        next.setImageDrawable(icon(host,20,WHITE,20));
        pad(next,14,14,14,14);
        bar.addView(next,size(host,48,48));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        lp.setMargins(dp(host,14),0,dp(host,14),dp(host,12));
        sample.addView(bar,lp);
        View middle=illustration(host);
        sample.addView(middle,new FrameLayout.LayoutParams(dp(host,156),dp(host,96),Gravity.CENTER));
        ViewGroup root=host.findViewById(R.id.main);
        root.addView(sample,new ViewGroup.LayoutParams(-1,-1));
        readerSlides(host,p,new View[]{middle,seek,modes,settings,directory},false,ReaderKind.STANDARD,()->{
            root.removeView(sample);
            refresh.run();
        });
    }

    private static TextView previewTool(LinearLayout bar,int symbol,String label) {
        Context context=bar.getContext();
        TextView tool=text(context,label,12,WHITE,false);
        tool.setMinHeight(dp(context,58));
        tool.setGravity(Gravity.CENTER);
        tool.setCompoundDrawables(null,icon(context,symbol,LIGHT_ACCENT,20),null,null);
        tool.setCompoundDrawablePadding(dp(context,3));
        pad(tool,0,5,0,5);
        bar.addView(tool,size(context,48,-2));
        return tool;
    }

    private static void readerSlides(AppCompatActivity host,ComicGuideProgress p,View[] targets,boolean epub,ReaderKind kind,Runnable end){
        int[] order=epub?new int[]{0,1,4}:new int[]{0,1,2,3,4};
        int index=p.step(Track.READER,order.length);
        int topic=order[index];
        String[] copy=READER[topic];
        if(epub && topic==4)copy=new String[]{"打开漫画目录","点右上角的缩略图按钮浏览页面，点缩略图直接跳转。"};
        boolean preview=host instanceof MainActivity;
        if(topic==3 && (preview || kind!=ReaderKind.STANDARD))
            copy=new String[]{"阅读和画质","点「设置」调整阅读体验。阅读 Pixiv 作品时，选择「阅读设置与画质」切换画质。"};
        if(topic==4 && kind==ReaderKind.PIXIV_PREVIEW)
            copy=new String[]{"试读后继续阅读","点「目录」看缩略图和选页。未收藏的作品请从漫画书架的「⋯ → 收藏与浏览 → 最近浏览 · Pixiv」继续阅读。"};
        else if(topic==4 && kind==ReaderKind.PIXIV)
            copy=new String[]{"打开漫画目录","点「目录」看缩略图和选页。已收藏的作品可以从漫画书架继续阅读。"};
        present(host,p,Track.READER,targets[topic],
                preview?"漫画阅读器预览":"漫画阅读器",copy[0],copy[1],index,order.length,false,()->{
                    if(preview?p.route(null)!=Route.READER_PREVIEW:!p.readerPending())end.run();
                    else readerSlides(host,p,targets,epub,kind,end);
                });
    }
}
