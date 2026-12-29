package com.wjnocal.novelreader;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;

import androidx.test.platform.app.InstrumentationRegistry;

import com.wjnocal.novelreader.online.ChapterCatalog;
import com.wjnocal.novelreader.online.ComicHealth;
import com.wjnocal.novelreader.online.ComicOffline;
import com.wjnocal.novelreader.online.ComicRuleStore;
import com.wjnocal.novelreader.online.ComicSource;
import com.wjnocal.novelreader.online.ComicSources;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class ComicSearchDeviceTest {
    private final String source = "user-"+UUID.randomUUID();
    private Context app;

    @Before public void isolatedBuildOnly() {
        app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(app.getPackageName().endsWith(".davqa.guidecheck.preview"));
    }

    @Test public void languageLabelsAndDecodedImagesAreDifferentSignals() {
        ComicSource.Manga result = new ComicSource.Manga();
        result.source = source;
        result.id = "sample";
        result.chineseTitle = true;
        assertEquals("中文资料",ComicGallery.availability(app,result,"/"));
        result.languages.add("zh-hk");
        assertEquals("中文资料/标注中文译本",ComicGallery.availability(app,result,"/"));
        result.catalogChecked = true;
        assertEquals("中文资料/目录可读",ComicGallery.availability(app,result,"/"));
        result.chineseChapters = true;
        assertEquals("中文资料/有中文章节/目录可读",ComicGallery.availability(app,result,"/"));
        try {
            ChapterCatalog.verifiedImage(source,result.id);
            assertEquals("中文资料/有中文章节/已验证可读",ComicGallery.availability(app,result,"/"));
        } finally {
            ChapterCatalog.clearProof(source);
        }
        assertEquals("中文资料/有中文章节/目录可读",ComicGallery.availability(app,result,"/"));
    }

    @Test public void localHealthRequiresConsecutiveStructuralFailures() {
        SharedPreferences p=app.getSharedPreferences("comic_health",Context.MODE_PRIVATE);
        IOException failure=new IOException("HTTP 503 private");
        try {
            assertEquals("",ComicHealth.status(app,source));
            ComicHealth.failure(app,source,failure);
            ComicHealth.failure(app,source,failure);
            assertFalse(ComicHealth.unavailable(app,source));
            ComicHealth.failure(app,source,new SocketTimeoutException("private"));
            ComicHealth.failure(app,source,failure);
            ComicHealth.failure(app,source,failure);
            assertFalse(ComicHealth.unavailable(app,source));
            ComicHealth.failure(app,source,failure);
            assertTrue(ComicHealth.unavailable(app,source));
            assertFalse(ComicHealth.status(app,source).contains("private"));
            ComicHealth.success(app,source);
            assertFalse(ComicHealth.unavailable(app,source));
            assertEquals("最近访问正常",ComicHealth.status(app,source));
            p.edit().putLong("at."+source,1L).apply();
            assertEquals("",ComicHealth.status(app,source));
        } finally {
            ComicHealth.clear(app,source);
            assertFalse(p.contains("at."+source));
            assertFalse(p.contains("count."+source));
            assertFalse(p.contains("error."+source));
        }
    }

    @Test public void firstPageCheckRejectsInvalidBytesAndAlwaysRemovesTemporaryFiles() throws Exception {
        class Sample implements ComicSource {
            File last;
            boolean valid;
            public List<Manga> find(String q,int page,String feed) { throw new AssertionError(); }
            public Manga detail(String id) { throw new AssertionError(); }
            public List<Chapter> directory(String id) { throw new AssertionError(); }
            public List<String> pages(String id) { return Arrays.asList("first","second"); }
            public File image(String page, File out) throws IOException {
                assertEquals("first",page);
                last=out;
                try (FileOutputStream stream=new FileOutputStream(out)) {
                    if (valid) {
                        Bitmap bitmap=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888);
                        try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream)); }
                        finally { bitmap.recycle(); }
                    } else stream.write(7);
                }
                return out;
            }
        }
        Sample sample=new Sample();
        ComicSource.Chapter chapter=new ComicSource.Chapter();
        chapter.id="episode";
        try {
            ChapterCatalog.checkImage(app,sample,chapter);
            fail("A response body alone must not establish readability");
        } catch (IOException expected) {
            assertEquals("图片无法解码",ComicHealth.reason(expected));
        }
        assertFalse(sample.last.exists());
        sample.valid=true;
        ChapterCatalog.checkImage(app,sample,chapter);
        assertFalse(sample.last.exists());
    }

    private static boolean textVisible(View view,String expected) {
        if (view.getVisibility()!=View.VISIBLE) return false;
        if (view instanceof TextView && expected.contentEquals(((TextView)view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) {
                if (textVisible(group.getChildAt(i),expected)) return true;
            }
        }
        return false;
    }

    @Test public void missingSourceEntryNeverOpensTheAggregateSearch() {
        try (ActivityScenario<MangaSearchActivity> screen=ActivityScenario.launch(
                MangaSearchActivity.forSource(app,source))) {
            screen.onActivity(activity->{
                View root=activity.findViewById(android.R.id.content);
                assertTrue(textVisible(root,"此来源已停用或未安装，点此管理漫画源"));
                assertFalse(textVisible(root,"全部来源"));
                assertFalse(textVisible(root,"推荐"));
            });
        }
    }

    @Test public void sourceManagerOffersLibrariesAndImportWithoutRetiredEntries() {
        ComicRuleStore store=ComicRuleStore.get(app);
        assertEquals("",store.problem());
        try (ActivityScenario<ComicSettingsActivity> screen=ActivityScenario.launch(ComicSettingsActivity.class)) {
            screen.onActivity(activity->{
                View root=activity.findViewById(android.R.id.content);
                for (String label:Arrays.asList("漫画源更新与导入","MangaDex","Pixiv","Bangumi"))
                    assertTrue(label,textVisible(root,label));
                for (String key:store.keys())
                    assertTrue(key,textVisible(root,store.current(key).name));
                for (String key:Arrays.asList(ComicSources.XKCD,ComicSources.PEPPER,ComicSources.NDL))
                    assertFalse(key,textVisible(root,ComicSources.name(key)));
            });
        }
    }

    @Test public void retiredSourcesAreOnlyAvailableForExistingBooks() throws Exception {
        ComicSources sources=new ComicSources(app);
        for (String key:Arrays.asList(ComicSources.XKCD,ComicSources.PEPPER,ComicSources.NDL)) {
            assertFalse(sources.sources(false).contains(key));
            assertFalse(sources.sources(true).contains(key));
            assertFalse(sources.enabled(key));
            assertFalse(sources.aggregate(key));
            assertFalse(sources.tracking(key,1));
            assertFalse(ComicSources.readable(key));
            assertFalse(ComicOffline.canDownload(key));
            assertNotNull(sources.reader(key));
            assertThrows(IOException.class,()->sources.search(key,"demo",0,""));
        }
        assertTrue(ComicOffline.supports(ComicSources.PEPPER));
    }

    @Test public void uninstalledSourceIsNeverRoutedToAnExistingProvider() {
        ComicSources sources=new ComicSources(app);
        assertTrue(ComicSources.custom(source));
        assertTrue(ComicSources.localOnly(source));
        assertFalse(sources.aggregatePreference(source));
        assertFalse(sources.aggregate(source));
        assertFalse(sources.aggregate(ComicSources.PIX));
        assertFalse(sources.aggregate(ComicSources.NDL));
        try {
            sources.reader(source);
            fail("Missing source must not fall back to MangaDex");
        } catch (IOException expected) {
            assertFalse(ComicSources.readable(source));
        }
    }
}
