package com.wjnocal.novelreader.online;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class ComicRuleEngineTest {
    private static byte[] bytes(String data) {
        return data.getBytes(StandardCharsets.UTF_8);
    }
    private static JSONObject sample() throws Exception {
        return ComicRule.strictObject(bytes(ComicRule.template()));
    }
    private static ComicRule parse(JSONObject json) throws IOException {
        return ComicRule.parse(bytes(json.toString()));
    }
    private static RuleComicSource replay(ComicRule rule, String body) {
        return new RuleComicSource("user-example", rule, (url, hosts, max) -> bytes(body));
    }

    @Test public void preservesExactBytesButNotMutableInput() throws Exception {
        byte[] original = bytes(ComicRule.template());
        ComicRule r = ComicRule.parse(original);
        original[0] = '[';
        r.bytes()[1] = 'x';
        assertArrayEquals(bytes(ComicRule.template()),r.bytes());
        assertThrows(UnsupportedOperationException.class, () -> r.hosts.add("other.example"));
        assertThrows(UnsupportedOperationException.class, () -> r.capabilities.add("offline"));
        assertEquals(2,r.hosts.size());
        assertEquals("示例漫画",r.name);
        assertEquals(r.identity(), parse(sample().put("version",3).put("origin","https://new.example")).identity());
        assertNotEquals(r.identity(), parse(sample().put("idSchema","changed")).identity());
        JSONObject changed = sample();
        changed.getJSONObject("chapters").getJSONObject("fields").put("id","/slug");
        assertNotEquals(r.identity(),parse(changed).identity());
    }

    @Test public void strictJsonHasOneInterpretationAndDepthAndByteLimits() throws Exception {
        for (String invalid : new String[]{"{\"x\":1,\"x\":2}", "{\"id\":1,\"\\u0069d\":2}",
                "{\"id\":1} trailing","{\"id\":1,}","{id:1}", "{\"id\":01}",
                "{\"id\":0x1}", "{\"id\":1e500}","{\"id\":\"\\ud800\"}", "[]",
                "{\"key\":/* comment */ 1}", "{\"test\":\"line\nfeed\"}"}) {
            assertThrows(invalid, IOException.class, () -> ComicRule.strictObject(bytes(invalid)));
        }
        assertEquals("🍀",ComicRule.strictObject(bytes("{\"a\":\"\\ud83c\\udf40\"}")).getString("a"));
        byte[] bad = {'{','"','a','"',':','"',(byte)0xff,'"','}'};
        assertThrows(IOException.class, () -> ComicRule.strictObject(bad));
        assertThrows(IOException.class, () -> ComicRule.parse(new byte[ComicRule.MAX_BYTES+1]));
        StringBuilder tooDeep = new StringBuilder("{\"a\":");
        for (int i = 0; i < 34; i++) tooDeep.append('[');
        for (int i = 0; i < 34; i++) tooDeep.append(']');
        assertThrows(IOException.class, () -> ComicRule.strictObject(bytes(tooDeep + "}")));
    }

    @Test public void untrustedRulesCannotAddCapabilitiesOrScripts() throws Exception {
        for (String k : new String[]{"js","cookies","headers","redirect","key","signature","login","credentials"})
            assertThrows(IOException.class, () -> parse(sample().put(k,"unsupported")));
        assertThrows(IOException.class, () -> parse(sample().put("api",2)));
        assertThrows(IOException.class, () -> ComicRule.parse(bytes(ComicRule.template().replace("\"api\": 1,", "\"api\": 1.0,"))));
        assertThrows(IOException.class, () -> parse(sample().put("version",false)));
        assertThrows(IOException.class, () -> parse(sample().put("version","2")));
        assertThrows(IOException.class, () -> parse(sample().put("capabilities",new JSONArray().put("offline"))));
        assertThrows(IOException.class, () -> parse(sample().put("imageHosts",new JSONArray().put("*.example"))));
        assertThrows(IOException.class, () -> parse(sample().put("id","../../name")));
        JSONObject o = sample();
        o.getJSONObject("pages").put("path","https://cdn.example/{chapter}");
        assertThrows(IOException.class, () -> parse(o));
        o.getJSONObject("pages").put("path","//bad.example/{chapter}");
        assertThrows(IOException.class, () -> parse(o));
        for (String auth : new String[]{"access_token", "api%4Bey", "PASSWORD", "Authorization"}) {
            o.getJSONObject("pages").put("path","/chapter/{chapter}?" + auth + "=secret");
            assertThrows(IOException.class, () -> parse(o));
        }
        o.getJSONObject("pages").put("path","/chapter/{chapter}/{cookie}");
        assertThrows(IOException.class, () -> parse(o));
    }

    @Test public void noPrivateAddressesEvenIfReturnedByPublicDns() throws Exception {
        for (String ip : new String[]{"0.0.0.0","127.0.0.1","10.0.0.2","169.254.169.254",
                "172.31.0.1","192.168.0.1","100.64.0.1","224.0.0.1","198.18.7.8",
                "::1","::ffff:127.0.0.1","64:ff9b::c0a8:1","2001:db8::1","2002:c0a8:0101::","fd00::1","fe80::1"}) {
            assertFalse(ip,ComicPublicHttp.publicAddress(InetAddress.getByName(ip)));
        }
        assertTrue(ComicPublicHttp.publicAddress(InetAddress.getByName("1.1.1.1")));
        assertTrue(ComicPublicHttp.publicAddress(InetAddress.getByName("2606:4700:4700::1111")));
    }

    @Test public void throttleIsBoundedAndCancellable() throws Exception {
        assertEquals(200,parse(sample()).minIntervalMs);
        for (int ms : new int[]{99,5001})
            assertThrows(IOException.class, () -> parse(sample().put("minIntervalMs",ms)));
        ComicRule rule = parse(sample().put("minIntervalMs",100));
        assertEquals(100,rule.minIntervalMs);
        long start = System.nanoTime();
        new RuleComicSource("throttle-test", rule).pace();
        new RuleComicSource("throttle-test", rule).pace();
        assertTrue(System.nanoTime() - start >= 100_000_000L);
        try {
            Thread.currentThread().interrupt();
            assertThrows(java.io.InterruptedIOException.class, () -> new RuleComicSource("throttle-test", rule).pace());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }

    @Test public void dnsRoutesCannotSelectPrivateDestinations() throws Exception {
        InetAddress restricted = InetAddress.getByName("198.18.3.2");
        InetAddress external = InetAddress.getByName("1.1.1.1");
        assertEquals(Collections.singletonList(external), ComicPublicHttp.publicRoutes(Arrays.asList(restricted,external), ""));
        assertThrows(ComicPublicHttp.RestrictedAddress.class,
                () -> ComicPublicHttp.publicRoutes(Collections.singletonList(restricted), ""));
        assertThrows(java.net.UnknownHostException.class, () -> ComicPublicHttp.publicRoutes(Collections.emptyList(), ""));
    }

    @Test public void syntheticDnsIsRestrictedToFixedHttpsOriginsAndOfficialKeys() throws Exception {
        List<InetAddress> synthetic = Arrays.asList(InetAddress.getByName("198.18.0.2"), InetAddress.getByName("198.19.3.1"));
        for (String host : new String[]{"www.peppercarrot.com", "dl.ndl.go.jp", "ndlsearch.ndl.go.jp",
                "xkcd.com", "imgs.xkcd.com", "raw.githubusercontent.com"}) {
            assertEquals(synthetic, ComicPublicHttp.publicRoutes(synthetic, host));
            for (String bad : new String[]{"192.168.1.1", "10.0.0.1", "127.0.0.1", "169.254.169.254", "::1"})
                assertThrows(ComicPublicHttp.RestrictedAddress.class,
                        () -> ComicPublicHttp.publicRoutes(Collections.singletonList(InetAddress.getByName(bad)), host));
        }
        for (String host : new String[]{"", "xkcd.com.other.example", "evil.xkcd.com", "other.example"})
            assertThrows(ComicPublicHttp.RestrictedAddress.class, () -> ComicPublicHttp.publicRoutes(synthetic,host));
        for (String id : new String[]{"peppercarrot", "xkcd", "ndl"}) {
            assertTrue(RuleComicSource.fixedOrigin(id, ComicRule.builtin(id)));
            assertFalse(RuleComicSource.fixedOrigin("user-copy", ComicRule.builtin(id)));
            assertFalse(RuleComicSource.fixedOrigin(id, parse(sample().put("id", id).put("origin","https://xkcd.com"))));
        }
    }

    @Test public void vpnRoutesRequireCoverageAndRejectMixedReservedReplies() throws Exception {
        InetAddress a = InetAddress.getByName("198.18.0.2");
        InetAddress b = InetAddress.getByName("198.19.255.254");
        InetAddress external = InetAddress.getByName("1.1.1.1");
        List<InetAddress> pool = Arrays.asList(a,b);
        assertEquals(pool, ComicVpn.routes(pool, ip -> true));
        assertEquals(Collections.singletonList(external), ComicVpn.routes(Arrays.asList(a,external), ip -> true));
        assertThrows(ComicPublicHttp.RestrictedAddress.class, () -> ComicVpn.routes(pool, ip -> false));
        assertThrows(ComicPublicHttp.RestrictedAddress.class, () -> ComicVpn.routes(pool, a::equals));
        assertThrows(java.net.UnknownHostException.class, () -> ComicVpn.routes(Collections.emptyList(), ip -> true));
        for (String bad : new String[]{"198.17.255.255","198.20.0.1","127.0.0.1","10.0.0.1",
                "169.254.169.254","100.64.0.1","192.168.0.1","::1","fc00::1","fe80::1"}) {
            InetAddress ip = InetAddress.getByName(bad);
            assertFalse(ComicVpn.synthetic(ip));
            if (!ComicPublicHttp.publicAddress(ip)) {
                assertThrows(ComicPublicHttp.RestrictedAddress.class,
                        () -> ComicVpn.routes(Arrays.asList(a,ip), address -> true));
            }
        }
    }

    @Test public void redirectsPreserveApprovedOriginAndScheme() throws Exception {
        okhttp3.HttpUrl base = ComicPublicHttp.checked("https://reader.example/search?q=hello");
        assertEquals("https://reader.example/v2", ComicPublicHttp.redirect(base,"/v2",
                Collections.singleton("reader.example")).toString());
        assertEquals("https://reader.example/search?q=changed", ComicPublicHttp.redirect(base,"?q=changed",
                Collections.singleton("reader.example")).toString());
        for (String location : new String[]{"", "#frag", "https://@reader.example/", "https://images.example/images", "//other.example/index",
                "https://user@reader.example/path", "http://reader.example/search", "https://127.0.0.1"}) {
            assertThrows(IOException.class, () -> ComicPublicHttp.redirect(base, location,
                    Collections.singleton("reader.example")));
        }
        assertThrows(IOException.class, () -> replay(parse(sample()),"").get("https://images.example/api"));
    }

    @Test public void requestDoesNotInheritCredentialsOrCallerHeaders() throws Exception {
        okhttp3.Request request = ComicPublicHttp.request(ComicPublicHttp.checked("https://reader.example/series"));
        assertEquals("GET",request.method());
        assertEquals(Collections.singleton("User-Agent"), request.headers().names());
        assertTrue(request.header("User-Agent").startsWith("Zeroria-Android/"));
    }

    @Test public void enforcePublicHostsBeforeBothNetworkAndCache() throws Exception {
        for (String bad : new String[]{"http://reader.example", "https://127.0.0.1", "https://[::1]/",
                "https://localhost", "https://files.local", "https://reader.example:8443", "https://id@reader.example",
                "https://@reader.example", "https://reader.example#secret", "https://reader.example\\@other.example",
                "file:///local", "https://user:pass@abc.example", "https://reader.example.", "https://user.localhost"})
            assertThrows(bad,IOException.class, () -> ComicPublicHttp.host(bad));
        assertEquals("reader.example",ComicPublicHttp.host("https://READER.example/a/b?x=1"));
        assertThrows(IOException.class, () -> ComicPublicHttp.get("https://other.example",
                Collections.singleton("reader.example"),512));
        File cached = File.createTempFile("dummy-image", ".tmp");
        try {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(cached)) { out.write(1); }
            assertThrows(IOException.class, () -> replay(parse(sample()),"").image("https://other.example/p",cached));
        } finally { cached.delete(); }
    }

    @Test public void jsonSourceCompletesChineseSearchDetailChaptersAndPages() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        RuleComicSource source = new RuleComicSource("user-site",parse(sample()),(url,hosts,max) -> {
            requests.incrementAndGet();
            switch (url) {
                case "https://reader.example/search?q=%E7%94%B2%20%26%3F%23&page=1":
                    return bytes("{\"items\":[{\"id\":42,\"title\":\"Example\",\"zhTitle\":\"示例\",\"language\":\"cn\"}]}");
                case "https://reader.example/works/42":
                    return bytes("{\"title\":\"示例\",\"author\":\"作者\",\"cover\":\"https://images.example/42.jpg\"}");
                case "https://reader.example/works/42/chapters":
                    return bytes("{\"chapters\":[{\"id\":10,\"title\":\"飞行\",\"language\":\"zh-CN\"}]}");
                case "https://reader.example/chapters/10":
                    return bytes("{\"pages\":[\"//images.example/p0\",\"/p1\"]}");
                default: throw new AssertionError(url);
            }
        });
        ComicSource.SearchPage results = source.findPage("甲 &?#",0,"","");
        ComicSource.Manga work = results.items.get(0);
        assertEquals("user-site",work.source);
        assertEquals("42",work.id);
        assertEquals("示例",work.title);
        assertTrue(work.chineseTitle);
        assertTrue(work.aliases.contains("Example"));
        assertTrue(work.languages.contains("zh"));
        assertFalse(work.verified);
        assertEquals("作者",source.detail(work.id).author);
        ComicSource.Chapter ch = source.directory(work.id).get(0);
        assertEquals("42:10",ch.id);
        assertEquals("zh",ch.language);
        List<String> pages = source.pages(ch.id);
        assertEquals(2,pages.size());
        assertEquals("https://images.example/p0",pages.get(0));
        assertEquals("https://reader.example/p1",pages.get(1));
        assertEquals(4,requests.get());
        assertFalse(source.allowsOffline());
    }

    @Test public void paginationSupportsTenTwentyAndOpaqueCursors() throws Exception {
        for (int size : new int[]{10,20}) {
            JSONObject desc = sample();
            desc.getJSONObject("search").put("pageSize",size);
            JSONArray list = new JSONArray();
            for (int i = 0; i < size; i++) list.put(new JSONObject().put("id",i).put("title","示例"));
            String full = new JSONObject().put("items",list).toString();
            RuleComicSource source = new RuleComicSource("user-demo",parse(desc),
                    (url,hosts,max)->bytes(url.endsWith("page=1")?full:"{\"items\":[]}"));
            assertEquals("1",source.findPage("A",0,"","").next);
            assertTrue(source.findPage("A",1,"","1").next.isEmpty());
        }
        JSONObject desc = sample();
        desc.getJSONObject("search").put("path","/find?q={query}&cur={cursor}").put("next","/paging/next");
        AtomicReference<String> actual = new AtomicReference<>();
        RuleComicSource c = new RuleComicSource("user-demo",parse(desc),(url,hosts,max)->{
            actual.set(url);
            return bytes("{\"items\":[{\"id\":\"a\",\"title\":\"Title\"}],\"paging\":{\"next\":\"A#x&y=z\"}}");
        });
        String next = c.findPage("A",0,"","").next;
        assertEquals("A#x&y=z",next);
        assertEquals("",c.findPage("A",1,"",next).next);
        assertEquals("https://reader.example/find?q=A&cur=A%23x%26y%3Dz",actual.get());
    }

    @Test public void upgradeOnlyApprovedImageReferencesBeforeFetching() throws Exception {
        ComicRule r = parse(sample());
        assertEquals("https://images.example/1.jpg?q=%2Fa", replay(r,
                "{\"pages\":[\"HTTP://IMAGES.example/1.jpg?q=%2Fa\"]}").pages("x:y").get(0));
        assertEquals("https://images.example/cover.jpg", replay(r,
                "{\"title\":\"demo\",\"cover\":\"http://images.example/cover.jpg\"}").detail("x").coverUrl);
        for (String raw : new String[]{"http://elsewhere.example/p","http://images.example:80/p",
                "http://images.example:443/p","http://user@images.example/p","http://images.example/p#f",
                "http://images.example@127.0.0.1/p","http://images.example.evil.test/p"}) {
            assertThrows(IOException.class, () -> replay(r,"{\"pages\":[\""+raw+"\"]}").pages("x:y"));
        }
        JSONObject web = sample();
        web.getJSONObject("details").getJSONObject("fields").put("web","/web");
        assertThrows(IOException.class, () -> replay(parse(web),
                "{\"title\":\"demo\",\"web\":\"http://reader.example/title\"}").detail("x"));
    }

    @Test public void malformedResultsAndUnauthorizedImagesFailClosed() throws Exception {
        ComicRule r = parse(sample());
        for (String data : new String[]{"{\"pages\":[\"https://elsewhere.example/img\"]}",
                "{\"pages\":[\"file:///secret\"]}","{\"pages\":[\"offline:0\"]}",
                "{\"pages\":[\"/ok\",\"\"]}", "{\"pages\":[]}", "{}"})
            assertThrows(IOException.class, () -> replay(r,data).pages("x:y"));
        assertThrows(IOException.class, () -> replay(r,"{\"chapters\":[{\"id\":\"x\",\"title\":\"t\"},"
                + "{\"id\":\"x\",\"title\":\"t\"}]}").directory("book"));
        assertThrows(IOException.class, () -> replay(r,"{}").directory("../relative"));
        assertThrows(IOException.class, () -> replay(r,"{}").pages("missing"));
        JSONObject badWeb = sample();
        badWeb.getJSONObject("details").getJSONObject("fields").put("web","/web");
        assertThrows(IOException.class, () -> replay(parse(badWeb),
                "{\"title\":\"demo\",\"web\":\"https://images.example/should-not-open\"}").detail("example"));
    }

    @Test public void htmlTrailingPlaceholderDoesNotDiscardAnEntireChapter() throws Exception {
        JSONObject h = sample().put("adapter","htmlV1");
        h.getJSONObject("search").put("items","a").put("fields",
                new JSONObject().put("title","span").put("id","@href"));
        h.getJSONObject("details").put("fields",new JSONObject().put("title","h1"));
        h.getJSONObject("chapters").put("items","li").put("fields",
                new JSONObject().put("id","@data-id").put("title",""));
        h.getJSONObject("pages").put("items","img").put("fields",new JSONObject().put("url","@data-src"));
        ComicRule rule=parse(h);
        String page="<img data-src='/page.jpg'>", blank="<img data-src=''>";
        assertEquals(Collections.singletonList("https://reader.example/page.jpg"),
                replay(rule,page+blank).pages("x:y"));
        for (String html : new String[]{blank,blank+page,page+blank+page,page+"<img data-src='https://other.example/end'>"}) {
            assertThrows(IOException.class,()->replay(rule,html).pages("x:y"));
        }
    }

    @Test public void simpleHtmlSelectorsDoNotRequirePageScripts() throws Exception {
        JSONObject h = sample().put("adapter","htmlV1");
        h.getJSONObject("search").put("items","a.book").put("fields",
                new JSONObject().put("title","span").put("id","@href").put("cover","img@src"));
        h.getJSONObject("details").put("fields", new JSONObject().put("title","h1"));
        h.getJSONObject("chapters").put("items","ul > li").put("fields",
                new JSONObject().put("id","@data-id").put("title",""));
        h.getJSONObject("pages").put("items","img.page").put("fields",new JSONObject().put("url","@src"));
        String body="<script>bad()</script><a class='book' href='/works/c1'><img src='/pic'><span>作品</span></a>"
                +"<h1>作品详情</h1><ul><li data-id='a1'>开幕</li></ul><img class='page' src='//images.example/p1'>";
        RuleComicSource source = replay(parse(h),body);
        ComicSource.Manga manga = source.find("示例",0,"").get(0);
        assertEquals("c1", manga.id);
        assertEquals("作品",manga.title);
        assertEquals("https://reader.example/pic",manga.coverUrl);
        assertEquals("作品详情",source.detail(manga.id).title);
        String chapter = source.directory("c1").get(0).id;
        assertEquals("c1:a1",chapter);
        assertEquals("https://images.example/p1",source.pages(chapter).get(0));
        h.getJSONObject("search").put("items","a:matches(.+)");
        assertThrows(IOException.class, () -> parse(h));
    }


    @Test public void episodesUseInclusiveLastPageAndStableKeys() throws Exception {
        String body = "[{\"name\":\"ep02_Test\",\"total_pages\":0,\"translated_languages\":[\"en\"]},"
                + "{\"name\":\"ep01_Potion-of-Flight\",\"total_pages\":4,\"translated_languages\":[\"en\",\"cn\"]}]";
        AtomicInteger calls = new AtomicInteger();
        ComicRule rule = ComicRule.builtin("peppercarrot");
        RuleComicSource reader = new RuleComicSource("peppercarrot",rule,(url,hosts,max) -> {
            calls.incrementAndGet();
            assertEquals("https://www.peppercarrot.com/0_sources/episodes.json",url);
            return bytes(body);
        });
        assertTrue(reader.allowsOffline());
        assertFalse(replay(rule,body).allowsOffline());
        assertTrue(reader.attribution().contains("CC BY 4.0"));
        assertTrue(reader.attribution().contains("David Revoy"));
        String id = reader.find("小辣椒",0,"").get(0).id;
        assertTrue(reader.find("unrelated",0,"").isEmpty());
        assertEquals(0,calls.get());
        List<ComicSource.Chapter> chapters = reader.directory(id);
        assertEquals("ep01:cn",chapters.get(0).id);
        assertEquals("zh",chapters.get(0).language);
        assertEquals(5,chapters.get(0).pageCount);
        assertEquals(1,chapters.get(1).pageCount);
        assertEquals("ep02:en",chapters.get(1).id);
        List<String> pages = reader.pages("ep01:cn");
        assertTrue(pages.get(0).endsWith("cn_Pepper-and-Carrot_by-David-Revoy_E01P00.jpg"));
        assertTrue(pages.get(4).endsWith("E01P04.jpg"));
        assertEquals(1,calls.get());
        assertThrows(IOException.class, () -> reader.pages("ep02:cn"));
        assertThrows(IOException.class, () -> replay(rule,body.replace("ep02_Test","ep01_Other")).directory(id));
        assertThrows(IOException.class, () -> replay(rule,body.replace("ep02_Test","ep02_bad/path")).directory(id));
    }

    @Test public void xkcdUpdatesFieldsWithoutReplacingSourceOrBook() throws Exception {
        JSONObject changed = ComicRule.strictObject(ComicRule.builtin("xkcd").bytes());
        changed.put("version",2);
        changed.getJSONObject("fields").put("title","/newName");
        RuleComicSource reader = new RuleComicSource("xkcd",parse(changed),(url,hosts,max) -> {
            assertEquals("https://xkcd.com/614/info.0.json",url);
            return bytes("{\"num\":614,\"newName\":\"Manga\",\"img\":\"https://imgs.xkcd.com/comics/book.png\"}");
        });
        ComicSource.Manga m = reader.find("614",0,"").get(0);
        assertEquals("xkcd",m.source);
        assertEquals("#614 · Manga",m.title);
        assertEquals("614",reader.directory(m.id).get(0).id);
        assertEquals(m.coverUrl,reader.pages(m.id).get(0));
        assertFalse(reader.allowsOffline());
    }

    @Test public void ndlUsesDigitalIdentifiersAndRequiresPublicDomainAndSameVolume() throws Exception {
        String xml = "<rss xmlns:rdfs='rdfs' xmlns:rdf='rdf'><channel><openSearch:totalResults>54</openSearch:totalResults>"
                + "<item><title>版画</title><link>https://ndlsearch.ndl.go.jp/books/R100000002-I000212</link>"
                + "<rdfs:seeAlso rdf:resource='https://dl.ndl.go.jp/pid/851660'/></item>"
                + "<item><title>Other</title><rdfs:seeAlso rdf:resource='https://elsewhere.example/pid/1234'/>"
                + "</item></channel></rss>";
        RuleComicSource reader = replay(ComicRule.builtin("ndl"),xml);
        ComicSource.SearchPage page = reader.findPage("北斋漫画",0,"","");
        assertEquals(1,page.items.size());
        assertEquals("851660",page.items.get(0).id);
        assertFalse(page.items.get(0).verified);
        assertEquals("1",page.next);
        String base = "https://dl.ndl.go.jp/api/iiif/851660/";
        String json = "{\"@id\":\"" + base + "manifest.json\",\"@type\":\"sc:Manifest\",\"label\":\"测试\","
                + "\"metadata\":[{\"label\":\"Access Restrictions\",\"value\":\"PDM\"}],"
                + "\"sequences\":[{\"canvases\":[{\"images\":[{\"resource\":{\"service\":{\"@id\":\""
                + base + "R0000001\"}}}]}]}]}";
        NdlComic ndl = new NdlComic(reader);
        NdlComic.Volume v = ndl.readManifest("851660",bytes(json));
        assertEquals(base+"R0000001/full/1600,/0/default.jpg", v.pages.get(0));
        assertThrows(IOException.class, () -> ndl.readManifest("851660",bytes(json.replace("PDM","RESTRICTED"))));
        assertThrows(IOException.class, () -> ndl.readManifest("851660",bytes(json.replace("851660/R","12345/R"))));
        assertThrows(IOException.class, () -> ndl.readManifest("9999",bytes(json)));
    }
}
