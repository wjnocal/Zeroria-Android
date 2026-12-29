package com.wjnocal.novelreader.online;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Foreground refresh. Only confirmed feeds can be contacted. The default is manual. */
public final class ComicRuleChecks {
    private ComicRuleChecks() {}
    private static final ExecutorService QUEUE = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final long WINDOW = TimeUnit.HOURS.toMillis(24);
    public static final String OFFICIAL = ComicRuleCatalog.OFFICIAL;
    public static final String CHECK="check", INSTALL="install";

    public static SharedPreferences options(Context c) {
        return c.getSharedPreferences("comic_rule_checks",Context.MODE_PRIVATE);
    }

    public static String summary(Context c,String id) {
        SharedPreferences p=options(c);
        long at=p.getLong("time."+id,0L);
        if (at==0) return "";
        java.util.Date date = new java.util.Date(at);
        String time=android.text.format.DateFormat.getDateFormat(c).format(date)+" "
                +android.text.format.DateFormat.getTimeFormat(c).format(date);
        return time+" · "+p.getString("result."+id,"");
    }

    public static void record(Context c,String id,String status) {
        options(c).edit().putLong("time."+id,System.currentTimeMillis()).putString("result."+id,status).apply();
    }

    public static void record(Context c,ComicRuleStore.Preview preview,int applied) {
        String id=preview.owner();
        options(c).edit().putLong("time."+id,System.currentTimeMillis())
                .putString("result."+id,status(preview,applied))
                .putBoolean("pending."+id,preview.count()>applied).apply();
    }

    private static String status(int pending,int applied) {
        if (applied==0 && pending==0) return "已是最新";
        return (applied>0?"已更新 "+applied+" 项":"") +
                (pending>0?(applied>0?" · ":"")+pending+" 项待确认":"");
    }

    public static String status(ComicRuleStore.Preview p,int applied) {
        int blocked=p.unsupported.size();
        for (ComicRuleStore.Change item:p.changes) if (!item.same && !item.selectable) blocked++;
        int pending=p.count()-applied;
        String message=status(pending,applied);
        if (blocked==0) return message;
        return (pending+applied==0?"":message+" · ")+blocked+" 项不兼容，已保留原规则";
    }

    static int applySafe(ComicRuleStore store, ComicRuleStore.Preview preview) throws java.io.IOException {
        Set<String> keys=new HashSet<>();
        for (ComicRuleStore.Change row:preview.changes) if (row.automatic) keys.add(row.key);
        return keys.isEmpty()?0:store.apply(preview,keys,true);
    }

    static void onForeground(Context c) {
        Context app=c.getApplicationContext();
        SharedPreferences p=options(app);
        if (!p.getBoolean(CHECK,false) || !RUNNING.compareAndSet(false,true)) return;
        QUEUE.execute(()->{
            try {
                ComicRuleStore store=ComicRuleStore.get(app);
                if (!store.problem().isEmpty()) return;
                for (ComicRuleStore.Subscription s:store.subscriptions()) tryCheck(app,p,s.id,store);
                tryCheck(app,p,OFFICIAL,store);
            } finally { RUNNING.set(false); }
        });
    }

    private static void tryCheck(Context app, SharedPreferences p,String owner,ComicRuleStore store) {
        long age=System.currentTimeMillis()-p.getLong("time."+owner,0L);
        if ((age>=0 && age<WINDOW) || !p.getBoolean(CHECK,false)) return;
        try {
            ComicRuleStore.Preview preview=store.check(owner);
            if (!p.getBoolean(CHECK,false)) return;
            int applied=p.getBoolean(INSTALL,false)?applySafe(store,preview):0;
            record(app,preview,applied);
        } catch(Exception ignored) {
            record(app,owner,"未能更新，保留当前版本");
        }
    }
}
