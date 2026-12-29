package com.wjnocal.novelreader.sync;

import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Only explicit copy requests may be queued. Never replay a deletion or a device policy change.
 * Book data itself stays in Room; use stable identifiers rather than a reusable local row number.
 */
final class CloudOutbox {
    private final SharedPreferences prefs;
    private final JSONObject requests;
    private final List<String> added = new ArrayList<>();

    CloudOutbox(SharedPreferences prefs) throws Exception {
        this.prefs=prefs;
        requests=new JSONObject(prefs.getString("outbox","{}"));
    }

    void add(CloudBooks shelf, String action, JSONObject args) throws Exception {
        Set<String> keys=CloudLedger.ids(args.getJSONArray("ids"));
        if ("upload".equals(action) && !"once".equals(args.optString("mode"))
                && !"sync".equals(args.optString("mode"))) throw new IllegalArgumentException("上传方式无效");
        for(String key:keys) {
            String id=key;
            if("upload".equals(action)) {
                long localId=Long.parseLong(key);
                if(shelf.localOnly(localId)) continue;
                id=shelf.exportBook(localId,Collections.emptySet(),false).getString("id");
            }
            CloudLedger.checkId(id);
            added.add(id);
            requests.put(id,action.equals("upload") ? args.getString("mode") : "download");
        }
        save();
    }

    void drop(String id) throws IOException {
        if(requests.remove(id)!=null) save();
    }

    void cancelAdded() throws IOException {
        if (added.isEmpty()) return;
        for (String id : added) requests.remove(id);
        save();
    }

    void clear() throws Exception {
        for (String id : keys()) requests.remove(id);
        save();
    }

    int size() { return requests.length(); }

    List<String> keys() throws Exception {
        return new ArrayList<>(CloudLedger.ids(requests.names()));
    }

    String mode(String id) { return requests.optString(id); }

    private void save() throws IOException {
        SharedPreferences.Editor update=prefs.edit();
        if(requests.length()==0) update.remove("outbox");
        else update.putString("outbox",requests.toString());
        if(!update.commit()) throw new IOException("无法保存待传输书单");
    }
}
