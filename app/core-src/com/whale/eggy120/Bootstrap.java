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

    public static void stopBackend(Context c) {
        Activation.stopBackend(c);
    }

    public static void setEnabled(Context c, boolean en) {
        GuardEngine.setEnabled(c, en);
    }

    public static boolean isEnabled(Context c) {
        return GuardEngine.isEnabled(c);
    }

    public static long seenAt(Context c) {
        return GuardEngine.seenAt(c);
    }

    public static void setSeenAt(Context c, long ts) {
        GuardEngine.setSeenAt(c, ts);
    }


    public static String tuneGet(Context c, String key, String def) {
        return GuardEngine.tuneGet(c, key, def);
    }

    public static void tuneSet(Context c, String key, String val) {
        GuardEngine.tuneSet(c, key, val);
    }

    public static String reapply(Context c) {
        return GuardEngine.reapply(c);
    }

    public static void cleanLegacy(Context c) {
        GuardEngine.cleanLegacy(c);
    }

    public static void clearAll(Context c) {
        try {
            new Locker(c).clearAll();
        } catch (Throwable ignored) {
        }
        Activation.cleanupWork(c);
    }
}
