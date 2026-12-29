package com.wjnocal.novelreader;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.Build;
import com.wjnocal.novelreader.online.*;
import java.util.concurrent.*;

public final class ComicJobs extends JobService {
    private static final int UPDATES=41731,DOWNLOADS=41732;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ConcurrentHashMap<Integer,JobParameters> active=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer,Future<?>> jobs=new ConcurrentHashMap<>();
    static void schedule(Context context,boolean periodic) {
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        SharedPreferences p=ChapterCatalog.prefs(context);
        int id=periodic?UPDATES:DOWNLOADS;
        if (periodic && !p.getBoolean("reminders",false)) {scheduler.cancel(id);return;}
        boolean wifi=p.getBoolean(periodic?"updatesWifi":"wifiOnly",!periodic);
        JobInfo existing=scheduler.getPendingJob(id);
        if (existing!=null && existing.getExtras().containsKey("wifi")
                && existing.getExtras().getBoolean("wifi")==wifi) return;
        android.os.PersistableBundle options=new android.os.PersistableBundle();
        options.putBoolean("wifi",wifi);
        JobInfo.Builder builder=new JobInfo.Builder(id,new ComponentName(context,ComicJobs.class))
                .setExtras(options);
        if (wifi && Build.VERSION.SDK_INT>=28) {
            // Wi-Fi can be metered, and unmetered Ethernet must not start a Wi-Fi-only transfer.
            builder.setRequiredNetwork(new android.net.NetworkRequest.Builder()
                    .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build());
        } else builder.setRequiredNetworkType(wifi && periodic?JobInfo.NETWORK_TYPE_UNMETERED:JobInfo.NETWORK_TYPE_ANY);
        if(periodic) builder.setPeriodic(21600000L);
        scheduler.schedule(builder.build());
    }
    @Override public boolean onStartJob(JobParameters params) {
        int id=params.getJobId();
        active.put(id,params);
        jobs.put(id,worker.submit(()->{
            try {
                if(id==DOWNLOADS) ComicOffline.run(this);
                else if(ChapterCatalog.prefs(this).getBoolean("reminders",false)) {
                    ComicUpdates.Report report=ComicUpdates.scan(this);
                    int artists=new ComicSources(this).enabled(ComicSources.PIX)?new PixivLibrary(this).checkFollowing():0;
                    if (report.changed+artists>0) notifyUpdate(report.changed,artists);
                }
            } finally {
                new android.os.Handler(getMainLooper()).post(()->{
                    if (active.remove(id,params)) {
                        jobs.remove(id);
                        // Enqueuing while the old task was finishing may have reused its scheduler job.
                        jobFinished(params,id==DOWNLOADS && ComicOffline.pending(this));
                    }
                });
            }
        }));
        return true;
    }
    private void notifyUpdate(int count,int artists) {
        NotificationManager manager=getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        String channel="comic_updates";
        Notification.Builder b;
        if (Build.VERSION.SDK_INT>=26) {
            manager.createNotificationChannel(new NotificationChannel(channel,"漫画追更",NotificationManager.IMPORTANCE_DEFAULT));
            b=new Notification.Builder(this,channel);
        } else b=new Notification.Builder(this);
        PendingIntent intent=PendingIntent.getActivity(this,UPDATES,new Intent(this,MangaSearchActivity.class)
                .putExtra("updates",true),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        manager.notify(UPDATES,b.setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle("漫画更新")
                .setContentText(count+" 部漫画更新 · "+artists+" 位画师有新作").setContentIntent(intent).setAutoCancel(true).build());
    }
    @Override public boolean onStopJob(JobParameters params) {
        if (!active.remove(params.getJobId(),params)) return false;
        Future<?> task=jobs.remove(params.getJobId());
        if (task!=null) task.cancel(true);
        return params.getJobId()==DOWNLOADS;
    }
    @Override public void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
