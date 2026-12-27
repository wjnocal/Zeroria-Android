package com.wjnocal.novelreader.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;

import com.wjnocal.novelreader.LocalNetworkAccess;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import okhttp3.HttpUrl;
import okio.ByteString;

/** The selected account, protocol and device are bound before any network operation. */
public final class CloudSync {
    private CloudSync() {}

    static String space(SyncPreferences.Config c) {
        String url=c.url.trim();
        if (!url.endsWith("/")) url+="/";
        return ByteString.encodeUtf8(url+"\n"+c.username.trim()).sha256().hex();
    }

    // Backup can restore all of a user's books to another phone. Never treat that phone
    // as the previous device or let it replay this installation's queued requests.
    public static synchronized String localStoreName(Context ctx,String account) {
        SharedPreferences installation=ctx.getSharedPreferences("dav2_installation",Context.MODE_PRIVATE);
        String key=installation.getString("key","");
        if (key.isEmpty()) {
            key=UUID.randomUUID().toString();
            installation.edit().putString("key",key).apply();
        }
        return "dav2_"+key+"_"+account;
    }

    private static SharedPreferences prefs(Context ctx,SyncPreferences.Config config) {
        return ctx.getSharedPreferences(localStoreName(ctx,space(config)),Context.MODE_PRIVATE);
    }

    public static void connect(Context ctx,SyncPreferences.Config config) throws IOException {
        if(!SyncRepository.SYNC_LOCK.tryLock()) throw new IOException("请等待同步完成");
        try {
            boolean changed=!SyncPreferences.isEnabled(ctx) || !space(config).equals(space(SyncPreferences.get(ctx)));
            SharedPreferences p=prefs(ctx,config);
            if (changed && !p.getBoolean("enabled",false)) p.edit().putBoolean("choosing",true).apply();
            if (changed && p.getBoolean("enabled",false)) {
                // Books accumulated while using another account are not new arrivals for this one.
                excludeExisting(p,new SyncRepository(ctx));
            }
            SyncPreferences.save(ctx,config);
            if(changed) {
                SyncPreferences.setLastSync(ctx,p.getLong("last",0));
                SyncPreferences.setStatus(ctx,"连接已保存");
            }
        } finally { SyncRepository.SYNC_LOCK.unlock(); }
    }

    static void excludeExisting(SharedPreferences p,SyncRepository repo) throws IOException {
        Set<String> known=new HashSet<>(p.getStringSet("known",Collections.emptySet()));
        for (com.wjnocal.novelreader.data.BookEntity book : repo.database.bookDao().getAll())
            known.add(Long.toString(book.id));
        if (!p.edit().putStringSet("known",known).commit()) throw new IOException("无法保存当前书架范围");
    }

    static boolean recordRemoval(Context ctx,String key,long time) {
        SyncPreferences.Config config=SyncPreferences.get(ctx);
        if (!config.isComplete()) return false;
        SharedPreferences p=prefs(ctx,config);
        if (!p.getBoolean("enabled",false)) return false;
        p.edit().putLong("removed."+key,time).apply();
        return true;
    }

    static SharedPreferences eventOrigins(Context ctx) {
        return ctx.getSharedPreferences("dav_reading_origins",Context.MODE_PRIVATE);
    }

    public static boolean disconnect(Context ctx) {
        if (!SyncRepository.SYNC_LOCK.tryLock()) return false;
        try {
            SyncPreferences.clear(ctx);
            return true;
        } finally { SyncRepository.SYNC_LOCK.unlock(); }
    }

    public static String overview(Context ctx) {
        SharedPreferences p=prefs(ctx,SyncPreferences.get(ctx));
        return p.getInt("bookCount",0)+" 本书  ·  "+p.getInt("deviceCount",1)+" 台设备"
                + (p.getBoolean("auto",true)?"  ·  自动同步":"  ·  手动同步");
    }

    public static boolean enabled(Context ctx) {
        return prefs(ctx,SyncPreferences.get(ctx)).getBoolean("enabled",false);
    }

    public static boolean choosing(Context ctx) {
        return prefs(ctx,SyncPreferences.get(ctx)).getBoolean("choosing",false);
    }

    // New accounts must not silently publish the entire local library before a mode was chosen.
    public static void chooseMode(Context ctx,boolean wait) {
        prefs(ctx,SyncPreferences.get(ctx)).edit().putBoolean("choosing",wait).apply();
    }

    static boolean automatic(Context ctx) {
        SharedPreferences store=prefs(ctx,SyncPreferences.get(ctx));
        return !store.getBoolean("choosing",false) &&
                (!store.getBoolean("enabled",false)||store.getBoolean("auto",true));
    }

    static boolean pending(Context ctx) {
        SharedPreferences p=prefs(ctx,SyncPreferences.get(ctx));
        return p.contains("dirty") || p.contains("outbox");
    }

    public static int pendingCopies(Context ctx) {
        try {
            return new CloudOutbox(prefs(ctx,SyncPreferences.get(ctx))).size();
        } catch (Exception invalid) { return 0; }
    }

    static void markDirty(Context ctx) {
        SharedPreferences store=prefs(ctx,SyncPreferences.get(ctx));
        if(store.getBoolean("enabled",false)) store.edit().putLong("dirty",System.nanoTime()).apply();
    }

    static boolean wifi(Context ctx) {
        ConnectivityManager cm=ctx.getSystemService(ConnectivityManager.class);
        if(cm==null) return false;
        NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps!=null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    public static JSONObject run(Context ctx,String action,JSONObject args,SyncCancellationToken token) throws Exception {
        ctx=ctx.getApplicationContext();
        SyncPreferences.Config config=SyncPreferences.get(ctx);
        boolean configured=SyncPreferences.isEnabled(ctx);
        if (!configured) {
            if (!"local".equals(action)) throw new IllegalStateException("请先配置 WebDAV");
            return new JSONObject().put("configured",false).put("enabled",false);
        }
        SyncRepository repo=new SyncRepository(ctx);
        SharedPreferences p=prefs(ctx,config);
        if (args.has("space") && !space(config).equals(args.getString("space"))) throw new IllegalStateException("账号已切换");
        boolean offline="local".equals(action) || "clearQueue".equals(action);
        if (!offline) LocalNetworkAccess.requireAccess(ctx,HttpUrl.parse(config.url),"云端书架");
        WebDavClient client=offline?null:new WebDavClient(config,token).direct();
        if(!SyncRepository.SYNC_LOCK.tryLock()) throw new IllegalStateException("已有同步任务正在进行，请稍后刷新");
        try {
            if (!space(config).equals(space(SyncPreferences.get(ctx)))) throw new IllegalStateException("WebDAV 账号已变化");
            File cache=new File(ctx.getCacheDir(),"dav2/"+space(config));
            CloudSession session=new CloudSession(ctx,repo,client,token,p,cache,wifi(ctx));
            JSONObject result=session.run(action,args).put("space",space(config));
            if (!"automatic".equals(action) && result.optInt("pending")>0 && p.getBoolean("auto",true)
                    && !"local".equals(action) && !"refresh".equals(action)) {
                CloudRetryJob.schedule(ctx,result.optBoolean("waitingWifi"));
            }
            if ("sync".equals(action) || "automatic".equals(action)) {
                SyncPreferences.setLastSync(ctx,result.optLong("last"));
                SyncPreferences.setStatus(ctx,result.optString("message","已同步"));
            }
            return result;
        } catch (Exception failure) {
            if (failure instanceof IOException && !Thread.currentThread().isInterrupted() && p.getBoolean("enabled",false)
                    && ("upload".equals(action) || "download".equals(action) || "sync".equals(action))) {
                if ("sync".equals(action)) markDirty(ctx);
                if (pending(ctx) && automatic(ctx)) CloudRetryJob.schedule(ctx,false);
            }
            if ("sync".equals(action)||"automatic".equals(action)) {
                SyncPreferences.setStatus(ctx, failure instanceof InterruptedException ?
                        "同步已取消，保留本机变更" : "同步未完成，保留本机变更，稍后可重试");
            }
            throw failure;
        } finally {
            SyncRepository.SYNC_LOCK.unlock();
        }
    }

    static String device(SharedPreferences prefs) throws IOException {
        String id=prefs.getString("identity","");
        if(id.isEmpty()) {
            id=UUID.randomUUID().toString();
            if(!prefs.edit().putString("identity",id).commit()) throw new IOException("无法保存设备编号");
        }
        return id;
    }

    static String model() { return Build.MODEL==null || Build.MODEL.isEmpty() ? "Android" : Build.MODEL; }
}
