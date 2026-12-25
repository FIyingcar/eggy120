package com.whale.eggy120;

import android.content.Context;

/** core.dex 的对外入口（类名/方法名被 R8 keep，内部逻辑全混淆） */
public final class Bootstrap {

    private Bootstrap() {}

    public static void startGuard(Context c) {
        GuardRuntime.ensureStarted(c);
    }

    public static void wake() {
        GuardRuntime.wake();
    }

    public static String tick(Context c) {
        return GuardEngine.tick(c);
    }

    public static String lastState() {
        return GuardEngine.lastState;
    }

    public static String forceRestore(Context c) {
        return GuardEngine.forceRestore(c);
    }

    public static String pairAndActivate(Context c, String code, int port) {
        return Activation.pairAndActivate(c, code, port);
    }

    public static String pcCommand(Context c) {
        return Activation.pcCommand(c);
    }

    public static int fixedPort(Context c) {
        return Activation.fixedPort(c);
    }

    public static boolean autoTcp(Context c) {
        return Activation.autoTcp(c);
    }

    public static void setAutoTcp(Context c, boolean v) {
        Activation.setAutoTcp(c, v);
    }

    public static int lastPort(Context c) {
        return Activation.lastPort(c);
    }

    public static void clearAll(Context c) {
        try {
            new Locker(c).clearAll();
        } catch (Throwable ignored) {
        }
        Activation.cleanupWork(c);
    }
}
