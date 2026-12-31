package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class SourceRuleStoreTest {
    private static KeyPair key;
    private static final Path ASSETS = Path.of("src/main/assets");
    private final Map<String,byte[]> files = new HashMap<>(), network = new HashMap<>();
    private boolean interrupt, primaryOffline;
    private byte[] base, defaults;
    private SourceCatalog bundled;
    private int nextRevision;
    private JSONObject index;
    private SourceRuleStore store;

    @BeforeClass public static void setup() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        key = generator.generateKeyPair();
    }

    private final SourceRuleStore.Storage disk = new SourceRuleStore.Storage() {
        @Override public byte[] read(String name, int limit) { return files.get(name); }
        @Override public void write(String name, byte[] data) throws IOException {
            if (interrupt && name.equals("current")) throw new IOException("interrupted");
            files.put(name, data);
        }
        @Override public void prune(Set<String> keep) { files.keySet().retainAll(keep); }
    };

    private SourceRuleStore reopen() throws Exception {
        return new SourceRuleStore(base, defaults, key.getPublic().getEncoded(), disk, (path, max, alternate) -> {
            if (primaryOffline && !alternate) throw new IOException("first endpoint unavailable");
            if (!network.containsKey(path)) throw new IOException("offline");
            return network.get(path);
        });
    }

    @Before public void init() throws Exception {
        base = Files.readAllBytes(ASSETS.resolve("source_versions.json"));
        defaults = Files.readAllBytes(ASSETS.resolve("online_sources.json"));
        bundled = SourceCatalog.bundled(base);
        nextRevision = bundled.revision + 1;
        index = new JSONObject(new String(base, UTF_8)).put("revision", nextRevision);
        change("d8zw", "d8zw", nextVersion("d8zw"), SourceCatalog.API);
        change("shuhaige", "shuhaige", nextVersion("shuhaige"), SourceCatalog.API);
        sign();
        store = reopen();
    }

    private int originalVersion(String id) { return bundled.entries.get(id).version; }
    private int nextVersion(String id) { return originalVersion(id) + 1; }

    private JSONObject entry(String id) throws Exception {
        JSONArray rows = index.getJSONArray("novels");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (id.equals(row.getString("id"))) return row;
        }
        JSONObject row = new JSONObject().put("id", id);
        rows.put(row);
        return row;
    }

    private void change(String original, String id, int version, int api) throws Exception {
        JSONArray rules = new JSONArray(new String(defaults, UTF_8));
        for (int i = 0; i < rules.length(); i++) {
            JSONObject rule = rules.getJSONObject(i);
            if (!rule.getString("id").equals(original)) continue;
            rule.put("id", id).put("comment", "revision " + version);
            if (!id.equals(original)) {
                rule.put("name", "新增测试站");
                rule.put("baseUrl","https://books.zeroria.org/");
                rule.getJSONObject("search").put("url","https://books.zeroria.org/search?q=%s");
                rule.getJSONObject("toc").put("url","https://books.zeroria.org/%s/index_1.html");
                rule.getJSONObject("book").put("url","https://books\\.zeroria\\.org/([0-9]+)");
            }
            byte[] raw = new JSONObject().put("api",api).put("version",version)
                    .put("rule",rule).toString().getBytes(UTF_8);
            network.put("novels/"+id+".json",raw);
            entry(id).put("name",rule.getString("name")).put("api",api).put("version",version)
                    .put("sha256",SourceCatalog.digest(raw));
            return;
        }
        fail("Missing test source");
    }

    private void sign() throws Exception {
        sign(index.toString().getBytes(UTF_8));
    }

    private void sign(byte[] raw) throws Exception {
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key.getPrivate());
        signer.update(raw);
        network.put("index.json",raw);
        network.put("index.sig",Base64.getEncoder().encode(signer.sign()));
    }

    private int version(String id) {return store.state().active.get(id).entry.version;}

    // Simulate a new APK that ships the exact rules and catalog previously offered online.
    // The old APK instance and its persisted user selections remain intact until reopen().
    private void bundleCurrentRelease() throws Exception {
        base = network.get("index.json");
        JSONArray rules = new JSONArray(new String(defaults, UTF_8));
        for (int i = 0; i < rules.length(); i++) {
            String id = rules.getJSONObject(i).getString("id");
            byte[] raw = network.get("novels/" + id + ".json");
            if (raw != null) rules.put(i, new JSONObject(new String(raw, UTF_8)).getJSONObject("rule"));
        }
        defaults = rules.toString().getBytes(UTF_8);
    }

    @Test public void manualCheckComparesAnUnchangedSignedRawResponseWithContents() throws Exception {
        Map<String, byte[]> latest = new HashMap<>(network);
        sign(base);
        int[] alternatives = {0};
        SourceRuleStore temp = new SourceRuleStore(base, defaults, key.getPublic().getEncoded(), disk, (path, max, alt) -> {
            if (alt) alternatives[0]++;
            return (alt ? latest : network).get(path);
        });
        temp.check(10);
        assertEquals(0, alternatives[0]);
        assertEquals(bundled.revision, temp.state().remote.revision);
        temp.check(20, true);
        assertEquals(2, alternatives[0]);
        assertEquals(nextRevision, temp.state().remote.revision);
        assertEquals(20, temp.state().checkedAt);
        assertEquals(nextRevision, reopen().state().remote.revision);
        assertEquals(originalVersion("d8zw"), temp.state().active.get("d8zw").entry.version);
    }

    @Test public void manualCheckDoesNotRequestAnotherCopyAfterAFreshSignedResponse() throws Exception {
        SourceRuleStore temp = new SourceRuleStore(base, defaults, key.getPublic().getEncoded(), disk,
                (path, max, alternate) -> {
                    assertFalse("fresh catalog should not spend the API quota", alternate);
                    return network.get(path);
                });
        temp.check(10, true);
        assertEquals(nextRevision, temp.state().remote.revision);
        assertEquals(originalVersion("shuhaige"), temp.state().active.get("shuhaige").entry.version);
    }

    @Test public void manualCheckRejectsUnverifiedNewerCopyAndKeepsTheTrustedFloor() throws Exception {
        store.check(5);
        Map<String, byte[]> raw = new HashMap<>(network);
        index.put("revision", nextRevision + 1);
        sign();
        network.put("index.sig", raw.get("index.sig"));
        SourceRuleStore temp = new SourceRuleStore(base, defaults, key.getPublic().getEncoded(), disk,
                (path, max, alternate) -> (alternate ? network : raw).get(path));
        temp.check(30, true);
        assertEquals(nextRevision, temp.state().remote.revision);
        assertEquals(nextRevision, reopen().state().remote.revision);
        assertEquals(originalVersion("d8zw"), temp.state().active.get("d8zw").entry.version);
    }

    @Test public void knownPendingUpdateDoesNotMaskANewerRevisionOnManualCheck() throws Exception {
        store.check(1);
        assertTrue(store.state().newer(store.state().remote.entries.get("d8zw")));
        Map<String, byte[]> stale = new HashMap<>(network);
        index.put("revision", nextRevision + 1);
        sign();
        SourceRuleStore temp = new SourceRuleStore(base, defaults, key.getPublic().getEncoded(), disk,
                (path, max, alt) -> (alt ? network : stale).get(path));
        temp.check(2, true);
        assertEquals(nextRevision + 1, temp.state().remote.revision);
        assertEquals(originalVersion("d8zw"), temp.state().active.get("d8zw").entry.version);
    }

    @Test public void manualCheckKeepsVerifiedCurrentRulesWhenAlternateIsBadOrStale() throws Exception {
        store.check(5);
        store.install(null, false);
        Map<String, byte[]> good = new HashMap<>(network);
        sign(base);
        for (int mode : new int[]{0, 1, 2}) {
            SourceRuleStore temp = new SourceRuleStore(base, defaults, key.getPublic().getEncoded(), disk,
                    (path, max, alternate) -> {
                        if (!alternate) return good.get(path);
                        if (mode == 0) throw new IOException("quota");
                        if (mode == 1 && path.endsWith(".sig")) return new byte[]{0};
                        return network.get(path);
                    });
            temp.check(10 + mode, true);
            assertEquals(nextRevision, temp.state().remote.revision);
            assertEquals(nextVersion("d8zw"), temp.state().active.get("d8zw").entry.version);
        }
        assertThrows(IOException.class, () -> reopen().check(40, true));
    }

    @Test public void bundledMatchesCatalogAndModelsAreNotShared() throws Exception {
        assertEquals(32,store.sources().size());
        for (OnlineBookSource source : store.sources()) {
            assertEquals(originalVersion(source.id), source.ruleVersion);
            assertFalse(source.downloadedRule);
        }
        assertEquals(1, version("fanqie"));
        OnlineBookSource model = store.sources().get(0);
        model.name = "do not persist";
        assertNotEquals(model.name,store.sources().get(0).name);
        assertEquals(originalVersion("d8zw"), version("d8zw"));
    }

    @Test public void currentSignedCatalogDoesNotReinstallBundledSources() throws Exception {
        sign(base);
        store.check(123);
        for (SourceCatalog.Entry entry : store.state().remote.entries.values()) {
            assertFalse(entry.id, store.state().newer(entry));
        }
        store.install(null, false);
        assertFalse(store.state().hasOverrides());
        assertNull(store.state().previous);
        assertEquals(123, reopen().state().checkedAt);
    }

    @Test public void appUpgradeRemovesRollbackWhenBothGenerationsBecomeBundled() throws Exception {
        store.check(10);
        store.install("d8zw", false);
        store.install(null, false);
        assertNotNull(store.state().previous);
        assertTrue(store.state().hasOverrides());
        bundleCurrentRelease();
        store = reopen();
        assertEquals("", store.recoveryMessage());
        assertEquals(10, store.state().checkedAt);
        assertEquals(nextVersion("shuhaige"), version("shuhaige"));
        assertEquals(nextVersion("d8zw"), version("d8zw"));
        assertFalse(store.state().hasOverrides());
        assertNull(store.state().previous);
        assertThrows(IOException.class, store::rollback);
    }

    @Test public void appUpgradeKeepsRollbackWhenOneRuleIsStillNewer() throws Exception {
        store.check(10);
        store.install(null, false);
        bundleCurrentRelease();
        index.put("revision", nextRevision + 1);
        change("d8zw", "d8zw", nextVersion("d8zw") + 1, SourceCatalog.API);
        sign();
        store.check(20);
        store.install("d8zw", false);
        store = reopen();
        assertEquals("", store.recoveryMessage());
        assertEquals(nextVersion("d8zw") + 1, version("d8zw"));
        assertTrue(store.state().hasOverrides());
        assertNotNull(store.state().previous);
        store.rollback();
        store = reopen();
        assertEquals(nextVersion("d8zw"), version("d8zw"));
        assertEquals(nextVersion("shuhaige"), version("shuhaige"));
        assertFalse(store.state().hasOverrides());
        assertNull(store.state().previous);
    }

    @Test public void perSourceThenAllSurviveRestartAndRollback() throws Exception {
        primaryOffline = true;
        store.check(1234);
        store.install("d8zw",false);
        assertEquals(nextVersion("d8zw"), version("d8zw"));
        assertEquals(originalVersion("shuhaige"), version("shuhaige"));
        assertEquals("revision " + nextVersion("d8zw"), store.sources().stream().filter(s->s.id.equals("d8zw")).findFirst().get().comment);
        network.remove("novels/d8zw.json");
        store.install(null,false);
        network.clear();
        store = reopen();
        assertEquals(1234,store.state().checkedAt);
        assertEquals(nextVersion("shuhaige"), version("shuhaige"));
        store.rollback();
        store = reopen();
        assertEquals(nextVersion("d8zw"), version("d8zw"));
        assertEquals(originalVersion("shuhaige"), version("shuhaige"));
        store.reset();
        assertFalse(reopen().state().hasOverrides());
        assertThrows(IOException.class,store::rollback);
    }

    @Test public void interruptedPointerWriteLeavesOriginalOnDisk() throws Exception {
        store.check(99);
        interrupt = true;
        assertThrows(IOException.class,()->store.install(null,false));
        assertFalse(store.state().hasOverrides());
        assertFalse(reopen().state().hasOverrides());
    }

    @Test public void badPayloadAbortsEntireBatchAndKeepsEarlierSelection() throws Exception {
        store.check(10);
        network.put("novels/d8zw.json",new byte[]{0});
        assertThrows(IOException.class,()->store.install(null,false));
        assertEquals(originalVersion("shuhaige"), version("shuhaige"));
        assertFalse(reopen().state().hasOverrides());
        store.install("shuhaige",false);
        assertThrows(IOException.class,()->store.install("d8zw",false));
        assertEquals(nextVersion("shuhaige"), version("shuhaige"));
    }

    @Test public void diskDamageRevertsToLastVerifiedGenerationThenBuiltins() throws Exception {
        store.check(1);
        store.install("d8zw",false);
        store.install(null,false);
        files.put("rule-"+entry("shuhaige").getString("sha256"),new byte[]{0});
        store = reopen();
        assertFalse(store.recoveryMessage().isEmpty());
        assertEquals(nextVersion("d8zw"), version("d8zw"));
        assertEquals(originalVersion("shuhaige"), version("shuhaige"));
        files.put("rule-"+entry("d8zw").getString("sha256"),new byte[]{0});
        assertFalse(reopen().state().hasOverrides());
        files.put("current",new byte[]{1});
        assertFalse(reopen().state().hasOverrides());
    }

    @Test public void alteredCatalogSignatureAndCorruptCachedProofAreRejected() throws Exception {
        network.get("index.json")[5] ^= 1;
        assertThrows(IOException.class,()->store.check(1));
        assertEquals(0,store.state().checkedAt);
        sign();
        store.check(2);
        store.install(null,false);
        files.put("sig-"+store.state().remote.hash,new byte[]{1});
        store = reopen();
        assertFalse(store.state().hasOverrides());
        assertNull(store.state().remote);
        assertFalse(store.recoveryMessage().isEmpty());
    }

    @Test public void newerBundledRulesNeverPersistAnOlderFeedOrHideConflicts() throws Exception {
        JSONObject older = new JSONObject(new String(base, UTF_8)).put("revision", bundled.revision - 1);
        sign(older.toString().getBytes(UTF_8));
        store.check(500);
        assertNull(store.state().remote);
        assertEquals(500, store.state().checkedAt);
        assertFalse(store.state().hasOverrides());
        assertTrue(files.isEmpty());
        primaryOffline = true;
        assertThrows(IOException.class, () -> store.check(501));
        primaryOffline = false;
        older.getJSONArray("novels").getJSONObject(0).put("sha256", "a".repeat(64));
        sign(older.toString().getBytes(UTF_8));
        assertThrows(IOException.class, () -> store.check(502));
        assertEquals(500, store.state().checkedAt);
        sign();
        store.check(503);
        assertEquals(nextRevision, store.state().remote.revision);
    }

    @Test public void rollbackAndResetDoNotLowerCatalogFloor() throws Exception {
        store.check(22);
        store.install(null,false);
        store.rollback();
        store.reset();
        store = reopen();
        // The signed old base is valid on its own, but below the remembered floor.
        sign(base);
        assertThrows(IOException.class,()->store.check(23));
        // Same valid metadata, different signed bytes at the same revision.
        sign((index.toString() + "\n").getBytes(UTF_8));
        assertThrows(IOException.class,()->store.check(24));
        index.put("revision", nextRevision + 1);
        entry("d8zw").put("sha256","a".repeat(64));
        sign();
        assertThrows(IOException.class,()->store.check(25));
        assertEquals(22,store.state().checkedAt);
    }

    @Test public void corruptPointerCannotPinRevisionOrDiscardSignedFloor() throws Exception {
        store.check(100);
        store.install(null,false);
        JSONObject pointer = new JSONObject(new String(files.get("current"), UTF_8));
        pointer.put("revision", Integer.MAX_VALUE);
        files.put("current",pointer.toString().getBytes(UTF_8));
        store = reopen();
        assertEquals(0, store.state().checkedAt);
        store.check(200);
        pointer.put("catalog","0".repeat(64));
        files.put("current",pointer.toString().getBytes(UTF_8));
        store = reopen();
        assertEquals(nextVersion("d8zw"), version("d8zw"));
        assertEquals(nextRevision, store.state().remote.revision);
        assertEquals(0,store.state().checkedAt);
        store.reset();
        store = reopen();
        sign((index.toString() + "\n").getBytes(UTF_8));
        assertThrows(IOException.class,()->store.check(300));
        sign();
        store.check(400);
        assertEquals(400,store.state().checkedAt);
    }

    @Test public void damagedPointerWithoutInstalledChangesCanRefetchAfterReset() throws Exception {
        store.check(100);
        JSONObject pointer = new JSONObject(new String(files.get("current"), UTF_8));
        pointer.put("catalog","0".repeat(64)).put("revision",Integer.MAX_VALUE);
        files.put("current",pointer.toString().getBytes(UTF_8));
        store = reopen();
        assertNull(store.state().remote);
        store.reset();
        store = reopen();
        store.check(200);
        store.install(null,false);
        assertEquals(nextVersion("d8zw"), version("d8zw"));
    }

    @Test public void newerApiIsSkippedWithoutLosingSupportedUpdates() throws Exception {
        change("shuhaige", "shuhaige", nextVersion("shuhaige"), SourceCatalog.API + 1);
        sign();
        store.check(1);
        assertThrows(IOException.class,()->store.install("shuhaige",false));
        store.install(null,false);
        assertEquals(originalVersion("shuhaige"), version("shuhaige"));
        assertEquals(nextVersion("d8zw"), version("d8zw"));
    }

    @Test public void unknownSourceRequiresManualSelection() throws Exception {
        change("d8zw","newsite",1,1);
        sign();
        store.check(1);
        store.install(null,true);
        assertFalse(store.state().active.containsKey("newsite"));
        store.install("newsite",false);
        assertTrue(reopen().state().active.containsKey("newsite"));
        store.rollback();
        assertEquals(32,store.sources().size());
    }

    @Test public void duplicateAndInvalidIdsAndReservedOverridesFailClosed() throws Exception {
        JSONArray rows = index.getJSONArray("novels");
        rows.put(entry("shuhaige"));
        sign();
        assertThrows(IOException.class,()->store.check(0));
        rows.remove(rows.length() - 1);
        JSONObject ordinary = entry("d8zw");
        ordinary.put("id","../bad");
        sign();
        assertThrows(IOException.class,()->store.check(0));
        ordinary.put("id","d8zw");
        // Keep version/API valid so this exercises the reserved digest check.
        change("fanqie","fanqie",1,1);
        sign();
        assertThrows(IOException.class,()->store.check(0));
    }

    @Test public void rejectUnknownFieldsAndReservedVersionEvenWithKnownHash() throws Exception {
        entry("fanqie").put("version",2);
        sign();
        assertThrows(IOException.class,()->store.check(1));
        entry("fanqie").put("version",1);
        entry("d8zw").put("extra",true);
        sign();
        assertThrows(IOException.class,()->store.check(2));
        entry("d8zw").remove("extra");
        index.put("extra", true);
        sign();
        assertThrows(IOException.class,()->store.check(3));
    }

    @Test public void sizesAndEncodingAreBoundedBeforeParsing() throws Exception {
        assertThrows(IOException.class,()->SourceCatalog.read(new ByteArrayInputStream(new byte[1025]),1024));
        assertArrayEquals(new byte[1024],SourceCatalog.read(new ByteArrayInputStream(new byte[1024]),1024));
        assertThrows(IOException.class,()->SourceCatalog.utf8(new byte[]{(byte)255}));
        assertThrows(IOException.class,()->SourceCatalog.bundled(Arrays.copyOf(base,SourceCatalog.MAX_INDEX+1)));
    }
}
