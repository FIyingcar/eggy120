package com.whale.eggy120;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 保活调度：闹钟心跳（60 秒）+ JobScheduler 兜底（15 分钟）。
 * 目的：划掉最近任务 / 被系统回收后，只要补丁开关还是开的（.s 的 en=1），就把 GuardService 拉回来，
 * 保证 App 进程常驻（LoopServer 回环端口在线，LSPosed 通道才问得到开关）。
 * 用户点「停止补丁」→ en=0 且 KeepAlive.stop()，之后不再复活；被系统「强行停止」会清掉闹钟和 Job，也不会复活。
 */
final class KeepAlive {

    static final String ACTION_KEEP = "com.whale.eggy120.KEEP";
    static final int JOB_ID = 0x120;
    private static final long HEARTBEAT_MS = 60000L;

    private KeepAlive() {}

    static void arm(Context ctx, long delayMs) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmPi(ctx);
            long at = System.currentTimeMillis() + Math.max(0L, delayMs);
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } catch (Throwable t) {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    static void heartbeat(Context ctx) {
        arm(ctx, HEARTBEAT_MS);
    }

    private static PendingIntent alarmPi(Context ctx) {
        Intent i = new Intent(ctx, KeepReceiver.class);
        i.setAction(ACTION_KEEP);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, 0x120, i, f);
    }

    static void scheduleJob(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            JobInfo ji = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, GuardJobService.class))
                    .setPeriodic(15 * 60 * 1000L)
                    .setPersisted(true)
                    .build();
            js.schedule(ji);
        } catch (Throwable ignored) {
        }
    }

    static void stop(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(alarmPi(ctx));
        } catch (Throwable ignored) {
        }
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Throwable ignored) {
        }
    }

    /** 被闹钟 / Job / 划卡回调唤醒：开关还开着就拉起前台服务（拉不起来也没关系，当前进程直接把守卫与回环端口起来） */
    static void revive(Context ctx) {
        try {
            if (!CoreBridge.isEnabled(ctx)) {
                stop(ctx);
                return;
            }
        } catch (Throwable t) {
            return;
        }
        try {
            Intent i = new Intent(ctx, GuardService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable ignored) {
        }
        try {
            LoopServer.start(ctx);
        } catch (Throwable ignored) {
        }
        try {
            CoreBridge.startGuard(ctx);
            CoreBridge.wake();
        } catch (Throwable ignored) {
        }
        heartbeat(ctx);
    }
}
