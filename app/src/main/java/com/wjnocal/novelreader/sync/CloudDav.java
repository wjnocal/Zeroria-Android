package com.wjnocal.novelreader.sync;

import android.system.Os;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

/** Append-only DAV transport. No mutable index, ETag or legacy manifest is required. */
final class CloudDav {
    private static final String ROOT = SyncRepository.ROOT;
    private static final String EVENTS = ROOT + "v2/events/";
    private static final Pattern NAME = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");
    private static final Pattern SEPARATOR = Pattern.compile("(?i)%2f|%5c");
    private static final int EVENT_LIMIT = 8 * 1024 * 1024;
    private static final int DIRECTORY_LIMIT = 16 * 1024 * 1024;
    private static final int BATCH_LIMIT = 32 * 1024 * 1024;
    private static final String CACHE_SUFFIX = ".verified";

    private final WebDavClient client;
    private final SyncCancellationToken token;
    private int availableBytes = BATCH_LIMIT;
    private int availableValues = 750_000;

    CloudDav(WebDavClient client, SyncCancellationToken token) {
        this.client = client.direct();
        this.token = token == null ? new SyncCancellationToken() : token;
    }

    void ensure() throws Exception {
        for (String path : new String[]{"", "objects/", "avatars/", "history/", "tmp/", "v2/", "v2/events/"}) {
            token.throwIfCancelled();
            client.ensureCollection(ROOT + path);
        }
    }

    void append(JSONObject event) throws Exception {
        token.throwIfCancelled();
        Object id = event.opt("id");
        if (!(id instanceof String) || !NAME.matcher(id + ".json").matches()) {
            throw new IOException("同步事件编号必须为小写 UUID");
        }
        String json = event.toString();
        if (json == null) throw new IOException("同步事件无法编码");
        if (json.length() > EVENT_LIMIT) throw new IOException("同步事件超过 8 MiB");
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        if (data.length > EVENT_LIMIT) throw new IOException("同步事件超过 8 MiB");
        String path = EVENTS + id + ".json";
        // Also guard against servers that silently ignore If-None-Match on an existing resource.
        byte[] stored = client.getEvent(path, EVENT_LIMIT);
        if (stored == null) {
            token.throwIfCancelled();
            // A client must never knowingly append an event it cannot replay at the next read.
            if (data.length > availableBytes) throw new IllegalStateException("云端历史记录容量不足，已保留本机修改");
            JsonBudget limit = new JsonBudget();
            limit.remaining = availableValues;
            parse(data, id + ".json", limit);
            client.putNewEvent(path, data);
            availableBytes -= data.length;
            availableValues = limit.remaining;
            stored = client.getEvent(path, EVENT_LIMIT);
        }
        if (stored == null) throw new IOException("写入后云端缺少同步事件 " + id);
        if (!Arrays.equals(stored, data)) throw new IOException("同一编号的同步事件内容不一致 " + id);
        token.throwIfCancelled();
    }

    List<JSONObject> read(File cache) throws Exception {
        token.throwIfCancelled();
        Set<String> names = listEvents();
        if (!cache.isDirectory() && !cache.mkdirs() && !cache.isDirectory()) {
            throw new IOException("无法创建同步事件缓存目录");
        }
        String[] entries = cache.list();
        if (entries == null) throw new IOException("无法读取同步事件缓存目录");
        for (String entry : entries) {
            if (!entry.endsWith(CACHE_SUFFIX)) continue;
            String name = entry.substring(0, entry.length() - CACHE_SUFFIX.length());
            if (NAME.matcher(name).matches() && !names.contains(name)) {
                throw new IOException("云端缺少曾同步的事件 " + name);
            }
        }
        List<JSONObject> events = new ArrayList<>();
        int remaining = BATCH_LIMIT;
        JsonBudget budget = new JsonBudget();
        for (String name : names) {
            token.throwIfCancelled();
            File file = new File(cache, name + CACHE_SUFFIX);
            boolean cached = file.isFile();
            byte[] data = cached ? readCache(file) : client.getEvent(EVENTS + name, EVENT_LIMIT);
            if (data == null) throw new IOException("云端目录所列的同步事件不存在 " + name);
            remaining -= data.length;
            if (remaining < 0) throw new IOException("同步事件总量超过 32 MiB，已停止本次同步");
            JSONObject event = parse(data, name, budget);
            if (!cached) saveCache(file, data);
            events.add(event);
        }
        token.throwIfCancelled();
        availableBytes = remaining;
        availableValues = budget.remaining;
        return events;
    }

    private Set<String> listEvents() throws Exception {
        byte[] xml = client.listChildren(EVENTS, DIRECTORY_LIMIT);
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        parser.setInput(new ByteArrayInputStream(xml), null);
        HttpUrl directory = client.urlFor(EVENTS);
        Set<String> names = new TreeSet<>();
        boolean root = false;
        boolean response = false;
        String href = null;
        for (int type; (type = parser.nextToken()) != XmlPullParser.END_DOCUMENT; ) {
            token.throwIfCancelled();
            if (type == XmlPullParser.DOCDECL) throw new IOException("同步事件目录禁止使用 DTD");
            int depth = parser.getDepth();
            if (depth > 64) throw new IOException("同步事件目录层级过深");
            if (type == XmlPullParser.START_TAG) {
                boolean dav = "DAV:".equals(parser.getNamespace());
                String tag = parser.getName();
                if (depth == 1) {
                    if (root || !dav || !"multistatus".equals(tag)) throw new IOException("无效的同步事件目录");
                    root = true;
                } else if (depth == 2) {
                    response = dav && "response".equals(tag);
                    href = null;
                } else if (depth == 3 && response && dav) {
                    if ("href".equals(tag)) {
                        if (href != null) throw new IOException("同步事件目录条目有多个地址");
                        href = parser.nextText().trim();
                    } else if ("status".equals(tag) && !parser.nextText().trim().matches("HTTP/\\S+\\s+2\\d\\d(?:\\s.*)?")) {
                        throw new IOException("服务器未能完整列出同步事件");
                    }
                }
            } else if (type == XmlPullParser.END_TAG && depth == 2 && response) {
                if (href == null || href.isEmpty()) throw new IOException("同步事件目录条目缺少地址");
                String name = eventName(directory, href);
                if (name != null) names.add(name);
                response = false;
            }
        }
        if (!root) throw new IOException("同步事件目录为空");
        return names;
    }

    // Decode exactly once. Only a validated leaf name is ever used to construct a request.
    private static String eventName(HttpUrl directory, String href) {
        try {
            URI uri = new URI(href.replace(" ", "%20"));
            String path = uri.getPath();
            if (path == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null || SEPARATOR.matcher(uri.getRawPath()).find()) return null;
            if (uri.isAbsolute() || uri.getRawAuthority() != null) {
                HttpUrl resolved = directory.resolve(href);
                if (resolved == null || !directory.scheme().equals(resolved.scheme())
                        || !directory.host().equals(resolved.host()) || directory.port() != resolved.port()) return null;
            }
            if (path.startsWith("/")) {
                String base = directory.uri().getPath();
                if (!path.startsWith(base)) return null;
                path = path.substring(base.length());
            }
            return NAME.matcher(path).matches() ? path : null;
        } catch (URISyntaxException invalid) {
            return null;
        }
    }

    // A digest protects local cache entries against accidental changes even when the JSON still parses.
    private byte[] readCache(File file) throws Exception {
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            byte[] expected = new byte[32];
            input.readFully(expected);
            byte[] data = client.readLimited(input, EVENT_LIMIT, "同步事件缓存");
            if (!MessageDigest.isEqual(expected, sha256(data))) throw new IOException("校验失败");
            return data;
        } catch (IOException invalid) {
            throw new IOException("同步事件缓存损坏或无法读取 " + file.getName(), invalid);
        }
    }

    private void saveCache(File file, byte[] data) throws Exception {
        File temp = File.createTempFile("event-", ".tmp", file.getParentFile());
        try {
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(sha256(data));
                output.write(data);
                output.getFD().sync();
            }
            token.throwIfCancelled();
            Os.rename(temp.getAbsolutePath(), file.getAbsolutePath());
        } finally {
            temp.delete();
        }
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static JSONObject parse(byte[] data, String name, JsonBudget budget) throws Exception {
        try (JsonReader reader = new JsonReader(new InputStreamReader(
                new ByteArrayInputStream(data), StandardCharsets.UTF_8.newDecoder()))) {
            Object value = budget.read(reader, 0);
            if (!(value instanceof JSONObject) || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("事件必须是单个 JSON 对象");
            }
            JSONObject event = (JSONObject) value;
            if (!name.substring(0, name.length() - 5).equals(event.opt("id"))) {
                throw new IOException("事件编号与文件名不符");
            }
            return event;
        } catch (Exception invalid) {
            throw new IOException("同步事件损坏或超出限制 " + name, invalid);
        }
    }

    // Avoid permissive JSONObject(String) parsing and unbounded recursion on remote input.
    private static final class JsonBudget {
        int remaining = 750_000;

        Object read(JsonReader reader, int depth) throws Exception {
            if (depth > 64 || --remaining < 0) throw new IOException("同步事件结构超出限制");
            switch (reader.peek()) {
                case BEGIN_OBJECT:
                    JSONObject object = new JSONObject();
                    reader.beginObject();
                    while (reader.hasNext()) {
                        String key = reader.nextName();
                        if (object.has(key)) throw new IOException("重复的事件字段");
                        object.put(key, read(reader, depth + 1));
                    }
                    reader.endObject();
                    return object;
                case BEGIN_ARRAY:
                    JSONArray array = new JSONArray();
                    reader.beginArray();
                    while (reader.hasNext()) array.put(read(reader, depth + 1));
                    reader.endArray();
                    return array;
                case BOOLEAN: return reader.nextBoolean();
                case NULL:
                    reader.nextNull();
                    return JSONObject.NULL;
                case NUMBER:
                    String number = reader.nextString();
                    try {
                        return Long.valueOf(number);
                    } catch (NumberFormatException decimal) {
                        return Double.valueOf(number);
                    }
                case STRING: return reader.nextString();
                default: throw new IOException("无效的事件字段");
            }
        }
    }
}
