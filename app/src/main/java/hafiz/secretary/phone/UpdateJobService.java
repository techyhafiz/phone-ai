package hafiz.secretary.phone;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.util.Log;

/** Periodically checks GitHub Releases and silently self-updates when idle on Android 12+. */
public final class UpdateJobService extends JobService {
    static final int JOB_ID = 4102;
    private static final long INTERVAL_MS = 15 * 60 * 1000L;

    static void schedule(Context context) {
        if ("robolectric".equalsIgnoreCase(Build.FINGERPRINT)) return;
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        if (scheduler.getPendingJob(JOB_ID) != null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, UpdateJobService.class))
                .setPeriodic(INTERVAL_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(false)
                .build();
        int res = scheduler.schedule(job);
        Log.i("SecretaryFlow", "update_job_scheduled result=" + res);
    }

    @Override public boolean onStartJob(JobParameters params) {
        AppUpdater.backgroundCheckAndInstall(getApplicationContext(), () -> jobFinished(params, false));
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        return false;
    }
}
