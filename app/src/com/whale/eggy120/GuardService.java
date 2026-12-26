package com.whale.eggy120;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 前台常驻服务：保活 + 触发守卫线程 + 回环开关端口。
 * 划掉最近任务（onTaskRemoved）或被系统停掉时，只要补丁开关还是开的就安排复活（见 KeepAlive）。
 */
public final class GuardService extends Service {

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(Notifier.ID_GUARD, Notifier.guardNotification(this),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(Notifier.ID_GUARD, Notifier.guardNotification(this));
            }
        } catch (Throwable t) {
            try {
                startForeground(Notifier.ID_GUARD, Notifier.guardNotification(this));
            } catch (Throwable ignored) {
            }
        }
        CoreBridge.startGuard(this);
        LoopServer.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 开关在 .s（Kv）里：本机 SharedPreferences 不落盘，不能拿来判断
        if (!CoreBridge.isEnabled(this)) {
            KeepAlive.stop(this);
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        CoreBridge.startGuard(this);
        CoreBridge.wake();
        KeepAlive.heartbeat(this);
        KeepAlive.scheduleJob(this);
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        try {
            if (CoreBridge.isEnabled(this)) {
                try {
                    Intent i = new Intent(this, GuardService.class);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                    else startService(i);
                } catch (Throwable ignored) {
                }
                KeepAlive.arm(this, 1000L);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        try {
            if (CoreBridge.isEnabled(this)) KeepAlive.arm(this, 1000L);
        } catch (Throwable ignored) {
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
