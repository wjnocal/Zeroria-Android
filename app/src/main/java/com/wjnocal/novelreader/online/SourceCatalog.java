package com.wjnocal.novelreader.online;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import okio.ByteString;

/** Wire format shared with Zeroria-Sources. Hash and verify original bytes, never re-serialized JSON. */
final class SourceCatalog {
    static final int MAX_INDEX = 128 * 1024, MAX_RULE = 64 * 1024, MAX_SIGNATURE = 1024;
    static final int API = 2;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,47}");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    final int revision;
    final String hash;
    final Map<String, Entry> entries;

    static final class Entry {
        final String id, name, sha;
        final int version, api;

        Entry(JSONObject entry) throws IOException, JSONException {
            require(entry.length() == 5);
            id = string(entry, "id");
            name = string(entry, "name");
            sha = string(entry, "sha256");
            version = number(entry, "version");
            api = number(entry, "api");
            require(!reserved() || (version == 1 && api == 1));
            require(ID.matcher(id).matches() && validHash(sha) && !name.trim().isEmpty()
                    && name.length() <= 80 && name.chars().noneMatch(Character::isISOControl));
        }

        boolean reserved() { return "fanqie".equals(id); }

        String validate(byte[] raw) throws IOException {
            if (reserved() || api > API) throw new IOException("此书源需要更新应用");
            if (raw.length > MAX_RULE || !sha.equals(digest(raw)))
                throw new IOException("书源文件校验失败，请重新检查更新");
            try {
                JSONObject envelope = new JSONObject(utf8(raw));
                require(envelope.length() == 3 && number(envelope, "version") == version
                        && number(envelope, "api") == api);
                JSONObject rule = envelope.getJSONObject("rule");
                require(name.equals(string(rule, "name")));
                SourceRuleValidator.validate(rule, id, api);
                return rule.toString();
            } catch (JSONException | RuntimeException e) {
                throw new IOException("书源格式有误，已保留原规则", e);
            }
        }
    }

    private SourceCatalog(byte[] raw) throws IOException {
        require(raw.length > 0 && raw.length <= MAX_INDEX);
        hash = digest(raw);
        try {
            JSONObject obj = new JSONObject(utf8(raw));
            if (number(obj, "schema") != 1) throw new IOException("规则目录格式较新，请升级应用");
            require(obj.length() == 3);
            revision = number(obj, "revision");
            JSONArray rows = obj.getJSONArray("novels");
            require(rows.length() > 0 && rows.length() <= 128);
            Map<String, Entry> map = new LinkedHashMap<>();
            for (int i = 0; i < rows.length(); i++) {
                Entry entry = new Entry(rows.getJSONObject(i));
                require(map.put(entry.id, entry) == null);
            }
            entries = Collections.unmodifiableMap(map);
        } catch (JSONException | RuntimeException e) {
            throw new IOException("书源目录无法解析", e);
        }
    }

    // Only the manifest packaged in the signed APK can skip detached signature verification.
    static SourceCatalog bundled(byte[] raw) throws IOException { return new SourceCatalog(raw); }

    static SourceCatalog verified(byte[] raw, byte[] signature, byte[] publicKey) throws IOException {
        require(raw.length <= MAX_INDEX && signature.length <= MAX_SIGNATURE);
        ByteString sig = ByteString.decodeBase64(utf8(signature).trim());
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(publicKey)));
            verifier.update(raw);
            if (sig == null || !verifier.verify(sig.toByteArray())) throw new IOException("书源目录签名无效");
        } catch (GeneralSecurityException e) {
            throw new IOException("无法验证书源目录签名", e);
        }
        return new SourceCatalog(raw);
    }

    void requireSuccessorOf(SourceCatalog prior) throws IOException {
        if (revision < prior.revision || (revision == prior.revision && !hash.equals(prior.hash)))
            throw new IOException("远端目录版本过旧或冲突，请稍后重试");
        for (Entry old : prior.entries.values()) {
            Entry next = entries.get(old.id);
            if (next == null || (old.reserved() && !old.sha.equals(next.sha))
                    || next.version < old.version || next.api < old.api
                    || (next.version == old.version && (!next.sha.equals(old.sha)
                    || next.api != old.api || !old.name.equals(next.name))))
                throw new IOException("远端书源缺失或版本冲突，已保留原规则");
        }
    }

    static boolean validHash(String hash) { return hash != null && HASH.matcher(hash).matches(); }

    private static String string(JSONObject obj, String key) throws JSONException, IOException {
        Object value = obj.get(key);
        require(value instanceof String);
        return (String) value;
    }

    private static int number(JSONObject obj, String key) throws IOException, JSONException {
        Object value = obj.get(key);
        require(value instanceof Integer || value instanceof Long);
        long n = ((Number) value).longValue();
        require(n >= 1 && n <= Integer.MAX_VALUE);
        return (int) n;
    }

    static String digest(byte[] data) { return ByteString.of(data).sha256().hex(); }
    static String utf8(byte[] data) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    }

    static byte[] read(InputStream in, int max) throws IOException {
        try (InputStream source = in; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = source.read(buffer)) != -1) {
                if (count > max - output.size()) throw new IOException("书源文件超出允许大小");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("书源目录或规则格式错误");
    }
}
