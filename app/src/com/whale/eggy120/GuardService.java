package com.whale.eggy120;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** 前台常驻服务：保活 + 触发守卫线程 */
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
        if (!getSharedPreferences("st", MODE_PRIVATE).getBoolean("e0", false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        CoreBridge.startGuard(this);
        CoreBridge.wake();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
