package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.*;

/** Entirely local. Exercise stable keys, rule replacement, page caching and Android image decoding. */
public final class ComicRuleReplayTest {
    private final String key = "user-" + UUID.randomUUID();
    private Context context;
    private File work;

    @Before public void isolate() {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(app.getPackageName().endsWith(".davqa.guidecheck.preview"));
        work = new File(app.getCacheDir(), "comic-fixture-" + key);
        assertTrue(work.mkdir());
        context = new ContextWrapper(app) {
            @Override public File getCacheDir() { return work; }
        };
    }

    @After public void cleanup() {
        if (work != null && work.isDirectory()) delete(work);
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        assertTrue(file.delete());
    }

    private static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static byte[] png(int color) {
        Bitmap bitmap = Bitmap.createBitmap(8,6, Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(color);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));
            return out.toByteArray();
        } finally { bitmap.recycle(); }
    }

    private static ComicRule rule(boolean html, int version) throws Exception {
        JSONObject data = ComicRule.strictObject(utf8(ComicRule.template())).put("version", version);
        JSONObject search = data.getJSONObject("search").put("pageSize",1);
        if (html) {
            data.put("adapter","htmlV1");
            search.put("items","a.book").put("next","a.next@href")
                    .put("fields",new JSONObject().put("id","@href").put("title","span").put("cover","img@src"));
            data.getJSONObject("details").put("fields",new JSONObject().put("title","h1"));
            data.getJSONObject("chapters").put("items","li").put("fields",
                    new JSONObject().put("id","@data-id").put("title","").put("language","@lang"));
            data.getJSONObject("pages").put("items","img.frame").put("fields",
                    new JSONObject().put("url",version == 1 ? "@src" : "@data-src"));
        } else {
            search.put("path","/search?q={query}&after={cursor}").put("next","/cursor");
            data.getJSONObject("pages").put("items",version == 1 ? "/pages" : "/frames");
        }
        return ComicRule.parse(utf8(data.toString()));
    }

    private static final class Fixture implements RuleComicSource.Fetch {
        final boolean html;
        final int version;
        int pictures;

        Fixture(boolean html, int version) {
            this.html = html;
            this.version = version;
        }

        @Override public byte[] get(String url, Set<String> hosts, int limit) throws IOException {
            if (url.startsWith("https://images.example/")) {
                assertTrue(hosts.contains("images.example"));
                assertTrue(url.endsWith("/cover.png") || url.contains("/v"+version+"/"));
                pictures++;
                return png(url.endsWith("1.png") ? Color.GREEN : version == 1 ? Color.RED : Color.BLUE);
            }
            assertEquals(Collections.singleton("reader.example"),hosts);
            String path = url.substring("https://reader.example".length());
            if (path.startsWith("/search?")) {
                boolean second = path.endsWith(html ? "page=2" : "after=a%2Fb%3D");
                String suffix = html ? "page=" + (second ? "2" : "1") : "after=" + (second ? "a%2Fb%3D" : "");
                assertEquals("/search?q=%E6%B5%8B&" + suffix, path);
                String id = second ? "series" : "other";
                return utf8(html
                        ? "<a class='book' href='/works/"+id+"'><span>漫画</span><img src='//images.example/cover.png'></a>"
                                + (second ? "" : "<a class='next' href='?page=2'>下一页</a>")
                        : "{\"items\":[{\"id\":\""+id+"\",\"title\":\"Title\",\"zhTitle\":\"漫画\","
                                + "\"cover\":\"//images.example/cover.png\"}],\"cursor\":" + (second ? "null" : "\"a/b=\"") + "}");
            }
            if (path.equals("/works/series"))
                return utf8(html ? "<h1>第二部</h1>" : "{\"title\":\"第二部\"}");
            if (path.equals("/works/series/chapters"))
                return utf8(html ? "<ul><li data-id='ch1' lang='zh-CN'>第一话</li></ul>"
                        : "{\"chapters\":[{\"id\":\"ch1\",\"title\":\"第一话\",\"language\":\"zh-CN\"}]}");
            if (path.equals("/chapters/ch1")) {
                String base = "//images.example/v" + version + "/";
                String field = version == 1 ? "src" : "data-src";
                return utf8(html
                        ? "<script src='https://ignored.example'></script>"
                                + "<img class='frame' "+field+"='"+base+"0.png'><img class='frame' "+field+"='"+base+"1.png'>"
                        : "{\""+(version == 1 ? "pages" : "frames")+"\":[\""+base+"0.png\",\""+base+"1.png\"]}");
            }
            throw new IOException("未声明的测试请求");
        }
    }

    private static void decode(File file, int color) {
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath());
        assertNotNull(bitmap);
        try {
            assertEquals(8, bitmap.getWidth());
            assertEquals(6, bitmap.getHeight());
            assertEquals(color, bitmap.getPixel(0,0));
        } finally { bitmap.recycle(); }
    }

    private void exercise(boolean html) throws Exception {
        String identity = rule(html,1).identity();
        File oldPage = null;
        for (int version : new int[]{1,2}) {
            ComicRule current = rule(html,version);
            assertEquals(identity, current.identity());
            Fixture fixture = new Fixture(html,version);
            RuleComicSource reader = new RuleComicSource(key,current,fixture);
            ComicSource.SearchPage first = reader.findPage("测",0,"","");
            assertFalse(first.next.isEmpty());
            ComicSource.SearchPage last = reader.findPage("测",1,"",first.next);
            assertTrue(last.next.isEmpty());
            ComicSource.Manga book = last.items.get(0);
            assertEquals(key,book.source);
            assertEquals("series", book.id);
            assertEquals("漫画", book.title);
            int color = version == 1 ? Color.RED : Color.BLUE;
            decode(reader.image(book.coverUrl,new File(work,"cover"+version)),color);
            assertEquals("第二部",reader.detail(book.id).title);
            ComicSource.Chapter chapter = reader.directory(book.id).get(0);
            assertEquals("series:ch1",chapter.id);
            assertEquals("zh",chapter.language);
            List<String> pages = reader.pages(chapter.id);
            assertEquals(2,pages.size());
            File firstPage = ComicImages.page(context,reader,key,chapter.id,0,pages.get(0));
            decode(firstPage,color);
            decode(ComicImages.page(context,reader,key,chapter.id,1,pages.get(1)),Color.GREEN);
            decode(ComicImages.page(context,reader,key,chapter.id,0,pages.get(0)),color);
            assertEquals("同一页面应复用缓存",3,fixture.pictures);
            if (oldPage != null) {
                assertNotEquals(oldPage,firstPage);
                decode(oldPage,Color.RED);
            }
            oldPage = firstPage;
        }
    }

    @Test public void jsonRuleUpdate() throws Exception { exercise(false); }
    @Test public void htmlRuleUpdate() throws Exception { exercise(true); }
}
