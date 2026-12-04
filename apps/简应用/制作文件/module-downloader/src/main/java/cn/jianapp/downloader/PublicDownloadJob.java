// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.downloader;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/** System-scheduled public downloads. Owns no foreground Activity or Service. */
public final class PublicDownloadJob extends JobService {
    static final int ID = 7310;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Downloads queue;
    private JobParameters active;
    private JobIdleWindow idle;

    static boolean schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return false;
        try {
            return scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, PublicDownloadJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) == JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException unavailable) { return false; }
    }

    @Override public boolean onStartJob(JobParameters params) {
        queue = Downloads.get(this);
        active = params;
        idle = new JobIdleWindow(3000);
        queue.startBackgroundJob();
        handler.removeCallbacks(tick);
        handler.post(tick);
        return true;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            JobParameters params = active;
            if (params == null) return;
            if (idle.mayFinish(queue.backgroundTick(), SystemClock.elapsedRealtime())
                    && queue.finishBackgroundIfIdle(() -> { active = null; jobFinished(params, false); })) return;
            handler.postDelayed(this, 1000);
        }
    };

    @Override public boolean onStopJob(JobParameters params) {
        if (active == null || active.getJobId() != params.getJobId()) return false;
        active = null;
        handler.removeCallbacks(tick);
        return queue.stopBackgroundJob();
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        if (active != null) {
            JobParameters params = active;
            active = null;
            jobFinished(params, queue.stopBackgroundJob());
        }
        super.onDestroy();
    }
}
