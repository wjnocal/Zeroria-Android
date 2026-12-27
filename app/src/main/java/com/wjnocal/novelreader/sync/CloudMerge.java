package com.wjnocal.novelreader.sync;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.*;

import static com.wjnocal.novelreader.sync.CloudLedger.*;

/** Three-way comparison. Each group has independent local and wire fingerprints because
 * a page/offset or a missing optional attribute may be normalized on this device. */
final class CloudMerge {
    final JSONObject patch = new JSONObject();
    final Set<String> pull = new LinkedHashSet<>();
    final Set<String> blocked = new LinkedHashSet<>();

    static boolean annotation(String f) { return f.equals("notes") || f.equals("bookmarks"); }
    static String deleted(String f) { return f.equals("notes") ? "deletedNotes" : "deletedBookmarks"; }

    static void remember(JSONObject baseline, JSONObject local, JSONObject remote, Set<String> fields) throws Exception {
        for (String f : fields) {
            if (!local.has(f) && !remote.has(f)) continue;
            JSONObject state=new JSONObject().put("here",digest(local.opt(f))).put("there",digest(remote.opt(f)));
            if(annotation(f)) {
                state.put("items",itemDigests(local.optJSONArray(f)));
                state.put("wireItems",itemDigests(remote.optJSONArray(f)));
            }
            baseline.put(f,state);
        }
    }

    private static JSONObject itemDigests(JSONArray entries) throws Exception {
        JSONObject result = new JSONObject();
        for (Map.Entry<String,JSONObject> row : byId(entries).entrySet()) {
            result.put(row.getKey(), digest(row.getValue()));
        }
        return result;
    }

    CloudMerge(JSONObject local, JSONObject remote, JSONObject baseline, Set<String> fields,
               Set<String> removed, boolean concurrentProgress, Boolean preferRemote) throws Exception {
        for(String f : fields) {
            JSONObject old=baseline.optJSONObject(f);
            if (annotation(f)) {
                compareAnnotations(f,local,remote,old,removed);
                continue;
            }
            String here=digest(local.opt(f)), there=digest(remote.opt(f));
            boolean position=f.equals("progress");
            if (position && preferRemote!=null) {
                JSONObject chosen=(preferRemote?remote:local).optJSONObject(f);
                if(chosen!=null) patch.put(f,chosen);
                if(preferRemote && chosen!=null) pull.add(f);
                continue;
            }
            if (position && concurrentProgress) { blocked.add(f); continue; }
            if (here.equals(there)) continue;
            boolean mine=old == null || !here.equals(old.optString("here"));
            boolean theirs=old == null || !there.equals(old.optString("there"));
            if (!remote.has(f)) {
                if(local.has(f) && mine) put(local,f);
            } else if (!local.has(f)) {
                pull.add(f);
            } else if (old == null && !position && !f.equals("content")) {
                // Joining an existing shared book for the first time must not publish local defaults.
                pull.add(f);
            } else if (mine && theirs) {
                if(position && !samePosition(local.getJSONObject(f),remote.getJSONObject(f))) blocked.add(f);
                else if(f.equals("content") && differentEdition(local.getJSONObject(f), remote.getJSONObject(f))) blocked.add(f);
                else pull.add(f);
            } else if (mine) put(local,f);
            else if(theirs) pull.add(f);
        }
        if(blocked.contains("content")) {
            // Do not apply positions or annotations against chapters from an unconfirmed edition.
            pull.clear();
            for(String k : ids(patch.names())) patch.remove(k);
            blocked.addAll(fields);
        }
    }

    private static boolean differentEdition(JSONObject a,JSONObject b) {
        JSONObject ca=a.optJSONObject("publicComic"), cb=b.optJSONObject("publicComic");
        if(ca!=null && cb!=null) return !ca.optString("source").equals(cb.optString("source"))
                || !ca.optString("id").equals(cb.optString("id"));
        return !a.optString("contentHash").equals(b.optString("contentHash"));
    }

    static boolean samePosition(JSONObject a,JSONObject b) {
        if(a.optInt("currentChapterIndex")!=b.optInt("currentChapterIndex")) return false;
        if(a.has("remoteChapterId") && b.has("remoteChapterId")
                && !a.optString("remoteChapterId").equals(b.optString("remoteChapterId"))) return false;
        int x=a.optInt("currentPageStartOffset"), y=b.optInt("currentPageStartOffset");
        if (x!=0 || y!=0) return x==y;
        return a.optInt("currentPageIndex")==b.optInt("currentPageIndex")
                && a.optInt("scrollY")==b.optInt("scrollY");
    }

    private void put(JSONObject local,String field) throws Exception {
        patch.put(field,local.get(field));
        if ("content".equals(field)) for(String k:HEADER) if(local.has(k)) patch.put(k,local.get(k));
    }

    private void compareAnnotations(String f,JSONObject local,JSONObject remote,JSONObject old,Set<String> removed)
            throws Exception {
        if (old!=null && digest(local.opt(f)).equals(old.optString("here"))
                && digest(remote.opt(f)).equals(old.optString("there")) && removed.isEmpty()) return;
        Map<String,JSONObject> here=byId(local.optJSONArray(f)), there=byId(remote.optJSONArray(f));
        Set<String> gone=ids(remote.optJSONArray(deleted(f)));
        JSONObject before=old==null?null:old.optJSONObject("items");
        JSONObject wire=old==null?null:old.optJSONObject("wireItems");
        if (wire == null) wire = before; // Older local baselines only stored one side.
        JSONArray added=new JSONArray(),deletedIds=new JSONArray();
        for(Map.Entry<String,JSONObject> row:here.entrySet()) {
            String key=row.getKey();
            JSONObject value=row.getValue(), other=there.get(key);
            boolean modified=before==null || !digest(value).equals(before.optString(key));
            if(other==null) {
                if(!gone.contains(key) || modified && before!=null && before.has(key)) added.put(value);
                else pull.add(f);
            } else if(!digest(value).equals(digest(other))) {
                boolean remoteEdited = wire == null || !digest(other).equals(wire.optString(key));
                if (modified && remoteEdited && f.equals("notes") && distinctNotes(value, other)) {
                    JSONObject sibling = noteCopy(value);
                    String siblingId = sibling.getString("syncId");
                    if (!there.containsKey(siblingId) && !here.containsKey(siblingId)) added.put(sibling);
                    pull.add(f);
                } else if(modified && (before!=null || value.optLong("updatedAt")>other.optLong("updatedAt"))) added.put(value);
                else pull.add(f);
            }
        }
        for(String key:there.keySet()) if(!here.containsKey(key)) {
            String tag=(f.equals("notes")?"note:":"bookmark:")+key;
            if(removed.contains(tag) && before!=null && before.has(key) && wire!=null && wire.has(key)
                    && wire.getString(key).equals(digest(there.get(key)))) deletedIds.put(key);
            else pull.add(f);
        }
        if(added.length()>0) patch.put(f,added);
        if(deletedIds.length()>0) patch.put(deleted(f),deletedIds);
    }
}
