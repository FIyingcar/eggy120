package com.whale.eggy120;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.view.accessibility.AccessibilityEvent;

/**
 * 无障碍常驻服务：系统开机/绑定后自动拉起守卫线程与前台服务；游戏窗口出现时立刻触发一次检查。
 * 它只做「触发/保活」，不读取界面内容。
 */
public final class EggyA11yService extends AccessibilityService {

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            if (CoreBridge.isEnabled(this)) {
                try {
                    Intent i = new Intent(this, GuardService.class);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                    else startService(i);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        CoreBridge.startGuard(this);
        CoreBridge.wake();
        LoopServer.start(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && "com.netease.party".contentEquals(event.getPackageName() == null ? "" : event.getPackageName())) {
            CoreBridge.startGuard(this);
            CoreBridge.wake();
        }
    }

    @Override
    public void onInterrupt() {
    }
}
