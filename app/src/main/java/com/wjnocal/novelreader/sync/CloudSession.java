package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.SharedPreferences;

import com.wjnocal.novelreader.data.BookEntity;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.wjnocal.novelreader.sync.CloudLedger.*;

/** One operation in a single account. Called behind the same lock as the v1 synchronizer. */
final class CloudSession {
    final Context context;
    final SyncRepository repo;
    final WebDavClient client;
    final SyncCancellationToken token;
    final SharedPreferences prefs;
    final File cache;
    final boolean wifi;
    final CloudBooks shelf;
    final CloudDav dav;
    final CloudOutbox queue;
    final String me;
    final JSONObject baseline, extras;
    final Set<String> excluded, known, conflicts;
    final Map<String,JSONObject> legacy=new LinkedHashMap<>();
    final Set<String> deleted=new HashSet<>();
    // Do not remove future records, assignments or tombstones from the log itself.
    // This set limits what this client is allowed to expose, import and mutate.
    private final Set<String> protectedIds=new HashSet<>();
    private CloudLedger log;
    private JSONObject device;
    private boolean waiting, automatic;
    private String message="";
    private int sent, retained;

    CloudSession(Context ctx,SyncRepository repo,WebDavClient client,SyncCancellationToken token,
                 SharedPreferences prefs,File cache,boolean wifi) throws Exception {
        context=ctx;
        this.repo=repo;
        this.client=client;
        this.token=token;
        this.prefs=prefs;
        queue=new CloudOutbox(prefs);
        this.cache=cache;
        this.wifi=wifi;
        shelf=new CloudBooks(context,repo,client,token);
        dav=client==null?null:new CloudDav(client,token);
        me=CloudSync.device(prefs);
        baseline=new JSONObject(prefs.getString("baseline","{}"));
        extras=new JSONObject(prefs.getString("extras","{}"));
        excluded=set("excluded");
        known=set("known");
        conflicts=set("conflicts");
    }

    private Set<String> set(String name) {
        return new LinkedHashSet<>(prefs.getStringSet(name,Collections.emptySet()));
    }

    JSONObject run(String action,JSONObject args) throws Exception {
        token.throwIfCancelled();
        boolean enabled=prefs.getBoolean("enabled",false);
        if ("local".equals(action) || "clearQueue".equals(action)) {
            JSONObject summary=new JSONObject(prefs.getString("summary","{}"));
            if ("clearQueue".equals(action)) {
                queue.clear();
                summary.put("message","已取消待传输任务");
            }
            return decorate(summary,enabled);
        }
        if (enabled && ("upload".equals(action) || "download".equals(action))) {
            if (prefs.getBoolean("paused",false)) throw new IllegalStateException("请先恢复本机同步");
            queue.add(shelf,action,args);
        }
        try {
            return perform(action,args,enabled);
        } catch (Exception failure) {
            // Network failures leave explicit copy requests available for retry. A cancelled
            // operation or a rejected request must not be replayed behind the user's back.
            try { token.throwIfCancelled(); }
            catch (InterruptedException cancelled) { queue.cancelAdded(); throw cancelled; }
            if (!(failure instanceof IOException)) queue.cancelAdded();
            throw failure;
        }
    }

    private JSONObject perform(String action,JSONObject args,boolean enabled) throws Exception {
        automatic="automatic".equals(action);
        boolean syncing=automatic || action.equals("sync");
        if (!enabled && !action.equals("enable")) throw new IllegalStateException("请先启用云端书架");
        long dirty=prefs.getLong("dirty",0);
        if(action.equals("enable")) {
            dav.ensure();
            message="云端书架已启用，选择需要同步的书籍即可";
        }
        log=new CloudLedger(dav.read(cache));
        protectedIds.addAll(shelf.localOnlyIds());
        for(Map.Entry<String,JSONObject> e:log.books.entrySet()) {
            if(PublicComicSync.unknownRecord(e.getValue())) protectedIds.add(e.getKey());
        }
        // A stale UI or a previously queued copy must not override a newer client's record.
        for(String key:queue.keys()) if(protectedIds.contains(key)) queue.drop(key);
        device=log.devices.get(me);
        if(device==null) {
            if(!action.equals("enable")) throw new IllegalStateException("未找到本机登记信息，已停止写入，请检查云端目录");
            send("device",me,new JSONObject().put("name",CloudSync.model()));
            device=log.devices.get(me);
        }
        if(!enabled) {
            if(!prefs.edit().putBoolean("enabled",true).putBoolean("choosing",false).commit())
                throw new IOException("无法保存同步模式");
        }
        boolean paused=device.optBoolean("paused") || device.optBoolean("removed");
        if(automatic && (!options().optBoolean("auto") || paused)) return finish(false,dirty);
        if(paused && !Arrays.asList("enable","device","refresh").contains(action))
            throw new IllegalStateException("本设备已暂停或移除，请先在设备管理中恢复");
        if(paused && action.equals("device") && !me.equals(args.optString("device")))
            throw new IllegalStateException("请先恢复本机同步");
        for (String key : prefs.getAll().keySet())
            if (key.startsWith("removed.")) deleted.add(key.substring("removed.".length()));
        if(!protectedIds.isEmpty() && Arrays.asList("select","download","removeLocal","trash","restore").contains(action)) {
            Set<String> selected=requested(args);
            selected.removeAll(protectedIds);
            if(selected.isEmpty()) {
                message="此漫画来源尚不支持同步，已保留两端副本";
                return finish(false,dirty);
            }
            args=copy(args).put("ids",new JSONArray(selected));
        }
        switch(action) {
            case "refresh": case "enable": break;
            case "device": case "options": configure(action,args); break;
            case "preview": preview(); break;
            case "migrate":
                preview();
                int count=0;
                for(String id:requested(args)) {
                    JSONObject old=legacy.get(id);
                    if(old==null || log.books.containsKey(id)) continue;
                    checkPayload(old);
                    send("import",id,old);
                    count++;
                }
                message="已导入 "+count+" 本，旧版清单保持原样";
                break;
            case "upload":
                upload(requested(args),"sync".equals(args.getString("mode")),false);
                break;
            case "exclude":
                Set<String> off=new LinkedHashSet<>();
                Set<String> targets=requested(args);
                for(JSONObject row:localRows()) if(targets.contains(row.getString("localId"))) {
                    excluded.add(row.getString("localId"));
                    queue.drop(row.optString("id"));
                    String id=row.optString("id");
                    if(log.books.containsKey(id)) off.add(id);
                }
                if(!off.isEmpty()) assign(me,off,false);
                message="已设为仅留本机，云端副本保持不变";
                break;
            case "select":
                String target=args.getString("device");
                Set<String> selected=requested(args);
                boolean on="sync".equals(args.getString("mode"));
                assign(target,selected,on);
                if(me.equals(target) && on) {
                    for(String id:selected) one(active(id),null);
                }
                message=me.equals(target)?(on?"已加入本机同步":"已停止本机同步，保留两端副本"):"设备书单已更新，将在对方下次同步时生效";
                break;
            case "download":
                for(String id:requested(args)) {
                    JSONObject row=active(id);
                    if(repo.database.bookDao().getBySyncId(id)!=null) { queue.drop(id); continue; }
                    if(!canTransfer(row)) { waiting=true; continue; }
                    Set<String> groups=fields(device,row);
                    groups.add("content");
                    shelf.apply(row,groups);
                    rememberLocal(id,row,groups);
                    queue.drop(id);
                }
                message="已保留本机副本，同步选择未改变";
                break;
            case "removeLocal":
                Set<String> remove=requested(args);
                for(String id:remove) {
                    if(!safeToRemove(id)) throw new IllegalStateException("有未同步的本机内容，请先备份或同步");
                    shelf.verifyPayload(active(id));
                }
                assign(me,remove,false);
                for(String id:remove) {
                    if(safeToRemove(id)) {
                        shelf.remove(id);
                        baseline.remove(id);
                        conflicts.remove(id);
                    }
                }
                message="已移除已同步的本机副本，保留云端";
                break;
            case "trash":
                for(String id:requested(args)) {
                    JSONObject b=active(id);
                    if(args.optBoolean("all")) {
                        checkPayload(b);
                        if (!canTransfer(b)) throw new IllegalStateException("请连接 Wi-Fi 校验云端副本后再删除");
                        shelf.verifyPayload(b);
                    }
                    send("trash",id,new JSONObject().put("all",args.optBoolean("all")));
                    conflicts.remove(id);
                    if(args.optBoolean("all")) applyRemoval(id,true);
                }
                message="已移至云端回收站，30 天内可恢复";
                break;
            case "restore":
                for(String id:requested(args)) {
                    JSONObject tomb=log.tombs.get(id);
                    if(tomb==null || expired(tomb)) throw new IllegalStateException("该记录已恢复或已过期");
                    checkPayload(log.books.get(id));
                    send("restore",id,new JSONObject().put("trashId",tomb.getString("id")));
                }
                message="已恢复至云端，请重新选择需要的设备";
                break;
            case "resolve":
                String id=args.getString("id");
                if(protectedIds.contains(id)) {message="此漫画来源尚不支持同步"; break;}
                if(!conflicts.contains(id)) throw new IllegalStateException("进度已变化，请刷新");
                one(active(id),args.getBoolean("remote"));
                break;
            case "revert":
                revert(args.getString("id"));
                break;
            case "automatic": case "sync":
                synchronize();
                break;
            default: throw new IllegalArgumentException("不支持的云端操作");
        }
        return finish(syncing,dirty);
    }

    private JSONObject options() throws JSONException { return device.getJSONObject("options"); }

    private List<JSONObject> localRows() throws Exception {
        JSONArray rows=shelf.list();
        List<JSONObject> books=new ArrayList<>();
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            if(!protectedIds.contains(row.getString("id"))) books.add(row);
        }
        return books;
    }

    private Set<String> requested(JSONObject args) throws JSONException {
        Set<String> keys=ids(args.getJSONArray("ids"));
        if(keys.isEmpty()) throw new JSONException("请至少选择一本书");
        for(String k:keys) checkId(k);
        return keys;
    }

    private JSONObject active(String id) {
        JSONObject book=log.books.get(id);
        if(book==null || protectedIds.contains(id) || log.tombs.containsKey(id)) throw new IllegalStateException("云端书籍已变化，请刷新");
        return book;
    }

    private void send(String kind,String target,JSONObject patch) throws Exception {
        token.throwIfCancelled();
        if((Arrays.asList("book","import","trash","restore","revert").contains(kind) && protectedIds.contains(target))
                || PublicComicSync.unknownRecord(patch)) throw new IllegalStateException("此漫画来源尚不支持同步");
        JSONObject event=log.event(me,kind,target,patch);
        dav.append(event);
        log.apply(event);
        sent++;
    }

    private void configure(String action,JSONObject args) throws Exception {
        if("options".equals(action) && protectedIds.contains(args.optString("id"))) {
            message="此漫画来源尚不支持同步";
            return;
        }
        String target=args.getString("device");
        JSONObject old=log.devices.get(target);
        if(old==null) throw new IllegalArgumentException("找不到该设备");
        JSONObject changes=new JSONObject(args,new String[]{"name","paused","removed","id","options"});
        JSONObject opt=changes.optJSONObject("options");
        if(opt!=null && opt.optBoolean("newBooks") && target.equals(me) && !options().optBoolean("newBooks")) {
            for(JSONObject row:localRows()) known.add(row.getString("localId"));
            saveBaseline();
        }
        if(changes.has("name")) {
            String name=changes.getString("name").trim();
            if(name.isEmpty() || name.length()>64) throw new IllegalArgumentException("设备名应为 1 至 64 个字符");
            changes.put("name",name);
        }
        send(action,target,changes);
        message=target.equals(me)?"设置已保存":"已保存，对方下次同步时生效";
    }

    private void assign(String deviceId,Set<String> ids,boolean on) throws Exception {
        JSONObject d=log.devices.get(deviceId);
        if(d==null || d.optBoolean("removed")) throw new IllegalStateException("设备已移除");
        for(String id:ids) if(on) active(id);
        send("select",deviceId,new JSONObject().put("ids",new JSONArray(ids)).put("on",on));
        if(me.equals(deviceId)) for(String id:ids) {
            if(!on) conflicts.remove(id);
            queue.drop(id);
            BookEntity b=repo.database.bookDao().getBySyncId(id);
            if(b!=null) {
                known.add(Long.toString(b.id));
                if(on) excluded.remove(Long.toString(b.id));
            }
        }
    }

    private void checkPayload(JSONObject b) throws Exception {
        JSONObject obj=b.getJSONObject("content");
        if(obj.has("publicComic")) return;
        String hash=obj.optString("contentHash");
        if(!hash.matches("[0-9a-f]{64}") || !client.exists(SyncRepository.ROOT+"objects/"+hash+".zip"))
            throw new IllegalStateException("云端正文缺失，已保留本机副本");
    }

    private void preview() throws Exception {
        Map<String,Long> removed=new HashMap<>(),versions=new HashMap<>();
        List<JSONObject> sources=new ArrayList<>();
        Set<String> unknown=new HashSet<>(protectedIds);
        for(String name:new String[]{"manifest.json","comics.json"}) {
            byte[] data=client.getEvent(SyncRepository.ROOT+name,16*1024*1024);
            if(data==null) continue;
            JSONObject manifest=new JSONObject(new String(data,StandardCharsets.UTF_8));
            if(manifest.optInt("schema")!=1) throw new IllegalArgumentException("旧清单版本不受支持");
            JSONArray tombs=manifest.optJSONArray("tombstones");
            if(tombs!=null) for(int i=0;i<tombs.length();i++) {
                JSONObject tomb=tombs.getJSONObject(i);
                String key=tomb.getString("type")+":"+tomb.getString("syncId");
                removed.put(key, Math.max(removed.getOrDefault(key,0L),tomb.getLong("deletedAt")));
            }
            for(String nameOfGroup:new String[]{"books","localArchives"}) {
                JSONArray items=manifest.optJSONArray(nameOfGroup);
                if(items==null) continue;
                for(int i=0;i<items.length();i++) {
                    JSONObject item=items.getJSONObject(i);
                    if(PublicComicSync.unknown(item)) unknown.add(item.optString("syncId"));
                }
            }
            sources.add(manifest);
        }
        for(JSONObject manifest:sources) {
            for(String nameOfGroup:new String[]{"books","localArchives"}) {
                JSONArray books=manifest.optJSONArray(nameOfGroup);
                if(books==null) continue;
                for(int i=0;i<books.length();i++) {
                    JSONObject raw=books.getJSONObject(i);
                    if(unknown.contains(raw.optString("syncId"))) continue;
                    String id=raw.getString("syncId");
                    checkId(id);
                    if(log.books.containsKey(id) || raw.optInt("totalChapters",1)<1) continue;
                    if("remote-manga".equals(raw.optString("fileType")) && !raw.has("publicComic") && !raw.has("archivePages")) continue;
                    if(!raw.has("publicComic") && !raw.optString("contentHash").matches("[0-9a-f]{64}")) continue;
                    long stamp=raw.optLong("updatedAt",1);
                    if(removed.getOrDefault("book:"+id,0L)>=stamp || versions.getOrDefault(id,0L)>stamp) continue;
                    versions.put(id,stamp);
                    JSONObject entry=shelf.legacy(raw,manifest);
                    if(entry==null) continue;
                    for(String f:Arrays.asList("bookmarks","notes")) {
                        JSONArray list=entry.getJSONArray(f);
                        for(int j=list.length()-1;j>=0;j--) {
                            JSONObject item=list.getJSONObject(j);
                            if(removed.getOrDefault((f.equals("notes")?"note:":"bookmark:")+item.getString("syncId"),0L)
                                    >=item.optLong("updatedAt",1)) list.remove(j);
                        }
                    }
                    legacy.put(id,entry);
                }
            }
        }
    }

    private void upload(Set<String> localIds, boolean continuous, boolean newOnly) throws Exception {
        Set<String> uploaded=new LinkedHashSet<>();
        for(JSONObject row:localRows()) {
            String key=row.getString("localId");
            if (!localIds.contains(key)) continue;
            String id=row.getString("id");
            if(log.tombs.containsKey(id)) throw new IllegalStateException("请先从云端回收站恢复这本书");
            if(log.books.containsKey(id)) {
                if(newOnly) continue;
                one(active(id),null);
            } else {
                Set<String> groups=fields(device,row);
                if(!groups.contains("content") && newOnly) continue;
                if(!canTransfer(row)) { waiting=true; continue; }
                // Manually uploading a new book explicitly includes a copy, even when subsequent
                // automatic downloads of this format are disabled.
                groups.add("content");
                JSONObject record=shelf.exportBook(row.getLong("localId"),groups,true);
                id=record.getString("id");
                checkId(id);
                send("book",id,record);
                // Never mark an edit made while the PUT was in flight as already uploaded.
                JSONObject base=new JSONObject();
                CloudMerge.remember(base,record,record,groups);
                baseline.put(id,base);
            }
            uploaded.add(id);
            known.add(key);
            excluded.remove(key);
        }
        if (!uploaded.isEmpty()) assign(me,uploaded,continuous);
        if(!newOnly) message="已处理 "+uploaded.size()+" 本书";
    }

    private boolean canTransfer(JSONObject row) throws JSONException {
        return !options().optBoolean("wifi") || wifi || row.optBoolean("comic") &&
                !row.optBoolean("archive") && row.optString("fileType").equals("remote-manga");
    }

    private void replayCopies() throws Exception {
        for(String key:queue.keys()) {
            token.throwIfCancelled();
            if(log.tombs.containsKey(key)) { queue.drop(key); continue; }
            String mode=queue.mode(key);
            BookEntity local=repo.database.bookDao().getBySyncId(key);
            if("download".equals(mode)) {
                if(local==null && log.books.containsKey(key)) {
                    JSONObject record=active(key);
                    if(!canTransfer(record)) { waiting=true; continue; }
                    Set<String> groups=fields(device,record);
                    groups.add("content");
                    shelf.apply(record,groups);
                    rememberLocal(key,record,groups);
                }
                queue.drop(key);
            } else if(local==null) {
                queue.drop(key);
            } else {
                upload(Collections.singleton(Long.toString(local.id)),"sync".equals(mode),false);
            }
        }
    }

    private void synchronize() throws Exception {
        replayCopies();
        for(Map.Entry<String,JSONObject> t:log.tombs.entrySet()) {
            if(!protectedIds.contains(t.getKey()) && t.getValue().getJSONObject("data").optBoolean("all") && baseline.has(t.getKey()))
                applyRemoval(t.getKey(),false);
        }
        Set<String> selected=ids(device.getJSONArray("ids"));
        Set<String> stale=new LinkedHashSet<>(),fresh=new LinkedHashSet<>();
        for (String id:selected) {
            token.throwIfCancelled();
            if(protectedIds.contains(id)||!log.books.containsKey(id)||log.tombs.containsKey(id)) continue;
            if(repo.database.bookDao().getBySyncId(id)==null && baseline.has(id) && deleted.contains("book:"+id)) {
                // A deletion from the normal bookshelf is local, never a broadcast tombstone.
                stale.add(id);
                continue;
            }
            one(active(id),null);
        }
        if(!stale.isEmpty()) assign(me,stale,false);
        if(options().optBoolean("newBooks")) {
            for(JSONObject b:localRows()) {
                String key=b.getString("localId");
                if(!excluded.contains(key) && !known.contains(key) && !log.books.containsKey(b.getString("id")))
                    fresh.add(key);
            }
            if(!fresh.isEmpty()) upload(fresh,true,true);
        }
        CloudExtras.sync(context,repo,client,token,log,options(),extras,(kind,data)->send(kind,me,data));
        if(System.currentTimeMillis()-device.optLong("last")>86400000L)
            send("device",me,new JSONObject());
        message=sent==0?"同步完成 · 已是最新":"同步完成 · 提交 "+sent+" 项变更";
    }

    private void applyRemoval(String id,boolean verified) throws Exception {
        if(!baseline.has(id) || repo.database.bookDao().getBySyncId(id)==null) return;
        if(!canTransfer(log.books.get(id))) { waiting=true; return; }
        if(!safeToRemove(id)) {
            retained++;
            return;
        }
        if (!verified) shelf.verifyPayload(log.books.get(id));
        if(!safeToRemove(id)) throw new IllegalStateException("校验期间本机已变化，未删除");
        shelf.remove(id);
        baseline.remove(id);
        conflicts.remove(id);
        saveBaseline();
    }

    private boolean safeToRemove(String id) throws Exception {
        BookEntity local=repo.database.bookDao().getBySyncId(id);
        JSONObject base=baseline.optJSONObject(id);
        if(local==null || base==null || !base.has("content") || conflicts.contains(id)) return false;
        Set<String> check=new LinkedHashSet<>(FIELDS);
        if(local.syncContentHash.isEmpty() && !local.isRemoteManga()) return false;
        JSONObject now=shelf.snapshot(local.id,check);
        for(String f:check) {
            if(base.has(f)) {
                if(!base.getJSONObject(f).optString("here").equals(digest(now.opt(f)))) return false;
            } else if(CloudMerge.annotation(f) && now.getJSONArray(f).length()>0) return false;
            else if("progress".equals(f) && !CloudMerge.samePosition(now.getJSONObject(f),new JSONObject())) return false;
            else if("finished".equals(f) && local.finishedAt>0) return false;
        }
        return true;
    }

    private boolean divergent(String id) throws Exception {
        Map<String,JSONObject> heads=log.progressHeads.get(id);
        if(heads==null || heads.size()<2) return false;
        JSONObject winner=active(id).getJSONObject("progress");
        for(JSONObject e:heads.values()) if(!CloudMerge.samePosition(winner,e.getJSONObject("data").getJSONObject("progress"))) return true;
        return false;
    }

    private void one(JSONObject remote,Boolean preferRemote) throws Exception {
        String id=remote.getString("id");
        BookEntity existing=repo.database.bookDao().getBySyncId(id);
        Set<String> groups=fields(device,remote);
        if(!groups.contains("progress")) conflicts.remove(id);
        if(existing==null && !groups.contains("content")) return;
        if(groups.contains("content") && !canTransfer(remote)) {
            JSONObject content=remote.getJSONObject("content");
            if(existing==null || !existing.syncContentHash.endsWith(content.optString("contentHash"))
                    || existing.syncContentHash.isEmpty()) {
                waiting=true;
                if(existing==null) return;
                groups.remove("content");
            }
        }
        if(existing==null) {
            shelf.apply(remote,groups);
            rememberLocal(id,remote,groups);
            return;
        }
        if(groups.isEmpty()) return;
        JSONObject base=baseline.optJSONObject(id);
        if(base==null) base=new JSONObject();
        JSONObject local=shelf.exportBook(existing.id,groups,false);
        CloudMerge plan=new CloudMerge(local,remote,base,groups,deleted,divergent(id),preferRemote);
        if(plan.blocked.contains("content")) {
            throw new IllegalStateException("《"+remote.optString("title")+"》两端正文版本不同，已保留原件，请核对后重新上传");
        }
        if(plan.blocked.contains("progress")) conflicts.add(id);
        else conflicts.remove(id);
        if(plan.patch.length()>0) {
            send("book",id,plan.patch);
            remote=active(id);
        }
        if(!plan.pull.isEmpty()) {
            JSONObject current=shelf.exportBook(existing.id,groups,false);
            if(!digest(current).equals(digest(local))) throw new IllegalStateException("同步期间本机发生变化，已保留修改，请再次同步");
            shelf.apply(remote,plan.pull,local);
        }
        groups.removeAll(plan.blocked);
        // Capture exactly what was sent. A reader may have written a newer position during upload.
        if(plan.pull.isEmpty()) {
            CloudMerge.remember(base,local,remote,groups);
            baseline.put(id,base);
        } else rememberLocal(id,remote,groups);
    }

    private void rememberLocal(String id,JSONObject record,Set<String> groups) throws Exception {
        BookEntity book=repo.database.bookDao().getBySyncId(id);
        if(book==null) return;
        known.add(Long.toString(book.id));
        JSONObject base=baseline.optJSONObject(id);
        if(base==null) base=new JSONObject();
        CloudMerge.remember(base,shelf.exportBook(book.id,groups,false),record,groups);
        baseline.put(id,base);
    }

    private void revert(String revision) throws Exception {
        JSONObject historic=log.revision(revision);
        String id=historic.getString("id");
        if(protectedIds.contains(id) || PublicComicSync.unknownRecord(historic)) {
            message="此历史版本的漫画来源尚不支持同步";
            return;
        }
        JSONObject current=active(id);
        checkPayload(historic);
        for(String k:Arrays.asList("notes","bookmarks")) {
            Set<String> deletedIds=byId(current.optJSONArray(k)).keySet();
            deletedIds.removeAll(byId(historic.optJSONArray(k)).keySet());
            historic.put(CloudMerge.deleted(k),new JSONArray(deletedIds));
        }
        send("revert",id,historic);
        message="历史版本已恢复至云端，本机可立即同步";
    }

    private static boolean expired(JSONObject tomb) {
        return System.currentTimeMillis()-tomb.optLong("time")>=RETENTION;
    }

    private void saveBaseline() throws IOException {
        if(!prefs.edit().putString("baseline",baseline.toString()).putString("extras",extras.toString())
                .putStringSet("excluded",new HashSet<>(excluded)).putStringSet("known",new HashSet<>(known))
                .putStringSet("conflicts",new HashSet<>(conflicts)).commit()) throw new IOException("本机同步状态保存失败");
    }

    private JSONObject finish(boolean syncing,long dirty) throws Exception {
        token.throwIfCancelled();
        saveBaseline();
        SharedPreferences.Editor ed=prefs.edit();
        if(syncing && !waiting && queue.size()==0) {
            ed.putLong("last",System.currentTimeMillis());
            if(prefs.getLong("dirty",0)==dirty) ed.remove("dirty");
        }
        if(waiting) {
            message="部分正文等待 Wi-Fi，连接后请再次同步";
            if (syncing || queue.size()==0) ed.putLong("dirty",System.nanoTime());
        }
        Set<String> visibleConflicts=new HashSet<>(conflicts);
        visibleConflicts.removeAll(protectedIds);
        if(!visibleConflicts.isEmpty()) message="有 "+visibleConflicts.size()+" 本书需要选择阅读进度";
        if (retained>0) message+=" · "+retained+" 本有本机修改，已保留副本";
        JSONObject summary=summary();
        ed.putBoolean("paused",device.optBoolean("removed")||device.optBoolean("paused"));
        ed.putInt("bookCount",summary.getJSONArray("books").length()).putInt("deviceCount",log.devices.size())
                .putString("summary",summary.toString()).putBoolean("auto",options().optBoolean("auto")
                && !device.optBoolean("removed") && !device.optBoolean("paused")).apply();
        if(!legacy.isEmpty()) {
            JSONArray rows=new JSONArray();
            for(JSONObject b:legacy.values()) rows.put(row(b));
            summary.put("legacy",rows);
        }
        return decorate(summary,true).put("waitingWifi",waiting).put("message",message.isEmpty()?"操作已完成":message);
    }

    private JSONObject row(JSONObject b) throws Exception {
        JSONObject row=new JSONObject();
        for(String k:HEADER) if(b.has(k)) row.put(k,b.get(k));
        JSONObject progress=b.optJSONObject("progress");
        if (progress!=null && conflicts.contains(b.getString("id"))) row.put("progress",progress);
        return row.put("chapter",progress==null?0:progress.optInt("currentChapterIndex"))
                .put("updatedAt",b.optLong("modified")).put("conflict",conflicts.contains(b.getString("id")));
    }

    private JSONObject summary() throws Exception {
        JSONArray books=new JSONArray(),trash=new JSONArray(),history=new JSONArray();
        Map<String,JSONArray> assignment=new HashMap<>();
        for(JSONObject d:log.devices.values()) if(!d.optBoolean("removed"))
            for(String id:ids(d.getJSONArray("ids"))) assignment.computeIfAbsent(id,k->new JSONArray()).put(d.getString("id"));
        Set<String> selected=ids(device.getJSONArray("ids"));
        for(JSONObject record:log.books.values()) {
            String id=record.getString("id");
            if(protectedIds.contains(id)) continue;
            JSONObject b=row(record).put("devices",assignment.getOrDefault(id,new JSONArray()))
                    .put("selected",selected.contains(id));
            JSONObject tomb=log.tombs.get(id);
            if(tomb==null) books.put(b);
            else if(!expired(tomb)) trash.put(b.put("deletedAt",tomb.getLong("time")));
        }
        for(int i=log.events.size()-1;i>=0 && history.length()<200;i--) {
            JSONObject e=log.events.get(i);
            String target=e.getString("target"),kind=e.getString("kind");
            if(protectedIds.contains(target) || PublicComicSync.unknownRecord(e.optJSONObject("data"))) continue;
            JSONObject d=log.devices.get(e.getString("device"));
            JSONObject b=log.books.get(target);
            String text;
            switch(kind) {
                case "book": text=e.getJSONObject("data").has("content")?"上传书籍":"更新阅读数据"; break;
                case "import": text="导入旧版书籍";break;
                case "revert": text="恢复历史版本";break;
                case "select":text=e.getJSONObject("data").optBoolean("on")?"分配书籍":"取消分配";break;
                case "trash":text="移至回收站";break;
                case "restore":text="恢复云端书籍";break;
                case "device":text="更新设备";break;
                case "statistics":text="同步阅读时长";break;
                default:text="更新同步设置";
            }
            String name=d==null?"其他设备":d.optString("name");
            JSONObject item=new JSONObject().put("time",e.getLong("time"))
                    .put("text",name+" · "+text+(b==null?"":" · "+b.optString("title")));
            if(b!=null && !log.tombs.containsKey(target) && Arrays.asList("book","import","revert").contains(kind))
                item.put("id",e.getString("id")).put("bookId",target);
            history.put(item);
        }
        JSONArray devices=new JSONArray();
        for(JSONObject d:log.devices.values()) {
            if(protectedIds.isEmpty()) { devices.put(d); continue; }
            JSONObject shown=copy(d);
            Set<String> ids=ids(d.getJSONArray("ids"));
            ids.removeAll(protectedIds);
            for(String id:protectedIds) shown.getJSONObject("overrides").remove(id);
            devices.put(shown.put("ids",new JSONArray(ids)));
        }
        return new JSONObject().put("books",books).put("trash",trash).put("devices",devices)
                .put("history",history);
    }

    private JSONObject decorate(JSONObject result,boolean enabled) throws Exception {
        Map<String,JSONObject> remote=new HashMap<>();
        JSONArray cloud=result.optJSONArray("books");
        if(cloud!=null) for(int i=0;i<cloud.length();i++) remote.put(cloud.getJSONObject(i).getString("id"),cloud.getJSONObject(i));
        JSONArray local=new JSONArray();
        for(JSONObject row:localRows()) {
            JSONObject other=remote.get(row.getString("id"));
            row.put("excluded",excluded.contains(row.getString("localId"))).put("cloud",other!=null);
            if(other!=null) {
                if (other.optBoolean("conflict")) {
                    JSONObject position=shelf.snapshot(row.getLong("localId"),Collections.singleton("progress")).getJSONObject("progress");
                    other.put("localProgress",position);
                    row.put("localProgress",position).put("progress",other.optJSONObject("progress"));
                }
                other.put("localId",row.getLong("localId")).put("localChapter",row.optInt("chapter"));
                row.put("selected",other.optBoolean("selected")).put("conflict",other.optBoolean("conflict"))
                        .put("devices",other.optJSONArray("devices")).put("localChapter",row.optInt("chapter"))
                        .put("chapter",other.optInt("chapter"));
            }
            local.put(row);
        }
        return result.put("configured",true).put("me",me).put("enabled",enabled).put("local",local)
                .put("pendingCopies",queue.size()).put("last",prefs.getLong("last",0)).put("pending",Math.max(queue.size(),prefs.contains("dirty")?1:0));
    }
}
