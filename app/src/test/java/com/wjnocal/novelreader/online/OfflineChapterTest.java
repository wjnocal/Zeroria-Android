package com.wjnocal.novelreader.online;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class OfflineChapterTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();

    private static OfflineChapter.Entry save(File dir,OfflineChapter chapter,int i,String bytes) throws Exception {
        File part=File.createTempFile("incoming",".part",dir);
        Files.write(part.toPath(),bytes.getBytes(StandardCharsets.UTF_8));
        OfflineChapter.Entry row=new OfflineChapter.Entry(OfflineChapter.digest("slot-"+i),
                OfflineChapter.hash(part),part.length(),1200,24,"jpg");
        chapter.record(i,part,row);
        chapter.pages.add(row);
        return row;
    }

    @Test public void scopeAndOrderControlResumption() throws Exception {
        List<String> links=Arrays.asList("title","first","tail");
        String id=OfflineChapter.identity("cn/standard/1",links);
        assertEquals(id,OfflineChapter.identity("cn/standard/1",links));
        for (String scope:Arrays.asList("fr/standard/1","cn/original/1","cn/standard/2"))
            assertNotEquals(id,OfflineChapter.identity(scope,links));
        assertNotEquals(id,OfflineChapter.identity("cn/standard/1",Arrays.asList("title","tail","first")));
        assertNotEquals(OfflineChapter.identity("a",Arrays.asList("a","bc")),
                OfflineChapter.identity("a",Arrays.asList("ab","c")));
    }

    @Test public void checkpointIsNotACompletedBook() throws Exception {
        File dir=tmp.newFolder();
        String link="https://images.invalid/1?temporary=private-query";
        String id=OfflineChapter.identity("cn",Collections.singletonList(link));
        OfflineChapter w=new OfflineChapter(dir,id,"credits");
        OfflineChapter.Entry row=save(dir,w,0,"test");
        assertNull(OfflineChapter.read(dir));
        assertNotNull(w.resume(null,0,row.id));
        assertNull(w.resume(null,0,OfflineChapter.digest("different")));
        assertNull(new OfflineChapter(dir,OfflineChapter.digest("other"),"").resume(null,0,row.id));
        w.verify();
        w.publish();
        OfflineChapter saved=OfflineChapter.read(dir);
        assertNotNull(saved);
        assertEquals("credits",saved.attribution);
        for (File f:Objects.requireNonNull(dir.listFiles())) {
            assertFalse(new String(Files.readAllBytes(f.toPath()),StandardCharsets.ISO_8859_1).contains("private-query"));
        }
        assertEquals(w.links(),saved.links());
        Files.write(w.file(0).toPath(),new byte[]{9,8,7,6});
        assertNull(w.resume(saved,0,row.id));
        try { saved.verify();fail(); } catch (IOException expected) { assertNotNull(expected.getMessage()); }
        try { OfflineChapter.resolve(dir,0,saved.links().get(0));fail(); } catch (IOException expected) { }
    }

    @Test public void oldIndicesRemainUntilNewPublication() throws Exception {
        File dir=tmp.newFolder();
        Files.write(new File(dir,"p0").toPath(),new byte[]{1,2,3});
        try (DataOutputStream out=new DataOutputStream(new FileOutputStream(new File(dir,"complete")))) {
            out.writeInt(1);
        }
        OfflineChapter legacy=OfflineChapter.read(dir);
        assertNotNull(legacy);
        assertTrue(legacy.legacy());
        assertEquals(Collections.singletonList("offline:0"),legacy.links());
        OfflineChapter next=new OfflineChapter(dir,OfflineChapter.digest("next"),"");
        save(dir,next,0,"replacement");
        assertEquals(legacy.links(),OfflineChapter.read(dir).links());
        next.verify();
        next.publish();
        next.prune(Collections.singleton("p0"));
        assertTrue(new File(dir,"p0").exists());
        assertEquals(next.links(),OfflineChapter.read(dir).links());
        next.prune(Collections.emptySet());
        assertFalse(new File(dir,"p0").exists());
        assertEquals(next.file(0),OfflineChapter.resolve(dir,0,next.links().get(0)));
        try {OfflineChapter.resolve(dir,0,"offline:../../unsafe");fail();} catch(IOException expected) { }
    }

    @Test public void rejectsOutOfRangeAndDamagedManifest() throws Exception {
        File dir=tmp.newFolder();
        for (int count:new int[]{-1,0,50_001,Integer.MAX_VALUE}) {
            try (DataOutputStream out=new DataOutputStream(new FileOutputStream(new File(dir,"complete")))) {
                out.writeInt(count);
            }
            assertNull(OfflineChapter.read(dir));
        }
        try {OfflineChapter.identity("scope",Collections.emptyList());fail();} catch(IOException expected){ }
        try {OfflineChapter.identity("scope",Collections.nCopies(50_001,"x"));fail();} catch(IOException expected){ }
        String hex=OfflineChapter.digest("id");
        try {new OfflineChapter.Entry(hex,hex,12,50000,50000,"png");fail();} catch(IOException expected){ }
        try {new OfflineChapter.Entry(hex,hex,12,2,3,"html");fail();} catch(IOException expected){ }
        try {new OfflineChapter.Entry(hex,hex,OfflineChapter.BYTE_LIMIT+1,2,3,"jpg");fail();} catch(IOException expected){ }
    }

    @Test public void archiveContainsEveryPagePlusRequiredCredit() throws Exception {
        File dir=tmp.newFolder();
        OfflineChapter part=new OfflineChapter(dir,OfflineChapter.digest("test"),"David Revoy · CC BY 4.0");
        save(dir,part,0,"title");
        save(dir,part,1,"tail");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        PepperArchive.writeVerified(Collections.singletonList("ep01:cn"),Collections.singletonList(part),out);
        Map<String,String> entries=new LinkedHashMap<>();
        try (ZipInputStream input=new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            ZipEntry e;
            while ((e=input.getNextEntry())!=null)
                entries.put(e.getName(),new String(input.readAllBytes(),StandardCharsets.UTF_8));
        }
        assertEquals("title",entries.get("0001-00001.jpg"));
        assertEquals("tail",entries.get("0001-00002.jpg"));
        assertTrue(entries.get("CREDITS.txt").contains(part.attribution));
        assertTrue(entries.get("CREDITS.txt").contains("ep01:cn"));
    }

    @Test public void komgaRespectsShortPagesAndFileRevisions() throws Exception {
        KomgaSource source=new KomgaSource("https://library.invalid","u","credential");
        JSONObject data=new JSONObject().put("content",new JSONArray()
                .put(new JSONObject().put("id","1").put("name","demo"))).put("totalPages",2);
        assertEquals("1",source.seriesPage(data,0).next);
        assertEquals("",source.seriesPage(data,1).next);
        assertEquals("",source.seriesPage(data.put("last",true),0).next);
        assertEquals("5",source.seriesPage(data.put("last",false),4).next);
        String a=KomgaSource.fileVersion(data.put("fileHash","alpha"));
        assertNotEquals(a,KomgaSource.fileVersion(data.put("fileHash","beta")));
        assertNotEquals(a,KomgaSource.fileVersion(data.put("fileHash","alpha").put("fileLastModified","2")));
    }

    @Test public void downloadsStopWhenTheActiveTransportIsNoLongerAllowed() {
        assertTrue(ComicOffline.networkAllowed(true,true,true));
        assertFalse(ComicOffline.networkAllowed(true,false,true));
        assertFalse(ComicOffline.networkAllowed(false,true,true));
        assertTrue(ComicOffline.networkAllowed(true,false,false));
        assertTrue(ComicOffline.networkAllowed(true,true,false));
        assertFalse(ComicOffline.networkAllowed(false,false,false));
    }

    @Test public void offlineIsExplicitlyScopedAndStorageErrorsAreActionable() throws Exception {
        assertTrue(ComicOffline.supports("komga-xyz"));
        assertTrue(ComicOffline.supports("pixiv"));
        assertTrue(ComicOffline.supports("peppercarrot"));
        for (String key:Arrays.asList(null,"mangadex","user-peppercarrot","kavita-xyz","xkcd","user-komga"))
            assertFalse(ComicOffline.supports(key));
        assertEquals("下载未授权",ComicOffline.failureMessage(new IOException("Komga HTTP 403")));
        assertEquals("请重新登录",ComicOffline.failureMessage(new IOException("HTTP 401")));
        assertEquals("访问频繁，稍后重试",ComicOffline.failureMessage(new IOException("HTTP 429")));
        ComicOffline.checkStorage(40L<<20,1);
        try {ComicOffline.checkStorage(16L<<20,1);fail();} catch(IOException expected) {
            assertEquals("存储空间不足",ComicOffline.failureMessage(expected));
        }
    }
}
