package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static com.wjnocal.novelreader.online.ComicRuleCatalog.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class ComicRuleStoreTest {
    private static final String URL="https://feed.example/public/comics.json?edition=2";
    private static final String[] RETIRED={"xkcd","peppercarrot","ndl"};
    private static KeyPair publisher,other;
    private final Map<String,byte[]> remote=new HashMap<>();
    private final Memory db=new Memory();
    private ComicRuleStore store;
    private int requests;

    private static final class Memory implements ComicRuleStore.Backend {
        byte[] state;
        boolean fail;
        int writes,changes;
        public byte[] read(){return state;}
        public void write(byte[] data) throws IOException {
            if (fail) throw new IOException("storage full");
            state=data; writes++;
        }
        public String encrypt(String value){return pack(value.getBytes(UTF_8));}
        public String decrypt(String value){return new String(okio.ByteString.decodeBase64(value).toByteArray(),UTF_8);}
        public void changed(String key){changes++;}
    }

    @BeforeClass public static void keys() throws Exception {
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        publisher=gen.generateKeyPair(); other=gen.generateKeyPair();
    }

    @Before public void reload(){
        store=new ComicRuleStore(db,publisher.getPublic().getEncoded(),(url,limit)->{
            requests++;
            byte[] data=remote.get(url);
            if(data==null || data.length>limit) throw new IOException("connection interrupted");
            return data;
        });
    }

    private static byte[] wire(Object json){return json.toString().getBytes(UTF_8);}
    private static JSONObject rule(int version) throws Exception {
        return new JSONObject(ComicRule.template()).put("version",version);
    }

    private JSONObject sign(JSONObject rule,int rev,KeyPair key) throws Exception {
        byte[] bytes=wire(rule);
        String hash=SourceCatalog.digest(bytes);
        JSONObject row=new JSONObject().put("sha256",hash);
        for(String field:new String[]{"id","api","version","adapter"}) row.put(field,rule.get(field));
        byte[] index=wire(new JSONObject().put("kind","comics").put("revision",rev)
                .put("schema",1).put("entries",new JSONArray().put(row)));
        Signature signer=Signature.getInstance("SHA256withRSA");
        signer.initSign(key.getPrivate());
        signer.update(index);
        String signature=pack(signer.sign());
        remote.put(ROOT+"index.json",index);
        remote.put(ROOT+"index.sig",wire(signature+"\n"));
        remote.put(ROOT+"rules/"+hash+".json",bytes);
        JSONObject envelope=new JSONObject().put("kind","signedComics").put("index",pack(index))
                .put("signature",signature).put("publicKey",pack(key.getPublic().getEncoded()))
                .put("rules",new JSONObject().put(hash,pack(bytes)));
        remote.put(URL,wire(envelope));
        return envelope;
    }

    private String choose(ComicRuleStore.Preview p) throws IOException {
        assertEquals(1,p.count());
        String key=p.changes.get(0).key;
        assertEquals(1,store.apply(p,Collections.singleton(key),false));
        return key;
    }
    private void failApply(ComicRuleStore.Preview p){
        assertThrows(IOException.class,()->store.apply(p,Collections.singleton(p.changes.get(0).key),false));
    }

    @Test public void previewDoesNotInstallOrContactContentHosts() throws Exception {
        ComicRuleStore.Preview first=store.file(wire(rule(1)),null);
        assertFalse(first.signed());
        assertTrue(store.keys().isEmpty());
        assertEquals(0,requests);
        assertNull(db.state);
        String key=choose(first);
        assertTrue(key.startsWith("user-"));
        reload();
        assertEquals("",store.problem());
        assertEquals("demo",store.current(key).id);
        assertEquals(0,store.file(wire(rule(1)),null).count());
        assertEquals(1,db.writes);
        assertEquals(1,db.changes);
    }

    @Test public void oldBuiltInSlotsDoNotObscureLocalLibrariesAfterUpgrade() throws Exception {
        for(String id:RETIRED) assertNull(store.entry(id));
        String key=choose(store.file(wire(rule(1)),null));
        JSONObject saved=new JSONObject(new String(db.state,UTF_8));
        JSONArray entries=new JSONArray();
        // Earlier versions persisted all built-ins under their bare IDs before user entries.
        for(String id:RETIRED) {
            byte[] bytes=ComicRule.builtin(id).bytes();
            String hash=SourceCatalog.digest(bytes);
            entries.put(new JSONObject().put("key",id).put("owner",OFFICIAL).put("publisher","")
                    .put("signer","").put("previousSigner","").put("consent",id)
                    .put("rule",pack(bytes)).put("hash",hash).put("previous","").put("previousHash","")
                    .put("highest",1).put("highHash",hash).put("paused",false));
        }
        entries.put(saved.getJSONArray("entries").getJSONObject(0));
        db.state=wire(saved.put("entries",entries));
        reload();
        assertEquals("",store.problem());
        assertEquals(Collections.singleton(key),store.keys());
        assertTrue(store.entry(key).file());
        assertEquals("demo",store.current(key).id);
        for (String id:RETIRED) {
            assertEquals(id,store.current(id).id);
            assertThrows(IOException.class,()->store.restore(store.entry(id)));
        }
        assertEquals(key,choose(store.file(wire(rule(2)),key)));
        reload();
        assertEquals("",store.problem());
        assertEquals(Collections.singleton(key),store.keys());
        assertEquals(2,store.current(key).version);
    }

    @Test public void retiredAdaptersAndReservedOfficialIdsCannotBeReintroduced() throws Exception {
        for(String id:RETIRED) {
            assertEquals(0,store.file(ComicRule.builtin(id).bytes(),null).count());
            sign(rule(1).put("id",id),1,publisher);
            assertEquals(0,store.official().count());
        }
        assertTrue(store.keys().isEmpty());
        assertEquals(0,db.writes);
    }

    @Test public void mixedPackRetainsItsLibraryAndSkipsRetiredRules() throws Exception {
        JSONArray rows=new JSONArray();
        for (String id:RETIRED) {
            JSONObject legacy=ComicRule.strictObject(ComicRule.builtin(id).bytes());
            rows.put(legacy);
            sign(legacy,1,publisher);
            assertEquals(Collections.singletonList(id),store.subscribe(URL).unsupported);
        }
        JSONObject pack=new JSONObject().put("kind","comicPack").put("schema",1)
                .put("revision",1).put("rules",rows.put(rule(1)));
        ComicRuleStore.Preview preview=store.file(wire(pack),null);
        assertEquals(RETIRED.length,preview.unsupported.size());
        String key=choose(preview);
        reload();
        assertEquals(Collections.singleton(key),store.keys());
        assertEquals("demo",store.current(key).id);
    }

    @Test public void namesAndIdsNeverSelectAnUnrelatedSlot() throws Exception {
        JSONObject x=rule(1).put("id","xkcd");
        String local=choose(store.file(wire(x),null));
        assertTrue(local.startsWith("user-"));
        assertNull(store.entry("xkcd"));
        assertTrue(store.entry(local).file());
        remote.put(URL,wire(x));
        String sub=choose(store.subscribe(URL));
        assertNotEquals(local,sub);
        assertThrows(IOException.class,()->store.file(wire(x),sub));
        assertThrows(IOException.class,()->store.file(wire(x),"xkcd"));
        assertThrows(IOException.class,()->store.file(wire(rule(2)),local));
        String another=choose(store.file(wire(x.put("version",2)),null));
        assertNotEquals(another,local);
        assertEquals(1,store.current(local).version);
        assertEquals(local,choose(store.file(wire(x),local)));
        assertEquals(1,store.current(sub).version);
    }

    @Test public void rollbackKeepsHighWaterMarkAndPausesAutomaticReplacement() throws Exception {
        sign(rule(1),1,publisher);
        assertEquals(0,ComicRuleChecks.applySafe(store,store.official()));
        String key=choose(store.official());
        assertEquals("catalog-demo",key);
        assertTrue(store.entry(key).official());
        sign(rule(2),2,publisher);
        assertEquals(1,ComicRuleChecks.applySafe(store,store.official()));
        assertEquals(2,store.current(key).version);
        ComicRuleStore.Entry old=store.entry(key);
        store.restore(old);
        assertThrows(IOException.class,()->store.restore(old));
        reload();
        assertTrue(store.entry(key).paused);
        assertEquals(1,store.current(key).version);
        assertEquals(0,ComicRuleChecks.applySafe(store,store.official()));
        sign(rule(2).put("probePath","/replaced"),3,publisher);
        assertEquals(0,store.official().count());
        sign(rule(3),4,publisher);
        assertEquals(key,choose(store.official()));
        assertFalse(store.entry(key).paused);
        sign(rule(2),2,publisher);
        assertThrows(IOException.class,store::official);
    }

    @Test public void badSignatureDigestAndTruncationLeaveInstalledStateUntouched() throws Exception {
        sign(rule(2),2,publisher);
        String key=choose(store.official());
        sign(rule(3),3,other);
        int before=requests;
        assertThrows(IOException.class,store::official);
        assertEquals(before+2,requests);
        sign(rule(3),3,publisher);
        String path=ROOT+"rules/"+SourceCatalog.digest(wire(rule(3)))+".json";
        remote.put(path,wire(rule(99)));
        assertThrows(IOException.class,store::official);
        remote.remove(path);
        assertThrows(IOException.class,store::official);
        assertEquals(2,store.current(key).version);
        assertEquals(1,db.writes);
    }

    @Test public void pinSignatureEvenAfterUnsubscribeAndNeverTreatABadSignatureAsUnsigned() throws Exception {
        JSONObject envelope=sign(rule(1),1,publisher);
        ComicRuleStore.Preview initial=store.subscribe(URL);
        assertTrue(initial.signed());
        assertFalse(initial.changes.get(0).automatic);
        String key=choose(initial);
        String owner=store.entry(key).owner;
        assertFalse(new String(db.state,UTF_8).contains("edition=2"));
        assertThrows(IOException.class,()->store.file(wire(envelope.put("signature","AA==")),null));
        remote.put(URL,wire(rule(2)));
        assertThrows(IOException.class,()->store.check(owner));
        sign(rule(2),2,other);
        assertThrows(IOException.class,()->store.check(owner));
        store.unsubscribe(owner);
        assertTrue(store.subscriptions().isEmpty());
        assertThrows(IOException.class,()->store.check(owner));
        assertThrows(IOException.class,()->store.subscribe(URL));
        sign(rule(1),1,publisher);
        ComicRuleStore.Preview add=store.subscribe(URL);
        assertTrue(add.adding);
        assertEquals(0,store.apply(add,Collections.emptySet(),false));
        reload();
        assertTrue(store.subscribed(owner));
        assertEquals(key,store.check(owner).changes.get(0).key);
        assertEquals(Collections.singleton(key),store.keys());
    }

    @Test public void automaticSubsetCannotAcquireAnAdditionalHostOrChangeIdentifiers() throws Exception {
        sign(rule(1),1,publisher);
        String key=choose(store.subscribe(URL)),owner=store.entry(key).owner;
        sign(rule(2),2,publisher);
        assertEquals(1,ComicRuleChecks.applySafe(store,store.check(owner)));
        JSONObject third=rule(3);
        third.getJSONArray("imageHosts").put("extra.example");
        sign(third,3,publisher);
        ComicRuleStore.Preview change=store.check(owner);
        assertTrue(change.changes.get(0).expanded);
        assertEquals(0,ComicRuleChecks.applySafe(store,change));
        assertThrows(IOException.class,()->store.apply(change,Collections.singleton(key),true));
        assertEquals(2,store.current(key).version);
        assertEquals(key,choose(change));
        sign(rule(4).put("origin","https://other.example"),4,publisher);
        assertFalse(store.check(owner).changes.get(0).automatic);
        sign(rule(4).put("idSchema","v2"),5,publisher);
        assertEquals(0,store.check(owner).count());
    }

    @Test public void unsignedFeedAlwaysManualAndRevisionIsImmutable() throws Exception {
        remote.put(URL,wire(rule(1)));
        String key=choose(store.subscribe(URL));
        remote.put(URL,wire(rule(1).put("origin","https://other.example")));
        assertThrows(IOException.class,()->store.check(store.entry(key).owner));
        remote.put(URL,wire(rule(2)));
        ComicRuleStore.Preview p=store.check(store.entry(key).owner);
        assertEquals(0,ComicRuleChecks.applySafe(store,p));
        assertEquals(key,choose(p));
    }

    @Test public void invalidOrStaleChoiceAndFailedCommitCannotPartiallyWrite() throws Exception {
        String key=choose(store.file(wire(rule(1)),null));
        ComicRuleStore.Preview p=store.file(wire(rule(2)),key);
        db.fail=true;
        failApply(p);
        assertEquals(1,store.current(key).version);
        db.fail=false;
        assertThrows(IOException.class,()->store.apply(p,Collections.singleton("elsewhere"),false));
        choose(store.file(wire(rule(1).put("id","other")),null));
        failApply(p);
        reload();
        assertEquals(1,store.current(key).version);
        assertEquals(2,db.writes);
    }

    @Test public void addingAnImageHostKeepsTheLocalBindingButRequiresFreshConsent() throws Exception {
        String key=choose(store.file(wire(rule(1)),null));
        ComicRuleStore.Entry original=store.entry(key);
        JSONObject next=rule(2);
        next.getJSONArray("imageHosts").put("new-images.example");
        ComicRuleStore.Preview preview=store.file(wire(next),key);
        assertTrue(preview.changes.get(0).expanded);
        assertFalse(preview.changes.get(0).automatic);
        assertEquals(key,choose(preview));
        reload();
        ComicRuleStore.Entry updated=store.entry(key);
        assertTrue(updated.file());
        assertEquals(original.rule.identity(),updated.rule.identity());
        assertNotEquals(original.consent,updated.consent);
        assertTrue(updated.rule.imageHosts.contains("new-images.example"));
        store.restore(updated);
        assertFalse(store.current(key).imageHosts.contains("new-images.example"));
        assertNotEquals(updated.consent,store.entry(key).consent);
    }

    @Test public void changedOriginAndRollbackInvalidateAggregateApprovalAndKeepSignerHistory() throws Exception {
        String key=choose(store.file(wire(rule(1)),null));
        ComicRuleStore.Entry plain=store.entry(key);
        JSONObject signed=sign(rule(2).put("origin","https://updated.example"),2,publisher);
        choose(store.file(wire(signed),key));
        ComicRuleStore.Entry update=store.entry(key);
        assertNotEquals(plain.consent,update.consent);
        assertTrue(update.badge().contains("有签名"));
        store.restore(update);
        reload();
        ComicRuleStore.Entry restored=store.entry(key);
        assertNotEquals(update.consent,restored.consent);
        assertNotEquals(plain.consent,restored.consent);
        assertTrue(restored.badge().contains("未签名"));
        assertEquals(0,store.file(wire(rule(3)),key).count());
        assertEquals(1,store.file(wire(signed),key).count());
    }

    @Test public void installedAndSubscribedSourcesAreProtectedFromAccidentalRemoval() throws Exception {
        sign(rule(1),1,publisher);
        String official=choose(store.official());
        remote.put(URL,wire(rule(1)));
        String key=choose(store.subscribe(URL));
        ComicRuleStore.Entry old=store.entry(key);
        assertThrows(IOException.class,()->store.removeUnused(old));
        assertThrows(IOException.class,()->store.removeUnused(store.entry(official)));
        store.unsubscribe(old.owner);
        assertNotNull(store.current(key));
        store.removeUnused(old);
        reload();
        assertNull(store.current(key));
        assertTrue(store.subscriptions().isEmpty());
        assertNotEquals(key,choose(store.subscribe(URL)));
    }

    @Test public void malformedStateAndUnsupportedPackagesAreNonDestructive() throws Exception {
        sign(rule(3).put("api",2),3,publisher);
        assertEquals(1,store.official().unsupported.size());
        assertEquals(2,requests);
        JSONObject pack=new JSONObject().put("kind","comicPack").put("schema",1)
                .put("revision",1).put("rules",new JSONArray().put(rule(1)).put(rule(2)));
        assertThrows(IOException.class,()->store.file(wire(pack),null));
        pack.put("rules",new JSONArray().put(rule(1)).put(rule(1).put("id","sample")));
        ComicRuleStore.Preview preview=store.file(wire(pack),null);
        assertEquals(2,preview.count());
        store.apply(preview,Collections.singleton(preview.changes.get(1).key),false);
        assertEquals(Collections.singleton(preview.changes.get(1).key),store.keys());
        db.state=wire("{bad");
        reload();
        assertFalse(store.problem().isEmpty());
        failApply(store.file(wire(rule(2)),null));
        assertEquals("{bad",new String(db.state,UTF_8));
    }
}
