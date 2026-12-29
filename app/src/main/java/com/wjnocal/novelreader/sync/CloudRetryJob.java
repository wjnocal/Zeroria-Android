package com.wjnocal.novelreader.sync;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Deferred network retry only for opted-in V2 accounts. The database/queue is authoritative. */
public final class CloudRetryJob extends JobService {
    private static final int RETRY_ID=4229007;
    private static final ExecutorService EXECUTOR=Executors.newSingleThreadExecutor();
    private SyncCancellationToken active;

    static void schedule(Context context,boolean unmetered) {
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        if(scheduler==null) return;
        try {
            String space=CloudSync.space(SyncPreferences.get(context));
            JobInfo current=scheduler.getPendingJob(RETRY_ID);
            if(current!=null && space.equals(current.getExtras().getString("space"))
                    && unmetered==current.getExtras().getBoolean("unmetered")) return;
            PersistableBundle args=new PersistableBundle();
            args.putString("space",space);
            args.putBoolean("unmetered",unmetered);
            scheduler.schedule(new JobInfo.Builder(RETRY_ID,new ComponentName(context,CloudRetryJob.class))
                    .setExtras(args).setMinimumLatency(30000L)
                    .setRequiredNetworkType(unmetered?JobInfo.NETWORK_TYPE_UNMETERED:JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(60000L,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
        } catch(IllegalStateException ignored) {
            // Android can limit job submissions. Reopening the app also resumes queued changes.
        }
    }

    @Override public boolean onStartJob(JobParameters params) {
        String space=params.getExtras().getString("space");
        if(space==null || !SyncPreferences.isEnabled(this) || !CloudSync.enabled(this)
                || !space.equals(CloudSync.space(SyncPreferences.get(this)))
                || !CloudSync.automatic(this) || !CloudSync.pending(this)) return false;
        SyncCancellationToken token=new SyncCancellationToken();
        active=token;
        EXECUTOR.execute(()->{
            boolean retry;
            try {
                CloudSync.run(this,"automatic",new JSONObject().put("space",space),token);
                retry=CloudSync.pending(this);
            } catch(Exception failure) { retry=true; }
            final boolean again=retry;
            new Handler(Looper.getMainLooper()).post(()->{
                if(active==token) {
                    active=null;
                    jobFinished(params,again && CloudSync.automatic(this));
                }
            });
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if(active!=null) active.cancel();
        active=null;
        return true;
    }
}
