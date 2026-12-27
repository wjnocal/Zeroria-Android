package com.wjnocal.novelreader;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.fail;

/** Opt-in regression test for replacing one loaded grid with another on a real device. */
public class PixivSearchTest {
    private RecyclerView results(View view){
        if(!view.isShown())return null;
        if(view instanceof RecyclerView && view.getParent() instanceof PixivPanel)return (RecyclerView)view;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                RecyclerView found=results(group.getChildAt(i));
                if(found!=null)return found;
            }
        }
        return null;
    }

    private int awaitCards(ActivityScenario<MangaSearchActivity> screen,int previousCount){
        long end=SystemClock.elapsedRealtime()+25000;
        AtomicInteger count=new AtomicInteger();
        while(SystemClock.elapsedRealtime()<end){
            screen.onActivity(a->{
                RecyclerView grid=results(a.getWindow().getDecorView());
                if(grid==null || grid.getAdapter()==null || grid.getChildCount()==0)return;
                if(grid.getChildAt(0).getHeight()>0)count.set(grid.getAdapter().getItemCount());
            });
            if(count.get()>previousCount)return count.get();
            SystemClock.sleep(250);
        }
        fail("Expected visible Pixiv cards, previous="+previousCount+" current="+count.get());
        return 0;
    }

    @Test public void replaceSearchAndLoadMore() throws Exception {
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(app.getPackageName().endsWith(".guidecheck.preview")
                && InstrumentationRegistry.getArguments().containsKey("pixivLive"));
        ReadingWindowTest.foreground();
        Intent chart=new Intent(app,MangaSearchActivity.class).putExtra("pixivTerm","")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try(ActivityScenario<MangaSearchActivity> screen=ActivityScenario.launch(chart)){
            awaitCards(screen,0);
            onView(isAssignableFrom(EditText.class)).perform(replaceText("猫"),closeSoftKeyboard());
            onView(withText("搜索")).perform(click());
            int count=awaitCards(screen,0);
            screen.onActivity(a->results(a.getWindow().getDecorView()).scrollBy(0,100000));
            awaitCards(screen,count);
            onView(withText("标题与简介")).perform(click());
            awaitCards(screen,0);
            onView(withText("插画")).perform(click());
            awaitCards(screen,0);
            onView(withContentDescription("清空搜索")).perform(click());
            awaitCards(screen,0);
            onView(withText("周榜")).perform(click());
            awaitCards(screen,0);
        }
    }
}
