package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.wjnocal.novelreader.online.SourceCatalog.*;

/**
 * Only the pointer file is mutable. Objects are addressed by their signed hashes.
 * Readers always see a complete generation, even during a batch or interrupted write.
 */
final class SourceRuleStore {
    interface Storage {
        byte[] read(String key, int limit) throws IOException;
        void write(String key, byte[] data) throws IOException;
        void prune(Set<String> keep);
    }

    interface Remote {
        byte[] fetch(String path, int limit, boolean alternate) throws IOException;
    }

    static final class Rule {
        final Entry entry;
        final String json;
        final String catalogHash;
        final String comment;

        Rule(Entry entry, String json, String catalogHash) throws JSONException {
            this.entry = entry;
            this.json = json;
            this.catalogHash = catalogHash;
            comment = new JSONObject(json).optString("comment");
        }
    }

    static final class State {
        final Map<String, Rule> active, previous;
        final SourceCatalog remote;
        final long checkedAt;

        State(Map<String, Rule> active, Map<String, Rule> previous, SourceCatalog remote, long checkedAt) {
            this.active = Collections.unmodifiableMap(active);
            this.previous = previous == null ? null : Collections.unmodifiableMap(previous);
            this.remote = remote;
            this.checkedAt = checkedAt;
        }

        boolean newer(Entry item) {
            Rule old = active.get(item.id);
            return !item.reserved() && (old == null || old.entry.version < item.version);
        }

        boolean hasOverrides() {
            for (Rule rule : active.values()) if (rule.catalogHash != null) return true;
            return false;
        }
    }

    private static final String POINTER = "current";
    private final SourceCatalog base;
    private final Map<String, Rule> builtins = new LinkedHashMap<>();
    private final byte[] key;
    private final Storage disk;
    private final Remote remote;
    private volatile State state;
    private String recovery = "";

    SourceRuleStore(byte[] versions, byte[] rules, byte[] key, Storage disk, Remote remote) throws IOException {
        this.base = SourceCatalog.bundled(versions);
        this.key = key;
        this.disk = disk;
        this.remote = remote;
        try {
            JSONArray defaults = new JSONArray(utf8(rules));
            for (int i = 0; i < defaults.length(); i++) {
                JSONObject rule = defaults.getJSONObject(i);
                String id = rule.getString("id");
                Entry entry = base.entries.get(id);
                if (entry == null || builtins.containsKey(id) || !entry.name.equals(rule.getString("name")))
                    throw new IOException("内置书源与清单不匹配");
                SourceRuleValidator.validateProfile(rule, id, entry.api);
                builtins.put(id, new Rule(entry, rule.toString(), null));
            }
            if (builtins.size() != base.entries.size()) throw new IOException("内置书源不完整");
        } catch (JSONException e) {
            throw new IOException("内置书源读取失败", e);
        }
        state = new State(builtins, null, null, 0);
        try {
            restore();
        } catch (IOException | JSONException | RuntimeException damaged) {
            recovery = "本地更新记录不可用，已使用内置书源";
        }
    }

    State state() { return state; }
    String recoveryMessage() { return recovery; }

    List<OnlineBookSource> sources() throws JSONException {
        // Parser models are mutable. Never share a model between downloads or with the settings screen.
        List<OnlineBookSource> result = new ArrayList<>();
        for (Rule rule : state.active.values()) {
            OnlineBookSource source = OnlineSourceRepository.parseSource(new JSONObject(rule.json));
            source.ruleVersion = rule.entry.version;
            source.downloadedRule = rule.catalogHash != null;
            result.add(source);
        }
        return result;
    }

    private void restore() throws IOException, JSONException {
        byte[] bytes = disk.read(POINTER, MAX_INDEX);
        if (bytes == null) return;
        JSONObject data = new JSONObject(utf8(bytes));
        String hash = data.optString("catalog");
        Map<String, SourceCatalog> verified = new HashMap<>();
        SourceCatalog latest = null;
        // The pointer is mutable local state. Only a signed catalog can set the
        // minimum acceptable revision, even when the pointer is valid JSON.
        try {
            SourceCatalog stored = proof(hash, verified);
            if (stored.revision >= base.revision) {
                stored.requireSuccessorOf(base);
                latest = stored;
            }
        } catch (IOException ignored) {
            recovery = "本地书源目录需重新检查";
        }
        Map<String, Rule> prior = null;
        if (data.has("previous")) {
            try {
                prior = load(data.getJSONObject("previous"), verified);
            } catch (IOException | JSONException | RuntimeException ignored) {
                recovery = "上一版书源已损坏，无法回退";
            }
        }
        Map<String, Rule> current;
        try {
            current = load(data.getJSONObject("active"), verified);
        } catch (IOException | JSONException | RuntimeException damaged) {
            current = prior != null ? prior : builtins;
            recovery = prior != null ? "更新文件损坏，已回退到上一版" : "更新文件损坏，已恢复内置书源";
            prior = null;
        }
        // Surviving active or rollback records may still identify the latest
        // signed catalog if just the pointer's catalog field was damaged.
        for (SourceCatalog known : verified.values()) {
            if (known.revision <= (latest == null ? base.revision : latest.revision)) continue;
            try {
                known.requireSuccessorOf(base);
                latest = known;
            } catch (IOException ignored) {
                // A catalog incompatible with this APK is never a trusted floor.
            }
        }
        boolean fresh = latest != null && latest.hash.equals(hash)
                && latest.revision == data.optInt("revision");
        // An APK upgrade can replace the overrides in both generations with the same built-ins.
        if (prior != null && sameRules(current, prior)) prior = null;
        state = new State(current, prior, latest, fresh ? data.optLong("checkedAt") : 0);
    }

    private static boolean sameRules(Map<String, Rule> current, Map<String, Rule> previous) {
        if (current.size() != previous.size()) return false;
        for (Rule rule : current.values()) {
            Rule old = previous.get(rule.entry.id);
            if (old == null || old.entry.version != rule.entry.version
                    || !old.entry.sha.equals(rule.entry.sha)) return false;
        }
        return true;
    }

    private SourceCatalog proof(String hash, Map<String, SourceCatalog> cache) throws IOException {
        if (!validHash(hash)) throw new IOException("书源目录标识错误");
        SourceCatalog hit = cache.get(hash);
        if (hit != null) return hit;
        byte[] raw = disk.read("index-" + hash, MAX_INDEX);
        byte[] signature = disk.read("sig-" + hash, MAX_SIGNATURE);
        if (raw == null || signature == null || !digest(raw).equals(hash)) throw new IOException("书源目录不完整");
        SourceCatalog catalog = verified(raw, signature, key);
        cache.put(hash, catalog);
        return catalog;
    }

    private Map<String, Rule> load(JSONObject references, Map<String, SourceCatalog> cache)
            throws IOException, JSONException {
        Map<String, Rule> result = new LinkedHashMap<>(builtins);
        if (references.length() > 128) throw new IOException("书源数量异常");
        Iterator<String> ids = references.keys();
        while (ids.hasNext()) {
            String id = ids.next();
            String hash = references.getString(id);
            Entry entry = proof(hash, cache).entries.get(id);
            if (entry == null || entry.reserved()) throw new IOException("无效的书源引用");
            Rule bundled = builtins.get(id);
            if (bundled != null && entry.version <= bundled.entry.version) continue;
            byte[] raw = disk.read("rule-" + entry.sha, MAX_RULE);
            if (raw == null) throw new IOException("书源文件缺失");
            result.put(id, new Rule(entry, entry.validate(raw), hash));
        }
        return result;
    }

    private static JSONObject references(Map<String, Rule> rules, Set<String> keep) throws JSONException {
        JSONObject refs = new JSONObject();
        for (Rule rule : rules.values()) {
            if (rule.catalogHash == null) continue;
            refs.put(rule.entry.id, rule.catalogHash);
            keep.add("index-" + rule.catalogHash);
            keep.add("sig-" + rule.catalogHash);
            keep.add("rule-" + rule.entry.sha);
        }
        return refs;
    }

    private void commit(State next) throws IOException {
        Set<String> keep = new HashSet<>();
        keep.add(POINTER);
        String hash = next.remote == null ? base.hash : next.remote.hash;
        int revision = next.remote == null ? base.revision : next.remote.revision;
        keep.add("index-" + hash);
        keep.add("sig-" + hash);
        try {
            JSONObject data = new JSONObject();
            data.put("revision", revision).put("catalog", hash).put("checkedAt", next.checkedAt);
            data.put("active", references(next.active, keep));
            if (next.previous != null) data.put("previous", references(next.previous, keep));
            disk.write(POINTER, data.toString().getBytes(StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException("未能保存书源更新记录", e);
        }
        state = next;
        disk.prune(keep);
    }

    void check(long now) throws IOException { check(now, false); }

    synchronized void check(long now, boolean manual) throws IOException {
        IOException first = null;
        SourceCatalog candidate = null;
        byte[] candidateRaw = null, candidateSignature = null;
        for (boolean alternate : new boolean[]{false, true}) {
            byte[] raw, sig;
            SourceCatalog catalog;
            try {
                raw = remote.fetch("index.json", MAX_INDEX, alternate);
                sig = remote.fetch("index.sig", MAX_SIGNATURE, alternate);
                catalog = verified(raw, sig, key);
                if (state.remote == null && catalog.revision < base.revision) {
                    // An APK can ship ahead of the public feed. Check the other endpoint
                    // too. Never persist, activate or lower the floor to an older catalog.
                    base.requireSuccessorOf(catalog);
                    continue;
                }
                catalog.requireSuccessorOf(base);
                if (state.remote != null) catalog.requireSuccessorOf(state.remote);
                if (candidate != null) catalog.requireSuccessorOf(candidate);
            } catch (IOException e) {
                if (first == null) first = e;
                continue;
            }
            candidate = catalog;
            candidateRaw = raw;
            candidateSignature = sig;
            // GitHub Raw can still serve the previous signed revision after a push.
            // On an explicit check compare the last known revision even when
            // there are still uninstalled rules from that revision.
            int knownRevision = state.remote == null ? base.revision : state.remote.revision;
            if (!manual || alternate || catalog.revision > knownRevision) break;
        }
        if (candidate != null) {
            disk.write("index-" + candidate.hash, candidateRaw);
            disk.write("sig-" + candidate.hash, candidateSignature);
            commit(new State(state.active, state.previous, candidate, now));
            return;
        }
        if (first != null) throw first;
        // Both signed responses were strictly older and compatible with the bundled rules.
        state = new State(state.active, state.previous, null, now);
    }

    private Rule download(Entry entry, String hash) throws IOException {
        IOException first = null;
        for (boolean alternate : new boolean[]{false, true}) {
            byte[] raw;
            String rule;
            try {
                raw = remote.fetch("novels/" + entry.id + ".json", MAX_RULE, alternate);
                rule = entry.validate(raw);
            } catch (IOException e) {
                if (first != null) throw first;
                first = e;
                continue;
            }
            disk.write("rule-" + entry.sha, raw);
            try {
                return new Rule(entry, rule, hash);
            } catch (JSONException e) {
                throw new IOException("未能读取书源规则", e);
            }
        }
        throw new IOException("未能下载书源");
    }

    synchronized void install(String id, boolean onlyInstalled) throws IOException {
        State before = state;
        if (before.remote == null) throw new IOException("请先检查书源更新");
        Map<String, Rule> replacements = new LinkedHashMap<>(before.active);
        boolean changed = false;
        for (Entry entry : before.remote.entries.values()) {
            if (id != null && !entry.id.equals(id)) continue;
            if (!before.newer(entry)) continue;
            if (entry.api > API) {
                if (id != null) throw new IOException("请升级应用后再更新此书源");
                continue;
            }
            if (onlyInstalled && !before.active.containsKey(entry.id)) continue;
            replacements.put(entry.id, download(entry, before.remote.hash));
            changed = true;
        }
        if (changed) commit(new State(replacements, before.active, before.remote, before.checkedAt));
        else if (id != null) throw new IOException("该书源暂无可用更新");
    }

    synchronized void rollback() throws IOException {
        if (state.previous == null) throw new IOException("暂无可回退的版本");
        commit(new State(state.previous, null, state.remote, state.checkedAt));
    }

    synchronized void reset() throws IOException {
        commit(new State(builtins, null, state.remote, state.checkedAt));
    }
}
