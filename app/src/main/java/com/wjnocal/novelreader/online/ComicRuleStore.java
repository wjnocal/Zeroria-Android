package com.wjnocal.novelreader.online;

import android.content.Context;
import android.util.AtomicFile;

import com.wjnocal.novelreader.R;
import com.wjnocal.novelreader.sync.LocalSecrets;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.wjnocal.novelreader.online.ComicRuleCatalog.*;

/**
 * One private, atomic generation contains rules, their rollback copies and subscription
 * identities. Previews capture the old generation before doing any network I/O.
 */
public final class ComicRuleStore {
    private static final int MAX_STATE = 8 << 20;
    static final List<String> BUNDLED = Arrays.asList("xkcd","peppercarrot","ndl");
    private static volatile ComicRuleStore instance;
    private volatile State state;
    private final Backend backend;
    private final byte[] publicKey;
    private final Fetch http;
    private String problem = "";

    interface Backend {
        byte[] read() throws IOException;
        void write(byte[] data) throws IOException;
        String encrypt(String value);
        String decrypt(String value);
        void changed(String key);
    }

    static final class Files implements Backend {
        private final AtomicFile file;
        private final Context app;
        Files(Context c) {
            app = c;
            file = new AtomicFile(new File(c.getNoBackupFilesDir(),"comic-rules-v1.json"));
        }
        @Override public byte[] read() throws IOException {
            try { return SourceCatalog.read(file.openRead(), MAX_STATE); }
            catch (FileNotFoundException e) { if (file.getBaseFile().exists()) throw e; return null; }
        }
        @Override public void write(byte[] data) throws IOException {
            FileOutputStream out = file.startWrite();
            try {
                out.write(data);
                out.getFD().sync();
                file.finishWrite(out);
            } catch (IOException e) {
                file.failWrite(out);
                throw e;
            }
        }
        @Override public String encrypt(String value) { return LocalSecrets.encrypt(value); }
        @Override public String decrypt(String value) { return LocalSecrets.decrypt(value); }
        @Override public void changed(String key) {
            ChapterCatalog.clearProof(key);
            ComicHealth.clear(app,key);
            ChapterCatalog.prefs(app).edit().remove("latency."+key).apply();
        }
    }

    public static ComicRuleStore get(Context context) {
        ComicRuleStore result = instance;
        if (result != null) return result;
        synchronized (ComicRuleStore.class) {
            if (instance==null) {
                Context app=context.getApplicationContext();
                byte[] key;
                try {
                    key=SourceCatalog.read(app.getResources().openRawResource(R.raw.source_catalog_key),4096);
                } catch (IOException e) { key=new byte[0]; }
                instance=new ComicRuleStore(new Files(app),key,WEB);
            }
            return instance;
        }
    }

    static String installedName(String key) {
        ComicRuleStore store=instance;
        ComicRule rule=store==null ? null : store.current(key);
        return rule==null ? null : rule.name;
    }

    ComicRuleStore(Backend backend, byte[] publicKey, Fetch http) {
        this.backend=backend;
        this.publicKey=publicKey.clone();
        this.http=http;
        state=new State();
        try {
            byte[] data=backend.read();
            if (data!=null) state=new State(new JSONObject(SourceCatalog.utf8(data)));
        } catch (IOException | JSONException | RuntimeException e) {
            // Never replace unreadable user data with an empty catalog.
            problem="本地漫画规则读取失败，暂用内置版本。已保留原文件并暂停写入。";
        }
    }

    public String problem() { return problem; }
    public Set<String> keys() { return Collections.unmodifiableSet(state.slots.keySet()); }
    public Entry entry(String key) { return state.slots.get(key); }
    public ComicRule current(String key) {
        Entry e=entry(key);
        return e==null ? null : e.rule;
    }
    public List<Subscription> subscriptions() {
        List<Subscription> result=new ArrayList<>();
        for (Subscription s:state.feeds.values()) if (s.active && !OFFICIAL.equals(s.id)) result.add(s);
        return result;
    }
    public static boolean bundled(String key) { return BUNDLED.contains(key); }

    /** Neither the display name nor the producer's ID is a local primary key. */
    public static final class Entry {
        public final String key, owner, publisher;
        public final String signer, previousSigner;
        final String consent;
        public final ComicRule rule, previous;
        public final int highest;
        public final boolean paused;
        final String highHash;
        private Entry(String key,String owner,String publisher,ComicRule rule,ComicRule previous,
                      int highest,String highHash,boolean paused,String signer,String previousSigner,String consent) {
            this.key=key; this.owner=owner; this.publisher=publisher;
            this.rule=rule; this.previous=previous;
            this.highest=highest; this.highHash=highHash; this.paused=paused;
            this.signer=signer; this.previousSigner=previousSigner; this.consent=consent;
        }
        private static Entry initial(String key,String owner,String publisher,ComicRule rule) {
            return new Entry(key,owner,publisher,rule,null,rule.version,hash(rule),false,publisher,"",key);
        }
        public boolean official() { return OFFICIAL.equals(owner); }
        public boolean file() { return LOCAL.equals(owner); }
        public String badge() {
            if (official()) return bundled(key) && rule.version==1 ? "内置" : "官方";
            return (file() ? "本地" : "订阅") + (signer.isEmpty() ? " · 未签名" : " · 有签名");
        }
        JSONObject encode() throws JSONException {
            return new JSONObject().put("key",key).put("owner",owner).put("publisher",publisher)
                    .put("signer",signer).put("previousSigner",previousSigner).put("consent",consent)
                    .put("rule",pack(rule.bytes())).put("hash",hash(rule))
                    .put("previous",previous==null?"":pack(previous.bytes()))
                    .put("previousHash",previous==null?"":hash(previous))
                    .put("highest",highest).put("highHash",highHash).put("paused",paused);
        }
        private Entry(JSONObject data) throws JSONException,IOException {
            key=data.getString("key");
            owner=data.getString("owner");
            publisher=data.getString("publisher");
            signer=data.optString("signer",publisher);
            previousSigner=data.optString("previousSigner","");
            consent=data.optString("consent",key);
            highest=data.getInt("highest"); highHash=data.getString("highHash"); paused=data.getBoolean("paused");
            rule=ComicRule.parse(unpack(data.getString("rule"),ComicRule.MAX_BYTES));
            String old=data.getString("previous");
            previous=old.isEmpty()?null:ComicRule.parse(unpack(old,ComicRule.MAX_BYTES));
            if (!hash(rule).equals(data.getString("hash")) || highest<rule.version
                    || (previous!=null && (!hash(previous).equals(data.getString("previousHash"))
                        || !previous.identity().equals(rule.identity())))
                    || !(official() ? officialKey(rule.id).equals(key) : ComicSources.custom(key)))
                throw new IOException("本地漫画规则记录不完整");
        }
    }

    public static final class Subscription {
        public final String id, host, publisher;
        public final int revision;
        public final boolean active;
        private final String encrypted, digest;
        private Subscription(String id,String host,String encrypted,ComicRuleCatalog c) {
            this.id=id; this.host=host; this.encrypted=encrypted;
            publisher=c.fingerprint; revision=c.revision; digest=c.digest; active=true;
        }
        private Subscription(Subscription old) {
            id=old.id; host=old.host; encrypted=""; publisher=old.publisher;
            revision=old.revision; digest=old.digest; active=false;
        }
        private Subscription(JSONObject v) throws JSONException {
            id=v.getString("id"); host=v.getString("host"); publisher=v.getString("publisher");
            encrypted=v.getString("url"); revision=v.getInt("revision");
            active=v.getBoolean("active"); digest=v.getString("digest");
        }
        private JSONObject encode() throws JSONException {
            return new JSONObject().put("id",id).put("host",host).put("publisher",publisher)
                    .put("url",encrypted).put("revision",revision).put("active",active).put("digest",digest);
        }
    }

    private static final class State {
        final Map<String,Entry> slots=new LinkedHashMap<>();
        final Map<String,Subscription> feeds=new LinkedHashMap<>();
        State() {
            for (String key:BUNDLED) {
                try { slots.put(key,Entry.initial(key,OFFICIAL,"",ComicRule.builtin(key))); }
                catch (IOException e) { throw new IllegalStateException("内置漫画规则错误",e); }
            }
        }
        State(State old) { slots.putAll(old.slots); feeds.putAll(old.feeds); }
        State(JSONObject data) throws JSONException,IOException {
            this();
            if (data.getInt("schema")!=1) throw new IOException("未知漫画目录版本");
            JSONArray saved=data.getJSONArray("entries"), subs=data.getJSONArray("feeds");
            for (int i=0;i<saved.length();i++) {
                Entry row=new Entry(saved.getJSONObject(i));
                slots.put(row.key,row);
            }
            for (int i=0;i<subs.length();i++) {
                Subscription sub=new Subscription(subs.getJSONObject(i));
                feeds.put(sub.id,sub);
            }
        }
        byte[] encode() throws IOException {
            try {
                JSONArray rows=new JSONArray(), subs=new JSONArray();
                for (Entry row:slots.values()) rows.put(row.encode());
                for (Subscription sub:feeds.values()) subs.put(sub.encode());
                byte[] result=new JSONObject().put("schema",1).put("entries",rows).put("feeds",subs)
                        .toString().getBytes(StandardCharsets.UTF_8);
                int active=0;
                for (Subscription sub:this.feeds.values()) if (sub.active && !OFFICIAL.equals(sub.id)) active++;
                if (result.length>MAX_STATE || slots.size()>128 || active>64)
                    throw new IOException("本地漫画源容量已满，请先整理来源");
                return result;
            } catch (JSONException e) { throw new IOException("无法保存漫画源配置",e); }
        }
    }

    private static String hash(ComicRule rule) { return SourceCatalog.digest(rule.bytes()); }
    private static String officialKey(String id) {
        return bundled(id) ? id : "catalog-"+id;
    }
    private static String newKey() { return "user-"+UUID.randomUUID(); }
    private static String subscriptionKey(String url) {
        return "sub-"+SourceCatalog.digest(url.getBytes(StandardCharsets.UTF_8));
    }
    private static String binding(State state,String owner,String id) {
        if (OFFICIAL.equals(owner)) return officialKey(id);
        for (Entry entry:state.slots.values())
            if (owner.equals(entry.owner) && id.equals(entry.rule.id)) return entry.key;
        return null;
    }

    public static final class Change {
        public final ComicRule rule;
        public final Entry old;
        public final String key, notice;
        public final boolean selectable, automatic, expanded;
        public final boolean same;
        private Change(String key,ComicRule rule,Entry old,String publisher,boolean automaticAllowed) {
            this.key=key; this.old=old; this.rule=rule;
            String error="";
            same = old!=null && hash(old.rule).equals(hash(rule));
            expanded=old==null || !old.rule.hosts.containsAll(rule.hosts)
                    || !old.rule.imageHosts.containsAll(rule.imageHosts)
                    || !old.rule.capabilities.containsAll(rule.capabilities)
                    || !old.rule.origin.equals(rule.origin);
            if (old!=null) {
                if (same) error="已是当前版本";
                else if (!old.publisher.isEmpty() && !old.publisher.equals(publisher)) error="发布者签名不一致";
                else if (!old.rule.identity().equals(rule.identity())) error="作品或章节标识不兼容";
                else if (rule.version<old.highest) error="版本过低";
                else if (rule.version==old.highest && !old.highHash.equals(hash(rule))) error="同一版本的内容发生变化";
            }
            selectable=error.isEmpty();
            automatic=automaticAllowed && selectable && !expanded && !publisher.isEmpty() && old!=null
                    && !old.paused && (old.official() || old.publisher.equals(publisher));
            notice=!selectable ? error : old==null ? "新增" : expanded ? "需重新确认权限"
                    : old.paused ? "自动安装已暂停" : "可更新";
        }
    }

    public static final class Preview {
        private final State basis;
        private final String owner, url;
        private final ComicRuleCatalog catalog;
        public final List<Change> changes;
        public final String publisher, host;
        public final List<String> unsupported;
        public final boolean adding;
        public boolean official() { return OFFICIAL.equals(owner); }
        public boolean file() { return LOCAL.equals(owner); }
        public String owner() { return owner; }
        public boolean signed() { return !publisher.isEmpty(); }
        public int count() {
            int n=0;
            for (Change change:changes) if(change.selectable) n++;
            return n;
        }
        private Preview(State basis,String owner,String url,ComicRuleCatalog catalog,String target) throws IOException {
            this.basis=basis;
            this.owner=owner;
            this.catalog=catalog;
            this.url=url;
            publisher=catalog.fingerprint;
            host=url.isEmpty()?"":ComicPublicHttp.host(url);
            unsupported=Collections.unmodifiableList(catalog.unsupported);
            Subscription sub=basis.feeds.get(owner);
            adding=!file() && !official() && (sub==null || !sub.active);
            if (sub!=null) {
                if (!sub.publisher.isEmpty() && !sub.publisher.equals(publisher))
                    throw new IOException("订阅签名缺失或发布者已更改，已暂停更新并保留原规则");
                if (catalog.revision<sub.revision || (catalog.revision==sub.revision && !sub.digest.equals(catalog.digest)))
                    throw new IOException("订阅版本过低或同一版本内容不一致");
            }
            if (target!=null) {
                Entry chosen=basis.slots.get(target);
                if (!file() || chosen==null || !chosen.file() || catalog.rules.size()!=1
                        || !chosen.rule.id.equals(catalog.rules.get(0).id))
                    throw new IOException("请选择与该本地来源 ID 一致的单源规则文件");
            }
            List<Change> rows=new ArrayList<>();
            for (ComicRule rule:catalog.rules) {
                String key;
                if (file()) {
                    key=target;
                    if (key==null) {
                        // A duplicate may be skipped, but an ID in an unsigned file never selects a target.
                        for (Entry existing:basis.slots.values()) {
                            if (existing.file() && hash(existing.rule).equals(hash(rule))
                                    && existing.publisher.equals(publisher)) { key=existing.key; break; }
                        }
                    }
                } else key=binding(basis,owner,rule.id);
                Entry old=basis.slots.get(key);
                boolean trusted=official() || (sub!=null && sub.active && sub.publisher.equals(publisher));
                rows.add(new Change(key==null?newKey():key,rule,old,publisher,trusted));
            }
            changes=Collections.unmodifiableList(rows);
        }
    }

    public Preview file(byte[] data,String updateKey) throws IOException {
        State basis=state;
        return new Preview(basis,LOCAL,"",ComicRuleCatalog.read(data),updateKey);
    }

    public Preview official() throws IOException {
        State basis=state;
        return new Preview(basis,OFFICIAL,"",ComicRuleCatalog.official(http,publicKey),null);
    }

    public Preview subscribe(String url) throws IOException {
        String normalized=ComicPublicHttp.checked(url.trim()).toString();
        return fetchSubscription(state,normalized);
    }

    public Preview check(String id) throws IOException {
        if (OFFICIAL.equals(id)) return official();
        State basis=state;
        Subscription subscription=basis.feeds.get(id);
        if (subscription==null || !subscription.active) throw new IOException("此订阅已停用");
        String url;
        try { url=backend.decrypt(subscription.encrypted); }
        catch (RuntimeException e) { throw new IOException("无法读取订阅地址，请重新添加"); }
        if (!subscriptionKey(url).equals(id)) throw new IOException("订阅地址不匹配");
        return fetchSubscription(basis,url);
    }

    private Preview fetchSubscription(State basis,String url) throws IOException {
        String host=ComicPublicHttp.host(url);
        byte[] data;
        try { data=http.get(url,MAX_BUNDLE); }
        catch (ComicPublicHttp.RestrictedAddress e) {
            throw new IOException("订阅站点解析到非公网地址，请检查 DNS 或网络设置");
        }
        catch (IOException e) { throw new IOException("无法读取 "+host+" 的订阅，请检查地址和网络"); }
        return new Preview(basis,subscriptionKey(url),url,ComicRuleCatalog.read(data),null);
    }

    public boolean subscribed(String owner) {
        Subscription sub=state.feeds.get(owner);
        return sub!=null && sub.active;
    }

    public synchronized void unsubscribe(String id) throws IOException {
        Subscription old=state.feeds.get(id);
        if (old==null || OFFICIAL.equals(id) || !old.active) throw new IOException("订阅已变更");
        State next=new State(state);
        // Drop the URL, retaining the high-water mark and stable local IDs if re-added.
        next.feeds.put(id,new Subscription(old));
        save(next);
    }

    /** Apply only the explicitly reviewed keys, or a strict signed update subset. */
    public synchronized int apply(Preview proposal,Set<String> selected,boolean automatic) throws IOException {
        if (proposal.basis!=state) throw new IOException("来源已经变动，请重新检查");
        Set<String> remaining=new HashSet<>(selected);
        State next=new State(state);
        int applied=0;
        for (Change change:proposal.changes) {
            if (!remaining.remove(change.key)) continue;
            if (!change.selectable || (automatic && !change.automatic))
                throw new IOException("此漫画源需要手动检查");
            ComicRule rule=change.rule;
            next.slots.put(change.key,new Entry(change.key,proposal.owner,proposal.publisher,rule,
                    change.old==null?null:change.old.rule,rule.version,hash(rule),false,proposal.publisher,
                    change.old==null?"":change.old.signer,
                    change.old==null || change.expanded || !change.old.signer.equals(proposal.publisher)
                            ? UUID.randomUUID().toString() : change.old.consent));
            applied++;
        }
        if (!remaining.isEmpty()) throw new IOException("规则选择无效");
        if (applied==0 && (!proposal.adding || automatic)) return 0;
        if (!proposal.file()) {
            Subscription previous=state.feeds.get(proposal.owner);
            String encrypted="";
            if (!proposal.official()) {
                try {
                    encrypted=previous!=null && previous.active ? previous.encrypted : backend.encrypt(proposal.url);
                    if (encrypted.isEmpty()) throw new IOException("无法安全保存订阅地址");
                } catch (RuntimeException e) { throw new IOException("无法安全保存订阅地址"); }
            }
            next.feeds.put(proposal.owner,new Subscription(proposal.owner,proposal.host,encrypted,proposal.catalog));
        }
        save(next);
        return applied;
    }

    /** The UI verifies the shelf before allowing an unused, detached source to be removed. */
    public synchronized void removeUnused(Entry expected) throws IOException {
        if (expected==null || expected!=entry(expected.key) || expected.official() || subscribed(expected.owner))
            throw new IOException("请先退订并重新检查此来源");
        State next=new State(state);
        next.slots.remove(expected.key);
        save(next);
        backend.changed(expected.key);
    }

    public synchronized void restore(Entry expected,boolean bundled) throws IOException {
        if (expected==null || expected!=entry(expected.key) || (bundled && !bundled(expected.key))) throw new IOException("来源已变更，请刷新");
        ComicRule target=bundled && bundled(expected.key) ? ComicRule.builtin(expected.key) : expected.previous;
        if (target==null) throw new IOException("暂无上一版本");
        if (hash(expected.rule).equals(hash(target))) return;
        Entry restored=new Entry(expected.key,expected.owner,expected.publisher,target,expected.rule,
                expected.highest,expected.highHash,true,bundled?"":expected.previousSigner,expected.signer,
                UUID.randomUUID().toString());
        State next=new State(state);
        next.slots.put(expected.key,restored);
        save(next);
    }

    private void save(State next) throws IOException {
        if (!problem.isEmpty()) throw new IOException(problem);
        if (Thread.currentThread().isInterrupted()) throw new IOException("更新已取消");
        byte[] data=next.encode();
        backend.write(data);
        State previous=state;
        state=next;
        for (Entry row:next.slots.values())
            if (previous.slots.get(row.key)!=row) backend.changed(row.key);
    }
}
