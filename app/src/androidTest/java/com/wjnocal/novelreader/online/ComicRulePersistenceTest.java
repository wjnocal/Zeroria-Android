package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.ContextWrapper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class ComicRulePersistenceTest {
    @Test public void encryptedAddressAndRollbackSurviveReopeningWithoutContactingAnySite() throws Exception {
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(app.getPackageName().endsWith(".davqa.guidecheck.preview"));
        File dir=new File(app.getCacheDir(),"rule-store-"+System.nanoTime());
        assertTrue(dir.mkdir());
        Context context=new ContextWrapper(app) {
            @Override public File getNoBackupFilesDir(){return dir;}
        };
        String url="https://feed.example/first/qa-only-catalog.json";
        Map<String,byte[]> server=new HashMap<>();
        ComicRuleCatalog.Fetch wire=(location,limit)->{
            if(!server.containsKey(location))throw new IOException("offline");
            return server.get(location);
        };
        ComicRuleStore.Files files=new ComicRuleStore.Files(context);
        try {
            server.put(url,ComicRule.template().getBytes(UTF_8));
            ComicRuleStore installed=new ComicRuleStore(files,new byte[0],wire);
            ComicRuleStore.Preview preview=installed.subscribe(url);
            assertNull(files.read());
            String key=preview.changes.get(0).key;
            installed.apply(preview,Collections.singleton(key),false);
            assertFalse(new String(files.read(),UTF_8).contains("qa-only-catalog"));
            ComicRuleStore second=new ComicRuleStore(files,new byte[0],wire);
            assertEquals("",second.problem());
            String owner=second.entry(key).owner;
            server.put(url,new JSONObject(ComicRule.template()).put("version",2)
                    .put("origin","https://mirror.example").toString().getBytes(UTF_8));
            ComicRuleStore.Preview updated=second.check(owner);
            assertTrue(updated.changes.get(0).expanded);
            assertEquals(0,ComicRuleChecks.applySafe(second,updated));
            second.apply(updated,Collections.singleton(key),false);
            ComicRuleStore third=new ComicRuleStore(files,new byte[0],wire);
            assertEquals(2,third.current(key).version);
            server.clear();
            assertThrows(IOException.class,()->third.check(owner));
            assertEquals(2,third.current(key).version);
            third.restore(third.entry(key),false);
            third.unsubscribe(owner);
            ComicRuleStore restored=new ComicRuleStore(files,new byte[0],wire);
            assertEquals(1,restored.current(key).version);
            assertTrue(restored.entry(key).paused);
            assertTrue(restored.subscriptions().isEmpty());
        } finally {
            File[] created=dir.listFiles();
            if(created!=null) for(File file:created) assertTrue(file.delete());
            assertTrue(dir.delete());
        }
    }
}
