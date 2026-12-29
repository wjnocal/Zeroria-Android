package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import com.wjnocal.novelreader.OnboardingManager.Step;

/** Independent feature cursors never replace the base or deferred text-reader cursor. */
final class ComicGuideProgress {
    enum Route { NONE, NEWS, FULL, CHANGES, READER_PREVIEW }
    enum Track {
        COMICS("comicGuide",3), READER("comicReaderGuide",1);
        final String key;
        final int version;
        Track(String key,int version){this.key=key;this.version=version;}
    }

    private final SharedPreferences p;
    private static final String ACTIVE="comicGuideRoute", INLINE="comicInline";
    private static final String PREVIEW="comicReaderPreviewStep";
    private static final String NEWS="comicNewsViewed";

    ComicGuideProgress(Context c) {p=c.getSharedPreferences("onboarding",Context.MODE_PRIVATE);}

    void initializeIfNeeded(Context context,boolean visitedShelf) {
        if(p.getInt("comicIntroduction",0)>=Track.COMICS.version)return;
        boolean read=context.getSharedPreferences("comic_sources",0).getAll()
                .keySet().stream().anyMatch(key->key.startsWith("readAt."));
        initialize(visitedShelf||read,read);
    }

    void initialize(boolean usedComics,boolean readComics) {
        if(p.getInt("comicIntroduction",0)>=Track.COMICS.version)return;
        boolean previous=p.getInt(Track.COMICS.key+".version",0)>0;
        boolean existing=previous||p.contains("tutorialVersion")||p.contains("welcomeDone")||p.contains("readerDone")
                ||p.contains("tutorialStep")||usedComics;
        boolean midTour=p.contains("tutorialStep")&&!p.getBoolean("deferredReader",false);
        SharedPreferences.Editor e=p.edit().putInt("comicIntroduction",Track.COMICS.version)
                .putBoolean(INLINE,!existing||(midTour&&!previous));
        // Old shelf indices refer to different controls. Only the reader preview has its own cursor.
        if(p.getInt("comicIntroduction",0)>0) {
            e.remove(Track.COMICS.key+".step");
            if(!Route.READER_PREVIEW.name().equals(p.getString(ACTIVE,null)))e.remove(ACTIVE);
        }
        // Legacy installs predate the versioned cursor. A missing cursor on these means no base replay.
        if(existing && !midTour) OnboardingManager.recognizeUpgrade(p,e);
        if(readComics && !p.contains(Track.READER.key+".version") && !p.contains(Track.READER.key+".step"))
            finish(e,Track.READER,false);
        e.apply();
    }

    private boolean seen(Track t){return p.getInt(t.key+".version",0)>=t.version;}
    boolean newsSeen(){return p.getInt(NEWS,0)>=Track.COMICS.version;}
    boolean readerPending(){return !seen(Track.READER);}

    Route route(Step base){
        String active=p.getString(ACTIVE,null);
        if(active!=null) {
            try{return Route.valueOf(active);}
            catch(IllegalArgumentException invalid){p.edit().remove(ACTIVE).apply();}
        }
        if(seen(Track.COMICS))return Route.NONE;
        if(p.getBoolean(INLINE,false))
            return base==Step.ACCOUNT || base==null?Route.FULL:Route.NONE;
        return base==null&&!newsSeen()?Route.NEWS:Route.NONE;
    }
    void start(Route route){
        SharedPreferences.Editor e=p.edit().putString(ACTIVE,route.name());
        if(route==Route.READER_PREVIEW)e.remove(PREVIEW);
        else if(route!=Route.NEWS)e.remove(Track.COMICS.key+".step");
        e.apply();
    }
    void acceptNews(){
        p.edit().putInt(NEWS,Track.COMICS.version).putString(ACTIVE,Route.CHANGES.name())
                .remove(Track.COMICS.key+".step").apply();
    }
    void skipNews(){
        SharedPreferences.Editor e=p.edit().putInt(NEWS,Track.COMICS.version).remove(ACTIVE);
        if(!seen(Track.COMICS))finish(e,Track.COMICS,true);
        e.apply();
    }
    void replayFull(){
        p.edit().putBoolean(INLINE,true).remove(ACTIVE).remove(Track.COMICS.key+".version")
                .remove(Track.COMICS.key+".step").apply();
    }
    void baseSkipped(){
        if(p.getBoolean(INLINE,false)&&!seen(Track.COMICS))complete(Track.COMICS,true);
    }
    private String cursor(Track t) {
        return t==Track.READER && Route.READER_PREVIEW.name().equals(p.getString(ACTIVE,""))
                ?PREVIEW:t.key+".step";
    }
    int step(Track t,int count){return Math.min(count-1,Math.max(0,p.getInt(cursor(t),0)));}
    void move(Track t,int i){p.edit().putInt(cursor(t),i).apply();}
    private static void finish(SharedPreferences.Editor e,Track t,boolean skipped){
        e.putInt(t.key+".version",t.version).putBoolean(t.key+".skipped",skipped).remove(t.key+".step");
    }
    void complete(Track t,boolean skipped){
        SharedPreferences.Editor e=p.edit();
        if(t==Track.COMICS)e.remove(ACTIVE).putBoolean(INLINE,false).putInt(NEWS,t.version);
        if(t==Track.READER && cursor(t).equals(PREVIEW))e.remove(ACTIVE).remove(PREVIEW);
        else finish(e,t,skipped);
        e.apply();
    }
}
