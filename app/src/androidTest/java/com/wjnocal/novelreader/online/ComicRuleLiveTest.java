package com.wjnocal.novelreader.online;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.*;

/** Only for isolated QA builds with explicit -e comicRuleLive 1. Never imports or saves a book. */
public class ComicRuleLiveTest {
    private Context app;

    @Before public void isolatedAndEnabled() {
        app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(app.getPackageName().endsWith(".davqa.guidecheck.preview")
                && "1".equals(InstrumentationRegistry.getArguments().getString("comicRuleLive")));
    }

    private interface Check { void run(RuleComicSource source) throws IOException; }

    private void verify(String key, Check check) {
        try {
            check.run(new RuleComicSource(key, ComicRule.builtin(key)));
        } catch (IOException error) {
            throw new AssertionError(key + " · " + ComicHealth.reason(error)
                    + " (" + error.getClass().getSimpleName() + ")");
        }
    }

    private void decode(RuleComicSource source, String url) throws IOException {
        File sample = File.createTempFile("rule-live-", ".img", app.getCacheDir());
        try {
            source.image(url, sample);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            Bitmap bitmap = BitmapFactory.decodeFile(sample.getAbsolutePath(), options);
            assertNotNull("图像解码失败", bitmap);
            try {
                assertTrue(bitmap.getWidth() > 0 && bitmap.getHeight() > 0);
            } finally { bitmap.recycle(); }
        } finally {
            if (sample.exists()) assertTrue("未能删除临时样本", sample.delete());
        }
    }

    @Test public void pepperFirstAndLast() {
        verify("peppercarrot", source -> {
            String id = source.find("小辣椒",0,"").get(0).id;
            assertTrue(source.detail(id).chineseTitle);
            ComicSource.Chapter ch = source.directory(id).get(0);
            assertEquals("zh",ch.language);
            assertEquals("ep01:cn",ch.id);
            List<String> pages = source.pages(ch.id);
            assertEquals(5,pages.size());
            assertTrue(pages.get(0).endsWith("P00.jpg"));
            assertTrue(pages.get(4).endsWith("P04.jpg"));
            decode(source,pages.get(0));
            decode(source,pages.get(4));
        });
    }

    @Test public void ndlTitles() {
        verify("ndl", source -> {
            ComicSource.SearchPage page = source.findPage("北斋漫画", 0, "", "");
            assertFalse("未返回馆藏", page.items.isEmpty());
            for (ComicSource.Manga hit : page.items) {
                assertTrue(hit.webUrl.startsWith("https://dl.ndl.go.jp/pid/"));
                assertFalse(hit.verified);
            }
        });
    }

    @Test public void ndlPublicVolume() {
        verify("ndl", source -> {
            ComicSource.Manga book = source.find("851660",0,"").get(0);
            assertTrue(book.verified);
            assertTrue(book.description.contains("Public Domain Mark"));
            String id = source.directory(book.id).get(0).id;
            List<String> pages = source.pages(id);
            assertEquals(33,pages.size());
            decode(source,pages.get(0));
        });
    }

    @Test public void xkcdNumbered() {
        verify("xkcd", source -> {
            ComicSource.Manga book = source.find("614",0,"").get(0);
            assertEquals("614",book.id);
            String id = source.directory(book.id).get(0).id;
            List<String> pages = source.pages(id);
            assertEquals(1,pages.size());
            decode(source,pages.get(0));
        });
    }
}
