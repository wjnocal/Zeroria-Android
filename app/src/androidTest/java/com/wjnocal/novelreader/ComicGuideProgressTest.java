package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static com.wjnocal.novelreader.ComicGuideProgress.*;
import static com.wjnocal.novelreader.OnboardingManager.Step;

@RunWith(AndroidJUnit4.class)
public class ComicGuideProgressTest {
    private final Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final SharedPreferences saved=app.getSharedPreferences("onboarding",0);
    private final ComicGuideProgress guide=new ComicGuideProgress(app);

    @Before public void isolated(){
        Assume.assumeTrue(app.getPackageName().endsWith(".guidecheck.preview"));
        saved.edit().clear().apply();
    }

    @Test public void newUserGetsOneInlineTour(){
        guide.initialize(false,false);
        assertEquals(Route.NONE,guide.route(Step.NAV));
        assertEquals(Route.FULL,guide.route(Step.ACCOUNT));
        guide.move(Track.COMICS,4);
        assertEquals(4,new ComicGuideProgress(app).step(Track.COMICS,6));
        guide.complete(Track.COMICS,false);
        assertEquals(Route.NONE,guide.route(null));
        assertTrue(guide.readerPending());
        guide.complete(Track.READER,true);
        assertFalse(new ComicGuideProgress(app).readerPending());
    }

    @Test public void upgradeKeepsDeferredReader(){
        OnboardingManager.save(app,Step.MENU,true);
        guide.initialize(false,false);
        assertEquals(Route.NEWS,guide.route(null));
        guide.acceptNews();
        assertEquals(Route.FULL,guide.route(null));
        guide.complete(Track.COMICS,false);
        assertEquals(Step.MENU,OnboardingManager.deferredReader(app));
        assertNull(OnboardingManager.current(app));
        assertTrue(guide.newsSeen());
    }

    @Test public void legacySkippedGetsOnlyOneOffer(){
        saved.edit().putBoolean("welcomeDone",true).putBoolean("checklistDismissed",true).apply();
        guide.initialize(false,false);
        assertNull(OnboardingManager.current(app));
        assertEquals(Route.NEWS,guide.route(null));
        guide.skipNews();
        guide.initialize(false,false);
        assertEquals(Route.NONE,guide.route(null));
        assertTrue(OnboardingManager.isChecklistDismissed(app));
    }

    @Test public void interruptedBaseKeepsExactStep(){
        OnboardingManager.save(app,Step.SOURCES,false);
        guide.initialize(true,false);
        assertEquals(Step.SOURCES,OnboardingManager.current(app));
        assertEquals(Route.NONE,guide.route(Step.SOURCES));
        guide.baseSkipped();
        assertEquals(Route.NONE,guide.route(null));
    }

    @Test public void returningReadersOnlyGetChanges(){
        OnboardingManager.save(app,null,false);
        guide.initialize(true,true);
        guide.acceptNews();
        assertEquals(Route.CHANGES,guide.route(null));
        assertFalse(guide.readerPending());
        guide.complete(Track.COMICS,false);
        guide.start(Route.FULL);
        assertEquals(Route.FULL,guide.route(null));
        guide.complete(Track.COMICS,false);
        assertEquals(Route.NONE,guide.route(null));
    }

    @Test public void previewDoesNotOverwriteDeferredSteps(){
        guide.initialize(false,false);
        guide.complete(Track.COMICS,false);
        guide.move(Track.READER,2);
        guide.start(Route.READER_PREVIEW);
        guide.move(Track.READER,1);
        guide.complete(Track.READER,false);
        assertEquals(2,guide.step(Track.READER,5));
        assertTrue(guide.readerPending());
    }

    @Test public void previousComicTourOnlyShowsNewFeatures(){
        OnboardingManager.save(app,null,false);
        saved.edit().putInt("comicIntroduction",1).putInt("comicGuide.version",1)
                .putInt("comicNewsViewed",1).putInt("comicReaderGuide.version",1).apply();
        guide.initializeIfNeeded(app,false);
        assertEquals(Route.NEWS,guide.route(null));
        guide.acceptNews();
        assertEquals(Route.CHANGES,guide.route(null));
        guide.complete(Track.COMICS,false);
        assertEquals(Route.NONE,new ComicGuideProgress(app).route(null));
        assertFalse(guide.readerPending());
    }
}
