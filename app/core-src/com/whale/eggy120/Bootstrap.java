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

    public static String status(Context c) {
        return GuardEngine.status(c);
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

    public static boolean shizukuAlive() {
        return Activation.shizukuAlive();
    }

    public static boolean authorized() {
        return Activation.authorized();
    }

    public static int shellUid() {
        return Activation.shellUid();
    }

    public static String deploy(Context c) {
        return Activation.deploy(c);
    }

    public static void clearAll(Context c) {
        try {
            new Locker(c).clearAll();
        } catch (Throwable ignored) {
        }
        Activation.cleanupWork(c);
    }
}
