package com.whale.eggy120;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机广播：补丁开关开着就拉起前台服务 + 保活心跳（ColorOS 等需要允许自启动；拉不起来还有无障碍服务兜底） */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String a = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !"android.intent.action.QUICKBOOT_POWERON".equals(a)) return;
        try {
            if (!CoreBridge.isEnabled(context)) return;
        } catch (Throwable t) {
            return;
        }
        try {
            Intent i = new Intent(context, GuardService.class);
            if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
            else context.startService(i);
        } catch (Throwable t) {
        }
        try {
            LoopServer.start(context);
            CoreBridge.startGuard(context);
            KeepAlive.heartbeat(context);
            KeepAlive.scheduleJob(context);
        } catch (Throwable ignored) {
        }
    }
}
