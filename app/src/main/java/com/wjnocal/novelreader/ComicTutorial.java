package com.wjnocal.novelreader;

import android.content.Context;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import java.util.function.IntFunction;
import static com.wjnocal.novelreader.Ink.*;
import static com.wjnocal.novelreader.ComicGuideProgress.*;

/** Every highlight is under the coach mark. Preview controls never receive input. */
public final class ComicTutorial {
    private ComicTutorial(){}
    private static final String[][] SHELF={
        {"你的漫画书架","点「漫画」查看收藏和阅读进度。小说和漫画可以分别设置列表和封面布局。"},
        {"添加喜欢的漫画","点「＋」在线找漫画，或导入 CBZ、ZIP 和图片文件夹。这里也能连接个人书库。"},
        {"发现更多漫画","点放大镜进入漫画搜索。点「Pixiv」查找漫画、插画和画师。其他来源可用「仅可读」核对章节。"},
        {"选择漫画来源","点右上角「⋯」进入漫画源管理。点来源查看详情和测速，点「编辑」拖动排序。"},
        {"收藏与追更","在作品详情点「收藏到书架」，再从「⋯」打开追更中心。需要提醒时，在漫画源管理中开启定时追更。"},
        {"离线阅读","从「⋯」打开离线管理，保存获准下载的 Komga 章节。导入的本地漫画可以直接离线阅读。"},
        {"收在一起的常用工具","点「⋯」打开追更中心、离线管理和书架设置。筛选栏右侧的箭头可以切换排序。"},
        {"探索 Pixiv","在漫画搜索中点 Pixiv。长按作品可预览、收藏或屏蔽。点画师名进入主页，在本机关注新作。"},
        {"试读和收藏","Pixiv 试读不自动收藏。在「收藏与浏览」回看最近作品、管理收藏夹和查看关注动态。"},
        {"阅读和画质","阅读时点「目录」看缩略图，点「设置」选画质。收藏后可管理获准保存的离线作品。"}
    };
    private static final String[][] READER={
        {"轻触画面中间","轻点画面中间隐藏或显示工具栏，专心看漫画。"},
        {"翻页与定位","单页模式下左右滑动或点画面两侧翻页。拖动底部进度条可以跳到指定页。"},
        {"选择阅读模式","可切换左右翻页方向。长条漫画适合纵向连续滚动，横屏时可以选择双页阅读。"},
        {"调整阅读体验","点「设置」调整亮度、背景、缩放和裁边。阅读偏好可按作品保存。"},
        {"打开漫画目录","点「目录」切换章节，Pixiv 作品可以直接选页。返回书架后，可从继续阅读卡片回到上次看到的位置。"}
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

    static void shelf(MainActivity host,ComicGuideProgress progress,Route route,IntFunction<View> anchor,Runnable refresh) {
        if(route==Route.NEWS) {
            boolean familiar=progress.returning();
            OnboardingCoachMark.showSlide(host,null,new OnboardingCoachMark.Slide("本次更新",
                    familiar?"Pixiv 原生阅读升级":"Zeroria 支持漫画了",
                    familiar?"关注画师、按系列阅读，插画单独筛选。试读和收藏分开，已有书架记录保留。":
                            "在线发现漫画，收藏到独立书架。支持多来源搜索、中文资料、自动追更和个人书库。",
                    "了解新功能",0,0,null,()->{progress.acceptNews();refresh.run();},
                    ()->{progress.skipNews();refresh.run();}));
            return;
        }
        if(route==Route.READER_PREVIEW){
            previewReader(host,progress,refresh);
            return;
        }
        boolean changes=route==Route.CHANGES;
        int[] order=changes?new int[]{7,8,9}:new int[]{0,1,2,3,4,5,7,8,9};
        int index=progress.step(Track.COMICS,order.length);
        int topic=order[index];
        String[] copy=SHELF[topic];
        boolean inline=OnboardingManager.current(host)==OnboardingManager.Step.ACCOUNT;
        present(host,progress,Track.COMICS,anchor.apply(topic),changes?"新版入口":"漫画功能",
                copy,index,order.length,inline,refresh);
    }

    private static void present(AppCompatActivity host,ComicGuideProgress p,Track track,View anchor,
                                String section,String[] copy,int index,int total,boolean inline,Runnable refresh) {
        boolean last=index+1==total;
        OnboardingCoachMark.showSlide(host,anchor,new OnboardingCoachMark.Slide(section,copy[0],copy[1],
                last&&!inline?"完成":"下一步",index,total,
                index==0?null:()->{p.move(track,index-1);refresh.run();},
                ()->{if(last)p.complete(track,false);else p.move(track,index+1);refresh.run();},
                ()->{p.complete(track,true);refresh.run();}));
    }

    public static void reader(AppCompatActivity host,FrameLayout surface,View seek,View modes,View settings,View directory){
        ComicGuideProgress p=new ComicGuideProgress(host);
        if(!p.readerPending() || OnboardingCoachMark.visible(host))return;
        View center=new View(host);
        surface.addView(center,new FrameLayout.LayoutParams(dp(host,76),dp(host,52),Gravity.CENTER));
        readerSlides(host,p,new View[]{center,seek,modes,settings,directory},modes==null,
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
        readerSlides(host,p,new View[]{middle,seek,modes,settings,directory},false,()->{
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

    private static void readerSlides(AppCompatActivity host,ComicGuideProgress p,View[] targets,boolean epub,Runnable end){
        int[] order=epub?new int[]{0,1,4}:new int[]{0,1,2,3,4};
        int index=p.step(Track.READER,order.length);
        int topic=order[index];
        String[] copy=READER[topic];
        if(epub && topic==4)copy=new String[]{"打开漫画目录","点右上角的缩略图按钮浏览页面，点缩略图直接跳转。"};
        boolean preview=host instanceof MainActivity;
        present(host,p,Track.READER,targets[topic],
                preview?"漫画阅读器预览":"漫画阅读器",copy,index,order.length,false,()->{
                    if(preview?p.route(null)!=Route.READER_PREVIEW:!p.readerPending())end.run();
                    else readerSlides(host,p,targets,epub,end);
                });
    }
}
