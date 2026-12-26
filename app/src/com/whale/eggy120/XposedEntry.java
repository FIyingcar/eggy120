package com.whale.eggy120;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed 入口（经典 legacy 模块入口，随 App 一起打包）。
 * 模块启用且作用域包含蛋仔派对时，LSPosed 在游戏进程启动早期调用它；
 * 这里把 xp 包里的 LsposedHook 挂到 Application.onCreate 上，拿到 Context 后同步补丁并起守卫。
 * 注意：整个 APK 只能带 legacy 身份（assets/xposed_init），不要再写 META-INF/xposed/*。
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
            com.whale.eggy120.xp.LsposedHook.onLoad(lp.classLoader);
        } catch (Throwable ignored) {
        }
    }
}
