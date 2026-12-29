package com.wjnocal.novelreader.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * V2 is an append-only, deterministically ordered log. A device only changes fields in its
 * patch. Neither absence from a device nor absence from an upload ever means delete.
 * No Android dependencies: the same fixtures can be replayed on all three platforms.
 */
final class CloudLedger {
    static final long RETENTION = 30L * 86400000L;
    static final List<String> FIELDS = Arrays.asList("content","progress","category","pin","finished","bookmarks","notes");
    static final List<String> OPTIONS = Arrays.asList("content","comics","archives","category","pin","progress",
            "bookmarks","notes","statistics","finished","profile","font","theme","layout","auto","wifi","newBooks");
    static final Set<String> PRIVATE = new HashSet<>(Arrays.asList("profile","statistics","newBooks"));
    private static final Set<String> DEFAULT_ON = new HashSet<>(Arrays.asList("content","comics","category","progress",
            "bookmarks","notes","finished","auto","wifi"));
    static final List<String> HEADER = Arrays.asList("id","title","author","fileType","comic","archive","size");
    static final Comparator<JSONObject> ORDER = Comparator.<JSONObject>comparingLong(a -> a.optLong("seq"))
            .thenComparing(a -> a.optString("id"));
    final Map<String, JSONObject> books = new LinkedHashMap<>(), devices = new LinkedHashMap<>(),
            tombs = new HashMap<>(), stats = new TreeMap<>();
    final JSONObject globals = new JSONObject();
    final List<JSONObject> events = new ArrayList<>();
    final Map<String,Map<String,JSONObject>> progressHeads = new HashMap<>();
    private final Set<String> seen = new HashSet<>();
    long clock;

    CloudLedger(List<JSONObject> input) throws JSONException {
        List<JSONObject> ordered = new ArrayList<>(input);
        ordered.sort(ORDER);
        for (JSONObject e : ordered) apply(e);
    }

    static JSONObject copy(JSONObject obj) throws JSONException {
        return new JSONObject(obj.toString());
    }

    static String digest(Object value) throws JSONException {
        MessageDigest hash;
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
        hash.update(canonical(value).getBytes(StandardCharsets.UTF_8));
        StringBuilder s = new StringBuilder(64);
        for (byte b : hash.digest()) s.append(Character.forDigit((b & 255) >>> 4,16)).append(Character.forDigit(b & 15,16));
        return s.toString();
    }

    private static String canonical(Object v) throws JSONException {
        if (v instanceof JSONObject) {
            JSONObject obj = (JSONObject) v;
            StringBuilder out = new StringBuilder("{");
            Set<String> keys = new TreeSet<>();
            for (Iterator<String> it = obj.keys(); it.hasNext();) keys.add(it.next());
            for (String k : keys) {
                out.append(JSONObject.quote(k)).append(':').append(canonical(obj.get(k))).append(',');
            }
            return out.append('}').toString();
        }
        if (v instanceof JSONArray) {
            JSONArray arr = (JSONArray) v;
            StringBuilder out = new StringBuilder("[");
            for (int i=0; i<arr.length(); i++) out.append(canonical(arr.get(i))).append(',');
            return out.append(']').toString();
        }
        return v instanceof String ? JSONObject.quote((String)v) : String.valueOf(v);
    }

    static Set<String> ids(JSONArray arr) throws JSONException {
        Set<String> result = new LinkedHashSet<>();
        if (arr != null) for (int i=0; i<arr.length(); i++) result.add(arr.getString(i));
        return result;
    }

    static JSONObject defaults() throws JSONException {
        JSONObject options = new JSONObject();
        for (String k : OPTIONS) options.put(k, DEFAULT_ON.contains(k));
        return options;
    }

    static String contentKey(JSONObject b) {
        return b.optBoolean("archive") ? "archives" : b.optBoolean("comic") ? "comics" : "content";
    }

    static Set<String> fields(JSONObject device, JSONObject b) throws JSONException {
        JSONObject overrides = device.getJSONObject("overrides").optJSONObject(b.getString("id"));
        JSONObject options = device.getJSONObject("options");
        Set<String> fields = new LinkedHashSet<>();
        for (String f : FIELDS) {
            String k = f.equals("content") ? contentKey(b) : f;
            if (overrides != null ? overrides.optBoolean(k, options.optBoolean(k)) : options.optBoolean(k)) fields.add(f);
        }
        return fields;
    }

    static JSONObject blankDevice(String id, String name) throws JSONException {
        return new JSONObject().put("id", id).put("name", name).put("options", defaults())
                .put("overrides", new JSONObject()).put("ids",new JSONArray()).put("paused",false).put("removed",false);
    }

    JSONObject event(String device, String type, String target, JSONObject data) throws JSONException {
        JSONObject e = new JSONObject().put("schema",2).put("id", UUID.randomUUID().toString())
                .put("device",device).put("seq",clock+1).put("time",System.currentTimeMillis())
                .put("kind",type).put("target",target).put("data",copy(data));
        if (data.has("progress") && progressHeads.containsKey(target)) {
            e.put("parents",new JSONArray(progressHeads.get(target).keySet()));
        }
        // Two offline devices may append without seeing each other's events. Bind each
        // mutation to the exact annotation visible to its author, not to the book clock.
        JSONObject prior = books.get(target);
        JSONObject base = new JSONObject();
        for (String key : Arrays.asList("notes", "bookmarks")) {
            Set<String> touched = ids(data.optJSONArray(CloudMerge.deleted(key)));
            touched.addAll(byId(data.optJSONArray(key)).keySet());
            if (touched.isEmpty()) continue;
            Map<String,JSONObject> existing = byId(prior == null ? null : prior.optJSONArray(key));
            JSONObject expected = new JSONObject();
            for (String item : touched) {
                expected.put(item, existing.containsKey(item) ? digest(existing.get(item)) : "");
            }
            base.put(key, expected);
        }
        if (base.length() > 0) e.put("annotationBase", base);
        return e;
    }

    static void checkId(String id) throws JSONException {
        if (!id.matches("[a-zA-Z0-9_:-][a-zA-Z0-9_.:-]{0,159}")) throw new JSONException("无效的同步标识");
    }

    void apply(JSONObject e) throws JSONException {
        if (e.getInt("schema") != 2) throw new JSONException("不支持此云端书架版本，请先升级应用");
        String id=e.getString("id"), source=e.getString("device"), target=e.getString("target");
        checkId(id); checkId(source); checkId(target);
        if (!seen.add(id)) return;
        long seq = e.getLong("seq");
        if (seq < 1 || seq >= 9007199254740991L || e.getLong("time") <= 0) throw new JSONException("云端记录顺序无效");
        clock=Math.max(clock,seq);
        JSONObject data=e.getJSONObject("data");
        String kind=e.getString("kind");
        switch (kind) {
            case "device":
            case "select":
            case "options":
                configure(source,target,kind,data);
                break;
            case "book":
            case "import":
            case "revert":
                if (!tombs.containsKey(target)) patch(target,data,e);
                break;
            case "trash":
                if (books.containsKey(target)) {
                    tombs.put(target,e);
                    for (JSONObject d : devices.values()) {
                        Set<String> selection=ids(d.getJSONArray("ids"));
                        if(selection.remove(target)) d.put("ids",new JSONArray(selection));
                    }
                }
                break;
            case "restore":
                JSONObject t = tombs.get(target);
                if (t != null && t.getString("id").equals(data.optString("trashId"))) tombs.remove(target);
                break;
            case "settings":
                for(String k:Arrays.asList("profile","font","theme","layout")) if(data.has(k)) globals.put(k,data.getJSONObject(k));
                break;
            case "statistics":
                JSONArray arr = data.getJSONArray("events");
                for (int i=0; i<arr.length(); i++) {
                    JSONObject stat=arr.getJSONObject(i);
                    stats.putIfAbsent(stat.getString("syncId"),stat);
                }
                break;
            default: throw new JSONException("云端出现新类型记录，请升级后再同步");
        }
        JSONObject author = devices.get(source);
        if (author != null) author.put("last",e.getLong("time"));
        events.add(e);
    }

    private void configure(String source,String target,String kind,JSONObject data) throws JSONException {
        JSONObject d=devices.get(target);
        if(d==null) {
            d=blankDevice(target,"未命名设备");
            devices.put(target,d);
        }
        switch(kind) {
            case "select":
                Set<String> selection=ids(d.getJSONArray("ids"));
                for(String key:ids(data.getJSONArray("ids"))) {
                    checkId(key);
                    if(data.getBoolean("on") && !tombs.containsKey(key)) selection.add(key);
                    else selection.remove(key);
                }
                d.put("ids",new JSONArray(selection));
                break;
            case "options":
                JSONObject override=new JSONObject();
                JSONObject opts=data.getJSONObject("options");
                for(String key:OPTIONS) if(opts.has(key) && !PRIVATE.contains(key)) override.put(key,opts.getBoolean(key));
                String book = data.getString("id");
                checkId(book);
                if(opts.length()==0) d.getJSONObject("overrides").remove(book);
                else if(override.length()==0) break;
                else d.getJSONObject("overrides").put(book,override);
                break;
            default:
                if(data.has("name")) d.put("name",data.getString("name"));
                for(String k:Arrays.asList("paused","removed")) if(data.has(k)) d.put(k,data.getBoolean(k));
                JSONObject changes=data.optJSONObject("options");
                if(changes!=null) for(String k:OPTIONS) {
                    if (changes.has(k) && (source.equals(target)||!PRIVATE.contains(k))) {
                        d.getJSONObject("options").put(k,changes.getBoolean(k));
                    }
                }
        }
    }

    private void patch(String target,JSONObject data,JSONObject event) throws JSONException {
        JSONObject b=books.get(target);
        if(b==null) {
            if (!data.has("content") || !data.has("title")) throw new JSONException("云端书籍缺少首次上传记录");
            b=new JSONObject().put("id",target);
            books.put(target,b);
        }
        for(String k:HEADER) if(!k.equals("id") && data.has(k)) b.put(k,data.get(k));
        for(String k:FIELDS) {
            if(k.equals("bookmarks") || k.equals("notes")) {
                String del=k.equals("notes")?"deletedNotes":"deletedBookmarks";
                if(data.has(k)||data.has(del)) {
                    JSONObject expected = event.has("annotationBase")
                            ? event.getJSONObject("annotationBase").optJSONObject(k) : null;
                    mergeAnnotations(b,data,k,del,expected);
                }
            } else if(data.has(k)) b.put(k,data.get(k));
        }
        if(data.has("progress")) {
            Map<String,JSONObject> heads=progressHeads.computeIfAbsent(target, ignored->new LinkedHashMap<>());
            for(String parent:ids(event.optJSONArray("parents"))) heads.remove(parent);
            heads.put(event.getString("id"),event);
        }
        b.put("modified",event.getLong("time"));
    }

    static Map<String,JSONObject> byId(JSONArray a) throws JSONException {
        Map<String,JSONObject> result=new TreeMap<>();
        if(a!=null) for(int i=0; i<a.length(); i++) {
            JSONObject one=a.getJSONObject(i);
            result.put(one.getString("syncId"),one);
        }
        return result;
    }

    static boolean distinctNotes(JSONObject a, JSONObject b) {
        return !a.optString("noteText").equals(b.optString("noteText"))
                || !a.optString("selectedText").equals(b.optString("selectedText"))
                || a.optInt("color", 0x66FFE08A) != b.optInt("color", 0x66FFE08A)
                || a.optInt("chapterIndex") != b.optInt("chapterIndex")
                || a.optInt("pageStartOffset") != b.optInt("pageStartOffset");
    }

    // The same edit may arrive on several devices or be retried after a failed local commit.
    static JSONObject noteCopy(JSONObject note) throws JSONException {
        return copy(note).put("syncId", "note-copy-" + digest(note));
    }

    private static void mergeAnnotations(JSONObject b, JSONObject data, String key, String deleted,
                                         JSONObject expected) throws JSONException {
        Map<String,JSONObject> entries=byId(b.optJSONArray(key));
        Set<String> tombs=ids(b.optJSONArray(deleted));
        for(String id:ids(data.optJSONArray(deleted))) {
            // Old events did not carry per-item hashes. Replay those exactly as originally written.
            JSONObject present = entries.get(id);
            if (expected != null && present != null && !digest(present).equals(expected.optString(id))) continue;
            entries.remove(id);
            tombs.add(id);
        }
        for(Map.Entry<String,JSONObject> item:byId(data.optJSONArray(key)).entrySet()){
            JSONObject present = entries.get(item.getKey());
            if (expected != null && present != null
                    && !digest(present).equals(expected.optString(item.getKey()))) {
                if ("notes".equals(key) && distinctNotes(present, item.getValue())) {
                    JSONObject sibling = noteCopy(item.getValue());
                    String siblingId = sibling.getString("syncId");
                    if (!tombs.contains(siblingId)) entries.putIfAbsent(siblingId, sibling);
                }
                // Bookmarks are unique by position. Never replace an unseen bookmark revision.
                continue;
            }
            entries.put(item.getKey(),item.getValue());
            tombs.remove(item.getKey());
        }
        b.put(key,new JSONArray(entries.values())).put(deleted,new JSONArray(tombs));
    }

    JSONObject revision(String eventId) throws JSONException {
        CloudLedger snapshot=new CloudLedger(Collections.emptyList());
        for(JSONObject e:events) {
            snapshot.apply(e);
            if (eventId.equals(e.getString("id"))) {
                JSONObject b=snapshot.books.get(e.getString("target"));
                if(b!=null) return copy(b);
            }
        }
        throw new JSONException("找不到这条云端历史");
    }
}
