package com.whale.eggy120;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed 入口（随 App 一起打包；模块启用且作用域包含蛋仔派对时由 LSPosed 加载进游戏进程）。
 * 在游戏进程启动早期（Application 创建前）同步调用 xp 包里的 LsposedHook 打补丁并起守卫；
 * 与 Shizuku 通道的 App 端守卫并存（两边都幂等，谁先到谁打，不冲突）。
 */
public final class XposedEntry implements IXposedHookLoadPackage {

    private static final String GAME = "com.netease.party";
    private static boolean done = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (lp == null || !GAME.equals(lp.packageName)) return;
        if (lp.processName != null && !GAME.equals(lp.processName)) return;
        if (done) return;
        done = true;
        try {
            com.whale.eggy120.xp.LsposedHook.onLoad(lp.processName);
        } catch (Throwable ignored) {
        }
    }
}
