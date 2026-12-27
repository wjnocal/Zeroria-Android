package com.wjnocal.novelreader;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class VisualLayoutTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();

    private Context theme(int mode,float fontScale){
        Configuration cfg=new Configuration(app.getResources().getConfiguration());
        cfg.uiMode=(cfg.uiMode&~Configuration.UI_MODE_NIGHT_MASK)|mode;
        cfg.fontScale=fontScale;
        return app.createConfigurationContext(cfg);
    }

    private static void layout(View v,int dp){
        v.measure(View.MeasureSpec.makeMeasureSpec(Ink.dp(v.getContext(),dp),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        v.layout(0,0,v.getMeasuredWidth(),v.getMeasuredHeight());
    }

    @Test public void paletteIsOpaqueAndLegibleInBothModes(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            try {
                for(int mode:new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}){
                    Ink.configure(theme(mode,1f));
                    for(int color:new int[]{Ink.PAPER,Ink.SURFACE,Ink.SOFT,Ink.ACCENT,Ink.FILL})
                        assertEquals(255,Color.alpha(color));
                    assertTrue(ColorUtils.calculateContrast(Ink.ACCENT,Ink.SOFT)>=4.5);
                    assertTrue(ColorUtils.calculateContrast(Ink.WHITE,Ink.FILL)>=4.5);
                    assertTrue(ColorUtils.calculateContrast(Ink.danger(),Ink.SURFACE)>=4.5);
                    assertTrue(ColorUtils.calculateContrast(Ink.MUTED,Ink.PAPER)>=4.5);
                }
            } finally {Ink.configure(app);}
        });
    }

    @Test public void dialogActionsRefitAfterWidthChanges(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            Context c=theme(Configuration.UI_MODE_NIGHT_YES,1.6f);
            TextView cancel=Ink.action(c,"取消",false,v->{});
            TextView save=Ink.action(c,"连接并保存",true,v->{});
            LinearLayout row=Ink.actionRow(cancel,save);
            int gap=Ink.dp(c,8);
            for(int width:new int[]{420,200,420}){
                layout(row,width);
                if(width==200){
                    assertEquals(LinearLayout.VERTICAL,row.getOrientation());
                    assertEquals(gap,save.getTop()-cancel.getBottom());
                    assertEquals(row.getWidth(),save.getWidth());
                } else {
                    assertEquals(LinearLayout.HORIZONTAL,row.getOrientation());
                    assertEquals(gap,save.getLeft()-cancel.getRight());
                }
                for(TextView b:new TextView[]{cancel,save}){
                    assertEquals(1,b.getLineCount());
                    assertTrue(b.getHeight()>=Ink.dp(c,48));
                }
            }
            cancel.setVisibility(View.GONE);
            layout(row,200);
            assertEquals(row.getWidth(),save.getWidth());
            assertEquals(0,save.getTop());
        });
    }

    @Test public void floatingWindowsFitLabelsAndScrollLongLists() throws Exception {
        org.junit.Assume.assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        OnboardingManager.save(app,null,false);
        new ComicGuideProgress(app).complete(ComicGuideProgress.Track.COMICS,false);
        ReadingWindowTest.foreground();
        try(androidx.test.core.app.ActivityScenario<MainActivity> screen=
                    androidx.test.core.app.ActivityScenario.launch(MainActivity.class)){
            for(boolean sheet:new boolean[]{true,false}){
                android.app.Dialog[] popup=new android.app.Dialog[1];
                screen.onActivity(a->{
                    LinearLayout body=Ink.column(a);
                    for(int i=0;i<30;i++)body.addView(Ink.action(a,"选择书籍 "+i,false,v->{}));
                    if(sheet) popup[0]=Ink.sheet(a,body);
                    else {
                        popup[0]=Ink.floating(a,false);
                        LinearLayout frame=Ink.dialogFrame(a,false);
                        android.widget.ScrollView scroll=new android.widget.ScrollView(a);
                        scroll.addView(body);
                        frame.addView(scroll);
                        popup[0].setContentView(frame);
                    }
                    popup[0].show();
                });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                screen.onActivity(a->{
                    try {
                        View window=popup[0].getWindow().getDecorView();
                        int width=a.getResources().getDisplayMetrics().widthPixels;
                        assertTrue(window.getWidth()>=Math.min(width-Ink.dp(a,40),Ink.dp(a,450)));
                        assertTrue(window.getHeight()<=a.getResources().getDisplayMetrics().heightPixels);
                        assertTrue(window.getHeight()>Ink.dp(a,120));
                    } finally {popup[0].dismiss();}
                });
            }
        }
    }

    @Test public void shelfArtworkDoesNotSetHeroHeight(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            Context c=theme(Configuration.UI_MODE_NIGHT_NO,1.5f);
            View hero=ShelfArt.hero(c,null,v->{});
            layout(hero,288);
            assertTrue(hero.getHeight()>=Ink.dp(c,100));
            assertTrue(hero.getHeight()<=Ink.dp(c,285));
        });
    }
}
