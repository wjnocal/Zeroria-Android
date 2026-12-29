package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONObject;
import okio.ByteString;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Wire protocol only. A local bundle can never choose the official trust anchor or origin. */
final class ComicRuleCatalog {
    static final int MAX_BUNDLE = 2 << 20, MAX_COUNT = 64;
    static final String OFFICIAL = "official", LOCAL = "file";
    static final String ROOT = "https://raw.githubusercontent.com/wjnocal/Zeroria-Sources/main/comics/v1/";

    interface Fetch { byte[] get(String url, int limit) throws IOException; }
    static final Fetch WEB = (url,limit) -> ComicPublicHttp.get(url,
            Collections.singleton(ComicPublicHttp.host(url)),limit);

    private static final Fetch OFFICIAL_WEB = (url,limit) -> ComicPublicHttp.getFixed(url,
            Collections.singleton("raw.githubusercontent.com"),limit);

    final List<ComicRule> rules = new ArrayList<>();
    final List<String> unsupported = new ArrayList<>();
    final String fingerprint, digest;
    final int revision;
    private final Set<String> ids = new HashSet<>();

    private ComicRuleCatalog(byte[] bytes, int revision, String fingerprint) {
        this.revision = revision;
        this.fingerprint = fingerprint;
        digest = SourceCatalog.digest(bytes);
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("漫画规则包格式有误，已保留当前版本");
    }

    private static int number(JSONObject obj,String field) throws IOException {
        Object n = obj.opt(field);
        require(n instanceof Integer && (Integer)n > 0);
        return (Integer)n;
    }

    private static String text(JSONObject obj,String field) throws IOException {
        Object value = obj.opt(field);
        require(value instanceof String && !((String)value).isEmpty());
        return (String)value;
    }

    static byte[] unpack(String encoded,int limit) throws IOException {
        require(encoded.length() <= (limit+2)/3*4);
        ByteString bytes = ByteString.decodeBase64(encoded);
        require(bytes != null && bytes.size() > 0 && bytes.size() <= limit && bytes.base64().equals(encoded));
        return bytes.toByteArray();
    }

    static String pack(byte[] bytes) { return ByteString.of(bytes).base64(); }

    private static void verify(byte[] raw,byte[] signature,byte[] key) throws IOException {
        try {
            RSAPublicKey rsa = (RSAPublicKey)KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(key));
            if (rsa.getModulus().bitLength() < 2048 || rsa.getModulus().bitLength() > 8192)
                throw new IOException("漫画源签名密钥规格不支持");
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(rsa);
            verifier.update(raw);
            if (!verifier.verify(signature)) throw new IOException("漫画源签名无效，已拒绝更新");
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IOException("无法验证漫画源签名，已拒绝更新");
        }
    }

    static ComicRuleCatalog official(Fetch transport,byte[] pinned) throws IOException {
        Fetch http = transport==WEB ? OFFICIAL_WEB : transport;
        byte[] index = http.get(ROOT+"index.json", SourceCatalog.MAX_INDEX);
        byte[] signature = http.get(ROOT+"index.sig", SourceCatalog.MAX_SIGNATURE);
        return verified(index,unpack(SourceCatalog.utf8(signature).trim(),1024),pinned,true,
                hash -> http.get(ROOT+"rules/"+hash+".json", ComicRule.MAX_BYTES));
    }

    private interface Payload { byte[] read(String hash) throws IOException; }

    /** The detached signature is over the original UTF-8 index bytes, never reserialized JSON. */
    private static ComicRuleCatalog verified(byte[] raw,byte[] signature,byte[] key,boolean official,Payload payload) throws IOException {
        require(raw.length <= SourceCatalog.MAX_INDEX && signature.length <= 1024 && key.length <= 4096);
        verify(raw,signature,key);
        JSONObject obj = ComicRule.strictObject(raw);
        require(obj.length()==4 && "comics".equals(obj.opt("kind")) && number(obj,"schema")==1);
        ComicRuleCatalog catalog = new ComicRuleCatalog(raw,number(obj,"revision"),SourceCatalog.digest(key));
        JSONArray rows = obj.optJSONArray("entries");
        require(rows!=null && rows.length()>0 && rows.length()<=MAX_COUNT);
        int total=0;
        for (int i=0;i<rows.length();i++) {
            JSONObject row = rows.optJSONObject(i);
            require(row!=null && row.length()==5);
            String id = text(row,"id"), hash = text(row,"sha256"), adapter = text(row,"adapter");
            int version = number(row,"version"), api = number(row,"api");
            require(id.matches("[a-z][a-z0-9_]{0,47}") && catalog.ids.add(id) && SourceCatalog.validHash(hash));
            if (api > 1 || ComicRule.legacyAdapter(adapter) || (official && ComicRule.legacyId(id))) {
                catalog.unsupported.add(id);
                continue;
            }
            byte[] content = payload.read(hash);
            total += content.length;
            require(total <= MAX_BUNDLE);
            if (!SourceCatalog.digest(content).equals(hash)) throw new IOException("漫画规则摘要不符，已拒绝更新");
            ComicRule rule = ComicRule.parse(content);
            require(rule.id.equals(id) && rule.version==version && rule.api==api && rule.adapter.equals(adapter));
            catalog.rules.add(rule);
        }
        return catalog;
    }

    /** An unsigned file/URL can be a single descriptor or a v1 pack of descriptors.
     * Signed user feeds carry an embedded public key, pinned on first manual acceptance. */
    static ComicRuleCatalog read(byte[] raw) throws IOException {
        require(raw.length>0 && raw.length<=MAX_BUNDLE);
        JSONObject obj = ComicRule.strictObject(raw);
        String kind = text(obj,"kind");
        if ("signedComics".equals(kind)) {
            JSONObject payloads = obj.optJSONObject("rules");
            require(obj.length()==5 && payloads!=null && payloads.length()<=MAX_COUNT);
            return verified(unpack(text(obj,"index"),SourceCatalog.MAX_INDEX),
                    unpack(text(obj,"signature"),1024),unpack(text(obj,"publicKey"),4096),false,
                    hash -> unpack(text(payloads,hash),ComicRule.MAX_BYTES));
        }
        if ("comicRule".equals(kind)) {
            ComicRule single = ComicRule.parse(raw);
            ComicRuleCatalog result = new ComicRuleCatalog(raw,single.version,"");
            result.addLocal(single);
            return result;
        }
        require("comicPack".equals(kind) && obj.length()==4 && number(obj,"schema")==1);
        JSONArray rows = obj.optJSONArray("rules");
        require(rows!=null && rows.length()>0 && rows.length()<=MAX_COUNT);
        ComicRuleCatalog result = new ComicRuleCatalog(raw,number(obj,"revision"),"");
        for (int i=0;i<rows.length();i++) {
            JSONObject item = rows.optJSONObject(i);
            require(item!=null);
            ComicRule rule = ComicRule.parse(item.toString().getBytes(StandardCharsets.UTF_8));
            if (!result.ids.add(rule.id)) throw new IOException("规则包里存在重复的漫画源标识");
            result.addLocal(rule);
        }
        return result;
    }

    private void addLocal(ComicRule rule) {
        if (ComicRule.legacyAdapter(rule.adapter)) unsupported.add(rule.id);
        else rules.add(rule);
    }
}
