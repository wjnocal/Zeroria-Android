package com.wjnocal.novelreader.sync;

import com.wjnocal.novelreader.online.MangaShelf;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Keep new comic formats out of the manifest rewritten by pre-comic clients. */
final class ComicManifest {
    static final String PATH = SyncRepository.ROOT + "comics.json";
    static final String HISTORY = SyncRepository.ROOT + "history/previous-comics.json";
    private final Map<String, JSONObject> books = new TreeMap<>();
    private final Map<String, JSONObject> deletions = new TreeMap<>();
    // Unknown catalogs are opaque. They take part in neither conflict resolution nor deletions.
    private final Set<String> opaque = new HashSet<>();
    private final Map<String, JSONArray> attachments = new TreeMap<>();
    private final JSONObject comics;
    private final byte[] previous;
    private final String etag;
    private final boolean migrating;

    /** Combine an older mixed manifest and a possibly newer, partially committed comic file. */
    ComicManifest(WebDavClient client, JSONObject remote) throws Exception {
        etag = client.etag(PATH);
        previous = client.getBytes(PATH);
        JSONArray novels = extract(remote, false);
        migrating = !books.isEmpty();
        JSONArray tombstones = remote.has("tombstones") ? remote.getJSONArray("tombstones") : new JSONArray();
        if (previous != null) {
            comics = new JSONObject(new String(previous, StandardCharsets.UTF_8));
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
        } else comics = new JSONObject();
        // A future client may still use the mixed file, including its deletion log.
        // Keep its entries in the outgoing comics file without presenting them to Room.
        for (int i=tombstones.length()-1;i>=0;i--) {
            JSONObject item=tombstones.getJSONObject(i);
            String id=item.optString("syncId");
            if ("book".equals(item.optString("type")) && opaque.contains(id)) {
                deletions.putIfAbsent(id,item);
                tombstones.remove(i);
            }
        }
        keepAttachments(remote, false);
        checkIds(novels);
        for (Map.Entry<String,JSONObject> entry:books.entrySet())
            if (!opaque.contains(entry.getKey())) novels.put(entry.getValue());
        remote.put("tombstones", tombstones);
    }

    boolean protects(String id) { return opaque.contains(id); }

    // EPUB comics predate native manga support and still use the standard book archive.
    private JSONArray extract(JSONObject root, boolean publishing) throws JSONException {
        JSONArray novels = new JSONArray();
        for (String key : new String[]{"books", "localArchives"}) {
            if (!root.has(key)) continue;
            JSONArray items = root.getJSONArray(key);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                if (publishing && protects(item.optString("syncId"))) continue;
                if ("localArchives".equals(key) || MangaShelf.FILE_TYPE.equals(item.optString("fileType"))
                        || item.has("publicComic") || item.has("archivePages")) add(item);
                else novels.put(item);
            }
        }
        root.put("books", novels);
        root.remove("localArchives");
        return novels;
    }

    // Preserve annotations keyed to an opaque work without attaching them to a same-ID local novel.
    private void keepAttachments(JSONObject root, boolean publishing) throws JSONException {
        if (opaque.isEmpty()) return;
        for (String field : new String[]{"bookmarks", "notes"}) {
            JSONArray rows = root.optJSONArray(field);
            JSONArray saved = attachments.computeIfAbsent(field, k -> new JSONArray());
            if (rows == null && saved.length() == 0) continue;
            JSONArray visible = new JSONArray();
            if (rows != null) for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row != null && protects(row.optString("bookSyncId"))) {
                    if (!publishing) saved.put(row);
                } else visible.put(rows.get(i));
            }
            if (publishing) for (int i = 0; i < saved.length(); i++) visible.put(saved.get(i));
            root.put(field, visible);
        }
    }

    private void checkIds(JSONArray novels) throws JSONException {
        for (int i=novels.length()-1;i>=0;i--) {
            String id = novels.getJSONObject(i).optString("syncId");
            if (protects(id)) {
                novels.remove(i);
                continue;
            }
            if (books.containsKey(id) || deletions.containsKey(id)) {
                throw new JSONException("漫画与小说同步编号冲突，已保留云端副本");
            }
        }
    }

    private void add(JSONObject item) throws JSONException {
        String id = item.getString("syncId");
        if (id.trim().isEmpty()) throw new JSONException("漫画同步记录无效");
        if (PublicComicSync.unknown(item)) {
            if (opaque.add(id) || books.get(id).optLong("updatedAt")<=item.optLong("updatedAt")) books.put(id,item);
            return;
        }
        if (protects(id)) return;
        if (!MangaShelf.FILE_TYPE.equals(item.getString("fileType"))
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
            if (comic != null && !protects(item.optString("syncId")) && !PublicComicSync.unknown(item)) {
                current.put(comic.getString("source") + ":" + comic.getString("id"), item);
            }
        }
        if (current.isEmpty()) return;
        books.values().removeIf(old -> {
            JSONObject comic = old.optJSONObject("publicComic");
            if (comic == null || protects(old.optString("syncId"))) return false;
            JSONObject merged = current.get(comic.optString("source") + ":" + comic.optString("id"));
            return merged != null && !old.optString("syncId").equals(merged.optString("syncId"))
                    && old.optLong("updatedAt") <= merged.optLong("updatedAt");
        });
    }

    /** Strip new formats only from the outgoing copy. The caller publishes the legacy file last. */
    void publish(WebDavClient client, JSONObject output) throws Exception {
        removePublicAliases(output.getJSONArray("books"));
        checkIds(extract(output, true));
        keepAttachments(output, true);
        JSONArray remaining = new JSONArray();
        JSONArray tombstones = output.getJSONArray("tombstones");
        for (int i = 0; i < tombstones.length(); i++) {
            JSONObject item = tombstones.getJSONObject(i);
            String id = item.getString("syncId");
            if ("book".equals(item.getString("type")) && protects(id)) continue;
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
            if (protects(entry.getKey()) || removed == null || removed.getLong("deletedAt") < entry.getValue().optLong("updatedAt")) {
                entries.put(entry.getValue());
            }
        }
        comics.put("schema", 1).put("books", entries).put("tombstones", new JSONArray(deletions.values()));
        byte[] bytes = comics.toString().getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(bytes, previous)) {
            if (previous != null) client.putAtomic(HISTORY, previous, null);
            client.putManifest(PATH, bytes, etag, previous);
        } else if (migrating && !Arrays.equals(previous, client.getBytes(PATH))) {
            throw new WebDavClient.ConcurrentSyncException();
        }
    }
}
