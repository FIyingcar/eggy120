package com.whale.eggy120;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机广播：尝试拉起前台服务（ColorOS 等需要允许自启动；拉不起来还有无障碍服务兜底） */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String a = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !"android.intent.action.QUICKBOOT_POWERON".equals(a)) return;
        // 补丁开关没开：不开守卫、不起前台服务
        try {
            if (!context.getSharedPreferences("st", android.content.Context.MODE_PRIVATE).getBoolean("e0", false)) return;
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(context, GuardService.class);
            if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
            else context.startService(i);
        } catch (Throwable t) {
            CoreBridge.startGuard(context);
        }
    }
}
