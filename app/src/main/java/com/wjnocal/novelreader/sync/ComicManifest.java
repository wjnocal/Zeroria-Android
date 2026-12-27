package com.wjnocal.novelreader.sync;

import com.wjnocal.novelreader.online.MangaShelf;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

/** Keep new comic formats out of the manifest rewritten by pre-comic clients. */
final class ComicManifest {
    static final String PATH = SyncRepository.ROOT + "comics.json";
    static final String HISTORY = SyncRepository.ROOT + "history/previous-comics.json";
    private final Map<String, JSONObject> books = new TreeMap<>();
    private final Map<String, JSONObject> deletions = new TreeMap<>();
    private final byte[] previous;
    private final String etag;
    private final boolean migrating;

    /** Combine an older mixed manifest and a possibly newer, partially committed comic file. */
    ComicManifest(WebDavClient client, JSONObject remote) throws Exception {
        etag = client.etag(PATH);
        previous = client.getBytes(PATH);
        JSONArray novels = extract(remote);
        migrating = !books.isEmpty();
        JSONArray tombstones = remote.has("tombstones") ? remote.getJSONArray("tombstones") : new JSONArray();
        if (previous != null) {
            JSONObject comics = new JSONObject(new String(previous, StandardCharsets.UTF_8));
            if (comics.getInt("schema") != 1) throw new JSONException("漫画清单版本不受支持");
            JSONArray items = comics.getJSONArray("books");
            for (int i = 0; i < items.length(); i++) add(items.getJSONObject(i));
            JSONArray removed = comics.getJSONArray("tombstones");
            for (int i = 0; i < removed.length(); i++) {
                JSONObject item = removed.getJSONObject(i);
                if (!"book".equals(item.getString("type")) || item.getLong("deletedAt") <= 0) {
                    throw new JSONException("漫画删除记录无效");
                }
                deletions.put(item.getString("syncId"), item);
                tombstones.put(item);
            }
        }
        checkIds(novels);
        for (JSONObject item : books.values()) novels.put(item);
        remote.put("tombstones", tombstones);
    }

    // EPUB comics predate native manga support and still use the standard book archive.
    private JSONArray extract(JSONObject root) throws JSONException {
        JSONArray novels = new JSONArray();
        for (String key : new String[]{"books", "localArchives"}) {
            if (!root.has(key)) continue;
            JSONArray items = root.getJSONArray(key);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                if ("localArchives".equals(key) || MangaShelf.FILE_TYPE.equals(item.optString("fileType"))
                        || item.has("publicComic") || item.has("archivePages")) add(item);
                else novels.put(item);
            }
        }
        root.put("books", novels);
        root.remove("localArchives");
        return novels;
    }

    private void checkIds(JSONArray novels) throws JSONException {
        for (int i = 0; i < novels.length(); i++) {
            String id = novels.getJSONObject(i).optString("syncId");
            if (books.containsKey(id) || deletions.containsKey(id)) {
                throw new JSONException("漫画与小说同步编号冲突，已保留云端副本");
            }
        }
    }

    private void add(JSONObject item) throws JSONException {
        String id = item.getString("syncId");
        if (id.trim().isEmpty() || !MangaShelf.FILE_TYPE.equals(item.getString("fileType"))
                || (item.has("publicComic") && item.has("archivePages"))) {
            throw new JSONException("漫画同步记录无效");
        }
        JSONObject old = books.get(id);
        // An older client may have replaced a catalog with a newer, cover-only placeholder.
        if (old != null) {
            boolean usable = item.has("publicComic") || item.has("archivePages");
            boolean hadData = old.has("publicComic") || old.has("archivePages");
            if (usable != hadData ? hadData : old.optLong("updatedAt") > item.optLong("updatedAt")) return;
        }
        books.put(id, item);
    }

    // An interrupted migration may leave aliases for one work across the two files.
    // Only a complete, freshly exported public catalog can supersede another ID.
    private void removePublicAliases(JSONArray exported) throws JSONException {
        Map<String, JSONObject> current = new TreeMap<>();
        for (int i = 0; i < exported.length(); i++) {
            JSONObject item = exported.getJSONObject(i);
            JSONObject comic = item.optJSONObject("publicComic");
            if (comic != null) current.put(comic.getString("source") + ":" + comic.getString("id"), item);
        }
        if (current.isEmpty()) return;
        books.values().removeIf(old -> {
            JSONObject comic = old.optJSONObject("publicComic");
            if (comic == null) return false;
            JSONObject merged = current.get(comic.optString("source") + ":" + comic.optString("id"));
            return merged != null && !old.optString("syncId").equals(merged.optString("syncId"))
                    && old.optLong("updatedAt") <= merged.optLong("updatedAt");
        });
    }

    /** Strip new formats only from the outgoing copy. The caller publishes the legacy file last. */
    void publish(WebDavClient client, JSONObject output) throws Exception {
        removePublicAliases(output.getJSONArray("books"));
        checkIds(extract(output));
        JSONArray remaining = new JSONArray();
        JSONArray tombstones = output.getJSONArray("tombstones");
        for (int i = 0; i < tombstones.length(); i++) {
            JSONObject item = tombstones.getJSONObject(i);
            String id = item.getString("syncId");
            if ("book".equals(item.getString("type")) && (books.containsKey(id) || deletions.containsKey(id))) {
                deletions.put(id, item);
            } else remaining.put(item);
        }
        output.put("tombstones", remaining);
        if (books.isEmpty() && deletions.isEmpty()) return;

        // Keep unmerged remote entries unless an explicit deletion supersedes them.
        JSONArray entries = new JSONArray();
        for (Map.Entry<String, JSONObject> entry : books.entrySet()) {
            JSONObject removed = deletions.get(entry.getKey());
            if (removed == null || removed.getLong("deletedAt") < entry.getValue().optLong("updatedAt")) {
                entries.put(entry.getValue());
            }
        }
        JSONObject comics = new JSONObject().put("schema", 1).put("books", entries)
                .put("tombstones", new JSONArray(deletions.values()));
        byte[] bytes = comics.toString().getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(bytes, previous)) {
            if (previous != null) client.putAtomic(HISTORY, previous, null);
            client.putManifest(PATH, bytes, etag, previous);
        } else if (migrating && !Arrays.equals(previous, client.getBytes(PATH))) {
            throw new WebDavClient.ConcurrentSyncException();
        }
    }
}
