package com.whale.eggy120;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** JobScheduler 兜底：每 15 分钟看一眼开关，开着就把进程/服务拉回来（见 KeepAlive） */
public final class GuardJobService extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            KeepAlive.revive(this);
        } catch (Throwable ignored) {
        }
        try {
            jobFinished(params, false);
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
